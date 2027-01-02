package com.wanderstest3.pojarush.ui

import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.Action
import com.wanderstest3.pojarush.controls.ActionCatalog
import com.wanderstest3.pojarush.controls.ControlButton
import com.wanderstest3.pojarush.controls.ControlLayer
import com.wanderstest3.pojarush.controls.ControlLayout
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.controls.ControlStick
import com.wanderstest3.pojarush.controls.Size
import com.wanderstest3.pojarush.controls.Visibility
import com.wanderstest3.pojarush.horizon.ControlsView
import com.wanderstest3.pojarush.horizon.Selection
import java.util.UUID

private enum class Mode { HOLD, TAP, TOGGLE }

private fun isHoldable(a: Action) = a is Action.Key || a is Action.Mouse

/** Tells a player who has been making controls of their own, once, that they can share them. */
private object HudTip {
    private const val PREFS = "pojarush_hud"
    private const val AFTER = 10

    /** Counts one more change; true for the one that brings the notice. */
    fun changed(context: android.content.Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val changes = prefs.getInt("changes", 0)
        if (changes > AFTER) return false
        prefs.edit().putInt("changes", changes + 1).apply()
        return changes == AFTER
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlEditor(controls: ControlsView, settings: ControlSettings, onExit: () -> Unit) {
    val context = LocalContext.current
    var selection by remember { mutableStateOf(controls.selection) }
    var version by remember { mutableIntStateOf(0) }
    var dirty by remember { mutableStateOf(false) }
    var onLeft by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    val savedText = stringResource(R.string.editor_saved, "%s")
    val suffix = stringResource(R.string.editor_suffix)
    val defaultName = stringResource(R.string.controls_default_name)
    var exportButton by remember { mutableStateOf<ControlButton?>(null) }
    var pickingImport by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf<ControlLayout?>(null) }
    var savedLayout by remember { mutableStateOf<ControlLayout?>(null) }
    var pendingImport by remember { mutableStateOf<ControlButton?>(null) }
    val exportedText = stringResource(R.string.editor_exported)
    val history = remember { ArrayList<ControlLayout>() }
    var lastLayout by remember { mutableStateOf(controls.layout) }
    var lastEditAt by remember { mutableStateOf(0L) }
    var undoing by remember { mutableStateOf(false) }
    var canUndo by remember { mutableStateOf(false) }
    var tip by remember { mutableStateOf(false) }
    var postAfterSave by remember { mutableStateOf(false) }

    DisposableEffect(controls) {
        controls.onSelectionChanged = { s ->
            val imp = importing
            if (imp != null) {
                if (s is Selection.Button) pendingImport = imp.buttons.getOrNull(s.index)
            } else {
                selection = s
                version++
                if (s != null) {
                    val w = controls.width.toFloat().coerceAtLeast(1f)
                    val cx = when (s) {
                        is Selection.Button -> controls.layout.buttons.getOrNull(s.index)?.x ?: 0.5f
                        is Selection.Stick -> controls.layout.sticks.getOrNull(s.index)?.x ?: 0.5f
                    }
                    onLeft = cx > 0.5f || w <= 0f
                }
            }
        }
        controls.onLayoutEdited = {
            if (importing == null) {
                dirty = true
                version++
                val now = android.os.SystemClock.uptimeMillis()
                // One step per change: a drag or slider sends many edits close together.
                if (!undoing && now - lastEditAt > 600 && lastLayout != controls.layout) {
                    if (HudTip.changed(context)) tip = true
                    history.add(lastLayout)
                    if (history.size > 100) history.removeAt(0)
                }
                if (!undoing) lastEditAt = now
                if (undoing) lastEditAt = 0L
                lastLayout = controls.layout
                canUndo = history.isNotEmpty()
            }
        }
        onDispose {
            controls.onSelectionChanged = null
            controls.onLayoutEdited = null
        }
    }

    fun layerId(layout: ControlLayout): Pair<ControlLayout, String> {
        val existing = layout.layers.firstOrNull { it.visible }?.id ?: layout.layers.firstOrNull()?.id
        if (existing != null) return layout to existing
        val id = "pojarush"
        return layout.copy(layers = layout.layers + ControlLayer(id, true, Visibility.ALWAYS)) to id
    }

    fun density() = context.resources.displayMetrics.density

    fun dpOf(size: Size): Float =
        size.dp ?: (size.px(controls.width, controls.height, density()) / density())

    fun updateButton(index: Int, change: (ControlButton) -> ControlButton) {
        val l = controls.layout
        val b = l.buttons.getOrNull(index) ?: return
        controls.editLayout(l.copy(buttons = l.buttons.toMutableList().also { it[index] = change(b) }), Selection.Button(index))
    }

    fun updateStick(index: Int, change: (ControlStick) -> ControlStick) {
        val l = controls.layout
        val s = l.sticks.getOrNull(index) ?: return
        controls.editLayout(l.copy(sticks = l.sticks.toMutableList().also { it[index] = change(s) }), Selection.Stick(index))
    }

    var naming by remember { mutableStateOf(false) }
    var exitAfterSave by remember { mutableStateOf(false) }
    var panelX by remember { mutableFloatStateOf(0f) }
    var panelY by remember { mutableFloatStateOf(0f) }

    fun save(name: String) {
        val id = ControlLayouts.saveNamed(controls.layout, settings.layout, name)
        settings.layout = id
        dirty = false
        Toast.makeText(context, savedText.replace("%s", name), Toast.LENGTH_SHORT).show()
    }

    fun suggestedName(): String {
        val current = settings.layout
        return if (current.startsWith("file:")) ControlLayouts.nameOf(current, controls.layout.name)
        else "${controls.layout.name.ifBlank { defaultName }} $suffix"
    }

    if (naming) {
        NameDialog(stringResource(R.string.editor_save), suggestedName(), stringResource(R.string.editor_save), {
            naming = false
            exitAfterSave = false
            postAfterSave = false
        }) { name ->
            naming = false
            save(name)
            if (postAfterSave) com.wanderstest3.pojarush.controls.HudSite.toPost.value = settings.layout
            if (exitAfterSave) onExit()
        }
    }
    if (tip) PojarushAlert(
        onDismissRequest = { tip = false },
        title = { Text(stringResource(R.string.hud_tip_title)) },
        text = { Text(stringResource(R.string.hud_tip_body)) },
        confirmButton = { TextButton(onClick = { tip = false }) { Text(stringResource(R.string.hud_tip_later)) } },
        dismissButton = {
            TextButton(onClick = {
                tip = false
                postAfterSave = true
                exitAfterSave = true
                naming = true
            }) { Text(stringResource(R.string.hud_tip_now)) }
        },
    )

    fun finishImport(add: ControlButton?) {
        val base = savedLayout
        importing = null
        pendingImport = null
        savedLayout = null
        if (base == null) return
        controls.setLayout(base)
        controls.select(null)
        if (add != null) {
            val (l, layer) = layerId(base)
            controls.editLayout(l.copy(buttons = l.buttons + add.copy(id = UUID.randomUUID().toString(), layer = layer)), Selection.Button(l.buttons.size))
        } else {
            controls.invalidate()
        }
    }

    exportButton?.let { btn ->
        LayoutPickerDialog(
            stringResource(R.string.editor_export),
            ControlLayouts.list(context, defaultName).filter { it.removable },
            { exportButton = null },
        ) { entry ->
            val target = ControlLayouts.load(context, entry.id, defaultName)
            val (tl, layer) = layerId(target)
            ControlLayouts.saveNamed(tl.copy(buttons = tl.buttons + btn.copy(id = UUID.randomUUID().toString(), layer = layer)), entry.id, target.name)
            exportButton = null
            Toast.makeText(context, exportedText, Toast.LENGTH_SHORT).show()
        }
    }

    if (pickingImport) {
        LayoutPickerDialog(
            stringResource(R.string.editor_import),
            ControlLayouts.list(context, defaultName),
            { pickingImport = false },
        ) { entry ->
            pickingImport = false
            savedLayout = controls.layout
            val other = ControlLayouts.load(context, entry.id, defaultName)
            importing = other
            controls.select(null)
            controls.setLayout(other)
            controls.invalidate()
        }
    }

    pendingImport?.let { b ->
        com.wanderstest3.pojarush.ui.PojarushAlert(
            onDismissRequest = { pendingImport = null; controls.select(null) },
            title = { Text(stringResource(R.string.editor_import_confirm)) },
            text = { ImportPreview(b) },
            confirmButton = { TextButton(onClick = { finishImport(b) }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { pendingImport = null; controls.select(null) }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    var toolbarHidden by rememberSaveable { mutableStateOf(false) }
    var areaSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var barSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    // The toolbar never leaves the screen: kept inside it however far it is dragged (it starts
    // at the top centre, so it can go half the free width either way).
    fun clampBar() {
        val halfFree = ((areaSize.width - barSize.width) / 2f).coerceAtLeast(0f)
        panelX = panelX.coerceIn(-halfFree, halfFree)
        panelY = panelY.coerceIn(0f, (areaSize.height - barSize.height - 6f).coerceAtLeast(0f))
    }
    Box(modifier = Modifier.fillMaxSize().onSizeChanged { areaSize = it; clampBar() }) {
        if (importing != null) {
            TextButton(
                onClick = { finishImport(null) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xDD1E1129)),
            ) { Text(stringResource(R.string.cancel)) }
        }
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .offset { androidx.compose.ui.unit.IntOffset(panelX.toInt(), panelY.toInt()) }
                .onSizeChanged { barSize = it; clampBar() }
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        panelX += drag.x
                        panelY += drag.y
                        clampBar()
                    }
                }
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xDD1E1129))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                .padding(horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.labelMedium) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                IconAction(if (toolbarHidden) R.drawable.ic_px_chevron_down else R.drawable.ic_px_chevron_up, "", size = 26.dp) { toolbarHidden = !toolbarHidden }
                if (!toolbarHidden) {
                    TextButton(onClick = {
                        val (l, layer) = layerId(controls.layout)
                        val b = ControlButton(
                            id = UUID.randomUUID().toString(), text = "A", layer = layer, x = 0.5f, y = 0.5f,
                            width = Size(56f), height = Size(56f), visibility = Visibility.IN_GAME,
                            press = listOf(Action.Key(KeyEvent.KEYCODE_A)),
                            style = com.wanderstest3.pojarush.controls.HudImages.NEW_STYLE,
                        )
                        controls.editLayout(l.copy(buttons = l.buttons + b), Selection.Button(l.buttons.size))
                    }) { Text(stringResource(R.string.editor_add_button)) }
                    TextButton(onClick = {
                        val (l, layer) = layerId(controls.layout)
                        val s = ControlStick(
                            id = UUID.randomUUID().toString(), layer = layer, x = 0.1f, y = 0.85f, size = Size(140f),
                            visibility = Visibility.IN_GAME,
                            directions = ControlLayout.wasd(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D),
                            lock = listOf(Action.Key(KeyEvent.KEYCODE_CTRL_LEFT)), canLock = true, lockThreshold = 0.25f, deadZone = 0.15f,
                        )
                        controls.editLayout(l.copy(sticks = l.sticks + s), Selection.Stick(l.sticks.size))
                    }) { Text(stringResource(R.string.editor_add_stick)) }
                    TextButton(onClick = { pickingImport = true }) { Text(stringResource(R.string.editor_import)) }
                }
            }
            }
            if (!toolbarHidden) androidx.compose.material3.ProvideTextStyle(MaterialTheme.typography.labelMedium) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(enabled = canUndo, onClick = {
                        val prev = history.removeLastOrNull() ?: return@TextButton
                        undoing = true
                        controls.editLayout(prev, controls.selection)
                        undoing = false
                        canUndo = history.isNotEmpty()
                    }) {
                        androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_px_undo), contentDescription = null, modifier = Modifier.size(14.dp))
                        Text(" " + stringResource(R.string.editor_undo))
                    }
                    if (dirty) {
                        Text(stringResource(R.string.editor_modified), color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = { naming = true }) {
                        Text(stringResource(R.string.editor_save), fontWeight = FontWeight.Bold, color = if (dirty) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary)
                    }
                    TextButton(onClick = { if (dirty) confirmExit = true else onExit() }) { Text(stringResource(R.string.editor_exit)) }
                }
            }
        }
        if (confirmExit) {
            com.wanderstest3.pojarush.ui.PojarushAlert(
                onDismissRequest = { confirmExit = false },
                title = { Text(stringResource(R.string.editor_unsaved_title)) },
                text = { Text(stringResource(R.string.editor_unsaved_text)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmExit = false
                        exitAfterSave = true
                        naming = true
                    }) { Text(stringResource(R.string.editor_save_exit)) }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = { confirmExit = false }) { Text(stringResource(R.string.cancel)) }
                        TextButton(onClick = {
                            confirmExit = false
                            onExit()
                        }) { Text(stringResource(R.string.editor_discard), color = MaterialTheme.colorScheme.error) }
                    }
                }
            )
        }
        val current = selection.takeIf { importing == null }
        if (current != null) {
            Column(
                modifier = Modifier
                    .align(if (onLeft) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(8.dp)
                    .width(300.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xEE1E1129))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconAction(R.drawable.ic_px_swap, stringResource(R.string.editor_switch_side), size = 40.dp) { onLeft = !onLeft }
                    Box(modifier = Modifier.weight(1f))
                    if (current is Selection.Button) {
                        AreaButton(stringResource(R.string.editor_export)) { exportButton = controls.layout.buttons.getOrNull(current.index) }
                    }
                    IconAction(R.drawable.ic_px_close, stringResource(R.string.cancel), size = 40.dp) { controls.select(null) }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                when (current) {
                    is Selection.Button -> controls.layout.buttons.getOrNull(current.index)?.let { b ->
                        ButtonEditor(b, version, ::dpOf, onChange = { updateButton(current.index, it) }, onDelete = {
                            val l = controls.layout
                            controls.editLayout(l.copy(buttons = l.buttons.filterIndexed { i, _ -> i != current.index }), null)
                        }, onDuplicate = {
                            val l = controls.layout
                            val copy = b.copy(id = UUID.randomUUID().toString(), x = (b.x + 0.05f).coerceAtMost(1f), y = (b.y + 0.05f).coerceAtMost(1f))
                            controls.editLayout(l.copy(buttons = l.buttons + copy), Selection.Button(l.buttons.size))
                        })
                    }
                    is Selection.Stick -> controls.layout.sticks.getOrNull(current.index)?.let { st ->
                        StickEditor(st, version, ::dpOf, onChange = { updateStick(current.index, it) }, onDelete = {
                            val l = controls.layout
                            controls.editLayout(l.copy(sticks = l.sticks.filterIndexed { i, _ -> i != current.index }), null)
                        })
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun VisibilityChips(value: Visibility, onChange: (Visibility) -> Unit) {
    Text(stringResource(R.string.editor_visibility), style = MaterialTheme.typography.bodyMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(Visibility.ALWAYS to R.string.vis_always, Visibility.IN_GAME to R.string.vis_game, Visibility.IN_MENU to R.string.vis_menu).forEach { (v, label) ->
            FilterChip(selected = value == v, onClick = { onChange(v) }, label = { OneLine(stringResource(label)) }, modifier = Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ButtonEditor(
    b: ControlButton,
    version: Int,
    dpOf: (Size) -> Float,
    onChange: ((ControlButton) -> ControlButton) -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit,
) {
    val context = LocalContext.current
    var text by remember(b.id) { mutableStateOf(b.text) }
    val all = b.press + b.tap + b.toggle
    val mode = when {
        b.toggle.isNotEmpty() -> Mode.TOGGLE
        b.tap.isNotEmpty() && b.press.isEmpty() -> Mode.TAP
        else -> Mode.HOLD
    }
    fun withActions(actions: List<Action>, m: Mode): (ControlButton) -> ControlButton = { cb ->
        when (m) {
            Mode.HOLD -> cb.copy(press = actions, tap = emptyList(), toggle = emptyList())
            Mode.TAP -> cb.copy(press = emptyList(), tap = actions, toggle = emptyList())
            Mode.TOGGLE -> cb.copy(press = actions.filterNot(::isHoldable), tap = emptyList(), toggle = actions.filter(::isHoldable))
        }
    }
    var kbOpen by remember { mutableStateOf(false) }

    OutlinedTextField(
        value = text,
        onValueChange = { v -> text = v.take(60); onChange { it.copy(text = text) } },
        modifier = Modifier.fillMaxWidth(),
        singleLine = false,
        maxLines = 3,
        label = { Text(stringResource(R.string.editor_text)) }
    )
    val prefs = remember { com.wanderstest3.pojarush.controls.ControlSettings(context) }
    var mirror by remember { mutableStateOf(prefs.mirrorSize) }
    val w = dpOf(b.width)
    val h = dpOf(b.height)
    val imageRes = remember(b.style?.image) {
        b.style?.image?.takeIf { it.isNotEmpty() }?.let { ref ->
            com.wanderstest3.pojarush.controls.HudImages.file(ref)?.let(com.wanderstest3.pojarush.Pictures::size)
        }
    }
    SettingNumber(stringResource(R.string.editor_width), w, 8f..400f, 1f, "dp") { v ->
        onChange { if (mirror) it.copy(width = Size(v), height = Size(v)) else it.copy(width = Size(v)) }
    }
    imageRes?.let { (iw, ih) ->
        val ideal = if (ih > 0) w / iw * ih else w
        if (kotlin.math.abs(ideal - h) > 0.5f) {
            Text(
                stringResource(R.string.editor_distortion_height, ideal.toInt()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
    }
    SettingNumber(stringResource(R.string.editor_height), h, 8f..400f, 1f, "dp") { v ->
        onChange { if (mirror) it.copy(width = Size(v), height = Size(v)) else it.copy(height = Size(v)) }
    }
    imageRes?.let { (iw, ih) ->
        val ideal = if (iw > 0) h / ih * iw else h
        if (kotlin.math.abs(ideal - w) > 0.5f) {
            Text(
                stringResource(R.string.editor_distortion_width, ideal.toInt()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
    }
    SettingSwitch(stringResource(R.string.editor_mirror_size), mirror, stringResource(R.string.editor_mirror_size_desc)) {
        mirror = it
        prefs.mirrorSize = it
    }
    val screenW = remember { context.resources.displayMetrics.widthPixels }
    val screenH = remember { context.resources.displayMetrics.heightPixels }
    val density = remember { context.resources.displayMetrics.density }
    var xText by remember(b.id) { mutableStateOf(kotlin.math.round(b.x * screenW / density).toInt().toString()) }
    var yText by remember(b.id) { mutableStateOf(kotlin.math.round(b.y * screenH / density).toInt().toString()) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = xText,
            onValueChange = { t ->
                xText = t.filter { c -> c.isDigit() }.take(5)
                xText.toFloatOrNull()?.let { px ->
                    val fx = (px * density / screenW).coerceIn(0f, 1f)
                    onChange { it.copy(x = fx) }
                }
            },
            modifier = Modifier.weight(1f),
            singleLine = true,
            label = { Text("X (dp)") },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Next)
        )
        OutlinedTextField(
            value = yText,
            onValueChange = { t ->
                yText = t.filter { c -> c.isDigit() }.take(5)
                yText.toFloatOrNull()?.let { py ->
                    val fy = (py * density / screenH).coerceIn(0f, 1f)
                    onChange { it.copy(y = fy) }
                }
            },
            modifier = Modifier.weight(1f),
            singleLine = true,
            label = { Text("Y (dp)") },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Done)
        )
    }
    SettingSlider(
        stringResource(R.string.editor_opacity),
        (b.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE).opacity,
        0f..1f, 0.05f, { "${Math.round(it * 100)}%" },
        default = com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE.opacity,
    ) { v ->
        onChange { it.copy(style = (it.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE).copy(opacity = v)) }
    }
    EditorSection(stringResource(R.string.editor_section_actions)) {
        Text(stringResource(R.string.editor_mode), style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(Mode.HOLD to R.string.editor_mode_hold, Mode.TOGGLE to R.string.editor_mode_toggle).forEach { (m, label) ->
                FilterChip(selected = mode == m, onClick = { onChange(withActions(all, m)) }, label = { OneLine(stringResource(label)) })
            }
        }
        Text(stringResource(R.string.editor_actions), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            all.forEachIndexed { i, a ->
                AssistChip(onClick = { onChange(withActions(all.filterIndexed { j, _ -> j != i }, mode)) }, label = { Text("${ActionCatalog.label(context, a)}  ×") })
            }
            AssistChip(onClick = { kbOpen = true }, label = { Text(stringResource(R.string.editor_add_action)) })
            if (kbOpen) {
                ActionPickerDialog(context, all) { action ->
                    kbOpen = false
                    if (action != null) onChange(withActions(all + action, mode))
                }
            }
        }
    }
    EditorSection(stringResource(R.string.editor_section_icons)) {
        HudImageSlots(listOf(stringResource(R.string.hud_image) to b.style?.image.orEmpty(), stringResource(R.string.hud_image_pressed) to b.style?.imagePressed.orEmpty())) { i, ref ->
            onChange { val st = it.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE; it.copy(style = if (i == 0) st.copy(image = ref) else st.copy(imagePressed = ref)) }
        }
    }
    VisibilityChips(b.visibility) { v -> onChange { it.copy(visibility = v) } }
    EditorSection(stringResource(R.string.editor_button_color)) {
        ButtonColorPicker(b.id, b.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE) { f ->
            onChange { it.copy(style = f(it.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE)) }
        }
    }
    EditorSection(stringResource(R.string.editor_border)) {
        BorderPicker(b.id, b.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE) { f ->
            onChange { it.copy(style = f(it.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE)) }
        }
    }
    SettingSwitch(stringResource(R.string.editor_swipe), b.swipe) { v -> onChange { it.copy(swipe = v) } }
    SettingSwitch(stringResource(R.string.editor_penetrable), b.penetrable) { v -> onChange { it.copy(penetrable = v) } }
    SettingSwitch(stringResource(R.string.editor_spam), b.spam) { v -> onChange { it.copy(spam = v) } }
    if (b.spam) {
        SettingSlider(stringResource(R.string.editor_spam_cps), b.spamCps, 1f..40f, 1f, { "${Math.round(it)} CPS" }, default = 12f) { v -> onChange { it.copy(spamCps = v) } }
    }
    SettingSwitch(stringResource(R.string.editor_stun_slam), b.stunSlam, stringResource(R.string.editor_stun_slam_desc)) { v -> onChange { it.copy(stunSlam = v, pearlCatch = false, comboGap = 1) } }
    if (b.stunSlam) {
        // The spear's and the mace's slots are never the same: a value landing on the other's
        // slot skips past it, the way the slider or its + and - went.
        SlotSlider(stringResource(R.string.editor_slam_breaker), b.slamBreaker, b.slamMace, 1) { v -> onChange { it.copy(slamBreaker = v) } }
        SlotSlider(stringResource(R.string.editor_slam_mace), b.slamMace, b.slamBreaker, 2) { v -> onChange { it.copy(slamMace = v) } }
        ComboGap(b.comboGap, 1) { v -> onChange { it.copy(comboGap = v) } }
    }
    SettingSwitch(stringResource(R.string.editor_pearl_catch), b.pearlCatch, stringResource(R.string.editor_pearl_catch_desc)) { v -> onChange { it.copy(pearlCatch = v, stunSlam = false, comboGap = if (v) 4 else 1) } }
    if (b.pearlCatch) {
        SlotSlider(stringResource(R.string.editor_pearl_slot), b.pearlSlot, b.windSlot, 1) { v -> onChange { it.copy(pearlSlot = v) } }
        SlotSlider(stringResource(R.string.editor_wind_slot), b.windSlot, b.pearlSlot, 2) { v -> onChange { it.copy(windSlot = v) } }
        ComboGap(b.comboGap, 4) { v -> onChange { it.copy(comboGap = v) } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onDuplicate) { Text(stringResource(R.string.editor_duplicate)) }
        OutlinedButton(onClick = onDelete) { Text(stringResource(R.string.editor_delete), color = MaterialTheme.colorScheme.error) }
    }
}

/** A section of the button's settings that opens on a touch; open, it is outlined. */
@Composable
private fun EditorSection(title: String, content: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier.fillMaxWidth().then(if (open) Modifier.border(1.5.dp, MaterialTheme.colorScheme.outline, shape) else Modifier),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clip(shape).background(Color.White.copy(alpha = 0.08f))
                .clickable { open = !open }.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OneLine(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            androidx.compose.material3.Icon(
                androidx.compose.ui.res.painterResource(if (open) R.drawable.ic_px_chevron_down else R.drawable.ic_px_chevron_right),
                contentDescription = null,
                tint = AccentText,
                modifier = Modifier.size(14.dp),
            )
        }
        if (open) Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

/** The time from a combo's first click to its second, in game ticks. */
@Composable
private fun ComboGap(ticks: Int, default: Int, onChange: (Int) -> Unit) =
    SettingSlider(stringResource(R.string.editor_combo_gap), ticks.toFloat(), 1f..20f, 1f, { "${Math.round(it) * 50} ms" }, default = default.toFloat()) { onChange(Math.round(it)) }

/** A hotbar slot (1 to 9) that skips [other]'s. */
@Composable
private fun SlotSlider(label: String, value: Int, other: Int, default: Int, onChange: (Int) -> Unit) {
    SettingSlider(label, value.toFloat(), 1f..9f, 1f, { "${Math.round(it)}" }, default = default.toFloat().takeIf { default != other }) { v ->
        var next = Math.round(v).coerceIn(1, 9)
        if (next == other) {
            next = if (next > value) next + 1 else next - 1
            if (next !in 1..9) next = if (next < 1) other + 1 else other - 1
        }
        onChange(next.coerceIn(1, 9))
    }
}

@Composable
private fun StickEditor(
    s: ControlStick,
    version: Int,
    dpOf: (Size) -> Float,
    onChange: ((ControlStick) -> ControlStick) -> Unit,
    onDelete: () -> Unit,
) {
    SettingNumber(stringResource(R.string.editor_size), dpOf(s.size), 30f..600f, 1f, "dp") { v -> onChange { it.copy(size = Size(v)) } }
    SettingSlider(
        stringResource(R.string.editor_stick_float_area),
        s.floatArea, 0f..ControlStick.MAX_FLOAT_AREA, 0.25f,
        { if (it <= 0f) "—" else "+${Math.round(it * 100)}%" },
        default = 0f,
    ) { v -> onChange { it.copy(floatArea = v) } }
    Text(stringResource(R.string.editor_stick_float_area_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    VisibilityChips(s.visibility) { v -> onChange { it.copy(visibility = v) } }
    HudImageSlots(listOf(stringResource(R.string.hud_stick_frame) to s.style?.image.orEmpty(), stringResource(R.string.hud_stick_knob) to s.style?.imagePressed.orEmpty())) { i, ref ->
        onChange { val st = it.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE; it.copy(style = if (i == 0) st.copy(image = ref) else st.copy(imagePressed = ref)) }
    }
    SettingSlider(
        stringResource(R.string.editor_opacity),
        (s.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE).opacity,
        0f..1f, 0.05f, { "${Math.round(it * 100)}%" },
        default = com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE.opacity,
    ) { v ->
        onChange { it.copy(style = (it.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE).copy(opacity = v)) }
    }
    SettingSwitch(stringResource(R.string.editor_sprint_lock), s.canLock) { v -> onChange { it.copy(canLock = v, lock = if (v && it.lock.isEmpty()) listOf(Action.Key(KeyEvent.KEYCODE_CTRL_LEFT)) else it.lock) } }
    EditorSection(stringResource(R.string.editor_border)) {
        BorderPicker(s.id, s.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE) { f ->
            onChange { it.copy(style = f(it.style ?: com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE)) }
        }
    }
    SettingSwitch(stringResource(R.string.editor_auto_run), s.autoRun, stringResource(R.string.editor_auto_run_desc)) { v -> onChange { it.copy(autoRun = v, lock = if (v && it.lock.isEmpty()) listOf(Action.Key(KeyEvent.KEYCODE_CTRL_LEFT)) else it.lock) } }
    OutlinedButton(onClick = onDelete) { Text(stringResource(R.string.editor_delete), color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun ActionPickerDialog(context: android.content.Context, existing: List<Action>, onPick: (Action?) -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { onPick(null) },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(18.dp)).background(Color(0xF21E1E22)).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.editor_add_action), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { onPick(null) }) { Text(stringResource(R.string.cancel)) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                VisualKeyboard(disabled = emptySet(), selected = existing) { onPick(it) }
            }
        }
    }
}

private const val TINT_DEFAULT = 0x8F09E6

@Composable
private fun ButtonColorPicker(id: String, style: com.wanderstest3.pojarush.controls.Style, update: ((com.wanderstest3.pojarush.controls.Style) -> com.wanderstest3.pojarush.controls.Style) -> Unit) {
    val intensity = android.graphics.Color.alpha(style.tint) / 255f
    val rgb = (style.tint and 0xFFFFFF).takeIf { it != 0 || intensity > 0f } ?: TINT_DEFAULT
    androidx.compose.runtime.key(id) {
        ColorPanel(Color(0xFF000000.toInt() or rgb), widthFraction = 0.82f, squareHeight = 110.dp) { c ->
            update { st ->
                val a = android.graphics.Color.alpha(st.tint).takeIf { it > 0 } ?: 128
                st.copy(tint = (c.toArgb() and 0xFFFFFF) or (a shl 24))
            }
        }
    }
    SettingSlider(stringResource(R.string.editor_button_color_intensity), intensity, 0f..1f, 0.05f, { "${Math.round(it * 100)}%" }, default = 0f) { v ->
        update { st ->
            val color = (st.tint and 0xFFFFFF).takeIf { it != 0 || android.graphics.Color.alpha(st.tint) > 0 } ?: TINT_DEFAULT
            st.copy(tint = color or (Math.round(v * 255).coerceIn(0, 255) shl 24))
        }
    }
}

/** The colour and the thickness of one control's border. */
@Composable
private fun BorderPicker(id: String, style: com.wanderstest3.pojarush.controls.Style, update: ((com.wanderstest3.pojarush.controls.Style) -> com.wanderstest3.pojarush.controls.Style) -> Unit) {
    androidx.compose.runtime.key(id) {
        ColorPanel(Color(0xFF000000.toInt() or style.stroke), widthFraction = 0.82f, squareHeight = 110.dp) { c ->
            update { st ->
                val alpha = android.graphics.Color.alpha(st.stroke).takeIf { it > 0 } ?: 255
                st.copy(stroke = (c.toArgb() and 0xFFFFFF) or (alpha shl 24), strokeDp = st.strokeDp.takeIf { it > 0f } ?: 1.5f)
            }
        }
    }
    SettingSlider(stringResource(R.string.editor_border_width), style.strokeDp, 0f..8f, 0.5f, { if (it <= 0f) "—" else "${"%.1f".format(it)} dp" }, default = com.wanderstest3.pojarush.controls.HudImages.DEFAULT_STYLE.strokeDp) { v ->
        update { it.copy(strokeDp = v) }
    }
}

@Composable
private fun LayoutPickerDialog(title: String, entries: List<ControlLayouts.Entry>, onDismiss: () -> Unit, onPick: (ControlLayouts.Entry) -> Unit) {
    com.wanderstest3.pojarush.ui.PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                entries.forEach { e ->
                    TextButton(onClick = { onPick(e) }, modifier = Modifier.fillMaxWidth()) { Text(e.name) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ImportPreview(b: ControlButton) {
    val st = b.style
    Box(
        modifier = Modifier
            .size(80.dp)
            .clip(RoundedCornerShape(minOf(st?.radiusDp ?: 8f, 40f).dp))
            .background(Color(st?.fill ?: 0x66FFFFFF)),
        contentAlignment = Alignment.Center,
    ) {
        Text(b.text, color = Color(st?.text ?: 0xFFFFFFFF.toInt()))
    }
}
