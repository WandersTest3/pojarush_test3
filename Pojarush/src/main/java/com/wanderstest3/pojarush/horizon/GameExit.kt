package com.wanderstest3.pojarush.horizon

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import com.wanderstest3.pojarush.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** How the game last ended. The game itself leaves its exit code, and the reason when it
 * refused to start; one that died without a word is looked up in Android's own record of it. */
object GameExit : ExitWatch(":horizon", { HorizonManager.homeDir }, { HorizonManager.crashDir }) {
    override fun blame(context: Context, info: ApplicationExitInfo?, trace: File?): String? = PackGuard.look(context, info, trace)
    override fun blame(context: Context, said: String): String? = PackGuard.look(context, said)
}

/** The same for the game of any of the launcher's processes: [process] is the end of its name. */
open class ExitWatch(private val process: String, private val homeOf: () -> File, private val crashesOf: () -> File) {
    data class Crash(val started: Long, val reason: String)

    private val home: File get() = homeOf()
    private val crashDir: File get() = crashesOf()
    private val running: File get() = File(home, "running")
    private val code: File get() = File(home, "exit-code")
    private val refusal: File get() = File(home, "exit-reason")

    /** The game's process is starting: what the last one left goes. */
    fun started() {
        home.mkdirs()
        code.delete()
        refusal.delete()
        runCatching { running.writeText(System.currentTimeMillis().toString()) }
    }

    /** The game ended as asked (closed by the player or by the launcher). */
    fun closed() {
        running.delete()
    }

    /** The crash the player was not told about yet, or null when the game ended normally, still
     * runs or was never started. */
    fun unseen(context: Context): Crash? = runCatching {
        val started = running.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: return null
        if (running(context)) return null
        val exit = code.takeIf { it.isFile }?.readText()?.trim()
        if (exit == "0") {
            closed()
            return null
        }
        if (exit != null) {
            val why = refusal.takeIf { it.isFile }?.readText()?.trim().orEmpty().ifEmpty { reportReason(started).orEmpty() }
            return Crash(started, listOfNotNull(why, blame(context, why)).joinToString("\n\n"))
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Crash(started, reportReason(started) ?: context.getString(R.string.crash_silent))
        val info = exits(context).firstOrNull { it.timestamp >= started }
        val reason = info?.let { describe(context, it) }
        if (info != null && reason == null) {
            closed()
            return null
        }
        val trace = info?.let { saveTrace(it) }
        val why = reason ?: reportReason(started) ?: context.getString(R.string.crash_silent)
        Crash(started, listOfNotNull(why, blame(context, info, trace)).joinToString("\n\n"))
    }.getOrNull()

    fun seen() = closed()

    /** What made the game end that the launcher did something about, in the player's words. */
    protected open fun blame(context: Context, info: ApplicationExitInfo?, trace: File?): String? = null
    /** The same for a game that ended by itself and [said] why. */
    protected open fun blame(context: Context, said: String): String? = null

    private fun running(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.runningAppProcesses.orEmpty().any { it.processName == context.packageName + process }
    }

    /** The first line of the crash report the game wrote since [started]. */
    private fun reportReason(started: Long): String? {
        val report = crashDir.listFiles { f -> f.isFile }.orEmpty().maxByOrNull { it.lastModified() }
        if (report == null || report.lastModified() < started) return null
        val lines = runCatching { report.readLines() }.getOrDefault(emptyList())
        val start = lines.indexOfFirst { it.startsWith("Description:") }
        return lines.drop(start + 1).firstOrNull { it.isNotBlank() }?.trim()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun exits(context: Context): List<ApplicationExitInfo> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.getHistoricalProcessExitReasons(context.packageName, 0, 16).filter { it.processName.endsWith(process) }
    }

    /** What Android says ended it, in the launcher's language; null when the player did. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun describe(context: Context, info: ApplicationExitInfo): String? = when (info.reason) {
        ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> null
        ApplicationExitInfo.REASON_EXIT_SELF -> if (info.status == 0) null else context.getString(R.string.crash_code, info.status)
        ApplicationExitInfo.REASON_LOW_MEMORY -> context.getString(R.string.crash_memory, info.pss / 1024)
        ApplicationExitInfo.REASON_ANR -> context.getString(R.string.crash_anr)
        ApplicationExitInfo.REASON_CRASH_NATIVE -> context.getString(R.string.crash_native, info.description.orEmpty().ifEmpty { "signal ${info.status}" })
        ApplicationExitInfo.REASON_CRASH -> context.getString(R.string.crash_native, info.description.orEmpty())
        ApplicationExitInfo.REASON_SIGNALED -> context.getString(R.string.crash_killed, info.status)
        else -> info.description?.takeIf { it.isNotBlank() } ?: context.getString(R.string.crash_silent)
    }

    /** Android's trace of the crash (a tombstone, or the threads of a frozen game), kept with
     * the crash reports so that the shared logs carry it. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun saveTrace(info: ApplicationExitInfo): File? = runCatching {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH.mm.ss", Locale.US).format(Date(info.timestamp))
        val anr = info.reason == ApplicationExitInfo.REASON_ANR
        val target = File(crashDir, "android-$stamp" + if (anr) ".txt" else ".pb")
        if (!target.exists()) info.traceInputStream?.use { input ->
            target.parentFile?.mkdirs()
            target.outputStream().use { input.copyTo(it) }
        }
        target.takeIf { it.isFile }
    }.getOrNull()

    /** The last times the game ended, for the shared logs. */
    fun history(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return runCatching {
            exits(context).take(8).joinToString("\n") {
                "${format.format(Date(it.timestamp))} pid=${it.pid} reason=${it.reason} status=${it.status} " +
                    "importance=${it.importance} pss=${it.pss / 1024}MB rss=${it.rss / 1024}MB ${it.description.orEmpty()}"
            }
        }.getOrDefault("")
    }
}
