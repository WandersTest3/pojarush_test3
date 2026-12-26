package com.wanderstest3.pojarush.javaedition

import com.wanderstest3.pojarush.Paths
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** The mod loaders' versions, from each one's own list. */
object Loaders {
    data class Build(val version: String, val stable: Boolean = true)

    private const val FABRIC = "https://meta.fabricmc.net/v2"
    private const val QUILT = "https://meta.quiltmc.org/v3"
    const val FORGE_MAVEN = "https://maven.minecraftforge.net/"
    const val NEOFORGE_MAVEN = "https://maven.neoforged.net/releases/"
    private const val NYX = "https://raw.githubusercontent.com/WandersTest3/Nyx-Loader/main/maven/"
    /** The only Minecraft Nyx is for until it says otherwise. */
    private const val NYX_GAME = "1.7.10"

    private fun list(name: String, url: String) = Fetcher.cached(url, File(Paths.privateRoot, "java/lists/$name.json"), 30 * 60_000L)

    /** The Minecrafts [loader] has a version for, or null when it isn't known. */
    fun games(loader: Loader): Set<String>? = when (loader) {
        Loader.VANILLA -> null
        Loader.FABRIC, Loader.QUILT -> {
            val fabric = loader == Loader.FABRIC
            val array = JSONArray(list("${loader.id}-games", (if (fabric) FABRIC else QUILT) + "/versions/game"))
            (0 until array.length()).map { array.getJSONObject(it).getString("version") }.toSet()
        }
        Loader.FORGE -> forge().keys.filter { Mojang.compare(it, "1.5.2") >= 0 }.map(::plain).toSet()
        Loader.NEOFORGE -> neoforge().map { gameOf(it) }.toSet() + "1.20.1"
        Loader.OPTIFINE -> OptiFine.all().map { it.game }.toSet()
        Loader.NYX -> setOf(NYX_GAME)
    }

    /** Forge writes `1.4.0` and `1.7.10_pre4`. */
    private fun plain(game: String) = if (game.endsWith(".0") && game.count { it == '.' } == 2) game.removeSuffix(".0") else game.replace("_pre", "-pre")

    /** [loader]'s versions for [game], newest first. */
    fun builds(loader: Loader, game: String): List<Build> = when (loader) {
        Loader.VANILLA -> emptyList()
        Loader.FABRIC, Loader.QUILT -> {
            val fabric = loader == Loader.FABRIC
            val array = JSONArray(Fetcher.text((if (fabric) FABRIC else QUILT) + "/versions/loader/" + java.net.URLEncoder.encode(game, "UTF-8").replace("+", "%20")))
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i).getJSONObject("loader")
                val version = o.getString("version")
                Build(version, o.optBoolean("stable", "beta" !in version && "alpha" !in version))
            }
        }
        Loader.FORGE -> {
            val best = runCatching { JSONObject(list("forge-promotions", "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json")).getJSONObject("promos").optString("$game-recommended") }.getOrDefault("")
            forge().filterKeys { plain(it) == game }.values.flatten().reversed().map { full ->
                Build(full, best.isNotEmpty() && best in full)
            }
        }
        Loader.NEOFORGE -> {
            val versions = if (game == "1.20.1") old() else neoforge().filter { gameOf(it) == game }
            versions.reversed().map { Build(it, "beta" !in it && "alpha" !in it) }
        }
        Loader.OPTIFINE -> OptiFine.all().filter { it.game == game }.map { Build(it.file, !it.preview) }
        Loader.NYX -> if (game == NYX_GAME) nyxVersions().map { Build(it) } else emptyList()
    }

    private fun forge(): Map<String, List<String>> {
        val json = JSONObject(list("forge", "https://files.minecraftforge.net/net/minecraftforge/forge/maven-metadata.json"))
        return json.keys().asSequence().associateWith { key -> json.getJSONArray(key).let { a -> (0 until a.length()).map(a::getString) } }
    }

    private fun strings(text: String): List<String> = JSONObject(text).getJSONArray("versions").let { a -> (0 until a.length()).map(a::getString) }
    private fun neoforge() = strings(list("neoforge", "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge"))
    /** NeoForge's first versions, for 1.20.1, kept Forge's name. */
    private fun old() = strings(list("neoforge-old", "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/forge")).filter { it.startsWith("1.20.1-") }

    /** The Minecraft a NeoForge version is for: `21.1.99` is for 1.21.1, `26.4.1.5-beta` for 26.4.1. */
    internal fun gameOf(version: String): String {
        val parts = version.substringBefore('-').split('.')
        if (parts[0] == "0") return parts.getOrElse(1) { "" }
        val major = parts[0].toIntOrNull() ?: return version
        if (major < 25) return "1.$major" + parts.getOrNull(1)?.takeIf { it != "0" }?.let { ".$it" }.orEmpty()
        val game = parts.take(3).joinToString(".").removeSuffix(".0")
        return version.substringAfter('+', "").takeIf { it.isNotEmpty() }?.let { "$game-$it" } ?: game
    }

    private fun nyxVersions(): List<String> = runCatching {
        val array = JSONArray(list("nyx", "https://api.github.com/repos/WandersTest3/Nyx-Loader/contents/maven/dev/nyx/nyx-loader"))
        (0 until array.length()).map { array.getJSONObject(it) }.filter { it.optString("type") == "dir" }.map { it.getString("name") }.reversed()
    }.getOrDefault(emptyList()).ifEmpty { listOf("0.0.2") }

    suspend fun fabricLike(loader: Loader, game: String, number: String, id: String) {
        Installer.base(game)
        Work.step("${loader.title} $number")
        val base = if (loader == Loader.FABRIC) FABRIC else QUILT
        val profile = JSONObject(Fetcher.text("$base/versions/loader/$game/$number/profile/json"))
        Installer.write(id, profile.put("inheritsFrom", game))
    }

    suspend fun nyx(game: String, number: String, id: String) {
        if (game != NYX_GAME) throw IOException("Nyx $number is for Minecraft $NYX_GAME")
        Installer.base(game)
        Work.step("Nyx $number")
        val base = VersionJson.read(game)
        fun library(name: String, url: String, sha1: String = "", size: Long = 0) = JSONObject().put("name", name).put(
            "downloads", JSONObject().put("artifact", JSONObject().put("path", VersionJson.path(name)).put("url", url + VersionJson.path(name)).put("sha1", sha1).put("size", size)),
        )
        val libraries = JSONArray()
            .put(library("net.minecraft:launchwrapper:1.12", Mojang.LIBRARIES, "111e7bea9c968cdb3d06ef4632bf7ff0824d0f36", 32999))
            .put(library("org.ow2.asm:asm-all:5.0.3", "https://repo1.maven.org/maven2/", "4333508b8dd8ee72aa4e39afa713b3a74579b773", 241639))
            .put(library("dev.nyx:nyx-loader:$number", NYX))
        Installer.write(
            id,
            JSONObject().put("inheritsFrom", game).put("type", "release").put("mainClass", "net.minecraft.launchwrapper.Launch")
                .put("minecraftArguments", base.gameArguments.joinToString(" ") + " --tweakClass dev.nyx.loader.NyxTweaker").put("libraries", libraries),
        )
    }
}
