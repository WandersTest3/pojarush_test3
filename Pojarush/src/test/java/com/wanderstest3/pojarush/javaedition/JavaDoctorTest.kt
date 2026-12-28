package com.wanderstest3.pojarush.javaedition

import com.wanderstest3.pojarush.javaedition.JavaDoctor.Cause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** With what the loaders really wrote (Fabric Loader 0.20.1, Quilt Loader 0.20.0-beta.9). */
class JavaDoctorTest {
    @get:Rule val folder = TemporaryFolder()

    private fun mod(id: String, name: String, version: String = "1.0.0", vararg files: String, more: String = ""): ModFile {
        val file = File(folder.root, "$id.jar")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("fabric.mod.json"))
            zip.write("{\"schemaVersion\":1,\"id\":\"$id\",\"name\":\"$name\",\"version\":\"$version\"$more}".toByteArray())
            files.forEach { zip.putNextEntry(ZipEntry(it)) }
        }
        return ModFiles.read(file)
    }

    private fun said(text: String, vararg mods: ModFile) = JavaDoctor.loader(text, mods.toList()).map { listOf(it.kind.name, it.mod.name, it.detail, it.wanted, it.present) }

    @Test fun `Fabric says which mod is missing`() {
        val text = "net.fabricmc.loader.impl.FormattedException: Some of your mods are incompatible with the game or each other!\n" +
            "A potential solution has been determined, this may resolve your problem:\n\t - Install sodium, any 0.8.x version.\nMore details:\n" +
            "\t - Mod 'Iris' (iris) 1.8.14-beta.1+mc1.21.1 requires any 0.8.x version of sodium, which is missing!\n\tat net.fabricmc.loader"
        assertEquals(listOf(listOf("MISSING", "Iris", "sodium", "0.8.x", "")), said(text, mod("iris", "Iris")))
        assertEquals(listOf(listOf("MISSING", "Iris", "sodium", "0.8.x", "")), said(text))
    }

    @Test fun `Fabric says which versions don't go together`() {
        val text = """
            	 - Mod 'Iris' (iris) 1.8.14-beta.1+mc1.21.1 requires any 0.8.x version of mod 'Sodium' (sodium), but only the wrong version is present: 0.6.3+mc1.21.1!
            	 - Mod 'Sodium' (sodium) 0.5.13+mc1.20.1 requires version 1.20.1 of 'Minecraft' (minecraft), but only the wrong version is present: 1.21.1!
            	 - Mod 'Aaa Mod' (aaa) 1.0.0 requires version 25 or later of 'OpenJDK 64-Bit Server VM' (java), but only the wrong version is present: 21!
            	 - Mod 'Aaa Mod' (aaa) 1.0.0 requires version 99 or later of mod 'Fabric Loader' (fabricloader), but only the wrong version is present: 0.20.1!
            	 - Mod 'Aaa Mod' (aaa) 1.0.0 requires any version of fabric-api, which is missing!
            	 - Mod 'Aaa Mod' (aaa) 1.0.0 requires any version between 2.0 (inclusive) and 3 (exclusive) of mod 'Bbb Mod' (bbb), but only the wrong version is present: 1.0.0!
            	 - Mod 'Aaa Mod' (aaa) 1.0.0 is incompatible with any version before 2 of mod 'Ccc Mod' (ccc), yet a conflicting version is present: 1.0.0!
            	 - Mod 'Bbb Mod' (bbb) 1.0.0 is incompatible with any version of mod 'Ccc Mod' (ccc), yet a conflicting version is present: 1.0.0!
        """.trimIndent()
        assertEquals(
            listOf(
                listOf("VERSION", "Iris", "Sodium", "0.8.x", "0.6.3+mc1.21.1"),
                listOf("GAME", "Sodium", "1.20.1", "1.20.1", "1.21.1"),
                listOf("JAVA", "Aaa Mod", "25+", "25+", "21"),
                listOf("VERSION", "Aaa Mod", "Fabric Loader", "99+", "0.20.1"),
                listOf("MISSING", "Aaa Mod", "fabric-api", "", ""),
                listOf("VERSION", "Aaa Mod", "Bbb Mod", "2.0 – 3", "1.0.0"),
                listOf("CONFLICT", "Aaa Mod", "Ccc Mod", "< 2", "1.0.0"),
                listOf("CONFLICT", "Bbb Mod", "Ccc Mod", "", "1.0.0"),
            ),
            said(text),
        )
    }

    @Test fun `Quilt says it in its report`() {
        val text = """
            ---- Quilt Loader: Failed to load ----
            -- Error 1 --

            7 mods requires version [0.15.11, ?) of fabricloader, which is missing!

            Iris requires version [0.8, 0.9) of sodium, which is missing!

            - <mods>/iris-fabric-1.8.14-beta.1+mc1.21.1.jar

            Sodium requires version [1.20.1, 1.20.1] of minecraft, which is missing!
            Bbb Mod breaks all versions of ccc, which is present!
            Aaa Mod requires any version of fabric-api, which is missing!
            Aaa Mod breaks version (-?, 2) of ccc, which is present!
        """.trimIndent()
        assertEquals(
            listOf(
                listOf("MISSING", "Iris", "sodium", "0.8 – 0.9", ""), listOf("GAME", "Sodium", "1.20.1", "1.20.1", ""), listOf("CONFLICT", "Bbb Mod", "ccc", "", ""),
                listOf("MISSING", "Aaa Mod", "fabric-api", "", ""), listOf("CONFLICT", "Aaa Mod", "ccc", "< 2", ""),
            ),
            said(text),
        )
        assertEquals(listOf(listOf("VERSION", "Iris", "Sodium", "0.8 – 0.9", "0.6.3")), said("Iris requires version [0.8, 0.9) of sodium, which is missing!", mod("iris", "Iris"), mod("sodium", "Sodium", "0.6.3")))
    }

    @Test fun `Forge and NeoForge say it too`() {
        val forge = "Missing or unsupported mandatory dependencies:\n\tMod ID: 'geckolib', Requested by: 'dragons', Expected range: '[4.2,)', Actual version: '[MISSING]'\n"
        assertEquals(listOf(listOf("MISSING", "dragons", "geckolib", "4.2+", "")), said(forge))
        val neo = "- Mod iris requires sodium 0.6.0 or above\nCurrently, sodium is not installed\n"
        assertEquals(listOf(listOf("MISSING", "iris", "sodium", "0.6.0+", "")), said(neo))
        val old = "net.minecraftforge.fml.common.MissingModsException: Mod jei (Just Enough Items) requires [forge@[14.23.0.2491,)]\n"
        assertEquals(listOf(listOf("VERSION", "jei", "Forge", "14.23.0.2491+", "")), said(old))
    }

    @Test fun `the mod an error came from`() {
        val one = mod("one", "One", files = arrayOf("one.mixins.json", "org/one/Thing.class"))
        val two = mod("two", "Two", files = arrayOf("org/two/Thing.class"))
        fun guilty(log: String, report: String = "") = JavaDoctor.read(log, report, "", listOf(one, two)).map { it.cause to it.mod?.id }
        assertEquals(
            listOf(Cause.MOD to "one"),
            guilty("[main/ERROR]: Minecraft has crashed!\njava.lang.RuntimeException: Mixin transformation of net.minecraft.class_310 failed\nCaused by: org.spongepowered.asm.mixin.throwables.MixinApplyError: Mixin [one.mixins.json:ThingMixin] from phase [DEFAULT] in config [one.mixins.json] FAILED during APPLY"),
        )
        val report = "---- Minecraft Crash Report ----\n\nDescription: Rendering overlay\n\njava.lang.NullPointerException: x\n\tat net.minecraft.class_1.method_1(class_1.java:1)\n\tat knot//org.two.Thing\$Inner.draw(Thing.java:20)\n\n-- System Details --\nMod: one"
        assertEquals(listOf(Cause.MOD to "two"), guilty("", report))
        assertEquals(listOf(Cause.MOD to "one"), guilty("", report.replace("knot//org.two.Thing\$Inner.draw", "net.minecraft.class_2.handler\$zza000\$one\$tick")))
        assertTrue(guilty("java.lang.NullPointerException\n\tat net.minecraft.class_1.method_1(class_1.java:1)").isEmpty())
    }

    @Test fun `the other causes`() {
        fun cause(log: String, report: String = "", machine: String = "") = JavaDoctor.read(log, report, machine, emptyList()).singleOrNull()?.let { it.cause to it.detail }
        assertEquals(Cause.JAVA to "21", cause("Exception in thread \"main\" java.lang.UnsupportedClassVersionError: a/B has been compiled by a more recent version of the Java Runtime (class file version 65.0), this version of the Java Runtime only recognizes class file versions up to 61.0"))
        assertEquals(Cause.MEMORY to "", cause("", "\nDescription: Tessellating\n\njava.lang.OutOfMemoryError: Java heap space\n"))
        assertEquals(Cause.FEW_MEMORY to "", cause("", machine = "# There is insufficient memory for the Java Runtime Environment to continue."))
        assertEquals(Cause.GRAPHICS to "", cause("[Render thread/ERROR]: x\njava.lang.IllegalStateException: Failed to create window: GLFW error 65543: no context"))
        assertEquals(Cause.SPACE to "", cause("java.io.IOException: No space left on device"))
        assertNull(cause("[Render thread/INFO]: Stopping!"))
    }

    @Test fun `versions are looked at before the game opens`() {
        val iris = mod("iris", "Iris", more = ",\"depends\":{\"sodium\":\"0.8.x\",\"fabricloader\":\">=0.16\",\"java\":\">=21\"},\"breaks\":{\"optifabric\":\"*\",\"distanthorizons\":\"<2.0.4\"}")
        fun check(vararg mods: ModFile, loader: String = "0.20.1", java: Int = 21) =
            ModCheck.check(Loader.FABRIC, "1.21.1", mods.toList(), listOf(Loader.FABRIC), loader, java).map { it.kind.name to it.detail }
        assertEquals(emptyList<Any>(), check(iris, mod("sodium", "Sodium", "0.8.12+mc1.21.1")))
        assertEquals(listOf("VERSION" to "Sodium"), check(iris, mod("sodium", "Sodium", "0.6.3+mc1.21.1")))
        assertEquals(emptyList<Any>(), check(iris, mod("sodium", "Sodium", "mc1.21.1-0.6.3")))
        assertEquals(setOf("VERSION" to "Fabric", "JAVA" to "21+"), check(iris, mod("sodium", "Sodium", "0.8.12"), loader = "0.15.11", java = 17).toSet())
        assertEquals(listOf("CONFLICT" to "Distant"), check(iris, mod("sodium", "Sodium", "0.8.12"), mod("distanthorizons", "Distant", "2.0.1-a")))
        assertEquals(emptyList<Any>(), check(iris, mod("sodium", "Sodium", "0.8.12"), mod("distanthorizons", "Distant", "2.3.0-b")))
    }

    @Test fun `requirements in signs`() {
        for ((range, good, bad) in listOf(Triple("25+", "26", "21"), Triple("0.8 – 0.9", "0.8.12", "0.9.0"), Triple("1.0+ / 0.5.x", "0.5.3", "0.6"), Triple("< 2", "1.9", "2.0"), Triple("≤ 2", "2", "2.1")))
            assertEquals(range, false to true, GameRange.misses(range, good) to GameRange.misses(range, bad))
        assertEquals(listOf("0.8.x", "25+", "4.2+", "< 2", "2.0 – 3", "1.20.1", "", ">1 <3", "1.0+ / 2.0+"), listOf("0.8.x", ">=25", "[4.2,)", "(,2)", "[2.0,3)", "[1.20.1]", "*", ">1 <3", ">=1.0 || >=2.0-").map(GameRange::words))
    }
}
