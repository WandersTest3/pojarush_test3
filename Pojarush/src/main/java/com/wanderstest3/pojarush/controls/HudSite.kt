package com.wanderstest3.pojarush.controls

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.wanderstest3.pojarush.BuildConfig
import com.wanderstest3.pojarush.GithubAccount
import com.wanderstest3.pojarush.Http
import com.wanderstest3.pojarush.Paths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.Normalizer

/** The HUDs players share on the mods site (WandersTest3/Pojarush_Test3-Mods). The site has no
 * server: what someone sends goes to a public repository of their own account, and an issue asks
 * the site's bot to publish it. This does what the site's own page does. */
object HudSite {
    const val SITE = "https://wanderstest3.github.io/Pojarush_Test3-Mods/"
    private const val API = "https://api.github.com"
    private const val BOT = "github-actions[bot]"
    private const val JSON = "application/json"
    /** The launchers that read a layout as Pojarush writes it. */
    private val LAUNCHERS = listOf("pojarush", "cryogenic")

    data class Part(val url: String, val sha256: String, val size: Long)

    data class Hud(
        val id: String, val name: String, val summary: String, val description: String, val owners: List<String>, val launchers: List<String>,
        val picture: String, val previews: List<String>, val controls: Part, val icons: Part?, val downloads: Long, val updated: String,
    ) {
        val page: String get() = "${SITE}hud.html?id=$id"
        fun isOf(login: String?) = login != null && owners.any { it.equals(login, ignoreCase = true) }
    }

    /** The site's limits, from its own list. */
    data class Rules(val repo: String, val uploads: String, val most: Int, val jsonBytes: Long, val zipBytes: Long)

    private fun JSONArray?.strings() = this?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()

    /** [name] of the site as it is now, or as it last was when there is no internet. */
    private fun text(name: String): String {
        val kept = File(Paths.cache, "hud-site/$name")
        return runCatching {
            Http.client.newCall(Request.Builder().url("$SITE$name?t=${System.currentTimeMillis()}").build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                r.body.string()
            }
        }.onSuccess {
            kept.parentFile?.mkdirs()
            kept.writeText(it)
        }.getOrElse { if (kept.isFile) kept.readText() else throw it }
    }

    fun rules(): Rules = JSONObject(text("config.json")).let { o ->
        Rules(o.getString("repo"), o.getString("uploadsRepo"), o.optInt("maxHudsPerPerson", 3), o.optLong("maxHudJsonMiB", 1) shl 20, o.optLong("maxHudZipMiB", 5) shl 20)
    }

    /** Every HUD of the site, the newest first. */
    fun list(): List<Hud> = parse(text("huds.json"))

    internal fun parse(text: String): List<Hud> {
        val all = JSONObject(text).getJSONArray("huds")
        fun part(o: JSONObject?): Part? = o?.optString("url")?.takeIf { it.startsWith("https://") }?.let { Part(it, o.optString("sha256"), o.optLong("size")) }
        return (0 until all.length()).mapNotNull { i ->
            val o = all.getJSONObject(i)
            val files = o.optJSONObject("files")
            Hud(
                o.getString("id"), o.getString("name"), o.optString("summary"), o.optString("description"), o.optJSONArray("owners").strings(), o.optJSONArray("launchers").strings(),
                SITE + o.optString("thumb"), o.optJSONArray("previews").strings().map { SITE + it }, part(files?.optJSONObject("controls")) ?: return@mapNotNull null,
                part(files?.optJSONObject("icons")), o.optLong("downloads"), o.optString("updated"),
            )
        }.sortedByDescending { it.updated }
    }

    private fun bytes(part: Part): ByteArray = ByteArrayOutputStream().also { Http.download(part.url, it, part.size, "SHA-256", part.sha256) {} }.toByteArray()

    /** Puts [hud] among the player's layouts, with its icons, and gives its id. */
    fun download(hud: Hud): String {
        val text = String(bytes(hud.controls), Charsets.UTF_8)
        hud.icons?.let { HudImages.importLayoutZip(bytes(it)) }
        return ControlLayouts.add(text, hud.name, LayoutInfo(author = hud.owners.firstOrNull().orEmpty(), description = hud.summary))
    }

    /** The name the site gives the HUD called [name]: `Meu HUD 2` is `meu_hud_2`. */
    fun idOf(name: String): String = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(Regex("[\\u0300-\\u036f]"), "")
        .replace(Regex("[^a-z0-9]+"), "_").trim('_').take(64)

    // Sending

    enum class Step { PREPARE, SEND, CHECK, LIVE }

    sealed interface State {
        data object Idle : State
        data class Running(val name: String, val step: Step) : State
        data class Done(val name: String, val page: String?) : State
        data class Refused(val name: String, val why: String) : State
        /** The bot or the site takes long; nothing has to be sent again. */
        data class Late(val name: String) : State
        data object SignInAgain : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state = _state.asStateFlow()
    val busy: Boolean get() = _state.value is State.Running

    fun seen() {
        if (!busy) _state.value = State.Idle
    }

    /** The layout the player asked to post from the editor. */
    val toPost = MutableStateFlow<String?>(null)

    private class Refusal(val code: Int, message: String) : IOException(message)

    private fun call(method: String, path: String, body: JSONObject? = null): String {
        val request = Request.Builder().url(API + path).header("Accept", "application/vnd.github+json").header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "Pojarush/${BuildConfig.VERSION_NAME}").header("Cache-Control", "no-cache")
            .header("Authorization", "Bearer ${GithubAccount.token.orEmpty()}")
            .method(method, body?.toString()?.toRequestBody(JSON.toMediaType())).build()
        Http.client.newCall(request).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw Refusal(r.code, runCatching { JSONObject(text).getString("message") }.getOrDefault("GitHub ${r.code}"))
            return text
        }
    }

    private suspend fun <T> again(times: Int = 3, run: () -> T): T {
        repeat(times - 1) {
            try {
                return run()
            } catch (e: Refusal) {
                if (e.code in 400..499 && e.code != 409) throw e
            } catch (_: IOException) {
            }
            delay(2000)
        }
        return run()
    }

    /** The player's repository for what they send, made if it isn't there. */
    private suspend fun repository(rules: Rules): String {
        try {
            val found = JSONObject(again { call("GET", "/repos/${GithubAccount.login}/${rules.uploads}") })
            if (found.getBoolean("private")) throw IOException("${found.getString("full_name")} is private, and the site can only read a public one")
            return found.getString("full_name")
        } catch (e: Refusal) {
            if (e.code != 404) throw e
        }
        val made = JSONObject(
            call(
                "POST", "/user/repos",
                JSONObject().put("name", rules.uploads).put("description", "Files sent to the Pojarush Mods site").put("auto_init", true)
                    .put("has_issues", false).put("has_wiki", false).put("has_projects", false),
            )
        )
        val name = made.getString("full_name")
        // GitHub answers before the repository is there.
        for (n in 0 until 10) {
            if (runCatching { call("GET", "/repos/$name/git/ref/heads/${made.getString("default_branch")}") }.isSuccess) break
            delay(2000)
        }
        return name
    }

    private class Sent(val repository: String, val commit: String, val ref: String)

    private suspend fun send(rules: Rules, files: Map<String, ByteArray>): Sent {
        val repository = repository(rules)
        step(Step.SEND)
        val tree = JSONArray()
        files.forEach { (name, bytes) ->
            val blob = again { call("POST", "/repos/$repository/git/blobs", JSONObject().put("content", Base64.encodeToString(bytes, Base64.NO_WRAP)).put("encoding", "base64")) }
            tree.put(JSONObject().put("path", name).put("mode", "100644").put("type", "blob").put("sha", JSONObject(blob).getString("sha")))
        }
        val made = JSONObject(again { call("POST", "/repos/$repository/git/trees", JSONObject().put("tree", tree)) }).getString("sha")
        val commit = JSONObject(
            again { call("POST", "/repos/$repository/git/commits", JSONObject().put("message", "Sent from the Pojarush launcher").put("tree", made).put("parents", JSONArray())) }
        ).getString("sha")
        val ref = "heads/site-${System.currentTimeMillis()}"
        again { call("POST", "/repos/$repository/git/refs", JSONObject().put("ref", "refs/$ref").put("sha", commit)) }
        return Sent(repository, commit, ref)
    }

    private fun step(step: Step) {
        (_state.value as? State.Running)?.let { _state.value = it.copy(step = step) }
    }

    /** What the bot said to request [issue]: null when it hasn't answered, empty when it did it. */
    private fun answer(rules: Rules, issue: Int): String? {
        val said = JSONArray(call("GET", "/repos/${rules.repo}/issues/$issue/comments?per_page=30"))
        val text = (0 until said.length()).map(said::getJSONObject).firstOrNull { it.getJSONObject("user").getString("login") == BOT }?.getString("body") ?: return null
        if (text.startsWith("✅")) return ""
        return text.substringAfter("\n\n", text.removePrefix("❌")).trim()
    }

    private fun live(issue: Int): Boolean = Http.client.newCall(Request.Builder().url("${SITE}state.json?t=${System.currentTimeMillis()}").build()).execute().use { r ->
        r.isSuccessful && JSONObject(r.body.string()).getJSONArray("done").let { a -> (0 until a.length()).any { a.getInt(it) == issue } }
    }

    private fun ask(verb: String, id: String, name: String, meta: JSONObject, page: String?, files: (Rules) -> Map<String, ByteArray>) {
        if (busy) return
        _state.value = State.Running(name, Step.PREPARE)
        scope.launch {
            _state.value = try {
                val rules = rules()
                val sending = files(rules)
                val sent = if (sending.isEmpty()) null else send(rules, sending)
                if (sent == null) step(Step.SEND)
                val body = JSONObject().put("v", 1).put("root", "huds").put("id", id).put("meta", meta)
                sent?.let { body.put("files", JSONArray(sending.keys)).put("repo", it.repository).put("commit", it.commit) }
                val issue = JSONObject(
                    again(2) {
                        call(
                            "POST", "/repos/${rules.repo}/issues",
                            JSONObject().put("title", "[site] $verb hud $id").put(
                                "body",
                                "Sent from the Pojarush launcher. The bot answers here and closes this issue.\n\n```json\n${body.toString().replace("`", "\\u0060")}\n```\n",
                            ),
                        )
                    }
                ).getInt("number")
                follow(rules, issue, name, page).also { sent?.let { s -> runCatching { call("DELETE", "/repos/${s.repository}/git/refs/${s.ref}") } } }
            } catch (e: Refusal) {
                if (e.code == 401) State.SignInAgain else State.Refused(name, e.message.orEmpty())
            } catch (e: Exception) {
                State.Refused(name, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private suspend fun follow(rules: Rules, issue: Int, name: String, page: String?): State {
        step(Step.CHECK)
        var began = System.currentTimeMillis()
        while (true) {
            val said = runCatching { answer(rules, issue) }.getOrNull()
            if (said == "") break
            if (said != null) return State.Refused(name, said)
            if (System.currentTimeMillis() - began > 5 * 60_000L) return State.Late(name)
            delay(3000)
        }
        step(Step.LIVE)
        began = System.currentTimeMillis()
        while (!runCatching { live(issue) }.getOrDefault(false)) {
            if (System.currentTimeMillis() - began > 4 * 60_000L) return State.Late(name)
            delay(3000)
        }
        return State.Done(name, page)
    }

    /** Posts the layout [id] as [name], or updates the player's HUD of that name. */
    fun publish(context: Context, id: String, defaultName: String, hud: String, name: String, summary: String, description: String, picture: Bitmap, update: Boolean) {
        val app = context.applicationContext
        val meta = JSONObject().put("name", name).put("summary", summary).put("description", description).put("launchers", JSONArray(LAUNCHERS)).put("picture", "launcher")
        ask(if (update) "edit" else "publish", hud, name, meta, "${SITE}hud.html?id=$hud") { rules ->
            val layout = ControlLayouts.load(app, id, defaultName)
            val files = LinkedHashMap<String, ByteArray>()
            files["controls.json"] = ControlLayouts.text(app, id, defaultName).toByteArray(Charsets.UTF_8)
            if (files.getValue("controls.json").size > rules.jsonBytes) throw IOException("The controls take more than ${rules.jsonBytes shr 20} MB")
            HudImages.used(layout).takeIf { it.isNotEmpty() }?.let { files["icons.zip"] = HudImages.zipped(it) }
            if ((files["icons.zip"]?.size ?: 0) > rules.zipBytes) throw IOException("The icons take more than ${rules.zipBytes shr 20} MB")
            files["preview-1.png"] = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            files
        }
    }

    fun delete(hud: Hud) = ask("delete", hud.id, hud.name, JSONObject().put("delete", true), null) { emptyMap() }
}
