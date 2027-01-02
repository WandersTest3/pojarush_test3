package com.wanderstest3.pojarush.horizon

import android.content.Context
import android.content.Intent
import android.system.Os
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
    /** The Minecraft the player chose among those there is an engine for. */
    var version by mutableStateOf(RustVersion.newest)
        private set
    val VERSION: String get() = version.game
    private val BUNDLE: String get() = version.bundle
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
    private val _state = MutableStateFlow<State>(State.Idle)
    val state = _state.asStateFlow()
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log = _log.asStateFlow()

    val privateRoot: File get() = File(Paths.privateRoot, "horizon")
    val prepareRoot: File get() = rootOf(version)
    private fun rootOf(version: RustVersion) = File(privateRoot, version.folder)
    val staging: File get() = File(privateRoot, "minecraft")
    private val javaShim: File get() = File(privateRoot, "java")
    val publicRoot: File get() = File(Paths.publicRoot, "horizon")
    /** The chosen version's own folder. */
    val gameDir: File get() = version.gameDir
    val homeDir: File get() = File(privateRoot, "home")
    val cacheRoot: File get() = File(privateRoot, if (version == RustVersion.newest) "cache" else "cache-$VERSION")
    val modsDir: File get() = version.modsDir
    /** The mods' settings, a folder for each mod, where the player reaches them. */
    val modDataDir: File get() = File(gameDir, "config")
    val resourcePacksDir: File get() = File(gameDir, "resourcepacks")
    val shaderPacksDir: File get() = File(gameDir, "shaderpacks")
    val modsFile: File get() = version.modsFile

    fun ensureFolders() {
        listOf(gameDir, modsDir, resourcePacksDir, shaderPacksDir, File(gameDir, "saves"), File(gameDir, "screenshots"), logsDir, modDataDir)
            .forEach { runCatching { it.mkdirs() } }
    }

    val resources: File get() = resourcesOf(version)
    private fun resourcesOf(version: RustVersion) = File(rootOf(version), ".local/horizon-client/${version.game}")
    val logsDir: File get() = File(gameDir, "logs")
    val crashDir: File get() = File(gameDir, "crash-reports")
    val gameLog: File get() = File(logsDir, "latest.log")

    private val nativeDir: File get() = Paths.nativeDir
    private val gameLibrary: File get() = File(nativeDir, "libhorizon_android.so")
    private val prepareBinary: File get() = File(nativeDir, version.prepareLibrary)
    private val javaLauncher: File get() = File(nativeDir, "libpojajava.so")

    fun isSupported(): Boolean =
        gameLibrary.isFile && prepareBinary.isFile && javaLauncher.isFile

    /** Whether the game files are there and in the format this version reads: older ones are
     * prepared again (from the Minecraft download kept on the phone) before the game opens. */
    fun isPrepared(of: RustVersion = version): Boolean =
        File(resourcesOf(of), "horizon-resources.json").isFile && preparedFormat(of) == of.format

    private fun preparedFormat(of: RustVersion): Int =
        runCatching { JSONObject(File(resourcesOf(of), "horizon-prepare.json").readText()).getInt("output_version") }.getOrDefault(0)

    fun choose(context: Context, of: RustVersion) {
        if (isBusy() || of == version) return
        RustVersion.save(context, of)
        version = of
        _state.value = State.Idle
        scope.launch {
            ensureFolders()
            GameDefaults.apply(context, of)
        }
    }

    /** What preparing [of] took, given back. */
    fun removePrepared(of: RustVersion) {
        if (isBusy()) return
        rootOf(of).deleteRecursively()
        File(staging, "versions/${of.game}").deleteRecursively()
        File(staging, "server-${of.game}.jar").delete()
        com.wanderstest3.pojarush.javaedition.Components.find(of.engine)?.let(com.wanderstest3.pojarush.javaedition.Components::remove)
        runCatching { removeUnused() }
        changes++
    }

    /** Deletes the downloads, most of them sounds, that no version left here is made from. */
    private fun removeUnused() {
        val left = File(staging, "versions").listFiles().orEmpty().filter { it.isDirectory }.map { JSONObject(File(it, "${it.name}.json").readText()) }
        val libraries = left.flatMap { version ->
            val list = version.getJSONArray("libraries")
            (0 until list.length()).mapNotNull { list.getJSONObject(it).optJSONObject("downloads")?.optJSONObject("artifact")?.optString("path") }
        }.mapTo(HashSet()) { File(staging, "libraries/$it").path }
        val indexes = left.map { File(staging, "assets/indexes/${it.getJSONObject("assetIndex").getString("id")}.json") }
        val objects = indexes.filter { it.isFile }.flatMap { index ->
            JSONObject(index.readText()).getJSONObject("objects").let { all -> all.keys().asSequence().map { all.getJSONObject(it).getString("hash") }.toList() }
        }.toHashSet()
        File(staging, "libraries").walkBottomUp().forEach { if (it.isFile && it.path !in libraries || it.isDirectory && it.list().isNullOrEmpty()) it.delete() }
        File(staging, "assets/indexes").listFiles().orEmpty().forEach { if (it !in indexes) it.delete() }
        File(staging, "assets/objects").walkBottomUp().forEach { if (it.isFile && it.name !in objects || it.isDirectory && it.list().isNullOrEmpty()) it.delete() }
    }

    /** How much space [of] takes. */
    fun sizeOf(of: RustVersion): Long = sizeOf(rootOf(of)) + (of.engineFile?.length() ?: 0L)

    /** Downloads the chosen version's engine, for a player who has everything else of it. */
    fun fetchEngine(context: Context) {
        if (isBusy()) return
        val app = context.applicationContext
        com.wanderstest3.pojarush.KeepAliveService.start(app, com.wanderstest3.pojarush.PrepareKeepAliveService::class.java)
        step("Minecraft $VERSION")
        job = scope.launch {
            runCatching { engine(app) }.onSuccess { _state.value = State.Done }.onFailure { e ->
                if (e !is kotlinx.coroutines.CancellationException) _state.value = State.Failed(e.message ?: e.javaClass.simpleName)
            }
            com.wanderstest3.pojarush.KeepAliveService.stop(app, com.wanderstest3.pojarush.PrepareKeepAliveService::class.java)
        }
    }

    private fun engine(context: Context) = version.fetchEngine(context) { done, total ->
        step("Downloading Minecraft $VERSION's engine (${done / 1_048_576} / ${(total + 1_048_575) / 1_048_576} MB)", done.toFloat() / total.coerceAtLeast(1))
    }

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

    private fun step(text: String, progress: Float? = null) {
        _state.value = State.Running(text, progress)
    }

    @Volatile private var javaHeapMb = 0

    /** On a 32-bit phone or one with little memory, the Java exporters run with the serial
     * collector and the quick compiler only: less memory and less time spent compiling, which
     * is most of a short run there. A 32-bit Java also has to leave out the profile of exception
     * handlers: it marks them in the wrong word of memory, over and over, and never ends. */
    private fun weakDeviceJava(): String {
        val small = totalMemory in 1 until 4L * 1024 * 1024 * 1024
        return when {
            !android.os.Process.is64Bit() -> " -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:-ProfileExceptionHandlers"
            small -> " -XX:+UseSerialGC"
            else -> ""
        }
    }

    private val totalMemory: Long get() = runCatching {
        val info = android.app.ActivityManager.MemoryInfo()
        (appContext?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.getMemoryInfo(info)
        info.totalMem
    }.getOrDefault(0L)

    @Volatile private var appContext: Context? = null

    /** When the app starts, before anything here is asked for. */
    fun attach(context: Context) {
        appContext = context
        version = RustVersion.load(context)
    }

    /** How much of Minecraft's sounds is downloaded. */
    enum class Sounds { ALL, NO_MUSIC, NONE }

    /** What the last preparation took of the sounds, for doing it again the same way. */
    fun lastSounds(context: Context): Sounds {
        val prefs = context.getSharedPreferences("pojarush_prepare", Context.MODE_PRIVATE)
        return Sounds.entries.firstOrNull { it.name == prefs.getString("sound_files", null) } ?: if (prefs.getBoolean("sounds", true)) Sounds.ALL else Sounds.NONE
    }

    /** Whether the game was downloaded before, though something of it may be missing now. */
    fun wasPrepared(of: RustVersion = version): Boolean = File(rootOf(of), ".local/horizon-client").isDirectory

    private val fileList: File get() = File(prepareRoot, ".pojarush-files")

    private fun listFiles() = runCatching {
        fileList.writeText(resources.walkTopDown().filter { it.isFile }.joinToString("\n") { it.relativeTo(resources).invariantSeparatorsPath })
    }

    /** Whether a file of the game's is gone since it was prepared. Not on the main thread. */
    fun lacksFiles(): Boolean {
        if (!isPrepared()) return true
        if (!fileList.isFile) listFiles()
        return runCatching { fileList.useLines { lines -> lines.any { it.isNotEmpty() && !File(resources, it).isFile } } }.getOrDefault(false)
    }

    /** The game was just downloaded for the first time: the player is asked whether to open it. */
    var ready by mutableStateOf(false)
    /** Goes up when something of a version is removed. */
    var changes by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    /** [again]: the game is prepared, and only its sounds are wanted. */
    fun prepare(context: Context, sounds: Sounds, ask: Boolean = false, again: Boolean = false) {
        if (isBusy()) return
        ready = false
        context.getSharedPreferences("pojarush_prepare", Context.MODE_PRIVATE).edit().putString("sound_files", sounds.name).apply()
        val chosen = com.wanderstest3.pojarush.controls.ControlSettings(context).javaHeapMb
        javaHeapMb = if (android.os.Process.is64Bit()) chosen else (if (chosen > 0) chosen else 1024).coerceAtMost(1024)
        _log.value = emptyList()
        deviceInfo(context).lines().filter { it.isNotBlank() }.forEach(::appendLog)
        val app = context.applicationContext
        com.wanderstest3.pojarush.KeepAliveService.start(app, com.wanderstest3.pojarush.PrepareKeepAliveService::class.java)
        job = scope.launch {
            runCatching {
                if (!isSupported()) throw IOException("This APK has no Horizon libraries for this device. Install the Pojarush APK that matches it (arm64-v8a or armeabi-v7a).")
                engine(context)
                installBundle(context)
                val javaHome = findJava(context)
                val objects = downloadGame(sounds)
                if (!again) runPrepare(javaHome, listOf("--prepare", "--root", prepareRoot.absolutePath, "--minecraft-dir", staging.absolutePath, "--server-jar", serverJar.absolutePath))
                step("Importing sounds")
                when (sounds) {
                    Sounds.ALL -> runPrepare(javaHome, listOf("sounds", "--minecraft-dir", staging.absolutePath, "--root", prepareRoot.absolutePath))
                    Sounds.NO_MUSIC -> importSounds(objects)
                    Sounds.NONE -> {}
                }
                if (!isPrepared()) throw IOException("horizon-prepare finished without horizon-resources.json")
                listFiles()
            }.onSuccess {
                ensureFolders()
                appendLog("Ready: ${resources.absolutePath}")
                ready = ask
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

    /** What horizon-prepare does with the sounds, for a download without the music, which it refuses. */
    private fun importSounds(objects: Map<String, String>) {
        val wanted = objects.filterKeys { it == "minecraft/sounds.json" || it.startsWith("minecraft/sounds/") && !com.wanderstest3.pojarush.javaedition.Installer.isMusic(it) }
        val done = objects.keys.filter { com.wanderstest3.pojarush.javaedition.Installer.isMusic(it) }
        done.forEach { File(resources, "assets/$it").delete() }
        wanted.forEach { (name, hash) ->
            val from = File(staging, "assets/objects/${hash.take(2)}/$hash")
            val to = File(resources, "assets/$name")
            if (to.length() != from.length()) from.copyTo(to.apply { parentFile?.mkdirs() }, overwrite = true)
        }
        appendLog("Sounds without the music: ${wanted.size} files")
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
        context.cacheDir.listFiles()?.filter { it.name != "shared" && it.name != "http" }?.let { list += it }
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

    /** What the logs are about: the game of one area, or both. */
    enum class LogsOf { RUST, JAVA, BOTH }

    /** An account's token, which old versions of Minecraft write in their logs. */
    private fun hidden(bytes: ByteArray): ByteArray {
        var text = String(bytes, Charsets.UTF_8)
        com.wanderstest3.pojarush.Accounts.profile.value?.accessToken?.takeIf { it.length > 8 }?.let { text = text.replace(it, "***") }
        return text.replace(Regex("(token:|accessToken[ =:,\"]+)[A-Za-z0-9._-]{9,}"), "$1***").toByteArray()
    }

    /** What Minecraft Java leaves in [version]'s folder. */
    private fun javaLogs(context: Context, version: com.wanderstest3.pojarush.javaedition.InstalledVersion, add: (String, ByteArray) -> Unit) {
        val folder = File(version.gameDir, "logs")
        add("java/version.txt", "${version.id}\n${version.label}\n${version.settings.json()}\nMods: ${File(version.gameDir, "mods").list().orEmpty().sorted().joinToString(", ")}\n".toByteArray())
        for (file in listOf(File(folder, "pojarush.log"), File(folder, "latest.log"))) if (file.isFile) add("java/${file.name}", hidden(tail(file, 2 * 1024 * 1024)))
        folder.listFiles { f -> f.name.startsWith("hs_err") }.orEmpty().sortedByDescending { it.lastModified() }.take(2).forEach { add("java/${it.name}", hidden(tail(it, 256 * 1024))) }
        File(version.gameDir, "crash-reports").listFiles { f -> f.isFile }.orEmpty().sortedByDescending { it.lastModified() }.take(3).forEach { add("java/crash-reports/${it.name}", hidden(tail(it, 512 * 1024))) }
        com.wanderstest3.pojarush.javaedition.JavaFiles.home.listFiles { f -> f.isFile && f.name.startsWith("android-") }.orEmpty().sortedByDescending { it.lastModified() }.take(2).forEach { add("java/${it.name}", tail(it, 512 * 1024)) }
        add("java/exits.txt", com.wanderstest3.pojarush.javaedition.JavaExit.history(context).toByteArray())
    }

    fun collectLogs(
        context: android.content.Context, name: String = "pojarush-logs.zip", of: LogsOf = LogsOf.BOTH,
        javaVersion: com.wanderstest3.pojarush.javaedition.InstalledVersion? = com.wanderstest3.pojarush.javaedition.Versions.selected,
    ): File {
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
            java.io.File(com.wanderstest3.pojarush.Paths.publicRoot, "falcon/latest.log").takeIf { it.isFile }?.let { add("falcon/latest.log", tail(it, 512 * 1024)) }
            if (of != LogsOf.RUST && javaVersion != null) runCatching { javaLogs(context, javaVersion, ::add) }
            if (of != LogsOf.JAVA) {
            add("version.txt", "Minecraft $VERSION\n".toByteArray())
            prepareRoot.walkTopDown().maxDepth(5)
                .filter { it.isFile && it.name.endsWith(".log") }
                .sortedByDescending { it.lastModified() }.take(8)
                .forEach { f ->
                    add("prepare/${f.relativeTo(prepareRoot).invariantSeparatorsPath}", tail(f, 256 * 1024))
                }
            if (gameLog.isFile) add(gameLog.name, tail(gameLog, 2 * 1024 * 1024))
            if (ModCompiler.log.isFile) add("mod-compiler.log", tail(ModCompiler.log, 128 * 1024))
            add("exits.txt", GameExit.history(context).toByteArray())
            logsDir.listFiles { f -> f.isFile && f.name != "latest.log" }
                .orEmpty().sortedByDescending { it.lastModified() }.take(3)
                .forEach { add("logs/${it.name}", it.readBytes()) }
            crashDir.listFiles { f -> f.isFile }
                .orEmpty().sortedByDescending { it.lastModified() }.take(3)
                .forEach { add("crash-reports/${it.name}", it.readBytes()) }
            }
            runCatching {
                val process = ProcessBuilder("logcat", "-d", "-t", "4000").redirectErrorStream(true).start()
                add("logcat.txt", process.inputStream.readBytes())
            }
        }
        return zip
    }

    /** The last [limit] bytes of a file, whatever its size. */
    private fun tail(file: File, limit: Int): ByteArray = java.io.RandomAccessFile(file, "r").use { f ->
        val size = f.length()
        val bytes = ByteArray(minOf(size, limit.toLong()).toInt())
        f.seek(size - bytes.size)
        f.readFully(bytes)
        bytes
    }

    fun readTail(file: File, lines: Int = 400): String =
        runCatching { String(tail(file, 256 * 1024), Charsets.UTF_8).lines().takeLast(lines).joinToString("\n") }.getOrDefault("")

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

    /** Gives the assets' names and hashes. */
    private suspend fun downloadGame(sounds: Sounds): Map<String, String> {
        step("Downloading Minecraft $VERSION's version file")
        val lock = lock()
        val versionDir = File(staging, "versions/$VERSION")
        val manifestFile = File(versionDir, "$VERSION.json")
        val accepted = buildList {
            add(lock.getString("manifest_sha1"))
            lock.optJSONArray("accepted_manifest_sha1")?.let { a -> for (i in 0 until a.length()) add(a.getString(i)) }
        }
        if (!(manifestFile.isFile && sha1(manifestFile) in accepted)) {
            var failed: Throwable? = null
            var fetched = false
            // The other address is of the same files.
            for (site in listOf("piston-meta.mojang.com", "launchermeta.mojang.com")) for (sha in accepted) {
                if (fetched) break
                runCatching { download("https://$site/v1/packages/$sha/$VERSION.json", manifestFile, sha, 3) }.onSuccess { fetched = true }.onFailure { failed = it }
            }
            if (!fetched) throw IOException("Mojang's $VERSION version file could not be downloaded (${failed?.message ?: failed?.javaClass?.simpleName})", failed)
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
        val names = HashMap<String, String>()
        for (key in objects.keys()) {
            val obj = objects.getJSONObject(key)
            val hash = obj.getString("hash")
            names[key] = hash
            if (sounds == Sounds.NONE && key.startsWith("minecraft/sounds/")) continue
            if (sounds == Sounds.NO_MUSIC && com.wanderstest3.pojarush.javaedition.Installer.isMusic(key)) continue
            val relative = "assets/objects/${hash.take(2)}/$hash"
            jobs += Fetch("https://resources.download.minecraft.net/${hash.take(2)}/$hash", File(staging, relative), hash, obj.getLong("size"))
        }
        fetchAll(jobs, "Minecraft $VERSION")
        return names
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
    private fun download(url: String, target: File, sha1: String, tries: Int = 8) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.part")
        var last: Exception? = null
        repeat(tries) { attempt ->
            if (attempt > 0) Thread.sleep((1500L * attempt * attempt).coerceAtMost(20_000L))
            try {
                val have = if (temp.isFile) temp.length() else 0L
                val request = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                Http.downloads.newCall(request).execute().use { response ->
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
                    // Four exporters at once, each a Java of up to 1 GB, are more than a phone of 2 GB
                    // has: Android closed the launcher near the end. One after another they fit.
                    if (totalMemory in 1 until 3L * 1024 * 1024 * 1024) put("HORIZON_PREPARE_JOBS", "1")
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

    private fun gamePids(context: Context): List<Int> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val name = context.packageName + ":horizon"
        return am.runningAppProcesses.orEmpty().filter { it.processName == name }.map { it.pid }
    }

    fun isGameRunning(context: Context): Boolean = gamePids(context).isNotEmpty()

    /** Ends a game still running (not on the main thread): one that is closing by itself gets
     * [grace] milliseconds to finish saving its world. */
    fun stopRunningGame(context: Context, grace: Long = 0L) {
        fun waitGone(millis: Long): Boolean {
            val until = android.os.SystemClock.uptimeMillis() + millis
            while (isGameRunning(context)) {
                if (android.os.SystemClock.uptimeMillis() >= until) return false
                Thread.sleep(60)
            }
            return true
        }
        if (waitGone(grace)) return
        GameExit.closed()
        gamePids(context).forEach { android.os.Process.killProcess(it) }
        waitGone(3000)
    }

    @Volatile private var lastPlay = 0L

    /** Starts the game (not on the main thread). Taps close together start it once: false for
     * the ones that don't. */
    fun play(context: Context, profile: Profile?): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        synchronized(this) {
            if (now - lastPlay < 3000) return false
            lastPlay = now
        }
        stopRunningGame(context, grace = 4000)
        GameDefaults.apply(context)
        archiveLog(com.wanderstest3.pojarush.controls.ControlSettings(context).cleanLogs)
        val fade = android.app.ActivityOptions.makeCustomAnimation(context, android.R.anim.fade_in, android.R.anim.fade_out)
        com.wanderstest3.pojarush.ui.Openings.leave()
        com.wanderstest3.pojarush.music.MusicOnScreen.giveWay(context)
        context.startActivity(launchIntent(context, profile), fade.toBundle())
        return true
    }

    /** The mods whose work the game does itself since 3.0.0: they are neither offered nor kept. */
    val inTheGame = setOf("pojarush_fps", "pojarush_modmenu", "pojarush_shaders", "pojarush_zoom")

    /** The SHA-256 of the catalog's files this game refuses (`only=` names the one version that
     * does), which it would only find out after compiling them. */
    private val outdated: List<Pair<String, String>> by lazy {
        appContext?.assets?.open("outdated-mods.txt")?.bufferedReader()?.useLines { lines ->
            lines.map { it.substringBefore(' ') to it.substringAfter(" only=", "") }.toList()
        }.orEmpty()
    }
    val outdatedMods: Set<String> get() = outdatedMods(version)
    fun outdatedMods(of: RustVersion): Set<String> = outdated.filter { it.second.isEmpty() || it.second == of.game }.mapTo(HashSet()) { it.first }

    /** The standard library the game links WebAssembly mods with, out of the APK's assets: the
     * game reads it as a file. */
    private val wasmStd: File get() = File(privateRoot, "horizon-wasm-std.wasm")

    private fun installWasmStd(context: Context) {
        val prefs = context.getSharedPreferences("bundled_mods", Context.MODE_PRIVATE)
        val stamp = "${BuildConfig.VERSION_CODE}:" + runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        if (wasmStd.isFile && prefs.getString("wasm_std_build", "") == stamp) return
        runCatching {
            val temp = File(wasmStd.parentFile, ".${wasmStd.name}.part")
            context.assets.open(wasmStd.name).use { input -> temp.outputStream().use { input.copyTo(it) } }
            if (!temp.renameTo(wasmStd)) throw IOException("Could not install ${wasmStd.name}")
            prefs.edit().putString("wasm_std_build", stamp).apply()
        }.onFailure { Log.w(TAG, "WebAssembly mods are off: ${it.message}") }
    }

    fun launchIntent(context: Context, profile: Profile?): Intent {
        privateRoot.mkdirs()
        ensureFolders()
        installWasmStd(context)
        // Turns on what was put in the mods folder by hand.
        runCatching { GameFiles.list(PackKind.MOD) }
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
        if (profile != null && !profile.microsoft) com.wanderstest3.pojarush.Skins.prepareForGame(profile)
        com.wanderstest3.pojarush.multiplayer.Friends.destination(version.game)?.let { args += listOf("--quickPlayMultiplayer", it) }
        val engine = version.engineFile
        return Intent(context, if (engine == null) HorizonActivity::class.java else DownloadedEngineActivity::class.java)
            .putStringArrayListExtra(HorizonActivity.EXTRA_ARGS, args)
            .putExtra(HorizonActivity.EXTRA_ENGINE, engine?.absolutePath)
            .putExtra(HorizonActivity.EXTRA_GAME_DIR, gameDir.absolutePath)
            .putExtra(HorizonActivity.EXTRA_HOME, homeDir.absolutePath)
            .putExtra(HorizonActivity.EXTRA_LOGS, gameDir.absolutePath)
            .putExtra(HorizonActivity.EXTRA_CACHE, cacheRoot.apply { mkdirs() }.absolutePath)
            .putExtra(HorizonActivity.EXTRA_WASM_STD, wasmStd.absolutePath)
            .putExtra(HorizonActivity.EXTRA_DEFAULTS, GameDefaults.folder(context).absolutePath)
            .putExtra(HorizonActivity.EXTRA_GRAPHICS_API, graphicsApi(context))
            .putExtra(HorizonActivity.EXTRA_SKIN_MODEL, com.wanderstest3.pojarush.controls.ControlSettings(context).skinModel)
            .putExtra(HorizonActivity.EXTRA_SKIN_PATH, profile?.takeIf { !it.microsoft }?.let { com.wanderstest3.pojarush.Skins.gameFile(it).absolutePath }.orEmpty())
            .putExtra(HorizonActivity.EXTRA_CAPE_PATH, profile?.takeIf { !it.microsoft }?.let { com.wanderstest3.pojarush.Skins.gameCape(it) }?.absolutePath.orEmpty())
            .putExtra(HorizonActivity.EXTRA_DATE, com.wanderstest3.pojarush.controls.ControlSettings(context).gameDate)
    }

    /// The renderer the game opens: the setting, and OpenGL in automatic mode on a phone that
    /// reports no Vulkan (wgpu would otherwise try a Vulkan driver that is not there).
    fun graphicsApi(context: Context): String {
        val chosen = com.wanderstest3.pojarush.controls.ControlSettings(context).graphicsApi
        // Said even in automatic mode: the game's own video settings may ask for OpenGL.
        if (chosen != "vulkan" && OpenGl.broken(context)) return "vulkan"
        if (chosen != "auto") return chosen
        return if (com.wanderstest3.pojarush.ui.vulkanSupport(context) == null || OpenGl.instead(context)) "opengl" else "auto"
    }
}
