package com.wanderstest3.pojarush.horizon

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import org.json.JSONObject

/** What runs inside a mod. */
enum class ModKind {
    /** Blocks, items, data and assets, or a WebAssembly mod: the game runs it as it is. */
    READY,

    /** Rust source written for the game's own code (`[native]`): it has to be compiled first. */
    NATIVE,

    /** The old native format (`.hnmod`, `horizon-native.json`), which no game reads any more. */
    LEGACY,

    /** A WebAssembly mod of an older mod API, which this game refuses: it has to be compiled again. */
    OUTDATED,
}

data class ModDependency(val id: String, val version: String, val optional: Boolean, val url: String)

data class ModInfo(
    val id: String,
    val name: String,
    val version: String,
    val kind: ModKind,
    val description: String = "",
    val authors: List<String> = emptyList(),
    val side: String = "",
    val api: String = "",
    val capabilities: List<String> = emptyList(),
    val links: List<Pair<String, String>> = emptyList(),
    val icon: String? = null,
    val minecraft: String = "",
    val license: String = "",
    val dependencies: List<ModDependency> = emptyList(),
)

/** Reads mod files (`.hmod`, `.hnmod`) and folders. */
object ModPackage {
    private const val MANIFEST = "horizon-mod.toml"
    private const val OLD_MANIFEST = "horizon-native.json"
    private const val MANIFEST_LIMIT = 1024 * 1024L
    private val ID = Regex("[a-z0-9_]{1,64}")

    private data class Stamp(val size: Long, val time: Long, val info: ModInfo?)

    private val known = ConcurrentHashMap<String, Stamp>()

    /** The SHA-256 of the files known to be [ModKind.OUTDATED]. */
    internal var outdated: () -> Set<String> = { HorizonManager.outdatedMods }

    /** What [file] says it is, or null when it isn't a mod. Read again only when it changes. */
    fun read(file: File): ModInfo? {
        val manifest = if (file.isDirectory) File(file, MANIFEST) else file
        known[file.path]?.let { if (it.size == manifest.length() && it.time == manifest.lastModified()) return it.info }
        val info = runCatching { load(file) }.getOrNull()
        known[file.path] = Stamp(manifest.length(), manifest.lastModified(), info)
        return info
    }

    private fun load(file: File): ModInfo? {
        if (file.isDirectory) return File(file, MANIFEST).takeIf { it.isFile }?.let { parse(it.readText(), file.name) }
        ZipFile(file).use { zip ->
            fun text(name: String): String? = zip.getEntry(name)?.takeIf { it.size in 0..MANIFEST_LIMIT }
                ?.let { zip.getInputStream(it).bufferedReader().use { r -> r.readText() } }
            text(MANIFEST)?.let {
                val info = parse(it, file.nameWithoutExtension)
                val code = zip.getEntry("mod.wasm") != null
                return if (code && outdated().let { all -> all.isNotEmpty() && sha256(file) in all }) info?.copy(kind = ModKind.OUTDATED) else info
            }
            return text(OLD_MANIFEST)?.let { old(it) }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun old(text: String): ModInfo? {
        val json = JSONObject(text)
        val id = json.optString("id").takeIf { ID.matches(it) } ?: return null
        return ModInfo(id, json.optString("name").ifEmpty { id }, json.optString("version"), ModKind.LEGACY)
    }

    fun parse(text: String, fallback: String): ModInfo? {
        val t = Toml.parse(text)
        fun string(key: String) = (t[key] as? String).orEmpty()
        val id = string("id").takeIf { ID.matches(it) } ?: return null
        val native = t["native"] is Map<*, *> && t["wasm"] !is Map<*, *>
        val links = listOf("homepage", "sources", "issues", "license_url").mapNotNull { key ->
            string(key).takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { key to it }
        }
        val dependencies = Toml.table(t["dependencies"]).mapNotNull { (key, value) ->
            val table = Toml.table(value)
            if (table["side"] == "server") return@mapNotNull null
            ModDependency(
                id = key,
                version = value as? String ?: (table["version"] as? String).orEmpty().ifEmpty { "*" },
                optional = table["optional"] == true,
                url = (table["url"] as? String).orEmpty(),
            )
        }
        return ModInfo(
            id = id,
            name = string("name").ifEmpty { fallback },
            version = string("version"),
            kind = if (native) ModKind.NATIVE else ModKind.READY,
            description = string("description"),
            authors = Toml.strings(t["authors"]),
            side = string("side"),
            api = string("api"),
            capabilities = Toml.strings(t["capabilities"]),
            links = links,
            icon = string("icon").trimStart('/').ifEmpty { null },
            minecraft = string("minecraft"),
            license = string("license"),
            dependencies = dependencies,
        )
    }

    /** The mod's picture: the one its manifest names, or the usual places. */
    fun icon(file: File, info: ModInfo): ByteArray? = runCatching {
        val names = listOfNotNull(info.icon, "icon.png", "assets/${info.id}/icon.png", "pack.png")
        if (file.isDirectory) return@runCatching names.map { File(file, it) }.firstOrNull { it.isFile }?.readBytes()
        ZipFile(file).use { zip ->
            names.firstNotNullOfOrNull { name -> zip.getEntry(name)?.let { zip.getInputStream(it).use { s -> s.readBytes() } } }
        }
    }.getOrNull()
}

/** Versions as mods write them (`1.2.3`, `0.5`, `1.0.0-beta.1`) and what a dependency asks of
 * them (`^0.5`, `>=0.2.48`, `~1.2`, `=1.0.0`, `*`; several split by commas), as Cargo reads them. */
object ModVersions {
    private data class V(val major: Long, val minor: Long?, val patch: Long?, val pre: String) : Comparable<V> {
        override fun compareTo(other: V): Int {
            val c = compareValuesBy(this, other, { it.major }, { it.minor ?: 0L }, { it.patch ?: 0L })
            if (c != 0 || pre == other.pre) return c
            if (pre.isEmpty()) return 1
            if (other.pre.isEmpty()) return -1
            val a = pre.split('.')
            val b = other.pre.split('.')
            for (i in 0 until minOf(a.size, b.size)) {
                val x = a[i].toLongOrNull()
                val y = b[i].toLongOrNull()
                val d = when {
                    x != null && y != null -> x.compareTo(y)
                    x != null -> -1
                    y != null -> 1
                    else -> a[i].compareTo(b[i])
                }
                if (d != 0) return d
            }
            return a.size.compareTo(b.size)
        }
    }

    private fun version(text: String): V? {
        val plain = text.trim().removePrefix("v").substringBefore('+')
        val parts = plain.substringBefore('-').split('.')
        val numbers = parts.takeWhile { it != "*" && it != "x" }.map { it.toLongOrNull() ?: return null }
        if (numbers.isEmpty() || numbers.size > 3) return null
        return V(numbers[0], numbers.getOrNull(1), numbers.getOrNull(2), plain.substringAfter('-', ""))
    }

    fun compare(a: String, b: String): Int {
        val x = version(a)
        val y = version(b)
        return if (x != null && y != null) x.compareTo(y) else a.compareTo(b)
    }

    fun matches(requirement: String, installed: String): Boolean {
        val have = version(installed) ?: return true
        return requirement.split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "*" }.all { part ->
            val op = part.takeWhile { it in "<>=^~" }
            val want = version(part.drop(op.length)) ?: return@all true
            val floor = have >= want
            when (op) {
                ">=" -> floor
                ">" -> have > want
                "<" -> have < want
                "<=" -> have <= want
                "=" -> have.major == want.major && (want.minor == null || have.minor == want.minor) &&
                    (want.patch == null || have.patch == want.patch && have.pre == want.pre)
                "~" -> floor && have.major == want.major && (want.minor == null || have.minor == want.minor)
                else -> floor && have.major == want.major && when {
                    want.major > 0 || want.minor == null -> true
                    (want.minor > 0) || want.patch == null -> have.minor == want.minor
                    else -> have.minor == want.minor && have.patch == want.patch
                }
            }
        }
    }
}
