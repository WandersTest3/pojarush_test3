package com.wanderstest3.pojarush.music

import android.content.Context
import android.os.Handler
import android.os.Looper

/** Plays the music while the launcher, or a game, is on the screen. */
class MusicOnScreen(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var seen = false

    fun onResume() {
        seen = true
        Thread {
            runCatching { MusicLibrary.load(app) }
            main.post { if (seen) MusicPlayer.of(app).show(true) }
        }.start()
    }

    fun onPause() {
        seen = false
        MusicPlayer.of(app).show(false)
    }

    fun release() {
        seen = false
        MusicPlayer.of(app).release()
    }

    companion object {
        /** A game starts: its music is what is heard from now on. */
        fun giveWay(context: Context) {
            val app = context.applicationContext
            Handler(Looper.getMainLooper()).post { MusicPlayer.of(app).giveWay() }
        }
    }
}
