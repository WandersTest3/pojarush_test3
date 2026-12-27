package net.pl.peak.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import net.pl.peak.R
import net.pl.peak.horizon.HorizonManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private const val AUTHOR_SITE = "https://wanderstest3.github.io/Wanders_Test3/"

private fun openSite(context: Context) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AUTHOR_SITE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

val WideDialog = Modifier.fillMaxWidth(0.82f).widthIn(max = 760.dp)

private data class Credit(val name: String, val by: String, val license: String)

private val Credits = listOf(
    Credit("Horizon", "Ludovic Marie and the Horizon contributors", "LGPL-3.0-or-later"),
    Credit("Starling (touch controls and gamepad input)", "Vasysik and the Starling contributors", "MIT"),
    Credit("wgpu-hal, naga", "gfx-rs developers", "MIT / Apache-2.0"),
    Credit("AMD FidelityFX SDK (optical flow)", "Advanced Micro Devices, Inc.", "MIT"),
    Credit("Launcher icons in the controls export", "PojavLauncher, Zalith Launcher, Fold Craft Launcher, Amethyst and MojoLauncher", "GPL-3.0 / LGPL-3.0"),
    Credit("Pixelify Sans", "The Pixelify Sans Project Authors", "SIL OFL 1.1"),
    Credit("Pixelarticons", "Gerrit Halfmann", "MIT"),
    Credit("OpenJDK 25 (Java runtime from Zalith Launcher 2)", "OpenJDK contributors", "GPL-2.0 with Classpath Exception"),
    Credit("AndroidX, Jetpack Compose, Material 3, GameActivity", "The Android Open Source Project", "Apache-2.0"),
    Credit("Kotlin, kotlinx.coroutines", "JetBrains", "Apache-2.0"),
    Credit("OkHttp", "Square, Inc.", "Apache-2.0"),
    Credit("Apache Commons Compress", "The Apache Software Foundation", "Apache-2.0"),
    Credit("XZ for Java", "Lasse Collin and contributors", "0BSD"),
)

/** The creator's skin, shipped with the launcher (Wanders_Test3's own). */
private fun creatorSkin(context: Context): net.pl.peak.SkinData? = runCatching {
    context.assets.open("creator_skin.png").use { input ->
        BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply { inScaled = false })
    }?.let { net.pl.peak.SkinData(it, null, false) }
}.getOrNull()

@Composable
fun InfoDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val creator = remember { creatorSkin(context) }
    val scroll = rememberScrollState()
    PeakAlert(
        onDismissRequest = onDismiss,
        modifier = WideDialog,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(stringResource(R.string.info_title)) },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (creator != null) {
                    // The creator watches what is being read: the head turns to the text and
                    // follows the scroll, from the top lines down to the last ones.
                    val read = if (scroll.maxValue > 0) scroll.value.toFloat() / scroll.maxValue else 0f
                    val pitch by androidx.compose.animation.core.animateFloatAsState(-0.30f + read * 0.75f, label = "creator pitch")
                    SkinViewer(
                        creator,
                        Modifier.size(width = 110.dp, height = 220.dp).align(Alignment.CenterVertically),
                        spin = false,
                        crouches = true,
                        startAngle = -32f,
                        headYaw = -0.35f,
                        headPitch = pitch,
                    )
                }
                Column(Modifier.weight(1f).heightIn(max = 300.dp).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Peak v" + net.pl.peak.BuildConfig.VERSION_NAME.substringBefore('-'), fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.info_author))
                    Text(stringResource(R.string.info_website), fontWeight = FontWeight.Bold)
                    Text(
                        AUTHOR_SITE,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth().clickable { openSite(context) }.padding(vertical = 4.dp),
                    )
                    Licenses()
                    HorizontalDivider()
                    Text(stringResource(R.string.ownership), style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Text(stringResource(R.string.info_credits), fontWeight = FontWeight.Bold)
                    for (c in Credits) {
                        Column {
                            Text(c.name, fontWeight = FontWeight.Medium)
                            Text("${c.by} · ${c.license}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    HorizontalDivider()
                    Text(stringResource(R.string.info_minecraft), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close_action)) } },
    )
}

/** The licenses of the engine and of what it is made with, as the APK carries them. */
@Composable
private fun Licenses() {
    val context = LocalContext.current
    var shown by remember { mutableStateOf<List<String>>(emptyList()) }
    AreaButton(stringResource(R.string.third_party_licenses)) {
        shown = context.assets.list("licenses").orEmpty().sorted().flatMap { name ->
            listOf(name.substringBeforeLast('.')) + context.assets.open("licenses/$name").bufferedReader().use { it.readText() }.split(Regex("\\n\\s*\\n"))
        }
    }
    if (shown.isNotEmpty()) PeakAlert(
        onDismissRequest = { shown = emptyList() },
        modifier = WideDialog,
        confirmButton = { TextButton(onClick = { shown = emptyList() }) { Text(stringResource(R.string.ok)) } },
        title = { Text(stringResource(R.string.third_party_licenses)) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text(stringResource(R.string.third_party_licenses_desc)) }
                items(shown.size) { Text(shown[it], style = MaterialTheme.typography.bodySmall) }
            }
        },
    )
}
