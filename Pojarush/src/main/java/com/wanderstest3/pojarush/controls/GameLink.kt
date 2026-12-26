package com.wanderstest3.pojarush.controls

import android.view.KeyEvent
import com.wanderstest3.pojarush.horizon.GameMusic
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
    val music: GameMusic
    fun applyResolution()
    fun sendKey(keyCode: Int, down: Boolean, meta: Int = 0)
    fun tapKey(keyCode: Int)
    fun dispatchKeyToGame(event: KeyEvent)
}
