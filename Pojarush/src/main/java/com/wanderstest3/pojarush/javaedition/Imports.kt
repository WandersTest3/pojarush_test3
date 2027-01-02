package com.wanderstest3.pojarush.javaedition

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.wanderstest3.pojarush.Accounts
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.Skins
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.horizon.GameFiles
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.horizon.PackKind
import com.wanderstest3.pojarush.horizon.RustVersion
import com.wanderstest3.pojarush.music.MusicLibrary
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Puts in its place whatever file the player has, told apart by what is in it, not by its name. */
object Imports {
    enum class What { RUST_MOD, JAVA_MOD, LOADER, OPTIFINE, MODPACK, VERSION, RESOURCE, SHADER, WORLD, DATAPACK, LAYOUT, SKIN, MUSIC, BEDROCK, UNKNOWN }

    data class Item(val name: String, val file: File, val uri: Uri, val what: What)

    /** A game folder things go into: a version's of Minecraft Java, or [rust]'s when there is none. */
    data class Place(val version: InstalledVersion?, val rust: RustVersion = HorizonManager.version) {
        val folder: File get() = version?.gameDir ?: rust.gameDir
        val id: String get() = version?.id ?: "Rust · Minecraft ${rust.game}"
        val game: String get() = version?.game ?: rust.game
    }

    private val inbox: File get() = File(Paths.cache, "import")

    fun read(context: Context, uri: Uri): Item {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        val file = File(inbox.apply { mkdirs() }, JavaFiles.safeName(name))
        context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: throw IOException("$name could not be opened")
        return Item(name, file, uri, tell(file))
    }

    fun clear() {
        inbox.deleteRecursively()
    }

    internal fun tell(file: File): What {
        val head = ByteArray(8)
        val read = file.inputStream().use { it.read(head) }
        if (read >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return runCatching { ZipFile(file).use { zip(it, file) } }.getOrDefault(What.UNKNOWN)
        if (read >= 8 && head[1] == 'P'.code.toByte() && head[2] == 'N'.code.toByte() && head[3] == 'G'.code.toByte()) {
            val size = com.wanderstest3.pojarush.Pictures.size(file)
            return if (size != null && size.first % 64 == 0 && (size.second == size.first || size.second * 2 == size.first)) What.SKIN else What.UNKNOWN
        }
        if (file.extension.lowercase() in setOf("mp3", "ogg", "wav", "flac", "m4a", "opus", "aac")) return What.MUSIC
        if (file.length() < 32L * 1024 * 1024 && head.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("{")) {
            val json = runCatching { JSONObject(file.readText().removePrefix("\uFEFF")) }.getOrNull() ?: return What.UNKNOWN
            return if (json.has("mainClass")) What.VERSION else What.LAYOUT
        }
        return What.UNKNOWN
    }

    private fun zip(zip: ZipFile, file: File): What {
        val names = zip.entries().asSequence().map { it.name.replace('\\', '/') }.take(60_000).toList()
        val roots = names.toHashSet()
        fun has(name: String) = name in roots
        fun near(name: String) = has(name) || names.any { it.endsWith("/$name") && it.count { c -> c == '/' } == name.count { c -> c == '/' } + 1 }
        fun under(folder: String) = names.any { it.startsWith("$folder/") || it.substringAfter('/', "").startsWith("$folder/") }
        return when {
            has("horizon-mod.toml") || has("horizon-native.json") -> What.RUST_MOD
            Modpacks.isPack(zip) -> What.MODPACK
            has("install_profile.json") -> What.LOADER
            has("optifine/Installer.class") || has("net/optifine/Config.class") || file.name.startsWith("OptiFine_") -> What.OPTIFINE
            listOf("fabric.mod.json", "quilt.mod.json", "META-INF/mods.toml", "META-INF/neoforge.mods.toml", "mcmod.info", "nyx.mod.properties", "litemod.json").any(::has) -> What.JAVA_MOD
            near("levelname.txt") || names.any { it.endsWith("/db/CURRENT") || it == "db/CURRENT" } -> What.BEDROCK
            near("level.dat") -> What.WORLD
            near("manifest.json") && !near("pack.mcmeta") && names.none { it.endsWith(".class") } -> What.BEDROCK
            near("pack.mcmeta") -> if (under("data") && !under("assets")) What.DATAPACK else What.RESOURCE
            under("shaders") -> What.SHADER
            names.any { it.endsWith(".class") } -> What.JAVA_MOD
            names.any { it.endsWith(".json") } && names.none { it.endsWith(".jar") } -> What.LAYOUT
            else -> What.UNKNOWN
        }
    }

    /** Where an [item] may go, the first one being where the player is. */
    fun places(what: What, java: Boolean): List<Place> {
        val versions = when (what) {
            What.JAVA_MOD -> Versions.all.filter { it.loader.mods }
            What.RESOURCE, What.SHADER, What.WORLD, What.DATAPACK -> Versions.all
            else -> return emptyList()
        }.sortedByDescending { it.id == Versions.selected?.id }.map { Place(it) }
        if (what == What.JAVA_MOD) return versions
        val rust = RustVersion.entries.sortedByDescending { it == HorizonManager.version }.map { Place(null, it) }
        return if (java) versions + rust else rust + versions
    }

    /** Copies [world] into [place], under a free name. */
    fun copyWorld(world: File, place: Place): String {
        val saves = File(place.folder, "saves")
        val target = free(saves, world.name)
        val coming = File(saves, ".${target.name}.coming")
        try {
            target.delete()
            if (!world.copyRecursively(coming, overwrite = true) || !coming.renameTo(target)) throw IOException(world.name)
        } finally {
            coming.deleteRecursively()
        }
        return target.name
    }

    fun worlds(place: Place): List<String> =
        File(place.folder, "saves").listFiles { f -> f.isDirectory && File(f, "level.dat").isFile }.orEmpty().map { it.name }.sorted()

    /** Puts [item] in its place, and gives what it is called there. */
    suspend fun put(context: Context, item: Item, place: Place?, world: String = ""): String {
        when (item.what) {
            What.RUST_MOD -> return GameFiles.import(context, PackKind.MOD, item.uri).name
            What.JAVA_MOD -> return copy(item.file, File(place!!.folder, "mods"))
            What.RESOURCE -> return if (place?.version == null) GameFiles.import(context, PackKind.RESOURCE, item.uri, place?.rust ?: HorizonManager.version).name else pack(item.file, File(place.folder, "resourcepacks"), "pack.mcmeta")
            What.SHADER -> return if (place?.version == null) GameFiles.import(context, PackKind.SHADER, item.uri, place?.rust ?: HorizonManager.version).name else pack(item.file, File(place.folder, "shaderpacks"), "shaders/")
            What.DATAPACK -> return pack(item.file, File(place!!.folder, "saves/$world/datapacks"), "pack.mcmeta")
            What.WORLD -> return world(item.file, File(place!!.folder, "saves"))
            What.MODPACK -> return Modpacks.install(context, item.file, item.name.substringBeforeLast('.'))
            What.LOADER -> {
                val name = Installer.freeName(item.name.substringBeforeLast('.').removeSuffix("-installer"))
                ForgeInstaller.from(context, item.file, name)
                Installer.complete(name)
                return name
            }
            What.OPTIFINE -> {
                val build = OptiFine.build(item.name) ?: throw IOException("Give the file the name OptiFine's site gave it")
                item.file.copyTo(OptiFine.downloaded(item.name), overwrite = true)
                return Installer.install(context, build.game, Loader.OPTIFINE, item.name, "${build.game} OptiFine")
            }
            What.VERSION -> {
                val json = JSONObject(item.file.readText().removePrefix("\uFEFF"))
                val name = Installer.freeName(json.optString("id").ifEmpty { item.name.substringBeforeLast('.') })
                json.optString("inheritsFrom").let { if (it.isNotEmpty()) Installer.base(it) else json.put(VersionJson.GAME, gameOf(json)) }
                Installer.write(name, json)
                Installer.complete(name)
                return name
            }
            What.LAYOUT -> return ControlLayouts.import(context, item.uri).name
            What.SKIN -> {
                val profile = Accounts.profile.value ?: throw IOException("Add an account first")
                Skins.importLocal(context, profile, item.uri)
                return item.name
            }
            What.MUSIC -> return MusicLibrary.add(context, item.uri)
            What.BEDROCK, What.UNKNOWN -> throw IOException(item.name)
        }
    }

    /** The Minecraft in a version file that has it whole: launchers that make those keep the parts it is made of. */
    internal fun gameOf(json: JSONObject): String {
        val patches = json.optJSONArray("patches")
        return (0 until (patches?.length() ?: 0)).map { patches!!.getJSONObject(it) }.firstOrNull { it.optString("id") == "game" }?.optString("version")?.takeIf { it.isNotEmpty() }
            ?: json.getString("id")
    }

    private fun copy(file: File, folder: File): String {
        folder.mkdirs()
        file.copyTo(File(folder, file.name), overwrite = true)
        return file.name
    }

    /** A pack whose files are inside a folder of the zip is unpacked: the game looks for them at its top. */
    private fun pack(file: File, folder: File, mark: String): String = ZipFile(file).use { zip ->
        val names = zip.entries().asSequence().map { it.name.replace('\\', '/') }.toList()
        if (names.any { it.startsWith(mark) }) return copy(file, folder)
        val root = names.firstOrNull { it.substringAfter('/', "").startsWith(mark) }?.substringBefore('/') ?: return copy(file, folder)
        val target = free(folder, JavaFiles.safeName(root))
        Modpacks.unpack(zip, "$root/", target)
        target.name
    }

    /** The worlds in a zip, by the folder of the zip each is in, and what its own is called: a world in
     * one folder keeps that folder's name, and one whose files are loose takes the zip's. */
    internal fun worldsIn(names: List<String>, zip: String): List<Pair<String, String>> {
        val roots = names.filter { it == "level.dat" || it.endsWith("/level.dat") }.map { it.removeSuffix("level.dat") }
        return roots.filter { root -> roots.none { it != root && root.startsWith(it) } }
            .map { it to it.trimEnd('/').substringAfterLast('/').ifEmpty { zip } }
    }

    private fun world(file: File, saves: File): String = ZipFile(file).use { zip ->
        worldsIn(zip.entries().asSequence().map { it.name }.toList(), file.nameWithoutExtension).map { (root, name) ->
            val target = free(saves, JavaFiles.safeName(name))
            Modpacks.unpack(zip, root, target)
            target.name
        }.joinToString(", ")
    }

    private fun free(folder: File, name: String): File {
        var target = File(folder, name)
        var n = 2
        while (target.exists()) target = File(folder, "$name (${n++})")
        return target.apply { mkdirs() }
    }
}
