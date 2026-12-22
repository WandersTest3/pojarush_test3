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

    private fun write(context: Context, name: String) {
        val wanted = context.assets.open("game-defaults/$name").bufferedReader().useLines { it.toList() }
            // Six chunk threads are for eight cores; on fewer the game counts them itself.
            .filterNot { it.startsWith("workers:") && Runtime.getRuntime().availableProcessors() < 8 }
        val file = File(HorizonManager.gameDir, name)
        val keys = wanted.mapTo(HashSet()) { it.substringBefore(':') }
        val kept = if (file.isFile) file.readLines().filter { it.substringBefore(':') !in keys } else emptyList()
        file.writeText((kept + wanted).joinToString("\n", postfix = "\n"))
    }

    /** What the zoom, the FPS counter and GGTU were set to while they were mods. */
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
        val ggtuOn = GameFiles.list(PackKind.MOD).any { it.id == "pojarush_ggtu" && it.enabled == true }
        val ggtu = settings("pojarush_ggtu").map { (key, value) ->
            when (key) {
                "enabled" -> "ggtu" to if (ggtuOn) value else "0"
                "temporal" -> "ggtu.rebuild" to value
                // Automatic was 0 and off 1.
                "frames" -> "ggtu.frames" to if (value == "0") "1" else if (value == "1") "0" else value
                else -> "ggtu.$key" to value
            }
        }
        val lines = (zoom.toList() + fps.toList() + ggtu).map { (key, value) -> "$key:$value" }
        if (lines.isNotEmpty()) file.writeText(lines.joinToString("\n", postfix = "\n"))
    }
}
