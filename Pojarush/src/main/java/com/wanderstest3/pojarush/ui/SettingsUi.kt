package com.wanderstest3.pojarush.ui

import androidx.compose.ui.graphics.toArgb
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ControlSettings
import java.io.File

enum class Change { LAYOUT, CONTROLS, MOUSE, RESOLUTION, MENU_BUTTON }

@Composable
fun LayoutSettings(settings: ControlSettings, onEdit: (() -> Unit)?, onChange: (Change) -> Unit) {
    val context = LocalContext.current
    val defaultName = stringResource(R.string.controls_default_name)
    var version by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(settings.layout) }
    val entries = remember(version) { ControlLayouts.list(context, defaultName) }
    val imported = stringResource(R.string.controls_imported, "%s")
    val failed = stringResource(R.string.controls_import_failed, "%s")
    fun choose(id: String) {
        settings.layout = id
        selected = id
        onChange(Change.LAYOUT)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        var last: com.wanderstest3.pojarush.controls.ControlLayouts.Entry? = null
        uris.forEach { uri ->
            runCatching { last = ControlLayouts.import(context, uri) }
                .onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
        }
        last?.let {
            version++
            choose(it.id)
            Toast.makeText(context, imported.replace("%s", it.name), Toast.LENGTH_SHORT).show()
        }
    }
    val exported = stringResource(R.string.controls_exported, "%s")
    var exportTarget by remember { mutableStateOf(com.wanderstest3.pojarush.controls.ExportTarget.POJARUSH) }
    var exportImages by remember { mutableStateOf(false) }
    var pickingTarget by remember { mutableStateOf(false) }
    fun onExported(uri: android.net.Uri?) {
        uri ?: return
        val target = exportTarget
        val images = exportImages
        runCatching { ControlLayouts.export(context, selected, defaultName, uri, target, images) }
            .onSuccess { Toast.makeText(context, exported.replace("%s", ControlLayouts.fileName(context, selected, defaultName, target, images)), Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { onExported(it) }
    val zipExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { onExported(it) }
    if (pickingTarget) {
        ExportLauncherDialog(onDismiss = { pickingTarget = false }) { target, images ->
            pickingTarget = false
            exportTarget = target
            exportImages = images
            val name = ControlLayouts.fileName(context, selected, defaultName, target, images)
            if (images) zipExporter.launch(name) else exporter.launch(name)
        }
    }
    var details by remember { mutableStateOf<ControlLayouts.Entry?>(null) }
    details?.let { entry ->
        LayoutInfoDialog(entry, onDismiss = { details = null }) { newName, info ->
            val newId = ControlLayouts.updateInfo(entry.id, newName, info)
            details = null
            version++
            if (selected == entry.id) choose(newId)
        }
    }
    var deleting by remember { mutableStateOf<ControlLayouts.Entry?>(null) }
    deleting?.let { entry ->
        PojarushAlert(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_confirm_title)) },
            text = { Text(stringResource(R.string.delete_confirm_text, entry.name)) },
            confirmButton = {
                TextButton(onClick = {
                    ControlLayouts.delete(entry.id)
                    deleting = null
                    version++
                    if (selected == entry.id) choose(entries.first().id)
                }) { Text(stringResource(R.string.controls_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    val by = stringResource(R.string.controls_info_by, "%s")
    PojarushCard {
        CardTitle(stringResource(R.string.controls_layout))
        entries.forEach { e ->
            val isSelected = selected == e.id
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { choose(e.id) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RadioButton(selected = isSelected, onClick = { choose(e.id) })
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                    Text(e.name, modifier = Modifier.basicMarquee(), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    val summary = layoutSummary(e.info, by)
                    if (summary.isNotEmpty()) {
                        Text(summary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (isSelected && onEdit != null) AreaButton(stringResource(R.string.controls_edit_short), onClick = onEdit)
                AreaButton(stringResource(R.string.controls_details)) { details = e }
                if (e.removable) {
                    IconAction(R.drawable.ic_px_trash, stringResource(R.string.controls_delete), size = 32.dp) { deleting = e }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picker.launch(arrayOf("application/json", "application/zip", "text/plain", "application/octet-stream", "*/*")) }) {
                OneLine(stringResource(R.string.controls_import))
            }
            OutlinedButton(onClick = { pickingTarget = true }) {
                OneLine(stringResource(R.string.controls_export))
            }
        }
        Hint(stringResource(R.string.controls_folder, ControlLayouts.dir.absolutePath))
    }
}

@Composable
fun ControlsSettings(settings: ControlSettings, onChange: (Change) -> Unit) {
    PojarushCard {
        CardTitle(stringResource(R.string.nav_controls))
        SettingSlider(stringResource(R.string.controls_opacity), settings.opacity, 0.10f..1.00f, 0.05f, { "${Math.round(it * 100)}%" }, default = 1.00f) { settings.opacity = it; onChange(Change.CONTROLS) }
        SettingSlider(stringResource(R.string.controls_size), settings.buttonScale, 0.50f..2.00f, 0.05f, { "${fmt(it)}x" }, default = 1.00f) { settings.buttonScale = it; onChange(Change.CONTROLS) }
        SettingSlider(stringResource(R.string.controls_sensitivity), settings.lookSensitivity, 0.10f..2.00f, 0.05f, { "${fmt(it)}x" }, default = 1.00f) { settings.lookSensitivity = it; onChange(Change.CONTROLS) }
        SettingSlider(stringResource(R.string.controls_long_press), settings.longPressMs.toFloat(), 0f..800f, 50f, { "${it.toInt()} ms" }, default = 350f) { settings.longPressMs = it.toInt(); onChange(Change.CONTROLS) }
        SettingSwitch(stringResource(R.string.controls_tap_use), settings.tapToUse) { settings.tapToUse = it; onChange(Change.CONTROLS) }
        SettingSwitch(stringResource(R.string.controls_vibrate), settings.vibrate) { settings.vibrate = it; onChange(Change.CONTROLS) }
        var border by remember { mutableStateOf(settings.borderCustom) }
        SettingSwitch(stringResource(R.string.controls_border_custom), border, stringResource(R.string.controls_border_custom_desc)) {
            settings.borderCustom = it
            border = it
            onChange(Change.CONTROLS)
        }
        if (border) {
            ColorPanel(androidx.compose.ui.graphics.Color(settings.borderColor)) { c ->
                settings.borderColor = c.toArgb()
                onChange(Change.CONTROLS)
            }
        }
        SettingSwitch(stringResource(R.string.controls_hidden), settings.controlsHidden, stringResource(R.string.controls_hidden_desc)) { settings.controlsHidden = it; onChange(Change.CONTROLS) }
        SettingSwitch(stringResource(R.string.controls_hotbar_swap), settings.hotbarSwap, stringResource(R.string.controls_hotbar_swap_desc)) { settings.hotbarSwap = it; onChange(Change.CONTROLS) }
        SettingSwitch(stringResource(R.string.controls_text_actions), settings.textActions, stringResource(R.string.controls_text_actions_desc)) { settings.textActions = it; onChange(Change.CONTROLS) }
        var drop by remember { mutableStateOf(settings.bedrockDrop) }
        SettingSwitch(stringResource(R.string.controls_bedrock_drop), drop, stringResource(R.string.controls_bedrock_drop_desc)) {
            settings.bedrockDrop = it
            drop = it
            onChange(Change.CONTROLS)
        }
        if (drop) {
            SettingSlider(stringResource(R.string.controls_bedrock_drop_interval), settings.bedrockDropMs.toFloat(), 50f..600f, 50f, { "${it.toInt()} ms" }, default = 200f) {
                settings.bedrockDropMs = it.toInt()
                onChange(Change.CONTROLS)
            }
        }
        var gyro by remember { mutableStateOf(settings.gyro) }
        SettingSwitch(stringResource(R.string.controls_gyro), gyro, stringResource(R.string.controls_gyro_desc)) {
            settings.gyro = it
            gyro = it
            onChange(Change.CONTROLS)
        }
        if (gyro) {
            SettingSlider(stringResource(R.string.controls_gyro_sensitivity), settings.gyroSensitivity, 0.10f..3.00f, 0.05f, { "${fmt(it)}x" }, default = 1.00f) {
                settings.gyroSensitivity = it
                onChange(Change.CONTROLS)
            }
            var invert by remember { mutableStateOf(settings.gyroInvertY) }
            SettingSwitch(stringResource(R.string.controls_gyro_invert), invert) {
                settings.gyroInvertY = it
                invert = it
                onChange(Change.CONTROLS)
            }
        }
    }
}

@Composable
fun MenuButtonSettings(settings: ControlSettings, onChange: (Change) -> Unit) {
    val context = LocalContext.current
    var icon by remember { mutableStateOf(settings.menuIcon) }
    var iconVersion by remember { mutableIntStateOf(0) }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        var last: java.io.File? = null
        uris.forEach { uri ->
            runCatching { last = ControlLayouts.importMenuIcon(context, uri) }
                .onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
        }
        last?.let {
            settings.menuIcon = it.absolutePath
            icon = it.absolutePath
            onChange(Change.MENU_BUTTON)
            iconVersion++
        }
    }
    PojarushCard {
        ExpandableOption(stringResource(R.string.menu_button_title), if (icon.isEmpty()) stringResource(R.string.menu_button_icon_default_short) else File(icon).nameWithoutExtension) {
        SettingSlider(stringResource(R.string.menu_button_size), settings.menuSize, 20f..80f, 2f, { "${it.toInt()} dp" }, default = 30f) { settings.menuSize = it; onChange(Change.MENU_BUTTON) }
        SettingSlider(stringResource(R.string.menu_button_opacity), settings.menuOpacity, 0.05f..1.00f, 0.05f, { "${Math.round(it * 100)}%" }, default = 0.50f) { settings.menuOpacity = it; onChange(Change.MENU_BUTTON) }
        SettingSlider(stringResource(R.string.menu_button_radius), settings.menuRadius, 0f..0.50f, 0.05f, { "${Math.round(it * 200)}%" }, default = 0.25f) { settings.menuRadius = it; onChange(Change.MENU_BUTTON) }
        val iconFiles = remember(iconVersion) { ControlLayouts.history(ControlLayouts.menuIconDir()) }
        if (iconFiles.isNotEmpty()) {
            HistoryGallery(
                files = iconFiles,
                current = icon,
                onSelect = { f ->
                    settings.menuIcon = f.absolutePath
                    icon = f.absolutePath
                    onChange(Change.MENU_BUTTON)
                },
                onDelete = { f ->
                    ControlLayouts.deleteFromHistory(f, settings.menuIcon) {
                        settings.menuIcon = ""
                        icon = ""
                        onChange(Change.MENU_BUTTON)
                    }
                    iconVersion++
                },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { picker.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.menu_button_icon_choose)) }
            if (icon.isNotEmpty()) {
                OutlinedButton(onClick = {
                    settings.menuIcon = ""
                    icon = ""
                    onChange(Change.MENU_BUTTON)
                }) { Text(stringResource(R.string.mouse_cursor_default)) }
            }
        }
        Hint(stringResource(R.string.menu_button_hint))
        }
    }
}

@Composable
fun MouseSettings(settings: ControlSettings, onChange: (Change) -> Unit) {
    val context = LocalContext.current
    var image by remember { mutableStateOf(settings.cursorImage) }
    var cursorVersion by remember { mutableIntStateOf(0) }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        var last: java.io.File? = null
        uris.forEach { uri ->
            runCatching { last = ControlLayouts.importCursor(context, uri) }
                .onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
        }
        last?.let {
            settings.cursorImage = it.absolutePath
            image = it.absolutePath
            onChange(Change.MOUSE)
            cursorVersion++
        }
    }
    PojarushCard {
        CardTitle(stringResource(R.string.nav_mouse))
        SettingSwitch(stringResource(R.string.mouse_virtual), settings.virtualMouse, stringResource(R.string.mouse_virtual_desc)) { settings.virtualMouse = it; onChange(Change.MOUSE) }
        SettingSlider(stringResource(R.string.mouse_speed), settings.mouseSpeed, 0.25f..3.00f, 0.05f, { "${fmt(it)}x" }, default = 1.75f) { settings.mouseSpeed = it; onChange(Change.MOUSE) }
        SettingSlider(stringResource(R.string.mouse_size), settings.cursorSize, 0.25f..2.00f, 0.05f, { "${fmt(it)}x" }, default = 0.80f) { settings.cursorSize = it; onChange(Change.MOUSE) }
        SettingSwitch(stringResource(R.string.mouse_screen_touch), settings.screenTouch, stringResource(R.string.mouse_screen_touch_desc)) { settings.screenTouch = it; onChange(Change.MOUSE) }
        SettingSwitch(stringResource(R.string.mouse_hold_to_mine), settings.holdToMine, stringResource(R.string.mouse_hold_to_mine_desc)) { settings.holdToMine = it; onChange(Change.MOUSE) }
    }
    PojarushCard {
        CardTitle(stringResource(R.string.mouse_cursor_image))
        val cursorFiles = remember(cursorVersion) { ControlLayouts.history(ControlLayouts.cursorDir()) }
        if (cursorFiles.isEmpty()) {
            Hint(stringResource(R.string.mouse_cursor_none))
        } else {
            HistoryGallery(
                files = cursorFiles,
                current = image,
                onSelect = { f ->
                    settings.cursorImage = f.absolutePath
                    image = f.absolutePath
                    onChange(Change.MOUSE)
                },
                onDelete = { f ->
                    ControlLayouts.deleteFromHistory(f, settings.cursorImage) {
                        settings.cursorImage = ""
                        image = ""
                        onChange(Change.MOUSE)
                    }
                    cursorVersion++
                },
            )
            if (image.isNotEmpty()) {
                TextButton(onClick = {
                    settings.cursorImage = ""
                    image = ""
                    onChange(Change.MOUSE)
                }) { Text(stringResource(R.string.mouse_cursor_default)) }
            }
        }
        OutlinedButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.mouse_cursor_choose)) }
        SettingSwitch(stringResource(R.string.mouse_cursor_center), settings.cursorCenter) { settings.cursorCenter = it; onChange(Change.MOUSE) }
    }
}

@Composable
fun MemorySettings(settings: ControlSettings) {
    val context = LocalContext.current
    val totalMb = remember {
        val info = android.app.ActivityManager.MemoryInfo()
        (context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(info)
        (info.totalMem / (1024L * 1024L)).toInt()
    }
    val maxMb = (totalMb - 1024).coerceAtLeast(1024)
    var auto by remember { mutableStateOf(settings.javaHeapMb <= 0) }
    var heapText by remember { mutableStateOf(settings.javaHeapMb.coerceIn(512, maxMb).toString()) }
    fun applyHeap(mb: Int) {
        val v = mb.coerceIn(512, maxMb)
        settings.javaHeapMb = v
        heapText = v.toString()
    }
    PojarushCard {
        CardTitle(stringResource(R.string.memory_title))
        Hint(stringResource(R.string.memory_desc))
        Hint(stringResource(R.string.memory_total, totalMb))
        SettingSwitch(stringResource(R.string.memory_auto), auto, stringResource(R.string.memory_auto_desc)) {
            auto = it
            settings.javaHeapMb = if (it) 0 else 2048.coerceAtMost(maxMb)
            heapText = settings.javaHeapMb.coerceIn(512, maxMb).toString()
        }
        if (!auto) {
            SettingSlider(
                stringResource(R.string.memory_heap),
                settings.javaHeapMb.coerceIn(512, maxMb).toFloat(),
                512f..maxMb.toFloat(),
                256f,
                { context.getString(R.string.memory_value, it.toInt()) },
                default = 2048f.coerceIn(512f, maxMb.toFloat()),
            ) { applyHeap(Math.round(it)) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = heapText,
                    onValueChange = { t ->
                        heapText = t.filter(Char::isDigit).take(5)
                        heapText.toIntOrNull()?.takeIf { it in 512..maxMb }?.let { settings.javaHeapMb = it }
                    },
                    modifier = Modifier.width(150.dp),
                    singleLine = true,
                    label = { Text(stringResource(R.string.memory_exact)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { heapText.toIntOrNull()?.let(::applyHeap) })
                )
                Text("MB")
            }
            Hint(stringResource(R.string.memory_range, 512, maxMb))
        }
    }
}

@Composable
fun ResolutionSettings(settings: ControlSettings, onChange: (Change) -> Unit) {
    val context = LocalContext.current
    val (screenW, screenH) = remember { screenSize(context) }
    var fixed by remember { mutableStateOf(settings.fixedResolution) }
    var percent by remember { mutableIntStateOf(Math.round(settings.renderScale * 100)) }
    var widthText by remember { mutableStateOf(settings.fixedWidth.toString()) }
    var heightText by remember { mutableStateOf(settings.fixedHeight.toString()) }
    var version by remember { mutableIntStateOf(0) }
    fun applyPercent(p: Int) {
        val v = p.coerceIn(1, 100)
        percent = v
        settings.renderScale = v / 100f
        version++
        onChange(Change.RESOLUTION)
    }
    fun applyFixed() {
        val w = widthText.toIntOrNull()?.coerceIn(64, 7680) ?: settings.fixedWidth
        val h = heightText.toIntOrNull()?.coerceIn(64, 4320) ?: settings.fixedHeight
        settings.fixedWidth = w
        settings.fixedHeight = h
        widthText = w.toString()
        heightText = h.toString()
        version++
        onChange(Change.RESOLUTION)
    }
    PojarushCard {
        CardTitle(stringResource(R.string.graphics_resolution))
        Hint(stringResource(R.string.graphics_screen, screenW, screenH))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !fixed, onClick = {
                fixed = false
                settings.fixedResolution = false
                version++
                onChange(Change.RESOLUTION)
            }, label = { Text(stringResource(R.string.graphics_mode_percent)) })
            FilterChip(selected = fixed, onClick = {
                fixed = true
                settings.fixedResolution = true
                version++
                onChange(Change.RESOLUTION)
            }, label = { Text(stringResource(R.string.graphics_mode_fixed)) })
        }
        if (!fixed) {
            SettingSlider(stringResource(R.string.graphics_mode_percent), percent.toFloat(), 1f..100f, 1f, { "${it.toInt()}%" }, default = 100f) { applyPercent(it.toInt()) }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = widthText,
                    onValueChange = { t ->
                        widthText = t.filter(Char::isDigit).take(4)
                        widthText.toIntOrNull()?.takeIf { it in 64..7680 }?.let {
                            settings.fixedWidth = it
                            version++
                            onChange(Change.RESOLUTION)
                        }
                    },
                    modifier = Modifier.width(120.dp),
                    singleLine = true,
                    label = { Text(stringResource(R.string.graphics_width)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next)
                )
                Text("×")
                OutlinedTextField(
                    value = heightText,
                    onValueChange = { t ->
                        heightText = t.filter(Char::isDigit).take(4)
                        heightText.toIntOrNull()?.takeIf { it in 64..4320 }?.let {
                            settings.fixedHeight = it
                            version++
                            onChange(Change.RESOLUTION)
                        }
                    },
                    modifier = Modifier.width(120.dp),
                    singleLine = true,
                    label = { Text(stringResource(R.string.graphics_height)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { applyFixed() })
                )
            }
            Hint(stringResource(R.string.graphics_stretch))
        }
        val (rw, rh) = remember(version) { settings.renderSize(screenW, screenH) }
        Text(stringResource(R.string.graphics_render, rw, rh), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun GraphicsApiSettings(settings: ControlSettings) {
    val context = LocalContext.current
    var api by remember { mutableStateOf(settings.graphicsApi) }
    var warn by remember { mutableStateOf(false) }
    val vulkan = remember { vulkanSupport(context) }
    PojarushCard {
        CardTitle(stringResource(R.string.graphics_api_title))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "auto" to R.string.graphics_api_auto,
                "vulkan" to R.string.graphics_api_vulkan,
                "opengl" to R.string.graphics_api_opengl,
            ).forEach { (id, label) ->
                FilterChip(selected = api == id, onClick = {
                    if (id == "vulkan" && vulkan == null) {
                        warn = true
                    } else {
                        api = id
                        settings.graphicsApi = id
                    }
                }, label = { Text(stringResource(label)) })
            }
        }
        Text(
            if (vulkan != null) stringResource(R.string.vulkan_status_ok, vulkan) else stringResource(R.string.vulkan_status_none),
            style = MaterialTheme.typography.bodySmall,
            color = if (vulkan != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        Hint(stringResource(R.string.graphics_api_desc))
    }
    if (warn) {
        com.wanderstest3.pojarush.ui.PojarushAlert(
            onDismissRequest = { warn = false },
            title = { Text(stringResource(R.string.vulkan_warn_title)) },
            text = { Text(stringResource(R.string.vulkan_warn_body)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    warn = false
                    api = "vulkan"
                    settings.graphicsApi = "vulkan"
                }) { Text(stringResource(R.string.vulkan_warn_continue)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { warn = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

/// Sodium-style performance presets (PvP, Balanced, FPS Boost, Survival, Low End, Low RAM),
/// from `assets/performance-presets.json`. Shown only once the engine is prepared, because
/// applying one writes the game's live settings files.
@Composable
fun PerformancePresetSettings() {
    val context = LocalContext.current
    if (!com.wanderstest3.pojarush.horizon.HorizonManager.isPrepared()) return
    val presets = remember { com.wanderstest3.pojarush.horizon.PerformancePresets.list(context) }
    if (presets.isEmpty()) return
    var selected by remember { mutableStateOf(com.wanderstest3.pojarush.horizon.PerformancePresets.selected(context)) }
    PojarushCard {
        CardTitle(stringResource(R.string.performance_presets_title))
        presets.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { preset ->
                    FilterChip(
                        selected = selected == preset.id,
                        onClick = {
                            if (com.wanderstest3.pojarush.horizon.PerformancePresets.apply(context, preset.id)) {
                                selected = preset.id
                                com.wanderstest3.pojarush.horizon.PerformancePresets.select(context, preset.id)
                            }
                        },
                        label = { Text(preset.name) },
                    )
                }
            }
        }
        presets.firstOrNull { it.id == selected }?.let { Hint(it.desc) }
        Hint(stringResource(R.string.performance_presets_desc))
    }
}

/// The Vulkan version the system reports for this device, or null when it reports none:
/// FEATURE_VULKAN_HARDWARE_VERSION carries the version in Vulkan's own packing, and the
/// loader has to be there for wgpu to open a Vulkan device at all.
fun vulkanSupport(context: android.content.Context): String? {
    val version = runCatching {
        context.packageManager.systemAvailableFeatures
            .firstOrNull { it.name == android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
            ?.version ?: 0
    }.getOrDefault(0)
    if (version <= 0) return null
    val loader = listOf(
        "/system/lib64/libvulkan.so", "/system/lib/libvulkan.so",
        "/vendor/lib64/libvulkan.so", "/vendor/lib/libvulkan.so",
    ).any { java.io.File(it).exists() }
    if (!loader) return null
    return "${version shr 22}.${(version shr 12) and 0x3FF}.${version and 0xFFF}"
}
