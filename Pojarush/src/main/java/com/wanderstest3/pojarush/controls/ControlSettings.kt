package com.wanderstest3.pojarush.controls

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.horizon.RustVersion
import java.io.File

class ControlSettings(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var layout: String
        get() = prefs.getString("layout", DefaultLayout.ID) ?: DefaultLayout.ID
        set(v) = prefs.edit().putString("layout", v).apply()
    var opacity: Float
        get() = prefs.getFloat("opacity", 1.00f)
        set(v) = prefs.edit().putFloat("opacity", v).apply()
    var buttonScale: Float
        get() = prefs.getFloat("button_scale", 1.00f)
        set(v) = prefs.edit().putFloat("button_scale", v).apply()
    var lookSensitivity: Float
        get() = prefs.getFloat("look_sensitivity", 1.00f).coerceIn(0.10f, 2.00f)
        set(v) = prefs.edit().putFloat("look_sensitivity", v.coerceIn(0.10f, 2.00f)).apply()
    var longPressMs: Int
        get() = prefs.getInt("long_press_ms", 350)
        set(v) = prefs.edit().putInt("long_press_ms", v).apply()
    var tapToUse: Boolean
        get() = prefs.getBoolean("tap_to_use", true)
        set(v) = prefs.edit().putBoolean("tap_to_use", v).apply()
    var vibrate: Boolean
        get() = prefs.getBoolean("vibrate", false)
        set(v) = prefs.edit().putBoolean("vibrate", v).apply()
    /** Tapping the hotbar selects its slot: always on. */
    val hotbarTouch: Boolean get() = true
    var virtualMouse: Boolean
        get() = prefs.getBoolean("virtual_mouse", true)
        set(v) = prefs.edit().putBoolean("virtual_mouse", v).apply()
    var mouseSpeed: Float
        get() = prefs.getFloat("mouse_speed", 1.75f)
        set(v) = prefs.edit().putFloat("mouse_speed", v).apply()
    var cursorSize: Float
        get() = prefs.getFloat("cursor_size", 0.80f)
        set(v) = prefs.edit().putFloat("cursor_size", v).apply()
    var tapToClick: Boolean
        get() = prefs.getBoolean("tap_to_click", true)
        set(v) = prefs.edit().putBoolean("tap_to_click", v).apply()
    var renderScale: Float
        get() = prefs.getFloat("render_scale", 1.00f)
        set(v) = prefs.edit().putFloat("render_scale", v).apply()
    var fixedResolution: Boolean
        get() = prefs.getBoolean("fixed_resolution", false)
        set(v) = prefs.edit().putBoolean("fixed_resolution", v).apply()
    var fixedWidth: Int
        get() = prefs.getInt("fixed_width", 1280)
        set(v) = prefs.edit().putInt("fixed_width", v).apply()
    var fixedHeight: Int
        get() = prefs.getInt("fixed_height", 720)
        set(v) = prefs.edit().putInt("fixed_height", v).apply()
    var menuX: Float
        get() = prefs.getFloat("menu_x", 0.50f)
        set(v) = prefs.edit().putFloat("menu_x", v).apply()
    var menuY: Float
        get() = prefs.getFloat("menu_y", 0.00f)
        set(v) = prefs.edit().putFloat("menu_y", v).apply()
    var cursorImage: String
        get() = com.wanderstest3.pojarush.Media.relocated(prefs.getString("cursor_image", "").orEmpty(), "cursor_image")
        set(v) = prefs.edit().putString("cursor_image", v).apply()
    var javaHeapMb: Int
        get() = prefs.getInt("java_heap_mb", 0)
        set(v) = prefs.edit().putInt("java_heap_mb", v).apply()
    /** The renderer of every Java version without one of its own, or empty for the launcher's choice. */
    var javaRenderer: String
        get() = prefs.getString("java_renderer", "").orEmpty()
        set(v) = prefs.edit().putString("java_renderer", v).apply()
    /** Each Minecraft in Rust has its own: until it is chosen for one, it is the newest's. */
    var graphicsApi: String
        get() = (prefs.getString(graphicsKey, null) ?: prefs.getString("graphics_api", null))?.takeIf { it in GRAPHICS_APIS } ?: "auto"
        set(v) = prefs.edit().putString(graphicsKey, v).apply()
    private val graphicsKey: String get() = HorizonManager.version.let { if (it == RustVersion.newest) "graphics_api" else "graphics_api-${it.game}" }
    /** The Vulkan driver the games are drawn with (VulkanDrivers), or empty for the phone's own. */
    var vulkanDriver: String
        get() = prefs.getString("vulkan_driver", "").orEmpty()
        set(v) = prefs.edit().putString("vulkan_driver", v).apply()
    /** Whether Minecraft Java waits for the screen before each frame, one of [VSYNCS]. */
    var javaVsync: String
        get() = prefs.getString("java_vsync", "auto")?.takeIf { it in VSYNCS } ?: "auto"
        set(v) = prefs.edit().putString("java_vsync", v).apply()
    /** Minecraft Java is drawn away from the phone's slowest cores. */
    var fastCores: Boolean
        get() = prefs.getBoolean("fast_cores", false)
        set(v) = prefs.edit().putBoolean("fast_cores", v).apply()
    /** Minecraft Java is drawn on a TextureView, for phones where its usual window shows nothing or freezes. */
    var textureView: Boolean
        get() = prefs.getBoolean("texture_view", false)
        set(v) = prefs.edit().putBoolean("texture_view", v).apply()
    /** The phone keeps a speed it can hold, instead of a higher one until it gets hot. */
    var steadySpeed: Boolean
        get() = prefs.getBoolean("steady_speed", false)
        set(v) = prefs.edit().putBoolean("steady_speed", v).apply()
    /** The game also takes the part of the screen where the camera is. */
    var aroundCamera: Boolean
        get() = prefs.getBoolean("around_camera", true)
        set(v) = prefs.edit().putBoolean("around_camera", v).apply()
    var cursorCenter: Boolean
        get() = prefs.getBoolean("cursor_center", false)
        set(v) = prefs.edit().putBoolean("cursor_center", v).apply()
    var controlsHidden: Boolean
        get() = prefs.getBoolean("controls_hidden", false)
        set(v) = prefs.edit().putBoolean("controls_hidden", v).apply()
    var screenTouch: Boolean
        get() = prefs.getBoolean("screen_touch", true)
        set(v) = prefs.edit().putBoolean("screen_touch", v).apply()
    var holdToMine: Boolean
        get() = prefs.getBoolean("hold_to_mine", false)
        set(v) = prefs.edit().putBoolean("hold_to_mine", v).apply()
    var bedrockDrop: Boolean
        get() = prefs.getBoolean("bedrock_drop", true)
        set(v) = prefs.edit().putBoolean("bedrock_drop", v).apply()
    var bedrockDropMs: Int
        get() = prefs.getInt("bedrock_drop_ms", 200).coerceIn(50, 600)
        set(v) = prefs.edit().putInt("bedrock_drop_ms", v.coerceIn(50, 1000)).apply()
    /** The phone's keyboard opens by itself with a text field; off, on a tap on the field. */
    var autoKeyboard: Boolean
        get() = prefs.getBoolean("auto_keyboard", false)
        set(v) = prefs.edit().putBoolean("auto_keyboard", v).apply()
    /** What the game is played with, one of [INPUT_DEVICES]: whether the touch controls show. */
    var inputDevice: String
        get() = prefs.getString("input_device", "auto")?.takeIf { it in INPUT_DEVICES } ?: "auto"
        set(v) = prefs.edit().putString("input_device", v).apply()
    var gyro: Boolean
        get() = prefs.getBoolean("gyro", false)
        set(v) = prefs.edit().putBoolean("gyro", v).apply()
    var gyroSensitivity: Float
        get() = prefs.getFloat("gyro_sensitivity", 1.00f).coerceIn(0.10f, 3.00f)
        set(v) = prefs.edit().putFloat("gyro_sensitivity", v.coerceIn(0.10f, 3.00f)).apply()
    var gyroInvertY: Boolean
        get() = prefs.getBoolean("gyro_invert_y", false)
        set(v) = prefs.edit().putBoolean("gyro_invert_y", v).apply()
    var hotbarSwap: Boolean
        get() = prefs.getBoolean("hotbar_swap", true)
        set(v) = prefs.edit().putBoolean("hotbar_swap", v).apply()
    var menuSize: Float
        get() = prefs.getFloat("menu_size", 40f).coerceIn(20f, 80f)
        set(v) = prefs.edit().putFloat("menu_size", v.coerceIn(20f, 80f)).apply()
    var menuOpacity: Float
        get() = prefs.getFloat("menu_opacity", 0.50f).coerceIn(0.05f, 1.00f)
        set(v) = prefs.edit().putFloat("menu_opacity", v.coerceIn(0.05f, 1.00f)).apply()
    var menuRadius: Float
        get() = prefs.getFloat("menu_radius", 0.25f).coerceIn(0f, 0.50f)
        set(v) = prefs.edit().putFloat("menu_radius", v.coerceIn(0f, 0.50f)).apply()
    var menuColor: Int
        get() = prefs.getInt("menu_color", 0xFF8F09E6.toInt())
        set(v) = prefs.edit().putInt("menu_color", v).apply()
    var menuIcon: String
        get() = com.wanderstest3.pojarush.Media.relocated(prefs.getString("menu_icon", "").orEmpty(), "menu-button")
        set(v) = prefs.edit().putString("menu_icon", v).apply()
    var menuBlur: Float
        get() = prefs.getFloat("menu_blur", 8f).coerceIn(0f, 10f)
        set(v) = prefs.edit().putFloat("menu_blur", v.coerceIn(0f, 10f)).apply()
    /** The one border colour of versions before 3.0.3, which [Migrations] gives to each control. */
    var borderCustom: Boolean
        get() = prefs.getBoolean("border_custom", false)
        set(v) = prefs.edit().putBoolean("border_custom", v).apply()
    var borderColor: Int
        get() = prefs.getInt("border_color", 0xFF57197F.toInt())
        set(v) = prefs.edit().putInt("border_color", v or 0xFF000000.toInt()).apply()
    var accentColor: Int
        get() = prefs.getInt("accent_color", 0xFF57197F.toInt())
        set(v) = prefs.edit().putInt("accent_color", v or 0xFF000000.toInt()).apply()
    var savedColors: List<Int?>
        get() = (prefs.getString("saved_colors", "") ?: "").split(',').let { parts ->
            List(8) { i -> parts.getOrNull(i)?.takeIf { it.isNotBlank() }?.toLongOrNull(16)?.toInt() }
        }
        set(v) = prefs.edit().putString("saved_colors", v.take(8).joinToString(",") { c -> c?.let { String.format("%08X", it) } ?: "" }).apply()
    var skinModel: String
        get() = prefs.getString("skin_model", "wide")?.takeIf { it == "wide" || it == "slim" } ?: "wide"
        set(v) = prefs.edit().putString("skin_model", v).apply()
    var gameDate: String
        get() = prefs.getString("game_date", "").orEmpty()
        set(v) = prefs.edit().putString("game_date", v).apply()
    var textActions: Boolean
        get() = prefs.getBoolean("text_actions", false)
        set(v) = prefs.edit().putBoolean("text_actions", v).apply()

    var menuBackground: Float
        get() = prefs.getFloat("menu_background", 0.50f).coerceIn(0f, 1.00f)
        set(v) = prefs.edit().putFloat("menu_background", v.coerceIn(0f, 1.00f)).apply()
    var minecraftFont: Boolean
        get() = prefs.getBoolean("minecraft_font", true)
        set(v) = prefs.edit().putBoolean("minecraft_font", v).apply()
    var customFont: String
        get() = prefs.getString("custom_font", "").orEmpty()
        set(v) = prefs.edit().putString("custom_font", v).apply()
    var fontScale: Float
        get() = prefs.getFloat("font_scale", FONT_SCALE).coerceIn(0.70f, 1.50f)
        set(v) = prefs.edit().putFloat("font_scale", v.coerceIn(0.70f, 1.50f)).apply()
    var language: String
        get() = prefs.getString("language", "").orEmpty()
        set(v) = prefs.edit().putString("language", v).apply()
    var cleanLogs: Boolean
        get() = prefs.getBoolean("clean_logs", true)
        set(v) = prefs.edit().putBoolean("clean_logs", v).apply()
    var fontMode: String
        get() = prefs.getString("font_mode", null) ?: when {
            customFont.isNotEmpty() -> "custom"
            minecraftFont -> "minecraft"
            else -> "system"
        }
        set(v) = prefs.edit().putString("font_mode", v).apply()
    var mirrorSize: Boolean
        get() = prefs.getBoolean("mirror_size", false)
        set(v) = prefs.edit().putBoolean("mirror_size", v).apply()
    var wallpaper: String
        get() = com.wanderstest3.pojarush.Media.relocated(prefs.getString("wallpaper", "").orEmpty(), "wallpaper")
        set(v) = prefs.edit().putString("wallpaper", v).apply()
    var wallpaperDim: Float
        get() = prefs.getFloat("wallpaper_dim", 0.20f).coerceIn(0f, 0.90f)
        set(v) = prefs.edit().putFloat("wallpaper_dim", v.coerceIn(0f, 0.90f)).apply()
    var wallpaperVolume: Float
        get() = prefs.getFloat("wallpaper_volume", 0f).coerceIn(0f, 1f)
        set(v) = prefs.edit().putFloat("wallpaper_volume", v.coerceIn(0f, 1f)).apply()
    var menuMusicVolume: Float
        get() = prefs.getFloat("menu_music_volume", 0.80f).coerceIn(0f, 1f)
        set(v) = prefs.edit().putFloat("menu_music_volume", v.coerceIn(0f, 1f)).apply()
    var musicShuffle: Boolean
        get() = prefs.getBoolean("music_shuffle", false)
        set(v) = prefs.edit().putBoolean("music_shuffle", v).apply()
    /** `OFF`, `ALL` or `ONE`. */
    var musicRepeat: String
        get() = prefs.getString("music_repeat", "ALL").orEmpty()
        set(v) = prefs.edit().putString("music_repeat", v).apply()
    /** The music sounds as from another room, and by how much. */
    var musicMuffled: Boolean
        get() = prefs.getBoolean("music_muffled", false)
        set(v) = prefs.edit().putBoolean("music_muffled", v).apply()
    var musicMuffle: Float
        get() = prefs.getFloat("music_muffle", 0.40f).coerceIn(0f, 1f)
        set(v) = prefs.edit().putFloat("music_muffle", v.coerceIn(0f, 1f)).apply()
    var musicBassOn: Boolean
        get() = prefs.getBoolean("music_bass_on", false)
        set(v) = prefs.edit().putBoolean("music_bass_on", v).apply()
    var musicBass: Float
        get() = prefs.getFloat("music_bass", 0.80f).coerceIn(0f, 1f)
        set(v) = prefs.edit().putFloat("music_bass", v.coerceIn(0f, 1f)).apply()
    /** Other players of Pojarush always see this one's skin, cape and icon (Players), except a test's. */
    val showToPlayers: Boolean get() = !com.wanderstest3.pojarush.BuildConfig.DEBUG || prefs.getBoolean("show_to_players", true)
    var musicReverbOn: Boolean
        get() = prefs.getBoolean("music_reverb_on", false)
        set(v) = prefs.edit().putBoolean("music_reverb_on", v).apply()
    var musicReverb: Float
        get() = prefs.getFloat("music_reverb", 0.60f).coerceIn(0f, 1f)
        set(v) = prefs.edit().putFloat("music_reverb", v.coerceIn(0f, 1f)).apply()
    var musicSpeed: Float
        get() = prefs.getFloat("music_speed", 1f).coerceIn(0.80f, 1.20f)
        set(v) = prefs.edit().putFloat("music_speed", v.coerceIn(0.80f, 1.20f)).apply()
    /** Whether the game shows what song comes on, how large and where: 0 to 1 from the left and from the top. */
    var musicTitle: Boolean
        get() = prefs.getBoolean("music_title", true)
        set(v) = prefs.edit().putBoolean("music_title", v).apply()
    var musicTitleSize: Float
        get() = prefs.getFloat("music_title_size", 1f).coerceIn(0.50f, 2f)
        set(v) = prefs.edit().putFloat("music_title_size", v.coerceIn(0.50f, 2f)).apply()
    var musicTitleX: Float
        get() = prefs.getFloat("music_title_x", 0.50f).coerceIn(0f, 1f)
        set(v) = prefs.edit().putFloat("music_title_x", v.coerceIn(0f, 1f)).apply()
    /** Right under the floating button, which starts at the top. */
    var musicTitleY: Float
        get() = prefs.getFloat("music_title_y", 0.15f).coerceIn(0f, 1f)
        set(v) = prefs.edit().putFloat("music_title_y", v.coerceIn(0f, 1f)).apply()
    /** A game was opened from the launcher, which the music doesn't come up from silence after. */
    var musicGaveWay: Boolean
        get() = prefs.getBoolean("music_gave_way", false)
        set(v) = prefs.edit().putBoolean("music_gave_way", v).apply()
    /** Whether the music goes on when the launcher or the game isn't on the screen. */
    var musicBehind: Boolean
        get() = prefs.getBoolean("music_behind", true)
        set(v) = prefs.edit().putBoolean("music_behind", v).apply()
    /** Whether a song's words are looked for on the internet. */
    var musicWordsOnline: Boolean
        get() = prefs.getBoolean("music_words_online", true)
        set(v) = prefs.edit().putBoolean("music_words_online", v).apply()
    /** How the player comes to the play page (Openings). */
    var opening: String
        get() = prefs.getString("opening", "none").orEmpty()
        set(v) = prefs.edit().putString("opening", v).apply()
    var gameMusicVolume: Float
        get() = prefs.getFloat("game_music_volume", 0.60f).coerceIn(0f, 1f)
        set(v) = prefs.edit().putFloat("game_music_volume", v.coerceIn(0f, 1f)).apply()
    var keepAlive: Boolean
        get() = prefs.getBoolean("keep_alive", true)
        set(v) = prefs.edit().putBoolean("keep_alive", v).apply()
    var wallpaperOnboardingDone: Boolean
        get() = prefs.getBoolean("wallpaper_onboarding_done", false)
        set(v) = prefs.edit().putBoolean("wallpaper_onboarding_done", v).apply()

    fun renderSize(viewWidth: Int, viewHeight: Int): Pair<Int, Int> =
        if (fixedResolution) fixedHeight.coerceIn(64, 4320).let { h -> (aspect?.let { (w, t) -> (h * w / t).coerceIn(64, 7680) } ?: fixedWidth.coerceIn(64, 7680)) to h }
        else {
            val s = renderScale.coerceIn(0.01f, 1.00f)
            val width = aspect?.let { (w, h) -> viewHeight * w / h.toFloat() } ?: viewWidth.toFloat()
            (width * s).toInt().coerceAtLeast(16) to (viewHeight * s).toInt().coerceAtLeast(16)
        }

    /** The shape of the game's picture, which then fills the screen: "16:9", "4:3", or empty for the screen's own. */
    var aspectRatio: String
        get() = prefs.getString("aspect_ratio", "").orEmpty().takeIf { it in ASPECTS }.orEmpty()
        set(v) = prefs.edit().putString("aspect_ratio", v).apply()
    private val aspect: Pair<Int, Int>? get() = aspectRatio.takeIf { it.isNotEmpty() }?.let { it.substringBefore(':').toInt() to it.substringAfter(':').toInt() }

    companion object {
        private const val PREFS = "pojarush_controls"
        const val FONT_SCALE = 0.85f
        val GRAPHICS_APIS = listOf("auto", "vulkan", "opengl")
        val ASPECTS = listOf("", "16:9", "4:3")
        val VSYNCS = listOf("auto", "on", "off")
        val INPUT_DEVICES = listOf("auto", "touch", "keyboard", "controller")
    }
}

object ControlLayouts {
    data class Entry(val id: String, val name: String, val removable: Boolean, val info: LayoutInfo = LayoutInfo())

    val dir: File get() = File(Paths.publicRoot, "controls")

    fun list(context: Context, defaultName: String): List<Entry> {
        val pojarush = bundled(context, "Pojarush_Default_V1.0.json")
        val bedrock = bundled(context, "Bedrock_Default_V1.0.json")
        val builtIn = listOf(
            Entry(DefaultLayout.ID, pojarush?.name ?: defaultName, false, pojarush?.info ?: LayoutInfo()),
            Entry(BedrockLayout.ID, bedrock?.name ?: BedrockLayout.NAME, false, bedrock?.info ?: LayoutInfo()),
        ) + TABLETS.mapNotNull { file -> bundled(context, file)?.let { Entry("asset:$file", it.name, false, it.info) } }
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json", true) }.orEmpty()
            .sortedBy { it.name.lowercase() }
            .map { f ->
                val layout = runCatching { ControlLayout.parse(f.readText(), f.nameWithoutExtension) }.getOrNull()
                Entry("file:${f.name}", layout?.name ?: f.nameWithoutExtension, true, layout?.info ?: LayoutInfo())
            }
        return builtIn + files
    }

    private val TABLETS = listOf("Pojarush_Default_V1.0_Tablet.json", "Bedrock_Default_V1.0_Tablet.json")

    fun load(context: Context, id: String, defaultName: String): ControlLayout = runCatching {
        when {
            id.startsWith("asset:") -> context.assets.open("controls/${id.removePrefix("asset:")}").bufferedReader().use {
                ControlLayout.parse(it.readText(), id.removePrefix("asset:"))
            }
            id == BedrockLayout.ID -> bundled(context, "Bedrock_Default_V1.0.json") ?: BedrockLayout.create()
            id == DefaultLayout.ID -> bundled(context, "Pojarush_Default_V1.0.json") ?: DefaultLayout.create(defaultName)
            id.startsWith("file:") -> File(dir, id.removePrefix("file:")).let { ControlLayout.parse(it.readText(), it.nameWithoutExtension) }
            else -> null
        }
    }.getOrNull() ?: DefaultLayout.create(defaultName)

    private fun bundled(context: Context, name: String): ControlLayout? = runCatching {
        context.assets.open("controls/$name").bufferedReader().use { ControlLayout.parse(it.readText(), name) }
    }.getOrNull()

    fun import(context: Context, uri: Uri): Entry {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalArgumentException("Empty file")
        // A .zip holds the layout and the HUD icons it uses.
        val text = if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            HudImages.importLayoutZip(bytes) ?: throw IllegalArgumentException("No layout (.json) in the zip")
        } else {
            String(bytes, Charsets.UTF_8)
        }
        val base = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.ifBlank { null } ?: "layout"
        val layout = ControlLayout.parse(text, base)
        dir.mkdirs()
        val safe = base.replace(Regex("[^\\p{L}0-9._ -]"), "_").take(48)
        var file = File(dir, "$safe.json")
        var n = 2
        while (file.exists()) file = File(dir, "$safe ($n).json").also { n++ }
        file.writeText(text)
        return Entry("file:${file.name}", layout.name, true)
    }

    /** Keeps the layout written in [text], from somewhere that knows its [name] and what [about] it
     * the layout itself doesn't say. */
    fun add(text: String, name: String, about: LayoutInfo): String {
        val layout = ControlLayout.parse(text, name)
        dir.mkdirs()
        val file = freeFile(safeName(name))
        val info = layout.info.copy(author = layout.info.author.ifBlank { about.author }, description = layout.info.description.ifBlank { about.description })
        file.writeText(ControlLayout.write(layout.copy(name = file.nameWithoutExtension, info = info)))
        return "file:${file.name}"
    }

    /** The layout [id] in Pojarush's format: one that is in it goes as it is, with whatever this
     * version doesn't know of. */
    fun text(context: Context, id: String, defaultName: String): String =
        id.takeIf { it.startsWith("file:") }?.let { File(dir, it.removePrefix("file:")).readText() }?.takeIf { org.json.JSONObject(it).has("pojarush") }
            ?: ControlLayout.write(load(context, id, defaultName))

    /** Writes the layout for [target]; with [withImages], a .zip of it and of the HUD icons it
     * uses, which are in a .zip of their own beside it. */
    fun export(context: Context, id: String, defaultName: String, uri: Uri, target: ExportTarget = ExportTarget.POJARUSH, withImages: Boolean = false) {
        val layout = load(context, id, defaultName)
        val text = if (target == ExportTarget.POJARUSH) text(context, id, defaultName) else ControlExport.write(layout, target)
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IllegalArgumentException("Cannot write")
        if (!withImages) {
            out.bufferedWriter().use { it.write(text) }
            return
        }
        val base = fileName(context, id, defaultName, target).substringBeforeLast('.')
        HudImages.exportWithLayout(out, "$base.json", text, HudImages.used(layout))
    }

    fun fileName(context: Context, id: String, defaultName: String, target: ExportTarget = ExportTarget.POJARUSH, withImages: Boolean = false): String {
        val base = load(context, id, defaultName).name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "layout" }
        val ext = if (withImages) "zip" else "json"
        return if (target == ExportTarget.POJARUSH) "$base.$ext" else "$base (${target.title}).$ext"
    }

    /** Saves a layout file's name and details (author, description, version), in Pojarush's format. */
    fun updateInfo(id: String, name: String, info: LayoutInfo): String {
        if (!id.startsWith("file:")) return id
        val file = File(dir, id.removePrefix("file:"))
        if (!file.isFile) return id
        val layout = ControlLayout.parse(file.readText(), file.nameWithoutExtension)
        val changed = info.version != layout.info.version
        val versioned = if (changed) info.copy(versionCode = layout.info.versionCode + 1) else info.copy(versionCode = layout.info.versionCode)
        return saveNamed(layout.copy(info = versioned), id, name)
    }

    fun save(layout: ControlLayout, currentId: String, suffix: String): String {
        dir.mkdirs()
        val existing = currentId.takeIf { it.startsWith("file:") }?.let { File(dir, it.removePrefix("file:")) }
        val target = if (existing != null && existing.isFile) {
            existing
        } else {
            val base = "${layout.name} $suffix".replace(Regex("[^\\p{L}0-9._ ()-]"), "_").trim().take(48)
            var f = File(dir, "$base.json")
            var n = 2
            while (f.exists()) f = File(dir, "$base $n.json").also { n++ }
            f
        }
        val named = if (target == existing) layout else layout.copy(name = target.nameWithoutExtension)
        target.writeText(ControlLayout.write(named))
        return "file:${target.name}"
    }

    fun cursorDir(): File = com.wanderstest3.pojarush.Media.privateDir("cursor_image")

    fun importCursor(context: Context, uri: Uri): File = importMedia(context, uri, cursorDir(), "cursor")

    fun menuIconDir(): File = com.wanderstest3.pojarush.Media.privateDir("menu-button")
    fun wallpaperDir(): File = com.wanderstest3.pojarush.Media.privateDir("wallpaper")

    fun importMenuIcon(context: Context, uri: Uri): File = importMedia(context, uri, menuIconDir(), "icon")

    fun importWallpaper(context: Context, uri: Uri): File = importMedia(context, uri, wallpaperDir(), "wallpaper")

    fun fontDir(): File = File(Paths.publicRoot, "font")

    fun importFont(context: Context, uri: Uri): File {
        val dir = fontDir().apply { mkdirs() }
        val picked = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "font.ttf"
        val ext = picked.substringAfterLast('.', "").lowercase()
        if (ext != "ttf" && ext != "otf") throw IllegalArgumentException("Only .ttf and .otf fonts are supported")
        val base = safeName(picked.substringBeforeLast('.'))
        val temp = File(dir, ".font-${System.currentTimeMillis()}.part")
        context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
            ?: throw IllegalArgumentException("Empty file")
        if (android.graphics.Typeface.Builder(temp).build() == null) {
            temp.delete()
            throw IllegalArgumentException("This file is not a valid font")
        }
        val file = File(dir, "$base.$ext")
        if (file.exists()) file.delete()
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
        return file
    }

    fun isVideo(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in VIDEO

    private val VIDEO = setOf("mp4", "webm", "mkv", "3gp", "mov", "m4v")

    private fun importMedia(context: Context, uri: Uri, dir: File, base: String): File {
        val type = context.contentResolver.getType(uri).orEmpty()
        val ext = when {
            type.contains("gif") -> "gif"
            type.contains("png") -> "png"
            type.contains("webp") -> "webp"
            type.contains("jpeg") || type.contains("jpg") -> "jpg"
            type.contains("mp4") -> "mp4"
            type.contains("webm") -> "webm"
            type.contains("matroska") -> "mkv"
            type.contains("3gpp") -> "3gp"
            type.contains("quicktime") -> "mov"
            type.startsWith("video/") -> "mp4"
            else -> uri.lastPathSegment?.substringAfterLast('.', "png")?.lowercase()?.take(4) ?: "png"
        }
        dir.mkdirs()
        val temp = File(dir, ".$base-${System.currentTimeMillis()}.part")
        context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
            ?: throw IllegalArgumentException("Empty file")
        var file = File(dir, "$base-${System.currentTimeMillis()}.$ext")
        var n = 1
        while (file.exists()) { file = File(dir, "$base-${System.currentTimeMillis()}-$n.$ext"); n++ }
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
        return file
    }

    /// Every previously imported file in [dir] still on disk, newest first — the
    /// gallery of past choices the user can pick again (mouse cursor, wallpaper,
    /// floating-menu icon all call this on their own `_image` folder).
    fun history(dir: File): List<File> =
        dir.listFiles { f -> f.isFile && !f.name.startsWith(".") }?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun deleteFromHistory(file: File, current: String, onCurrentCleared: () -> Unit) {
        file.delete()
        if (file.absolutePath == current) onCurrentCleared()
    }

    private fun safeName(name: String) = name.replace(Regex("[^\\p{L}0-9._ ()-]"), "_").trim().take(48).ifEmpty { "Layout" }

    private fun freeFile(base: String, keep: File? = null): File {
        var f = File(dir, "$base.json")
        var n = 2
        while (f.exists() && f != keep) f = File(dir, "$base $n.json").also { n++ }
        return f
    }

    fun saveNamed(layout: ControlLayout, currentId: String, name: String): String {
        dir.mkdirs()
        val existing = currentId.takeIf { it.startsWith("file:") }?.let { File(dir, it.removePrefix("file:")) }?.takeIf { it.isFile }
        val target = freeFile(safeName(name), existing)
        target.writeText(ControlLayout.write(layout.copy(name = name.trim().ifEmpty { target.nameWithoutExtension })))
        if (existing != null && existing != target) existing.delete()
        return "file:${target.name}"
    }

    fun nameOf(id: String, fallback: String): String = runCatching {
        if (!id.startsWith("file:")) return fallback
        val file = File(dir, id.removePrefix("file:"))
        ControlLayout.parse(file.readText(), file.nameWithoutExtension).name
    }.getOrDefault(fallback)

    fun delete(id: String) {
        if (id.startsWith("file:")) File(dir, id.removePrefix("file:")).delete()
    }
}
