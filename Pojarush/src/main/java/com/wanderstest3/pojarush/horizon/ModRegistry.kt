package com.wanderstest3.pojarush.horizon

import android.graphics.Bitmap
import android.util.LruCache
import com.wanderstest3.pojarush.Http
import com.wanderstest3.pojarush.Pictures
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import okhttp3.CacheControl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class RegistryEntry(
    val id: String,
    val kind: String,
    val name: String,
    val summary: String,
    val authors: String,
    val icon: String?,
    val version: String,
    val game: String,
    val fileName: String,
    val url: String,
    val size: Long,
    val sha256: String,
    val downloads: Long,
    val source: Int = HORIZON,
    val slug: String = "",
    /** Run from the version compiled for the game Pojarush has. */
    val compiled: Boolean = false,
    /** Why it can't be installed here, or null when it can. */
    val problem: Problem? = null,
    /** The catalog's own file of a mod that doesn't run as it is: its source, to compile on the phone. */
    val packageUrl: String = "",
    val banner: String? = null,
    /** The catalog's whole entry, for its page. */
    val json: JSONObject? = null,
) {
    /** Why a native mod has no compiled version. */
    enum class Problem { MIXIN, ERROR, LICENSE, WAITING }

    companion object {
        const val HORIZON = 0
        const val POJARUSH = 2
    }

    val packKind: PackKind?
        get() = when (kind) {
            "mod", "native-mod" -> PackKind.MOD
            "resourcepack" -> PackKind.RESOURCE
            "shader", "shaderpack" -> PackKind.SHADER
            else -> null
        }
}

/** The mods, packs and shaders of Pojarush's and Horizon's catalogs. */
object ModRegistry {
    private const val SITE = "https://playhorizon.dev/mods"
    private const val POJARUSH_SITE = "https://wanderstest3.github.io/Pojarush_Test3-Mods/"
    private const val INDEX = "https://horizon-rust.github.io/horizon-mods/index.json"
    private const val POJARUSH_INDEX = POJARUSH_SITE + "index.json"

    /** The mods of Horizon's catalog as this repository's "Compile mods" workflow builds them. */
    private fun compiledFor(of: RustVersion) = "https://github.com/WandersTest3/Pojarush_Test3/releases/download/mods-${of.build}/"

    fun site(source: Int): String = if (source == RegistryEntry.POJARUSH) POJARUSH_SITE else SITE

    fun page(entry: RegistryEntry): String? =
        if (entry.source == RegistryEntry.POJARUSH) POJARUSH_SITE + "mod.html?id=" + android.net.Uri.encode(entry.id) else null

    private val cached = ConcurrentHashMap<Pair<Int, RustVersion>, List<RegistryEntry>>()

    private fun json(url: String, force: Boolean): JSONObject {
        val request = Request.Builder().url(url).apply { if (force) cacheControl(CacheControl.FORCE_NETWORK) }.build()
        Http.client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return JSONObject(r.body.string())
        }
    }

    /** What [source] has, as it runs on [of]. */
    fun fetch(source: Int, force: Boolean = false, of: RustVersion = HorizonManager.version): List<RegistryEntry> {
        if (!force) cached[source to of]?.let { return it }
        val root = json(if (source == RegistryEntry.POJARUSH) POJARUSH_INDEX else INDEX, force)
        // Without the list of compiled mods the rest of the catalog still opens.
        val compiled = if (source == RegistryEntry.HORIZON) runCatching { json(compiledFor(of) + "index.json", force).getJSONObject("mods") }.getOrNull() else null
        val revokedFiles = HashSet<String>()
        val revokedIds = HashSet<String>()
        root.optJSONArray("revoked").objects().forEach { r ->
            val sha = r.optString("sha256")
            if (sha.isNotEmpty()) revokedFiles += sha else revokedIds += r.optString("id")
        }
        val out = root.getJSONArray("projects").objects()
            .filter { it.optString("id") !in revokedIds && it.optString("id") !in HorizonManager.inTheGame }
            .mapNotNull { entry(it, source, revokedFiles, compiled, of) }
            .sortedWith(compareBy<RegistryEntry> { it.problem != null }.thenByDescending { it.downloads }.thenBy { it.name.lowercase() })
        cached[source to of] = out
        return out
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun entry(p: JSONObject, source: Int, revoked: Set<String>, compiled: JSONObject?, of: RustVersion): RegistryEntry? {
        val versions = p.optJSONArray("versions").objects()
        val v = versions.firstOrNull { it.optString("game") == of.game } ?: versions.firstOrNull() ?: return null
        val file = v.optJSONObject("file") ?: return null
        if (file.optString("sha256") in revoked) return null
        val authors = p.optJSONArray("authors")?.let { a -> (0 until a.length()).joinToString(", ") { a.optString(it) } }.orEmpty()
        val base = RegistryEntry(
            id = p.optString("id"),
            kind = p.optString("kind"),
            name = p.optString("name").ifEmpty { p.optString("id") },
            summary = p.optString("summary"),
            authors = authors,
            icon = p.optString("icon").takeIf { it.startsWith("https://") },
            version = v.optString("version"),
            game = v.optString("game"),
            fileName = file.optString("name"),
            url = file.optString("url"),
            size = file.optLong("size"),
            sha256 = file.optString("sha256"),
            downloads = p.optLong("downloads", 0L),
            source = source,
            banner = p.optJSONArray("screenshots").objects().firstOrNull()?.optString("url")?.takeIf { it.startsWith("https://") }
                ?: p.optJSONArray("screenshots")?.optString(0)?.takeIf { it.startsWith("https://") },
            json = p,
        )
        val native = base.kind == "native-mod"
        val build = compiled?.optJSONObject(base.id)
        if (build == null || build.optString("status") != "ok") {
            if (!native && base.sha256 !in HorizonManager.outdatedMods(of)) return base
            val problem = when (build?.optString("status")) {
                null -> RegistryEntry.Problem.WAITING
                "mixin" -> RegistryEntry.Problem.MIXIN
                "license" -> RegistryEntry.Problem.LICENSE
                else -> RegistryEntry.Problem.ERROR
            }
            return base.copy(problem = problem, url = "", packageUrl = base.url)
        }
        // Compiled again for this game, unless the catalog has a newer version since.
        if (!native && build.optString("version") != base.version) return base
        val name = build.optString("file")
        return base.copy(
            version = build.optString("version").ifEmpty { base.version },
            fileName = name,
            url = compiledFor(of) + name,
            size = build.optLong("size"),
            sha256 = build.optString("sha256"),
            compiled = true,
        )
    }

    private val icons = LruCache<String, Bitmap>(160)

    fun cachedIcon(url: String): Bitmap? = icons.get(url)

    fun icon(url: String): Bitmap? {
        icons.get(url)?.let { return it }
        val bitmap = runCatching {
            Http.client.newCall(Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) Pictures.decode(r.body.bytes(), 128) else null }
        }.getOrNull() ?: return null
        icons.put(url, bitmap)
        return bitmap
    }

    /** The version of [entry] in the game's folder, as its own files say; null without one. */
    fun installedVersion(entry: RegistryEntry, installed: List<PackEntry>): String? = when {
        // One this game refuses is there to be replaced, by the same version too.
        entry.packKind == PackKind.MOD -> installed.firstOrNull { it.id == entry.id }
            ?.let { if (it.info?.kind == ModKind.OUTDATED) "" else it.info?.version.orEmpty() }
        else -> installedFile(entry)?.let { entry.version }
    }

    private fun installedFile(entry: RegistryEntry): File? {
        val kind = entry.packKind ?: return null
        val dir = GameFiles.dir(kind)
        val name = GameFiles.safeName(entry.fileName)
        val file = File(dir, name)
        return if (file.exists()) file else File(dir, name.substringBeforeLast('.')).takeIf { it.isDirectory }
    }

    fun install(entry: RegistryEntry, of: RustVersion = HorizonManager.version, progress: (Float) -> Unit): PackEntry {
        val kind = entry.packKind ?: throw IOException("Not supported on Android")
        if (kind != PackKind.MOD) installedFile(entry)?.let { existing ->
            return GameFiles.list(kind).firstOrNull { it.file == existing } ?: PackEntry(existing, existing.name, null, null)
        }
        HorizonManager.ensureFolders()
        val installed = GameFiles.install(kind, entry.fileName, of) { out -> download(entry, out, progress) }
        if (kind == PackKind.MOD) installDependencies(installed.info, entry.source, of, HashSet<String>().apply { add(entry.id) })
        return installed
    }

    private fun download(entry: RegistryEntry, out: java.io.OutputStream, progress: (Float) -> Unit) =
        Http.download(entry.url, out, entry.size, "SHA-256", entry.sha256, progress)

    /** The mods [info] can't run without, from the same catalog. One that isn't there is told
     * before the game starts ([ModChecks]). */
    private fun installDependencies(info: ModInfo?, source: Int, of: RustVersion, seen: HashSet<String>) {
        for (dependency in info?.dependencies.orEmpty().filter { !it.optional }) {
            if (!seen.add(dependency.id)) continue
            if (GameFiles.list(PackKind.MOD, of).any { it.id == dependency.id && ModVersions.matches(dependency.version, it.info?.version.orEmpty()) }) continue
            val entry = find(dependency, source, of) ?: continue
            val added = runCatching { GameFiles.install(PackKind.MOD, entry.fileName, of) { out -> download(entry, out) {} } }.getOrNull() ?: continue
            installDependencies(added.info, entry.source, of, seen)
        }
    }

    /** What the catalogs have for a dependency, [first] looked in before the other one. */
    fun find(dependency: ModDependency, first: Int = RegistryEntry.POJARUSH, of: RustVersion = HorizonManager.version): RegistryEntry? =
        listOf(first, RegistryEntry.POJARUSH, RegistryEntry.HORIZON).distinct().firstNotNullOfOrNull { source ->
            runCatching { fetch(source, of = of) }.getOrNull()?.firstOrNull {
                it.id == dependency.id && it.packKind == PackKind.MOD && it.problem == null && ModVersions.matches(dependency.version, it.version)
            }
        }

    /** The version that runs here of a native mod the player has as source code. */
    fun compiledOf(id: String): RegistryEntry? =
        listOf(RegistryEntry.POJARUSH, RegistryEntry.HORIZON).firstNotNullOfOrNull { source ->
            fetch(source).firstOrNull { it.id == id && it.packKind == PackKind.MOD }
        }
}

/** What would keep the game from starting with the mods that are on. */
object ModChecks {
    data class Missing(val mod: PackEntry, val dependency: ModDependency, val installed: String?)

    fun missing(): List<Missing> {
        val on = GameFiles.list(PackKind.MOD).filter { it.enabled == true }
        val versions = on.associate { it.id to it.info?.version.orEmpty() }
        return on.flatMap { mod ->
            mod.info?.dependencies.orEmpty()
                .filter { d -> !d.optional && versions[d.id]?.let { ModVersions.matches(d.version, it) } != true }
                .map { Missing(mod, it, versions[it.id]) }
        }
    }
}
