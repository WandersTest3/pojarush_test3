package com.wanderstest3.pojarush.javaedition

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wanderstest3.pojarush.KeepAliveService
import com.wanderstest3.pojarush.PrepareKeepAliveService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** One download or installation at a time, seen by every page of the launcher. */
object Work {
    sealed interface State {
        data object Idle : State
        data class Running(val title: String, val step: String, val progress: Float? = null) : State
        data class Failed(val title: String, val message: String) : State
        data class Done(val title: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state = _state.asStateFlow()
    private var job: Job? = null
    @Volatile private var title = ""

    val busy: Boolean get() = _state.value is State.Running

    /** A version that was just downloaded, until the player is asked whether to open it. */
    var ready by mutableStateOf<String?>(null)

    fun step(text: String, progress: Float? = null) {
        if (busy) _state.value = State.Running(title, text, progress)
    }

    /** The step, with how many MB of them all are here. */
    fun bytes(text: String): (Long, Long) -> Unit = { done, total ->
        step("$text (${done / 1_048_576} / ${(total + 1_048_575) / 1_048_576} MB)", done.toFloat() / total.coerceAtLeast(1))
    }

    fun start(context: Context, name: String, then: () -> Unit = {}, work: suspend () -> Unit) {
        synchronized(this) {
            if (busy) return
            title = name
            _state.value = State.Running(name, "")
        }
        val app = context.applicationContext
        KeepAliveService.start(app, PrepareKeepAliveService::class.java)
        job = scope.launch {
            try {
                work()
                _state.value = State.Done(name)
                launch(Dispatchers.Main) { then() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                _state.value = State.Idle
            } catch (e: Throwable) {
                android.util.Log.e("PojarushJava", "$name failed", e)
                _state.value = State.Failed(name, e.message ?: e.javaClass.simpleName)
            } finally {
                KeepAliveService.stop(app, PrepareKeepAliveService::class.java)
            }
        }
    }

    fun cancel() {
        JavaProgram.stopAll()
        job?.cancel()
        _state.value = State.Idle
    }

    fun seen() {
        if (!busy) _state.value = State.Idle
    }
}

object Installer {
    /** Downloads what a version needs to run: its jar, libraries, sounds and textures. */
    suspend fun complete(id: String, thorough: Boolean = false) {
        val version = VersionJson.read(id)
        val wanted = mutableListOf<Fetch>()
        version.clientJar?.let { wanted += Fetch(it.getString("url"), clientJar(version), it.getString("sha1"), it.getLong("size")) }
        (Lwjgl.replace(version)).forEach { library ->
            // Built on the phone by its loader's installer.
            if (library.url.isEmpty()) return@forEach
            wanted += Fetch(library.url, library.file, library.sha1, library.size)
        }
        Fetcher.all(wanted, thorough, Work.bytes("Minecraft ${version.game}"))
        assets(version, thorough, Versions.settingsOf(id).music)
    }

    /** The game's own jar, the one of the version all the others inherit from. */
    fun clientJar(version: VersionJson): File {
        val own = File(JavaFiles.versions, "${version.id}/${version.id}.jar")
        if (own.isFile && version.chain.size > 1) return own
        return File(JavaFiles.versions, "${version.game}/${version.game}.jar")
    }

    /** The game's music and its records, by their names in any version's list. */
    private val MUSIC = Regex("^(minecraft/sounds/(music|records)/|(new)?music/|records/).*")

    internal fun isMusic(asset: String) = MUSIC.matches(asset)

    private suspend fun assets(version: VersionJson, thorough: Boolean, music: Boolean) {
        val index = version.assetIndex ?: return
        val id = index.getString("id")
        val file = File(JavaFiles.assets, "indexes/$id.json")
        if (!Fetcher.isRight(file, index.getString("sha1"), index.optLong("size"))) {
            Fetcher.one(Fetch(index.getString("url"), file, index.getString("sha1"), index.optLong("size")))
        }
        val json = JSONObject(file.readText())
        val objects = json.getJSONObject("objects")
        val keys = objects.keys().asSequence().filter { music || !isMusic(it) }.toList()
        val wanted = keys.map { key ->
            val o = objects.getJSONObject(key)
            val hash = o.getString("hash")
            Fetch("${Mojang.RESOURCES}${hash.take(2)}/$hash", File(JavaFiles.assets, "objects/${hash.take(2)}/$hash"), hash, o.getLong("size"))
        }
        Fetcher.all(wanted, thorough, Work.bytes("Minecraft ${version.game}: sounds and languages"))
        // Old versions read them by their names.
        if (json.optBoolean("virtual") || json.optBoolean("map_to_resources")) {
            val named = legacyAssets(id)
            for (key in keys) {
                val o = objects.getJSONObject(key)
                val target = File(named, key)
                if (target.isFile && target.length() == o.getLong("size")) continue
                target.parentFile?.mkdirs()
                File(JavaFiles.assets, "objects/${o.getString("hash").take(2)}/${o.getString("hash")}").copyTo(target, overwrite = true)
            }
        }
    }

    fun legacyAssets(index: String) = File(JavaFiles.assets, "virtual/$index")

    /** Puts [game] in the list by itself. */
    suspend fun vanilla(game: String, music: Boolean = true) {
        Work.step("Minecraft $game")
        Mojang.versionFile(game)
        Versions.markBase(game, false)
        Versions.keepMusic(game, music)
        complete(game)
    }

    /** The version [loader] inherits from, downloaded without asking to be in the list. */
    suspend fun base(game: String) {
        val there = Versions.exists(game)
        Work.step("Minecraft $game")
        Mojang.versionFile(game)
        if (!there) Versions.markBase(game, true)
        val version = VersionJson.read(game)
        version.clientJar?.let {
            Fetcher.all(listOf(Fetch(it.getString("url"), clientJar(version), it.getString("sha1"), it.getLong("size"))), progress = Work.bytes("Minecraft $game"))
        }
    }

    /** A name nothing has yet: `1.21.1 Fabric`, `1.21.1 Fabric (2)`. */
    fun freeName(wanted: String): String {
        val base = JavaFiles.safeName(wanted)
        var name = base
        var n = 2
        while (Versions.taken(name)) name = "$base (${n++})"
        return name
    }

    fun write(id: String, json: JSONObject) {
        val file = VersionJson.file(id)
        file.parentFile?.mkdirs()
        file.writeText(json.put("id", id).toString(2))
    }

    /** Installs [loader] and gives the new version's name. */
    suspend fun install(context: Context, game: String, loader: Loader, number: String, name: String, music: Boolean = true): String {
        if (loader == Loader.VANILLA) {
            vanilla(game, music)
            return game
        }
        val id = freeName(name)
        try {
            when (loader) {
                Loader.FABRIC, Loader.QUILT -> Loaders.fabricLike(loader, game, number, id)
                Loader.FORGE, Loader.NEOFORGE -> ForgeInstaller.install(context, loader, game, number, id)
                Loader.OPTIFINE -> OptiFine.install(context, game, number, id)
                Loader.NYX -> Nyx.install(game, number, id)
                Loader.VANILLA -> {}
            }
            Versions.keepMusic(id, music)
            complete(id)
        } catch (e: Throwable) {
            if (!Versions.exists(id)) File(JavaFiles.versions, id).deleteRecursively()
            throw if (e is IOException || e is kotlinx.coroutines.CancellationException) e else IOException("${loader.title} $number: ${e.message}", e)
        }
        return id
    }
}
