package com.wanderstest3.pojarush.controls

import android.app.Activity
import android.os.Build
import android.os.PowerManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.WindowManager
import com.wanderstest3.pojarush.horizon.HorizonBridge
import java.io.File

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
    /** Whether the game turns the key's action on and off at each press, instead of while it is down. */
    fun keeps(keyCode: Int): Boolean
    fun compilingMod(): String?
}

/** What the controls need to know of a game's `options.txt`, read again when it changes. */
class GameOptions(private val file: () -> File) {
    private var read = 0L
    private var values = emptyMap<String, String>()

    operator fun get(name: String): String? {
        val now = file()
        val changed = now.lastModified()
        if (changed != read) {
            read = changed
            values = runCatching { now.useLines { lines -> lines.filter { line -> NAMES.any { line.startsWith("$it:") } }.associate { it.substringBefore(':') to it.substringAfter(':').trim() } } }.getOrDefault(emptyMap())
        }
        return values[name]
    }

    /** Whether running or sneaking, with their usual keys, stays on after one press. */
    fun keeps(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_CTRL_LEFT -> this["toggleSprint"] == "true" && this["key_key.sprint"].let { it == null || it.startsWith("key.keyboard.left.control") }
        KeyEvent.KEYCODE_SHIFT_LEFT -> this["toggleCrouch"] == "true" && this["key_key.sneak"].let { it == null || it.startsWith("key.keyboard.left.shift") }
        else -> false
    }

    /** Whether [keyCode] opens the chat, as the player set it. */
    fun opensChat(keyCode: Int): Boolean = listOf("key_key.chat" to KeyEvent.KEYCODE_T, "key_key.command" to KeyEvent.KEYCODE_SLASH).any { (name, usual) ->
        val set = this[name]?.takeIf { it.startsWith("key.keyboard.") }?.removePrefix("key.keyboard.")
        keyCode == (if (set == null) usual else KeyEvent.keyCodeFromString("KEYCODE_" + set.uppercase().replace('.', '_')))
    }

    private companion object {
        val NAMES = listOf("guiScale", "toggleSprint", "toggleCrouch", "key_key.sprint", "key_key.sneak", "key_key.chat", "key_key.command")
    }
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

/** Android turns a mouse's right button into Back; with the pointer captured some phones say so of a device that only moves. */
val KeyEvent.fromMouse: Boolean
    get() = isFromSource(InputDevice.SOURCE_MOUSE) || isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
        device?.let { !it.isVirtual && it.keyboardType != InputDevice.KEYBOARD_TYPE_ALPHABETIC && (it.supportsSource(InputDevice.SOURCE_MOUSE) || it.supportsSource(InputDevice.SOURCE_MOUSE_RELATIVE)) } == true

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
