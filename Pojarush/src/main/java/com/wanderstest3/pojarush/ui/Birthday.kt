package com.wanderstest3.pojarush.ui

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
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.HorizonManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

object Birthday {
    const val SITE = "https://wanderstest3.github.io/Wanders_Test3/"
    private const val PREFS = "pojarush_birthday"
    private const val MONTH = Calendar.DECEMBER
    private const val DAY = 23
    private const val WEEK = 7

    enum class Kind { Soon, Today, Late }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun due(context: Context, now: Calendar = Calendar.getInstance()): Kind? {
        if (now.get(Calendar.MONTH) != MONTH) return null
        val day = now.get(Calendar.DAY_OF_MONTH)
        val year = now.get(Calendar.YEAR)
        val p = prefs(context)
        val soon = p.getBoolean("soon_$year", false)
        val today = p.getBoolean("today_$year", false)
        val late = p.getBoolean("late_$year", false)
        return when {
            day == DAY && !today -> Kind.Today
            day in (DAY - WEEK) until DAY && !soon -> Kind.Soon
            day in (DAY + 1)..(DAY + WEEK) && !soon && !today && !late -> Kind.Late
            else -> null
        }
    }

    fun shown(context: Context, kind: Kind, now: Calendar = Calendar.getInstance()) {
        val key = when (kind) {
            Kind.Soon -> "soon"
            Kind.Today -> "today"
            Kind.Late -> "late"
        }
        prefs(context).edit().putBoolean("${key}_${now.get(Calendar.YEAR)}", true).apply()
    }

    fun cake(): ImageBitmap? = runCatching {
        val jar = File(HorizonManager.resources, "jars/client.jar").takeIf { it.isFile } ?: return null
        java.util.zip.ZipFile(jar).use { zip ->
            val entry = zip.getEntry("assets/minecraft/textures/item/cake.png") ?: return null
            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
        }
    }.getOrNull()
}

fun openSite(context: Context) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Birthday.SITE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private class Piece(var x: Float, var y: Float, val vx: Float, var vy: Float, var angle: Float, val spin: Float, val color: Color, val w: Float, val h: Float)

private val ConfettiColors = listOf(
    Color(0xFF9B4DD0), Color(0xFFFFC83D), Color(0xFF58D68D), Color(0xFFFF5C8A), Color(0xFF4DB8FF), Color(0xFFFFFFFF),
)

@Composable
fun Confetti(modifier: Modifier = Modifier) {
    val pieces = remember {
        val r = Random(System.nanoTime())
        List(140) {
            val a = r.nextFloat() * 2f * Math.PI.toFloat()
            val speed = 0.25f + r.nextFloat() * 0.75f
            Piece(
                x = 0.5f, y = 0.55f,
                vx = cos(a) * speed * 0.9f, vy = sin(a) * speed * 0.9f - 0.9f,
                angle = r.nextFloat() * 360f, spin = (r.nextFloat() - 0.5f) * 720f,
                color = ConfettiColors[r.nextInt(ConfettiColors.size)],
                w = 6f + r.nextFloat() * 6f, h = 3f + r.nextFloat() * 4f,
            )
        }
    }
    var time by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        var last = -1L
        while (true) {
            withInfiniteAnimationFrameMillis { now ->
                val dt = if (last < 0) 0f else ((now - last).coerceAtMost(50L)) / 1000f
                last = now
                for (p in pieces) {
                    p.vy += 1.2f * dt
                    p.x += p.vx * dt * 0.6f
                    p.y += p.vy * dt * 0.6f
                    p.angle += p.spin * dt
                }
                time = now
            }
            if (pieces.all { it.y > 1.2f }) break
        }
    }
    Canvas(modifier) {
        time
        val d = density
        for (p in pieces) {
            if (p.y > 1.2f) continue
            val at = Offset(p.x * size.width, p.y * size.height)
            rotate(p.angle, at) {
                drawRect(p.color, topLeft = Offset(at.x - p.w * d / 2f, at.y - p.h * d / 2f), size = Size(p.w * d, p.h * d))
            }
        }
    }
}

@Composable
fun BirthdayHost(onGift: () -> Unit) {
    val context = LocalContext.current
    var kind by remember { mutableStateOf(Birthday.due(context)) }
    val current = kind ?: return
    var cake by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(Unit) { cake = withContext(Dispatchers.IO) { Birthday.cake() } }
    fun close() {
        Birthday.shown(context, current)
        kind = null
    }
    fun gift() {
        close()
        onGift()
    }
    Dialog(onDismissRequest = { close() }, properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                modifier = WideDialog.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(22.dp)).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val image = cake
                if (current != Birthday.Kind.Soon && image != null) {
                    Image(image, contentDescription = null, filterQuality = FilterQuality.None, modifier = Modifier.size(64.dp))
                } else {
                    androidx.compose.material3.Icon(
                        androidx.compose.ui.res.painterResource(if (current == Birthday.Kind.Soon) R.drawable.ic_px_eye else R.drawable.ic_px_cake),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(56.dp),
                    )
                }
                when (current) {
                    Birthday.Kind.Soon -> {
                        Text(stringResource(R.string.birthday_soon), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = Color.White)
                        Button(onClick = { close() }) { Text(stringResource(R.string.birthday_ok)) }
                    }
                    Birthday.Kind.Today -> {
                        Text(stringResource(R.string.birthday_today_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = Color.White)
                        Text(stringResource(R.string.birthday_today_text), textAlign = TextAlign.Center, color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(modifier = Modifier.weight(1f), onClick = { gift() }) { Text(stringResource(R.string.birthday_yes)) }
                            OutlinedButton(modifier = Modifier.weight(1f), onClick = { close() }) { Text(stringResource(R.string.birthday_no)) }
                        }
                    }
                    Birthday.Kind.Late -> {
                        Text(stringResource(R.string.birthday_late), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(modifier = Modifier.weight(1f), onClick = { gift() }) { Text(stringResource(R.string.birthday_give)) }
                            OutlinedButton(modifier = Modifier.weight(1f), onClick = { close() }) { Text(stringResource(R.string.birthday_no_thanks)) }
                        }
                    }
                }
            }
            if (current != Birthday.Kind.Soon) Confetti(Modifier.fillMaxSize())
        }
    }
}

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
    // Minecraft Java.
    Credit("Fold Craft Launcher (the idea of the Java area's downloads, manager and settings for each version; none of its code)", "FCL-Team", "GPL-3.0"),
    Credit("Cryogenic Launcher (the idea of a picture for each version; none of its code)", "RussoViller", "GPL-3.0"),
    Credit("OpenJDK 8, 17, 21 and 25 for Android", "OpenJDK contributors; built by FCL-Team, after PojavLauncherTeam", "GPL-2.0 with Classpath Exception"),
    Credit("MobileGlues, SimpleFPEWrapper", "MobileGL-Dev", "LGPL-2.1 / LGPL-3.0"),
    Credit("GL4ES", "Sebastien Chevalier (ptitSeb), Ryan Hileman", "MIT"),
    Credit("NG-GL4ES (Krypton Wrapper)", "BZLZHH", "MIT"),
    Credit("LTW", "artdeell", "LGPL-3.0"),
    Credit("Mesa (Zink)", "Mesa contributors; built by AngelAuraMC", "MIT"),
    Credit("LWJGL 2 and 3", "Lightweight Java Game Library contributors", "BSD-3-Clause"),
    Credit("GLFW", "Marcus Geelnard, Camilla Löwy", "zlib"),
    Credit("SDL", "Sam Lantinga and contributors", "zlib"),
    Credit("Java Native Access (JNA)", "Timothy Wall, Matthias Bläsing and contributors", "Apache-2.0 or LGPL-2.1-or-later"),
    Credit("Caciocavallo", "Roman Kennke, Mario Torre and contributors", "GPL-2.0 with Classpath Exception"),
    Credit("OpenAL Soft", "Chris Robinson (kcat) and contributors", "LGPL-2.0-or-later"),
    Credit("FreeType", "The FreeType Project", "FreeType License"),
    Credit("shaderc, glslang, SPIRV-Tools, SPIRV-Cross", "Google, The Khronos Group and contributors", "Apache-2.0 and others"),
    Credit("libffi", "Anthony Green, Red Hat and contributors", "MIT"),
    Credit("DejaVu fonts", "DejaVu contributors, Bitstream", "Bitstream Vera / public domain"),
    Credit("authlib-injector (Ely.by accounts), downloaded from its site", "yushijinhun and contributors", "AGPL-3.0 with exceptions"),
    Credit("Fabric, Quilt, Forge, NeoForge, OptiFine and mods from Modrinth, downloaded from their sites", "Their authors", "Each its own"),
)

/** The creator's skin, shipped with the launcher (Wanders_Test3's own). */
private fun creatorSkin(context: Context): com.wanderstest3.pojarush.SkinData? = runCatching {
    context.assets.open("creator_skin.png").use { input ->
        BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply { inScaled = false })
    }?.let { com.wanderstest3.pojarush.SkinData(it, null, false) }
}.getOrNull()

@Composable
fun InfoDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val creator = remember { creatorSkin(context) }
    val scroll = rememberScrollState()
    PojarushAlert(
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
                    Text("Pojarush v" + com.wanderstest3.pojarush.BuildConfig.VERSION_NAME.substringBefore('-'), fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.info_author))
                    Text(stringResource(R.string.info_website), fontWeight = FontWeight.Bold)
                    Text(
                        Birthday.SITE,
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
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.donation_close)) } },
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
    if (shown.isNotEmpty()) PojarushAlert(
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
