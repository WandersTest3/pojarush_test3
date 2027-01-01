package com.wanderstest3.pojarush.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.wanderstest3.pojarush.horizon.RustVersion
import com.wanderstest3.pojarush.javaedition.Art
import com.wanderstest3.pojarush.javaedition.BlockIcons
import com.wanderstest3.pojarush.javaedition.Content
import com.wanderstest3.pojarush.javaedition.Imports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PackKind.title: Int
    get() = when (this) {
        PackKind.MOD -> R.string.mods_tab_mods
        PackKind.RESOURCE -> R.string.mods_tab_resource
        PackKind.SHADER -> R.string.mods_tab_shaders
    }

/** Takes the mod, pack or shader of [kind] at an address of the phone into the game's folder; a mod that
 * is only source code opens its own window. */
private class Importer(val import: suspend (Uri) -> Unit)

@Composable
private fun rememberImporter(kind: PackKind?, onDone: () -> Unit): Importer {
    val context = LocalContext.current
    val failed = stringResource(R.string.controls_import_failed, "%s")
    val imported = stringResource(R.string.controls_imported, "%s")
    var native by remember { mutableStateOf<ModInfo?>(null) }
    var picked by remember { mutableStateOf<Uri?>(null) }
    native?.let { NativeModDialog(it, picked, onDismiss = { native = null }, onInstalled = onDone) }
    return Importer { uri ->
        if (kind != null) runCatching { withContext(Dispatchers.IO) { GameFiles.import(context, kind, uri) } }
            .onSuccess {
                onDone()
                Toast.makeText(context, imported.replace("%s", it.name), Toast.LENGTH_SHORT).show()
            }
            .onFailure { e ->
                if (e is NeedsCompiling) {
                    native = e.info
                    picked = uri
                } else Toast.makeText(context, failed.replace("%s", e.message.orEmpty()), Toast.LENGTH_LONG).show()
            }
    }
}

/** The Rust area's packs page: its Minecrafts, and the catalogs to download mods, packs and shaders from. */
@Composable
fun ModsPage() {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var changed by remember { mutableIntStateOf(0) }
    val kind = PackKind.entries.getOrNull(tab - 1)
    val catalogs = remember { PackKind.entries.associateWith { Catalog(it) } }
    val modrinth = remember { mapOf(PackKind.RESOURCE to ProjectCatalog(Content.RESOURCE, rust = true), PackKind.SHADER to ProjectCatalog(Content.SHADER, rust = true)) }
    // Where each tab's catalog comes from: Modrinth for the packs, unless the player chose Horizon's.
    val onModrinth = remember { mutableStateMapOf(PackKind.RESOURCE to true, PackKind.SHADER to true) }
    val catalog = kind?.let(catalogs::getValue)
    val projects = kind?.takeIf { onModrinth[it] == true }?.let(modrinth::get)
    val installed by produceState(emptyList<PackEntry>(), kind, catalog?.version, changed, ModCompiles.finished) {
        value = if (kind == null) emptyList() else withContext(Dispatchers.IO) {
            HorizonManager.ensureFolders()
            GameFiles.list(kind, catalog!!.version)
        }
    }
    var getting by remember { mutableStateOf<RustVersion?>(null) }
    getting?.let { version ->
        SoundsDialog(onDismiss = { getting = null }) { sounds ->
            getting = null
            HorizonManager.choose(context, version)
            HorizonManager.prepare(context.applicationContext, sounds, ask = true)
        }
    }
    CompilerQuestion()
    val importer = rememberImporter(kind) { changed++ }
    val list = rememberLazyListState()
    LaunchedEffect(tab, projects, catalog?.source, catalog?.page, projects?.page) { list.scrollToItem(0) }
    projects?.chosen?.let { ProjectDialog(it, projects) { projects.chosen = null } }
    catalog?.chosen?.let { RegistryDialog(it, catalog, onInstalled = { changed++ }) { catalog.chosen = null } }
    if (projects != null) projects.open?.let {
        ModrinthPage(it, projects)
        return
    } else catalog?.open?.let {
        RegistryPage(it, catalog, installed)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = columnsFor(maxWidth)
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 60.dp)) {
            item(key = "tabs") {
                Box(Modifier.tutorialSpot(Spot.PackCatalog)) {
                    PojarushCard {
                        FlowRow(Modifier.tutorialSpot(Spot.PackKinds), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { OneLine(stringResource(R.string.java_versions)) })
                            PackKind.entries.forEach { one ->
                                FilterChip(
                                    selected = kind == one, onClick = { tab = one.ordinal + 1 }, label = { OneLine(stringResource(one.title)) },
                                    modifier = if (one == PackKind.SHADER) Modifier.tutorialSpot(Spot.PackShaders) { tab = one.ordinal + 1 } else Modifier,
                                )
                            }
                            Box(Modifier.align(Alignment.CenterVertically)) { ImportAnything(kind, importer.import) { changed++ } }
                        }
                        if (catalog == null) Hint(stringResource(R.string.rust_versions_body))
                        else {
                            val sources = @Composable {
                                if (kind in modrinth) FilterChip(selected = onModrinth[kind] == true, onClick = { onModrinth[kind!!] = true }, label = { OneLine("Modrinth") })
                                listOf(RegistryEntry.HORIZON, RegistryEntry.POJARUSH).filter { kind == PackKind.MOD || it == RegistryEntry.HORIZON }.forEach { id ->
                                    FilterChip(selected = onModrinth[kind] != true && catalog.source == id, onClick = {
                                        onModrinth[kind!!] = false
                                        if (catalog.source != id) {
                                            catalog.entries = emptyList()
                                            catalog.page = 0
                                            catalog.source = id
                                        }
                                    }, label = { OneLine(sourceName(id)) })
                                }
                            }
                            if (projects != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { sources() }
                                ProjectControls(projects)
                            } else CatalogControls(catalog, sources)
                        }
                    }
                }
            }
            item(key = "work") { WorkCard() }
            if (kind == PackKind.MOD && (ModCompiles.busy || ModCompiles.failed != null)) item(key = "compiler") { CompilerCard() }
            when {
                projects != null -> projects(projects, columns)
                catalog != null -> catalog(catalog, installed, columns)
                else -> {
                    item(key = "preparing") { PrepareStatus() }
                    grid(RustVersion.entries, columns, { "rust:" + it.game }) { version, modifier ->
                        GameCard(version.game, rustDetail(version), Art.of(version.game), modifier) {
                            if (!HorizonManager.isBusy()) {
                                if (HorizonManager.isPrepared(version)) HorizonManager.choose(context, version) else getting = version
                            }
                        }
                    }
                }
            }
        }
        ToTopButton(list, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
    }
}

/** What the chosen Rust version has: its files, mods, packs, shaders and worlds. */
@Composable
fun RustManagePage(onDownload: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val version = HorizonManager.version
    val tabs = listOf(Content.MOD, Content.RESOURCE, Content.SHADER, Content.WORLD)
    var tab by remember(version) { mutableIntStateOf(0) }
    val content = tabs.getOrNull(tab - 1)
    val kind = PackKind.entries.getOrNull(tab - 1)
    var changed by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<java.io.File?>(null) }
    editing?.let { world ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) { NbtPage(world) { editing = null } }
        return
    }
    val entries by produceState<List<PackEntry>?>(null, kind, changed, version, ModCompiles.finished) {
        value = kind?.let { withContext(Dispatchers.IO) { HorizonManager.ensureFolders(); GameFiles.list(it) } }
    }
    val worlds by produceState<List<Entry>?>(null, content, changed, version) {
        value = if (content == Content.WORLD) withContext(Dispatchers.IO) { worldsOf(version.gameDir) } else null
    }
    var copying by remember(version) { mutableStateOf<java.io.File?>(null) }
    copying?.let { CopyWorldDialog(it, Imports.Place(null, version)) { copying = null } }
    var deleting by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    deleting?.let { (name, delete) ->
        DeleteDialog(name, onDismiss = { deleting = null }) {
            deleting = null
            scope.launch {
                withContext(Dispatchers.IO) { delete() }
                changed++
            }
        }
    }
    var getting by remember { mutableStateOf(false) }
    if (getting) SoundsDialog(onDismiss = { getting = false }) {
        getting = false
        HorizonManager.prepare(context.applicationContext, it, ask = true)
    }
    CompilerQuestion()
    val importer = rememberImporter(kind) { changed++ }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "top") {
            PojarushCard {
                ManageTabs({ BlockIcon(BlockIcons.of(version.game), 38, "Minecraft") }, "Minecraft ${version.game}", rustDetail(version), tabs, tab) { tab = it }
                if (content != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ImportAnything(kind, importer.import, into = Imports.Place(null), kind = content.takeIf { it == Content.WORLD }) { changed++ }
                        if (content != Content.WORLD) AreaButton(stringResource(R.string.registry_tab_download), onClick = onDownload)
                        AreaButton(stringResource(R.string.open_folder)) {
                            FolderOpener.open(context, if (kind != null) GameFiles.dir(kind) else java.io.File(HorizonManager.gameDir, "saves"))
                        }
                        if (kind == PackKind.MOD && !ModCompiles.busy && ModCompiler.installed) AreaButton(stringResource(R.string.compile_remove)) {
                            scope.launch {
                                withContext(Dispatchers.IO) { ModCompiler.remove() }
                                changed++
                            }
                        }
                    }
                } else {
                    val state by HorizonManager.state.collectAsStateWithLifecycle()
                    val busy = state is HorizonManager.State.Running
                    val there = remember(state, HorizonManager.changes) { HorizonManager.isPrepared() }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AreaButton(stringResource(if (there) R.string.rust_sounds else R.string.registry_tab_download), enabled = !busy) { getting = true }
                        AreaButton(stringResource(R.string.open_folder)) { FolderOpener.open(context, HorizonManager.gameDir) }
                        if (there) AreaButton(stringResource(R.string.controls_delete), enabled = !busy, color = MaterialTheme.colorScheme.error) { deleting = "Minecraft ${version.game}" to { HorizonManager.removePrepared(version) } }
                    }
                    Hint(stringResource(R.string.rust_versions_body))
                }
            }
        }
        item(key = "preparing") { PrepareStatus() }
        item(key = "work") { WorkCard() }
        if (kind == PackKind.MOD && (ModCompiles.busy || ModCompiles.failed != null)) item(key = "compiler") { CompilerCard() }
        if (entries?.isEmpty() == true || worlds?.isEmpty() == true) item(key = "empty") { Hint(stringResource(R.string.mods_empty)) }
        if (kind != null) items(entries.orEmpty(), key = { it.file.path }) { entry ->
            InstalledRow(
                entry,
                onToggle = { on ->
                    scope.launch {
                        withContext(Dispatchers.IO) { GameFiles.setEnabled(kind, entry, on) }
                        changed++
                    }
                },
                onDelete = { deleting = entry.name to { GameFiles.delete(kind, entry) } },
            )
        }
        if (content == null) item(key = "sounds") {
            HorizonManager.state.collectAsStateWithLifecycle().value
            if (HorizonManager.isPrepared() && HorizonManager.lastSounds(context) == HorizonManager.Sounds.NONE && !HorizonManager.isBusy()) PojarushCard {
                Hint(stringResource(R.string.sounds_missing))
                AreaButton(stringResource(R.string.sounds_get)) { HorizonManager.prepare(context.applicationContext, HorizonManager.Sounds.NO_MUSIC, again = true) }
            }
        }
        if (content == null) item(key = "graphics") { GraphicsApiSettings(remember { com.wanderstest3.pojarush.controls.ControlSettings(context) }) }
        items(worlds.orEmpty(), key = { it.file.path }) { world ->
            EntryRow(world, onEdit = { editing = world.file }, onCopy = { copying = world.file }, onToggle = {}) { deleting = world.title to { world.file.deleteRecursively() } }
        }
    }
}

/** While the game is downloaded and prepared: what is happening, how far it got and a way to
 * stop; after a failure, why and a way to try again. Nothing otherwise. */
@Composable
fun PrepareStatus() {
    val context = LocalContext.current
    val state by HorizonManager.state.collectAsStateWithLifecycle()
    when (val s = state) {
        is HorizonManager.State.Running -> PojarushCard {
            Text(s.step, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            if (s.progress != null) ProgressBar(s.progress) else BusyBar()
            Hint(stringResource(R.string.onboarding_download_background))
            AreaButton(stringResource(R.string.cancel)) { HorizonManager.cancel() }
        }
        is HorizonManager.State.Failed -> PojarushCard {
            Text(stringResource(R.string.prepare_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Text(s.message, style = MaterialTheme.typography.bodySmall, maxLines = 4)
            AreaButton(stringResource(R.string.prepare_again)) { HorizonManager.prepare(context.applicationContext, HorizonManager.lastSounds(context), ask = true) }
        }
        else -> {}
    }
}

/** Before the Rust game is downloaded: how much of Minecraft's sounds comes too. */
@Composable
fun SoundsDialog(onDismiss: () -> Unit, onChoose: (HorizonManager.Sounds) -> Unit) {
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.music_question)) },
        text = { Text(stringResource(R.string.sounds_question_desc)) },
        confirmButton = { TextButton(onClick = { onChoose(HorizonManager.Sounds.ALL) }) { Text(stringResource(R.string.music_with)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { onChoose(HorizonManager.Sounds.NONE) }) { Text(stringResource(R.string.sounds_none)) }
                TextButton(onClick = { onChoose(HorizonManager.Sounds.NO_MUSIC) }) { Text(stringResource(R.string.music_without)) }
            }
        },
    )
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
internal fun ModIcon(icon: ImageBitmap?, name: String, size: androidx.compose.ui.unit.Dp = 44.dp) {
    val shape = RoundedCornerShape(8.dp)
    if (icon != null) {
        Image(icon, contentDescription = null, filterQuality = FilterQuality.None, modifier = Modifier.size(size).clip(shape))
        return
    }
    Box(Modifier.size(size).clip(shape).background(preciseAccent(UiPrefs.accent).copy(alpha = 0.8f)), contentAlignment = Alignment.Center) {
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
                if (busy) BusyBar()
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
