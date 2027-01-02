package com.wanderstest3.pojarush.javaedition

import com.wanderstest3.pojarush.Paths
import java.io.File

/** The picture of each Minecraft, from Mojang's own site: one for all the versions of an update. */
object Art {
    private const val SITE = "https://www.minecraft.net"
    private const val SHOTS = "$SITE/content/dam/minecraftnet/games/minecraft/screenshots/"
    private const val ARCHIVE = "$SITE/content/dam/minecraftnet/archive/"
    private const val NEWS = "$SITE/content/dam/minecraftnet/minecraft/news/"
    private const val ASSETS = "$SITE/content/dam/minecraftnet/article-asset/2026/"

    /** Minecraft as it was in 2009, for what is older than the first update with art of its own. */
    private const val CLASSIC = NEWS + "minecraft-classic/HeaderCLASSIC.jpeg"

    /** The first version of each update and its art, oldest first. */
    private val updates = linkedMapOf(
        "1.9" to SHOTS + "endcity-header.jpg",
        "1.10" to ARCHIVE + "75c575d2f14e72505ca56497be3e3419-meet_the_polar_bear_header.png",
        "1.11" to ARCHIVE + "014615e5c9ff1c31f18a3a6f01e40398-1_11_1_1170x500b.png",
        "1.12" to ARCHIVE + "b1c06cfe1e13734b3da8912f424e75ac-mc112_header.png",
        "1.13" to ARCHIVE + "63193ebe421c30ebffc9a97c47ee5fcb-Header.jpg",
        "1.14" to "$SITE/content/dam/minecraftnet/minecraft/game-updates/village-&-pillage-release/V&P_1170x500.jpg",
        "1.15" to NEWS + "buzzy-bees-now-in-java/Header.jpg",
        "1.16" to "$SITE/content/dam/minecraftnet/games/minecraft/key-art/nether-header.jpg",
        "1.17" to SHOTS + "1-17-release-header.jpg",
        "1.18" to SHOTS + "1-18-release-header.jpg",
        "1.19" to SHOTS + "1-19-release-header.jpg",
        "1.20" to SHOTS + "1_20_header.jpg",
        "1.20.5" to SHOTS + "1.20.5_1170x500.jpg",
        "1.21" to SHOTS + "1.21-1170x500.jpg",
        "1.21.2" to SHOTS + "1.21.2%201170x500.jpg",
        "1.21.4" to SHOTS + "1.21.4_1170x500.jpg",
        "1.21.5" to SHOTS + "1.21.5_1170x500.jpg",
        "1.21.6" to SHOTS + "1.21.6_1170x500.jpg",
        "1.21.9" to SHOTS + "1.21.9_1170x500.jpg",
        "1.21.11" to SHOTS + "1.21.11-header.jpg",
        "26.1" to SHOTS + "26.1_1170x500.jpg",
        "26.2" to ASSETS + "minecraft-26-2/new-article-hero-image.jpg",
        "26.3" to ASSETS + "minecraft-java-edition-26-3/new-article-hero-image.jpg",
        "26.4" to ASSETS + "minecraft-java-edition-26-4/new-article-hero-image.jpg",
    )

    /** `1.21.11` as 1, 21, 11. */
    private fun numbers(release: String) = release.split('.').map { it.toIntOrNull() ?: 0 }

    private fun compare(a: String, b: String): Int {
        val x = numbers(a)
        val y = numbers(b)
        for (i in 0 until maxOf(x.size, y.size)) x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 }).let { if (it != 0) return it }
        return 0
    }

    /** The first version of the update that the release [release] is part of, or null before 1.9. A
     * year's update newer than the ones known here starts with its own first version. */
    internal fun updateOf(release: String): String? {
        val known = updates.keys.lastOrNull { compare(it, release) <= 0 } ?: return null
        val own = release.split('.').take(2).joinToString(".")
        return if (numbers(release)[0] >= 26 && compare(own, updates.keys.last()) > 0) own else known
    }

    /** The release each version belongs to: a snapshot to the one it became. */
    internal fun releases(games: List<Mojang.Game>): Map<String, String> {
        var next = games.firstOrNull { it.kind == Mojang.Kind.RELEASE }?.id ?: return emptyMap()
        return games.associate { game ->
            if (game.kind == Mojang.Kind.RELEASE) next = game.id
            game.id to if (game.kind == Mojang.Kind.OLD) "0" else next
        }
    }

    /** The art of every version of [games], newest first. Asks the site about updates newer than the launcher. */
    fun of(games: List<Mojang.Game>): Map<String, String> {
        val releases = releases(games)
        val found = HashMap<String, String>()
        return games.associate { game ->
            val update = releases[game.id]?.let(::updateOf)
            game.id to if (update == null) CLASSIC else updates[update] ?: found.getOrPut(update) { asked(update) ?: updates.values.last() }
        }
    }

    fun of(release: String): String = updateOf(release)?.let { updates[it] ?: updates.values.last() } ?: CLASSIC

    /** The header of the article about [update]. */
    private fun asked(update: String): String? = runCatching {
        val page = Fetcher.cached("$SITE/en-us/article/minecraft-java-edition-" + update.replace('.', '-'), File(Paths.privateRoot, "java/lists/art-$update.html"), 7 * 24 * 3600_000L)
        Regex("property=\"og:image\" content=\"(https://www\\.minecraft\\.net/[^\"]+)\"").find(page)?.groupValues?.get(1)?.replace("&amp;", "&")
    }.getOrNull()
}
