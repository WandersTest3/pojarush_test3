package com.wanderstest3.pojarush.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class SoundEffectsTest {
    private val rate = 44100

    /** How much louder, in dB, a tone of [frequency] leaves the effects, once they are fully on. */
    private fun change(frequency: Double, volume: Float = 0.05f, set: SoundEffects.() -> Unit): Double {
        val effects = SoundEffects(rate, 2).apply(set)
        val frames = rate * 2
        val tone = FloatArray(frames * 2) { (sin(2 * PI * frequency * (it / 2) / rate) * volume).toFloat() }
        val before = loudness(tone)
        effects.process(tone, frames)
        assertTrue(tone.all { abs(it) <= 1f })
        return 20 * log10(loudness(tone) / before)
    }

    private fun loudness(samples: FloatArray): Double {
        var sum = 0.0
        for (i in samples.size / 2 until samples.size) sum += samples[i].toDouble() * samples[i]
        return sqrt(sum / (samples.size / 2))
    }

    @Test
    fun nothingOnChangesNothing() {
        for (f in listOf(50.0, 1000.0, 12000.0)) assertEquals(0.0, change(f) {}, 0.001)
    }

    @Test
    fun muffledLosesTheHighsAndKeepsTheLows() {
        assertTrue(change(80.0) { muffle = 1f } > -1)
        assertTrue(change(4000.0) { muffle = 1f } < -35)
        assertTrue(change(4000.0) { muffle = 0.5f } < change(4000.0) { muffle = 0.2f } - 6)
    }

    @Test
    fun bassIsLouderAndTheRestIsNot() {
        val low = change(50.0) { bass = 1f }
        val high = change(3000.0) { bass = 1f }
        assertTrue("$low", low > 7)
        assertTrue("$high", high < 0.5)
        assertTrue("${low - high}", low - high > 12)
    }

    @Test
    fun aLoudSongIsTurnedDownInsteadOfCut() {
        val change = change(60.0, 0.98f) { bass = 1f }
        assertTrue("$change", change in -1.0..0.5)
    }
}
