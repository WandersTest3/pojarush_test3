package com.wanderstest3.pojarush

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The two file moves an update leans on: [Migrations.merge] and the storage-folder rename. */
class MigrationsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun mergeMovesAFolderThatTheTargetDoesNotHaveYet() {
        val from = tmp.newFolder("logs")
        File(from, "latest.log").writeText("hello")
        val to = File(tmp.root, "game/logs")

        Migrations.merge(from, to)

        assertEquals("hello", File(to, "latest.log").readText())
        assertFalse(from.exists())
    }

    @Test
    fun mergeNeverWritesOverAFileThatIsAlreadyThere() {
        val from = tmp.newFolder("logs")
        File(from, "latest.log").writeText("new")
        File(from, "extra.log").writeText("extra")
        val to = tmp.newFolder("game").let { File(it, "logs") }.apply { mkdirs() }
        File(to, "latest.log").writeText("old")

        Migrations.merge(from, to)

        assertEquals("old", File(to, "latest.log").readText())
        assertEquals("extra", File(to, "extra.log").readText())
        assertFalse(from.exists())
    }

    @Test
    fun mergeMovesNestedFolders() {
        val from = tmp.newFolder("controls")
        val nested = File(from, "pvp").apply { mkdirs() }
        File(nested, "layout.json").writeText("{}")
        val to = File(tmp.root, "controls")

        Migrations.merge(from, to)

        assertEquals("{}", File(to, "pvp/layout.json").readText())
        assertFalse(from.exists())
    }

    @Test
    fun mergeLeavesAPlainFileThatIsNotAFolderAlone() {
        val from = File(tmp.root, "sounds.ok").apply { writeText("ok") }
        val to = File(tmp.root, "elsewhere")

        Migrations.merge(from, to)

        assertTrue(from.exists())
        assertFalse(to.exists())
    }

    @Test
    fun mergeIsANoOpWhenThereIsNothingToMove() {
        val from = File(tmp.root, "missing")
        val to = File(tmp.root, "target")

        Migrations.merge(from, to)

        assertFalse(to.exists())
    }

    @Test
    fun renameStorageFolderKeepsThePlayersDataWhenTheFolderWasRenamed() {
        val root = tmp.newFolder("storage")
        val old = File(root, "Pojarush_Test3").apply { mkdirs() }
        File(old, "horizon").apply { mkdirs() }
        File(old, "horizon/saves").apply { mkdirs() }

        assertTrue(renameStorageFolder(root, "Pojarush_Test3", "Peak"))

        assertTrue(File(root, "Peak/horizon/saves").isDirectory)
        assertFalse(old.exists())
    }

    @Test
    fun renameStorageFolderDoesNothingWhenTheNewFolderIsAlreadyThere() {
        val root = tmp.newFolder("storage")
        File(root, "Pojarush_Test3").apply { mkdirs() }
        val new = File(root, "Peak").apply { mkdirs() }
        File(new, "keep.txt").writeText("keep")

        assertFalse(renameStorageFolder(root, "Pojarush_Test3", "Peak"))

        assertEquals("keep", File(new, "keep.txt").readText())
        assertTrue(File(root, "Pojarush_Test3").isDirectory)
    }

    @Test
    fun renameStorageFolderIsFalseWhenThereIsNoOldFolder() {
        val root = tmp.newFolder("storage")

        assertFalse(renameStorageFolder(root, "Pojarush_Test3", "Peak"))
        assertFalse(File(root, "Peak").exists())
    }
}
