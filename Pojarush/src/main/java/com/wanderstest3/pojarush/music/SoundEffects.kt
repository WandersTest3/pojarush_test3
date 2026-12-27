package com.wanderstest3.pojarush.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** What a song goes through before the speaker: muffled as if it played in the next room, and with more bass. */
class SoundEffects(private val rate: Int, private val channels: Int) {
    /** From 0, off, to 1. They are reached little by little, so that a change makes no noise. */
    @Volatile var muffle = 0f
    @Volatile var bass = 0f

    private var muffled = 0f
    private var bassy = 0f
    private val low = Array(2) { Biquad(channels) }
    private val shelf = Biquad(channels)
    private var peak = 0f
    private val release = exp(-1.0 / (0.15 * rate)).toFloat()

    /** [samples] are between -1 and 1, one of each channel after the other. */
    fun process(samples: FloatArray, frames: Int) {
        var from = 0
        while (from < frames) {
            val until = minOf(from + STEP, frames)
            step(samples, from, until)
            from = until
        }
    }

    private fun near(now: Float, wanted: Float) = (wanted - now).let { if (abs(it) < 0.01f) wanted else now + it * 0.15f }

    private fun step(samples: FloatArray, from: Int, until: Int) {
        val before = muffled to bassy
        muffled = near(muffled, muffle.coerceIn(0f, 1f))
        bassy = near(bassy, bass.coerceIn(0f, 1f))
        if (before != muffled to bassy) {
            // An octave less for each step of the slider sounds even: from 9 kHz down to 350 Hz.
            val cut = 9000.0 * (350.0 / 9000.0).pow(muffled.toDouble())
            low[0].lowPass(cut, 0.54, rate)
            low[1].lowPass(cut, 1.31, rate)
            shelf.lowShelf(120.0, MOST_BASS * bassy, rate)
        }
        if (muffled > 0f) {
            low.forEach { it.run(samples, from, until) }
            scale(samples, from, until, 1f + 0.6f * muffled)
        }
        if (bassy > 0f) {
            shelf.run(samples, from, until)
            // Room for what the bass adds.
            scale(samples, from, until, 10f.pow(-(MOST_BASS * bassy * 0.35).toFloat() / 20f))
        }
        if (muffled > 0f || bassy > 0f) limit(samples, from, until)
    }

    private fun scale(samples: FloatArray, from: Int, until: Int, by: Float) {
        for (i in from * channels until until * channels) samples[i] *= by
    }

    /** Turns down what would be louder than a speaker goes, instead of cutting it. */
    private fun limit(samples: FloatArray, from: Int, until: Int) {
        for (frame in from until until) {
            var loudest = 0f
            for (c in 0 until channels) loudest = maxOf(loudest, abs(samples[frame * channels + c]))
            peak = maxOf(loudest, peak * release)
            if (peak > CEILING) for (c in 0 until channels) samples[frame * channels + c] *= CEILING / peak
        }
    }

    private companion object {
        const val STEP = 256
        const val MOST_BASS = 15.0
        const val CEILING = 0.97f
    }
}

/** A second-order filter, by Robert Bristow-Johnson's formulas, with a memory for each channel. */
private class Biquad(private val channels: Int) {
    private var b0 = 1f
    private var b1 = 0f
    private var b2 = 0f
    private var a1 = 0f
    private var a2 = 0f
    private val z1 = FloatArray(channels)
    private val z2 = FloatArray(channels)

    private fun set(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        this.b0 = (b0 / a0).toFloat()
        this.b1 = (b1 / a0).toFloat()
        this.b2 = (b2 / a0).toFloat()
        this.a1 = (a1 / a0).toFloat()
        this.a2 = (a2 / a0).toFloat()
    }

    fun lowPass(frequency: Double, q: Double, rate: Int) {
        val w = 2 * PI * minOf(frequency, rate * 0.45) / rate
        val alpha = sin(w) / (2 * q)
        val c = cos(w)
        set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + alpha, -2 * c, 1 - alpha)
    }

    fun lowShelf(frequency: Double, gain: Double, rate: Int) {
        val a = 10.0.pow(gain / 40)
        val w = 2 * PI * frequency / rate
        val c = cos(w)
        val alpha = sin(w) / 2 * sqrt(2.0)
        val root = 2 * sqrt(a) * alpha
        set(
            a * ((a + 1) - (a - 1) * c + root), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - root),
            (a + 1) + (a - 1) * c + root, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - root,
        )
    }

    fun run(samples: FloatArray, from: Int, until: Int) {
        for (c in 0 until channels) {
            var x1 = z1[c]
            var x2 = z2[c]
            var i = from * channels + c
            val end = until * channels
            while (i < end) {
                val x = samples[i]
                val y = b0 * x + x1
                x1 = b1 * x - a1 * y + x2
                x2 = b2 * x - a2 * y
                samples[i] = y
                i += channels
            }
            // Numbers too small to hear slow some processors down.
            z1[c] = if (abs(x1) < 1e-15f) 0f else x1
            z2[c] = if (abs(x2) < 1e-15f) 0f else x2
        }
    }
}
