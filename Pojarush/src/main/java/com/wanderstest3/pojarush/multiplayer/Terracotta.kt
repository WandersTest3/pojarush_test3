package com.wanderstest3.pojarush.multiplayer

import android.content.Context
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.javaedition.Fetch
import com.wanderstest3.pojarush.javaedition.Fetcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.Writer
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** Friends in each other's worlds over the internet, with Terracotta by burningtnt: a program apart from the launcher
 * (terracotta/README.md), which runs beside the game and ends with it. */
object Terracotta {
    const val SITE = "https://github.com/burningtnt/Terracotta"
    const val CREDIT = "Terracotta (陶瓦联机) · burningtnt · GNU AGPL 3.0 · $SITE"

    sealed interface State {
        data object Off : State
        data class Downloading(val part: Float) : State
        /** Without [port], it waits for the player to open the world to the LAN. */
        data class Opening(val port: Int) : State
        data object Joining : State
        data class Hosting(val room: String, val players: List<String>) : State
        /** The friend's world answers at [address] on this phone. */
        data class Joined(val address: String, val players: List<String>) : State
        data class Failed(val reason: String) : State
    }

    /** What FoldCraftLauncher keeps of Terracotta's Android build, as it came from its author. */
    private const val LIBRARY = "https://raw.githubusercontent.com/FCL-Team/FoldCraftLauncher/c3080bb0f4df0207ef95754a6e850d160759d513/Terracotta/src/main/jniLibs/%s/libterracotta.so"
    private val LIBRARIES = mapOf(
        "arm64-v8a" to Pair("0f5de7f7732208bac23e1befa2a7c58e23f626dcefe2a6ea41d3fc0072a6a910", 7_781_192L),
        "armeabi-v7a" to Pair("dff9cdc2c6829b79b5f6db94ebccb968d7206db4710dcfb4e7f7da16ea887e66", 5_556_284L),
        "x86_64" to Pair("3f404d3edfc7feca5fdeb165ab79294d6dbcf9b59205b91b47eb0da151b8675c", 9_061_792L),
    )
    /** Where Minecraft tells the LAN about its worlds. */
    private const val LAN = 4445

    private val _state = MutableStateFlow<State>(State.Off)
    val state = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var port = 0

    private val abi: String get() = android.os.Build.SUPPORTED_ABIS.first { it in LIBRARIES && (it == "armeabi-v7a") != android.os.Process.is64Bit() }

    /** What the program reads of it: it is sixteen letters and numbers, whatever came with them when it was copied. */
    fun roomIn(text: String): String? = Regex("U/[0-9A-Z]{4}(-[0-9A-Z]{4}){3}").find(text.uppercase())?.value

    /** Makes a room for the world the player opens to the LAN: [log] is where the game says its port. */
    fun host(context: Context, player: String, log: File?) = run(context) { program ->
        port = 0
        val from = log?.length() ?: 0
        val before = log?.let { portIn(it, 0) } ?: 0
        if (program.ask("host\t$player") != "ok") throw IOException("Terracotta")
        DatagramSocket().use { socket ->
            follow(program) { state ->
                if (state != "host-scanning") return@follow
                // The world may have been opened before; then its port is the last one the game said.
                if (port == 0) port = log?.let { portIn(it, if (it.length() < from) 0 else from) }?.takeIf { it > 0 } ?: before
                _state.value = State.Opening(port)
                // On mobile data the game's own word to the LAN goes nowhere, so Terracotta hears it from here.
                if (port > 0) "[MOTD]Pojarush[/MOTD][AD]$port[/AD]".toByteArray().let { socket.send(DatagramPacket(it, it.size, InetAddress.getByName("127.0.0.1"), LAN)) }
            }
        }
    }

    /** The port of a world that the launcher didn't find by itself. */
    fun at(number: Int) {
        port = number
    }

    fun join(context: Context, room: String, player: String) = run(context) { program ->
        _state.value = State.Joining
        if (program.ask("join\t$room\t$player") != "ok") throw IOException("U/…")
        follow(program) { if (it.startsWith("guest-") && it != "guest-ok") _state.value = State.Joining }
    }

    fun leave() {
        job?.cancel()
        job = null
        _state.value = State.Off
    }

    private fun run(context: Context, block: suspend CoroutineScope.(Program) -> Unit) {
        val app = context.applicationContext
        job?.cancel()
        job = scope.launch {
            try {
                val library = library()
                Program(app, library).use { block(it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = State.Failed(e.message ?: e.toString())
            }
        }
    }

    private suspend fun library(): File {
        val (hash, size) = LIBRARIES.getValue(abi)
        val file = File(Paths.privateRoot, "terracotta/${hash.take(8)}/libterracotta.so")
        if (file.isFile && file.length() == size) return file
        _state.value = State.Downloading(0f)
        Fetcher.all(listOf(Fetch(LIBRARY.format(abi), file, hash, size))) { done, total -> _state.value = State.Downloading(done.toFloat() / total) }
        file.parentFile?.parentFile?.listFiles()?.forEach { if (it != file.parentFile && it.name != "data") it.deleteRecursively() }
        return file
    }

    /** Asks what it is doing until it ends or fails. */
    private suspend fun CoroutineScope.follow(program: Program, each: (String) -> Unit) {
        while (isActive) {
            val said = JSONObject(program.ask("state"))
            val now = said.getString("state")
            each(now)
            when (now) {
                "host-ok" -> _state.value = State.Hosting(said.getString("room"), players(said))
                "guest-ok" -> _state.value = State.Joined(said.getString("url"), players(said))
                "host-starting" -> _state.value = State.Joining
                "exception" -> throw IOException(FAILURES.getOrElse(said.optInt("type")) { "?" })
                "waiting" -> return
            }
            delay(1000)
        }
    }

    /** Terracotta's own names for what goes wrong, in its order. */
    private val FAILURES = listOf("The room did not answer", "The room was closed", "EasyTier stopped", "EasyTier stopped", "The world was closed", "The room answered something unknown")

    private fun players(said: JSONObject): List<String> {
        val list = said.optJSONArray("profiles") ?: return emptyList()
        return (0 until list.length()).mapNotNull { list.optJSONObject(it)?.optString("name")?.takeIf(String::isNotEmpty) }
    }

    /** The port the game last said, after [from] in its log: "Started serving on 51234". */
    internal fun portIn(log: File, from: Long): Int = runCatching {
        log.inputStream().use { input ->
            input.skip(from)
            input.bufferedReader().useLines { lines -> lines.mapNotNull { SAID.find(it) }.lastOrNull()?.groupValues?.get(1)?.toInt() ?: 0 }
        }
    }.getOrDefault(0)

    private val SAID = Regex("(?:Started serving on|Started on|hosted on port) \\[?(\\d{2,5})")

    /** The program itself, which answers each line with one. */
    private class Program(context: Context, library: File) : AutoCloseable {
        private val process: Process
        private val answers: BufferedReader
        private val asks: Writer

        init {
            val folder = File(Paths.privateRoot, "terracotta/data").apply { mkdirs() }
            val jar = File(folder, "terracotta.jar").apply {
                delete()
                context.assets.open("terracotta/terracotta.jar").use { input -> outputStream().use { input.copyTo(it) } }
                setReadOnly()
            }
            val java = "/system/bin/app_process" + if (android.os.Process.is64Bit()) "64" else "32"
            process = ProcessBuilder(java.takeIf { File(it).exists() } ?: "/system/bin/app_process", "/system/bin", "com.wanderstest3.terracotta.Main", library.path, folder.path)
                .redirectErrorStream(true).apply {
                    environment()["CLASSPATH"] = jar.path
                    environment().remove("LD_PRELOAD")
                    environment().remove("LD_LIBRARY_PATH")
                }.start()
            answers = process.inputStream.bufferedReader()
            asks = process.outputStream.writer()
            read()
        }

        /** What else it writes goes to the system's log. */
        private fun read(): String {
            while (true) {
                val line = answers.readLine() ?: throw IOException("Terracotta stopped (${runCatching { process.waitFor() }.getOrNull()})")
                if (line.startsWith(">")) return line.substring(1)
                android.util.Log.i("PojarushTerracotta", line)
            }
        }

        fun ask(what: String): String {
            asks.write(what + "\n")
            asks.flush()
            return read().also { if (it.startsWith("error\t")) throw IOException(it.substringAfter('\t')) }
        }

        override fun close() {
            process.destroy()
        }
    }
}
