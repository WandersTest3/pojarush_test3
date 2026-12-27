package com.wanderstest3.pojarush

import android.os.SystemClock

/** When what moves by itself is drawn again: at the same moments for everything on the screen, so that a skin, a bar
 * and the shapes behind them cost one picture and not one each. */
object Ticks {
    /** 12 a second, for the skins: few enough to be seen. */
    const val SKIN = 84L
    /** 24 a second, for what only drifts. */
    const val DRIFT = SKIN / 2

    /** The milliseconds until the next moment of [step]. */
    fun wait(step: Long): Long = step - SystemClock.uptimeMillis() % step
}
