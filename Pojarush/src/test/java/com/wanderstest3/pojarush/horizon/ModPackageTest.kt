package com.wanderstest3.pojarush.horizon

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModPackageTest {
    private fun mod(name: String, vararg entries: Pair<String, String>): File {
        val file = File.createTempFile("mod", name).apply { deleteOnExit() }
        ZipOutputStream(file.outputStream()).use { z ->
            entries.forEach { (path, text) ->
                z.putNextEntry(ZipEntry(path))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return file
    }

    @Test
    fun readsAManifest() {
        val info = ModPackage.read(
            mod(
                ".hmod",
                "horizon-mod.toml" to """
                    # A mod
                    api = "0.2"
                    id = "clumps"
                    name = "Clumps \u0026 more"
                    version = "1.4.0"
                    authors = ["One", 'Two']
                    description = ""${'"'}
                    Groups experience orbs.
                    Two lines.""${'"'}
                    capabilities = [
                        "world.read",
                        "net",
                    ]
                    [wasm]
                    module = "mod.wasm"
                    [dependencies]
                    core_lib = "^0.5"
                    extra = { version = ">=1.0", optional = true }
                    only_server = { version = "1", side = "server" }
                """.trimIndent(),
            )
        )!!
        assertEquals("clumps", info.id)
        assertEquals("Clumps & more", info.name)
        assertEquals("1.4.0", info.version)
        assertEquals(ModKind.READY, info.kind)
        assertEquals(listOf("One", "Two"), info.authors)
        assertEquals("Groups experience orbs.\nTwo lines.", info.description.trim())
        assertEquals(listOf("world.read", "net"), info.capabilities)
        assertEquals(listOf("core_lib" to false, "extra" to true), info.dependencies.map { it.id to it.optional })
    }

    @Test
    fun nativeAndOldNativeModsNeedCompiling() {
        assertEquals(ModKind.NATIVE, ModPackage.read(mod(".hmod", "horizon-mod.toml" to "id = \"a_mod\"\nname = \"A\"\nversion = \"1\"\n[native]\n[[native.mixin]]\ntarget = \"x\"\n"))!!.kind)
        assertEquals(ModKind.LEGACY, ModPackage.read(mod(".hnmod", "horizon-native.json" to "{\"id\":\"old_mod\",\"name\":\"Old\",\"version\":\"2.0\"}"))!!.kind)
        assertNull(ModPackage.read(mod(".hmod", "readme.txt" to "no manifest")))
    }

    @Test
    fun aModTheGameRefusesIsOutdatedByItsBytes() {
        val manifest = "horizon-mod.toml" to "id = \"clumps\"\nname = \"Clumps\"\nversion = \"26.3.2\"\n[wasm]\nmodule = \"mod.wasm\"\n"
        val file = mod(".hmod", manifest, "mod.wasm" to "old")
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        val before = ModPackage.outdated
        try {
            ModPackage.outdated = { setOf(digest) }
            assertEquals(ModKind.OUTDATED, ModPackage.read(file)!!.kind)
            assertEquals(ModKind.READY, ModPackage.read(mod(".hmod", manifest, "mod.wasm" to "new"))!!.kind)
        } finally {
            ModPackage.outdated = before
        }
    }

    @Test
    fun versionsAsCargoReadsThem() {
        fun ok(want: String, have: String) = assertTrue("$have fits $want", ModVersions.matches(want, have))
        fun no(want: String, have: String) = assertFalse("$have fits $want", ModVersions.matches(want, have))
        ok("*", "0.0.1")
        ok("^1.2", "1.9.0")
        no("^1.2", "2.0.0")
        no("^1.2", "1.1.9")
        ok("0.5", "0.5.7")
        no("0.5", "0.6.0")
        no("^0.0.3", "0.0.4")
        ok(">=0.2.48, <0.3", "0.2.50")
        no(">=0.2.48, <0.3", "0.3.0")
        ok("~1.2", "1.2.99")
        no("~1.2", "1.3.0")
        ok("=1.0.0", "1.0.0")
        no("=1.0.0", "1.0.1")
        assertTrue(ModVersions.compare("1.0.0-beta.2", "1.0.0-beta.10") < 0)
        assertTrue(ModVersions.compare("1.0.0", "1.0.0-rc.1") > 0)
        assertTrue(ModVersions.compare("1.10.0", "1.9.3") > 0)
    }
}
