package com.wanderstest3.pojarush.horizon

import android.content.Context
import android.content.Intent
import android.system.Os
import android.util.Log
import com.wanderstest3.pojarush.BuildConfig
import com.wanderstest3.pojarush.Http
import com.wanderstest3.pojarush.JavaRuntime
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.Profile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

object HorizonManager {
    private const val TAG = "Horizon"
    const val VERSION = "26.3"
    private const val BUNDLE = "horizon"
    private const val LOG_LINES = 300
    private const val PREPARE_STALL_MS = 12 * 60_000L

    sealed interface State {
        data object Idle : State
        data class Running(val step: String, val progress: Float? = null) : State
        data class Failed(val message: String) : State
        data object Done : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var process: Process? = null
    private val http get() = Http.client
    /** No limit on a whole download (a big file on a slow connection takes long): only a
     * connection that stops sending for a minute is dropped, and the next try resumes. */
    private val downloadClient: okhttp3.OkHttpClient by lazy {
        Http.client.newBuilder()
            .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state = _state.asStateFlow()
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log = _log.asStateFlow()

    val privateRoot: File get() = File(Paths.privateRoot, "horizon")
    val prepareRoot: File get() = File(privateRoot, "prepare")
    val staging: File get() = File(privateRoot, "minecraft")
    private val javaShim: File get() = File(privateRoot, "java")
    val publicRoot: File get() = File(Paths.publicRoot, "horizon")
    val gameDir: File get() = File(publicRoot, "game")
    val homeDir: File get() = File(privateRoot, "home")
    val cacheRoot: File get() = File(privateRoot, "cache")
    val modsDir: File get() = File(gameDir, "mods")
    /** The mods' own data and settings (Zoom, Shaders, FPS, Voice Chat...): in the launcher's
     * private storage, like the mods built into it, not in the game folder. */
    val modDataDir: File get() = File(privateRoot, "mod-data")
    val nativeModsDir: File get() = File(gameDir, "horizon-native-mods")
    val resourcePacksDir: File get() = File(gameDir, "resourcepacks")
    val shaderPacksDir: File get() = File(gameDir, "shaderpacks")
    val modsFile: File get() = File(gameDir, "horizon-mods.txt")

    fun ensureFolders() {
        moveOldModFolders()
        listOf(gameDir, modsDir, nativeModsDir, resourcePacksDir, shaderPacksDir, File(gameDir, "saves"), File(gameDir, "screenshots"), logsDir, modDataDir)
            .forEach { runCatching { it.mkdirs() } }
    }

    /** `horizon-mods` became `mods`, and the mods' data left the game folder: what an older
     * Pojarush kept there moves, without writing over anything already in the new place. */
    private fun moveOldModFolders() {
        runCatching {
            val old = File(gameDir, "horizon-mods")
            if (old.isDirectory) {
                if (!modsDir.exists()) old.renameTo(modsDir)
                else {
                    mergeInto(old, modsDir)
                    old.deleteRecursively()
                }
            }
            listOf(File(modsDir, ".horizon-mod-data"), File(old, ".horizon-mod-data")).filter { it.isDirectory }.forEach { data ->
                modDataDir.mkdirs()
                mergeInto(data, modDataDir)
                data.deleteRecursively()
            }
        }
    }

    private fun mergeInto(from: File, to: File) {
        from.listFiles().orEmpty().forEach { f ->
            val target = File(to, f.name)
            when {
                f.isDirectory -> { target.mkdirs(); mergeInto(f, target) }
                !target.exists() -> if (!f.renameTo(target)) runCatching { f.copyTo(target) }
            }
        }
    }
    val resources: File get() = File(prepareRoot, ".local/horizon-client/$VERSION")
    val logsDir: File get() = File(gameDir, "logs")
    val crashDir: File get() = File(gameDir, "crash-reports")
    val gameLog: File get() = File(logsDir, "latest.log")
    private val soundsMarker: File get() = File(privateRoot, "sounds.ok")

    private val nativeDir: File get() = Paths.nativeDir
    private val gameLibrary: File get() = File(nativeDir, "libhorizon_android.so")
    private val prepareBinary: File get() = File(nativeDir, "libhorizon_prepare.so")
    private val javaLauncher: File get() = File(nativeDir, "libpojajava.so")

    fun isSupported(): Boolean =
        gameLibrary.isFile && prepareBinary.isFile && javaLauncher.isFile

    fun isPrepared(): Boolean =
        File(resources, "horizon-resources.json").isFile && (File(resources, "worldgen/biome_parameters/overworld.json").isFile || File(resources, "worldgen/presets.json").isFile)

    fun hasSounds(): Boolean = soundsMarker.isFile && isPrepared()

    fun isBusy(): Boolean = _state.value is State.Running

    private fun appendLog(line: String) {
        _log.update { (it + line).takeLast(LOG_LINES) }
        runCatching {
            logsDir.mkdirs()
            val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            synchronized(logLock) { gameLog.appendText("[$time] [Prepare/INFO]: $line\n") }
        }
    }

    private val logLock = Any()

    fun archiveLog(prune: Boolean = true) {
        runCatching {
            synchronized(logLock) {
                val log = gameLog
                if (!log.isFile || log.length() == 0L) return
                val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(log.lastModified()))
                fun archive(index: Int) = File(logsDir, "$date-$index.log.gz")
                val present = (1..99).filter { archive(it).isFile }
                var next = (present.lastOrNull() ?: 0) + 1
                if (present.size >= 7) {
                    archive(present.first()).delete()
                    present.drop(1).forEachIndexed { i, from -> archive(from).renameTo(archive(i + 1)) }
                    next = present.size
                }
                java.util.zip.GZIPOutputStream(archive(next).outputStream().buffered()).use { out -> log.inputStream().use { it.copyTo(out) } }
                log.delete()
                if (prune) pruneLogs()
            }
        }
    }

    fun migrateLogs() {
        runCatching {
            logsDir.mkdirs()
            val old = File(homeDir, "logs")
            old.listFiles { f -> f.isFile && f.name.endsWith(".log.gz") }?.forEach { f ->
                val target = File(logsDir, f.name)
                if (!target.exists()) f.copyTo(target)
            }
            File(homeDir, "crash-reports").listFiles { f -> f.isFile }?.forEach { f ->
                crashDir.mkdirs()
                val target = File(crashDir, f.name)
                if (!target.exists()) f.copyTo(target)
            }
            old.deleteRecursively()
            File(homeDir, "crash-reports").deleteRecursively()
            File(publicRoot.parentFile, "logs").deleteRecursively()
            File(publicRoot.parentFile, "crash-reports").deleteRecursively()
        }
    }

    private fun step(text: String, progress: Float? = null) {
        _state.value = State.Running(text, progress)
    }

    @Volatile private var javaHeapMb = 0

    /** On a 32-bit phone or one with little memory, the Java exporters run with the serial
     * collector and the quick compiler only: less memory and less time spent compiling, which
     * is most of a short run there. */
    private fun weakDeviceJava(): String {
        val total = runCatching {
            val info = android.app.ActivityManager.MemoryInfo()
            (appContext?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.getMemoryInfo(info)
            info.totalMem
        }.getOrDefault(0L)
        val small = total in 1 until 4L * 1024 * 1024 * 1024
        return when {
            !android.os.Process.is64Bit() -> " -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
            small -> " -XX:+UseSerialGC"
            else -> ""
        }
    }

    @Volatile private var appContext: Context? = null

    /** Whether the last Prepare took the sounds, for trying it again the same way. */
    fun lastSounds(context: Context): Boolean =
        context.getSharedPreferences("pojarush_prepare", Context.MODE_PRIVATE).getBoolean("sounds", true)

    /** The reason of a crash the player has not answered yet ("" without one), or null when
     * the game last closed normally or the crash was already answered. */
    fun unseenCrash(context: Context): String? = runCatching {
        val exit = File(homeDir, "exit-code")
        if (!exit.isFile) return@runCatching null
        val code = exit.readText().trim()
        if (code.isEmpty() || code == "0") return@runCatching null
        val seen = context.getSharedPreferences("pojarush_prepare", Context.MODE_PRIVATE).getLong("crash_seen", 0L)
        if (exit.lastModified() == seen) return@runCatching null
        lastCrashReason().orEmpty()
    }.getOrNull()

    fun markCrashSeen(context: Context) {
        val stamp = File(homeDir, "exit-code").lastModified()
        context.getSharedPreferences("pojarush_prepare", Context.MODE_PRIVATE).edit().putLong("crash_seen", stamp).apply()
    }

    fun prepare(context: Context, withSounds: Boolean) {
        if (isBusy()) return
        appContext = context.applicationContext
        context.getSharedPreferences("pojarush_prepare", Context.MODE_PRIVATE).edit().putBoolean("sounds", withSounds).apply()
        val chosen = com.wanderstest3.pojarush.controls.ControlSettings(context).javaHeapMb
        javaHeapMb = if (android.os.Process.is64Bit()) chosen else (if (chosen > 0) chosen else 1024).coerceAtMost(1024)
        _log.value = emptyList()
        deviceInfo(context).lines().filter { it.isNotBlank() }.forEach(::appendLog)
        runCatching { File(homeDir, "exit-code").delete() }
        val app = context.applicationContext
        com.wanderstest3.pojarush.KeepAliveService.start(app, com.wanderstest3.pojarush.PrepareKeepAliveService::class.java)
        job = scope.launch {
            runCatching {
                if (!isSupported()) throw IOException("This APK has no Horizon libraries for this device. Install the Pojarush APK that matches it (arm64-v8a or armeabi-v7a).")
                installBundle(context)
                val javaHome = findJava(context)
                downloadGame(withSounds)
                runPrepare(javaHome, listOf("--prepare", "--root", prepareRoot.absolutePath, "--minecraft-dir", staging.absolutePath, "--server-jar", serverJar.absolutePath))
                if (withSounds) {
                    step("Importing sounds")
                    runPrepare(javaHome, listOf("sounds", "--minecraft-dir", staging.absolutePath, "--root", prepareRoot.absolutePath))
                    soundsMarker.writeText(VERSION)
                }
                if (!isPrepared()) throw IOException("horizon-prepare finished without horizon-resources.json")
            }.onSuccess {
                ensureFolders()
                appendLog("Ready: ${resources.absolutePath}")
                _state.value = State.Done
            }.onFailure { e ->
                Log.e(TAG, "Preparation failed", e)
                appendLog("Error: ${e.message}")
                failureDetails(e.message.orEmpty()).forEach(::appendLog)
                if (e !is kotlinx.coroutines.CancellationException) _state.value = State.Failed(e.message ?: e.javaClass.simpleName)
            }
            com.wanderstest3.pojarush.KeepAliveService.stop(app, com.wanderstest3.pojarush.PrepareKeepAliveService::class.java)
        }
    }

    /// The end of the log a failed step names ("see <file>.log"), so the shared launcher log
    /// keeps the cause after the next run rewrites that file, and a hint for a 64-bit phone
    /// running the 32-bit APK.
    private fun failureDetails(message: String): List<String> {
        val lines = mutableListOf<String>()
        val text = (_log.value.takeLast(12) + message).joinToString("\n")
        Regex("""see (/\S+\.log)""").findAll(text).map { it.groupValues[1] }.distinct()
            .map(::File).filter { it.isFile && it.absolutePath != gameLog.absolutePath }
            .forEach { log ->
                val tail = runCatching { log.readLines().takeLast(25) }.getOrDefault(emptyList())
                if (tail.isNotEmpty()) {
                    lines += "Last lines of ${log.name}:"
                    tail.forEach { lines += "  $it" }
                }
            }
        if (!android.os.Process.is64Bit() && android.os.Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()) {
            lines += "This phone is 64-bit but runs the 32-bit Pojarush (armeabi-v7a). Install the arm64-v8a APK: Java gets more memory and mods run."
        }
        return lines
    }

    /// Everything the launcher can delete and rebuild on its own: the Minecraft download kept
    /// after preparing, the Java runtime of the preparation, the shader and app caches and the
    /// resources of versions that are no longer used. Never worlds, packs, mods, controls,
    /// options or accounts.
    private fun junkPaths(context: android.content.Context): List<File> {
        val list = mutableListOf<File>()
        context.cacheDir.listFiles()?.filter { it.name != "shared" }?.let { list += it }
        context.codeCacheDir.listFiles()?.let { list += it }
        list += File(Paths.cache, "horizon-tmp")
        runCatching { context.externalCacheDirs?.filterNotNull()?.let { list += it } }
        File(prepareRoot, ".local/horizon-client").listFiles()?.forEach { if (it.name != VERSION) list += it }
        return list.filter { it.exists() }
    }

    private fun sizeOf(file: File): Long =
        if (file.isDirectory) file.listFiles().orEmpty().sumOf { sizeOf(it) } else file.length()

    fun junkSize(context: android.content.Context): Long = runCatching {
        if (isBusy()) 0L else junkPaths(context).sumOf { sizeOf(it) }
    }.getOrDefault(0L)

    fun clearJunk(context: android.content.Context): Long {
        if (isBusy()) return 0L
        if (isGameRunning(context)) stopRunningGame(context)
        var removed = 0L
        junkPaths(context).forEach { file ->
            val size = runCatching { sizeOf(file) }.getOrDefault(0L)
            val gone = runCatching { file.deleteRecursively() }.getOrDefault(false)
            if (gone) removed += size else removed += size - runCatching { sizeOf(file) }.getOrDefault(size)
        }
        return removed
    }

    /// Keeps the 3 most recent archived logs and the 3 most recent crash reports.
    fun pruneLogs(keep: Int = 3) {
        runCatching {
            listOf(
                logsDir.listFiles { f -> f.isFile && f.name.endsWith(".log.gz") }.orEmpty(),
                crashDir.listFiles { f -> f.isFile }.orEmpty(),
            ).forEach { files ->
                files.sortedByDescending { it.lastModified() }.drop(keep).forEach { it.delete() }
            }
        }
    }

    fun deviceInfo(context: Context): String {
        val bits = if (android.os.Process.is64Bit()) "64 bits" else "32 bits"
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        return "Pojarush: $version\n" +
            "Launcher ID: ${com.wanderstest3.pojarush.LauncherId.get(context)}\n" +
            "Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n" +
            "Android: ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})\n" +
            "App: $bits (${System.getProperty("os.arch")})\n" +
            "Device ABIs: ${android.os.Build.SUPPORTED_ABIS.joinToString()}\n" +
            "Memory: ${(context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).let { am -> android.app.ActivityManager.MemoryInfo().also(am::getMemoryInfo).totalMem / 1_048_576 }} MB\n"
    }

    fun shareLogs(context: android.content.Context) {
        val zip = collectLogs(context)
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", zip)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun collectLogs(context: android.content.Context, name: String = "pojarush-logs.zip"): File {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val zip = File(dir, name)
        java.util.zip.ZipOutputStream(zip.outputStream().buffered()).use { out ->
            val names = HashSet<String>()
            fun add(name: String, bytes: ByteArray) {
                if (!names.add(name)) return
                out.putNextEntry(java.util.zip.ZipEntry(name))
                out.write(bytes)
                out.closeEntry()
            }
            add("device.txt", deviceInfo(context).toByteArray())
            prepareRoot.walkTopDown().maxDepth(5)
                .filter { it.isFile && it.name.endsWith(".log") }
                .sortedByDescending { it.lastModified() }.take(8)
                .forEach { f ->
                    val bytes = f.readBytes()
                    add("prepare/${f.relativeTo(prepareRoot).invariantSeparatorsPath}", if (bytes.size > 262_144) bytes.copyOfRange(bytes.size - 262_144, bytes.size) else bytes)
                }
            for (file in listOf(gameLog, File(homeDir, "exit-code"))) {
                if (file.isFile) add(file.name, file.readBytes())
            }
            logsDir.listFiles { f -> f.isFile && f.name != "latest.log" }
                .orEmpty().sortedByDescending { it.lastModified() }.take(3)
                .forEach { add("logs/${it.name}", it.readBytes()) }
            crashDir.listFiles { f -> f.isFile }
                .orEmpty().sortedByDescending { it.lastModified() }.take(3)
                .forEach { add("crash-reports/${it.name}", it.readBytes()) }
            runCatching {
                val process = ProcessBuilder("logcat", "-d", "-t", "4000").redirectErrorStream(true).start()
                add("logcat.txt", process.inputStream.readBytes())
            }
        }
        return zip
    }

    fun lastExitCode(): String? = File(homeDir, "exit-code").takeIf { it.isFile }?.readText()?.trim()

    fun readTail(file: File, lines: Int = 400): String =
        runCatching { file.readLines().takeLast(lines).joinToString("\n") }.getOrDefault("")

    fun cancel() {
        process?.let(::killTree)
        job?.cancel()
        _state.value = State.Idle
    }

    private fun pidOf(process: Process): Int? = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 33) process.pid().toInt()
        else process.javaClass.getDeclaredField("pid").apply { isAccessible = true }.getInt(process)
    }.getOrNull()

    private fun descendants(root: Int): List<Int> {
        val children = HashMap<Int, MutableList<Int>>()
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            val stat = runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@forEach
            val ppid = stat.substringAfterLast(')').trim().split(' ').getOrNull(1)?.toIntOrNull() ?: return@forEach
            children.getOrPut(ppid) { mutableListOf() }.add(pid)
        }
        val out = mutableListOf<Int>()
        val queue = ArrayDeque(listOf(root))
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            children[next]?.forEach {
                out += it
                queue += it
            }
        }
        return out
    }

    private fun killTree(process: Process) {
        val pid = pidOf(process)
        val tree = pid?.let(::descendants).orEmpty()
        runCatching { process.destroyForcibly() }
        tree.forEach { child -> runCatching { android.system.Os.kill(child, android.system.OsConstants.SIGKILL) } }
    }

    fun lastCrashReason(): String? = runCatching {
        val report = crashDir.listFiles { f -> f.isFile }?.maxByOrNull { it.lastModified() }
        val exit = File(homeDir, "exit-code")
        if (report == null || !exit.isFile || report.lastModified() + 60_000 < exit.lastModified()) return@runCatching null
        val lines = report.readLines()
        val start = lines.indexOfFirst { it.startsWith("Description:") }
        lines.drop(start + 1).firstOrNull { it.isNotBlank() }?.trim()
    }.getOrNull()

    private fun graphicsLines(): MutableList<String> {
        val file = File(gameDir, "horizon-graphics.txt")
        return if (file.isFile) file.readLines().toMutableList() else mutableListOf()
    }

    private fun setGraphics(key: String, value: String) {
        runCatching {
            val lines = graphicsLines()
            val index = lines.indexOfFirst { it.startsWith("$key:") }
            if (index >= 0) lines[index] = "$key:$value" else lines += "$key:$value"
            gameDir.mkdirs()
            File(gameDir, "horizon-graphics.txt").writeText(lines.joinToString("\n", postfix = "\n"))
        }
    }

    fun disableBuiltInCounter() {
        runCatching {
            val file = File(gameDir, "horizon-graphics.txt")
            val lines = if (file.isFile) file.readLines().toMutableList() else mutableListOf()
            val index = lines.indexOfFirst { it.startsWith("overlay:") }
            val current = lines.getOrNull(index)?.substringAfter(':')
            if (current != "counter") return
            lines[index] = "overlay:off"
            gameDir.mkdirs()
            file.writeText(lines.joinToString("\n", postfix = "\n"))
        }
    }

    private fun fpsModActive(): Boolean = runCatching {
        listOf(modsDir, builtinModsDir).flatMap { dir ->
            dir.listFiles { f: File -> f.isFile && f.extension.equals("hmod", true) }.orEmpty().toList()
        }.any { f ->
            java.util.zip.ZipFile(f).use { zip ->
                val entry = zip.getEntry("horizon-mod.toml") ?: return@use false
                zip.getInputStream(entry).bufferedReader().readText().lineSequence()
                    .any { it.trim().replace(" ", "") == "id=\"pojarush_fps\"" }
            }
        }
    }.getOrDefault(false)

    fun disableOverlayForFpsMod() {
        if (!fpsModActive()) return
        val current = graphicsLines().firstOrNull { it.startsWith("overlay:") }?.substringAfter(':')?.trim()
        if (current != null && current != "off") setGraphics("overlay", "off")
        else if (current == null) setGraphics("overlay", "off")
    }

    private fun installBundle(context: Context) {
        step("Installing Horizon's preparation files")
        val marker = File(prepareRoot, ".bundle-version")
        val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        val version = "${BuildConfig.VERSION_CODE}-${BuildConfig.VERSION_NAME}-$installed"
        if (marker.isFile && marker.readText() == version && bundleProblem() == null) return
        marker.delete()
        listOf("exporters", "mods", "crates").forEach { File(prepareRoot, it).deleteRecursively() }
        fun copy(path: String) {
            val children = context.assets.list(path).orEmpty()
            if (children.isEmpty()) {
                val target = File(prepareRoot, path.removePrefix("$BUNDLE/"))
                target.parentFile?.mkdirs()
                context.assets.open(path).use { input -> target.outputStream().use { input.copyTo(it) } }
            } else {
                children.forEach { copy("$path/$it") }
            }
        }
        copy(BUNDLE)
        bundleProblem()?.let {
            throw IOException("This Pojarush APK is missing Horizon's preparation files ($it). Install the official Pojarush APK again.")
        }
        marker.writeText(version)
    }

    /// What is missing from the preparation files horizon-prepare reads, or null when they are all there:
    /// checked before every preparation, so a copy cut short or files removed later are copied again.
    private fun bundleProblem(): String? {
        for (name in listOf("research-lock.json", "crates/horizon-prepare/src/exporters.rs", "exporters/manifest.json")) {
            if (!File(prepareRoot, name).isFile) return "$name is missing"
        }
        val parity = File(prepareRoot, "mods/horizon/src/test/java/dev/horizonlab/parity")
        if (parity.listFiles { f -> f.isFile && f.name.endsWith(".java") }.isNullOrEmpty()) return "no exporter sources"
        val classes = runCatching { JSONObject(File(prepareRoot, "exporters/manifest.json").readText()).getJSONObject("classes") }
            .getOrNull() ?: return "exporters/manifest.json is unreadable"
        for (name in classes.keys()) {
            if (!File(prepareRoot, "exporters/$name").isFile) return "exporters/$name is missing"
        }
        return null
    }

    private fun findJava(context: Context): File {
        step("Looking for Java ${JavaRuntime.MAJOR}")
        val home = JavaRuntime.ensure(context) { step(it) }
        val bin = File(javaShim, "bin")
        bin.mkdirs()
        val link = File(bin, "java")
        if (link.exists() || runCatching { Os.lstat(link.absolutePath) }.isSuccess) link.delete()
        Os.symlink(javaLauncher.absolutePath, link.absolutePath)
        appendLog("Java: ${home.absolutePath}")
        return home
    }

    private fun lock(): JSONObject = JSONObject(File(prepareRoot, "research-lock.json").readText()).getJSONObject("minecraft")

    private val serverJar: File get() = File(staging, "server-$VERSION.jar")

    private suspend fun downloadGame(withSounds: Boolean) {
        step("Downloading Minecraft $VERSION's version file")
        val lock = lock()
        val versionDir = File(staging, "versions/$VERSION")
        val manifestFile = File(versionDir, "$VERSION.json")
        val accepted = buildList {
            add(lock.getString("manifest_sha1"))
            lock.optJSONArray("accepted_manifest_sha1")?.let { a -> for (i in 0 until a.length()) add(a.getString(i)) }
        }
        if (!(manifestFile.isFile && sha1(manifestFile) in accepted)) {
            var fetched = false
            for (sha in accepted) {
                if (runCatching { download("https://piston-meta.mojang.com/v1/packages/$sha/$VERSION.json", manifestFile, sha) }.isSuccess) {
                    fetched = true
                    break
                }
            }
            if (!fetched) throw IOException("Mojang's $VERSION version file could not be downloaded")
        }
        val manifest = JSONObject(manifestFile.readText())
        val downloads = manifest.getJSONObject("downloads")
        val jobs = mutableListOf<Fetch>()
        downloads.getJSONObject("client").let { jobs += Fetch(it.getString("url"), File(versionDir, "$VERSION.jar"), it.getString("sha1"), it.getLong("size")) }
        downloads.getJSONObject("server").let { jobs += Fetch(it.getString("url"), serverJar, it.getString("sha1"), it.getLong("size")) }
        val libraries = manifest.getJSONArray("libraries")
        for (i in 0 until libraries.length()) {
            val artifact = libraries.getJSONObject(i).optJSONObject("downloads")?.optJSONObject("artifact") ?: continue
            val path = artifact.getString("path")
            jobs += Fetch(artifact.getString("url"), File(staging, "libraries/$path"), artifact.getString("sha1"), artifact.getLong("size"))
        }
        val assetIndex = manifest.getJSONObject("assetIndex")
        val indexFile = File(staging, "assets/indexes/${assetIndex.getString("id")}.json")
        fetchAll(listOf(Fetch(assetIndex.getString("url"), indexFile, assetIndex.getString("sha1"), assetIndex.getLong("size"))), "the asset index")
        val objects = JSONObject(indexFile.readText()).getJSONObject("objects")
        for (key in objects.keys()) {
            if (!withSounds && key.startsWith("minecraft/sounds/")) continue
            val obj = objects.getJSONObject(key)
            val hash = obj.getString("hash")
            val relative = "assets/objects/${hash.take(2)}/$hash"
            jobs += Fetch("https://resources.download.minecraft.net/${hash.take(2)}/$hash", File(staging, relative), hash, obj.getLong("size"))
        }
        fetchAll(jobs, "Minecraft $VERSION")
    }

    private data class Fetch(val url: String, val file: File, val sha1: String, val size: Long)

    private suspend fun fetchAll(all: List<Fetch>, what: String) = coroutineScope {
        // Two entries for one file (assets with the same hash) would write the same partial file.
        val jobs = all.distinctBy { it.file.absolutePath }
        val total = jobs.sumOf { it.size }.coerceAtLeast(1)
        val done = AtomicLong()
        val gate = Semaphore(8)
        step("Downloading $what", 0f)
        jobs.map { fetch ->
            async {
                gate.withPermit {
                    ensureActive()
                    if (!(fetch.file.isFile && fetch.file.length() == fetch.size && sha1(fetch.file) == fetch.sha1)) {
                        download(fetch.url, fetch.file, fetch.sha1)
                    }
                    val now = done.addAndGet(fetch.size)
                    step("Downloading $what (${now / 1_048_576} / ${total / 1_048_576} MB)", now.toFloat() / total)
                }
            }
        }.awaitAll()
        appendLog("Downloaded $what: ${jobs.size} files")
    }

    /** Downloads [url] to [target], checked against [sha1]. A dropped connection resumes where
     * it stopped (HTTP Range), on a later try or a later Prepare, so a slow or unstable
     * connection gets there in the end instead of starting over. */
    private fun download(url: String, target: File, sha1: String) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.part")
        var last: Exception? = null
        repeat(8) { attempt ->
            if (attempt > 0) Thread.sleep((1500L * attempt * attempt).coerceAtMost(20_000L))
            try {
                val have = if (temp.isFile) temp.length() else 0L
                val request = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                downloadClient.newCall(request).execute().use { response ->
                    val append = have > 0 && response.code == 206
                    if (!response.isSuccessful) {
                        if (response.code == 416) temp.delete()
                        throw IOException("HTTP ${response.code} for $url")
                    }
                    response.body.byteStream().use { input ->
                        java.io.FileOutputStream(temp, append).use { input.copyTo(it, 1 shl 16) }
                    }
                }
                val got = sha1(temp)
                if (got != sha1) {
                    temp.delete()
                    throw IOException("Checksum mismatch for $url ($got)")
                }
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("Download failed: $url")
    }

    private fun sha1(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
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

    private fun runPrepare(javaHome: File, args: List<String>) {
        step(if (args.first() == "sounds") "Importing sounds" else "Preparing Horizon's resources (Java exporters, a few minutes)")
        appendLog("$ horizon-prepare ${args.joinToString(" ")}")
        val tmp = File(Paths.cache, "horizon-tmp").apply { mkdirs() }
        val process = ProcessBuilder(listOf(prepareBinary.absolutePath) + args)
            .directory(prepareRoot)
            .redirectErrorStream(true)
            .apply {
                environment().apply {
                    put("JAVA_HOME", javaShim.absolutePath)
                    put("POJARUSH_JAVA_HOME", javaHome.absolutePath)
                    put("PATH", "${javaShim.absolutePath}/bin:" + (get("PATH") ?: "/system/bin"))
                    put("HOME", privateRoot.absolutePath)
                    put("TMPDIR", tmp.absolutePath)
                    val heap = javaHeapMb.takeIf { it > 0 }
                    put("_JAVA_OPTIONS", "-Djava.io.tmpdir=${tmp.absolutePath} -Djava.awt.headless=true" + (heap?.let { " -Xmx${it}M" } ?: "") + weakDeviceJava())
                    heap?.let { put("HORIZON_PREPARE_HEAP", "${it}M") }
                    remove("LD_LIBRARY_PATH")
                }
            }
            .start()
        this.process = process
        val lastOutput = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        val stalled = java.util.concurrent.atomic.AtomicBoolean(false)
        val watchdog = scope.launch {
            while (true) {
                kotlinx.coroutines.delay(15_000)
                val idle = System.currentTimeMillis() - lastOutput.get()
                if (idle > PREPARE_STALL_MS) {
                    stalled.set(true)
                    appendLog("No output from horizon-prepare for ${idle / 60_000} minutes; stopping it.")
                    killTree(process)
                    break
                }
            }
        }
        process.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                lastOutput.set(System.currentTimeMillis())
                appendLog(line)
                if (line.startsWith("Exporting ") || line.startsWith("Running ") || line.startsWith("Copying ") || line.startsWith("Writing ") || line.startsWith("Compiling ") || line.startsWith("Importing ")) {
                    step(line)
                }
            }
        }
        val code = process.waitFor()
        watchdog.cancel()
        this.process = null
        if (stalled.get()) throw IOException("horizon-prepare stopped answering (low memory?). Lower the Java memory limit in Graphics or free RAM, then Prepare again; see ${gameLog.absolutePath}")
        if (code != 0) throw IOException("horizon-prepare stopped with exit code $code; see ${gameLog.absolutePath}")
    }

    fun stopRunningGame(context: Context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val name = context.packageName + ":horizon"
        val pids = am.runningAppProcesses.orEmpty().filter { it.processName == name }.map { it.pid }
        if (pids.isEmpty()) return
        pids.forEach { android.os.Process.killProcess(it) }
        val deadline = android.os.SystemClock.uptimeMillis() + 3000
        while (android.os.SystemClock.uptimeMillis() < deadline &&
            am.runningAppProcesses.orEmpty().any { it.processName == name }) {
            Thread.sleep(100)
        }
    }

    private val prewarmKeyFile get() = File(homeDir, "prewarm-key")
    private val revealFile get() = File(homeDir, "reveal")
    private var lastPrewarm = 0L

    fun isGameRunning(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val name = context.packageName + ":horizon"
        return am.runningAppProcesses.orEmpty().any { it.processName == name }
    }

    /// What a prewarmed game was started with: a change to any of it (renderer included) starts a new one.
    private fun keyOf(intent: Intent) = (
        intent.getStringArrayListExtra(HorizonActivity.EXTRA_ARGS).orEmpty() + listOf(
            intent.getStringExtra(HorizonActivity.EXTRA_GRAPHICS_API).orEmpty(),
            intent.getStringExtra(HorizonActivity.EXTRA_SKIN_MODEL).orEmpty(),
            intent.getStringExtra(HorizonActivity.EXTRA_DATE).orEmpty(),
        )
    ).joinToString("\u001f")

    @Volatile
    var exiting = false

    fun prewarm(context: Context, profile: Profile?, force: Boolean = false) {
        if (exiting || !isSupported() || !isPrepared()) return
        if (nativeBuildReady(context)) return
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && now - lastPrewarm < 700) return
        if (isGameRunning(context)) return
        if (!force && lastRunFailed()) return
        lastPrewarm = now
        runCatching {
            val intent = launchIntent(context, profile).putExtra(HorizonActivity.EXTRA_PREWARM, true)
            revealFile.delete()
            prewarmKeyFile.writeText(keyOf(intent))
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
    }

    private val restartHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var restartTask: Runnable? = null

    fun restartPrewarm(context: Context, profile: Profile?) {
        val app = context.applicationContext
        restartTask?.let(restartHandler::removeCallbacks)
        val task = Runnable {
            Thread {
                if (exiting) return@Thread
                if (isGameRunning(app)) stopRunningGame(app)
                lastPrewarm = 0L
                prewarm(app, profile, force = true)
            }.start()
        }
        restartTask = task
        restartHandler.postDelayed(task, 1200)
    }

    private fun lastRunFailed(): Boolean = runCatching {
        File(homeDir, "exit-code").takeIf { it.isFile }?.readText()?.trim()?.let { it.isNotEmpty() && it != "0" } ?: false
    }.getOrDefault(false)

    @Volatile private var lastPlay = 0L

    fun play(context: Context, profile: Profile?) {
        // Taps close together (or a tap while the game comes forward) start it once.
        val now = android.os.SystemClock.uptimeMillis()
        synchronized(this) {
            if (now - lastPlay < 3000) return
            lastPlay = now
        }
        val intent = launchIntent(context, profile)
        val warm = isGameRunning(context) && runCatching { prewarmKeyFile.readText() == keyOf(intent) }.getOrDefault(false)
        if (warm) {
            revealFile.writeText("1")
            context.startActivity(
                Intent(context, HorizonActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            )
        } else {
            stopRunningGame(context)
            runCatching { prewarmKeyFile.delete() }
            context.startActivity(intent)
        }
    }

    fun consumeReveal(): Boolean = revealFile.exists().also { if (it) revealFile.delete() }

    private fun modId(bytes: ByteArray): String? = runCatching {
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.firstOrNull { it.name == "horizon-mod.toml" }?.let {
                zip.bufferedReader().readText().lineSequence()
                    .map { line -> line.trim().replace(" ", "") }
                    .firstOrNull { line -> line.startsWith("id=\"") }
                    ?.removePrefix("id=\"")?.substringBefore('"')
            }
        }
    }.getOrNull()

    val builtinModsDir: File get() = File(privateRoot, ".builtin")
    private val publicBuiltinModsDir: File get() = File(modsDir, ".builtin")

    fun installBundledMods(context: Context) {
        // The bundled mods change only with the app: once installed for this build, a start
        // doesn't read them all again (it made Play stall for seconds on slow phones).
        val prefs = context.getSharedPreferences("bundled_mods", Context.MODE_PRIVATE)
        val build = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        val stamp = "${BuildConfig.VERSION_CODE}:$build"
        val installed = builtinModsDir.listFiles { f -> f.isFile && f.name.endsWith(".hmod") }.orEmpty().size
        if (prefs.getString("installed_build", "") == stamp && installed > 0) return
        runCatching {
            val names = context.assets.list("pojarush-mods").orEmpty().filter { it.endsWith(".hmod") }
            val bundled = names.associateWith { name -> context.assets.open("pojarush-mods/$name").use { it.readBytes() } }
            val ids = bundled.mapNotNull { (name, bytes) -> modId(bytes)?.let { it to name } }.toMap()
            builtinModsDir.mkdirs()
            runCatching { publicBuiltinModsDir.deleteRecursively() }
            modsDir.listFiles { f -> f.isFile && f.extension.equals("hmod", true) }.orEmpty().forEach { f ->
                val id = runCatching { modId(f.readBytes()) }.getOrNull()
                if (id != null && id in ids) runCatching { f.delete() }
            }
            builtinModsDir.listFiles { f -> f.isFile && f.name !in bundled }.orEmpty().forEach { runCatching { it.delete() } }
            bundled.forEach { (name, bytes) ->
                val target = File(builtinModsDir, name)
                val same = target.isFile && target.length() == bytes.size.toLong() && target.readBytes().contentEquals(bytes)
                if (!same) runCatching { target.writeBytes(bytes) }
            }
            prefs.edit().putString("installed_build", stamp).apply()
        }
    }

    fun removeLegacyBundledMods(context: Context) {
        val prefs = context.getSharedPreferences("bundled_mods", Context.MODE_PRIVATE)
        val key = "installed_pojarush_zoom.hmod"
        if (!prefs.getBoolean(key, false)) return
        runCatching { File(modsDir, "pojarush_zoom.hmod").delete() }
        prefs.edit().remove(key).apply()
    }

    private fun toggleDir(dir: File, enabled: Boolean) {
        val disabled = File(dir.parent, ".${dir.name}.disabled")
        if (!enabled) {
            if (dir.exists()) dir.renameTo(disabled)
        } else {
            if (disabled.exists()) disabled.renameTo(dir)
        }
    }

    private fun toggleFile(file: File, enabled: Boolean) {
        val disabled = File(file.parent, ".${file.name}.disabled")
        if (!enabled) {
            if (file.exists()) file.renameTo(disabled)
        } else {
            if (disabled.exists()) disabled.renameTo(file)
        }
    }

    fun nativeBuildReady(context: Context): Boolean = BuildConfig.STARLING && runCatching {
        Class.forName("io.github.juanluci.starling.PojarushHooks")
            .getMethod("nativeBuildReady", Context::class.java)
            .invoke(null, context) as Boolean
    }.getOrDefault(false)

    fun launchIntent(context: Context, profile: Profile?): Intent {
        ensureFolders()
        removeLegacyBundledMods(context)
        installBundledMods(context)
        com.wanderstest3.pojarush.controls.HudImages.installBundled(context)
        runCatching { com.wanderstest3.pojarush.Skins.buildPack(profile) }
        disableBuiltInCounter()
        privateRoot.mkdirs()
        toggleDir(modsDir, true)
        toggleDir(nativeModsDir, true)
        toggleFile(modsFile, true)
        runCatching { GameFiles.list(PackKind.MOD) }
        toggleDir(shaderPacksDir, true)
        disableOverlayForFpsMod()
        val args = arrayListOf(
            "--resources", resources.absolutePath,
            "--game-dir", gameDir.absolutePath,
            "--home", homeDir.absolutePath,
        )
        profile?.name?.takeIf { it.isNotBlank() }?.let { args += listOf("--name", it) }
        val session = File(privateRoot, "session.json")
        session.delete()
        if (profile != null && profile.microsoft && profile.accessToken.isNotBlank()) {
            val json = JSONObject()
                .put("name", profile.name)
                .put("uuid", profile.uuid.replace("-", ""))
                .put("access_token", profile.accessToken)
                .put("user_type", "msa")
            if (profile.xuid.isNotBlank()) json.put("xuid", profile.xuid)
            session.writeText(json.toString())
            runCatching { Os.chmod(session.absolutePath, "600".toInt(8)) }
            args += listOf("--session-file", session.absolutePath)
        }
        if (BuildConfig.STARLING && nativeBuildReady(context)) {
            val link = File(context.filesDir, "resources")
            runCatching {
                val current = runCatching { Os.readlink(link.absolutePath) }.getOrNull()
                if (current != resources.absolutePath) {
                    if (current != null || link.exists()) link.delete()
                    Os.symlink(resources.absolutePath, link.absolutePath)
                }
            }
            return Intent().setClassName(context, "io.github.juanluci.starling.GameActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return Intent(context, HorizonActivity::class.java)
            .putStringArrayListExtra(HorizonActivity.EXTRA_ARGS, args)
            .putExtra(HorizonActivity.EXTRA_GAME_DIR, gameDir.absolutePath)
            .putExtra(HorizonActivity.EXTRA_HOME, homeDir.absolutePath)
            .putExtra(HorizonActivity.EXTRA_LOGS, gameDir.absolutePath)
            .putExtra(HorizonActivity.EXTRA_CACHE, cacheRoot.apply { mkdirs() }.absolutePath)
            .putExtra(HorizonActivity.EXTRA_GRAPHICS_API, graphicsApi(context))
            .putExtra(HorizonActivity.EXTRA_SKIN_MODEL, com.wanderstest3.pojarush.controls.ControlSettings(context).skinModel)
            .putExtra(HorizonActivity.EXTRA_SKIN_PATH, profile?.takeIf { !it.microsoft }?.let { com.wanderstest3.pojarush.Skins.localFile(it).absolutePath }.orEmpty())
            .putExtra(HorizonActivity.EXTRA_DATE, com.wanderstest3.pojarush.controls.ControlSettings(context).gameDate)
    }

    /// The renderer the game opens: the setting, and OpenGL in automatic mode on a phone that
    /// reports no Vulkan (wgpu would otherwise try a Vulkan driver that is not there).
    fun graphicsApi(context: Context): String {
        val chosen = com.wanderstest3.pojarush.controls.ControlSettings(context).graphicsApi
        if (chosen != "auto") return chosen
        return if (com.wanderstest3.pojarush.ui.vulkanSupport(context) == null) "opengl" else "auto"
    }
}
