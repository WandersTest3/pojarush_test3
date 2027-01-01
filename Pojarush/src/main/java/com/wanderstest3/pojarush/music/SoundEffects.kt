package com.wanderstest3.pojarush.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** What a song goes through before the speaker: more bass, muffled as if it played in the next room, and with the echo of
 * a large one. */
class SoundEffects(private val rate: Int, private val channels: Int) {
    /** From 0, off, to 1. They are reached little by little, so that a change makes no noise. */
    @Volatile var muffle = 0f
    @Volatile var bass = 0f
    @Volatile var reverb = 0f

    private var muffled = 0f
    private var bassy = 0f
    private var echoed = 0f
    private val room = Room(rate, channels)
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
            shelf.lowShelf(70.0, 10.0 * bassy, rate)
        }
        echoed = near(echoed, reverb.coerceIn(0f, 1f))
        if (bassy > 0f) {
            shelf.run(samples, from, until)
            overdrive(samples, from, until)
        }
        if (muffled > 0f) {
            low.forEach { it.run(samples, from, until) }
            scale(samples, from, until, 1f + 0.6f * muffled)
        }
        if (echoed > 0f) room.run(samples, from, until, echoed)
        if (muffled > 0f || bassy > 0f || echoed > 0f) limit(samples, from, until)
    }

    /** Turns it up far past what fits and bends what doesn't back in, as a speaker that is too loud does: quiet sounds come
     * up to the loud ones. A song at 0 and at the loudest stays there. */
    private fun overdrive(samples: FloatArray, from: Int, until: Int) {
        val drive = 10.0.pow(17.0 * (bassy / 0.60).pow(0.6) / 20).toFloat()
        val out = 1f - 0.45f * bassy
        for (i in from * channels until until * channels) samples[i] = samples[i].let { drive * it / (1f + (drive - 1f) * abs(it)) * out }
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

/** The echo of a large room, as M. R. Schroeder built one: echoes that come back again and again, each softer and duller
 * than the one before, and then spread until none is heard by itself. */
private class Room(rate: Int, private val channels: Int) {
    private class Echo(length: Int) {
        val line = FloatArray(length)
        var at = 0
        var dull = 0f
    }

    private val echoes = Array(2) { side -> Array(LATE.size) { Echo(((LATE[it] + side * 0.0005) * rate).toInt()) } }
    private val spread = Array(2) { side -> Array(SPREAD.size) { Echo(((SPREAD[it] + side * 0.0005) * rate).toInt()) } }

    fun run(samples: FloatArray, from: Int, until: Int, wet: Float) {
        val dry = 1f - 0.35f * wet
        for (frame in from until until) {
            val at = frame * channels
            var sum = 0f
            for (c in 0 until channels) sum += samples[at + c]
            val heard = sum / channels * 0.10f
            for (c in 0 until channels) {
                var out = 0f
                for (echo in echoes[c]) {
                    val back = echo.line[echo.at]
                    echo.dull = back + (echo.dull - back) * 0.30f
                    echo.line[echo.at] = heard + echo.dull * 0.86f + QUIET
                    echo.at = (echo.at + 1) % echo.line.size
                    out += back
                }
                for (one in spread[c]) {
                    val back = one.line[one.at]
                    one.line[one.at] = out + back * 0.5f
                    one.at = (one.at + 1) % one.line.size
                    out = back - out * 0.5f
                }
                samples[at + c] = samples[at + c] * dry + out * wet
            }
        }
    }

    private companion object {
        /** Seconds, none a multiple of another. */
        val LATE = doubleArrayOf(0.0297, 0.0371, 0.0411, 0.0437, 0.0531, 0.0617)
        val SPREAD = doubleArrayOf(0.0127, 0.0100, 0.0050)
        /** Keeps the echoes of silence from becoming numbers too small for the processor's fast way. */
        const val QUIET = 1e-18f
    }
}
