package com.wanderstest3.pojarush.horizon

import android.content.Context
import java.io.File

/** The game's settings as Pojarush has them (`assets/game-defaults`): written for whoever installs
 * it and, once, with 3.0.0, over the ones people had. What is personal stays: keys, language,
 * resource packs, the shader pack and the skin's parts aren't in those files. */
object GameDefaults {
    private val marker: File get() = File(HorizonManager.gameDir, ".pojarush-settings")

    fun apply(context: Context) {
        HorizonManager.gameDir.mkdirs()
        // Marked first: what the player changes from here on is never written over again.
        if (runCatching { marker.createNewFile() }.getOrDefault(false).not()) return
        runCatching { modSettings() }
        context.assets.list("game-defaults").orEmpty().forEach { name -> runCatching { write(context, name) } }
    }

    /** Where the game reads them from, for the options that go back to them. */
    fun folder(context: Context): File {
        val folder = File(context.filesDir, "game-defaults").apply { mkdirs() }
        context.assets.list("game-defaults").orEmpty().forEach { name ->
            runCatching {
                val text = lines(context, name).joinToString("\n", postfix = "\n")
                val file = File(folder, name)
                if (!file.isFile || file.readText() != text) file.writeText(text)
            }
        }
        return folder
    }

    private fun lines(context: Context, name: String): List<String> =
        context.assets.open("game-defaults/$name").bufferedReader().useLines { it.toList() }
            // Six chunk threads are for eight cores; on fewer the game counts them itself.
            .filterNot { it.startsWith("workers:") && Runtime.getRuntime().availableProcessors() < 8 }

    private fun write(context: Context, name: String) {
        val wanted = lines(context, name)
        val file = File(HorizonManager.gameDir, name)
        val keys = wanted.mapTo(HashSet()) { it.substringBefore(':') }
        val kept = if (file.isFile) file.readLines().filter { it.substringBefore(':') !in keys } else emptyList()
        file.writeText((kept + wanted).joinToString("\n", postfix = "\n"))
    }

    /** What the zoom and the FPS counter were set to while they were mods. */
    private fun modSettings() {
        val file = File(HorizonManager.gameDir, "horizon-pojarush.txt")
        if (file.exists()) return
        fun settings(id: String) = File(HorizonManager.modDataDir, "$id/$id.txt").takeIf { it.isFile }?.readLines().orEmpty()
            .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        val zoom = settings("pojarush_zoom").mapKeys { (key, _) -> if (key == "toggle") "zoom.key" else "zoom.$key" }
        val fps = settings("pojarush_fps").mapKeys { (key, _) ->
            when (key) {
                "show" -> "fps"
                "scale" -> "fps.size"
                else -> "fps.$key"
            }
        }
        val lines = (zoom.toList() + fps.toList()).map { (key, value) -> "$key:$value" }
        if (lines.isNotEmpty()) file.writeText(lines.joinToString("\n", postfix = "\n"))
    }
}
