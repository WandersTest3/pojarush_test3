package com.wanderstest3.pojarush.controls

import android.app.Activity
import android.os.Build
import android.os.PowerManager
import android.view.KeyEvent
import android.view.WindowManager
import com.wanderstest3.pojarush.horizon.HorizonBridge

/** What the touch controls ask of a running game, Rust's or Java's. */
interface GameLink {
    /** `release`, `hotbar 1`, `mouse left down`, `slam 1 2` or `type text`. */
    fun command(line: String)
    fun look(dx: Float, dy: Float)
    fun wheel(lines: Float)
    fun cursor(x: Float, y: Float)
    fun button(button: Int, down: Boolean)
    fun hotbarSlot(x: Float, y: Float): Int
    fun isCaptured(): Boolean
    /** The game reads text now. */
    fun isTyping(): Boolean
    fun fieldTop(): Float
    fun fieldBottom(): Float
    fun hudDragStart(x: Float, y: Float): Boolean
    fun hudDragMove(x: Float, y: Float, done: Boolean)
    fun isReady(): Boolean
    fun compilingMod(): String?
}

/** The game this process runs: each has a process of its own. */
object Games {
    @Volatile var link: GameLink = HorizonBridge
}

/** The window of a running game, as what is drawn over it uses it. */
interface GameHost {
    val keyboardOpen: Boolean
    var fieldBottom: Float
    fun applyResolution()
    fun sendKey(keyCode: Int, down: Boolean, meta: Int = 0)
    fun tapKey(keyCode: Int)
    fun dispatchKeyToGame(event: KeyEvent)
}

/** Gives a game's window what the player chose for it. */
fun Activity.prepareGameWindow(settings: ControlSettings) {
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    if (settings.steadySpeed && getSystemService(PowerManager::class.java).isSustainedPerformanceModeSupported) window.setSustainedPerformanceMode(true)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) window.attributes = window.attributes.apply {
        layoutInDisplayCutoutMode = when {
            !settings.aroundCamera -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }
}
