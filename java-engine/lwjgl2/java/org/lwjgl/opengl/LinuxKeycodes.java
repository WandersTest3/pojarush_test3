package org.lwjgl.opengl;

import org.lwjgl.input.Keyboard;

/** GLFW's keys, which the launcher sends, as LWJGL 2 numbers them. */
final class LinuxKeycodes {
	private static final int LAST = 348;
	private static final int[] CODES = new int[LAST + 1];

	static {
		String letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
		for ( char c : letters.toCharArray() )
			CODES[c] = Keyboard.getKeyIndex(String.valueOf(c));
		for ( int i = 0; i < 19; i++ )
			CODES[290 + i] = Keyboard.getKeyIndex("F" + (i + 1));
		for ( int i = 0; i < 10; i++ )
			CODES[320 + i] = Keyboard.getKeyIndex("NUMPAD" + i);
		int[] others = {
			32, Keyboard.KEY_SPACE, 39, Keyboard.KEY_APOSTROPHE, 44, Keyboard.KEY_COMMA, 45, Keyboard.KEY_MINUS, 46, Keyboard.KEY_PERIOD,
			47, Keyboard.KEY_SLASH, 59, Keyboard.KEY_SEMICOLON, 61, Keyboard.KEY_EQUALS, 91, Keyboard.KEY_LBRACKET,
			92, Keyboard.KEY_BACKSLASH, 93, Keyboard.KEY_RBRACKET, 96, Keyboard.KEY_GRAVE, 256, Keyboard.KEY_ESCAPE,
			257, Keyboard.KEY_RETURN, 258, Keyboard.KEY_TAB, 259, Keyboard.KEY_BACK, 260, Keyboard.KEY_INSERT, 261, Keyboard.KEY_DELETE,
			262, Keyboard.KEY_RIGHT, 263, Keyboard.KEY_LEFT, 264, Keyboard.KEY_DOWN, 265, Keyboard.KEY_UP, 266, Keyboard.KEY_PRIOR,
			267, Keyboard.KEY_NEXT, 268, Keyboard.KEY_HOME, 269, Keyboard.KEY_END, 280, Keyboard.KEY_CAPITAL, 281, Keyboard.KEY_SCROLL,
			282, Keyboard.KEY_NUMLOCK, 283, Keyboard.KEY_SYSRQ, 284, Keyboard.KEY_PAUSE, 330, Keyboard.KEY_DECIMAL,
			331, Keyboard.KEY_DIVIDE, 332, Keyboard.KEY_MULTIPLY, 333, Keyboard.KEY_SUBTRACT, 334, Keyboard.KEY_ADD,
			335, Keyboard.KEY_NUMPADENTER, 336, Keyboard.KEY_NUMPADEQUALS, 340, Keyboard.KEY_LSHIFT, 341, Keyboard.KEY_LCONTROL,
			342, Keyboard.KEY_LMENU, 343, Keyboard.KEY_LMETA, 344, Keyboard.KEY_RSHIFT, 345, Keyboard.KEY_RCONTROL,
			346, Keyboard.KEY_RMENU, 347, Keyboard.KEY_RMETA, 348, Keyboard.KEY_APPS,
		};
		for ( int i = 0; i < others.length; i += 2 )
			CODES[others[i]] = others[i + 1];
	}

	private LinuxKeycodes() {
	}

	/** The key LWJGL 2 calls {@code glfw}, or -1 for one it has no name for. */
	static int fromGlfw(int glfw) {
		int code = glfw < 0 || glfw > LAST ? Keyboard.KEY_NONE : CODES[glfw];
		return code == Keyboard.KEY_NONE ? -1 : code;
	}

	/** The character a key has by itself, as X11 gives it: Enter's, Backspace's, Ctrl+V's. */
	static int controlCharacter(int glfw, boolean control) {
		switch ( glfw ) {
			case 257:
			case 335:
				return '\r';
			case 258:
				return '\t';
			case 259:
				return '\b';
			case 256:
				return 27;
			case 261:
				return 127;
			default:
				return control && glfw >= 'A' && glfw <= 'Z' ? glfw & 0x1F : 0;
		}
	}
}
