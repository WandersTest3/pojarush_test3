package com.wanderstest3.pojarush

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.javaedition.Installer
import com.wanderstest3.pojarush.javaedition.JavaFiles
import com.wanderstest3.pojarush.javaedition.JavaLaunch
import com.wanderstest3.pojarush.javaedition.Mojang
import com.wanderstest3.pojarush.javaedition.VersionJson
import com.wanderstest3.pojarush.multiplayer.Friends
import com.wanderstest3.pojarush.multiplayer.Member
import com.wanderstest3.pojarush.multiplayer.Textures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Properties
import java.util.zip.ZipFile

/** What the players of Pojarush see of each other in the game: the skin and the cape, which no account tells for who has
 * none, and the icon beside the name. The backend knows them by name (backend/worker, `Players`), and in the game
 * java-agent and the Rust engines ask it. */
object Players {
    private const val PREFS = "pojarush_players"
    private const val TOLD = "told"
    private const val WHEN = "when"
    /** A name nobody tells of any more is anyone's after a month. */
    private const val AGAIN = 7 * 24 * 3600_000L
    private const val BEAT = 5 * 60_000L
    private const val LIMIT = 90 * 1024
    private val NAME = Regex("[A-Za-z0-9_]{2,16}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val one = Mutex()

    private class Look(val skin: ByteArray?, val cape: ByteArray?, val slim: Boolean) {
        val skinHash = hash(skin)
        val capeHash = hash(cape)
    }

    private fun digest(name: String, bytes: ByteArray) = MessageDigest.getInstance(name).digest(bytes).joinToString("") { "%02x".format(it) }
    /** A picture's name, as the backend gives it. */
    private fun hash(bytes: ByteArray?) = bytes?.let { digest("SHA-256", it).take(40) }.orEmpty()

    private fun kept(profile: Profile): File = File(JavaFiles.home.parentFile ?: JavaFiles.home, "players/${profile.key.replace(':', '_')}")

    private fun png(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    /** What [profile] looks like: from the files of the launcher, or with [ask] from the account's service. */
    private suspend fun look(context: Context, profile: Profile, ask: Boolean): Look {
        val folder = kept(profile)
        val skinFile = File(folder, "skin.png")
        val capeFile = File(folder, "cape.png")
        if (ask) {
            val data = runCatching { Skins.load(profile) }.getOrNull()
            if (data?.skin != null || data?.cape != null || !(profile.microsoft || profile.ely)) {
                val offline = !profile.microsoft && !profile.ely
                val skin = data?.skin?.let { runCatching { Skins.skinOf(context, png(it)) }.getOrNull() }
                val cape = data?.cape?.takeIf { it.width == it.height * 2 && it.width in listOf(64, 128, 256, 512) }?.let(::png)
                folder.mkdirs()
                for ((file, bytes) in listOf(skinFile to skin, capeFile to cape)) if (bytes != null && bytes.size <= LIMIT) file.writeBytes(bytes) else file.delete()
                File(folder, "slim").apply { if (if (offline) ControlSettings(context).skinModel == "slim" else data?.slim == true) writeText("") else delete() }
            }
        }
        return Look(skinFile.takeIf { it.isFile }?.readBytes(), capeFile.takeIf { it.isFile }?.readBytes(), File(folder, "slim").isFile)
    }

    /** How [profile] is seen in the lobby, with the pictures of it kept for the others. Who has no skin is seen with the one the game gives them. */
    suspend fun card(context: Context, profile: Profile): Member {
        val look = look(context, profile, ask = true)
        val arms = if (profile.microsoft || profile.ely) "wide" else ControlSettings(context).skinModel
        val skin = look.skin ?: Skins.load(profile, arms).skin?.let { Skins.png(it) }
        fun keep(png: ByteArray?): String = if (png == null || !Textures.valid(png)) "" else Textures.hash(png).also { Friends.textures.put(it, png) }
        val name = profile.name.filter { it.isLetterOrDigit() && it.code < 128 || it == '_' }.take(16).ifEmpty { "Player" }
        return Member(
            LauncherId.hash(LauncherId.get(context)).take(32), name, "pojarush", if (look.skin == null) arms == "slim" else look.slim,
            com.wanderstest3.pojarush.ui.Openings.allowed(context), keep(skin), keep(look.cape),
        )
    }

    /** What the backend knows of [stranger], who is known by name alone. */
    fun find(context: Context, stranger: Member, textures: Textures): Member? {
        val api = Backend.resolveApi(context) ?: return null
        val (code, text) = post("$api/players", JSONObject().put("names", JSONArray().put(stranger.name)))
        if (code != 200) return null
        val found = JSONObject(text).getJSONObject("players").optJSONObject(stranger.name) ?: return null
        fun keep(hash: String): String {
            val png = Backend.fetchBytes("$api/textures/$hash".takeIf { hash.length == 40 } ?: return "", Textures.LIMIT) ?: return ""
            if (!Textures.valid(png) || Textures.hash(png) != hash) return ""
            textures.put(hash, png)
            return hash
        }
        return stranger.copy(slim = found.optBoolean("slim"), skin = keep(found.optString("skin")), cape = keep(found.optString("cape")))
    }

    private fun post(url: String, body: JSONObject): Pair<Int, String> =
        Http.client.newCall(Request.Builder().url(url).header("User-Agent", "Pojarush/${BuildConfig.VERSION_NAME}").post(body.toString().toRequestBody("application/json".toMediaType())).build())
            .execute().use { it.code to it.body.string() }

    /** Tells the others how the chosen account looks, when that changed. */
    fun tell(context: Context) {
        val app = context.applicationContext
        scope.launch {
            one.withLock { runCatching { told(app) }.onFailure { Log.w("Pojarush", "The player's look", it) } }
        }
    }

    private suspend fun told(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val api = Backend.resolveApi(context) ?: return
        val id = LauncherId.get(context)
        if (!ControlSettings(context).showToPlayers) {
            if (prefs.getString(TOLD, null) != null && post("$api/players/me", JSONObject().put("id", id).put("off", true)).first == 200) prefs.edit().remove(TOLD).apply()
            return
        }
        val profile = Accounts.profile.value ?: return
        if (!NAME.matches(profile.name)) return
        val look = look(context, profile, ask = true)
        val uuid = profile.uuid.replace("-", "").ifEmpty { JavaLaunch.offlineUuid(profile.name) }
        val kind = if (profile.microsoft) "ms" else if (profile.ely) "ely" else "offline"
        val now = listOf(kind, profile.name, uuid, look.skinHash, look.capeHash, look.slim).joinToString("|")
        if (prefs.getString(TOLD, null) == now && System.currentTimeMillis() - prefs.getLong(WHEN, 0) in 0 until AGAIN) return
        val body = JSONObject().put("id", id).put("name", profile.name).put("uuid", uuid).put("kind", kind).put("slim", look.slim)
        look.skin?.let { body.put("skin", Base64.encodeToString(it, Base64.NO_WRAP)) }
        look.cape?.let { body.put("cape", Base64.encodeToString(it, Base64.NO_WRAP)) }
        if (kind != "offline") prove(profile, uuid)?.let { body.put("proof", it) }
        val (code, text) = post("$api/players/me", body)
        // Somebody else's name is asked for again in a week, or when something changes.
        if (code == 200 || code == 409 || code == 400) prefs.edit().putString(TOLD, now).putLong(WHEN, System.currentTimeMillis()).apply()
        if (code != 200) Log.w("Pojarush", "The player's look: HTTP $code ${text.take(200)}")
    }

    /** Joins a server that doesn't exist, whose name only the backend hears: with it Mojang or Ely.by tells whose account it is.
     * The account's token goes to them alone. */
    private fun prove(profile: Profile, uuid: String): String? = runCatching {
        val server = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val site = if (profile.microsoft) "https://sessionserver.mojang.com/session/minecraft/join" else "https://authserver.ely.by/session/join"
        val (code, _) = post(site, JSONObject().put("accessToken", profile.accessToken).put("selectedProfile", uuid).put("serverId", server))
        server.takeIf { code in 200..299 }
    }.getOrNull()

    /** While a game is open, the others are told now and then that this player is in it. */
    fun beat(context: Context, name: String): Job? {
        val app = context.applicationContext
        if (!ControlSettings(app).showToPlayers || !NAME.matches(name)) return null
        return scope.launch {
            while (true) {
                say(app, name, true)
                delay(BEAT)
            }
        }
    }

    fun gone(context: Context, name: String) {
        val app = context.applicationContext
        if (ControlSettings(app).showToPlayers && NAME.matches(name)) Thread { say(app, name, false) }.start()
    }

    private fun say(context: Context, name: String, playing: Boolean) {
        runCatching {
            val api = Backend.resolveApi(context) ?: return
            post("$api/players", JSONObject().put("names", JSONArray()).put("me", name).put("id", LauncherId.get(context)).put("playing", playing))
        }
    }

    // What the games need.

    private val ICONS = listOf("pojarush", "cryogenic", "cryogenic_pc")

    private fun pictures(context: Context) = ICONS.map { icon -> context.assets.open("java/players/$icon.png").use { it.readBytes() } }

    /** Minecraft's own letters ([font], its `default.json`) and the icons before them. */
    private fun withIcons(font: JSONObject): JSONObject {
        val providers = JSONArray()
        for (i in ICONS.indices) providers.put(JSONObject().put("type", "bitmap").put("file", "minecraft:font/pojarush_$i.png").put("ascent", 8).put("height", 9).put("chars", JSONArray().put((FIRST + i).toString())))
        val before = font.getJSONArray("providers")
        for (i in 0 until before.length()) providers.put(before.get(i))
        return font.put("providers", providers)
    }

    /** Gives a Rust game's prepared files the icons, as letters of its font. Whether they are there. */
    fun letters(context: Context, resources: File): Boolean = runCatching {
        val font = File(resources, "assets/minecraft/font/default.json")
        val text = font.readText()
        val pictures = pictures(context)
        val files = pictures.indices.map { File(resources, "assets/minecraft/textures/font/pojarush_$it.png") }
        if ("font/pojarush_0.png" in text && files.withIndex().all { (i, file) -> file.length() == pictures[i].size.toLong() }) return true
        files.forEachIndexed { i, file -> file.writeBytes(pictures[i]) }
        if ("font/pojarush_0.png" !in text) {
            val part = File(font.parentFile, "default.json.part")
            part.writeText(withIcons(JSONObject(text)).toString())
            if (!part.renameTo(font)) return false
        }
        // The game's own copy of all of these files in one, which it makes again.
        File(resources, "horizon-data.bin").delete()
        true
    }.onFailure { Log.w("Pojarush", "The icons' letters", it) }.getOrDefault(false)

    /** What Java is started with for the game to show the others (java-agent), or null where the game is too old for it. */
    suspend fun agent(context: Context, version: VersionJson, profile: Profile): String? {
        if (Mojang.compare(version.game, "1.7.10") < 0) return null
        val folder = File(JavaFiles.home, "players").apply { mkdirs() }
        val jar = File(folder, "agent-${BuildConfig.VERSION_CODE}.jar")
        if (!jar.isFile) {
            folder.listFiles { f -> f.name.startsWith("agent-") }.orEmpty().forEach { it.delete() }
            val part = File(folder, "agent.part")
            context.assets.open("java/agent.jar").use { input -> part.outputStream().use { input.copyTo(it) } }
            part.renameTo(jar)
        }
        return "-javaagent:$jar=${settings(context, profile)}"
    }

    /** The skin was changed while Minecraft Java is open: the agent reads its settings again. */
    fun again(context: Context, profile: Profile) {
        val app = context.applicationContext
        scope.launch { runCatching { settings(app, profile) }.onFailure { Log.w("Pojarush", "The player's look", it) } }
    }

    private suspend fun settings(context: Context, profile: Profile): File {
        val look = look(context, profile, ask = !profile.microsoft && !profile.ely)
        for ((bytes, hash) in listOf(look.skin to look.skinHash, look.cape to look.capeHash)) if (bytes != null) {
            // Where the game keeps what it downloaded: until 1.12 by its name, later by that name's own hash.
            for (name in listOf(hash, digest("SHA-1", hash.toByteArray(Charsets.UTF_16LE)))) {
                val file = File(JavaFiles.assets, "skins/${name.take(2)}/$name")
                if (file.length() != bytes.size.toLong()) file.apply { parentFile?.mkdirs() }.writeBytes(bytes)
            }
        }
        val settings = File(JavaFiles.home, "players/agent.properties")
        val values = Properties()
        values["api"] = Backend.api(context).orEmpty()
        values["me"] = profile.name
        values["skin"] = look.skinHash
        values["cape"] = look.capeHash
        values["slim"] = look.slim.toString()
        values["icons"] = "true"
        val part = File(settings.path + ".part")
        part.outputStream().use { values.store(it, null) }
        if (!part.renameTo(settings)) part.copyTo(settings, overwrite = true)
        return settings
    }

    /** The name of a list of the game's files that is [version]'s own with the icons, as letters of its font, or its own where that can't be. */
    fun assets(context: Context, version: VersionJson): String {
        val own = version.assets
        val base = File(JavaFiles.assets, "indexes/$own.json")
        if (Mojang.compare(version.game, "1.7.10") < 0 || !base.isFile) return own
        val name = "$own-pojarush-${version.game}"
        val target = File(JavaFiles.assets, "indexes/$name.json")
        if (target.isFile && target.lastModified() >= base.lastModified() && target.length() > base.length()) return name
        return runCatching {
            val list = JSONObject(base.readText())
            val objects = list.getJSONObject("objects")
            fun put(path: String, bytes: ByteArray) {
                val hash = digest("SHA-1", bytes)
                val file = File(JavaFiles.assets, "objects/${hash.take(2)}/$hash")
                if (file.length() != bytes.size.toLong()) file.apply { parentFile?.mkdirs() }.writeBytes(bytes)
                objects.put("minecraft/$path", JSONObject().put("hash", hash).put("size", bytes.size))
            }
            val pictures = pictures(context)
            if (Mojang.compare(version.game, "1.13") >= 0) {
                val font = ZipFile(Installer.clientJar(version)).use { zip -> JSONObject(zip.getInputStream(zip.getEntry("assets/minecraft/font/default.json")).use { it.readBytes() }.toString(Charsets.UTF_8)) }
                pictures.forEachIndexed { i, bytes -> put("textures/font/pojarush_$i.png", bytes) }
                put("font/default.json", withIcons(font).toString().toByteArray())
            } else put("textures/font/unicode_page_e9.png", page(pictures))
            val part = File(target.parentFile, "$name.part")
            part.writeText(list.toString())
            if (!part.renameTo(target)) return own
            name
        }.onFailure { Log.w("Pojarush", "The icons' letters", it) }.getOrDefault(own)
    }

    /** Letters nobody uses (java-agent, `Hooks`). */
    private const val FIRST = '\uE9A1'

    /** Until 1.12 every letter is in a picture of 16 by 16 of them. */
    private fun page(pictures: List<ByteArray>): ByteArray {
        val size = 64
        val page = Bitmap.createBitmap(16 * size, 16 * size, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(page)
        pictures.forEachIndexed { i, bytes ->
            val icon = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)!!
            val code = FIRST.code + i
            val left = (code and 15) * size
            val top = (code shr 4 and 15) * size
            val height = size * icon.height / icon.width
            val sharp = android.graphics.Paint(if (i == 0) 0 else android.graphics.Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(icon, null, android.graphics.Rect(left, top + (size - height) / 2, left + size, top + (size - height) / 2 + height), sharp)
        }
        return png(page)
    }
}
