package com.wanderstest3.pojarush.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.Pictures
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.horizon.RustVersion
import com.wanderstest3.pojarush.javaedition.Components
import com.wanderstest3.pojarush.javaedition.Fetch
import com.wanderstest3.pojarush.javaedition.Fetcher
import com.wanderstest3.pojarush.javaedition.InstalledVersion
import com.wanderstest3.pojarush.javaedition.Loader
import com.wanderstest3.pojarush.javaedition.Modpacks
import com.wanderstest3.pojarush.javaedition.Versions
import com.wanderstest3.pojarush.javaedition.Work
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Which Minecraft the launcher is for now: the one in Rust or Minecraft Java. */
enum class Area { RUST, JAVA }

object Areas {
    private const val PREFS = "pojarush_launcher"
    private const val KEY = "area"
    private const val ACCEPTED = "java_accepted"

    var current by mutableStateOf(Area.RUST)
        private set
    /** Whether the player said yes to Minecraft Java. */
    var accepted by mutableStateOf(false)
        private set
    val java: Boolean get() = current == Area.JAVA

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) {
        accepted = prefs(context).getBoolean(ACCEPTED, false)
        current = if (accepted && prefs(context).getString(KEY, null) == Area.JAVA.name) Area.JAVA else Area.RUST
    }

    fun choose(context: Context, area: Area) {
        prefs(context).edit().putString(KEY, area.name).putBoolean(ACCEPTED, accepted || area == Area.JAVA).apply()
        accepted = accepted || area == Area.JAVA
        current = area
    }
}

/** The buttons at the top of the launcher, joined in one: Rust, Java and what isn't told yet. */
@Composable
fun AreaSwitch(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var ask by remember { mutableStateOf(false) }
    val soon = stringResource(R.string.area_soon)
    val shape = RoundedCornerShape(12.dp)
    if (ask) PojarushAlert(
        onDismissRequest = { ask = false },
        title = { Text(stringResource(R.string.java_ask_title)) },
        text = { Text(stringResource(R.string.java_ask_body)) },
        confirmButton = {
            TextButton(onClick = {
                ask = false
                Areas.choose(context, Area.JAVA)
            }) { Text(stringResource(R.string.yes)) }
        },
        dismissButton = { TextButton(onClick = { ask = false }) { Text(stringResource(R.string.no)) } },
    )
    Row(modifier.liquidGlass(shape).clip(shape), verticalAlignment = Alignment.CenterVertically) {
        AreaTab("Rust", !Areas.java) { Areas.choose(context, Area.RUST) }
        AreaTab("Java", Areas.java) { if (Areas.accepted) Areas.choose(context, Area.JAVA) else ask = true }
        AreaTab("???", false) { Toast.makeText(context, soon, Toast.LENGTH_SHORT).show() }
    }
}

@Composable
private fun AreaTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.background(if (selected) Purple else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = if (selected) Color.White else AccentText, maxLines = 1, softWrap = false)
    }
}

private val pictures = android.util.LruCache<String, ImageBitmap>(80)

/** A picture of the internet, kept in the launcher's cache. */
@Composable
fun rememberPicture(url: String?, side: Int): ImageBitmap? {
    val key = "$url@$side"
    val picture by produceState(pictures.get(key), key) {
        if (value != null || url.isNullOrEmpty()) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val file = if (url.startsWith("/")) File(url) else File(Paths.cache, "pictures/" + Integer.toHexString(url.hashCode()) + url.length).also {
                    if (!it.isFile) Fetcher.one(Fetch(url, it))
                }
                Pictures.decode(file, side)?.asImageBitmap()
            }.getOrNull()
        }?.also { pictures.put(key, it) }
    }
    return picture
}

/** What is being downloaded or installed for Minecraft Java, wherever the player looks. */
@Composable
fun WorkCard() {
    val state by Work.state.collectAsStateWithLifecycle()
    when (val s = state) {
        is Work.State.Running -> PojarushCard {
            OneLine(s.title, style = MaterialTheme.typography.titleSmall, color = AccentText)
            if (s.step.isNotEmpty()) Text(s.step, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            if (s.progress != null) LinearProgressIndicator(progress = { s.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Hint(stringResource(R.string.java_work_background))
            AreaButton(stringResource(R.string.cancel)) { Work.cancel() }
        }
        is Work.State.Failed -> PojarushCard {
            OneLine(s.title, style = MaterialTheme.typography.titleSmall, color = AccentText)
            Text(stringResource(R.string.registry_failed, s.message), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 6)
            AreaButton(stringResource(R.string.ok)) { Work.seen() }
        }
        else -> {}
    }
}

/** A version's picture: its modpack's, or its loader's letter on the launcher's color. */
@Composable
fun VersionIcon(version: InstalledVersion, size: Int = 40) {
    val icon = rememberPicture(File(version.folder, Modpacks.ICON).takeIf { it.isFile }?.absolutePath, 128)
    val shape = RoundedCornerShape(8.dp)
    if (icon != null) Image(icon, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size.dp).clip(shape))
    else LoaderIcon(version.loader, size)
}

@Composable
fun LoaderIcon(loader: Loader, size: Int = 40) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(8.dp)).background(loaderColor(loader)), contentAlignment = Alignment.Center) {
        Text(loader.title.take(1), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

private fun loaderColor(loader: Loader): Color = when (loader) {
    Loader.VANILLA -> Color(0xFF3C8527)
    Loader.FABRIC -> Color(0xFFB59B6F)
    Loader.QUILT -> Color(0xFF9722FF)
    Loader.FORGE -> Color(0xFF3B4A66)
    Loader.NEOFORGE -> Color(0xFFD7742F)
    Loader.OPTIFINE -> Color(0xFFB3261E)
    Loader.NYX -> Color(0xFF57197F)
}

fun megabytes(bytes: Long): String = if (bytes >= 1L shl 30) "%.1f GB".format(bytes / 1073741824.0) else "${(bytes + 1_048_575) / 1_048_576} MB"

/** What Minecraft Java runs on: Java, the window's libraries and the renderers. */
@Composable
fun JavaParts(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Work.state.collectAsStateWithLifecycle()
    var failed by remember { mutableStateOf(false) }
    val title = stringResource(R.string.java_parts_title)
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { Components.refresh(context.applicationContext) } }
        failed = Components.all.isEmpty()
    }
    // Read again when something is installed.
    Components.changes
    val busy = state is Work.State.Running
    fun fetch(parts: List<Components.Component>) = Work.start(context, title) {
        parts.filter { !it.installed }.forEach { part ->
            Components.install(part) { done -> Work.step("${part.name} (${done / 1_048_576} / ${megabytes(part.size)})", done.toFloat() / part.size.coerceAtLeast(1)) }
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PojarushCard {
            CardTitle(title)
            Hint(stringResource(R.string.java_parts_body))
            val missing = Components.needed.filter { !it.present }
            if (failed) {
                Text(stringResource(R.string.java_parts_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                AreaButton(stringResource(R.string.refresh)) {
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { Components.refresh(context.applicationContext) } }
                        failed = Components.all.isEmpty()
                    }
                }
            } else if (missing.isNotEmpty() && !busy) {
                AreaButton(stringResource(R.string.java_parts_needed, megabytes(missing.sumOf { it.size }))) { fetch(missing) }
            }
        }
        WorkCard()
        Components.all.filter { it.kind != "rust" }.forEach { part ->
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier.fillMaxWidth().liquidGlass(shape).clip(shape).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painterResource(if (part.kind == "java") R.drawable.ic_px_play else if (part.kind == "renderer") R.drawable.ic_px_graphics else R.drawable.ic_px_others),
                    contentDescription = null, tint = AccentText, modifier = Modifier.size(22.dp),
                )
                Column(Modifier.weight(1f)) {
                    OneLine(part.name, style = MaterialTheme.typography.titleSmall)
                    OneLine(partDetail(part), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when {
                    part.installed -> IconAction(R.drawable.ic_px_trash, stringResource(R.string.controls_delete), size = 30.dp) { if (!busy) Components.remove(part) }
                    part.present -> AreaButton(stringResource(R.string.registry_update), enabled = !busy) { fetch(listOf(part)) }
                    else -> AreaButton(stringResource(R.string.registry_tab_download), enabled = !busy) { fetch(listOf(part)) }
                }
            }
        }
    }
}

@Composable
private fun partDetail(part: Components.Component): String {
    val use = when (part.id) {
        "jre-8" -> "Minecraft ≤ 1.16.5"
        "jre-17" -> "Minecraft 1.17 – 1.20.4"
        "jre-21" -> "Minecraft 1.20.5 – 1.21.11"
        "jre-25" -> "Minecraft ≥ 26.1"
        "natives" -> stringResource(R.string.java_part_natives)
        "shaders" -> stringResource(R.string.java_part_shaders)
        else -> if (part.kind == "renderer") {
            val from = part.json.optString("min")
            val to = part.json.optString("max")
            listOf(stringResource(R.string.java_renderer), if (from.isEmpty() && to.isEmpty()) "" else "Minecraft " + (if (to.isEmpty()) "≥ $from" else if (from.isEmpty()) "≤ $to" else "$from – $to")).filter { it.isNotEmpty() }.joinToString(" · ")
        } else ""
    }
    return listOf(use, part.version, megabytes(part.size)).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** The button beside Play: which Minecraft it opens. */
@Composable
fun VersionButton(onOpen: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val java = Areas.java
    val version = Versions.selected
    Row(
        // It floats over the lists.
        Modifier.height(48.dp).widthIn(max = 260.dp).background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f), shape).liquidGlass(shape).clip(shape).clickable(onClick = onOpen).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (java && version != null) VersionIcon(version, 28)
        Column {
            Text(stringResource(R.string.java_versions), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(
                if (!java) "Minecraft ${HorizonManager.VERSION}" else version?.id ?: stringResource(R.string.java_no_version),
                style = MaterialTheme.typography.labelLarge, color = AccentText, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(),
            )
        }
    }
}

/** The Rust area's two Minecrafts. */
@Composable
fun RustVersionsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by HorizonManager.state.collectAsStateWithLifecycle()
    var changed by remember { mutableStateOf(0) }
    val busy = state is HorizonManager.State.Running
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.java_versions)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.rust_versions_body))
                RustVersion.entries.forEach { version ->
                    val prepared = remember(changed, state) { HorizonManager.isPrepared(version) }
                    val taken by produceState(0L, changed, prepared) { value = withContext(Dispatchers.IO) { if (prepared) HorizonManager.sizeOf(version) else 0L } }
                    val shape = RoundedCornerShape(12.dp)
                    Row(
                        Modifier.fillMaxWidth().clip(shape).clickable(enabled = !busy) { HorizonManager.choose(context, version) }.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = HorizonManager.version == version, enabled = !busy, onClick = { HorizonManager.choose(context, version) })
                        Column(Modifier.weight(1f)) {
                            Text("Minecraft ${version.game}", style = MaterialTheme.typography.titleSmall)
                            Hint(
                                when {
                                    prepared && version.engineReady -> stringResource(R.string.rust_version_ready, megabytes(taken))
                                    prepared -> stringResource(R.string.rust_version_engine, megabytes(version.engineSize))
                                    else -> stringResource(R.string.rust_version_absent)
                                }
                            )
                        }
                        if (prepared && HorizonManager.version != version) IconAction(R.drawable.ic_px_trash, stringResource(R.string.controls_delete), size = 30.dp) {
                            scope.launch {
                                withContext(Dispatchers.IO) { HorizonManager.removePrepared(version) }
                                changed++
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}
