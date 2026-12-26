package org.lwjgl.opengl;

import java.nio.ByteBuffer;

/** The phone has one surface, so a context needs to know nothing else about where it draws. */
final class LinuxPeerInfo extends PeerInfo {
	LinuxPeerInfo() {
		super(ByteBuffer.allocateDirect(8));
	}

	protected void doLockAndInitHandle() {
	}

	protected void doUnlock() {
	}
}
