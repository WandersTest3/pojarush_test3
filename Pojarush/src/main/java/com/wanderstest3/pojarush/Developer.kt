package com.wanderstest3.pojarush

import android.content.Context
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** What only the owner's launcher has. Its ID shows the window, but opens nothing: the server asks for
 * a code it sends to the report forum, and the token given for it stays on this phone. */
object Developer {
    /** The SHA-256 of the owner's launcher ID (`OWNER` in the worker). */
    private const val OWNER = "e14b45b2df862e5eb4578cbed5d083ff9cb8fe3f65b4d486c923073729cc7aa4"
    private const val PREFS = "pojarush_developer"
    private const val TOKEN = "token"

    class SignIn : IOException("sign in again")

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isHere(context: Context): Boolean = LauncherId.hash(LauncherId.get(context)) == OWNER

    fun signedIn(context: Context): Boolean = prefs(context).getString(TOKEN, "").orEmpty().isNotEmpty()

    fun askCode(context: Context) {
        call(context, "code", JSONObject())
    }

    fun signIn(context: Context, code: String) {
        val token = call(context, "login", JSONObject().put("code", code.trim())).getString("token")
        prefs(context).edit().putString(TOKEN, token).apply()
    }

    /** Shows the donor's window in the launcher [target]. Gives the amount as it was kept. */
    fun grant(context: Context, target: String, value: Double, reais: Boolean): String {
        val body = JSONObject().put("token", prefs(context).getString(TOKEN, "")).put("target", target).put("value", value).put("currency", if (reais) "BRL" else "USD")
        val grant = call(context, "grant", body).getJSONObject("grant")
        return money(context, grant.optDouble("amountUsd"), grant.optDouble("amountBrl"))
    }

    fun message(context: Context, target: String?, text: String) {
        val body = JSONObject().put("token", prefs(context).getString(TOKEN, "")).put("text", text.trim())
        if (target == null) body.put("all", true) else body.put("target", target)
        call(context, "message", body)
    }

    private fun call(context: Context, what: String, body: JSONObject): JSONObject {
        val api = Backend.resolveApi(context) ?: throw IOException(context.getString(R.string.backend_unavailable))
        val request = Request.Builder().url("$api/dev/$what").header("User-Agent", "Pojarush/${BuildConfig.VERSION_NAME}")
            .post(body.put("id", LauncherId.get(context)).toString().toRequestBody("application/json".toMediaType())).build()
        Http.client.newCall(request).execute().use { r ->
            val text = r.body.string()
            if (r.isSuccessful) return JSONObject(text)
            if (Backend.codeOf(text) == "login") {
                prefs(context).edit().remove(TOKEN).apply()
                throw SignIn()
            }
            throw IOException(Backend.errorOf(text) ?: "HTTP ${r.code}")
        }
    }
}
