package com.wanderstest3.pojarush.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.SkinData
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class SkinAction(val label: Int) {
    Idle(R.string.skin_action_idle),
    Walk(R.string.skin_action_walk),
    Run(R.string.skin_action_run),
    Crouch(R.string.skin_action_crouch),
    Jump(R.string.skin_action_jump),
    Wave(R.string.skin_action_wave),
}

@Composable
fun SkinViewer(
    data: SkinData,
    modifier: Modifier = Modifier,
    headOnly: Boolean = false,
    action: SkinAction = SkinAction.Idle,
    spin: Boolean = true,
    startAngle: Float = 25f,
    headYaw: Float = 0f,
    headPitch: Float = 0f,
) {
    var angle by remember { mutableFloatStateOf(startAngle) }
    var ticks by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
            last = now
            if (!headOnly) ticks += dt * 20f
            if (spin && !dragging) angle = (angle + dt * 37.5f) % 360f
            if (!spin && headOnly) break
        }
    }
    val paint = remember { Paint().apply { isFilterBitmap = false; isAntiAlias = false } }
    val raster = remember { Raster() }
    Canvas(
        modifier = modifier.pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragStart = { dragging = true },
                onDragEnd = { dragging = false },
                onDragCancel = { dragging = false },
            ) { change, dx ->
                change.consume()
                angle = (angle - dx * 0.6f) % 360f
            }
        }
    ) {
        val a = angle
        val t = ticks
        drawIntoCanvas { c -> drawModel(c.nativeCanvas, size.width, size.height, data, a, t, if (headOnly) SkinAction.Idle else action, paint, headOnly, raster, headYaw, headPitch) }
    }
}

class SkinPainter {
    private val raster = Raster()
    private val paint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }

    fun draw(canvas: android.graphics.Canvas, width: Float, height: Float, data: SkinData, angle: Float, ticks: Float) {
        drawModel(canvas, width, height, data, angle, ticks, SkinAction.Idle, paint, false, raster)
    }
}

private class Texels(bitmap: Bitmap) {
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

private fun texelsOf(b: Bitmap): Texels = synchronized(texelCache) { texelCache.getOrPut(b) { Texels(b) } }

private const val PPU = 6
private const val HALF_SPAN = 16f
private const val ABOVE = 6f
private const val ROWS = 42

private class Raster {
    val width = (HALF_SPAN * 2 * PPU).toInt()
    val height = ROWS * PPU
    val color = IntArray(width * height)
    val depth = FloatArray(width * height)
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
}

private class Part(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f, var xRot: Float = 0f, var zRot: Float = 0f, var yRot: Float = 0f)

private class View(angle: Float, pitch: Float) {
    private val cs = cos(Math.toRadians(angle.toDouble())).toFloat()
    private val sn = sin(Math.toRadians(angle.toDouble())).toFloat()
    private val cp = cos(pitch)
    private val sp = sin(pitch)
    val out = FloatArray(3)

    fun project(x: Float, y: Float, z: Float) {
        val sx = x * cs + z * sn
        val toward = x * sn - z * cs
        out[0] = (sx + HALF_SPAN) * PPU
        out[1] = (y * cp + toward * sp + 8f + ABOVE) * PPU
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

private class Rig {
    val head = Part()
    val body = Part()
    val rightArm = Part()
    val leftArm = Part()
    val rightLeg = Part()
    val leftLeg = Part()
    val cape = Part()
    var lift = 0f
}

private fun pose(rig: Rig, action: SkinAction, ticks: Float, slim: Boolean) {
    val armY = if (slim) 2.5f else 2f
    rig.head.apply { x = 0f; y = 0f; z = 0f; xRot = 0f; zRot = 0f; yRot = 0f }
    rig.body.apply { x = 0f; y = 0f; z = 0f; xRot = 0f; zRot = 0f }
    rig.rightArm.apply { x = -5f; y = armY; z = 0f; xRot = 0f; zRot = 0f }
    rig.leftArm.apply { x = 5f; y = armY; z = 0f; xRot = 0f; zRot = 0f }
    rig.rightLeg.apply { x = -1.9f; y = 12f; z = 0f; xRot = 0f; zRot = 0f }
    rig.leftLeg.apply { x = 1.9f; y = 12f; z = 0f; xRot = 0f; zRot = 0f }
    rig.cape.apply { x = 0f; y = 0f; z = 2f; xRot = 0.1f; zRot = 0f }
    rig.lift = 0f
    val (amount, speed) = when (action) {
        SkinAction.Walk -> 0.7f to 0.7f
        SkinAction.Run -> 1f to 1.1f
        SkinAction.Crouch -> 0.35f to 0.35f
        else -> 0f to 0f
    }
    val swing = ticks * speed * 0.6662f
    rig.rightArm.xRot = cos(swing + PI.toFloat()) * amount
    rig.leftArm.xRot = cos(swing) * amount
    rig.rightLeg.xRot = cos(swing) * 1.4f * amount
    rig.leftLeg.xRot = cos(swing + PI.toFloat()) * 1.4f * amount
    rig.cape.xRot = 0.1f + amount * 0.6f + sin(swing * 2f) * 0.05f * amount
    val bob = cos(ticks * 0.09f) * 0.05f + 0.05f
    rig.rightArm.zRot += bob
    rig.leftArm.zRot -= bob
    rig.rightArm.xRot += sin(ticks * 0.067f) * 0.05f
    rig.leftArm.xRot -= sin(ticks * 0.067f) * 0.05f
    when (action) {
        SkinAction.Crouch -> {
            rig.body.xRot = 0.5f
            rig.body.y = 3.2f
            rig.head.y = 4.2f
            rig.rightArm.xRot += 0.4f
            rig.leftArm.xRot += 0.4f
            rig.rightArm.y = 5.2f
            rig.leftArm.y = 5.2f
            rig.rightLeg.z = 4f
            rig.leftLeg.z = 4f
            rig.rightLeg.y = 12.2f
            rig.leftLeg.y = 12.2f
            rig.cape.y = 3.2f
            rig.cape.xRot += 0.5f
        }
        SkinAction.Jump -> {
            val phase = (ticks % 16f) / 16f
            val air = if (phase < 0.6f) sin(phase / 0.6f * PI.toFloat()) else 0f
            rig.lift = -5f * air
            rig.rightArm.zRot += 0.35f * air
            rig.leftArm.zRot -= 0.35f * air
            rig.rightLeg.xRot = -0.25f * air
            rig.leftLeg.xRot = 0.25f * air
            rig.cape.xRot += 0.4f * air
        }
        SkinAction.Wave -> {
            rig.rightArm.xRot = -2.7f
            rig.rightArm.zRot = -0.25f + sin(ticks * 0.45f) * 0.4f
            rig.head.zRot = sin(ticks * 0.45f) * 0.04f
        }
        else -> Unit
    }
    for (p in listOf(rig.head, rig.body, rig.rightArm, rig.leftArm, rig.rightLeg, rig.leftLeg, rig.cape)) p.y += rig.lift
}

private val rigs = java.util.WeakHashMap<Raster, Rig>()

private fun drawModel(
    canvas: android.graphics.Canvas, w: Float, h: Float, data: SkinData, angle: Float, ticks: Float,
    action: SkinAction, paint: Paint, headOnly: Boolean, r: Raster,
    headYaw: Float = 0f, headPitch: Float = 0f,
) {
    val skin = data.skin ?: return
    java.util.Arrays.fill(r.color, 0)
    java.util.Arrays.fill(r.depth, Float.NEGATIVE_INFINITY)
    val view = View(angle, if (headOnly) 0f else 0.14f)
    val p = Painter(r, view)
    val tex = texelsOf(skin)
    val full = skin.height == skin.width
    val armW = if (data.slim) 3f else 4f
    val rig = synchronized(rigs) { rigs.getOrPut(r) { Rig() } }
    pose(rig, action, ticks, data.slim)
    rig.head.xRot += headPitch
    rig.head.yRot += headYaw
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
    layer(blend = true, inf = 0.25f, overlay = true)
    r.bitmap.setPixels(r.color, 0, r.width, 0, 0, r.width, r.height)
    paint.isFilterBitmap = false
    if (headOnly) {
        val srcLeft = ((HALF_SPAN - 6.5f) * PPU).toInt()
        val srcRight = ((HALF_SPAN + 6.5f) * PPU).toInt()
        val srcTop = ((ABOVE - 0.5f) * PPU).toInt()
        val srcBottom = ((ABOVE + 8.5f) * PPU).toInt()
        val headScale = min(w / (srcRight - srcLeft), h / (srcBottom - srcTop))
        val headW = (srcRight - srcLeft) * headScale
        val headH = (srcBottom - srcTop) * headScale
        val headLeft = (w - headW) / 2f
        val headTop = (h - headH) / 2f
        canvas.drawBitmap(r.bitmap, android.graphics.Rect(srcLeft, srcTop, srcRight, srcBottom), RectF(headLeft, headTop, headLeft + headW, headTop + headH), paint)
        return
    }
    val scale = h * 0.82f / (32f * PPU)
    val dw = r.width * scale
    val dh = r.height * scale
    val left = (w - dw) / 2f
    val modelTop = (h - 32f * PPU * scale) / 2f
    val top = modelTop - ABOVE * PPU * scale
    canvas.drawBitmap(r.bitmap, null, RectF(left, top, left + dw, top + dh), paint)
}
