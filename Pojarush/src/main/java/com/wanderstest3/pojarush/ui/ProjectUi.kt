package com.wanderstest3.pojarush.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.wanderstest3.pojarush.Markdown
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.javaedition.JavaModrinth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A mod, a pack or a modpack as the catalogs draw it, wherever it comes from. */
data class Shown(
    val key: String, val title: String, val summary: String, val detail: String, val icon: String?, val banner: String?, val color: Int? = null,
    /** A word over the picture, like why it can't be installed. */
    val note: String = "", val bad: Boolean = false,
)

fun openSite(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

fun columnsFor(width: Dp): Int = if (width >= 520.dp) 3 else 2

/** [items] in rows of [columns], as wide as each other. */
fun <T> LazyListScope.grid(items: List<T>, columns: Int, key: (T) -> String, card: @Composable (T, Modifier) -> Unit) {
    items(items.chunked(columns), key = { row -> "row:" + key(row[0]) }) { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { card(it, Modifier.weight(1f)) }
            repeat(columns - row.size) { Box(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Banner(url: String?, icon: String?, color: Int?, modifier: Modifier) {
    val picture = rememberPicture(url, 480)
    // Without a picture of its own, its icon behind a shade.
    val behind = rememberPicture(icon.takeIf { url == null }, 128)
    if (picture == null && behind != null) Box(modifier) {
        Image(behind, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Color(0x8C000000)))
    } else if (picture != null) Image(picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    else Box(modifier.background(Brush.linearGradient(listOf(color?.let { Color(0xFF000000.toInt() or it) } ?: preciseAccent(UiPrefs.accent), Color(0xFF101014)))))
}

@Composable
fun ProjectCard(one: Shown, modifier: Modifier, action: String?, enabled: Boolean = true, progress: Float? = null, onAction: () -> Unit, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.liquidGlass(shape).clip(shape).clickable(onClick = onOpen)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2.4f)) {
            Banner(one.banner, one.icon, one.color, Modifier.fillMaxSize())
            if (one.note.isNotEmpty()) Text(
                one.note, style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).background(if (one.bad) Color(0xD98C1D18) else Color(0xB3000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModIcon(rememberPicture(one.icon, 128), one.title, 36.dp)
                Column(Modifier.weight(1f)) {
                    OneLine(one.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    OneLine(one.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(one.summary, style = MaterialTheme.typography.bodySmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp))
            else AreaButton(action.orEmpty(), Modifier.fillMaxWidth(), enabled = enabled && action != null, onClick = onAction)
        }
    }
}

/** Everything there is to know about a project. */
class ProjectDetails(
    val body: String, val gallery: List<JavaModrinth.Shot>, /** A name and what it is. */ val facts: List<Pair<String, String>>, val links: List<Pair<String, String>>,
)

/** A project's own page inside the launcher: its description, pictures, files and the rest. */
@Composable
fun ProjectPage(
    one: Shown, site: String?, load: suspend () -> ProjectDetails, action: String?, enabled: Boolean, onAction: () -> Unit, onBack: () -> Unit,
    files: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    var tab by remember(one.key) { mutableIntStateOf(0) }
    var tries by remember { mutableIntStateOf(0) }
    val details by produceState<Result<ProjectDetails>?>(null, one.key, tries) {
        value = null
        value = runCatching { withContext(Dispatchers.IO) { load() } }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconAction(R.drawable.ic_px_chevron_left, stringResource(R.string.donation_back), size = 32.dp, onClick = onBack)
            ModIcon(rememberPicture(one.icon, 128), one.title, 40.dp)
            Column(Modifier.weight(1f)) {
                OneLine(one.title, style = MaterialTheme.typography.titleMedium, color = AccentText, fontWeight = FontWeight.Bold)
                OneLine(one.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (action != null) AreaButton(action, enabled = enabled, onClick = onAction)
            if (site != null) AreaButton(stringResource(R.string.page_browser), Modifier.widthIn(max = 260.dp)) { openSite(context, site) }
        }
        if (one.summary.isNotBlank()) Text(one.summary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val all = details?.getOrNull()
        val tabs = listOfNotNull(
            0 to stringResource(R.string.page_about),
            if (all?.gallery.isNullOrEmpty()) null else 1 to stringResource(R.string.page_gallery),
            if (files == null) null else 2 to stringResource(R.string.java_versions),
            3 to stringResource(R.string.page_details),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEach { (id, label) -> FilterChip(selected = tab == id, onClick = { tab = id }, label = { OneLine(label) }) }
        }
        val failure = details?.exceptionOrNull()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                tab == 2 && files != null -> files()
                details == null -> LoadingRow()
                failure != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Hint(stringResource(R.string.registry_failed, failure.message.orEmpty()))
                    AreaButton(stringResource(R.string.registry_refresh)) { tries++ }
                }
                tab == 1 -> Gallery(all!!.gallery)
                tab == 3 -> Facts(all!!)
                else -> Description(all!!.body.ifBlank { one.summary })
            }
        }
    }
}

@Composable
private fun Description(text: String) {
    val link = "#%06X".format(AccentText.toArgb() and 0xFFFFFF)
    val page = remember(text, link) { Markdown.page(text, link) }
    val shape = RoundedCornerShape(12.dp)
    AndroidView(
        modifier = Modifier.fillMaxSize().liquidGlass(shape).clip(shape),
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (request.url.scheme == "https" || request.url.scheme == "http") openSite(view.context, request.url.toString())
                        return true
                    }
                }
            }
        },
        update = {
            if (it.tag != page) {
                it.tag = page
                it.loadDataWithBaseURL("https://modrinth.com/", page, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
    )
}

@Composable
private fun Gallery(shots: List<JavaModrinth.Shot>) {
    var open by remember { mutableStateOf<JavaModrinth.Shot?>(null) }
    open?.let { shot ->
        PojarushAlert(
            onDismissRequest = { open = null },
            title = shot.title.takeIf { it.isNotBlank() }?.let { { Text(it) } },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rememberPicture(shot.url, 1600)?.let { Image(it, contentDescription = shot.title, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))) } ?: LoadingRow()
                    if (shot.text.isNotBlank()) Text(shot.text)
                }
            },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { open = null }) { Text(stringResource(R.string.ok)) } },
        )
    }
    BoxWithConstraints {
        val columns = columnsFor(maxWidth)
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            grid(shots, columns, { it.url }) { shot, modifier ->
                val shape = RoundedCornerShape(12.dp)
                Box(modifier.aspectRatio(1.7f).liquidGlass(shape).clip(shape).clickable { open = shot }) {
                    rememberPicture(shot.url, 480)?.let { Image(it, contentDescription = shot.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    if (shot.title.isNotBlank()) Text(
                        shot.title, color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Facts(details: ProjectDetails) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PojarushCard {
            details.facts.filter { it.second.isNotBlank() }.forEach { (name, value) ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(name, Modifier.weight(0.32f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, Modifier.weight(0.68f), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (details.links.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                details.links.forEach { (name, url) -> AreaButton(name) { openSite(context, url) } }
            }
        }
    }
}

/** Up in one go: from far down the list the first rows are jumped to, and only the end is seen moving. */
private suspend fun LazyListState.toTop() {
    if (firstVisibleItemIndex > 6) scrollToItem(6)
    animateScrollToItem(0)
}

/** The button that takes a long list back to its start, once the player is far from it. */
@Composable
fun ToTopButton(list: LazyListState, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val away by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 1 } }
    if (!away) return
    Box(
        modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .border(1.5.dp, preciseAccent(UiPrefs.accent), CircleShape).clickable { scope.launch { list.toTop() } },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_px_chevron_up), contentDescription = stringResource(R.string.back_to_top), tint = AccentText, modifier = Modifier.size(20.dp))
    }
}
