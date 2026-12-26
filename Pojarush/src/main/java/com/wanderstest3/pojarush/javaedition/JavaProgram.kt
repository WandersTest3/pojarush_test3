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
                val why = last.lastOrNull { "Exception" in it || "Error" in it } ?: last.lastOrNull().orEmpty()
                throw IOException("Java ended with code $code: $why")
            }
        } finally {
            running -= process
        }
        return last.toList()
    }

    fun stopAll() = running.forEach { runCatching { it.destroyForcibly() } }
}
