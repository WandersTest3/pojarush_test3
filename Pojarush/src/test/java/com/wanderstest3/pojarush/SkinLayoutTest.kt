package com.wanderstest3.pojarush

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SkinLayoutTest {
    private fun legacy(scale: Int = 1, fill: (Int, Int) -> Int): IntArray {
        val w = 64 * scale
        return IntArray(w * 32 * scale) { fill(it % w, it / w) }
    }

    @Test
    fun legacySkinsGetTheirLeftArmAndLegMirrored() {
        val pixels = legacy { x, y -> (0xFF shl 24) or (x shl 8) or y }
        val out = SkinLayout.toModern(pixels, 64, 32)!!
        assertEquals(64 * 64, out.size)
        assertEquals(pixels[20 * 64 + 44], out[52 * 64 + 39])
        assertEquals(pixels[20 * 64 + 47], out[52 * 64 + 36])
        assertEquals(pixels[20 * 64 + 4], out[52 * 64 + 23])
        assertEquals(pixels[16 * 64 + 8], out[48 * 64 + 27])
        assertEquals(0, out[40 * 64 + 20] ushr 24)
    }

    @Test
    fun theBaseIsOpaqueAndAFullyOpaqueHatIsCleared() {
        val clearHead = legacy { x, y -> if (x < 32 && y < 16) 0x00123456 else (0xFF shl 24) }
        val out = SkinLayout.toModern(clearHead, 64, 32)!!
        assertEquals(0xFF, out[10 * 64 + 10] ushr 24)
        assertEquals(0x123456, out[10 * 64 + 10] and 0xFFFFFF)
        assertEquals(0, out[10 * 64 + 40] ushr 24)
        assertEquals(0xFF, out[20 * 64 + 44] ushr 24)
    }

    @Test
    fun aHatWithHolesIsKept() {
        val holes = legacy { x, y -> if (x == 40 && y == 8) 0 else (0xFF shl 24) or 0x00FF00 }
        val out = SkinLayout.toModern(holes, 64, 32)!!
        assertEquals(0xFF, out[9 * 64 + 41] ushr 24)
        assertEquals(0, out[8 * 64 + 40] ushr 24)
    }

    @Test
    fun highResolutionLegacySkinsScale() {
        val pixels = legacy(2) { x, y -> (0xFF shl 24) or (x shl 8) or y }
        val out = SkinLayout.toModern(pixels, 128, 64)!!
        assertEquals(128 * 128, out.size)
        assertEquals(pixels[40 * 128 + 88], out[104 * 128 + 79])
    }

    @Test
    fun squareSkinsAreLeftAlone() {
        assertNull(SkinLayout.toModern(IntArray(64 * 64), 64, 64))
    }
}
