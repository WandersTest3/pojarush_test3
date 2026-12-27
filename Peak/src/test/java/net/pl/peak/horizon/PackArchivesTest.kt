package net.pl.peak.horizon

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class PackArchivesTest {
    private fun archive(root: File, name: String = "pack.zip", vararg files: Pair<String, String>): File =
        File(root, name).also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                files.forEach { (path, text) ->
                    zip.putNextEntry(ZipEntry(path)); zip.write(text.toByteArray()); zip.closeEntry()
                }
            }
        }

    private fun temporary(body: (File) -> Unit) {
        val root = Files.createTempDirectory("peak-pack-test").toFile()
        try { body(root) } finally { root.deleteRecursively() }
    }

    @Test fun keepsArchiveExtensionWhenLongDownloadNamesAreTruncated() {
        val name = PackArchives.safeName("a".repeat(140) + ".ZIP")
        assertEquals(96, name.length)
        assertTrue(name.endsWith(".zip"))
        assertEquals("Textures + Flowers.zip", PackArchives.safeName("Textures%20+%20Flowers.zip"))
        assertEquals("pack.zip", PackArchives.safeName("...pack.zip"))
    }

    @Test fun discoversDeeplyWrappedResourcePacksAndIgnoresMacMetadata() = temporary { root ->
        val file = archive(root, "resource.zip",
            "download/release/pack.mcmeta" to "\uFEFF{\"pack\":{\"pack_format\":34,\"description\":\"Test\"}} // signed",
            "download/release/assets/minecraft/test.txt" to "texture",
            "__MACOSX/pack.mcmeta" to "junk")
        val layout = PackArchives.inspect(PackKind.RESOURCE, file)
        assertEquals("download/release/", layout.prefix)
        val out = File(root, "installed")
        PackArchives.extract(file, layout.prefix, out)
        assertTrue(File(out, "pack.mcmeta").isFile)
        assertTrue(File(out, "assets/minecraft/test.txt").isFile)
    }

    @Test fun invalidMetadataDoesNotCountAsAnInstalledResourcePack() = temporary { root ->
        val file = archive(root, "bad.zip", "pack.mcmeta" to "{}")
        assertThrows(IOException::class.java) { PackArchives.inspect(PackKind.RESOURCE, file) }
    }

    @Test fun doesNotGuessBetweenTwoUnrelatedPacks() = temporary { root ->
        val meta = "{\"pack\":{\"description\":\"test\"}}"
        val file = archive(root, "multiple.zip", "one/pack.mcmeta" to meta, "two/pack.mcmeta" to meta)
        assertThrows(IOException::class.java) { PackArchives.inspect(PackKind.RESOURCE, file) }
    }

    @Test fun discoversClassicAndNativeShaderLayouts() = temporary { root ->
        val classic = archive(root, "classic.zip", "wrapper/release/shaders/final.fsh" to "void main() {}")
        assertEquals(PackArchives.Layout("wrapper/release/", false), PackArchives.inspect(PackKind.SHADER, classic))
        val native = archive(root, "native.zip", "horizon-shaders.toml" to "id = \"test_shader\"\n")
        assertEquals(PackArchives.Layout("", true), PackArchives.inspect(PackKind.SHADER, native))
        assertEquals("horizon:test_shader", PackArchives.shaderKey(native))
        val repaired = PackArchives.repairFilename(PackKind.SHADER, native)!!
        assertEquals("native.hshader", repaired.name)
        assertEquals("horizon:test_shader", PackArchives.shaderKey(repaired))
    }

    @Test fun repairsPreviouslyTruncatedResourcePackNamesWithoutOverwriting() = temporary { root ->
        val file = archive(root, "x".repeat(96), "pack.mcmeta" to "{\"pack\":{\"description\":\"Test\"}}")
        val repaired = PackArchives.repairFilename(PackKind.RESOURCE, file)!!
        assertTrue(repaired.name.endsWith(".zip"))
        assertFalse(file.exists())
        assertEquals(96, repaired.name.length)
        val second = archive(root, "x".repeat(96), "pack.mcmeta" to "{\"pack\":{\"description\":\"Test\"}}")
        assertNull(PackArchives.repairFilename(PackKind.RESOURCE, second))
        assertTrue(second.exists())
    }

    @Test fun rejectsTraversalAndRemovesPartiallyExtractedFiles() = temporary { root ->
        val zip = archive(root, "traversal.zip", "wrapper/ok.txt" to "ok", "wrapper/../../escape.txt" to "bad")
        val out = File(root, "out")
        assertThrows(IOException::class.java) { PackArchives.extract(zip, "wrapper/", out) }
        assertFalse(out.exists())
        assertFalse(File(root.parentFile, "escape.txt").exists())
    }

    @Test fun uncappedOptionsKeepPackSelectionsAndReplaceOnlyFrameSettings() {
        val selected = "resourcePacks:[\"vanilla\",\"file/flowers.zip\"]"
        val lines = listOf("maxFps:60", "enableVsync:true", selected, "renderDistance:8", "maxFps:120")
        val updated = GameDefaults.uncappedOptions(lines)
        assertEquals(1, updated.count { it.startsWith("maxFps:") })
        assertTrue("maxFps:260" in updated)
        assertTrue("enableVsync:false" in updated)
        assertTrue(selected in updated)
        assertTrue("renderDistance:8" in updated)
    }
}
