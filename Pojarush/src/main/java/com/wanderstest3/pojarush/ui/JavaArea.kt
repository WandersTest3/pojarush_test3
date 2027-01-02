package com.wanderstest3.pojarush.ui

import android.content.Context
import com.wanderstest3.pojarush.falcon.Falcon
import android.content.Intent
import android.app.Activity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.Pictures
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.horizon.RustVersion
import com.wanderstest3.pojarush.javaedition.BlockIcons
import com.wanderstest3.pojarush.javaedition.Components
import com.wanderstest3.pojarush.javaedition.Fetch
import com.wanderstest3.pojarush.javaedition.Fetcher
import com.wanderstest3.pojarush.javaedition.InstalledVersion
import com.wanderstest3.pojarush.javaedition.Loader
import com.wanderstest3.pojarush.javaedition.Versions
import com.wanderstest3.pojarush.javaedition.Work
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Which Minecraft the launcher is for now: the one in Rust, Minecraft Java, or Falcon, the one in C++. */
enum class Area { RUST, JAVA, CPP }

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
    val cpp: Boolean get() = current == Area.CPP
    /** The tab of what isn't told yet is open. */
    var soon by mutableStateOf(false)

    /** Whether everything Java needs was fetched, or is being, since the player chose it. */
    fun fetchOnce(context: Context): Boolean {
        if (prefs(context).getBoolean("java_fetched", false)) return false
        prefs(context).edit().putBoolean("java_fetched", true).apply()
        return true
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) {
        accepted = prefs(context).getBoolean(ACCEPTED, false)
        val stored = prefs(context).getString(KEY, null)
        current = when {
            stored == Area.CPP.name -> Area.CPP
            accepted && stored == Area.JAVA.name -> Area.JAVA
            else -> Area.RUST
        }
    }

    fun choose(context: Context, area: Area) {
        prefs(context).edit().putString(KEY, area.name).putBoolean(ACCEPTED, accepted || area == Area.JAVA).apply()
        accepted = accepted || area == Area.JAVA
        current = area
    }
}

/** The buttons at the top of the launcher, joined in one: Rust, Java, C++ and what isn't told yet. */
@Composable
fun AreaSwitch(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var ask by remember { mutableStateOf(false) }
    var falcon by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    if (ask) PojarushAlert(
        onDismissRequest = { ask = false },
        title = { Text(stringResource(R.string.java_ask_title)) },
        text = { Text(stringResource(R.string.java_ask_body, if (Components.missing.isEmpty()) "110 MB" else megabytes(Components.missing.sumOf { it.size }))) },
        confirmButton = {
            TextButton(onClick = {
                ask = false
                Areas.choose(context, Area.JAVA)
            }) { Text(stringResource(R.string.yes)) }
        },
        dismissButton = { TextButton(onClick = { ask = false }) { Text(stringResource(R.string.no)) } },
    )
    if (falcon) PojarushAlert(
        onDismissRequest = { falcon = false },
        title = { Text("Falcon") },
        text = { Text(stringResource(R.string.falcon_about, Falcon.GAME) + "\n\n" + Falcon.CREDIT) },
        confirmButton = {
            TextButton(onClick = {
                falcon = false
                Falcon.tell(context)
                Areas.choose(context, Area.CPP)
            }) { Text(stringResource(R.string.ok)) }
        },
    )
    Row(modifier.liquidGlass(shape).clip(shape), verticalAlignment = Alignment.CenterVertically) {
        AreaTab("Rust", Areas.current == Area.RUST) { Areas.choose(context, Area.RUST) }
        AreaTab("Java", Areas.java) { if (Areas.accepted) Areas.choose(context, Area.JAVA) else ask = true }
        AreaTab("C++", Areas.current == Area.CPP) { if (Falcon.told(context)) Areas.choose(context, Area.CPP) else falcon = true }
        AreaTab("???", false) { Areas.soon = true }
    }
}

/** What the ??? tab has for now: the launcher gone dark, and that. A tap takes it away. */
@Composable
fun SoonCover() {
    if (!Areas.soon) return
    androidx.activity.compose.BackHandler { Areas.soon = false }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.75f))
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { Areas.soon = false },
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.area_soon), color = Color.White, fontSize = 104.sp, lineHeight = 112.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun AreaTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.background(if (selected) Strong else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = if (selected) Color.White else AccentText, maxLines = 1, softWrap = false)
    }
}

private val pictures = android.util.LruCache<String, ImageBitmap>(80)

/** The file of a picture of the internet, downloaded to the launcher's cache the first time, or of the phone's. */
fun pictureFile(url: String): File = if (url.startsWith("/")) File(url) else File(Paths.cache, "pictures/" + Integer.toHexString(url.hashCode()) + url.length).also {
    if (!it.isFile) Fetcher.one(Fetch(url, it))
}

/** A picture of the internet, kept in the launcher's cache. */
@Composable
fun rememberPicture(url: String?, side: Int): ImageBitmap? {
    val key = "$url@$side"
    val picture by produceState(pictures.get(key), key) {
        if (value != null || url.isNullOrEmpty()) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                Pictures.decode(pictureFile(url), side)?.asImageBitmap()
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
            if (s.progress != null) ProgressBar(s.progress) else BusyBar()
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

/** A version's picture: its modpack's, or the block it is known by. */
@Composable
fun VersionIcon(version: InstalledVersion, size: Int = 40) {
    val icon = rememberPicture(version.icon.takeIf { it.isFile }?.absolutePath, 128)
    if (icon != null) Image(icon, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size.dp).clip(RoundedCornerShape(8.dp)))
    else BlockIcon(BlockIcons.of(version), size, version.loader.title)
}

@Composable
fun LoaderIcon(loader: Loader, size: Int = 40) = BlockIcon(BlockIcons.of(loader), size, loader.title)

private val blocks = android.util.LruCache<BlockIcons.Block, ImageBitmap>(16)

/** One of Minecraft's blocks or a loader's own icon, or [name]'s first letter while there is nowhere to take it from. */
@Composable
fun BlockIcon(block: BlockIcons.Block, size: Int, name: String) {
    if (block == BlockIcons.Block.NYX) return PixelPicture(ImageBitmap.imageResource(R.drawable.nyx), size)
    // Looked for again when a version was downloaded.
    val there = Versions.all.size + if (HorizonManager.state.collectAsStateWithLifecycle().value is HorizonManager.State.Done) 1 else 0
    val picture by produceState(blocks.get(block), block, there) {
        if (value == null) value = withContext(Dispatchers.IO) { runCatching { BlockIcons.file(block)?.let { Pictures.decode(it, 96)?.asImageBitmap() } }.getOrNull() }?.also { blocks.put(block, it) }
    }
    val shown = picture
    if (shown != null) PixelPicture(shown, size)
    else LetterTile(name, Modifier.size(size.dp).clip(RoundedCornerShape(8.dp)))
}

/** [name]'s first letter, for what has no picture here. */
@Composable
fun LetterTile(name: String, modifier: Modifier) = Box(modifier.background(Strong), contentAlignment = Alignment.Center) {
    Text(name.take(1), color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
}

/** A picture that may be of a few pixels, which then stay sharp. */
@Composable
private fun PixelPicture(picture: ImageBitmap, size: Int) =
    Image(picture, contentDescription = null, modifier = Modifier.size(size.dp), filterQuality = if (picture.width <= 32) FilterQuality.None else FilterQuality.Low)

fun megabytes(bytes: Long): String = if (bytes >= 1L shl 30) "%.1f GB".format(bytes / 1073741824.0) else "${(bytes + 1_048_575) / 1_048_576} MB"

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
        if (java) version?.let { VersionIcon(it, 28) } else BlockIcon(BlockIcons.of(if (Areas.cpp) Falcon.GAME else HorizonManager.VERSION), 28, "Minecraft")
        Column {
            Text(stringResource(R.string.java_versions), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            OneLine(
                if (Areas.cpp) "Falcon ${Falcon.GAME}" else if (!java) "Minecraft ${HorizonManager.VERSION}" else version?.id ?: stringResource(R.string.java_no_version),
                style = MaterialTheme.typography.labelLarge, color = AccentText,
            )
        }
    }
}

/** The C++ area's Minecraft, the only one for now. */
@Composable
fun FalconVersionsDialog(onDismiss: () -> Unit, onDownload: () -> Unit, onManage: () -> Unit) {
    val work by Work.state.collectAsStateWithLifecycle()
    val taken by produceState(0L, work) { value = withContext(Dispatchers.IO) { if (Falcon.installed) Falcon.size() else 0L } }
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.java_versions)) },
        text = {
            ChoiceRow(
                true, "Falcon ${Falcon.GAME}", if (taken > 0) stringResource(R.string.rust_version_ready, megabytes(taken)) else stringResource(R.string.rust_version_absent),
                icon = { BlockIcon(BlockIcons.of(Falcon.GAME), 34, "Falcon") },
                more = { AreaButton(stringResource(R.string.java_manage), onClick = onManage) },
            ) {}
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDownload) { Text(stringResource(R.string.registry_tab_download)) } },
    )
}

/** The Rust area's two Minecrafts. */
@Composable
fun RustVersionsDialog(onDismiss: () -> Unit, onDownload: () -> Unit, onManage: () -> Unit) {
    val context = LocalContext.current
    val state by HorizonManager.state.collectAsStateWithLifecycle()
    val busy = state is HorizonManager.State.Running
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.java_versions)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RustVersion.entries.forEach { version ->
                    ChoiceRow(
                        HorizonManager.version == version, "Minecraft ${version.game}", rustDetail(version),
                        icon = { BlockIcon(BlockIcons.of(version.game), 34, "Minecraft") },
                        more = { AreaButton(stringResource(R.string.java_manage), onClick = onManage) },
                    ) { if (!busy) HorizonManager.choose(context, version) }
                }
                Hint(stringResource(R.string.rust_versions_body))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDownload) { Text(stringResource(R.string.registry_tab_download)) } },
    )
}

/** Whether a Rust version is ready, and how much it takes. */
@Composable
fun rustDetail(version: RustVersion): String {
    val state by HorizonManager.state.collectAsStateWithLifecycle()
    val prepared = remember(state, HorizonManager.changes) { HorizonManager.isPrepared(version) }
    val taken by produceState(0L, prepared, HorizonManager.changes) { value = withContext(Dispatchers.IO) { if (prepared) HorizonManager.sizeOf(version) else 0L } }
    return when {
        prepared && version.engineReady -> stringResource(R.string.rust_version_ready, megabytes(taken))
        prepared -> stringResource(R.string.rust_version_engine, megabytes(version.engineSize))
        else -> stringResource(R.string.rust_version_absent)
    }
}
