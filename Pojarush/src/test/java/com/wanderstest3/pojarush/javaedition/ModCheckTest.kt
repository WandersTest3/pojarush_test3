package com.wanderstest3.pojarush.javaedition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ModCheckTest {
    @get:Rule val folder = TemporaryFolder()

    private fun zip(vararg entries: Pair<String, Any>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content as? ByteArray ?: content.toString().toByteArray())
            }
        }
    }.toByteArray()

    private fun mod(name: String, vararg entries: Pair<String, Any>): ModFile = ModFiles.read(File(folder.root, name).apply { writeBytes(zip(*entries)) })

    private fun toml(id: String, game: String, needs: String = "") =
        "modLoader=\"javafml\"\n[[mods]]\nmodId=\"$id\"\nversion=\"1\"\ndisplayName=\"$id\"\n" +
            "[[dependencies.$id]]\nmodId=\"minecraft\"\ntype=\"required\"\nversionRange=\"$game\"\n" +
            (if (needs.isEmpty()) "" else "[[dependencies.$id]]\nmodId=\"$needs\"\ntype=\"required\"\nversionRange=\"*\"\n")

    @Test fun `a box of jars is for what its jars are for`() {
        val inner = zip("META-INF/neoforge.mods.toml" to toml("library", "[1.21.1]"))
        val box = mod(
            "library-standalone.jar", "mcmod.info" to "[{\"modid\":\"library\"}]", "META-INF/jarjar/library.jar" to inner,
            "META-INF/jarjar/metadata.json" to "{\"jars\":[{\"path\":\"META-INF/jarjar/library.jar\"}]}",
        )
        assertEquals(setOf(Loader.NEOFORGE), box.loaders)
        val user = mod("user.jar", "META-INF/neoforge.mods.toml" to toml("user", "[1.21.1]", needs = "library"))
        assertEquals(emptyList<ModCheck.Issue>(), ModCheck.check(Loader.NEOFORGE, "1.21.1", listOf(box, user)))
        assertEquals(listOf(ModCheck.Kind.MISSING), ModCheck.check(Loader.NEOFORGE, "1.21.1", listOf(user)).map { it.kind })
    }

    @Test fun `the versions Forge and NeoForge take too`() {
        val neo = mod("neo.jar", "META-INF/neoforge.mods.toml" to toml("neo", "[1.21, 1.21.1)"))
        assertTrue(ModCheck.check(Loader.NEOFORGE, "1.21.1", listOf(neo)).isEmpty())
        assertEquals(listOf(ModCheck.Kind.GAME), ModCheck.check(Loader.NEOFORGE, "1.21.4", listOf(neo)).map { it.kind })
        val forge = mod("forge.jar", "META-INF/mods.toml" to toml("forge_mod", "[1.16.3,1.16.4]"))
        assertTrue(ModCheck.check(Loader.FORGE, "1.16.5", listOf(forge)).isEmpty())
        assertFalse(ModCheck.check(Loader.FORGE, "1.20.1", listOf(forge)).isEmpty())
    }

    @Test fun `a mod of another loader is told`() {
        val fabric = mod("fabric.jar", "fabric.mod.json" to "{\"id\":\"one\",\"version\":\"1\",\"depends\":{\"minecraft\":\"~1.21\"}}")
        assertEquals(listOf(ModCheck.Kind.LOADER), ModCheck.check(Loader.FORGE, "1.21.1", listOf(fabric)).map { it.kind })
        assertTrue(ModCheck.check(Loader.QUILT, "1.21.1", listOf(fabric)).isEmpty())
    }

    @Test fun `until 1_12 Forge read only mcmod_info`() {
        val both = mod("both.jar", "mcmod.info" to "[{\"modid\":\"both\",\"mcversion\":\"1.8-1.12.2\"}]", "META-INF/mods.toml" to toml("both", "[1.16.5]", needs = "other"))
        assertTrue(ModCheck.check(Loader.FORGE, "1.12.2", listOf(both)).isEmpty())
        assertTrue(ModCheck.check(Loader.FORGE, "1.10.2", listOf(both)).isEmpty())
        assertEquals(listOf(ModCheck.Kind.GAME), ModCheck.check(Loader.FORGE, "1.7.10", listOf(both)).map { it.kind })
        val old = mod("old.jar", "mcmod.info" to "[{\"modid\":\"old\"}]")
        assertTrue(ModCheck.check(Loader.FORGE, "1.12.2", listOf(old)).isEmpty())
        assertEquals(listOf(ModCheck.Kind.GAME), ModCheck.check(Loader.FORGE, "1.16.5", listOf(old)).map { it.kind })
    }

    @Test fun `what starts before the mods is known by its services`() {
        val universal = mod(
            "universal.jar", "fabric.mod.json" to "{\"id\":\"universal\",\"version\":\"1\"}", "META-INF/services/cpw.mods.modlauncher.api.ITransformationService" to "a.B",
            "META-INF/MANIFEST.MF" to "Manifest-Version: 1.0\r\nFMLCorePlugin: a.C\r\n\r\n",
        )
        for ((loader, game) in listOf(Loader.FABRIC to "1.21.1", Loader.FORGE to "1.12.2", Loader.FORGE to "1.20.1", Loader.NEOFORGE to "1.21.1")) {
            assertTrue("$loader $game", ModCheck.check(loader, game, listOf(universal)).isEmpty())
        }
    }

    @Test fun `a mod that breaks the game on phones is told`() {
        val ixeris = mod("ixeris.jar", "fabric.mod.json" to "{\"id\":\"ixeris\",\"version\":\"4\"}")
        assertEquals(listOf(ModCheck.Kind.PHONE), ModCheck.check(Loader.FABRIC, "1.21.11", listOf(ixeris)).map { it.kind })
    }

    @Test fun `Nyx runs Fabric's and Forge's mods, together where it can`() {
        fun fabric(id: String, needs: String = "") = mod("$id.jar", "fabric.mod.json" to "{\"id\":\"$id\",\"version\":\"1\",\"depends\":{\"minecraft\":\"*\"$needs}}")
        fun forge(id: String, game: String) = mod("$id.jar", "META-INF/mods.toml" to toml(id, "[$game]"))
        val plain = fabric("plain")
        val api = fabric("api_user", ",\"fabric-api\":\"*\"")
        assertFalse(Nyx.wantsForge(listOf(plain, api)))
        val old = forge("old", "1.20.1")
        assertTrue(Nyx.wantsForge(listOf(plain, old)))
        assertEquals(listOf(ModCheck.Kind.MIXED to "plain"), ModCheck.mixed("1.20.1", listOf(plain, old), false).map { it.kind to it.mod.id })
        assertEquals(listOf(ModCheck.Kind.MIXED to "old"), ModCheck.mixed("1.20.1", listOf(plain, fabric("other"), old), false).map { it.kind to it.mod.id })
        assertEquals(listOf(ModCheck.Kind.MIXED to "api_user"), ModCheck.mixed("1.21.1", listOf(plain, api, forge("new", "1.21.1")), true).map { it.kind to it.mod.id })
        assertEquals(emptyList<ModCheck.Issue>(), ModCheck.mixed("1.20.1", listOf(old), false))
    }

    @Test fun `Nyx's list has one entry of each number, whatever Forge comes with it`() {
        val list = Nyx.read("""{"versions":[{"game":"1.21.1","version":"0.0.21","url":"a","forgeInstall":"b","forgeVersion":"52","forgeFabric":true},{"game":"1.8.9","version":"0.0.21","url":"c"}]}""")
        assertEquals(listOf("" to false, "52" to true), list.filter { it.game == "1.21.1" }.map { it.forge to it.both })
        assertEquals(1, list.count { it.game == "1.8.9" })
    }
}
