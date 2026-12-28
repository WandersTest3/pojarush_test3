package com.wanderstest3.pojarush.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class LyricsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `an LRC file's times`() {
        val words = Lyrics.parse("\uFEFF[ti:A song]\n[offset:+500]\n[00:12.50]First\n[00:20.5][01:02]Again\n[00:15:250]<00:15.25>By <00:16.00>word\n[01:30.00]\n")!!
        assertEquals(listOf(12_000L to "First", 14_750L to "By word", 20_000L to "Again", 61_500L to "Again"), words.lines.map { it.at to it.text })
        assertEquals(listOf(-1, 0, 1, 3), listOf(0L, 12_000L, 19_999L, 900_000L).map(words::current))
    }

    @Test fun `plain words have none`() {
        val words = Lyrics.parse("\nOne line\n\nAnother [x2]\n\n")!!
        assertFalse(words.timed)
        assertEquals(listOf("One line", "", "Another [x2]"), words.lines.map { it.text })
        assertEquals(-1, words.current(5000))
        assertNull(Lyrics.parse(" \n[ar:Nobody]\n"))
    }

    private fun song(vararg frames: Pair<String, ByteArray>): File {
        val body = ByteArrayOutputStream()
        for ((id, data) in frames) {
            body.write(id.toByteArray())
            body.write(byteArrayOf((data.size shr 24).toByte(), (data.size shr 16).toByte(), (data.size shr 8).toByte(), data.size.toByte(), 0, 0))
            body.write(data)
        }
        body.write(ByteArray(64))
        val n = body.size()
        val head = "ID3".toByteArray() + byteArrayOf(3, 0, 0, (n shr 21 and 127).toByte(), (n shr 14 and 127).toByte(), (n shr 7 and 127).toByte(), (n and 127).toByte())
        return File(folder.root, "song.mp3").apply { writeBytes(head + body.toByteArray() + ByteArray(200)) }
    }

    @Test fun `words inside an MP3`() {
        val title = "TIT2" to byteArrayOf(0) + "Title".toByteArray()
        val plain = "USLT" to byteArrayOf(1) + "por".toByteArray() + byteArrayOf(-1, -2, 0, 0) + "Olá\nmundo".toByteArray(Charsets.UTF_16)
        assertEquals("Olá\nmundo", SongWords.of(song(title, plain)))
        fun at(ms: Int) = byteArrayOf(0, (ms shr 16).toByte(), (ms shr 8).toByte(), ms.toByte())
        val timed = "SYLT" to byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(2, 1, 0) + "\nHel\u0000".toByteArray() + at(1500) + "lo\u0000".toByteArray() + at(1800) + "\nthere\u0000".toByteArray() + at(61_000)
        val words = Lyrics.parse(SongWords.of(song(title, plain, timed))!!)!!
        assertEquals(listOf(1500L to "Hello", 61_000L to "there"), words.lines.map { it.at to it.text })
        assertNull(SongWords.of(song(title)))
        assertTrue(runCatching { SongWords.of(File(folder.root, "short").apply { writeText("x") }) }.getOrNull() == null)
    }
}
