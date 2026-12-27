package net.pl.peak.horizon

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import org.json.JSONObject
import org.json.JSONTokener

/** Archive layout and filenames shared by downloads, imports and legacy repair. No Android IO. */
internal object PackArchives {
    data class Layout(val prefix: String, val nativeShader: Boolean = false)
    private const val MAX_METADATA = 1024 * 1024

    fun safeName(raw: String): String {
        val decoded = if (Regex("%[0-9A-Fa-f]{2}").containsMatchIn(raw)) {
            runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)
        } else raw
        val clean = decoded.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimStart('.')
        val dot = clean.lastIndexOf('.')
        val suffix = if (dot > 0 && clean.length - dot in 2..10) clean.substring(dot).lowercase() else ""
        val stem = if (suffix.isEmpty()) clean else clean.substring(0, dot)
        return stem.ifBlank { "pack" }.take(96 - suffix.length) + suffix
    }

    fun inspect(kind: PackKind, file: File): Layout {
        require(kind != PackKind.MOD)
        ZipFile(file).use { zip ->
            val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
            val names = entries.map { it.name }
            val roots = when (kind) {
                PackKind.RESOURCE -> names.filter { it == "pack.mcmeta" || it.endsWith("/pack.mcmeta") }
                    .map { it.removeSuffix("pack.mcmeta") }
                PackKind.SHADER -> names.mapNotNull { name ->
                    when {
                        name == "horizon-shaders.toml" || name.endsWith("/horizon-shaders.toml") -> name.removeSuffix("horizon-shaders.toml")
                        name.startsWith("shaders/") -> ""
                        "/shaders/" in name -> name.substringBefore("/shaders/") + "/"
                        else -> null
                    }
                }
                else -> emptyList()
            }.filterNot { it.startsWith("__MACOSX/") }.distinct()
            // The actual root wins over optional examples embedded in a valid pack.
            val prefix = if ("" in roots) "" else roots.singleOrNull()
                ?: throw IOException(if (kind == PackKind.RESOURCE) "Expected one pack.mcmeta pack root" else "Expected one shaders/ or horizon-shaders.toml pack root")
            if (kind == PackKind.RESOURCE) {
                val entry = zip.getEntry(prefix + "pack.mcmeta") ?: throw IOException("Missing pack.mcmeta")
                val text = zip.getInputStream(entry).use { it.readBytesBounded(MAX_METADATA) }.toString(Charsets.UTF_8).removePrefix("\uFEFF")
                val pack = runCatching { (JSONTokener(text).nextValue() as? JSONObject)?.optJSONObject("pack") }.getOrNull()
                if (pack == null || !pack.has("description") || pack.isNull("description")) {
                    throw IOException("pack.mcmeta needs a pack section and description; the game cannot discover this pack")
                }
            }
            return Layout(prefix, kind == PackKind.SHADER && prefix + "horizon-shaders.toml" in names)
        }
    }

    private fun java.io.InputStream.readBytesBounded(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            if (out.size() + n > limit) throw IOException("Pack metadata is too large")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    /** Repairs old truncated names and root native shaders mislabeled as classic ZIPs. */
    fun repairFilename(kind: PackKind, file: File): File? {
        if (!file.isFile || file.name.startsWith('.') || file.extension == "part") return null
        val truncated = file.name.length == 96 && file.extension.lowercase() !in GameFiles.extensions(kind)
        val nativeZip = kind == PackKind.SHADER && file.extension.equals("zip", true)
        if (!truncated && !nativeZip) return null
        val layout = runCatching { inspect(kind, file) }.getOrNull() ?: return null
        if (!truncated && !(layout.nativeShader && layout.prefix.isEmpty())) return null
        val extension = if (layout.nativeShader && layout.prefix.isEmpty()) ".hshader" else ".zip"
        val name = if (truncated) file.name + extension else file.nameWithoutExtension + extension
        val target = File(file.parentFile, safeName(name))
        if (target.exists() || target == file || !file.renameTo(target)) return null
        return target
    }

    /** Native shaders use manifest identity; classic packs use their filename. */
    fun shaderKey(file: File): String {
        val text = runCatching {
            if (file.isDirectory) {
                File(file, "horizon-shaders.toml").inputStream().use { it.readBytesBounded(MAX_METADATA) }
            } else {
                ZipFile(file).use { zip ->
                    zip.getInputStream(zip.getEntry("horizon-shaders.toml") ?: return@use null).use { it.readBytesBounded(MAX_METADATA) }
                }
            }
        }.getOrNull()?.toString(Charsets.UTF_8)
        val id = text?.let { runCatching { Toml.parse(it)["id"] as? String }.getOrNull() }
        return if (id != null && Regex("[A-Za-z0-9_.-]+").matches(id)) "horizon:$id" else file.name
    }

    /** Strip a single unambiguous wrapper of any depth, with traversal checks and cleanup. */
    fun extract(zipFile: File, prefix: String, out: File) {
        if (out.exists()) throw IOException("${out.name} already exists")
        val root = out.canonicalFile
        var total = 0L
        try {
            root.mkdirs()
            ZipFile(zipFile).use { zip ->
                var count = 0
                for (e in zip.entries()) {
                    if (!e.name.startsWith(prefix) || e.name == prefix) continue
                    if (++count > 100_000) throw IOException("Too many files in pack")
                    val dest = File(root, e.name.removePrefix(prefix)).canonicalFile
                    if (!dest.path.startsWith(root.path + File.separator)) throw IOException("Bad path in zip: ${e.name}")
                    if (e.isDirectory) dest.mkdirs() else {
                        dest.parentFile?.mkdirs()
                        zip.getInputStream(e).use { input -> dest.outputStream().use { output ->
                            val buffer = ByteArray(65536)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                total += n
                                if (total > 2L * 1024 * 1024 * 1024) throw IOException("Expanded pack exceeds 2 GiB")
                                output.write(buffer, 0, n)
                            }
                        } }
                    }
                }
            }
        } catch (e: Exception) {
            root.deleteRecursively()
            throw e
        }
    }
}
