package com.wanderstest3.pojarush.javaedition

import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.javaedition.VersionJson.Companion.objects
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Nyx, the loader of the launcher's author. It runs Fabric's mods, and Forge's too where it brings Forge.
 * Each of its versions is a branch of its repository, with the list that launchers read (`launcher/README.md` there). */
object Nyx {
    private const val REPOSITORY = "WandersTest3/Nyx-Loader"
    private const val KNOWN = "v0.0.21"
    private const val FRESH = 30 * 60_000L
    /** The Forge in the files for 1.7.10, which the list doesn't name. */
    private const val FORGE_1_7_10 = "10.13.4.1614"

    /** [forge] is the Forge that comes with it, or empty: its file is then a whole version, and otherwise only what Nyx adds to one. */
    internal data class Entry(val game: String, val version: String, val url: String, val forge: String) {
        val name: String get() = if (forge.isEmpty()) version else "$version + Forge $forge"
    }

    private fun cached(url: String, name: String) = Fetcher.cached(url, File(Paths.privateRoot, "java/lists/$name"), FRESH)

    private fun numbers(version: String) = version.split('.').map { it.toIntOrNull() ?: 0 }
    private val newest = Comparator<String> { a, b ->
        val (x, y) = numbers(a) to numbers(b)
        (0 until maxOf(x.size, y.size)).map { y.getOrElse(it) { 0 }.compareTo(x.getOrElse(it) { 0 }) }.firstOrNull { it != 0 } ?: 0
    }

    /** The branches named after a version, the newest first, in what git answers about a repository. */
    internal fun branches(refs: String): List<String> =
        Regex("refs/heads/v(\\d+(?:\\.\\d+)+)(?=\\s|$)").findAll(refs).map { it.groupValues[1] }.distinct().sortedWith(newest).map { "v$it" }.toList()

    internal fun read(list: String): List<Entry> = JSONObject(list).getJSONArray("versions").objects().flatMap { o ->
        val plain = Entry(o.getString("game"), o.getString("version"), o.getString("url"), "")
        val old = o.optString("full")
        // 1.7.10 is the one Minecraft that Nyx was made around Forge for.
        if (old.isNotEmpty()) listOf(plain.copy(url = old, forge = FORGE_1_7_10), plain)
        else listOfNotNull(plain, o.optString("forgeInstall").takeIf { it.isNotEmpty() }?.let { plain.copy(url = it, forge = o.getString("forgeVersion")) })
    }

    private fun all(): List<Entry> {
        val there = runCatching { branches(cached("https://github.com/$REPOSITORY/info/refs?service=git-upload-pack", "nyx-branches.txt")) }.getOrDefault(emptyList())
        for (branch in (there.take(3) + "main" + KNOWN).distinct()) {
            runCatching { read(cached("https://raw.githubusercontent.com/$REPOSITORY/$branch/launcher/index.json", "nyx-$branch.json")) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        throw IOException("Nyx's list of versions could not be read: is there internet?")
    }

    fun games(): Set<String> = all().mapTo(HashSet()) { it.game }

    fun builds(game: String): List<Loaders.Build> = all().filter { it.game == game }.sortedWith(compareBy(newest) { it.version }).map { Loaders.Build(it.name) }

    suspend fun install(game: String, number: String, id: String) {
        val entry = all().firstOrNull { it.game == game && it.name == number } ?: throw IOException("There is no Nyx $number for Minecraft $game")
        Installer.base(game)
        Work.step("Nyx $number")
        val json = JSONObject(Fetcher.text(entry.url))
        listOf("patches", "version", "priority", "jar", "root").forEach(json::remove)
        if (entry.forge.isEmpty()) json.put("inheritsFrom", game)
        else {
            json.put(VersionJson.GAME, game)
            if (entry.forge != FORGE_1_7_10) {
                val forge = "$game-${entry.forge}"
                ForgeInstaller.prepare(game, forge)
                // Without this Nyx would do the same again when the game opens.
                File(JavaFiles.libraries, "net/minecraftforge/forge/$forge/nyx-ready").apply { parentFile?.mkdirs() }.writeText("")
            }
        }
        Installer.write(id, json)
    }
}
