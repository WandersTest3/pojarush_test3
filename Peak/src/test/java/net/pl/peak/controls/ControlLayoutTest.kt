package net.pl.peak.controls

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ControlLayoutTest {
    @Test
    fun keycodeTables() {
        assertEquals(KeyEvent.KEYCODE_SPACE, Keycodes.fromGlfwName("GLFW_KEY_SPACE"))
        assertEquals(KeyEvent.KEYCODE_F5, Keycodes.fromGlfwName("GLFW_KEY_F5"))
        assertEquals(KeyEvent.KEYCODE_W, Keycodes.fromEvdev(17))
        assertEquals(KeyEvent.KEYCODE_SHIFT_LEFT, Keycodes.fromEvdev(42))
        assertEquals(KeyEvent.KEYCODE_ESCAPE, Keycodes.fromEvdev(1))
    }

    @Test
    fun pojarushFormatRoundTrip() {
        val bundled = File("src/main/assets/controls").listFiles().orEmpty()
        assertTrue(bundled.isNotEmpty())
        for (file in bundled) {
            val original = ControlLayout.parse(file.readText(), "x")
            val again = ControlLayout.parse(ControlLayout.write(original), "y")
            assertEquals(original.buttons.map { it.copy(style = null) }, again.buttons.map { it.copy(style = null) })
            assertEquals(original.sticks.map { it.copy(style = null, directions = it.directions.filterValues { v -> v.isNotEmpty() }) },
                again.sticks.map { it.copy(style = null, directions = it.directions.filterValues { v -> v.isNotEmpty() }) })
            assertEquals(original.layers, again.layers)
        }
    }
    @Test
    fun peakExportsKeepAuthorAndRemainReadableAlongsideLegacyLayouts() {
        val legacy = """{"pojarush":1,"name":"Imported layout","info":{"author":"Original author"},"buttons":[],"sticks":[],"layers":[]}"""
        val layout = ControlLayout.parse(legacy, "fallback")
        val written = org.json.JSONObject(ControlLayout.write(layout))
        assertEquals(1, written.getInt("peak"))
        assertEquals("Original author", written.getJSONObject("info").getString("author"))
        assertEquals(layout, ControlLayout.parse(written.toString(), "fallback"))
    }

}
