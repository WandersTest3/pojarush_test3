package com.wanderstest3.pojarush.controls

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
    fun combosAskTheGameAndAreKept() {
        fun button(json: String) = ControlLayout.parse("""{"pojarush":1,"name":"x","buttons":[$json]}""", "x").buttons.single()
        val slam = button("""{"name":"A","stunSlam":true,"slamBreaker":3,"slamMace":5}""")
        assertEquals("slam 3 5 1", slam.combo)
        val pearl = button("""{"name":"B","pearlCatch":true,"pearlSlot":7,"windSlot":8}""")
        assertEquals("pearl 7 8 4", pearl.combo)
        assertEquals("pearl 7 8 9", pearl.copy(comboGap = 9).combo)
        assertEquals(null, button("""{"name":"C"}""").combo)
    }

    @Test
    fun theTabletLayoutForgivesAThumbAStickAway() {
        val tablet = ControlLayout.parse(File("src/main/assets/controls/Bedrock_Default_V1.0_Tablet.json").readText(), "x")
        assertTrue(tablet.sticks.isNotEmpty())
        assertTrue(tablet.sticks.all { it.floatArea == 1f })
    }
}
