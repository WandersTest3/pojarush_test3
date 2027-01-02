package com.wanderstest3.pojarush.falcon

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import java.io.File

/** Falcon as a phone has it: a library of the APK, in a process of the launcher's. The PC has its own of this (desktop/). */
object FalconPlatform {
    fun here(context: Context): Boolean = File(context.applicationInfo.nativeLibraryDir, "libfalcon_game.so").isFile

    fun start(context: Context) {
        stopRunning(context)
        com.wanderstest3.pojarush.ui.Openings.leave()
        com.wanderstest3.pojarush.music.MusicOnScreen.giveWay(context)
        val fade = android.app.ActivityOptions.makeCustomAnimation(context, android.R.anim.fade_in, android.R.anim.fade_out)
        context.startActivity(Intent(context, FalconActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), fade.toBundle())
    }

    fun stopRunning(context: Context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        am.runningAppProcesses.orEmpty().filter { it.processName == context.packageName + ":falcon" }.forEach { android.os.Process.killProcess(it.pid) }
    }
}
