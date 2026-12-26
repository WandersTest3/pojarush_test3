package com.wanderstest3.pojarush.javaedition

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.wanderstest3.pojarush.controls.ControlSettings
import kotlin.math.abs
import kotlin.math.hypot

/** A controller as the keyboard and mouse Minecraft Java knows, laid out as the console editions. */
class JavaGamepad(private val link: JavaLink, context: Context) {
    private val settings = ControlSettings(context)
    private val handler = Handler(Looper.getMainLooper())
    private var leftX = 0f
    private var leftY = 0f
    private var rightX = 0f
    private var rightY = 0f
    private val held = HashSet<String>()
    private var cursorX = -1f
    private var cursorY = -1f
    private var ticking = false
    private var last = 0L

    private val tick = object : Runnable {
        override fun run() {
            val now = android.os.SystemClock.uptimeMillis()
            val dt = (now - last).coerceIn(1, 50) / 1000f
            last = now
            if (link.isCaptured()) {
                if (rightX != 0f || rightY != 0f) link.look(curve(rightX) * LOOK * dt * settings.lookSensitivity, curve(rightY) * LOOK * dt * settings.lookSensitivity)
            } else {
                val x = if (leftX != 0f || leftY != 0f) leftX else rightX
                val y = if (leftX != 0f || leftY != 0f) leftY else rightY
                if (x != 0f || y != 0f) point(x * POINT * dt, y * POINT * dt)
            }
            if (leftX != 0f || leftY != 0f || rightX != 0f || rightY != 0f) handler.postDelayed(this, 8) else ticking = false
        }
    }

    private fun curve(v: Float) = v * abs(v)

    private fun point(dx: Float, dy: Float) {
        val width = link.width / link.scaleX
        val height = link.height / link.scaleY
        if (cursorX < 0) {
            cursorX = width / 2
            cursorY = height / 2
        }
        cursorX = (cursorX + dx).coerceIn(0f, width - 1)
        cursorY = (cursorY + dy).coerceIn(0f, height - 1)
        link.cursor(cursorX, cursorY)
    }

    private fun hold(name: String, down: Boolean, act: (Boolean) -> Unit) {
        if (down == name in held) return
        if (down) held += name else held -= name
        act(down)
    }

    private fun mouse(name: String, button: Int, down: Boolean) = hold(name, down) { link.button(button, it) }
    private fun key(name: String, key: Int, down: Boolean) = hold(name, down) { link.key(key, it) }

    private var slot = 0

    fun key(event: KeyEvent): Boolean {
        val down = when (event.action) {
            KeyEvent.ACTION_DOWN -> true
            KeyEvent.ACTION_UP -> false
            else -> return false
        }
        if (down && event.repeatCount > 0) return true
        val playing = link.isCaptured()
        when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> if (playing || "a-key" in held) key("a-key", 32, down) else mouse("a", 0, down)
            KeyEvent.KEYCODE_BUTTON_B -> if (playing) key("b", 81, down) else key("b-esc", 256, down)
            KeyEvent.KEYCODE_BUTTON_X -> if (playing) key("x", 67, down) else mouse("x-right", 1, down)
            KeyEvent.KEYCODE_BUTTON_Y -> key("y", 69, down)
            KeyEvent.KEYCODE_BUTTON_L1 -> if (down) select(-1)
            KeyEvent.KEYCODE_BUTTON_R1 -> if (down) select(1)
            KeyEvent.KEYCODE_BUTTON_L2 -> mouse("l2", 1, down)
            KeyEvent.KEYCODE_BUTTON_R2 -> mouse("r2", 0, down)
            KeyEvent.KEYCODE_BUTTON_THUMBL -> key("ls", 294, down)
            KeyEvent.KEYCODE_BUTTON_THUMBR -> key("rs", 340, down)
            KeyEvent.KEYCODE_BUTTON_START -> key("start", 256, down)
            KeyEvent.KEYCODE_BUTTON_SELECT -> key("select", 258, down)
            KeyEvent.KEYCODE_DPAD_UP -> key("up", 294, down)
            KeyEvent.KEYCODE_DPAD_DOWN -> key("down", 340, down)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) select(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) select(1)
            else -> return false
        }
        return true
    }

    private fun select(by: Int) {
        if (link.isCaptured()) link.wheel(-by.toFloat())
        else link.wheel(by.toFloat())
    }

    private fun axis(event: MotionEvent, axis: Int): Float {
        val flat = event.device?.getMotionRange(axis, event.source)?.flat ?: 0f
        return event.getAxisValue(axis).let { if (abs(it) > flat) it else 0f }
    }

    private fun stick(x: Float, y: Float): Pair<Float, Float> {
        val length = hypot(x, y)
        if (length < DEAD) return 0f to 0f
        val scaled = ((length - DEAD) / (1 - DEAD)).coerceAtMost(1f) / length
        return x * scaled to y * scaled
    }

    fun motion(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_MOVE) return false
        stick(axis(event, MotionEvent.AXIS_X), axis(event, MotionEvent.AXIS_Y)).let { (x, y) ->
            leftX = x
            leftY = y
        }
        stick(axis(event, MotionEvent.AXIS_Z), axis(event, MotionEvent.AXIS_RZ)).let { (x, y) ->
            rightX = x
            rightY = y
        }
        val playing = link.isCaptured()
        key("w", 87, playing && leftY < -WALK)
        key("s", 83, playing && leftY > WALK)
        key("a-left", 65, playing && leftX < -WALK)
        key("d", 68, playing && leftX > WALK)
        mouse("rt", 0, maxOf(axis(event, MotionEvent.AXIS_RTRIGGER), axis(event, MotionEvent.AXIS_GAS)) > 0.4f)
        mouse("lt", 1, maxOf(axis(event, MotionEvent.AXIS_LTRIGGER), axis(event, MotionEvent.AXIS_BRAKE)) > 0.4f)
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        hold("hat-x", abs(hatX) > 0.5f) { if (it) select(if (hatX > 0) 1 else -1) }
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        key("hat-up", 294, hatY < -0.5f)
        key("hat-down", 340, hatY > 0.5f)
        if (!ticking && (leftX != 0f || leftY != 0f || rightX != 0f || rightY != 0f)) {
            ticking = true
            last = android.os.SystemClock.uptimeMillis()
            handler.post(tick)
        }
        return event.device?.let { it.sources and InputDevice.SOURCE_JOYSTICK != 0 } ?: true
    }

    private companion object {
        const val DEAD = 0.18f
        const val WALK = 0.35f
        /** Pixels a second with the stick all the way. */
        const val LOOK = 1500f
        const val POINT = 900f
    }
}
