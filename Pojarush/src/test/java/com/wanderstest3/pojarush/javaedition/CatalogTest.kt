package com.wanderstest3.pojarush.javaedition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogTest {
    private fun game(id: String, kind: Mojang.Kind, time: String = "") = Mojang.Game(id, kind, "", "", time)

    @Test
    fun eachUpdateHasOnePicture() {
        assertEquals("1.20", Art.updateOf("1.20.4"))
        assertEquals("1.20.5", Art.updateOf("1.20.6"))
        assertEquals("1.21", Art.updateOf("1.21.1"))
        assertEquals("1.21.2", Art.updateOf("1.21.3"))
        assertEquals("1.21.9", Art.updateOf("1.21.10"))
        assertEquals("1.21.11", Art.updateOf("1.21.11"))
        assertEquals("1.13", Art.updateOf("1.13.2"))
        assertEquals("26.1", Art.updateOf("26.1.2"))
        assertEquals("26.4", Art.updateOf("26.4.1"))
        assertEquals("27.1", Art.updateOf("27.1.1"))
        assertNull(Art.updateOf("1.8.9"))
    }

    @Test
    fun aSnapshotHasThePictureOfWhatItBecame() {
        val games = listOf(
            game("27w01a", Mojang.Kind.SNAPSHOT), game("26.4.1", Mojang.Kind.RELEASE), game("1.21.1", Mojang.Kind.RELEASE), game("1.21.1-rc1", Mojang.Kind.SNAPSHOT),
            game("1.21", Mojang.Kind.RELEASE), game("24w20a", Mojang.Kind.SNAPSHOT), game("1.20.6", Mojang.Kind.RELEASE), game("b1.7.3", Mojang.Kind.OLD),
        )
        val releases = Art.releases(games)
        assertEquals("26.4.1", releases["27w01a"])
        assertEquals("1.21.1", releases["1.21.1-rc1"])
        assertEquals("1.21", releases["24w20a"])
        assertEquals("0", releases["b1.7.3"])
    }

    @Test
    fun jokesAreThoseOfAprilFirst() {
        assertTrue(Mojang.isJoke(game("26w14a", Mojang.Kind.SNAPSHOT, "2026-04-01T12:13:30+00:00")))
        assertTrue(Mojang.isJoke(game("1.RV-Pre1", Mojang.Kind.SNAPSHOT, "2016-03-31T16:18:53+00:00")))
        assertFalse(Mojang.isJoke(game("26.1.1", Mojang.Kind.RELEASE, "2026-04-01T09:00:00+00:00")))
        assertFalse(Mojang.isJoke(game("22w13a", Mojang.Kind.SNAPSHOT, "2022-03-31T14:51:31+00:00")))
    }

    @Test
    fun musicIsKnownInEveryList() {
        for (name in listOf("minecraft/sounds/music/game/calm1.ogg", "minecraft/sounds/records/cat.ogg", "music/calm1.ogg", "newmusic/hal1.ogg", "records/13.ogg")) assertTrue(name, Installer.isMusic(name))
        for (name in listOf("minecraft/sounds.json", "minecraft/sounds/note/harp.ogg", "minecraft/sounds/block/jukebox/a.ogg", "sound3/mob/a.ogg")) assertFalse(name, Installer.isMusic(name))
    }

    @Test
    fun worldsOfAZip() {
        assertEquals(listOf("My World/" to "My World"), Imports.worldsIn(listOf("My World/level.dat", "My World/region/r.0.0.mca", "My World/backup/level.dat"), "file"))
        assertEquals(listOf("" to "file"), Imports.worldsIn(listOf("level.dat", "region/r.0.0.mca", "data/a.dat"), "file"))
        assertEquals(listOf("a/" to "a", "b/" to "b"), Imports.worldsIn(listOf("a/level.dat", "b/level.dat"), "file"))
    }
}
