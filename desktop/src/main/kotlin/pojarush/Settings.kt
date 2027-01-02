package com.wanderstest3.pojarush.controls

import android.content.Context
import android.content.SharedPreferences

/** The launcher's settings that mean something on a PC, under the phone's names for them. */
class ControlSettings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("pojarush_controls", Context.MODE_PRIVATE)
    private fun text(key: String, otherwise: String) = prefs.getString(key, otherwise) ?: otherwise
    private fun put(key: String, value: Any) = prefs.edit().apply {
        when (value) {
            is String -> putString(key, value)
            is Int -> putInt(key, value)
            is Float -> putFloat(key, value)
            is Boolean -> putBoolean(key, value)
        }
    }.apply()

    /** How much memory the games' Java gets, in megabytes; 0 is for the launcher to decide. */
    var javaHeapMb: Int
        get() = prefs.getInt("java_heap_mb", 0)
        set(value) = put("java_heap_mb", value)
    var javaRenderer: String
        get() = text("java_renderer", "")
        set(value) = put("java_renderer", value)
    /** `auto`, `vulkan`, `dx12` or `opengl`. */
    var graphicsApi: String
        get() = text("graphics_api", "auto")
        set(value) = put("graphics_api", value)
    var skinModel: String
        get() = text("skin_model", "wide")
        set(value) = put("skin_model", value)
    var opening: String
        get() = text("opening", "none")
        set(value) = put("opening", value)
    var language: String
        get() = text("language", "")
        set(value) = put("language", value)
    var accentColor: Int
        get() = prefs.getInt("accent_color", ACCENT)
        set(value) = put("accent_color", value)
    var fontMode: String
        get() = text("font_mode", "minecraft")
        set(value) = put("font_mode", value)
    var customFont: String
        get() = text("custom_font", "")
        set(value) = put("custom_font", value)
    var fontScale: Float
        get() = prefs.getFloat("font_scale", FONT_SCALE)
        set(value) = put("font_scale", value)
    var menuBackground: Float
        get() = prefs.getFloat("menu_background", 0.50f)
        set(value) = put("menu_background", value)
    var menuBlur: Float
        get() = prefs.getFloat("menu_blur", 12f)
        set(value) = put("menu_blur", value)
    var wallpaper: String
        get() = text("wallpaper", "")
        set(value) = put("wallpaper", value)
    var wallpaperDim: Float
        get() = prefs.getFloat("wallpaper_dim", 0.35f)
        set(value) = put("wallpaper_dim", value)
    var cleanLogs: Boolean
        get() = prefs.getBoolean("clean_logs", true)
        set(value) = put("clean_logs", value)
    /** Everybody who plays with Pojarush is seen by the others. */
    val showToPlayers: Boolean get() = prefs.getBoolean("show_to_players", true)

    companion object {
        const val FONT_SCALE = 0.90f
        const val ACCENT = 0xFF57197F.toInt()
    }
}
