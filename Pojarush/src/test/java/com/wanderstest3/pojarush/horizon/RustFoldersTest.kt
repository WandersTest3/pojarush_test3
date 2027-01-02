package com.wanderstest3.pojarush.horizon

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

class RustFoldersTest {
    @get:Rule val temporary = TemporaryFolder()
    private val root get() = temporary.root
    private val old = RustVersion.V26_3
    private val now = RustVersion.V26_4_1

    private fun file(path: String, text: String = path) = File(root, path).apply { parentFile!!.mkdirs() }.writeText(text)

    /** A world as far as the launcher looks into one. */
    private fun world(path: String, game: String) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(bytes)).use { out ->
            fun tag(type: Int, name: String) {
                out.writeByte(type)
                out.writeUTF(name)
            }
            tag(10, "")
            tag(10, "Data")
            tag(10, "Version")
            tag(8, "Name")
            out.writeUTF(game)
            repeat(3) { out.writeByte(0) }
        }
        File(root, "$path/level.dat").apply { parentFile!!.mkdirs() }.writeBytes(bytes.toByteArray())
    }

    private fun files(folder: String) = File(root, folder).walk().filter { it.isFile }.map { it.relativeTo(File(root, folder)).path }.sorted().toList()
    private fun list(folder: String) = File(root, "$folder/horizon-mods.txt").takeIf { it.isFile }?.readText()

    @Before fun shared() {
        file("game/options.txt")
        file("game/resourcepacks/pack.zip")
        file("game/mods/new.hmod")
        file("game/mods-26.3/old.hmod")
        file("game/logs/latest.log")
        world("game/saves/Old", "26.3")
        world("game/saves/New", "26.4.1")
    }

    @Test fun eachGetsItsOwn() {
        file("game/horizon-mods.txt", "new")
        file("game/horizon-mods-26.3.txt", "old")
        RustFolders.split(root, now, listOf(old, now))
        assertEquals(listOf("horizon-mods.txt", "logs/latest.log", "mods/new.hmod", "options.txt", "resourcepacks/pack.zip", "saves/New/level.dat", "saves/Old/level.dat"), files("game"))
        assertEquals(listOf("horizon-mods.txt", "mods/old.hmod", "options.txt", "resourcepacks/pack.zip", "saves/Old/level.dat"), files("game-26.3"))
        assertEquals("new" to "old", list("game") to list("game-26.3"))
    }

    @Test fun theListInUseWasTheChosenOnes() {
        file("game/horizon-mods.txt", "old")
        RustFolders.split(root, old, listOf(old, now))
        assertEquals(null to "old", list("game") to list("game-26.3"))
    }

    @Test fun whoOnlyPlayedTheOldOneKeepsEverythingInIt() {
        file("game/horizon-mods.txt", "old")
        RustFolders.split(root, old, listOf(old))
        assertEquals(listOf("mods/new.hmod"), files("game"))
        assertEquals(
            listOf("horizon-mods.txt", "logs/latest.log", "mods/old.hmod", "options.txt", "resourcepacks/pack.zip", "saves/New/level.dat", "saves/Old/level.dat"),
            files("game-26.3"),
        )
        assertEquals("old", list("game-26.3"))
    }

    @Test fun beforeThereWereTwoTheModsWereTheOldOnes() {
        File(root, "game/mods-26.3").deleteRecursively()
        file("game/horizon-mods.txt", "old")
        RustFolders.split(root, old, listOf(old))
        assertEquals(emptyList<String>(), files("game"))
        assertEquals(
            listOf("horizon-mods.txt", "logs/latest.log", "mods/new.hmod", "options.txt", "resourcepacks/pack.zip", "saves/New/level.dat", "saves/Old/level.dat"),
            files("game-26.3"),
        )
        assertEquals("old", list("game-26.3"))
    }

    @Test fun whatWasInTheOneFolderIsForBoth() {
        File(root, "game/mods-26.3").deleteRecursively()
        RustFolders.split(root, now, listOf(old, now))
        assertEquals(listOf("mods/new.hmod"), files("game").filter { it.startsWith("mods") })
        assertEquals(listOf("mods/new.hmod"), files("game-26.3").filter { it.startsWith("mods") })
    }

    /** What 3.0.6 left. */
    private fun left(vararg mods: String) {
        File(root, "game").deleteRecursively()
        for (id in mods) {
            file("game/mods/$id/horizon-mod.toml", "id = \"$id\"")
            File(root, "game/mods/$id").setLastModified(1_000_000)
        }
        file(".pojarush-folders", "1")
        File(root, ".pojarush-folders").setLastModified(2_000_000)
        file("game-26.3/horizon-mods.txt", "mod.first:true\n")
    }

    @Test fun whoLostTheModsHasThemBack() {
        left("first", "second")
        file("game/mods/after.hmod")
        RustFolders.split(root, old, listOf(old))
        assertEquals(listOf("mods/after.hmod"), files("game"))
        assertEquals(listOf("horizon-mods.txt", "mods/first/horizon-mod.toml", "mods/second/horizon-mod.toml"), files("game-26.3"))
        file("game/mods/later.hmod")
        RustFolders.split(root, old, listOf(old))
        assertEquals(listOf("mods/after.hmod", "mods/later.hmod"), files("game"))
    }

    @Test fun withBothInUseOnlyTheListedOnesComeBack() {
        left("first", "second")
        RustFolders.split(root, old, listOf(old, now))
        assertEquals(2, files("game").size)
        assertEquals(listOf("horizon-mods.txt", "mods/first/horizon-mod.toml"), files("game-26.3"))
    }

    @Test fun whoNeverPlayedTheOldOneIsLeftAlone() {
        File(root, "game/mods-26.3").deleteRecursively()
        val before = files("game")
        RustFolders.split(root, now, listOf(now))
        assertEquals(before to false, files("game") to File(root, "game-26.3").exists())
    }

    @Test fun oneLeftHalfwayGoesOn() {
        file("game/horizon-mods.txt", "new")
        file("game/horizon-mods-26.3.txt", "old")
        file(".game-26.3/options.txt", "half")
        file("game-26.3/mods/another.hmod")
        RustFolders.split(root, now, listOf(old, now))
        assertEquals(listOf("horizon-mods.txt", "mods/another.hmod", "mods/old.hmod", "options.txt", "resourcepacks/pack.zip", "saves/Old/level.dat"), files("game-26.3"))
        assertEquals("game/options.txt", File(root, "game-26.3/options.txt").readText())
        assertEquals(false, File(root, ".game-26.3").exists())
    }

    @Test fun theNewestsFolderHasItsVersionsName() {
        RustFolders.split(root, now, listOf(old, now))
        val before = files("game")
        RustFolders.name(root)
        assertEquals(before to false, files("game-26.4.1") to File(root, "game").exists())
        // Left by something that still writes to the old one: nothing is lost and nothing is written over.
        file("game/options.txt", "other")
        file("game/mods/late.hmod")
        RustFolders.name(root)
        assertEquals((before + "mods/late.hmod").sorted() to false, files("game-26.4.1") to File(root, "game").exists())
        assertEquals("game/options.txt", File(root, "game-26.4.1/options.txt").readText())
    }

    @Test fun itIsDoneOnce() {
        RustFolders.split(root, now, listOf(old, now))
        File(root, "game-26.3").deleteRecursively()
        file("game/mods-26.3/old.hmod")
        RustFolders.split(root, now, listOf(old, now))
        assertEquals(false, File(root, "game-26.3").exists())
    }
}
