package com.wanderstest3.pojarush.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.horizon.GameFiles
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.horizon.ModChecks
import com.wanderstest3.pojarush.horizon.ModCompiler
import com.wanderstest3.pojarush.horizon.ModInfo
import com.wanderstest3.pojarush.horizon.ModKind
import com.wanderstest3.pojarush.horizon.ModPackage
import com.wanderstest3.pojarush.horizon.ModRegistry
import com.wanderstest3.pojarush.horizon.NeedsCompiling
import com.wanderstest3.pojarush.horizon.PackEntry
import com.wanderstest3.pojarush.horizon.PackKind
import com.wanderstest3.pojarush.horizon.RegistryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Mods, resource packs and shaders: what is installed, and the catalogs to download from. */
@Composable
fun ModsPage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var browse by rememberSaveable { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    val kind = PackKind.entries[tab]
    val entries by produceState<List<PackEntry>?>(null, kind, version) {
        value = withContext(Dispatchers.IO) {
            HorizonManager.ensureFolders()
            GameFiles.list(kind)
        }
    }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    val imported = stringResource(R.string.controls_imported, "%s")
    var native by remember { mutableStateOf<ModInfo?>(null) }
    var picked by remember { mutableStateOf<Uri?>(null) }
    LaunchedEffect(ModCompiles.finished) { version++ }
    var deleting by remember { mutableStateOf<PackEntry?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch {
            uris.forEach { uri ->
                runCatching { withContext(Dispatchers.IO) { GameFiles.import(context, kind, uri) } }
                    .onSuccess {
                        version++
                        Toast.makeText(context, imported.replace("%s", it.name), Toast.LENGTH_SHORT).show()
                    }
                    .onFailure { e ->
                        if (e is NeedsCompiling) {
                            native = e.info
                            picked = uri
                        }
                        else Toast.makeText(context, failed.replace("%s", e.message.orEmpty()), Toast.LENGTH_LONG).show()
                    }
            }
        }
    }
    native?.let { NativeModDialog(it, picked, onDismiss = { native = null }) { version++ } }
    CompilerQuestion()
    deleting?.let { entry ->
        PojarushAlert(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_confirm_title)) },
            text = { Text(stringResource(R.string.delete_confirm_text, entry.name)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        withContext(Dispatchers.IO) { GameFiles.delete(kind, entry) }
                        version++
                    }
                }) { Text(stringResource(R.string.controls_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    val catalog = rememberCatalog(kind)
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    // Another page, tab or source of the catalog is read from its top.
    LaunchedEffect(kind, browse, catalog.source, catalog.page) { list.scrollToItem(0) }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val columns = if (maxWidth >= 600.dp) 2 else 1
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 72.dp),
    ) {
        item(key = "tabs") {
            Box(Modifier) {
            PojarushCard {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(Modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(R.string.mods_tab_mods, R.string.mods_tab_resource, R.string.mods_tab_shaders).forEachIndexed { i, label ->
                            FilterChip(
                                selected = tab == i,
                                onClick = { tab = i },
                                label = { OneLine(stringResource(label)) },
                                modifier = if (i == PackKind.SHADER.ordinal) Modifier else Modifier,
                            )
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    FilterChip(selected = !browse, onClick = { browse = false }, label = { OneLine(stringResource(R.string.registry_tab_installed)) })
                    FilterChip(selected = browse, onClick = { browse = true }, label = { OneLine(stringResource(R.string.registry_tab_download)) }, modifier = Modifier)
                }
                if (browse) {
                    CatalogControls(catalog)
                    AreaButton(stringResource(R.string.mods_import)) { picker.launch(arrayOf("*/*")) }
                }
                else {
                    Hint(
                        stringResource(
                            when (kind) {
                                PackKind.MOD -> R.string.mods_desc_mods
                                PackKind.RESOURCE -> R.string.mods_desc_resource
                                PackKind.SHADER -> R.string.mods_desc_shaders
                            }
                        )
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AreaButton(stringResource(R.string.mods_import)) { picker.launch(arrayOf("*/*")) }
                        AreaButton(stringResource(R.string.open_folder)) { FolderOpener.open(context, GameFiles.dir(kind)) }
                        if (kind == PackKind.MOD && !ModCompiles.busy && ModCompiler.installed) AreaButton(stringResource(R.string.compile_remove)) {
                            scope.launch {
                                withContext(Dispatchers.IO) { ModCompiler.remove() }
                                version++
                            }
                        }
                    }
                }
            }
            }
        }
        if (kind == PackKind.MOD && (ModCompiles.busy || ModCompiles.failed != null)) item(key = "compiler") { CompilerCard() }
        if (browse) catalog(catalog, entries.orEmpty(), columns) { version++ }
        else {
            val shown = entries
            if (shown != null && shown.isEmpty()) item(key = "empty") { Hint(stringResource(R.string.mods_empty)) }
            items(shown.orEmpty().chunked(columns), key = { it.first().file.path }) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { entry ->
                        Box(Modifier.weight(1f)) {
                            InstalledRow(
                                entry,
                                onToggle = { on ->
                                    scope.launch {
                                        withContext(Dispatchers.IO) { GameFiles.setEnabled(kind, entry, on) }
                                        version++
                                    }
                                },
                                onDelete = { deleting = entry },
                            )
                        }
                    }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    val away by remember { androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex > 1 } }
    if (away) ToTopButton(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) { scope.launch { list.toTop() } }
    }
}

/** Up in one go: from far down the list the first rows are jumped to, and only the end is seen moving. */
private suspend fun androidx.compose.foundation.lazy.LazyListState.toTop() {
    if (firstVisibleItemIndex > 6) scrollToItem(6)
    animateScrollToItem(0)
}

@Composable
private fun ToTopButton(modifier: Modifier, onClick: () -> Unit) {
    val shape = androidx.compose.foundation.shape.CircleShape
    Box(
        modifier.size(40.dp).clip(shape).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
            .border(1.5.dp, UiPrefs.accent, shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_px_chevron_up), contentDescription = stringResource(R.string.back_to_top), tint = AccentText, modifier = Modifier.size(20.dp))
    }
}

private val modIcons = android.util.LruCache<String, ImageBitmap>(64)

@Composable
private fun InstalledRow(entry: PackEntry, onToggle: (Boolean) -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val info = entry.info
    var open by rememberSaveable(entry.file.path) { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val picture = "${entry.file.path}:${entry.file.lastModified()}"
    val icon by produceState(modIcons.get(picture), picture) {
        value = modIcons.get(picture) ?: info?.let { i ->
            withContext(Dispatchers.IO) { ModPackage.icon(entry.file, i)?.let { com.wanderstest3.pojarush.Pictures.decode(it, 128)?.asImageBitmap() } }
        }?.also { modIcons.put(picture, it) }
    }
    Column(
        modifier = Modifier.fillMaxWidth().liquidGlass(shape).clip(shape)
            .then(if (info != null) Modifier.clickable { open = !open } else Modifier).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (info != null) ModIcon(icon, entry.name)
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                    if (!info?.version.isNullOrEmpty()) Text(info!!.version, maxLines = 1, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!info?.authors.isNullOrEmpty()) Small(stringResource(R.string.mod_menu_by, info!!.authors.joinToString(", ")))
                if (info != null && entry.enabled == null) Text(stringResource(if (info.kind == ModKind.OUTDATED) R.string.mod_outdated else R.string.native_not_compiled), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
            entry.enabled?.let { on -> Switch(checked = on, onCheckedChange = onToggle) }
            IconAction(R.drawable.ic_px_trash, stringResource(R.string.controls_delete), size = 32.dp, onClick = onDelete)
        }
        if (!info?.description.isNullOrEmpty()) {
            Text(info!!.description.trim(), maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
        if (ModCompiler.supported && info?.kind == ModKind.NATIVE && entry.file.isFile) {
            AreaButton(stringResource(R.string.compile_button), enabled = !ModCompiles.busy) {
                ModCompiles.request(context, entry.name) { entry.file.copyTo(ModCompiler.packageFile(), overwrite = true) }
            }
        }
        if (open && info != null) {
            Small(
                listOfNotNull(
                    info.id,
                    info.minecraft.takeIf { it.isNotEmpty() }?.let { "Minecraft $it" },
                    info.api.takeIf { it.isNotEmpty() }?.let { "API $it" },
                    info.side.takeIf { it.isNotEmpty() },
                ).joinToString(" · ")
            )
            if (info.license.isNotEmpty()) Small("${stringResource(R.string.mod_menu_license)}: ${info.license}")
            if (info.capabilities.isNotEmpty()) Small(stringResource(R.string.mod_menu_capabilities, info.capabilities.joinToString(", ")))
            if (info.dependencies.isNotEmpty()) Small(stringResource(R.string.mod_menu_depends, info.dependencies.joinToString(", ") { "${it.id} ${it.version}" }))
            Small(entry.file.name)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                info.links.forEach { (key, url) ->
                    val label = when (key) {
                        "homepage" -> R.string.mod_menu_homepage
                        "sources" -> R.string.mod_menu_sources
                        "issues" -> R.string.mod_menu_issues
                        else -> R.string.mod_menu_license
                    }
                    TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }) { OneLine(stringResource(label)) }
                }
            }
        }
    }
}

@Composable
private fun Small(text: String) {
    Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A mod's picture, or its first letter. */
@Composable
internal fun ModIcon(icon: ImageBitmap?, name: String) {
    val shape = RoundedCornerShape(8.dp)
    if (icon != null) {
        Image(icon, contentDescription = null, filterQuality = FilterQuality.None, modifier = Modifier.size(44.dp).clip(shape))
        return
    }
    Box(Modifier.size(44.dp).clip(shape).background(Purple.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), color = Color.White, style = MaterialTheme.typography.titleMedium)
    }
}

/** A native mod picked from the phone's files: Rust source for the game itself. Looks up the
 * version compiled for Pojarush and offers it. */
@Composable
private fun NativeModDialog(info: ModInfo, picked: Uri?, onDismiss: () -> Unit, onInstalled: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val found by produceState<Result<RegistryEntry?>?>(null, info) {
        value = runCatching { withContext(Dispatchers.IO) { ModRegistry.compiledOf(info.id) } }
    }
    val done = stringResource(R.string.registry_installed_toast, "%s")
    val entry = found?.getOrNull()
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (info.kind == ModKind.OUTDATED) R.string.outdated_import_title else R.string.native_import_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(if (info.kind == ModKind.OUTDATED) R.string.outdated_import_body else R.string.native_import_body, info.name))
                val result = found
                when {
                    result == null -> Hint(stringResource(R.string.native_import_searching))
                    result.isFailure -> Hint(stringResource(R.string.registry_failed, result.exceptionOrNull()?.message.orEmpty()))
                    entry == null -> Text(stringResource(R.string.native_import_none), color = MaterialTheme.colorScheme.error)
                    entry.problem != null -> Text(problemText(entry.problem), color = MaterialTheme.colorScheme.error)
                    else -> Text(stringResource(R.string.native_import_found, entry.version), color = AccentText)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (entry != null && entry.problem == null) TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { ModRegistry.install(entry) {} } }
                        .onSuccess {
                            Toast.makeText(context, done.replace("%s", entry.name), Toast.LENGTH_SHORT).show()
                            onInstalled()
                            onDismiss()
                        }
                        .onFailure { error = it.message }
                    busy = false
                }
            }) { Text(stringResource(R.string.registry_install)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                if (ModCompiler.supported && info.kind == ModKind.NATIVE && picked != null) TextButton(enabled = !busy && !ModCompiles.busy, onClick = {
                    val app = context.applicationContext
                    ModCompiles.request(context, info.name) {
                        val file = ModCompiler.packageFile()
                        app.contentResolver.openInputStream(picked)?.use { input -> file.outputStream().use { input.copyTo(it) } }
                            ?: throw java.io.IOException("Empty file")
                        file
                    }
                    onDismiss()
                }) { Text(stringResource(R.string.compile_button)) }
            }
        },
    )
}

/** Before the game starts, mods that need others that aren't there (the game would refuse to
 * start): download those, or play without the mods that need them. */
@Composable
fun MissingModsDialog(missing: List<ModChecks.Missing>, onDismiss: () -> Unit, onReady: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val notFound = stringResource(R.string.mods_missing_not_found, "%s")
    fun run(work: () -> Unit) {
        busy = true
        error = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { work() } }.onSuccess { onReady() }.onFailure { error = it.message ?: it.toString() }
            busy = false
        }
    }
    PojarushAlert(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.mods_missing_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                missing.forEach { Text(stringResource(R.string.mods_missing_line, it.mod.name, "${it.dependency.id} ${it.dependency.version}".trim())) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                run {
                    missing.map { it.dependency }.distinctBy { it.id }.forEach { dependency ->
                        val entry = ModRegistry.find(dependency) ?: throw java.io.IOException(notFound.replace("%s", dependency.id))
                        ModRegistry.install(entry) {}
                    }
                }
            }) { Text(stringResource(R.string.mods_missing_download)) }
        },
        dismissButton = {
            Row {
                TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                TextButton(enabled = !busy, onClick = {
                    run { missing.map { it.mod }.distinctBy { it.file }.forEach { GameFiles.setEnabled(PackKind.MOD, it, false) } }
                }) { Text(stringResource(R.string.mods_missing_play)) }
            }
        },
    )
}

/** Why a native mod can't be installed here. */
@Composable
internal fun problemText(problem: RegistryEntry.Problem): String = stringResource(
    when (problem) {
        RegistryEntry.Problem.MIXIN -> R.string.registry_problem_mixin
        RegistryEntry.Problem.ERROR -> R.string.registry_problem_error
        RegistryEntry.Problem.LICENSE -> R.string.registry_problem_license
        RegistryEntry.Problem.WAITING -> R.string.registry_problem_waiting
    }
)
