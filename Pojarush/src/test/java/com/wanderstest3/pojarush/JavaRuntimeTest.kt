package com.wanderstest3.pojarush

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JavaRuntimeTest {
    private val at = 0x9341a0L

    private fun library(vararg code: Int): File {
        val file = File.createTempFile("libjvm", ".so").apply { deleteOnExit() }
        RandomAccessFile(file, "rw").use {
            it.setLength(at + 64)
            it.seek(at)
            it.write(ByteArray(code.size) { i -> code[i].toByte() })
        }
        return file
    }

    private fun code(file: File): ByteArray = RandomAccessFile(file, "r").use {
        it.seek(at)
        ByteArray(8).also(it::readFully)
    }

    @Test
    fun onlyTheKnownMathEntryIsChangedAndOnce() {
        val fixed = byteArrayOf(0, 0, 0xa0.toByte(), 0xe3.toByte(), 0x1e, 0xff.toByte(), 0x2f, 0xe1.toByte())
        val file = library(0xf0, 0x4f, 0x2d, 0xe9, 0x1c, 0xb0, 0x8d, 0xe2)
        assertTrue(JavaRuntime.fixMath(file))
        assertArrayEquals(fixed, code(file))
        assertTrue(JavaRuntime.fixMath(file))
        assertArrayEquals(fixed, code(file))
        val other = library(1, 2, 3, 4, 5, 6, 7, 8)
        assertFalse(JavaRuntime.fixMath(other))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), code(other))
        assertFalse(JavaRuntime.fixMath(File.createTempFile("short", ".so").apply { deleteOnExit() }))
    }
}
