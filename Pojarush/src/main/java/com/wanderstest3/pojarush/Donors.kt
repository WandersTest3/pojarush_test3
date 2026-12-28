package com.wanderstest3.pojarush

import android.content.Context
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant

data class Donor(
    val id: String,
    val name: String,
    val message: String,
    val amountUsd: Double,
    val skin: String,
    val slim: Boolean,
    val start: Long,
    val end: Long,
    val grant: String,
    val amountBrl: Double = 0.0,
) {
    /** What was given, in reais for who reads the launcher in Brazil's Portuguese and in dollars for all others. */
    fun money(context: Context): String = money(context, amountUsd, amountBrl)

    /** The days the card still has, today's included. */
    fun daysLeft(now: Long = System.currentTimeMillis()): Int = ((end - now + DAY - 1) / DAY).toInt().coerceAtLeast(0)

    private companion object {
        const val DAY = 24L * 3600 * 1000
    }
}

fun money(context: Context, usd: Double, brl: Double): String {
    val locale = context.resources.configuration.locales[0]
    val brazil = locale.language == "pt" && locale.country == "BR"
    return if (brazil && brl > 0) "R$ " + com.wanderstest3.pojarush.ui.usd(brl) else if (usd > 0) "US$ " + com.wanderstest3.pojarush.ui.usd(usd) else ""
}

data class Grant(val id: String, val hash: String, val amountUsd: Double, val claimed: Boolean, val amountBrl: Double = 0.0)

object Donors {
    private const val REFRESH_MS = 10 * 60_000L
    private val SKIN_PATH = Regex("^skins/[A-Za-z0-9._-]{1,80}\\.png$")
    private val lock = Any()
    @Volatile private var lastRefresh = 0L

    private val dir: File get() = File(Paths.privateRoot, "donors")
    private val listFile: File get() = File(dir, "donors.json")
    private val skinsDir: File get() = File(dir, "skins")

    fun skinFile(donor: Donor): File = File(skinsDir, donor.skin.substringAfterLast('/'))

    fun active(now: Long = System.currentTimeMillis()): List<Donor> =
        parse(runCatching { listFile.readText() }.getOrNull())
            .filter { it.start <= now && now < it.end && skinFile(it).isFile }

    fun parse(text: String?): List<Donor> {
        val array = runCatching { JSONObject(text.orEmpty()).optJSONArray("donors") }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val start = instant(o.optString("start")) ?: return@mapNotNull null
            val end = instant(o.optString("end")) ?: return@mapNotNull null
            val skin = o.optString("skin").takeIf(SKIN_PATH::matches) ?: return@mapNotNull null
            Donor(
                id = o.optString("id"),
                name = o.optString("name").take(24),
                message = o.optString("message").take(48),
                amountUsd = o.optDouble("amountUsd", 0.0).takeIf { it.isFinite() } ?: 0.0,
                skin = skin,
                slim = o.optBoolean("slim"),
                start = start,
                end = end,
                grant = o.optString("grant"),
                amountBrl = brl(o),
            )
        }
    }

    /** The donation in reais: its own number, or what was written of it ("R$ 10,00"). */
    private fun brl(o: JSONObject): Double {
        o.optDouble("amountBrl", 0.0).takeIf { it.isFinite() && it > 0 }?.let { return it }
        val said = o.optString("amount").trim()
        if (!said.startsWith("R$")) return 0.0
        val number = said.removePrefix("R$").trim()
        return (if (',' in number) number.replace(".", "").replace(',', '.') else number).toDoubleOrNull() ?: 0.0
    }

    private fun instant(text: String): Long? = runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()

    private fun isPng(bytes: ByteArray) = bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()

    private fun replace(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        part.writeBytes(bytes)
        if (!part.renameTo(file)) {
            file.delete()
            part.renameTo(file)
        }
    }

    fun refresh(context: Context, force: Boolean = false) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            if (!force && now - lastRefresh < REFRESH_MS) return
            lastRefresh = now
            runCatching { Backend.refreshConfig(context) }
            val text = Backend.fetchText(Backend.DATA + "donors.json") ?: return
            if (runCatching { JSONObject(text).getJSONArray("donors") }.isFailure) return
            val donors = parse(text)
            for (donor in donors.filter { now < it.end }) {
                val file = skinFile(donor)
                if (file.isFile) continue
                val bytes = Backend.fetchBytes(Backend.DATA + donor.skin, 256 * 1024) ?: continue
                if (isPng(bytes)) replace(file, bytes)
            }
            replace(listFile, text.toByteArray())
            Backend.fetchText(Backend.DATA + "grants.json")?.let { given(context, it) }
            val keep = donors.filter { now < it.end }.map { skinFile(it).name }.toSet()
            skinsDir.listFiles()?.forEach { if (it.name !in keep) it.delete() }
        }
    }

    private const val PREFS = "pojarush_donors"
    private const val REAIS = "reais"
    /** What gives a donor the launcher's openings, in reais. */
    private const val STYLE = 10.0

    /** Keeps what this launcher donated in all, for when there is no connection. */
    private fun given(context: Context, grants: String) {
        if (runCatching { JSONObject(grants).getJSONArray("grants") }.isFailure) return
        val hash = LauncherId.hash(LauncherId.get(context))
        val reais = parseGrants(grants).filter { it.hash == hash }.sumOf { if (it.amountBrl > 0) it.amountBrl else it.amountUsd * REAIS_PER_DOLLAR }
        prefs(context).edit().putFloat(REAIS, reais.toFloat()).apply()
    }

    private const val REAIS_PER_DOLLAR = 5.5
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Whether the launcher's openings are for this launcher: its player donated enough for them, or made it. */
    fun opensWithStyle(context: Context): Boolean = prefs(context).getFloat(REAIS, 0f) >= STYLE - 0.01 || Developer.isHere(context)

    fun parseGrants(text: String?): List<Grant> {
        val array = runCatching { JSONObject(text.orEmpty()).optJSONArray("grants") }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            Grant(
                id = o.optString("id"),
                hash = o.optString("hash").lowercase(),
                amountUsd = o.optDouble("amountUsd", 0.0).takeIf { it.isFinite() } ?: 0.0,
                claimed = !o.isNull("claimed") && o.optString("claimed").isNotBlank(),
                amountBrl = brl(o),
            )
        }
    }

    fun pendingGrant(context: Context): Grant? {
        val text = Backend.fetchText(Backend.DATA + "grants.json") ?: return null
        val hash = LauncherId.hash(LauncherId.get(context))
        val used = parse(runCatching { listFile.readText() }.getOrNull()).map { it.grant }.toSet()
        return parseGrants(text).firstOrNull { it.hash == hash && !it.claimed && it.id !in used }
    }

    fun publish(context: Context, name: String, message: String, slim: Boolean, skin: ByteArray): Donor {
        val api = Backend.resolveApi(context) ?: throw IOException(context.getString(R.string.backend_unavailable))
        val body = JSONObject()
            .put("id", LauncherId.get(context))
            .put("name", name)
            .put("message", message)
            .put("slim", slim)
            .put("skin", Base64.encodeToString(skin, Base64.NO_WRAP))
        val request = Request.Builder()
            .url("$api/donor")
            .header("User-Agent", "Pojarush/${BuildConfig.VERSION_NAME}")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        Http.client.newCall(request).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw IOException(Backend.errorOf(text) ?: "HTTP ${r.code}")
            val entry = JSONObject(text).getJSONObject("donor")
            val donor = parse(JSONObject().put("donors", JSONArray().put(entry)).toString()).firstOrNull()
                ?: throw IOException("HTTP ${r.code}")
            synchronized(lock) {
                replace(skinFile(donor), skin)
                val current = runCatching { JSONObject(listFile.readText()) }.getOrNull() ?: JSONObject().put("donors", JSONArray())
                val list = current.optJSONArray("donors") ?: JSONArray().also { current.put("donors", it) }
                list.put(entry)
                replace(listFile, current.toString().toByteArray())
            }
            return donor
        }
    }
}
