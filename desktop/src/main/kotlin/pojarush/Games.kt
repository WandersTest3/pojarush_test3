package com.wanderstest3.pojarush.desktop

import com.wanderstest3.pojarush.multiplayer.Friends
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** The games that were opened, each a program of its own. */
object Games {
    enum class Kind { RUST, JAVA, FALCON }

    private val running = ConcurrentHashMap<Kind, Process>()
    /** What to do on the window's own thread when one ends, with how it did. */
    var ended: (Kind, Int) -> Unit = { _, _ -> }
    private val stopped = ConcurrentHashMap.newKeySet<Process>()

    fun isRunning(kind: Kind): Boolean = running[kind]?.isAlive == true
    val any: Boolean get() = Kind.entries.any(::isRunning)

    /** Opens one. What it says goes to [output], or nowhere. [log] is where the port of a world it opens to the LAN is told. */
    fun start(kind: Kind, command: List<String>, folder: File, environment: Map<String, String?>, output: File?, log: File, name: String) {
        stop(kind)
        output?.parentFile?.mkdirs()
        val process = ProcessBuilder(command).directory(folder.apply { mkdirs() }).redirectErrorStream(true)
            .redirectOutput(if (output != null) ProcessBuilder.Redirect.to(output) else ProcessBuilder.Redirect.DISCARD)
            .apply { environment.forEach { (key, value) -> if (value == null) environment().remove(key) else environment()[key] = value } }
            .start()
        running[kind] = process
        Friends.playing(System.context, log, name)
        thread(name = "game-$kind", isDaemon = true) {
            val code = process.waitFor()
            running.remove(kind, process)
            if (running.isEmpty()) Friends.stopped(System.context)
            val asked = stopped.remove(process)
            java.awt.EventQueue.invokeLater { ended(kind, if (asked) 0 else code) }
        }
    }

    fun stop(kind: Kind) {
        val process = running[kind] ?: return
        stopped += process
        end(process)
        process.waitFor()
    }

    fun end(process: Process) {
        process.descendants().forEach { it.destroyForcibly() }
        process.destroyForcibly()
    }
}
