package com.wanderstest3.pojarush.javaedition

import com.wanderstest3.pojarush.javaedition.VersionJson.Companion.objects
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder

/** What is downloaded or put into a version's folder. [type] is Modrinth's name for it. */
enum class Content(val type: String, val folder: String, val extensions: List<String>) {
    MOD("mod", "mods", listOf("jar", "litemod")),
    MODPACK("modpack", "", listOf("mrpack")),
    RESOURCE("resourcepack", "resourcepacks", listOf("zip")),
    SHADER("shader", "shaderpacks", listOf("zip")),
    WORLD("", "saves", emptyList());

    companion object {
        /** What Modrinth has. */
        val catalog = listOf(MODPACK, MOD, RESOURCE, SHADER)
    }
}

/** Modrinth for Minecraft Java: mods, modpacks, resource packs and shaders of any version. */
object JavaModrinth {
    private const val API = "https://api.modrinth.com/v2"
    const val PAGE = 20

    data class Project(
        val id: String, val slug: String, val content: Content, val title: String, val summary: String, val author: String,
        val icon: String?, val downloads: Long, val games: List<String>, val loaders: List<String>,
    ) {
        val page: String get() = "https://modrinth.com/${content.type}/$slug"
    }

    data class Page(val projects: List<Project>, val total: Int)

    data class Dependency(val project: String, val release: String, val kind: String)

    data class Release(
        val id: String, val project: String, val name: String, val number: String, /** `release`, `beta` or `alpha`. */ val channel: String,
        val games: List<String>, val loaders: List<String>, val day: String,
        val file: String, val url: String, val size: Long, val sha512: String, val dependencies: List<Dependency>,
    )

    private fun JSONArray?.strings(): List<String> = (0 until (this?.length() ?: 0)).map { this!!.optString(it) }
    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8")
    private fun list(values: Collection<String>) = encode(JSONArray(values).toString())

    /** [loader] and [game] leave out what has nothing for them. */
    fun search(content: Content, query: String, game: String?, loader: Loader?, offset: Int): Page {
        val facets = JSONArray().put(JSONArray().put("project_type:${content.type}"))
        if (!game.isNullOrEmpty()) facets.put(JSONArray().put("versions:$game"))
        val names = namesOf(loader)
        if (names.isNotEmpty() && (content == Content.MOD || content == Content.MODPACK)) facets.put(JSONArray(names.map { "categories:$it" }))
        val url = "$API/search?limit=$PAGE&offset=$offset&index=" + (if (query.isBlank()) "downloads" else "relevance") +
            "&facets=" + encode(facets.toString()) + (if (query.isBlank()) "" else "&query=" + encode(query.trim()))
        val body = JSONObject(Fetcher.text(url))
        return Page(body.optJSONArray("hits").objects().map { of(it, content) }, body.optInt("total_hits"))
    }

    private fun of(o: JSONObject, content: Content) = Project(
        o.optString("project_id").ifEmpty { o.optString("id") }, o.optString("slug"), content, o.optString("title").ifEmpty { o.optString("slug") },
        o.optString("description"), o.optString("author"), o.optString("icon_url").takeIf { it.startsWith("https://") }, o.optLong("downloads"),
        (o.optJSONArray("versions") ?: o.optJSONArray("game_versions")).strings(), (o.optJSONArray("categories") ?: o.optJSONArray("loaders")).strings(),
    )

    fun project(id: String, content: Content = Content.MOD): Project = of(JSONObject(Fetcher.text("$API/project/$id")), content)

    /** The names Modrinth files a loader's mods under: Quilt runs Fabric's too. */
    fun namesOf(loader: Loader?): List<String> = when (loader) {
        null, Loader.VANILLA, Loader.OPTIFINE, Loader.NYX -> emptyList()
        Loader.QUILT -> listOf("quilt", "fabric")
        else -> listOfNotNull(loader.modrinth)
    }

    /** [project]'s releases, newest first, for [game] and [loaders] when they are given. */
    fun releases(project: String, game: String? = null, loaders: List<String> = emptyList()): List<Release> {
        val asks = listOfNotNull(
            game?.takeIf { it.isNotEmpty() }?.let { "game_versions=" + list(listOf(it)) },
            loaders.takeIf { it.isNotEmpty() }?.let { "loaders=" + list(it) },
        )
        return JSONArray(Fetcher.text("$API/project/$project/version" + if (asks.isEmpty()) "" else asks.joinToString("&", "?"))).objects().mapNotNull(::release)
    }

    fun release(id: String): Release? = release(JSONObject(Fetcher.text("$API/version/$id")))

    private fun release(o: JSONObject): Release? {
        val files = o.optJSONArray("files").objects()
        val file = files.firstOrNull { it.optBoolean("primary") } ?: files.firstOrNull() ?: return null
        val name = file.optString("filename")
        if (name.isBlank() || '/' in name || '\\' in name || name.startsWith(".")) return null
        return Release(
            o.optString("id"), o.optString("project_id"), o.optString("name"), o.optString("version_number"), o.optString("version_type", "release"),
            o.optJSONArray("game_versions").strings(), o.optJSONArray("loaders").strings(), o.optString("date_published").take(10),
            name, file.optString("url"), file.optLong("size"), file.optJSONObject("hashes")?.optString("sha512").orEmpty(),
            o.optJSONArray("dependencies").objects().map { Dependency(it.text("project_id"), it.text("version_id"), it.optString("dependency_type")) },
        )
    }

    /** JSON's null comes out of `optString` as a word. */
    private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)

    /** Whether [release] runs on [version]. */
    fun fits(release: Release, version: InstalledVersion, content: Content): Boolean =
        version.game in release.games && (content != Content.MOD || namesOf(version.loader).any { it in release.loaders })

    /** The newest release for [version], a finished one when there is any. */
    fun best(project: String, version: InstalledVersion, content: Content): Release? {
        val all = releases(project, version.game, if (content == Content.MOD) namesOf(version.loader) else emptyList())
        return all.firstOrNull { it.channel == "release" } ?: all.firstOrNull()
    }

    /** What was downloaded into a game folder from Modrinth: file name to project and release. */
    class Record(gameDir: File) {
        private val file = File(gameDir, ".pojarush-modrinth.json")
        private val json = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())

        fun project(name: String): String? = json.optJSONObject(name)?.optString("project")?.takeIf { it.isNotEmpty() }
        fun release(name: String): String? = json.optJSONObject(name)?.optString("release")?.takeIf { it.isNotEmpty() }
        fun fileOf(project: String): String? = json.keys().asSequence().firstOrNull { project(it) == project }
        fun put(name: String, release: Release) {
            json.put(name, JSONObject().put("project", release.project).put("release", release.id))
            save()
        }
        fun remove(name: String) {
            if (json.remove(name) != null) save()
        }
        private fun save() = runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json.toString())
        }
    }

    /** Puts [release] and what it can't go without into [version]. Gives the names of the files. */
    suspend fun install(release: Release, version: InstalledVersion, content: Content): List<String> {
        val folder = File(version.gameDir, content.folder)
        val record = Record(version.gameDir)
        val wanted = LinkedHashMap<String, Release>()
        val asked = HashSet<String>()
        fun add(one: Release) {
            if (one.project in wanted) return
            wanted[one.project] = one
            if (content != Content.MOD) return
            one.dependencies.filter { it.kind == "required" }.forEach { dependency ->
                val exact = dependency.release.takeIf { it.isNotEmpty() }?.let { runCatching { release(it) }.getOrNull() }?.takeIf { fits(it, version, content) }
                val project = dependency.project.ifEmpty { exact?.project.orEmpty() }
                if (project.isEmpty() || !asked.add(project)) return@forEach
                if (record.fileOf(project)?.let { File(folder, it).isFile } == true) return@forEach
                (exact ?: best(project, version, content))?.let(::add)
            }
        }
        add(release)
        Fetcher.all(wanted.values.map { Fetch(it.url, File(folder, it.file), it.sha512, it.size) }, progress = Work.bytes(release.name.ifEmpty { release.file }))
        wanted.values.forEach { one ->
            // The one it replaces.
            record.fileOf(one.project)?.takeIf { it != one.file }?.let { old ->
                File(folder, old).delete()
                File(folder, old + ModFiles.OFF).delete()
                record.remove(old)
            }
            record.put(one.file, one)
        }
        return wanted.values.map { it.file }
    }

    /** The newest releases of what [version] has from Modrinth, by file name, where they are newer. */
    fun updates(version: InstalledVersion, content: Content, files: List<File>): Map<String, Release> {
        val record = Record(version.gameDir)
        // What the player put there by hand is known by its bytes.
        val unknown = files.filter { record.project(ModFiles.plain(it.name)) == null && it.isFile }.associateBy { Fetcher.digest(it, "SHA-512") }
        if (unknown.isNotEmpty()) runCatching {
            val found = JSONObject(post("$API/version_files", JSONObject().put("hashes", JSONArray(unknown.keys)).put("algorithm", "sha512")))
            found.keys().forEach { hash -> unknown[hash]?.let { file -> release(found.getJSONObject(hash))?.let { record.put(ModFiles.plain(file.name), it) } } }
        }
        return files.mapNotNull { file ->
            val name = ModFiles.plain(file.name)
            val project = record.project(name) ?: return@mapNotNull null
            val newest = runCatching { best(project, version, content) }.getOrNull() ?: return@mapNotNull null
            if (newest.id == record.release(name)) null else name to newest
        }.toMap()
    }

    private fun post(url: String, body: JSONObject): String {
        val request = okhttp3.Request.Builder().url(url).header("User-Agent", Fetcher.AGENT)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        com.wanderstest3.pojarush.Http.client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Modrinth HTTP ${r.code}")
            return r.body.string()
        }
    }
}
