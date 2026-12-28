package com.wanderstest3.pojarush

import android.content.Context
import okhttp3.Request
import org.json.JSONObject

object Backend {
    const val DATA = "https://raw.githubusercontent.com/WandersTest3/Pojarush_Test3/donors/"
    private const val PREFS = "pojarush_backend"
    private const val API = "api"

    @Volatile private var api: String? = null

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun api(context: Context): String? {
        if (true) return "http://10.0.2.2:8099"
        api?.let { return it }
        return prefs(context).getString(API, null)?.takeIf(::valid)?.also { api = it }
    }

    fun refreshConfig(context: Context): String? {
        val text = fetchText(DATA + "config.json") ?: return api(context)
        val url = runCatching { JSONObject(text).optString(API).trim().trimEnd('/') }.getOrNull()?.takeIf(::valid)
        prefs(context).edit().apply { if (url != null) putString(API, url) else remove(API) }.apply()
        api = url
        return url
    }

    fun resolveApi(context: Context): String? = api(context) ?: refreshConfig(context)

    private fun valid(url: String) = url.startsWith("https://") && url.length < 200

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", "Pojarush/${BuildConfig.VERSION_NAME}").build()

    fun fetchText(url: String): String? = runCatching {
        Http.client.newCall(request(url)).execute().use { r -> if (r.isSuccessful) r.body.string() else null }
    }.getOrNull()

    fun fetchBytes(url: String, max: Int = 1 shl 20): ByteArray? = runCatching {
        Http.client.newCall(request(url)).execute().use { r ->
            if (!r.isSuccessful) return@use null
            r.body.bytes().takeIf { it.size <= max }
        }
    }.getOrNull()

    fun codeOf(body: String?): String? = runCatching { JSONObject(body.orEmpty()).optString("code").takeIf { it.isNotBlank() } }.getOrNull()

    fun errorOf(body: String?): String? = runCatching { JSONObject(body.orEmpty()).optString("error").takeIf { it.isNotBlank() } }.getOrNull()
}
