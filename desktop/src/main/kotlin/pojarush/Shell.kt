package com.wanderstest3.pojarush

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.desktop.Games
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.ui.AreaButton
import com.wanderstest3.pojarush.ui.CardTitle
import com.wanderstest3.pojarush.ui.FolderOpener
import com.wanderstest3.pojarush.ui.Hint
import com.wanderstest3.pojarush.ui.PojarushCard
import com.wanderstest3.pojarush.ui.SettingSwitch
import com.wanderstest3.pojarush.ui.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The parts of the main screen that are a PC's. */
internal object Shell {
    val sections = listOf(Section.Home, Section.Mods, Section.Graphics, Section.Interface, Section.Others)
    val ended: Int get() = Games.ended

    fun playing(java: Boolean, cpp: Boolean) = (if (java) Games.Kind.JAVA else if (cpp) Games.Kind.FALCON else Games.Kind.RUST) in Games.open

    fun refreshed(context: Context) = false

    fun exit(window: android.app.Activity) {
        Games.Kind.entries.forEach { runCatching { Games.stop(it) } }
        com.wanderstest3.pojarush.desktop.System.leave()
    }

    @Composable
    fun Music() {}

    @Composable
    fun StorageStep() {}

    @Composable
    fun StorageCard() {}

    @Composable
    fun Page(section: Section, java: Boolean, cpp: Boolean, resumes: Int, onTour: () -> Unit) {
        val context = LocalContext.current
        val settings = remember { ControlSettings(context) }
        when (section) {
            Section.Graphics -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (java) com.wanderstest3.pojarush.ui.JavaGraphics(com.wanderstest3.pojarush.javaedition.Versions.selected)
                else if (!cpp) com.wanderstest3.pojarush.ui.GraphicsApiSettings(settings)
                com.wanderstest3.pojarush.ui.MemorySettings(settings)
            }
            Section.Interface -> com.wanderstest3.pojarush.ui.InterfaceSettings(settings)
            Section.Others -> {
                Extras(settings)
                com.wanderstest3.pojarush.ui.LauncherIdCard()
            }
            else -> {}
        }
    }

    @Composable
    private fun Extras(settings: ControlSettings) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var clean by remember { mutableStateOf(settings.cleanLogs) }
        var junk by remember { mutableLongStateOf(0L) }
        LaunchedEffect(Unit) { junk = withContext(Dispatchers.IO) { HorizonManager.junkSize(context) } }
        PojarushCard {
            CardTitle(stringResource(R.string.extras_title))
            SettingSwitch(stringResource(R.string.clean_logs), clean, stringResource(R.string.clean_logs_desc)) {
                settings.cleanLogs = it
                clean = it
                if (it) HorizonManager.pruneLogs()
            }
            AreaButton(if (junk > 0) stringResource(R.string.clean_junk_button, formatBytes(junk)) else stringResource(R.string.clean_junk_none), enabled = junk > 0) {
                scope.launch {
                    withContext(Dispatchers.IO) { HorizonManager.clearJunk(context) }
                    junk = withContext(Dispatchers.IO) { HorizonManager.junkSize(context) }
                }
            }
            Hint(stringResource(R.string.clean_junk_desc))
            AreaButton(stringResource(R.string.open_folder)) { FolderOpener.open(context, Paths.publicRoot) }
        }
    }
}
