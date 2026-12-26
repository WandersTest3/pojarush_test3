package com.wanderstest3.pojarush.javaedition

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import com.wanderstest3.pojarush.controls.Games
import kotlin.math.hypot

/** Fingers on the game's menus when the virtual mouse is off, as the Rust game takes them: the first one points
 * and clicks where it is, and a second one turns the wheel. */
class JavaTouch(private val view: View) : View.OnTouchListener {
    private var first = -1
    private var second = -1
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    /** The first finger's press waits until it is one, and not the beginning of a scroll. */
    private var waiting = false
    private var pressed = false
    private val density = view.resources.displayMetrics.density
    private val press = Runnable { press() }

    private fun press() {
        if (!waiting) return
        waiting = false
        pressed = true
        view.removeCallbacks(press)
        Games.link.button(0, true)
    }

    private fun release() {
        if (pressed) Games.link.button(0, false)
        pressed = false
    }

    private fun end() {
        view.removeCallbacks(press)
        waiting = false
        release()
        first = -1
        second = -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, e: MotionEvent): Boolean {
        if (Games.link.isCaptured()) {
            end()
            return true
        }
        val at = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                end()
                first = e.getPointerId(0)
                downX = e.x
                downY = e.y
                waiting = true
                Games.link.cursor(e.x, e.y)
                view.postDelayed(press, PRESS_MS)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (first >= 0 && second < 0) {
                second = e.getPointerId(at)
                lastY = e.getY(at)
                waiting = false
                release()
            }
            MotionEvent.ACTION_MOVE -> if (second >= 0) {
                val finger = e.findPointerIndex(second)
                if (finger >= 0) {
                    Games.link.wheel((e.getY(finger) - lastY) / (WHEEL_DP * density))
                    lastY = e.getY(finger)
                }
            } else {
                val finger = e.findPointerIndex(first)
                if (finger >= 0) {
                    if (waiting && hypot(e.getX(finger) - downX, e.getY(finger) - downY) >= SLOP_DP * density) press()
                    Games.link.cursor(e.getX(finger), e.getY(finger))
                }
            }
            MotionEvent.ACTION_POINTER_UP -> when (e.getPointerId(at)) {
                second -> second = -1
                first -> end()
            }
            MotionEvent.ACTION_UP -> {
                if (first >= 0 && second < 0) {
                    Games.link.cursor(e.x, e.y)
                    press()
                }
                end()
            }
            MotionEvent.ACTION_CANCEL -> end()
        }
        return true
    }

    private companion object {
        const val PRESS_MS = 120L
        const val SLOP_DP = 6f
        const val WHEEL_DP = 24f
    }
}
