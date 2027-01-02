package com.wanderstest3.pojarush.javaedition

import java.io.File
import java.util.zip.ZipFile

/** Why the game closed, read from what it wrote before: the cause, and what the player can do about it. */
object JavaDoctor {
    enum class Cause { MODS, MOD, JAVA, MEMORY, FEW_MEMORY, BROKEN, GRAPHICS, SPACE }

    data class Finding(
        val cause: Cause,
        /** What the loader said against the mods, for [Cause.MODS]. */
        val issue: ModCheck.Issue? = null,
        /** The mod the error came from. */
        val mod: ModFile? = null,
        /** The Java it asks for, or the damaged file. */
        val detail: String = "",
    )

    private const val TAIL = 600_000L

    private fun text(file: File): String = runCatching {
        file.inputStream().use { input ->
            if (file.length() > TAIL) input.skip(file.length() - TAIL)
            input.readBytes().toString(Charsets.UTF_8)
        }
    }.getOrDefault("")

    /** What made [version] close in the run that [started] then. */
    fun look(version: InstalledVersion, started: Long): List<Finding> {
        fun newest(folder: String, start: String = "") = File(version.gameDir, folder).listFiles { f -> f.isFile && f.name.startsWith(start) }.orEmpty().maxByOrNull { it.lastModified() }?.takeIf { it.lastModified() >= started }
        val log = File(version.gameDir, "logs/pojarush.log").takeIf { it.lastModified() >= started }?.let(::text).orEmpty()
        val report = newest("crash-reports")?.let(::text).orEmpty()
        val machine = newest("logs", "hs_err_pid")?.let(::text).orEmpty()
        return read(log, report, machine, if (version.loader.mods) ModFiles.list(version).filter { it.on } else emptyList())
    }

    internal fun read(log: String, report: String, machine: String, mods: List<ModFile>): List<Finding> {
        val all = log + "\n" + report
        val told = loader(all, mods)
        if (told.isNotEmpty()) return told.map { Finding(Cause.MODS, it) }
        Regex("class file version (\\d+)\\.\\d+\\), this version of the Java Runtime only").findAll(all).lastOrNull()?.let { m ->
            return listOf(Finding(Cause.JAVA, detail = (m.groupValues[1].toInt() - 44).toString(), mod = Regex("UnsupportedClassVersionError: (\\S+) has been").find(all)?.let { owner(it.groupValues[1].replace('.', '/'), mods) }))
        }
        if ("No space left on device" in all || "ENOSPC" in all) return listOf(Finding(Cause.SPACE))
        if ("OutOfMemoryError: unable to create native thread" in all || "There is insufficient memory for the Java Runtime Environment" in machine || "Native memory allocation (mmap) failed" in all) return listOf(Finding(Cause.FEW_MEMORY))
        val cause = failure(report.ifBlank { log })
        if ("OutOfMemoryError" in cause) return listOf(Finding(Cause.MEMORY))
        Regex("(?:zip END header not found|error in opening zip file|invalid LOC header|invalid END header|ZipException).*").find(cause)?.let {
            val named = Regex("([^/\\\\\\s:'\"]+\\.jar)").findAll(cause).map { m -> m.value }.firstOrNull { name -> mods.any { it.file.name == name } } ?: broken(mods)
            if (named != null) return listOf(Finding(Cause.BROKEN, detail = named, mod = mods.firstOrNull { it.file.name == named }))
        }
        if (WINDOW.containsMatchIn(cause)) return listOf(Finding(Cause.GRAPHICS))
        return blamed(cause, mods)?.let { listOf(Finding(Cause.MOD, mod = it)) } ?: emptyList()
    }

    private val WINDOW = Regex("GLFW error 6554\\d|Failed to create (?:the )?(?:GLFW )?window|Pixel format not accelerated|No OpenGL context|GL30?\\.? ?is not supported|GLX: |Could not create context|Timed out trying to setup the Game Window|SDL_CreateWindow")

    /** The last error with its causes: from the report, or from where the log says that it is over. */
    private fun failure(text: String): String {
        val described = text.lastIndexOf("\nDescription: ")
        if (described >= 0) return text.substring(described).substringBefore("\n-- System Details --")
        val lines = text.lines()
        val last = lines.indexOfLast { EXCEPTION.containsMatchIn(it) && !it.trimStart().startsWith("at ") && "Caused by" !in it }
        return if (last < 0) "" else lines.drop(last).take(400).joinToString("\n")
    }

    private val EXCEPTION = Regex("[a-z]\\w*\\.[\\w.]*(?:Exception|Error|Throwable)\\b")

    /** The mod an error came from: what the mixins and their methods are named after, or whose class it went through. */
    private fun blamed(cause: String, mods: List<ModFile>): ModFile? {
        if (cause.isBlank() || mods.isEmpty()) return null
        fun known(id: String) = mods.firstOrNull { it.id == id } ?: mods.firstOrNull { id in it.ids }
        Regex("from mod ([\\w-]+)").findAll(cause).firstNotNullOfOrNull { known(it.groupValues[1]) }?.let { return it }
        Regex("Mixin \\[([^\\]:]+\\.json):|in config \\[([^\\]]+\\.json)\\]").findAll(cause).firstNotNullOfOrNull { m -> holder(m.groupValues.drop(1).first { it.isNotEmpty() }, mods) }?.let { return it }
        // Fabric and Forge name the mods they suspect.
        Regex("(?:provided by|Mod File: |Failure message: |entrypoint.* provided by) ?'?([\\w.+-]+)'?").findAll(cause).firstNotNullOfOrNull { m -> known(m.groupValues[1]) ?: mods.firstOrNull { it.file.name == m.groupValues[1] } }?.let { return it }
        for (line in cause.lines()) {
            val frame = Regex("^\\s*at (?:[\\w.@-]*/+)*([\\w.$]+)\\.([\\w$<>]+)\\(").find(line) ?: continue
            Regex("^\\w+\\$\\w{6}\\$([\\w-]+)\\$").find(frame.groupValues[2])?.let { m -> known(m.groupValues[1])?.let { return it } }
            val name = frame.groupValues[1].replace('.', '/')
            if (GAME.none { name.startsWith(it) }) owner(name, mods)?.let { return it }
        }
        return null
    }

    private val GAME = listOf(
        "net/minecraft/", "com/mojang/", "java/", "javax/", "jdk/", "sun/", "com/sun/", "org/lwjgl/", "net/fabricmc/loader/", "org/quiltmc/loader/", "org/spongepowered/asm/", "cpw/mods/", "net/minecraftforge/",
        "net/neoforged/", "io/netty/", "it/unimi/", "com/google/", "org/apache/", "org/slf4j/", "com/llamalad7/", "org/objectweb/", "net/fabricmc/fabric/", "com/wanderstest3/",
    )

    private fun owner(name: String, mods: List<ModFile>): ModFile? = holder(name.substringBefore('$') + ".class", mods) ?: holder("$name.class", mods)

    private fun holder(entry: String, mods: List<ModFile>): ModFile? = mods.firstOrNull { mod -> runCatching { ZipFile(mod.file).use { it.getEntry(entry) != null } }.getOrDefault(false) }

    private fun broken(mods: List<ModFile>): String? = mods.firstOrNull { runCatching { ZipFile(it.file).close() }.isFailure }?.file?.name

    /** What Fabric, Quilt, Forge and NeoForge write when the mods don't go together. */
    internal fun loader(text: String, mods: List<ModFile>): List<ModCheck.Issue> {
        val out = LinkedHashMap<String, ModCheck.Issue>()
        fun find(id: String, name: String = id): ModFile = mods.firstOrNull { it.id == id } ?: mods.firstOrNull { it.name == name } ?: mods.firstOrNull { id in it.ids }
            ?: ModFile(File(name), emptySet(), id, name.ifEmpty { id }, "", "", "", "", emptyMap(), emptyMap(), setOf(id))
        fun add(who: ModFile, id: String, name: String, wanted: String, present: String?, conflict: Boolean = false) {
            val other = mods.firstOrNull { it.id == id }
            val kind = when {
                conflict -> ModCheck.Kind.CONFLICT
                id == "minecraft" -> ModCheck.Kind.GAME
                id == "java" -> ModCheck.Kind.JAVA
                present == null && other == null && id !in LOADERS -> ModCheck.Kind.MISSING
                else -> ModCheck.Kind.VERSION
            }
            val detail = when (kind) {
                ModCheck.Kind.GAME, ModCheck.Kind.JAVA -> wanted
                ModCheck.Kind.MISSING -> id
                else -> other?.name ?: LOADERS[id] ?: name
            }
            out.putIfAbsent("${who.id} $id", ModCheck.Issue(kind, who, detail, wanted, present ?: other?.version.orEmpty(), other))
        }
        Regex("Mod '([^']*)' \\(([^)]+)\\) \\S+ (requires|is incompatible with) (.+?) of (?:(?:mod )?'([^']*)' \\(([^)]+)\\)|([\\w.-]+)), (?:which is missing|(?:but only the wrong version is|yet a conflicting version is) present: (.+?)|.+?)!").findAll(text).forEach { m ->
            val (name, id, verb, wanted, otherName, other, plain, present) = m.destructured
            add(find(id, name), other.ifEmpty { plain }, otherName.ifEmpty { plain }, phrase(wanted), present.ifEmpty { null }, verb != "requires")
        }
        // Quilt, in its report: the mods' names, and the file under it.
        Regex("(?m)^(?!.*Mod ')(.+?) (requires|breaks) (?:any version|all versions|version ([\\[(][^\\])]*[\\])])) of ([\\w.-]+), which is (?:missing|present)!").findAll(text).forEach { m ->
            val (name, verb, wanted, other) = m.destructured
            if (Regex("\\d+ mods").matches(name)) return@forEach
            add(find(name, name), other, other, GameRange.words(wanted), null, verb == "breaks")
        }
        Regex("Mod ID: '([^']+)', Requested by: '([^']+)', Expected range: '([^']*)', Actual version: '([^']*)'").findAll(text).forEach { m ->
            val (id, who, wanted, present) = m.destructured
            add(find(who), id, id, GameRange.words(wanted), present.takeIf { it != "[MISSING]" })
        }
        Regex("Mod (?:§.)?([\\w-]+)(?:§.)* requires (?:§.)?([\\w-]+)(?:§.)* (?:§.)?(.+?)(?:§r)?\\s*\\R\\s*(?:§.)*Currently, (?:§.)*[\\w-]+(?:§.)* is (?:§.)*(not installed|.+?)(?:§.|\\R|$)").findAll(text).forEach { m ->
            val (who, id, wanted, present) = m.destructured
            add(find(who), id, id, phrase(wanted), present.takeIf { it != "not installed" })
        }
        Regex("MissingModsException: Mod (\\S+) \\([^)]*\\) requires \\[(.+?)\\](?:\\R|$)").findAll(text).forEach { m ->
            m.groupValues[2].split(Regex(",\\s*(?=[\\w-]+@?)(?![^\\[(]*[\\])])")).forEach { one -> add(find(m.groupValues[1]), one.substringBefore('@').trim(), one.substringBefore('@').trim(), GameRange.words(one.substringAfter('@', "")), null) }
        }
        return out.values.toList()
    }

    private val LOADERS = mapOf("fabricloader" to "Fabric Loader", "quilt_loader" to "Quilt Loader", "forge" to "Forge", "neoforge" to "NeoForge")

    /** A version as the loaders tell it in English, in signs that need no language. */
    internal fun phrase(text: String): String {
        val one = text.trim()
        Regex("any version between (\\S+) \\(\\w+\\) and (\\S+) \\(\\w+\\)").find(one)?.let { return "${it.groupValues[1]} – ${it.groupValues[2]}" }
        Regex("(?:any )?(?:version )?(\\S+) (?:or later|or above)").find(one)?.let { return it.groupValues[1] + "+" }
        Regex("any version (?:before|below) (\\S+)").find(one)?.let { return "< " + it.groupValues[1] }
        Regex("any version after (\\S+)").find(one)?.let { return "> " + it.groupValues[1] }
        Regex("(\\S+) or (?:earlier|below)").find(one)?.let { return "≤ " + it.groupValues[1] }
        Regex("any (\\S*\\d\\S*) version").find(one)?.let { return it.groupValues[1] }
        if (one == "any version") return ""
        return one.removePrefix("version ")
    }
}
