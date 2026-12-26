package org.lwjgl.opengl;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Minecraft asks LWJGL 2 for repeated keys where it reads text, which is all it says of that. */
public final class InputTyping {
	/** Realms' screens all ask for them, and so do these, which have a field to write in. */
	private static final String REALMS = "com\\.mojang\\.realmsclient\\..*(\\.InviteScreen|RealmsInvite|CreateOnline|CreateRealm|EditOnline|Settings|ResetWorld|ResetNormal|SlotOptions).*";

	private static final Map<String, Boolean> screens = new HashMap<String, Boolean>();

	private InputTyping() {
	}

	public static void set(boolean typing) {
		// The window is what loads the natives.
		if ( Display.isCreated() )
			nSet(typing && hasField());
	}

	/** Whether the screen that asks has something to write in. */
	private static boolean hasField() {
		for ( StackTraceElement call : new Throwable().getStackTrace() ) {
			String screen = call.getClassName();
			if ( screen.startsWith("org.lwjgl.") )
				continue;
			if ( screen.startsWith("com.mojang.realmsclient.") )
				return screen.matches(REALMS);
			Boolean known = screens.get(screen);
			if ( known == null )
				screens.put(screen, known = !isServerList(screen));
			return known;
		}
		return true;
	}

	/** The list of servers asks too, for its arrows. Its name differs in every version, but not its texts. */
	private static boolean isServerList(String screen) {
		if ( screen.endsWith(".GuiMultiplayer") )
			return true;
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		InputStream in = loader == null ? null : loader.getResourceAsStream(screen.replace('.', '/') + ".class");
		if ( in == null )
			return false;
		try {
			try {
				ByteArrayOutputStream code = new ByteArrayOutputStream();
				byte[] part = new byte[8192];
				for ( int read; (read = in.read(part)) > 0; )
					code.write(part, 0, read);
				return code.toString("ISO-8859-1").contains("selectServer.delete");
			} finally {
				in.close();
			}
		} catch (Exception e) {
			return false;
		}
	}

	private static native void nSet(boolean typing);
}
