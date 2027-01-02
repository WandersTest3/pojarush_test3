package com.wanderstest3.pojarush.horizon

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.system.Os
import android.system.OsConstants
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.Profile
import java.io.File

/** What the game's programs are on a phone: libraries of the APK, and the game a process of the launcher's. The PC has its
 * own of this (desktop/). */
internal object HorizonPlatform {
    private val nativeDir: File get() = Paths.nativeDir
    private val javaLauncher: File get() = File(nativeDir, "libpojajava.so")

    fun supported(): Boolean = File(nativeDir, "libhorizon_android.so").isFile && javaLauncher.isFile

    /** The engine of a version whose engine isn't the APK's own. */
    fun engine(version: RustVersion): File = File(com.wanderstest3.pojarush.javaedition.JavaFiles.components, "${version.engine}/libhorizon_android.so")

    fun prepare(version: RustVersion): File = File(nativeDir, version.prepareLibrary)

    /** Puts a `java` in [shim] that runs the one in [home], and gives the folder to take it from. */
    fun java(home: File, shim: File): File {
        val bin = File(shim, "bin")
        bin.mkdirs()
        val link = File(bin, "java")
        if (link.exists() || runCatching { Os.lstat(link.absolutePath) }.isSuccess) link.delete()
        Os.symlink(javaLauncher.absolutePath, link.absolutePath)
        return shim
    }

    private fun pidOf(process: Process): Int? = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 33) process.pid().toInt()
        else process.javaClass.getDeclaredField("pid").apply { isAccessible = true }.getInt(process)
    }.getOrNull()

    private fun descendants(root: Int): List<Int> {
        val children = HashMap<Int, MutableList<Int>>()
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            val stat = runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@forEach
            val ppid = stat.substringAfterLast(')').trim().split(' ').getOrNull(1)?.toIntOrNull() ?: return@forEach
            children.getOrPut(ppid) { mutableListOf() }.add(pid)
        }
        val out = mutableListOf<Int>()
        val queue = ArrayDeque(listOf(root))
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            children[next]?.forEach {
                out += it
                queue += it
            }
        }
        return out
    }

    /** Ends [process] and all it started. */
    fun end(process: Process) {
        val pid = pidOf(process)
        val tree = pid?.let(::descendants).orEmpty()
        runCatching { process.destroyForcibly() }
        tree.forEach { child -> runCatching { Os.kill(child, OsConstants.SIGKILL) } }
    }

    private fun pids(context: Context): List<Int> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val name = context.packageName + ":horizon"
        return am.runningAppProcesses.orEmpty().filter { it.processName == name }.map { it.pid }
    }

    fun running(context: Context): Boolean = pids(context).isNotEmpty()

    fun stop(context: Context) = pids(context).forEach { android.os.Process.killProcess(it) }

    fun play(context: Context, profile: Profile?) {
        com.wanderstest3.pojarush.music.MusicOnScreen.giveWay(context)
        val fade = android.app.ActivityOptions.makeCustomAnimation(context, android.R.anim.fade_in, android.R.anim.fade_out)
        context.startActivity(intent(context, profile), fade.toBundle())
    }

    private fun intent(context: Context, profile: Profile?): Intent {
        val args = HorizonManager.arguments(context, profile)
        val engine = HorizonManager.version.engineFile
        return Intent(context, if (engine == null) HorizonActivity::class.java else DownloadedEngineActivity::class.java)
            .putStringArrayListExtra(HorizonActivity.EXTRA_ARGS, args)
            .putExtra(HorizonActivity.EXTRA_ENGINE, engine?.absolutePath)
            .putExtra(HorizonActivity.EXTRA_GAME_DIR, HorizonManager.gameDir.absolutePath)
            .putExtra(HorizonActivity.EXTRA_HOME, HorizonManager.homeDir.absolutePath)
            .putExtra(HorizonActivity.EXTRA_LOGS, HorizonManager.gameDir.absolutePath)
            .putExtra(HorizonActivity.EXTRA_CACHE, HorizonManager.cacheRoot.apply { mkdirs() }.absolutePath)
            .putExtra(HorizonActivity.EXTRA_WASM_STD, HorizonManager.wasmStd.absolutePath)
            .putExtra(HorizonActivity.EXTRA_DEFAULTS, GameDefaults.folder(context).absolutePath)
            .putExtra(HorizonActivity.EXTRA_GRAPHICS_API, graphicsApi(context))
            .putExtra(HorizonActivity.EXTRA_SKIN_MODEL, com.wanderstest3.pojarush.controls.ControlSettings(context).skinModel)
            .putExtra(HorizonActivity.EXTRA_SKIN_PATH, profile?.takeIf { !it.microsoft }?.let { com.wanderstest3.pojarush.Skins.gameFile(it).absolutePath }.orEmpty())
            .putExtra(HorizonActivity.EXTRA_CAPE_PATH, profile?.takeIf { !it.microsoft }?.let { com.wanderstest3.pojarush.Skins.gameCape(it) }?.absolutePath.orEmpty())
            .putExtra(HorizonActivity.EXTRA_DATE, com.wanderstest3.pojarush.controls.ControlSettings(context).gameDate)
    }

    /// The renderer the game opens: the setting, and OpenGL in automatic mode on a phone that
    /// reports no Vulkan (wgpu would otherwise try a Vulkan driver that is not there).
    fun graphicsApi(context: Context): String {
        val chosen = com.wanderstest3.pojarush.controls.ControlSettings(context).graphicsApi
        // Said even in automatic mode: the game's own video settings may ask for OpenGL.
        if (chosen != "vulkan" && OpenGl.broken(context)) return "vulkan"
        if (chosen != "auto") return chosen
        return if (com.wanderstest3.pojarush.ui.vulkanSupport(context) == null || OpenGl.instead(context)) "opengl" else "auto"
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
