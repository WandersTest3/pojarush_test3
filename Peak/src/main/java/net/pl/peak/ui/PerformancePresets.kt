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
    const val FRAME_PACING = "framePacing"
    const val CHUNK_UPDATES = "chunkUpdates"
    const val UPLOAD_BUDGET = "uploadBudgetKiB"
    const val SHADOW_CACHE = "shadowCache"
    val BLOCK_CACHES = listOf(
        "blockEntityCacheShulkerBoxes", "blockEntityCacheSigns", "blockEntityCacheDecoratedPots",
        "blockEntityCacheBells", "blockEntityCacheChests", "blockEntityCacheBanners",
        "blockEntityCacheCopperGolemStatues",
    )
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
    /** Optimizations that leave the rendered picture intact. The cache switches keep
     * settled block entities out of repeated CPU draws; Auto GPU culling only stays on
     * when the engine measures a benefit. Dynamic resolution and TAA upscaling remain
     * opt-in: at the shipped 100% scale dynamic resolution cannot raise FPS anyway. */
    private val pictureSafe = mapOf(
        PerfKeys.ENTITY_CULLING to "async", PerfKeys.CAVE_CULLING to "true",
        PerfKeys.LEAF_CULLING to "off", PerfKeys.GPU_CULLING to "auto",
        PerfKeys.PARTICLE_CULLING to "async", PerfKeys.OPAQUE_ICE to "false",
        PerfKeys.DYNAMIC_RESOLUTION to "false", PerfKeys.BATTERY_MODE to "false",
        PerfKeys.UPSCALING to "native", PerfKeys.SHADOW_CACHE to "true",
    ) + PerfKeys.BLOCK_CACHES.associateWith { "true" }

    private val PRESETS = listOf(
        PerfPreset("balanced", R.string.perf_preset_balanced, R.string.perf_preset_balanced_desc,
            pictureSafe + mapOf(PerfKeys.TARGET_FPS to "60", PerfKeys.FRAME_PACING to "precise",
                PerfKeys.CHUNK_UPDATES to "0", PerfKeys.UPLOAD_BUDGET to "0")),
        PerfPreset("fps", R.string.perf_preset_fps, R.string.perf_preset_fps_desc,
            pictureSafe + mapOf(PerfKeys.TARGET_FPS to "120", PerfKeys.FRAME_PACING to "efficient",
                PerfKeys.CHUNK_UPDATES to "12", PerfKeys.UPLOAD_BUDGET to "4096")),
        PerfPreset("pvp", R.string.perf_preset_pvp, R.string.perf_preset_pvp_desc,
            pictureSafe + mapOf(PerfKeys.TARGET_FPS to "144", PerfKeys.FRAME_PACING to "precise",
                PerfKeys.CHUNK_UPDATES to "8", PerfKeys.UPLOAD_BUDGET to "2048")),
        PerfPreset("survival", R.string.perf_preset_survival, R.string.perf_preset_survival_desc,
            pictureSafe + mapOf(PerfKeys.TARGET_FPS to "60", PerfKeys.FRAME_PACING to "efficient",
                PerfKeys.CHUNK_UPDATES to "8", PerfKeys.UPLOAD_BUDGET to "2048")),
    )

    /** The previous saved presets explicitly degraded pixels (opaque ice, low-resolution
     * upscaling) while still allowing 100%-scale dynamic resolution to do nothing.
     * Upgrade only untouched named presets, never a custom mix or a manually edited map. */
    private val legacyBase = mapOf(
        PerfKeys.ENTITY_CULLING to "async", PerfKeys.CAVE_CULLING to "true",
        PerfKeys.LEAF_CULLING to "hollow", PerfKeys.GPU_CULLING to "auto",
        PerfKeys.PARTICLE_CULLING to "async", PerfKeys.OPAQUE_ICE to "false",
        PerfKeys.DYNAMIC_RESOLUTION to "false", PerfKeys.BATTERY_MODE to "false",
        PerfKeys.TARGET_FPS to "60", PerfKeys.UPSCALING to "native",
    )
    private val legacyPresets = mapOf(
        "balanced" to legacyBase,
        "fps" to legacyBase + mapOf(PerfKeys.OPAQUE_ICE to "true", PerfKeys.DYNAMIC_RESOLUTION to "true",
            PerfKeys.TARGET_FPS to "240", PerfKeys.UPSCALING to "performance"),
        "pvp" to legacyBase + mapOf(PerfKeys.ENTITY_CULLING to "off", PerfKeys.PARTICLE_CULLING to "off",
            PerfKeys.OPAQUE_ICE to "true", PerfKeys.DYNAMIC_RESOLUTION to "true",
            PerfKeys.TARGET_FPS to "144", PerfKeys.UPSCALING to "performance"),
        "survival" to legacyBase + mapOf(PerfKeys.DYNAMIC_RESOLUTION to "true",
            PerfKeys.BATTERY_MODE to "true", PerfKeys.UPSCALING to "balanced"),
    )

    internal fun migrateLegacyPreset(id: String, stored: Map<String, String>): Map<String, String> =
        if (legacyPresets[id] == stored) presetValues(id) else stored

    val UPSCALING_OPTIONS = listOf("native", "quality", "balanced", "performance", "ultraPerformance")

    private val managedKeys = setOf(
        PerfKeys.ENTITY_CULLING, PerfKeys.CAVE_CULLING, PerfKeys.LEAF_CULLING,
        PerfKeys.GPU_CULLING, PerfKeys.PARTICLE_CULLING, PerfKeys.OPAQUE_ICE,
        PerfKeys.DYNAMIC_RESOLUTION, PerfKeys.BATTERY_MODE, PerfKeys.TARGET_FPS,
        PerfKeys.UPSCALING, PerfKeys.FRAME_PACING, PerfKeys.CHUNK_UPDATES,
        PerfKeys.UPLOAD_BUDGET, PerfKeys.SHADOW_CACHE,
    ) + PerfKeys.BLOCK_CACHES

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
        val migrated = parsed?.let { migrateLegacyPreset(s.performancePreset, it) }
        val values = fallback + validatedOverrides(migrated.orEmpty())
        if (parsed == null || migrated != parsed) {
            s.performanceValues = JSONObject(values).toString()
            if (parsed == null) s.performancePreset = defaultId()
        }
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
        PerfKeys.BATTERY_MODE, PerfKeys.SHADOW_CACHE -> value == "true" || value == "false"
        in PerfKeys.BLOCK_CACHES -> value == "true" || value == "false"
        PerfKeys.TARGET_FPS -> value.toIntOrNull()?.let { it in 30..240 } == true
        PerfKeys.CHUNK_UPDATES -> value.toIntOrNull()?.let { it in 0..512 } == true
        PerfKeys.UPLOAD_BUDGET -> value.toIntOrNull()?.let { it in 0..65536 } == true
        PerfKeys.FRAME_PACING -> value == "efficient" || value == "precise"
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
