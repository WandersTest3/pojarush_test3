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
    private val code: File get() = File(homeOf(), "exits.txt")
    private var began = 0L

    fun started() {
        began = System.currentTimeMillis()
    }

    fun closed() {}

    /** Why a game that ended with [exit] did, for the player. */
    fun reason(exit: Int): String {
        runCatching {
            code.parentFile.mkdirs()
            code.appendText("${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())} code=$exit\n")
        }
        val report = crashesOf().listFiles { f -> f.isFile }.orEmpty().maxByOrNull { it.lastModified() }?.takeIf { it.lastModified() >= began }
        val lines = report?.readLines().orEmpty()
        return lines.drop(lines.indexOfFirst { it.startsWith("Description:") } + 1).firstOrNull { it.isNotBlank() }?.trim() ?: "($exit)"
    }

    fun history(context: Context): String = runCatching { code.readLines().takeLast(8).joinToString("\n") }.getOrDefault("")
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
    val log: File get() = File(Places.files, "mod-compiler.log")
    fun installed(): Boolean = false
}
