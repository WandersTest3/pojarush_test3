package org.lwjgl.opengl;

import java.awt.Canvas;
import java.awt.Component;
import java.awt.Insets;
import java.awt.Window;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.lwjgl.LWJGLException;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

/** The phone's screen as LWJGL 2's window, with the keys and the pointer the launcher sends. */
final class LinuxDisplay implements DisplayImplementation {
	/** What {@code poja_next_event} tells ({@code pojawindow.h}). */
	private static final int KEY = 1, CHAR = 2, BUTTON = 3, SCROLL = 4, CURSOR = 5, MOTION = 6, SIZE = 7, FOCUS = 8, CLOSE = 9;
	private static final int RELEASED = 0, REPEATED = 2, CONTROL = 2;
	private static final int BUTTONS = 8, WHEEL_STEP = 120;

	private final ByteBuffer event = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder());

	private final EventQueue keyboard = new EventQueue(Keyboard.EVENT_SIZE);
	private final ByteBuffer key_event = ByteBuffer.allocate(Keyboard.EVENT_SIZE);
	private final byte[] keys = new byte[Keyboard.KEYBOARD_SIZE];
	/** A pressed key whose character may still follow, and the character it has otherwise. */
	private int pressed_key = -1;
	private int pressed_char;
	private boolean pressed_repeat;

	private final EventQueue mouse = new EventQueue(Mouse.EVENT_SIZE);
	private final ByteBuffer mouse_event = ByteBuffer.allocate(Mouse.EVENT_SIZE);
	private final byte[] buttons = new byte[BUTTONS];
	private int x, y, wheel;
	/** How far a grabbed pointer moved since the last poll, and the part of a pixel left over. */
	private int moved_x, moved_y;
	private double left_x, left_y, left_wheel;
	private boolean grabbed;

	private int width, height;
	private boolean close_requested, focused = true;
	/** How many times more the window says it was resized. */
	private int resized;
	/** The canvas a version older than 1.6 draws in, whose size is what it takes for the window's. */
	private Canvas canvas;

	public DisplayMode init() {
		readSize();
		return mode();
	}

	private void readSize() {
		width = Math.max(1, nWidth());
		height = Math.max(1, nHeight());
	}

	private DisplayMode mode() {
		return new DisplayMode(width, height, 32, Math.max(1, Math.round(nRefreshRate())));
	}

	public void createWindow(DrawableLWJGL drawable, DisplayMode mode, Canvas parent, int x, int y) {
		readSize();
		canvas = parent;
		fitCanvas();
		// The window has the phone's size, whatever the game asked for: it hears of it as a resize, after
		// Display itself, which updates the window once while it makes it.
		resized = 2;
		close_requested = false;
	}

	/** Gives the canvas, in a window nobody sees, the size of the phone's. */
	private void fitCanvas() {
		if ( canvas == null || (canvas.getWidth() == width && canvas.getHeight() == height) )
			return;
		Component window = canvas;
		while ( window != null && !(window instanceof Window) )
			window = window.getParent();
		if ( window != null ) {
			Insets border = ((Window)window).getInsets();
			window.setSize(width + border.left + border.right, height + border.top + border.bottom);
			window.validate();
		}
		for ( Component part = canvas; part != null && part != window; part = part.getParent() )
			if ( part.getWidth() != width || part.getHeight() != height )
				part.setSize(width, height);
	}

	public void destroyWindow() {
	}

	public void switchDisplayMode(DisplayMode mode) {
		resized = Math.max(resized, 1);
	}

	public void resetDisplayMode() {
	}

	public int getGammaRampLength() {
		return 0;
	}

	public void setGammaRamp(FloatBuffer gammaRamp) throws LWJGLException {
		throw new LWJGLException("No gamma ramp on Android");
	}

	public String getAdapter() {
		return "Pojarush";
	}

	public String getVersion() {
		return null;
	}

	public void setTitle(String title) {
	}

	public boolean isCloseRequested() {
		boolean result = close_requested;
		close_requested = false;
		return result;
	}

	public boolean isVisible() {
		return true;
	}

	public boolean isActive() {
		return focused;
	}

	public boolean isDirty() {
		return false;
	}

	public PeerInfo createPeerInfo(PixelFormat pixel_format, ContextAttribs attribs) {
		return new LinuxPeerInfo();
	}

	public void update() {
		while ( nNextEvent(event) ) {
			int kind = event.getInt(0), a = event.getInt(4), b = event.getInt(8), modifiers = event.getInt(12);
			double dx = event.getDouble(16), dy = event.getDouble(24);
			if ( kind != CHAR )
				finishKey();
			switch ( kind ) {
				case KEY:
					key(a, b, modifiers);
					break;
				case CHAR:
					character(a);
					break;
				case BUTTON:
					if ( a >= 0 && a < BUTTONS ) {
						buttons[a] = (byte)(b == RELEASED ? 0 : 1);
						mouseEvent(a, buttons[a], 0, 0, 0);
					}
					break;
				case SCROLL:
					left_wheel += dy * WHEEL_STEP;
					int turned = (int)left_wheel;
					left_wheel -= turned;
					wheel += turned;
					if ( turned != 0 )
						mouseEvent(-1, 0, 0, 0, turned);
					break;
				case CURSOR:
					if ( !grabbed ) {
						x = (int)dx;
						y = height - 1 - (int)dy;
						mouseEvent(-1, 0, 0, 0, 0);
					}
					break;
				case MOTION:
					if ( grabbed ) {
						left_x += dx;
						left_y -= dy;
						int step_x = (int)left_x, step_y = (int)left_y;
						left_x -= step_x;
						left_y -= step_y;
						moved_x += step_x;
						moved_y += step_y;
						if ( step_x != 0 || step_y != 0 )
							mouseEvent(-1, 0, step_x, step_y, 0);
					}
					break;
				case SIZE:
					if ( a > 0 && b > 0 && (a != width || b != height) ) {
						width = a;
						height = b;
						fitCanvas();
						resized = Math.max(resized, 1);
					}
					break;
				case FOCUS:
					focused = a != 0;
					if ( !focused )
						releaseAll();
					break;
				case CLOSE:
					close_requested = true;
					break;
			}
		}
		finishKey();
	}

	/** LWJGL 2 tells a key and its character in one event, so a pressed key waits for the next one. */
	private void key(int glfw, int action, int modifiers) {
		int code = LinuxKeycodes.fromGlfw(glfw);
		if ( code < 0 || code >= keys.length )
			return;
		if ( action == RELEASED ) {
			if ( keys[code] != 0 ) {
				keys[code] = 0;
				keyEvent(code, 0, 0, false);
			}
			return;
		}
		keys[code] = 1;
		pressed_key = code;
		pressed_repeat = action == REPEATED;
		pressed_char = LinuxKeycodes.controlCharacter(glfw, (modifiers & CONTROL) != 0);
	}

	private void character(int code_point) {
		int key = pressed_key < 0 ? Keyboard.KEY_NONE : pressed_key;
		boolean repeat = pressed_key >= 0 && pressed_repeat;
		pressed_key = -1;
		for ( char c : Character.toChars(code_point) ) {
			keyEvent(key, 1, c, repeat);
			key = Keyboard.KEY_NONE;
		}
	}

	private void finishKey() {
		if ( pressed_key < 0 )
			return;
		int key = pressed_key;
		pressed_key = -1;
		keyEvent(key, 1, pressed_char, pressed_repeat);
	}

	private void releaseAll() {
		for ( int code = 0; code < keys.length; code++ )
			if ( keys[code] != 0 ) {
				keys[code] = 0;
				keyEvent(code, 0, 0, false);
			}
		for ( int button = 0; button < BUTTONS; button++ )
			if ( buttons[button] != 0 ) {
				buttons[button] = 0;
				mouseEvent(button, 0, 0, 0, 0);
			}
	}

	private void keyEvent(int code, int state, int character, boolean repeat) {
		key_event.clear();
		key_event.putInt(code).put((byte)state).putInt(character).putLong(System.nanoTime()).put((byte)(repeat ? 1 : 0));
		key_event.flip();
		keyboard.putEvent(key_event);
	}

	private void mouseEvent(int button, int state, int dx, int dy, int turned) {
		mouse_event.clear();
		mouse_event.put((byte)button).put((byte)state).putInt(grabbed ? dx : x).putInt(grabbed ? dy : y).putInt(turned)
			.putLong(System.nanoTime());
		mouse_event.flip();
		mouse.putEvent(mouse_event);
	}

	public void reshape(int x, int y, int width, int height) {
	}

	public DisplayMode[] getAvailableDisplayModes() {
		return new DisplayMode[] { mode() };
	}

	public int getPbufferCapabilities() {
		return 0;
	}

	public boolean isBufferLost(PeerInfo handle) {
		return false;
	}

	public PeerInfo createPbuffer(int width, int height, PixelFormat pixel_format, ContextAttribs attribs, IntBuffer pixelFormatCaps,
			IntBuffer pBufferAttribs) throws LWJGLException {
		throw new LWJGLException("No pbuffers on Android");
	}

	public void setPbufferAttrib(PeerInfo handle, int attrib, int value) {
		throw new UnsupportedOperationException();
	}

	public void bindTexImageToPbuffer(PeerInfo handle, int buffer) {
		throw new UnsupportedOperationException();
	}

	public void releaseTexImageFromPbuffer(PeerInfo handle, int buffer) {
		throw new UnsupportedOperationException();
	}

	public int setIcon(ByteBuffer[] icons) {
		return 0;
	}

	public void setResizable(boolean resizable) {
	}

	public boolean wasResized() {
		if ( resized == 0 )
			return false;
		resized--;
		return true;
	}

	public int getWidth() {
		return width;
	}

	public int getHeight() {
		return height;
	}

	public int getX() {
		return 0;
	}

	public int getY() {
		return 0;
	}

	public float getPixelScaleFactor() {
		return 1f;
	}

	public boolean hasWheel() {
		return true;
	}

	public int getButtonCount() {
		return BUTTONS;
	}

	public void createMouse() {
	}

	public void destroyMouse() {
	}

	public void pollMouse(IntBuffer coord_buffer, ByteBuffer states) {
		update();
		coord_buffer.put(0, grabbed ? moved_x : x);
		coord_buffer.put(1, grabbed ? moved_y : y);
		coord_buffer.put(2, wheel);
		moved_x = moved_y = wheel = 0;
		for ( int i = 0; i < BUTTONS && i < states.capacity(); i++ )
			states.put(i, buttons[i]);
	}

	public void readMouse(ByteBuffer buffer) {
		mouse.copyEvents(buffer);
	}

	public void grabMouse(boolean grab) {
		if ( grab == grabbed )
			return;
		grabbed = grab;
		// What waits was measured the other way.
		mouse.clearEvents();
		moved_x = moved_y = 0;
		left_x = left_y = 0;
		nSetGrabbed(grab);
	}

	public int getNativeCursorCapabilities() {
		return 0;
	}

	public void setCursorPosition(int x, int y) {
		this.x = x;
		this.y = y;
	}

	public void setNativeCursor(Object handle) {
	}

	public int getMinCursorSize() {
		return 0;
	}

	public int getMaxCursorSize() {
		return 0;
	}

	public void createKeyboard() {
	}

	public void destroyKeyboard() {
	}

	public void pollKeyboard(ByteBuffer keyDownBuffer) {
		update();
		for ( int i = 0; i < keys.length && i < keyDownBuffer.capacity(); i++ )
			keyDownBuffer.put(i, keys[i]);
	}

	public void readKeyboard(ByteBuffer buffer) {
		keyboard.copyEvents(buffer);
	}

	public Object createCursor(int width, int height, int xHotspot, int yHotspot, int numImages, IntBuffer images, IntBuffer delays) {
		return null;
	}

	public void destroyCursor(Object cursor_handle) {
	}

	public boolean isInsideWindow() {
		return true;
	}

	/** The next event as {@code PojaEvent} has it: four ints and two doubles. */
	private static native boolean nNextEvent(ByteBuffer event);

	private static native int nWidth();

	private static native int nHeight();

	private static native float nRefreshRate();

	private static native void nSetGrabbed(boolean grabbed);
}
