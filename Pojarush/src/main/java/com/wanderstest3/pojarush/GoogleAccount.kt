package com.wanderstest3.pojarush

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/** The Google account the launcher's ID belongs to: signing in with it on another phone, or after the launcher was removed,
 * brings the same ID back, and the ID is no longer in a file that anyone can read.
 *
 * The player signs in at Google itself, in their own browser, and Google tells the launcher's server (backend/worker) only a
 * number for the account: no password, e-mail or name. */
object GoogleAccount {
    private const val PREFS = "pojarush_google"
    private const val SIGNED_IN = "signed_in"
    private const val LATER = "later"
    private const val WEEK = 7 * 24 * 3600_000L

    var signedIn by mutableStateOf(false)
        private set
    /** Whether the server takes sign-ins; false until it says so. */
    var available by mutableStateOf(false)
        private set

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) {
        signedIn = prefs(context).getBoolean(SIGNED_IN, false)
    }

    /** Asks the server, once. Not on the main thread. */
    fun look(context: Context) {
        if (available) return
        val api = Backend.resolveApi(context) ?: return
        available = Backend.fetchText("$api/")?.let { runCatching { JSONObject(it).optBoolean("google") }.getOrDefault(false) } == true
    }

    /** Whether to ask the player now: they haven't signed in, nor said "later" this week. */
    fun asks(context: Context): Boolean = available && !signedIn && System.currentTimeMillis() - prefs(context).getLong(LATER, 0) > WEEK

    fun later(context: Context) = prefs(context).edit().putLong(LATER, System.currentTimeMillis()).apply()

    private fun post(context: Context, what: String, body: JSONObject): JSONObject {
        val api = Backend.resolveApi(context) ?: throw IOException(context.getString(R.string.backend_unavailable))
        val request = Request.Builder().url("$api/google/$what").header("User-Agent", "Pojarush/${BuildConfig.VERSION_NAME}")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return Http.client.newCall(request).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw IOException(Backend.errorOf(text) ?: "HTTP ${r.code}")
            JSONObject(text)
        }
    }

    /** The page to sign in at. Not on the main thread. */
    fun page(context: Context): Uri {
        val asked = post(context, "begin", JSONObject().put("id", LauncherId.get(context)))
        val page = Uri.parse(asked.getString("url"))
        if (page.scheme != "https" || page.host != "accounts.google.com") throw IOException("${page.host}")
        prefs(context).edit().putString("state", asked.getString("state")).putString("ticket", asked.getString("ticket")).apply()
        return page
    }

    /** Trades what the browser came back with for the account's ID. Not on the main thread. */
    fun receive(context: Context, answer: Uri) {
        val kept = prefs(context)
        val state = kept.getString("state", null)
        val ticket = kept.getString("ticket", null)
        if (state == null || ticket == null || answer.getQueryParameter("s") != state) throw IOException(context.getString(R.string.google_failed))
        val id = post(context, "finish", JSONObject().put("state", state).put("ticket", ticket).put("code", answer.getQueryParameter("c").orEmpty())).getString("id")
        LauncherId.adopt(context, id)
        kept.edit().remove("state").remove("ticket").putBoolean(SIGNED_IN, true).apply()
        signedIn = true
        // What belongs to the ID: the donations and the messages.
        runCatching { Donors.refresh(context, force = true) }
    }
}

/** Where the browser hands the sign-in back (`pojarush://google-login`). */
class GoogleLoginActivity : Activity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Locales.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext
        val answer = intent?.data
        val (done, failed) = getString(R.string.google_done) to getString(R.string.google_failed)
        Thread {
            val said = runCatching { GoogleAccount.receive(app, answer ?: throw IOException(failed)) }.fold({ done }, { it.message ?: failed })
            android.os.Handler(android.os.Looper.getMainLooper()).post { Toast.makeText(app, said, Toast.LENGTH_LONG).show() }
        }.start()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
