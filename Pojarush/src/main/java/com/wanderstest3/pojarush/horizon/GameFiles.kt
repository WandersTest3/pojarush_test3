package com.wanderstest3.pojarush.horizon

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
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

/** The packs and mods of each Minecraft in Rust. */
object GameFiles {
    fun dir(kind: PackKind, of: RustVersion = HorizonManager.version): File = when (kind) {
        PackKind.MOD -> of.modsDir
        PackKind.RESOURCE -> File(of.gameDir, "resourcepacks")
        PackKind.SHADER -> File(of.gameDir, "shaderpacks")
    }

    fun extensions(kind: PackKind): List<String> = when (kind) {
        PackKind.MOD -> listOf("hmod")
        PackKind.RESOURCE -> listOf("zip")
        PackKind.SHADER -> listOf("hshader", "zip")
    }

    fun list(kind: PackKind, of: RustVersion = HorizonManager.version): List<PackEntry> {
        val files = dir(kind, of).listFiles().orEmpty()
            .filter { !it.name.startsWith(".") && (it.isDirectory || extensions(kind).contains(it.extension.lowercase()) || kind == PackKind.MOD && it.extension.equals("hnmod", true)) }
            .filterNot { kind == PackKind.MOD && isCompiled(it, of) }
            .sortedBy { it.name.lowercase() }
        val enabled = if (kind == PackKind.MOD) readEnabled(of) else emptyMap()
        val packs = if (kind == PackKind.RESOURCE) readPackSelection(of) else emptyList()
        return files.map { f ->
            when (kind) {
                PackKind.MOD -> {
                    val info = ModPackage.read(f)
                    if (info?.kind == ModKind.READY && info.id !in enabled) setModEnabled(info.id, true, of)
                    // The game would spend a while compiling it and then refuse it.
                    if (info?.kind == ModKind.OUTDATED && enabled[info.id] != false) setModEnabled(info.id, false, of)
                    PackEntry(f, info?.name ?: f.nameWithoutExtension, info?.id, info?.takeIf { it.kind == ModKind.READY }?.let { enabled[it.id] ?: true }, info)
                }
                PackKind.RESOURCE -> PackEntry(f, f.nameWithoutExtension.ifEmpty { f.name }, packId(f), packId(f) in packs)
                PackKind.SHADER -> PackEntry(f, f.nameWithoutExtension.ifEmpty { f.name }, null, null)
            }
        }
    }

    /** Whether [file] is a mod's source and the mod compiled from it is here as well. */
    private fun isCompiled(file: File, of: RustVersion): Boolean {
        val source = ModPackage.read(file)?.takeIf { it.kind == ModKind.NATIVE } ?: return false
        return of.modsDir.listFiles { f -> f != file && f.extension.equals("hmod", true) }.orEmpty().any { f ->
            ModPackage.read(f)?.let { it.kind == ModKind.READY && it.id == source.id && ModVersions.compare(it.version, source.version) >= 0 } == true
        }
    }

    /** The mods here that are only source code: those this phone can compile, and old ones, which only run from
     * their version of now. */
    fun toCompile(of: RustVersion = HorizonManager.version): List<PackEntry> {
        val compiles = ModCompiler.supported && of == RustVersion.newest
        return list(PackKind.MOD, of).filter { it.file.isFile && (it.info?.kind == ModKind.LEGACY || compiles && it.info?.kind == ModKind.NATIVE) }
    }

    private fun packId(file: File) = "file/${file.name}"

    private fun optionsFile(of: RustVersion): File = File(of.gameDir, "options.txt")

    private fun readList(key: String, of: RustVersion): List<String> {
        val line = optionsFile(of).takeIf { it.isFile }?.readLines()?.firstOrNull { it.startsWith("$key:") } ?: return emptyList()
        return runCatching {
            val a = JSONArray(line.substringAfter(':'))
            (0 until a.length()).map { a.getString(it) }
        }.getOrDefault(emptyList())
    }

    private fun writeLists(values: Map<String, List<String>>, of: RustVersion) {
        val optionsFile = optionsFile(of)
        val lines = if (optionsFile.isFile) optionsFile.readLines().toMutableList() else mutableListOf()
        for ((key, list) in values) {
            val line = "$key:" + list.joinToString(",", "[", "]") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
            val index = lines.indexOfFirst { it.startsWith("$key:") }
            if (index >= 0) lines[index] = line else lines += line
        }
        optionsFile.parentFile?.mkdirs()
        optionsFile.writeText(lines.joinToString("\n") + "\n")
    }

    private fun readPackSelection(of: RustVersion): List<String> = readList("resourcePacks", of)

    /** The resource packs in use, as one text. */
    fun chosenPacks(): String = readPackSelection(HorizonManager.version).joinToString("\n")

    /** The Iris shader pack in use is no longer: the game keeps its name in a file of its own. */
    fun turnOffShaderPack() {
        val file = File(HorizonManager.gameDir, "horizon-graphics.txt")
        if (file.isFile) file.writeText(file.readLines().joinToString("\n", postfix = "\n") { if (it.startsWith("pickedShaderPack:")) "pickedShaderPack:" else it })
    }

    fun setPackEnabled(file: File, on: Boolean, of: RustVersion) {
        val id = packId(file)
        val selected = readPackSelection(of).filter { it != id }.toMutableList()
        if ("vanilla" !in selected) selected.add(0, "vanilla")
        if (on) selected += id
        val incompatible = readList("incompatibleResourcePacks", of).filter { it != id }.toMutableList()
        if (on) incompatible += id
        writeLists(mapOf("resourcePacks" to selected, "incompatibleResourcePacks" to incompatible), of)
    }

    fun setEnabled(kind: PackKind, entry: PackEntry, on: Boolean, of: RustVersion = HorizonManager.version) {
        when (kind) {
            PackKind.MOD -> entry.id?.let { setModEnabled(it, on, of) }
            PackKind.RESOURCE -> setPackEnabled(entry.file, on, of)
            PackKind.SHADER -> {}
        }
    }

    private fun readEnabled(of: RustVersion): Map<String, Boolean> {
        val file = of.modsFile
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

    fun setModEnabled(id: String, on: Boolean, of: RustVersion = HorizonManager.version) {
        val file = of.modsFile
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

    fun import(context: Context, kind: PackKind, uri: Uri, of: RustVersion = HorizonManager.version): PackEntry =
        install(kind, displayName(context, uri), of) { out ->
            context.contentResolver.openInputStream(uri)?.use { input -> input.copyTo(out) }
                ?: throw IOException("Empty file")
        }

    /** The file name a download keeps: its own, decoded, with only what Android cannot store replaced. */
    fun safeName(raw: String): String {
        val decoded = if (Regex("%[0-9A-Fa-f]{2}").containsMatchIn(raw)) {
            runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)
        } else {
            raw
        }
        return decoded.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(96)
    }

    fun install(kind: PackKind, raw: String, of: RustVersion = HorizonManager.version, write: (java.io.OutputStream) -> Unit): PackEntry {
        val ext = raw.substringAfterLast('.', "").lowercase()
        if (kind == PackKind.MOD && ext == "jar") {
            throw IOException("Fabric and NeoForge .jar mods do not run in Horizon; use a Horizon .hmod file")
        }
        if (ext !in extensions(kind) && !(kind == PackKind.MOD && ext == "hnmod")) throw IOException("Expected: " + extensions(kind).joinToString(", ") { ".$it" })
        val safe = safeName(raw)
        val target = dir(kind, of).apply { mkdirs() }.let { d ->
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
            return list(kind, of).firstOrNull { it.file == same } ?: PackEntry(same, same.nameWithoutExtension, null, null)
        }
        if (nested != null) {
            val folder = File(target.parentFile, target.name.substringBeforeLast('.'))
            try {
                extractFolder(temp, nested, folder)
            } finally {
                temp.delete()
            }
            if (kind != PackKind.RESOURCE) return PackEntry(folder, folder.name, null, null)
            setPackEnabled(folder, true, of)
            return PackEntry(folder, folder.name, packId(folder), true)
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        if (kind == PackKind.RESOURCE) {
            setPackEnabled(target, true, of)
            return PackEntry(target, target.nameWithoutExtension, packId(target), true)
        }
        val info = if (kind == PackKind.MOD) ModPackage.read(target) else null
        if (info != null) {
            // The same mod under another file name would load twice.
            list(PackKind.MOD, of).filter { it.id == info.id && it.file != target }.forEach { it.file.deleteRecursively() }
            setModEnabled(info.id, true, of)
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
        val zip = runCatching { ZipFile(file) }.getOrElse { throw IOException("Not a valid zip file") }
        zip.use {
            when (kind) {
                PackKind.MOD -> {
                    val info = ModPackage.read(file) ?: throw IOException("horizon-mod.toml is missing or broken")
                    if (info.kind != ModKind.READY) throw NeedsCompiling(info)
                }
                PackKind.RESOURCE -> if (it.getEntry("pack.mcmeta") == null) {
                    val inner = it.entries().asSequence().map { e -> e.name }
                        .filter { n -> n.endsWith("/pack.mcmeta") && n.count { c -> c == '/' } == 1 }
                        .toList()
                    if (inner.size != 1) throw IOException("pack.mcmeta is missing at the root of the zip")
                    return inner[0].substringBefore('/') + "/"
                }
                PackKind.SHADER -> {
                    val names = it.entries().asSequence().map { e -> e.name }.toList()
                    if (names.any { n -> n == "horizon-shaders.toml" || n.startsWith("shaders/") }) return null
                    val inner = names
                        .filter { n -> n.count { c -> c == '/' } >= 1 }
                        .map { n -> n.substringBefore('/') }
                        .distinct()
                        .filter { d -> names.any { n -> n == "$d/horizon-shaders.toml" || n.startsWith("$d/shaders/") } }
                    if (inner.size != 1) throw IOException("shaders/ is missing at the root of the zip")
                    return inner[0] + "/"
                }
            }
        }
        return null
    }

    private fun extractFolder(zipFile: File, prefix: String, out: File) {
        if (out.exists()) throw IOException("${out.name} already exists")
        val root = out.canonicalFile
        ZipFile(zipFile).use { zip ->
            for (e in zip.entries()) {
                if (!e.name.startsWith(prefix) || e.name == prefix) continue
                val dest = File(root, e.name.removePrefix(prefix)).canonicalFile
                if (!dest.path.startsWith(root.path + File.separator)) throw IOException("Bad path in zip: ${e.name}")
                if (e.isDirectory) dest.mkdirs() else {
                    dest.parentFile?.mkdirs()
                    zip.getInputStream(e).use { input -> dest.outputStream().use { input.copyTo(it) } }
                }
            }
        }
    }

    fun delete(kind: PackKind, entry: PackEntry, of: RustVersion = HorizonManager.version) {
        if (kind == PackKind.MOD && entry.id != null) removeModLine(entry.id, of)
        if (kind == PackKind.RESOURCE) setPackEnabled(entry.file, false, of)
        if (entry.file.isDirectory) entry.file.deleteRecursively() else entry.file.delete()
    }

    private fun removeModLine(id: String, of: RustVersion) {
        val file = of.modsFile
        if (!file.isFile) return
        val prefix = "mod.$id:"
        runCatching { file.writeText(file.readLines().filterNot { it.trim().startsWith(prefix) }.joinToString("\n") + "\n") }
    }
}
