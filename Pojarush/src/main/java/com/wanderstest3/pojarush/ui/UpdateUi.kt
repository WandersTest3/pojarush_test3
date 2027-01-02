package com.wanderstest3.pojarush.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.wanderstest3.pojarush.BuildConfig
import com.wanderstest3.pojarush.R
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

object Updates {
    private const val PREFS = "pojarush_updates"
    private const val SEEN = "changelog_seen"
    private const val DISMISSED = "update_dismissed"
    private const val RELEASES = "https://api.github.com/repos/WandersTest3/Pojarush_Test3/releases?per_page=30"
    /** `v5.0.1`, or with the launcher's name before it: `Pojarush-V5.0.1`. */
    private val VERSION_TAG = Regex("^(?:pojarush[-_ .]*)?v?(\\d+(?:\\.\\d+)+(?:-.*)?)$", RegexOption.IGNORE_CASE)

    data class Release(val version: String, val url: String, val notes: String)

    /** The version in a release's tag, or null for a tag of something else. */
    fun versionOf(tag: String): String? = VERSION_TAG.find(tag.trim())?.groupValues?.get(1)

    fun current(): String = BuildConfig.VERSION_NAME.substringBefore('-')

    fun parse(version: String): List<Int> =
        version.trim().removePrefix("v").removePrefix("V").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }

    fun compare(a: String, b: String): Int {
        val x = parse(a)
        val y = parse(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun changelogPending(context: Context): Boolean {
        val p = prefs(context)
        val seen = p.getString(SEEN, null)
        if (seen == null) {
            p.edit().putString(SEEN, current()).apply()
            return false
        }
        return compare(seen, current()) != 0
    }

    fun markSeen(context: Context) {
        prefs(context).edit().putString(SEEN, current()).apply()
    }

    fun dismissed(context: Context, version: String) {
        prefs(context).edit().putString(DISMISSED, version).apply()
    }

    fun wasDismissed(context: Context, version: String) = prefs(context).getString(DISMISSED, null) == version

    fun fetchReleases(): List<Release> = try {
        val connection = URL(RELEASES).openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "Pojarush/${current()}")
        try {
            if (connection.responseCode != 200) {
                emptyList()
            } else {
                val array = JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
                (0 until array.length()).mapNotNull { i ->
                    val json = array.optJSONObject(i) ?: return@mapNotNull null
                    val version = versionOf(json.optString("tag_name"))
                    if (json.optBoolean("draft") || json.optBoolean("prerelease") || version == null) {
                        null
                    } else {
                        Release(version, json.optString("html_url"), json.optString("body"))
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun notes(body: String): List<Pair<String, Boolean>> = body.replace("\r", "").lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && it != "---" }
        .map { line ->
            val heading = line.startsWith("#")
            val text = line.trimStart('#').trim()
                .let { if (it.startsWith("- ") || it.startsWith("* ")) "• " + it.substring(2) else it }
                .replace("**", "")
                .replace("`", "")
            text to heading
        }
}

@Composable
fun UpdateDialogs() {
    val context = LocalContext.current
    var changelog by remember { mutableStateOf<Updates.Release?>(null) }
    var release by remember { mutableStateOf<Updates.Release?>(null) }
    LaunchedEffect(Unit) {
        val pending = Updates.changelogPending(context)
        val releases = withContext(Dispatchers.IO) { Updates.fetchReleases() }
        if (pending) {
            changelog = releases.firstOrNull { Updates.compare(it.version, Updates.current()) == 0 && it.notes.isNotBlank() }
        }
        val latest = releases.maxWithOrNull { a, b -> Updates.compare(a.version, b.version) }
        if (latest != null && Updates.compare(latest.version, Updates.current()) > 0 && !Updates.wasDismissed(context, latest.version)) {
            release = latest
        }
    }
    val shown = changelog
    if (shown != null) {
        val close = {
            Updates.markSeen(context)
            changelog = null
        }
        com.wanderstest3.pojarush.ui.PojarushAlert(
            onDismissRequest = close,
            modifier = WideDialog,
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text(stringResource(R.string.changelog_title, Updates.current())) },
            text = {
                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Updates.notes(shown.notes).forEach { (line, heading) ->
                        if (heading) {
                            Text(line, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        } else {
                            Text(line)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.changelog_ok)) } },
        )
    } else {
        release?.let { r ->
            com.wanderstest3.pojarush.ui.PojarushAlert(
                onDismissRequest = { release = null },
                title = { Text(stringResource(R.string.update_title, r.version)) },
                text = { Text(stringResource(R.string.update_message, Updates.current(), r.version)) },
                confirmButton = {
                    TextButton(onClick = {
                        val url = r.url.ifBlank { "https://github.com/WandersTest3/Pojarush_Test3/releases/latest" }
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        release = null
                    }) { Text(stringResource(R.string.update_now)) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        Updates.dismissed(context, r.version)
                        release = null
                    }) { Text(stringResource(R.string.update_later)) }
                },
            )
        }
    }
}
