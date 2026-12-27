package net.pl.peak.horizon

object HorizonBridge {
    @JvmStatic fun nativeCommand(line: String) = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeCommand(line)
    @JvmStatic fun nativeLook(dx: Float, dy: Float) = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeLook(dx, dy)
    @JvmStatic fun nativeWheel(lines: Float) = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeWheel(lines)
    @JvmStatic fun nativeCursor(x: Float, y: Float) = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeCursor(x, y)
    @JvmStatic fun nativeButton(button: Int, down: Boolean) = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeButton(button, down)
    @JvmStatic fun nativeSetScale(x: Float, y: Float) = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeSetScale(x, y)
    @JvmStatic fun nativeHotbarSlot(x: Float, y: Float): Int = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeHotbarSlot(x, y)
    @JvmStatic fun nativeIsCaptured(): Boolean = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeIsCaptured()
    @JvmStatic fun nativeIsReady(): Boolean = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeIsReady()
    @JvmStatic fun nativeCompilingMod(): String? = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeCompilingMod()
    @JvmStatic fun nativeSetBackground(background: Boolean) = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeSetBackground(background)
    @JvmStatic fun nativeQuit() = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeQuit()
    @JvmStatic fun nativeIsTyping(): Boolean = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeIsTyping()
    @JvmStatic fun nativeFieldBottom(): Float = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeFieldBottom()
    @JvmStatic fun nativeHudDragStart(x: Float, y: Float): Boolean = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeHudDragStart(x, y)
    @JvmStatic fun nativeHudDragMove(x: Float, y: Float, done: Boolean) = com.wanderstest3.pojarush.horizon.HorizonBridge.nativeHudDragMove(x, y, done)

    fun command(line: String) = runCatching { nativeCommand(line) }
    fun look(dx: Float, dy: Float) = runCatching { nativeLook(dx, dy) }
    fun wheel(lines: Float) = runCatching { nativeWheel(lines) }
    fun cursor(x: Float, y: Float) = runCatching { nativeCursor(x, y) }
    fun button(button: Int, down: Boolean) = runCatching { nativeButton(button, down) }
    fun setScale(x: Float, y: Float) = runCatching { nativeSetScale(x, y) }
    fun hotbarSlot(x: Float, y: Float): Int = runCatching { nativeHotbarSlot(x, y) }.getOrDefault(-1)
    fun isCaptured(): Boolean = runCatching { nativeIsCaptured() }.getOrDefault(false)
    /** The game is behind another app: it goes quiet and idles. */
    fun setBackground(background: Boolean) { runCatching { nativeSetBackground(background) } }
    /** Asks the game to save its world and end. */
    fun quit() { runCatching { nativeQuit() } }
    fun fieldBottom(): Float = runCatching { nativeFieldBottom() }.getOrDefault(1f)
    fun isTyping(): Boolean = runCatching { nativeIsTyping() }.getOrDefault(false)
    fun hudDragStart(x: Float, y: Float): Boolean = runCatching { nativeHudDragStart(x, y) }.getOrDefault(false)
    fun hudDragMove(x: Float, y: Float, done: Boolean) { runCatching { nativeHudDragMove(x, y, done) } }
    fun isReady(): Boolean = runCatching { nativeIsReady() }.getOrDefault(false)
    /** The id of the mod whose code is being compiled, on the first start with it. */
    fun compilingMod(): String? = runCatching { nativeCompilingMod() }.getOrNull()
}
