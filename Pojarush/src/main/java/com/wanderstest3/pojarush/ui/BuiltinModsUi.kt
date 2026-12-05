package com.wanderstest3.pojarush.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.HorizonManager
import java.io.File
import java.util.Locale

class BuiltinModConfig(private val id: String, private val defaults: Map<String, Int>) {
    private val file: File get() = File(HorizonManager.modsDir, ".horizon-mod-data/$id/$id.txt")
    private val values = LinkedHashMap<String, String>()

    init {
        defaults.forEach { (k, v) -> values[k] = v.toString() }
        runCatching {
            file.readLines().forEach { line ->
                val t = line.trim()
                if (t.isEmpty() || t.startsWith("#")) return@forEach
                val k = t.substringBefore('=', "").trim()
                if (k.isNotEmpty()) values[k] = t.substringAfter('=').trim()
            }
        }
    }

    operator fun get(key: String): Int = values[key]?.toIntOrNull() ?: defaults[key] ?: 0

    operator fun set(key: String, value: Int) {
        values[key] = value.toString()
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(values.entries.joinToString("") { "${it.key}=${it.value}\n" })
        }
    }

    fun reset(keys: Collection<String>) = keys.forEach { k -> defaults[k]?.let { set(k, it) } }
}

private val FPS_DEFAULTS = linkedMapOf(
    "show" to 1, "scale" to 100, "x" to 320, "y" to 0, "pad" to 4,
    "opacity" to 50, "lows" to 0, "background" to 1, "color" to 4,
)
private val ZOOM_DEFAULTS = linkedMapOf("level" to 8, "speed" to 6, "step" to 2, "toggle" to 0, "steady" to 1)
private val ZOOM_STEPS = listOf(1.10f, 1.25f, 1.50f, 2.00f, 3.00f, 4.00f)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FpsCounterSettings() {
    val config = remember { BuiltinModConfig("pojarush_fps", FPS_DEFAULTS) }
    var version by remember { mutableIntStateOf(0) }
    fun put(key: String, value: Int) {
        config[key] = value
        version++
    }
    PojarushCard {
        CardTitle(stringResource(R.string.fps_title))
        Hint(stringResource(R.string.builtin_hint))
        androidx.compose.runtime.key(version) {
            SettingSwitch(stringResource(R.string.fps_show), config["show"] == 1) { put("show", if (it) 1 else 0) }
            SettingSlider(
                stringResource(R.string.fps_size), config["scale"].toFloat(), 25f..200f, 5f,
                { "${it.toInt()}%" }, default = 100f,
            ) { put("scale", Math.round(it / 5f) * 5) }
            SettingSwitch(stringResource(R.string.fps_background), config["background"] == 1) { put("background", if (it) 1 else 0) }
            SettingSlider(
                stringResource(R.string.fps_opacity), config["opacity"].toFloat(), 0f..100f, 5f,
                { "${it.toInt()}%" }, default = 50f,
            ) { put("opacity", Math.round(it)) }
            SettingSlider(
                stringResource(R.string.fps_padding), config["pad"].toFloat(), 0f..32f, 1f,
                { it.toInt().toString() }, default = 4f,
            ) { put("pad", Math.round(it)) }
            SettingSwitch(stringResource(R.string.fps_lows), config["lows"] == 1) { put("lows", if (it) 1 else 0) }
            Text(stringResource(R.string.fps_color), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(R.string.fps_color_white, R.string.fps_color_purple, R.string.fps_color_green, R.string.fps_color_yellow, R.string.fps_color_by_fps)
                    .forEachIndexed { i, label ->
                        FilterChip(selected = config["color"] == i, onClick = { put("color", i) }, label = { Text(stringResource(label)) })
                    }
            }
            Text(stringResource(R.string.fps_position), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    Triple(R.string.fps_top_left, 0, 0),
                    Triple(R.string.fps_top_center, 500, 0),
                    Triple(R.string.fps_top_right, 1000, 0),
                    Triple(R.string.fps_bottom_left, 0, 1000),
                    Triple(R.string.fps_bottom_right, 1000, 1000),
                ).forEach { (label, x, y) ->
                    FilterChip(
                        selected = config["x"] == x && config["y"] == y,
                        onClick = { config["x"] = x; put("y", y) },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
            Hint(stringResource(R.string.fps_drag_hint))
            OutlinedButton(onClick = { config.reset(FPS_DEFAULTS.keys); version++ }) { Text(stringResource(R.string.builtin_reset)) }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ZoomSettings() {
    val config = remember { BuiltinModConfig("pojarush_zoom", ZOOM_DEFAULTS) }
    var version by remember { mutableIntStateOf(0) }
    fun put(key: String, value: Int) {
        config[key] = value
        version++
    }
    PojarushCard {
        CardTitle(stringResource(R.string.zoom_title))
        Hint(stringResource(R.string.builtin_hint))
        androidx.compose.runtime.key(version) {
            SettingSlider(
                stringResource(R.string.zoom_distance), config["level"].toFloat(), 2f..30f, 1f,
                { "${it.toInt()}x" }, default = 8f,
            ) { put("level", Math.round(it)) }
            SettingSlider(
                stringResource(R.string.zoom_speed), config["speed"].toFloat(), 1f..10f, 1f,
                { it.toInt().toString() }, default = 6f,
            ) { put("speed", Math.round(it)) }
            Text(stringResource(R.string.zoom_wheel_step), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ZOOM_STEPS.forEachIndexed { i, step ->
                    FilterChip(
                        selected = config["step"] == i,
                        onClick = { put("step", i) },
                        label = { Text(String.format(Locale.ROOT, "%.2fx", step)) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.zoom_key_mode), style = MaterialTheme.typography.bodyMedium)
                FilterChip(selected = config["toggle"] == 0, onClick = { put("toggle", 0) }, label = { Text(stringResource(R.string.zoom_hold)) })
                FilterChip(selected = config["toggle"] == 1, onClick = { put("toggle", 1) }, label = { Text(stringResource(R.string.zoom_toggle)) })
            }
            SettingSwitch(stringResource(R.string.zoom_steady), config["steady"] == 1) { put("steady", if (it) 1 else 0) }
            OutlinedButton(onClick = { config.reset(ZOOM_DEFAULTS.keys); version++ }) { Text(stringResource(R.string.builtin_reset)) }
        }
    }
}
