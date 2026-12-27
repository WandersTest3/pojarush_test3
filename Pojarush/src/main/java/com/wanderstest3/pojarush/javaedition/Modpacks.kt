package com.wanderstest3.pojarush.javaedition

import android.content.Context
import com.wanderstest3.pojarush.javaedition.VersionJson.Companion.objects
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Modpacks become a version of their own: Modrinth's `.mrpack`, and the instances of MultiMC and
 * Prism Launcher. */
object Modpacks {
    private const val MODRINTH = "modrinth.index.json"
    private const val PRISM = "mmc-pack.json"
    private const val CURSEFORGE = "manifest.json"

    /** Whether [zip] is a modpack of any kind. */
    fun isPack(zip: ZipFile): Boolean = zip.getEntry(MODRINTH) != null || prism(zip) != null || curseforge(zip)

    private fun prism(zip: ZipFile): String? = zip.entries().asSequence().map { it.name }.firstOrNull { it == PRISM || it.count { c -> c == '/' } == 1 && it.endsWith("/$PRISM") }

    private fun curseforge(zip: ZipFile): Boolean = zip.getEntry(CURSEFORGE)?.let { e ->
        runCatching { JSONObject(zip.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) }).optString("manifestType") == "minecraftModpack" }.getOrDefault(false)
    } ?: false

    private fun ZipFile.text(name: String) = getInputStream(getEntry(name) ?: throw IOException("$name is missing")).use { it.readBytes().toString(Charsets.UTF_8) }

    /** Downloads [release] of [project] and installs it. Gives the new version's name. */
    suspend fun download(context: Context, project: JavaModrinth.Project, release: JavaModrinth.Release, music: Boolean = true): String {
        val file = File(JavaFiles.temp, "modpack.mrpack")
        file.delete()
        Fetcher.all(listOf(Fetch(release.url, file, release.sha512, release.size)), progress = Work.bytes(project.title))
        val id = install(context, file, project.title, music)
        file.delete()
        project.icon?.let { url -> runCatching { Fetcher.one(Fetch(url, Versions.iconOf(id))) } }
        return id
    }

    suspend fun install(context: Context, file: File, name: String, music: Boolean = true): String = ZipFile(file).use { zip ->
        when {
            zip.getEntry(MODRINTH) != null -> modrinth(context, zip, name, music)
            prism(zip) != null -> prism(context, zip, prism(zip)!!, name, music)
            curseforge(zip) -> throw IOException("CurseForge only gives a pack's mods to apps it chose: look for the pack on Modrinth")
            else -> throw IOException("${file.name} is no modpack")
        }
    }

    private suspend fun modrinth(context: Context, zip: ZipFile, name: String, music: Boolean): String {
        val index = JSONObject(zip.text(MODRINTH))
        val depends = index.getJSONObject("dependencies")
        val game = depends.getString("minecraft")
        val (loader, number) = listOf("fabric-loader" to Loader.FABRIC, "quilt-loader" to Loader.QUILT, "neoforge" to Loader.NEOFORGE, "forge" to Loader.FORGE)
            .firstOrNull { depends.has(it.first) }?.let { it.second to depends.getString(it.first) } ?: (Loader.VANILLA to "")
        val title = index.optString("name").ifEmpty { name }
        val id = base(context, game, loader, number, title, music)
        val folder = File(JavaFiles.versions, id)
        val wanted = index.optJSONArray("files").objects().mapNotNull { o ->
            if (o.optJSONObject("env")?.optString("client") == "unsupported") return@mapNotNull null
            val url = o.getJSONArray("downloads").let { a -> (0 until a.length()).map(a::getString) }.firstOrNull { it.startsWith("https://") } ?: return@mapNotNull null
            val hashes = o.getJSONObject("hashes")
            Fetch(url, within(folder, o.getString("path")), hashes.optString("sha512").ifEmpty { hashes.optString("sha1") }, o.optLong("fileSize"))
        }
        Fetcher.all(wanted, progress = Work.bytes(title))
        unpack(zip, "overrides/", folder)
        unpack(zip, "client-overrides/", folder)
        Versions.refresh(context)
        return id
    }

    private suspend fun prism(context: Context, zip: ZipFile, entry: String, name: String, music: Boolean): String {
        val root = entry.removeSuffix(PRISM)
        val parts = JSONObject(zip.text(entry)).getJSONArray("components").objects().associate { it.optString("uid") to it.optString("version") }
        val game = parts["net.minecraft"] ?: throw IOException("$name doesn't say its Minecraft")
        val (loader, number) = listOf(
            "net.fabricmc.fabric-loader" to Loader.FABRIC, "org.quiltmc.quilt-loader" to Loader.QUILT, "net.neoforged" to Loader.NEOFORGE, "net.minecraftforge" to Loader.FORGE,
        ).firstOrNull { it.first in parts }?.let { it.second to parts.getValue(it.first) } ?: (Loader.VANILLA to "")
        val title = zip.getEntry(root + "instance.cfg")?.let { zip.text(it.name).lines().firstOrNull { l -> l.startsWith("name=") }?.substringAfter('=') }?.trim()
        val id = base(context, game, loader, number, title.orEmpty().ifEmpty { name }, music)
        listOf(".minecraft/", "minecraft/").forEach { unpack(zip, root + it, File(JavaFiles.versions, id)) }
        Versions.refresh(context)
        return id
    }

    /** The version a pack goes into. */
    private suspend fun base(context: Context, game: String, loader: Loader, number: String, title: String, music: Boolean): String {
        val id = Installer.freeName(title)
        if (loader == Loader.VANILLA) {
            Installer.base(game)
            Installer.write(id, JSONObject().put("inheritsFrom", game).put("type", "release").put("mainClass", VersionJson.read(game).mainClass).put("libraries", org.json.JSONArray()))
            Versions.keepMusic(id, music)
            Installer.complete(id)
            return id
        }
        val full = when (loader) {
            // Forge's own list has the game's version in front.
            Loader.FORGE -> Loaders.builds(loader, game).firstOrNull { it.version == "$game-$number" || it.version.startsWith("$game-$number-") }?.version ?: "$game-$number"
            Loader.NEOFORGE -> if (game == "1.20.1" && !number.startsWith("1.20.1-")) "1.20.1-$number" else number
            else -> number
        }
        return Installer.install(context, game, loader, full, title, music)
    }

    private fun within(folder: File, path: String): File {
        val target = File(folder, path)
        if (!target.canonicalPath.startsWith(folder.canonicalPath + File.separator)) throw IOException("Unsafe path $path")
        return target
    }

    fun unpack(zip: ZipFile, prefix: String, folder: File) {
        zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith(prefix) }.forEach { e ->
            val target = within(folder, e.name.removePrefix(prefix))
            target.parentFile?.mkdirs()
            zip.getInputStream(e).use { input -> target.outputStream().use { input.copyTo(it) } }
        }
    }
}
