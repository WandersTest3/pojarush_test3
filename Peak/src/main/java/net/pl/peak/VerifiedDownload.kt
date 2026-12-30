package net.pl.peak

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import okhttp3.OkHttpClient
import okhttp3.Request

/** Shared resumable transport for game and Java files. Never accepts unchecked bytes. */
internal object VerifiedDownload {
    fun fetch(
        client: OkHttpClient,
        url: String,
        target: File,
        algorithm: String,
        expected: String,
        size: Long = -1,
        attempts: Int = 8,
        pause: (Int) -> Unit = { Thread.sleep((1500L * it * it).coerceAtMost(20_000L)) },
        progress: (Long) -> Unit = {},
    ) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.part")
        var last: Exception? = null
        repeat(attempts) { attempt ->
            if (attempt > 0) pause(attempt)
            try {
                // A completed part can survive a killed process or a final-response failure.
                if (temp.isFile && (size < 0 || temp.length() == size) && matches(temp, algorithm, expected)) {
                    promote(temp, target)
                    progress(target.length())
                    return
                }
                if (size >= 0 && temp.length() >= size) temp.delete()
                val have = if (temp.isFile) temp.length() else 0L
                val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
                    .apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        if (response.code == 416) temp.delete()
                        throw IOException("HTTP ${response.code} from ${request.url.host} (${target.name})")
                    }
                    val append = response.code == 206
                    if (append) {
                        val start = Regex("bytes (\\d+)-\\d+/[\\d*]+").matchEntire(response.header("Content-Range").orEmpty())
                            ?.groupValues?.get(1)?.toLongOrNull()
                        if (start != have) {
                            temp.delete()
                            throw IOException("Invalid resume response for ${target.name}")
                        }
                    }
                    var count = if (append) have else 0L
                    progress(count)
                    response.body.byteStream().use { input ->
                        java.io.FileOutputStream(temp, append).use { out ->
                            val buffer = ByteArray(65536)
                            var shown = count
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                count += n
                                if (size >= 0 && count > size) {
                                    temp.delete()
                                    throw IOException("Download exceeds expected size: ${target.name}")
                                }
                                out.write(buffer, 0, n)
                                if (count - shown >= 262144) { progress(count); shown = count }
                            }
                        }
                    }
                }
                if (size >= 0 && temp.length() < size) throw IOException("Incomplete download: ${target.name}")
                if (!matches(temp, algorithm, expected)) {
                    temp.delete()
                    throw IOException("Checksum mismatch: ${target.name}")
                }
                promote(temp, target)
                progress(target.length())
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw IOException("Could not download ${target.name}: ${last?.message}. Check the connection and retry; partial downloads are kept.", last)
    }

    private fun matches(file: File, algorithm: String, expected: String): Boolean {
        require(expected.isNotBlank())
        val digest = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }.equals(expected, ignoreCase = true)
    }

    private fun promote(temp: File, target: File) {
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }
}
