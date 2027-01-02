package com.wanderstest3.pojarush.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.snapshotFlow
import com.wanderstest3.pojarush.MainActivity
import com.wanderstest3.pojarush.Pictures
import com.wanderstest3.pojarush.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps the launcher's music playing while something else is on the screen, with Android's own music controls. */
class MusicService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: MusicPlayer
    private lateinit var session: MediaSession
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var focus: AudioFocusRequest? = null
    /** Something short, such as a notification's sound or a call, took the sound for a while. */
    private var interrupted = false

    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (player.playing) player.toggle()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        player = MusicPlayer.of(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.nav_music), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        session = MediaSession(this, "Pojarush").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { if (!player.playing) player.toggle() }
                override fun onPause() { if (player.playing) player.toggle() }
                override fun onSkipToNext() = player.next()
                override fun onSkipToPrevious() = player.previous()
                override fun onSeekTo(pos: Long) {
                    player.seek(pos)
                    tell()
                }
                override fun onStop() = player.quiet()
            })
            isActive = true
        }
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unplugged, filter, RECEIVER_NOT_EXPORTED) else registerReceiver(unplugged, filter)
        scope.launch { snapshotFlow { player.track to player.playing }.collectLatest { show() } }
        listen()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        val shown = runCatching { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(ID, notification(null), type) else startForeground(ID, notification(null)) }.isSuccess
        when (intent?.action) {
            TOGGLE -> player.toggle()
            NEXT -> player.next()
            PREVIOUS -> player.previous()
            STOP -> player.quiet()
        }
        if (!shown || wanted == false) {
            player.quiet()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Another app that plays something makes this one stop, as music apps do for each other. */
    private fun listen() {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        interrupted = false
                        if (player.playing) player.toggle()
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (player.playing) {
                        interrupted = true
                        player.toggle()
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> if (interrupted) {
                        interrupted = false
                        if (!player.playing) player.toggle()
                    }
                }
            }.build()
        focus = request
        audio.requestAudioFocus(request)
    }

    private suspend fun show() {
        tell()
        val track = player.track ?: return player.quiet()
        val cover = withContext(Dispatchers.IO) { track.cover?.let { runCatching { Pictures.decode(it, 320) }.getOrNull() } }
        session.setMetadata(
            MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, track.title).putString(MediaMetadata.METADATA_KEY_ARTIST, track.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, track.album).putLong(MediaMetadata.METADATA_KEY_DURATION, track.length)
                .apply { if (cover != null) putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover) }.build(),
        )
        getSystemService(NotificationManager::class.java).notify(ID, notification(cover))
    }

    private fun tell() {
        val can = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP
        session.setPlaybackState(
            PlaybackState.Builder().setActions(can).setState(if (player.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, player.position, if (player.playing) 1f else 0f).build(),
        )
    }

    private fun notification(cover: android.graphics.Bitmap?): Notification {
        fun action(icon: Int, label: Int, what: String) = Notification.Action.Builder(Icon.createWithResource(this, icon), getString(label), intent(what)).build()
        val track = player.track
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_px_music).setContentTitle(track?.title.orEmpty()).setContentText(track?.artist.orEmpty())
            .setLargeIcon(cover).setOngoing(player.playing).setShowWhen(false).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(PendingIntent.getActivity(this, ID, Intent.makeMainActivity(android.content.ComponentName(this, MainActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setDeleteIntent(intent(STOP))
            .addAction(action(R.drawable.ic_px_previous, R.string.music_previous, PREVIOUS))
            .addAction(if (player.playing) action(R.drawable.ic_px_pause, R.string.music_pause, TOGGLE) else action(R.drawable.ic_px_play, R.string.music_play, TOGGLE))
            .addAction(action(R.drawable.ic_px_next, R.string.music_next, NEXT))
            .addAction(action(R.drawable.ic_px_close, R.string.donation_close, STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2)).build()
    }

    private fun intent(what: String) = PendingIntent.getService(this, what.hashCode(), Intent(this, MusicService::class.java).setAction(what), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** The launcher was swept away from the recent apps. */
    override fun onTaskRemoved(rootIntent: Intent?) = player.quiet()

    override fun onDestroy() {
        scope.cancel()
        runCatching { unregisterReceiver(unplugged) }
        focus?.let(audio::abandonAudioFocusRequest)
        session.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "pojarush_music"
        private const val ID = 3005
        private const val TOGGLE = "toggle"
        private const val NEXT = "next"
        private const val PREVIOUS = "previous"
        private const val STOP = "stop"
        /** Android ends an app whose service is stopped before it has shown its notification: it stops by itself then. */
        private var wanted: Boolean? = null

        /** Whether the music may go on. The launcher is still on the screen when it asks, as Android wants. */
        fun start(context: Context): Boolean {
            wanted = true
            return runCatching { context.startForegroundService(Intent(context, MusicService::class.java)) }.isSuccess
        }

        fun stop(context: Context) {
            if (wanted != true) return
            wanted = false
            // One that has shown its notification takes this at once; the other sees `wanted` when it does.
            runCatching { context.startService(Intent(context, MusicService::class.java)) }
        }
    }
}
