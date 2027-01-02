// The little of Android that the launcher's shared code asks for, done with what a PC has.
@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.content

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Resources
import android.database.Cursor
import android.net.Uri
import com.wanderstest3.pojarush.desktop.Places
import com.wanderstest3.pojarush.desktop.System as Pc
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

open class Context {
    val applicationContext: Context get() = Pc.context
    val packageName: String get() = "com.wanderstest3.pojarush"
    val filesDir: File get() = Places.files
    val cacheDir: File get() = Places.cache
    val codeCacheDir: File get() = File(Places.cache, "code")
    val externalCacheDirs: Array<File?>? get() = null
    val assets: AssetManager = AssetManager
    val resources: Resources get() = Resources
    val packageManager: PackageManager get() = PackageManager
    val applicationInfo: ApplicationInfo get() = ApplicationInfo
    val contentResolver: ContentResolver get() = ContentResolver

    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = SharedPreferences.of(name)
    fun getString(id: Int, vararg values: Any?): String = resources.getString(id, *values)
    fun getSystemService(name: String): Any? = when (name) {
        CLIPBOARD_SERVICE -> ClipboardManager
        ACTIVITY_SERVICE -> android.app.ActivityManager
        else -> null
    }

    fun startActivity(intent: Intent, options: Any? = null) = Pc.open(intent)
    fun startForegroundService(intent: Intent) = android.app.Service.start(intent)
    fun startService(intent: Intent) = android.app.Service.start(intent)

    companion object {
        const val MODE_PRIVATE = 0
        const val CLIPBOARD_SERVICE = "clipboard"
        const val ACTIVITY_SERVICE = "activity"
    }
}

class ActivityNotFoundException : RuntimeException()

class ComponentName(val packageName: String, val className: String)

/** Something to open: a page, a file or a folder. */
class Intent(val action: String? = null, val data: Uri? = null) {
    internal var service: Class<*>? = null

    constructor(context: Context, service: Class<*>) : this() {
        this.service = service
    }

    var type: String? = null
    var flags = 0
    private val extras = HashMap<String, Any?>()
    fun putExtra(name: String, value: Any?) = apply { extras[name] = value }
    fun getStringExtra(name: String): String? = extras[name] as? String
    fun extra(name: String): Any? = extras[name]
    fun addFlags(more: Int) = apply { flags = flags or more }
    fun setType(type: String) = apply { this.type = type }

    companion object {
        const val ACTION_VIEW = "view"
        const val ACTION_SEND = "send"
        const val EXTRA_STREAM = "stream"
        const val EXTRA_TEXT = "text"
        const val FLAG_ACTIVITY_NEW_TASK = 1
        const val FLAG_GRANT_READ_URI_PERMISSION = 2
        const val FLAG_GRANT_WRITE_URI_PERMISSION = 4
        fun createChooser(intent: Intent, title: CharSequence?): Intent = intent
    }
}

/** A name's settings, in a file of their own. */
class SharedPreferences private constructor(private val file: File) {
    private val values = ConcurrentHashMap<String, Any>()

    init {
        runCatching {
            val kept = JSONObject(file.readText())
            for (key in kept.keys()) {
                val entry = kept.getJSONArray(key)
                values[key] = when (entry.getString(0)) {
                    "i" -> entry.getInt(1)
                    "l" -> entry.getLong(1)
                    "f" -> entry.getDouble(1).toFloat()
                    "b" -> entry.getBoolean(1)
                    "s" -> entry.getString(1)
                    else -> entry.getJSONArray(1).let { list -> (0 until list.length()).mapTo(HashSet()) { list.getString(it) } }
                }
            }
        }
    }

    val all: Map<String, *> get() = HashMap(values)
    fun contains(key: String) = values.containsKey(key)
    fun getString(key: String, otherwise: String?): String? = values[key] as? String ?: otherwise
    fun getInt(key: String, otherwise: Int): Int = values[key] as? Int ?: otherwise
    fun getLong(key: String, otherwise: Long): Long = (values[key] as? Number)?.toLong() ?: otherwise
    fun getFloat(key: String, otherwise: Float): Float = (values[key] as? Number)?.toFloat() ?: otherwise
    fun getBoolean(key: String, otherwise: Boolean): Boolean = values[key] as? Boolean ?: otherwise
    @Suppress("UNCHECKED_CAST")
    fun getStringSet(key: String, otherwise: Set<String>?): Set<String>? = values[key] as? Set<String> ?: otherwise
    fun edit() = Editor()

    @Synchronized
    private fun write() {
        val out = JSONObject()
        for ((key, value) in values) out.put(key, JSONArray().apply {
            when (value) {
                is Int -> put("i").put(value)
                is Long -> put("l").put(value)
                is Float -> put("f").put(value.toDouble())
                is Boolean -> put("b").put(value)
                is String -> put("s").put(value)
                is Set<*> -> put("set").put(JSONArray(value))
            }
        })
        file.parentFile.mkdirs()
        val part = File(file.path + ".part")
        part.writeText(out.toString())
        java.nio.file.Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    inner class Editor {
        private val changes = ArrayList<() -> Unit>()
        private fun set(key: String, value: Any?) = apply { changes += { if (value == null) values.remove(key) else values[key] = value } }
        fun putString(key: String, value: String?) = set(key, value)
        fun putInt(key: String, value: Int) = set(key, value)
        fun putLong(key: String, value: Long) = set(key, value)
        fun putFloat(key: String, value: Float) = set(key, value)
        fun putBoolean(key: String, value: Boolean) = set(key, value)
        fun putStringSet(key: String, value: Set<String>?) = set(key, value?.toSet())
        fun remove(key: String) = set(key, null)
        fun clear() = apply { changes += { values.clear() } }
        fun apply() {
            commit()
        }
        fun commit(): Boolean {
            changes.forEach { it() }
            return runCatching { write() }.isSuccess
        }
    }

    companion object {
        private val open = ConcurrentHashMap<String, SharedPreferences>()
        fun of(name: String) = open.getOrPut(name) { SharedPreferences(File(Places.files, "settings/$name.json")) }
    }
}

class ClipData private constructor(val text: String) {
    companion object {
        fun newPlainText(label: CharSequence?, text: CharSequence) = ClipData(text.toString())
    }
}

object ClipboardManager {
    fun setPrimaryClip(clip: ClipData) {
        runCatching { java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(clip.text), null) }
    }
}

object ContentResolver {
    fun openInputStream(uri: Uri): InputStream? = uri.file().takeIf { it.isFile }?.inputStream()
    fun openOutputStream(uri: Uri, mode: String = "w"): OutputStream? = uri.file().outputStream()
    fun getType(uri: Uri): String? = java.nio.file.Files.probeContentType(uri.file().toPath())
    fun query(uri: Uri, columns: Array<String>?, where: String?, values: Array<String>?, order: String?): Cursor? = Cursor(uri.file(), columns.orEmpty().toList())
    fun takePersistableUriPermission(uri: Uri, flags: Int) {}
}
