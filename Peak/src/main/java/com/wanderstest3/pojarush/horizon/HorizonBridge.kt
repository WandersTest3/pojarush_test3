package com.wanderstest3.pojarush.horizon

/** Binary ABI for the bundled upstream engine. Do not rename without rebuilding both ABIs. */
object HorizonBridge {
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
    @JvmStatic external fun nativeHudDragStart(x: Float, y: Float): Boolean
    @JvmStatic external fun nativeHudDragMove(x: Float, y: Float, done: Boolean)
}
