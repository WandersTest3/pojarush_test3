package com.wanderstest3.pojarush.falcon

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Surface
import com.wanderstest3.pojarush.LinkOpener
import com.wanderstest3.pojarush.controls.GlfwGame

/** `libfalcon_game.so` (falcon/README.md): Falcon, by Literal and the Falcon contributors, and its window and input. */
@SuppressLint("StaticFieldLeak")
object FalconBridge : GlfwGame {
    /** The application's, never an activity's. */
    @Volatile private var context: Context? = null

    val loaded: Boolean by lazy { runCatching { System.loadLibrary("falcon_game") }.isSuccess }

    /** What the game said before it ended, if it couldn't go on. */
    @Volatile var error: String? = null
        private set

    fun attach(app: Context) {
        context = app.applicationContext
    }

    /** Runs the game to its end, on the calling thread. Texts are UTF-8. */
    @JvmStatic external fun nativeRun(arguments: Array<ByteArray>, token: ByteArray): Int
    @JvmStatic private external fun nativeSurface(surface: Surface?)
    @JvmStatic private external fun nativeKey(key: Int, down: Boolean, modifiers: Int)
    @JvmStatic private external fun nativeChar(character: Int)
    @JvmStatic private external fun nativeButton(button: Int, down: Boolean, modifiers: Int)
    @JvmStatic private external fun nativeScroll(x: Double, y: Double)
    @JvmStatic private external fun nativeCursor(x: Double, y: Double)
    @JvmStatic private external fun nativeMotion(x: Double, y: Double)
    @JvmStatic private external fun nativeIsGrabbed(): Boolean
    @JvmStatic private external fun nativeIsTyping(): Boolean
    @JvmStatic private external fun nativeField(at: FloatArray)
    @JvmStatic private external fun nativeFrames(): Int
    @JvmStatic private external fun nativeClose()

    override fun surface(surface: Surface?, width: Int, height: Int, refresh: Double) = nativeSurface(surface)
    override fun key(key: Int, down: Boolean, modifiers: Int) = nativeKey(key, down, modifiers)
    override fun char(character: Int) = nativeChar(character)
    override fun button(button: Int, down: Boolean, modifiers: Int) = nativeButton(button, down, modifiers)
    override fun scroll(lines: Double) = nativeScroll(0.0, lines)
    override fun cursor(x: Double, y: Double) = nativeCursor(x, y)
    override fun motion(x: Double, y: Double) = nativeMotion(x, y)
    override fun focus(on: Boolean) {}
    override fun close() = nativeClose()
    override val grabbed get() = nativeIsGrabbed()
    override val typing get() = nativeIsTyping()
    private val at = FloatArray(2)
    override val field: ClosedFloatingPointRange<Float> get() = nativeField(at).let { at[0]..at[1] }
    override val frames get() = nativeFrames()

    // Called from the game's threads.

    @JvmStatic
    fun openUrl(url: ByteArray) {
        context?.let { LinkOpener.open(it, String(url)) }
    }

    @JvmStatic
    fun showError(message: ByteArray) {
        error = String(message)
    }

    @JvmStatic
    fun getClipboard(): ByteArray {
        val clipboard = context?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        return clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().toByteArray()
    }

    @JvmStatic
    fun setClipboard(text: ByteArray) {
        (context?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("Falcon", String(text)))
    }
}
