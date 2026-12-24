package com.wanderstest3.pojarush

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** What Pojarush's team wrote to this launcher, usually about a report it sent, and the player's
 * answers (backend/README.md, "Writing to a player"). */
object Messages {
    data class Message(val id: String, val thread: String, val text: String, val time: Long, val mine: Boolean = false)

    const val MAX_TEXT = 1800
    private const val EVERY_MS = 3 * 60_000L
    private const val PREFS = "pojarush_messages"
    private const val LIST = "list"
    private const val READ = "read"
    private const val KEEP = 100
    private val lock = Any()
    @Volatile private var asked = 0L

    var all by mutableStateOf<List<Message>>(emptyList())
        private set
    /** The time of the newest message the player has seen. */
    private var read by mutableStateOf(0L)

    val unread: List<Message> get() = all.filter { !it.mine && it.time > read }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) {
        val prefs = prefs(context)
        read = prefs.getLong(READ, 0L)
        all = parse(runCatching { JSONArray(prefs.getString(LIST, "[]")) }.getOrNull())
    }

    fun markRead(context: Context) {
        read = maxOf(read, all.maxOfOrNull { it.time } ?: 0L)
        prefs(context).edit().putLong(READ, read).apply()
    }

    internal fun parse(array: JSONArray?): List<Message> = (0 until (array?.length() ?: 0)).mapNotNull { i ->
        val o = array?.optJSONObject(i) ?: return@mapNotNull null
        val id = o.optString("id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val thread = o.optString("thread").takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return@mapNotNull null
        Message(id, thread, o.optString("text"), o.optLong("time"), o.optBoolean("mine"))
    }

    private fun save(context: Context, messages: List<Message>) {
        val kept = messages.distinctBy { it.id }.sortedBy { it.time }.takeLast(KEEP)
        val array = JSONArray()
        kept.forEach { m ->
            array.put(JSONObject().put("id", m.id).put("thread", m.thread).put("text", m.text).put("time", m.time).put("mine", m.mine))
        }
        prefs(context).edit().putString(LIST, array.toString()).apply()
        all = kept
    }

    private fun post(api: String, path: String, body: JSONObject): JSONObject {
        val request = Request.Builder().url(api + path)
            .header("User-Agent", "Pojarush/${BuildConfig.VERSION_NAME}")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        Http.client.newCall(request).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw IOException(Backend.errorOf(text) ?: "HTTP ${r.code}")
            return JSONObject(text)
        }
    }

    /** Asks for new messages, at most every few minutes. */
    fun refresh(context: Context, force: Boolean = false) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            if (!force && now - asked in 0 until EVERY_MS) return
            asked = now
            val api = Backend.resolveApi(context) ?: return
            val last = all.filter { !it.mine }.maxByOrNull { it.time }?.id.orEmpty()
            val body = JSONObject().put("id", LauncherId.get(context)).put("after", last)
            val fresh = parse(runCatching { post(api, "/inbox", body).optJSONArray("messages") }.getOrNull())
            if (fresh.isNotEmpty()) save(context, all + fresh)
        }
    }

    /** Answers in the conversation of [to], with the logs when [logs] is one. */
    fun reply(context: Context, to: Message, text: String, logs: File?) {
        val api = Backend.resolveApi(context) ?: throw Reports.Unavailable()
        val said = text.trim().take(MAX_TEXT)
        post(
            api, "/reply",
            JSONObject().put("id", LauncherId.get(context)).put("thread", to.thread).put("text", said)
                .put("player", Accounts.profile.value?.name.orEmpty()).put("version", BuildConfig.VERSION_NAME),
        )
        if (logs != null) Reports.uploadLogs(api, to.thread, logs)
        val now = System.currentTimeMillis()
        synchronized(lock) { save(context, all + Message("mine-$now", to.thread, said, now, mine = true)) }
    }
}
