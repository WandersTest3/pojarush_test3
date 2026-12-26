package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

import org.lwjgl.LWJGLException;

/** LWJGL 2's contexts, made by the launcher's OpenGL. A context's handle holds its pointer. */
final class LinuxContextImplementation implements ContextImplementation {
	private static final int MAJOR = 0x2091, MINOR = 0x2092, PROFILE = 0x9126, CORE = 1;

	public ByteBuffer create(PeerInfo peer_info, IntBuffer attribs, ByteBuffer shared_context_handle) throws LWJGLException {
		int major = 2, minor = 1, core = 0;
		if ( attribs != null )
			for ( int i = attribs.position(); i + 1 < attribs.limit() && attribs.get(i) != 0; i += 2 ) {
				int value = attribs.get(i + 1);
				switch ( attribs.get(i) ) {
					case MAJOR:
						major = value;
						break;
					case MINOR:
						minor = value;
						break;
					case PROFILE:
						core = value & CORE;
						break;
				}
			}
		// The display's context comes first, and the ones that share with it load things aside.
		long context = nCreate(pointer(shared_context_handle), shared_context_handle == null, major, minor, core);
		if ( context == 0 )
			throw new LWJGLException("Could not create context: " + nError());
		ByteBuffer handle = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder());
		handle.putLong(0, context);
		return handle;
	}

	long getGLXContext(ByteBuffer context_handle) {
		return pointer(context_handle);
	}

	long getDisplay(ByteBuffer peer_info_handle) {
		return 0;
	}

	public void releaseDrawable(ByteBuffer context_handle) {
	}

	public void swapBuffers() {
		ContextGL current = ContextGL.getCurrentContext();
		if ( current == null )
			throw new IllegalStateException("No context is current");
		nSwap(pointer(current.getHandle()));
	}

	public void releaseCurrentContext() throws LWJGLException {
		if ( !nMakeCurrent(0) )
			throw new LWJGLException("Could not release current context: " + nError());
	}

	public void update(ByteBuffer context_handle) {
	}

	public void makeCurrent(PeerInfo peer_info, ByteBuffer handle) throws LWJGLException {
		if ( !nMakeCurrent(pointer(handle)) )
			throw new LWJGLException("Could not make context current: " + nError());
	}

	public boolean isCurrent(ByteBuffer handle) {
		return nIsCurrent(pointer(handle));
	}

	public void setSwapInterval(int value) {
		nSwapInterval(value);
	}

	public void destroy(PeerInfo peer_info, ByteBuffer handle) {
		nDestroy(pointer(handle));
	}

	private static long pointer(ByteBuffer handle) {
		return handle == null ? 0 : handle.getLong(0);
	}

	private static native long nCreate(long shared, boolean on_screen, int major, int minor, int core);

	private static native void nSwap(long context);

	private static native boolean nMakeCurrent(long context);

	private static native boolean nIsCurrent(long context);

	private static native void nSwapInterval(int interval);

	private static native void nDestroy(long context);

	private static native String nError();
}
