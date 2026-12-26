package com.wanderstest3.pojarush

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.system.Os
import com.wanderstest3.pojarush.ui.FolderOpener
import java.io.File
import java.io.RandomAccessFile

/** The games' `xdg-open`, the program with which anything made for Linux opens a link or a folder.
 * Theirs is `libpojaopen.so`, which writes what it was asked for to a pipe: what is read from it
 * here opens in Android. */
object LinkOpener {
    /** Sets the running game's process up, before the game starts. [home] is a private folder of its own. */
    fun start(context: Context, home: File) {
        val app = context.applicationContext
        val programs = File(home, "bin").apply { mkdirs() }
        val pipe = File(home, "links")
        runCatching {
            val program = File(programs, "xdg-open")
            Os.remove(program.absolutePath)
        }
        runCatching { Os.symlink(File(Paths.nativeDir, "libpojaopen.so").absolutePath, File(programs, "xdg-open").absolutePath) }
        Os.setenv("PATH", "$programs:" + (System.getenv("PATH") ?: "/system/bin"), true)
        Os.setenv("POJARUSH_OPEN", pipe.absolutePath, true)
        Thread {
            runCatching {
                pipe.delete()
                Os.mkfifo(pipe.absolutePath, "600".toInt(8))
                // Open for writing too: it doesn't end when a program that wrote does.
                RandomAccessFile(pipe, "rw").use { file -> while (true) open(app, file.readLine() ?: break) }
            }
        }.apply { isDaemon = true }.start()
    }

    /** [what] is a web address, or a folder or file by its path or `file:` address. */
    fun open(context: Context, what: String) {
        Handler(Looper.getMainLooper()).post {
            runCatching {
                if (what.startsWith("https://") || what.startsWith("http://")) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(what)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return@runCatching
                }
                val file = File(if (what.startsWith("file:")) Uri.parse(what).path ?: return@runCatching else what)
                if (file.exists()) FolderOpener.open(context, if (file.isDirectory) file else file.parentFile ?: return@runCatching)
            }
        }
    }
}
