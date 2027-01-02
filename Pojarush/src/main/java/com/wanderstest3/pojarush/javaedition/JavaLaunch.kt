package com.wanderstest3.pojarush.javaedition

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import com.wanderstest3.pojarush.BuildConfig
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.Profile
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.horizon.ExitWatch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/** How Minecraft Java last ended. */
object JavaExit : ExitWatch(":java", { JavaFiles.home }, { File(Versions.selected?.gameDir ?: JavaFiles.shared, "crash-reports") })

/** Lets Minecraft Java take Ely.by's accounts and skins: authlib-injector, from its own site. */
private object Authlib {
    private const val SITE = "https://authlib-injector.yushi.moe/artifact/latest.json"
    val file: File get() = File(JavaFiles.components, "authlib-injector.jar")

    fun ensure() {
        runCatching {
            val latest = JSONObject(Fetcher.cached(SITE, File(Paths.privateRoot, "java/lists/authlib-injector.json"), 24 * 3600_000L))
            val hash = latest.getJSONObject("checksums").getString("sha256")
            if (!Fetcher.isRight(file, hash, 0)) Fetcher.one(Fetch(latest.getString("download_url"), file, hash))
        }.onFailure { if (!file.isFile) throw it }
    }
}

/** Puts together how a version starts, and starts it in a process of its own. */
object JavaLaunch {
    /** Everything the game's process needs to know, as a file: it is too long for an intent. */
    data class Plan(
        val home: String,
        val folder: String,
        val mainClass: String,
        val options: List<String>,
        val arguments: List<String>,
        val environment: Map<String, String>,
        val open: List<String>,
        val log: String,
    ) {
        fun json(): JSONObject = JSONObject().put("home", home).put("folder", folder).put("mainClass", mainClass)
            .put("options", JSONArray(options)).put("arguments", JSONArray(arguments)).put("environment", JSONObject(environment))
            .put("open", JSONArray(open)).put("log", log)

        companion object {
            private fun JSONArray.strings() = (0 until length()).map(::getString)
            fun of(o: JSONObject): Plan {
                val environment = o.getJSONObject("environment")
                return Plan(
                    o.getString("home"), o.getString("folder"), o.getString("mainClass"), o.getJSONArray("options").strings(), o.getJSONArray("arguments").strings(),
                    environment.keys().asSequence().associateWith { environment.getString(it) }, o.getJSONArray("open").strings(), o.getString("log"),
                )
            }
        }
    }

    /** In a plan's arguments, the size of the game's window. */
    const val WIDTH = "\${resolution_width}"
    const val HEIGHT = "\${resolution_height}"

    /** What the chosen version last wrote. */
    val log: File get() = File(Versions.selected?.gameDir ?: JavaFiles.shared, "logs/pojarush.log")

    private val lastFile: File get() = File(JavaFiles.home, "last-version")

    /** The version that was opened last. */
    fun last(): InstalledVersion? = runCatching { lastFile.readText() }.getOrNull()?.let { id -> runCatching { Versions.read(id) }.getOrNull() } ?: Versions.selected

    private val planFile: File get() = File(JavaFiles.home, "launch.json")
    fun plan(): Plan = Plan.of(JSONObject(planFile.readText()))

    /** The memory the launcher gives Java by itself: what a phone can spare without closing the game. */
    fun automaticHeap(context: Context): Int {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        val total = (info.totalMem / 1_048_576).toInt()
        val wanted = when {
            total < 2500 -> 768
            total < 3500 -> 1024
            total < 4600 -> 1536
            total < 6600 -> 2048
            total < 8600 -> 3072
            total < 12600 -> 4096
            else -> 5120
        }
        return if (android.os.Process.is64Bit()) wanted else wanted.coerceAtMost(1024)
    }

    /** The memory chosen in Graphics, which both games share, or the automatic one. */
    fun heap(context: Context): Int = ControlSettings(context).javaHeapMb.takeIf { it > 0 }
        ?.let { if (android.os.Process.is64Bit()) it else it.coerceAtMost(1200) } ?: automaticHeap(context)

    fun offlineUuid(name: String): String = UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray()).toString().replace("-", "")

    /** Downloads what is missing and writes the plan. Not on the main thread. */
    suspend fun prepare(context: Context, installed: InstalledVersion, profile: Profile): Plan {
        Components.refresh(context)
        if (installed.loader == Loader.NYX) Nyx.fit(installed)
        val version = VersionJson.read(installed.id)
        val major = installed.settings.java.takeIf { it > 0 } ?: Components.javaFor(version.javaMajor)
        val home = JavaProgram.home(major)
        val engine = component("natives")
        val renderer = Renderers.forVersion(context, installed) ?: throw IOException("There is no renderer for this phone")
        renderer.component?.let { if (!it.installed) install(it) }
        Installer.complete(installed.id)
        if (profile.ely) Authlib.ensure()
        val natives = Lwjgl.natives(version)
        if (version.libraries.any { it.group == "org.lwjgl" && it.artifact == "lwjgl-shaderc" }) component("shaders")
        installed.gameDir.mkdirs()
        listOf("mods", "resourcepacks", "saves").forEach { File(installed.gameDir, it).mkdirs() }
        com.wanderstest3.pojarush.Media.hideWorlds(context, File(installed.gameDir, "saves"))
        if (inWindow(version)) {
            val sounds = Installer.legacyAssets(version.assets)
            sounds.walkTopDown().filter { it.isFile }.forEach { from ->
                val to = File(installed.gameDir, "resources/${from.relativeTo(sounds).path}")
                if (to.length() != from.length()) from.copyTo(to, overwrite = true)
            }
        }
        // A game opened for the first time speaks the launcher's language, and with an options file it doesn't ask about the narrator.
        if (!File(installed.gameDir, "options.txt").isFile) language(version.game)?.let { setOption(installed, "lang", it) }
        // Old Forge draws its progress from another thread, which the renderers don't take.
        if (Loader.FORGE in installed.takes && Mojang.compare(version.game, "1.13") < 0) runCatching {
            val file = File(installed.gameDir, "config/splash.properties").apply { parentFile?.mkdirs() }
            val lines = if (file.isFile) file.readLines().filterNot { it.startsWith("enabled=") } else emptyList()
            file.writeText((lines + "enabled=false").joinToString("\n", postfix = "\n"))
        }
        if (GraphicsApi.hasChoice(version.game)) setOption(installed, "preferredGraphicsBackend", "\"${installed.settings.api.replace("auto", "default")}\"")
        val agent = runCatching { com.wanderstest3.pojarush.Players.agent(context, version, profile) }.onFailure { android.util.Log.w("PojarushJava", "The other players", it) }.getOrNull()
        val plan = build(context, installed, version, profile, major, home, engine, natives, renderer, agent)
        JavaFiles.home.mkdirs()
        planFile.writeText(plan.json().toString())
        lastFile.writeText(installed.id)
        android.system.Os.chmod(planFile.absolutePath, "600".toInt(8))
        return plan
    }

    /** The launcher's language as Minecraft names it. */
    private fun language(game: String): String? {
        val locale = java.util.Locale.getDefault()
        val spoken = when (locale.language) {
            "in" -> "id"
            else -> locale.language
        }
        val countries = COUNTRIES[spoken]?.split(' ') ?: return null
        val country = locale.country.lowercase().takeIf { it in countries } ?: countries[0]
        return if (Mojang.compare(game, "1.11") >= 0) "${spoken}_$country" else "${spoken}_${country.uppercase()}"
    }

    /** Minecraft's countries for each of the launcher's languages, the usual one first. */
    private val COUNTRIES = mapOf(
        "en" to "us gb au ca nz", "pt" to "br pt", "es" to "es mx ar cl ec uy ve", "fr" to "fr ca", "de" to "de at ch", "it" to "it", "ru" to "ru",
        "uk" to "ua", "pl" to "pl", "tr" to "tr", "ar" to "sa", "zh" to "cn tw hk", "ja" to "jp", "ko" to "kr", "th" to "th", "vi" to "vn", "id" to "id",
    )

    /** Whether a version is from before 1.6: it draws in a window of Java's, and reads its sounds in its own folder. */
    private fun inWindow(version: VersionJson) = version.assets == "pre-1.6"

    private fun install(component: Components.Component): File = Components.install(component) { done ->
        Work.step("${component.name} (${done / 1_048_576} / ${(component.size + 1_048_575) / 1_048_576} MB)", done.toFloat() / component.size.coerceAtLeast(1))
    }

    private fun component(id: String): File {
        val component = Components.find(id) ?: throw IOException("The launcher's list of parts lacks $id for this phone")
        return if (component.installed) component.folder else install(component)
    }

    private fun build(
        context: Context, installed: InstalledVersion, version: VersionJson, profile: Profile, major: Int, home: File, engine: File, natives: String, renderer: Renderer, agent: String?,
    ): Plan {
        val lwjgl = File(engine, natives)
        val temp = JavaFiles.temp.apply { mkdirs() }
        val logs = File(installed.gameDir, "logs").apply { mkdirs() }
        val classPath = (Lwjgl.jars(version, engine) + Lwjgl.replace(version).map { it.file } + Installer.clientJar(version)).filter { it.isFile }.distinct()
        // Forge and NeoForge read the game out of their own copies of it.
        val modules = version.jvmArguments.any { it == "--module-path" || it == "-p" }
        val path = (if (modules) classPath.filter { it != Installer.clientJar(version) || installed.loader == Loader.OPTIFINE } else classPath)

        val uuid = profile.uuid.replace("-", "").ifEmpty { offlineUuid(profile.name) }
        val online = profile.microsoft || profile.ely
        val token = if (online) profile.accessToken else "0"
        val values = mapOf(
            "auth_player_name" to profile.name, "version_name" to installed.id, "game_directory" to installed.gameDir.absolutePath,
            "assets_root" to JavaFiles.assets.absolutePath, "assets_index_name" to if (agent != null) com.wanderstest3.pojarush.Players.assets(context, version) else version.assets, "auth_uuid" to uuid, "auth_access_token" to token,
            "clientid" to "", "auth_xuid" to profile.xuid, "user_type" to if (profile.microsoft) "msa" else if (profile.ely) "mojang" else "legacy",
            "version_type" to "Pojarush", "user_properties" to "{}", "game_assets" to Installer.legacyAssets(version.assets).absolutePath,
            "auth_session" to if (online) "token:$token:$uuid" else "-", "natives_directory" to lwjgl.absolutePath, "launcher_name" to "Pojarush",
            "launcher_version" to BuildConfig.VERSION_NAME, "classpath" to path.joinToString(":") { it.absolutePath },
            "library_directory" to JavaFiles.libraries.absolutePath, "classpath_separator" to ":", "primary_jar" to Installer.clientJar(version).absolutePath,
        )
        fun fill(text: String) = Regex("\\$\\{([a-z_]+)\\}").replace(text) { m -> values[m.groupValues[1]] ?: m.value }

        // A renderer without an OpenGL library of its own is asked for functions through the bridge.
        val glLibrary = if (renderer.gl.isEmpty()) File(Paths.nativeDir, "libpojarush_java.so").absolutePath else resolve(renderer, renderer.gl)
        val heap = heap(context)
        val options = mutableListOf(
            "-XX:+IgnoreUnrecognizedVMOptions",
            "-Xms${(heap / 4).coerceIn(128, 1024)}M", "-Xmx${heap}M",
            "-XX:+UnlockExperimentalVMOptions", "-XX:+UseG1GC", "-XX:G1NewSizePercent=20", "-XX:G1ReservePercent=20", "-XX:MaxGCPauseMillis=50",
            "-XX:-UseContainerSupport", "-XX:ErrorFile=${File(logs, "hs_err_pid%p.log")}",
            "-Djava.io.tmpdir=$temp", "-Duser.home=${JavaFiles.home}", "-Duser.dir=${installed.gameDir}", "-Duser.language=${java.util.Locale.getDefault().language}",
            "-Duser.timezone=${java.util.TimeZone.getDefault().id}",
            "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8", "-Dsun.stderr.encoding=UTF-8",
            "-Dos.name=Linux", "-Dos.version=Android-${android.os.Build.VERSION.RELEASE}",
            "-Djava.library.path=${lwjgl}:${engine}:${Paths.nativeDir}",
            // LWJGL 2 takes it for one folder.
            "-Dorg.lwjgl.librarypath=$lwjgl" + if (natives == "lwjgl-2") "" else ":$engine",
            "-Dorg.lwjgl.glfw.libname=${File(engine, "libglfw.so")}", "-Dorg.lwjgl.sdl.libname=${File(engine, "libSDL3.so")}",
            "-Dorg.lwjgl.openal.libname=${File(engine, "libopenal.so")}", "-Dorg.lwjgl.opengl.libname=$glLibrary",
            // By way of the bridge, which keeps the picture the right way up (java-engine/bridge/swapchain.c).
            "-Dorg.lwjgl.vulkan.libname=${File(Paths.nativeDir, "libpojarush_java.so")}",
            "-Dorg.lwjgl.system.allocator=system", "-Dorg.lwjgl.util.NoHashChecks=true",
            "-Dminecraft.launcher.brand=Pojarush", "-Dminecraft.launcher.version=${BuildConfig.VERSION_NAME}",
            "-Dlog4j2.formatMsgNoLookups=true", "-Dfml.ignoreInvalidMinecraftCertificates=true", "-Dfml.ignorePatchDiscrepancies=true",
            // Windows of their own that a phone has no room for.
            "-Dfml.earlyprogresswindow=false", "-Dloader.disable_forked_guis=true",
            // Sodium only knows the LWJGL each version came with.
            "-Dsodium.checks.issue2561=false",
            "-Djdk.lang.Process.launchMechanism=FORK",
        )
        val canvas = File(engine, "cacio.jar")
        if (inWindow(version) && major == 8 && canvas.isFile) {
            // These draw in a window of Java's own: it gets a screen that nobody sees, with room for the phone's and a border.
            val screen = context.resources.displayMetrics.let { maxOf(it.widthPixels, it.heightPixels) } + 400
            options += listOf(
                "-Djava.awt.headless=false", "-Dcacio.managed.screensize=${screen}x$screen",
                "-Dawt.toolkit=com.github.caciocavallosilano.cacio.ctc.CTCToolkit",
                "-Djava.awt.graphicsenv=com.github.caciocavallosilano.cacio.ctc.CTCGraphicsEnvironment", "-Xbootclasspath/a:$canvas",
            )
        } else options += "-Djava.awt.headless=true"
        Components.find("shaders")?.takeIf { it.present }?.folder?.let {
            options += "-Dorg.lwjgl.shaderc.libname=${File(it, "libshaderc.so")}"
            options += "-Dorg.lwjgl.spvc.libname=${File(it, "libspirv-cross.so")}"
        }
        version.libraries.firstOrNull { it.group == "net.java.dev.jna" && it.artifact == "jna" }?.let { jna ->
            val (first, second) = Regex("\\d+").findAll(jna.version).map { it.value.toInt() }.toList() + listOf(0, 0)
            val native = if (first == 5) (if (second >= 14) 7 else 6) else first + 1
            File(engine, "jna/$native").takeIf { it.isDirectory }?.let { options += "-Djna.boot.library.path=$it" }
            options += "-Djna.tmpdir=$temp"
        }
        // Java looks for the DNS servers in a file Android doesn't have.
        val dns = File(JavaFiles.home, "resolv.conf").apply {
            parentFile?.mkdirs()
            writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        }
        options += "-Dext.net.resolvPath=$dns"
        if (major == 8) options += "-Dsun.awt.fontconfig=${fonts()}"
        if (major == 8) File(engine, "java8.jar").takeIf { it.isFile }?.let { options += "-Xbootclasspath/p:$it" }
        if (Mojang.compare(version.game, "1.12") < 0) {
            val config = File(JavaFiles.home, "log4j2.xml").apply { writeText(LOG4J) }
            options += "-Dlog4j.configurationFile=$config"
        }
        if (profile.ely) Authlib.file.takeIf { it.isFile }?.let {
            options += "-javaagent:$it=ely.by"
            options += "-Dauthlibinjector.side=client"
        }
        agent?.let { options += it }
        // These two turn multiplayer off when Mojang refuses an account without a session, but not when it can't be asked.
        if (!online && version.game in setOf("1.16.4", "1.16.5"))
            options += listOf("auth", "account", "session", "services").map { "-Dminecraft.api.$it.host=https://invalid.invalid" }
        options += joined(version.jvmArguments.map(::fill))
        options += installed.settings.jvm.split(Regex("\\s+")).filter { it.startsWith("-") }
        options += "-Djava.class.path=${path.joinToString(":") { it.absolutePath }}"

        val arguments = version.gameArguments.map(::fill).toMutableList()
        // Minecraft Java lets a player without a session into a friend's world only from its list of worlds.
        val friend = com.wanderstest3.pojarush.multiplayer.Friends.destination(version.game)?.takeIf { profile.microsoft }
        (friend ?: installed.settings.server.trim()).takeIf { it.isNotEmpty() }?.let { server ->
            if (Mojang.compare(version.game, "1.20") >= 0) arguments += listOf("--quickPlayMultiplayer", server)
            else {
                arguments += listOf("--server", server.substringBeforeLast(':', server))
                server.substringAfterLast(':', "").toIntOrNull()?.let { arguments += listOf("--port", it.toString()) }
            }
        }

        // The window's size, which JavaGameActivity knows: some versions never look at it again.
        if (!inWindow(version)) arguments += listOf("--width", WIDTH, "--height", HEIGHT)

        val environment = LinkedHashMap<String, String>()
        environment["HOME"] = JavaFiles.home.absolutePath
        environment["TMPDIR"] = temp.absolutePath
        environment["JAVA_HOME"] = home.absolutePath
        environment["POJARUSH_GL"] = if (renderer.gl.isEmpty()) "" else glLibrary
        environment["POJARUSH_EGL"] = resolve(renderer, renderer.egl)
        environment["POJARUSH_GLES"] = renderer.gles
        environment["MESA_SHADER_CACHE_DIR"] = Paths.cache.absolutePath
        environment["MESA_GLSL_CACHE_DIR"] = Paths.cache.absolutePath
        environment["ALSOFT_DRIVERS"] = "opensl"
        renderer.environment.forEach { (key, value) ->
            environment[key] = value.replace("\${folder}", renderer.folder.absolutePath).replace("\${data}", File(JavaFiles.root, renderer.id.substringAfter(':')).absolutePath)
                .replace("\${cache}", Paths.cache.absolutePath)
        }
        environment["MG_DIR_PATH"]?.let { MobileGlues.prepare(File(it), renderer) }
        val settings = ControlSettings(context)
        if (settings.javaVsync != "auto") environment["POJARUSH_VSYNC"] = if (settings.javaVsync == "on") "1" else "0"
        if (settings.fastCores) environment["POJARUSH_FAST_CORES"] = "1"
        return Plan(
            home.absolutePath, installed.gameDir.absolutePath, version.mainClass, options, arguments, environment,
            renderer.preload.map { resolve(renderer, it) }, File(logs, "pojarush.log").absolutePath,
        )
    }

    /** Java 8 asks the system which fonts there are, and Android has nothing to answer it: these are the ones that come with it. */
    private fun fonts(): File {
        val lines = mutableListOf("version=1")
        val styles = listOf("plain" to "Plain", "bold" to "Bold", "italic" to "Plain", "bolditalic" to "Bold")
        listOf("serif" to "Sans", "sansserif" to "Sans", "monospaced" to "Mono", "dialog" to "Sans", "dialoginput" to "Mono").forEach { (family, font) ->
            styles.forEach { (style, weight) -> lines += "$family.$style.latin-1=$font $weight" }
        }
        lines += "sequence.allfonts=latin-1"
        listOf("Sans_Plain" to "LucidaSansRegular", "Sans_Bold" to "LucidaSansDemiBold", "Mono_Plain" to "LucidaTypewriterRegular", "Mono_Bold" to "LucidaTypewriterBold")
            .forEach { (font, file) -> lines += "filename.$font=\$JRE_LIB_FONTS/$file.ttf" }
        return File(JavaFiles.home, "fontconfig.properties").apply {
            parentFile?.mkdirs()
            writeText(lines.joinToString("\n", postfix = "\n"))
        }
    }

    /** A library of the renderer's own folder, or one of Android's. */
    private fun resolve(renderer: Renderer, name: String): String {
        if (name.startsWith("/system/") || name.startsWith("/vendor/")) return name
        return File(renderer.folder, name.removePrefix("/")).takeIf { it.isFile }?.absolutePath ?: name.removePrefix("/")
    }

    /** Java is started from C here, where an option and its value are one text, and the class path
     * is set by the launcher. */
    internal fun joined(arguments: List<String>): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < arguments.size) {
            val argument = arguments[i]
            val next = arguments.getOrNull(i + 1)
            when {
                argument == "-cp" || argument == "-classpath" || argument == "--class-path" -> i++
                argument == "-p" && next != null -> {
                    out += "--module-path=$next"
                    i++
                }
                argument in setOf("--module-path", "--add-modules", "--add-opens", "--add-exports", "--add-reads", "--enable-native-access") && next != null -> {
                    out += "$argument=$next"
                    i++
                }
                argument.startsWith("-Djava.library.path=") || argument.startsWith("-Dorg.lwjgl.") || argument.startsWith("-Djna.tmpdir") || argument.startsWith("-Dio.netty.native") -> {}
                argument.startsWith("-Xmx") || argument.startsWith("-Xms") || argument.startsWith("-XX:") || argument.startsWith("-Xss") -> {}
                argument.startsWith("-") -> out += argument
            }
            i++
        }
        return out
    }

    /** Changes one line of the game's `options.txt`. */
    fun setOption(installed: InstalledVersion, key: String, value: String) {
        val file = File(installed.gameDir, "options.txt")
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
        val at = lines.indexOfFirst { it.startsWith("$key:") }
        if (at >= 0 && lines[at] == "$key:$value") return
        val next = if (at >= 0) lines.toMutableList().also { it[at] = "$key:$value" } else lines + "$key:$value"
        file.parentFile?.mkdirs()
        file.writeText(next.joinToString("\n", postfix = "\n"))
    }

    fun isRunning(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.runningAppProcesses.orEmpty().any { it.processName == context.packageName + ":java" }
    }

    fun stopRunning(context: Context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        am.runningAppProcesses.orEmpty().filter { it.processName == context.packageName + ":java" }.forEach { android.os.Process.killProcess(it.pid) }
        val until = android.os.SystemClock.uptimeMillis() + 3000
        while (isRunning(context) && android.os.SystemClock.uptimeMillis() < until) Thread.sleep(60)
    }

    fun start(context: Context) {
        stopRunning(context)
        JavaExit.started()
        com.wanderstest3.pojarush.ui.Openings.leave()
        com.wanderstest3.pojarush.music.MusicOnScreen.giveWay(context)
        val fade = android.app.ActivityOptions.makeCustomAnimation(context, android.R.anim.fade_in, android.R.anim.fade_out)
        context.startActivity(Intent(context, JavaGameActivity::class.java), fade.toBundle())
    }

    /** Old versions log what players write without Mojang's fix for it (CVE-2021-44228). */
    private const val LOG4J = """<?xml version="1.0" encoding="UTF-8"?>
<Configuration status="WARN">
  <Appenders>
    <Console name="SysOut" target="SYSTEM_OUT"><PatternLayout pattern="[%d{HH:mm:ss}] [%t/%level]: %msg{nolookups}%n"/></Console>
  </Appenders>
  <Loggers><Root level="info"><AppenderRef ref="SysOut"/></Root></Loggers>
</Configuration>
"""
}
