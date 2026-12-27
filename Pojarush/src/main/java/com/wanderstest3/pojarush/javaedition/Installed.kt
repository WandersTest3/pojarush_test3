package com.wanderstest3.pojarush.javaedition

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wanderstest3.pojarush.Paths
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** What a version runs its mods with. [modrinth] is the name Modrinth's filters know. */
enum class Loader(val id: String, val title: String, val modrinth: String? = null) {
    VANILLA("vanilla", "Minecraft"),
    FABRIC("fabric", "Fabric", "fabric"),
    QUILT("quilt", "Quilt", "quilt"),
    FORGE("forge", "Forge", "forge"),
    NEOFORGE("neoforge", "NeoForge", "neoforge"),
    OPTIFINE("optifine", "OptiFine"),
    NYX("nyx", "Nyx");

    /** Whether it loads mods at all. */
    val mods: Boolean get() = this != VANILLA && this != OPTIFINE
}

/** What the player chose for one version. */
data class VersionSettings(
    /** Its own game folder: mods, worlds and settings apart from the other versions'. */
    val own: Boolean = true,
    /** The renderer's id, empty for the launcher's choice. */
    val renderer: String = "",
    /** 0 for the one the version asks for. */
    val java: Int = 0,
    val jvm: String = "",
    /** `auto`, `opengl` or `vulkan`, for the versions that have both. */
    val api: String = "auto",
    val server: String = "",
    /** Whether the game's music and records are downloaded. */
    val music: Boolean = true,
) {
    fun json(): JSONObject = JSONObject().put("own", own).put("renderer", renderer).put("java", java).put("jvm", jvm).put("api", api).put("server", server).put("music", music)

    companion object {
        fun of(o: JSONObject) = VersionSettings(
            o.optBoolean("own", true), o.optString("renderer"), o.optInt("java"), o.optString("jvm"), o.optString("api", "auto"), o.optString("server"), o.optBoolean("music", true),
        )
    }
}

data class InstalledVersion(
    val id: String,
    val game: String,
    val loader: Loader,
    val loaderVersion: String,
    /** OptiFine's version, also when it came with another loader. */
    val optifine: String,
    val settings: VersionSettings,
    /** The loaders whose mods it runs, its own first. */
    val takes: List<Loader> = listOf(loader),
) {
    val folder: File get() = File(JavaFiles.versions, id)
    val gameDir: File get() = if (settings.own) folder else JavaFiles.shared
    val mods: File get() = File(gameDir, "mods")
    val icon: File get() = Versions.iconOf(id)
    val label: String get() = when {
        loader == Loader.VANILLA -> "Minecraft $game"
        else -> "$game · ${loader.title} $loaderVersion"
    }
}

object Versions {
    private const val PREFS = "pojarush_java"
    private const val SELECTED = "version"
    private const val SETTINGS = "pojarush.json"

    var all by mutableStateOf<List<InstalledVersion>>(emptyList())
        private set
    var selected by mutableStateOf<InstalledVersion?>(null)
        private set

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** A modpack's picture. It stays in the app's own data: beside the game the phone's gallery shows it. */
    fun iconOf(id: String): File = File(Paths.privateRoot, "java/icons/$id.png")

    /** Pictures that versions before 3.0.5 left beside the game. */
    private fun moveIcon(id: String) {
        val old = File(JavaFiles.versions, "$id/icon.png")
        val own = iconOf(id)
        if (!old.isFile || own.exists()) return
        runCatching {
            old.copyTo(own.apply { parentFile?.mkdirs() })
            old.delete()
        }
    }

    fun refresh(context: Context) {
        val folders = JavaFiles.versions.listFiles { f -> f.isDirectory && File(f, "${f.name}.json").isFile }.orEmpty()
        folders.forEach { moveIcon(it.name) }
        val found = folders.mapNotNull { f -> runCatching { read(f.name) }.getOrNull() }
        // A plain Minecraft that only is another version's base stays out of the list.
        val bases = found.filter { it.loader != Loader.VANILLA }.map { it.game }.toSet()
        all = found.filter { !(it.id in bases && isBase(it.id)) }.sortedWith { a, b -> Mojang.compare(b.game, a.game).takeIf { it != 0 } ?: a.id.compareTo(b.id) }
        val chosen = prefs(context).getString(SELECTED, null)
        selected = all.firstOrNull { it.id == chosen } ?: all.firstOrNull()
    }

    private fun baseMark(id: String) = File(JavaFiles.versions, "$id/.base")
    private fun isBase(id: String) = baseMark(id).isFile
    /** [id] was downloaded for a loader that inherits from it, not asked for by itself. */
    fun markBase(id: String, base: Boolean) {
        runCatching { if (base) baseMark(id).apply { parentFile?.mkdirs() }.writeText("") else baseMark(id).delete() }
    }
    fun exists(id: String) = VersionJson.file(id).isFile

    fun select(context: Context, id: String) {
        prefs(context).edit().putString(SELECTED, id).apply()
        selected = all.firstOrNull { it.id == id } ?: selected
    }

    fun read(id: String): InstalledVersion {
        val version = VersionJson.read(id)
        val settings = settingsOf(id)
        val (loader, number) = loaderOf(version)
        val optifine = version.libraries.firstOrNull { it.group == "optifine" && it.artifact == "OptiFine" }?.version.orEmpty()
        return InstalledVersion(id, version.game, loader, number, optifine, settings, if (loader == Loader.NYX) nyxTakes(version) else ModCheck.runs(loader, version.game))
    }

    /** Nyx runs Fabric's mods, and with Forge in it Forge's: both only where it can bring them together. */
    private fun nyxTakes(version: VersionJson): List<Loader> {
        val around = version.libraries.any { it.group == "dev.nyx" && it.artifact == "nyx-forge" }
        val forge = around || version.libraries.any { it.group == "net.minecraftforge" && it.artifact == "forge" }
        val fabric = !around || version.jvmArguments.any { it.startsWith("-Dnyx.forge.intermediary=") || it.startsWith("-Dnyx.forge.mojang=") }
        return listOfNotNull(Loader.NYX, Loader.FORGE.takeIf { forge }, Loader.FABRIC.takeIf { fabric })
    }

    internal fun loaderOf(version: VersionJson): Pair<Loader, String> {
        val libraries = version.libraries
        fun library(group: String, artifact: String) = libraries.firstOrNull { it.group == group && it.artifact == artifact }?.version
        fun argument(name: String) = version.gameArguments.let { a -> a.indexOf(name).takeIf { it >= 0 }?.let { a.getOrNull(it + 1) } }
        // With Forge's own libraries beside its.
        library("dev.nyx", "nyx-loader")?.let { return Loader.NYX to it }
        library("dev.nyx", "nyx-forge")?.let { return Loader.NYX to "$it + Forge" }
        library("org.quiltmc", "quilt-loader")?.let { return Loader.QUILT to it }
        library("net.fabricmc", "fabric-loader")?.let { return Loader.FABRIC to it }
        argument("--fml.neoForgeVersion")?.let { return Loader.NEOFORGE to it }
        (library("net.neoforged", "neoforge") ?: library("net.neoforged", "forge"))?.let { return Loader.NEOFORGE to it.substringAfter('-') }
        argument("--fml.forgeVersion")?.let { forge ->
            return (if (version.gameArguments.any { "neoforge" in it } || libraries.any { it.group == "net.neoforged.fancymodloader" }) Loader.NEOFORGE else Loader.FORGE) to forge
        }
        (library("net.minecraftforge", "forge") ?: library("net.minecraftforge", "minecraftforge") ?: library("net.minecraftforge", "fmlloader"))
            ?.let { return Loader.FORGE to it.removePrefix("${version.game}-").removeSuffix("-${version.game}") }
        library("optifine", "OptiFine")?.let { return Loader.OPTIFINE to it.removePrefix("${version.game}_") }
        return Loader.VANILLA to version.game
    }

    fun settingsOf(id: String): VersionSettings =
        runCatching { VersionSettings.of(JSONObject(File(JavaFiles.versions, "$id/$SETTINGS").readText())) }.getOrDefault(VersionSettings())

    fun saveSettings(context: Context, id: String, settings: VersionSettings) {
        writeSettings(id, settings)
        refresh(context)
    }

    internal fun writeSettings(id: String, settings: VersionSettings) {
        val file = File(JavaFiles.versions, "$id/$SETTINGS")
        file.parentFile?.mkdirs()
        file.writeText(settings.json().toString(2))
    }

    /** Whether [id] keeps its music, told before its sounds are downloaded. */
    internal fun keepMusic(id: String, music: Boolean) {
        val now = settingsOf(id)
        if (now.music != music) writeSettings(id, now.copy(music = music))
    }

    /** Whether another version has this name. */
    fun taken(name: String): Boolean = File(JavaFiles.versions, name).exists()

    fun rename(context: Context, id: String, name: String) {
        val to = JavaFiles.safeName(name)
        if (to == id) return
        if (taken(to)) throw IOException("There is a version named $to")
        val from = File(JavaFiles.versions, id)
        val target = File(JavaFiles.versions, to)
        if (!from.renameTo(target)) throw IOException("$id could not be renamed")
        for (extension in listOf("json", "jar")) File(target, "$id.$extension").takeIf { it.isFile }?.renameTo(File(target, "$to.$extension"))
        iconOf(id).takeIf { it.isFile }?.renameTo(iconOf(to))
        val json = File(target, "$to.json")
        json.writeText(JSONObject(json.readText()).put("id", to).toString(2))
        if (selected?.id == id) prefs(context).edit().putString(SELECTED, to).apply()
        refresh(context)
    }

    fun duplicate(context: Context, id: String) {
        var name = "$id (2)"
        var n = 3
        while (taken(name)) name = "$id (${n++})"
        val target = File(JavaFiles.versions, name)
        File(JavaFiles.versions, id).copyRecursively(target)
        for (extension in listOf("json", "jar")) File(target, "$id.$extension").takeIf { it.isFile }?.renameTo(File(target, "$name.$extension"))
        runCatching { iconOf(id).takeIf { it.isFile }?.copyTo(iconOf(name), overwrite = true) }
        val json = File(target, "$name.json")
        json.writeText(JSONObject(json.readText()).put("id", name).toString(2))
        refresh(context)
    }

    private fun baseOf(folder: File): String = runCatching { VersionJson.baseOf(JSONObject(File(folder, "${folder.name}.json").readText())) }.getOrDefault("")

    /** Deletes [id] with everything in its folder. A Minecraft that others are made from stays as their base. */
    fun delete(context: Context, id: String) {
        iconOf(id).delete()
        val needed = JavaFiles.versions.listFiles().orEmpty().any { f ->
            f.name != id && baseOf(f) == id
        }
        if (needed) {
            File(JavaFiles.versions, id).listFiles().orEmpty().filter { it.name != "$id.json" && it.name != "$id.jar" }.forEach { it.deleteRecursively() }
            markBase(id, true)
        } else {
            val base = baseOf(File(JavaFiles.versions, id))
            File(JavaFiles.versions, id).deleteRecursively()
            if (base.isNotEmpty() && isBase(base)) {
                val used = JavaFiles.versions.listFiles().orEmpty().any { baseOf(it) == base }
                if (!used) File(JavaFiles.versions, base).deleteRecursively()
            }
        }
        refresh(context)
    }
}
