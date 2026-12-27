package com.wanderstest3.pojarush.javaedition

import com.wanderstest3.pojarush.Paths
import org.json.JSONObject
import java.io.File

/** Minecraft's versions as Mojang lists them. */
object Mojang {
    private const val MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    const val RESOURCES = "https://resources.download.minecraft.net/"
    const val LIBRARIES = "https://libraries.minecraft.net/"

    enum class Kind { RELEASE, SNAPSHOT, OLD }

    data class Game(val id: String, val kind: Kind, val url: String, val sha1: String, val time: String) {
        val day: String get() = time.take(10)
    }

    private val folder: File get() = File(Paths.privateRoot, "java/lists")
    @Volatile private var known: List<Game> = emptyList()

    /** Newest first. */
    fun games(): List<Game> {
        known = read(Fetcher.cached(MANIFEST, File(folder, "versions.json")))
        return known
    }

    private fun read(text: String): List<Game> {
        val list = JSONObject(text).getJSONArray("versions")
        return (0 until list.length()).map { i ->
            val v = list.getJSONObject(i)
            val kind = when (v.getString("type")) {
                "release" -> Kind.RELEASE
                "snapshot" -> Kind.SNAPSHOT
                else -> Kind.OLD
            }
            Game(v.getString("id"), kind, v.getString("url"), v.getString("sha1"), v.optString("releaseTime"))
        }
    }

    private fun order(): Map<String, Int> {
        val list = known.ifEmpty { runCatching { games() }.getOrDefault(emptyList()) }
        return list.withIndex().associate { (i, g) -> g.id to list.size - i }
    }

    /** Compares two versions by when they came out, or by their numbers when one isn't listed. */
    fun compare(a: String, b: String): Int {
        if (a == b) return 0
        val order = order()
        val x = order[a]
        val y = order[b]
        if (x != null && y != null) return x.compareTo(y)
        return numbers(a).zip(numbers(b)).firstOrNull { (p, q) -> p != q }?.let { (p, q) -> p.compareTo(q) }
            ?: numbers(a).size.compareTo(numbers(b).size)
    }

    private fun numbers(version: String): List<Int> =
        Regex("\\d+").findAll(version.substringBefore('-')).map { it.value.toInt() }.toList()

    /** What Mojang lists as [id], when the list is at hand. */
    fun find(id: String): Game? = listed().firstOrNull { it.id == id }

    private fun listed(): List<Game> = known.ifEmpty { runCatching { read(File(folder, "versions.json").readText()) }.getOrDefault(emptyList()) }

    /** Snapshots made as a joke for April's first. One came out a day early and is known by its name. */
    fun isJoke(game: Game): Boolean = game.kind == Kind.SNAPSHOT && (game.time.startsWith("04-01", 5) || game.id == "1.RV-Pre1")

    /** Downloads [game]'s version file and gives it. */
    fun versionFile(game: String): JSONObject {
        val file = File(JavaFiles.versions, "$game/$game.json")
        val entry = (known.ifEmpty { games() }).firstOrNull { it.id == game }
        if (entry != null && !Fetcher.isRight(file, entry.sha1, 0)) Fetcher.one(Fetch(entry.url, file, entry.sha1))
        if (!file.isFile) throw java.io.IOException("Mojang has no Minecraft $game")
        return JSONObject(file.readText())
    }
}
