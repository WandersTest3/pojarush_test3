package com.wanderstest3.pojarush

import androidx.compose.ui.graphics.toArgb
import android.content.Context
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.controls.HudImages
import com.wanderstest3.pojarush.controls.Style
import com.wanderstest3.pojarush.horizon.GameDefaults
import com.wanderstest3.pojarush.horizon.GameFiles
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.horizon.PackKind
import com.wanderstest3.pojarush.horizon.RustFolders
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
        runCatching { Media.hideWorlds(context) }
        runCatching { borders(context) }
        runCatching { color(context) }
        prefs.edit().putString(KEY, stamp).apply()
    }

    /** `horizon-mods` became `mods`, the mods' settings went to `config`, and a switch that
     * turned every mod or shader off by hiding its folder is gone. */
    private fun mods() {
        val game = HorizonManager.gameDir
        val mods = HorizonManager.modsDir
        listOf(File(game, ".mods.disabled"), File(game, ".horizon-mods.disabled"), File(game, "horizon-mods")).forEach { RustFolders.merge(it, mods) }
        RustFolders.merge(File(game, ".shaderpacks.disabled"), HorizonManager.shaderPacksDir)
        RustFolders.merge(File(mods, ".horizon-mod-data"), HorizonManager.modDataDir)
        RustFolders.merge(File(HorizonManager.privateRoot, "mod-data"), HorizonManager.modDataDir)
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

    /** The launcher's color changed in 3.0.5 and in 5.0.1: whoever had an old default follows it. */
    private fun color(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean("color_5_0_1", false)) return
        prefs.edit().putBoolean("color_5_0_1", true).apply()
        val settings = ControlSettings(context)
        if (settings.accentColor != 0xFF8F09E6.toInt() && settings.accentColor != 0xFF362000.toInt()) return
        settings.accentColor = com.wanderstest3.pojarush.ui.DefaultAccent.toArgb()
        com.wanderstest3.pojarush.ui.UiPrefs.accent = com.wanderstest3.pojarush.ui.DefaultAccent
    }

    private fun logs() {
        val home = HorizonManager.homeDir
        RustFolders.merge(File(home, "logs"), HorizonManager.logsDir)
        RustFolders.merge(File(home, "crash-reports"), HorizonManager.crashDir)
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
        com.wanderstest3.pojarush.horizon.RustVersion.entries.forEach { of ->
            GameFiles.list(PackKind.MOD, of).filter { it.id in HorizonManager.inTheGame }.forEach { it.file.deleteRecursively() }
        }
        listOf(File(game, "horizon-native-mods"), File(Paths.publicRoot, "mod-projects")).forEach { dir ->
            if (dir.list()?.isEmpty() == true) dir.delete()
        }
    }
}
