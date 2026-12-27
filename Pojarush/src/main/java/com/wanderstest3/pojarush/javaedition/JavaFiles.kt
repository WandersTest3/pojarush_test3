package com.wanderstest3.pojarush.javaedition

import android.os.Build
import android.os.Process
import com.wanderstest3.pojarush.Http
import com.wanderstest3.pojarush.Paths
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/** Where Minecraft Java's files are: what belongs to the player in the public folder, what the
 * launcher downloads again by itself in the private one. */
object JavaFiles {
    val root: File get() = File(Paths.publicRoot, "java")
    val versions: File get() = File(root, "versions")
    /** The game folder of the versions that share one. */
    val shared: File get() = File(root, "minecraft")
    private val own: File get() = File(Paths.privateRoot, "java")
    val libraries: File get() = File(own, "libraries")
    val assets: File get() = File(own, "assets")
    val components: File get() = File(own, "components")
    val home: File get() = File(own, "home")
    val temp: File get() = File(Paths.cache, "java-tmp")
    val exitFile: File get() = File(own, "exit-code")

    /** The kind of phone the running app is for, as Android names it. */
    val abi: String by lazy {
        (if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS).firstOrNull() ?: "arm64-v8a"
    }

    /** The same as Mojang's version files name it. */
    val arch: String get() = when (abi) {
        "arm64-v8a" -> "arm64"
        "armeabi-v7a" -> "arm32"
        "x86" -> "x86"
        else -> "x86_64"
    }

    fun sizeOf(file: File): Long = if (file.isDirectory) file.listFiles().orEmpty().sumOf { sizeOf(it) } else file.length()

    /** A name that is a folder's or a file's anywhere. */
    fun safeName(text: String, max: Int = 80): String =
        text.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimEnd('.').take(max).ifBlank { "_" }
}

/** A file to download, checked against its [hash] (SHA-1, or SHA-256 or SHA-512 by its length). */
data class Fetch(val url: String, val file: File, val hash: String = "", val size: Long = 0L)

object Fetcher {
    private const val AT_ONCE = 8

    fun digest(file: File, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun algorithm(hash: String) = when (hash.length) {
        128 -> "SHA-512"
        64 -> "SHA-256"
        else -> "SHA-1"
    }

    fun isRight(file: File, hash: String, size: Long, thorough: Boolean = false): Boolean {
        if (!file.isFile) return false
        if (size > 0 && file.length() != size) return false
        if (size > 0 && !thorough) return true
        return hash.isEmpty() || digest(file, algorithm(hash)).equals(hash, ignoreCase = true)
    }

    /** Downloads what is missing, several at once. [progress] gets the bytes done and wanted. */
    suspend fun all(wanted: List<Fetch>, thorough: Boolean = false, progress: (Long, Long) -> Unit = { _, _ -> }) = coroutineScope {
        val jobs = wanted.distinctBy { it.file.absolutePath }
        val total = jobs.sumOf { it.size }.coerceAtLeast(1)
        val done = AtomicLong()
        val gate = Semaphore(AT_ONCE)
        progress(0, total)
        jobs.map { fetch ->
            async(kotlinx.coroutines.Dispatchers.IO) {
                gate.withPermit {
                    ensureActive()
                    if (!isRight(fetch.file, fetch.hash, fetch.size, thorough)) one(fetch) { ensureActive() }
                    progress(done.addAndGet(fetch.size), total)
                }
            }
        }.awaitAll()
    }

    /** Downloads one file. A dropped connection goes on from where it stopped. */
    fun one(fetch: Fetch, tries: Int = 6, progress: (Long) -> Unit = {}) {
        val target = fetch.file
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, ".${target.name}.part")
        var last: Exception? = null
        repeat(tries) { attempt ->
            if (attempt > 0) Thread.sleep((1200L * attempt * attempt).coerceAtMost(15_000L))
            try {
                val have = if (temp.isFile) temp.length() else 0L
                val request = Request.Builder().url(fetch.url).header("User-Agent", AGENT)
                    .apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                Http.downloads.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        if (response.code == 416) temp.delete()
                        val message = "HTTP ${response.code} for ${fetch.url}"
                        if (response.code == 404 || response.code == 403) throw Missing(message)
                        throw IOException(message)
                    }
                    val append = have > 0 && response.code == 206
                    var at = if (append) have else 0L
                    response.body.byteStream().use { input ->
                        java.io.FileOutputStream(temp, append).use { out ->
                            val buffer = ByteArray(1 shl 16)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                at += n
                                progress(at)
                            }
                        }
                    }
                }
                if (fetch.hash.isNotEmpty()) {
                    val got = digest(temp, algorithm(fetch.hash))
                    if (!got.equals(fetch.hash, ignoreCase = true)) {
                        temp.delete()
                        throw IOException("${target.name} arrived damaged")
                    }
                }
                target.delete()
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                return
            } catch (e: Missing) {
                temp.delete()
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("Download failed: ${fetch.url}")
    }

    /** What isn't there: another try gets the same answer. */
    class Missing(message: String) : IOException(message)

    val AGENT = "WandersTest3/Pojarush_Test3/${com.wanderstest3.pojarush.BuildConfig.VERSION_NAME}"

    fun text(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).build()
        Http.client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) {
                if (r.code == 404) throw Missing("HTTP 404 for $url")
                throw IOException("HTTP ${r.code} for $url")
            }
            return r.body.string()
        }
    }

    /** [url]'s text, or the copy kept in [cache] when it can't be had (or is younger than [fresh]). */
    fun cached(url: String, cache: File, fresh: Long = 10 * 60_000L): String {
        if (cache.isFile && System.currentTimeMillis() - cache.lastModified() in 0 until fresh) return cache.readText()
        return runCatching { text(url) }.onSuccess {
            cache.parentFile?.mkdirs()
            cache.writeText(it)
        }.getOrElse { if (cache.isFile) cache.readText() else throw it }
    }
}
