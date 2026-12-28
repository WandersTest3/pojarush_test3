package com.wanderstest3.pojarush.horizon

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.annotation.RequiresApi
import com.wanderstest3.pojarush.controls.Action
import com.wanderstest3.pojarush.controls.ControlButton
import com.wanderstest3.pojarush.controls.ControlLayout
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.controls.ControlStick
import com.wanderstest3.pojarush.controls.Games
import com.wanderstest3.pojarush.controls.Style
import com.wanderstest3.pojarush.controls.Visibility
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

interface ControlsHost {
    fun sendKey(code: Int, down: Boolean)
    fun toggleKeyboard()
    fun toggleMenu()
    fun sendText(text: String)
}

sealed interface Selection {
    data class Button(val index: Int) : Selection
    data class Stick(val index: Int) : Selection
}

@SuppressLint("ViewConstructor")
class ControlsView(
    context: Context,
    private val host: ControlsHost,
    private val settings: ControlSettings,
    initial: ControlLayout,
    private val showHandle: Boolean = true,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val scaledDensity = density * resources.configuration.fontScale
    private val uiHandler = Handler(Looper.getMainLooper())
    private val spamRunners = HashMap<Int, Runnable>()
    private val spamHeld = HashSet<Int>()

    var layout: ControlLayout = initial
        private set
    private var layerVisible = mutableMapOf<String, Boolean>()
    private var layerVisibility = mapOf<String, Visibility>()
    private var buttonRects = arrayOf<RectF>()
    private var stickCenters = arrayOf<FloatArray>()
    private var stickHome = arrayOf<FloatArray>()
    private var pressed = IntArray(0)
    private var toggled = BooleanArray(0)
    private var stickHeld = arrayOf<List<Action>>()
    private var stickKnob = arrayOf<FloatArray>()
    private var stickArmed = BooleanArray(0)
    private var stickLocked = BooleanArray(0)
    private var stickSneak = BooleanArray(0)
    private var stickLastTap = LongArray(0)
    private val heldKeys = HashMap<Int, Int>()
    private val heldMouse = IntArray(3)
    private val bridgeDown = BooleanArray(3)
    private val scrollRepeats = HashMap<Float, Runnable>()
    private val menuRect = RectF()

    var captured = false
        private set
    var physicalMouse = false
        private set
    /** The game is being played with something else than touches: the touch controls are out. */
    var physicalInput = false
        private set
    private var bothConnected = false
    private var pointerCaptured = false
    private val capturedButtonsDown = BooleanArray(3)
    private val inputManager = context.getSystemService(Context.INPUT_SERVICE) as InputManager
    private val deviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = scanDevices()
        override fun onInputDeviceRemoved(deviceId: Int) = scanDevices()
        override fun onInputDeviceChanged(deviceId: Int) = scanDevices()
    }

    /** A mouse already moved: some phones list it under another source, so device changes don't drop it. */
    private var mouseSeen = false

    private fun scanDevices() {
        var mouse = mouseSeen
        var keyboard = false
        for (id in InputDevice.getDeviceIds()) {
            val d = InputDevice.getDevice(id) ?: continue
            if (d.isVirtual) continue
            val isMouseClass = d.sources and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE
            val isTouchscreen = d.sources and InputDevice.SOURCE_TOUCHSCREEN == InputDevice.SOURCE_TOUCHSCREEN
            if (isMouseClass && !isTouchscreen) mouse = true
            if (d.sources and InputDevice.SOURCE_KEYBOARD == InputDevice.SOURCE_KEYBOARD &&
                d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC &&
                d.hasKeys(KeyEvent.KEYCODE_A)[0]
            ) keyboard = true
        }
        val both = mouse && keyboard
        val changed = mouse != physicalMouse || both != bothConnected
        physicalMouse = mouse
        bothConnected = both
        // Automatic: a mouse and a keyboard take over when they are connected.
        syncInputDevice(both && (changed || physicalInput))
        if (!changed) return
        syncPointerCapture()
        invalidate()
    }

    /** Shows or hides the touch controls for the input device chosen, [physical] being what is in
     * use when it is chosen automatically. */
    private fun syncInputDevice(physical: Boolean = physicalInput) {
        val next = when (settings.inputDevice) {
            "touch" -> false
            "keyboard", "controller" -> true
            else -> physical
        }
        if (next == physicalInput) return
        if (next) releaseAll()
        physicalInput = next
        invalidate()
    }

    /** A controller's button or stick, or a key or the mouse with both connected, was used. */
    fun physicalUsed(controller: Boolean) {
        if (editMode || settings.inputDevice != "auto" || physicalInput) return
        if (controller || bothConnected) syncInputDevice(true)
    }

    fun syncPointerCapture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val want = physicalMouse && !editMode && hasWindowFocus()
        if (want) {
            if (!hasPointerCapture()) {
                isFocusable = true
                isFocusableInTouchMode = true
                if (!isFocused) requestFocus()
                requestPointerCapture()
            }
            pointerCaptured = true
        } else if (pointerCaptured || hasPointerCapture()) {
            if (hasPointerCapture()) releasePointerCapture()
            pointerCaptured = false
        }
    }

    fun mouseButton(button: Int, down: Boolean) {
        if (captured && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && button in capturedButtonsDown.indices) {
            if (capturedButtonsDown[button] == down) return
            capturedButtonsDown[button] = down
        }
        mouse(button, down)
    }

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private var gyroOn = false
    private var gyroLast = 0L
    private val gyroListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val last = gyroLast
            gyroLast = e.timestamp
            if (last == 0L || !captured || editMode) return
            val dt = ((e.timestamp - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
            val (v0, v1) = e.values[0] to e.values[1]
            val (up, right) = when (display?.rotation ?: 0) {
                1 -> v0 to -v1
                2 -> -v1 to -v0
                3 -> -v0 to v1
                else -> v1 to v0
            }
            val k = GYRO_PIXELS_PER_RADIAN * dt * settings.gyroSensitivity
            val dx = if (kotlin.math.abs(up) > GYRO_DEAD_ZONE) -up * k else 0f
            val dy = if (kotlin.math.abs(right) > GYRO_DEAD_ZONE) -right * k * (if (settings.gyroInvertY) -1f else 1f) else 0f
            if (dx != 0f || dy != 0f) Games.link.look(dx, dy)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private fun syncGyro() {
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val want = settings.gyro && sensor != null && isAttachedToWindow
        if (want == gyroOn) return
        gyroOn = want
        gyroLast = 0L
        if (want && sensor != null) sensorManager?.registerListener(gyroListener, sensor, SensorManager.SENSOR_DELAY_GAME, uiHandler)
        else sensorManager?.unregisterListener(gyroListener)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        inputManager.registerInputDeviceListener(deviceListener, uiHandler)
        scanDevices()
        syncGyro()
    }

    override fun onDetachedFromWindow() {
        inputManager.unregisterInputDeviceListener(deviceListener)
        if (gyroOn) {
            sensorManager?.unregisterListener(gyroListener)
            gyroOn = false
        }
        if (pointerCaptured && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) releasePointerCapture()
        pointerCaptured = false
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) pointerCaptured = false
        syncPointerCapture()
    }

    override fun onPointerCaptureChange(hasCapture: Boolean) {
        super.onPointerCaptureChange(hasCapture)
        pointerCaptured = hasCapture
        if (!hasCapture) {
            for (b in capturedButtonsDown.indices) {
                if (capturedButtonsDown[b]) {
                    capturedButtonsDown[b] = false
                    mouse(b, false)
                }
            }
        }
    }

    override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): android.view.PointerIcon? {
        if (!editMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return android.view.PointerIcon.getSystemIcon(context, android.view.PointerIcon.TYPE_NULL)
        }
        return super.onResolvePointerIcon(event, pointerIndex)
    }

    private var padX = Float.NaN
    private var padY = Float.NaN

    /** How far the captured mouse moved, with the samples Android put together in one event. A
     * laptop's touchpad gives where the finger is instead. */
    private fun capturedMotion(e: MotionEvent): Pair<Float, Float> {
        if (e.isFromSource(InputDevice.SOURCE_TOUCHPAD)) {
            val from = padX to padY
            padX = e.x
            padY = e.y
            return if (from.first.isNaN() || e.pointerCount > 1) 0f to 0f else e.x - from.first to e.y - from.second
        }
        var dx = e.x
        var dy = e.y
        for (i in 0 until e.historySize) {
            dx += e.getHistoricalX(i)
            dy += e.getHistoricalY(i)
        }
        return dx to dy
    }

    override fun onCapturedPointerEvent(e: MotionEvent): Boolean {
        physicalUsed(controller = false)
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_UP) padX = Float.NaN
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> {
                val (dx, dy) = capturedMotion(e)
                if (captured) {
                    look(dx * PHYSICAL_LOOK, dy * PHYSICAL_LOOK)
                } else if (width > 0) {
                    // Menus: the captured mouse moves the launcher's cursor; the system arrow stays hidden.
                    if (cursorX < 0f) { cursorX = width / 2f; cursorY = height / 2f }
                    cursorX = (cursorX + dx * settings.mouseSpeed).coerceIn(0f, width - 1f)
                    cursorY = (cursorY + dy * settings.mouseSpeed).coerceIn(0f, height - 1f)
                    Games.link.cursor(cursorX, cursorY)
                    invalidate()
                }
            }
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP,
            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> {
                val down = e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS
                val button = when (e.actionButton) {
                    MotionEvent.BUTTON_SECONDARY -> 1
                    MotionEvent.BUTTON_TERTIARY -> 2
                    0 -> when {
                        e.buttonState and MotionEvent.BUTTON_SECONDARY != 0 -> 1
                        e.buttonState and MotionEvent.BUTTON_TERTIARY != 0 -> 2
                        else -> 0
                    }
                    else -> 0
                }
                if (capturedButtonsDown[button] != down) {
                    capturedButtonsDown[button] = down
                    if (!captured && cursorX >= 0f) Games.link.cursor(cursorX, cursorY)
                    mouse(button, down)
                }
            }
            MotionEvent.ACTION_SCROLL -> {
                val lines = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (lines != 0f) Games.link.wheel(lines)
            }
        }
        return true
    }
    var virtualMouse = settings.virtualMouse
        private set
    var editMode = false
        private set
    var selection: Selection? = null
        private set
    var onSelectionChanged: ((Selection?) -> Unit)? = null
    var onLayoutEdited: (() -> Unit)? = null
    /** A left click outside the world, at this height of the screen, 0 to 1. */
    var onMenuClick: ((Float) -> Unit)? = null
    private var mouseHudDrag = false
    private var cursorX = -1f
    private var cursorY = -1f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = runCatching { com.wanderstest3.pojarush.ui.launcherTypeface(context) }.getOrNull()?.let { Typeface.create(it, Typeface.BOLD) } ?: Typeface.DEFAULT_BOLD }
    private val cursorPath = Path()
    private var cursorDrawable: Drawable? = null
    private var menuDrawable: Drawable? = null
    private val appIcon: Drawable? = runCatching { context.packageManager.getApplicationIcon(context.packageName) }.getOrNull()
    private val images = HashMap<String, Bitmap?>()
    private val imagePaint = Paint().apply { isFilterBitmap = false }
    private val dstRect = Rect()

    private fun image(ref: String): Bitmap? {
        if (ref.isEmpty()) return null
        return images.getOrPut(ref) { runCatching { com.wanderstest3.pojarush.controls.HudImages.decode(ref) }.getOrNull() }
    }

    private fun drawImage(canvas: Canvas, bitmap: Bitmap, left: Float, top: Float, right: Float, bottom: Float, opacity: Float) {
        imagePaint.alpha = (opacity * 255).toInt().coerceIn(0, 255)
        dstRect.set(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
        canvas.drawBitmap(bitmap, null, dstRect, imagePaint)
    }
    private var lastHotbarSlot = -1
    private var lastHotbarTime = 0L
    private var cursorMovie: Movie? = null
    private var movieStart = 0L

    private val defaultStyle = com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }.getOrNull()

    private sealed class Role {
        class HudDrag(var lastX: Float, var lastY: Float) : Role()
        class Btn(var index: Int, var lastX: Float, var lastY: Float) : Role()
        class Stick(val index: Int) : Role()
        class Look(val startX: Float, val startY: Float, var lastX: Float, var lastY: Float, val downTime: Long) : Role() {
            var moved = false
            var mining = false
            var longPress: Runnable? = null
        }
        class Mouse(val startX: Float, val startY: Float, var lastX: Float, var lastY: Float, val downTime: Long) : Role() {
            var moved = false
            var dragging = false
            var consumed = false
            var longPress: Runnable? = null
        }
        class Scroll(var lastY: Float, val downTime: Long) : Role() {
            var travelled = 0f
            var scrolled = false
        }
        class Handle(val startX: Float, val startY: Float, val offX: Float, val offY: Float) : Role() {
            var moved = false
        }
        class Drag(val target: Selection, val offX: Float, val offY: Float, val startX: Float, val startY: Float, val below: Selection?, val deselect: Boolean = false) : Role() {
            var moved = false
        }
        class Hotbar(val slot: Int) : Role() {
            var repeat: Runnable? = null
        }
        /** A click on a menu. */
        data object Menu : Role()
        data object Ignore : Role()
    }

    private val roles = HashMap<Int, Role>()
    private var savedToggles: BooleanArray? = null
    private var savedLocks: BooleanArray? = null
    var menuHold = false

    init {
        setLayout(initial)
        loadCursor()
        loadMenuIcon()
    }

    /** The menu button's or the cursor's picture, still or moving, no bigger than they get. */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun small(file: File): Drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
        decoder.setTargetSampleSize(com.wanderstest3.pojarush.Pictures.sample(maxOf(info.size.width, info.size.height), ICON_PX))
    }

    private fun loadMenuIcon() {
        (menuDrawable as? AnimatedImageDrawable)?.stop()
        menuDrawable?.callback = null
        menuDrawable = null
        val file = File(settings.menuIcon)
        if (settings.menuIcon.isEmpty() || !file.isFile) return
        menuDrawable = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                small(file).also { d ->
                    d.callback = this
                    if (d is AnimatedImageDrawable) {
                        d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                        d.start()
                    }
                }
            } else {
                com.wanderstest3.pojarush.Pictures.decode(file, ICON_PX)?.let { BitmapDrawable(resources, it) }
            }
        }.getOrNull()
    }

    fun setLayout(next: ControlLayout) {
        images.clear()
        releaseAll()
        savedToggles = null
        savedLocks = null
        layout = next
        layerVisible = next.layers.associate { it.id to it.visible }.toMutableMap()
        layerVisibility = next.layers.associate { it.id to it.visibility }
        buttonRects = Array(next.buttons.size) { RectF() }
        stickCenters = Array(next.sticks.size) { floatArrayOf(0f, 0f, 0f) }
        stickHome = Array(next.sticks.size) { floatArrayOf(0f, 0f) }
        pressed = IntArray(next.buttons.size)
        toggled = BooleanArray(next.buttons.size)
        stickHeld = Array(next.sticks.size) { emptyList() }
        stickKnob = Array(next.sticks.size) { floatArrayOf(0f, 0f) }
        stickArmed = BooleanArray(next.sticks.size)
        stickLocked = BooleanArray(next.sticks.size)
        stickSneak = BooleanArray(next.sticks.size)
        stickLastTap = LongArray(next.sticks.size)
        relayout()
    }

    fun editLayout(next: ControlLayout, select: Selection? = selection) {
        val keep = layerVisible
        setLayout(next)
        keep.forEach { (k, v) -> if (k in layerVisible) layerVisible[k] = v }
        selection = select?.takeIf {
            when (it) {
                is Selection.Button -> it.index in next.buttons.indices
                is Selection.Stick -> it.index in next.sticks.indices
            }
        }
        onSelectionChanged?.invoke(selection)
        onLayoutEdited?.invoke()
        invalidate()
    }

    fun setEditMode(on: Boolean) {
        releaseAll()
        editMode = on
        selection = null
        onSelectionChanged?.invoke(null)
        syncPointerCapture()
        invalidate()
    }

    fun select(next: Selection?) {
        selection = next
        onSelectionChanged?.invoke(next)
        invalidate()
    }

    fun reloadSettings() {
        images.clear()
        syncGyro()
        virtualMouse = settings.virtualMouse
        textActions = settings.textActions
        syncInputDevice(physicalInput && settings.inputDevice == "auto" && bothConnected)
        relayout()
        loadCursor()
        loadMenuIcon()
        invalidate()
    }

    fun setCaptured(on: Boolean) {
        if (on == captured) return
        if (on) releaseAll() else pause()
        captured = on
        syncPointerCapture()
        if (on) {
            cursorX = if (width > 0) width / 2f else -1f
            cursorY = if (height > 0) height / 2f else -1f
            resumeIfPossible()
        } else {
            if (width > 0) {
                cursorX = width / 2f
                cursorY = height / 2f
            }
            if (virtualMouse) Games.link.cursor(cursorX, cursorY)
        }
        invalidate()
    }

    fun pause() {
        if (savedToggles == null && !editMode) {
            savedToggles = toggled.copyOf()
            savedLocks = stickLocked.copyOf()
        }
        val keep = if (editMode) emptyList() else toggled.indices.filter { i ->
            toggled[i] && i < layout.buttons.size && layout.buttons[i].toggle.any(::isShift)
        }
        val holding = if (editMode) emptyMap() else roles.filter { (_, role) ->
            role is Role.Btn && role.index < layout.buttons.size && !layout.buttons[role.index].spam &&
                layout.buttons[role.index].press.any { it is Action.Key && it.code != KeyEvent.KEYCODE_ESCAPE }
        }.mapValues { it.value as Role.Btn }
        val holdingKeys = HashMap<Int, Int>()
        holding.values.forEach { role ->
            layout.buttons[role.index].press.forEach { a ->
                if (a is Action.Key && a.code != KeyEvent.KEYCODE_ESCAPE && heldKeys.containsKey(a.code)) {
                    holdingKeys[a.code] = (holdingKeys[a.code] ?: 0) + 1
                }
            }
        }
        releaseAll(holdingKeys.keys)
        keep.forEach { i ->
            toggled[i] = true
            layout.buttons[i].toggle.filter(::isShift).forEach(::down)
        }
        holding.forEach { (id, role) ->
            roles[id] = role
            pressed[role.index]++
        }
        holdingKeys.forEach { (code, count) -> heldKeys[code] = count }
        if (keep.isNotEmpty() || holding.isNotEmpty()) invalidate()
    }

    private fun isShift(a: Action) =
        a is Action.Key && (a.code == KeyEvent.KEYCODE_SHIFT_LEFT || a.code == KeyEvent.KEYCODE_SHIFT_RIGHT)

    fun resumeIfPossible() {
        val toggles = savedToggles ?: return
        if (menuHold || !captured || editMode) return
        val locks = savedLocks
        savedToggles = null
        savedLocks = null
        toggles.forEachIndexed { i, on ->
            if (on && i < toggled.size && i < layout.buttons.size) {
                toggled[i] = true
                steady { layout.buttons[i].toggle.forEach(::down) }
            }
        }
        locks?.forEachIndexed { i, on ->
            if (on && i < stickLocked.size && i < layout.sticks.size) {
                val s = layout.sticks[i]
                stickLocked[i] = true
                setStickActions(i, s.directions[ControlLayout.NORTH].orEmpty())
                steady { s.lock.forEach(::down) }
                stickKnob[i][0] = 0f
                stickKnob[i][1] = -stickCenters[i][2]
            }
        }
        invalidate()
    }

    fun setVirtualMouse(on: Boolean) {
        virtualMouse = on
        settings.virtualMouse = on
        if (on && !captured) {
            centerCursorIfUnset()
            Games.link.cursor(cursorX, cursorY)
        }
        invalidate()
    }

    private fun centerCursorIfUnset() {
        if (cursorX < 0f) {
            cursorX = width / 2f
            cursorY = height / 2f
        }
    }

    fun releaseAll(kept: Set<Int> = emptySet()) {
        spamRunners.keys.toList().forEach { i -> layout.buttons.getOrNull(i)?.let { stopSpam(i, it) } ?: stopSpam(i) }
        spamHeld.clear()
        roles.values.forEach { role ->
            when (role) {
                is Role.Look -> role.longPress?.let(uiHandler::removeCallbacks)
                is Role.Mouse -> role.longPress?.let(uiHandler::removeCallbacks)
                is Role.Hotbar -> role.repeat?.let(uiHandler::removeCallbacks)
                is Role.HudDrag -> Games.link.hudDragMove(role.lastX, role.lastY, true)
                else -> {}
            }
        }
        roles.clear()
        pressed.fill(0)
        for (i in stickHeld.indices) {
            stickArmed[i] = false
            stickLocked[i] = false
            stickHeld[i] = emptyList()
            stickKnob[i][0] = 0f
            stickKnob[i][1] = 0f
            stickHomeAgain(i)
        }
        toggled.fill(false)
        stickSneak.fill(false)
        val hadInput = heldKeys.isNotEmpty() || heldMouse.any { it > 0 }
        heldKeys.keys.filter { it !in kept }.forEach { send(it, false) }
        heldKeys.clear()
        for (b in 0..2) { if (heldMouse[b] > 0) mouse(b, false) }
        heldMouse.fill(0)
        scrollRepeats.values.forEach(uiHandler::removeCallbacks)
        scrollRepeats.clear()
        if ((hadInput || captured) && kept.isEmpty()) Games.link.command("release")
        for (b in 0..2) mouse(b, false)
        invalidate()
    }

    private fun releaseStuckMouse() {
        for (b in 0..2) if (bridgeDown[b] && heldMouse[b] == 0 && !capturedButtonsDown[b]) mouse(b, false)
    }

    private fun loadCursor() {
        (cursorDrawable as? AnimatedImageDrawable)?.stop()
        cursorDrawable?.callback = null
        cursorDrawable = null
        cursorMovie = null
        val path = settings.cursorImage
        if (path.isEmpty()) return
        val file = File(path)
        if (!file.isFile) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val d = small(file)
                d.callback = this
                if (d is AnimatedImageDrawable) {
                    d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    d.start()
                }
                cursorDrawable = d
            } else if (file.name.endsWith(".gif", true)) {
                @Suppress("DEPRECATION")
                cursorMovie = Movie.decodeFile(file.absolutePath)
                movieStart = SystemClock.uptimeMillis()
            } else {
                com.wanderstest3.pojarush.Pictures.decode(file, ICON_PX)?.let { cursorDrawable = BitmapDrawable(resources, it) }
            }
        }
    }

    override fun verifyDrawable(who: Drawable): Boolean = who === cursorDrawable || who === menuDrawable || super.verifyDrawable(who)

    private fun matches(v: Visibility) = editMode || when (v) {
        Visibility.ALWAYS -> true
        Visibility.IN_GAME -> captured
        Visibility.IN_MENU -> !captured
    }

    private fun shown(layer: String, v: Visibility) =
        (editMode || layerVisible[layer] != false) && matches(layerVisibility[layer] ?: Visibility.ALWAYS) && matches(v)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        relayout()
        if (cursorX < 0f && w > 0) {
            cursorX = w / 2f
            cursorY = h / 2f
        }
    }

    private fun buttonSize(b: ControlButton, w: Int, h: Int): Pair<Float, Float> {
        val scale = settings.buttonScale
        return b.width.px(w, h, density) * scale to b.height.px(w, h, density) * scale
    }

    private fun stickSize(s: ControlStick, w: Int, h: Int): Float = s.size.px(w, h, density) * settings.buttonScale

    fun relayout() {
        val w = width
        val h = height
        if (w == 0 || h == 0) return
        layout.buttons.forEachIndexed { i, b ->
            val (bw, bh) = buttonSize(b, w, h)
            val left = (w - bw) * b.x
            val top = (h - bh) * b.y
            buttonRects[i].set(left, top, left + bw, top + bh)
        }
        layout.sticks.forEachIndexed { i, s ->
            val size = stickSize(s, w, h)
            stickCenters[i][0] = (w - size) * s.x + size / 2f
            stickCenters[i][1] = (h - size) * s.y + size / 2f
            stickCenters[i][2] = size / 2f
            stickHome[i][0] = stickCenters[i][0]
            stickHome[i][1] = stickCenters[i][1]
        }
        val mw = settings.menuSize * density
        val mh = settings.menuSize * density
        val left = (w - mw) * settings.menuX.coerceIn(0f, 1f)
        val top = (h - mh) * settings.menuY.coerceIn(0f, 1f)
        menuRect.set(left, top, left + mw, top + mh)
        invalidate()
    }

    private fun vibrate() {
        if (!settings.vibrate) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            } else {
                vibrator?.vibrate(VibrationEffect.createOneShot(12, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    var typing = false
    private var textActions = settings.textActions
    private val charMap: android.view.KeyCharacterMap = android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD)

    private fun types(code: Int): Boolean = charMap.get(code, 0) >= 32

    /** What is held is held by the controls, not by a finger: a button that stays on, or running with the stick. */
    private var steady = false
    /** Keys of those that the game itself keeps on or off at each press (its "Sprint: Toggle"). */
    private val tapped = HashSet<Int>()

    private fun steady(work: () -> Unit) {
        steady = true
        work()
        steady = false
    }

    private fun send(code: Int, down: Boolean) {
        if (down && steady && Games.link.keeps(code)) tapped += code
        else if (down || !tapped.remove(code)) return host.sendKey(code, down)
        host.sendKey(code, true)
        host.sendKey(code, false)
    }

    private fun key(code: Int, down: Boolean) {
        val count = heldKeys[code] ?: 0
        if (down && count == 0 && !textActions && !captured && types(code) && (typing || Games.link.isTyping())) return
        if (down) {
            heldKeys[code] = count + 1
            if (count == 0) send(code, true)
        } else if (count > 0) {
            if (count == 1) {
                heldKeys.remove(code)
                send(code, false)
            } else heldKeys[code] = count - 1
        }
    }

    private fun hotbarKey(code: Int): Boolean {
        if (!captured || editMode || code !in android.view.KeyEvent.KEYCODE_1..android.view.KeyEvent.KEYCODE_9) return false
        Games.link.command("hotbar ${code - android.view.KeyEvent.KEYCODE_0}")
        return true
    }

    private fun mouse(button: Int, down: Boolean) {
        if (button !in 0..2) return
        if (down) {
            bridgeDown[button] = true
            if (!captured && button == 0 && cursorX >= 0f) onMenuClick?.invoke(cursorY / height.coerceAtLeast(1))
            if (captured) Games.link.command("mouse ${mouseName(button)} down") else Games.link.button(button, true)
        } else {
            bridgeDown[button] = false
            Games.link.command("mouse ${mouseName(button)} up")
            Games.link.button(button, false)
        }
    }

    private fun mouseName(button: Int) = when (button) {
        1 -> "right"
        2 -> "middle"
        else -> "left"
    }

    private fun holdMouse(button: Int, down: Boolean) {
        if (down) {
            if (heldMouse[button]++ == 0) mouse(button, true)
        } else if (heldMouse[button] > 0) {
            if (--heldMouse[button] == 0) mouse(button, false)
        }
    }

    private fun down(a: Action) {
        when (a) {
            is Action.Key -> if (!hotbarKey(a.code)) key(a.code, true)
            is Action.Mouse -> holdMouse(a.button, true)
            is Action.Scroll -> if (a.repeat) {
                val r = object : Runnable {
                    override fun run() {
                        Games.link.wheel(a.lines)
                        uiHandler.postDelayed(this, 80)
                    }
                }
                scrollRepeats.put(a.lines, r)?.let(uiHandler::removeCallbacks)
                uiHandler.post(r)
            } else Games.link.wheel(a.lines)
            else -> instant(a)
        }
    }

    private fun up(a: Action) {
        when (a) {
            is Action.Key -> key(a.code, false)
            is Action.Mouse -> holdMouse(a.button, false)
            is Action.Scroll -> if (a.repeat) scrollRepeats.remove(a.lines)?.let(uiHandler::removeCallbacks)
            else -> {}
        }
    }

    /** Runs [actions] with [first]; a repeated action (two left clicks) taps again one game tick later per repeat. */
    private fun inTicks(actions: List<Action>, first: (Action) -> Unit) {
        val seen = HashMap<Action, Int>()
        for (a in actions) {
            val n = seen.merge(a, 1, Int::plus)!! - 1
            if (n == 0) first(a) else uiHandler.postDelayed({ tap(a) }, n * 50L)
        }
    }

    private fun tap(a: Action) {
        when (a) {
            is Action.Key -> if (!hotbarKey(a.code)) {
                key(a.code, true)
                key(a.code, false)
            }
            is Action.Mouse -> {
                holdMouse(a.button, true)
                holdMouse(a.button, false)
            }
            is Action.Scroll -> Games.link.wheel(a.lines)
            else -> instant(a)
        }
    }

    var onHideControls: (() -> Unit)? = null

    private fun instant(a: Action) {
        when (a) {
            Action.Keyboard -> host.toggleKeyboard()
            Action.Menu -> host.toggleMenu()
            Action.ToggleMouse -> setVirtualMouse(!virtualMouse)
            Action.HideControls -> onHideControls?.invoke()
            is Action.Text -> host.sendText(a.text)
            is Action.Layer -> {
                for (id in a.ids) {
                    layerVisible[id] = when (a.mode) {
                        Action.LAYER_SHOW -> true
                        Action.LAYER_HIDE -> false
                        else -> layerVisible[id] == false
                    }
                }
                invalidate()
            }
            else -> {}
        }
    }

    private fun buttonAt(x: Float, y: Float): Int {
        for (i in layout.buttons.indices.reversed()) {
            val b = layout.buttons[i]
            if ((editMode || b.interactive) && shown(b.layer, b.visibility) && buttonRects[i].contains(x, y)) return i
        }
        return -1
    }

    private fun selectionsAt(x: Float, y: Float): List<Selection> {
        val out = ArrayList<Selection>()
        for (i in layout.buttons.indices.reversed()) {
            val b = layout.buttons[i]
            if (shown(b.layer, b.visibility) && buttonRects[i].contains(x, y)) out += Selection.Button(i)
        }
        for (i in layout.sticks.indices.reversed()) {
            val s = layout.sticks[i]
            val c = stickCenters[i]
            if (shown(s.layer, s.visibility) && hypot(x - c[0], y - c[1]) <= c[2] * 1.15f) out += Selection.Stick(i)
        }
        return out
    }

    private fun stickAt(x: Float, y: Float): Int {
        for (i in layout.sticks.indices.reversed()) {
            val s = layout.sticks[i]
            val c = stickCenters[i]
            if (shown(s.layer, s.visibility) && hypot(x - c[0], y - c[1]) <= c[2] * 1.15f) return i
        }
        var best = -1
        var bestDist = Float.MAX_VALUE
        for (i in layout.sticks.indices.reversed()) {
            val s = layout.sticks[i]
            if (s.floatArea <= 0f || !shown(s.layer, s.visibility)) continue
            val c = stickCenters[i]
            val d = hypot(x - c[0], y - c[1])
            if (d <= c[2] * (1.15f + s.floatArea) && d < bestDist) {
                best = i
                bestDist = d
            }
        }
        return best
    }

    private fun moveStickTo(i: Int, x: Float, y: Float) {
        val c = stickCenters[i]
        val r = c[2]
        c[0] = x.coerceIn(r, (width - r).coerceAtLeast(r))
        c[1] = y.coerceIn(r, (height - r).coerceAtLeast(r))
    }

    private fun stickHomeAgain(i: Int) {
        if (i !in stickHome.indices) return
        stickCenters[i][0] = stickHome[i][0]
        stickCenters[i][1] = stickHome[i][1]
    }


    private fun stopSpam(i: Int) {
        spamRunners.remove(i)?.let(uiHandler::removeCallbacks)
    }

    private fun stopSpam(i: Int, b: ControlButton) {
        stopSpam(i)
        if (spamHeld.remove(i)) b.press.forEach(::up)
    }


    private fun startSpam(i: Int, b: ControlButton) {
        stopSpam(i, b)
        val period = 1000.0 / b.spamCps.coerceIn(1f, 40f)
        val hold = (period / 2.0).coerceAtMost(40.0).toLong().coerceAtLeast(8L)
        val start = android.os.SystemClock.uptimeMillis()
        var n = 0L
        val r = object : Runnable {
            override fun run() {
                if (spamHeld.remove(i)) {
                    b.press.forEach(::up)
                    n++
                    uiHandler.postAtTime(this, start + (n * period).toLong())
                } else {
                    spamHeld += i
                    b.press.forEach(::down)
                    uiHandler.postAtTime(this, android.os.SystemClock.uptimeMillis() + hold)
                }
            }
        }
        spamRunners[i] = r
        uiHandler.post(r)
    }

    private fun stunSlam(b: ControlButton) {
        if (!captured || editMode) return
        val breaker = b.slamBreaker.coerceIn(1, 9)
        val mace = b.slamMace.coerceIn(1, 9)
        Games.link.command("slam $breaker $mace")
    }

    private fun pressButton(i: Int) {
        val b = layout.buttons[i]
        pressed[i]++
        vibrate()
        if (b.stunSlam) stunSlam(b)
        else if (b.spam && b.press.isNotEmpty()) startSpam(i, b) else inTicks(b.press, ::down)
        if (b.toggle.isNotEmpty()) {
            toggled[i] = !toggled[i]
            savedToggles?.let { if (i < it.size) it[i] = toggled[i] }
            steady { if (toggled[i]) b.toggle.forEach(::down) else b.toggle.forEach(::up) }
        }
        invalidate()
    }

    private fun releaseButton(i: Int, tapped: Boolean) {
        val b = layout.buttons[i]
        if (pressed[i] > 0) pressed[i]--
        if (b.stunSlam) Unit
        else if (b.spam && b.press.isNotEmpty()) stopSpam(i, b) else b.press.distinct().forEach(::up)
        if (tapped) inTicks(b.tap, ::tap)
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun fromMouse(e: MotionEvent): Boolean = e.source and android.view.InputDevice.SOURCE_MOUSE == android.view.InputDevice.SOURCE_MOUSE

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (fromMouse(e)) return onMouseButtonEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.actionMasked == MotionEvent.ACTION_DOWN && roles.isNotEmpty()) {
                    roles.keys.toList().forEach { pointerUp(it, e.eventTime, true) }
                }
                val index = e.actionIndex
                if (!pointerDown(e.getPointerId(index), e.getX(index), e.getY(index), e.eventTime, e.actionMasked == MotionEvent.ACTION_DOWN)) return false
            }
            MotionEvent.ACTION_MOVE -> for (index in 0 until e.pointerCount) pointerMove(e.getPointerId(index), e.getX(index), e.getY(index))
            MotionEvent.ACTION_POINTER_UP -> {
                val index = e.actionIndex
                pointerUp(e.getPointerId(index), e.eventTime, false)
            }
            MotionEvent.ACTION_UP -> {
                pointerUp(e.getPointerId(e.actionIndex), e.eventTime, false)
                if (roles.isEmpty()) releaseStuckMouse()
            }
            MotionEvent.ACTION_CANCEL -> {
                roles.keys.toList().forEach { pointerUp(it, e.eventTime, true) }
                releaseAll()
            }
        }
        return true
    }

    /// A physical mouse's clicks: Android delivers them as ACTION_DOWN/UP touch events
    /// (not through onGenericMotionEvent), with the button in getButtonState(). Routed
    /// straight to a real mouse click instead of the finger-touch roles above (which would
    /// otherwise treat a physical click as a drag-to-look or a button tap at the pointer's
    /// position, which is wrong once there's a real cursor to click with).
    private fun onMouseButtonEvent(e: MotionEvent): Boolean {
        val button = when {
            e.buttonState and MotionEvent.BUTTON_SECONDARY != 0 -> 1
            e.buttonState and MotionEvent.BUTTON_TERTIARY != 0 -> 2
            else -> 0
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_BUTTON_PRESS -> {
                if (mouseHudDrag) return true
                if (!captured) {
                    cursorX = e.x.coerceIn(0f, (width - 1).coerceAtLeast(0).toFloat())
                    cursorY = e.y.coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat())
                    Games.link.cursor(cursorX, cursorY)
                    if (button == 0 && Games.link.hudDragStart(cursorX, cursorY)) {
                        mouseHudDrag = true
                        invalidate()
                        return true
                    }
                }
                if (!bridgeDown[button]) mouse(button, true)
            }
            MotionEvent.ACTION_MOVE -> if (mouseHudDrag) {
                cursorX = e.x.coerceIn(0f, (width - 1).coerceAtLeast(0).toFloat())
                cursorY = e.y.coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat())
                Games.link.cursor(cursorX, cursorY)
                Games.link.hudDragMove(cursorX, cursorY, false)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_BUTTON_RELEASE -> {
                if (mouseHudDrag) {
                    if (e.actionMasked == MotionEvent.ACTION_UP || e.buttonState and MotionEvent.BUTTON_PRIMARY == 0) {
                        mouseHudDrag = false
                        Games.link.hudDragMove(cursorX, cursorY, true)
                    }
                    return true
                }
                if (bridgeDown[button]) mouse(button, false)
            }
        }
        return true
    }

    /// A physical mouse's movement (no button held) and wheel: Android delivers these
    /// through onGenericMotionEvent, as ACTION_HOVER_MOVE and ACTION_SCROLL, never through
    /// onTouchEvent. Without this override a connected mouse could click (onTouchEvent above)
    /// but never move the cursor or look around.
    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (!fromMouse(e)) return super.onGenericMotionEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !hasPointerCapture() && !editMode) {
                    // A mouse is moving the arrow in game: capture it (hidden arrow, relative
                    // motion), even when its device did not look like a mouse.
                    mouseSeen = true
                    scanDevices()
                    syncPointerCapture()
                }
                if (captured) {
                    val dx = if (lastHoverX.isNaN()) 0f else e.x - lastHoverX
                    val dy = if (lastHoverY.isNaN()) 0f else e.y - lastHoverY
                    lastHoverX = e.x
                    lastHoverY = e.y
                    look(dx * PHYSICAL_LOOK, dy * PHYSICAL_LOOK)
                } else if (virtualMouse || physicalMouse) {
                    lastHoverX = Float.NaN
                    lastHoverY = Float.NaN
                    cursorX = e.x.coerceIn(0f, (width - 1).coerceAtLeast(0).toFloat())
                    cursorY = e.y.coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat())
                    Games.link.cursor(cursorX, cursorY)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_SCROLL -> {
                val lines = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (lines != 0f) Games.link.wheel(lines)
                return true
            }
        }
        return super.onGenericMotionEvent(e)
    }

    private companion object {
        const val GYRO_PIXELS_PER_RADIAN = 380f
        const val GYRO_DEAD_ZONE = 0.02f
        const val PHYSICAL_LOOK = 1.3f
        const val ICON_PX = 256
    }

    private var lastSelectTapTime = 0L
    private var lastHoverX = Float.NaN
    private var lastHoverY = Float.NaN

    /** [first]: no other finger is down. */
    private fun pointerDown(id: Int, x: Float, y: Float, time: Long, first: Boolean): Boolean {
        if (showHandle && menuRect.contains(x, y)) {
            roles[id] = Role.Handle(x, y, x - menuRect.left, y - menuRect.top)
            return true
        }
        if (physicalInput && !editMode) {
            if (settings.inputDevice == "auto") syncInputDevice(false)
            // Chosen for good, a touch still works the menus.
            else if (captured) {
                roles[id] = Role.Ignore
                return true
            }
        }
        if (editMode) {
            val hits = selectionsAt(x, y)
            val current = selection
            val onCurrent = current != null && current in hits
            val target = when {
                onCurrent -> current
                hits.isNotEmpty() -> hits[0]
                else -> current
            }
            if (target == null) {
                roles[id] = Role.Ignore
                return true
            }
            var below: Selection? = null
            if (onCurrent && hits.size > 1) below = hits[(hits.indexOf(current) + 1) % hits.size]
            if (target != current) {
                select(target)
                lastSelectTapTime = time
            } else if (onCurrent && below == null) {
                lastSelectTapTime = time
            }
            val (ox, oy) = when (target) {
                is Selection.Button -> x - buttonRects[target.index].left to y - buttonRects[target.index].top
                is Selection.Stick -> x - (stickCenters[target.index][0] - stickCenters[target.index][2]) to y - (stickCenters[target.index][1] - stickCenters[target.index][2])
            }
            // One tap (without moving) on the selected control, or on empty space, unselects it.
            val deselect = target == current && (hits.isEmpty() || (onCurrent && below == null))
            roles[id] = Role.Drag(target, ox, oy, x, y, below, deselect)
            return true
        }
        val b = if (physicalInput) -1 else buttonAt(x, y)
        if (b >= 0) {
            roles[id] = Role.Btn(b, x, y)
            pressButton(b)
            return true
        }
        val s = if (physicalInput) -1 else stickAt(x, y)
        if (s >= 0) {
            roles[id] = Role.Stick(s)
            stickDown(s, x, y, time)
            return true
        }
        if (Games.link.hudDragStart(x, y)) {
            roles[id] = Role.HudDrag(x, y)
            return true
        }
        if (captured) {
            if (settings.hotbarTouch) {
                val slot = Games.link.hotbarSlot(x, y)
                if (slot >= 0) {
                    Games.link.command("hotbar ${slot + 1}")
                    vibrate()
                    if (settings.hotbarSwap && slot == lastHotbarSlot && time - lastHotbarTime < 300) {
                        tap(Action.Key(android.view.KeyEvent.KEYCODE_F))
                        lastHotbarSlot = -1
                    } else {
                        lastHotbarSlot = slot
                        lastHotbarTime = time
                    }
                    val role = Role.Hotbar(slot)
                    if (settings.bedrockDrop) {
                        val every = settings.bedrockDropMs.toLong()
                        role.repeat = object : Runnable {
                            override fun run() {
                                if (roles[id] !== role) return
                                tap(Action.Key(android.view.KeyEvent.KEYCODE_Q))
                                uiHandler.postDelayed(this, every)
                            }
                        }.also { uiHandler.postDelayed(it, settings.longPressMs.toLong().coerceAtLeast(every)) }
                    }
                    roles[id] = role
                    return true
                }
            }
            val look = Role.Look(x, y, x, y, time)
            if (settings.screenTouch && settings.holdToMine) {
                look.longPress = Runnable {
                    if (!look.moved && roles[id] === look) {
                        look.mining = true
                        holdMouse(0, true)
                    }
                }.also { uiHandler.postDelayed(it, settings.longPressMs.toLong()) }
            }
            roles[id] = look
            return true
        }
        if (!virtualMouse) {
            if (first) {
                onMenuClick?.invoke(y / height.coerceAtLeast(1))
                return false
            }
            // Another finger is still down since before the menu opened (on the camera or on a button that is
            // held), so the game never hears of this one: it clicks through here.
            if (roles.values.any { it is Role.Menu }) roles[id] = Role.Ignore
            else {
                roles[id] = Role.Menu
                cursorX = x
                cursorY = y
                Games.link.cursor(x, y)
                mouse(0, true)
            }
            return true
        }
        val pointer = roles.values.firstOrNull { it is Role.Mouse } as Role.Mouse?
        if (pointer != null) {
            pointer.consumed = true
            pointer.longPress?.let(uiHandler::removeCallbacks)
            roles[id] = Role.Scroll(y, time)
            return true
        }
        val m = Role.Mouse(x, y, x, y, time)
        m.longPress = Runnable {
            if (!m.moved && !m.consumed && roles[id] === m) {
                m.dragging = true
                vibrate()
                mouse(0, true)
            }
        }.also { uiHandler.postDelayed(it, (settings.longPressMs.toLong() + 100).coerceAtLeast(350L)) }
        roles[id] = m
        return true
    }

    private var guideX: Float? = null
    private var guideY: Float? = null

    private fun snap(target: Selection, left: Float, top: Float, w: Float, h: Float): Pair<Float, Float> {
        val threshold = 10f * density
        val xs = mutableListOf(0f, width.toFloat())
        val ys = mutableListOf(0f, height.toFloat())
        layout.buttons.indices.forEach { i ->
            if (target == Selection.Button(i) || !shown(layout.buttons[i].layer, layout.buttons[i].visibility)) return@forEach
            val r = buttonRects[i]
            xs += listOf(r.left, r.right, r.centerX())
            ys += listOf(r.top, r.bottom, r.centerY())
        }
        layout.sticks.indices.forEach { i ->
            if (target == Selection.Stick(i) || !shown(layout.sticks[i].layer, layout.sticks[i].visibility)) return@forEach
            val c = stickCenters[i]
            xs += listOf(c[0] - c[2], c[0] + c[2], c[0])
            ys += listOf(c[1] - c[2], c[1] + c[2], c[1])
        }
        fun best(lines: List<Float>, start: Float, size: Float): Pair<Float, Float?> {
            var delta = 0f
            var line: Float? = null
            var distance = threshold
            for (l in lines) for (edge in floatArrayOf(start, start + size, start + size / 2f)) {
                val d = l - edge
                if (kotlin.math.abs(d) < distance) {
                    distance = kotlin.math.abs(d)
                    delta = d
                    line = l
                }
            }
            return delta to line
        }
        val (dx, lx) = best(xs, left, w)
        val (dy, ly) = best(ys, top, h)
        guideX = lx
        guideY = ly
        return (left + dx) to (top + dy)
    }

    private fun moveTo(target: Selection, rawLeft: Float, rawTop: Float) {
        val w = width
        val h = height
        when (target) {
            is Selection.Button -> {
                val b = layout.buttons[target.index]
                val (bw, bh) = buttonSize(b, w, h)
                val (left, top) = snap(target, rawLeft, rawTop, bw, bh)
                val nx = if (w - bw > 0f) (left / (w - bw)).coerceIn(0f, 1f) else 0f
                val ny = if (h - bh > 0f) (top / (h - bh)).coerceIn(0f, 1f) else 0f
                layout = layout.copy(buttons = layout.buttons.toMutableList().also { it[target.index] = b.copy(x = nx, y = ny) })
            }
            is Selection.Stick -> {
                val s = layout.sticks[target.index]
                val size = stickSize(s, w, h)
                val (left, top) = snap(target, rawLeft, rawTop, size, size)
                val nx = if (w - size > 0f) (left / (w - size)).coerceIn(0f, 1f) else 0f
                val ny = if (h - size > 0f) (top / (h - size)).coerceIn(0f, 1f) else 0f
                layout = layout.copy(sticks = layout.sticks.toMutableList().also { it[target.index] = s.copy(x = nx, y = ny) })
            }
        }
        relayout()
        onLayoutEdited?.invoke()
    }

    private fun pointerMove(id: Int, x: Float, y: Float) {
        when (val role = roles[id]) {
            is Role.HudDrag -> {
                role.lastX = x
                role.lastY = y
                Games.link.hudDragMove(x, y, false)
            }
            is Role.Handle -> {
                if (!role.moved && hypot(x - role.startX, y - role.startY) > 8f * density) role.moved = true
                if (role.moved) {
                    val mw = menuRect.width()
                    val mh = menuRect.height()
                    val left = (x - role.offX).coerceIn(0f, width - mw)
                    val top = (y - role.offY).coerceIn(0f, height - mh)
                    menuRect.set(left, top, left + mw, top + mh)
                    invalidate()
                }
            }
            is Role.Drag -> {
                if (!role.moved && hypot(x - role.startX, y - role.startY) > 6f * density) role.moved = true
                if (role.moved) moveTo(role.target, x - role.offX, y - role.offY)
            }
            is Role.Btn -> {
                val current = layout.buttons[role.index]
                if (current.penetrable && captured) look(x - role.lastX, y - role.lastY)
                role.lastX = x
                role.lastY = y
                val target = buttonAt(x, y)
                if (target >= 0 && target != role.index && current.swipe && layout.buttons[target].swipe) {
                    releaseButton(role.index, false)
                    role.index = target
                    pressButton(target)
                }
            }
            is Role.Stick -> stickMove(role.index, x, y)
            is Role.Menu -> {
                cursorX = x
                cursorY = y
                Games.link.cursor(x, y)
            }
            is Role.Look -> {
                val dx = x - role.lastX
                val dy = y - role.lastY
                role.lastX = x
                role.lastY = y
                if (!role.moved && hypot(x - role.startX, y - role.startY) > 10f * density) {
                    role.moved = true
                    if (!role.mining) role.longPress?.let(uiHandler::removeCallbacks)
                }
                if (role.moved) look(dx, dy)
            }
            is Role.Mouse -> {
                val dx = x - role.lastX
                val dy = y - role.lastY
                role.lastX = x
                role.lastY = y
                if (!role.moved && hypot(x - role.startX, y - role.startY) > 8f * density) {
                    role.moved = true
                    if (!role.dragging) role.longPress?.let(uiHandler::removeCallbacks)
                }
                if (role.moved && !role.consumed) {
                    cursorX = (cursorX + dx * settings.mouseSpeed).coerceIn(0f, width - 1f)
                    cursorY = (cursorY + dy * settings.mouseSpeed).coerceIn(0f, height - 1f)
                    Games.link.cursor(cursorX, cursorY)
                    invalidate()
                }
            }
            is Role.Scroll -> {
                val dy = y - role.lastY
                role.lastY = y
                role.travelled += dy
                val step = 24f * density
                while (role.travelled >= step) {
                    Games.link.wheel(1f)
                    role.travelled -= step
                    role.scrolled = true
                }
                while (role.travelled <= -step) {
                    Games.link.wheel(-1f)
                    role.travelled += step
                    role.scrolled = true
                }
            }
            else -> {}
        }
    }

    private fun look(dx: Float, dy: Float) {
        if (dx != 0f || dy != 0f) Games.link.look(dx * settings.lookSensitivity, dy * settings.lookSensitivity)
    }

    private fun pointerUp(id: Int, time: Long, cancel: Boolean) {
        when (val role = roles.remove(id)) {
            is Role.HudDrag -> Games.link.hudDragMove(role.lastX, role.lastY, true)
            is Role.Handle -> {
                if (role.moved) {
                    val w = width - menuRect.width()
                    val h = height - menuRect.height()
                    settings.menuX = if (w > 0f) (menuRect.left / w).coerceIn(0f, 1f) else 0.5f
                    settings.menuY = if (h > 0f) (menuRect.top / h).coerceIn(0f, 1f) else 0f
                } else if (!cancel) {
                    host.toggleMenu()
                }
            }
            is Role.Drag -> {
                guideX = null
                guideY = null
                if (!cancel && !role.moved && role.below != null && selection == role.target) {
                    lastSelectTapTime = 0L
                    select(role.below)
                } else if (!cancel && !role.moved && role.deselect && selection == role.target) {
                    lastSelectTapTime = 0L
                    select(null)
                }
                invalidate()
            }
            is Role.Btn -> releaseButton(role.index, !cancel)
            is Role.Stick -> stickUp(role.index)
            is Role.Menu -> mouse(0, false)
            is Role.Hotbar -> role.repeat?.let(uiHandler::removeCallbacks)
            is Role.Look -> {
                role.longPress?.let(uiHandler::removeCallbacks)
                if (role.mining) holdMouse(0, false)
                else if (!cancel && settings.screenTouch && settings.tapToUse && !role.moved && time - role.downTime < 300) tap(Action.Mouse(1))
            }
            is Role.Mouse -> {
                role.longPress?.let(uiHandler::removeCallbacks)
                if (role.dragging) mouse(0, false)
                else if (!cancel && !role.consumed && !role.moved && settings.tapToClick && time - role.downTime < 300) {
                    // The finger on a text field asks for the keyboard, wherever the cursor is.
                    onMenuClick?.invoke(role.lastY / height.coerceAtLeast(1))
                    mouse(0, true)
                    mouse(0, false)
                }
            }
            is Role.Scroll -> if (!cancel && captured && !role.scrolled && abs(role.travelled) < 6f * density && time - role.downTime < 300) {
                mouse(1, true)
                mouse(1, false)
            }
            else -> {}
        }
    }

    private fun stickDown(i: Int, x: Float, y: Float, time: Long) {
        val s = layout.sticks[i]
        if (stickLocked[i]) {
            stickLocked[i] = false
            s.lock.forEach(::up)
            setStickActions(i, emptyList())
        }
        val c = stickCenters[i]
        if (s.floatArea > 0f && hypot(x - c[0], y - c[1]) > c[2]) moveStickTo(i, x, y)
        stickMove(i, x, y)
    }

    private fun setStickActions(i: Int, next: List<Action>) {
        val old = stickHeld[i]
        old.filter { it !in next }.forEach(::up)
        steady { next.filter { it !in old }.forEach(::down) }
        stickHeld[i] = next
    }

    private fun stickMove(i: Int, x: Float, y: Float) {
        val s = layout.sticks[i]
        val c = stickCenters[i]
        val radius = c[2]
        val dx = x - c[0]
        val dy = y - c[1]
        val dist = hypot(dx, dy)
        val ratio = if (radius > 0f) dist / radius else 0f
        val k = if (dist > radius && dist > 0f) radius / dist else 1f
        stickKnob[i][0] = dx * k
        stickKnob[i][1] = dy * k
        val dead = min(s.deadZone, 0.35f)
        val dir = if (ratio < dead) -1 else {
            val deg = (Math.toDegrees(atan2(-dy, dx).toDouble()) + 360.0) % 360.0
            (((deg + 22.5) / 45.0).toInt()) % 8
        }
        val forward = dir == ControlLayout.NORTH || dir == ControlLayout.NORTH_EAST || dir == ControlLayout.NORTH_WEST
        val run = if (s.autoRun && forward && !stickLocked[i]) s.lock.ifEmpty { listOf(Action.Key(android.view.KeyEvent.KEYCODE_CTRL_LEFT)) } else emptyList()
        setStickActions(i, if (dir < 0) emptyList() else s.directions[dir].orEmpty() + run)
        val armed = s.canLock && dir == ControlLayout.NORTH && dist >= radius * (1f + s.lockThreshold)
        if (armed != stickArmed[i]) {
            stickArmed[i] = armed
            if (armed) vibrate()
        }
        invalidate()
    }

    private fun stickUp(i: Int) {
        val s = layout.sticks[i]
        if (stickArmed[i]) {
            stickArmed[i] = false
            stickLocked[i] = true
            setStickActions(i, s.directions[ControlLayout.NORTH].orEmpty())
            steady { s.lock.forEach(::down) }
            stickKnob[i][0] = 0f
            stickKnob[i][1] = -stickCenters[i][2]
        } else {
            setStickActions(i, emptyList())
            stickKnob[i][0] = 0f
            stickKnob[i][1] = 0f
            stickHomeAgain(i)
        }
        invalidate()
    }

    private fun drawFloatArea(canvas: Canvas, s: ControlStick, c: FloatArray) {
        if (s.floatArea <= 0f) return
        stroke.color = Color.argb(140, 255, 235, 59)
        stroke.strokeWidth = 1.5f * density
        canvas.drawCircle(c[0], c[1], c[2] * (1.15f + s.floatArea), stroke)
    }

    private fun alpha(color: Int, extra: Float): Int =
        Color.argb((Color.alpha(color) * extra).toInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private var still = false

    /** The layout as it is seen while playing, [width] by [height] points large. The view is of no other use after it. */
    fun drawStill(canvas: Canvas, width: Int, height: Int) {
        still = true
        captured = true
        measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        layout(0, 0, width, height)
        draw(canvas)
    }

    override fun onDraw(canvas: Canvas) {
        val baseOpacity = if (editMode || still) settings.opacity.coerceAtLeast(0.60f) else settings.opacity
        if ((settings.controlsHidden || physicalInput) && !editMode && !still) {
            drawMenuHandle(canvas, hidden = settings.controlsHidden)
            if (settings.controlsHidden) drawHideButtonsPulse(canvas)
            if (!captured && (virtualMouse || physicalMouse)) drawCursor(canvas)
            return
        }
        layout.sticks.forEachIndexed { i, s ->
            if (!shown(s.layer, s.visibility)) return@forEachIndexed
            val st = s.style ?: defaultStyle
            val opacity = baseOpacity * st.opacity
            val c = stickCenters[i]
            val active = stickHeld[i].isNotEmpty() || stickLocked[i]
            val frame = image(st.image)
            if (frame != null) {
                drawImage(canvas, frame, c[0] - c[2], c[1] - c[2], c[0] + c[2], c[1] + c[2], opacity)
                val knob = image(st.imagePressed)
                val kr = c[2] * 0.5f
                val kx = c[0] + stickKnob[i][0]
                val ky = c[1] + stickKnob[i][1]
                if (knob != null) drawImage(canvas, knob, kx - kr, ky - kr, kx + kr, ky + kr, opacity)
                else {
                    fill.color = alpha(st.stroke, opacity)
                    canvas.drawCircle(kx, ky, c[2] * 0.38f, fill)
                }
                if (editMode && selection == Selection.Stick(i)) {
                    stroke.color = Color.YELLOW
                    stroke.strokeWidth = 2.5f * density
                    canvas.drawCircle(c[0], c[1], c[2] + 3f * density, stroke)
                    drawFloatArea(canvas, s, c)
                }
                return@forEachIndexed
            }
            fill.color = alpha(if (stickArmed[i] || stickLocked[i]) st.fillPressed else st.fill, opacity)
            canvas.drawCircle(c[0], c[1], c[2], fill)
            stroke.color = alpha(st.stroke, opacity)
            stroke.strokeWidth = (st.strokeDp * density).coerceAtLeast(1f)
            canvas.drawCircle(c[0], c[1], c[2], stroke)
            fill.color = alpha(if (active) st.fillPressed else st.stroke, opacity)
            canvas.drawCircle(c[0] + stickKnob[i][0], c[1] + stickKnob[i][1], c[2] * 0.38f, fill)
            if (stickSneak[i]) {
                stroke.color = alpha(Color.YELLOW, opacity)
                canvas.drawCircle(c[0], c[1], c[2] * 0.5f, stroke)
            }
            if (editMode && selection == Selection.Stick(i)) drawFloatArea(canvas, s, c)
            if (editMode && selection == Selection.Stick(i)) {
                stroke.color = Color.YELLOW
                stroke.strokeWidth = 2.5f * density
                canvas.drawCircle(c[0], c[1], c[2] + 3f * density, stroke)
            }
        }
        layout.buttons.forEachIndexed { i, b ->
            if (!shown(b.layer, b.visibility)) return@forEachIndexed
            drawButton(canvas, b, buttonRects[i], pressed[i] > 0 || toggled[i], baseOpacity)
            if (editMode && selection == Selection.Button(i)) {
                stroke.color = Color.YELLOW
                stroke.strokeWidth = 2.5f * density
                val r = buttonRects[i]
                canvas.drawRect(r.left - 3f * density, r.top - 3f * density, r.right + 3f * density, r.bottom + 3f * density, stroke)
            }
        }
        if (editMode) {
            stroke.color = Color.argb(220, 255, 214, 0)
            stroke.strokeWidth = 1.5f * density
            guideX?.let { canvas.drawLine(it, 0f, it, height.toFloat(), stroke) }
            guideY?.let { canvas.drawLine(0f, it, width.toFloat(), it, stroke) }
        }
        drawMenuHandle(canvas)
        if (!editMode && !captured && (virtualMouse || physicalMouse)) drawCursor(canvas)
    }

    private fun drawMenuHandle(canvas: Canvas, hidden: Boolean = false) {
        if (!showHandle) return
        if (hidden) return
        val a = settings.menuOpacity
        val r = menuRect.width().coerceAtMost(menuRect.height()) * settings.menuRadius
        val icon = menuDrawable ?: appIcon
        if (icon != null) {
            icon.alpha = (a * 255).toInt().coerceIn(0, 255)
            icon.setBounds(menuRect.left.toInt(), menuRect.top.toInt(), menuRect.right.toInt(), menuRect.bottom.toInt())
            canvas.save()
            menuPath.reset()
            menuPath.addRoundRect(menuRect, r, r, Path.Direction.CW)
            canvas.clipPath(menuPath)
            icon.draw(canvas)
            canvas.restore()
            return
        }
        fill.color = alpha(settings.menuColor, a)
        canvas.drawRoundRect(menuRect, r, r, fill)
        val bar = menuRect.width() * 0.46f
        val thick = (menuRect.height() * 0.07f).coerceAtLeast(1.5f * density)
        val cx = menuRect.centerX()
        val cy = menuRect.centerY()
        fill.color = alpha(Color.WHITE, a.coerceAtLeast(0.35f))
        for (k in -1..1) {
            val y = cy + k * thick * 2.6f
            canvas.drawRoundRect(cx - bar / 2f, y - thick / 2f, cx + bar / 2f, y + thick / 2f, thick / 2f, thick / 2f, fill)
        }
    }

    private val menuPath = Path()

    /** With the controls hidden, the buttons that show them again fade in to at most half
     * opacity every 10 seconds, stay so for 2 seconds and fade out: where they are is never lost. */
    private fun drawHideButtonsPulse(canvas: Canvas) {
        val hide = layout.buttons.indices.filter { i ->
            val b = layout.buttons[i]
            shown(b.layer, b.visibility) && Action.HideControls in (b.press + b.tap + b.toggle)
        }
        if (hide.isEmpty()) return
        val period = 10_000L
        val fade = 1_000L
        val hold = 2_000L
        val t = android.os.SystemClock.uptimeMillis() % period
        val level = when {
            t < fade -> t.toFloat() / fade
            t < fade + hold -> 1f
            t < 2 * fade + hold -> 1f - (t - fade - hold).toFloat() / fade
            else -> 0f
        }
        if (level > 0f) {
            hide.forEach { i ->
                val st = layout.buttons[i].style ?: defaultStyle
                val strength = 0.5f * level / st.opacity.coerceAtLeast(0.05f)
                drawButton(canvas, layout.buttons[i], buttonRects[i], false, strength)
            }
        }
        if (level > 0f || t >= period - 50L) postInvalidateOnAnimation()
        else postInvalidateDelayed(period - t)
    }

    private fun drawButton(canvas: Canvas, b: ControlButton, r: RectF, active: Boolean, baseOpacity: Float) {
        val st = b.style ?: defaultStyle
        val opacity = baseOpacity * st.opacity
        val picture = (if (active) image(st.imagePressed) else null) ?: image(st.image)
        val tinted = Color.alpha(st.tint) > 0
        if (picture != null) {
            if (tinted) imagePaint.colorFilter = PorterDuffColorFilter(st.tint, PorterDuff.Mode.SRC_ATOP)
            drawImage(canvas, picture, r.left, r.top, r.right, r.bottom, opacity)
            imagePaint.colorFilter = null
            if (active && st.imagePressed.isEmpty()) {
                fill.color = Color.argb((70 * opacity).toInt(), 255, 255, 255)
                canvas.drawRect(r, fill)
            }
            return
        }
        val radius = if (st.radiusInPx) st.radiusDp else st.radiusDp * density
        val rad = min(radius, min(r.width(), r.height()) / 2f)
        fill.color = alpha(if (active) st.fillPressed else st.fill, opacity)
        canvas.drawRoundRect(r, rad, rad, fill)
        if (st.strokeDp > 0f) {
            stroke.color = alpha(st.stroke, opacity)
            stroke.strokeWidth = st.strokeDp * density
            canvas.drawRoundRect(r, rad, rad, stroke)
        }
        if (tinted) {
            fill.color = alpha(st.tint, opacity)
            canvas.drawRoundRect(r, rad, rad, fill)
        }
        if (b.text.isEmpty()) return
        text.color = alpha(if (active) st.textPressed else st.text, opacity)
        val base = st.textSp * scaledDensity * settings.buttonScale.coerceIn(0.75f, 1.50f)
        val minSize = (base * 0.62f).coerceAtLeast(7f * scaledDensity)
        val maxWidth = r.width() * 0.88f
        val maxHeight = r.height() * 0.90f
        var size = base
        var lines: List<String>
        while (true) {
            text.textSize = size
            lines = wrapText(b.text, maxWidth, size <= minSize)
            val h = (text.descent() - text.ascent()) * lines.size
            if (lines.maxOf { text.measureText(it) } <= maxWidth && h <= maxHeight || size <= 4f * scaledDensity) break
            size = if (size > minSize) maxOf(minSize, size * 0.92f) else size * 0.92f
        }
        text.textSize = size
        val lineHeight = text.descent() - text.ascent()
        var baseline = r.centerY() - lineHeight * (lines.size - 1) / 2f - (text.descent() + text.ascent()) / 2f
        for (line in lines) {
            canvas.drawText(line, r.centerX(), baseline, text)
            baseline += lineHeight
        }
    }

    private fun wrapText(value: String, maxWidth: Float, wrap: Boolean): List<String> {
        val out = ArrayList<String>()
        for (raw in value.split('\n')) {
            if (!wrap || text.measureText(raw) <= maxWidth) {
                out += raw
                continue
            }
            var line = ""
            for (word in raw.split(' ')) {
                var rest = word
                val candidate = if (line.isEmpty()) rest else "$line $rest"
                if (text.measureText(candidate) <= maxWidth) {
                    line = candidate
                    continue
                }
                if (line.isNotEmpty()) {
                    out += line
                    line = ""
                }
                while (text.measureText(rest) > maxWidth && rest.length > 1) {
                    var n = rest.length - 1
                    while (n > 1 && text.measureText(rest, 0, n) > maxWidth) n--
                    out += rest.substring(0, n)
                    rest = rest.substring(n)
                }
                line = rest
            }
            if (line.isNotEmpty()) out += line
        }
        return out.ifEmpty { listOf("") }
    }

    private fun drawCursor(canvas: Canvas) {
        val s = 22f * density * settings.cursorSize
        val drawable = cursorDrawable
        val movie = cursorMovie
        if (drawable != null || movie != null) {
            val iw = (drawable?.intrinsicWidth ?: movie!!.width()).coerceAtLeast(1)
            val ih = (drawable?.intrinsicHeight ?: movie!!.height()).coerceAtLeast(1)
            val h = s * 1.3f
            val w = h * iw / ih
            val left = if (settings.cursorCenter) cursorX - w / 2f else cursorX
            val top = if (settings.cursorCenter) cursorY - h / 2f else cursorY
            if (drawable != null) {
                drawable.setBounds(left.toInt(), top.toInt(), (left + w).toInt(), (top + h).toInt())
                drawable.draw(canvas)
            } else if (movie != null) {
                val duration = movie.duration().takeIf { it > 0 } ?: 1000
                @Suppress("DEPRECATION")
                movie.setTime(((SystemClock.uptimeMillis() - movieStart) % duration).toInt())
                canvas.save()
                canvas.translate(left, top)
                canvas.scale(w / iw, h / ih)
                @Suppress("DEPRECATION")
                movie.draw(canvas, 0f, 0f)
                canvas.restore()
                postInvalidateOnAnimation()
            }
            return
        }
        cursorPath.reset()
        cursorPath.moveTo(cursorX, cursorY)
        cursorPath.lineTo(cursorX, cursorY + s)
        cursorPath.lineTo(cursorX + s * 0.28f, cursorY + s * 0.74f)
        cursorPath.lineTo(cursorX + s * 0.48f, cursorY + s * 1.10f)
        cursorPath.lineTo(cursorX + s * 0.62f, cursorY + s * 1.03f)
        cursorPath.lineTo(cursorX + s * 0.43f, cursorY + s * 0.68f)
        cursorPath.lineTo(cursorX + s * 0.78f, cursorY + s * 0.68f)
        cursorPath.close()
        fill.color = Color.WHITE
        canvas.drawPath(cursorPath, fill)
        stroke.color = Color.BLACK
        stroke.strokeWidth = 1.5f * density
        canvas.drawPath(cursorPath, stroke)
    }
}
