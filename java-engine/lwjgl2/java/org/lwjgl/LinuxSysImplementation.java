package org.lwjgl;

/** The phone as LWJGL 2's system: no AWT, and links and the clipboard go through Android. */
final class LinuxSysImplementation extends J2SESysImplementation {
	private static final int JNI_VERSION = 19;

	public int getRequiredJNIVersion() {
		return JNI_VERSION;
	}

	public boolean openURL(String url) {
		nOpenURL(url);
		return true;
	}

	public String getClipboard() {
		return nGetClipboard();
	}

	public void alert(String title, String message) {
		System.err.println(title + ": " + message);
	}

	public boolean has64Bit() {
		return true;
	}

	private static native void nOpenURL(String url);

	private static native String nGetClipboard();
}
