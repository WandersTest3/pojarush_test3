package com.wanderstest3.pojarush

import android.content.Context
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
        prefs.edit().putString(KEY, stamp).apply()
    }

    /** `horizon-mods` became `mods`, the mods' data left the game folder, and a switch that
     * turned every mod or shader off by hiding its folder is gone. */
    private fun mods() {
        val game = HorizonManager.gameDir
        val mods = HorizonManager.modsDir
        listOf(File(game, ".mods.disabled"), File(game, ".horizon-mods.disabled"), File(game, "horizon-mods")).forEach { merge(it, mods) }
        merge(File(game, ".shaderpacks.disabled"), HorizonManager.shaderPacksDir)
        merge(File(mods, ".horizon-mod-data"), HorizonManager.modDataDir)
        val list = File(game, ".horizon-mods.txt.disabled")
        if (list.isFile && !HorizonManager.modsFile.exists()) list.renameTo(HorizonManager.modsFile) else list.delete()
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
    internal fun merge(from: File, to: File) {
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
