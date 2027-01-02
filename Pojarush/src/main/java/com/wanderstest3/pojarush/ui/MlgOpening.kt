package com.wanderstest3.pojarush.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import com.wanderstest3.pojarush.SkinData
import java.util.Random
import kotlin.math.max
import kotlin.math.sin

/** The player falls from above as fast as from high up, lands in the water of one bucket, takes it back at once, and sneaks and hits the air twice. */
internal class MlgScene(game: List<Bitmap?> = emptyList()) : OpeningScene(LENGTH) {
    private val water = game.getOrNull(0) ?: noise(23, 165, 10)
    private val full = Texels(frame(game.getOrNull(1)) ?: bucket(true))
    private val empty = Texels(frame(game.getOrNull(2)) ?: bucket(false))
    private val blue = PorterDuffColorFilter(0xFF3F76E4.toInt(), PorterDuff.Mode.MULTIPLY)
    private var splashed = false
    private var taken = false

    override fun draw(canvas: Canvas, w: Float, h: Float, data: SkinData, at: Float) {
        val unit = h * STANDS / 32f
        val floor = (h + h * STANDS) / 2f
        if (at >= LAND && !splashed) {
            splashed = true
            splash(w / 2f, floor - 10f * unit, unit, at, 40, 1f)
        }
        if (at >= TAKE && !taken) {
            taken = true
            splash(w / 2f, floor - 4f * unit, unit, at, 12, 0.45f)
        }
        water(canvas, w, floor, unit, at, false)
        player(canvas, w, h, data, at, unit)
        water(canvas, w, floor, unit, at, true)
        fly(canvas, unit, at, h * 1.02f)
    }

    private fun player(canvas: Canvas, w: Float, h: Float, data: SkinData, at: Float, unit: Float) {
        val falling = at < LAND
        // The mouse is never quite still, and less so on the way down.
        val shake = if (falling) 1f else 0.35f * (1f - ease(at, TURN, LENGTH - 0.1f))
        val body = track(at, BODY)
        val look = track(at, LOOK) + (sin(at * 7.3f) * 2.4f + sin(at * 17.1f) * 1.1f) * shake
        val pitch = track(at, PITCH) + (sin(at * 9.7f) * 0.035f + sin(at * 4.1f) * 0.03f) * shake
        act.swing = -1f
        for (hit in listOf(POUR, TAKE - 0.03f) + SNEAKS) if (at in hit..hit + 0.24f) act.swing = ((at - hit) / 0.24f).coerceAtMost(0.99f)
        act.cape = if (falling) 1.9f + sin(at * 23f) * 0.14f else 1.9f * (1f - ease(at, LAND, LAND + 0.24f))
        act.flat = true
        act.item = when {
            at < POURED -> full
            at < TAKE -> empty
            at < PUT_AWAY -> full
            else -> null
        }
        val crouch = max(pulse(at, LAND, 0.14f) * 0.45f, SNEAKS.maxOf { pulse(at, it, 0.19f) })
        val part = (at / LAND).coerceAtMost(1f)
        canvas.save()
        canvas.translate(0f, -FROM * (1f - part * (0.8f + 0.2f * part)) * unit)
        drawModel(canvas, w, h, data, body, at * 20f, crouch, paint, false, raster, Math.toRadians((look - body).toDouble()).toFloat(), pitch, act)
        canvas.restore()
    }

    /** The one block of water, as long as there is any: its [front] goes over the player's legs. */
    private fun water(canvas: Canvas, w: Float, floor: Float, unit: Float, at: Float, front: Boolean) {
        val since = at - POURED
        val left = TAKE - at
        if (since < 0f || left < 0f) return
        val deep = 14f * minOf(1f, since / 0.05f + 0.25f, left / 0.05f + 0.15f) * unit
        val turn = (at * 20f / 2f).toInt() % max(1, water.height / water.width)
        val from = Rect(0, turn * water.width, water.width, (turn + 1) * water.width)
        val x = w / 2f - 8f * unit
        val face = floor + TOP * unit
        paint.colorFilter = blue
        paint.alpha = if (front) 168 else 204
        if (front) canvas.drawBitmap(water, from, RectF(x, face - deep, x + 16f * unit, face), paint)
        else canvas.drawBitmap(water, from, RectF(x, floor - TOP * unit - deep, x + 16f * unit, face - deep), paint)
        paint.colorFilter = null
        paint.alpha = 255
    }

    private fun splash(x: Float, y: Float, unit: Float, at: Float, count: Int, strength: Float) {
        val random = Random(count.toLong())
        repeat(count) {
            val way = random.nextFloat() * 2f - 1f
            val light = random.nextInt(70)
            bits += Bit(
                x + way * 7f * unit, y + random.nextFloat() * 6f * unit, way * (26f + random.nextFloat() * 30f) * unit * strength, -(28f + random.nextFloat() * 46f) * unit * strength,
                (0.7f + random.nextFloat() * 0.9f) * unit, Color.argb(215, 70 + light, 125 + light, 235), at, 0.35f + random.nextFloat() * 0.45f,
            )
        }
    }

    companion object {
        /** When each thing happens, in seconds. */
        private const val LAND = 0.28f
        private const val POUR = LAND - 0.07f
        private const val POURED = POUR + 0.03f
        private const val TAKE = LAND + 0.12f
        private const val PUT_AWAY = TAKE + 0.10f
        private val SNEAKS = listOf(0.66f, 0.90f)
        private const val TURN = 1.20f
        private const val LENGTH = 1.68f
        /** How far over its landing the player comes from, in the skin's pixels: higher than the screen is. */
        private const val FROM = 72f
        /** Half of what is seen of a block's top, in the skin's pixels. */
        private const val TOP = 1.15f

        private val LOOK = floatArrayOf(0f, 14f, LAND, 6f, TAKE + 0.06f, 6f, 0.60f, 0f, TURN, 0f, TURN + 0.24f, LOOKS)
        private val BODY = floatArrayOf(0f, 18f, TAKE + 0.06f, 12f, 0.64f, 0f, TURN + 0.05f, 0f, TURN + 0.30f, LOOKS)
        private val PITCH = floatArrayOf(0f, 1.25f, POUR, 1.40f, TAKE + 0.03f, 1.34f, 0.62f, 0.02f, TURN, 0.02f, LENGTH - 0.1f, 0f)

        val TEXTURES = listOf("block/water_still", "item/water_bucket", "item/bucket")

        /** The first square of a picture, at the size of the game's own. */
        private fun frame(picture: Bitmap?): Bitmap? = picture?.let { Bitmap.createScaledBitmap(Bitmap.createBitmap(it, 0, 0, it.width, minOf(it.width, it.height)), 16, 16, false).copy(Bitmap.Config.ARGB_8888, true) }

        private fun mixed(color: Int, by: Int): Int = Color.argb(Color.alpha(color), Color.red(color) * Color.red(by) / 255, Color.green(color) * Color.green(by) / 255, Color.blue(color) * Color.blue(by) / 255)

        // What stands in for the game's pictures while there is no Minecraft on the phone.

        private fun noise(seed: Long, light: Int, step: Int, by: Int = Color.WHITE): Bitmap {
            val random = Random(seed)
            val out = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            for (y in 0 until 16) for (x in 0 until 16) {
                val shade = light + random.nextInt(5) * step
                out.setPixel(x, y, mixed(Color.rgb(shade, shade, shade), by))
            }
            return out
        }

        private fun bucket(full: Boolean): Bitmap {
            val rows = listOf(
                "................", "................", "................", "....dddddddd....", "...dwwwwwwwwd...", "..dwwwwwwwwwwd..", "..dlddddddddld..", "..dlllllllllmd..",
                "...dllllllmmd...", "...dllllllmmd...", "...dlllllmmmd...", "....dllllmmd....", "....dlllmmmd....", "....dddddddd....", "................", "................",
            )
            val out = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            rows.forEachIndexed { y, row ->
                row.forEachIndexed { x, c ->
                    val color = when (c) {
                        'd' -> 0xFF3A3A3E
                        'l' -> 0xFFD2D2D6
                        'm' -> 0xFF8E8E94
                        'w' -> if (full) 0xFF3D6BE0 else 0xFF5A5A60
                        else -> return@forEachIndexed
                    }
                    out.setPixel(x, y, color.toInt())
                }
            }
            return out
        }
    }
}
