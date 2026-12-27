package com.wanderstest3.pojarush

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.util.SparseArray
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** The moving backdrop of the control editor and of the loading screen. A game may be loading behind it, so it costs
 * little: the colors are worked out on a few pixels and stretched, the shapes are pictures drawn once, and all of it
 * moves only on [Ticks.DRIFT]. With [interactive], the shapes run from a finger and gather around one that stays. */
class EditorBackgroundView(context: Context, private val interactive: Boolean = false) : View(context) {
    private enum class Shape { BLOCK, PIXEL, ORB, RING, SPARK, PLUS }

    private class Particle(
        var x: Float, var y: Float, var vx: Float, var vy: Float, val size: Float,
        var angle: Float, var spin: Float, val color: Int, val alpha: Float, val phase: Float, val shape: Shape,
    ) {
        val ownVx = vx
        val ownVy = vy
    }

    private class Light(val seedX: Float, val seedY: Float, var turn: Float, val speed: Float) {
        var x = 0f
        var y = 0f
        var reach = 1f
        var color = 0
    }

    private class Finger(var x: Float, var y: Float, val since: Long) {
        var lastX = x
        var lastY = y
    }

    private val rng = Random(SystemClock.uptimeMillis())
    private val density = resources.displayMetrics.density
    private val particles = ArrayList<Particle>()
    private val fingers = SparseArray<Finger>()
    private val lights = Array(4) { Light(rng.nextFloat(), rng.nextFloat(), rng.nextFloat() * 2f * PI.toFloat(), 0.1f + rng.nextFloat() * 0.2f) }
    private var hue = rng.nextFloat() * 360f
    private var last = 0L

    private val hsv = FloatArray(3)
    private val pixels = IntArray(COLUMNS * ROWS)
    private val backdrop = Bitmap.createBitmap(COLUMNS, ROWS, Bitmap.Config.ARGB_8888)
    private val sheet = drawSheet()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val from = Rect()
    private val to = RectF()

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!interactive) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                fingers.put(e.getPointerId(i), Finger(e.getX(i), e.getY(i), SystemClock.uptimeMillis()))
                burst(e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val finger = fingers.get(e.getPointerId(i)) ?: continue
                finger.lastX = finger.x
                finger.lastY = finger.y
                finger.x = e.getX(i)
                finger.y = e.getY(i)
            }
            MotionEvent.ACTION_POINTER_UP -> fingers.remove(e.getPointerId(e.actionIndex))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> fingers.clear()
        }
        return true
    }

    private fun burst(x: Float, y: Float) {
        val reach = 160f * density
        for (p in particles) {
            val dx = p.x - x
            val dy = p.y - y
            val d = hypot(dx, dy)
            if (d >= reach || d <= 0.01f) continue
            val force = (1f - d / reach) * 900f
            p.vx += dx / d * force
            p.vy += dy / d * force
            p.spin += (rng.nextFloat() - 0.5f) * 720f
        }
    }

    private fun spawn(w: Float, h: Float, anywhere: Boolean): Particle {
        val shape = Shape.entries[rng.nextInt(Shape.entries.size)]
        val size = when (shape) {
            Shape.BLOCK -> 14f + rng.nextFloat() * 42f
            Shape.PIXEL -> 4f + rng.nextFloat() * 8f
            Shape.ORB -> 30f + rng.nextFloat() * 120f
            Shape.RING -> 20f + rng.nextFloat() * 66f
            Shape.SPARK -> 6f + rng.nextFloat() * 10f
            Shape.PLUS -> 8f + rng.nextFloat() * 16f
        } * density / 2f
        val direction = rng.nextFloat() * 2f * PI.toFloat()
        val speed = 8f + rng.nextFloat() * 40f
        return Particle(
            if (anywhere) rng.nextFloat() * w else if (rng.nextBoolean()) -size else w + size, rng.nextFloat() * h,
            cos(direction) * speed, sin(direction) * speed - 6f, size,
            rng.nextFloat() * 360f, (rng.nextFloat() - 0.5f) * 90f, rng.nextInt(PALETTE.size),
            0.15f + rng.nextFloat() * 0.55f, rng.nextFloat() * 6.28f, shape,
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        particles.clear()
        repeat((w * h / 14000).coerceIn(40, 140)) { particles += spawn(w.toFloat(), h.toFloat(), true) }
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0f else ((now - last) / 1000f).coerceAtMost(0.1f)
        last = now
        val w = width.toFloat()
        val h = height.toFloat()
        val t = now / 1000f
        shine(w, h, t, dt)
        to.set(0f, 0f, w, h)
        paint.alpha = 255
        canvas.drawBitmap(backdrop, null, to, paint)
        for (i in particles.indices) {
            val p = particles[i]
            if (interactive) push(p, now, dt)
            p.x += p.vx * dt
            p.y += p.vy * dt + sin(t + p.phase) * 6f * dt
            p.angle += p.spin * dt
            val away = p.size * 3
            if (p.x < -away || p.x > w + away || p.y < -away || p.y > h + away) {
                particles[i] = spawn(w, h, false)
                continue
            }
            val pulse = 0.65f + 0.35f * sin(t * 1.7f + p.phase)
            val half = if (p.shape == Shape.SPARK) p.size / 2f * pulse else p.size / 2f
            val left = p.color * CELL + EDGE
            val top = p.shape.ordinal * CELL + EDGE
            from.set(left, top, left + DRAWN, top + DRAWN)
            to.set(-half, -half, half, half)
            paint.alpha = (p.alpha * pulse * 255).toInt().coerceIn(0, 255)
            canvas.save()
            canvas.translate(p.x, p.y)
            canvas.rotate(p.angle)
            canvas.drawBitmap(sheet, from, to, paint)
            canvas.restore()
        }
        postInvalidateDelayed(Ticks.wait(Ticks.DRIFT))
    }

    /** What the fingers do to a shape, which goes back to its own way when they are gone. */
    private fun push(p: Particle, now: Long, dt: Float) {
        val reach = 110f * density
        var gathering = false
        for (i in 0 until fingers.size()) {
            val finger = fingers.valueAt(i)
            val dx = p.x - finger.x
            val dy = p.y - finger.y
            val d = hypot(dx, dy)
            if (now - finger.since > HOLD_MS) {
                gathering = true
                val pull = reach * 4f
                if (d < pull && d > 6f * density) {
                    val force = (1f - d / pull) * 5200f * dt
                    val drag = 1f - (2.5f * dt).coerceAtMost(0.5f)
                    p.vx = (p.vx - dx / d * force) * drag
                    p.vy = (p.vy - dy / d * force) * drag
                }
            } else if (d < reach && d > 0.01f) {
                val near = 1f - d / reach
                p.vx += dx / d * near * 2600f * dt + (finger.x - finger.lastX) * 40f * dt * near
                p.vy += dy / d * near * 2600f * dt + (finger.y - finger.lastY) * 40f * dt * near
            }
        }
        val k = (dt * if (gathering) 0.2f else 1.5f).coerceAtMost(1f)
        p.vx += (p.ownVx - p.vx) * k
        p.vy += (p.ownVy - p.vy) * k
        p.spin = p.spin * (1f - k) + p.spin.coerceIn(-45f, 45f) * k
    }

    /** The colors behind the shapes: a gradient that turns slowly, with soft lights that wander over it. */
    private fun shine(w: Float, h: Float, t: Float, dt: Float) {
        hue = (hue + dt * 6f) % 360f
        val top = color(275f + 25f * sin(t * 0.13f), 0.75f, 0.16f)
        val bottom = color(hue + 200f, 0.55f, 0.10f)
        for (light in lights) {
            light.turn += dt * light.speed
            light.x = w * (0.5f + 0.45f * sin(light.turn * 1.3f + light.seedX * 6f))
            light.y = h * (0.5f + 0.45f * cos(light.turn * 0.9f + light.seedY * 6f))
            light.reach = minOf(w, h) * (0.35f + 0.15f * sin(light.turn * 2f))
            light.color = color(hue + light.seedX * 360f, 0.8f, 0.6f)
        }
        val across = w * (0.5f + 0.5f * sin(t * 0.07f))
        val length = across * across + h * h
        for (row in 0 until ROWS) for (column in 0 until COLUMNS) {
            val x = (column + 0.5f) / COLUMNS * w
            val y = (row + 0.5f) / ROWS * h
            val down = ((x * across + y * h) / length).coerceIn(0f, 1f)
            var r = Color.red(top) + (Color.red(bottom) - Color.red(top)) * down
            var g = Color.green(top) + (Color.green(bottom) - Color.green(top)) * down
            var b = Color.blue(top) + (Color.blue(bottom) - Color.blue(top)) * down
            for (light in lights) {
                val a = 0.25f * (1f - hypot(x - light.x, y - light.y) / light.reach)
                if (a <= 0f) continue
                r += (Color.red(light.color) - r) * a
                g += (Color.green(light.color) - g) * a
                b += (Color.blue(light.color) - b) * a
            }
            pixels[row * COLUMNS + column] = Color.rgb(r.toInt(), g.toInt(), b.toInt())
        }
        backdrop.setPixels(pixels, 0, COLUMNS, 0, 0, COLUMNS, ROWS)
    }

    private fun color(hue: Float, saturation: Float, value: Float): Int {
        hsv[0] = hue % 360f
        hsv[1] = saturation
        hsv[2] = value
        return Color.HSVToColor(hsv)
    }

    /** Every shape in every color, next to each other in one picture. */
    private fun drawSheet(): Bitmap {
        val sheet = Bitmap.createBitmap(CELL * PALETTE.size, CELL * Shape.entries.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        val s = DRAWN.toFloat()
        for (column in PALETTE.indices) for (shape in Shape.entries) {
            canvas.save()
            canvas.translate((column + 0.5f) * CELL, (shape.ordinal + 0.5f) * CELL)
            ink.style = Paint.Style.FILL
            ink.color = PALETTE[column]
            when (shape) {
                Shape.BLOCK -> {
                    canvas.drawRect(-s / 2, -s / 2, s / 2, s / 2, ink)
                    ink.color = Color.argb(128, 0, 0, 0)
                    canvas.drawRect(-s / 2, s / 6, s / 2, s / 2, ink)
                    ink.color = Color.argb(85, 255, 255, 255)
                    canvas.drawRect(-s / 2, -s / 2, s / 2, -s / 3, ink)
                }
                Shape.PIXEL -> canvas.drawRect(-s / 2, -s / 2, s / 2, s / 2, ink)
                Shape.ORB -> {
                    ink.alpha = 64
                    canvas.drawCircle(0f, 0f, s / 2, ink)
                }
                Shape.RING -> {
                    ink.style = Paint.Style.STROKE
                    ink.strokeWidth = s / 11f
                    canvas.drawCircle(0f, 0f, s / 2.2f, ink)
                }
                Shape.SPARK -> canvas.drawCircle(0f, 0f, s / 2, ink)
                Shape.PLUS -> {
                    canvas.drawRect(-s / 2, -s / 6, s / 2, s / 6, ink)
                    canvas.drawRect(-s / 6, -s / 2, s / 6, s / 2, ink)
                }
            }
            canvas.restore()
        }
        return sheet
    }

    private companion object {
        const val HOLD_MS = 300L
        const val COLUMNS = 48
        const val ROWS = 27
        const val DRAWN = 60
        const val EDGE = 2
        const val CELL = DRAWN + 2 * EDGE
        val PALETTE = intArrayOf(
            0xFF8F09E6.toInt(), 0xFF8E3CC8.toInt(), 0xFFB56BFF.toInt(), 0xFF2A0B40.toInt(),
            0xFFFFFFFF.toInt(), 0xFF8E8E8E.toInt(), 0xFF3A3A3A.toInt(), 0xFF6FE3FF.toInt(), 0xFFFFB86B.toInt(),
        )
    }
}
