package com.wanderstest3.pojarush.controls

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LayoutZipTest {
    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            entries.forEach { (name, bytes) ->
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
    }.toByteArray()

    private fun read(bytes: ByteArray) = HudImages.readLayoutZip(ByteArrayInputStream(bytes))

    private val png = ByteArray(40_000) { (it * 31).toByte() }

    @Test
    fun picturesInTheZipBesideTheLayout() {
        val images = zip("Set/jump.png" to png, "Set/sub/sneak.webp" to byteArrayOf(1, 2, 3), "Set/notes.txt" to byteArrayOf(9))
        val zip = read(zip("images.zip" to images, "Layout.json" to "{\"a\":1}".toByteArray()))
        assertEquals("{\"a\":1}", zip.json)
        assertEquals(listOf("Set/jump.png", "Set/sub/sneak.webp"), zip.images.map { it.first })
        assertArrayEquals(png, zip.images[0].second)
    }

    @Test
    fun loosePicturesAndUnsafePaths() {
        val zip = read(zip("images/jump.png" to png, "../../evil.png" to png, ".hidden/x.png" to png, "a.json" to "{}".toByteArray(), "b.json" to "[]".toByteArray()))
        assertEquals("{}", zip.json)
        assertEquals(listOf("jump.png", "evil.png"), zip.images.map { it.first })
    }

    @Test
    fun aLayoutInsideTheNestedZipIsNotTaken() {
        assertNull(read(zip("images.zip" to zip("x.json" to "{}".toByteArray()))).json)
    }
}
