package com.wanderstest3.pojarush.controls

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.wanderstest3.pojarush.Paths
import java.io.File
import java.util.zip.ZipInputStream

object HudImages {
    val DEFAULT_STYLE = Style(
        fill = android.graphics.Color.argb(110, 0x57, 0x19, 0x7F),
        fillPressed = android.graphics.Color.argb(235, 0x57, 0x19, 0x7F),
        text = android.graphics.Color.WHITE,
        textPressed = android.graphics.Color.WHITE,
        stroke = android.graphics.Color.argb(170, 255, 255, 255),
        strokeDp = 1f,
        radiusDp = 10f,
        textSp = 15f,
        opacity = 0.80f,
    )

    /** A button added in the editor. */
    val NEW_STYLE = DEFAULT_STYLE.copy(opacity = 0.75f)

    private val IMAGE = setOf("png", "jpg", "jpeg", "webp", "gif")
    private const val BUNDLED = "Pojarush_Test3_UI_V1.0"

    /** In Android/data, which the gallery does not scan; older versions kept it in the public folder. */
    fun dir(): File {
        val target = File(Paths.appData, "hud_image")
        moveOld(target)
        return target.apply { mkdirs() }
    }

    @Volatile private var moved = false

    @Synchronized
    private fun moveOld(target: File) {
        if (moved) return
        moved = true
        val canonical = runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)
        listOf(File(Paths.publicRoot, "hud_image"), File(Paths.sharedRoot, "hud_image"))
            .filter { it.isDirectory && runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) != canonical }
            .distinctBy { it.absolutePath }
            .forEach { old ->
                runCatching {
                    target.parentFile?.mkdirs()
                    if (!target.exists() && old.renameTo(target)) return@runCatching
                    old.walkTopDown().forEach { f ->
                        val to = File(target, f.relativeTo(old).path)
                        if (f.isDirectory) to.mkdirs() else if (!to.exists()) f.copyTo(to)
                    }
                    old.deleteRecursively()
                }
            }
    }

    fun isImage(f: File): Boolean = f.isFile && f.extension.lowercase() in IMAGE && !f.name.startsWith(".")

    fun list(): List<File> {
        unpackDropped()
        val base = dir()
        return base.walkTopDown().maxDepth(8).filter(::isImage)
            .sortedWith(compareBy({ it.relativeTo(base).path.count { c -> c == '/' } }, { it.path.lowercase() })).toList()
    }

    /** The folders and then the images directly inside [folder], a path relative to [dir]. */
    fun entries(folder: String): Pair<List<File>, List<File>> {
        unpackDropped()
        val children = File(dir(), folder).listFiles().orEmpty().filterNot { it.name.startsWith(".") }
        val folders = children.filter { it.isDirectory && it.walkTopDown().any(::isImage) }.sortedBy { it.name.lowercase() }
        return folders to children.filter(::isImage).sortedBy { it.name.lowercase() }
    }

    /** Folders and images whose name holds [query], anywhere under [dir]. */
    fun search(query: String): Pair<List<File>, List<File>> {
        val q = query.trim().lowercase()
        val all = dir().walkTopDown().maxDepth(8).filterNot { it.name.startsWith(".") }.toList()
        val folders = all.filter { it.isDirectory && it != dir() && q in it.name.lowercase() && it.walkTopDown().any(::isImage) }
            .sortedBy { it.name.lowercase() }
        return folders to all.filter { isImage(it) && q in it.nameWithoutExtension.lowercase() }.sortedBy { it.name.lowercase() }
    }

    /** How a layout names [file]: its name, without folder or extension. */
    fun ref(file: File): String = file.nameWithoutExtension

    fun sameImage(ref: String, file: File): Boolean =
        ref.isNotEmpty() && key(ref.substringAfterLast('/').substringBeforeLast('.').ifEmpty { ref }) == key(file.nameWithoutExtension)

    /** Copies the launcher's own icon pack once per version, keeping its folders. */
    fun installBundled(context: Context) {
        val prefs = context.getSharedPreferences("pojarush_hud", Context.MODE_PRIVATE)
        val folder = File(dir(), BUNDLED)
        val present = folder.walkTopDown().any { it.isFile && isImage(it) }
        if (prefs.getString("bundled", "") == BUNDLED && present) return
        runCatching {
            copyAsset(context, "hud_image/$BUNDLED", folder)
            prefs.edit().putString("bundled", BUNDLED).apply()
        }
    }

    private fun copyAsset(context: Context, path: String, target: File) {
        val children = context.assets.list(path).orEmpty()
        if (children.isEmpty()) {
            if (!target.isFile) {
                target.parentFile?.mkdirs()
                context.assets.open(path).use { input -> target.outputStream().use { input.copyTo(it) } }
            }
            return
        }
        children.forEach { copyAsset(context, "$path/$it", File(target, it)) }
    }

    private fun key(name: String): String = name.lowercase().replace(Regex("[^a-z0-9]"), "")

    private var index: Map<String, File> = emptyMap()
    private var indexedAt = 0L

    @Synchronized
    private fun indexed(): Map<String, File> {
        val now = System.currentTimeMillis()
        if (now - indexedAt > 3000) {
            index = list().groupBy { key(it.nameWithoutExtension) }.mapValues { it.value.first() }
            indexedAt = now
        }
        return index
    }

    private fun unpackDropped() {
        val dir = dir()
        dir.listFiles { f -> f.isFile && f.extension.equals("zip", true) }?.forEach { zip ->
            runCatching {
                extract(zip.inputStream(), File(dir, zip.nameWithoutExtension))
                zip.renameTo(File(dir, "${zip.name}.imported"))
            }
        }
    }

    /** Unpacks the images of a zip into [target], keeping its folders. A zip holding one folder is unpacked from it. */
    private fun extract(input: java.io.InputStream, target: File): Int {
        val images = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
                val base = path.lastOrNull() ?: continue
                if (entry.isDirectory || path.any { it.startsWith(".") || it == "__MACOSX" } || base.substringAfterLast('.', "").lowercase() !in IMAGE) continue
                images += path.joinToString("/") to zip.readBytes()
            }
        }
        val top = images.map { it.first.substringBefore('/', "") }.distinct()
        val strip = top.size == 1 && top[0].isNotEmpty()
        images.forEach { (path, bytes) ->
            val out = File(target, if (strip) path.substringAfter('/') else path)
            out.parentFile?.mkdirs()
            out.writeBytes(bytes)
        }
        return images.size
    }

    fun file(ref: String): File? {
        if (ref.isEmpty()) return null
        val direct = File(ref)
        if (direct.isAbsolute) return direct.takeIf { it.isFile }
        // Buttons remember an icon by its name only: found in any folder.
        val name = ref.substringAfterLast('/')
        return indexed()[key(name.substringBeforeLast('.').ifEmpty { name })]
    }

    fun has(ref: String): Boolean = file(ref) != null

    /** The picture for a button, which is hardly ever wider than this on a screen. */
    fun decode(ref: String): Bitmap? = file(ref)?.let { com.wanderstest3.pojarush.Pictures.decode(it, 384) }

    /** The images [layout]'s buttons and sticks show, each once. */
    fun used(layout: ControlLayout): List<File> =
        (layout.buttons.mapNotNull { it.style } + layout.sticks.mapNotNull { it.style })
            .flatMap { listOf(it.image, it.imagePressed) }
            .filter { it.isNotEmpty() }
            .mapNotNull { file(it) }
            .distinctBy { it.absolutePath }

    /** Zips [images] into [uri]. */
    fun export(context: Context, images: List<File>, uri: Uri): Int {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IllegalArgumentException("Cannot write the file")
        out.use { pack(it, images) }
        return images.size
    }

    fun zipped(images: List<File>): ByteArray = java.io.ByteArrayOutputStream().also { pack(it, images) }.toByteArray()

    /** A layout and, in a .zip of their own beside it, its icons. */
    fun exportWithLayout(out: java.io.OutputStream, layoutName: String, layout: String, images: List<File>) {
        java.util.zip.ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry(layoutName))
            zip.write(layout.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            if (images.isEmpty()) return
            zip.putNextEntry(java.util.zip.ZipEntry("images.zip"))
            pack(zip, images)
            zip.closeEntry()
        }
    }

    /** Writes a .zip of [images] to [out], left open: each in its folder under [dir], an image
     * from elsewhere at the top. */
    private fun pack(out: java.io.OutputStream, images: List<File>) {
        val root = dir().canonicalFile
        val names = HashSet<String>()
        val zip = java.util.zip.ZipOutputStream(out)
        images.forEach { f ->
            val c = f.canonicalFile
            var path = if (c.path.startsWith(root.path + File.separator)) c.relativeTo(root).invariantSeparatorsPath else c.name
            var n = 2
            while (!names.add(path)) path = path.substringBeforeLast('.') + "_" + n++ + "." + path.substringAfterLast('.')
            zip.putNextEntry(java.util.zip.ZipEntry(path))
            c.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
        zip.finish()
    }

    /** What a shared layout .zip holds: the layout (its first .json) and the pictures, loose or in
     * a .zip beside it, by their path. */
    class LayoutZip(val json: String?, val images: List<Pair<String, ByteArray>>)

    internal fun readLayoutZip(input: java.io.InputStream): LayoutZip {
        var json: String? = null
        val images = ArrayList<Pair<String, ByteArray>>()
        fun read(input: java.io.InputStream, nested: Boolean) {
            val zip = ZipInputStream(input)
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
                val base = path.lastOrNull() ?: continue
                if (entry.isDirectory || path.any { it.startsWith(".") || it == "__MACOSX" }) continue
                val ext = base.substringAfterLast('.', "").lowercase()
                when {
                    ext == "json" && !nested && json == null -> json = String(zip.readBytes(), Charsets.UTF_8)
                    ext == "zip" && !nested -> read(zip, true)
                    ext in IMAGE -> images += path.dropWhile { it.equals("images", true) }.joinToString("/").ifEmpty { base } to zip.readBytes()
                }
            }
        }
        input.use { read(it.buffered(), false) }
        return LayoutZip(json, images)
    }

    /** A layout .zip's pictures into the HUD images folder, and its layout's text; null without a
     * .json in it. A picture already there stays as it is. */
    fun importLayoutZip(bytes: ByteArray): String? {
        val zip = readLayoutZip(bytes.inputStream())
        val target = dir()
        zip.images.forEach { (path, data) ->
            val out = File(target, path)
            if (!out.isFile) {
                out.parentFile?.mkdirs()
                out.writeBytes(data)
            }
        }
        if (zip.images.isNotEmpty()) synchronized(this) { indexedAt = 0L }
        return zip.json
    }

    fun import(context: Context, uri: Uri): Int {
        val resolver = context.contentResolver
        val type = resolver.getType(uri).orEmpty()
        val name = runCatching {
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty().substringAfterLast('/')
        val dir = dir()
        if (type.contains("zip") || name.endsWith(".zip", true)) {
            val folder = name.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "icons" }
            val count = resolver.openInputStream(uri)?.use { extract(it, File(dir, folder)) }
                ?: throw IllegalArgumentException("Empty file")
            if (count == 0) throw IllegalArgumentException("No images in the zip")
            return count
        }
        val ext = when {
            type.contains("png") -> "png"
            type.contains("webp") -> "webp"
            type.contains("gif") -> "gif"
            type.contains("jpeg") || type.contains("jpg") -> "jpg"
            else -> name.substringAfterLast('.', "png").lowercase().take(4)
        }
        val base = name.substringBeforeLast('.').ifBlank { "image" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        var target = File(dir, "$base.$ext")
        var n = 2
        while (target.exists()) target = File(dir, "${base}_${n++}.$ext")
        resolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } }
            ?: throw IllegalArgumentException("Empty file")
        return 1
    }
}
