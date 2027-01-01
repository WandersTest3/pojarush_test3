package com.wanderstest3.pojarush.javaedition

import java.io.File
import java.io.IOException

/** Puts the mods in place that others need: finds them on Modrinth and makes sure that they are the right ones. */
object ModFix {
    fun can(issue: ModCheck.Issue): Boolean = when (issue.kind) {
        ModCheck.Kind.MISSING -> true
        ModCheck.Kind.VERSION -> issue.other != null
        else -> false
    }

    /** Ids whose page on Modrinth has another name, and that a mod's own page may not list. */
    private val PAGES = mapOf(
        "fabric" to "fabric-api", "quilted_fabric_api" to "qsl", "yet_another_config_lib_v3" to "yacl", "yet_another_config_lib" to "yacl", "architectury" to "architectury-api", "owo" to "owo-lib",
        "kotlinforforge" to "kotlin-for-forge", "forgeconfigapiport" to "forge-config-api-port", "cloth-config2" to "cloth-config", "cloth_config" to "cloth-config", "puzzleslib" to "puzzles-lib",
        "resourcefullib" to "resourceful-lib", "resourcefulconfig" to "resourceful-config", "cardinal-components-base" to "cardinal-components-api", "cardinal-components-entity" to "cardinal-components-api",
        "supermartijn642corelib" to "supermartijn642s-core-lib", "supermartijn642configlib" to "supermartijn642s-config-lib", "bookshelf" to "bookshelf-lib", "geckolib3" to "geckolib", "create" to "create",
    )

    suspend fun install(issues: List<ModCheck.Issue>, version: InstalledVersion) {
        val done = HashSet<String>()
        for (issue in issues.filter(::can)) {
            val id = issue.other?.id ?: issue.detail
            if (!done.add(id)) continue
            Work.step(id)
            val release = find(issue, id, version) ?: throw IOException(id)
            val files = JavaModrinth.install(release, version, Content.MOD)
            // The one that was there in the wrong version, when it didn't come from Modrinth.
            issue.other?.let { if (it.file.isFile && it.file.name !in files) ModFiles.setOn(it, false) }
        }
    }

    private fun find(issue: ModCheck.Issue, id: String, version: InstalledVersion): JavaModrinth.Release? {
        val asks = issue.mod.file.takeIf { it.isFile }?.let { file -> runCatching { JavaModrinth.releaseOf(Fetcher.digest(file, "SHA-1")) }.getOrNull() }
        val names = JavaModrinth.namesOf(version).let { all -> all.filter { name -> issue.mod.loaders.any { it.modrinth == name } }.ifEmpty { all } }
        val listed = asks?.dependencies.orEmpty().filter { it.kind == "required" }
        val candidates = sequence {
            for (one in listed) if (one.release.isNotEmpty()) runCatching { JavaModrinth.release(one.release) }.getOrNull()?.let { yield(it) }
            for (page in (listOfNotNull(PAGES[id], id, id.replace('_', '-')) + listed.map { it.project }).distinct().filter { it.isNotEmpty() })
                yieldAll(runCatching { JavaModrinth.mods(page, version, names) }.getOrDefault(emptyList()).sortedBy { it.channel != "release" }.take(TRIES))
        }
        return candidates.filter { JavaModrinth.fits(it, version, Content.MOD) }.distinctBy { it.id }.take(TRIES * 3).firstOrNull { right(it, id, issue.wanted) }
    }

    /** Modrinth doesn't tell a file's id: the file itself does. */
    private fun right(release: JavaModrinth.Release, id: String, wanted: String): Boolean {
        val file = File(JavaFiles.temp.apply { mkdirs() }, "check-${release.id}.jar")
        return try {
            Fetcher.one(Fetch(release.url, file, release.sha512, release.size))
            val mod = ModFiles.read(file)
            id in mod.ids && mod.versions[id]?.let { GameRange.misses(wanted, it) } != true
        } catch (e: IOException) {
            false
        } finally {
            file.delete()
        }
    }

    private const val TRIES = 6
}
