package com.wanderstest3.pojarush

import android.content.Context
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.controls.HudImages
import com.wanderstest3.pojarush.controls.Style
import com.wanderstest3.pojarush.horizon.GameDefaults
import com.wanderstest3.pojarush.horizon.GameFiles
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.horizon.PackKind
import java.io.File

/** What older versions of the launcher kept elsewhere, moved once after an update of the app. */
object Migrations {
    private const val PREFS = "pojarush_launcher"
    private const val KEY = "migrated_for"

    fun run(context: Context) {
        GameDefaults.apply(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        val stamp = "$installed:${Paths.publicRoot.absolutePath}"
        if (prefs.getString(KEY, "") == stamp) return
        runCatching { mods() }
        runCatching { logs() }
        runCatching { leftovers() }
        runCatching { borders(context) }
        runCatching { color(context) }
        runCatching { modsOfEach(context) }
        prefs.edit().putString(KEY, stamp).apply()
    }

    /** `horizon-mods` became `mods`, the mods' settings went to `config`, and a switch that
     * turned every mod or shader off by hiding its folder is gone. */
    private fun mods() {
        val game = HorizonManager.gameDir
        val mods = HorizonManager.modsDir
        listOf(File(game, ".mods.disabled"), File(game, ".horizon-mods.disabled"), File(game, "horizon-mods")).forEach { merge(it, mods) }
        merge(File(game, ".shaderpacks.disabled"), HorizonManager.shaderPacksDir)
        merge(File(mods, ".horizon-mod-data"), HorizonManager.modDataDir)
        merge(File(HorizonManager.privateRoot, "mod-data"), HorizonManager.modDataDir)
        val list = File(game, ".horizon-mods.txt.disabled")
        if (list.isFile && !HorizonManager.modsFile.exists()) list.renameTo(HorizonManager.modsFile) else list.delete()
    }

    /** One border colour for every control became each control's own. */
    private fun borders(context: Context) {
        val settings = ControlSettings(context)
        if (!settings.borderCustom) return
        val name = context.getString(R.string.controls_default_name)
        val layout = ControlLayouts.load(context, settings.layout, name)
        val rgb = settings.borderColor and 0xFFFFFF
        fun of(style: Style?): Style {
            val st = style ?: HudImages.DEFAULT_STYLE
            val alpha = android.graphics.Color.alpha(st.stroke).takeIf { it > 0 } ?: 255
            return st.copy(stroke = rgb or (alpha shl 24), strokeDp = st.strokeDp.takeIf { it > 0f } ?: 1.5f)
        }
        val painted = layout.copy(
            buttons = layout.buttons.map { it.copy(style = of(it.style)) },
            sticks = layout.sticks.map { it.copy(style = of(it.style)) },
        )
        settings.layout = ControlLayouts.save(painted, settings.layout, "V2")
        settings.borderCustom = false
    }

    /** The launcher's color changed in 3.0.5: whoever had put the old default back follows it. */
    private fun color(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean("color_3_0_5", false)) return
        prefs.edit().putBoolean("color_3_0_5", true).apply()
        val settings = ControlSettings(context)
        if (settings.accentColor != 0xFF8F09E6.toInt()) return
        settings.accentColor = 0xFF362000.toInt()
        com.wanderstest3.pojarush.ui.UiPrefs.accent = com.wanderstest3.pojarush.ui.DefaultAccent
    }

    /** Each Minecraft in Rust got a mods folder of its own, 26.3's with a copy of what there was. */
    private fun modsOfEach(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean("mods_of_each", false)) return
        for (version in com.wanderstest3.pojarush.horizon.RustVersion.entries) {
            if (version == com.wanderstest3.pojarush.horizon.RustVersion.newest || !HorizonManager.isPrepared(version)) continue
            val shared = com.wanderstest3.pojarush.horizon.RustVersion.newest.modsDir
            if (shared.isDirectory) shared.copyRecursively(version.modsDir, overwrite = false) { _, _ -> OnErrorAction.SKIP }
        }
        prefs.edit().putBoolean("mods_of_each", true).apply()
    }

    private fun logs() {
        val home = HorizonManager.homeDir
        merge(File(home, "logs"), HorizonManager.logsDir)
        merge(File(home, "crash-reports"), HorizonManager.crashDir)
    }

    /** Files nothing reads any more. */
    private fun leftovers() {
        val game = HorizonManager.gameDir
        val home = HorizonManager.homeDir
        listOf(
            File(home, "prewarm-key"),
            File(home, "reveal"),
            File(HorizonManager.modsDir, ".builtin"),
            File(HorizonManager.privateRoot, ".builtin"),
            File(HorizonManager.resourcePacksDir, "Pojarush Skin.zip"),
            File(game, ".horizon-cache"),
            File(HorizonManager.privateRoot, "sounds.ok"),
            File(Paths.privateRoot, "horizon-tmp"),
            File(Paths.publicRoot, "logs"),
            File(Paths.publicRoot, "crash-reports"),
        ).forEach { it.deleteRecursively() }
        GameFiles.list(PackKind.MOD).filter { it.id in HorizonManager.inTheGame }.forEach { it.file.deleteRecursively() }
        listOf(File(game, "horizon-native-mods"), File(Paths.publicRoot, "mod-projects")).forEach { dir ->
            if (dir.list()?.isEmpty() == true) dir.delete()
        }
    }

    /** Moves what [from] holds into [to] without writing over anything there. */
    private fun merge(from: File, to: File) {
        if (!from.isDirectory) return
        if (!to.exists() && to.parentFile?.let { it.isDirectory || it.mkdirs() } == true && from.renameTo(to)) return
        from.listFiles().orEmpty().forEach { f ->
            val target = File(to, f.name)
            when {
                f.isDirectory -> { target.mkdirs(); merge(f, target) }
                !target.exists() -> if (!f.renameTo(target)) runCatching { f.copyTo(target) }
            }
        }
        from.deleteRecursively()
    }
}
