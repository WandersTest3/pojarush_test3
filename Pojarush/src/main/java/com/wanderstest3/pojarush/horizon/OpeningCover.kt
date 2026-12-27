package com.wanderstest3.pojarush.horizon

import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.coroutines.cancellation.CancellationException

/**
 * The loading screen over the launcher, from the tap on Play until the game's own window is
 * there: its process takes a moment to start, which was a black screen.
 */
class OpeningCover(private val activity: ComponentActivity) : LifecycleEventObserver {
    private val handler = Handler(Looper.getMainLooper())
    private var cover: LoadingCover? = null
    private var left = false
    /** The player gave up on the game before its window came. */
    @Volatile var cancelled = false
        private set

    fun show() {
        if (cover != null) return
        left = false
        cancelled = false
        cover = LoadingCover(activity, ::cancel).also {
            activity.addContentView(it, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        activity.lifecycle.addObserver(this)
    }

    /** What came of starting the game: a window that never comes doesn't leave the launcher covered. */
    fun asked(result: Result<Boolean>) {
        if (cancelled) {
            Thread { runCatching { HorizonManager.stopRunningGame(activity) } }.start()
            return
        }
        if (result.getOrDefault(false)) {
            if (cover != null) handler.postDelayed(::hide, MAX_WAIT_MS)
            return
        }
        hide()
        result.exceptionOrNull()?.takeIf { it !is CancellationException }
            ?.let { Toast.makeText(activity, it.message ?: it.toString(), Toast.LENGTH_LONG).show() }
    }

    private fun cancel() {
        cancelled = true
        hide()
        Thread { runCatching { HorizonManager.stopRunningGame(activity) } }.start()
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        activity.lifecycle.removeObserver(this)
        cover?.let { (it.parent as? ViewGroup)?.removeView(it) }
        cover = null
    }

    override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
        when (event) {
            Lifecycle.Event.ON_PAUSE -> left = true
            // The game's window is over the launcher now, or it closed before that.
            Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> hide()
            Lifecycle.Event.ON_RESUME -> if (left) hide()
            else -> {}
        }
    }

    private companion object {
        const val MAX_WAIT_MS = 12_000L
    }
}
