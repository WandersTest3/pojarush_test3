package com.wanderstest3.pojarush.horizon

import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.ui.vulkanSupport

/** Phones whose OpenGL driver ends the game: Adreno 600 with the driver 502 aborts on the shaders that
 * draw the world of 26.4.1 ("cannot compute gv size for oob"). Those with Vulkan play with it instead. */
object OpenGl {
    private const val PREFS = "pojarush_opengl"
    private const val DRIVER = "driver"
    private const val CRASHED = "crashed"
    private const val INSTEAD = "instead_of_vulkan"
    private const val ABORT = "cannot compute gv size"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun broken(context: Context): Boolean {
        if (vulkanSupport(context) == null) return false
        return prefs(context).getBoolean(CRASHED, false) || isBroken(driver(context))
    }

    internal fun isBroken(driver: String) = "Adreno (TM) 6" in driver && "V@0502" in driver

    /** Whether the crash Android kept in [trace] is that one, to be told from then on. */
    fun blame(context: Context, trace: ByteArray): Boolean {
        if (ABORT !in String(trace, Charsets.ISO_8859_1) || vulkanSupport(context) == null) return false
        prefs(context).edit().putBoolean(CRASHED, true).apply()
        return true
    }

    /** Vulkan's driver ended the game as it opened: until Android changes, which brings another driver, the game opens with OpenGL. */
    fun take(context: Context): Boolean {
        if (broken(context) || ControlSettings(context).graphicsApi != "auto") return false
        prefs(context).edit().putString(INSTEAD, android.os.Build.FINGERPRINT).apply()
        return true
    }

    fun instead(context: Context): Boolean = prefs(context).getString(INSTEAD, null) == android.os.Build.FINGERPRINT

    /** The GPU and its driver as OpenGL names them, asked once for each version of Android. */
    private fun driver(context: Context): String {
        val prefs = prefs(context)
        val build = android.os.Build.FINGERPRINT
        prefs.getString(DRIVER, null)?.takeIf { it.endsWith(build) }?.let { return it }
        val found = runCatching { ask() }.getOrNull() ?: return ""
        return "$found\n$build".also { prefs.edit().putString(DRIVER, it).apply() }
    }

    private fun ask(): String? {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
        val configs = arrayOfNulls<EGLConfig>(1)
        val wanted = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE)
        if (!EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, version, 0)) return null
        val before = Triple(EGL14.eglGetCurrentContext(), EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW), EGL14.eglGetCurrentSurface(EGL14.EGL_READ))
        val shown = EGL14.eglGetCurrentDisplay()
        val gl = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        val surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        try {
            if (!EGL14.eglMakeCurrent(display, surface, surface, gl)) return null
            return GLES20.glGetString(GLES20.GL_RENDERER).orEmpty() + "\n" + GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
        } finally {
            if (shown != EGL14.EGL_NO_DISPLAY) EGL14.eglMakeCurrent(shown, before.second, before.third, before.first)
            else EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, gl)
        }
    }
}
