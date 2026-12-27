package com.wanderstest3.pojarush.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.Http
import com.wanderstest3.pojarush.horizon.ModCompiler
import com.wanderstest3.pojarush.horizon.ModKind
import com.wanderstest3.pojarush.horizon.ModRegistry
import com.wanderstest3.pojarush.horizon.ModVersions
import com.wanderstest3.pojarush.horizon.CurseForge
import com.wanderstest3.pojarush.horizon.Modrinth
import com.wanderstest3.pojarush.horizon.PackEntry
import com.wanderstest3.pojarush.horizon.PackKind
import com.wanderstest3.pojarush.horizon.RegistryEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Downloads go on while the player looks at other pages. */
private object Downloading {
    val scope: CoroutineScope = MainScope()
    val progress = mutableStateMapOf<String, Float>()
}

/** One tab's catalog: where it comes from, what is searched and what was found. */
class Catalog(val kind: PackKind) {
    val sources = if (kind == PackKind.MOD) listOf(RegistryEntry.POJARUSH, RegistryEntry.HORIZON) else listOf(RegistryEntry.MODRINTH, RegistryEntry.CURSEFORGE, RegistryEntry.HORIZON)
    var source by mutableIntStateOf(sources.first())
    var query by mutableStateOf("")
    var page by mutableIntStateOf(0)
    /** How many entries Modrinth has for the search; the other catalogs come whole ([found]). */
    var total by mutableIntStateOf(0)
    var entries by mutableStateOf<List<RegistryEntry>>(emptyList())

    val remote: Boolean get() = source == RegistryEntry.MODRINTH || source == RegistryEntry.CURSEFORGE

    val found by androidx.compose.runtime.derivedStateOf {
        val words = query.trim().lowercase()
        if (remote || words.isEmpty()) entries else entries.filter {
            words in it.name.lowercase() || words in it.id || words in it.summary.lowercase() || words in it.authors.lowercase()
        }
    }

    val pages: Int get() = (((if (remote) total else found.size) + Modrinth.PAGE - 1) / Modrinth.PAGE).coerceAtLeast(1)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var reload by mutableIntStateOf(0)
    var loadedReload = 0
}

@Composable
fun rememberCatalog(kind: PackKind): Catalog {
    val catalogs = remember { PackKind.entries.associateWith { Catalog(it) } }
    return catalogs.getValue(kind)
}

fun sourceName(source: Int): String = when (source) {
    RegistryEntry.POJARUSH -> "Pojarush Mods"
    RegistryEntry.MODRINTH -> "Modrinth"
    RegistryEntry.CURSEFORGE -> "CurseForge"
    else -> "Horizon"
}

/** The catalog's source, search and state, in the page's top card. */
@Composable
fun CatalogControls(c: Catalog) {
    val context = LocalContext.current
    val modrinth = c.source == RegistryEntry.MODRINTH
    val curseforge = c.source == RegistryEntry.CURSEFORGE
    val remote = c.remote
    LaunchedEffect(c, c.source, c.reload, if (remote) c.query else "", if (remote) c.page else 0) {
        if (remote && c.query.isNotBlank()) delay(400)
        val force = c.reload != c.loadedReload
        c.loading = true
        c.error = null
        runCatching {
            withContext(Dispatchers.IO) {
                if (curseforge && !CurseForge.configured) Modrinth.Page(emptyList(), 0)
                else if (curseforge) CurseForge.search(c.kind, c.query, c.page * Modrinth.PAGE)
                else if (modrinth) Modrinth.search(c.kind, c.query, c.page * Modrinth.PAGE)
                else ModRegistry.fetch(c.source, force).filter { it.packKind == c.kind }.let { Modrinth.Page(it, it.size) }
            }
        }.onSuccess {
            c.entries = it.entries
            c.total = it.total
            c.loadedReload = c.reload
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            c.entries = emptyList()
            c.error = it.message ?: it.javaClass.simpleName
        }
        c.loading = false
    }
    val search = @Composable { modifier: Modifier ->
        OutlinedTextField(
            value = c.query,
            onValueChange = { c.query = it; c.page = 0 },
            singleLine = true,
            placeholder = { Text(stringResource(R.string.registry_search)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_px_search), contentDescription = null, tint = AccentText, modifier = Modifier.size(18.dp)) },
            trailingIcon = { if (c.query.isNotEmpty()) IconAction(R.drawable.ic_px_close, stringResource(R.string.cancel), size = 26.dp) { c.query = ""; c.page = 0 } },
            modifier = modifier,
        )
    }
    // Source chips and actions wrap instead of overflowing narrow bento panels.
    Box(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Sources(c)
                AreaButton(stringResource(R.string.registry_refresh), enabled = !c.loading) { c.reload++ }
                AreaButton(stringResource(R.string.registry_open_site)) {
                    val site = if (curseforge) CurseForge.site(c.kind) else if (modrinth) Modrinth.site(c.kind) else ModRegistry.site(c.source)
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(site))) }
                }
            }
            search(Modifier.fillMaxWidth())
        }
    }
    if (curseforge) Hint(stringResource(if (CurseForge.configured) R.string.curseforge_compatibility else R.string.curseforge_setup))
    c.error?.let { Hint(stringResource(R.string.registry_failed, it)) }
    if (c.loading) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Hint(stringResource(R.string.registry_loading))
    }
}

@Composable
private fun Sources(c: Catalog) {
    c.sources.forEach { id ->
        FilterChip(selected = c.source == id, onClick = {
            if (c.source != id) {
                c.entries = emptyList()
                c.page = 0
                c.source = id
            }
        }, label = { OneLine(sourceName(id)) })
    }
}

/** The rows found, a page of [Modrinth.PAGE] at a time, drawn as they scroll into view. */
fun LazyListScope.catalog(c: Catalog, installed: List<PackEntry>, columns: Int = 1, onInstalled: () -> Unit) {
    val shown = if (c.remote) c.entries else c.found.drop(c.page * Modrinth.PAGE).take(Modrinth.PAGE)
    if (shown.isEmpty() && !c.loading && c.error == null && !(c.source == RegistryEntry.CURSEFORGE && !CurseForge.configured)) item(key = "none") { Hint(stringResource(R.string.registry_empty)) }
    if (c.pages > 1) item(key = "pager-top") { Pager(c) }
    items(shown.chunked(columns), key = { row -> row.first().let { "${it.source}:${it.kind}:${it.id}" } }) { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { entry -> Box(Modifier.weight(1f)) { RegistryRow(entry, installed, onInstalled) } }
            if (row.size < columns) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        }
    }
    if (c.pages > 1 && shown.size > 6) item(key = "pager-bottom") { Pager(c) }
}

@Composable
private fun Pager(c: Catalog) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AreaButton(stringResource(R.string.registry_prev), enabled = !c.loading && c.page > 0) { c.page-- }
        Text(
            stringResource(R.string.registry_page, c.page + 1, c.pages),
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
        )
        AreaButton(stringResource(R.string.registry_next), enabled = !c.loading && c.page + 1 < c.pages) { c.page++ }
    }
}

@Composable
private fun RegistryRow(entry: RegistryEntry, installed: List<PackEntry>, onInstalled: () -> Unit) {
    val context = LocalContext.current
    val icon by produceState(entry.icon?.let { ModRegistry.cachedIcon(it)?.asImageBitmap() }, entry.icon) {
        if (value == null) value = entry.icon?.let { url -> withContext(Dispatchers.IO) { ModRegistry.icon(url)?.asImageBitmap() } }
    }
    val key = "${entry.source}:${entry.id}"
    val progress = Downloading.progress[key]
    val have = remember(entry, installed, progress == null) { ModRegistry.installedVersion(entry, installed) }
    val failed = stringResource(R.string.registry_failed, "%s")
    val done = stringResource(R.string.registry_installed_toast, "%s")
    fun install() {
        Downloading.progress[key] = 0f
        Downloading.scope.launch {
            val report = { p: Float -> Downloading.scope.launch { if (key in Downloading.progress) Downloading.progress[key] = p }; Unit }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    when (entry.source) {
                        RegistryEntry.MODRINTH -> Modrinth.install(entry, report)
                        RegistryEntry.CURSEFORGE -> CurseForge.install(entry, report)
                        else -> ModRegistry.install(entry, report)
                    }
                }
            }
            Downloading.progress.remove(key)
            result.onSuccess {
                onInstalled()
                Toast.makeText(context, done.replace("%s", entry.name), Toast.LENGTH_SHORT).show()
            }.onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
        }
    }
    val shape = RoundedCornerShape(12.dp)
    val page = ModRegistry.page(entry)
    // A catalog mod with no compiled file here, but with its source in the package.
    val compilable = ModCompiler.supported && entry.packKind == PackKind.MOD && entry.packageUrl.isNotEmpty() &&
        (entry.problem == RegistryEntry.Problem.WAITING || entry.problem == RegistryEntry.Problem.LICENSE)
    val built = compilable && installed.any { it.id == entry.id && it.info?.kind == ModKind.READY && ModVersions.compare(it.info.version, entry.version) >= 0 }
    fun compile() {
        ModCompiles.request(context, entry.name) {
            val file = ModCompiler.packageFile()
            file.outputStream().use { Http.download(entry.packageUrl, it, entry.size, "SHA-256", entry.sha256) {} }
            file
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth().liquidGlass(shape).clip(shape)
            .then(if (page != null) Modifier.clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) } } else Modifier)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ModIcon(icon, entry.name)
            Column(modifier = Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.basicMarquee())
                Text(
                    listOfNotNull(
                        if (entry.source == RegistryEntry.MODRINTH) "Minecraft ${entry.game}" else entry.version,
                        entry.authors,
                        entry.size.takeIf { it > 0 }?.let(::formatSize),
                        entry.downloads.takeIf { it > 0 }?.let { "${formatCount(it)} ⬇" },
                    ).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (entry.compiled && entry.kind == "native-mod") Text(stringResource(R.string.registry_native_ready), style = MaterialTheme.typography.labelSmall, color = AccentText)
            }
            when {
                progress != null -> CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                built -> AreaButton(stringResource(R.string.registry_installed), enabled = false) {}
                compilable -> AreaButton(stringResource(R.string.compile_button), enabled = !ModCompiles.busy) { compile() }
                entry.problem != null -> {}
                have == null -> AreaButton(stringResource(R.string.registry_install)) { install() }
                ModVersions.compare(have, entry.version) >= 0 -> AreaButton(stringResource(R.string.registry_installed), enabled = false) {}
                else -> AreaButton(stringResource(R.string.registry_update)) { install() }
            }
        }
        if (compilable) {
            if (!built) Text(stringResource(R.string.compile_waiting), style = MaterialTheme.typography.labelSmall, color = AccentText)
        } else entry.problem?.let { Text(problemText(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
        if (entry.summary.isNotBlank()) Text(entry.summary, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
}

private fun formatCount(n: Long): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 1_000 -> "%.1fK".format(n / 1_000.0)
    else -> n.toString()
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
