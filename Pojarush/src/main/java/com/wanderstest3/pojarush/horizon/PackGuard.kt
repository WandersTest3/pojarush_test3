package com.wanderstest3.pojarush.horizon

import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.wanderstest3.pojarush.R
import java.io.File

/** Keeps a pack that is more than a phone's graphics driver can do from ending the game each time.
 *
 * When the game dies inside the driver, or freezes, its log says what was drawing: a shader pack is
 * turned off, and the shaders resource packs bring are left out until other packs are chosen. */
object PackGuard {
    private const val PREFS = "pojarush_packs"
    private const val HELD = "shaders_held_for"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Whether the resource packs' own shaders stay out of the next game. */
    fun holdsShaders(context: Context): Boolean = prefs(context).getString(HELD, null).let { it != null && it == GameFiles.chosenPacks() }

    /** Looks for a pack to blame for the game that ended as [exit] says; what was done about it, or null. */
    fun look(context: Context, exit: ApplicationExitInfo?, trace: File?): String? = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || exit == null) return null
        val driver = exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE && trace != null && Tombstone.libraries(trace.readBytes()).let { frames ->
            frames.take(12).any { it.startsWith("/vendor/") || it.startsWith("/odm/") || "/egl/" in it || "libvulkan" in it }
        }
        if (exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE && trace != null && OpenGl.blame(context, trace.readBytes())) return context.getString(R.string.gl_broken)
        if (!driver && exit.reason != ApplicationExitInfo.REASON_ANR) return null
        val log = HorizonManager.gameLog.takeIf { it.isFile && it.lastModified() >= exit.timestamp - 10 * 60_000L }?.readLines() ?: return null
        val pack = shaderPack(log)
        if (pack != null) {
            GameFiles.turnOffShaderPack()
            return context.getString(R.string.crash_shader_pack, pack)
        }
        if (driver && log.any { "the resource pack's" in it && it.trimEnd().endsWith("shader is used") }) {
            prefs(context).edit().putString(HELD, GameFiles.chosenPacks()).apply()
            return context.getString(R.string.crash_pack_shaders)
        }
        if (driver && seconds(log) < 30 && log.any { "(Vulkan, " in it } && OpenGl.take(context)) return context.getString(R.string.crash_vulkan)
        null
    }.getOrNull()

    /** How long the game was open, by its [log]. */
    internal fun seconds(log: List<String>): Int {
        val times = log.mapNotNull { TIME.find(it) }.map { m -> m.groupValues.drop(1).fold(0) { all, part -> all * 60 + part.toInt() } }
        return if (times.isEmpty()) Int.MAX_VALUE else Math.floorMod(times.last() - times.first(), 24 * 3600)
    }

    private val TIME = Regex("^\\[(\\d\\d):(\\d\\d):(\\d\\d)]")

    /** The game gives up when the graphics driver stops twice: a shader pack that was on is turned off then too. */
    fun look(context: Context, said: String): String? = runCatching {
        if ("graphics device was lost" !in said) return null
        val pack = shaderPack(HorizonManager.gameLog.takeIf { it.isFile }?.readLines() ?: return null) ?: return null
        GameFiles.turnOffShaderPack()
        context.getString(R.string.crash_shader_pack, pack)
    }.getOrNull()

    /** The shader pack that was drawing when the log ends. */
    internal fun shaderPack(log: List<String>): String? {
        var on: String? = null
        for (line in log) {
            val said = line.substringAfter("shader pack ", "").ifEmpty { continue }
            if (": folder `" in said) on = said.substringBefore(": folder `")
            if ("turned off" in said) on = null
        }
        return on
    }
}

/** Reads from Android's trace of a native crash (tombstone.proto) where the thread that crashed was. */
internal object Tombstone {
    private const val TID = 6
    private const val THREADS = 16
    private const val BACKTRACE = 4
    private const val FILE_NAME = 6

    /** The fields of a message: numbers by [number], what has a length by [bytes]. */
    private class Message(data: ByteArray, from: Int, to: Int) {
        val numbers = HashMap<Int, Long>()
        val parts = ArrayList<Pair<Int, Message.Range>>()

        class Range(val data: ByteArray, val from: Int, val to: Int) {
            fun message() = Message(data, from, to)
            fun text() = String(data, from, to - from, Charsets.UTF_8)
        }

        init {
            var at = from
            fun varint(): Long {
                var value = 0L
                var shift = 0
                while (at < to) {
                    val b = data[at++].toLong()
                    value = value or ((b and 0x7F) shl shift)
                    if (b and 0x80 == 0L) break
                    shift += 7
                }
                return value
            }
            while (at < to) {
                val tag = varint().toInt()
                when (tag and 7) {
                    0 -> numbers[tag ushr 3] = varint()
                    1 -> at += 8
                    2 -> {
                        val length = varint().toInt()
                        if (length < 0 || at + length > to) break
                        parts += (tag ushr 3) to Range(data, at, at + length)
                        at += length
                    }
                    5 -> at += 4
                    else -> break
                }
            }
        }

        fun all(field: Int) = parts.filter { it.first == field }.map { it.second }
    }

    /** The libraries of the crashed thread's calls, the innermost first. */
    fun libraries(data: ByteArray): List<String> {
        val whole = Message(data, 0, data.size)
        val crashed = whole.numbers[TID] ?: return emptyList()
        // A map of the threads by their number.
        val thread = whole.all(THREADS).map { it.message() }.firstOrNull { it.numbers[1] == crashed }?.all(2)?.firstOrNull()?.message() ?: return emptyList()
        return thread.all(BACKTRACE).mapNotNull { it.message().all(FILE_NAME).firstOrNull()?.text() }
    }
}
