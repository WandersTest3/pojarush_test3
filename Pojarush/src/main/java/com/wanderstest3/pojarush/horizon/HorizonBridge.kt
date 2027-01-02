package com.wanderstest3.pojarush.horizon

import com.wanderstest3.pojarush.controls.GameLink

object HorizonBridge : GameLink {
    @JvmStatic external fun nativeCommand(line: String)
    @JvmStatic external fun nativeLook(dx: Float, dy: Float)
    @JvmStatic external fun nativeWheel(lines: Float)
    @JvmStatic external fun nativeCursor(x: Float, y: Float)
    @JvmStatic external fun nativeButton(button: Int, down: Boolean)
    @JvmStatic external fun nativeSetScale(x: Float, y: Float)
    @JvmStatic external fun nativeHotbarSlot(x: Float, y: Float): Int
    @JvmStatic external fun nativeIsCaptured(): Boolean
    @JvmStatic external fun nativeIsReady(): Boolean
    @JvmStatic external fun nativeCompilingMod(): String?
    @JvmStatic external fun nativeSetBackground(background: Boolean)
    @JvmStatic external fun nativeQuit()
    @JvmStatic external fun nativeIsTyping(): Boolean
    @JvmStatic external fun nativeFieldBottom(): Float
    @JvmStatic external fun nativeFieldTop(): Float
    @JvmStatic external fun nativeHudDragStart(x: Float, y: Float): Boolean
    @JvmStatic external fun nativeHudDragMove(x: Float, y: Float, done: Boolean)

    override fun command(line: String) { runCatching { nativeCommand(line) } }
    override fun look(dx: Float, dy: Float) { runCatching { nativeLook(dx, dy) } }
    override fun wheel(lines: Float) { runCatching { nativeWheel(lines) } }
    override fun cursor(x: Float, y: Float) { runCatching { nativeCursor(x, y) } }
    override fun button(button: Int, down: Boolean) { runCatching { nativeButton(button, down) } }
    fun setScale(x: Float, y: Float) = runCatching { nativeSetScale(x, y) }
    override fun hotbarSlot(x: Float, y: Float): Int = runCatching { nativeHotbarSlot(x, y) }.getOrDefault(-1)
    override fun isCaptured(): Boolean = runCatching { nativeIsCaptured() }.getOrDefault(false)
    /** The game is behind another app: it goes quiet and idles. */
    fun setBackground(background: Boolean) { runCatching { nativeSetBackground(background) } }
    /** Asks the game to save its world and end. */
    fun quit() { runCatching { nativeQuit() } }
    override fun fieldBottom(): Float = runCatching { nativeFieldBottom() }.getOrDefault(1f)
    override fun fieldTop(): Float = runCatching { nativeFieldTop() }.getOrDefault(0f)
    override fun isTyping(): Boolean = runCatching { nativeIsTyping() }.getOrDefault(false)
    override fun hudDragStart(x: Float, y: Float): Boolean = runCatching { nativeHudDragStart(x, y) }.getOrDefault(false)
    override fun hudDragMove(x: Float, y: Float, done: Boolean) { runCatching { nativeHudDragMove(x, y, done) } }
    override fun isReady(): Boolean = runCatching { nativeIsReady() }.getOrDefault(false)
    private val options = com.wanderstest3.pojarush.controls.GameOptions { java.io.File(HorizonManager.gameDir, "options.txt") }
    override fun keeps(keyCode: Int): Boolean = options.keeps(keyCode)
    /** The id of the mod whose code is being compiled, on the first start with it. */
    override fun compilingMod(): String? = runCatching { nativeCompilingMod() }.getOrNull()
}
