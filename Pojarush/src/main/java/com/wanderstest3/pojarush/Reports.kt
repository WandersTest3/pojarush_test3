package com.wanderstest3.pojarush

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

object Reports {
    const val MAX_PHOTOS = 5
    const val MAX_VIDEOS = 5
    /** Discord takes up to 20 MB per file from a server without boosts; a little under it, for the upload's own framing. */
    const val MAX_VIDEO_BYTES = 19L * 1024 * 1024
    const val MIN_TEXT = 10
    const val MAX_TEXT = 3500
    private const val PHOTO_SIDE = 1920

    /** What is sent, and how many of each in a day. The worker counts them too (`PER_DAY`). */
    enum class Kind(val area: String, val perDay: Int) {
        RUST("rust", 3), JAVA("java", 3), GENERAL("general", 3), SUGGESTION("", 5);

        val key: String get() = "sent_" + name.lowercase()
    }

    private const val DAY = 24L * 3600 * 1000
    private const val PREFS = "pojarush_reports"

    class Unavailable : IOException("reports are not available")
    class TooLarge : IOException("too large")

    /** The day's reports were already sent; [next] is when another one may be, in milliseconds. */
    class DailyLimit(val next: Long) : IOException("daily limit")

    data class Outcome(val videosSkipped: Int)

    /** How many reports are left for now and, with none left, when the next one may be sent. */
    data class Allowance(val left: Int, val next: Long)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun sent(context: Context, kind: Kind): List<Long> {
        val now = System.currentTimeMillis()
        // A time ahead of the clock was written before the clock was put back.
        return prefs(context).getString(kind.key, "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
            .filter { it in (now - DAY + 1)..now }.sorted()
    }

    fun allowance(context: Context, kind: Kind): Allowance {
        if (Developer.isHere(context)) return Allowance(Int.MAX_VALUE, 0L)
        val sent = sent(context, kind)
        val left = (kind.perDay - sent.size).coerceAtLeast(0)
        return Allowance(left, if (left == 0) sent[sent.size - kind.perDay] + DAY else 0L)
    }

    private fun count(context: Context, kind: Kind, times: List<Long>) {
        prefs(context).edit().putString(kind.key, times.joinToString(",")).commit()
    }

    private val client: OkHttpClient by lazy {
        Http.client.newBuilder()
            .writeTimeout(5, TimeUnit.MINUTES)
            .readTimeout(2, TimeUnit.MINUTES)
            .callTimeout(10, TimeUnit.MINUTES)
            .build()
    }

    fun sizeOf(context: Context, uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        } ?: -1L
    }.getOrDefault(-1L)

    /** The file's size, counted by reading it when the gallery does not say: never sent without knowing it. */
    fun measure(context: Context, uri: Uri): Long {
        val known = sizeOf(context, uri)
        if (known > 0) return known
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_VIDEO_BYTES) break
                }
                total
            } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun videoExtension(context: Context, uri: Uri): String = when (context.contentResolver.getType(uri)) {
        "video/webm" -> "webm"
        "video/quicktime" -> "mov"
        "video/3gpp" -> "3gp"
        "video/x-matroska" -> "mkv"
        else -> "mp4"
    }

    private fun body(type: String, length: Long, open: () -> InputStream): RequestBody = object : RequestBody() {
        override fun contentType() = type.toMediaType()
        override fun contentLength() = length
        override fun writeTo(sink: BufferedSink) {
            open().use { sink.writeAll(it.source()) }
        }
    }

    private fun call(request: Request): String {
        repeat(4) { attempt ->
            client.newCall(request).execute().use { r ->
                val text = r.body.string()
                when {
                    r.isSuccessful -> return text
                    r.code == 413 -> throw TooLarge()
                    r.code == 429 && attempt < 3 -> {
                        val wait = runCatching { JSONObject(text).optDouble("retry_after", 2.0) }.getOrDefault(2.0)
                        Thread.sleep((wait.coerceIn(0.5, 30.0) * 1000).toLong())
                    }
                    r.code == 503 -> throw Unavailable()
                    r.code == 403 && Backend.codeOf(text) == "daily_limit" ->
                        throw DailyLimit(runCatching { JSONObject(text).getLong("next") }.getOrDefault(System.currentTimeMillis() + DAY))
                    else -> throw IOException(Backend.errorOf(text) ?: "HTTP ${r.code}")
                }
            }
        }
        throw IOException("HTTP 429")
    }

    private fun upload(api: String, thread: String, name: String, type: String, length: Long, open: () -> InputStream) {
        call(
            Request.Builder()
                .url("$api/report/$thread/file?name=" + Uri.encode(name))
                .header("User-Agent", "Pojarush/${BuildConfig.VERSION_NAME}")
                .post(body(type, length, open))
                .build()
        )
    }

    /** The logs of a player's answer ([Messages.reply]). */
    fun uploadLogs(api: String, thread: String, logs: File) {
        upload(api, thread, "logs.zip", "application/zip", logs.length()) { logs.inputStream() }
    }

    private fun photo(context: Context, uri: Uri, index: Int): File {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PHOTO_SIDE) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IOException("not an image")
        val rotation = runCatching {
            resolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        val scale = min(1f, PHOTO_SIDE.toFloat() / max(decoded.width, decoded.height))
        val bitmap = if (scale < 1f || rotation != 0f) {
            val matrix = Matrix().apply {
                postScale(scale, scale)
                postRotate(rotation)
            }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        } else {
            decoded
        }
        val file = File(File(context.cacheDir, "shared").apply { mkdirs() }, "report-photo-$index.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return file
    }

    fun send(
        context: Context,
        kind: Kind,
        /** The version it is about, or empty. */
        about: String,
        text: String,
        logs: File?,
        photos: List<Uri>,
        videos: List<Uri>,
        progress: (Int, Int) -> Unit,
    ): Outcome {
        allowance(context, kind).let { if (it.left == 0) throw DailyLimit(it.next) }
        val api = Backend.resolveApi(context) ?: throw Unavailable()
        val profile = Accounts.profile.value
        val total = 1 + (if (logs != null) 1 else 0) + photos.size + videos.size
        var done = 0
        progress(done, total)
        val info = JSONObject()
            .put("id", LauncherId.get(context))
            .put("version", BuildConfig.VERSION_NAME)
            .put("abi", if (android.os.Process.is64Bit()) "arm64-v8a" else "armeabi-v7a")
            .put("device", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            .put("player", profile?.name.orEmpty())
            .put(
                "account",
                when {
                    profile == null -> ""
                    profile.microsoft -> "Microsoft"
                    profile.ely -> "Ely.by"
                    else -> "Offline"
                }
            )
            .put("kind", if (kind == Kind.SUGGESTION) "suggestion" else "report")
            .put("area", kind.area)
            .put("about", about)
            .put("photos", photos.size)
            .put("video", videos.isNotEmpty())
            .put("videos", videos.size)
            .put("text", text.take(MAX_TEXT))
        val created = try {
            call(
                Request.Builder()
                    .url("$api/report")
                    .header("User-Agent", "Pojarush/${BuildConfig.VERSION_NAME}")
                    .post(info.toString().toRequestBody("application/json".toMediaType()))
                    .build()
            )
        } catch (e: DailyLimit) {
            // The launcher's own count was lost (its data was cleared): the server's stands.
            count(context, kind, List(kind.perDay) { e.next - DAY })
            throw e
        }
        count(context, kind, sent(context, kind) + System.currentTimeMillis())
        val thread = runCatching { JSONObject(created).optString("thread") }.getOrNull()
            ?.takeIf { it == "-" || it.all(Char::isDigit) && it.isNotEmpty() } ?: "-"
        progress(++done, total)
        if (logs != null && logs.isFile) {
            upload(api, thread, "logs.zip", "application/zip", logs.length()) { logs.inputStream() }
            progress(++done, total)
        }
        photos.forEachIndexed { i, uri ->
            val file = photo(context, uri, i + 1)
            try {
                upload(api, thread, "foto-${i + 1}.jpg", "image/jpeg", file.length()) { file.inputStream() }
            } finally {
                file.delete()
            }
            progress(++done, total)
        }
        var skipped = 0
        videos.forEachIndexed { i, video ->
            val ext = videoExtension(context, video)
            val type = context.contentResolver.getType(video) ?: "video/mp4"
            val length = measure(context, video)
            try {
                if (length <= 0 || length > MAX_VIDEO_BYTES) throw TooLarge()
                upload(api, thread, "video-${i + 1}.$ext", type, length) {
                    context.contentResolver.openInputStream(video) ?: throw IOException("video")
                }
            } catch (_: TooLarge) {
                skipped++
            }
            progress(++done, total)
        }
        return Outcome(skipped)
    }
}
