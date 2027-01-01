package com.wanderstest3.pojarush.discord

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.wanderstest3.pojarush.BuildConfig
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

/** The player's Discord in the launcher and in its games: what their friends see them play, and a call among who plays with
 * Pojarush. The account is linked on Discord's own page, and what that gives stays in the app's private data. */
object Discord {
    private const val APPLICATION = 1586832517586223217L
    private const val PUMP = 50L
    private const val DAY = 24 * 3600_000L
    private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val CODE = 6

    enum class Link { OFF, WAITING, CONNECTING, READY }
    enum class Call { NONE, CALLING, TALKING }

    data class Person(val id: String, val name: String, val muted: Boolean)

    /** Whether this launcher was built with Discord's library, which isn't in the public repository (discord/README.md). */
    val available: Boolean get() = BuildConfig.DISCORD

    var link by mutableStateOf(Link.OFF)
        private set
    var call by mutableStateOf(Call.NONE)
        private set
    var people by mutableStateOf<List<Person>>(emptyList())
        private set
    var speaking by mutableStateOf<Set<String>>(emptySet())
        private set
    var room by mutableStateOf("")
        private set
    var muted by mutableStateOf(false)
        private set
    var deaf by mutableStateOf(false)
        private set
    /** What went wrong last, in Discord's words. */
    var error by mutableStateOf("")
    /** The linked account's name, or null. */
    var name by mutableStateOf<String?>(null)
        private set

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var started = false
    private var pumping = false
    private var refreshed = false
    /** What is shown to the friends, from when it began. */
    private var shown: Pair<String, Long>? = null
    private var wanted: String? = null

    private val pump = object : Runnable {
        override fun run() {
            DiscordNative.pump()
            if (pumping) handler.postDelayed(this, PUMP)
        }
    }

    // Read each time: the launcher's process and the games' share it.
    private val file: File get() = File(app.filesDir, "discord.json")
    private fun kept(): JSONObject = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    private fun keep(change: (JSONObject) -> Unit) = runCatching {
        val o = kept().also(change)
        val part = File(app.filesDir, "discord.json.part")
        part.writeText(o.toString())
        part.renameTo(file)
    }

    /** What the pages show without anything of Discord's running. */
    fun look(context: Context) {
        app = context.applicationContext
        name = kept().optString("name").takeIf { it.isNotEmpty() && kept().has("access") }
    }

    var presence: Boolean
        get() = kept().optBoolean("presence", true)
        set(on) {
            keep { it.put("presence", on) }
            if (link == Link.READY) show()
        }

    private fun begin(activity: Activity): Boolean {
        look(activity)
        if (!available) return false
        if (!started) {
            started = runCatching {
                Class.forName("com.discord.socialsdk.DiscordSocialSdkInit").getMethod("setEngineActivity", Activity::class.java).invoke(null, activity)
                System.loadLibrary("pojarush_discord")
                DiscordNative.start(APPLICATION)
            }.onFailure { Log.w("Pojarush", "Discord", it) }.isSuccess
        }
        if (started && !pumping) {
            pumping = true
            handler.post(pump)
        }
        return started
    }

    /** Opens Discord's page, where the player says yes. */
    fun link(activity: Activity) {
        error = ""
        if (!begin(activity)) return
        link = Link.WAITING
        DiscordNative.link()
    }

    fun unlink() {
        val token = kept().optString("access")
        keep { o ->
            listOf("access", "refresh", "until", "name").forEach { o.remove(it) }
        }
        name = null
        link = Link.OFF
        if (started && token.isNotEmpty()) DiscordNative.unlink(token)
    }

    /** A game opens: with a linked account its [title] is what the friends see. */
    fun play(activity: Activity, title: String) {
        look(activity)
        if (!available || name == null) return
        shown = title to System.currentTimeMillis() / 1000
        if (presence) connect(activity)
    }

    private fun connect(activity: Activity) {
        if (link == Link.READY || link == Link.CONNECTING || !begin(activity)) return
        link = Link.CONNECTING
        refreshed = false
        val kept = kept()
        if (kept.optLong("until") - System.currentTimeMillis() < DAY) renew() else DiscordNative.connect(kept.optString("access"))
    }

    private fun renew() {
        if (refreshed) return refuse()
        refreshed = true
        DiscordNative.refresh(kept().optString("refresh"))
    }

    /** Discord doesn't take the account any more: it has to be linked again. */
    private fun refuse() {
        link = Link.OFF
        keep { o -> listOf("access", "refresh", "until", "name").forEach { o.remove(it) } }
        name = null
    }

    private fun show() {
        val (title, since) = shown ?: return
        DiscordNative.presence(title.takeIf { presence }, null, since)
    }

    /** A new call's code, for the others to enter it. */
    fun newRoom(): String = SecureRandom().let { random -> String(CharArray(CODE) { LETTERS[random.nextInt(LETTERS.length)] }) }

    fun codeOf(text: String): String = text.uppercase().filter { it in LETTERS }.take(CODE)

    fun complete(code: String) = code.length == CODE

    /** Enters the call of [code]. Asks for the microphone first, and is pressed again then. */
    fun join(activity: Activity, code: String) {
        error = ""
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.RECORD_AUDIO), 0)
            return
        }
        room = code
        call = Call.CALLING
        wanted = code
        if (link == Link.READY) enter() else connect(activity)
    }

    private fun enter() {
        val code = wanted ?: return
        wanted = null
        muted = false
        deaf = false
        DiscordNative.mute(false)
        DiscordNative.deafen(false)
        DiscordNative.join("pojarush-call-$code")
    }

    fun hangUp() {
        wanted = null
        if (started) DiscordNative.hangUp()
        silent()
    }

    private fun silent() {
        call = Call.NONE
        people = emptyList()
        speaking = emptySet()
        room = ""
    }

    fun mute(on: Boolean) {
        muted = on
        DiscordNative.mute(on)
    }

    fun deafen(on: Boolean) {
        deaf = on
        DiscordNative.deafen(on)
    }

    /** The window closes: the call and what the friends see end with it. */
    fun close() {
        if (!started) return
        hangUp()
        DiscordNative.presence(null, null, 0)
        DiscordNative.disconnect()
        DiscordNative.pump()
        pumping = false
        link = Link.OFF
    }

    internal fun told(what: String, more: String) {
        when (what) {
            "tokens" -> {
                val (access, refresh, seconds) = more.split('\n')
                keep { it.put("access", access).put("refresh", refresh).put("until", System.currentTimeMillis() + seconds.toLong() * 1000) }
                link = Link.CONNECTING
                DiscordNative.connect(access)
            }
            "ready" -> {
                name = more.substringAfter('\n').ifEmpty { "Discord" }
                keep { it.put("name", name) }
                link = Link.READY
                show()
                if (wanted != null) enter()
            }
            "refused" -> {
                error = more
                if (link == Link.CONNECTING) renew() else link = Link.OFF
                if (link == Link.OFF) silent()
            }
            "expired" -> {
                refreshed = false
                renew()
            }
            "connecting" -> if (link == Link.READY) link = Link.CONNECTING
            "offline" -> if (link == Link.READY) link = Link.CONNECTING
            "failed" -> error = more
            "calling" -> call = Call.CALLING
            "talking" -> call = Call.TALKING
            "silent" -> silent()
            "people" -> people = more.lines().mapNotNull { line -> line.split('\t', limit = 3).takeIf { it.size == 3 }?.let { Person(it[0], it[2], it[1] == "1") } }
            "speaks" -> speaking = speaking + more
            "quiet" -> speaking = speaking - more
        }
    }
}
