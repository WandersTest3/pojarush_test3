package com.wanderstest3.pojarush.multiplayer

import android.content.Context
import com.wanderstest3.pojarush.Http
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.Tar
import com.wanderstest3.pojarush.desktop.windows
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
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.URLEncoder
import java.util.zip.GZIPInputStream

/** Friends in each other's worlds over the internet, with Terracotta by burningtnt: its program for a PC, which is asked
 * for things over a page of its own on this computer. */
object Terracotta {
    const val SITE = "https://github.com/burningtnt/Terracotta"
    const val CREDIT = "Terracotta (陶瓦联机) · burningtnt · GNU AGPL 3.0 · $SITE"

    sealed interface State {
        data object Off : State
        data class Downloading(val part: Float) : State
        data object Opening : State
        data object Joining : State
        data class Hosting(val room: String, val players: List<String>) : State
        /** The friend's world answers at [address] on this computer. */
        data class Joined(val address: String, val players: List<String>) : State
        data class Failed(val reason: String) : State
    }

    private const val VERSION = "0.4.2"
    /** Each build as its author gives it, and what HMCL knows it by. */
    private val BUILDS = mapOf(
        true to Triple("windows-x86_64", "6a98f524d4f00373696517306af8aa50d01d55ce4eadb27e9e4bc2f882707a0b5f20d5d4c33371d1459dcf5bf144ffed9beb414202d9ccf32b11dbbfcf19d650", "terracotta-$VERSION-windows-x86_64.exe"),
        false to Triple("linux-x86_64", "d326ad95815d04568d485b5038e40ffc47ca54292fa0925eee6f5cea014024f901d661708aac2a743037b990882ad82b4d0b7bb03dc3b2fe720dbf0f3efe1c98", "terracotta-$VERSION-linux-x86_64"),
    )
    /** Where Minecraft tells the LAN about its worlds. */
    const val LAN = 4445
    private val GROUP = InetAddress.getByName("224.0.2.60")
    private const val TRIES = 5

    private val _state = MutableStateFlow<State>(State.Off)
    val state = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    fun roomIn(text: String): String? = Regex("U/[0-9A-Z]{4}(-[0-9A-Z]{4}){3}").find(text.uppercase())?.value

    /** Makes a room whose server is at [port] of this computer (Door). */
    fun host(context: Context, player: String, port: Int) = run { program ->
        _state.value = State.Opening
        program.ask("state/scanning?player=" + text(player))
        MulticastSocket().use { socket ->
            // Not further than this computer.
            socket.timeToLive = 0
            val here = InetAddress.getByName("127.0.0.1")
            follow(program) { state ->
                if (state != "host-scanning") return@follow
                val said = "[MOTD]Pojarush[/MOTD][AD]$port[/AD]".toByteArray()
                for (to in listOf(here, GROUP)) runCatching { socket.send(DatagramPacket(said, said.size, to, LAN)) }
            }
        }
    }

    /** A room that was just made takes its time to be found, and Terracotta only looks for fifteen seconds. */
    fun join(context: Context, room: String, player: String) = run { program ->
        for (left in TRIES downTo 1) {
            _state.value = State.Joining
            program.ask("state/guesting?room=${text(room)}&player=${text(player)}")
            try {
                follow(program) { if (it.startsWith("guest-") && it != "guest-ok") _state.value = State.Joining }
                return@run
            } catch (e: NoAnswer) {
                if (left == 1) throw e
                program.ask("state/ide")
            }
        }
    }

    fun leave() {
        job?.cancel()
        job = null
        _state.value = State.Off
    }

    private class NoAnswer : IOException(FAILURES[0])

    private fun text(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun run(block: suspend CoroutineScope.(Program) -> Unit) {
        val before = job
        before?.cancel()
        job = scope.launch {
            before?.join()
            try {
                Program(program()).use { block(it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = State.Failed(e.message ?: e.toString())
            }
        }
    }

    private suspend fun program(): File {
        val (name, hash, file) = BUILDS.getValue(windows)
        val folder = File(Paths.privateRoot, "terracotta/$VERSION")
        val program = File(folder, file)
        if (File(folder, ".done").isFile && program.isFile) return program
        _state.value = State.Downloading(0f)
        val packed = File(folder, "package.tar.gz")
        Fetcher.all(listOf(Fetch("$SITE/releases/download/v$VERSION/terracotta-$VERSION-$name-pkg.tar.gz", packed, hash))) { done, total -> if (total > 0) _state.value = State.Downloading(done.toFloat() / total) }
        GZIPInputStream(packed.inputStream().buffered()).use { Tar.unpack(it, folder) }
        packed.delete()
        program.setExecutable(true)
        File(folder, ".done").createNewFile()
        return program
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
                "host-starting" -> _state.value = State.Opening
                "exception" -> throw if (said.optInt("type") == 0) NoAnswer() else IOException(FAILURES.getOrElse(said.optInt("type")) { "?" })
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

    /** The program itself. One that is already open, of another launcher's, answers for this one too. */
    private class Program(file: File) : AutoCloseable {
        private val process: Process
        private val port: Int

        init {
            val told = File(Paths.cache, "terracotta-port.json").apply { delete() }
            process = ProcessBuilder(file.path, if (windows) "--hmcl2" else "--hmcl", told.path).directory(file.parentFile).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            val end = System.currentTimeMillis() + 30_000
            while (!told.isFile) {
                if (System.currentTimeMillis() > end) {
                    process.destroyForcibly()
                    throw IOException("Terracotta did not open")
                }
                Thread.sleep(100)
            }
            port = JSONObject(told.readText()).getInt("port")
        }

        fun ask(what: String): String = Http.downloads.newCall(Request.Builder().url("http://127.0.0.1:$port/$what").build()).execute().use {
            if (!it.isSuccessful) throw IOException("Terracotta: HTTP ${it.code}")
            it.body.string()
        }

        override fun close() {
            runCatching { ask("state/ide") }
            if (process.isAlive) {
                runCatching { ask("panic?peaceful=true") }
                if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
            }
        }
    }
}
