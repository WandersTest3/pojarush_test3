package com.wanderstest3.pojarush.horizon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformancePresetsTest {
    private val document = """
        {"presets": [
          {"id": "fps_boost", "name": "FPS Boost", "desc": "Fewest effects.",
           "graphics": {"render_distance": "6", "entity_shadows": "false"},
           "options": {"maxFps": "120"}},
          {"id": "pvp", "name": "PvP", "desc": "Responsiveness first.",
           "graphics": {"render_distance": "8"}},
          {"id": "no_id", "name": "Broken"},
          {"name": "Also broken"}
        ]}
    """.trimIndent()

    @Test
    fun parsesPresetsAndSkipsBrokenEntries() {
        val presets = PerformancePresets.parse(document)
        assertEquals(listOf("fps_boost", "pvp"), presets.map { it.id })

        val fps = presets.first()
        assertEquals("FPS Boost", fps.name)
        assertEquals("Fewest effects.", fps.desc)
        assertEquals(mapOf("render_distance" to "6", "entity_shadows" to "false"), fps.graphics)
        assertEquals(mapOf("maxFps" to "120"), fps.options)
    }

    @Test
    fun missingOptionalMapsComeOutEmpty() {
        val p = PerformancePresets.parse("""{"presets": [{"id": "bare"}]}""").single()
        assertEquals("bare", p.name)
        assertEquals("", p.desc)
        assertTrue(p.graphics.isEmpty())
        assertTrue(p.options.isEmpty())
    }

    @Test
    fun unreadableDocumentYieldsNoPresets() {
        assertTrue(PerformancePresets.parse("not json at all").isEmpty())
        assertTrue(PerformancePresets.parse("{}").isEmpty())
    }

    @Test
    fun mergeReplacesListedKeysAndAppendsMissingOnes() {
        val merged = PerformancePresets.mergeLines(
            listOf("render_distance:16", "entity_shadows:true", "ao:smooth"),
            mapOf("render_distance" to "6", "maxFps" to "120"),
        )
        assertEquals(
            listOf("render_distance:6", "entity_shadows:true", "ao:smooth", "maxFps:120"),
            merged,
        )
    }

    @Test
    fun mergeKeepsPlayerEditsToKeysThePresetDoesNotList() {
        val merged = PerformancePresets.mergeLines(
            listOf("render_distance:24", "your_custom_setting:kept"),
            mapOf("entity_shadows" to "false"),
        )
        assertEquals(listOf("render_distance:24", "your_custom_setting:kept", "entity_shadows:false"), merged)
    }

    @Test
    fun mergeIsIdempotent() {
        val lines = listOf("render_distance:16", "ao:smooth")
        val overrides = mapOf("render_distance" to "6", "entity_shadows" to "false")
        val once = PerformancePresets.mergeLines(lines, overrides)
        val twice = PerformancePresets.mergeLines(once, overrides)
        assertEquals(once, twice)
    }

    @Test
    fun mergeTouchesNothingWhenTheOverridesAreEmpty() {
        val lines = listOf("render_distance:16", "")
        assertEquals(lines, PerformancePresets.mergeLines(lines, emptyMap()))
    }

    @Test
    fun mergeReplacesOnlyTheFirstOccurrenceOfADuplicateKey() {
        val merged = PerformancePresets.mergeLines(
            listOf("maxFps:30", "maxFps:60"),
            mapOf("maxFps" to "120"),
        )
        assertEquals(listOf("maxFps:120", "maxFps:60"), merged)
    }
}
