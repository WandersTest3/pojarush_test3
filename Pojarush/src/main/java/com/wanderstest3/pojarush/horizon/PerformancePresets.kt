package com.wanderstest3.pojarush.horizon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Sodium-style performance presets, read from `assets/performance-presets.json`.
 *
 * Each preset overrides a subset of the engine's `horizon-graphics.txt` (the `graphics` map)
 * and Minecraft's `options.txt` (the `options` map). Applying a preset is idempotent and only
 * touches the keys it lists, so anything the player changed by hand afterwards is kept — a
 * preset is a starting point, not a lock.
 */
object PerformancePresets {
    private const val PREFS = "pojarush_presets"
    private const val KEY_SELECTED = "selected"

    data class Preset(
        val id: String,
        val name: String,
        val desc: String,
        val graphics: Map<String, String>,
        val options: Map<String, String>,
    )

    fun list(context: Context): List<Preset> = parse(assets(context))

    fun find(context: Context, id: String): Preset? = list(context).firstOrNull { it.id == id }

    /** The preset the player picked last, or "" when none was picked (or it no longer exists). */
    fun selected(context: Context): String =
        prefs(context).getString(KEY_SELECTED, "").orEmpty().takeIf { id -> list(context).any { it.id == id } } ?: ""

    fun select(context: Context, id: String) {
        prefs(context).edit().putString(KEY_SELECTED, id).apply()
    }

    /** Writes the preset's graphics and options overrides into the game's live settings. */
    fun apply(context: Context, id: String): Boolean {
        val preset = find(context, id) ?: return false
        applyToFile(File(HorizonManager.gameDir, "horizon-graphics.txt"), preset.graphics)
        applyToFile(File(HorizonManager.gameDir, "options.txt"), preset.options)
        return true
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun assets(context: Context): String =
        context.assets.open("performance-presets.json").bufferedReader().use { it.readText() }

    /** Parses the presets document. Entries without an `id` are skipped, not fatal. */
    internal fun parse(text: String): List<Preset> {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("presets") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").trim()
            if (id.isEmpty()) return@mapNotNull null
            Preset(
                id = id,
                name = o.optString("name", id),
                desc = o.optString("desc", ""),
                graphics = o.optJSONObject("graphics")?.toMap() ?: emptyMap(),
                options = o.optJSONObject("options")?.toMap() ?: emptyMap(),
            )
        }
    }

    /** Replaces each listed key's value, appending keys that are not there yet. Idempotent: the
     * result of applying [overrides] twice is the same as applying them once. */
    internal fun mergeLines(lines: List<String>, overrides: Map<String, String>): List<String> {
        val out = ArrayList<String>(lines.size + overrides.size)
        val seen = HashSet<String>()
        for (line in lines) {
            val key = line.substringBefore(':')
            if (key in overrides && key !in seen) {
                seen.add(key)
                out.add("$key:${overrides[key]}")
            } else {
                out.add(line)
            }
        }
        for ((k, v) in overrides) if (k !in seen) out.add("$k:$v")
        return out
    }

    private fun applyToFile(file: File, overrides: Map<String, String>) {
        if (overrides.isEmpty()) return
        file.parentFile?.mkdirs()
        val lines = if (file.isFile) file.readLines() else emptyList()
        file.writeText(mergeLines(lines, overrides).joinToString("\n", postfix = "\n"))
    }

    private fun JSONObject.toMap(): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        keys().forEach { map[it] = this.getString(it) }
        return map
    }
}
