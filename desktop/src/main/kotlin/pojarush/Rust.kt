package com.wanderstest3.pojarush.horizon

import android.content.Context
import com.wanderstest3.pojarush.Players
import com.wanderstest3.pojarush.Profile
import com.wanderstest3.pojarush.Skins
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.desktop.Games
import com.wanderstest3.pojarush.desktop.Places
import com.wanderstest3.pojarush.desktop.Texts
import com.wanderstest3.pojarush.desktop.windows
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The engine's own programs, which come with the launcher. */
internal object HorizonPlatform {
    private fun program(name: String) = File(Places.games, if (windows) "$name.exe" else name)
    private val newest: File get() = program("horizon-client")

    fun supported(): Boolean = newest.isFile
    fun engine(version: RustVersion): File = program("${version.game}/horizon-client")
    fun prepare(version: RustVersion): File = program(if (version == RustVersion.newest) "horizon-prepare" else "${version.game}/horizon-prepare")
    fun java(home: File, shim: File): File = home
    fun end(process: Process) = Games.end(process)
    fun running(context: Context): Boolean = Games.isRunning(Games.Kind.RUST)
    fun stop(context: Context) = Games.stop(Games.Kind.RUST)

    fun play(context: Context, profile: Profile?) {
        val game = HorizonManager.version
        val settings = ControlSettings(context)
        val offline = profile?.takeIf { !it.microsoft }
        val cape = offline?.let { Skins.gameCape(it) }
        val environment = HashMap<String, String?>()
        environment["HORIZON_LOGS_ROOT"] = HorizonManager.gameDir.path
        environment["HORIZON_KEEP_LOG"] = "1"
        environment["POJARUSH_GAME_DIR"] = HorizonManager.gameDir.path
        environment["HORIZON_HOME"] = HorizonManager.homeDir.path
        environment["HORIZON_CACHE_DIR"] = HorizonManager.cacheRoot.apply { mkdirs() }.path
        environment["HORIZON_WASM_STD"] = HorizonManager.wasmStd.path
        environment["POJARUSH_SKIN_MODEL"] = settings.skinModel
        environment["HORIZON_OFFLINE_SKIN"] = offline?.let { Skins.gameFile(it) }?.takeIf { it.isFile }?.path
        environment["HORIZON_OFFLINE_SKIN_MODEL"] = if (settings.skinModel == "slim") "slim" else "classic"
        environment["HORIZON_OFFLINE_CAPE"] = cape?.path
        environment["HORIZON_GRAPHICS_API"] = settings.graphicsApi.takeIf { it != "auto" }
        if (Players.letters(context, HorizonManager.resources)) environment["POJARUSH_PLAYER_ICONS"] = "1"
        environment["POJARUSH_PLAYERS"] = com.wanderstest3.pojarush.Backend.api(context)
        val program = game.engineFile ?: newest
        HorizonManager.homeDir.mkdirs()
        GameExit.started()
        Games.start(Games.Kind.RUST, listOf(program.path) + HorizonManager.arguments(context, profile), HorizonManager.gameDir, environment, File(HorizonManager.logsDir, "program.log"), HorizonManager.gameLog, "Rust ${game.game}")
    }
}

/** How the game last ended, by the reports it leaves. */
object GameExit : ExitWatch({ HorizonManager.homeDir }, { HorizonManager.crashDir })

open class ExitWatch(private val homeOf: () -> File, private val crashesOf: () -> File) {
    data class Crash(val started: Long, val reason: String)

    private val kept: File get() = File(homeOf(), "exits.txt")
    private var began = 0L
    private var crash: Crash? = null

    fun started() {
        began = System.currentTimeMillis()
        crash = null
    }

    /** What is known of a game that ended with [code]. */
    fun ended(code: Int) {
        runCatching {
            kept.parentFile.mkdirs()
            kept.appendText("${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())} code=$code\n")
        }
        if (code != 0) crash = Crash(began, reason() ?: "Exit code $code")
    }

    fun closed() = seen()
    fun unseen(context: Context): Crash? = crash
    fun seen() {
        crash = null
    }

    private fun reason(): String? {
        val report = crashesOf().listFiles { f -> f.isFile }.orEmpty().maxByOrNull { it.lastModified() }?.takeIf { it.lastModified() >= began } ?: return null
        val lines = report.readLines()
        val at = lines.indexOfFirst { it.startsWith("Description:") }
        return lines.drop(at + 1).firstOrNull { it.isNotBlank() }?.trim()
    }

    fun history(context: Context): String = runCatching { kept.readLines().takeLast(8).joinToString("\n") }.getOrDefault("")
}

/** A PC needs none of the settings a phone's game begins with, only the launcher's language. */
object GameDefaults {
    fun apply(context: Context, of: RustVersion = HorizonManager.version) {
        val file = File(of.gameDir.apply { mkdirs() }, "options.txt")
        if (file.isFile) return
        val locale = Texts.locale
        val country = locale.country.lowercase().ifEmpty { mapOf("pt" to "br", "en" to "us", "zh" to "cn", "ja" to "jp", "ko" to "kr", "uk" to "ua", "ar" to "sa", "vi" to "vn")[locale.language] ?: locale.language }
        file.writeText("lang:${locale.language}_$country\n")
    }
}

/** Mods that are source code are compiled on a phone with a compiler of the launcher's own, which a PC doesn't have yet. */
object ModCompiler {
    const val supported = false
    const val installed = false
    val log: File get() = File(Places.files, "mod-compiler.log")
    fun packageFile(): File = File(Places.cache, "package.zip")
    fun remove() {}
}
