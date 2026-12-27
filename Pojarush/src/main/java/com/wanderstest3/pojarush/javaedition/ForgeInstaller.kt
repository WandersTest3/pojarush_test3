package com.wanderstest3.pojarush.javaedition

import android.content.Context
import com.wanderstest3.pojarush.javaedition.VersionJson.Companion.objects
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Installs Forge and NeoForge from their official installers, doing what the installer's window
 * would do: its libraries, then the programs that patch the game with them. */
object ForgeInstaller {
    private fun installer(loader: Loader, game: String, number: String): Fetch {
        val folder = File(JavaFiles.temp, "installers")
        val (base, path) = when {
            loader == Loader.FORGE -> Loaders.FORGE_MAVEN to "net/minecraftforge/forge/$number/forge-$number-installer.jar"
            game == "1.20.1" -> Loaders.NEOFORGE_MAVEN to "net/neoforged/forge/$number/forge-$number-installer.jar"
            else -> Loaders.NEOFORGE_MAVEN to "net/neoforged/neoforge/$number/neoforge-$number-installer.jar"
        }
        return Fetch(base + path, File(folder, path.substringAfterLast('/')))
    }

    suspend fun install(context: Context, loader: Loader, game: String, number: String, id: String) {
        Installer.base(game)
        val fetch = installer(loader, game, number)
        Work.step("${loader.title} $number")
        try {
            Fetcher.one(fetch)
        } catch (e: Fetcher.Missing) {
            throw IOException("${loader.title} $number has no installer")
        }
        from(context, fetch.file, id)
        fetch.file.delete()
    }

    /** Installs from an installer the player has: Forge's or NeoForge's jar. Gives its Minecraft. */
    suspend fun from(context: Context, jar: File, id: String): String = ZipFile(jar).use { zip ->
        val profile = JSONObject(zip.text("install_profile.json") ?: throw IOException("${jar.name} is no Forge installer"))
        if (profile.has("install")) old(zip, profile, id) else new(zip, profile, jar, id)
    }

    private fun ZipFile.text(name: String): String? = getEntry(name.removePrefix("/"))?.let { e -> getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) } }

    private suspend fun old(zip: ZipFile, profile: JSONObject, id: String): String {
        val install = profile.getJSONObject("install")
        val info = profile.getJSONObject("versionInfo")
        val game = install.getString("minecraft")
        Installer.base(game)
        val universal = File(JavaFiles.libraries, VersionJson.path(install.getString("path")))
        val entry = zip.getEntry(install.getString("filePath")) ?: throw IOException("The installer lacks ${install.getString("filePath")}")
        universal.parentFile?.mkdirs()
        zip.getInputStream(entry).use { input -> universal.outputStream().use { input.copyTo(it) } }
        val libraries = JSONArray()
        info.getJSONArray("libraries").objects().forEach { o ->
            if (o.has("clientreq") && !o.optBoolean("clientreq", true)) return@forEach
            val library = JSONObject().put("name", o.getString("name"))
            if (o.getString("name") == install.getString("path")) {
                library.put("downloads", JSONObject().put("artifact", JSONObject().put("path", VersionJson.path(install.getString("path"))).put("url", "")))
            } else if (o.has("url")) {
                library.put("url", Loaders.FORGE_MAVEN)
            }
            if (o.has("natives")) library.put("natives", o.get("natives"))
            libraries.put(library)
        }
        info.put("libraries", libraries).put("inheritsFrom", game).remove("jar")
        // Of a Minecraft before launchers knew inheritance: what it repeats comes from the original.
        listOf("assets", "logging", "downloads", "assetIndex").forEach(info::remove)
        Installer.write(id, info)
        return game
    }

    /** Makes Forge's files without a version of its own, for a loader that brings Forge with it. */
    suspend fun prepare(game: String, number: String) {
        val fetch = installer(Loader.FORGE, game, number)
        Work.step("Forge $number")
        Fetcher.one(fetch)
        ZipFile(fetch.file).use { zip -> make(zip, JSONObject(zip.text("install_profile.json") ?: throw IOException("${fetch.file.name} is no Forge installer")), fetch.file) }
        fetch.file.delete()
    }

    private suspend fun new(zip: ZipFile, profile: JSONObject, jar: File, id: String): String {
        val game = profile.getString("minecraft")
        Installer.base(game)
        Installer.write(id, make(zip, profile, jar).put("inheritsFrom", game))
        return game
    }

    /** Puts everything an installer makes in the libraries, and gives its version file. */
    private suspend fun make(zip: ZipFile, profile: JSONObject, jar: File): JSONObject {
        val info = JSONObject(zip.text(profile.optString("json", "/version.json")) ?: throw IOException("The installer has no version file"))
        // Libraries the installer brings with it.
        zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("maven/") }.forEach { e ->
            val target = File(JavaFiles.libraries, e.name.removePrefix("maven/"))
            if (!target.canonicalPath.startsWith(JavaFiles.libraries.canonicalPath)) return@forEach
            target.parentFile?.mkdirs()
            zip.getInputStream(e).use { input -> target.outputStream().use { input.copyTo(it) } }
        }
        val wanted = (info.optJSONArray("libraries").objects() + profile.optJSONArray("libraries").objects()).mapNotNull(VersionJson::library)
        Fetcher.all(wanted.filter { it.url.isNotEmpty() }.map { Fetch(it.url, it.file, it.sha1, it.size) }, progress = Work.bytes(profile.optString("version", "Forge")))
        process(zip, profile, jar, profile.getString("minecraft"))
        return info
    }

    private fun process(zip: ZipFile, profile: JSONObject, jar: File, game: String) {
        val folder = File(JavaFiles.temp, "forge").apply {
            deleteRecursively()
            mkdirs()
        }
        fun artifact(text: String) = File(JavaFiles.libraries, VersionJson.path(text.substring(1, text.length - 1))).absolutePath
        val base = VersionJson.read(game)
        val data = HashMap<String, String>()
        profile.optJSONObject("data")?.let { all ->
            for (key in all.keys()) {
                val value = all.getJSONObject(key).optString("client")
                data[key] = when {
                    value.startsWith("[") -> artifact(value)
                    value.startsWith("'") -> value.removeSurrounding("'")
                    value.startsWith("/") -> File(folder, value.substringAfterLast('/')).also { target ->
                        val entry = zip.getEntry(value.removePrefix("/")) ?: throw IOException("The installer lacks $value")
                        zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
                    }.absolutePath
                    else -> value
                }
            }
        }
        data["SIDE"] = "client"
        data["MINECRAFT_JAR"] = Installer.clientJar(base).absolutePath
        data["MINECRAFT_VERSION"] = game
        data["ROOT"] = JavaFiles.root.absolutePath
        data["INSTALLER"] = jar.absolutePath
        data["LIBRARY_DIR"] = JavaFiles.libraries.absolutePath
        fun fill(text: String): String {
            if (text.startsWith("[") && text.endsWith("]")) return artifact(text)
            return Regex("\\{([^{}]+)\\}").replace(text) { m -> data[m.groupValues[1]] ?: m.value }.removeSurrounding("'")
        }
        val processors = profile.optJSONArray("processors").objects().filter { p ->
            val sides = p.optJSONArray("sides") ?: return@filter true
            (0 until sides.length()).any { sides.getString(it) == "client" }
        }
        val major = Components.javaFor(maxOf(base.javaMajor, 8))
        processors.forEachIndexed { n, p ->
            val outputs = p.optJSONObject("outputs")?.let { o -> o.keys().asSequence().associate { fill(it) to fill(o.getString(it)) } }.orEmpty()
            fun right(file: String, sha1: String) = File(file).isFile && Fetcher.digest(File(file), "SHA-1").equals(sha1, ignoreCase = true)
            if (outputs.isNotEmpty() && outputs.all { (file, sha1) -> right(file, sha1) }) return@forEachIndexed
            val program = File(JavaFiles.libraries, VersionJson.path(p.getString("jar")))
            val main = java.util.jar.JarFile(program).use { it.manifest.mainAttributes.getValue("Main-Class") }
                ?: throw IOException("${program.name} has no main class")
            val classPath = listOf(program) + p.optJSONArray("classpath").let { a -> (0 until (a?.length() ?: 0)).map { File(JavaFiles.libraries, VersionJson.path(a!!.getString(it))) } }
            val arguments = p.optJSONArray("args").let { a -> (0 until (a?.length() ?: 0)).map { fill(a!!.getString(it)) } }
            val step = "${profile.optString("version", "Forge")} (${n + 1} / ${processors.size})"
            Work.step(step, n.toFloat() / processors.size)
            JavaProgram.run(major, listOf("-cp", classPath.joinToString(":"), main) + arguments, folder)
            outputs.forEach { (file, sha1) ->
                if (right(file, sha1)) return@forEach
                // The hash is of the compressed bytes, and a phone's zlib may compress the same files otherwise.
                if (!wholeZip(File(file))) throw IOException("${program.name} made a different ${File(file).name} than expected")
                android.util.Log.w("PojarushJava", "${File(file).name}: compressed otherwise than Forge's")
            }
        }
        folder.deleteRecursively()
    }

    /** Whether [file] is a zip whose every entry can be read and is what the zip says. */
    private fun wholeZip(file: File): Boolean = runCatching {
        ZipFile(file).use { zip ->
            val buffer = ByteArray(1 shl 16)
            var any = false
            for (entry in zip.entries()) {
                val crc = java.util.zip.CRC32()
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        crc.update(buffer, 0, n)
                    }
                }
                if (!entry.isDirectory && entry.crc != -1L && entry.crc != crc.value) return@use false
                any = true
            }
            any
        }
    }.getOrDefault(false)
}
