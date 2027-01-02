package com.wanderstest3.pojarush.ui

import android.content.Context
import android.graphics.Canvas as AndroidCanvas
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wanderstest3.pojarush.LinkOpener
import com.wanderstest3.pojarush.MicrosoftAuth
import com.wanderstest3.pojarush.Pictures
import com.wanderstest3.pojarush.Profile
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.javaedition.JavaModrinth
import com.wanderstest3.pojarush.javaedition.OptiFine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Android's canvas over the one Compose draws on here. */
internal val androidx.compose.ui.graphics.Canvas.android: AndroidCanvas get() = AndroidCanvas.over(nativeCanvas)

fun screenSize(context: Context): Pair<Int, Int> = java.awt.Toolkit.getDefaultToolkit().screenSize.let { maxOf(it.width, it.height) to minOf(it.width, it.height) }

object FolderOpener {
    fun open(context: Context, dir: File) {
        dir.mkdirs()
        runCatching { com.wanderstest3.pojarush.desktop.System.show(dir) }.onFailure { Toast.makeText(context, context.getString(R.string.folder_path_toast, dir.absolutePath), Toast.LENGTH_LONG).show() }
    }
}

/** What [file] holds, read away from the window's thread. */
@Composable
private fun rememberPicture(key: Any?, side: Int, file: () -> File?): ImageBitmap? {
    val picture by produceState<ImageBitmap?>(null, key) { value = withContext(Dispatchers.IO) { runCatching { file()?.let { Pictures.decode(it, side) }?.asImageBitmap() }.getOrNull() } }
    return picture
}

@Composable
fun WallpaperBackground() {
    val context = LocalContext.current
    val settings = remember { ControlSettings(context) }
    val version = WallpaperState.version
    val path = remember(version) { settings.wallpaper }
    val dim = remember(version) { settings.wallpaperDim }
    if (path.isEmpty()) return
    val picture = rememberPicture(path, 2560) { File(path).takeIf { it.isFile } } ?: return
    Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
}

@Composable
fun WallpaperOption(settings: ControlSettings) {
    val context = LocalContext.current
    var path by remember { mutableStateOf(settings.wallpaper) }
    fun choose(next: String) {
        settings.wallpaper = next
        path = next
        WallpaperState.version++
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { ControlLayouts.importWallpaper(uri) }.onSuccess { choose(it.absolutePath) }
            .onFailure { Toast.makeText(context, context.getString(R.string.controls_import_failed, it.message.orEmpty()), Toast.LENGTH_LONG).show() }
    }
    ExpandableOption(stringResource(R.string.wallpaper_title), if (path.isEmpty()) stringResource(R.string.wallpaper_none_short) else File(path).nameWithoutExtension) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { picker.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.wallpaper_choose)) }
            if (path.isNotEmpty()) OutlinedButton(onClick = { choose("") }) { Text(stringResource(R.string.wallpaper_remove)) }
        }
        if (path.isNotEmpty()) SettingSlider(stringResource(R.string.wallpaper_dim), settings.wallpaperDim, 0f..0.90f, 0.05f, { "${Math.round(it * 100)}%" }, default = 0.20f) {
            settings.wallpaperDim = it
            WallpaperState.version++
        }
    }
}

/** A wallpaper is chosen in the settings; nothing waits for it. */
@Composable
fun OnboardingWallpaperStep(onFinished: () -> Unit) = LaunchedEffect(Unit) { onFinished() }

@Composable
fun GraphicsApiSettings(settings: ControlSettings) {
    var api by remember { mutableStateOf(settings.graphicsApi) }
    PojarushCard {
        CardTitle(stringResource(R.string.graphics_api_title))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("auto" to stringResource(R.string.graphics_api_auto), "vulkan" to stringResource(R.string.graphics_api_vulkan), "dx12" to "DirectX 12", "opengl" to stringResource(R.string.graphics_api_opengl)).forEach { (id, label) ->
                FilterChip(selected = api == id, onClick = {
                    api = id
                    settings.graphicsApi = id
                }, label = { Text(label) })
            }
        }
        Hint(stringResource(R.string.graphics_api_desc))
    }
}

/** A project's pictures over the whole window, one at a time. */
@Composable
fun PictureViewer(shots: List<JavaModrinth.Shot>, first: Int, onDismiss: () -> Unit) = Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    var at by remember { mutableIntStateOf(first.coerceIn(0, shots.lastIndex)) }
    val url = shots[at].url
    val picture = rememberPicture(url, 2560) { pictureFile(url) }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.92f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss), contentAlignment = Alignment.Center) {
        if (picture == null) BusyIcon() else Image(picture, null, Modifier.fillMaxSize().padding(40.dp), contentScale = ContentScale.Fit)
        if (shots.size > 1) {
            IconAction(R.drawable.ic_px_chevron_left, stringResource(R.string.donation_back), Modifier.align(Alignment.CenterStart).padding(8.dp), size = 40.dp) { at = (at + shots.size - 1) % shots.size }
            IconAction(R.drawable.ic_px_chevron_right, stringResource(R.string.pc_next), Modifier.align(Alignment.CenterEnd).padding(8.dp), size = 40.dp) { at = (at + 1) % shots.size }
        }
    }
}

/** OptiFine's own download page, in the browser: its author gives the file nowhere else. What it downloads is chosen here. */
@Composable
internal fun OptiFinePage(file: String, onDismiss: () -> Unit, onFile: (url: String, cookies: String, agent: String) -> Unit) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? -> uri?.let { onFile(it.toString(), "", "") } }
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text("OptiFine") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint(stringResource(R.string.java_optifine_page))
                Text(file, fontWeight = FontWeight.Bold)
                AreaButton(stringResource(R.string.pc_open_page)) { LinkOpener.open(context, OptiFine.page(file)) }
                AreaButton(stringResource(R.string.pc_choose_file)) { picker.launch("application/java-archive") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The skins' site, in the browser: a skin downloaded there comes in with the button beside this one. */
@Composable
internal fun rememberSkinSite(onFile: (File) -> Unit): () -> Unit {
    val context = LocalContext.current
    return { LinkOpener.open(context, "https://namemc.com/minecraft-skins") }
}

/** Signs in on Microsoft's own page in the browser, with a code the launcher shows. */
@Composable
internal fun rememberMicrosoftLogin(onBusy: (Boolean) -> Unit, onFail: (String?) -> Unit, onDone: (Profile) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asked by remember { mutableStateOf<DeviceLogin?>(null) }
    var work by remember { mutableStateOf<Job?>(null) }
    fun end() {
        work?.cancel()
        work = null
        asked = null
        onBusy(false)
    }
    asked?.let { login ->
        PojarushAlert(
            onDismissRequest = {
                end()
                onFail(null)
            },
            title = { Text("Microsoft") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.pc_login_code))
                    SelectionContainer { Text(login.code, style = MaterialTheme.typography.headlineMedium, color = AccentText, fontWeight = FontWeight.Bold) }
                    AreaButton(stringResource(R.string.pc_open_page)) { login.open(context) }
                    BusyBar()
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    end()
                    onFail(null)
                }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    return {
        onBusy(true)
        work = scope.launch {
            runCatching {
                val login = withContext(Dispatchers.IO) { DeviceLogin.ask() }
                asked = login
                login.open(context)
                login.wait()
            }.onSuccess {
                end()
                onDone(it)
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                end()
                onFail(it.message)
            }
        }
    }
}

/** What Microsoft gives to sign in with from another window: [code] goes in its page. */
private class DeviceLogin(val code: String, private val secret: String, private val page: String, private val every: Long, private val until: Long) {
    /** Copies the code, and opens the page to paste it in. */
    fun open(context: Context) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Microsoft", code))
        LinkOpener.open(context, page)
    }

    suspend fun wait(): Profile {
        var pause = every
        while (System.currentTimeMillis() < until) {
            delay(pause)
            val (status, said) = withContext(Dispatchers.IO) {
                MicrosoftAuth.postFormRaw(MicrosoftAuth.TOKEN, mapOf("client_id" to MicrosoftAuth.CLIENT_ID, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code", "device_code" to secret))
            }
            if (status in 200..299) return withContext(Dispatchers.IO) { MicrosoftAuth.minecraftLogin(said.getString("access_token"), said.optString("refresh_token")) }
            when (said.optString("error")) {
                "authorization_pending" -> {}
                "slow_down" -> pause += 5_000
                else -> throw IOException(said.optString("error_description").lineSequence().firstOrNull().orEmpty().ifEmpty { "HTTP $status" })
            }
        }
        throw IOException("The code expired")
    }

    companion object {
        fun ask(): DeviceLogin {
            val (status, said) = MicrosoftAuth.postFormRaw("https://login.live.com/oauth20_connect.srf", mapOf("client_id" to MicrosoftAuth.CLIENT_ID, "scope" to MicrosoftAuth.SCOPE, "response_type" to "device_code"))
            if (status !in 200..299) throw IOException(said.optString("error_description").ifEmpty { "HTTP $status" })
            return DeviceLogin(said.getString("user_code"), said.getString("device_code"), said.getString("verification_uri"), said.optLong("interval", 5) * 1000, System.currentTimeMillis() + said.optLong("expires_in", 900) * 1000)
        }
    }
}
