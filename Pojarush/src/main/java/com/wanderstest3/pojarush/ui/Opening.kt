package com.wanderstest3.pojarush.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.Donors
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.SkinData
import com.wanderstest3.pojarush.Ticks
import com.wanderstest3.pojarush.controls.ControlSettings
import java.util.Random
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** How the player comes to the play page when the launcher opens and when a game closes. */
object Openings {
    const val NONE = "none"
    const val CAVE = "cave"

    /** The one that waits to be seen: the player isn't there until it is over. */
    var waiting by mutableStateOf(false)
    /** Whether the player stands still, looking a little to the right, as an opening leaves it. */
    var chosen by mutableStateOf(NONE)
        private set
    private var away = false

    fun load(activity: Activity) {
        chosen = if (Donors.opensWithStyle(activity)) ControlSettings(activity).opening else NONE
    }

    /** The launcher opened. */
    fun arrive() {
        waiting = chosen != NONE
    }

    /** A game starts: the player goes with it, and comes back when it closes. */
    fun leave() {
        away = true
    }

    fun back() {
        if (away) arrive()
        away = false
    }

    fun choose(activity: Activity, opening: String) {
        ControlSettings(activity).opening = opening
        chosen = opening
        waiting = opening != NONE
    }
}

/** Between the launcher's name and the areas. */
@Composable
fun OpeningButton(modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(11.dp)
    OneLine(
        stringResource(R.string.opening_title), modifier.liquidGlass(shape).clip(shape).clickable { open = true }.padding(horizontal = 10.dp, vertical = 6.dp),
        MaterialTheme.typography.labelLarge, AccentText, FontWeight.Bold,
    )
    if (open) OpeningDialog { open = false }
}

@Composable
private fun OpeningDialog(onDismiss: () -> Unit) {
    val activity = LocalContext.current as Activity
    val allowed = Donors.opensWithStyle(activity)
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.opening_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint(stringResource(R.string.opening_desc))
                OpeningRow(stringResource(R.string.opening_none), "", Openings.chosen == Openings.NONE, true) {
                    Openings.choose(activity, Openings.NONE)
                    onDismiss()
                }
                OpeningRow(
                    stringResource(R.string.opening_cave), stringResource(if (allowed) R.string.opening_cave_desc else R.string.opening_donors, "R$ 10"),
                    Openings.chosen == Openings.CAVE, allowed,
                ) {
                    Openings.choose(activity, Openings.CAVE)
                    onDismiss()
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.donation_close)) } },
    )
}

@Composable
private fun OpeningRow(name: String, detail: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().liquidGlass(shape, selected = selected).clip(shape).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = if (enabled) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
            if (detail.isNotEmpty()) Hint(detail)
        }
        if (!enabled) Icon(painterResource(R.drawable.ic_px_lock), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** What is on the screen in [area], small: the wallpaper, as what is broken out of it is made of. */
private suspend fun picture(activity: Activity, area: Rect): Bitmap? {
    val side = Bitmap.createBitmap(32, 64, Bitmap.Config.ARGB_8888)
    if (area.width() <= 0 || area.height() <= 0) return null
    val taken = withTimeoutOrNull(700) {
        suspendCancellableCoroutine { wait ->
            runCatching { PixelCopy.request(activity.window, area, side, { wait.resume(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper())) }.onFailure { wait.resume(false) }
        }
    }
    return side.takeIf { taken == true }
}

/** The player mines a way out of the wallpaper, closes it again and stands there. */
@Composable
fun CaveOpening(data: SkinData, modifier: Modifier, onEnd: () -> Unit) {
    val activity = LocalContext.current as Activity
    var second by remember { mutableFloatStateOf(-1f) }
    val area = remember { Rect() }
    var scene by remember { mutableStateOf<CaveScene?>(null) }
    LaunchedEffect(Unit) {
        // The wallpaper takes a moment to be there.
        delay(350)
        val made = CaveScene(picture(activity, CaveScene.wall(area)))
        scene = made
        val begin = withFrameNanos { it }
        while (second < CaveScene.LENGTH) {
            delay(Ticks.wait(Ticks.DRIFT))
            second = (withFrameNanos { it } - begin) / 1_000_000_000f
        }
        onEnd()
    }
    androidx.compose.foundation.Canvas(
        modifier.onGloballyPositioned { at -> at.boundsInWindow().let { area.set(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) } },
    ) {
        val at = second
        val now = scene
        if (now != null && at >= 0f) drawIntoCanvas { now.draw(it.nativeCanvas, size.width, size.height, data, at) }
    }
}

/** The opening's picture at any of its moments. [wall] is what the wall is made of, two blocks of it. */
internal class CaveScene(wall: Bitmap?) {
    private val paint = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
    private val fill = Paint().apply { isAntiAlias = false }
    private val raster = Raster(6, span = 18f, above = 20f, below = 6f)
    private val act = Act()
    private val face: Bitmap? = wall
    private val colors = IntArray(32 * 64).also { if (wall != null) wall.getPixels(it, 0, 32, 0, 0, 32, 64) else it.fill(0xFF3A3A44.toInt()) }
    private val placed = Texels(Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).also { small ->
        for (y in 0 until 16) for (x in 0 until 16) small.setPixel(x, y, colors[(y * 2 + 32) * 32 + x * 2] or (0xFF shl 24))
    })
    private val pickaxes = List(6) { Texels(pickaxe(it)) }
    private val stone = stone()
    private val cracks = List(2) { crack(it + 3L) }
    private val bits = ArrayList<Bit>()
    private var broken = 0

    private class Bit(var x: Float, var y: Float, var vx: Float, var vy: Float, val size: Float, val color: Int, val born: Float, val life: Float)

    fun draw(canvas: Canvas, w: Float, h: Float, data: SkinData, at: Float) {
        val unit = h * STANDS / 32f
        val feet = (h + h * STANDS) / 2f
        val hole = RectF(w / 2f - 8f * unit, feet - 32f * unit, w / 2f + 8f * unit, feet)
        val middle = hole.centerY()
        val upper = at >= UPPER && at < CLOSE_UPPER
        val lower = at >= LOWER && at < CLOSE_LOWER
        if (at >= UPPER && broken < 1) burst(hole.left, hole.top, unit, at, 0)
        if (at >= LOWER && broken < 2) burst(hole.left, middle, unit, at, 32)

        // The two blocks: what is behind them, or the cracks on them.
        if (upper || lower) {
            val open = RectF(hole.left, if (upper) hole.top else middle, hole.right, if (lower) hole.bottom else middle)
            inside(canvas, open, hole, unit)
        }
        if (at < UPPER) crackOn(canvas, 0, (at - 0.10f) / (UPPER - 0.10f), hole.left, hole.top, unit)
        if (at in LOWER_FROM..LOWER) crackOn(canvas, 1, (at - LOWER_FROM) / (LOWER - LOWER_FROM), hole.left, middle, unit)
        if (at >= CLOSE_LOWER) pop(canvas, 32, hole.left, middle, unit, at - CLOSE_LOWER)
        if (at >= CLOSE_UPPER) pop(canvas, 0, hole.left, hole.top, unit, at - CLOSE_UPPER)

        if (at >= UPPER) {
            canvas.save()
            // Until it steps out, it is only seen through the hole.
            if (at < OUT_FROM + 0.25f) canvas.clipRect(hole.left, if (upper) hole.top else middle, hole.right, if (lower) hole.bottom else middle)
            player(canvas, w, h, data, at, unit)
            canvas.restore()
        }
        fly(canvas, unit, at, h)
    }

    private fun ease(at: Float, from: Float, to: Float): Float = ((at - from) / (to - from)).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

    private fun player(canvas: Canvas, w: Float, h: Float, data: SkinData, at: Float, unit: Float) {
        val out = ease(at, OUT_FROM, OUT_TO)
        val turned = ease(at, TURN_FROM, TURN_TO)
        val back = ease(at, BACK_FROM, BACK_TO)
        val scale = 0.80f + 0.20f * out
        // It turns its back to close the hole, and comes around the other way to where it stands.
        val angle = 180f * turned + (180f + LOOKS) * back
        act.stride = if (at in OUT_FROM..OUT_TO) 0.9f else if (at in TURN_FROM..TURN_TO || at in BACK_FROM..BACK_TO) 0.35f else 0f
        act.steps = at * 20f * 0.55f
        act.swing = -1f
        val mining = at < LOWER - 0.05f
        if (mining) act.swing = (at / SWING) % 1f
        for (place in listOf(CLOSE_LOWER, CLOSE_UPPER)) if (at in place - 0.10f..place + 0.20f) act.swing = (at - place + 0.10f) / 0.30f
        act.block = at >= TURN_FROM
        act.item = when {
            at < OUT_FROM + 0.30f -> pickaxes[(at * 9f).toInt() % pickaxes.size]
            at >= TURN_FROM && at < CLOSE_UPPER -> placed
            else -> null
        }
        val pitch = when {
            at < UPPER + 0.35f -> 0f
            mining -> 0.55f * ease(at, UPPER + 0.35f, UPPER + 0.60f)
            at < TURN_TO -> 0.55f * (1f - ease(at, LOWER, LOWER + 0.35f))
            at < BACK_FROM -> 0.60f * (1f - ease(at, CLOSE_LOWER, CLOSE_LOWER + 0.30f))
            else -> 0f
        }
        canvas.save()
        val feet = (h + h * STANDS) / 2f
        canvas.translate(0f, -3f * unit * (1f - out))
        canvas.scale(scale, scale, w / 2f, feet)
        drawModel(canvas, w, h, data, angle, at * 20f, 0f, paint, false, raster, 0f, pitch, act, 0.62f + 0.38f * out)
        canvas.restore()
    }

    /** The cave behind the wall: stone, darker the deeper, and the sides of the hole. */
    private fun inside(canvas: Canvas, open: RectF, hole: RectF, unit: Float) {
        canvas.save()
        canvas.clipRect(open)
        paint.colorFilter = null
        for (row in 0..1) canvas.drawBitmap(stone, null, RectF(hole.left, hole.top + row * 16 * unit, hole.right, hole.top + (row + 1) * 16 * unit), paint)
        val deep = 2f * unit
        fill.color = Color.argb(150, 0, 0, 0)
        canvas.drawRect(open.left, open.top, open.right, open.top + deep, fill)
        fill.color = Color.argb(105, 0, 0, 0)
        canvas.drawRect(open.right - deep, open.top + deep, open.right, open.bottom, fill)
        fill.color = Color.argb(60, 0, 0, 0)
        canvas.drawRect(open.left, open.top + deep, open.left + deep / 2, open.bottom, fill)
        if (open.bottom >= hole.bottom) {
            fill.color = Color.argb(70, 0, 0, 0)
            canvas.drawRect(open.left, hole.bottom - 3f * unit, open.right, hole.bottom, fill)
        }
        canvas.restore()
    }

    private fun crackOn(canvas: Canvas, which: Int, progress: Float, left: Float, top: Float, unit: Float) {
        if (progress <= 0f) return
        val cells = cracks[which]
        val shown = cells.size * ((progress.coerceAtMost(0.99f) * 10).toInt() + 1) / 10
        for (i in 0 until shown) {
            val x = left + cells[i] % 16 * unit
            val y = top + cells[i] / 16 * unit
            fill.color = Color.argb(45, 255, 255, 255)
            canvas.drawRect(x, y + unit, x + unit, y + unit * 1.45f, fill)
        }
        fill.color = Color.argb(165, 0, 0, 0)
        for (i in 0 until shown) {
            val x = left + cells[i] % 16 * unit
            val y = top + cells[i] / 16 * unit
            canvas.drawRect(x, y, x + unit, y + unit, fill)
        }
    }

    /** A block that was just put back: it jumps into its place, and then it is the wallpaper again. */
    private fun pop(canvas: Canvas, row: Int, left: Float, top: Float, unit: Float, since: Float) {
        if (since > 0.16f || face == null) return
        val grow = 0.55f + 0.45f * (since / 0.16f)
        val side = 16f * unit
        val gap = side * (1f - grow) / 2f
        fill.color = Color.argb(200, 0, 0, 0)
        canvas.drawRect(left, top, left + side, top + side, fill)
        paint.colorFilter = null
        canvas.drawBitmap(face, Rect(0, row, 32, row + 32), RectF(left + gap, top + gap, left + side - gap, top + side - gap), paint)
    }

    private fun burst(left: Float, top: Float, unit: Float, at: Float, row: Int) {
        broken++
        val random = Random(broken * 77L)
        repeat(34) {
            val x = random.nextFloat()
            val y = random.nextFloat()
            val color = colors[(row + (y * 31).toInt()) * 32 + (x * 31).toInt()]
            val dim = 0.62f + random.nextFloat() * 0.25f
            bits += Bit(
                left + x * 16f * unit, top + y * 16f * unit, (x - 0.5f) * 42f * unit + (random.nextFloat() - 0.5f) * 14f * unit, -(12f + random.nextFloat() * 34f) * unit,
                (1f + random.nextFloat() * 1.4f) * unit,
                Color.rgb((Color.red(color) * dim).toInt(), (Color.green(color) * dim).toInt(), (Color.blue(color) * dim).toInt()), at, 0.55f + random.nextFloat() * 0.60f,
            )
        }
    }

    private var flown = 0f

    private fun fly(canvas: Canvas, unit: Float, at: Float, h: Float) {
        val dt = (at - flown).coerceIn(0f, 0.1f)
        flown = at
        bits.removeAll { at - it.born > it.life }
        for (bit in bits) {
            bit.vy += 150f * unit * dt
            bit.x += bit.vx * dt
            bit.y = min(bit.y + bit.vy * dt, h * 1.02f)
            fill.color = bit.color
            canvas.drawRect(bit.x, bit.y, bit.x + bit.size, bit.y + bit.size, fill)
        }
    }

    companion object {
        /** When each thing happens, in seconds. */
        private const val SWING = 0.30f
        private const val UPPER = 1.45f
        private const val LOWER_FROM = 1.95f
        private const val LOWER = 3.10f
        private const val OUT_FROM = 3.35f
        private const val OUT_TO = 4.10f
        private const val TURN_FROM = 4.15f
        private const val TURN_TO = 4.55f
        private const val CLOSE_LOWER = 4.80f
        private const val CLOSE_UPPER = 5.25f
        private const val BACK_FROM = 5.50f
        private const val BACK_TO = 6.00f
        const val LENGTH = 6.05f
        /** Where the player looks in the end: a little to the right. */
        const val LOOKS = -25f

        /** Where the two blocks are in the player's [area]. */
        fun wall(area: Rect): Rect {
            val h = area.height()
            val unit = h * STANDS / 32f
            val feet = area.top + (h + h * STANDS) / 2f
            val middle = area.exactCenterX()
            return Rect((middle - 8f * unit).toInt(), (feet - 32f * unit).toInt(), (middle + 8f * unit).toInt(), feet.toInt())
        }

        /** A pickaxe seen from its side with a light that goes over it, one of six pictures of it. */
        private fun pickaxe(turn: Int): Bitmap {
            val rows = listOf(
                "................", ".....hhhhh......", "....hHHHHHhh....", ".....ddddHHHh...", ".........dHHh...", "........sSdHHh..", ".......sSs.dHh..", "......sSs..dHh..",
                ".....sSs...dHh..", "....sSs....dHh..", "...sSs......dd..", "..sSs...........", ".sSs............", ".ss.............", "................", "................",
            )
            val out = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            rows.forEachIndexed { y, row ->
                row.forEachIndexed { x, c ->
                    val base = when (c) {
                        'h' -> 0xFF1B4F63.toInt()
                        'H' -> 0xFF63D8DB.toInt()
                        'd' -> 0xFF2F8FA3.toInt()
                        's' -> 0xFF3B2A17.toInt()
                        'S' -> 0xFF7A5A33.toInt()
                        else -> return@forEachIndexed
                    }
                    val shine = (0.5f + 0.5f * cos((x + y - turn * 4) * PI.toFloat() / 6f)) * 0.55f
                    fun mix(a: Int, b: Int) = (a + (b - a) * shine).toInt()
                    out.setPixel(x, y, Color.rgb(mix(Color.red(base), 0x9A), mix(Color.green(base), 0x4C), mix(Color.blue(base), 0xF0)))
                }
            }
            return out
        }

        private fun stone(): Bitmap {
            val random = Random(16)
            val out = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            var shade = 74
            for (y in 0 until 16) for (x in 0 until 16) {
                if (random.nextInt(3) == 0) shade = 66 + random.nextInt(5) * 5
                out.setPixel(x, y, Color.rgb(shade, shade, shade + 3))
            }
            return out
        }

        /** The cells of a 16 by 16 block that crack, in the order they do: branches that grow from its middle. */
        private fun crack(seed: Long): IntArray {
            val random = Random(seed)
            val out = LinkedHashSet<Int>()
            class Tip(var x: Float, var y: Float, var way: Float)
            val tips = MutableList(5) { Tip(8f, 7.5f, (it * 72 + random.nextInt(40)) * PI.toFloat() / 180f) }
            repeat(60) { step ->
                for (tip in tips.toList()) {
                    tip.way += (random.nextFloat() - 0.5f) * 1.3f
                    tip.x += cos(tip.way)
                    tip.y += kotlin.math.sin(tip.way)
                    if (tip.x < 0f || tip.x >= 16f || tip.y < 0f || tip.y >= 16f) {
                        tips -= tip
                        continue
                    }
                    out += tip.y.toInt() * 16 + tip.x.toInt()
                    if (step % 4 == 3 && tips.size < 11) tips += Tip(tip.x, tip.y, tip.way + if (random.nextBoolean()) 1.2f else -1.2f)
                }
            }
            return out.toIntArray().copyOf(max(1, min(out.size, 86)))
        }
    }
}
