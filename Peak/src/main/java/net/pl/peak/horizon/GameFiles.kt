package net.pl.peak.horizon

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import org.json.JSONArray

enum class PackKind { MOD, RESOURCE, SHADER }

data class PackEntry(
    val file: File,
    val name: String,
    val id: String?,
    val enabled: Boolean?,
    val info: ModInfo? = null,
)

/** The mod picked is source code for the game itself (`.hnmod`, or a native `.hmod`), or was
 * compiled for an older one: only the version compiled for this Pojarush runs. */
class NeedsCompiling(val info: ModInfo) : IOException("${info.name} ${info.version}")

object GameFiles {
    fun dir(kind: PackKind): File = when (kind) {
        PackKind.MOD -> HorizonManager.modsDir
        PackKind.RESOURCE -> HorizonManager.resourcePacksDir
        PackKind.SHADER -> HorizonManager.shaderPacksDir
    }

    fun extensions(kind: PackKind): List<String> = when (kind) {
        PackKind.MOD -> listOf("hmod")
        PackKind.RESOURCE -> listOf("zip")
        PackKind.SHADER -> listOf("hshader", "zip")
    }

    fun list(kind: PackKind): List<PackEntry> {
        if (kind != PackKind.MOD) repairLegacyPackNames(kind)
        val files = dir(kind).listFiles().orEmpty()
            .filter { !it.name.startsWith(".") && (it.isDirectory || extensions(kind).contains(it.extension.lowercase())) }
            .sortedBy { it.name.lowercase() }
        val enabled = if (kind == PackKind.MOD) readEnabled() else emptyMap()
        val packs = if (kind == PackKind.RESOURCE) readPackSelection() else emptyList()
        val shader = if (kind == PackKind.SHADER) selectedShader() else ""
        return files.map { f ->
            when (kind) {
                PackKind.MOD -> {
                    val info = ModPackage.read(f)
                    if (info?.kind == ModKind.READY && info.id !in enabled) setModEnabled(info.id, true)
                    // The game would spend a while compiling it and then refuse it.
                    if (info?.kind == ModKind.OUTDATED && enabled[info.id] != false) setModEnabled(info.id, false)
                    PackEntry(f, info?.name ?: f.nameWithoutExtension, info?.id, info?.takeIf { it.kind == ModKind.READY }?.let { enabled[it.id] ?: true }, info)
                }
                PackKind.RESOURCE -> PackEntry(f, f.nameWithoutExtension.ifEmpty { f.name }, packId(f), packId(f) in packs)
                PackKind.SHADER -> {
                    val key = PackArchives.shaderKey(f)
                    PackEntry(f, f.nameWithoutExtension.ifEmpty { f.name }, key, key == shader || f.name == shader)
                }
            }
        }
    }

    private fun packId(file: File) = "file/${file.name}"

    private val optionsFile: File get() = File(HorizonManager.gameDir, "options.txt")

    private fun readList(key: String): List<String> {
        val line = optionsFile.takeIf { it.isFile }?.readLines()?.firstOrNull { it.startsWith("$key:") } ?: return emptyList()
        return runCatching {
            val a = JSONArray(line.substringAfter(':'))
            (0 until a.length()).map { a.getString(it) }
        }.getOrDefault(emptyList())
    }

    private fun writeLists(values: Map<String, List<String>>) {
        val lines = if (optionsFile.isFile) optionsFile.readLines().toMutableList() else mutableListOf()
        for ((key, list) in values) {
            val line = "$key:" + list.joinToString(",", "[", "]") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
            val index = lines.indexOfFirst { it.startsWith("$key:") }
            if (index >= 0) lines[index] = line else lines += line
        }
        optionsFile.parentFile?.mkdirs()
        optionsFile.writeText(lines.joinToString("\n") + "\n")
    }

    private fun readPackSelection(): List<String> = readList("resourcePacks")

    fun setPackEnabled(file: File, on: Boolean) {
        val id = packId(file)
        val selected = readPackSelection().filter { it != id }.toMutableList()
        if ("vanilla" !in selected) selected.add(0, "vanilla")
        if (on) selected += id
        val incompatible = readList("incompatibleResourcePacks").filter { it != id }.toMutableList()
        if (on) incompatible += id
        writeLists(mapOf("resourcePacks" to selected, "incompatibleResourcePacks" to incompatible))
    }

    fun setEnabled(kind: PackKind, entry: PackEntry, on: Boolean) {
        when (kind) {
            PackKind.MOD -> entry.id?.let { setModEnabled(it, on) }
            PackKind.RESOURCE -> setPackEnabled(entry.file, on)
            PackKind.SHADER -> setShaderEnabled(entry.file, on)
        }
    }

    private val graphicsFile: File get() = File(HorizonManager.gameDir, "horizon-graphics.txt")

    private fun selectedShader(): String = graphicsFile.takeIf { it.isFile }?.readLines()
        ?.lastOrNull { it.startsWith("pickedShaderPack:") }?.substringAfter(':').orEmpty()

    private fun setShaderEnabled(file: File, on: Boolean) {
        val key = PackArchives.shaderKey(file)
        require(key.none { it == '\r' || it == '\n' }) { "Invalid shader filename" }
        val selected = selectedShader()
        if (!on && selected != key && selected != file.name) return
        val kept = graphicsFile.takeIf { it.isFile }?.readLines().orEmpty()
            .filterNot { it.substringBefore(':').trim() == "pickedShaderPack" }
        graphicsFile.parentFile?.mkdirs()
        graphicsFile.writeText((kept + "pickedShaderPack:${if (on) key else ""}").joinToString("\n", postfix = "\n"))
    }

    private fun readEnabled(): Map<String, Boolean> {
        val file = HorizonManager.modsFile
        if (!file.isFile) return emptyMap()
        return runCatching {
            file.readLines().mapNotNull { line ->
                val trimmed = line.trim()
                if (!trimmed.startsWith("mod.")) return@mapNotNull null
                val body = trimmed.removePrefix("mod.")
                val colon = body.lastIndexOf(':')
                if (colon <= 0) return@mapNotNull null
                body.substring(0, colon) to (body.substring(colon + 1).trim() == "true")
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    fun setModEnabled(id: String, on: Boolean) {
        val file = HorizonManager.modsFile
        file.parentFile?.mkdirs()
        val prefix = "mod.$id:"
        val lines = if (file.isFile) file.readLines().toMutableList() else mutableListOf()
        val index = lines.indexOfFirst { it.trim().startsWith(prefix) }
        val line = "$prefix$on"
        if (index >= 0) lines[index] = line else lines += line
        file.writeText(lines.joinToString("\n") + "\n")
    }

    private fun displayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }

    fun import(context: Context, kind: PackKind, uri: Uri): PackEntry =
        install(kind, displayName(context, uri)) { out ->
            context.contentResolver.openInputStream(uri)?.use { input -> input.copyTo(out) }
                ?: throw IOException("Empty file")
        }

    /** The file name a download keeps: its own, decoded, with only what Android cannot store replaced. */
    fun safeName(raw: String): String = PackArchives.safeName(raw)

    /** Repair legacy truncated ZIP names before either launcher or game scans the directory. */
    fun repairLegacyPackNames(kind: PackKind) {
        if (kind == PackKind.MOD) return
        dir(kind).listFiles().orEmpty().forEach { old ->
            val selected = kind == PackKind.RESOURCE && packId(old) in readPackSelection()
            val shaderSelected = kind == PackKind.SHADER && selectedShader() == old.name
            val repaired = PackArchives.repairFilename(kind, old) ?: return@forEach
            InstalledModrinth.relocate(old.name, repaired.name)
            if (shaderSelected) setShaderEnabled(repaired, true)
            if (kind == PackKind.RESOURCE && selected) {
                setPackEnabled(old, false)
                setPackEnabled(repaired, true)
            }
        }
    }

    fun install(kind: PackKind, raw: String, write: (java.io.OutputStream) -> Unit): PackEntry {
        val ext = raw.substringAfterLast('.', "").lowercase()
        if (kind == PackKind.MOD && ext == "jar") {
            throw IOException("Fabric and NeoForge .jar mods do not run in Horizon; use a Horizon .hmod file")
        }
        if (ext !in extensions(kind) && !(kind == PackKind.MOD && ext == "hnmod")) throw IOException("Expected: " + extensions(kind).joinToString(", ") { ".$it" })
        val safe = safeName(raw)
        val target = dir(kind).apply { mkdirs() }.let { d ->
            var f = File(d, safe)
            var n = 2
            while (f.exists()) f = File(d, "${safe.substringBeforeLast('.')} ($n).${ext}").also { n++ }
            f
        }
        val temp = File(target.parentFile, target.name + ".part")
        try {
            temp.outputStream().use { write(it) }
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
        val nested = try {
            validate(kind, temp)
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
        val same = File(target.parentFile, safe).takeIf { it != target && it.isFile && sameBytes(it, temp) }
        if (same != null) {
            temp.delete()
            if (kind == PackKind.RESOURCE) setPackEnabled(same, true)
            return list(kind).firstOrNull { it.file == same } ?: PackEntry(same, same.nameWithoutExtension, null, null)
        }
        if (nested != null) {
            val folder = File(target.parentFile, target.name.substringBeforeLast('.'))
            try {
                extractFolder(temp, nested, folder)
            } finally {
                temp.delete()
            }
            if (kind != PackKind.RESOURCE) return PackEntry(folder, folder.name, null, null)
            setPackEnabled(folder, true)
            return PackEntry(folder, folder.name, packId(folder), true)
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        if (kind == PackKind.RESOURCE) {
            setPackEnabled(target, true)
            return PackEntry(target, target.nameWithoutExtension, packId(target), true)
        }
        val info = if (kind == PackKind.MOD) ModPackage.read(target) else null
        if (info != null) {
            // The same mod under another file name would load twice.
            list(PackKind.MOD).filter { it.id == info.id && it.file != target }.forEach { it.file.deleteRecursively() }
            setModEnabled(info.id, true)
        }
        return PackEntry(target, info?.name ?: target.nameWithoutExtension, info?.id, info?.let { true }, info)
    }

    private fun sameBytes(a: File, b: File): Boolean {
        if (a.length() != b.length()) return false
        a.inputStream().buffered().use { x ->
            b.inputStream().buffered().use { y ->
                val bx = ByteArray(64 * 1024)
                val by = ByteArray(64 * 1024)
                while (true) {
                    val n = x.readNBytesCompat(bx)
                    val m = y.readNBytesCompat(by)
                    if (n != m) return false
                    if (n <= 0) return true
                    for (i in 0 until n) if (bx[i] != by[i]) return false
                }
            }
        }
    }

    private fun java.io.InputStream.readNBytesCompat(buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = read(buf, total, buf.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun validate(kind: PackKind, file: File): String? {
        if (kind == PackKind.MOD) {
            val info = ModPackage.read(file) ?: throw IOException("horizon-mod.toml is missing or broken")
            if (info.kind != ModKind.READY) throw NeedsCompiling(info)
            return null
        }
        val layout = PackArchives.inspect(kind, file)
        // Root native shaders in a ZIP otherwise get mistaken for classic GLSL by the engine.
        // Install as a folder: its manifest remains authoritative, regardless of input extension.
        return layout.prefix.takeIf { it.isNotEmpty() || layout.nativeShader }
    }

    private fun extractFolder(zipFile: File, prefix: String, out: File) = PackArchives.extract(zipFile, prefix, out)

    fun delete(kind: PackKind, entry: PackEntry) {
        if (kind == PackKind.MOD && entry.id != null) removeModLine(entry.id)
        if (kind == PackKind.RESOURCE) setPackEnabled(entry.file, false)
        if (kind == PackKind.SHADER) setShaderEnabled(entry.file, false)
        if (entry.file.isDirectory) entry.file.deleteRecursively() else entry.file.delete()
    }

    private fun removeModLine(id: String) {
        val file = HorizonManager.modsFile
        if (!file.isFile) return
        val prefix = "mod.$id:"
        runCatching { file.writeText(file.readLines().filterNot { it.trim().startsWith(prefix) }.joinToString("\n") + "\n") }
    }
}
