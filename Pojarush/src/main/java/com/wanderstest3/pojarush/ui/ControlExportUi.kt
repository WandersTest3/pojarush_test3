package com.wanderstest3.pojarush.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.wanderstest3.pojarush.Pictures
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ExportTarget
import com.wanderstest3.pojarush.controls.LayoutLauncher
import com.wanderstest3.pojarush.controls.LayoutInfo
import com.wanderstest3.pojarush.horizon.ModRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The launcher's icon: from the app on the phone, or from its repository, which is kept for when there is no internet. */
@Composable
private fun LauncherIcon(launcher: LayoutLauncher, modifier: Modifier) {
    val context = LocalContext.current
    if (launcher == LayoutLauncher.POJARUSH) return Image(painterResource(R.drawable.ic_launcher_art), contentDescription = null, modifier = modifier)
    val picture by produceState<ImageBitmap?>(null, launcher) {
        value = withContext(Dispatchers.IO) {
            launcher.app?.let { id -> runCatching { context.packageManager.getApplicationIcon(id).toBitmap(128, 128).asImageBitmap() }.getOrNull() }
                ?: launcher.picture?.let { url ->
                    val kept = java.io.File(context.filesDir, "launcher-icons/${launcher.name}.png")
                    val bitmap = kept.takeIf { it.isFile }?.let { Pictures.decode(it, 128) } ?: ModRegistry.icon(url)?.also { found ->
                        runCatching {
                            kept.parentFile?.mkdirs()
                            kept.outputStream().use { found.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                        }
                    }
                    bitmap?.asImageBitmap()
                }
        }
    }
    val found = picture
    if (found != null) Image(found, contentDescription = null, modifier = modifier) else LetterTile(launcher.title, modifier)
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
        modifier = Modifier.fillMaxWidth(),
        title = { Text(stringResource(R.string.controls_export_for)) },
        text = {
            // Two formats to a line, the one with the most launchers on a line of its own: all of them
            // are in sight on a phone on its side.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val option = @Composable { t: ExportTarget, modifier: Modifier -> ExportOption(t, target == t, modifier) { target = t } }
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    option(ExportTarget.POJARUSH, Modifier.weight(1.5f).fillMaxHeight())
                    option(ExportTarget.ZALITH, Modifier.weight(1f).fillMaxHeight())
                }
                option(ExportTarget.POJAV, Modifier.fillMaxWidth())
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    option(ExportTarget.FCL, Modifier.weight(1f).fillMaxHeight())
                    option(ExportTarget.DROIDBRIDGE, Modifier.weight(1f).fillMaxHeight())
                }
                Text(stringResource(R.string.controls_export_for_desc), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

@Composable
private fun ExportOption(target: ExportTarget, picked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.liquidGlass(shape, selected = picked).clip(shape).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            target.launchers.forEach { launcher ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LauncherIcon(launcher, Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)))
                    Text(launcher.title, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            }
        }
    }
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
