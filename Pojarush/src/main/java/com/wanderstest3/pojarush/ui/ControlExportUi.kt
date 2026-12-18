package com.wanderstest3.pojarush.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ExportTarget
import com.wanderstest3.pojarush.controls.LayoutInfo

private fun formatOf(target: ExportTarget): Int = when (target.format) {
    ExportTarget.Format.POJARUSH -> R.string.controls_export_format_pojarush
    ExportTarget.Format.ZALITH -> R.string.controls_export_format_zalith
    ExportTarget.Format.FCL -> R.string.controls_export_format_fcl
    ExportTarget.Format.POJAV -> R.string.controls_export_format_pojav
}

/** Picks the launcher a layout is exported for, each shown with its icon. */
@Composable
fun ExportLauncherDialog(onDismiss: () -> Unit, onPick: (ExportTarget) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.controls_export_for)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.controls_export_for_desc), style = MaterialTheme.typography.bodySmall)
                ExportTarget.entries.forEach { target ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(target) }.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Image(
                            painterResource(target.icon),
                            contentDescription = target.title,
                            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(target.title, style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(formatOf(target)), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {},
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
    AlertDialog(
        onDismissRequest = onDismiss,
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
            TextButton(onClick = onDismiss) { Text(stringResource(if (editable) R.string.cancel else R.string.ok)) }
        },
    )
}
