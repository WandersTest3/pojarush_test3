package com.wanderstest3.pojarush.falcon

import android.content.Context
import com.wanderstest3.pojarush.desktop.Games
import com.wanderstest3.pojarush.desktop.Places
import com.wanderstest3.pojarush.desktop.windows
import java.io.File

/** Falcon's own program, which comes with the launcher. */
object FalconPlatform {
    private val program: File get() = File(Places.games, if (windows) "falcon/Falcon.exe" else "falcon/Falcon")

    fun here(context: Context): Boolean = program.isFile

    fun start(context: Context) {
        val plan = Falcon.plan() ?: return
        com.wanderstest3.pojarush.ui.Openings.leave()
        val environment = mapOf("FALCON_MC_TOKEN" to plan.token, "APPDATA" to File(Falcon.folder, "data").apply { mkdirs() }.path)
        Games.start(Games.Kind.FALCON, listOf(program.path) + plan.arguments, program.parentFile, environment, null, Falcon.log, "C++ 26.3")
    }

    fun stopRunning(context: Context) = Games.stop(Games.Kind.FALCON)
}
