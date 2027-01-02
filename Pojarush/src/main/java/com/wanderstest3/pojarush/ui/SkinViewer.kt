package com.wanderstest3.pojarush.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import com.wanderstest3.pojarush.SkinData
import com.wanderstest3.pojarush.Ticks
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The skin in 3D, drawn in software at a low resolution and few times a second, so that it looks like the game's
 * own pixels and costs little. A drag turns it; with [crouches], it crouches for as long as it is held. */
@Composable
fun SkinViewer(
    data: SkinData,
    modifier: Modifier = Modifier,
    headOnly: Boolean = false,
    spin: Boolean = true,
    crouches: Boolean = false,
    startAngle: Float = 25f,
    headYaw: Float = 0f,
    headPitch: () -> Float = { 0f },
    pixels: Int = PPU,
    smooth: Boolean = false,
    light: Float = 1f,
    /** Where it turns to by itself, until somebody turns it. */
    restAngle: Float? = null,
) {
    var angle by remember { mutableFloatStateOf(startAngle) }
    var ticks by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    var nod by remember { mutableFloatStateOf(headPitch()) }
    val aim by rememberUpdatedState(headPitch)
    // What a drag turned it by since the last picture.
    val turned = remember { floatArrayOf(0f) }
    val crouch = remember { floatArrayOf(0f) }
    val shown by rememberUpdatedState(data)
    val yaw by rememberUpdatedState(headYaw)
    val rest by rememberUpdatedState(restAngle)
    val paint = remember { Paint().apply { isFilterBitmap = false; isAntiAlias = false } }
    /** The picture on the screen. The next one is drawn meanwhile, away from what draws the launcher. */
    var picture by remember { mutableStateOf<Raster?>(null) }
    LaunchedEffect(headOnly, spin, pixels) {
        var last = withFrameNanos { it }
        // Two that wait: the last one may still be on its way to the screen.
        val spare = ArrayDeque<Raster>()
        var free = false

        while (true) {
            if (headOnly && !spin) snapshotFlow { held }.first { it }
            if (!smooth) delay(Ticks.wait(Ticks.SKIN))
            // No frame comes while the launcher isn't on the screen, and it waits here.
            val now = withFrameNanos { it }
            if (smooth && now - last < SkinPace.gap) continue
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.2f)
            last = now
            if (!headOnly) ticks += dt * 20f
            // In as few pictures as the rest of it: crouching isn't any smoother than walking around is.
            val bend = if (smooth) dt * CROUCH_STEP * 1000f / Ticks.SKIN else CROUCH_STEP
            crouch[0] = (crouch[0] + if (held && crouches) bend else -bend).coerceIn(0f, 1f)
            angle = (angle + turned[0] + if (spin && !held) dt * 37.5f else 0f) % 360f
            if (turned[0] != 0f) free = true
            turned[0] = 0f
            if (!free) rest?.let { angle += (it - angle) * (1f - kotlin.math.exp(-dt * 7f)) }
            nod += (aim() - nod) * if (smooth) 1f - kotlin.math.exp(-dt * 8f) else 0.4f
            val wanted = if (smooth) min(pixels, SkinPace.pixels) else pixels
            val onto = (if (spare.size > 1) spare.removeFirst() else null)?.takeIf { it.ppu == wanted } ?: Raster(wanted)
            val at = angle
            val tick = ticks
            val low = crouch[0]
            val look = nod
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val begun = System.nanoTime()
                paintModel(shown, at, tick, low, headOnly, onto, yaw, look)
                if (smooth) SkinPace.took(System.nanoTime() - begun)
            }
            picture?.let(spare::addLast)
            picture = onto
        }
    }
    Canvas(
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                held = true
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val dx = change.positionChange().x
                        if (dx != 0f) {
                            change.consume()
                            turned[0] -= dx * 0.6f
                        }
                    }
                } finally {
                    held = false
                }
            }
        }
    ) {
        picture?.let { now -> drawIntoCanvas { c -> showModel(c.nativeCanvas, size.width, size.height, paint, headOnly, now, light) } }
    }
}

/** How well this phone draws the player: with bigger pixels, and then fewer pictures, where a picture takes too long. */
private object SkinPace {
    @Volatile var pixels = PPU
        private set
    @Volatile var gap = SMOOTH_GAP
        private set
    private var usual = 0f
    private var seen = 0

    @Synchronized
    fun took(nanos: Long) {
        // The first ones are slow everywhere: the code isn't compiled yet.
        if (++seen < 90) return
        val ms = nanos / 1_000_000f
        usual = if (usual == 0f) ms else usual * 0.95f + ms * 0.05f
        if (seen < 180 || usual < 11f) return
        if (pixels > 3) pixels-- else gap = SMOOTH_GAP * 2
        usual = 0f
        seen = 89
    }
}

/** A cape by itself, going round. */
@Composable
fun CapeViewer(cape: Bitmap, modifier: Modifier = Modifier) {
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) {
            delay(Ticks.wait(Ticks.SKIN))
            val now = withFrameNanos { it }
            angle = (angle + ((now - last) / 1_000_000_000f).coerceIn(0f, 0.2f) * 50f) % 360f
            last = now
        }
    }
    val paint = remember { Paint().apply { isFilterBitmap = false; isAntiAlias = false } }
    val raster = remember { Raster(6, span = 7f, above = -5f, below = -7f) }
    Canvas(modifier) {
        val at = angle
        drawIntoCanvas { c ->
            java.util.Arrays.fill(raster.color, 0)
            java.util.Arrays.fill(raster.depth, Float.NEGATIVE_INFINITY)
            val painter = Painter(raster, View(at, 0.10f, raster))
            painter.tex = texelsOf(cape)
            painter.k = cape.width / 64f
            painter.part = Part()
            painter.box(-5f, 0f, -0.5f, 10f, 16f, 1f, 0f, 0f, 0f)
            raster.bitmap.setPixels(raster.color, 0, raster.width, 0, 0, raster.width, raster.height)
            val scale = min(size.width / raster.width, size.height / raster.height)
            val wide = raster.width * scale
            val tall = raster.height * scale
            val left = (size.width - wide) / 2f
            val top = (size.height - tall) / 2f
            c.nativeCanvas.drawBitmap(raster.bitmap, null, RectF(left, top, left + wide, top + tall), paint)
        }
    }
}

class SkinPainter {
    private val raster = Raster(PPU)
    private val paint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }

    fun draw(canvas: android.graphics.Canvas, width: Float, height: Float, data: SkinData, angle: Float, ticks: Float) {
        drawModel(canvas, width, height, data, angle, ticks, 0f, paint, false, raster)
    }
}

internal class Texels(bitmap: Bitmap) {
    val w = bitmap.width
    val h = bitmap.height
    val px = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
    val legacyHatHidden: Boolean = h * 2 == w && run {
        val k = w / 64
        for (y in 0 until 16 * k) for (x in 32 * k until 64 * k) {
            if (px[y * w + x] ushr 24 < 128) return@run false
        }
        true
    }
}

private val texelCache = java.util.WeakHashMap<Bitmap, Texels>()

internal fun texelsOf(b: Bitmap): Texels = synchronized(texelCache) { texelCache.getOrPut(b) { Texels(b) } }

/** Down in two pictures, and up in two. */
private const val CROUCH_STEP = 0.5f

private const val PPU = 6

private const val SMOOTH_GAP = 15_500_000L

/** The picture a skin is drawn into, [ppu] pixels for each of the skin's own: [span] of them on each side of the
 * player, [above] over the head and [below] under the feet. */
internal class Raster(val ppu: Int, val span: Float = 16f, val above: Float = 6f, below: Float = 4f) {
    val width = (span * 2 * ppu).toInt()
    val height = ((above + 32f + below) * ppu).toInt()
    val color = IntArray(width * height)
    val depth = FloatArray(width * height)
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
}

internal class Part(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f, var xRot: Float = 0f, var zRot: Float = 0f, var yRot: Float = 0f)

private class View(angle: Float, pitch: Float, private val r: Raster) {
    private val ppu = r.ppu
    private val cs = cos(Math.toRadians(angle.toDouble())).toFloat()
    private val sn = sin(Math.toRadians(angle.toDouble())).toFloat()
    private val cp = cos(pitch)
    private val sp = sin(pitch)
    val out = FloatArray(3)

    fun project(x: Float, y: Float, z: Float) {
        val sx = x * cs + z * sn
        val toward = x * sn - z * cs
        out[0] = (sx + r.span) * ppu
        out[1] = (y * cp + toward * sp + 8f + r.above) * ppu
        out[2] = toward * cp - y * sp
    }
}

private fun over(src: Int, dst: Int): Int {
    val sa = (src ushr 24) / 255f
    val da = (dst ushr 24) / 255f
    val oa = sa + da * (1f - sa)
    if (oa <= 0f) return 0
    fun ch(shift: Int): Int {
        val s = (src shr shift) and 0xFF
        val d = (dst shr shift) and 0xFF
        return ((s * sa + d * da * (1f - sa)) / oa).toInt().coerceIn(0, 255)
    }
    return ((oa * 255f).toInt().coerceIn(0, 255) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

private class Painter(val r: Raster, val view: View) {
    private val sx = FloatArray(4)
    private val sy = FloatArray(4)
    private val sd = FloatArray(4)
    private val su = FloatArray(4)
    private val sv = FloatArray(4)
    private val local = FloatArray(3)

    lateinit var tex: Texels
    var k = 1f
    var blend = false
    var flipped = false
    var part = Part()

    private fun place(x: Float, y: Float, z: Float, i: Int) {
        var px = if (flipped) -x else x
        var py = y
        var pz = if (flipped) -z else z
        val cx = cos(part.xRot)
        val sxr = sin(part.xRot)
        val y1 = py * cx - pz * sxr
        val z1 = py * sxr + pz * cx
        py = y1
        pz = z1
        if (part.yRot != 0f) {
            val cy = cos(part.yRot)
            val sy = sin(part.yRot)
            val x1 = px * cy + pz * sy
            val z2 = -px * sy + pz * cy
            px = x1
            pz = z2
        }
        val cz = cos(part.zRot)
        val szr = sin(part.zRot)
        val x2 = px * cz - py * szr
        val y2 = px * szr + py * cz
        px = x2
        py = y2
        local[0] = px + part.x
        local[1] = py + part.y
        local[2] = pz + part.z
        view.project(local[0], local[1], local[2])
        sx[i] = view.out[0]
        sy[i] = view.out[1]
        sd[i] = view.out[2]
    }

    fun box(x0: Float, y0: Float, z0: Float, w: Float, h: Float, d: Float, u: Float, v: Float, inf: Float) {
        val ax = x0 - inf
        val ay = y0 - inf
        val az = z0 - inf
        val bx = x0 + w + inf
        val by = y0 + h + inf
        val bz = z0 + d + inf
        quad(ax, ay, az, bx, ay, az, bx, by, az, ax, by, az, u + d, v + d, u + d + w, v + d + h)
        quad(bx, ay, bz, ax, ay, bz, ax, by, bz, bx, by, bz, u + 2 * d + w, v + d, u + 2 * d + 2 * w, v + d + h)
        quad(ax, ay, bz, ax, ay, az, ax, by, az, ax, by, bz, u, v + d, u + d, v + d + h)
        quad(bx, ay, az, bx, ay, bz, bx, by, bz, bx, by, az, u + d + w, v + d, u + 2 * d + w, v + d + h)
        quad(ax, ay, bz, bx, ay, bz, bx, ay, az, ax, ay, az, u + d, v, u + d + w, v + d)
        quad(ax, by, az, bx, by, az, bx, by, bz, ax, by, bz, u + d + w, v, u + d + 2 * w, v + d)
    }

    /** A tool's picture, as thick as one of its pixels, with the bottom left of it in the hand. */
    fun tool(x: Float, y: Float, z: Float, size: Float) {
        for (row in 0 until tex.h) for (column in 0 until tex.w) {
            if (tex.px[row * tex.w + column] ushr 24 < 128) continue
            val u = column.toFloat()
            val v = row.toFloat()
            face(x - 0.5f, y - (tex.h - 1 - row - 2) * size, z - (column - 2) * size, 1f, size, size, u, v)
        }
    }

    /** A thing that isn't a tool, as the game puts it in the hand (item/generated's place in the third person): lying flat, its top to the front. */
    fun flat() {
        val size = 0.55f
        for (row in 0 until tex.h) for (column in 0 until tex.w) {
            if (tex.px[row * tex.w + column] ushr 24 < 128) continue
            face(-(column + 1 - 8) * size - 1f, 9f - size / 2f, -(8 - row) * size - 5f, size, size, size, column.toFloat(), row.toFloat())
        }
    }

    /** A box whose every side is the one pixel at [u], [v]. */
    private fun face(x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, u: Float, v: Float) {
        val bx = x + w
        val by = y + h
        val bz = z + d
        quad(x, y, z, bx, y, z, bx, by, z, x, by, z, u, v, u + 1, v + 1)
        quad(bx, y, bz, x, y, bz, x, by, bz, bx, by, bz, u, v, u + 1, v + 1)
        quad(x, y, bz, x, y, z, x, by, z, x, by, bz, u, v, u + 1, v + 1)
        quad(bx, y, z, bx, y, bz, bx, by, bz, bx, by, z, u, v, u + 1, v + 1)
        quad(x, y, bz, bx, y, bz, bx, y, z, x, y, z, u, v, u + 1, v + 1)
        quad(x, by, z, bx, by, z, bx, by, bz, x, by, bz, u, v, u + 1, v + 1)
    }

    /** A block with the whole picture on every side. */
    fun block(x: Float, y: Float, z: Float, size: Float) {
        val bx = x + size
        val by = y + size
        val bz = z + size
        val u = tex.w.toFloat()
        val v = tex.h.toFloat()
        quad(x, y, z, bx, y, z, bx, by, z, x, by, z, 0f, 0f, u, v)
        quad(bx, y, bz, x, y, bz, x, by, bz, bx, by, bz, 0f, 0f, u, v)
        quad(x, y, bz, x, y, z, x, by, z, x, by, bz, 0f, 0f, u, v)
        quad(bx, y, z, bx, y, bz, bx, by, bz, bx, by, z, 0f, 0f, u, v)
        quad(x, y, bz, bx, y, bz, bx, y, z, x, y, z, 0f, 0f, u, v)
        quad(x, by, z, bx, by, z, bx, by, bz, x, by, bz, 0f, 0f, u, v)
    }

    private fun quad(
        x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float, x3: Float, y3: Float, z3: Float,
        ul: Float, vt: Float, ur: Float, vb: Float,
    ) {
        place(x0, y0, z0, 0)
        place(x1, y1, z1, 1)
        place(x2, y2, z2, 2)
        place(x3, y3, z3, 3)
        val area = (sx[1] - sx[0]) * (sy[2] - sy[0]) - (sy[1] - sy[0]) * (sx[2] - sx[0])
        if (area <= 0f && !blend) return
        su[0] = ul; sv[0] = vt
        su[1] = ur; sv[1] = vt
        su[2] = ur; sv[2] = vb
        su[3] = ul; sv[3] = vb
        val uMin = min(ul, ur) * k
        val uMax = max(ul, ur) * k - 0.001f
        val vMin = min(vt, vb) * k
        val vMax = max(vt, vb) * k - 0.001f
        triangle(0, 1, 2, uMin, uMax, vMin, vMax)
        triangle(0, 2, 3, uMin, uMax, vMin, vMax)
    }

    private fun triangle(a: Int, b: Int, c: Int, uMin: Float, uMax: Float, vMin: Float, vMax: Float) {
        val area = (sx[b] - sx[a]) * (sy[c] - sy[a]) - (sy[b] - sy[a]) * (sx[c] - sx[a])
        if (kotlin.math.abs(area) < 1e-4f) return
        val c0 = kotlin.math.floor(min(sx[a], min(sx[b], sx[c]))).toInt().coerceAtLeast(0)
        val c1 = kotlin.math.ceil(max(sx[a], max(sx[b], sx[c]))).toInt().coerceAtMost(r.width - 1)
        val r0 = kotlin.math.floor(min(sy[a], min(sy[b], sy[c]))).toInt().coerceAtLeast(0)
        val r1 = kotlin.math.ceil(max(sy[a], max(sy[b], sy[c]))).toInt().coerceAtMost(r.height - 1)
        val inv = 1f / area
        val eps = -1e-4f
        for (row in r0..r1) {
            val py = row + 0.5f
            for (col in c0..c1) {
                val px = col + 0.5f
                val wa = ((sx[b] - px) * (sy[c] - py) - (sy[b] - py) * (sx[c] - px)) * inv
                val wb = ((sx[c] - px) * (sy[a] - py) - (sy[c] - py) * (sx[a] - px)) * inv
                val wc = 1f - wa - wb
                if (wa < eps || wb < eps || wc < eps) continue
                val d = wa * sd[a] + wb * sd[b] + wc * sd[c]
                val i = row * r.width + col
                if (d <= r.depth[i]) continue
                val uu = ((wa * su[a] + wb * su[b] + wc * su[c]) * k).coerceIn(uMin, uMax).toInt().coerceIn(0, tex.w - 1)
                val vv = ((wa * sv[a] + wb * sv[b] + wc * sv[c]) * k).coerceIn(vMin, vMax).toInt().coerceIn(0, tex.h - 1)
                val texel = tex.px[vv * tex.w + uu]
                if (!blend) {
                    r.color[i] = texel or (0xFF shl 24)
                    r.depth[i] = d
                    continue
                }
                val alpha = texel ushr 24
                if (alpha == 0) continue
                if (alpha == 255) {
                    r.color[i] = texel
                    r.depth[i] = d
                } else {
                    r.color[i] = over(texel, r.color[i])
                }
            }
        }
    }
}

/** How much of the height it is given a player takes, from the head to the feet. */
internal const val STANDS = 0.82f

private class Rig {
    val head = Part()
    val body = Part()
    val rightArm = Part()
    val leftArm = Part()
    val rightLeg = Part()
    val leftLeg = Part()
    val cape = Part()
}

/** The idle pose, going into the game's crouching one as [crouch] goes from 0 to 1. */
private fun pose(rig: Rig, crouch: Float, ticks: Float, slim: Boolean) {
    val armY = if (slim) 2.5f else 2f
    val bob = cos(ticks * 0.09f) * 0.05f + 0.05f
    val sway = sin(ticks * 0.067f) * 0.05f
    rig.head.apply { x = 0f; y = 4.2f * crouch; z = 0f; xRot = 0f; zRot = 0f; yRot = 0f }
    rig.body.apply { x = 0f; y = 3.2f * crouch; z = 0f; xRot = 0.5f * crouch; zRot = 0f; yRot = 0f }
    rig.rightArm.apply { x = -5f; y = armY + 3.2f * crouch; z = 0f; xRot = sway + 0.4f * crouch; zRot = bob; yRot = 0f }
    rig.leftArm.apply { x = 5f; y = armY + 3.2f * crouch; z = 0f; xRot = -sway + 0.4f * crouch; zRot = -bob; yRot = 0f }
    rig.rightLeg.apply { x = -1.9f; y = 12f + 0.2f * crouch; z = 4f * crouch; xRot = 0f; zRot = 0f }
    rig.leftLeg.apply { x = 1.9f; y = 12f + 0.2f * crouch; z = 4f * crouch; xRot = 0f; zRot = 0f }
    rig.cape.apply { x = 0f; y = 3.2f * crouch; z = 2f; xRot = 0.1f + 0.5f * crouch; zRot = 0f }
}

/** What the player does besides standing: the game's own arm swing and steps. */
internal class Act {
    /** How far the arm's swing is, from 0 to 1, or less than 0 without any. */
    var swing = -1f
    /** The steps walked and how wide they are, from 0 to 1. */
    var steps = 0f
    var stride = 0f
    /** What is in the right hand: a picture, held as a tool, as a block or as anything else. */
    var item: Texels? = null
    var block = false
    var flat = false
    /** How far the air lifts the cape, in radians. */
    var cape = 0f
}

private fun act(rig: Rig, act: Act) {
    val step = cos(act.steps * 0.6662f) * 1.4f * act.stride
    rig.rightLeg.xRot = step
    rig.leftLeg.xRot = -step
    rig.rightArm.xRot -= step * 0.7f
    rig.leftArm.xRot += step * 0.7f
    rig.cape.xRot += act.cape
    if (act.item != null) rig.rightArm.xRot = rig.rightArm.xRot * 0.5f - 0.314f
    if (act.swing < 0f) return
    val turn = sin(kotlin.math.sqrt(act.swing) * 6.2832f) * 0.2f
    rig.body.yRot = turn
    rig.rightArm.z = sin(turn) * 5f
    rig.rightArm.x = -cos(turn) * 5f
    rig.leftArm.z = -sin(turn) * 5f
    rig.leftArm.x = cos(turn) * 5f
    rig.rightArm.yRot = turn
    rig.leftArm.yRot = turn
    rig.leftArm.xRot += turn
    val rest = 1f - act.swing
    val down = sin((1f - rest * rest * rest * rest) * 3.1416f)
    rig.rightArm.xRot -= down * 1.2f + sin(act.swing * 3.1416f) * -(rig.head.xRot - 0.7f) * 0.75f
    rig.rightArm.yRot += turn * 2f
    rig.rightArm.zRot += sin(act.swing * 3.1416f) * -0.4f
}

private val rigs = java.util.WeakHashMap<Raster, Rig>()

/** Draws the player [w] by [h] large. With [act], doing that. [light] is less than 1 in the dark. */
internal fun drawModel(
    canvas: android.graphics.Canvas, w: Float, h: Float, data: SkinData, angle: Float, ticks: Float,
    crouch: Float, paint: Paint, headOnly: Boolean, r: Raster,
    headYaw: Float = 0f, headPitch: Float = 0f, act: Act? = null, light: Float = 1f,
) {
    if (data.skin == null) return
    paintModel(data, angle, ticks, crouch, headOnly, r, headYaw, headPitch, act)
    showModel(canvas, w, h, paint, headOnly, r, light)
}

/** Makes the picture of the player in [r]. */
internal fun paintModel(
    data: SkinData, angle: Float, ticks: Float, crouch: Float, headOnly: Boolean, r: Raster,
    headYaw: Float = 0f, headPitch: Float = 0f, act: Act? = null,
) {
    java.util.Arrays.fill(r.color, 0)
    java.util.Arrays.fill(r.depth, Float.NEGATIVE_INFINITY)
    val skin = data.skin ?: return
    val view = View(angle, if (headOnly) 0f else 0.14f, r)
    val p = Painter(r, view)
    val tex = texelsOf(skin)
    val full = skin.height == skin.width
    val armW = if (data.slim) 3f else 4f
    val rig = synchronized(rigs) { rigs.getOrPut(r) { Rig() } }
    pose(rig, crouch, ticks, data.slim)
    rig.head.xRot += headPitch
    rig.head.yRot += headYaw
    if (act != null) act(rig, act)
    p.tex = tex
    p.k = skin.width / 64f

    fun layer(blend: Boolean, inf: Float, overlay: Boolean) {
        p.blend = blend
        p.part = rig.head
        if (!overlay) p.box(-4f, -8f, -4f, 8f, 8f, 8f, 0f, 0f, 0f)
        else if (!tex.legacyHatHidden) p.box(-4f, -8f, -4f, 8f, 8f, 8f, 32f, 0f, 0.5f)
        if (headOnly) return
        if (overlay && !full) return
        p.part = rig.body
        p.box(-4f, 0f, -2f, 8f, 12f, 4f, 16f, if (overlay) 32f else 16f, inf)
        p.part = rig.rightArm
        p.box(-armW + 1f, -2f, -2f, armW, 12f, 4f, 40f, if (overlay) 32f else 16f, inf)
        p.part = rig.leftArm
        val (lu, lv) = when {
            overlay -> 48f to 48f
            full -> 32f to 48f
            else -> 40f to 16f
        }
        p.box(-1f, -2f, -2f, armW, 12f, 4f, lu, lv, inf)
        p.part = rig.rightLeg
        p.box(-2f, 0f, -2f, 4f, 12f, 4f, 0f, if (overlay) 32f else 16f, inf)
        p.part = rig.leftLeg
        val (gu, gv) = when {
            overlay -> 0f to 48f
            full -> 16f to 48f
            else -> 0f to 16f
        }
        p.box(-2f, 0f, -2f, 4f, 12f, 4f, gu, gv, inf)
    }

    layer(blend = false, inf = 0f, overlay = false)
    val cape = data.cape
    if (cape != null && !headOnly) {
        p.tex = texelsOf(cape)
        p.k = cape.width / 64f
        p.blend = false
        p.flipped = true
        p.part = rig.cape
        p.box(-5f, 0f, -1f, 10f, 16f, 1f, 0f, 0f, 0f)
        p.flipped = false
        p.tex = tex
        p.k = skin.width / 64f
    }
    act?.item?.let { item ->
        p.tex = item
        p.k = 1f
        p.blend = false
        p.part = rig.rightArm
        if (act.block) p.block(-3.5f, 8f, -6f, 5f) else if (act.flat) p.flat() else p.tool(-0.5f, 9.5f, 0f, 0.85f)
        p.tex = tex
        p.k = skin.width / 64f
    }
    layer(blend = true, inf = 0.25f, overlay = true)
    r.bitmap.setPixels(r.color, 0, r.width, 0, 0, r.width, r.height)
}

/** Draws the picture in [r]. */
internal fun showModel(canvas: android.graphics.Canvas, w: Float, h: Float, paint: Paint, headOnly: Boolean, r: Raster, light: Float = 1f) {
    paint.isFilterBitmap = false
    paint.colorFilter = if (light >= 1f) null else android.graphics.LightingColorFilter((255 * light).toInt() * 0x010101, 0)
    if (headOnly) {
        val srcLeft = ((r.span - 6.5f) * r.ppu).toInt()
        val srcRight = ((r.span + 6.5f) * r.ppu).toInt()
        val srcTop = ((r.above - 0.5f) * r.ppu).toInt()
        val srcBottom = ((r.above + 8.5f) * r.ppu).toInt()
        val headScale = min(w / (srcRight - srcLeft), h / (srcBottom - srcTop))
        val headW = (srcRight - srcLeft) * headScale
        val headH = (srcBottom - srcTop) * headScale
        val headLeft = (w - headW) / 2f
        val headTop = (h - headH) / 2f
        canvas.drawBitmap(r.bitmap, android.graphics.Rect(srcLeft, srcTop, srcRight, srcBottom), RectF(headLeft, headTop, headLeft + headW, headTop + headH), paint)
        return
    }
    val scale = h * STANDS / (32f * r.ppu)
    val dw = r.width * scale
    val dh = r.height * scale
    val left = (w - dw) / 2f
    val modelTop = (h - 32f * r.ppu * scale) / 2f
    val top = modelTop - r.above * r.ppu * scale
    canvas.drawBitmap(r.bitmap, null, RectF(left, top, left + dw, top + dh), paint)
}
