package com.wanderstest3.pojarush.javaedition

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wanderstest3.pojarush.BuildConfig
import com.wanderstest3.pojarush.JavaRuntime
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.Players
import com.wanderstest3.pojarush.Profile
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.desktop.Games
import com.wanderstest3.pojarush.desktop.Texts
import com.wanderstest3.pojarush.desktop.windows
import com.wanderstest3.pojarush.horizon.ExitWatch
import com.wanderstest3.pojarush.multiplayer.Friends
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipFile

/** A PC runs the game with Mojang's own natives for it. */
internal object JavaPlatform {
    val OS = if (windows) "windows" else "linux"
    const val OWN_NATIVES = false

    fun isVersion(expression: String) = runCatching { Regex(expression).containsMatchIn(System.getProperty("os.version")) }.getOrDefault(false)
}

/** The Javas of Mojang's own launcher, which is all that Minecraft needs here besides itself. */
object Components {
    private const val SOURCE = "https://launchermeta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json"
    /** Mojang's names for the newest of each Java. */
    private val NAMES = listOf("jre-legacy" to 8, "java-runtime-alpha" to 16, "java-runtime-gamma" to 17, "java-runtime-delta" to 21, "java-runtime-epsilon" to 25)

    class Component(val id: String, val kind: String, val name: String, val version: String, val manifest: Fetch, val size: Long) {
        val folder: File get() = File(JavaFiles.components, id)
        private val marker: File get() = File(folder, ".version")
        val installed: Boolean get() = marker.isFile && marker.readText() == version
        val present: Boolean get() = marker.isFile
        fun done() = marker.writeText(version)
    }

    var all by mutableStateOf<List<Component>>(emptyList())
        private set
    var changes by mutableIntStateOf(0)
        private set
    private val cache: File get() = File(Paths.privateRoot, "java/runtimes.json")

    fun load(context: Context) {
        if (all.isEmpty()) runCatching { all = parse(cache.readText()) }
    }

    fun refresh(context: Context) {
        load(context)
        val text = runCatching { Fetcher.cached(SOURCE, cache) }.getOrNull() ?: return
        runCatching { parse(text) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { all = it }
    }

    private fun parse(text: String): List<Component> {
        val here = JSONObject(text).getJSONObject(if (windows) "windows-x64" else "linux")
        return NAMES.mapNotNull { (name, major) ->
            val one = here.optJSONArray(name)?.optJSONObject(0) ?: return@mapNotNull null
            val manifest = one.getJSONObject("manifest")
            val version = one.getJSONObject("version").getString("name")
            val fetch = Fetch(manifest.getString("url"), File(JavaFiles.components, ".$name-${manifest.getString("sha1").take(8)}.json"), manifest.getString("sha1"), manifest.getLong("size"))
            // What they take is only told by the list of their files; this is close to it.
            Component("jre-$major", "java", "Java $major", version, fetch, if (major == 8) 80L shl 20 else 110L shl 20)
        }
    }

    fun find(id: String): Component? = all.firstOrNull { it.id == id }
    fun java(major: Int): Component? = find("jre-$major")
    val javas: List<Int> get() = all.map { it.id.removePrefix("jre-").toInt() }.sorted()

    fun javaFor(wanted: Int): Int {
        val there = javas.ifEmpty { listOf(8, 16, 17, 21, 25) }
        if (wanted <= 8) return there.first()
        return there.firstOrNull { it >= wanted } ?: there.last()
    }

    /** Each Java comes with the first version that runs on it. */
    val needed: List<Component> get() = emptyList()
    val ready: Boolean get() = true
    val missing: List<Component> get() = emptyList()
    fun fetchAll(context: Context, title: String) {}

    @Synchronized
    fun install(component: Component, progress: (Long) -> Unit = {}): File {
        if (component.installed) return component.folder
        Fetcher.one(component.manifest)
        val files = JSONObject(component.manifest.file.readText()).getJSONObject("files")
        val fresh = File(JavaFiles.components, ".${component.id}.new").apply { mkdirs() }
        val root = fresh.canonicalPath + File.separator
        val programs = ArrayList<File>()
        val wanted = files.keys().asSequence().mapNotNull { path ->
            val entry = files.getJSONObject(path)
            val target = File(fresh, path)
            if (!target.canonicalPath.startsWith(root)) throw IOException(path)
            if (entry.getString("type") != "file") return@mapNotNull null.also { if (entry.getString("type") == "directory") target.mkdirs() }
            if (entry.optBoolean("executable")) programs += target
            val raw = entry.getJSONObject("downloads").getJSONObject("raw")
            Fetch(raw.getString("url"), target, raw.getString("sha1"), raw.getLong("size"))
        }.toList()
        runBlocking { Fetcher.all(wanted, true) { done, _ -> progress(done) } }
        programs.forEach { it.setExecutable(true) }
        component.folder.deleteRecursively()
        if (!fresh.renameTo(component.folder)) throw IOException("${component.name} could not be put in place")
        component.done()
        component.manifest.file.delete()
        changes++
        return component.folder
    }

    fun remove(component: Component) {
        component.folder.deleteRecursively()
        changes++
    }
}

/** Java programs without a window: the mod loaders' installers. */
object JavaProgram {
    private val running = CopyOnWriteArrayList<Process>()

    fun home(major: Int): File {
        val component = Components.java(major) ?: throw IOException("There is no Java $major for this computer")
        if (!component.installed) Components.install(component) { done -> Work.step("Java $major (${done / 1_048_576} / ${component.size / 1_048_576} MB)", (done.toFloat() / component.size).coerceAtMost(1f)) }
        return component.folder
    }

    fun run(major: Int, arguments: List<String>, folder: File, heapMb: Int = 1024, line: (String) -> Unit = {}): List<String> {
        val temp = JavaFiles.temp.apply { mkdirs() }
        // The class path is as a phone's: Windows has another mark between its parts.
        val words = arguments.map { if (it.startsWith("-Djava.class.path=") && windows) it.replace(Regex(":(?![\\\\/])"), ";") else it }
        val process = ProcessBuilder(listOf(JavaRuntime.program(home(major)).path, "-Xmx${heapMb}M", "-Djava.awt.headless=true", "-Djava.io.tmpdir=$temp") + words)
            .directory(folder.apply { mkdirs() }).redirectErrorStream(true).apply { environment().remove("_JAVA_OPTIONS") }.start()
        running += process
        val last = ArrayDeque<String>()
        try {
            process.inputStream.bufferedReader().forEachLine { text ->
                last.addLast(text)
                while (last.size > 60) last.removeFirst()
                line(text)
            }
            val code = process.waitFor()
            if (code != 0) {
                android.util.Log.e("PojarushJava", last.joinToString("\n"))
                throw IOException("Java ended with code $code: ${last.lastOrNull { "Exception" in it || "Error" in it } ?: last.lastOrNull().orEmpty()}")
            }
        } finally {
            running -= process
        }
        return last.toList()
    }

    fun stopAll() = running.forEach { runCatching { it.destroyForcibly() } }
}

/** A PC's own driver draws the game. */
class Renderer(val id: String, val name: String) {
    val min = ""
    val max = ""
    fun fits(game: String) = true
}

object Renderers {
    const val AUTOMATIC = "auto"
    fun all(context: Context): List<Renderer> = emptyList()
    fun forVersion(context: Context, version: InstalledVersion): Renderer? = null
}

object GraphicsApi {
    const val TELLS = false

    fun hasChoice(game: String): Boolean = Mojang.compare(game, "26.2") >= 0

    class Vulkan(val version: String, val enough: Boolean)

    fun vulkan(context: Context): Vulkan? = null
}

/** The phone's library between Java and Android. */
object JavaBridge {
    const val loaded = false
    fun nativeVulkan(library: String?): String = ""
}

object JavaExit : ExitWatch({ JavaFiles.home }, { File(Versions.selected?.gameDir ?: JavaFiles.shared, "crash-reports") })

/** Puts together how a version starts, and starts it. */
object JavaLaunch {
    val log: File get() = File(Versions.selected?.gameDir ?: JavaFiles.shared, "logs/pojarush.log")
    private val lastFile: File get() = File(JavaFiles.home, "last-version")
    private var plan: Plan? = null

    private class Plan(val installed: InstalledVersion, val command: List<String>)

    fun last(): InstalledVersion? = runCatching { lastFile.readText() }.getOrNull()?.let { id -> runCatching { Versions.read(id) }.getOrNull() } ?: Versions.selected

    fun offlineUuid(name: String): String = java.util.UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray()).toString().replace("-", "")

    fun automaticHeap(context: Context): Int {
        val info = android.app.ActivityManager.MemoryInfo().also(android.app.ActivityManager::getMemoryInfo)
        return (info.totalMem / 1_048_576 / 3).toInt().coerceIn(1024, 8192)
    }

    fun heap(context: Context): Int = ControlSettings(context).javaHeapMb.takeIf { it > 0 } ?: automaticHeap(context)

    suspend fun prepare(context: Context, installed: InstalledVersion, profile: Profile) {
        Components.refresh(context)
        if (installed.loader == Loader.NYX) Nyx.fit(installed)
        val version = VersionJson.read(installed.id)
        val major = installed.settings.java.takeIf { it > 0 } ?: Components.javaFor(version.javaMajor)
        val home = JavaProgram.home(major)
        Installer.complete(installed.id)
        val natives = natives(version)
        installed.gameDir.mkdirs()
        listOf("mods", "resourcepacks", "saves").forEach { File(installed.gameDir, it).mkdirs() }
        if (!File(installed.gameDir, "options.txt").isFile) language(version.game)?.let { setOption(installed, "lang", it) }
        if (GraphicsApi.hasChoice(version.game)) setOption(installed, "preferredGraphicsBackend", "\"${installed.settings.api.replace("auto", "default")}\"")
        val agent = runCatching { Players.agent(context, version, profile) }.onFailure { android.util.Log.w("PojarushJava", "The other players", it) }.getOrNull()
        plan = Plan(installed, listOf(JavaRuntime.program(home).path) + arguments(context, installed, version, profile, major, natives, agent))
        JavaFiles.home.mkdirs()
        lastFile.writeText(installed.id)
    }

    /** The libraries that aren't Java's, out of the jars they come in. */
    private suspend fun natives(version: VersionJson): File {
        val folder = File(JavaFiles.components, "natives/${JavaFiles.safeName(version.id)}").apply { mkdirs() }
        val jars = ArrayList<Fetch>()
        val list = version.json.optJSONArray("libraries")
        for (i in 0 until (list?.length() ?: 0)) {
            val library = list!!.getJSONObject(i)
            if (!VersionJson.allowed(library.optJSONArray("rules"))) continue
            val classifier = library.optJSONObject("natives")?.optString(JavaPlatform.OS)?.replace("\${arch}", "64")?.ifEmpty { null } ?: continue
            val artifact = library.optJSONObject("downloads")?.optJSONObject("classifiers")?.optJSONObject(classifier) ?: continue
            jars += Fetch(artifact.getString("url"), File(JavaFiles.libraries, artifact.getString("path")), artifact.getString("sha1"), artifact.getLong("size"))
        }
        Fetcher.all(jars)
        for (jar in jars) ZipFile(jar.file).use { zip ->
            for (entry in zip.entries()) {
                val name = entry.name.substringAfterLast('/')
                if (entry.isDirectory || name.substringAfterLast('.') !in setOf("dll", "so")) continue
                val target = File(folder, name)
                if (target.length() != entry.size) zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
            }
        }
        return folder
    }

    private fun arguments(context: Context, installed: InstalledVersion, version: VersionJson, profile: Profile, major: Int, natives: File, agent: String?): List<String> {
        val classPath = (version.libraries.map { it.file } + Installer.clientJar(version)).filter { it.isFile }.distinct()
        // Forge and NeoForge read the game out of their own copies of it.
        val modules = version.jvmArguments.any { it == "--module-path" || it == "-p" }
        val path = if (modules) classPath.filter { it != Installer.clientJar(version) || installed.loader == Loader.OPTIFINE } else classPath
        val uuid = profile.uuid.replace("-", "").ifEmpty { offlineUuid(profile.name) }
        val online = profile.microsoft || profile.ely
        val token = if (online) profile.accessToken else "0"
        val values = mapOf(
            "auth_player_name" to profile.name, "version_name" to installed.id, "game_directory" to installed.gameDir.path, "assets_root" to JavaFiles.assets.path,
            "assets_index_name" to if (agent != null) Players.assets(context, version) else version.assets, "auth_uuid" to uuid, "auth_access_token" to token, "clientid" to "", "auth_xuid" to profile.xuid,
            "user_type" to if (profile.microsoft) "msa" else if (profile.ely) "mojang" else "legacy", "version_type" to "Pojarush", "user_properties" to "{}",
            "game_assets" to Installer.legacyAssets(version.assets).path, "auth_session" to if (online) "token:$token:$uuid" else "-", "natives_directory" to natives.path,
            "launcher_name" to "Pojarush", "launcher_version" to BuildConfig.VERSION_NAME, "classpath" to path.joinToString(File.pathSeparator) { it.path },
            "library_directory" to JavaFiles.libraries.path, "classpath_separator" to File.pathSeparator, "primary_jar" to Installer.clientJar(version).path,
        )
        fun fill(text: String) = Regex("\\$\\{([a-z_]+)\\}").replace(text) { m -> values[m.groupValues[1]] ?: m.value }
        val out = ArrayList<String>()
        val heap = heap(context)
        out += listOf("-Xms${minOf(heap, 1024)}M", "-Xmx${heap}M", "-XX:+UnlockExperimentalVMOptions", "-XX:+UseG1GC", "-XX:G1NewSizePercent=20", "-XX:G1ReservePercent=20", "-XX:MaxGCPauseMillis=50")
        if (profile.ely) authlib()?.let { out += "-javaagent:$it=ely.by" }
        agent?.let { out += it }
        if (!online && version.game in setOf("1.16.4", "1.16.5")) out += listOf("auth", "account", "session", "services").map { "-Dminecraft.api.$it.host=https://invalid.invalid" }
        if (Mojang.compare(version.game, "1.17") < 0 && Mojang.compare(version.game, "1.7") >= 0) {
            // These log what players write without Mojang's fix for it (CVE-2021-44228).
            val config = File(JavaFiles.home, "log4j2.xml").apply {
                parentFile.mkdirs()
                writeText(LOG4J)
            }
            out += "-Dlog4j.configurationFile=$config"
        }
        out += version.jvmArguments.map(::fill).ifEmpty { listOf("-Djava.library.path=$natives", "-cp", values.getValue("classpath")) }
        out += installed.settings.jvm.split(Regex("\\s+")).filter { it.startsWith("-") }
        out += version.mainClass
        out += version.gameArguments.map(::fill)
        val friend = Friends.destination(version.game)?.takeIf { profile.microsoft }
        (friend ?: installed.settings.server.trim()).takeIf { it.isNotEmpty() }?.let { server ->
            if (Mojang.compare(version.game, "1.20") >= 0) out += listOf("--quickPlayMultiplayer", server)
            else {
                out += listOf("--server", server.substringBeforeLast(':', server))
                server.substringAfterLast(':', "").toIntOrNull()?.let { out += listOf("--port", it.toString()) }
            }
        }
        return out
    }

    /** Lets Minecraft Java take Ely.by's accounts and skins: authlib-injector, from its own site. */
    private fun authlib(): File? = runCatching {
        val file = File(JavaFiles.components, "authlib-injector.jar")
        val latest = JSONObject(Fetcher.cached("https://authlib-injector.yushi.moe/artifact/latest.json", File(Paths.privateRoot, "java/lists/authlib-injector.json"), 24 * 3600_000L))
        val hash = latest.getJSONObject("checksums").getString("sha256")
        if (!Fetcher.isRight(file, hash, 0)) Fetcher.one(Fetch(latest.getString("download_url"), file, hash))
        file
    }.getOrNull()

    private fun language(game: String): String? {
        val locale = Texts.locale
        val language = if (locale.language == "in") "id" else locale.language
        val country = locale.country.lowercase().ifEmpty { return null }
        return if (Mojang.compare(game, "1.11") >= 0) "${language}_$country" else "${language}_${country.uppercase()}"
    }

    fun setOption(installed: InstalledVersion, key: String, value: String) {
        val file = File(installed.gameDir, "options.txt")
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
        val at = lines.indexOfFirst { it.startsWith("$key:") }
        if (at >= 0 && lines[at] == "$key:$value") return
        file.parentFile.mkdirs()
        file.writeText((if (at >= 0) lines.toMutableList().also { it[at] = "$key:$value" } else lines + "$key:$value").joinToString("\n", postfix = "\n"))
    }

    fun isRunning(context: Context): Boolean = Games.isRunning(Games.Kind.JAVA)
    fun stopRunning(context: Context) = Games.stop(Games.Kind.JAVA)

    fun start(context: Context) {
        val now = plan ?: return
        JavaExit.started()
        com.wanderstest3.pojarush.ui.Openings.leave()
        val log = File(now.installed.gameDir, "logs/pojarush.log")
        Games.start(Games.Kind.JAVA, now.command, now.installed.gameDir, mapOf("_JAVA_OPTIONS" to null, "JAVA_TOOL_OPTIONS" to null), log, log, "Java ${now.installed.game}")
    }

    private const val LOG4J = """<?xml version="1.0" encoding="UTF-8"?>
<Configuration status="WARN">
  <Appenders>
    <Console name="SysOut" target="SYSTEM_OUT"><PatternLayout pattern="[%d{HH:mm:ss}] [%t/%level]: %msg{nolookups}%n"/></Console>
  </Appenders>
  <Loggers><Root level="info"><AppenderRef ref="SysOut"/></Root></Loggers>
</Configuration>
"""
}
