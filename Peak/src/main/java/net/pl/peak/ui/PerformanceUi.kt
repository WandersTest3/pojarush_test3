package net.pl.peak.ui

import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.pl.peak.R

/** The launcher's new Performance screen: pick a mode (PvP / FPS / Survival / Balanced) or tune
 * the Sodium-style culling and FPS-boost options yourself. Changes apply on the next launch. */
@Composable
fun PerformancePresetsPage() {
    val context = LocalContext.current
    var values by remember { mutableStateOf(PerformancePresets.valuesFor(context)) }
    var preset by remember { mutableStateOf(PerformancePresets.currentPreset(context)) }

    val settings = remember { net.pl.peak.controls.ControlSettings(context) }
    var uncapped by remember { mutableStateOf(settings.uncappedFps) }
    var advanced by rememberSaveable { mutableStateOf(false) }

    fun refresh() {
        values = PerformancePresets.valuesFor(context)
        preset = PerformancePresets.currentPreset(context)
    }
    fun pick(id: String) { PerformancePresets.applyPreset(context, id); refresh() }
    fun set(key: String, value: String) { PerformancePresets.setOverride(context, key, value); refresh() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PeakCard {
            Text(
                stringResource(R.string.perf_dashboard_eyebrow),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            CardTitle(stringResource(R.string.perf_title))
            Hint(stringResource(R.string.perf_desc))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PerformancePresets.presets().take(2).forEach { p -> PresetTile(p, preset == p.id, Modifier.weight(1f)) { pick(p.id) } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PerformancePresets.presets().takeLast(2).forEach { p -> PresetTile(p, preset == p.id, Modifier.weight(1f)) { pick(p.id) } }
            }
            if (preset == "custom") {
                Text(
                    stringResource(R.string.perf_custom_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }

        PeakCard {
            val active = PerformancePresets.presets().firstOrNull { it.id == preset }
            Text(
                active?.let { stringResource(it.label) } ?: stringResource(R.string.perf_custom_label),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                if (values[PerfKeys.DYNAMIC_RESOLUTION] == "true")
                    stringResource(R.string.perf_summary_dynamic, values[PerfKeys.TARGET_FPS] ?: "60")
                else stringResource(R.string.perf_summary_fixed),
                style = MaterialTheme.typography.bodyMedium,
            )
            Hint(stringResource(R.string.perf_measure_note))
        }

        PeakCard {
            CardTitle(stringResource(R.string.perf_fps_title))
            Hint(stringResource(R.string.perf_fps_desc))
            SettingSwitch(stringResource(R.string.perf_dynamic_resolution), values[PerfKeys.DYNAMIC_RESOLUTION] == "true") {
                set(PerfKeys.DYNAMIC_RESOLUTION, if (it) "true" else "false")
            }
            Hint(stringResource(R.string.perf_adaptive_hint))
            SettingSwitch(stringResource(R.string.perf_uncapped), uncapped) {
                uncapped = it
                settings.uncappedFps = it
            }
            Hint(stringResource(R.string.perf_uncapped_hint))
            if (!uncapped) SettingSwitch(stringResource(R.string.perf_battery), values[PerfKeys.BATTERY_MODE] == "true") {
                set(PerfKeys.BATTERY_MODE, if (it) "true" else "false")
            }
            if (values[PerfKeys.DYNAMIC_RESOLUTION] == "true") {
                val fps = (values[PerfKeys.TARGET_FPS]?.toFloatOrNull() ?: 60f).coerceIn(30f, 240f)
                SettingSlider(
                    stringResource(R.string.perf_target_fps),
                    fps, 30f..240f, 5f,
                    { "${it.toInt()} FPS" },
                    default = 60f,
                ) { set(PerfKeys.TARGET_FPS, it.toInt().toString()) }
            }
            UpscalingRow(values[PerfKeys.UPSCALING] ?: "native") { set(PerfKeys.UPSCALING, it) }
            Hint(stringResource(R.string.perf_upscaling_hint))
        }

        TextButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (advanced) R.string.perf_hide_advanced else R.string.perf_show_advanced))
        }
        if (advanced) {
            PeakCard {
                CardTitle(stringResource(R.string.perf_culling_title))
                Hint(stringResource(R.string.perf_culling_desc))
                SettingSwitch(stringResource(R.string.perf_entity_culling), values[PerfKeys.ENTITY_CULLING] == "async") {
                    set(PerfKeys.ENTITY_CULLING, if (it) "async" else "off")
                }
                SettingSwitch(stringResource(R.string.perf_cave_culling), values[PerfKeys.CAVE_CULLING] == "true") {
                    set(PerfKeys.CAVE_CULLING, if (it) "true" else "false")
                }
                SettingSwitch(stringResource(R.string.perf_leaf_culling), values[PerfKeys.LEAF_CULLING] == "hollow") {
                    set(PerfKeys.LEAF_CULLING, if (it) "hollow" else "off")
                }
                SettingSwitch(
                    stringResource(R.string.perf_gpu_culling),
                    values[PerfKeys.GPU_CULLING] in setOf("on", "true", "auto"),
                ) {
                    set(PerfKeys.GPU_CULLING, if (it) "auto" else "off")
                }
                SettingSwitch(stringResource(R.string.perf_particle_culling), values[PerfKeys.PARTICLE_CULLING] == "async") {
                    set(PerfKeys.PARTICLE_CULLING, if (it) "async" else "off")
                }
                SettingSwitch(stringResource(R.string.perf_opaque_ice), values[PerfKeys.OPAQUE_ICE] == "true") {
                    set(PerfKeys.OPAQUE_ICE, if (it) "true" else "false")
                }
            }
        }

        Hint(stringResource(R.string.perf_applies))
    }
}

/** The in-game preset picker. The overlay applies the selected values through the engine's
 * live options commands, so this does not wait for another launch. */
@Composable
fun PerformancePresetSelector(current: String, onPick: (String) -> Unit) {
    PeakCard {
        CardTitle(stringResource(R.string.perf_title))
        Hint(stringResource(R.string.perf_in_game_desc))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PerformancePresets.presets().forEach { p ->
                FilterChip(
                    selected = current == p.id,
                    onClick = { onPick(p.id) },
                    label = {
                        Text(
                            stringResource(p.label),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun PresetTile(p: PerfPreset, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier.liquidGlass(shape, selected = selected).clip(shape)
            .semantics { this.selected = selected }.jellyClick(role = Role.RadioButton, onClick = onClick).padding(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                stringResource(p.label),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (selected) MaterialTheme.colorScheme.primary else AccentText,
            )
            Text(stringResource(p.desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun UpscalingRow(current: String, onPick: (String) -> Unit) {
    Text(stringResource(R.string.perf_upscaling), style = MaterialTheme.typography.bodyMedium)
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PerformancePresets.UPSCALING_OPTIONS.forEach { id ->
            FilterChip(
                selected = current == id,
                onClick = { onPick(id) },
                label = { Text(stringResource(upscalingLabel(id)), maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee()) },
            )
        }
    }
}

private fun upscalingLabel(id: String): Int = when (id) {
    "quality" -> R.string.perf_scale_quality
    "balanced" -> R.string.perf_preset_balanced
    "performance" -> R.string.perf_scale_performance
    "ultraPerformance" -> R.string.perf_scale_ultra
    else -> R.string.perf_scale_native
}
