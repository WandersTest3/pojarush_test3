package com.wanderstest3.pojarush.controls

import android.graphics.Color
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

sealed interface Action {
    data class Key(val code: Int) : Action
    data class Mouse(val button: Int) : Action
    data class Scroll(val lines: Float, val repeat: Boolean) : Action
    data object Keyboard : Action
    data object Menu : Action
    data object ToggleMouse : Action
    data object HideControls : Action
    data class Text(val text: String) : Action
    data class Layer(val ids: List<String>, val mode: Int) : Action

    companion object {
        const val LAYER_TOGGLE = 0
        const val LAYER_SHOW = 1
        const val LAYER_HIDE = 2
    }
}

enum class Visibility { ALWAYS, IN_GAME, IN_MENU }

data class Size(val dp: Float?, val fraction: Float = 0f, val ofWidth: Boolean = false) {
    fun px(width: Int, height: Int, density: Float): Float =
        dp?.let { it * density } ?: (fraction * if (ofWidth) width else height)
}

data class Style(
    val fill: Int,
    val fillPressed: Int,
    val text: Int,
    val textPressed: Int,
    val stroke: Int,
    val strokeDp: Float,
    val radiusDp: Float,
    val textSp: Float,
    val radiusInPx: Boolean = false,
    val image: String = "",
    val imagePressed: String = "",
    val opacity: Float = 1f,
    /** The button's color laid over it and its image; the alpha is the intensity. */
    val tint: Int = 0,
) {
    fun withExtractedOpacity(): Style {
        if (image.isNotEmpty() || imagePressed.isNotEmpty() || opacity < 0.999f) return this
        val peak = maxOf(Color.alpha(fill), Color.alpha(fillPressed), Color.alpha(text), Color.alpha(textPressed), Color.alpha(stroke))
        if (peak <= 0 || peak >= 255) return this
        fun scale(c: Int) = Color.argb((Color.alpha(c) * 255f / peak).toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
        return copy(
            fill = scale(fill), fillPressed = scale(fillPressed), text = scale(text), textPressed = scale(textPressed), stroke = scale(stroke),
            opacity = peak / 255f,
        )
    }
}

data class ControlButton(
    val id: String,
    val text: String,
    val layer: String,
    val x: Float,
    val y: Float,
    val width: Size,
    val height: Size,
    val visibility: Visibility,
    val press: List<Action>,
    val tap: List<Action> = emptyList(),
    val toggle: List<Action> = emptyList(),
    val swipe: Boolean = false,
    val penetrable: Boolean = false,
    val interactive: Boolean = true,
    val style: Style? = null,
    val spam: Boolean = false,
    val spamCps: Float = 12f,
    val stunSlam: Boolean = false,
    val slamBreaker: Int = 1,
    val slamMace: Int = 2,
    /** Ticks from a combo's first click to its second. */
    val comboGap: Int = 1,
    val pearlCatch: Boolean = false,
    val pearlSlot: Int = 1,
    val windSlot: Int = 2,
) {
    /** What the button asks of the game instead of its actions. */
    val combo: String?
        get() = when {
            stunSlam -> "slam $slamBreaker $slamMace $comboGap"
            pearlCatch -> "pearl $pearlSlot $windSlot $comboGap"
            else -> null
        }
}

data class ControlStick(
    val id: String,
    val layer: String,
    val x: Float,
    val y: Float,
    val size: Size,
    val visibility: Visibility,
    val directions: Map<Int, List<Action>>,
    val lock: List<Action>,
    val canLock: Boolean,
    val lockThreshold: Float,
    val deadZone: Float,
    val doubleTap: List<Action> = emptyList(),
    val style: Style? = null,
    val autoRun: Boolean = false,
    /** How far around the joystick a touch moves it there, in its own radii. */
    val floatArea: Float = 0f,
) {
    companion object {
        const val MAX_FLOAT_AREA = 2f
    }
}

data class ControlLayer(val id: String, val visible: Boolean, val visibility: Visibility)

/** Who made a layout and which version it is, as Fold Craft Launcher and Zalith Launcher keep it. */
data class LayoutInfo(
    val author: String = "",
    val description: String = "",
    val version: String = "",
    val versionCode: Int = 1,
)

data class ControlLayout(
    val name: String,
    val layers: List<ControlLayer>,
    val buttons: List<ControlButton>,
    val sticks: List<ControlStick>,
    val info: LayoutInfo = LayoutInfo(),
) {
    companion object {
        const val EAST = 0
        const val NORTH_EAST = 1
        const val NORTH = 2
        const val NORTH_WEST = 3
        const val WEST = 4
        const val SOUTH_WEST = 5
        const val SOUTH = 6
        const val SOUTH_EAST = 7

        fun parse(text: String, fallbackName: String): ControlLayout {
            val json = JSONObject(text)
            return when {
                json.has("pojarush") -> PojarushFormat.parse(json, fallbackName)
                json.has("editorVersion") -> Zalith.parse(json, fallbackName)
                json.has("viewGroups") -> FoldCraft.parse(json, fallbackName)
                json.has("mControlDataList") || json.has("mJoystickDataList") || json.has("mDrawerDataList") -> Pojav.parse(json, fallbackName)
                json.optString("format") == DroidBridgeFormat.FORMAT || json.has("controls") -> DroidBridgeFormat.parse(json, fallbackName)
                else -> throw IllegalArgumentException("Unknown control layout format")
            }
        }

        fun write(layout: ControlLayout): String = PojarushFormat.write(layout).toString(2)

        fun wasd(up: Int, down: Int, left: Int, right: Int): Map<Int, List<Action>> {
            val u = listOf(Action.Key(up))
            val d = listOf(Action.Key(down))
            val l = listOf(Action.Key(left))
            val r = listOf(Action.Key(right))
            return mapOf(
                NORTH to u, SOUTH to d, WEST to l, EAST to r,
                NORTH_EAST to u + r, NORTH_WEST to u + l, SOUTH_EAST to d + r, SOUTH_WEST to d + l,
            )
        }
    }
}

private fun JSONObject.list(name: String): List<JSONObject> =
    optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()

private fun JSONArray?.ints(): List<Int> = this?.let { a -> (0 until a.length()).map { a.optInt(it) } } ?: emptyList()

private fun JSONArray?.strings(): List<String> = this?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()

private object Zalith {
    fun parse(json: JSONObject, fallbackName: String): ControlLayout {
        val styles = json.list("styles").associate { it.optString("uuid") to style(it.optJSONObject("darkStyle") ?: it.optJSONObject("lightStyle")) }
        val layers = mutableListOf<ControlLayer>()
        val buttons = mutableListOf<ControlButton>()
        val sticks = mutableListOf<ControlStick>()
        for (layer in json.list("layers")) {
            val id = layer.optString("uuid")
            layers += ControlLayer(id, !layer.optBoolean("hide", false), visibility(layer.optString("visibilityType")))
            for (b in layer.list("normalButtons")) buttons += button(b, id, styles, true)
            for (b in layer.list("textBoxes")) buttons += button(b, id, styles, false)
            for (s in layer.list("joystickButtons")) sticks += stick(s, id)
        }
        val meta = json.optJSONObject("info")
        val name = meta?.optJSONObject("name")?.let { translate(it) }?.takeIf { it.isNotBlank() } ?: fallbackName
        val info = LayoutInfo(
            author = meta?.optJSONObject("author")?.let { translate(it) }.orEmpty(),
            description = meta?.optJSONObject("description")?.let { translate(it) }.orEmpty(),
            version = meta?.optString("versionName").orEmpty(),
            versionCode = meta?.optInt("versionCode", 1) ?: 1,
        )
        return ControlLayout(name, layers, buttons, sticks, info)
    }

    private fun translate(t: JSONObject): String {
        val locale = Locale.getDefault()
        for (ls in t.list("matchQueue")) {
            val tag = ls.optString("language_tag")
            if (tag.isNotEmpty() && (locale.toLanguageTag().equals(tag, true) || locale.language.equals(tag, true))) return ls.optString("value")
        }
        return t.optString("default")
    }

    private fun visibility(v: String) = when (v) {
        "in_game" -> Visibility.IN_GAME
        "in_menu" -> Visibility.IN_MENU
        else -> Visibility.ALWAYS
    }

    private fun color(v: Long): Int {
        val high = (v ushr 32) and 0xFFFFFFFFL
        return if (high != 0L) high.toInt() else v.toInt()
    }

    private fun style(s: JSONObject?): Style? {
        s ?: return null
        fun alpha(c: Int, a: Double) = Color.argb((Color.alpha(c) * a).toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
        val a = s.optDouble("alpha", 1.0)
        val pa = s.optDouble("pressedAlpha", a)
        val radius = s.optJSONObject("borderRadius")?.optDouble("topStart", 0.0) ?: 0.0
        return Style(
            fill = alpha(color(s.optLong("backgroundColor", 0x80000000)), a),
            fillPressed = alpha(color(s.optLong("pressedBackgroundColor", 0xB3000000)), pa),
            text = alpha(color(s.optLong("contentColor", 0xFFFFFFFF)), a),
            textPressed = alpha(color(s.optLong("pressedContentColor", 0xFFFFFFFF)), pa),
            stroke = alpha(color(s.optLong("borderColor", 0xFFFFFFFF)), a),
            strokeDp = s.optDouble("borderWidth", 0.0).toFloat(),
            radiusDp = radius.toFloat(),
            textSp = s.optDouble("fontSize", 14.0).toFloat(),
            radiusInPx = true,
        ).withExtractedOpacity()
    }

    private fun size(s: JSONObject?): Pair<Size, Size> {
        s ?: return Size(50f) to Size(50f)
        return when (s.optString("type")) {
            "dp" -> Size(s.optDouble("widthDp", 50.0).toFloat()) to Size(s.optDouble("heightDp", 50.0).toFloat())
            "wrap_content" -> Size(s.optDouble("widthDp", 50.0).toFloat()) to Size(s.optDouble("heightDp", 50.0).toFloat())
            else -> Size(null, s.optInt("widthPercentage", 1400) / 10000f, s.optString("widthReference") == "screen_width") to
                Size(null, s.optInt("heightPercentage", 1400) / 10000f, s.optString("heightReference") == "screen_width")
        }
    }

    fun event(e: JSONObject): Action? {
        val key = e.optString("key")
        return when (e.optString("type")) {
            "key", "launcher_event" -> when {
                key.startsWith("GLFW_MOUSE_BUTTON_") -> when (key.removePrefix("GLFW_MOUSE_BUTTON_")) {
                    "LEFT", "1" -> Action.Mouse(0)
                    "RIGHT", "2" -> Action.Mouse(1)
                    "MIDDLE", "3" -> Action.Mouse(2)
                    else -> null
                }
                key == "launcher.event.switch_ime" -> Action.Keyboard
                key == "launcher.event.switch_menu" -> Action.Menu
                key == "launcher.event.scroll_up" -> Action.Scroll(1f, true)
                key == "launcher.event.scroll_up.single" -> Action.Scroll(1f, false)
                key == "launcher.event.scroll_down" -> Action.Scroll(-1f, true)
                key == "launcher.event.scroll_down.single" -> Action.Scroll(-1f, false)
                else -> Keycodes.fromGlfwName(key)?.let { Action.Key(it) }
            }
            "switch_layer" -> Action.Layer(listOf(key), Action.LAYER_TOGGLE)
            "show_layer" -> Action.Layer(listOf(key), Action.LAYER_SHOW)
            "hide_layer" -> Action.Layer(listOf(key), Action.LAYER_HIDE)
            "send_text" -> key.takeIf { it.isNotEmpty() }?.let { Action.Text(it) }
            else -> null
        }
    }

    private fun button(b: JSONObject, layer: String, styles: Map<String, Style?>, interactive: Boolean): ControlButton {
        val pos = b.optJSONObject("position")
        val (w, h) = size(b.optJSONObject("buttonSize"))
        val actions = b.list("clickEvents").mapNotNull { event(it) }
        val toggleable = b.optBoolean("isToggleable", false)
        val holdable = actions.filter { it is Action.Key || it is Action.Mouse }
        return ControlButton(
            id = b.optString("uuid"),
            text = b.optJSONObject("text")?.let { translate(it) }.orEmpty(),
            layer = layer,
            x = (pos?.optInt("x", 5000) ?: 5000) / 10000f,
            y = (pos?.optInt("y", 5000) ?: 5000) / 10000f,
            width = w,
            height = h,
            visibility = visibility(b.optString("visibilityType")),
            press = if (toggleable) actions - holdable.toSet() else actions,
            toggle = if (toggleable) holdable else emptyList(),
            swipe = b.optBoolean("isSwipple", false),
            penetrable = b.optBoolean("isPenetrable", false),
            interactive = interactive,
            style = cryoImages(styles[b.optString("buttonStyle")], b),
        )
    }

    /** Cryogenic Launcher keeps a button's pictures in the Zalith format as `cryoImage` and
     * `cryoImagePressed`, file names in its HUD images folder. */
    private fun cryoImages(style: Style?, b: JSONObject): Style? {
        val image = b.optString("cryoImage").takeIf { it.isNotBlank() && it != "null" }
        val pressed = b.optString("cryoImagePressed").takeIf { it.isNotBlank() && it != "null" }
        if (image == null && pressed == null) return style
        val base = style ?: HudImages.DEFAULT_STYLE
        return base.copy(
            image = image?.substringBeforeLast('.') ?: base.image,
            imagePressed = pressed?.substringBeforeLast('.') ?: base.imagePressed,
            opacity = base.opacity,
        )
    }

    private fun stick(s: JSONObject, layer: String): ControlStick {
        val pos = s.optJSONObject("position")
        val size = if (s.optString("sizeType") == "dp") Size(s.optDouble("sizeDp", 200.0).toFloat())
        else Size(null, s.optInt("sizePercentage", 2500).coerceAtLeast(2000) / 10000f, false)
        val names = mapOf(
            "east" to ControlLayout.EAST, "north_east" to ControlLayout.NORTH_EAST, "north" to ControlLayout.NORTH,
            "north_west" to ControlLayout.NORTH_WEST, "west" to ControlLayout.WEST, "south_west" to ControlLayout.SOUTH_WEST,
            "south" to ControlLayout.SOUTH, "south_east" to ControlLayout.SOUTH_EAST,
        )
        val directions = s.optJSONObject("directionEvents")?.let { d ->
            names.mapNotNull { (n, i) -> d.optJSONArray(n)?.let { a -> i to (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::event) } } }.toMap()
        } ?: ControlLayout.wasd(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D)
        val lock = if (s.has("lockEvents")) s.list("lockEvents").mapNotNull { event(it) } else listOf(Action.Key(KeyEvent.KEYCODE_CTRL_LEFT))
        return ControlStick(
            id = s.optString("uuid"),
            layer = layer,
            x = (pos?.optInt("x", 5000) ?: 5000) / 10000f,
            y = (pos?.optInt("y", 5000) ?: 5000) / 10000f,
            size = size,
            visibility = visibility(s.optString("visibilityType", "always")),
            directions = directions,
            lock = lock,
            canLock = s.optBoolean("canLock", true),
            lockThreshold = s.optDouble("lockThreshold", 0.3).toFloat(),
            deadZone = s.optDouble("deadZoneRatio", 0.5).toFloat(),
        )
    }
}

private object FoldCraft {
    fun parse(json: JSONObject, fallbackName: String): ControlLayout {
        val styles = json.list("buttonStyles").associate { it.optString("name") to style(it) }
        val stickStyles = json.list("directionStyles").associate { it.optString("name") to (it.optJSONObject("buttonStyle")?.let(::style)) }
        val layers = mutableListOf<ControlLayer>()
        val buttons = mutableListOf<ControlButton>()
        val sticks = mutableListOf<ControlStick>()
        for (group in json.list("viewGroups")) {
            val id = group.optString("id")
            layers += ControlLayer(id, group.optString("visibility", "VISIBLE") != "INVISIBLE", Visibility.ALWAYS)
            val data = group.optJSONObject("viewData") ?: continue
            for (b in data.list("buttonList")) buttons += button(b, id, styles)
            for (d in data.list("directionList")) sticks += stick(d, id, stickStyles)
        }
        val info = LayoutInfo(
            author = json.optString("author"),
            description = json.optString("description"),
            version = json.optString("version"),
            versionCode = json.optInt("versionCode", 1),
        )
        return ControlLayout(json.optString("name").ifBlank { fallbackName }, layers, buttons, sticks, info)
    }

    private fun style(s: JSONObject): Style = Style(
        fill = s.optInt("fillColor", Color.TRANSPARENT),
        fillPressed = s.optInt("fillColorPressed", Color.LTGRAY),
        text = s.optInt("textColor", Color.WHITE),
        textPressed = s.optInt("textColorPressed", Color.WHITE),
        stroke = s.optInt("strokeColor", Color.DKGRAY),
        strokeDp = s.optInt("strokeWidth", 10) / 10f,
        radiusDp = s.optInt("cornerRadius", 100) / 10f,
        textSp = s.optInt("textSize", 12).toFloat(),
    )

    private fun visibility(v: String) = when (v) {
        "IN_GAME" -> Visibility.IN_GAME
        "MENU", "IN_MENU" -> Visibility.IN_MENU
        else -> Visibility.ALWAYS
    }

    private fun base(info: JSONObject?): Triple<Pair<Float, Float>, Size, Size> {
        info ?: return Triple(0.5f to 0.5f, Size(50f), Size(50f))
        val pos = info.optInt("xPosition", 0) / 1000f to info.optInt("yPosition", 0) / 1000f
        if (info.optString("sizeType") == "ABSOLUTE") {
            return Triple(pos, Size(info.optInt("absoluteWidth", 50).toFloat()), Size(info.optInt("absoluteHeight", 50).toFloat()))
        }
        fun pct(o: JSONObject?) = Size(null, (o?.optInt("size", 50) ?: 50) / 1000f, o?.optString("reference") == "SCREEN_WIDTH")
        return Triple(pos, pct(info.optJSONObject("percentageWidth")), pct(info.optJSONObject("percentageHeight")))
    }

    private fun keys(codes: List<Int>): List<Action> = codes.mapNotNull { code ->
        when (code) {
            1000 -> Action.Mouse(0)
            1001 -> Action.Mouse(2)
            1002 -> Action.Mouse(1)
            1003 -> Action.Scroll(1f, false)
            1004 -> Action.Scroll(-1f, false)
            else -> Keycodes.fromEvdev(code)?.let { Action.Key(it) }
        }
    }

    private fun extras(e: JSONObject?): List<Action> {
        e ?: return emptyList()
        val out = mutableListOf<Action>()
        if (e.optBoolean("openMenu")) out += Action.Menu
        if (e.optBoolean("switchMouseMode")) out += Action.ToggleMouse
        if (e.optBoolean("input") || e.optBoolean("quickInput")) out += Action.Keyboard
        e.optString("outputText").takeIf { it.isNotEmpty() }?.let { out += Action.Text(it) }
        e.optJSONArray("bindViewGroup").strings().filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { out += Action.Layer(it, Action.LAYER_TOGGLE) }
        return out
    }

    private fun button(b: JSONObject, layer: String, styles: Map<String, Style>): ControlButton {
        val (pos, w, h) = base(b.optJSONObject("baseInfo"))
        val event = b.optJSONObject("event")
        val press = event?.optJSONObject("pressEvent")
        val click = event?.optJSONObject("clickEvent")
        val pressKeys = keys(press?.optJSONArray("outputKeycodes").ints())
        val clickKeys = keys(click?.optJSONArray("outputKeycodes").ints())
        val pressKeep = press?.optBoolean("autoKeep") == true
        val clickKeep = click?.optBoolean("autoKeep") == true
        return ControlButton(
            id = b.optString("id"),
            text = b.optString("text"),
            layer = layer,
            x = pos.first,
            y = pos.second,
            width = w,
            height = h,
            visibility = visibility(b.optJSONObject("baseInfo")?.optString("visibilityType").orEmpty()),
            press = (if (pressKeep) emptyList() else pressKeys) + extras(press),
            tap = (if (clickKeep) emptyList() else clickKeys) + extras(click),
            toggle = (if (pressKeep) pressKeys else emptyList()) + (if (clickKeep) clickKeys else emptyList()),
            swipe = event?.optBoolean("swipable", false) == true,
            penetrable = event?.optBoolean("pointerFollow", false) == true,
            style = styles[b.optString("style")],
        )
    }

    private fun stick(d: JSONObject, layer: String, styles: Map<String, Style?>): ControlStick {
        val (pos, w, _) = base(d.optJSONObject("baseInfo"))
        val e = d.optJSONObject("event")
        fun dir(name: String, default: Int) = e?.optJSONArray(name)?.ints()?.let { keys(it) } ?: keys(listOf(default))
        val up = dir("upKeycode", 17)
        val down = dir("downKeycode", 31)
        val left = dir("leftKeycode", 30)
        val right = dir("rightKeycode", 32)
        val sneak = if (e?.optBoolean("sneak", true) != false) keys(listOf(e?.optInt("sneakKeycode", 42) ?: 42)) else emptyList()
        return ControlStick(
            id = d.optString("id"),
            layer = layer,
            x = pos.first,
            y = pos.second,
            size = w,
            visibility = visibility(d.optJSONObject("baseInfo")?.optString("visibilityType").orEmpty()),
            directions = mapOf(
                ControlLayout.NORTH to up, ControlLayout.SOUTH to down, ControlLayout.WEST to left, ControlLayout.EAST to right,
                ControlLayout.NORTH_EAST to up + right, ControlLayout.NORTH_WEST to up + left,
                ControlLayout.SOUTH_EAST to down + right, ControlLayout.SOUTH_WEST to down + left,
            ),
            lock = emptyList(),
            canLock = e?.optBoolean("canLock", false) == true,
            lockThreshold = (e?.optInt("lockThreshold", 30) ?: 30) / 100f,
            deadZone = (e?.optInt("deadZone", 0) ?: 0) / 100f,
            doubleTap = sneak,
            style = styles[d.optString("style")],
        )
    }
}

internal fun parsePojav(text: String, fallbackName: String, width: Float, height: Float, density: Float): ControlLayout =
    Pojav.parse(JSONObject(text), fallbackName, Pojav.Screen(width, height, density))

private object Pojav {
    private const val KEYBOARD = -1
    private const val TOGGLE_CTRL = -2
    private const val MOUSE_PRIMARY = -3
    private const val MOUSE_SECONDARY = -4
    private const val VIRTUAL_MOUSE = -5
    private const val MOUSE_MIDDLE = -6
    private const val SCROLL_UP = -7
    private const val SCROLL_DOWN = -8
    private const val MENU = -9

    class Screen(val width: Float, val height: Float, val density: Float)

    private fun screen(): Screen {
        val m = android.content.res.Resources.getSystem().displayMetrics
        return Screen(maxOf(m.widthPixels, m.heightPixels).toFloat(), minOf(m.widthPixels, m.heightPixels).toFloat(), m.density)
    }

    fun parse(json: JSONObject, fallbackName: String, screen: Screen = screen()): ControlLayout {
        val main = "pojav"
        val layers = mutableListOf(ControlLayer(main, true, Visibility.ALWAYS))
        val buttons = mutableListOf<ControlButton>()
        val sticks = mutableListOf<ControlStick>()
        json.list("mControlDataList").forEachIndexed { i, b -> buttons += button(b, "b$i", main, screen) }
        json.list("mDrawerDataList").forEachIndexed { i, d ->
            val props = d.optJSONObject("properties") ?: return@forEachIndexed
            val layer = "drawer$i"
            layers += ControlLayer(layer, false, Visibility.ALWAYS)
            val head = button(props, "d$i", main, screen)
            buttons += head.copy(press = emptyList(), toggle = emptyList(), tap = listOf(Action.Layer(listOf(layer), Action.LAYER_TOGGLE)))
            val orientation = d.optString("orientation", "DOWN")
            val (hx, hy) = position(props, screen)
            val (hw, hh) = size(props, screen)
            var cx = hx
            var cy = hy
            var prevW = hw * screen.density
            var prevH = hh * screen.density
            d.list("buttonProperties").forEach { sub ->
                val (sw, sh) = size(sub, screen)
                val (pw, ph) = sw * screen.density to sh * screen.density
                when (orientation) {
                    "RIGHT" -> cx += prevW
                    "LEFT" -> cx -= pw
                    "UP" -> cy -= ph
                    "FREE" -> {}
                    else -> cy += prevH
                }
                prevW = pw
                prevH = ph
                val sid = "d$i.${buttons.size}"
                buttons += if (orientation == "FREE") button(sub, sid, layer, screen) else button(sub, sid, layer, screen, cx to cy)
            }
        }
        json.list("mJoystickDataList").forEachIndexed { i, j ->
            val (w, _) = size(j, screen)
            val (left, top) = position(j, screen)
            val span = w * screen.density
            sticks += ControlStick(
                id = "j$i",
                layer = main,
                x = fraction(left, screen.width - span),
                y = fraction(top, screen.height - span),
                size = Size(w),
                visibility = visibility(j),
                directions = ControlLayout.wasd(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D),
                lock = listOf(Action.Key(KeyEvent.KEYCODE_CTRL_LEFT)),
                canLock = j.optBoolean("forwardLock", false),
                lockThreshold = 0.25f,
                deadZone = 0.15f,
                style = style(j, w, w),
            )
        }
        val meta = json.optJSONObject("mControlInfoDataList")
        fun field(vararg keys: String) = keys.firstNotNullOfOrNull { k -> meta?.optString(k)?.takeIf { it.isNotBlank() && it != "null" } }.orEmpty()
        val name = field("name").ifEmpty { fallbackName }
        val info = LayoutInfo(author = field("author"), description = field("description", "desc"), version = field("version"))
        return ControlLayout(name, layers, buttons, sticks, info)
    }

    private fun fraction(pos: Float, room: Float) = if (room > 0f) (pos / room).coerceIn(0f, 1f) else 0f

    private fun size(b: JSONObject, screen: Screen): Pair<Float, Float> =
        b.optDouble("width", 50.0).toFloat() to b.optDouble("height", 50.0).toFloat()

    private fun position(b: JSONObject, screen: Screen): Pair<Float, Float> {
        val (w, h) = size(b, screen)
        val vars = mapOf(
            "screen_width" to screen.width,
            "screen_height" to screen.height,
            "width" to w * screen.density,
            "height" to h * screen.density,
            "margin" to (2f * screen.density).toInt().toFloat(),
            "preferred_scale" to 100f,
            "top" to 0f,
            "left" to 0f,
            "right" to screen.width - w * screen.density,
            "bottom" to screen.height - h * screen.density,
        )
        fun eval(key: String, legacy: String): Float {
            val text = b.optString(key).takeIf { it.isNotBlank() && it != "null" }
            if (text != null) runCatching { return Expression(text, vars, screen.density).value() }
            return b.optDouble(legacy, 0.0).toFloat()
        }
        return eval("dynamicX", "x") to eval("dynamicY", "y")
    }

    private fun visibility(b: JSONObject): Visibility {
        val game = b.optBoolean("displayInGame", true)
        val menu = b.optBoolean("displayInMenu", true)
        return when {
            game && !menu -> Visibility.IN_GAME
            menu && !game -> Visibility.IN_MENU
            else -> Visibility.ALWAYS
        }
    }

    private fun style(b: JSONObject, w: Float, h: Float): Style {
        val opacity = b.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f)
        val bg = b.optLong("bgColor", 0x4D000000).toInt()
        val stroke = b.optLong("strokeColor", 0xFFFFFFFF).toInt()
        val pressed = Color.argb(
            (Color.alpha(bg) + 90).coerceAtMost(255),
            (Color.red(bg) + 60).coerceAtMost(255),
            (Color.green(bg) + 60).coerceAtMost(255),
            (Color.blue(bg) + 60).coerceAtMost(255),
        )
        val radius = b.optDouble("cornerRadius", 0.0).toFloat().coerceIn(0f, 100f) / 100f * minOf(w, h) / 2f
        return Style(
            fill = bg,
            fillPressed = pressed,
            text = Color.WHITE,
            textPressed = Color.WHITE,
            stroke = stroke,
            strokeDp = b.optDouble("strokeWidth", 0.0).toFloat(),
            radiusDp = radius,
            textSp = 13f,
            opacity = opacity,
        )
    }

    private fun actions(codes: List<Int>): List<Action> = codes.filter { it != 0 }.mapNotNull { code ->
        when (code) {
            KEYBOARD -> Action.Keyboard
            TOGGLE_CTRL -> Action.Key(KeyEvent.KEYCODE_CTRL_LEFT)
            MOUSE_PRIMARY -> Action.Mouse(0)
            MOUSE_SECONDARY -> Action.Mouse(1)
            VIRTUAL_MOUSE -> Action.ToggleMouse
            MOUSE_MIDDLE -> Action.Mouse(2)
            SCROLL_UP -> Action.Scroll(1f, false)
            SCROLL_DOWN -> Action.Scroll(-1f, false)
            MENU -> Action.Menu
            else -> Keycodes.fromGlfwCode(code)?.let { Action.Key(it) }
        }
    }

    private fun label(codes: List<Int>): String = codes.filter { it != 0 }.mapNotNull { code ->
        when (code) {
            KEYBOARD -> "⌨"
            TOGGLE_CTRL -> "Ctrl"
            MOUSE_PRIMARY -> "LMB"
            MOUSE_SECONDARY -> "RMB"
            VIRTUAL_MOUSE -> "Mouse"
            MOUSE_MIDDLE -> "MMB"
            SCROLL_UP -> "▲"
            SCROLL_DOWN -> "▼"
            MENU -> "☰"
            else -> Keycodes.fromGlfwCode(code)?.let(Keycodes::label)
        }
    }.joinToString("+")

    private fun button(b: JSONObject, id: String, layer: String, screen: Screen, at: Pair<Float, Float>? = null): ControlButton {
        val (w, h) = size(b, screen)
        val (left, top) = at ?: position(b, screen)
        // Old PojavLauncher files (format 1 to 3) have one `keycode` instead of `keycodes`.
        val codes = b.optJSONArray("keycodes").ints().ifEmpty { listOfNotNull(b.optInt("keycode", 0).takeIf { it != 0 }) }
        val all = actions(codes)
        val holdable = all.filter { it is Action.Key || it is Action.Mouse }
        val instant = all - holdable.toSet()
        val toggle = b.optBoolean("isToggle", false) || codes.contains(TOGGLE_CTRL)
        val name = b.optString("name").trim().takeIf { it.isNotEmpty() && it != "null" }
        return ControlButton(
            id = id,
            text = name ?: label(codes),
            layer = layer,
            x = fraction(left, screen.width - w * screen.density),
            y = fraction(top, screen.height - h * screen.density),
            width = Size(w),
            height = Size(h),
            visibility = visibility(b),
            press = if (toggle) emptyList() else holdable,
            tap = instant,
            toggle = if (toggle) holdable else emptyList(),
            swipe = b.optBoolean("isSwipeable", false),
            penetrable = b.optBoolean("passThruEnabled", false),
            style = style(b, w, h),
        )
    }
}

internal class Expression(text: String, vars: Map<String, Float>, private val density: Float) {
    private val src = Regex("\\$\\{([a-z_]+)\\}").replace(text) { m ->
        (vars[m.groupValues[1]] ?: throw IllegalArgumentException(m.value)).toString()
    }
    private var i = 0

    fun value(): Float {
        val v = sum()
        skip()
        if (i != src.length) throw IllegalArgumentException("Unexpected '${src[i]}'")
        return v
    }

    private fun skip() {
        while (i < src.length && src[i].isWhitespace()) i++
    }

    private fun sum(): Float {
        var v = product()
        while (true) {
            skip()
            when (src.getOrNull(i)) {
                '+' -> { i++; v += product() }
                '-' -> { i++; v -= product() }
                else -> return v
            }
        }
    }

    private fun product(): Float {
        var v = unary()
        while (true) {
            skip()
            when (src.getOrNull(i)) {
                '*' -> { i++; v *= unary() }
                '/' -> { i++; v /= unary() }
                else -> return v
            }
        }
    }

    private fun unary(): Float {
        skip()
        return when (src.getOrNull(i)) {
            '-' -> { i++; -unary() }
            '+' -> { i++; unary() }
            else -> atom()
        }
    }

    private fun atom(): Float {
        skip()
        if (src.startsWith("px(", i) || src.startsWith("dp(", i)) {
            val dp = src[i] == 'd'
            i += 3
            val v = sum()
            expect(')')
            return if (dp) v / density else v * density
        }
        if (src.getOrNull(i) == '(') {
            i++
            val v = sum()
            expect(')')
            return v
        }
        val start = i
        while (i < src.length && (src[i].isDigit() || src[i] == '.' || src[i] == 'E' || src[i] == 'e' ||
                ((src[i] == '-' || src[i] == '+') && i > start && (src[i - 1] == 'E' || src[i - 1] == 'e')))) i++
        if (start == i) throw IllegalArgumentException("Number expected at $start")
        return src.substring(start, i).toFloat()
    }

    private fun expect(c: Char) {
        skip()
        if (src.getOrNull(i) != c) throw IllegalArgumentException("'$c' expected")
        i++
    }
}

/** DroidBridge Launcher's touch controls ("JavaLauncherTouchControls"): one list of
 * controls, each a button or a joystick, at x/y with a width and height in dp (or in the
 * pixels of a source screen), keys as GLFW codes with PojavLauncher's special codes. */
internal object DroidBridgeFormat {
    const val FORMAT = "JavaLauncherTouchControls"
    private const val VERSION = 4

    private fun screenDp(): Pair<Float, Float> {
        val m = android.content.res.Resources.getSystem().displayMetrics
        val d = m.density.takeIf { it > 0f } ?: 1f
        return maxOf(m.widthPixels, m.heightPixels) / d to minOf(m.widthPixels, m.heightPixels) / d
    }

    private fun actionsOf(c: JSONObject): List<Action> {
        val slots = c.optJSONArray("keySlots").ints().ifEmpty { c.optJSONArray("keyCodes").ints() }
        val codes = slots.ifEmpty { listOfNotNull(c.optInt("keyCode", 0).takeIf { it != 0 }) }.filter { it != 0 }
        val fromCodes = codes.mapNotNull { code ->
            when (code) {
                -1 -> Action.Keyboard
                -2 -> Action.HideControls
                -3 -> Action.Mouse(0)
                -4 -> Action.Mouse(1)
                -5 -> Action.ToggleMouse
                -6 -> Action.Mouse(2)
                -7 -> Action.Scroll(1f, false)
                -8 -> Action.Scroll(-1f, false)
                -9 -> Action.Menu
                else -> Keycodes.fromGlfwCode(code)?.let { Action.Key(it) }
            }
        }
        return when (c.optString("action")) {
            "mouse" -> listOf(Action.Mouse(c.optInt("mouseButton", 0).coerceIn(0, 2)))
            "scroll" -> listOf(Action.Scroll(if (c.optInt("scrollY", 1) >= 0) 1f else -1f, false))
            "menu" -> listOf(Action.Menu)
            "toggle_controls" -> listOf(Action.HideControls)
            "keyboard" -> listOf(Action.Keyboard)
            "virtual_mouse" -> listOf(Action.ToggleMouse)
            else -> fromCodes
        }
    }

    fun parse(json: JSONObject, fallbackName: String): ControlLayout {
        val (sw, sh) = screenDp()
        val px = json.optString("coordinateUnit") == "px"
        val srcW = json.optDouble("sourceWidth", 0.0).toFloat().takeIf { it > 0f }
        val srcH = json.optDouble("sourceHeight", 0.0).toFloat().takeIf { it > 0f }
        val controls = json.list("controls").ifEmpty { json.list("buttons") }
        // Pixel layouts are laid out on their source screen; without one, on the largest
        // extent their controls reach (the format's own fallback is an 854x480 canvas).
        val canvasW = srcW ?: if (px) maxOf(854f, controls.maxOfOrNull { (it.optDouble("x", 0.0) + it.optDouble("width", 64.0)).toFloat() } ?: 854f) else sw
        val canvasH = srcH ?: if (px) maxOf(480f, controls.maxOfOrNull { (it.optDouble("y", 0.0) + it.optDouble("height", 48.0)).toFloat() } ?: 480f) else sh
        val scale = if (px) minOf(sw / canvasW, sh / canvasH) else 1f
        val layer = "droidbridge"
        val buttons = mutableListOf<ControlButton>()
        val sticks = mutableListOf<ControlStick>()
        controls.forEachIndexed { i, c ->
            val w = (c.optDouble("width", 64.0).toFloat() * c.optDouble("sizePercent", 100.0).toFloat() / 100f * scale).coerceAtLeast(8f)
            val h = (c.optDouble("height", 48.0).toFloat() * c.optDouble("sizePercent", 100.0).toFloat() / 100f * scale).coerceAtLeast(8f)
            val left = c.optDouble("x", 0.0).toFloat() / canvasW * sw
            val top = c.optDouble("y", 0.0).toFloat() / canvasH * sh
            val fx = if (sw - w > 0f) (left / (sw - w)).coerceIn(0f, 1f) else 0f
            val fy = if (sh - h > 0f) (top / (sh - h)).coerceIn(0f, 1f) else 0f
            val game = c.optBoolean("visibleInGame", c.optBoolean("displayInGame", true))
            val menu = c.optBoolean("visibleInMenu", c.optBoolean("displayInMenu", true))
            val vis = when {
                game && !menu -> Visibility.IN_GAME
                menu && !game -> Visibility.IN_MENU
                else -> Visibility.ALWAYS
            }
            val opacity = c.optDouble("opacity", 0.72).toFloat().coerceIn(0f, 1f)
            val bg = c.optLong("backgroundColor", 0x66000000).toInt()
            val stroke = c.optLong("strokeColor", 0x99FFFFFF).toInt()
            val style = Style(
                fill = bg,
                fillPressed = Color.argb((Color.alpha(bg) + 90).coerceAtMost(255), (Color.red(bg) + 60).coerceAtMost(255), (Color.green(bg) + 60).coerceAtMost(255), (Color.blue(bg) + 60).coerceAtMost(255)),
                text = Color.WHITE,
                textPressed = Color.WHITE,
                stroke = stroke,
                strokeDp = c.optDouble("strokeWidth", 2.0).toFloat(),
                radiusDp = c.optDouble("cornerRadius", 16.0).toFloat(),
                textSp = 13f,
                opacity = opacity,
            )
            if (c.optString("action") == "joystick") {
                val size = maxOf(w, h)
                sticks += ControlStick(
                    id = c.optString("id").ifEmpty { "j$i" },
                    layer = layer,
                    x = if (sw - size > 0f) (left / (sw - size)).coerceIn(0f, 1f) else 0f,
                    y = if (sh - size > 0f) (top / (sh - size)).coerceIn(0f, 1f) else 0f,
                    size = Size(size),
                    visibility = vis,
                    directions = ControlLayout.wasd(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D),
                    lock = listOf(Action.Key(KeyEvent.KEYCODE_CTRL_LEFT)),
                    canLock = c.optBoolean("joystickForwardLock", false),
                    lockThreshold = 0.25f,
                    deadZone = 0.15f,
                    style = style,
                )
                return@forEachIndexed
            }
            val all = actionsOf(c)
            val holdable = all.filter { it is Action.Key || it is Action.Mouse }
            val toggle = c.optBoolean("toggle", c.optBoolean("isToggle", false))
            buttons += ControlButton(
                id = c.optString("id").ifEmpty { "b$i" },
                text = c.optString("label", c.optString("name")).takeIf { it != "null" }.orEmpty(),
                layer = layer,
                x = fx,
                y = fy,
                width = Size(w),
                height = Size(h),
                visibility = vis,
                press = if (toggle) emptyList() else holdable,
                tap = all - holdable.toSet(),
                toggle = if (toggle) holdable else emptyList(),
                style = style,
            )
        }
        val name = json.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: fallbackName
        return ControlLayout(name, listOf(ControlLayer(layer, true, Visibility.ALWAYS)), buttons, sticks)
    }

    private fun code(a: Action): Int? = when (a) {
        is Action.Key -> Keycodes.glfwCode(a.code)
        is Action.Mouse -> when (a.button) { 1 -> -4; 2 -> -6; else -> -3 }
        is Action.Scroll -> if (a.lines >= 0f) -7 else -8
        Action.Keyboard -> -1
        Action.ToggleMouse -> -5
        Action.Menu -> -9
        Action.HideControls -> -2
        else -> null
    }

    fun write(l: ControlLayout, screenW: Float, screenH: Float, density: Float): JSONObject {
        val sw = screenW / density
        val sh = screenH / density
        val hidden = l.layers.filter { !it.visible }.map { it.id }.toSet()
        val out = JSONArray()
        fun base(id: String, x: Float, y: Float, w: Float, h: Float, vis: Visibility, style: Style?) = JSONObject()
            .put("id", id)
            .put("x", (x.coerceIn(0f, 1f) * (sw - w)).toDouble())
            .put("y", (y.coerceIn(0f, 1f) * (sh - h)).toDouble())
            .put("width", w.toDouble())
            .put("height", h.toDouble())
            .put("sizePercent", 100.0)
            .put("opacity", (style ?: HudImages.DEFAULT_STYLE).opacity.coerceIn(0f, 1f).toDouble())
            .put("cornerRadius", ((style ?: HudImages.DEFAULT_STYLE).let { if (it.radiusInPx) it.radiusDp / density else it.radiusDp }).toDouble())
            .put("strokeWidth", (style ?: HudImages.DEFAULT_STYLE).strokeDp.toDouble())
            .put("strokeColor", (style ?: HudImages.DEFAULT_STYLE).stroke)
            .put("backgroundColor", (style ?: HudImages.DEFAULT_STYLE).fill)
            .put("visibleInGame", vis != Visibility.IN_MENU)
            .put("visibleInMenu", vis != Visibility.IN_GAME)
        l.buttons.filter { it.layer !in hidden && it.interactive }.forEach { b ->
            val w = b.width.px(screenW.toInt(), screenH.toInt(), density) / density
            val h = b.height.px(screenW.toInt(), screenH.toInt(), density) / density
            val actions = b.toggle + b.press + b.tap
            val codes = actions.mapNotNull(::code).distinct().take(4)
            val o = base(b.id, b.x, b.y, w, h, b.visibility, b.style)
                .put("label", b.text)
                .put("toggle", b.toggle.isNotEmpty())
                .put("visibleWhenControlsHidden", Action.HideControls in actions)
            val single = actions.singleOrNull()
            when {
                single is Action.Mouse -> o.put("action", "mouse").put("mouseButton", single.button)
                single is Action.Scroll -> o.put("action", "scroll").put("scrollY", if (single.lines >= 0f) 1 else -1)
                single == Action.Menu -> o.put("action", "menu")
                single == Action.HideControls -> o.put("action", "toggle_controls")
                single == Action.Keyboard -> o.put("action", "keyboard")
                single == Action.ToggleMouse -> o.put("action", "virtual_mouse")
                else -> o.put("action", "key")
            }
            o.put("keyCode", codes.firstOrNull { it > 0 } ?: 0)
            o.put("keyCodes", JSONArray(codes))
            o.put("keySlots", JSONArray(codes + List(4 - codes.size) { 0 }))
            out.put(o)
        }
        l.sticks.filter { it.layer !in hidden }.forEach { st ->
            val size = st.size.px(screenW.toInt(), screenH.toInt(), density) / density
            out.put(
                base(st.id, st.x, st.y, size, size, st.visibility, st.style)
                    .put("label", "")
                    .put("action", "joystick")
                    .put("joystickForwardLock", st.canLock)
                    .put("joystickAbsolute", false)
            )
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("name", l.name)
            .put("preferredScale", 100.0)
            .put("coordinateUnit", "dp")
            .put("sourceWidth", sw.toDouble())
            .put("sourceHeight", sh.toDouble())
            .put("controls", out)
    }
}

object DefaultLayout {
    const val ID = "builtin:pojarush"

    fun create(name: String): ControlLayout {
        val play = "play"
        val always = "always"
        fun key(code: Int) = listOf(Action.Key(code))
        fun btn(id: String, text: String, layer: String, x: Float, y: Float, size: Float, vis: Visibility, press: List<Action> = emptyList(), tap: List<Action> = emptyList(), toggle: List<Action> = emptyList(), swipe: Boolean = false) =
            ControlButton(id, text, layer, x, y, Size(size), Size(size), vis, press, tap, toggle, swipe, style = HudImages.DEFAULT_STYLE.copy(opacity = 0.5f))
        val buttons = listOf(
            btn("jump", "⤒", play, 0.965f, 0.90f, 64f, Visibility.IN_GAME, press = key(KeyEvent.KEYCODE_SPACE), swipe = true),
            btn("sneak", "⇩", play, 0.965f, 0.62f, 56f, Visibility.IN_GAME, toggle = key(KeyEvent.KEYCODE_SHIFT_LEFT)),
            btn("attack", "⚔", play, 0.855f, 0.90f, 56f, Visibility.IN_GAME, press = listOf(Action.Mouse(0)), swipe = true),
            btn("use", "✋", play, 0.855f, 0.62f, 56f, Visibility.IN_GAME, press = listOf(Action.Mouse(1)), swipe = true),
            btn("inventory", "E", play, 0.0f, 0.0f, 42f, Visibility.IN_GAME, tap = key(KeyEvent.KEYCODE_E)),
            btn("drop", "Q", play, 0.065f, 0.0f, 42f, Visibility.IN_GAME, tap = key(KeyEvent.KEYCODE_Q)),
            btn("chat", "T", play, 0.13f, 0.0f, 42f, Visibility.IN_GAME, tap = key(KeyEvent.KEYCODE_T)),
            btn("camera", "F5", play, 0.195f, 0.0f, 42f, Visibility.IN_GAME, tap = key(KeyEvent.KEYCODE_F5)),
            btn("prev", "‹", play, 0.26f, 0.0f, 42f, Visibility.IN_GAME, tap = listOf(Action.Scroll(1f, false))),
            btn("next", "›", play, 0.325f, 0.0f, 42f, Visibility.IN_GAME, tap = listOf(Action.Scroll(-1f, false))),
            btn("keyboard", "⌨", always, 0.935f, 0.0f, 42f, Visibility.ALWAYS, tap = listOf(Action.Keyboard)),
            btn("mouse", "🖱", always, 0.87f, 0.0f, 42f, Visibility.IN_MENU, tap = listOf(Action.ToggleMouse)),
            btn("pause", "⏸", always, 1.0f, 0.0f, 42f, Visibility.ALWAYS, tap = key(KeyEvent.KEYCODE_ESCAPE)),
        )
        val stick = ControlStick(
            id = "move",
            layer = play,
            x = 0.03f,
            y = 0.92f,
            size = Size(null, 0.38f, false),
            visibility = Visibility.IN_GAME,
            directions = ControlLayout.wasd(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D),
            lock = key(KeyEvent.KEYCODE_CTRL_LEFT),
            canLock = true,
            lockThreshold = 0.25f,
            deadZone = 0.15f,
        )
        return ControlLayout(
            name = name,
            layers = listOf(ControlLayer(play, true, Visibility.ALWAYS), ControlLayer(always, true, Visibility.ALWAYS)),
            buttons = buttons,
            sticks = listOf(stick),
        )
    }
}

object BedrockLayout {
    const val ID = "builtin:bedrock"
    const val NAME = "Bedrock Controls"

    fun create(): ControlLayout {
        val play = "play"
        val always = "always"
        val gray = Style(
            fill = Color.argb(150, 64, 64, 64),
            fillPressed = Color.argb(200, 120, 120, 120),
            text = Color.WHITE,
            textPressed = Color.WHITE,
            stroke = Color.argb(255, 30, 30, 30),
            strokeDp = 2f,
            radiusDp = 2f,
            textSp = 15f,
            opacity = 0.5f,
        )
        fun look(image: String, pressed: String = "${image}_pressed") = gray.copy(image = image, imagePressed = pressed)
        fun key(code: Int) = listOf(Action.Key(code))
        fun btn(
            id: String, text: String, layer: String, x: Float, y: Float, w: Float, h: Float, vis: Visibility, style: Style,
            press: List<Action> = emptyList(), tap: List<Action> = emptyList(), toggle: List<Action> = emptyList(), swipe: Boolean = false,
        ) = ControlButton(id, text, layer, x, y, Size(w), Size(h), vis, press, tap, toggle, swipe, style = style)
        val buttons = listOf(
            btn("perspective", "F5", play, 0.409f, 0.0f, 40f, 40f, Visibility.IN_GAME, look("perspective", ""), tap = key(KeyEvent.KEYCODE_F5)),
            btn("chat", "T", play, 0.533f, 0.0f, 40f, 40f, Visibility.IN_GAME, gray, tap = key(KeyEvent.KEYCODE_T)),
            btn("pause", "II", always, 0.594f, 0.0f, 40f, 40f, Visibility.ALWAYS, gray, tap = key(KeyEvent.KEYCODE_ESCAPE)),
            btn("attack", "⚔", play, 0.952f, 0.618f, 72f, 72f, Visibility.IN_GAME, look("attack"), press = listOf(Action.Mouse(0)), swipe = true),
            btn("interact", "✋", play, 0.819f, 0.669f, 72f, 72f, Visibility.IN_GAME, look("interact"), press = listOf(Action.Mouse(1)), swipe = true),
            btn("jump", "⤒", play, 0.891f, 0.942f, 80f, 80f, Visibility.IN_GAME, look("jump"), press = key(KeyEvent.KEYCODE_SPACE), swipe = true),
            btn("sneak", "⇩", play, 0.224f, 0.988f, 56f, 56f, Visibility.IN_GAME, look("sneak"), toggle = key(KeyEvent.KEYCODE_SHIFT_LEFT)),
            btn("sprint", "»", play, 0.068f, 0.64f, 52f, 52f, Visibility.IN_GAME, look("sprint"), toggle = key(KeyEvent.KEYCODE_CTRL_LEFT)),
            btn("inventory", "•••", play, 0.757f, 1.0f, 40f, 40f, Visibility.IN_GAME, gray, tap = key(KeyEvent.KEYCODE_E)),
            btn("keyboard", "⌨", always, 1.0f, 0.0f, 40f, 40f, Visibility.ALWAYS, gray, tap = listOf(Action.Keyboard)),
            btn("mouse", "🖱", always, 0.94f, 0.0f, 40f, 40f, Visibility.IN_MENU, gray, tap = listOf(Action.ToggleMouse)),
        )
        val stick = ControlStick(
            id = "move",
            layer = play,
            x = 0.03f,
            y = 0.92f,
            size = Size(null, 0.36f, false),
            visibility = Visibility.IN_GAME,
            directions = ControlLayout.wasd(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D),
            lock = key(KeyEvent.KEYCODE_CTRL_LEFT),
            canLock = false,
            lockThreshold = 0.25f,
            deadZone = 0.15f,
            style = gray.copy(image = "joystick_frame", imagePressed = "joystick_knob"),
        )
        return ControlLayout(
            name = NAME,
            layers = listOf(ControlLayer(play, true, Visibility.ALWAYS), ControlLayer(always, true, Visibility.ALWAYS)),
            buttons = buttons,
            sticks = listOf(stick),
        )
    }
}

private object PojarushFormat {
    fun write(l: ControlLayout): JSONObject = JSONObject()
        .put("pojarush", 1)
        .put("name", l.name)
        .put(
            "info",
            JSONObject().put("author", l.info.author).put("description", l.info.description)
                .put("version", l.info.version).put("versionCode", l.info.versionCode),
        )
        .put("layers", JSONArray().apply { l.layers.forEach { put(JSONObject().put("id", it.id).put("visible", it.visible).put("visibility", it.visibility.name)) } })
        .put("buttons", JSONArray().apply { l.buttons.forEach { put(button(it)) } })
        .put("sticks", JSONArray().apply { l.sticks.forEach { put(stick(it)) } })

    private fun size(s: Size): JSONObject =
        if (s.dp != null) JSONObject().put("dp", s.dp.toDouble()) else JSONObject().put("fraction", s.fraction.toDouble()).put("ofWidth", s.ofWidth)

    private fun size(o: JSONObject?): Size = when {
        o == null -> Size(50f)
        o.has("dp") -> Size(o.optDouble("dp", 50.0).toFloat())
        else -> Size(null, o.optDouble("fraction", 0.1).toFloat(), o.optBoolean("ofWidth", false))
    }

    private fun style(s: Style?): JSONObject? = s?.let {
        JSONObject().put("fill", it.fill).put("fillPressed", it.fillPressed).put("text", it.text).put("textPressed", it.textPressed)
            .put("stroke", it.stroke).put("strokeDp", it.strokeDp.toDouble()).put("radiusDp", it.radiusDp.toDouble())
            .put("textSp", it.textSp.toDouble()).put("radiusInPx", it.radiusInPx)
            .apply {
                if (it.image.isNotEmpty()) put("image", it.image)
                if (it.imagePressed.isNotEmpty()) put("imagePressed", it.imagePressed)
                if (it.opacity < 0.999f) put("opacity", it.opacity.toDouble())
                if (android.graphics.Color.alpha(it.tint) > 0) put("tint", it.tint)
            }
    }

    private fun style(o: JSONObject?): Style? = o?.let {
        Style(
            it.optInt("fill"), it.optInt("fillPressed"), it.optInt("text", Color.WHITE), it.optInt("textPressed", Color.WHITE),
            it.optInt("stroke"), it.optDouble("strokeDp", 1.0).toFloat(), it.optDouble("radiusDp", 10.0).toFloat(),
            it.optDouble("textSp", 15.0).toFloat(), it.optBoolean("radiusInPx", false),
            it.optString("image", ""), it.optString("imagePressed", ""),
            it.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f),
            it.optInt("tint", 0),
        ).let { st -> if (it.has("opacity")) st else st.withExtractedOpacity() }
    }

    fun action(a: Action): JSONObject = when (a) {
        is Action.Key -> JSONObject().put("t", "key").put("code", a.code)
        is Action.Mouse -> JSONObject().put("t", "mouse").put("button", a.button)
        is Action.Scroll -> JSONObject().put("t", "scroll").put("lines", a.lines.toDouble()).put("repeat", a.repeat)
        Action.Keyboard -> JSONObject().put("t", "keyboard")
        Action.Menu -> JSONObject().put("t", "menu")
        Action.ToggleMouse -> JSONObject().put("t", "toggle_mouse")
        Action.HideControls -> JSONObject().put("t", "hide_controls")
        is Action.Text -> JSONObject().put("t", "text").put("text", a.text)
        is Action.Layer -> JSONObject().put("t", "layer").put("ids", JSONArray(a.ids)).put("mode", a.mode)
    }

    fun action(o: JSONObject): Action? = when (o.optString("t")) {
        "key" -> Action.Key(o.optInt("code"))
        "mouse" -> Action.Mouse(o.optInt("button").coerceIn(0, 2))
        "scroll" -> Action.Scroll(o.optDouble("lines", 1.0).toFloat(), o.optBoolean("repeat", false))
        "keyboard" -> Action.Keyboard
        "menu" -> Action.Menu
        "toggle_mouse" -> Action.ToggleMouse
        "hide_controls" -> Action.HideControls
        "text" -> Action.Text(o.optString("text"))
        "layer" -> Action.Layer(o.optJSONArray("ids").strings(), o.optInt("mode"))
        else -> null
    }

    private fun actions(list: List<Action>) = JSONArray().apply { list.forEach { put(action(it)) } }

    private fun actions(a: JSONArray?): List<Action> =
        a?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::action) } } ?: emptyList()

    private fun button(b: ControlButton): JSONObject = JSONObject()
        .put("id", b.id).put("text", b.text).put("layer", b.layer).put("x", b.x.toDouble()).put("y", b.y.toDouble())
        .put("width", size(b.width)).put("height", size(b.height)).put("visibility", b.visibility.name)
        .put("press", actions(b.press)).put("tap", actions(b.tap)).put("toggle", actions(b.toggle))
        .put("swipe", b.swipe).put("penetrable", b.penetrable).put("interactive", b.interactive)
        .put("spam", b.spam).put("spamCps", b.spamCps.toDouble())
        .put("stunSlam", b.stunSlam).put("slamBreaker", b.slamBreaker).put("slamMace", b.slamMace)
        .put("comboGap", b.comboGap).put("pearlCatch", b.pearlCatch).put("pearlSlot", b.pearlSlot).put("windSlot", b.windSlot)
        .apply { style(b.style)?.let { put("style", it) } }

    private fun stick(s: ControlStick): JSONObject = JSONObject()
        .put("id", s.id).put("layer", s.layer).put("x", s.x.toDouble()).put("y", s.y.toDouble()).put("size", size(s.size))
        .put("visibility", s.visibility.name)
        .put("directions", JSONObject().apply { s.directions.forEach { (k, v) -> put(k.toString(), actions(v)) } })
        .put("lock", actions(s.lock)).put("canLock", s.canLock).put("lockThreshold", s.lockThreshold.toDouble())
        .put("deadZone", s.deadZone.toDouble()).put("doubleTap", actions(s.doubleTap))
        .put("autoRun", s.autoRun).put("floatArea", s.floatArea.toDouble())
        .apply { style(s.style)?.let { put("style", it) } }

    private fun visibility(v: String) = runCatching { Visibility.valueOf(v) }.getOrDefault(Visibility.ALWAYS)

    fun parse(json: JSONObject, fallbackName: String): ControlLayout = ControlLayout(
        name = json.optString("name").ifBlank { fallbackName },
        info = json.optJSONObject("info")?.let {
            LayoutInfo(it.optString("author"), it.optString("description"), it.optString("version"), it.optInt("versionCode", 1))
        } ?: LayoutInfo(),
        layers = json.list("layers").map { ControlLayer(it.optString("id"), it.optBoolean("visible", true), visibility(it.optString("visibility"))) },
        buttons = json.list("buttons").map { b ->
            ControlButton(
                id = b.optString("id"), text = b.optString("text"), layer = b.optString("layer"),
                x = b.optDouble("x", 0.5).toFloat(), y = b.optDouble("y", 0.5).toFloat(),
                width = size(b.optJSONObject("width")), height = size(b.optJSONObject("height")),
                visibility = visibility(b.optString("visibility")),
                press = actions(b.optJSONArray("press")), tap = actions(b.optJSONArray("tap")), toggle = actions(b.optJSONArray("toggle")),
                swipe = b.optBoolean("swipe"), penetrable = b.optBoolean("penetrable"), interactive = b.optBoolean("interactive", true),
                style = style(b.optJSONObject("style")),
                spam = b.optBoolean("spam", false), spamCps = b.optDouble("spamCps", 12.0).toFloat(),
                stunSlam = b.optBoolean("stunSlam", false),
                slamBreaker = b.optInt("slamBreaker", 1).coerceIn(1, 9), slamMace = b.optInt("slamMace", 2).coerceIn(1, 9),
                comboGap = b.optInt("comboGap", if (b.optBoolean("pearlCatch")) 4 else 1).coerceIn(1, 20), pearlCatch = b.optBoolean("pearlCatch", false),
                pearlSlot = b.optInt("pearlSlot", 1).coerceIn(1, 9), windSlot = b.optInt("windSlot", 2).coerceIn(1, 9),
            )
        },
        sticks = json.list("sticks").map { s ->
            val dirs = s.optJSONObject("directions")
            ControlStick(
                id = s.optString("id"), layer = s.optString("layer"),
                x = s.optDouble("x", 0.1).toFloat(), y = s.optDouble("y", 0.9).toFloat(), size = size(s.optJSONObject("size")),
                visibility = visibility(s.optString("visibility")),
                directions = (0..7).associateWith { actions(dirs?.optJSONArray(it.toString())) },
                lock = actions(s.optJSONArray("lock")), canLock = s.optBoolean("canLock"),
                lockThreshold = s.optDouble("lockThreshold", 0.25).toFloat(), deadZone = s.optDouble("deadZone", 0.15).toFloat(),
                doubleTap = actions(s.optJSONArray("doubleTap")), style = style(s.optJSONObject("style")),
                autoRun = s.optBoolean("autoRun", false),
                floatArea = s.optDouble("floatArea", 0.0).toFloat().coerceIn(0f, ControlStick.MAX_FLOAT_AREA),
            )
        },
    )
}
