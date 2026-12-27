package com.wanderstest3.pojarush.javaedition

import android.content.Context
import android.system.Os
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wanderstest3.pojarush.JavaRuntime
import com.wanderstest3.pojarush.Paths
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** What Minecraft Java runs on besides the game: Java itself, the window, sound and OpenGL
 * libraries and the renderers. They are downloaded once from the launcher's repository (branch
 * `java`), where `index.json` says what there is. */
object Components {
    private const val SOURCE = "https://raw.githubusercontent.com/WandersTest3/Pojarush_Test3/java/"

    data class Part(val path: String, val sha256: String, val size: Long)

    data class Component(
        val id: String,
        /** `java`, `engine` or `renderer`. */
        val kind: String,
        val name: String,
        val version: String,
        /** Downloaded before the first game, not when something asks for it. */
        val needed: Boolean,
        val parts: List<Part>,
        val json: JSONObject,
    ) {
        /** The Java the Rust game is prepared with is the same: it isn't kept twice. */
        val shared: Boolean get() = id == "jre-${JavaRuntime.MAJOR}" && JavaFiles.abi in listOf("arm64-v8a", "armeabi-v7a")
        val size: Long get() = if (shared) JavaRuntime.size else parts.sumOf { it.size }
        val folder: File get() = if (shared) JavaRuntime.home else File(JavaFiles.components, id)
        private val stamp: String get() = version + "-" + JavaFiles.abi + "-" + parts.joinToString("") { it.sha256.take(8) }
        private val marker: File get() = File(folder, ".version")
        val installed: Boolean get() = if (shared) JavaRuntime.installed else marker.isFile && marker.readText() == stamp
        /** Any version of it, which still works when there is no newer one at hand. */
        val present: Boolean get() = if (shared) JavaRuntime.installed else marker.isFile
        fun done() = marker.writeText(stamp)
    }

    var all by mutableStateOf<List<Component>>(emptyList())
        private set
    /** Goes up when something was installed or removed. */
    var changes by mutableIntStateOf(0)
        private set

    private val cache: File get() = File(Paths.privateRoot, "java/index.json")

    fun load(context: Context) {
        if (all.isNotEmpty()) return
        val kept = runCatching { parse(cache.readText()) }.getOrNull()
        all = kept?.takeIf { it.isNotEmpty() }
            ?: runCatching { parse(context.assets.open("java/index.json").bufferedReader().use { it.readText() }) }.getOrDefault(emptyList())
    }

    fun refresh(context: Context) {
        load(context)
        val text = runCatching { Fetcher.cached(SOURCE + "index.json", cache) }.getOrNull() ?: return
        runCatching { parse(text) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { all = it }
    }

    internal fun parse(text: String): List<Component> {
        val list = JSONObject(text).getJSONArray("components")
        return (0 until list.length()).mapNotNull { i ->
            val o = list.getJSONObject(i)
            val files = o.getJSONObject("files")
            val parts = listOf("universal", JavaFiles.abi).flatMap { key ->
                val array = files.optJSONArray(key) ?: return@flatMap emptyList()
                (0 until array.length()).map { n ->
                    val f = array.getJSONObject(n)
                    Part(f.getString("path"), f.getString("sha256"), f.getLong("size"))
                }
            }
            val component = Component(o.getString("id"), o.getString("kind"), o.getString("name"), o.getString("version"), o.optBoolean("needed"), parts, o)
            // Nothing for this kind of phone.
            component.takeIf { files.has(JavaFiles.abi) || it.shared }
        }
    }

    fun find(id: String): Component? = all.firstOrNull { it.id == id }

    fun java(major: Int): Component? = find("jre-$major")

    /** The Javas there are, oldest first. */
    val javas: List<Int> get() = all.filter { it.kind == "java" }.mapNotNull { it.id.removePrefix("jre-").toIntOrNull() }.sorted()

    /** The Java of the launcher's that runs what was made for Java [wanted]. */
    fun javaFor(wanted: Int): Int {
        val there = javas.ifEmpty { listOf(8, 17, 21, 25) }
        if (wanted <= 8) return there.first()
        return there.firstOrNull { it >= wanted } ?: there.last()
    }

    val needed: List<Component> get() = all.filter { it.needed }
    val ready: Boolean get() = all.isNotEmpty() && needed.all { it.present }

    /** All of Minecraft Java's that isn't here yet; the Rust area's engines aren't its own. */
    val missing: List<Component> get() = all.filter { it.kind != "rust" && !it.present }

    /** Downloads everything Minecraft Java may need, at once. */
    fun fetchAll(context: Context, title: String) = Work.start(context, title) {
        refresh(context.applicationContext)
        if (all.isEmpty()) throw IOException("The list of parts could not be downloaded: is there internet?")
        val wanted = missing
        val total = wanted.sumOf { it.size }.coerceAtLeast(1)
        var before = 0L
        wanted.forEach { part ->
            install(part) { done -> Work.step("${part.name} (${(before + done) / 1_048_576} / ${(total + 1_048_575) / 1_048_576} MB)", (before + done).toFloat() / total) }
            before += part.size
        }
    }

    @Synchronized
    fun install(component: Component, progress: (Long) -> Unit = {}): File {
        if (component.installed) return component.folder
        if (component.shared) return JavaRuntime.ensure(progress = progress).also { changes++ }
        val downloads = File(JavaFiles.components, ".download").apply { mkdirs() }
        var before = 0L
        val files = component.parts.map { part ->
            val file = File(downloads, part.sha256.take(16) + ".tar.xz")
            if (!Fetcher.isRight(file, part.sha256, part.size, thorough = true)) {
                val at = before
                Fetcher.one(Fetch(SOURCE + part.path, file, part.sha256, part.size)) { progress(at + it) }
            }
            before += part.size
            progress(before)
            file
        }
        val fresh = File(JavaFiles.components, ".${component.id}.new")
        fresh.deleteRecursively()
        fresh.mkdirs()
        try {
            files.forEach { file -> file.inputStream().use { untarXz(it, fresh) } }
            component.folder.deleteRecursively()
            if (!fresh.renameTo(component.folder)) throw IOException("${component.name} could not be put in place")
            component.done()
        } catch (e: Exception) {
            fresh.deleteRecursively()
            throw e
        }
        files.forEach { it.delete() }
        changes++
        return component.folder
    }

    fun remove(component: Component) {
        component.folder.deleteRecursively()
        changes++
    }

    fun untarXz(input: java.io.InputStream, dest: File) {
        val root = dest.canonicalPath + File.separator
        TarArchiveInputStream(XZCompressorInputStream(input.buffered(1 shl 16))).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val name = entry.name.removePrefix("./")
                if (name.isEmpty()) continue
                val target = File(dest, name)
                if (!(target.canonicalPath + File.separator).startsWith(root)) throw IOException("Unsafe entry ${entry.name}")
                when {
                    entry.isSymbolicLink -> {
                        target.parentFile?.mkdirs()
                        target.delete()
                        Os.symlink(entry.linkName, target.absolutePath)
                    }
                    entry.isDirectory -> target.mkdirs()
                    else -> {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { tar.copyTo(it) }
                        if (entry.mode and "100".toInt(8) != 0) target.setExecutable(true, false)
                    }
                }
            }
        }
    }
}
