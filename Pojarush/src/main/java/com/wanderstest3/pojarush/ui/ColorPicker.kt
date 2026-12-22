package com.wanderstest3.pojarush.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlSettings

private fun hsv(color: Color): FloatArray = FloatArray(3).also { android.graphics.Color.colorToHSV(color.toArgb(), it) }

private fun fromHsv(h: Float, s: Float, v: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))

private fun hex(color: Color) = String.format("%06X", color.toArgb() and 0xFFFFFF)

/** The colour being picked: red, green and blue as they are, and the hue and saturation the square
 * and the hue bar keep while the colour itself has none (white, grey, black). */
private class PickedColor(initial: Color) {
    var color by mutableStateOf(initial.copy(alpha = 1f))
        private set
    var hue by mutableFloatStateOf(hsv(initial)[0])
        private set
    var saturation by mutableFloatStateOf(hsv(initial)[1])
        private set
    val value: Float get() = maxOf(color.red, color.green, color.blue)

    fun pick(hue: Float = this.hue, saturation: Float = this.saturation, value: Float = this.value) {
        this.hue = hue
        this.saturation = saturation
        color = fromHsv(hue, saturation, value)
    }

    fun set(c: Color) {
        color = c.copy(alpha = 1f)
        val v = hsv(c)
        if (v[1] > 0f) hue = v[0]
        if (v[2] > 0f) saturation = v[1]
    }

    fun level(channel: Int): Float = when (channel) { 0 -> color.red; 1 -> color.green; else -> color.blue }

    fun with(channel: Int, level: Float) = Color(
        if (channel == 0) level else color.red,
        if (channel == 1) level else color.green,
        if (channel == 2) level else color.blue,
    )
}

/** Where a control is tapped or dragged on, in 0..1; a bar leaves the vertical drags to the page. */
private fun Modifier.track(bar: Boolean = true, at: (Float, Float) -> Unit) = this
    .pointerInput(Unit) { detectTapGestures { at((it.x / size.width).coerceIn(0f, 1f), (it.y / size.height).coerceIn(0f, 1f)) } }
    .pointerInput(Unit) {
        val move = { change: PointerInputChange ->
            change.consume()
            at((change.position.x / size.width).coerceIn(0f, 1f), (change.position.y / size.height).coerceIn(0f, 1f))
        }
        if (bar) detectHorizontalDragGestures { change, _ -> move(change) } else detectDragGestures { change, _ -> move(change) }
    }

@Composable
fun ColorPanel(initial: Color, widthFraction: Float = PANEL_WIDTH, squareHeight: androidx.compose.ui.unit.Dp = 170.dp, onChange: (Color) -> Unit) {
    val latest by androidx.compose.runtime.rememberUpdatedState(onChange)
    val picked = remember { PickedColor(initial) }
    var text by remember { mutableStateOf(hex(initial)) }
    fun changed() {
        text = hex(picked.color)
        latest(picked.color)
    }
    fun set(c: Color) {
        picked.set(c)
        changed()
    }
    Canvas(
        modifier = Modifier.fillMaxWidth(widthFraction).height(squareHeight).clip(RoundedCornerShape(12.dp))
            .track(bar = false) { x, y -> picked.pick(saturation = x, value = 1f - y); changed() }
    ) {
        drawRect(Brush.horizontalGradient(listOf(Color.White, fromHsv(picked.hue, 1f, 1f))))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        val p = Offset(picked.saturation * size.width, (1f - picked.value) * size.height)
        drawCircle(Color.Black, 11.dp.toPx(), p, style = Stroke(3.dp.toPx()))
        drawCircle(Color.White, 9.dp.toPx(), p, style = Stroke(2.dp.toPx()))
    }
    val hues = remember { (0..6).map { fromHsv(it * 60f % 360f, 1f, 1f) } }
    Canvas(
        modifier = Modifier.fillMaxWidth(widthFraction).height(28.dp).clip(RoundedCornerShape(14.dp))
            .track { x, _ -> picked.pick(hue = x * 359.9f); changed() }
    ) {
        drawRect(Brush.horizontalGradient(hues))
        val x = picked.hue / 359.9f * size.width
        drawCircle(Color.White, size.height / 2.4f, Offset(x, size.height / 2), style = Stroke(3.dp.toPx()))
    }
    val current = picked.color
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(current).border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(10.dp)))
        OutlinedTextField(
            value = text,
            onValueChange = { t ->
                text = t.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                if (text.length == 6) set(Color(0xFF000000 or text.toLong(16)))
            },
            singleLine = true,
            label = { Text("HEX") },
            prefix = { Text("#") },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            modifier = Modifier.width(118.dp),
        )
    }
    // Red, green and blue, each on a slider showing the colour it would give; its number can be typed.
    listOf("R", "G", "B").forEachIndexed { channel, name ->
        Row(
            modifier = Modifier.fillMaxWidth((widthFraction + 0.18f).coerceAtMost(1f)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(name, modifier = Modifier.width(14.dp), style = MaterialTheme.typography.bodyMedium, color = AccentText)
            Canvas(
                modifier = Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(11.dp))
                    .track { x, _ -> set(picked.with(channel, x)) }
            ) {
                drawRect(Brush.horizontalGradient(listOf(picked.with(channel, 0f), picked.with(channel, 1f))))
                val x = picked.level(channel) * size.width
                drawCircle(Color.Black, size.height / 2.2f, Offset(x, size.height / 2), style = Stroke(3.dp.toPx()))
                drawCircle(Color.White, size.height / 2.6f, Offset(x, size.height / 2), style = Stroke(2.dp.toPx()))
            }
            SliderValue(name, picked.level(channel) * 255f, 0f..255f, { "${Math.round(it)}" }) { set(picked.with(channel, it / 255f)) }
        }
    }
    val context = LocalContext.current
    val store = remember { ControlSettings(context) }
    var saved by remember { mutableStateOf(store.savedColors) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        saved.forEachIndexed { i, c ->
            val shape = Modifier.size(30.dp).clip(CircleShape)
            if (c == null) {
                Box(
                    shape.border(1.5.dp, Color.White.copy(alpha = 0.5f), CircleShape).clickable {
                        saved = saved.toMutableList().also { it[i] = current.toArgb() }
                        store.savedColors = saved
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(12.dp)) {
                        val w = 2.dp.toPx()
                        val c = center
                        val half = size.minDimension / 2f
                        val ink = Color.White.copy(alpha = 0.85f)
                        drawLine(ink, Offset(c.x - half, c.y), Offset(c.x + half, c.y), w, androidx.compose.ui.graphics.StrokeCap.Round)
                        drawLine(ink, Offset(c.x, c.y - half), Offset(c.x, c.y + half), w, androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                }
            } else {
                Box(
                    shape.background(Color(c)).border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                        .pointerInput(i, c) {
                            detectTapGestures(
                                onTap = { set(Color(c)) },
                                onLongPress = {
                                    saved = saved.toMutableList().also { it[i] = null }
                                    store.savedColors = saved
                                },
                            )
                        }
                )
            }
        }
    }
    Hint(stringResource(R.string.color_slots_hint))
}

private const val PANEL_WIDTH = 0.6f

@Composable
fun AccentOption(settings: ControlSettings) {
    var version by remember { mutableFloatStateOf(0f) }
    ExpandableOption(stringResource(R.string.accent_title), "#" + hex(UiPrefs.accent)) {
        Hint(stringResource(R.string.accent_desc))
        androidx.compose.runtime.key(version) {
            ColorPanel(UiPrefs.accent) { c ->
                UiPrefs.accent = c
                settings.accentColor = c.toArgb()
            }
        }
        OutlinedButton(onClick = {
            UiPrefs.accent = DefaultAccent
            settings.accentColor = DefaultAccent.toArgb()
            version++
        }) { Text(stringResource(R.string.accent_reset)) }
    }
}
