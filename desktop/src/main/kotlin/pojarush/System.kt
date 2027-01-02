package com.wanderstest3.pojarush.desktop

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.awt.Desktop
import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

val windows: Boolean = java.lang.System.getProperty("os.name").startsWith("Windows")

/** Where things are on a PC. */
object Places {
    /** What the launcher came with: the phone's assets and pictures, and the games' programs. */
    val program: File = File(java.lang.System.getProperty("compose.application.resources.dir") ?: java.lang.System.getProperty("pojarush.resources") ?: ".").absoluteFile
    val assets: File = File(program, "assets")
    val res: File = File(program, "res")
    val games: File = File(program, "games")

    /** The player's folder: worlds, packs, mods, versions and settings. */
    val home: File = java.lang.System.getProperty("pojarush.home")?.let(::File)
        ?: if (windows) File(java.lang.System.getenv("APPDATA") ?: java.lang.System.getProperty("user.home"), "Pojarush") else File(java.lang.System.getProperty("user.home"), ".pojarush")
    val files: File = File(home, "launcher")
    val cache: File = File(files, "cache").apply { mkdirs() }
}

object System {
    val context = Context()
    /** The launcher's window, which shared code knows as its activity. */
    val window = Activity()
    var frame: Frame? = null

    /** Opens a page in the browser, or a file's folder. */
    fun open(intent: Intent) {
        val what = (intent.extra(Intent.EXTRA_STREAM) as? Uri) ?: intent.data ?: return
        thread(isDaemon = true) {
            runCatching {
                if (what.scheme == "http" || what.scheme == "https") Desktop.getDesktop().browse(URI(what.toString()))
                else show(what.file())
            }.onFailure { Journal.write("WARN", "Pojarush", "Could not open $what", it) }
        }
    }

    /** Closes the launcher. */
    fun leave() {
        com.wanderstest3.pojarush.multiplayer.Terracotta.leave()
        kotlin.system.exitProcess(0)
    }

    fun show(file: File) {
        if (windows && file.isFile) ProcessBuilder("explorer.exe", "/select,", file.absolutePath).start()
        else Desktop.getDesktop().open(if (file.isDirectory) file else file.parentFile)
    }
}

/** What the launcher says of itself, in `launcher/pojarush.log`. */
object Journal {
    val file = File(Places.files, "pojarush.log")
    private val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    init {
        runCatching { if (file.length() > 2 * 1024 * 1024) file.renameTo(File(file.path + ".old")) }
    }

    @Synchronized
    fun write(level: String, tag: String, text: String, why: Throwable? = null): Int {
        val line = "${time.format(Date())} [$level] $tag: $text" + (why?.let { "\n" + it.stackTraceToString().trimEnd() } ?: "")
        println(line)
        runCatching {
            file.parentFile.mkdirs()
            file.appendText(line + "\n")
        }
        return 0
    }
}

object Toasts {
    class Words(val text: String, val until: Long)

    val shown = mutableStateListOf<Words>()

    fun show(text: String, millis: Int) {
        EventQueue.invokeLater {
            shown.removeAll { it.until < java.lang.System.currentTimeMillis() || it.text == text }
            shown += Words(text, java.lang.System.currentTimeMillis() + millis)
        }
    }
}

/** What Escape goes back from, the last one first. */
object Back {
    val steps = mutableStateListOf<() -> Unit>()
    fun press(): Boolean = steps.lastOrNull()?.also { it() } != null
}

/** The PC's own windows to choose files with. */
object Files {
    private val KINDS = mapOf("image/*" to listOf("png", "jpg", "jpeg", "webp", "gif"), "image/png" to listOf("png"), "video/*" to listOf("mp4", "webm", "mov", "mkv"), "application/zip" to listOf("zip"))

    fun open(kinds: List<String>, many: Boolean, answer: (List<Uri>) -> Unit) = EventQueue.invokeLater {
        val dialog = FileDialog(System.frame, "Pojarush", FileDialog.LOAD)
        dialog.isMultipleMode = many
        val endings = kinds.flatMap { KINDS[it] ?: emptyList() }
        if (endings.isNotEmpty() && kinds.all { it in KINDS }) {
            // Windows reads the names, and every other system asks.
            if (windows) dialog.file = endings.joinToString(";") { "*.$it" } else dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in endings }
        }
        dialog.isVisible = true
        answer(dialog.files.filter { it.isFile }.map(Uri::fromFile))
    }

    fun save(name: String, answer: (Uri?) -> Unit) = EventQueue.invokeLater {
        val dialog = FileDialog(System.frame, "Pojarush", FileDialog.SAVE)
        dialog.file = name
        dialog.isVisible = true
        answer(dialog.file?.let { Uri.fromFile(File(dialog.directory, it)) })
    }
}
