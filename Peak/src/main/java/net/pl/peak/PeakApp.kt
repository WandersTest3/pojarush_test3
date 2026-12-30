package net.pl.peak

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class PeakApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Paths.init(this)
        net.pl.peak.horizon.HorizonManager.attach(this)
        Accounts.init(this)
        net.pl.peak.ui.UiPrefs.load(this)
        if (!inGame) Thread {
            Migrations.run(this)
            if (net.pl.peak.controls.ControlSettings(this).cleanLogs) net.pl.peak.horizon.HorizonManager.pruneLogs()
            net.pl.peak.controls.HudImages.installBundled(this)
        }.start()
    }

    companion object {
        /** Whether this is the game's process, which this class starts in as well. */
        val inGame: Boolean by lazy {
            val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) getProcessName()
            else runCatching { File("/proc/self/cmdline").readText().substringBefore('\u0000') }.getOrDefault("")
            name.endsWith(":horizon")
        }
    }
}

object Paths {
    const val FOLDER = "Peak"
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
        privateRoot = File(app.filesDir, "peak")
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
        for (name in listOf("horizon", "controls")) {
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
            .cache(if (PeakApp.inGame) null else okhttp3.Cache(File(Paths.cache, "http"), 24L * 1024 * 1024))
            .build()
    }

    /** For big files: no limit on the whole call (a slow connection takes long), and nothing
     * goes to the cache. Only a connection that stops sending for a minute is dropped. */
    val downloads: OkHttpClient by lazy {
        client.newBuilder().cache(null).callTimeout(0, TimeUnit.MILLISECONDS).retryOnConnectionFailure(true).build()
    }

    /** Writes [url] to [out], checking every byte against [expected] and resuming dropped
     * transfers through the same verified transport as the game and Java downloads. */
    fun download(url: String, out: java.io.OutputStream, size: Long, algorithm: String, expected: String, progress: (Float) -> Unit) {
        if (!url.startsWith("https://")) throw java.io.IOException("Invalid download URL")
        if (expected.isBlank()) throw java.io.IOException("Missing $algorithm checksum for download")
        val temp = File.createTempFile("peak-download-", ".bin", Paths.cache)
        try {
            VerifiedDownload.fetch(downloads, url, temp, algorithm, expected, size.takeIf { it > 0 } ?: -1,
                progress = { bytes ->
                    if (size > 0) progress((bytes.toFloat() / size).coerceIn(0f, 1f))
                })
            temp.inputStream().use { it.copyTo(out) }
        } finally {
            temp.delete()
            File(temp.path + ".part").delete()
        }
    }
}
