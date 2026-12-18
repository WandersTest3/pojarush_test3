package com.wanderstest3.pojarush.controls

import android.view.KeyEvent

object Keycodes {
    private val named: Map<String, Int> = buildMap {
        for (c in 'A'..'Z') put(c.toString(), KeyEvent.KEYCODE_A + (c - 'A'))
        for (d in 0..9) put(d.toString(), KeyEvent.KEYCODE_0 + d)
        for (f in 1..12) put("F$f", KeyEvent.KEYCODE_F1 + f - 1)
        for (d in 0..9) put("KP_$d", KeyEvent.KEYCODE_NUMPAD_0 + d)
        put("SPACE", KeyEvent.KEYCODE_SPACE)
        put("APOSTROPHE", KeyEvent.KEYCODE_APOSTROPHE)
        put("COMMA", KeyEvent.KEYCODE_COMMA)
        put("MINUS", KeyEvent.KEYCODE_MINUS)
        put("PERIOD", KeyEvent.KEYCODE_PERIOD)
        put("SLASH", KeyEvent.KEYCODE_SLASH)
        put("SEMICOLON", KeyEvent.KEYCODE_SEMICOLON)
        put("EQUAL", KeyEvent.KEYCODE_EQUALS)
        put("LEFT_BRACKET", KeyEvent.KEYCODE_LEFT_BRACKET)
        put("BACKSLASH", KeyEvent.KEYCODE_BACKSLASH)
        put("RIGHT_BRACKET", KeyEvent.KEYCODE_RIGHT_BRACKET)
        put("GRAVE_ACCENT", KeyEvent.KEYCODE_GRAVE)
        put("ESCAPE", KeyEvent.KEYCODE_ESCAPE)
        put("ENTER", KeyEvent.KEYCODE_ENTER)
        put("TAB", KeyEvent.KEYCODE_TAB)
        put("BACKSPACE", KeyEvent.KEYCODE_DEL)
        put("INSERT", KeyEvent.KEYCODE_INSERT)
        put("DELETE", KeyEvent.KEYCODE_FORWARD_DEL)
        put("RIGHT", KeyEvent.KEYCODE_DPAD_RIGHT)
        put("LEFT", KeyEvent.KEYCODE_DPAD_LEFT)
        put("DOWN", KeyEvent.KEYCODE_DPAD_DOWN)
        put("UP", KeyEvent.KEYCODE_DPAD_UP)
        put("PAGE_UP", KeyEvent.KEYCODE_PAGE_UP)
        put("PAGE_DOWN", KeyEvent.KEYCODE_PAGE_DOWN)
        put("HOME", KeyEvent.KEYCODE_MOVE_HOME)
        put("END", KeyEvent.KEYCODE_MOVE_END)
        put("CAPS_LOCK", KeyEvent.KEYCODE_CAPS_LOCK)
        put("SCROLL_LOCK", KeyEvent.KEYCODE_SCROLL_LOCK)
        put("NUM_LOCK", KeyEvent.KEYCODE_NUM_LOCK)
        put("PRINT_SCREEN", KeyEvent.KEYCODE_SYSRQ)
        put("PAUSE", KeyEvent.KEYCODE_BREAK)
        put("KP_DECIMAL", KeyEvent.KEYCODE_NUMPAD_DOT)
        put("KP_DIVIDE", KeyEvent.KEYCODE_NUMPAD_DIVIDE)
        put("KP_MULTIPLY", KeyEvent.KEYCODE_NUMPAD_MULTIPLY)
        put("KP_SUBTRACT", KeyEvent.KEYCODE_NUMPAD_SUBTRACT)
        put("KP_ADD", KeyEvent.KEYCODE_NUMPAD_ADD)
        put("KP_ENTER", KeyEvent.KEYCODE_NUMPAD_ENTER)
        put("KP_EQUAL", KeyEvent.KEYCODE_NUMPAD_EQUALS)
        put("LEFT_SHIFT", KeyEvent.KEYCODE_SHIFT_LEFT)
        put("LEFT_CONTROL", KeyEvent.KEYCODE_CTRL_LEFT)
        put("LEFT_ALT", KeyEvent.KEYCODE_ALT_LEFT)
        put("LEFT_SUPER", KeyEvent.KEYCODE_META_LEFT)
        put("RIGHT_SHIFT", KeyEvent.KEYCODE_SHIFT_RIGHT)
        put("RIGHT_CONTROL", KeyEvent.KEYCODE_CTRL_RIGHT)
        put("RIGHT_ALT", KeyEvent.KEYCODE_ALT_RIGHT)
        put("RIGHT_SUPER", KeyEvent.KEYCODE_META_RIGHT)
        put("MENU", KeyEvent.KEYCODE_MENU)
    }

    private val evdev: Map<Int, Int> = buildMap {
        val rows = listOf(
            2 to "1", 3 to "2", 4 to "3", 5 to "4", 6 to "5", 7 to "6", 8 to "7", 9 to "8", 10 to "9", 11 to "0",
            1 to "ESCAPE", 12 to "MINUS", 13 to "EQUAL", 14 to "BACKSPACE", 15 to "TAB",
            16 to "Q", 17 to "W", 18 to "E", 19 to "R", 20 to "T", 21 to "Y", 22 to "U", 23 to "I", 24 to "O", 25 to "P",
            26 to "LEFT_BRACKET", 27 to "RIGHT_BRACKET", 28 to "ENTER", 29 to "LEFT_CONTROL",
            30 to "A", 31 to "S", 32 to "D", 33 to "F", 34 to "G", 35 to "H", 36 to "J", 37 to "K", 38 to "L",
            39 to "SEMICOLON", 40 to "APOSTROPHE", 41 to "GRAVE_ACCENT", 42 to "LEFT_SHIFT", 43 to "BACKSLASH",
            44 to "Z", 45 to "X", 46 to "C", 47 to "V", 48 to "B", 49 to "N", 50 to "M",
            51 to "COMMA", 52 to "PERIOD", 53 to "SLASH", 54 to "RIGHT_SHIFT", 55 to "KP_MULTIPLY", 56 to "LEFT_ALT",
            57 to "SPACE", 58 to "CAPS_LOCK",
            59 to "F1", 60 to "F2", 61 to "F3", 62 to "F4", 63 to "F5", 64 to "F6", 65 to "F7", 66 to "F8", 67 to "F9", 68 to "F10",
            69 to "NUM_LOCK", 70 to "SCROLL_LOCK",
            71 to "KP_7", 72 to "KP_8", 73 to "KP_9", 74 to "KP_SUBTRACT", 75 to "KP_4", 76 to "KP_5", 77 to "KP_6",
            78 to "KP_ADD", 79 to "KP_1", 80 to "KP_2", 81 to "KP_3", 82 to "KP_0", 83 to "KP_DECIMAL",
            87 to "F11", 88 to "F12", 96 to "KP_ENTER", 97 to "RIGHT_CONTROL", 98 to "KP_DIVIDE", 99 to "PRINT_SCREEN",
            100 to "RIGHT_ALT", 102 to "HOME", 103 to "UP", 104 to "PAGE_UP", 105 to "LEFT", 106 to "RIGHT",
            107 to "END", 108 to "DOWN", 109 to "PAGE_DOWN", 110 to "INSERT", 111 to "DELETE", 117 to "KP_EQUAL",
            119 to "PAUSE", 125 to "LEFT_SUPER", 126 to "RIGHT_SUPER",
        )
        rows.forEach { (code, name) -> named[name]?.let { put(code, it) } }
    }

    private val glfw: Map<Int, String> = buildMap {
        for (c in 'A'..'Z') put(c.code, c.toString())
        for (d in 0..9) put(48 + d, d.toString())
        for (f in 1..12) put(289 + f, "F$f")
        for (d in 0..9) put(320 + d, "KP_$d")
        putAll(
            mapOf(
                32 to "SPACE", 39 to "APOSTROPHE", 44 to "COMMA", 45 to "MINUS", 46 to "PERIOD", 47 to "SLASH",
                59 to "SEMICOLON", 61 to "EQUAL", 91 to "LEFT_BRACKET", 92 to "BACKSLASH", 93 to "RIGHT_BRACKET",
                96 to "GRAVE_ACCENT", 256 to "ESCAPE", 257 to "ENTER", 258 to "TAB", 259 to "BACKSPACE",
                260 to "INSERT", 261 to "DELETE", 262 to "RIGHT", 263 to "LEFT", 264 to "DOWN", 265 to "UP",
                266 to "PAGE_UP", 267 to "PAGE_DOWN", 268 to "HOME", 269 to "END", 280 to "CAPS_LOCK",
                281 to "SCROLL_LOCK", 282 to "NUM_LOCK", 283 to "PRINT_SCREEN", 284 to "PAUSE",
                330 to "KP_DECIMAL", 331 to "KP_DIVIDE", 332 to "KP_MULTIPLY", 333 to "KP_SUBTRACT", 334 to "KP_ADD",
                335 to "KP_ENTER", 336 to "KP_EQUAL", 340 to "LEFT_SHIFT", 341 to "LEFT_CONTROL", 342 to "LEFT_ALT",
                343 to "LEFT_SUPER", 344 to "RIGHT_SHIFT", 345 to "RIGHT_CONTROL", 346 to "RIGHT_ALT",
                347 to "RIGHT_SUPER", 348 to "MENU",
            )
        )
    }

    private val labels: Map<Int, String> = mapOf(
        KeyEvent.KEYCODE_SPACE to "Space", KeyEvent.KEYCODE_SHIFT_LEFT to "Shift", KeyEvent.KEYCODE_SHIFT_RIGHT to "Shift",
        KeyEvent.KEYCODE_CTRL_LEFT to "Ctrl", KeyEvent.KEYCODE_CTRL_RIGHT to "Ctrl", KeyEvent.KEYCODE_ALT_LEFT to "Alt",
        KeyEvent.KEYCODE_ALT_RIGHT to "Alt", KeyEvent.KEYCODE_ESCAPE to "Esc", KeyEvent.KEYCODE_ENTER to "Enter",
        KeyEvent.KEYCODE_TAB to "Tab", KeyEvent.KEYCODE_DEL to "⌫", KeyEvent.KEYCODE_DPAD_UP to "↑",
        KeyEvent.KEYCODE_DPAD_DOWN to "↓", KeyEvent.KEYCODE_DPAD_LEFT to "←", KeyEvent.KEYCODE_DPAD_RIGHT to "→",
    )

    fun fromGlfwName(name: String): Int? = named[name.removePrefix("GLFW_KEY_")]

    fun fromGlfwCode(code: Int): Int? = glfw[code]?.let { named[it] }

    fun label(code: Int): String = labels[code]
        ?: (KeyEvent.keyCodeToString(code) ?: code.toString()).removePrefix("KEYCODE_").replace("NUMPAD_", "Num ").let {
            if (it.length == 1) it else it.lowercase().replaceFirstChar { c -> c.uppercase() }
        }

    fun fromEvdev(code: Int): Int? = evdev[code]

    private val names: Map<Int, String> by lazy { named.entries.associate { (name, code) -> code to name } }
    private val glfwCodes: Map<Int, Int> by lazy { glfw.entries.mapNotNull { (g, name) -> named[name]?.let { it to g } }.toMap() }
    private val evdevCodes: Map<Int, Int> by lazy { evdev.entries.associate { (e, code) -> code to e } }

    /** `GLFW_KEY_<name>` for an Android key code (Zalith Launcher), or null. */
    fun glfwName(code: Int): String? = names[code]?.let { "GLFW_KEY_$it" }

    /** The GLFW key number for an Android key code (PojavLauncher and its forks), or null. */
    fun glfwCode(code: Int): Int? = glfwCodes[code]

    /** The Linux input number for an Android key code (Fold Craft Launcher), or null. */
    fun evdevCode(code: Int): Int? = evdevCodes[code]
}
