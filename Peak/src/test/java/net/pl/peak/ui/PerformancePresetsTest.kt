package net.pl.peak.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformancePresetsTest {
    @Test
    fun everyPresetContainsOnlySupportedValues() {
        PerformancePresets.presets().forEach { preset ->
            assertEquals(preset.id, preset.values, PerformancePresets.validatedOverrides(preset.values))
            assertEquals("auto", preset.values[PerfKeys.GPU_CULLING])
            assertEquals("async", preset.values[PerfKeys.ENTITY_CULLING])
            assertEquals("async", preset.values[PerfKeys.PARTICLE_CULLING])
            // No invisible resolution/quality trade-off when choosing an FPS mode.
            assertEquals("false", preset.values[PerfKeys.DYNAMIC_RESOLUTION])
            assertEquals("native", preset.values[PerfKeys.UPSCALING])
            assertEquals("false", preset.values[PerfKeys.OPAQUE_ICE])
            assertEquals("off", preset.values[PerfKeys.LEAF_CULLING])
            assertEquals("false", preset.values[PerfKeys.BATTERY_MODE])
            assertTrue(PerfKeys.BLOCK_CACHES.all { preset.values[it] == "true" })
        }
        val fps = PerformancePresets.presetValues("fps")
        assertEquals("efficient", fps[PerfKeys.FRAME_PACING])
        assertEquals("12", fps[PerfKeys.CHUNK_UPDATES])
        assertEquals("4096", fps[PerfKeys.UPLOAD_BUDGET])
    }

    @Test
    fun invalidAndUnknownValuesAreIgnored() {
        val invalid = mapOf(
            PerfKeys.TARGET_FPS to "NaN",
            PerfKeys.DYNAMIC_RESOLUTION to "yes",
            PerfKeys.GPU_CULLING to "fastest",
            PerfKeys.UPSCALING to "unknown",
            PerfKeys.CHUNK_UPDATES to "513",
            PerfKeys.UPLOAD_BUDGET to "-10",
            PerfKeys.FRAME_PACING to "lowLatency",
            PerfKeys.SHADOW_CACHE to "fast",
            "workers" to "999",
        )
        assertTrue(PerformancePresets.validatedOverrides(invalid).isEmpty())
    }

    @Test
    fun fpsMustBeAnIntegerWithinEngineLimits() {
        listOf("Infinity", "-1", "0", "29", "241", "60.5", "").forEach {
            assertTrue(PerformancePresets.validatedOverrides(mapOf(PerfKeys.TARGET_FPS to it)).isEmpty())
        }
        listOf("30", "60", "144", "240").forEach {
            val input = mapOf(PerfKeys.TARGET_FPS to it)
            assertEquals(input, PerformancePresets.validatedOverrides(input))
        }
    }

    @Test
    fun legacyGpuBooleansRemainSupported() {
        listOf("true", "false", "on", "off", "auto").forEach {
            val input = mapOf(PerfKeys.GPU_CULLING to it)
            assertEquals(input, PerformancePresets.validatedOverrides(input))
        }
    }

    @Test
    fun validationPreservesValidEntriesInMixedInput() {
        assertEquals(
            mapOf(PerfKeys.BATTERY_MODE to "true"),
            PerformancePresets.validatedOverrides(mapOf(
                PerfKeys.BATTERY_MODE to "true", PerfKeys.TARGET_FPS to "NaN",
            )),
        )
        assertTrue(PerformancePresets.presetValues("missing").isEmpty())
    }
    @Test fun oldNamedFpsPresetMigratesButCustomValuesStayUntouched() {
        val oldFps = mapOf(
            PerfKeys.ENTITY_CULLING to "async", PerfKeys.CAVE_CULLING to "true",
            PerfKeys.LEAF_CULLING to "hollow", PerfKeys.GPU_CULLING to "auto",
            PerfKeys.PARTICLE_CULLING to "async", PerfKeys.OPAQUE_ICE to "true",
            PerfKeys.DYNAMIC_RESOLUTION to "true", PerfKeys.BATTERY_MODE to "false",
            PerfKeys.TARGET_FPS to "240", PerfKeys.UPSCALING to "performance",
        )
        assertEquals(PerformancePresets.presetValues("fps"), PerformancePresets.migrateLegacyPreset("fps", oldFps))
        assertEquals(oldFps, PerformancePresets.migrateLegacyPreset("custom", oldFps))
        assertEquals(oldFps + (PerfKeys.TARGET_FPS to "90"),
            PerformancePresets.migrateLegacyPreset("fps", oldFps + (PerfKeys.TARGET_FPS to "90")))
    }

    @Test fun uncappedFramePolicyOverridesPresetBatteryLimitsWithoutChangingQuality() {
        val preset = mapOf(PerfKeys.BATTERY_MODE to "true", PerfKeys.TARGET_FPS to "60")
        val effective = PerformancePresets.withFramePolicy(preset, true)
        org.junit.Assert.assertEquals("false", effective[PerfKeys.BATTERY_MODE])
        org.junit.Assert.assertEquals("auto", effective["presentMode"])
        org.junit.Assert.assertEquals("60", effective[PerfKeys.TARGET_FPS])
        org.junit.Assert.assertEquals(preset, PerformancePresets.withFramePolicy(preset, false))
    }
}
