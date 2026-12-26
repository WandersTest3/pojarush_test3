package com.wanderstest3.pojarush.javaedition

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.Surface
import com.wanderstest3.pojarush.LinkOpener
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.controls.GameLink
import com.wanderstest3.pojarush.controls.Keycodes
import java.io.File

/** `libpojarush_java.so` (java-engine/bridge): the window, input and start of Minecraft Java. */
@SuppressLint("StaticFieldLeak")
object JavaBridge {
    /** The application's, never an activity's. */
    @Volatile private var context: Context? = null

    val loaded: Boolean by lazy { runCatching { System.loadLibrary("pojarush_java") }.isSuccess }

    fun attach(app: Context) {
        context = app.applicationContext
    }

    @JvmStatic external fun nativeStart(home: String, folder: String, mainClass: String, options: Array<String>, arguments: Array<String>, log: String, exitFile: String): Boolean
    @JvmStatic external fun nativeSurface(surface: Surface?, width: Int, height: Int, refresh: Double)
    /** [action]: 1 down, 0 up. [key] and [modifiers] are GLFW's. */
    @JvmStatic external fun nativeKey(key: Int, action: Int, modifiers: Int)
    @JvmStatic external fun nativeChar(character: Int)
    @JvmStatic external fun nativeButton(button: Int, down: Boolean, modifiers: Int)
    @JvmStatic external fun nativeScroll(x: Double, y: Double)
    @JvmStatic external fun nativeCursor(x: Double, y: Double)
    @JvmStatic external fun nativeMotion(x: Double, y: Double)
    @JvmStatic external fun nativeFocus(focus: Boolean)
    @JvmStatic external fun nativeClose()
    @JvmStatic external fun nativeIsGrabbed(): Boolean
    @JvmStatic external fun nativeIsTyping(): Boolean
    @JvmStatic external fun nativeFrames(): Int
    @JvmStatic external fun nativeVulkan(library: String?): String?
    @JvmStatic external fun nativeOpen(library: String)

    /** Called from the game's threads. */
    @JvmStatic
    fun clipboardText(): String {
        val clipboard = context?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
    }

    @JvmStatic
    fun setClipboardText(text: String) {
        val clipboard = context?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Minecraft", text))
    }

    @JvmStatic
    fun openUrl(url: String) {
        context?.let { LinkOpener.open(it, url) }
    }
}

/** Minecraft Java behind the touch controls. [guesses]: this version (up to 1.12.2) only says that a screen may
 * have something to write in, which counts for who wants the keyboard to open by itself. */
class JavaLink(private val gameDir: File, private val guesses: Boolean, private val settings: ControlSettings) : GameLink {
    private val handler = Handler(Looper.getMainLooper())
    private val keys = HashSet<Int>()
    private val buttons = HashSet<Int>()
    private var modifiers = 0

    /** From the screen's points to the game's window. */
    var scaleX = 1f
    var scaleY = 1f
    var width = 1
    var height = 1

    private fun modifierOf(key: Int) = when (key) {
        340, 344 -> 1
        341, 345 -> 2
        342, 346 -> 4
        343, 347 -> 8
        else -> 0
    }

    /** [key] is GLFW's. */
    fun key(key: Int, down: Boolean) {
        modifierOf(key).let { if (it != 0) modifiers = if (down) modifiers or it else modifiers and it.inv() }
        if (down) keys += key else keys -= key
        JavaBridge.nativeKey(key, if (down) 1 else 0, modifiers)
    }

    fun androidKey(code: Int, down: Boolean) {
        Keycodes.glfwCode(code)?.let { key(it, down) }
    }

    /** A key of a real or of the phone's keyboard, with the letter it writes. */
    fun event(event: KeyEvent) {
        if (event.action == KeyEvent.ACTION_MULTIPLE) return
        val down = event.action == KeyEvent.ACTION_DOWN
        if (!(down && event.repeatCount > 0 && Keycodes.glfwCode(event.keyCode)?.let { modifierOf(it) } != 0)) androidKey(event.keyCode, down)
        if (down && !event.isCtrlPressed) event.unicodeChar.let { if (it >= 32 && it != 127) JavaBridge.nativeChar(it) }
    }

    private fun tap(key: Int, after: Long = 0) {
        handler.postDelayed({ key(key, true) }, after)
        handler.postDelayed({ key(key, false) }, after + TICK)
    }

    private fun click(after: Long) {
        handler.postDelayed({ button(0, true) }, after)
        handler.postDelayed({ button(0, false) }, after + TICK)
    }

    override fun command(line: String) {
        val words = line.split(' ')
        when (words[0]) {
            "release" -> {
                keys.toList().forEach { key(it, false) }
                buttons.toList().forEach { button(it, false) }
            }
            "hotbar" -> words.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..9 }?.let { tap(ONE + it - 1) }
            "mouse" -> button(
                when (words.getOrNull(1)) {
                    "right" -> 1
                    "middle" -> 2
                    "back" -> 3
                    "forward" -> 4
                    else -> 0
                },
                words.getOrNull(2) == "down",
            )
            "slam" -> {
                val breaker = words.getOrNull(1)?.toIntOrNull() ?: return
                val mace = words.getOrNull(2)?.toIntOrNull() ?: return
                tap(ONE + breaker - 1)
                click(TICK + 5)
                tap(ONE + mace - 1, 2 * TICK + 10)
                click(3 * TICK + 15)
            }
            "type" -> line.substringAfter(' ', "").codePoints().forEach { JavaBridge.nativeChar(it) }
        }
    }

    override fun look(dx: Float, dy: Float) = JavaBridge.nativeMotion(dx.toDouble(), dy.toDouble())
    override fun wheel(lines: Float) = JavaBridge.nativeScroll(0.0, lines.toDouble())
    override fun cursor(x: Float, y: Float) {
        pointerX = x
        pointerY = y
        JavaBridge.nativeCursor((x * scaleX).toDouble(), (y * scaleY).toDouble())
    }

    /** Where the pointer was last, or -1: a game that just opened its window hasn't heard. */
    private var pointerX = -1f
    private var pointerY = -1f

    override fun button(button: Int, down: Boolean) {
        lateRelease.remove(button)?.let {
            handler.removeCallbacks(it)
            it.run()
        }
        if (down && pointerX >= 0f && !isCaptured()) cursor(pointerX, pointerY)
        if (down) buttons += button else if (!buttons.remove(button)) return
        val now = SystemClock.uptimeMillis()
        if (down) pressedAt[button] = now
        val early = PRESS - (now - (pressedAt[button] ?: 0L))
        if (down || early <= 0) JavaBridge.nativeButton(button, down, modifiers)
        else Runnable {
            lateRelease.remove(button)
            JavaBridge.nativeButton(button, false, modifiers)
        }.let {
            lateRelease[button] = it
            handler.postDelayed(it, early)
        }
    }

    /** A tap is shorter than a tick, and lists of versions up to 1.6 only take a click they see held. */
    private val pressedAt = HashMap<Int, Long>()
    private val lateRelease = HashMap<Int, Runnable>()

    /** The hotbar is 182 by 22 points of the game's interface, at the bottom in the middle. */
    override fun hotbarSlot(x: Float, y: Float): Int {
        val scale = guiScale()
        val left = width / 2f - 91 * scale
        val px = x * scaleX - left
        if (y * scaleY < height - 22 * scale || px < 0 || px >= 182 * scale) return -1
        return ((px - scale) / (20 * scale)).toInt().coerceIn(0, 8)
    }

    private var optionsRead = 0L
    private var wanted = 0

    private fun guiScale(): Int {
        val options = File(gameDir, "options.txt")
        val changed = options.lastModified()
        if (changed != optionsRead) {
            optionsRead = changed
            wanted = runCatching { options.useLines { lines -> lines.firstOrNull { it.startsWith("guiScale:") }?.substringAfter(':')?.trim()?.toIntOrNull() } }.getOrNull() ?: 0
        }
        var scale = 1
        while (scale != wanted && scale < width && scale < height && width / (scale + 1) >= 320 && height / (scale + 1) >= 240) scale++
        return scale
    }

    override fun isCaptured(): Boolean = JavaBridge.nativeIsGrabbed()
    override fun isTyping(): Boolean = JavaBridge.nativeIsTyping() && (!guesses || settings.autoKeyboard)
    override fun fieldTop(): Float = 0f
    override fun fieldBottom(): Float = 1f
    override fun hudDragStart(x: Float, y: Float): Boolean = false
    override fun hudDragMove(x: Float, y: Float, done: Boolean) {}
    override fun isReady(): Boolean = JavaBridge.nativeFrames() > 2
    override fun compilingMod(): String? = null

    private companion object {
        const val ONE = 49
        /** A game tick: what is pressed and let go within one is not seen by old versions. */
        const val TICK = 55L
        const val PRESS = 80L
    }
}
