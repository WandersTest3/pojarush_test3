package org.lwjgl.opengl;

import java.awt.Canvas;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;

import org.lwjgl.LWJGLException;

/** A phone has no AWT canvas to draw OpenGL in. */
final class LinuxCanvasImplementation implements AWTCanvasImplementation {
	public PeerInfo createPeerInfo(Canvas component, PixelFormat pixel_format, ContextAttribs attribs) throws LWJGLException {
		throw new LWJGLException("No AWT canvas on Android");
	}

	public GraphicsConfiguration findConfiguration(GraphicsDevice device, PixelFormat pixel_format) {
		return null;
	}
}
