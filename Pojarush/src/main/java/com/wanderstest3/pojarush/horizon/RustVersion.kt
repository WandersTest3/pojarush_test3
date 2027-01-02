package com.wanderstest3.pojarush.horizon

import android.content.Context
import android.os.Bundle
import com.wanderstest3.pojarush.BuildConfig
import com.wanderstest3.pojarush.javaedition.Components
import java.io.File

/** A Minecraft the launcher plays in Rust. Each has an engine of its own, its files prepared apart from the
 * other's and a game folder of its own: worlds, packs, mods and settings. */
enum class RustVersion(
    val game: String,
    /** Its preparation files among the APK's. */
    val bundle: String,
    val prepareLibrary: String,
    /** Where it is prepared. */
    val folder: String,
    /** Its game folder, under `horizon/`. */
    val gameFolder: String,
    /** The format of the prepared files its engine reads (`OUTPUT_VERSION`, horizon-prepare). */
    val format: Int,
    /** The part its engine is downloaded as (branch `java`), empty for the APK's own. */
    val engine: String = "",
    /** The commit its engine was built at, which the mods compiled for it are published under. */
    val build: String = BuildConfig.ENGINE,
) {
    V26_4_1("26.4.1", "horizon", "libhorizon_prepare.so", "prepare-26.4.1", "game-26.4.1", 6),
    V26_3("26.3", "horizon-26.3", "libhorizon_prepare_263.so", "prepare", "game-26.3", 5, "rust-26.3-5", "c666da0");

    private val component get() = Components.find(engine)
    val gameDir: File get() = File(HorizonManager.publicRoot, gameFolder)
    /** Its mods: a compiled one is made for one engine, and the other refuses it. */
    val modsDir: File get() = File(gameDir, "mods")
    /** Which of them are on. */
    val modsFile: File get() = File(gameDir, "horizon-mods.txt")

    /** The downloaded engine, or null when it isn't there. */
    val engineFile: File? get() = if (engine.isEmpty()) null else File(com.wanderstest3.pojarush.javaedition.JavaFiles.components, "$engine/libhorizon_android.so").takeIf { it.isFile }
    val engineReady: Boolean get() = engine.isEmpty() || engineFile != null
    /** Whether a newer engine of this version than the one here was published. */
    val engineOld: Boolean get() = engineFile != null && component?.installed == false
    /** How much there is to download for its engine. */
    val engineSize: Long get() = if (engineReady) 0L else component?.size ?: 0L

    /** Downloads the engine, or a newer one of the same version. */
    fun fetchEngine(context: Context, progress: (Long, Long) -> Unit) {
        if (engine.isEmpty()) return
        Components.refresh(context)
        val part = component ?: if (engineReady) return else throw java.io.IOException("Minecraft $game's engine could not be found: is there internet?")
        if (!part.installed) runCatching { Components.install(part) { progress(it, part.size) } }.onFailure { if (!engineReady) throw it }
        // An engine the launcher can't talk to any more, or that has a newer one, has another id.
        com.wanderstest3.pojarush.javaedition.JavaFiles.components.listFiles { f -> f.name.startsWith("rust-") && entries.none { it.engine == f.name } }.orEmpty().forEach { it.deleteRecursively() }
    }

    companion object {
        private const val PREFS = "pojarush_prepare"
        private const val KEY = "version"
        val newest = V26_4_1

        /** The one the player chose. Who has 26.3 prepared stays on it until they choose. */
        fun load(context: Context): RustVersion {
            val chosen = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            entries.firstOrNull { it.game == chosen }?.let { return it }
            return if (HorizonManager.isPrepared(V26_3) && !HorizonManager.isPrepared(newest)) V26_3 else newest
        }

        fun save(context: Context, version: RustVersion) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, version.game).apply()
    }
}

/** The game's window for an engine that isn't the APK's: its library is opened from where it was
 * downloaded to, before Android's part of the window looks for it. */
class DownloadedEngineActivity : HorizonActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        intent.getStringExtra(EXTRA_ENGINE)?.let(System::load)
        super.onCreate(savedInstanceState)
    }
}
