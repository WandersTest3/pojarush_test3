package com.wanderstest3.pojarush.controls

import android.view.Surface

/** A game in a library that thinks its window is GLFW's: Minecraft Java and Falcon. Keys, buttons and modifiers are GLFW's. */
interface GlfwGame {
    fun surface(surface: Surface?, width: Int, height: Int, refresh: Double)
    fun key(key: Int, down: Boolean, modifiers: Int)
    fun char(character: Int)
    fun button(button: Int, down: Boolean, modifiers: Int)
    fun scroll(lines: Double)
    fun cursor(x: Double, y: Double)
    fun motion(x: Double, y: Double)
    fun focus(on: Boolean)
    fun close()
    val grabbed: Boolean
    val typing: Boolean
    /** Where the text field is, from 0 (the top) to 1, or null for a game that doesn't tell. */
    val field: ClosedFloatingPointRange<Float>? get() = null
    val frames: Int
}
