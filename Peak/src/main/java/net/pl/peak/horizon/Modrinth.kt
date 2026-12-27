package net.pl.peak.horizon

import net.pl.peak.BuildConfig
import net.pl.peak.Http
import net.pl.peak.Paths
import java.io.IOException
import java.net.URLEncoder
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

object Modrinth {
    private const val API = "https://api.modrinth.com/v2"
    private const val GAME = HorizonManager.VERSION
    const val PAGE = 20

    private fun get(url: String): String {
        val request = Request.Builder().url(url)
            .header("User-Agent", "WandersTest3/Peak/${BuildConfig.VERSION_NAME} (github.com/WandersTest3/Peak)")
            .build()
        return Http.client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Modrinth HTTP ${r.code}")
            r.body.string()
        }
    }

    private fun type(kind: PackKind): String = when (kind) {
        PackKind.RESOURCE -> "resourcepack"
        PackKind.SHADER -> "shader"
        PackKind.MOD -> throw IOException("Mods come from the Horizon registry")
    }

    fun site(kind: PackKind): String = when (kind) {
        PackKind.SHADER -> "https://modrinth.com/shaders"
        else -> "https://modrinth.com/resourcepacks"
    }

    class Page(val entries: List<RegistryEntry>, val total: Int)

    fun search(kind: PackKind, query: String, offset: Int): Page {
        val facets = JSONArray().put(JSONArray().put("project_type:${type(kind)}")).toString()
        val url = "$API/search?limit=$PAGE&offset=$offset&index=" + (if (query.isBlank()) "downloads" else "relevance") +
            "&facets=" + URLEncoder.encode(facets, "UTF-8") +
            (if (query.isBlank()) "" else "&query=" + URLEncoder.encode(query.trim(), "UTF-8"))
        val body = JSONObject(get(url))
        val hits = body.optJSONArray("hits") ?: return Page(emptyList(), 0)
        return Page((0 until hits.length()).mapNotNull { i ->
            val h = hits.optJSONObject(i) ?: return@mapNotNull null
            val versions = h.optJSONArray("versions")
            val games = versions?.let { v -> (0 until v.length()).map { v.optString(it) } }.orEmpty()
            RegistryEntry(
                id = h.optString("project_id"),
                kind = type(kind),
                name = h.optString("title").ifEmpty { h.optString("slug") },
                summary = h.optString("description"),
                authors = h.optString("author"),
                icon = h.optString("icon_url").takeIf { it.startsWith("https://") },
                version = games.lastOrNull().orEmpty(),
                game = if (GAME in games) GAME else games.lastOrNull().orEmpty(),
                fileName = "",
                url = "",
                size = 0L,
                sha256 = "",
                downloads = h.optLong("downloads", 0L),
                source = RegistryEntry.MODRINTH,
                slug = h.optString("slug"),
            )
        }, body.optInt("total_hits", hits.length()))
    }

    private class File(val name: String, val url: String, val size: Long, val sha512: String)

    private fun latestFile(entry: RegistryEntry): File {
        val loaders = if (entry.kind == "shader") "[\"iris\",\"optifine\"]" else "[\"minecraft\"]"
        val versions = JSONArray(get("$API/project/${entry.id}/version?loaders=" + URLEncoder.encode(loaders, "UTF-8")))
            .let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
            .ifEmpty { JSONArray(get("$API/project/${entry.id}/version")).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } }
        val pick = versions.firstOrNull { v ->
            v.optJSONArray("game_versions")?.let { g -> (0 until g.length()).any { g.optString(it) == GAME } } == true
        } ?: versions.firstOrNull() ?: throw IOException("No file to download")
        val files = pick.optJSONArray("files") ?: throw IOException("No file to download")
        val file = (0 until files.length()).mapNotNull { files.optJSONObject(it) }
            .let { all -> all.firstOrNull { it.optBoolean("primary") } ?: all.firstOrNull() }
            ?: throw IOException("No file to download")
        val name = file.optString("filename")
        if (name.isBlank() || name.contains('/') || name.contains('\\') || name.startsWith(".")) throw IOException("Invalid file name")
        return File(name, file.optString("url"), file.optLong("size"), file.optJSONObject("hashes")?.optString("sha512").orEmpty())
    }

    fun install(entry: RegistryEntry, progress: (Float) -> Unit): PackEntry {
        val kind = entry.packKind ?: throw IOException("Not supported")
        val file = latestFile(entry)
        val dir = GameFiles.dir(kind)
        val existing = java.io.File(dir, GameFiles.safeName(file.name)).takeIf { it.exists() }
            ?: java.io.File(dir, GameFiles.safeName(file.name).substringBeforeLast('.')).takeIf { it.isDirectory }
        if (existing != null) {
            if (kind == PackKind.RESOURCE) GameFiles.setPackEnabled(existing, true)
            InstalledModrinth.remember(entry.id, existing.name)
            return GameFiles.list(kind).firstOrNull { it.file == existing } ?: PackEntry(existing, existing.name, null, null)
        }
        HorizonManager.ensureFolders()
        return GameFiles.install(kind, file.name) { out ->
            Http.download(file.url, out, file.size, "SHA-512", file.sha512, progress)
        }.also { InstalledModrinth.remember(entry.id, it.file.name) }
    }
}

/** Which file each Modrinth project installed, kept across launches. */
object InstalledModrinth {
    private val names = HashMap<String, String>()
    private var loaded = false
    private val store: java.io.File get() = java.io.File(Paths.privateRoot, "modrinth-installed.json")

    private fun load() {
        if (loaded) return
        loaded = true
        runCatching {
            val json = JSONObject(store.readText())
            json.keys().forEach { names[it] = json.optString(it) }
        }
    }

    fun remember(id: String, file: String) = synchronized(names) {
        load()
        names[id] = file
        runCatching { store.writeText(JSONObject(names as Map<*, *>).toString()) }
    }

    fun relocate(old: String, replacement: String) = synchronized(names) {
        load()
        val changed = names.filterValues { it == old }.keys.toList()
        changed.forEach { names[it] = replacement }
        if (changed.isNotEmpty()) runCatching { store.writeText(JSONObject(names as Map<*, *>).toString()) }
        Unit
    }

    fun file(id: String): String? = synchronized(names) {
        load()
        names[id]
    }
}
