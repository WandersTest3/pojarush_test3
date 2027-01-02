package com.wanderstest3.pojarush.javaedition

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.ui.vulkanSupport
import org.json.JSONObject
import java.io.File

/** What turns the game's OpenGL into what the phone's GPU has: one of the launcher's components, or
 * an app made as a renderer plugin for Fold Craft Launcher or Zalith Launcher. */
data class Renderer(
    val id: String,
    val name: String,
    /** The libraries that answer OpenGL and EGL calls, by name (in [folder]) or by path. */
    val gl: String,
    val egl: String,
    /** The OpenGL ES version the contexts are made with, or `desktop`. */
    val gles: String,
    val environment: Map<String, String>,
    /** The oldest and the newest Minecraft it is known to run, empty for no limit. */
    val min: String,
    val max: String,
    val folder: File,
    val component: Components.Component? = null,
    /** Libraries to open before the game asks for OpenGL. */
    val preload: List<String> = emptyList(),
    val vulkan: Boolean = false,
    /** The oldest Minecraft the launcher picks it for by itself; null when it only does if asked. */
    val best: String? = null,
) {
    fun fits(game: String): Boolean =
        (min.isEmpty() || Mojang.compare(game, min) >= 0) && (max.isEmpty() || Mojang.compare(game, max) <= 0)
}

object Renderers {
    /** A version that takes the launcher's choice even where the player has a renderer for all of them. */
    const val AUTOMATIC = "auto"
    private const val FCL = "fclPlugin"
    private const val ZALITH = "zalithRendererPlugin"

    /** Those of the launcher first, then the plugins there are on the phone. */
    fun all(context: Context): List<Renderer> {
        val vulkan = vulkanSupport(context) != null
        return (Components.all.filter { it.kind == "renderer" }.map(::of) + plugins(context)).filter { !it.vulkan || vulkan }
    }

    private fun of(component: Components.Component): Renderer {
        val o = component.json
        val environment = o.optJSONObject("env")?.let { e -> e.keys().asSequence().associateWith { e.getString(it) } }.orEmpty()
        val preload = o.optJSONArray("preload")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
        return Renderer(
            component.id, component.name, o.getString("gl"), o.optString("egl", "libEGL.so"), o.optString("gles", "3"), environment,
            o.optString("min"), o.optString("max"), component.folder, component, preload, o.optBoolean("vulkan"), if (o.has("best")) o.getString("best") else null,
        )
    }

    /** [renderer] as [game] needs it: some draw the OpenGL of old versions through a second library. */
    private fun adapted(renderer: Renderer, game: String): Renderer {
        val old = renderer.component?.json?.optJSONObject("legacy")?.takeIf { Mojang.compare(game, it.getString("below")) < 0 } ?: return renderer
        val environment = old.optJSONObject("env")?.let { e -> e.keys().asSequence().associateWith { e.getString(it) } }.orEmpty()
        val preload = old.optJSONArray("preload")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
        return renderer.copy(gl = old.getString("gl"), egl = old.getString("egl"), environment = renderer.environment + environment, preload = preload + renderer.preload)
    }

    private fun plugins(context: Context): List<Renderer> {
        val manager = context.packageManager
        val apps = runCatching {
            if (Build.VERSION.SDK_INT >= 33) manager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
            else @Suppress("DEPRECATION") manager.getInstalledApplications(PackageManager.GET_META_DATA)
        }.getOrDefault(emptyList())
        return apps.mapNotNull { runCatching { plugin(manager, it) }.getOrNull() }
    }

    private fun plugin(manager: PackageManager, app: ApplicationInfo): Renderer? {
        val data = app.metaData ?: return null
        if (!data.getBoolean(FCL, false) && !data.getBoolean(ZALITH, false)) return null
        val (_, gl, egl) = data.getString("renderer")?.split(":")?.takeIf { it.size >= 3 } ?: return null
        val folder = File(app.nativeLibraryDir ?: return null)
        val environment = LinkedHashMap<String, String>()
        val preload = mutableListOf<String>()
        (data.getString("pojavEnv") ?: data.getString("boatEnv")).orEmpty().split(":").forEach { entry ->
            val key = entry.substringBefore('=').trim()
            val value = entry.substringAfter('=', "")
            when {
                key.isEmpty() || '=' !in entry -> {}
                key == "DLOPEN" -> preload += value.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                key == "LIB_MESA_NAME" || key == "MESA_LIBRARY" -> environment[key] = File(folder, value).absolutePath
                else -> environment[key] = value
            }
        }
        // PojavLauncher's word for the renderer, by which mods take the launcher for it: this isn't it.
        val desktop = environment.remove("POJAV_RENDERER").orEmpty().let { "zink" in it || "virgl" in it || "gallium" in it || "vulkan" in it || "ltw" in it }
        val label = data.getString("des") ?: manager.getApplicationLabel(app).toString()
        return Renderer(
            "plugin:${app.packageName}", label, gl.removePrefix("/"), egl.removePrefix("/"),
            if (desktop) "desktop" else environment["LIBGL_ES"] ?: "3", environment,
            data.get("minMCVer")?.toString().orEmpty(), data.get("maxMCVer")?.toString().orEmpty(), folder, null, preload,
        )
    }

    /** The one [version] opens with: the player's choice, or the one made for it. */
    fun forVersion(context: Context, version: InstalledVersion): Renderer? {
        val all = all(context)
        val chosen = all.firstOrNull { it.id == version.settings.renderer }
            ?: all.firstOrNull { version.settings.renderer != AUTOMATIC && it.id == ControlSettings(context).javaRenderer && it.fits(version.game) }
            ?: all.filter { it.best != null && it.fits(version.game) && (it.best.isEmpty() || Mojang.compare(version.game, it.best) >= 0) }
                .maxWithOrNull { a, b -> if (a.best!!.isEmpty() || b.best!!.isEmpty()) a.best!!.length.compareTo(b.best!!.length) else Mojang.compare(a.best, b.best) }
            ?: all.firstOrNull { it.component != null && it.fits(version.game) } ?: all.firstOrNull()
        return chosen?.let { adapted(it, version.game) }
    }
}

/** The two graphics APIs Minecraft 26.2 and newer can draw with, and what this phone has of them. */
object GraphicsApi {
    private const val FIRST_WITH_VULKAN = "26.2"
    /** `VK_API_VERSION_1_2`, the least the game's Vulkan asks for. */
    private const val LEAST = (1 shl 22) or (2 shl 12)

    /** Whether the launcher can tell what Vulkan there is. */
    const val TELLS = true

    fun hasChoice(game: String): Boolean = Mojang.compare(game, FIRST_WITH_VULKAN) >= 0

    data class Vulkan(val version: String, val enough: Boolean)

    fun vulkan(context: Context): Vulkan? {
        val version = vulkanSupport(context) ?: return null
        val number = runCatching {
            context.packageManager.systemAvailableFeatures.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }?.version ?: 0
        }.getOrDefault(0)
        return Vulkan(version, number >= LEAST)
    }
}

/** What the player chose for MobileGlues, which it reads from its own folder when it starts. */
object MobileGlues {
    const val ID = "mobileglues"
    /** The OpenGL versions it can say it has; 0 for its own choice. */
    val VERSIONS = listOf(0, 32, 33, 40, 41, 42, 43, 44, 45, 46)
    const val CACHE = 64
    /** What it only says it has when asked to. */
    val EXTENSIONS = listOf("enableExtComputeShader" to "GL_ARB_compute_shader", "enableExtDirectStateAccess" to "GL_ARB_direct_state_access", "enableExtTimerQuery" to "GL_ARB_timer_query")

    private fun file(folder: File) = File(folder, "config.json")
    private val folder: File get() = File(JavaFiles.root, ID)

    fun read(folder: File = this.folder): JSONObject = runCatching { JSONObject(file(folder).readText()) }.getOrDefault(JSONObject())

    fun set(key: String, value: Int) = file(folder.apply { mkdirs() }).writeText(read().put(key, value).toString(2))

    /** Its shader cache holds what one build of it made of the shaders: another one's isn't kept. */
    fun prepare(folder: File, renderer: Renderer) {
        folder.mkdirs()
        val config = read(folder)
        if (!config.has(SHADER_CACHE)) file(folder).writeText(config.put(SHADER_CACHE, CACHE).toString(2))
        val build = renderer.component?.version ?: renderer.name
        val stamp = File(folder, "glsl_cache.version")
        if (runCatching { stamp.readText() }.getOrNull() == build) return
        File(folder, "glsl_cache.tmp").delete()
        stamp.writeText(build)
    }

    const val SHADER_CACHE = "maxGlslCacheSize"
}
