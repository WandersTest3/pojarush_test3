package com.wanderstest3.pojarush

import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            // Only one process can use a cache folder.
            .cache(if (PojarushApp.process.isNotEmpty()) null else okhttp3.Cache(File(Paths.cache, "http"), 24L * 1024 * 1024))
            .build()
    }

    /** For big files: no limit on the whole call (a slow connection takes long), and nothing
     * goes to the cache. Only a connection that stops sending for a minute is dropped. */
    val downloads: OkHttpClient by lazy {
        client.newBuilder().cache(null).callTimeout(0, TimeUnit.MILLISECONDS).retryOnConnectionFailure(true).build()
    }

    /** Writes [url] to [out] and checks it against [expected], a digest in hex, when there is one. */
    fun download(url: String, out: java.io.OutputStream, size: Long, algorithm: String, expected: String, progress: (Float) -> Unit) {
        if (!url.startsWith("https://")) throw java.io.IOException("Invalid download URL")
        val digest = java.security.MessageDigest.getInstance(algorithm)
        downloads.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            val total = r.body.contentLength().takeIf { it > 0 } ?: size
            r.body.byteStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    done += n
                    if (total > 0) progress((done.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (expected.isNotEmpty() && !hex.equals(expected, ignoreCase = true)) throw java.io.IOException("$algorithm mismatch")
    }
}
