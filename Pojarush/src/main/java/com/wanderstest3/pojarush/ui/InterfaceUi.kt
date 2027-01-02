package com.wanderstest3.pojarush.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ControlSettings
import java.io.File
import kotlinx.coroutines.launch

object WallpaperState {
    var version by mutableIntStateOf(0)
}

@Composable
fun InterfaceSettings(settings: ControlSettings) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(settings.fontMode) }
    var custom by remember { mutableStateOf(settings.customFont) }
    var fontVersion by remember { mutableIntStateOf(0) }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    fun choose(value: String, path: String) {
        settings.fontMode = value
        settings.customFont = path
        mode = value
        custom = path
        UiPrefs.fontMode = value
        UiPrefs.customFont = path
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        var last: File? = null
        uris.forEach { uri ->
            runCatching { last = ControlLayouts.importFont(context, uri) }
                .onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
        }
        last?.let {
            choose("custom", it.absolutePath)
            fontVersion++
        }
    }
    val fonts = remember(fontVersion) {
        ControlLayouts.fontDir().listFiles { f -> f.isFile && f.extension.lowercase() in setOf("ttf", "otf") }
            ?.sortedBy { it.name.lowercase() }.orEmpty()
    }
    var language by remember { mutableStateOf(settings.language) }
    var languageMenu by remember { mutableStateOf(false) }
    PojarushCard {
        CardTitle(stringResource(R.string.interface_title))
        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(stringResource(R.string.language), modifier = Modifier.weight(1f))
            Box {
                OutlinedButton(onClick = { languageMenu = true }) {
                    OneLine(com.wanderstest3.pojarush.Locales.all.firstOrNull { it.first == language }?.second ?: stringResource(R.string.language_system))
                }
                androidx.compose.material3.DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(stringResource(R.string.language_system)) },
                        onClick = {
                            languageMenu = false
                            language = ""
                            settings.language = ""
                            (context as? android.app.Activity)?.recreate()
                        }
                    )
                    com.wanderstest3.pojarush.Locales.all.forEach { (tag, name) ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(name) },
                            onClick = {
                                languageMenu = false
                                language = tag
                                settings.language = tag
                                (context as? android.app.Activity)?.recreate()
                            }
                        )
                    }
                }
            }
        }
        var fontMenu by remember { mutableStateOf(false) }
        val fontName = when {
            mode == "custom" && custom.isNotEmpty() -> File(custom).nameWithoutExtension
            mode == "system" -> stringResource(R.string.system_font)
            else -> stringResource(R.string.font_pixel)
        }
        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(stringResource(R.string.font_title), modifier = Modifier.weight(1f))
            Box {
                OutlinedButton(onClick = { fontMenu = true }) { OneLine(fontName) }
                androidx.compose.material3.DropdownMenu(expanded = fontMenu, onDismissRequest = { fontMenu = false }) {
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(stringResource(R.string.font_pixel)) },
                        onClick = { fontMenu = false; choose("minecraft", "") }
                    )
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(stringResource(R.string.system_font)) },
                        onClick = { fontMenu = false; choose("system", "") }
                    )
                    fonts.forEach { f ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(f.nameWithoutExtension) },
                            onClick = { fontMenu = false; choose("custom", f.absolutePath) },
                            trailingIcon = {
                                IconAction(R.drawable.ic_px_trash, stringResource(R.string.controls_delete), size = 26.dp) {
                                    if (custom == f.absolutePath) choose("minecraft", "")
                                    f.delete()
                                    fontVersion++
                                    fontMenu = false
                                }
                            },
                        )
                    }
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("+  " + stringResource(R.string.custom_font_choose)) },
                        onClick = {
                            fontMenu = false
                            picker.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/vnd.ms-opentype", "application/octet-stream"))
                        }
                    )
                }
            }
        }
        SettingSlider(stringResource(R.string.menu_background), settings.menuBackground, 0f..1.00f, 0.05f, { "${Math.round(it * 100)}%" }, default = 0.50f) {
            settings.menuBackground = it
            UiPrefs.menuBackground = it
        }
        SettingSlider(stringResource(R.string.font_size), settings.fontScale, 0.70f..1.50f, 0.05f, { "${Math.round(it * 100)}%" }, default = ControlSettings.FONT_SCALE) {
            settings.fontScale = it
            UiPrefs.fontScale = it
        }
        Hint(stringResource(R.string.custom_font_desc))
        AccentOption(settings)
        WallpaperOption(settings)
    }
}
