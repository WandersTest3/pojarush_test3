package com.wanderstest3.pojarush.javaedition

import com.wanderstest3.pojarush.horizon.Toml
import com.wanderstest3.pojarush.javaedition.VersionJson.Companion.objects
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** What a mod's file says of itself, for each loader it has a description for. */
data class ModFile(
    val file: File,
    val loaders: Set<Loader>,
    val id: String,
    val name: String,
    val version: String,
    val authors: String,
    val summary: String,
    val icon: String,
    /** What it says of Minecraft's version, by loader, as the loader writes it. */
    val games: Map<Loader, String>,
    /** The ids it can't go without and the versions of them, by loader. */
    val needs: Map<Loader, Map<String, String>>,
    /** Its own id and those of the mods inside it. */
    val ids: Set<String>,
    /** What `mcmod.info`, all that Forge read until 1.12, says of Minecraft's version. */
    val old: String? = null,
    /** The ids it doesn't go with and the versions of them, by loader. */
    val breaks: Map<Loader, Map<String, String>> = emptyMap(),
    /** The version of each of [ids], where it says one. */
    val versions: Map<String, String> = emptyMap(),
) {
    val on: Boolean get() = !file.name.endsWith(ModFiles.OFF)
}

/** Reads the mods in a version's folder. */
object ModFiles {
    /** A mod turned off keeps its name with this at the end. */
    const val OFF = ".disabled"

    fun plain(name: String) = name.removeSuffix(OFF)

    fun list(version: InstalledVersion): List<ModFile> = files(version.mods).map { read(it) }.sortedBy { it.name.lowercase() }

    fun files(folder: File): List<File> =
        folder.listFiles { f -> f.isFile && !f.name.startsWith(".") && plain(f.name).substringAfterLast('.').lowercase() in Content.MOD.extensions }.orEmpty().toList()

    fun setOn(mod: ModFile, on: Boolean) {
        if (mod.on == on) return
        val plain = plain(mod.file.name)
        mod.file.renameTo(File(mod.file.parentFile, if (on) plain else plain + OFF))
    }

    private val cache = object : LinkedHashMap<String, ModFile>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ModFile>) = size > 400
    }

    fun read(file: File): ModFile {
        val key = "${file.path}:${file.length()}:${file.lastModified()}"
        synchronized(cache) { cache[key] }?.let { return it }
        val made = runCatching { ZipFile(file).use { zip -> describe(file) { name -> zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readBytes() } } } } }
            .getOrElse { ModFile(file, emptySet(), "", plain(file.name).substringBeforeLast('.'), "", "", "", "", emptyMap(), emptyMap(), emptySet()) }
        synchronized(cache) { cache[key] = made }
        return made
    }

    private fun json(bytes: ByteArray): JSONObject = JSONObject(clean(bytes.toString(Charsets.UTF_8)))
    /** Some manifests break their text in the middle of a line. */
    private fun clean(text: String): String {
        val out = StringBuilder(text.length)
        var quoted = false
        var escaped = false
        for (c in text.removePrefix("\uFEFF")) {
            if (quoted && (c == '\n' || c == '\r' || c == '\t')) {
                out.append(if (c == '\n') "\\n" else if (c == '\t') "\\t" else "")
                continue
            }
            if (c == '"' && !escaped) quoted = !quoted
            escaped = c == '\\' && !escaped
            out.append(c)
        }
        return out.toString()
    }

    private fun JSONArray?.words(): List<String> = (0 until (this?.length() ?: 0)).mapNotNull { i ->
        when (val o = this!!.opt(i)) {
            is String -> o
            is JSONObject -> o.optString("name").ifEmpty { o.optString("id") }.takeIf { it.isNotEmpty() }
            else -> null
        }
    }

    /** A version requirement as text: one, or several of which any will do. */
    private fun requirement(value: Any?): String = when (value) {
        is String -> value
        is JSONArray -> (0 until value.length()).map { requirement(value.opt(it)) }.joinToString(" || ")
        is JSONObject -> requirement(value.opt("any") ?: value.opt("versions") ?: "*")
        else -> "*"
    }

    private fun requirements(o: JSONObject): Map<String, String> = o.keys().asSequence().associateWith { requirement(o.opt(it)) }

    internal fun describe(file: File, depth: Int = 0, entry: (String) -> ByteArray?): ModFile {
        val loaders = LinkedHashSet<Loader>()
        val games = HashMap<Loader, String>()
        val needs = HashMap<Loader, Map<String, String>>()
        val breaks = HashMap<Loader, Map<String, String>>()
        val ids = LinkedHashSet<String>()
        val versions = HashMap<String, String>()
        var id = ""
        var name = ""
        var version = ""
        var authors = ""
        var summary = ""
        var icon = ""
        fun tell(i: String, n: String, v: String, a: String, s: String, p: String) {
            if (id.isEmpty()) id = i
            if (name.isEmpty()) name = n
            if (version.isEmpty() && !v.startsWith("\${")) version = v
            if (authors.isEmpty()) authors = a
            if (summary.isEmpty()) summary = s
            if (icon.isEmpty()) icon = p
            if (i.isNotEmpty()) ids += i
            if (i.isNotEmpty() && v.firstOrNull()?.isDigit() == true) versions[i] = v
        }
        fun inside(paths: List<String>): List<ModFile> = if (depth >= 2) emptyList() else paths.mapNotNull { path ->
            val bytes = entry(path) ?: return@mapNotNull null
            runCatching {
                val wanted = HashMap<String, ByteArray>()
                ZipInputStream(bytes.inputStream()).use { zip ->
                    while (true) {
                        val e = zip.nextEntry ?: break
                        if (e.name in DESCRIPTIONS || e.name.endsWith(".jar") && (e.name.startsWith("META-INF/jars/") || e.name.startsWith("META-INF/jarjar/"))) wanted[e.name] = zip.readBytes()
                    }
                }
                describe(file, depth + 1) { wanted[it] }.also { one ->
                    ids += one.ids
                    one.versions.forEach { (inner, v) -> versions.merge(inner, v) { a, b -> if (GameRange.newer(b, a)) b else a } }
                }
            }.getOrNull()
        }

        entry("fabric.mod.json")?.let { bytes ->
            runCatching {
                val o = json(bytes)
                loaders += Loader.FABRIC
                val pictures = o.opt("icon")
                val picture = when (pictures) {
                    is String -> pictures
                    is JSONObject -> pictures.keys().asSequence().maxByOrNull { it.toIntOrNull() ?: 0 }?.let(pictures::optString).orEmpty()
                    else -> ""
                }
                tell(o.optString("id"), o.optString("name"), o.optString("version"), o.optJSONArray("authors").words().joinToString(", "), o.optString("description"), picture)
                o.optJSONArray("provides").words().forEach { other ->
                    ids += other
                    versions[o.optString("id")]?.let { versions[other] = it }
                }
                val depends = o.optJSONObject("depends") ?: JSONObject()
                games[Loader.FABRIC] = if (depends.has("minecraft")) requirement(depends.opt("minecraft")) else "*"
                needs[Loader.FABRIC] = requirements(depends)
                breaks[Loader.FABRIC] = requirements(o.optJSONObject("breaks") ?: JSONObject())
                inside(o.optJSONArray("jars").objects().map { it.optString("file") })
            }
        }
        entry("quilt.mod.json")?.let { bytes ->
            runCatching {
                val o = json(bytes).getJSONObject("quilt_loader")
                loaders += Loader.QUILT
                val meta = o.optJSONObject("metadata") ?: JSONObject()
                tell(o.optString("id"), meta.optString("name"), o.optString("version"), meta.optJSONObject("contributors")?.keys()?.asSequence()?.joinToString(", ").orEmpty(), meta.optString("description"), meta.optString("icon"))
                val depends = HashMap<String, String>()
                o.optJSONArray("depends")?.let { all ->
                    for (i in 0 until all.length()) when (val d = all.opt(i)) {
                        is String -> depends[d.substringAfter(':')] = "*"
                        is JSONObject -> if (!d.optBoolean("optional")) depends[d.optString("id").substringAfter(':')] = requirement(d.opt("versions"))
                    }
                }
                games[Loader.QUILT] = depends["minecraft"] ?: "*"
                needs[Loader.QUILT] = depends
                o.optJSONArray("provides")?.let { all ->
                    for (i in 0 until all.length()) (all.optJSONObject(i)?.optString("id") ?: all.optString(i)).substringAfter(':').takeIf { it.isNotEmpty() }?.let { ids += it }
                }
                inside(o.optJSONArray("jars").words())
            }
        }
        for ((path, loader) in listOf("META-INF/neoforge.mods.toml" to Loader.NEOFORGE, "META-INF/mods.toml" to Loader.FORGE)) {
            val bytes = entry(path) ?: continue
            loaders += loader
            runCatching {
                val toml = Toml.parse(bytes.toString(Charsets.UTF_8))
                val mods = (toml["mods"] as? List<*>).orEmpty().map(Toml::table)
                mods.forEach { m ->
                    tell(m["modId"]?.toString().orEmpty(), m["displayName"]?.toString().orEmpty(), m["version"]?.toString().orEmpty(), (m["authors"] ?: toml["authors"])?.toString().orEmpty(), m["description"]?.toString()?.trim().orEmpty(), (m["logoFile"] ?: toml["logoFile"])?.toString().orEmpty())
                }
                val wants = mods.flatMap { m -> (Toml.table(toml["dependencies"])[m["modId"]?.toString().orEmpty()] as? List<*>).orEmpty().map(Toml::table) }
                fun needed(d: Map<String, Any>) = d["mandatory"]?.toString()?.toBoolean() ?: (d["type"]?.toString()?.lowercase() ?: "required").let { it == "required" }
                games[loader] = wants.firstOrNull { it["modId"] == "minecraft" && needed(it) }?.get("versionRange")?.toString() ?: "*"
                needs[loader] = wants.filter { needed(it) && it["side"]?.toString()?.uppercase() != "SERVER" }.mapNotNull { d -> d["modId"]?.toString()?.let { it to d["versionRange"]?.toString().orEmpty() } }.toMap()
                breaks[loader] = wants.filter { it["type"]?.toString()?.lowercase() == "incompatible" }.mapNotNull { d -> d["modId"]?.toString()?.let { it to d["versionRange"]?.toString().orEmpty() } }.toMap()
            }
        }
        val packed = entry("META-INF/jarjar/metadata.json")?.let { j ->
            runCatching { inside(json(j).optJSONArray("jars").objects().map { it.optString("path") }) }.getOrDefault(emptyList())
        }
        // A file that is only the box of others is for what they are for.
        if (loaders.isEmpty()) packed?.forEach { one ->
            loaders += one.loaders
            one.games.forEach { (loader, range) -> games.putIfAbsent(loader, range) }
            tell(one.id, one.name, one.version, one.authors, one.summary, "")
        }
        var old: String? = null
        // The description Forge read until 1.12, before there were such boxes.
        if (packed == null) entry("mcmod.info")?.let { bytes ->
            runCatching {
                val text = clean(bytes.toString(Charsets.UTF_8)).trim()
                val all = (if (text.startsWith("[")) JSONArray(text) else JSONObject(text).let { it.optJSONArray("modList") ?: JSONArray().put(it) }).objects()
                old = all.firstOrNull()?.optString("mcversion")?.takeIf { "$" !in it }.orEmpty()
                all.forEach { o ->
                    tell(o.optString("modid"), o.optString("name"), o.optString("version"), (o.optJSONArray("authorList") ?: o.optJSONArray("authors")).words().joinToString(", "), o.optString("description"), o.optString("logoFile"))
                }
                if (loaders.add(Loader.FORGE)) games[Loader.FORGE] = old!!.ifEmpty { UNTIL_1_12 }
            }
        }
        entry("nyx.mod.properties")?.let { bytes ->
            loaders += Loader.NYX
            val p = java.util.Properties().apply { load(bytes.inputStream().reader()) }
            tell(p.getProperty("id").orEmpty(), p.getProperty("name").orEmpty(), p.getProperty("version").orEmpty(), p.getProperty("author").orEmpty(), p.getProperty("description").orEmpty(), p.getProperty("icon").orEmpty())
        }
        val manifest = entry("META-INF/MANIFEST.MF")?.let { runCatching { java.util.jar.Manifest(it.inputStream()).mainAttributes }.getOrNull() }
        manifest?.getValue("Embedded-Dependencies-Mod")?.let { inside(listOf(it)) }
        if (Loader.FORGE !in loaders && Loader.NEOFORGE !in loaders) {
            // What starts before the mods has no description of theirs, only the names it is found by.
            if (FORGE_SERVICES.any { entry("META-INF/services/$it") != null }) loaders += Loader.FORGE
            if (NEOFORGE_SERVICES.any { entry("META-INF/services/$it") != null }) loaders += Loader.NEOFORGE
            if (manifest?.getValue("FMLCorePlugin") != null || manifest?.getValue("TweakClass") != null) {
                if (loaders.add(Loader.FORGE)) games[Loader.FORGE] = UNTIL_1_12
                if (old == null) old = ""
            }
        }
        return ModFile(file, loaders, id, name.ifEmpty { plain(file.name).substringBeforeLast('.') }, version, authors, summary, icon, games, needs, ids, old, breaks, versions)
    }

    private const val UNTIL_1_12 = "[1,1.13)"
    private const val TRANSFORMER = "cpw.mods.modlauncher.api.ITransformationService"
    private val FORGE_SERVICES = listOf(
        TRANSFORMER, "net.minecraftforge.forgespi.locating.IModLocator", "net.minecraftforge.forgespi.locating.IDependencyLocator", "net.minecraftforge.fml.loading.moddiscovery.IModLocator",
    )
    private val NEOFORGE_SERVICES = listOf(TRANSFORMER) + listOf(
        "locating.IModLocator", "locating.IModFileCandidateLocator", "locating.IDependencyLocator", "transformation.ClassProcessor", "transformation.ClassProcessorProvider", "earlywindow.GraphicsBootstrapper",
    ).map { "net.neoforged.neoforgespi.$it" }
    private val DESCRIPTIONS = setOf("fabric.mod.json", "quilt.mod.json", "META-INF/mods.toml", "META-INF/neoforge.mods.toml", "META-INF/jarjar/metadata.json")

    fun icon(mod: ModFile): ByteArray? = if (mod.icon.isEmpty()) null else runCatching {
        ZipFile(mod.file).use { zip -> (zip.getEntry(mod.icon.removePrefix("/").removePrefix("./")))?.let { e -> zip.getInputStream(e).use { it.readBytes() } } }
    }.getOrNull()
}

/** What is wrong with the mods of a version, looked at before the game starts. */
object ModCheck {
    enum class Kind { LOADER, MIXED, GAME, MISSING, VERSION, CONFLICT, JAVA, TWICE, PHONE, UNKNOWN }

    data class Issue(
        val kind: Kind, val mod: ModFile,
        /** The loaders it is for, the version it wants, the mod it lacks, needs in another version or doesn't go with, or the other file. */
        val detail: String,
        /** The version it wants of [detail], as the loader writes it, and the one that is there. */
        val wanted: String = "", val present: String = "",
        /** The mod [detail] is, when it is there. */
        val other: ModFile? = null,
    )

    /** Mods that let a loader run another's. */
    private val BRIDGES = setOf("connector", "connectormod")
    /** Mods that break the game on phones. Ixeris says it is not for Android, and the picture stands still with it. */
    private val PHONELESS = setOf("ixeris")
    private val BUILT_IN = setOf(
        "minecraft", "java", "fabricloader", "fabric-loader", "quilt_loader", "quilt_base", "forge", "neoforge", "fml", "javafml", "mixinextras", "mixin", "mcp", "lowcodefml", "optifine",
    )

    fun of(version: InstalledVersion): List<Issue> {
        if (!version.loader.mods) return emptyList()
        val java = version.settings.java.takeIf { it > 0 } ?: runCatching { Components.javaFor(VersionJson.read(version.id).javaMajor) }.getOrDefault(0)
        val mods = ModFiles.list(version).filter { it.on }
        if (version.loader == Loader.NYX && Nyx.wantsForge(mods)) return mixed(version.game, mods, Nyx.mixes(version.game))
        return check(version.loader, version.game, mods, version.takes, version.loaderVersion, java)
    }

    /** The same for Nyx with Forge in it, which runs Fabric's mods only in some versions of Minecraft, and there, after 1.7.10, without Fabric's API. */
    internal fun mixed(game: String, mods: List<ModFile>, mixes: Boolean): List<Issue> {
        val (forge, others) = mods.partition { Loader.FORGE in it.loaders || it.loaders.isEmpty() }
        val fabric = others.filter { Loader.FABRIC in it.loaders }
        val only = forge.filter(Nyx::onlyForge)
        val out = if (!mixes && fabric.size > only.size) only
        else fabric.filter { mod -> !mixes || game != "1.7.10" && mod.needs[Loader.FABRIC].orEmpty().keys.any { it == "fabric" || it.startsWith("fabric-") && it != "fabric-loader" } }
        val rest = mods.filter { it !in out }
        return out.map { Issue(Kind.MIXED, it, if (it in only) Loader.FORGE.title else Loader.FABRIC.title) } +
            if (out === only) check(Loader.NYX, game, rest, listOf(Loader.NYX, Loader.FABRIC)) else check(Loader.NYX, game, rest.filter { it !in fabric }, listOf(Loader.NYX, Loader.FORGE))
    }

    private val FABRIC_LOADER = setOf("fabricloader", "fabric-loader")

    internal fun check(
        loader: Loader, game: String, mods: List<ModFile>, takes: List<Loader> = runs(loader, game), loaderVersion: String = "", java: Int = 0,
    ): List<Issue> {
        val out = mutableListOf<Issue>()
        val here = mods.flatMapTo(HashSet()) { it.ids }
        val bridged = BRIDGES.any { it in here }
        mods.filter { it.id in PHONELESS }.forEach { out += Issue(Kind.PHONE, it, "") }
        for (mod in mods) {
            if (mod.loaders.isEmpty()) {
                // A library, or a very old mod: nothing says what it is for.
                continue
            }
            val runs = takes.firstOrNull { it in mod.loaders }
            if (runs == null) {
                if (!(bridged && Loader.FABRIC in mod.loaders)) out += Issue(Kind.LOADER, mod, mod.loaders.joinToString(", ") { it.title })
                continue
            }
            // Forge read nothing newer than that until 1.12.
            if (runs == Loader.FORGE && mod.old != null && Mojang.compare(game, "1.13") < 0) {
                // One file for many versions says one of them there.
                if (mod.loaders.size == 1 && !GameRange.hadOld(mod.old, game)) out += Issue(Kind.GAME, mod, mod.old)
                continue
            }
            val wanted = mod.games[runs].orEmpty()
            if (wanted.isNotEmpty() && (listOf(game) + taken(runs, game)).none { GameRange.has(wanted, it) }) out += Issue(Kind.GAME, mod, wanted)
            mod.needs[runs].orEmpty().keys.filter { it !in BUILT_IN && it !in here && !(it == "fabric" && "fabric-api" in here) }.forEach { out += Issue(Kind.MISSING, mod, it, mod.needs[runs]!![it].orEmpty()) }
            if (runs == Loader.NYX) continue
            for ((id, wanted) in mod.needs[runs].orEmpty()) {
                if (id in FABRIC_LOADER && loader == Loader.FABRIC) {
                    if (GameRange.misses(wanted, loaderVersion)) out += Issue(Kind.VERSION, mod, Loader.FABRIC.title, wanted, loaderVersion)
                } else if (id == "java" && runs == Loader.FABRIC) {
                    if (java > 0 && GameRange.misses(wanted, java.toString())) out += Issue(Kind.JAVA, mod, GameRange.words(wanted), wanted, java.toString())
                } else {
                    if (id in BUILT_IN || id in mod.ids) continue
                    val there = mods.filter { id in it.ids }
                    if (there.isNotEmpty() && there.all { one -> one.versions[id]?.let { GameRange.misses(wanted, it) } == true })
                        out += Issue(Kind.VERSION, mod, there[0].takeIf { it.id == id }?.name ?: id, wanted, there[0].versions[id].orEmpty(), there[0])
                }
            }
            for ((id, broken) in mod.breaks[runs].orEmpty()) {
                val other = mods.firstOrNull { it !== mod && it.id == id } ?: continue
                val version = other.versions[id]
                if (broken == "*" || broken.isEmpty() || version != null && !GameRange.misses(broken, version)) out += Issue(Kind.CONFLICT, mod, other.name, broken, version.orEmpty(), other)
            }
        }
        mods.filter { it.id.isNotEmpty() && it.loaders.isNotEmpty() }.groupBy { it.id }.values.filter { it.size > 1 }.forEach { same ->
            same.drop(1).forEach { out += Issue(Kind.TWICE, it, ModFiles.plain(same[0].file.name)) }
        }
        return out
    }

    /** The descriptions [loader] reads, the best first. */
    internal fun runs(loader: Loader, game: String): List<Loader> = when (loader) {
        Loader.QUILT -> listOf(Loader.QUILT, Loader.FABRIC)
        // Its first versions read Forge's description, and 1.20.1's runs Forge's mods.
        Loader.NEOFORGE -> if (Mojang.compare(game, "1.20.4") <= 0) listOf(Loader.NEOFORGE, Loader.FORGE) else listOf(Loader.NEOFORGE)
        else -> listOf(loader)
    }

    /** The older versions whose mods [loader] takes on [game] too (its own `VersionSupportMatrix`). */
    private fun taken(loader: Loader, game: String): List<String> = when (loader) {
        Loader.FORGE -> when (game) {
            "1.16.4" -> listOf("1.16.3")
            "1.16.5" -> listOf("1.16.4", "1.16.3")
            "1.19.2" -> listOf("1.19.1")
            "1.21.1" -> listOf("1.21")
            else -> emptyList()
        }
        Loader.NEOFORGE -> when (game) {
            "1.21.1" -> listOf("1.21")
            "1.21.8" -> listOf("1.21.7")
            else -> emptyList()
        }
        else -> emptyList()
    }

    /** Whether [mod] is for [version] by loader and by game. */
    fun fits(mod: ModFile, version: InstalledVersion): Boolean =
        mod.loaders.isEmpty() || check(version.loader, version.game, listOf(mod), version.takes).none { it.kind == Kind.LOADER || it.kind == Kind.GAME }
}

/** Requirements on Minecraft's version as the loaders write them: Fabric's `>=1.20.1 <1.21`,
 * `~1.21`, `1.20.x`, and Forge's `[1.20,1.21)`. */
object GameRange {
    fun has(range: String, game: String): Boolean {
        val text = signs(range.trim()).replace(Regex("([<>=~^])\\s+"), "$1")
        if (text.isEmpty() || text == "*") return true
        val version = numbers(game)
        if (version.isEmpty()) return true
        return runCatching {
            if (text.startsWith("[") || text.startsWith("(")) maven(text, version) else text.split("||").any { any -> any.trim().split(Regex("[\\s,]+(?=[<>=~^\\d*])")).all { term(it.trim(), version) } }
        }.getOrDefault(true)
    }

    /** Whether [version] is clearly out of [range]: what can't be told is taken for right. */
    fun misses(range: String, version: String): Boolean {
        if (version.firstOrNull()?.isDigit() != true || range.isBlank()) return false
        // Before and after a release there are others, whose order only the loader knows.
        if ('-' in version.substringBefore('+') && numbers(version).let { v -> Regex("\\d+(?:\\.\\d+)*").findAll(range).any { compare(numbers(it.value), v) == 0 } }) return false
        return !has(range, version)
    }

    fun newer(a: String, b: String): Boolean = compare(numbers(a), numbers(b)) > 0

    /** What [words] wrote, back as a requirement. */
    private fun signs(text: String): String = if (WORDS.none { it in text } && !text.endsWith("+")) text
    else text.replace(Regex("(\\S+) – (\\S+)"), ">=$1 <$2").replace(Regex("([\\w.-]+)\\+(?=\\s|$)"), ">=$1").replace("≤ ", "<=").replace(" / ", "||")

    private val WORDS = listOf(" – ", "+ ", "≤ ", " / ")

    /** A requirement for people: `0.8.x`, `25+`, `2.0 – 3`. */
    fun words(range: String): String {
        val text = range.trim()
        if (text.isEmpty() || text == "*") return ""
        Regex("[\\[(]([^,\\])]*),([^\\])]*)[\\])]").matchEntire(text)?.let { m ->
            val low = m.groupValues[1].trim().trim('?', '-')
            val high = m.groupValues[2].trim().trim('?', '-')
            return if (low.isEmpty() && high.isEmpty()) "" else if (high.isEmpty()) "$low+" else if (low.isEmpty()) "< $high" else if (low == high) low else "$low – $high"
        }
        return text.split("||").joinToString(" / ") { any ->
            any.trim().trim('[', ']').split(Regex("[\\s,]+(?=[<>=~^])")).joinToString(" ") { one -> if (one.startsWith(">=")) one.drop(2).trim().trimEnd('-') + "+" else one.trimEnd('-') }
        }
    }

    /** The same for `mcmod.info`, which no loader checked and mods filled in as they liked: `1.12`, `1.8-1.12.2`. */
    fun hadOld(text: String, game: String): Boolean {
        val all = Regex("\\d+(?:\\.\\d+)+").findAll(text).map { numbers(it.value) }.toList()
        val version = numbers(game)
        if (all.isEmpty() || version.size < 2 || all.any { it.take(2) == version.take(2) }) return true
        return all.size > 1 && compare(version, all.first()) >= 0 && compare(version, all.last()) <= 0
    }

    private fun numbers(text: String): List<Int> = Regex("\\d+").findAll(text.substringBefore('-').substringBefore('+')).map { it.value.toInt() }.toList()

    private fun compare(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) (a.getOrElse(i) { 0 }).compareTo(b.getOrElse(i) { 0 }).let { if (it != 0) return it }
        return 0
    }

    private fun term(term: String, version: List<Int>): Boolean {
        if (term.isEmpty() || term == "*") return true
        val sign = term.takeWhile { it in "<>=~^" }
        val rest = term.drop(sign.length).trim()
        val wanted = numbers(rest)
        if (wanted.isEmpty()) return true
        val open = rest.endsWith(".x") || rest.endsWith(".X") || rest.endsWith(".*")
        return when (sign) {
            ">=" -> compare(version, wanted) >= 0
            "<=" -> compare(version, wanted) <= 0
            ">" -> compare(version, wanted) > 0
            "<" -> compare(version, wanted) < 0
            "~" -> compare(version, wanted) >= 0 && version.take(2) == (wanted + 0).take(2)
            "^" -> compare(version, wanted) >= 0 && version.first() == wanted.first()
            else -> if (open) version.take(wanted.size) == wanted else compare(version, wanted) == 0
        }
    }

    private fun maven(text: String, version: List<Int>): Boolean =
        Regex("([\\[(])([^\\])]*)([\\])])").findAll(text).any { m ->
            val (open, inside, close) = m.destructured
            if (',' !in inside) return@any compare(version, numbers(inside)) == 0
            val low = numbers(inside.substringBefore(','))
            val high = numbers(inside.substringAfter(','))
            (low.isEmpty() || compare(version, low).let { if (open == "[") it >= 0 else it > 0 }) &&
                (high.isEmpty() || compare(version, high).let { if (close == "]") it <= 0 else it < 0 })
        }
}
