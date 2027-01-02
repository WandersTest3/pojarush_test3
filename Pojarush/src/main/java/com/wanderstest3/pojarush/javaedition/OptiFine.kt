package com.wanderstest3.pojarush.javaedition

import android.content.Context
import com.wanderstest3.pojarush.Paths
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** OptiFine, listed and downloaded from its own site: its author allows no other. */
object OptiFine {
    data class Build(val file: String, val game: String, val edition: String, val preview: Boolean)

    private const val SITE = "https://optifine.net"
    private const val WRAPPER = "launchwrapper-of"
    const val ICON = "$SITE/images/of16r.png"

    fun page(file: String) = "$SITE/adloadx?f=$file"
    /** Whether [url] is the file itself, behind the download page. */
    fun isFile(url: String) = url.startsWith("$SITE/downloadx?") || url.startsWith("https://www.optifine.net/downloadx?")

    fun folder(): File = File(JavaFiles.temp, "optifine").apply { mkdirs() }
    fun downloaded(file: String): File = File(folder(), JavaFiles.safeName(file))

    /** The address of [file] itself, which its download page has, or null when the page has another look. */
    fun link(file: String): String? = runCatching { linkIn(Fetcher.text(page(file))) }.getOrNull()

    internal fun linkIn(page: String): String? = Regex("downloadx\\?f=[^'\"<>\\s]+").find(page)?.let { "$SITE/" + it.value.replace("&amp;", "&") }

    /** Takes the file as the page's own browser would, or from where that browser left it. */
    fun fetch(url: String, target: File, cookies: String = "", agent: String = Fetcher.AGENT) {
        if (url.startsWith("file:")) {
            val file = File(java.net.URI(url))
            if (runCatching { ZipFile(file).use { it.getEntry("optifine/Patcher.class") } }.getOrNull() == null) throw IOException(file.name)
            file.copyTo(target, overwrite = true)
            return
        }
        val request = okhttp3.Request.Builder().url(url).header("User-Agent", agent).header("Referer", page(target.name))
            .apply { if (cookies.isNotEmpty()) header("Cookie", cookies) }.build()
        com.wanderstest3.pojarush.Http.downloads.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("optifine.net HTTP ${r.code}")
            val temp = File(target.parentFile, ".${target.name}.part")
            r.body.byteStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
            if (runCatching { ZipFile(temp).use { it.size() } }.getOrDefault(0) == 0) {
                temp.delete()
                throw IOException("OptiFine's site gave no file: try again")
            }
            temp.renameTo(target)
        }
    }

    fun all(): List<Build> {
        val text = Fetcher.cached("$SITE/downloads", File(Paths.privateRoot, "java/lists/optifine.html"), 60 * 60_000L)
        return Regex("adloadx\\?f=([A-Za-z0-9._+-]+\\.jar)").findAll(text).map { it.groupValues[1] }.distinct().mapNotNull(::build).toList()
    }

    /** `OptiFine_1.21.1_HD_U_J1.jar`, `preview_OptiFine_26.2_HD_U_K2_pre5.jar`. */
    internal fun build(file: String): Build? {
        val m = Regex("^(preview_)?OptiFine_([0-9][^_]*(?:_pre\\d+)?)_(.+)\\.jar$", RegexOption.IGNORE_CASE).find(file) ?: return null
        val game = m.groupValues[2].let { if (it.endsWith(".0") && it.count { c -> c == '.' } == 2) it.removeSuffix(".0") else it }
        return Build(file, game, m.groupValues[3], m.groupValues[1].isNotEmpty())
    }

    private fun library(name: String) = JSONObject().put("name", name)
        .put("downloads", JSONObject().put("artifact", JSONObject().put("path", VersionJson.path(name)).put("url", "")))

    suspend fun install(context: Context, game: String, file: String, id: String) {
        val jar = downloaded(file)
        if (!jar.isFile) throw IOException("OptiFine was not downloaded")
        val build = build(file) ?: throw IOException("$file is no OptiFine")
        Installer.base(game)
        Work.step("OptiFine ${build.edition}")
        val base = VersionJson.read(game)
        val name = "optifine:OptiFine:${game}_${build.edition}"
        val target = File(JavaFiles.libraries, VersionJson.path(name))
        target.parentFile?.mkdirs()
        val libraries = JSONArray().put(library(name))
        ZipFile(jar).use { zip ->
            if (zip.getEntry("optifine/Patcher.class") != null) {
                JavaProgram.run(
                    Components.javaFor(maxOf(base.javaMajor, 8)),
                    listOf("-cp", jar.absolutePath, "optifine.Patcher", Installer.clientJar(base).absolutePath, jar.absolutePath, target.absolutePath),
                    File(JavaFiles.temp, "optifine-work"),
                )
            } else {
                jar.copyTo(target, overwrite = true)
            }
            val number = zip.getEntry("$WRAPPER.txt")?.let { e -> zip.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8).trim() } }
            val wrapper = number?.let { zip.getEntry("$WRAPPER-$it.jar") }
            if (wrapper != null) {
                val library = "optifine:$WRAPPER:$number"
                val place = File(JavaFiles.libraries, VersionJson.path(library))
                place.parentFile?.mkdirs()
                zip.getInputStream(wrapper).use { input -> place.outputStream().use { input.copyTo(it) } }
                libraries.put(library(library))
            } else {
                libraries.put(JSONObject().put("name", "net.minecraft:launchwrapper:1.12"))
            }
        }
        val json = JSONObject().put("inheritsFrom", game).put("type", "release").put("mainClass", "net.minecraft.launchwrapper.Launch").put("libraries", libraries)
        val tweak = listOf("--tweakClass", "optifine.OptiFineTweaker")
        if (base.json.has("arguments")) json.put("arguments", JSONObject().put("game", JSONArray(tweak)))
        else json.put("minecraftArguments", (base.gameArguments + tweak).joinToString(" "))
        Installer.write(id, json)
        jar.delete()
    }
}
