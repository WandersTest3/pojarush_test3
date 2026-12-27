package com.wanderstest3.pojarush

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.OpenableColumns
import android.util.Log
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.javaedition.JavaBridge
import com.wanderstest3.pojarush.javaedition.JavaFiles
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** The Vulkan drivers a game can be drawn with besides the phone's own: files the player brings, such as
 * Turnip for Adreno, and apps made as driver plugins for other launchers. */
object VulkanDrivers {
    data class Driver(val id: String, val name: String, val detail: String, val library: File, /** Its folder, when it is the launcher's. */ val folder: File? = null)

    /** What a driver says of the phone's GPU, or why it doesn't open. */
    data class Report(val gpu: String, val version: String, val missing: String, val error: String)

    private const val TAG = "PojarushVulkan"
    private const val ABOUT = "driver.json"
    /** Where players get Turnip from. */
    const val TURNIP = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases"

    private val root: File get() = File(Paths.privateRoot, "drivers")

    fun all(context: Context): List<Driver> = imported() + plugins(context)

    fun chosen(context: Context): Driver? = ControlSettings(context).vulkanDriver.takeIf { it.isNotEmpty() }?.let { id -> all(context).firstOrNull { it.id == id && it.library.isFile } }

    private fun imported(): List<Driver> = root.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty().sortedBy { it.name.lowercase() }.mapNotNull { folder ->
        runCatching {
            val about = JSONObject(File(folder, ABOUT).readText())
            Driver("file:${folder.name}", about.getString("name"), about.optString("detail"), File(folder, about.getString("library")), folder)
        }.getOrNull()
    }

    private fun plugins(context: Context): List<Driver> {
        val manager = context.packageManager
        val apps = runCatching {
            if (Build.VERSION.SDK_INT >= 33) manager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
            else @Suppress("DEPRECATION") manager.getInstalledApplications(PackageManager.GET_META_DATA)
        }.getOrDefault(emptyList())
        return apps.mapNotNull { app ->
            val data = app.metaData?.takeIf { it.getBoolean("fclPlugin", false) } ?: return@mapNotNull null
            val name = data.getString("driver") ?: return@mapNotNull null
            val library = File(app.nativeLibraryDir ?: return@mapNotNull null, data.getString("driver_lib")?.takeIf { it.isNotEmpty() } ?: "libvulkan_freedreno.so")
            Driver("app:${app.packageName}", name, manager.getApplicationLabel(app).toString(), library).takeIf { library.isFile }
        }
    }

    /** Keeps the driver in the file the player picked: a zip as AdrenoTools has them, one with a system's
     * folders, or the library itself. */
    fun import(context: Context, uri: Uri): Driver {
        val picked = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment?.substringAfterLast('/') ?: "driver"
        val fresh = File(root, ".new").apply { deleteRecursively() }
        fresh.mkdirs()
        try {
            val file = File(fresh, ".picked")
            context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: throw IOException(picked)
            var about = JSONObject()
            if (Elf.machine(file) != null) file.copyTo(File(fresh, JavaFiles.safeName(picked).let { if (it.endsWith(".so")) it else "$it.so" }))
            else ZipFile(file).use { zip ->
                zip.entries().asSequence().filter { !it.isDirectory }.forEach { entry ->
                    val name = entry.name.substringAfterLast('/')
                    if (name == "meta.json") about = runCatching { JSONObject(zip.getInputStream(entry).use { it.readBytes() }.toString(Charsets.UTF_8)) }.getOrDefault(about)
                    if (!name.endsWith(".so")) return@forEach
                    val out = File(fresh, JavaFiles.safeName(name))
                    val temp = File(fresh, ".entry")
                    zip.getInputStream(entry).use { input -> temp.outputStream().use { input.copyTo(it) } }
                    // The other kind of phone's copy has the same name.
                    if (Elf.machine(temp) == Elf.OWN) temp.renameTo(out) else temp.delete()
                }
            }
            file.delete()
            val libraries = fresh.listFiles { f -> f.name.endsWith(".so") }.orEmpty().toList()
            val library = pick(libraries.map { it.name }, about.optString("libraryName")) ?: throw IOException(context.getString(R.string.driver_none, JavaFiles.abi))
            val name = about.optString("name").trim().ifEmpty { picked.substringBeforeLast('.') }
            val detail = listOf(about.optString("driverVersion"), about.optString("author")).filter { it.isNotBlank() }.joinToString(" · ")
            File(fresh, ABOUT).writeText(JSONObject().put("name", name).put("detail", detail).put("library", library).toString(2))
            libraries.forEach { it.setReadable(true, false) }
            val folder = File(root, JavaFiles.safeName(name, 48))
            folder.deleteRecursively()
            if (!fresh.renameTo(folder)) throw IOException(name)
            return Driver("file:${folder.name}", name, detail, File(folder, library), folder)
        } finally {
            fresh.deleteRecursively()
        }
    }

    /** The driver among [libraries]: the one the zip names, or the one with a driver's name. */
    internal fun pick(libraries: List<String>, named: String): String? =
        libraries.firstOrNull { it == named } ?: libraries.firstOrNull { it.startsWith("vulkan.") } ?: libraries.firstOrNull { it.startsWith("libvulkan_") }
            ?: libraries.firstOrNull { "vulkan" in it } ?: libraries.singleOrNull()

    fun remove(context: Context, driver: Driver) {
        driver.folder?.deleteRecursively()
        val settings = ControlSettings(context)
        if (settings.vulkanDriver == driver.id) settings.vulkanDriver = ""
    }

    /** Puts the chosen driver under this process's Vulkan, before anything opens it. The phone's own stays when it doesn't start. */
    fun apply(context: Context): String? {
        val driver = chosen(context) ?: return null
        return open(context, driver.library).also { if (it == null) Log.i(TAG, "Vulkan driver: ${driver.name}") else Log.w(TAG, "${driver.name}: $it") }
    }

    private fun open(context: Context, library: File): String? = runCatching {
        System.loadLibrary("pojarush_vulkan")
        nativeUse(library.absolutePath, context.applicationInfo.nativeLibraryDir)
    }.getOrElse { it.message ?: it.toString() }

    private external fun nativeUse(library: String, app: String): String?

    /** Asks [driver] (null for the phone's own) about the GPU, in a process that may die of it. */
    fun check(context: Context, driver: Driver?): Report {
        val uri = Uri.parse("content://${context.packageName}.driver")
        val client = context.contentResolver.acquireUnstableContentProviderClient(uri) ?: return Report("", "", "", "?")
        return try {
            val said = client.call("check", driver?.library?.absolutePath, null)
            Report(said?.getString("gpu").orEmpty(), said?.getString("version").orEmpty(), said?.getString("missing").orEmpty(), said?.getString("error") ?: if (said == null) "?" else "")
        } catch (_: android.os.DeadObjectException) {
            Report("", "", "", context.getString(R.string.driver_died))
        } finally {
            client.close()
        }
    }

    internal fun ask(context: Context, library: String?): Bundle {
        val answer = Bundle()
        val error = library?.let { open(context, File(it)) }
        val lines = if (error == null && JavaBridge.loaded) JavaBridge.nativeVulkan(null)?.lines() else null
        if (lines != null) {
            answer.putString("version", lines.getOrElse(0) { "" })
            answer.putString("gpu", lines.getOrElse(1) { "" })
            answer.putString("missing", lines.getOrElse(2) { "" })
        } else answer.putString("error", error ?: "Vulkan: 0")
        return answer
    }
}

/** The process a driver is tried in (`:driver`): it ends after each answer, for the next driver to start clean. */
class DriverCheck : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val answer = VulkanDrivers.ask(context!!, arg)
        Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 150)
        return answer
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
}

/** What a library file says it is for. */
internal object Elf {
    private const val ARM = 40
    private const val X86_64 = 62
    private const val ARM64 = 183

    val OWN: Int get() = when (JavaFiles.abi) {
        "arm64-v8a" -> ARM64
        "armeabi-v7a" -> ARM
        else -> X86_64
    }

    /** The processor in the header of [file], or null when it is no library. */
    fun machine(file: File): Int? {
        val head = ByteArray(20)
        val read = file.inputStream().use { it.read(head) }
        if (read < head.size || head[0] != 0x7f.toByte() || head[1] != 'E'.code.toByte() || head[2] != 'L'.code.toByte() || head[3] != 'F'.code.toByte()) return null
        return (head[18].toInt() and 0xff) or ((head[19].toInt() and 0xff) shl 8)
    }
}
