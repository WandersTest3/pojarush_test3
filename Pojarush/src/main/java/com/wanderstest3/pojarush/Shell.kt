package com.wanderstest3.pojarush

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.ui.CardTitle
import com.wanderstest3.pojarush.ui.ControlsSettings
import com.wanderstest3.pojarush.ui.GraphicsApiSettings
import com.wanderstest3.pojarush.ui.Hint
import com.wanderstest3.pojarush.ui.LayoutSettings
import com.wanderstest3.pojarush.ui.MemorySettings
import com.wanderstest3.pojarush.ui.MouseSettings
import com.wanderstest3.pojarush.ui.PojarushCard
import com.wanderstest3.pojarush.ui.ResolutionSettings
import com.wanderstest3.pojarush.ui.Spot
import com.wanderstest3.pojarush.ui.tutorialSpot
import kotlinx.coroutines.launch

/** The parts of the main screen that are a phone's: its settings and its permissions. The PC has its own of this (desktop/). */
internal object Shell {
    val sections: List<Section> = Section.entries
    /** How many games ended under the launcher's window; here they have the screen to themselves. */
    const val ended = 0

    /** Whether that area's game is open beside the launcher. */
    fun playing(java: Boolean, cpp: Boolean) = false

    /** Whether the launcher's folder moved, as it does once the player lets it. */
    fun refreshed(context: android.content.Context): Boolean = Paths.refresh(context).also { if (it) Migrations.run(context) }

    @Composable
    fun Music() = com.wanderstest3.pojarush.ui.MusicPage()

    @Composable
    fun Page(section: Section, java: Boolean, cpp: Boolean, resumes: Int, onTour: () -> Unit) {
        val context = LocalContext.current
        when (section) {
            Section.Controls -> {
                val settings = remember { ControlSettings(context) }
                var layouts by remember { mutableIntStateOf(0) }
                Box(Modifier.tutorialSpot(Spot.Layouts)) {
                    androidx.compose.runtime.key(resumes, layouts) {
                        LayoutSettings(settings, onEdit = { context.startActivity(Intent(context, ControlEditorActivity::class.java)) }) {}
                    }
                }
                com.wanderstest3.pojarush.ui.HudSiteCard(settings) { layouts++ }
                com.wanderstest3.pojarush.ui.HudImagesSettings()
                ControlsSettings(settings) {}
                com.wanderstest3.pojarush.ui.MenuButtonSettings(settings) {}
            }
            Section.Mouse -> MouseSettings(remember { ControlSettings(context) }) {}
            Section.Graphics -> {
                val settings = remember { ControlSettings(context) }
                Column(Modifier.tutorialSpot(Spot.Graphics), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ResolutionSettings(settings) {}
                    if (java) {
                        com.wanderstest3.pojarush.ui.DefaultRenderer()
                        com.wanderstest3.pojarush.ui.JavaGraphics(com.wanderstest3.pojarush.javaedition.Versions.selected)
                    }
                    else if (!cpp) GraphicsApiSettings(settings)
                }
                com.wanderstest3.pojarush.ui.VulkanDriverCard(settings)
                com.wanderstest3.pojarush.ui.GameWindowCard(settings, java)
                if (java) com.wanderstest3.pojarush.ui.MobileGluesCard()
                MemorySettings(settings)
            }
            Section.Interface -> {
                val settings = remember { ControlSettings(context) }
                Column(Modifier.tutorialSpot(Spot.Interface), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    com.wanderstest3.pojarush.ui.InterfaceSettings(settings)
                }
            }
            Section.Others -> {
                val settings = remember { ControlSettings(context) }
                com.wanderstest3.pojarush.ui.ExtrasSettings(settings)
                com.wanderstest3.pojarush.ui.LauncherIdCard()
                (context as? android.app.Activity)?.let { com.wanderstest3.pojarush.ui.DiscordCard(it) }
                PojarushCard {
                    com.wanderstest3.pojarush.ui.AreaButton(stringResource(R.string.tut_again)) {
                        onTour()
                    }
                }
            }
            else -> {}
        }
    }

    fun exit(activity: android.app.Activity) {
        Thread {
            runCatching { HorizonManager.stopRunningGame(activity) }
            runCatching { com.wanderstest3.pojarush.javaedition.JavaLaunch.stopRunning(activity) }
            runCatching { com.wanderstest3.pojarush.falcon.FalconPlatform.stopRunning(activity) }
            KeepAliveService.stop(activity, GameKeepAliveService::class.java)
            KeepAliveService.stop(activity, JavaKeepAliveService::class.java)
            KeepAliveService.stop(activity, FalconKeepAliveService::class.java)
            KeepAliveService.stop(activity, PrepareKeepAliveService::class.java)
            activity.runOnUiThread {
                activity.finishAndRemoveTask()
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }.start()
    }

    @Composable
    fun StorageStep() {
        val context = LocalContext.current
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        PojarushCard {
            CardTitle(stringResource(R.string.onboarding_storage_title))
            Hint(stringResource(R.string.onboarding_storage_body))
            Button(onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val app = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                    runCatching { context.startActivity(app) }.onFailure {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                } else {
                    permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }) { Text(stringResource(R.string.storage_grant)) }
        }
    }

    @Composable
    fun StorageCard() {
        val context = LocalContext.current
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        PojarushCard {
            CardTitle(stringResource(R.string.storage_title))
            Hint(stringResource(R.string.storage_needed))
            Button(onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val app = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                    runCatching { context.startActivity(app) }.onFailure {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                } else {
                    permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }) { Text(stringResource(R.string.storage_grant)) }
        }
    }
}
