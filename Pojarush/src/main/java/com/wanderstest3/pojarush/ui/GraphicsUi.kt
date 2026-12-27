package com.wanderstest3.pojarush.ui

import android.os.PowerManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.LinkOpener
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.VulkanDrivers
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.javaedition.MobileGlues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A row of chips, one of them on. */
@Composable
fun <T> ChoiceChips(options: List<Pair<T, String>>, chosen: T, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (option, label) -> FilterChip(selected = option == chosen, onClick = { onPick(option) }, label = { OneLine(label) }) }
    }
}

/** The driver under Vulkan: the phone's, one the player brings, or a plugin app's. Each is tried before it is kept. */
@Composable
fun VulkanDriverCard(settings: ControlSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var changes by remember { mutableIntStateOf(0) }
    val drivers by produceState(emptyList<VulkanDrivers.Driver>(), changes) { value = withContext(Dispatchers.IO) { VulkanDrivers.all(context) } }
    var chosen by remember { mutableStateOf(settings.vulkanDriver) }
    var trying by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<VulkanDrivers.Report?>(null) }
    var refused by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<VulkanDrivers.Driver?>(null) }
    fun choose(driver: VulkanDrivers.Driver?) {
        if (trying) return
        trying = true
        said = null
        refused = ""
        scope.launch {
            val report = withContext(Dispatchers.IO) { VulkanDrivers.check(context, driver) }
            trying = false
            if (report.error.isNotEmpty() && driver != null) {
                refused = context.getString(R.string.driver_refused, driver.name, report.error)
                return@launch
            }
            said = report.takeIf { it.error.isEmpty() }
            chosen = driver?.id.orEmpty()
            settings.vulkanDriver = chosen
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { VulkanDrivers.import(context, uri) } }.onSuccess {
                changes++
                choose(it)
            }.onFailure { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
        }
    }
    deleting?.let { driver ->
        DeleteDialog(driver.name, onDismiss = { deleting = null }) {
            deleting = null
            VulkanDrivers.remove(context, driver)
            chosen = settings.vulkanDriver
            changes++
        }
    }
    PojarushCard {
        CardTitle(stringResource(R.string.driver_title))
        Hint(stringResource(R.string.driver_desc))
        ChoiceRow(chosen.isEmpty() || drivers.none { it.id == chosen }, stringResource(R.string.driver_system), "") { choose(null) }
        drivers.forEach { driver ->
            ChoiceRow(
                chosen == driver.id, driver.name, driver.detail,
                more = driver.folder?.let { { IconAction(R.drawable.ic_px_trash, stringResource(R.string.controls_delete), size = 32.dp) { deleting = driver } } },
            ) { choose(driver) }
        }
        if (trying) {
            Hint(stringResource(R.string.driver_trying))
            BusyBar()
        }
        said?.let { Text("${it.gpu} · Vulkan ${it.version}", style = MaterialTheme.typography.bodySmall, color = AccentText) }
        if (refused.isNotEmpty()) Text(refused, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AreaButton(stringResource(R.string.driver_import), enabled = !trying) { picker.launch(arrayOf("*/*")) }
            AreaButton(stringResource(R.string.driver_get)) { LinkOpener.open(context, VulkanDrivers.TURNIP) }
        }
    }
}

/** How a game's window is drawn. [java] has what only Minecraft Java knows. */
@Composable
fun GameWindowCard(settings: ControlSettings, java: Boolean) {
    val context = LocalContext.current
    val steady = remember { context.getSystemService(PowerManager::class.java).isSustainedPerformanceModeSupported }
    var vsync by remember { mutableStateOf(settings.javaVsync) }
    PojarushCard {
        CardTitle(stringResource(R.string.window_title))
        if (java) {
            Text("VSync", style = MaterialTheme.typography.bodyMedium)
            ChoiceChips(ControlSettings.VSYNCS.zip(listOf(stringResource(R.string.window_vsync_game), stringResource(R.string.window_on), stringResource(R.string.window_off))), vsync) {
                vsync = it
                settings.javaVsync = it
            }
            Hint(stringResource(R.string.window_vsync_desc))
            SettingSwitch(stringResource(R.string.window_fast_cores), settings.fastCores, stringResource(R.string.window_fast_cores_desc)) { settings.fastCores = it }
            SettingSwitch(stringResource(R.string.window_texture), settings.textureView, stringResource(R.string.window_texture_desc)) { settings.textureView = it }
        }
        if (steady) SettingSwitch(stringResource(R.string.window_steady), settings.steadySpeed, stringResource(R.string.window_steady_desc)) { settings.steadySpeed = it }
        SettingSwitch(stringResource(R.string.window_camera), settings.aroundCamera) { settings.aroundCamera = it }
    }
}

/** What MobileGlues lets the player choose of its own. */
@Composable
fun MobileGluesCard() {
    val config = remember { MobileGlues.read() }
    fun number(key: String, default: Int = 0) = config.optInt(key, default)
    var errors by remember { mutableIntStateOf(number("enableNoError").let { if (it < 2) 0 else it }) }
    var version by remember { mutableIntStateOf(number("customGLVersion")) }
    PojarushCard {
        ExpandableOption("MobileGlues", stringResource(R.string.java_settings)) {
            SettingSlider(
                stringResource(R.string.mg_cache), number(MobileGlues.SHADER_CACHE, MobileGlues.CACHE).coerceIn(0, 256).toFloat(), 0f..256f, 32f,
                { "${it.toInt()} MB" }, default = MobileGlues.CACHE.toFloat(),
            ) { MobileGlues.set(MobileGlues.SHADER_CACHE, it.toInt()) }
            Text(stringResource(R.string.mg_errors), style = MaterialTheme.typography.bodyMedium)
            ChoiceChips(listOf(0 to stringResource(R.string.window_off), 2 to "1", 3 to "2"), errors) {
                errors = it
                MobileGlues.set("enableNoError", it)
            }
            Text("OpenGL", style = MaterialTheme.typography.bodyMedium)
            ChoiceChips(MobileGlues.VERSIONS.map { it to if (it == 0) stringResource(R.string.graphics_api_auto) else "${it / 10}.${it % 10}" }, version) {
                version = it
                MobileGlues.set("customGLVersion", it)
            }
            MobileGlues.EXTENSIONS.forEach { (key, name) -> SettingSwitch(name, number(key) > 0) { MobileGlues.set(key, if (it) 1 else 0) } }
        }
    }
}
