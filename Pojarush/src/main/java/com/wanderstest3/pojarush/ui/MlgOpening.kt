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

/** The player falls out of the sky, scrolls to the water bucket, lands in its water and takes it back. */
internal class MlgScene(game: List<Bitmap?> = emptyList()) : OpeningScene(LENGTH) {
    private val side = frame(game.getOrNull(0)) ?: grassSide()
    private val top = tinted(frame(game.getOrNull(1)) ?: noise(11, 150, 9), 0xFF79C05A.toInt())
    private val dirt = frame(game.getOrNull(2)) ?: noise(5, 110, 12, 0xFF96693F.toInt())
    private val water = game.getOrNull(3) ?: noise(23, 165, 10)
    private val full = Texels(frame(game.getOrNull(4)) ?: bucket(true))
    private val empty = Texels(frame(game.getOrNull(5)) ?: bucket(false))
    /** What the player scrolls past on the way to the bucket, as it is in everyone's hotbar. */
    private val hotbar = listOfNotNull(game.getOrNull(6), game.getOrNull(7)).mapNotNull { frame(it) }.map { Texels(it) }
    private val blue = PorterDuffColorFilter(0xFF3F76E4.toInt(), PorterDuff.Mode.MULTIPLY)
    private val clouds = Random(4).let { random -> List(9) { FloatArray(4).apply { this[0] = random.nextFloat(); this[1] = random.nextFloat(); this[2] = 8f + random.nextInt(4) * 5f; this[3] = 0.7f + random.nextFloat() * 0.9f } } }
    private val streaks = Random(9).let { random -> List(22) { FloatArray(4).apply { this[0] = random.nextFloat(); this[1] = random.nextFloat(); this[2] = 3f + random.nextFloat() * 7f; this[3] = 0.8f + random.nextFloat() * 0.8f } } }
    private var splashed = false
    private var taken = false

    override fun draw(canvas: Canvas, w: Float, h: Float, data: SkinData, at: Float) {
        val near = ease(at, WALK, WALK + 0.55f)
        val whole = h * STANDS / 32f
        val feet = (h + h * STANDS) / 2f
        val unit = whole * FAR
        // The blocks' top is seen a little from above, and the player stands in the middle of it.
        val floor = feet - 3.2f * whole + fall(at, GROUND) * unit
        val lift = fall(at, HEIGHT) * unit

        air(canvas, w, h, unit, at)
        val seen = (1f - ease(at, WALK + 0.05f, WALK + 0.60f))
        if (at > FOLLOW_TO - 0.05f && seen > 0f) ground(canvas, w, floor, unit, at, seen, false)
        if (at >= LAND && !splashed) {
            splashed = true
            splash(w / 2f, floor - 10f * unit, unit, at, 46, 1f)
        }
        if (at >= TAKE && !taken) {
            taken = true
            splash(w / 2f, floor - 4f * unit, unit, at, 12, 0.45f)
        }
        player(canvas, w, h, data, at, feet, if (at < LAND) -3.2f * whole - lift else -3.2f * whole * (1f - near), FAR + (1f - FAR) * near)
        if (at > FOLLOW_TO - 0.05f && seen > 0f) ground(canvas, w, floor, unit, at, seen, true)
        fly(canvas, unit, at, if (at < WALK) floor + TOP * unit else h * 1.02f)
    }

    /** Like [track], without slowing down at each of its [keys]. */
    private fun fall(at: Float, keys: FloatArray): Float {
        var i = 0
        while (i + 3 < keys.size && at >= keys[i + 2]) i += 2
        if (i + 3 >= keys.size) return keys[i + 1]
        val part = ((at - keys[i]) / (keys[i + 2] - keys[i])).coerceIn(0f, 1f)
        // Falling gets faster; what the picture does to keep up with it gets slower.
        val eased = if (keys === HEIGHT && keys[i + 3] < keys[i + 1]) part * part else 1f - (1f - part) * (1f - part)
        return keys[i + 1] + (keys[i + 3] - keys[i + 1]) * eased
    }

    private fun player(canvas: Canvas, w: Float, h: Float, data: SkinData, at: Float, feet: Float, lift: Float, scale: Float) {
        val falling = at < LAND
        // The mouse is never quite still, and less so on the way down.
        val shake = if (falling) 1f else 0.35f * (1f - ease(at, WALK + 0.4f, LENGTH - 0.1f))
        val body = track(at, BODY)
        val look = track(at, LOOK) + (sin(at * 7.3f) * 2.4f + sin(at * 17.1f) * 1.1f) * shake
        val pitch = track(at, PITCH) + (sin(at * 9.7f) * 0.035f + sin(at * 4.1f) * 0.03f) * shake
        act.stride = track(at, STRIDE)
        act.steps = at * 20f * 0.62f
        act.swing = -1f
        for (hit in listOf(POUR, TAKE - 0.06f)) if (at in hit..hit + 0.28f) act.swing = ((at - hit) / 0.28f).coerceAtMost(0.99f)
        act.cape = if (falling) 1.9f + sin(at * 23f) * 0.14f else 1.9f * (1f - ease(at, LAND, LAND + 0.30f))
        act.item = when {
            at < SCROLL -> hotbar.firstOrNull() ?: full
            at < SCROLL + 0.13f -> hotbar.lastOrNull() ?: full
            at < POUR + 0.05f -> full
            at < TAKE -> empty
            at < PUT_AWAY -> full
            at < PUT_AWAY + 0.11f -> hotbar.lastOrNull()
            else -> null
        }
        val crouch = max(pulse(at, LAND, 0.24f) * 0.55f, max(pulse(at, GREET, 0.18f), pulse(at, GREET + 0.25f, 0.18f)))
        canvas.save()
        canvas.translate(track(at, DRIFT) * h * STANDS / 32f, lift)
        canvas.scale(scale, scale, w / 2f, feet)
        drawModel(canvas, w, h, data, body, at * 20f, crouch, paint, false, raster, Math.toRadians((look - body).toDouble()).toFloat(), pitch, act)
        canvas.restore()
    }

    /** Clouds and the wind going up while the player falls. */
    private fun air(canvas: Canvas, w: Float, h: Float, unit: Float, at: Float) {
        val shown = ease(at, 0f, 0.20f) * (1f - ease(at, LAND - 0.22f, LAND))
        if (shown <= 0f) return
        val gone = at * (1.1f + at * 0.9f)
        for (cloud in clouds) {
            val y = h * (1.25f - (cloud[1] * 1.5f + gone * cloud[3]) % 1.5f)
            val x = cloud[0] * w - cloud[2] * unit / 2f
            val tall = 4f * unit
            fill.color = Color.argb((62 * shown).toInt(), 255, 255, 255)
            canvas.drawRect(max(0f, x), y, minOf(w, x + cloud[2] * unit), y + tall, fill)
            canvas.drawRect(max(0f, x + 4f * unit), y - tall / 2, minOf(w, x + (cloud[2] - 3f) * unit), y, fill)
        }
        for (streak in streaks) {
            val y = h * (1.2f - (streak[1] * 1.4f + gone * 2.1f * streak[3]) % 1.4f)
            fill.color = Color.argb((95 * shown).toInt(), 235, 244, 255)
            val x = streak[0] * w
            canvas.drawRect(x, y, x + 0.45f * unit, y + streak[2] * unit * (0.6f + at), fill)
        }
    }

    /** Three blocks of grass seen from the front and, while there is any, the water on them: its [front] goes over the player's legs. */
    private fun ground(canvas: Canvas, w: Float, floor: Float, unit: Float, at: Float, seen: Float, front: Boolean) {
        val alpha = (255 * seen).toInt()
        paint.colorFilter = null
        paint.alpha = alpha
        for (i in -1..1) {
            val left = w / 2f + (i * 16f - 8f) * unit
            val back = floor - TOP * unit
            val face = floor + TOP * unit
            if (!front) {
                canvas.drawBitmap(top, null, RectF(left, back, left + 16f * unit, face), paint)
                canvas.drawBitmap(side, null, RectF(left, face, left + 16f * unit, face + 16f * unit), paint)
                canvas.drawBitmap(dirt, null, RectF(left, face + 16f * unit, left + 16f * unit, face + 32f * unit), paint)
            }
            val since = at - POURED
            val reach = if (i == 0) 0f else 0.16f
            val left0 = TAKE + reach * 0.6f - at
            if (since < reach || left0 < 0f) continue
            val deep = (if (i == 0) 14f else 11f) * minOf(1f, (since - reach) / 0.05f + 0.25f, left0 / 0.05f + 0.15f) * unit
            val turn = (at * 20f / 2f).toInt() % max(1, water.height / water.width)
            val from = Rect(0, turn * water.width, water.width, (turn + 1) * water.width)
            paint.colorFilter = blue
            paint.alpha = (alpha * if (front) 0.66f else 0.80f).toInt()
            if (front) canvas.drawBitmap(water, from, RectF(left, face - deep, left + 16f * unit, face), paint)
            else canvas.drawBitmap(water, from, RectF(left, back - deep, left + 16f * unit, face - deep), paint)
            paint.colorFilter = null
            paint.alpha = alpha
        }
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
        private const val SCROLL = 0.72f
        private const val FOLLOW_TO = 1.55f
        private const val POUR = 1.98f
        private const val POURED = POUR + 0.04f
        private const val LAND = 2.12f
        private const val TAKE = 2.62f
        private const val PUT_AWAY = 3.62f
        private const val WALK = 3.72f
        private const val GREET = 4.50f
        private const val LENGTH = 5.05f
        /** How large the player is before it walks up to who is watching. */
        private const val FAR = 0.74f
        /** Half of what is seen of a block's top, in the skin's pixels. */
        private const val TOP = 1.15f

        /** How far over its landing the player is, in the skin's pixels, and how far under it the ground. */
        private val HEIGHT = floatArrayOf(0f, 58f, 0.28f, 4f, FOLLOW_TO, 4f, 1.93f, 15f, LAND, 0f)
        private val GROUND = floatArrayOf(0f, 60f, FOLLOW_TO - 0.05f, 60f, 1.95f, 0f)
        private val DRIFT = floatArrayOf(0f, 0f, 0.45f, 0f, 0.80f, 1.8f, 1.20f, -1.2f, 1.62f, 0.4f, 1.90f, 0f)
        private val LOOK = floatArrayOf(
            0f, 28f, 0.42f, 24f, 0.62f, -6f, 0.95f, -14f, 1.22f, 12f, 1.50f, 3f, 2.05f, 0f, 2.70f, 0f, 2.90f, -4f, 3.02f, 44f, 3.14f, 39f, 3.30f, 41f,
            3.48f, -50f, 3.56f, -44f, 3.72f, 0f, 4.20f, 0f, 4.42f, LOOKS,
        )
        private val BODY = floatArrayOf(0f, 22f, 0.50f, 20f, 0.95f, -6f, 1.35f, 6f, 2.05f, 0f, 3.02f, 0f, 3.16f, 10f, 3.34f, 10f, 3.52f, -8f, 3.74f, 0f, 4.20f, 0f, 4.46f, LOOKS)
        private val PITCH = floatArrayOf(
            0f, 0.10f, 0.40f, 0.20f, 0.60f, 0.85f, 1.10f, 0.78f, 1.60f, 1.05f, 2.02f, 1.35f, 2.20f, 1.20f, 2.60f, 1.15f, 2.86f, 0.10f, 3.02f, -0.06f,
            3.34f, -0.04f, 3.52f, 0.06f, 3.72f, 0.02f, 4.20f, 0f,
        )
        private val STRIDE = floatArrayOf(
            0f, 0f, 0.44f, 0f, 0.56f, 0.55f, 0.82f, 0.35f, 1.02f, 0.60f, 1.24f, 0.10f, 1.60f, 0.45f, 1.90f, 0f, WALK, 0f, WALK + 0.10f, 0.95f, WALK + 0.46f, 0.85f, WALK + 0.62f, 0f,
        )

        val TEXTURES = listOf("block/grass_block_side", "block/grass_block_top", "block/dirt", "block/water_still", "item/water_bucket", "item/bucket", "item/netherite_sword", "item/golden_apple")

        /** The first square of a picture, at the size of the game's own. */
        private fun frame(picture: Bitmap?): Bitmap? = picture?.let { Bitmap.createScaledBitmap(Bitmap.createBitmap(it, 0, 0, it.width, minOf(it.width, it.height)), 16, 16, false).copy(Bitmap.Config.ARGB_8888, true) }

        private fun mixed(color: Int, by: Int): Int = Color.argb(Color.alpha(color), Color.red(color) * Color.red(by) / 255, Color.green(color) * Color.green(by) / 255, Color.blue(color) * Color.blue(by) / 255)

        private fun tinted(picture: Bitmap, by: Int): Bitmap = picture.copy(Bitmap.Config.ARGB_8888, true).also { out ->
            for (y in 0 until out.height) for (x in 0 until out.width) out.setPixel(x, y, mixed(out.getPixel(x, y), by))
        }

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

        private fun grassSide(): Bitmap {
            val random = Random(2)
            val out = noise(5, 160, 12, 0xFF96693F.toInt())
            val grass = noise(11, 150, 9, 0xFF79C05A.toInt())
            for (x in 0 until 16) for (y in 0..2 + random.nextInt(2)) out.setPixel(x, y, grass.getPixel(x, y))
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
