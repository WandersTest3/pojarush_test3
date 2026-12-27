package com.wanderstest3.pojarush.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.Http
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.GameFiles
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.horizon.ModCompiler
import com.wanderstest3.pojarush.horizon.ModKind
import com.wanderstest3.pojarush.horizon.ModRegistry
import com.wanderstest3.pojarush.horizon.ModVersions
import com.wanderstest3.pojarush.horizon.PackEntry
import com.wanderstest3.pojarush.horizon.PackKind
import com.wanderstest3.pojarush.horizon.RegistryEntry
import com.wanderstest3.pojarush.horizon.RustVersion
import com.wanderstest3.pojarush.javaedition.BlockIcons
import com.wanderstest3.pojarush.javaedition.JavaModrinth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PAGE = 21

/** Downloads go on while the player looks at other pages. */
private object Downloading {
    val scope: CoroutineScope = MainScope()
    val progress = mutableStateMapOf<String, Float>()
}

/** One tab of Horizon's and Pojarush's own catalogs: what is searched, for which Minecraft, and what was found. */
class Catalog(val kind: PackKind) {
    var source by mutableIntStateOf(RegistryEntry.HORIZON)
    var version by mutableStateOf(HorizonManager.version)
    var query by mutableStateOf("")
    var page by mutableIntStateOf(0)
    var entries by mutableStateOf<List<RegistryEntry>>(emptyList())

    val found by androidx.compose.runtime.derivedStateOf {
        val words = query.trim().lowercase()
        if (words.isEmpty()) entries else entries.filter {
            words in it.name.lowercase() || words in it.id || words in it.summary.lowercase() || words in it.authors.lowercase()
        }
    }

    val pages: Int get() = ((found.size + PAGE - 1) / PAGE).coerceAtLeast(1)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var reload by mutableIntStateOf(0)
    var loadedReload = 0
    /** The one to be installed, and the one whose page is open. */
    var chosen by mutableStateOf<RegistryEntry?>(null)
    var open by mutableStateOf<RegistryEntry?>(null)
}

fun sourceName(source: Int): String = if (source == RegistryEntry.POJARUSH) "Pojarush Mods" else "Horizon"

/** The catalog's search and Minecraft, in the page's top card. [sources] has the chips of where it comes from. */
@Composable
fun CatalogControls(c: Catalog, sources: @Composable () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(c, c.source, c.reload, c.version) {
        val force = c.reload != c.loadedReload
        c.loading = true
        c.error = null
        runCatching { withContext(Dispatchers.IO) { ModRegistry.fetch(c.source, force, c.version).filter { it.packKind == c.kind } } }.onSuccess {
            c.entries = it
            c.loadedReload = c.reload
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            c.entries = emptyList()
            c.error = it.message ?: it.javaClass.simpleName
        }
        c.loading = false
    }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        sources()
        if (c.kind == PackKind.MOD) RustVersion.entries.forEach { version ->
            FilterChip(selected = c.version == version, onClick = {
                c.version = version
                c.page = 0
            }, label = { OneLine("Minecraft ${version.game}") })
        }
        AreaButton(stringResource(R.string.registry_refresh), Modifier.align(Alignment.CenterVertically), enabled = !c.loading) { c.reload++ }
        AreaButton(stringResource(R.string.registry_open_site), Modifier.align(Alignment.CenterVertically)) { openSite(context, ModRegistry.site(c.source)) }
    }
    SearchField(c.query, Modifier.fillMaxWidth()) {
        c.query = it
        c.page = 0
    }
    c.error?.let { Hint(stringResource(R.string.registry_failed, it)) }
    if (c.loading) LoadingRow()
}

private fun keyOf(entry: RegistryEntry, version: RustVersion) = "${entry.source}:${entry.id}:${version.game}"

/** A catalog mod with no compiled file here, but with its source in the package. */
private fun compilable(entry: RegistryEntry, version: RustVersion) = ModCompiler.supported && version == RustVersion.newest && entry.packKind == PackKind.MOD && entry.packageUrl.isNotEmpty() &&
    (entry.problem == RegistryEntry.Problem.WAITING || entry.problem == RegistryEntry.Problem.LICENSE)

@Composable
private fun shownOf(entry: RegistryEntry, version: RustVersion): Shown {
    val compile = compilable(entry, version)
    return Shown(
        keyOf(entry, version), entry.name, entry.summary,
        listOfNotNull(entry.version, entry.authors, entry.downloads.takeIf { it > 0 }?.let { "${count(it)} ⬇" }).filter { it.isNotBlank() }.joinToString(" · "),
        entry.icon, entry.banner, null,
        note = if (compile) stringResource(R.string.compile_waiting) else entry.problem?.let { problemText(it) } ?: if (entry.compiled && entry.kind == "native-mod") stringResource(R.string.registry_native_ready) else "",
        bad = !compile && entry.problem != null,
    )
}

/** What the button of [entry] says: whether it is there, can be, or only after compiling it. */
@Composable
private fun actionOf(entry: RegistryEntry, version: RustVersion, installed: List<PackEntry>): Pair<String, Boolean> {
    val have = remember(entry, installed) { ModRegistry.installedVersion(entry, installed) }
    val built = installed.any { it.id == entry.id && it.info?.kind == ModKind.READY && ModVersions.compare(it.info.version, entry.version) >= 0 }
    return when {
        compilable(entry, version) -> stringResource(if (built) R.string.registry_installed else R.string.compile_button) to (!built && !ModCompiles.busy)
        entry.problem != null -> stringResource(R.string.registry_tab_download) to false
        have == null -> stringResource(R.string.registry_tab_download) to true
        ModVersions.compare(have, entry.version) >= 0 -> stringResource(R.string.registry_installed) to false
        else -> stringResource(R.string.registry_update) to true
    }
}

private fun install(context: android.content.Context, entry: RegistryEntry, version: RustVersion, onInstalled: () -> Unit) {
    val key = keyOf(entry, version)
    if (compilable(entry, version)) {
        ModCompiles.request(context, entry.name) {
            val file = ModCompiler.packageFile()
            file.outputStream().use { Http.download(entry.packageUrl, it, entry.size, "SHA-256", entry.sha256) {} }
            file
        }
        return
    }
    Downloading.progress[key] = 0f
    Downloading.scope.launch {
        val report = { p: Float -> Downloading.scope.launch { if (key in Downloading.progress) Downloading.progress[key] = p }; Unit }
        val result = runCatching { withContext(Dispatchers.IO) { ModRegistry.install(entry, version, report) } }
        Downloading.progress.remove(key)
        result.onSuccess {
            onInstalled()
            Toast.makeText(context, context.getString(R.string.registry_installed_toast, entry.name), Toast.LENGTH_SHORT).show()
        }.onFailure { Toast.makeText(context, context.getString(R.string.registry_failed, it.message.orEmpty()), Toast.LENGTH_LONG).show() }
    }
}

/** The cards found, [PAGE] at a time, drawn as they scroll into view. */
fun LazyListScope.catalog(c: Catalog, installed: List<PackEntry>, columns: Int) {
    val shown = c.found.drop(c.page * PAGE).take(PAGE)
    if (shown.isEmpty() && !c.loading && c.error == null) item(key = "none") { Hint(stringResource(R.string.registry_empty)) }
    if (c.pages > 1) item(key = "pager-top") { Pager(c.page, c.pages, c.loading) { c.page = it } }
    grid(shown, columns, { "${it.source}:${it.kind}:${it.id}" }) { entry, modifier ->
        val (label, _) = actionOf(entry, c.version, installed)
        ProjectCard(shownOf(entry, c.version), modifier, label, progress = Downloading.progress[keyOf(entry, c.version)], onAction = { c.chosen = entry }) { c.open = entry }
    }
    if (c.pages > 1 && shown.size > 6) item(key = "pager-bottom") { Pager(c.page, c.pages, c.loading) { c.page = it } }
}

/** Which Minecraft a mod goes into on the left, and what there is of it for that one on the right. */
@Composable
fun RegistryDialog(entry: RegistryEntry, c: Catalog, onInstalled: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var version by remember { mutableStateOf(c.version) }
    val found by produceState<Result<RegistryEntry?>?>(null, version) {
        value = null
        value = runCatching { withContext(Dispatchers.IO) { ModRegistry.fetch(entry.source, of = version).firstOrNull { it.id == entry.id && it.kind == entry.kind } } }
    }
    val installed by produceState(emptyList<PackEntry>(), version) { value = withContext(Dispatchers.IO) { GameFiles.list(c.kind, version) } }
    val here = found?.getOrNull()
    val (label, able) = here?.let { actionOf(it, version, installed) } ?: (stringResource(R.string.registry_tab_download) to false)
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { OneLine(entry.name) },
        text = {
            Halves(
                left = {
                    Text(stringResource(R.string.java_for_version), style = MaterialTheme.typography.titleSmall, color = AccentText)
                    RustVersion.entries.forEach { one ->
                        ChoiceRow(version == one, "Minecraft ${one.game}", "Rust", icon = { BlockIcon(BlockIcons.of(one.game), 28, "Minecraft") }) { version = one }
                    }
                    if (c.kind == PackKind.MOD) Hint(stringResource(R.string.rust_mods_own))
                },
                right = {
                    Text(stringResource(R.string.java_files), style = MaterialTheme.typography.titleSmall, color = AccentText)
                    val result = found
                    when {
                        result == null -> LoadingRow()
                        result.isFailure -> Hint(stringResource(R.string.registry_failed, result.exceptionOrNull()?.message.orEmpty()))
                        here == null -> Hint(stringResource(R.string.java_files_none, "Minecraft ${version.game}"))
                        else -> {
                            ChoiceRow(true, here.version, listOf("Minecraft ${here.game}", if (here.size > 0) megabytes(here.size) else "").filter { it.isNotEmpty() }.joinToString(" · ")) {}
                            val shown = shownOf(here, version)
                            if (shown.note.isNotEmpty()) Text(shown.note, style = MaterialTheme.typography.bodySmall, color = if (shown.bad) MaterialTheme.colorScheme.error else AccentText)
                        }
                    }
                },
            )
        },
        confirmButton = {
            TextButton(enabled = able, onClick = {
                install(context, here!!, version, onInstalled)
                onDismiss()
            }) { Text(label) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A project of Horizon's or Pojarush's catalog inside the launcher. */
@Composable
fun RegistryPage(entry: RegistryEntry, c: Catalog, installed: List<PackEntry>) {
    val context = LocalContext.current
    val (label, _) = actionOf(entry, c.version, installed)
    ProjectPage(
        shownOf(entry, c.version), ModRegistry.page(entry) ?: ModRegistry.site(entry.source), load = {
            val o = entry.json
            fun list(key: String): List<String> = o?.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().filter { it.isNotBlank() }
            val versions = o?.optJSONArray("versions")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            val source = o?.optString("source").orEmpty()
            ProjectDetails(
                o?.optString("description").orEmpty() + versions.firstOrNull()?.optString("changelog").orEmpty().let { if (it.isBlank()) "" else "\n\n---\n\n### ${entry.version}\n\n$it" },
                list("screenshots").filter { it.startsWith("https://") }.map { JavaModrinth.Shot(it, "", "") },
                listOf(
                    context.getString(R.string.page_downloads) to if (entry.downloads > 0) entry.downloads.toString() else "",
                    context.getString(R.string.page_authors) to entry.authors,
                    context.getString(R.string.mod_menu_license) to o?.optString("license").orEmpty(),
                    "Minecraft" to versions.map { it.optString("game") }.distinct().joinToString(", "),
                    context.getString(R.string.java_versions) to versions.joinToString(", ") { it.optString("version") },
                    context.getString(R.string.page_categories) to (list("categories") + list("tags")).distinct().joinToString(", "),
                    context.getString(R.string.page_updated) to versions.firstOrNull()?.optString("published").orEmpty().take(10),
                ),
                if (source.startsWith("http")) listOf(context.getString(R.string.mod_menu_sources) to source) else emptyList(),
            )
        },
        action = label, enabled = true, onAction = { c.chosen = entry }, onBack = { c.open = null },
    )
}
