package net.pl.peak.ui

import android.content.Context
import net.pl.peak.R
import net.pl.peak.controls.ControlSettings
import org.json.JSONObject

/** Names of the Sodium-style graphics keys the Performance presets manage. Every value is a
 * string exactly as the Horizon engine reads it from `horizon-graphics.txt`. */
object PerfKeys {
    const val ENTITY_CULLING = "entityCulling"
    const val CAVE_CULLING = "caveCulling"
    const val LEAF_CULLING = "leafCulling"
    const val GPU_CULLING = "gpuCulling"
    const val PARTICLE_CULLING = "particleCulling"
    const val OPAQUE_ICE = "opaqueIce"
    const val DYNAMIC_RESOLUTION = "dynamicResolution"
    const val BATTERY_MODE = "batteryMode"
    const val TARGET_FPS = "targetFps"
    const val UPSCALING = "upscaling"
}

/** A Performance mode the player can pick from: a label, a short description and the graphics
 * values it sets. */
data class PerfPreset(
    val id: String,
    val label: Int,
    val desc: Int,
    val values: Map<String, String>,
)

/** The four Performance presets (PvP, FPS, Survival, Balanced) plus the storage and merge logic
 * that turns the chosen mode — or the player's own tweaks — into graphics settings. */
object PerformancePresets {
    private val PRESETS = listOf(
        PerfPreset("balanced", R.string.perf_preset_balanced, R.string.perf_preset_balanced_desc, mapOf(
            PerfKeys.ENTITY_CULLING to "async",
            PerfKeys.CAVE_CULLING to "true",
            PerfKeys.LEAF_CULLING to "hollow",
            PerfKeys.GPU_CULLING to "auto",
            PerfKeys.PARTICLE_CULLING to "async",
            PerfKeys.OPAQUE_ICE to "false",
            PerfKeys.DYNAMIC_RESOLUTION to "false",
            PerfKeys.BATTERY_MODE to "false",
            PerfKeys.TARGET_FPS to "60",
            PerfKeys.UPSCALING to "native",
        )),
        PerfPreset("fps", R.string.perf_preset_fps, R.string.perf_preset_fps_desc, mapOf(
            PerfKeys.ENTITY_CULLING to "async",
            PerfKeys.CAVE_CULLING to "true",
            PerfKeys.LEAF_CULLING to "hollow",
            PerfKeys.GPU_CULLING to "auto",
            PerfKeys.PARTICLE_CULLING to "async",
            PerfKeys.OPAQUE_ICE to "true",
            PerfKeys.DYNAMIC_RESOLUTION to "true",
            PerfKeys.BATTERY_MODE to "false",
            PerfKeys.TARGET_FPS to "240",
            PerfKeys.UPSCALING to "performance",
        )),
        PerfPreset("pvp", R.string.perf_preset_pvp, R.string.perf_preset_pvp_desc, mapOf(
            PerfKeys.ENTITY_CULLING to "off",
            PerfKeys.CAVE_CULLING to "true",
            PerfKeys.LEAF_CULLING to "hollow",
            PerfKeys.GPU_CULLING to "auto",
            PerfKeys.PARTICLE_CULLING to "off",
            PerfKeys.OPAQUE_ICE to "true",
            PerfKeys.DYNAMIC_RESOLUTION to "true",
            PerfKeys.BATTERY_MODE to "false",
            PerfKeys.TARGET_FPS to "144",
            PerfKeys.UPSCALING to "performance",
        )),
        PerfPreset("survival", R.string.perf_preset_survival, R.string.perf_preset_survival_desc, mapOf(
            PerfKeys.ENTITY_CULLING to "async",
            PerfKeys.CAVE_CULLING to "true",
            PerfKeys.LEAF_CULLING to "hollow",
            PerfKeys.GPU_CULLING to "auto",
            PerfKeys.PARTICLE_CULLING to "async",
            PerfKeys.OPAQUE_ICE to "false",
            PerfKeys.DYNAMIC_RESOLUTION to "true",
            PerfKeys.BATTERY_MODE to "true",
            PerfKeys.TARGET_FPS to "60",
            PerfKeys.UPSCALING to "balanced",
        )),
    )

    val UPSCALING_OPTIONS = listOf("native", "quality", "balanced", "performance", "ultraPerformance")

    private val managedKeys = setOf(
        PerfKeys.ENTITY_CULLING, PerfKeys.CAVE_CULLING, PerfKeys.LEAF_CULLING,
        PerfKeys.GPU_CULLING, PerfKeys.PARTICLE_CULLING, PerfKeys.OPAQUE_ICE,
        PerfKeys.DYNAMIC_RESOLUTION, PerfKeys.BATTERY_MODE, PerfKeys.TARGET_FPS,
        PerfKeys.UPSCALING,
    )

    fun presets() = PRESETS
    fun presetValues(id: String): Map<String, String> =
        PRESETS.firstOrNull { it.id == id }?.values.orEmpty()
    fun defaultId() = "balanced"

    /** The active override map (key -> value), seeded from the Balanced preset on first use.
     * Unknown or malformed JSON is ignored rather than leaving the game with no preset. */
    fun valuesFor(context: Context): Map<String, String> {
        val s = ControlSettings(context)
        val fallback = PRESETS.first { it.id == defaultId() }.values
        val stored = s.performanceValues
        val parsed = if (stored.isBlank()) null else jsonToMap(stored)
        val values = fallback + validatedOverrides(parsed.orEmpty())
        if (parsed == null) s.performanceValues = JSONObject(values).toString()
        return values
    }

    /** The keys to merge over the shipped `horizon-graphics.txt` at launch. */
    fun effectiveOverrides(context: Context): Map<String, String> =
        withFramePolicy(valuesFor(context), ControlSettings(context).uncappedFps)

    internal fun withFramePolicy(values: Map<String, String>, uncapped: Boolean): Map<String, String> =
        if (uncapped) values + mapOf(PerfKeys.BATTERY_MODE to "false", "presentMode" to "auto") else values

    fun currentPreset(context: Context): String {
        val s = ControlSettings(context)
        return if (s.performanceValues.isBlank()) defaultId() else s.performancePreset.ifBlank { defaultId() }
    }

    fun applyPreset(context: Context, id: String) {
        val p = PRESETS.firstOrNull { it.id == id } ?: return
        val s = ControlSettings(context)
        s.performanceValues = JSONObject(p.values).toString()
        s.performancePreset = id
    }

    /** Change one key; this moves the mode to "custom" so the player's tweaks aren't lost. */
    fun setOverride(context: Context, key: String, value: String) {
        if (key !in managedKeys || !isValidOverride(key, value)) return
        val map = valuesFor(context).toMutableMap()
        map[key] = value
        val s = ControlSettings(context)
        s.performanceValues = JSONObject(map).toString()
        s.performancePreset = "custom"
    }

    /** Only engine-supported values may reach disk or the slider state. In particular, reject
     * non-finite numbers (NaN/Infinity), not just unrecognised keys. */
    internal fun validatedOverrides(values: Map<String, String>): Map<String, String> =
        values.filter { (key, value) -> isValidOverride(key, value) }

    private fun isValidOverride(key: String, value: String): Boolean = when (key) {
        PerfKeys.ENTITY_CULLING, PerfKeys.PARTICLE_CULLING -> value in setOf("off", "async")
        PerfKeys.LEAF_CULLING -> value in setOf("off", "hollow")
        PerfKeys.GPU_CULLING -> value in setOf("on", "off", "auto", "true", "false")
        PerfKeys.CAVE_CULLING, PerfKeys.OPAQUE_ICE, PerfKeys.DYNAMIC_RESOLUTION,
        PerfKeys.BATTERY_MODE -> value == "true" || value == "false"
        PerfKeys.TARGET_FPS -> value.toIntOrNull()?.let { it in 30..240 } == true
        PerfKeys.UPSCALING -> value in UPSCALING_OPTIONS
        else -> false
    }

    private fun jsonToMap(json: String): Map<String, String>? = runCatching {
        val out = mutableMapOf<String, String>()
        val obj = JSONObject(json)
        obj.keys().forEach { out[it] = obj.getString(it) }
        out
    }.getOrNull()
}
