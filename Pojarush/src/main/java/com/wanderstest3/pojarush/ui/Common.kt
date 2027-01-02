package com.wanderstest3.pojarush.ui

import android.content.Context
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.dp
import java.util.Locale
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester

val DefaultAccent = Color(0xFF57197F)

/** The chosen color behind white text: a bright one is drawn darker, the more so the closer it is
 * to white. */
val Purple: Color get() = readable(UiPrefs.accent)

/** The chosen color where it has to stand out: a dark one brighter, a bright one darker. */
val Strong: Color get() = readable(preciseAccent(UiPrefs.accent))

/** The most light a background gives off with white text on it (WCAG's 4.5 to 1). */
private const val BRIGHTEST = 0.18f

private fun readable(accent: Color): Color {
    var c = accent
    while (luminance(c) > BRIGHTEST) c = mix(c, Color.Black, 0.04f)
    return c
}

private fun mix(a: Color, b: Color, t: Float) = Color(
    a.red + (b.red - a.red) * t,
    a.green + (b.green - a.green) * t,
    a.blue + (b.blue - a.blue) * t,
    1f,
)

/** The chosen color as the launcher draws it: exact, only lifted when it is too dark to read
 * on the dark background. */
fun preciseAccent(accent: Color): Color {
    // Its own hue as bright as it gets first, and only then paler.
    val most = maxOf(accent.red, accent.green, accent.blue)
    var c = accent
    var step = 0
    while (luminance(c) < 0.16f && step < 24) {
        val full = maxOf(c.red, c.green, c.blue)
        c = if (most > 0.02f && full < 0.99f) (minOf(1.12f, 1f / full)).let { Color(c.red * it, c.green * it, c.blue * it, 1f) } else mix(c, Color.White, 0.08f)
        step++
    }
    return c
}

private fun luminance(c: Color): Float {
    fun lin(v: Float) = if (v <= 0.04045f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    return 0.2126f * lin(c.red) + 0.7152f * lin(c.green) + 0.0722f * lin(c.blue)
}

/** The softer version of the chosen color, for text. */
val AccentText: Color get() = textColor(UiPrefs.accent)

private fun textColor(accent: Color): Color {
    var c = mix(preciseAccent(accent), Color.White, 0.45f)
    while (luminance(c) < 0.42f) c = mix(c, Color.White, 0.06f)
    return c
}

/** The chosen color at the top, which gets darker towards the bottom, by half at most. */
val BackgroundTop: Color get() = Purple
val BackgroundBottom: Color get() = mix(Purple, Color.Black, 0.5f)

fun pojarushColors(accent: Color) = darkColorScheme(
    primary = preciseAccent(accent),
    onPrimary = if (luminance(preciseAccent(accent)) > 0.45f) Color.Black else Color.White,
    primaryContainer = readable(accent),
    onPrimaryContainer = mix(accent, Color.White, 0.90f),
    secondary = Color(0xFFFFC857),
    secondaryContainer = mix(preciseAccent(accent), Color(0xFF101014), 0.65f),
    onSecondaryContainer = mix(accent, Color.White, 0.90f),
    background = mix(Color(0xFF07070A), readable(accent), 0.06f),
    surface = mix(Color(0xFF0E0E12), readable(accent), 0.12f),
    surfaceVariant = mix(Color(0xFF16161B), readable(accent), 0.18f),
    onSurface = mix(Color.White, accent, 0.04f),
    onSurfaceVariant = mix(Color(0xFFC4C4CC), textColor(accent), 0.28f),
    outline = mix(preciseAccent(accent), Color.White, 0.25f),
    outlineVariant = mix(preciseAccent(accent), Color.Black, 0.35f),
    tertiary = textColor(accent),
    error = Color(0xFFFF8A80),
)

object UiPrefs {
    var accent by androidx.compose.runtime.mutableStateOf(DefaultAccent)
    var menuBackground by androidx.compose.runtime.mutableFloatStateOf(0.50f)
    var menuBlur by androidx.compose.runtime.mutableFloatStateOf(12f)
    var customFont by androidx.compose.runtime.mutableStateOf("")
    var fontMode by androidx.compose.runtime.mutableStateOf("minecraft")
    var fontScale by androidx.compose.runtime.mutableStateOf(com.wanderstest3.pojarush.controls.ControlSettings.FONT_SCALE)

    fun load(context: android.content.Context) {
        val s = com.wanderstest3.pojarush.controls.ControlSettings(context)
        menuBackground = s.menuBackground
        menuBlur = s.menuBlur
        accent = Color(s.accentColor)
        customFont = s.customFont
        fontMode = s.fontMode
        fontScale = s.fontScale
    }
}

/** Monocraft, by Idrees Hassan (OFL-1.1). It has no Vietnamese letters, and a word half in another font reads badly:
 * that language gets the phone's. */
private val PixelFont = androidx.compose.ui.text.font.FontFamily(
    androidx.compose.ui.text.font.Font(com.wanderstest3.pojarush.R.font.monocraft),
    androidx.compose.ui.text.font.Font(com.wanderstest3.pojarush.R.font.monocraft_bold, FontWeight.Bold),
)

private fun hasPixelLetters() = Locale.getDefault().language != "vi"

private fun androidx.compose.material3.Typography.withFont(f: androidx.compose.ui.text.font.FontFamily): androidx.compose.material3.Typography {
    // Its ligatures are for programs: here they would turn "->" and "..." into something else.
    fun androidx.compose.ui.text.TextStyle.of() = copy(fontFamily = f, fontFeatureSettings = "liga 0, calt 0")
    return androidx.compose.material3.Typography(
        displayLarge = displayLarge.of(), displayMedium = displayMedium.of(), displaySmall = displaySmall.of(),
        headlineLarge = headlineLarge.of(), headlineMedium = headlineMedium.of(), headlineSmall = headlineSmall.of(),
        titleLarge = titleLarge.of(), titleMedium = titleMedium.of(), titleSmall = titleSmall.of(),
        bodyLarge = bodyLarge.of(), bodyMedium = bodyMedium.of(), bodySmall = bodySmall.of(),
        labelLarge = labelLarge.of(), labelMedium = labelMedium.of(), labelSmall = labelSmall.of(),
    )
}

fun launcherTypeface(context: Context): android.graphics.Typeface? {
    val settings = com.wanderstest3.pojarush.controls.ControlSettings(context)
    return when (settings.fontMode) {
        "custom" -> java.io.File(settings.customFont).takeIf { settings.customFont.isNotEmpty() && it.isFile }
            ?.let { runCatching { android.graphics.Typeface.Builder(it).build() }.getOrNull() }
        "minecraft" -> if (!hasPixelLetters()) null else runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, com.wanderstest3.pojarush.R.font.monocraft) }.getOrNull()
        else -> null
    }
}

@Composable
fun PojarushTheme(content: @Composable () -> Unit) {
    val custom = UiPrefs.customFont
    val mode = UiPrefs.fontMode
    val family = remember(custom, mode) {
        when (mode) {
            "custom" -> java.io.File(custom).takeIf { custom.isNotEmpty() && it.isFile && runCatching { android.graphics.Typeface.Builder(it).build() }.getOrNull() != null }
                ?.let { androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(it)) }
            "minecraft" -> PixelFont.takeIf { hasPixelLetters() }
            else -> null
        }
    }
    val typography = if (family != null) androidx.compose.material3.Typography().withFont(family) else androidx.compose.material3.Typography()
    val base = androidx.compose.ui.platform.LocalDensity.current
    val density = remember(base, UiPrefs.fontScale) {
        androidx.compose.ui.unit.Density(base.density, base.fontScale * UiPrefs.fontScale)
    }
    val colors = remember(UiPrefs.accent) { pojarushColors(UiPrefs.accent) }
    MaterialTheme(colorScheme = colors, typography = typography) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides colors.onSurface,
            androidx.compose.ui.platform.LocalDensity provides density,
            // Chips and switches as far apart as a phone on its side has room for.
            androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 38.dp,
        ) {
            androidx.compose.material3.ProvideTextStyle(androidx.compose.ui.text.TextStyle(fontFamily = family), content = content)
        }
    }
}

/// The app's full-screen backdrop.
fun pojarushBackgroundBrush(): androidx.compose.ui.graphics.Brush =
    androidx.compose.ui.graphics.Brush.verticalGradient(listOf(BackgroundTop, BackgroundBottom))

/** The body and the edge of every card and button. It is two shapes and no layer, as a page has dozens of them: what
 * reaches the corners, or can be pressed, is clipped by whoever puts it there. */
fun Modifier.liquidGlass(shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(22.dp), tint: Color = Color.Black, selected: Boolean = false): Modifier {
    val strength = UiPrefs.menuBackground.coerceIn(0f, 1f)
    val base = if (selected) Strong else tint
    fun lit(light: Float, body: Float) = Color.White.copy(alpha = light * strength).compositeOver(base.copy(alpha = body * strength))
    val body = androidx.compose.ui.graphics.Brush.verticalGradient(0f to lit(0.16f, 1f), 0.45f to lit(0.04f, 0.95f), 1f to lit(0f, 0.88f))
    val edge = mix(preciseAccent(UiPrefs.accent), Color.White, 0.35f)
    val rim = androidx.compose.ui.graphics.Brush.linearGradient(
        0f to edge.copy(alpha = 0.75f * strength.coerceAtLeast(0.4f)),
        0.35f to edge.copy(alpha = 0.22f * strength.coerceAtLeast(0.4f)),
        0.7f to edge.copy(alpha = 0.14f * strength.coerceAtLeast(0.4f)),
        1f to edge.copy(alpha = 0.50f * strength.coerceAtLeast(0.4f)),
    )
    return background(body, shape).border(1.dp, rim, shape)
}

/** A bar on the right that shows how far [state] is, while there is more than fits. */
fun Modifier.scrollBar(state: androidx.compose.foundation.ScrollState): Modifier = drawWithContent {
    drawContent()
    if (state.maxValue <= 0 || state.maxValue == Int.MAX_VALUE) return@drawWithContent
    val wide = 3.dp.toPx()
    val tall = size.height * size.height / (size.height + state.maxValue)
    val top = (size.height - tall) * state.value / state.maxValue
    val round = androidx.compose.ui.geometry.CornerRadius(wide / 2f)
    drawRoundRect(Color.White.copy(alpha = 0.10f), androidx.compose.ui.geometry.Offset(size.width - wide, 0f), androidx.compose.ui.geometry.Size(wide, size.height), round)
    drawRoundRect(AccentText.copy(alpha = 0.80f), androidx.compose.ui.geometry.Offset(size.width - wide, top), androidx.compose.ui.geometry.Size(wide, tall), round)
}

@Composable
fun PojarushCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().liquidGlass(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
fun CardTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AccentText)
}

@Composable
fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A text button with an area of its own, like the side menu's buttons. */
@Composable
fun AreaButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    androidx.compose.foundation.layout.Box(
        modifier = modifier
            .liquidGlass(shape)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        OneLine(text, style = MaterialTheme.typography.labelLarge, color = (color ?: AccentText).copy(alpha = if (enabled) 1f else 0.4f))
    }
}

/** A chip's or button's label on one line, sliding when it does not fit. */
@Composable
fun OneLine(text: String, modifier: Modifier = Modifier, style: androidx.compose.ui.text.TextStyle = androidx.compose.material3.LocalTextStyle.current, color: Color = Color.Unspecified, fontWeight: FontWeight? = null) {
    // What slides has a layer and a coroutine of its own, so only what doesn't fit gets them.
    var slides by remember(text) { mutableStateOf(false) }
    Text(
        text, if (slides) modifier.basicMarquee() else modifier, color = color, fontWeight = fontWeight, softWrap = false, maxLines = 1,
        onTextLayout = { if (it.hasVisualOverflow) slides = true }, style = style,
    )
}

/** Every window of the launcher: a border of the launcher's color, a little wider and shorter
 * than Material's, and a slightly smaller font. */
@Composable
fun PojarushAlert(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: androidx.compose.ui.window.DialogProperties = androidx.compose.ui.window.DialogProperties(),
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismissRequest,
        properties = androidx.compose.ui.window.DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val shape = RoundedCornerShape(20.dp)
        val config = androidx.compose.ui.platform.LocalConfiguration.current
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxWidth(0.88f).widthIn(max = 880.dp).heightIn(max = (config.screenHeightDp * 0.92f).dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = modifier
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
                    .border(1.5.dp, mix(preciseAccent(UiPrefs.accent), Color.White, 0.2f), shape)
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val typography = MaterialTheme.typography
                androidx.compose.material3.ProvideTextStyle(typography.bodyMedium.copy(fontSize = typography.bodyMedium.fontSize * 0.92f)) {
                    title?.let {
                        androidx.compose.material3.ProvideTextStyle(typography.titleMedium.copy(color = AccentText, fontWeight = FontWeight.Bold)) { it() }
                    }
                    text?.let { androidx.compose.foundation.layout.Box(Modifier.weight(1f, fill = false)) { it() } }
                    // The buttons as low as they go: what is above them needs the room of a phone on its side.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}

fun fmt(v: Float): String = String.format(Locale.ROOT, "%.2f", v)

@Composable
fun ResetButton(enabled: Boolean, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.35f)
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .padding(start = 6.dp)
            .size(26.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.size(16.dp)) {
            val stroke = size.minDimension * 0.14f
            val r = size.minDimension / 2f - stroke
            val c = center
            drawArc(
                color = color,
                startAngle = -60f,
                sweepAngle = 300f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(c.x - r, c.y - r),
                size = androidx.compose.ui.geometry.Size(r * 2f, r * 2f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round),
            )
            val a = Math.toRadians(-60.0)
            val tip = androidx.compose.ui.geometry.Offset(c.x + r * Math.cos(a).toFloat(), c.y + r * Math.sin(a).toFloat())
            val head = androidx.compose.ui.graphics.Path().apply {
                moveTo(tip.x + stroke * 2.2f, tip.y - stroke * 0.4f)
                lineTo(tip.x - stroke * 0.6f, tip.y - stroke * 2.4f)
                lineTo(tip.x - stroke * 0.2f, tip.y + stroke * 1.6f)
                close()
            }
            drawPath(head, color)
        }
    }
}

@Composable
fun SettingSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    display: (Float) -> String,
    default: Float? = null,
    onDone: (Float) -> Unit,
) {
    var current by remember(value) { mutableFloatStateOf(value) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (default != null) {
                ResetButton(enabled = kotlin.math.abs(current - default) > step / 2f) {
                    current = default
                    onDone(default)
                }
            }
        }
        val nudge = { sign: Int ->
            val next = (current + sign * step).coerceIn(range.start, range.endInclusive)
            val snapped = Math.round((range.start + Math.round((next - range.start) / step) * step) * 10000f) / 10000f
            if (snapped != current) {
                current = snapped
                onDone(snapped)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SliderStepButton(false, enabled = current > range.start + step / 2f) { nudge(-1) }
            ThinSlider(
                value = current,
                onValueChange = { v ->
                    val snapped = range.start + Math.round((v - range.start) / step) * step
                    current = Math.round(snapped * 10000f) / 10000f
                },
                onValueChangeFinished = { onDone(current) },
                range = range,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                marks = marksFor(range, step),
            )
            SliderStepButton(true, enabled = current < range.endInclusive - step / 2f) { nudge(1) }
            SliderValue(label, current, range, display) {
                current = it
                onDone(it)
            }
        }
    }
}

private fun numberIn(text: String): Float? = Regex("-?\\d+(?:[.,]\\d+)?").find(text)?.value?.replace(',', '.')?.toFloatOrNull()

/** The number beside a slider, as the slider shows it ("85%"). A tap types an exact one, even
 * between two marks. */
@Composable
fun SliderValue(label: String, value: Float, range: ClosedFloatingPointRange<Float>, display: (Float) -> String, onType: (Float) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    val low = numberIn(display(range.start))
    val high = numberIn(display(range.endInclusive))
    val typeable = low != null && high != null && low != high
    val shape = RoundedCornerShape(8.dp)
    Text(
        display(value),
        modifier = Modifier.padding(start = 6.dp).clip(shape)
            .then(if (typeable) Modifier.border(1.dp, AccentText.copy(alpha = 0.35f), shape).clickable { typing = true } else Modifier)
            .padding(horizontal = 6.dp, vertical = 4.dp).widthIn(min = 40.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = AccentText,
        maxLines = 1,
        softWrap = false,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
    if (!typing || !typeable) return
    // Opens with the number selected: typing replaces it.
    var text by remember {
        val now = numberIn(display(value))?.let { if (it % 1f == 0f) it.toInt().toString() else it.toString() }.orEmpty()
        mutableStateOf(TextFieldValue(now, TextRange(0, now.length)))
    }
    val focus = remember { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val typed = text.text.replace(',', '.').toFloatOrNull()
    val valid = typed != null && typed in minOf(low!!, high!!)..maxOf(low, high)
    fun done() {
        if (!valid) return
        typing = false
        val exact = range.start + (typed!! - low!!) / (high!! - low) * (range.endInclusive - range.start)
        onType((Math.round(exact * 10000f) / 10000f).coerceIn(range))
    }
    PojarushAlert(
        onDismissRequest = { typing = false },
        title = { Text(label) },
        text = {
            androidx.compose.material3.OutlinedTextField(
                value = text,
                onValueChange = { t -> if (t.text.length <= 8 && t.text.all { it.isDigit() || it in ".,-" }) text = t },
                modifier = Modifier.focusRequester(focus),
                singleLine = true,
                isError = !valid,
                label = { Text("${display(range.start)} – ${display(range.endInclusive)}") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal,
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { done() }),
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { done() }, enabled = valid) { Text(androidx.compose.ui.res.stringResource(com.wanderstest3.pojarush.R.string.ok)) }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = { typing = false }) { Text(androidx.compose.ui.res.stringResource(com.wanderstest3.pojarush.R.string.cancel)) }
        },
    )
}

/** Where a slider's dots go, from 0 to 1: at each value it can take, or at every few round ones
 * (such as each 5%) when those would be too many to tell apart. */
fun marksFor(range: ClosedFloatingPointRange<Float>, step: Float): List<Float> {
    val span = range.endInclusive - range.start
    val steps = Math.round(span / step)
    val every = listOf(1, 2, 5, 10, 20, 25, 50, 100, 200, 500).firstOrNull { steps / it <= 40 } ?: return emptyList()
    if (every == 1) return List(steps + 1) { it / steps.coerceAtLeast(1).toFloat() }
    val gap = every * step
    val round = generateSequence(kotlin.math.floor(range.start / gap + 1.001f) * gap) { it + gap }.takeWhile { it < range.endInclusive - gap * 0.01f }
    return listOf(0f) + round.map { (it - range.start) / span } + 1f
}

/** A slider with a thin track and a small knob: a touch or a drag anywhere on it sets the value. */
@Composable
fun ThinSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    marks: List<Float> = emptyList(),
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val accent = MaterialTheme.colorScheme.primary
    val inactive = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
    val span = (range.endInclusive - range.start).takeIf { it > 0f } ?: 1f
    val fraction = ((value.coerceIn(range) - range.start) / span).coerceIn(0f, 1f)
    val change by androidx.compose.runtime.rememberUpdatedState(onValueChange)
    val finished by androidx.compose.runtime.rememberUpdatedState(onValueChangeFinished)
    val bounds by androidx.compose.runtime.rememberUpdatedState(range)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pad = with(density) { 7.dp.toPx() }
    var width by remember { mutableStateOf(1f) }
    fun at(x: Float): Float {
        val f = ((x - pad) / (width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
        return bounds.start + f * (bounds.endInclusive - bounds.start)
    }
    androidx.compose.foundation.Canvas(
        modifier
            .height(26.dp)
            .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures { change(at(it.x)); finished?.invoke() }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { change(at(it.x)) },
                    onDragEnd = { finished?.invoke() },
                    onDragCancel = { finished?.invoke() },
                ) { c, _ ->
                    c.consume()
                    change(at(c.position.x))
                }
            }
    ) {
        val y = size.height / 2f
        val usable = size.width - 2 * pad
        val track = 4.dp.toPx()
        val cap = androidx.compose.ui.graphics.StrokeCap.Round
        drawLine(inactive, androidx.compose.ui.geometry.Offset(pad, y), androidx.compose.ui.geometry.Offset(size.width - pad, y), track, cap)
        val cx = pad + usable * fraction
        drawLine(accent, androidx.compose.ui.geometry.Offset(pad, y), androidx.compose.ui.geometry.Offset(cx, y), track, cap)
        for (mark in marks) {
            val x = pad + usable * mark
            drawCircle(if (x <= cx) Color.White.copy(alpha = 0.9f) else accent, 1.5.dp.toPx(), androidx.compose.ui.geometry.Offset(x, y))
        }
        drawCircle(accent, 7.dp.toPx(), androidx.compose.ui.geometry.Offset(cx, y))
        drawCircle(Color.White.copy(alpha = 0.85f), 7.dp.toPx(), androidx.compose.ui.geometry.Offset(cx, y), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
    }
}

@Composable
private fun SliderStepButton(plus: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val ink = if (enabled) AccentText else AccentText.copy(alpha = 0.35f)
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) primary.copy(alpha = 0.18f) else primary.copy(alpha = 0.06f))
            .border(1.dp, if (enabled) primary.copy(alpha = 0.7f) else primary.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(12.dp)) {
            val w = 2.dp.toPx()
            val c = center
            val half = size.minDimension / 2f
            val cap = androidx.compose.ui.graphics.StrokeCap.Round
            drawLine(ink, androidx.compose.ui.geometry.Offset(c.x - half, c.y), androidx.compose.ui.geometry.Offset(c.x + half, c.y), w, cap)
            if (plus) drawLine(ink, androidx.compose.ui.geometry.Offset(c.x, c.y - half), androidx.compose.ui.geometry.Offset(c.x, c.y + half), w, cap)
        }
    }
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    com.wanderstest3.pojarush.ui.PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            androidx.compose.material3.OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(48) },
                singleLine = true,
                label = { Text(androidx.compose.ui.res.stringResource(com.wanderstest3.pojarush.R.string.java_name)) },
            )
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { onConfirm(name.trim()) }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(androidx.compose.ui.res.stringResource(com.wanderstest3.pojarush.R.string.cancel)) } },
    )
}

@Composable
fun SettingNumber(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    unit: String,
    onDone: (Float) -> Unit,
) {
    var current by remember(value) { mutableFloatStateOf(value) }
    var text by remember(value) { mutableStateOf(value.toInt().toString()) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.OutlinedTextField(
                value = text,
                onValueChange = { t ->
                    text = t.filter(Char::isDigit).take(4)
                    text.toIntOrNull()?.toFloat()?.takeIf { it in range }?.let {
                        current = it
                        onDone(it)
                    }
                },
                modifier = Modifier.width(96.dp),
                singleLine = true,
                suffix = { Text(unit) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
            )
        }
        val nudge = { sign: Int ->
            val next = (current + sign * step).coerceIn(range.start, range.endInclusive)
            if (next != current) {
                current = next
                text = next.toInt().toString()
                onDone(next)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SliderStepButton(false, enabled = current > range.start) { nudge(-1) }
            ThinSlider(
                value = current,
                onValueChange = {
                    current = Math.round(it / step) * step
                    text = current.toInt().toString()
                },
                onValueChangeFinished = { onDone(current) },
                range = range,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                marks = marksFor(range, step),
            )
            SliderStepButton(true, enabled = current < range.endInclusive) { nudge(1) }
        }
    }
}

/** An option shown as a row (its name and a button with what it is now); its settings
 * open under it, outlined, only once the button is touched. */
@Composable
fun ExpandableOption(title: String, value: String, startOpen: Boolean = false, content: @Composable () -> Unit) {
    var open by androidx.compose.runtime.saveable.rememberSaveable(title) { mutableStateOf(startOpen) }
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier.fillMaxWidth().then(
            if (open) Modifier.border(1.5.dp, MaterialTheme.colorScheme.outline, shape).padding(8.dp) else Modifier
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            val buttonShape = RoundedCornerShape(10.dp)
            Row(
                modifier = Modifier.widthIn(max = 260.dp).clip(buttonShape)
                    .border(1.dp, MaterialTheme.colorScheme.outline, buttonShape)
                    .clickable { open = !open }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OneLine(value, Modifier.weight(1f, fill = false), color = AccentText)
                androidx.compose.material3.Icon(
                    androidx.compose.ui.res.painterResource(if (open) com.wanderstest3.pojarush.R.drawable.ic_px_chevron_up else com.wanderstest3.pojarush.R.drawable.ic_px_chevron_down),
                    contentDescription = null,
                    tint = AccentText,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        if (open) content()
    }
}

@Composable
fun SettingSwitch(label: String, value: Boolean, description: String? = null, onChange: (Boolean) -> Unit) {
    var current by remember(value) { mutableStateOf(value) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 38.dp).clip(RoundedCornerShape(10.dp)).toggleable(current, role = androidx.compose.ui.semantics.Role.Switch) {
            current = it
            onChange(it)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            description?.let { Hint(it) }
        }
        Switch(checked = current, onCheckedChange = null)
    }
}

fun screenSize(context: Context): Pair<Int, Int> {
    val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
    } else {
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        m.widthPixels to m.heightPixels
    }
    return maxOf(w, h) to minOf(w, h)
}
