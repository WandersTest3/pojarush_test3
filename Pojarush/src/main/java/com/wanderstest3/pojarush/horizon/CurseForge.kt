package com.wanderstest3.pojarush.horizon

import com.wanderstest3.pojarush.BuildConfig
import com.wanderstest3.pojarush.Http
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Official CurseForge API only. No scraping, guessed CDN links or redistribution bypasses. */
object CurseForge {
    private const val API = "https://api.curseforge.com/v1"
    private val apiClient by lazy { Http.client.newBuilder().cache(null).followRedirects(false).build() }
    val configured: Boolean get() = BuildConfig.CURSEFORGE_API_KEY.isNotBlank()

    fun site(kind: PackKind): String = "https://www.curseforge.com/minecraft/" + when (kind) {
        PackKind.SHADER -> "shaders"
        PackKind.RESOURCE -> "texture-packs"
        PackKind.MOD -> throw IOException("CurseForge Java mods do not run in Horizon")
    }

    fun projectSite(entry: RegistryEntry): String = site(entry.packKind ?: PackKind.RESOURCE) + "/" +
        android.net.Uri.encode(entry.slug)

    private fun get(url: String): JSONObject {
        if (!configured) throw IOException("CurseForge API is not configured in this build. Use Open site and import a downloaded ZIP.")
        val request = Request.Builder().url(url)
            .header("x-api-key", BuildConfig.CURSEFORGE_API_KEY)
            .header("Accept", "application/json").build()
        return apiClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("CurseForge HTTP ${response.code}")
            JSONObject(response.body.string())
        }
    }

    fun search(kind: PackKind, query: String, offset: Int): Modrinth.Page {
        val classId = when (kind) {
            PackKind.RESOURCE -> 12
            PackKind.SHADER -> 6552
            PackKind.MOD -> throw IOException("CurseForge Java mods do not run in Horizon")
        }
        val url = "$API/mods/search".toHttpUrl().newBuilder()
            .addQueryParameter("gameId", "432")
            .addQueryParameter("classId", classId.toString())
            .addQueryParameter("searchFilter", query.trim())
            .addQueryParameter("sortField", "6").addQueryParameter("sortOrder", "desc")
            .addQueryParameter("index", offset.toString())
            .addQueryParameter("pageSize", Modrinth.PAGE.toString()).build()
        return parseSearch(get(url.toString()), kind)
    }

    internal fun parseSearch(body: JSONObject, kind: PackKind): Modrinth.Page {
        require(kind != PackKind.MOD)
        val entries = body.optJSONArray("data").objects().mapNotNull { p ->
            val id = p.optLong("id")
            if (id <= 0) return@mapNotNull null
            RegistryEntry(
                id = id.toString(), kind = if (kind == PackKind.SHADER) "shader" else "resourcepack",
                name = p.optString("name"), summary = p.optString("summary"),
                authors = p.optJSONArray("authors").objects().joinToString(", ") { it.optString("name") },
                icon = p.optJSONObject("logo")?.optString("thumbnailUrl")?.takeIf { it.startsWith("https://") },
                version = "", game = "", fileName = "", url = "", size = 0, sha256 = "",
                downloads = p.optLong("downloadCount"), source = RegistryEntry.CURSEFORGE,
                slug = p.optString("slug"),
            )
        }
        // CurseForge's search index has a 10,000-result ceiling.
        return Modrinth.Page(entries, body.optJSONObject("pagination")?.optInt("totalCount", entries.size)?.coerceIn(0, 10_000) ?: entries.size)
    }

    internal data class Download(val name: String, val url: String, val size: Long, val sha1: String)

    internal fun selectFile(body: JSONObject, game: String): Download {
        val file = body.optJSONArray("data").objects().firstOrNull { f ->
            f.optBoolean("isAvailable") && f.optJSONArray("gameVersions")?.let { games ->
                (0 until games.length()).any { games.optString(it) == game }
            } == true
        } ?: throw IOException("No CurseForge file marked compatible with Minecraft $game. Use Open site to review versions.")
        val name = file.optString("fileName")
        if (!name.endsWith(".zip", ignoreCase = true) || name.startsWith(".") ||
            name.any { it == '/' || it == '\\' || it.isISOControl() }) throw IOException("Invalid pack filename")
        val rawUrl = file.optString("downloadUrl")
        val url = runCatching { rawUrl.toHttpUrl() }.getOrNull()
        if (url == null || url.scheme != "https" || !url.host.endsWith(".forgecdn.net")) {
            throw IOException("The author does not offer an API download. Open the project on CurseForge and import its ZIP.")
        }
        val sha1 = file.optJSONArray("hashes").objects().firstOrNull { it.optInt("algo") == 1 }?.optString("value").orEmpty()
        if (!Regex("[a-fA-F0-9]{40}").matches(sha1)) throw IOException("Missing file checksum")
        return Download(name, rawUrl, file.optLong("fileLength"), sha1)
    }

    fun install(entry: RegistryEntry, progress: (Float) -> Unit): PackEntry {
        require(entry.source == RegistryEntry.CURSEFORGE && entry.id.toLongOrNull()?.let { it > 0 } == true)
        val kind = entry.packKind?.takeIf { it != PackKind.MOD } ?: throw IOException("Unsupported project")
        val url = "$API/mods/${entry.id}/files".toHttpUrl().newBuilder()
            .addQueryParameter("gameVersion", HorizonManager.VERSION)
            .addQueryParameter("pageSize", "50").build()
        val file = selectFile(get(url.toString()), HorizonManager.VERSION)
        HorizonManager.ensureFolders()
        return GameFiles.install(kind, file.name) { out ->
            // Deliberately do not send the API credential to the CDN.
            Http.download(file.url, out, file.size, "SHA-1", file.sha1, progress)
        }.also { InstalledModrinth.remember("curseforge:${entry.id}", it.file.name) }
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
