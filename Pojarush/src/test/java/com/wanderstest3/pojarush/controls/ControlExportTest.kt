package com.wanderstest3.pojarush.controls

import android.view.KeyEvent
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlExportTest {
    private val screen = ExportScreen(2000f, 1000f, 2f)
    private val info = LayoutInfo(author = "Wanders_Test3", description = "A test layout", version = "1.2", versionCode = 3)

    private val layout = ControlLayout(
        name = "Test",
        layers = listOf(ControlLayer("main", true, Visibility.ALWAYS), ControlLayer("extra", false, Visibility.ALWAYS)),
        buttons = listOf(
            ControlButton("jump", "Jump", "main", 0.9f, 0.8f, Size(60f), Size(60f), Visibility.IN_GAME, listOf(Action.Key(KeyEvent.KEYCODE_SPACE))),
            ControlButton(
                "sneak", "Sneak", "main", 0.1f, 0.5f, Size(null, 0.1f), Size(null, 0.1f), Visibility.ALWAYS,
                press = emptyList(), toggle = listOf(Action.Key(KeyEvent.KEYCODE_SHIFT_LEFT)),
            ),
            ControlButton("attack", "Hit", "main", 0.7f, 0.6f, Size(50f), Size(50f), Visibility.ALWAYS, listOf(Action.Mouse(0))),
            ControlButton(
                "more", "More", "main", 0.5f, 0.05f, Size(40f), Size(40f), Visibility.IN_MENU,
                press = emptyList(), tap = listOf(Action.Layer(listOf("extra"), Action.LAYER_TOGGLE)),
            ),
            ControlButton("chat", "Chat", "extra", 0.5f, 0.2f, Size(40f), Size(40f), Visibility.ALWAYS, emptyList(), tap = listOf(Action.Key(KeyEvent.KEYCODE_T))),
        ),
        sticks = listOf(
            ControlStick(
                "move", "main", 0.05f, 0.95f, Size(150f), Visibility.IN_GAME,
                ControlLayout.wasd(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D),
                lock = listOf(Action.Key(KeyEvent.KEYCODE_CTRL_LEFT)), canLock = true, lockThreshold = 0.3f, deadZone = 0.2f,
            ),
        ),
        info = info,
    )

    @Test
    fun zalithKeepsButtonsLayersAndDetails() {
        val text = ControlExport.write(layout, ExportTarget.ZALITH, screen)
        val json = JSONObject(text)
        assertEquals(12, json.getInt("editorVersion"))
        val back = ControlLayout.parse(text, "x")
        assertEquals("Test", back.name)
        assertEquals(info.copy(), back.info)
        val jump = back.buttons.first { it.id == "jump" }
        assertEquals(listOf(Action.Key(KeyEvent.KEYCODE_SPACE)), jump.press)
        assertEquals(Visibility.IN_GAME, jump.visibility)
        assertEquals(0.9f, jump.x, 0.0001f)
        assertEquals(60f, jump.width.dp!!, 0.01f)
        assertEquals(listOf(Action.Key(KeyEvent.KEYCODE_SHIFT_LEFT)), back.buttons.first { it.id == "sneak" }.toggle)
        assertEquals(0.1f, back.buttons.first { it.id == "sneak" }.width.fraction, 0.0001f)
        assertEquals(listOf(Action.Mouse(0)), back.buttons.first { it.id == "attack" }.press)
        assertEquals(listOf(Action.Layer(listOf("extra"), Action.LAYER_TOGGLE)), back.buttons.first { it.id == "more" }.press)
        assertFalse(back.layers.first { it.id == "extra" }.visible)
        val stick = back.sticks.single()
        assertEquals(listOf(Action.Key(KeyEvent.KEYCODE_W)), stick.directions[ControlLayout.NORTH])
        assertEquals(listOf(Action.Key(KeyEvent.KEYCODE_CTRL_LEFT)), stick.lock)
        assertEquals(150f, stick.size.dp!!, 0.01f)
    }

    @Test
    fun foldCraftKeepsButtonsLayersAndDetails() {
        val text = ControlExport.write(layout, ExportTarget.FCL, screen)
        assertEquals(21, JSONObject(text).getInt("controllerVersion"))
        val back = ControlLayout.parse(text, "x")
        assertEquals("Test", back.name)
        assertEquals("Wanders_Test3", back.info.author)
        assertEquals("1.2", back.info.version)
        assertEquals(3, back.info.versionCode)
        assertEquals(listOf(Action.Key(KeyEvent.KEYCODE_SPACE)), back.buttons.first { it.id == "jump" }.press)
        assertEquals(listOf(Action.Key(KeyEvent.KEYCODE_SHIFT_LEFT)), back.buttons.first { it.id == "sneak" }.toggle)
        assertEquals(listOf(Action.Mouse(0)), back.buttons.first { it.id == "attack" }.press)
        assertEquals(listOf(Action.Layer(listOf("extra"), Action.LAYER_TOGGLE)), back.buttons.first { it.id == "more" }.tap)
        assertEquals(Visibility.IN_MENU, back.buttons.first { it.id == "more" }.visibility)
        assertEquals(0.9f, back.buttons.first { it.id == "jump" }.x, 0.001f)
        assertFalse(back.layers.first { it.id == "extra" }.visible)
        val stick = back.sticks.single()
        assertEquals(listOf(Action.Key(KeyEvent.KEYCODE_W)), stick.directions[ControlLayout.NORTH])
        assertTrue(stick.canLock)
    }

    @Test
    fun pojavTurnsAHiddenLayerIntoADrawer() {
        val text = ControlExport.write(layout, ExportTarget.POJAV, screen)
        val json = JSONObject(text)
        assertEquals(8, json.getInt("version"))
        assertEquals(3, json.getJSONArray("mControlDataList").length())
        assertEquals(1, json.getJSONArray("mDrawerDataList").length())
        val back = parsePojav(text, "x", screen.width, screen.height, screen.density)
        assertEquals("Test", back.name)
        assertEquals("Wanders_Test3", back.info.author)
        val jump = back.buttons.first { it.text == "Jump" }
        assertEquals(listOf(Action.Key(KeyEvent.KEYCODE_SPACE)), jump.press)
        assertEquals(0.9f, jump.x, 0.001f)
        assertEquals(0.8f, jump.y, 0.001f)
        assertEquals(Visibility.IN_GAME, jump.visibility)
        assertEquals(listOf(Action.Key(KeyEvent.KEYCODE_SHIFT_LEFT)), back.buttons.first { it.text == "Sneak" }.toggle)
        assertEquals(50f, back.buttons.first { it.text == "Sneak" }.width.dp!!, 0.01f)
        assertEquals(listOf(Action.Key(KeyEvent.KEYCODE_T)), back.buttons.first { it.text == "Chat" }.press)
        assertEquals(1, back.sticks.size)
    }

    @Test
    fun pojarushKeepsTheDetails() {
        val back = ControlLayout.parse(ControlExport.write(layout, ExportTarget.POJARUSH, screen), "x")
        assertEquals(info, back.info)
        assertEquals(layout.buttons.size, back.buttons.size)
    }

    @Test
    fun keyCodesGoBothWays() {
        for (code in listOf(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_F5, KeyEvent.KEYCODE_ESCAPE)) {
            assertEquals(code, Keycodes.fromGlfwName(Keycodes.glfwName(code)!!))
            assertEquals(code, Keycodes.fromGlfwCode(Keycodes.glfwCode(code)!!))
            assertEquals(code, Keycodes.fromEvdev(Keycodes.evdevCode(code)!!))
        }
    }
}
