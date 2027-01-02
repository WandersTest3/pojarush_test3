package com.wanderstest3.pojarush

import android.content.Context
import com.wanderstest3.pojarush.desktop.windows
import com.wanderstest3.pojarush.javaedition.Components
import java.io.File

/** The Java the Rust game is prepared with. */
object JavaRuntime {
    const val MAJOR = 25

    fun ensure(context: Context, progress: (String) -> Unit): File {
        Components.refresh(context)
        val java = Components.java(MAJOR) ?: throw java.io.IOException("Mojang has no Java $MAJOR for this computer: is there internet?")
        return Components.install(java) { done -> progress("Downloading Java $MAJOR (${done / 1_048_576} / ${java.size / 1_048_576} MB)") }
    }

    fun program(home: File): File = File(home, if (windows) "bin/java.exe" else "bin/java")
}
