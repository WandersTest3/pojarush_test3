package com.wanderstest3.pojarush.controls

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.wanderstest3.pojarush.horizon.ControlsHost
import com.wanderstest3.pojarush.horizon.ControlsView
import com.wanderstest3.pojarush.ui.screenSize
import kotlin.math.sin

/** The picture a layout goes to the mods site with: its controls as they are seen while playing, over
 * a landscape drawn here, with the place of the game's hotbar. */
object HudPicture {
    private const val WIDEST = 1600f

    private object Nobody : ControlsHost {
        override fun sendKey(code: Int, down: Boolean) {}
        override fun toggleKeyboard() {}
        override fun toggleMenu() {}
        override fun sendText(text: String) {}
    }

    /** On the main thread, as a view does the drawing. */
    fun of(context: Context, layout: ControlLayout): Bitmap {
        val (a, b) = screenSize(context)
        val width = maxOf(a, b)
        val height = minOf(a, b)
        val scale = (WIDEST / width).coerceAtMost(1f)
        val picture = Bitmap.createBitmap((width * scale).toInt(), (height * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        canvas.scale(scale, scale)
        landscape(canvas, width.toFloat(), height.toFloat())
        ControlsView(context, Nobody, ControlSettings(context), layout, showHandle = false).drawStill(canvas, width, height)
        return picture
    }

    private fun landscape(canvas: Canvas, width: Float, height: Float) {
        val paint = Paint()
        paint.shader = LinearGradient(0f, 0f, 0f, height, intArrayOf(0xFF3A1558.toInt(), 0xFF7A3FA0.toInt(), 0xFFC98BC4.toInt()), floatArrayOf(0f, 0.45f, 0.72f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width, height, paint)
        paint.shader = null
        // Hills made of blocks, the nearest the darkest.
        val block = height / 24f
        val hills = listOf(Triple(0.56f, 0.9f, 0xFF7C4A96.toInt()), Triple(0.66f, 2.3f, 0xFF57317A.toInt()), Triple(0.78f, 4.1f, 0xFF331A4C.toInt()))
        hills.forEach { (top, turn, color) ->
            paint.color = color
            var x = 0f
            while (x < width) {
                val wave = sin(x / width * 9f + turn) * 1.8f + sin(x / width * 23f + turn * 2f) * 0.9f
                val y = (top * height / block + wave).toInt() * block
                canvas.drawRect(x, y, x + block, height, paint)
                x += block
            }
        }
        // Where the game's hotbar is, 182 by 22 points of its interface.
        var points = 1
        while (width / (points + 1) >= 320 && height / (points + 1) >= 240) points++
        val slot = 20f * points
        val left = width / 2f - 91f * points
        val top = height - 22f * points
        paint.color = Color.argb(90, 0, 0, 0)
        canvas.drawRect(left, top, left + 182f * points, height, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = points.toFloat()
        paint.color = Color.argb(120, 255, 255, 255)
        for (n in 0 until 9) canvas.drawRect(left + points + n * slot + points / 2f, top + points * 1.5f, left + points + (n + 1) * slot - points / 2f, height - points * 1.5f, paint)
    }
}
