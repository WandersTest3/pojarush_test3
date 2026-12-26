package org.lwjgl.opengl;

/** Minecraft asks LWJGL 2 for repeated keys where it reads text, which is all it says of that. */
public final class InputTyping {
	private InputTyping() {
	}

	public static void set(boolean typing) {
		// The window is what loads the natives.
		if ( Display.isCreated() )
			nSet(typing);
	}

	private static native void nSet(boolean typing);
}
