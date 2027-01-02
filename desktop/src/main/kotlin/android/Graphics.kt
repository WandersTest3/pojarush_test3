// Android's pictures and the canvas they are drawn on, over Skia, which draws them on a phone too.
@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.graphics

import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.SamplingMode
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.jetbrains.skia.Canvas as SkiaCanvas
import org.jetbrains.skia.Paint as SkiaPaint

object Color {
    const val WHITE = -1
    const val BLACK = 0xFF000000.toInt()
    const val TRANSPARENT = 0
    fun argb(a: Int, r: Int, g: Int, b: Int): Int = (a shl 24) or (r shl 16) or (g shl 8) or b
    fun rgb(r: Int, g: Int, b: Int): Int = argb(255, r, g, b)
    fun alpha(color: Int) = color ushr 24
    fun red(color: Int) = color shr 16 and 0xFF
    fun green(color: Int) = color shr 8 and 0xFF
    fun blue(color: Int) = color and 0xFF
    fun colorToHSV(color: Int, into: FloatArray) {
        java.awt.Color.RGBtoHSB(red(color), green(color), blue(color), into)
        into[0] *= 360f
    }
    fun HSVToColor(hsv: FloatArray): Int = java.awt.Color.HSBtoRGB(hsv[0] / 360f, hsv[1], hsv[2])
    fun parseColor(text: String): Int = text.removePrefix("#").let { if (it.length == 6) 0xFF000000.toInt() or it.toInt(16) else it.toLong(16).toInt() }
}

class Rect(@JvmField var left: Int = 0, @JvmField var top: Int = 0, @JvmField var right: Int = 0, @JvmField var bottom: Int = 0) {
    fun width() = right - left
    fun height() = bottom - top
    fun exactCenterX() = (left + right) / 2f
    fun set(left: Int, top: Int, right: Int, bottom: Int) {
        this.left = left
        this.top = top
        this.right = right
        this.bottom = bottom
    }
}

class RectF(@JvmField var left: Float = 0f, @JvmField var top: Float = 0f, @JvmField var right: Float = 0f, @JvmField var bottom: Float = 0f) {
    fun width() = right - left
    fun height() = bottom - top
    fun centerX() = (left + right) / 2f
    fun centerY() = (top + bottom) / 2f
}

/** A picture's pixels, not multiplied by how much is seen of each. */
class Bitmap private constructor(val width: Int, val height: Int, private val pixels: IntArray, private val alpha: Boolean) {
    enum class Config { ARGB_8888 }
    enum class CompressFormat(internal val skia: EncodedImageFormat) { PNG(EncodedImageFormat.PNG), JPEG(EncodedImageFormat.JPEG), WEBP_LOSSY(EncodedImageFormat.WEBP) }

    var isPremultiplied = true
    private var picture: Image? = null

    fun hasAlpha(): Boolean = alpha
    fun getPixel(x: Int, y: Int): Int = pixels[y * width + x]

    fun setPixel(x: Int, y: Int, color: Int) {
        pixels[y * width + x] = color
        picture = null
    }

    fun getPixels(into: IntArray, offset: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        for (row in 0 until h) System.arraycopy(pixels, (y + row) * width + x, into, offset + row * stride, w)
    }

    fun setPixels(from: IntArray, offset: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        for (row in 0 until h) System.arraycopy(from, offset + row * stride, pixels, (y + row) * width + x, w)
        picture = null
    }

    fun copy(config: Config?, mutable: Boolean) = Bitmap(width, height, pixels.copyOf(), true)
    fun eraseColor(color: Int) {
        pixels.fill(color)
        picture = null
    }

    fun recycle() {}

    fun skia(): Image = picture ?: run {
        val bytes = ByteBuffer.allocate(pixels.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { asIntBuffer().put(pixels) }.array()
        Image.makeRaster(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL), bytes, width * 4).also { picture = it }
    }

    fun compress(format: CompressFormat, quality: Int, out: OutputStream): Boolean {
        val data = (if (format == CompressFormat.JPEG) skia() else skia()).encodeToData(format.skia, quality) ?: return false
        out.write(data.bytes)
        return true
    }

    companion object {
        fun createBitmap(width: Int, height: Int, config: Config?) = Bitmap(width, height, IntArray(width * height), true)

        fun createBitmap(from: Bitmap, x: Int, y: Int, width: Int, height: Int): Bitmap =
            Bitmap(width, height, IntArray(width * height).also { from.getPixels(it, 0, width, x, y, width, height) }, from.alpha)

        fun createBitmap(from: Bitmap, x: Int, y: Int, width: Int, height: Int, matrix: Matrix?, filter: Boolean): Bitmap {
            val part = createBitmap(from, x, y, width, height)
            if (matrix == null) return part
            val corners = listOf(0f to 0f, width.toFloat() to 0f, 0f to height.toFloat(), width.toFloat() to height.toFloat()).map { (a, b) -> matrix.map(a, b) }
            val left = corners.minOf { it.first }
            val top = corners.minOf { it.second }
            return of(Math.round(corners.maxOf { it.first } - left).coerceAtLeast(1), Math.round(corners.maxOf { it.second } - top).coerceAtLeast(1)) { canvas ->
                canvas.translate(-left, -top)
                canvas.concat(matrix.skia())
                canvas.drawImageRect(part.skia(), org.jetbrains.skia.Rect.makeWH(width.toFloat(), height.toFloat()), org.jetbrains.skia.Rect.makeWH(width.toFloat(), height.toFloat()), sampling(filter), SkiaPaint(), true)
            }
        }

        fun createScaledBitmap(from: Bitmap, width: Int, height: Int, filter: Boolean): Bitmap = of(width, height) { canvas ->
            canvas.drawImageRect(from.skia(), org.jetbrains.skia.Rect.makeWH(from.width.toFloat(), from.height.toFloat()), org.jetbrains.skia.Rect.makeWH(width.toFloat(), height.toFloat()), sampling(filter), SkiaPaint(), true)
        }

        internal fun sampling(filter: Boolean): SamplingMode = if (filter) FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR) else SamplingMode.DEFAULT

        /** What [draw] leaves on an empty picture. */
        internal fun of(width: Int, height: Int, draw: (SkiaCanvas) -> Unit): Bitmap {
            val onto = org.jetbrains.skia.Bitmap().apply { allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)) }
            onto.erase(0)
            draw(SkiaCanvas(onto))
            return of(onto)
        }

        internal fun of(from: org.jetbrains.skia.Bitmap): Bitmap {
            val bytes = from.readPixels(ImageInfo(from.width, from.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL), from.width * 4, 0, 0) ?: ByteArray(from.width * from.height * 4)
            val pixels = IntArray(from.width * from.height).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(it) }
            return Bitmap(from.width, from.height, pixels, from.alphaType != ColorAlphaType.OPAQUE)
        }

        internal fun of(image: Image): Bitmap {
            val onto = org.jetbrains.skia.Bitmap().apply { allocPixels(ImageInfo(image.width, image.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)) }
            image.readPixels(onto, 0, 0)
            return of(onto).let { Bitmap(it.width, it.height, it.pixels, image.alphaType != ColorAlphaType.OPAQUE) }
        }
    }
}

object BitmapFactory {
    class Options {
        @JvmField var inScaled = true
        @JvmField var inPremultiplied = true
        @JvmField var inJustDecodeBounds = false
        @JvmField var inSampleSize = 1
        @JvmField var outWidth = -1
        @JvmField var outHeight = -1
        @JvmField var outMimeType: String? = null
    }

    fun decodeByteArray(bytes: ByteArray, offset: Int, length: Int, options: Options? = null): Bitmap? {
        val image = runCatching { Image.makeFromEncoded(if (offset == 0 && length == bytes.size) bytes else bytes.copyOfRange(offset, offset + length)) }.getOrNull() ?: return null
        options?.run {
            outWidth = image.width
            outHeight = image.height
            outMimeType = "image/png"
        }
        if (options?.inJustDecodeBounds == true) return null
        val whole = Bitmap.of(image)
        val by = options?.inSampleSize ?: 1
        return if (by > 1) Bitmap.createScaledBitmap(whole, (whole.width / by).coerceAtLeast(1), (whole.height / by).coerceAtLeast(1), true) else whole
    }

    fun decodeFile(path: String, options: Options? = null): Bitmap? = runCatching { java.io.File(path).readBytes() }.getOrNull()?.let { decodeByteArray(it, 0, it.size, options) }
    fun decodeStream(input: InputStream?, pad: Rect? = null, options: Options? = null): Bitmap? = input?.readBytes()?.let { decodeByteArray(it, 0, it.size, options) }
}

open class ColorFilter internal constructor(internal val skia: org.jetbrains.skia.ColorFilter)

object PorterDuff {
    enum class Mode(internal val skia: BlendMode) { SRC_IN(BlendMode.SRC_IN), SRC_ATOP(BlendMode.SRC_ATOP), MULTIPLY(BlendMode.MODULATE), CLEAR(BlendMode.CLEAR), SRC(BlendMode.SRC), DST_IN(BlendMode.DST_IN) }
}

class PorterDuffColorFilter(color: Int, mode: PorterDuff.Mode) : ColorFilter(org.jetbrains.skia.ColorFilter.makeBlend(color, mode.skia)!!)
class LightingColorFilter(multiply: Int, add: Int) : ColorFilter(org.jetbrains.skia.ColorFilter.makeLighting(multiply, add))

class ColorMatrix(val values: FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)) {
    fun setScale(r: Float, g: Float, b: Float, a: Float) {
        values.fill(0f)
        values[0] = r
        values[6] = g
        values[12] = b
        values[18] = a
    }
}

/** Android counts what a color matrix adds from 0 to 255, and Skia from 0 to 1. */
class ColorMatrixColorFilter(matrix: ColorMatrix) :
    ColorFilter(org.jetbrains.skia.ColorFilter.makeMatrix(org.jetbrains.skia.ColorMatrix(FloatArray(20) { if (it % 5 == 4) matrix.values[it] / 255f else matrix.values[it] })))

class Paint(flags: Int = 0) {
    enum class Style { FILL, STROKE, FILL_AND_STROKE }

    var isAntiAlias = flags and ANTI_ALIAS_FLAG != 0
    var isFilterBitmap = flags and FILTER_BITMAP_FLAG != 0
    var color = Color.BLACK
    var style = Style.FILL
    var strokeWidth = 0f
    var colorFilter: ColorFilter? = null
    var alpha: Int
        get() = Color.alpha(color)
        set(value) {
            color = (color and 0xFFFFFF) or (value shl 24)
        }

    internal fun skia() = SkiaPaint().also {
        it.isAntiAlias = isAntiAlias
        it.color = color
        it.mode = if (style == Style.FILL) org.jetbrains.skia.PaintMode.FILL else org.jetbrains.skia.PaintMode.STROKE
        it.strokeWidth = strokeWidth
        it.colorFilter = colorFilter?.skia
    }

    companion object {
        const val ANTI_ALIAS_FLAG = 1
        const val FILTER_BITMAP_FLAG = 2
    }
}

class Matrix {
    // a c e / b d f
    private var m = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)

    private fun after(n: FloatArray) {
        val (a, b, c, d) = m
        m = floatArrayOf(
            n[0] * a + n[2] * b, n[1] * a + n[3] * b, n[0] * c + n[2] * d, n[1] * c + n[3] * d,
            n[0] * m[4] + n[2] * m[5] + n[4], n[1] * m[4] + n[3] * m[5] + n[5],
        )
    }

    fun map(x: Float, y: Float) = (m[0] * x + m[2] * y + m[4]) to (m[1] * x + m[3] * y + m[5])
    fun postScale(x: Float, y: Float): Boolean = after(floatArrayOf(x, 0f, 0f, y, 0f, 0f)).let { true }
    fun setScale(x: Float, y: Float) {
        m = floatArrayOf(x, 0f, 0f, y, 0f, 0f)
    }

    fun postTranslate(x: Float, y: Float): Boolean = after(floatArrayOf(1f, 0f, 0f, 1f, x, y)).let { true }
    fun postRotate(degrees: Float): Boolean {
        val turn = Math.toRadians(degrees.toDouble())
        val c = Math.cos(turn).toFloat()
        val s = Math.sin(turn).toFloat()
        after(floatArrayOf(c, s, -s, c, 0f, 0f))
        return true
    }

    fun setPolyToPoly(from: FloatArray, fromIndex: Int, to: FloatArray, toIndex: Int, count: Int): Boolean {
        // Three points of one picture where three of another are.
        if (count < 3) return false
        fun solve(at: Int): FloatArray? {
            val (x0, y0, x1, y1) = from.copyOfRange(fromIndex, fromIndex + 4)
            val x2 = from[fromIndex + 4]
            val y2 = from[fromIndex + 5]
            val whole = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0)
            if (whole == 0f) return null
            val v0 = to[toIndex + at]
            val v1 = to[toIndex + 2 + at]
            val v2 = to[toIndex + 4 + at]
            val p = ((v1 - v0) * (y2 - y0) - (v2 - v0) * (y1 - y0)) / whole
            val q = ((x1 - x0) * (v2 - v0) - (x2 - x0) * (v1 - v0)) / whole
            return floatArrayOf(p, q, v0 - p * x0 - q * y0)
        }
        val x = solve(0) ?: return false
        val y = solve(1) ?: return false
        m = floatArrayOf(x[0], y[0], x[1], y[1], x[2], y[2])
        return true
    }

    internal fun skia() = org.jetbrains.skia.Matrix33(m[0], m[2], m[4], m[1], m[3], m[5], 0f, 0f, 1f)
}

class Canvas internal constructor(private val onto: SkiaCanvas, private val done: (() -> Unit)? = null) {
    constructor(bitmap: Bitmap) : this(Page(bitmap))
    private constructor(page: Page) : this(page.canvas, page::give)

    companion object {
        internal fun over(canvas: SkiaCanvas) = Canvas(canvas, null)
    }

    /** A picture that is drawn on: what it has goes to Skia's own, and comes back after each thing drawn. */
    private class Page(private val bitmap: Bitmap) {
        private val own = org.jetbrains.skia.Bitmap().apply { allocPixels(ImageInfo(bitmap.width, bitmap.height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)) }
        val canvas = SkiaCanvas(own).also {
            own.erase(0)
            it.drawImage(bitmap.skia(), 0f, 0f)
        }

        fun give() {
            val now = Bitmap.of(own)
            bitmap.setPixels(IntArray(now.width * now.height).also { now.getPixels(it, 0, now.width, 0, 0, now.width, now.height) }, 0, now.width, 0, 0, now.width, now.height)
        }
    }

    private fun Rect.skia() = org.jetbrains.skia.Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
    private fun RectF.skia() = org.jetbrains.skia.Rect(left, top, right, bottom)

    private fun image(bitmap: Bitmap, from: Rect?, to: org.jetbrains.skia.Rect, paint: Paint?) {
        onto.drawImageRect(bitmap.skia(), from?.skia() ?: org.jetbrains.skia.Rect.makeWH(bitmap.width.toFloat(), bitmap.height.toFloat()), to, Bitmap.sampling(paint?.isFilterBitmap == true), (paint ?: Paint()).skia(), true)
        done?.invoke()
    }

    fun drawBitmap(bitmap: Bitmap, from: Rect?, to: RectF, paint: Paint?) = image(bitmap, from, to.skia(), paint)
    fun drawBitmap(bitmap: Bitmap, from: Rect?, to: Rect, paint: Paint?) = image(bitmap, from, to.skia(), paint)
    fun drawBitmap(bitmap: Bitmap, x: Float, y: Float, paint: Paint?) = image(bitmap, null, org.jetbrains.skia.Rect.makeXYWH(x, y, bitmap.width.toFloat(), bitmap.height.toFloat()), paint)

    fun drawBitmap(bitmap: Bitmap, matrix: Matrix, paint: Paint?) {
        onto.save()
        onto.concat(matrix.skia())
        image(bitmap, null, org.jetbrains.skia.Rect.makeWH(bitmap.width.toFloat(), bitmap.height.toFloat()), paint)
        onto.restore()
    }

    fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        // An empty one, or one that is upside down, isn't drawn.
        if (right > left && bottom > top) onto.drawRect(org.jetbrains.skia.Rect(left, top, right, bottom), paint.skia())
        done?.invoke()
    }

    fun drawRect(rect: RectF, paint: Paint) = drawRect(rect.left, rect.top, rect.right, rect.bottom, paint)
    fun drawColor(color: Int) {
        onto.drawPaint(SkiaPaint().also { it.color = color })
        done?.invoke()
    }

    fun save(): Int = onto.save()
    fun restore() {
        onto.restore()
    }

    fun translate(x: Float, y: Float) {
        onto.translate(x, y)
    }

    fun scale(x: Float, y: Float) {
        onto.scale(x, y)
    }

    fun scale(x: Float, y: Float, overX: Float, overY: Float) {
        onto.translate(overX, overY)
        onto.scale(x, y)
        onto.translate(-overX, -overY)
    }

    fun clipRect(left: Float, top: Float, right: Float, bottom: Float): Boolean {
        onto.clipRect(org.jetbrains.skia.Rect(left, top, maxOf(left, right), maxOf(top, bottom)))
        return true
    }

    fun clipRect(rect: RectF) = clipRect(rect.left, rect.top, rect.right, rect.bottom)
}

class Typeface private constructor() {
    class Builder(private val file: java.io.File) {
        fun build(): Typeface? = org.jetbrains.skia.FontMgr.default.makeFromFile(file.path)?.let { Typeface() }
    }
}
