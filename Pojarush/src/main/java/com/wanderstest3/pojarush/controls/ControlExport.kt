package com.wanderstest3.pojarush.controls

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.roundToInt

/** A launcher that reads a layout Pojarush exports. Its logo is not in here: it comes from the launcher installed on
 * the phone ([app]), or from its own repository on GitHub ([picture]). */
enum class LayoutLauncher(val title: String, val app: String? = null, private val file: String? = null) {
    POJARUSH("Pojarush"),
    CRYOGENIC("Cryogenic Launcher", "com.russoviller.cryogenic"),
    ZALITH2(
        "ZalithLauncher2", "com.movtery.zalithlauncher.v2",
        "ZalithLauncher/ZalithLauncher2/main/ZalithLauncher/src/main/res/mipmap-xxxhdpi/ic_launcher.webp",
    ),
    POJAV("PojavLauncher", "net.kdt.pojavlaunch", POJAV_LOGO),
    GLOW_WORM("Pojav Glow·Worm", null, POJAV_LOGO),
    ZALITH("ZalithLauncher", "com.movtery.zalithlauncher", "ZalithLauncher/ZalithLauncher/main/ZalithLauncher/src/main/res/mipmap-xxxhdpi/ic_launcher.png"),
    AMETHYST("Amethyst", "org.angelauramc.amethyst", "AngelAuraMC/Amethyst-Android/v3_openjdk/app_pojavlauncher/src/main/res/mipmap-xxxhdpi/ic_launcher.webp"),
    MOJO("MojoLauncher", "git.artdeell.mjlaunch", "MojoLauncher/MojoLauncher/v3_openjdk/app_mojo/src/main/res/mipmap-xxxhdpi/ic_launcher.webp"),
    FCL("Fold Craft Launcher", "com.tungsten.fcl", "FCL-Team/FoldCraftLauncher/main/FCL/src/main/res/drawable/img_app.png"),
    DROIDBRIDGE("DroidBridge", "ca.dnamobile.javalauncher", "nanowx26/DroidBridgeLauncher/master/docs/app_icon.png");

    val picture: String? get() = file?.let { "https://raw.githubusercontent.com/$it" }
}

private const val POJAV_LOGO = "PojavLauncherTeam/PojavLauncher/v3_openjdk/app_pojavlauncher/src/main/res/mipmap-xxxhdpi/ic_launcher.png"

/** A control layout format Pojarush can write, and the launchers that import it. */
enum class ExportTarget(vararg launchers: LayoutLauncher) {
    POJARUSH(LayoutLauncher.POJARUSH, LayoutLauncher.CRYOGENIC),
    ZALITH(LayoutLauncher.ZALITH2),
    POJAV(LayoutLauncher.POJAV, LayoutLauncher.GLOW_WORM, LayoutLauncher.ZALITH, LayoutLauncher.AMETHYST, LayoutLauncher.MOJO),
    FCL(LayoutLauncher.FCL),
    DROIDBRIDGE(LayoutLauncher.DROIDBRIDGE);

    val launchers: List<LayoutLauncher> = launchers.toList()
    val title: String get() = launchers.first().title

    /** Whether its launchers draw a button's own pictures, so the HUD icons can go along. */
    val takesImages: Boolean get() = this == POJARUSH
}

/** The screen sizes given in fractions are measured on: landscape pixels and density. */
data class ExportScreen(val width: Float, val height: Float, val density: Float) {
    companion object {
        fun current(): ExportScreen {
            val m = android.content.res.Resources.getSystem().displayMetrics
            return ExportScreen(
                maxOf(m.widthPixels, m.heightPixels).toFloat().coerceAtLeast(1f),
                minOf(m.widthPixels, m.heightPixels).toFloat().coerceAtLeast(1f),
                m.density.takeIf { it > 0f } ?: 1f,
            )
        }
    }
}

/** Writes a Pojarush layout in another launcher's format. What the other format cannot hold is left out. */
object ControlExport {
    fun write(layout: ControlLayout, target: ExportTarget, screen: ExportScreen = ExportScreen.current()): String = when (target) {
        ExportTarget.POJARUSH -> ControlLayout.write(layout)
        ExportTarget.ZALITH -> Zalith.write(layout, screen).toString(2)
        ExportTarget.DROIDBRIDGE -> DroidBridgeFormat.write(layout, screen.width, screen.height, screen.density).toString(2)
        ExportTarget.FCL -> Fcl.write(layout, screen).toString(2)
        ExportTarget.POJAV -> Pojav.write(layout, screen).toString(2)
    }

    private fun px(s: Size, screen: ExportScreen) = s.px(screen.width.toInt(), screen.height.toInt(), screen.density)

    private fun dp(s: Size, screen: ExportScreen) = px(s, screen) / screen.density

    private fun styleOf(style: Style?) = style ?: HudImages.DEFAULT_STYLE

    private fun radiusDp(st: Style, screen: ExportScreen) = if (st.radiusInPx) st.radiusDp / screen.density else st.radiusDp

    private fun withOpacity(color: Int, opacity: Float): Int {
        val a = ((color ushr 24) * opacity.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    private fun uid(length: Int = 12) = UUID.randomUUID().toString().replace("-", "").take(length)

    private fun position(v: Float, scale: Int) = (v.coerceIn(0f, 1f) * scale).roundToInt().coerceIn(0, scale)

    private object Zalith {
        private const val EDITOR_VERSION = 12

        private fun text(value: String) = JSONObject().put("default", value).put("matchQueue", JSONArray())

        private fun visibility(v: Visibility) = when (v) {
            Visibility.IN_GAME -> "in_game"
            Visibility.IN_MENU -> "in_menu"
            Visibility.ALWAYS -> "always"
        }

        private fun color(c: Int): Long = c.toLong() and 0xFFFFFFFFL

        private fun shape(px: Float) = JSONObject().put("topStart", px.toDouble()).put("topEnd", px.toDouble())
            .put("bottomEnd", px.toDouble()).put("bottomStart", px.toDouble())

        private fun style(st: Style, uuid: String, name: String, screen: ExportScreen): JSONObject {
            val radius = (radiusDp(st, screen) * screen.density).coerceIn(0f, 100f)
            fun config() = JSONObject()
                .put("alpha", st.opacity.coerceIn(0f, 1f).toDouble())
                .put("pressedAlpha", st.opacity.coerceIn(0f, 1f).toDouble())
                .put("backgroundColor", color(st.fill))
                .put("pressedBackgroundColor", color(st.fillPressed))
                .put("contentColor", color(st.text))
                .put("pressedContentColor", color(st.textPressed))
                .put("fontSize", st.textSp.roundToInt().coerceIn(2, 30))
                .put("pressedFontSize", st.textSp.roundToInt().coerceIn(2, 30))
                .put("borderWidth", st.strokeDp.roundToInt().coerceIn(0, 50))
                .put("pressedBorderWidth", st.strokeDp.roundToInt().coerceIn(0, 50))
                .put("borderColor", color(st.stroke))
                .put("pressedBorderColor", color(st.stroke))
                .put("borderRadius", shape(radius))
                .put("pressedBorderRadius", shape(radius))
            return JSONObject().put("name", name).put("uuid", uuid).put("animateSwap", false).put("commonStyle", true)
                .put("lightStyle", config()).put("darkStyle", config())
        }

        private fun event(type: String, key: String) = JSONObject().put("type", type).put("key", key)

        private fun events(actions: List<Action>): List<JSONObject> = actions.flatMap { a ->
            when (a) {
                is Action.Key -> listOfNotNull(Keycodes.glfwName(a.code)?.let { event("key", it) })
                is Action.Mouse -> listOf(event("key", "GLFW_MOUSE_BUTTON_" + when (a.button) { 1 -> "RIGHT"; 2 -> "MIDDLE"; else -> "LEFT" }))
                is Action.Scroll -> listOf(
                    event("launcher_event", "launcher.event.scroll_" + (if (a.lines >= 0f) "up" else "down") + if (a.repeat) "" else ".single"),
                )
                Action.Keyboard -> listOf(event("launcher_event", "launcher.event.switch_ime"))
                Action.Menu -> listOf(event("launcher_event", "launcher.event.switch_menu"))
                is Action.Text -> listOf(event("send_text", a.text))
                is Action.Layer -> a.ids.map {
                    event(
                        when (a.mode) {
                            Action.LAYER_SHOW -> "show_layer"
                            Action.LAYER_HIDE -> "hide_layer"
                            else -> "switch_layer"
                        },
                        it,
                    )
                }
                Action.ToggleMouse, Action.HideControls -> emptyList()
            }
        }.distinctBy { it.toString() }

        private fun size(w: Size, h: Size, screen: ExportScreen): JSONObject {
            val wPx = px(w, screen)
            val hPx = px(h, screen)
            val percentage = w.dp == null && h.dp == null
            fun percent(s: Size, sizePx: Float) =
                (if (percentage) s.fraction * 10000f else sizePx / screen.height * 10000f).roundToInt().coerceIn(100, 10000)
            fun reference(s: Size) = if (percentage && s.ofWidth) "screen_width" else "screen_height"
            return JSONObject()
                .put("type", if (percentage) "percentage" else "dp")
                .put("widthDp", (wPx / screen.density).coerceAtLeast(5f).toDouble())
                .put("heightDp", (hPx / screen.density).coerceAtLeast(5f).toDouble())
                .put("widthPercentage", percent(w, wPx))
                .put("heightPercentage", percent(h, hPx))
                .put("widthReference", reference(w))
                .put("heightReference", reference(h))
        }

        private fun position(x: Float, y: Float) =
            JSONObject().put("x", ControlExport.position(x, 10000)).put("y", ControlExport.position(y, 10000))

        fun write(l: ControlLayout, screen: ExportScreen): JSONObject {
            val styleIds = LinkedHashMap<Style, String>()
            val styles = JSONArray()
            fun styleId(s: Style?): String {
                val st = styleOf(s)
                return styleIds.getOrPut(st) {
                    uid().also { styles.put(style(st, it, "Pojarush ${styleIds.size + 1}", screen)) }
                }
            }
            val layerIds = (l.layers.map { it.id } + l.buttons.map { it.layer } + l.sticks.map { it.layer }).distinct()
            val layers = layerIds.mapIndexed { i, id ->
                val layer = l.layers.firstOrNull { it.id == id }
                val normal = JSONArray()
                val texts = JSONArray()
                val sticks = JSONArray()
                l.buttons.filter { it.layer == id }.forEach { b ->
                    val o = JSONObject()
                        .put("text", text(b.text))
                        .put("uuid", b.id.ifEmpty { uid() })
                        .put("position", position(b.x, b.y))
                        .put("buttonSize", size(b.width, b.height, screen))
                        .put("buttonStyle", styleId(b.style))
                        .put("textAlignment", "Center")
                        .put("textBold", false)
                        .put("textItalic", false)
                        .put("textUnderline", false)
                        .put("visibilityType", visibility(b.visibility))
                    if (b.interactive) {
                        o.put("clickEvents", JSONArray(events(b.toggle + b.press + b.tap)))
                            .put("isSwipple", b.swipe)
                            .put("isPenetrable", b.penetrable)
                            .put("isToggleable", b.toggle.isNotEmpty())
                        normal.put(o)
                    } else {
                        texts.put(o)
                    }
                }
                l.sticks.filter { it.layer == id }.forEach { s ->
                    val sizePx = px(s.size, screen)
                    val directions = JSONObject()
                    listOf(
                        ControlLayout.EAST to "east", ControlLayout.NORTH_EAST to "north_east", ControlLayout.NORTH to "north",
                        ControlLayout.NORTH_WEST to "north_west", ControlLayout.WEST to "west", ControlLayout.SOUTH_WEST to "south_west",
                        ControlLayout.SOUTH to "south", ControlLayout.SOUTH_EAST to "south_east",
                    ).forEach { (dir, name) -> directions.put(name, JSONArray(events(s.directions[dir].orEmpty()))) }
                    sticks.put(
                        JSONObject()
                            .put("uuid", s.id.ifEmpty { uid() })
                            .put("position", position(s.x, s.y))
                            .put("sizeType", if (s.size.dp != null) "dp" else "percentage")
                            .put("sizeDp", (sizePx / screen.density).coerceAtLeast(20f).toDouble())
                            .put("sizePercentage", (sizePx / screen.height * 10000f).roundToInt().coerceIn(2000, 10000))
                            .put("visibilityType", visibility(s.visibility))
                            .put("deadZoneRatio", s.deadZone.coerceIn(0f, 0.9f).toDouble())
                            .put("lockThreshold", s.lockThreshold.coerceIn(0f, 1f).toDouble())
                            .put("canLock", s.canLock)
                            .put("triggerMode", "drag")
                            .put("directionEvents", directions)
                            .put("lockEvents", JSONArray(events(s.lock))),
                    )
                }
                JSONObject()
                    .put("name", if (layerIds.size == 1) "Layer" else "Layer ${i + 1}")
                    .put("uuid", id)
                    .put("hide", layer?.visible == false)
                    .put("hideWhenMouse", true)
                    .put("hideWhenGamepad", true)
                    .put("visibilityType", visibility(layer?.visibility ?: Visibility.ALWAYS))
                    .put("normalButtons", normal)
                    .put("textBoxes", texts)
                    .put("joystickButtons", sticks)
            }
            val info = JSONObject()
                .put("name", text(l.name))
                .put("author", text(l.info.author))
                .put("description", text(l.info.description))
                .put("versionCode", l.info.versionCode)
                .put("versionName", l.info.version)
            return JSONObject()
                .put("info", info)
                .put("layers", JSONArray(layers))
                .put("styles", styles)
                .put("joystickStyles", JSONArray())
                .put("editorVersion", EDITOR_VERSION)
        }
    }

    private object Fcl {
        private const val CONTROLLER_VERSION = 21

        private fun visibility(v: Visibility) = when (v) {
            Visibility.IN_GAME -> "IN_GAME"
            Visibility.IN_MENU -> "MENU"
            Visibility.ALWAYS -> "ALWAYS"
        }

        private fun code(a: Action): Int? = when (a) {
            is Action.Key -> Keycodes.evdevCode(a.code)
            is Action.Mouse -> when (a.button) { 1 -> 1002; 2 -> 1001; else -> 1000 }
            is Action.Scroll -> if (a.lines >= 0f) 1003 else 1004
            else -> null
        }

        private fun codes(actions: List<Action>) = actions.mapNotNull(::code).distinct()

        private fun event(actions: List<Action>, keys: List<Int>, keep: Boolean) = JSONObject()
            .put("autoKeep", keep && keys.isNotEmpty())
            .put("autoClick", false)
            .put("openMenu", Action.Menu in actions)
            .put("switchTouchMode", false)
            .put("switchMouseMode", Action.ToggleMouse in actions)
            .put("input", Action.Keyboard in actions)
            .put("quickInput", false)
            .put("outputText", actions.filterIsInstance<Action.Text>().firstOrNull()?.text.orEmpty())
            .put("outputKeycodes", JSONArray(keys))
            .put("bindViewGroup", JSONArray(actions.filterIsInstance<Action.Layer>().flatMap { it.ids }.distinct()))

        private fun styleJson(st: Style, screen: ExportScreen, name: String?): JSONObject {
            val o = st.opacity
            val stroke = (st.strokeDp * 10f).roundToInt().coerceAtLeast(0)
            val radius = (radiusDp(st, screen) * 10f).roundToInt().coerceAtLeast(0)
            val size = st.textSp.roundToInt().coerceAtLeast(1)
            return JSONObject().apply { name?.let { put("name", it) } }
                .put("textColor", withOpacity(st.text, o))
                .put("textSize", size)
                .put("strokeColor", withOpacity(st.stroke, o))
                .put("strokeWidth", stroke)
                .put("cornerRadius", radius)
                .put("fillColor", withOpacity(st.fill, o))
                .put("textColorPressed", withOpacity(st.textPressed, o))
                .put("textSizePressed", size)
                .put("strokeColorPressed", withOpacity(st.stroke, o))
                .put("strokeWidthPressed", stroke)
                .put("cornerRadiusPressed", radius)
                .put("fillColorPressed", withOpacity(st.fillPressed, o))
        }

        private fun baseInfo(x: Float, y: Float, w: Size, h: Size, vis: Visibility, screen: ExportScreen): JSONObject {
            val wPx = px(w, screen)
            val hPx = px(h, screen)
            val absolute = w.dp != null && h.dp != null
            fun percentage(s: Size, sizePx: Float) = if (s.dp == null) {
                JSONObject().put("reference", if (s.ofWidth) "SCREEN_WIDTH" else "SCREEN_HEIGHT").put("size", (s.fraction * 1000f).roundToInt())
            } else {
                JSONObject().put("reference", "SCREEN_HEIGHT").put("size", (sizePx / screen.height * 1000f).roundToInt())
            }
            return JSONObject()
                .put("visibilityType", visibility(vis))
                .put("xPosition", position(x, 1000))
                .put("yPosition", position(y, 1000))
                .put("sizeType", if (absolute) "ABSOLUTE" else "PERCENTAGE")
                .put("absoluteWidth", (wPx / screen.density).roundToInt().coerceAtLeast(1))
                .put("absoluteHeight", (hPx / screen.density).roundToInt().coerceAtLeast(1))
                .put("percentageWidth", percentage(w, wPx))
                .put("percentageHeight", percentage(h, hPx))
        }

        fun write(l: ControlLayout, screen: ExportScreen): JSONObject {
            // FCL keeps styles by name for every layout it has: a tag keeps these apart.
            val tag = uid(4)
            val buttonStyles = LinkedHashMap<Style, String>()
            val buttonStyleJson = JSONArray()
            fun buttonStyle(s: Style?): String {
                val st = styleOf(s)
                return buttonStyles.getOrPut(st) {
                    "Pojarush $tag ${buttonStyles.size + 1}".also { buttonStyleJson.put(styleJson(st, screen, it)) }
                }
            }
            val stickStyles = LinkedHashMap<Style, String>()
            val stickStyleJson = JSONArray()
            fun stickStyle(s: Style?): String {
                val st = styleOf(s)
                return stickStyles.getOrPut(st) {
                    "Pojarush $tag stick ${stickStyles.size + 1}".also { name ->
                        val o = st.opacity
                        stickStyleJson.put(
                            JSONObject().put("name", name).put("styleType", "ROCKER")
                                .put("buttonStyle", styleJson(st, screen, null).put("interval", 50))
                                .put(
                                    "rockerStyle",
                                    JSONObject().put("rockerSize", 400).put("bgCornerRadius", 500).put("bgStrokeWidth", 20)
                                        .put("bgStrokeColor", withOpacity(st.stroke, o)).put("bgFillColor", withOpacity(st.fill, o))
                                        .put("rockerCornerRadius", 500).put("rockerStrokeWidth", 10)
                                        .put("rockerStrokeColor", withOpacity(st.stroke, o)).put("rockerFillColor", withOpacity(st.fillPressed, o)),
                                ),
                        )
                    }
                }
            }
            val layerIds = (l.layers.map { it.id } + l.buttons.map { it.layer } + l.sticks.map { it.layer }).distinct()
            val groups = layerIds.mapIndexed { i, id ->
                val buttons = l.buttons.filter { it.layer == id }.map { b ->
                    val press = codes(b.press)
                    val tap = codes(b.tap)
                    val toggle = codes(b.toggle)
                    val toggleOnPress = press.isEmpty() && toggle.isNotEmpty()
                    val toggleOnTap = !toggleOnPress && toggle.isNotEmpty() && tap.isEmpty()
                    val empty = event(emptyList(), emptyList(), false)
                    JSONObject()
                        .put("id", b.id.ifEmpty { uid(8) })
                        .put("text", b.text)
                        .put("style", buttonStyle(b.style))
                        .put("baseInfo", baseInfo(b.x, b.y, b.width, b.height, b.visibility, screen))
                        .put(
                            "event",
                            JSONObject()
                                .put("pointerFollow", b.penetrable)
                                .put("Movable", false)
                                .put("swipable", b.swipe)
                                .put("pressEvent", if (toggleOnPress) event(b.press, toggle, true) else event(b.press, press, false))
                                .put("longPressEvent", empty)
                                .put("clickEvent", if (toggleOnTap) event(b.tap, toggle, true) else event(b.tap, tap, false))
                                .put("doubleClickEvent", JSONObject(empty.toString())),
                        )
                }
                val directions = l.sticks.filter { it.layer == id }.map { s ->
                    fun keys(dir: Int) = JSONArray(codes(s.directions[dir].orEmpty()))
                    val sneak = codes(s.doubleTap).firstOrNull()
                    JSONObject()
                        .put("id", s.id.ifEmpty { uid(8) })
                        .put("style", stickStyle(s.style))
                        .put("baseInfo", baseInfo(s.x, s.y, s.size, s.size, s.visibility, screen))
                        .put(
                            "event",
                            JSONObject()
                                .put("upKeycode", keys(ControlLayout.NORTH))
                                .put("downKeycode", keys(ControlLayout.SOUTH))
                                .put("leftKeycode", keys(ControlLayout.WEST))
                                .put("rightKeycode", keys(ControlLayout.EAST))
                                .put("followOption", "FIXED")
                                .put("sneak", sneak != null)
                                .put("sneakKeycode", sneak ?: 42)
                                .put("deadZone", (s.deadZone * 100f).roundToInt().coerceIn(0, 100))
                                .put("canLock", s.canLock)
                                .put("lockThreshold", (s.lockThreshold * 100f).roundToInt().coerceIn(0, 100))
                                .put("swipeSprint", false)
                                .put("sprintThreshold", 80)
                                .put("sprintKeycode", 29),
                        )
                }
                JSONObject()
                    .put("id", id)
                    .put("name", if (layerIds.size == 1) "Layer" else "Layer ${i + 1}")
                    .put("visibility", if (l.layers.firstOrNull { it.id == id }?.visible == false) "INVISIBLE" else "VISIBLE")
                    .put("viewData", JSONObject().put("buttonList", JSONArray(buttons)).put("directionList", JSONArray(directions)))
            }
            return JSONObject()
                .put("id", uid(8))
                .put("name", l.name)
                .put("version", l.info.version.ifEmpty { "1.0" })
                .put("versionCode", l.info.versionCode)
                .put("author", l.info.author)
                .put("description", l.info.description)
                .put("controllerVersion", CONTROLLER_VERSION)
                .put("buttonStyles", buttonStyleJson)
                .put("directionStyles", stickStyleJson)
                .put("viewGroups", JSONArray(groups))
        }
    }

    private object Pojav {
        private const val VERSION = 8

        private fun code(a: Action): Int? = when (a) {
            is Action.Key -> Keycodes.glfwCode(a.code)
            is Action.Mouse -> when (a.button) { 1 -> -4; 2 -> -6; else -> -3 }
            is Action.Scroll -> if (a.lines >= 0f) -7 else -8
            Action.Keyboard -> -1
            Action.ToggleMouse -> -5
            Action.Menu -> -9
            else -> null
        }

        private fun keycodes(actions: List<Action>): JSONArray {
            val codes = actions.mapNotNull(::code).distinct().take(4)
            return JSONArray(codes + List(4 - codes.size) { 0 })
        }

        private fun place(v: Float, axis: String, span: String) =
            "(\${$axis} - \${$span}) * " + String.format(java.util.Locale.ROOT, "%.4f", v.coerceIn(0f, 1f))

        private fun base(
            x: Float, y: Float, w: Size, h: Size, vis: Visibility, style: Style?, screen: ExportScreen,
        ): JSONObject {
            val st = styleOf(style)
            val wDp = dp(w, screen).coerceAtLeast(1f)
            val hDp = dp(h, screen).coerceAtLeast(1f)
            val corner = (radiusDp(st, screen) / (minOf(wDp, hDp) / 2f) * 100f).coerceIn(0f, 100f)
            return JSONObject()
                .put("dynamicX", place(x, "screen_width", "width"))
                .put("dynamicY", place(y, "screen_height", "height"))
                .put("opacity", st.opacity.coerceIn(0f, 1f).toDouble())
                .put("bgColor", st.fill)
                .put("strokeColor", st.stroke)
                .put("strokeWidth", st.strokeDp.toDouble())
                .put("cornerRadius", corner.toDouble())
                .put("displayInGame", vis != Visibility.IN_MENU)
                .put("displayInMenu", vis != Visibility.IN_GAME)
                .put("width", wDp.toDouble())
                .put("height", hDp.toDouble())
        }

        private fun button(b: ControlButton, screen: ExportScreen): JSONObject {
            val toggle = b.toggle.isNotEmpty()
            return base(b.x, b.y, b.width, b.height, b.visibility, b.style, screen)
                .put("name", b.text)
                .put("keycodes", keycodes((if (toggle) b.toggle else b.press) + b.tap))
                .put("isToggle", toggle)
                .put("passThruEnabled", b.penetrable)
                .put("isSwipeable", b.swipe)
        }

        fun write(l: ControlLayout, screen: ExportScreen): JSONObject {
            val hidden = l.layers.filter { !it.visible }.map { it.id }.toSet()
            val shown = l.buttons.filter { it.layer !in hidden }
            // A button that only toggles one hidden layer becomes a drawer holding that layer's buttons.
            fun drawerOf(b: ControlButton): String? = (b.press + b.tap + b.toggle).singleOrNull()
                ?.let { it as? Action.Layer }?.takeIf { it.mode == Action.LAYER_TOGGLE }
                ?.ids?.singleOrNull()?.takeIf { it in hidden }
            val drawers = JSONArray()
            val controls = JSONArray()
            for (b in shown) {
                val layer = drawerOf(b)
                if (layer == null) {
                    controls.put(button(b, screen))
                    continue
                }
                val head = button(b, screen).put("keycodes", JSONArray(listOf(0, 0, 0, 0)))
                drawers.put(
                    JSONObject()
                        .put("buttonProperties", JSONArray(l.buttons.filter { it.layer == layer }.map { button(it, screen) }))
                        .put("properties", head)
                        .put("orientation", "FREE"),
                )
            }
            val joysticks = l.sticks.filter { it.layer !in hidden }.map { s ->
                base(s.x, s.y, s.size, s.size, s.visibility, s.style, screen)
                    .put("name", "")
                    .put("keycodes", JSONArray(listOf(0, 0, 0, 0)))
                    .put("isToggle", false)
                    .put("passThruEnabled", false)
                    .put("isSwipeable", false)
                    .put("forwardLock", s.canLock)
                    .put("absolute", false)
            }
            return JSONObject()
                .put("version", VERSION)
                .put("scaledAt", 100.0)
                .put("mControlDataList", controls)
                .put("mDrawerDataList", drawers)
                .put("mJoystickDataList", JSONArray(joysticks))
                .put(
                    "mControlInfoDataList",
                    JSONObject().put("name", l.name).put("author", l.info.author)
                        .put("version", l.info.version).put("description", l.info.description),
                )
        }
    }
}
