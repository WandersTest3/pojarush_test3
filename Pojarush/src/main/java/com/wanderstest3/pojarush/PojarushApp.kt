package com.wanderstest3.pojarush

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class PojarushApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Paths.init(this)
        if (process == "driver" || process == "friends") return
        com.wanderstest3.pojarush.horizon.HorizonManager.attach(this)
        Accounts.init(this)
        com.wanderstest3.pojarush.ui.UiPrefs.load(this)
        // Two processes can't share WebView's folder.
        if (inGame && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) android.webkit.WebView.setDataDirectorySuffix(process)
        if (!inGame) Thread {
            // None of it is worth not opening for.
            runCatching { Migrations.run(this) }
            runCatching { if (com.wanderstest3.pojarush.controls.ControlSettings(this).cleanLogs) com.wanderstest3.pojarush.horizon.HorizonManager.pruneLogs() }
            runCatching { com.wanderstest3.pojarush.controls.HudImages.installBundled(this) }
        }.start()
    }

    companion object {
        /** What this process is, by the name after the package's: `horizon`, `java`, `falcon`, `friends`, `driver`, or empty for the launcher itself. */
        val process: String by lazy {
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) getProcessName() else runCatching { File("/proc/self/cmdline").readText().substringBefore('\u0000') }.getOrDefault(""))
                .substringAfter(':', "")
        }

        /** Whether this is a game's process, which this class starts in as well. */
        val inGame: Boolean get() = process == "horizon" || process == "java" || process == "falcon"
    }
}

object Paths {
    const val FOLDER = "Pojarush_Test3"
    lateinit var privateRoot: File
        private set
    lateinit var publicRoot: File
        private set
    private lateinit var appExternal: File
    /** The app's own folder in shared storage (Android/data/<package>/files): no media scanner. */
    val appData: File get() = appExternal
    val sharedRoot: File get() = File(Environment.getExternalStorageDirectory(), FOLDER)
    lateinit var cache: File
        private set
    lateinit var nativeDir: File
        private set

    val runtimes: File get() = File(privateRoot, "runtimes")

    fun init(app: Application) {
        privateRoot = File(app.filesDir, "pojarush")
        appExternal = app.getExternalFilesDir(null) ?: File(app.filesDir, "public")
        cache = app.cacheDir
        nativeDir = File(app.applicationInfo.nativeLibraryDir)
        privateRoot.mkdirs()
        publicRoot = choose(app)
        publicRoot.mkdirs()
    }

    fun hasStorageAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun choose(context: Context): File =
        if (hasStorageAccess(context) && (sharedRoot.isDirectory || sharedRoot.mkdirs())) sharedRoot else appExternal

    fun refresh(context: Context): Boolean {
        val next = choose(context)
        if (next == publicRoot) return false
        val from = publicRoot
        publicRoot = next
        migrate(from, next)
        return true
    }

    private fun migrate(from: File, to: File) {
        for (name in listOf("horizon", "java", "controls")) {
            val src = File(from, name)
            val dst = File(to, name)
            if (!src.isDirectory) continue
            runCatching {
                dst.parentFile?.mkdirs()
                if (!dst.exists() && src.renameTo(dst)) return@runCatching
                src.walkTopDown().forEach { f ->
                    val target = File(dst, f.relativeTo(src).path)
                    if (f.isDirectory) target.mkdirs()
                    else if (!target.exists()) f.copyTo(target)
                }
                src.deleteRecursively()
            }
        }
    }
}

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
