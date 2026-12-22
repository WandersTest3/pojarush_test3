package com.wanderstest3.pojarush.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ExportTarget
import com.wanderstest3.pojarush.controls.LayoutLauncher
import com.wanderstest3.pojarush.controls.LayoutInfo

/** The launcher's icon: from the app on the phone when its logo is not ours to copy. */
@Composable
private fun LauncherIcon(launcher: LayoutLauncher, modifier: Modifier) {
    val context = LocalContext.current
    val installed = remember(launcher) {
        launcher.app?.let { id -> runCatching { context.packageManager.getApplicationIcon(id).toBitmap(128, 128).asImageBitmap() }.getOrNull() }
    }
    if (installed != null) Image(installed, contentDescription = null, modifier = modifier)
    else Image(painterResource(launcher.icon), contentDescription = null, modifier = modifier)
}

/** Picks the format a layout is exported in, each with the launchers that read it (Pojarush's
 * picked first), then, for one that holds the HUD icons, whether they go along. */
@Composable
fun ExportLauncherDialog(onDismiss: () -> Unit, onPick: (ExportTarget, Boolean) -> Unit) {
    var target by remember { mutableStateOf(ExportTarget.POJARUSH) }
    var askImages by remember { mutableStateOf(false) }
    if (askImages) {
        PojarushAlert(
            onDismissRequest = { askImages = false },
            title = { Text(stringResource(R.string.controls_export_images_question)) },
            text = { Text(stringResource(R.string.controls_export_images_hint)) },
            confirmButton = { TextButton(onClick = { onPick(target, true) }) { Text(stringResource(R.string.yes)) } },
            dismissButton = { TextButton(onClick = { onPick(target, false) }) { Text(stringResource(R.string.no)) } },
        )
        return
    }
    PojarushAlert(
        onDismissRequest = onDismiss,
        modifier = WideDialog,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(stringResource(R.string.controls_export_for)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.controls_export_for_desc), style = MaterialTheme.typography.bodySmall)
                ExportTarget.entries.forEach { t ->
                    val shape = RoundedCornerShape(12.dp)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().liquidGlass(shape, selected = target == t).clip(shape)
                            .clickable { target = t }.padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        t.launchers.forEach { launcher ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                LauncherIcon(launcher, Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)))
                                Text(launcher.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (target.takesImages) askImages = true else onPick(target, false) }) {
                Text(stringResource(R.string.controls_export_continue))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** One line under a layout's name: its version and author. */
fun layoutSummary(info: LayoutInfo, by: String): String = listOfNotNull(
    info.version.takeIf { it.isNotBlank() }?.let { "v$it" },
    info.author.takeIf { it.isNotBlank() }?.let { by.replace("%s", it) },
).joinToString(" · ")

/** A layout's name, version, author and description; editable for the layouts in the controls folder. */
@Composable
fun LayoutInfoDialog(entry: ControlLayouts.Entry, onDismiss: () -> Unit, onSave: (String, LayoutInfo) -> Unit) {
    var name by remember { mutableStateOf(entry.name) }
    var version by remember { mutableStateOf(entry.info.version) }
    var author by remember { mutableStateOf(entry.info.author) }
    var description by remember { mutableStateOf(entry.info.description) }
    val editable = entry.removable
    val changed = editable && (name != entry.name || version != entry.info.version || author != entry.info.author || description != entry.info.description)
    var askLeave by remember { mutableStateOf(false) }
    val leave = { if (changed) askLeave = true else onDismiss() }
    if (askLeave) {
        PojarushAlert(
            onDismissRequest = { askLeave = false },
            title = { Text(stringResource(R.string.editor_unsaved_title)) },
            text = { Text(stringResource(R.string.details_unsaved_text)) },
            confirmButton = {
                TextButton(onClick = {
                    askLeave = false
                    onSave(name.trim(), entry.info.copy(version = version.trim(), author = author.trim(), description = description.trim()))
                }, enabled = name.isNotBlank()) { Text(stringResource(R.string.editor_save_exit)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { askLeave = false }) { Text(stringResource(R.string.cancel)) }
                    TextButton(onClick = { askLeave = false; onDismiss() }) { Text(stringResource(R.string.editor_discard), color = MaterialTheme.colorScheme.error) }
                }
            },
        )
    }
    com.wanderstest3.pojarush.ui.PojarushAlert(
        onDismissRequest = leave,
        title = { Text(stringResource(R.string.controls_details)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(48) }, singleLine = true, readOnly = !editable,
                    label = { Text(stringResource(R.string.layout_name)) }, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = version, onValueChange = { version = it.take(24) }, singleLine = true, readOnly = !editable,
                    label = { Text(stringResource(R.string.controls_info_version)) }, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = author, onValueChange = { author = it.take(48) }, singleLine = true, readOnly = !editable,
                    label = { Text(stringResource(R.string.controls_info_author)) }, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description, onValueChange = { description = it.take(500) }, readOnly = !editable, minLines = 3,
                    label = { Text(stringResource(R.string.controls_info_description)) }, modifier = Modifier.fillMaxWidth(),
                )
                if (!editable) Text(stringResource(R.string.controls_info_builtin), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            if (editable) {
                TextButton(
                    onClick = { onSave(name.trim(), entry.info.copy(version = version.trim(), author = author.trim(), description = description.trim())) },
                    enabled = name.isNotBlank(),
                ) { Text(stringResource(R.string.controls_info_save)) }
            }
        },
        dismissButton = {
            TextButton(onClick = leave) { Text(stringResource(if (editable) R.string.cancel else R.string.ok)) }
        },
    )
}
