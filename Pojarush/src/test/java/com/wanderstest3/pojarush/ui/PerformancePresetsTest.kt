package com.wanderstest3.pojarush.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformancePresetsTest {
    @Test
    fun everyPresetContainsOnlySupportedValues() {
        PerformancePresets.presets().forEach { preset ->
            assertEquals(preset.id, preset.values, PerformancePresets.validatedOverrides(preset.values))
            assertEquals("auto", preset.values[PerfKeys.GPU_CULLING])
        }
    }

    @Test
    fun invalidAndUnknownValuesAreIgnored() {
        val invalid = mapOf(
            PerfKeys.TARGET_FPS to "NaN",
            PerfKeys.DYNAMIC_RESOLUTION to "yes",
            PerfKeys.GPU_CULLING to "fastest",
            PerfKeys.UPSCALING to "unknown",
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
}
