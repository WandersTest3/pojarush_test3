package com.wanderstest3.pojarush

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

abstract class KeepAliveService : Service() {
    protected abstract val notificationId: Int
    protected abstract val title: Int
    protected abstract val body: Int

    /** Whether the processor stays on with the screen off. */
    protected open val awake: Boolean = false

    protected open fun openIntent(): Intent =
        Intent.makeMainActivity(android.content.ComponentName(this, MainActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.keep_alive_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                }
            )
        }
        val open = PendingIntent.getActivity(
            this,
            notificationId,
            openIntent(),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(title))
            .setContentText(getString(body))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        runCatching { ServiceCompat.startForeground(this, notificationId, notification, type) }
            .onFailure {
                stopSelf()
                return START_NOT_STICKY
            }
        if (arrived(javaClass)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (awake && wakeLock == null) {
            wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pojarush:${javaClass.simpleName}")
                .apply {
                    setReferenceCounted(false)
                    acquire(WAKE_LIMIT_MS)
                }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { wakeLock?.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "pojarush_keep_alive"
        private const val WAKE_LIMIT_MS = 6 * 60 * 60 * 1000L

        /** Those Android was asked for and hasn't started yet, and those of them nobody wants any more. */
        private val awaited = HashSet<Class<*>>()
        private val unwanted = HashSet<Class<*>>()

        fun start(context: Context, service: Class<out KeepAliveService>) {
            synchronized(awaited) {
                awaited += service
                unwanted -= service
            }
            runCatching {
                val intent = Intent(context, service)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
            }.onFailure { synchronized(awaited) { awaited -= service } }
        }

        /** Android ends the whole app when a service is stopped between being asked for and showing its notification: what is
         * over that soon stops by itself once it has shown it. */
        fun stop(context: Context, service: Class<out KeepAliveService>) {
            synchronized(awaited) {
                if (service in awaited) {
                    unwanted += service
                    return
                }
            }
            runCatching { context.stopService(Intent(context, service)) }
        }

        /** [service] shows its notification; true when it isn't wanted any more. */
        private fun arrived(service: Class<*>): Boolean = synchronized(awaited) {
            awaited -= service
            unwanted.remove(service)
        }
    }
}

class GameKeepAliveService : KeepAliveService() {
    override val notificationId = 3001
    override val title = R.string.keep_alive_game_title
    override val body = R.string.keep_alive_game_body
    override fun openIntent(): Intent =
        Intent(
            this,
            if (com.wanderstest3.pojarush.horizon.HorizonManager.version.engineFile == null) com.wanderstest3.pojarush.horizon.HorizonActivity::class.java
            else com.wanderstest3.pojarush.horizon.DownloadedEngineActivity::class.java,
        ).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION
        )
}

class JavaKeepAliveService : KeepAliveService() {
    override val notificationId = 3004
    override val title = R.string.keep_alive_game_title
    override val body = R.string.keep_alive_game_body
    override fun openIntent(): Intent =
        Intent(this, com.wanderstest3.pojarush.javaedition.JavaGameActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION
        )
}

class FalconKeepAliveService : KeepAliveService() {
    override val notificationId = 3006
    override val title = R.string.keep_alive_game_title
    override val body = R.string.keep_alive_game_body
    override fun openIntent(): Intent =
        Intent(this, com.wanderstest3.pojarush.falcon.FalconActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION
        )
}

class ModCompileKeepAliveService : KeepAliveService() {
    override val notificationId = 3003
    override val title = R.string.keep_alive_compile_title
    override val body = R.string.keep_alive_compile_body
    override val awake = true
}

class PrepareKeepAliveService : KeepAliveService() {
    override val notificationId = 3002
    override val title = R.string.keep_alive_prepare_title
    override val body = R.string.keep_alive_prepare_body
    override val awake = true
}
