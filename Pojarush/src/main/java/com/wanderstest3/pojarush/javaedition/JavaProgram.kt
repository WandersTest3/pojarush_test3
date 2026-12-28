package com.wanderstest3.pojarush.javaedition

import com.wanderstest3.pojarush.Paths
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Java programs without a window, in a process of their own: the mod loaders' installers. */
object JavaProgram {
    private val launcher: File get() = File(Paths.nativeDir, "libpojajava.so")
    private val running = CopyOnWriteArrayList<Process>()

    /** The folder of Java [major], downloaded if it isn't there. */
    fun home(major: Int): File {
        val component = Components.java(major) ?: throw IOException("There is no Java $major for this phone")
        if (!component.installed && !(component.present && Components.all.isEmpty())) {
            Components.install(component) { done -> Work.step("Java $major (${done / 1_048_576} / ${component.size / 1_048_576} MB)", done.toFloat() / component.size.coerceAtLeast(1)) }
        }
        return component.folder
    }

    /** Runs [arguments] (the class path and the main class first) and gives what it printed, the last lines. */
    fun run(major: Int, arguments: List<String>, folder: File, heapMb: Int = 768, line: (String) -> Unit = {}): List<String> {
        // Java's compiler crashes on some phones: with less of it, and then without it, everything takes longer but ends.
        for (option in listOf("", "-XX:TieredStopAtLevel=1")) {
            try {
                return once(major, listOf(option).filter { it.isNotEmpty() } + arguments, folder, heapMb, line)
            } catch (e: Crashed) {
                android.util.Log.w("PojarushJava", "Again after: ${e.message}")
            }
        }
        return once(major, listOf("-Xint") + arguments, folder, heapMb, line)
    }

    /** It was ended by a signal, and not by itself. */
    private class Crashed(message: String) : IOException(message)

    private fun once(major: Int, arguments: List<String>, folder: File, heapMb: Int, line: (String) -> Unit): List<String> {
        val home = home(major)
        val temp = JavaFiles.temp.apply { mkdirs() }
        val process = ProcessBuilder(
            listOf(launcher.absolutePath, "-Xmx${heapMb}M", "-XX:+UseSerialGC", "-Djava.awt.headless=true", "-Djava.io.tmpdir=$temp", "-Duser.home=$temp") + arguments,
        ).directory(folder.apply { mkdirs() }).redirectErrorStream(true).apply {
            environment().apply {
                put("POJARUSH_JAVA_HOME", home.absolutePath)
                put("JAVA_HOME", home.absolutePath)
                put("HOME", temp.absolutePath)
                put("TMPDIR", temp.absolutePath)
                remove("LD_LIBRARY_PATH")
                remove("_JAVA_OPTIONS")
            }
        }.start()
        running += process
        val last = ArrayDeque<String>()
        try {
            process.inputStream.bufferedReader().forEachLine { text ->
                last.addLast(text)
                while (last.size > 60) last.removeFirst()
                line(text)
            }
            val code = process.waitFor()
            if (code != 0) {
                android.util.Log.e("PojarushJava", last.joinToString("\n"))
                if (code in SIGNALS && code != 137) throw Crashed("Java ended with code $code")
                val why = last.lastOrNull { "Exception" in it || "Error" in it } ?: last.lastOrNull().orEmpty()
                throw IOException("Java ended with code $code: $why")
            }
        } finally {
            running -= process
        }
        return last.toList()
    }

    private val SIGNALS = 129..159

    fun stopAll() = running.forEach { runCatching { it.destroyForcibly() } }
}
