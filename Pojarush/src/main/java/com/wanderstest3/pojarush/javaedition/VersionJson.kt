package com.wanderstest3.pojarush.javaedition

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A version file of a launcher (Mojang's format), with those it inherits from joined in. */
class VersionJson private constructor(val id: String, val json: JSONObject, /** The versions it is made of, itself first. */ val chain: List<String>) {
    data class Library(
        val name: String,
        val path: String,
        val url: String,
        val sha1: String,
        val size: Long,
    ) {
        private val parts get() = name.substringBefore('@').split(':')
        val group: String get() = parts[0]
        val artifact: String get() = parts.getOrElse(1) { "" }
        val version: String get() = parts.getOrElse(2) { "" }
        val classifier: String get() = parts.getOrElse(3) { "" }
        /** The same library in another version replaces it. */
        val key: String get() = "$group:$artifact:$classifier"
        val file: File get() = File(JavaFiles.libraries, path)
    }

    val mainClass: String get() = json.getString("mainClass")
    /** The Minecraft it is, whatever loader is on it. */
    val game: String get() = json.optString(GAME).ifEmpty { chain.last() }
    val javaMajor: Int get() = json.optJSONObject("javaVersion")?.optInt("majorVersion", 8) ?: 8
    val assetIndex: JSONObject? get() = json.optJSONObject("assetIndex")
    val assets: String get() = assetIndex?.optString("id") ?: json.optString("assets", "legacy")

    /** Every library for this system and its processor. */
    val libraries: List<Library> by lazy {
        val out = LinkedHashMap<String, Library>()
        json.optJSONArray("libraries").objects().forEach { o ->
            if (!allowed(o.optJSONArray("rules"))) return@forEach
            library(o)?.let { if (it.key !in out) out[it.key] = it }
        }
        out.values.toList()
    }

    val clientJar: JSONObject? get() = json.optJSONObject("downloads")?.optJSONObject("client")

    private fun arguments(kind: String): List<String> = strings(json.optJSONObject("arguments")?.optJSONArray(kind))

    val jvmArguments: List<String> get() = arguments("jvm")
    val gameArguments: List<String> get() =
        arguments("game").ifEmpty { json.optString("minecraftArguments").split(' ').filter { it.isNotBlank() } }

    companion object {
        /** In a whole version with a loader, which inherits from none, the Minecraft it is. */
        const val GAME = "pojarushGame"

        fun file(id: String) = File(JavaFiles.versions, "$id/$id.json")

        /** The version [json] is made over, or the Minecraft that is in it whole. */
        fun baseOf(json: JSONObject): String = json.optString("inheritsFrom").ifEmpty { json.optString(GAME) }

        fun read(id: String): VersionJson {
            val chain = mutableListOf<String>()
            var at: String? = id
            var joined: JSONObject? = null
            while (at != null) {
                if (at in chain) throw IOException("$id inherits from itself")
                chain += at
                val text = file(at)
                val json = if (text.isFile) JSONObject(text.readText()) else Mojang.versionFile(at)
                at = json.optString("inheritsFrom").takeIf { it.isNotEmpty() }
                joined = joined?.let { join(it, json) } ?: json
            }
            return VersionJson(id, joined!!, chain)
        }

        /** [child] over [parent]. */
        internal fun join(child: JSONObject, parent: JSONObject): JSONObject {
            val out = JSONObject(parent.toString())
            for (key in child.keys()) {
                when (key) {
                    "libraries" -> {
                        val all = JSONArray()
                        child.getJSONArray(key).objects().forEach(all::put)
                        parent.optJSONArray(key).objects().forEach(all::put)
                        out.put(key, all)
                    }
                    "arguments" -> {
                        val both = JSONObject()
                        val theirs = child.getJSONObject(key)
                        val base = parent.optJSONObject(key) ?: JSONObject()
                        for (kind in listOf("game", "jvm")) {
                            val all = JSONArray()
                            base.optJSONArray(kind)?.let { a -> for (i in 0 until a.length()) all.put(a.get(i)) }
                            theirs.optJSONArray(kind)?.let { a -> for (i in 0 until a.length()) all.put(a.get(i)) }
                            both.put(kind, all)
                        }
                        out.put(key, both)
                    }
                    "inheritsFrom" -> {}
                    else -> out.put(key, child.get(key))
                }
            }
            return out
        }

        internal fun JSONArray?.objects(): List<JSONObject> =
            (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }

        /** Mojang's rules, without any of the launcher features they ask about. */
        internal fun allowed(rules: JSONArray?): Boolean {
            if (rules == null || rules.length() == 0) return true
            var allow = false
            for (rule in rules.objects()) {
                val os = rule.optJSONObject("os")
                val fits = rule.optJSONObject("features") == null && (os == null || (
                    os.optString("name", JavaPlatform.OS) == JavaPlatform.OS &&
                        os.optString("arch").let { it.isEmpty() || it == JavaFiles.arch } &&
                        (!os.has("version") || JavaPlatform.isVersion(os.getString("version")))
                    ))
                if (fits) allow = rule.optString("action") == "allow"
            }
            return allow
        }

        private fun strings(array: JSONArray?): List<String> {
            val out = mutableListOf<String>()
            for (i in 0 until (array?.length() ?: 0)) {
                when (val item = array!!.get(i)) {
                    is String -> out += item
                    is JSONObject -> if (allowed(item.optJSONArray("rules"))) when (val value = item.opt("value")) {
                        is String -> out += value
                        is JSONArray -> for (n in 0 until value.length()) out += value.getString(n)
                    }
                }
            }
            return out
        }

        /** `group:artifact:version[:classifier][@extension]` as a path of a Maven repository. */
        fun path(name: String): String {
            val extension = name.substringAfter('@', "jar")
            val parts = name.substringBefore('@').split(':')
            val classifier = parts.getOrNull(3)?.let { "-$it" }.orEmpty()
            return "${parts[0].replace('.', '/')}/${parts[1]}/${parts[2]}/${parts[1]}-${parts[2]}$classifier.$extension"
        }

        internal fun library(o: JSONObject): Library? {
            val name = o.getString("name")
            val classifier = name.split(':').getOrElse(3) { "" }
            if (classifier.startsWith("natives-") && (JavaPlatform.OWN_NATIVES || classifier != "natives-${JavaPlatform.OS}")) return null
            val artifact = o.optJSONObject("downloads")?.optJSONObject("artifact")
            if (artifact != null) {
                val path = artifact.optString("path").ifEmpty { path(name) }
                return Library(name, path, artifact.optString("url"), artifact.optString("sha1"), artifact.optLong("size"))
            }
            // Only a computer's natives.
            if (o.has("natives") && o.optJSONObject("downloads") != null) return null
            if (o.has("natives")) return null
            val path = path(name)
            val base = o.optString("url").ifEmpty { Mojang.LIBRARIES }
            val url = base.trimEnd('/') + "/" + path
            return Library(name, path, url, o.optString("sha1"), o.optLong("size"))
        }
    }
}
