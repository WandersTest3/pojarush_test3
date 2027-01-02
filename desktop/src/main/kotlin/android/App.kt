@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.app

import android.content.Context

/** The launcher's window. */
open class Activity : Context() {
    fun runOnUiThread(what: () -> Unit) = java.awt.EventQueue.invokeLater(what)
    val window: Any get() = this
    /** The words of another language are read again wherever they are. */
    fun recreate() = com.wanderstest3.pojarush.desktop.Texts.use(com.wanderstest3.pojarush.Locales.saved(this))

    companion object {
        const val RESULT_OK = -1
    }
}

object ActivityManager {
    class MemoryInfo {
        var totalMem = 0L
        var availMem = 0L
    }

    fun getMemoryInfo(info: MemoryInfo) {
        val system = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean ?: return
        info.totalMem = system.totalMemorySize
        info.availMem = system.freeMemorySize
    }
}

/** What goes on without a window; here, an object that is there from its first order until it stops itself. */
abstract class Service : Context() {
    open fun onCreate() {}
    open fun onStartCommand(intent: android.content.Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY
    open fun onDestroy() {}
    fun stopSelf() = running.remove(javaClass)?.onDestroy() ?: Unit

    companion object {
        const val START_NOT_STICKY = 2
        private val running = java.util.concurrent.ConcurrentHashMap<Class<*>, Service>()

        internal fun start(intent: android.content.Intent) {
            val service = intent.service ?: return
            val one = running.getOrPut(service) { (service.getDeclaredConstructor().newInstance() as Service).also { it.onCreate() } }
            one.onStartCommand(intent, 0, 0)
        }
    }
}
