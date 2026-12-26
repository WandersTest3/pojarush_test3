package com.wanderstest3.pojarush.javaedition

import java.io.File

/** Which LWJGL a version runs with: its own where the launcher has that one's natives, the nearest
 * otherwise. LWJGL 3.3.3 still has everything the versions since 1.13 call. */
object Lwjgl {
    private const val COMMON = "3.3.3"
    private val FILES = mapOf(
        "lwjgl" to ("29589b5f87ed335a6c7e7ee6a5775f81f97ecb84" to 785029L),
        "lwjgl-freetype" to ("a0db6c84a8becc8ca05f9dbfa985edc348a824c7" to 450896L),
        "lwjgl-glfw" to ("efa1eb78c5ccd840e9f329717109b5e892d72f8e" to 135546L),
        "lwjgl-jemalloc" to ("b543467b7ff3c6920539a88ee602d34098628be5" to 43896L),
        "lwjgl-openal" to ("daada81ceb5fc0c291fbfdd4433cb8d9423577f2" to 110586L),
        "lwjgl-opengl" to ("02f6b0147078396a58979125a4c947664e98293a" to 929192L),
        "lwjgl-stb" to ("25dd6161988d7e65f71d5065c99902402ee32746" to 120283L),
        "lwjgl-tinyfd" to ("82d755ca94b102e9ca77283b9e2dc46d1b15fbe5" to 13400L),
    )

    /** The version file's own LWJGL: `2.9.4-nightly-20150209`, `3.2.2`, `3.4.3-mojang`. */
    private fun asked(version: VersionJson): String =
        version.libraries.firstOrNull { it.group == "org.lwjgl" && it.artifact == "lwjgl" }?.version
            ?: version.libraries.firstOrNull { it.group == "org.lwjgl.lwjgl" && it.artifact == "lwjgl" }?.version ?: "2.9.4"

    /** The folder of the natives it needs: `lwjgl-3.3.3`, or `lwjgl-2` for the versions up to 1.12.2. */
    fun natives(version: VersionJson): String {
        val asked = asked(version)
        if (asked.startsWith("2.")) return "lwjgl-2"
        val numbers = asked.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        return when {
            numbers[0] == 3 && numbers.getOrElse(1) { 0 } < 4 -> "lwjgl-$COMMON"
            numbers.getOrElse(2) { 0 } < 3 -> "lwjgl-3.4.1"
            else -> "lwjgl-3.4.3"
        }
    }

    fun usesSdl(version: VersionJson) = version.libraries.any { it.group == "org.lwjgl" && it.artifact == "lwjgl-sdl" }

    /** [version]'s libraries, with LWJGL's jars being the ones the natives are for. */
    fun replace(version: VersionJson): List<VersionJson.Library> {
        val natives = natives(version)
        if (natives == "lwjgl-2") return version.libraries.filter { it.group != "org.lwjgl.lwjgl" }
        if (natives != "lwjgl-$COMMON") return version.libraries
        return version.libraries.mapNotNull { library ->
            if (library.group != "org.lwjgl") return@mapNotNull library
            val (sha1, size) = FILES[library.artifact] ?: return@mapNotNull null
            val name = "org.lwjgl:${library.artifact}:$COMMON"
            val path = VersionJson.path(name)
            VersionJson.Library(name, path, Mojang.LIBRARIES + path, sha1, size)
        }.distinctBy { it.key }
    }

    /** The jars of LWJGL 2 with the launcher's window, which come with the natives. */
    fun jars(version: VersionJson, engine: File): List<File> =
        if (natives(version) == "lwjgl-2") File(engine, "lwjgl-2").listFiles { f -> f.extension == "jar" }.orEmpty().sorted() else emptyList()
}
