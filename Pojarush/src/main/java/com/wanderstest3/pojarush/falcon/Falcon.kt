package com.wanderstest3.pojarush.falcon

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import com.wanderstest3.pojarush.Accounts
import com.wanderstest3.pojarush.MicrosoftAuth
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.Profile
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.javaedition.Fetch
import com.wanderstest3.pojarush.javaedition.Fetcher
import com.wanderstest3.pojarush.javaedition.Mojang
import com.wanderstest3.pojarush.javaedition.Work
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** The C++ area's game. Falcon has nothing of Minecraft's: it reads what is downloaded here from Mojang, and asks for an
 * account that owns the game. */
object Falcon {
    const val GAME = "26.4"
    const val SITE = "https://github.com/itarqos5/Falcon"
    const val CREDIT = "Copyright (c) 2026 Literal and the Falcon contributors ($SITE)"

    /** The version whose data [TABLES] were made from, which 26.4 reads as well. */
    private const val DATA = "26.3"
    private const val TABLES = "https://github.com/itarqos5/Falcon/releases/download/v1.2.0/falcon-data-26.3.zip"
    private const val TABLES_SHA256 = "e32757140d4974aa622a0505c5db377d2244685cc202f3fe1de5cad5e9e91309"
    private const val PREFS = "falcon"
    private const val LAST = "last.json"

    /** What the player may look into. */
    val folder: File get() = File(Paths.publicRoot, "falcon")
    val packs: File get() = File(folder, "resourcepacks")
    val shaders: File get() = File(folder, "shaderpacks")
    val mods: File get() = File(folder, "mods")
    val options: File get() = File(folder, "falcon_options.txt")
    private val logs: File get() = File(folder, "data/Falcon/logs")
    /** This run's log, or the last one's: when a run ends its log takes the date for a name. */
    val log: File get() = File(logs, "latest.log").takeIf { it.isFile } ?: logs.listFiles { f -> f.name.endsWith(".log") }.orEmpty().maxByOrNull { it.lastModified() } ?: File(logs, "latest.log")

    private val root: File get() = File(Paths.privateRoot, "falcon")
    private val done: File get() = File(root, "ready-$GAME")
    private fun home(version: String) = File(root, version)

    /** Whether this launcher was built with the game (falcon/build.sh). */
    fun here(context: Context): Boolean = File(context.applicationInfo.nativeLibraryDir, "libfalcon_game.so").isFile
    val installed: Boolean get() = done.isFile
    fun size(): Long = root.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    fun told(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("told", false)
    fun tell(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("told", true).apply()

    /** Downloads what the game reads. What is already here isn't downloaded again. */
    suspend fun install(context: Context) {
        done.delete()
        val old = File(context.filesDir, "falcon")
        if (old.isDirectory) old.deleteRecursively()
        game(DATA, context, sounds = false)
        game(GAME, context, sounds = true)
        Work.step(context.getString(R.string.falcon_tables))
        val tables = File(home(DATA), "tables.zip")
        Fetcher.one(Fetch(TABLES, tables, TABLES_SHA256))
        if (!Fetcher.isRight(tables, TABLES_SHA256, 0)) throw IOException("SHA-256: ${tables.name}")
        unzip(tables, home(DATA)) { true }
        tables.delete()
        done.writeText("")
    }

    /** Downloads one of Modrinth's resource packs or shaders. */
    fun add(release: com.wanderstest3.pojarush.javaedition.JavaModrinth.Release, content: com.wanderstest3.pojarush.javaedition.Content, progress: (Long, Long) -> Unit) {
        val folder = (if (content == com.wanderstest3.pojarush.javaedition.Content.SHADER) shaders else packs).apply { mkdirs() }
        val out = File(folder, com.wanderstest3.pojarush.javaedition.JavaFiles.safeName(release.file))
        val part = File(folder, ".${out.name}.part")
        try {
            part.outputStream().use { com.wanderstest3.pojarush.Http.download(release.url, it, release.size, "SHA-512", release.sha512) { done -> progress((done * release.size).toLong(), release.size) } }
            if (!part.renameTo(out)) throw IOException(out.name)
        } finally {
            part.delete()
        }
    }

    fun remove() {
        root.deleteRecursively()
    }

    private suspend fun game(version: String, context: Context, sounds: Boolean) {
        val entry = Mojang.games().firstOrNull { it.id == version } ?: throw IOException("Mojang: Minecraft $version")
        val about = File(root, "$version.json")
        Fetcher.all(listOf(Fetch(entry.url, about, entry.sha1)), true)
        val info = JSONObject(about.readText())
        val jar = info.getJSONObject("downloads").getJSONObject("client")
        val out = home(version).apply { mkdirs() }
        val unpacked = File(out, ".unpacked-${jar.getString("sha1")}")
        if (!unpacked.isFile) {
            val file = File(out, "client.jar")
            Fetcher.all(listOf(Fetch(jar.getString("url"), file, jar.getString("sha1"), jar.getLong("size"))), true, Work.bytes("Minecraft $version"))
            Work.step(context.getString(R.string.falcon_unpacking, version))
            unzip(file, out) { it.startsWith("assets/") || it.startsWith("data/") }
            file.delete()
            unpacked.writeText("")
        }
        if (!sounds) return
        val index = info.getJSONObject("assetIndex")
        val list = File(out, "index.json")
        Fetcher.all(listOf(Fetch(index.getString("url"), list, index.getString("sha1"), index.getLong("size"))), true)
        val objects = JSONObject(list.readText()).getJSONObject("objects")
        Fetcher.all(objects.keys().asSequence().map { name ->
            val one = objects.getJSONObject(name)
            val hash = one.getString("hash")
            Fetch("https://resources.download.minecraft.net/${hash.take(2)}/$hash", inside(out, "assets/$name"), hash, one.getLong("size"))
        }.toList(), false, Work.bytes(context.getString(R.string.falcon_sounds)))
    }

    private fun unzip(file: File, folder: File, wanted: (String) -> Boolean) = ZipFile(file).use { zip ->
        for (entry in zip.entries()) {
            if (entry.isDirectory || !wanted(entry.name)) continue
            val out = inside(folder, entry.name).apply { parentFile?.mkdirs() }
            zip.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
        }
    }

    private fun inside(folder: File, name: String): File = File(folder, name).canonicalFile.also {
        if (!it.path.startsWith(folder.canonicalPath + File.separator)) throw IOException(name)
    }

    /** What the next game opens with, for its process to read once. */
    class Plan(val arguments: List<String>, val token: String)

    /** Signs in again if it is time to, and leaves the plan for [FalconActivity]. */
    fun prepare(context: Context, player: Profile) {
        val now = MicrosoftAuth.refresh(player)
        if (now !== player) Accounts.save(now)
        listOf(packs, shaders, mods).forEach { it.mkdirs() }
        com.wanderstest3.pojarush.Media.hideWorlds(context, File(folder, "saves"))
        val words = listOf(
            "--assets", File(home(GAME), "assets").path, "--data", home(DATA).path, "--username", now.name, "--uuid", now.uuid.replace("-", ""),
            "--game-dir", folder.path,
        )
        File(root, LAST).writeText(JSONObject().put("arguments", JSONArray(words)).put("token", now.accessToken).toString())
    }

    /** The token stays nowhere once the game has it. */
    fun plan(): Plan? = File(root, LAST).takeIf { it.isFile }?.let { file ->
        val kept = JSONObject(file.readText())
        file.delete()
        val words = kept.getJSONArray("arguments")
        Plan((0 until words.length()).map(words::getString), kept.getString("token"))
    }

    fun start(context: Context) {
        stopRunning(context)
        com.wanderstest3.pojarush.ui.Openings.leave()
        com.wanderstest3.pojarush.music.MusicOnScreen.giveWay(context)
        val fade = android.app.ActivityOptions.makeCustomAnimation(context, android.R.anim.fade_in, android.R.anim.fade_out)
        context.startActivity(Intent(context, FalconActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), fade.toBundle())
    }

    fun stopRunning(context: Context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        am.runningAppProcesses.orEmpty().filter { it.processName == context.packageName + ":falcon" }.forEach { android.os.Process.killProcess(it.pid) }
    }
}
