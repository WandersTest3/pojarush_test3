package com.wanderstest3.pojarush.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.Pictures
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.horizon.RustFolders
import com.wanderstest3.pojarush.javaedition.BlockIcons
import com.wanderstest3.pojarush.javaedition.Components
import com.wanderstest3.pojarush.javaedition.Content
import com.wanderstest3.pojarush.javaedition.GraphicsApi
import com.wanderstest3.pojarush.javaedition.Imports
import com.wanderstest3.pojarush.javaedition.InstalledVersion
import com.wanderstest3.pojarush.javaedition.JavaBridge
import com.wanderstest3.pojarush.javaedition.JavaFiles
import com.wanderstest3.pojarush.javaedition.JavaModrinth
import com.wanderstest3.pojarush.javaedition.Loader
import com.wanderstest3.pojarush.javaedition.GameRange
import com.wanderstest3.pojarush.javaedition.JavaDoctor
import com.wanderstest3.pojarush.javaedition.ModCheck
import com.wanderstest3.pojarush.javaedition.ModFix
import com.wanderstest3.pojarush.javaedition.ModFile
import com.wanderstest3.pojarush.javaedition.ModFiles
import com.wanderstest3.pojarush.javaedition.Mojang
import com.wanderstest3.pojarush.javaedition.Renderer
import com.wanderstest3.pojarush.javaedition.Renderers
import com.wanderstest3.pojarush.javaedition.VersionJson
import com.wanderstest3.pojarush.javaedition.VersionSettings
import com.wanderstest3.pojarush.javaedition.Versions
import com.wanderstest3.pojarush.javaedition.Work
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The versions there are, to choose the one Play opens. */
@Composable
fun JavaVersionsDialog(onDismiss: () -> Unit, onDownload: () -> Unit, onManage: () -> Unit) {
    val context = LocalContext.current
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.java_versions)) },
        text = {
            val loaders = Versions.all.map { it.loader }.distinct().sorted()
            var only by rememberSaveable { mutableStateOf<Loader?>(null) }
            val shown = Versions.all.filter { only !in loaders || it.loader == only }
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (loaders.size > 1) item(key = "loaders") { LoaderChips(loaders, only) { only = it } }
                if (Versions.all.isEmpty()) item { Text(stringResource(R.string.java_no_version)) }
                items(shown, key = { it.id }) { version ->
                    ChoiceRow(
                        Versions.selected?.id == version.id, version.id, version.label, icon = { VersionIcon(version, 34) },
                        more = { AreaButton(stringResource(R.string.java_manage), onClick = onManage) },
                    ) { Versions.select(context, version.id) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
        dismissButton = {
            TextButton(onClick = onDownload) { Text(stringResource(R.string.registry_tab_download)) }
        },
    )
}

/** One file or world of a version, as the manager lists it. */
internal data class Entry(val file: File, val title: String, val detail: String, val on: Boolean?, val mod: ModFile? = null, val issue: ModCheck.Issue? = null)

private fun entries(version: InstalledVersion, content: Content): List<Entry> {
    val folder = File(version.gameDir, content.folder)
    if (content == Content.MOD) {
        val issues = ModCheck.of(version).groupBy { it.mod.file }
        return ModFiles.list(version).map { mod ->
            Entry(mod.file, mod.name, listOf(mod.version, mod.authors, mod.loaders.joinToString(", ") { it.title }, megabytes(mod.file.length())).filter { it.isNotBlank() }.joinToString(" · "), mod.on, mod, issues[mod.file]?.firstOrNull())
        }
    }
    if (content == Content.WORLD) return worldsOf(version.gameDir)
    return folder.listFiles { f -> !f.name.startsWith(".") && (f.isDirectory || f.extension.lowercase() in content.extensions) }.orEmpty().sortedBy { it.name.lowercase() }
        .map { f -> Entry(f, f.name.removeSuffix(".zip"), day(f) + " · " + megabytes(JavaFiles.sizeOf(f)), null) }
}

/** The top of a version's page: what it is, and its settings and lists to go to. [tab] is 0 for the settings. */
@Composable
fun ManageTabs(icon: @Composable () -> Unit, title: String, detail: String, tabs: List<Content>, tab: Int, onTab: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        icon()
        Column(Modifier.weight(1f)) {
            OneLine(title, style = MaterialTheme.typography.titleMedium, color = AccentText)
            OneLine(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = tab == 0, onClick = { onTab(0) }, label = { OneLine(stringResource(R.string.java_settings)) })
        tabs.forEachIndexed { i, one -> FilterChip(selected = tab == i + 1, onClick = { onTab(i + 1) }, label = { OneLine(stringResource(one.title)) }) }
    }
}

/** The worlds of a game's folder. */
internal fun worldsOf(gameDir: File): List<Entry> = File(gameDir, Content.WORLD.folder).listFiles { f -> f.isDirectory && File(f, "level.dat").isFile }.orEmpty().sortedBy { it.name.lowercase() }.map {
    Entry(it, it.name, listOf(RustFolders.gameOf(it), day(File(it, "level.dat")), megabytes(JavaFiles.sizeOf(it))).filter { part -> part.isNotEmpty() }.joinToString(" · "), null)
}

/** Copies a world into another version, Java's or Rust's; an older one than its own couldn't open it. */
@Composable
internal fun CopyWorldDialog(world: File, from: Imports.Place, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val places by produceState<List<Imports.Place>?>(null, world) {
        value = withContext(Dispatchers.IO) {
            val game = RustFolders.gameOf(world)
            Imports.places(Imports.What.WORLD, from.version != null).filter { it.folder != from.folder && (game.isEmpty() || Mojang.compare(it.game, game) >= 0) }
        }
    }
    var place by remember { mutableStateOf<Imports.Place?>(null) }
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.world_copy)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item { OneLine(world.name, color = AccentText) }
                if (places?.isEmpty() == true) item { Hint(stringResource(R.string.world_copy_none)) }
                items(places.orEmpty(), key = { it.id }) { one -> ChoiceRow(place == one, one.id, one.version?.label.orEmpty(), icon = { BlockIcon(one.version?.let(BlockIcons::of) ?: BlockIcons.of(one.game), 28, "Minecraft") }) { place = one } }
            }
        },
        confirmButton = {
            TextButton(enabled = place != null && !Work.busy, onClick = {
                val to = place!!
                Work.start(context, world.name) {
                    Work.step("→ ${to.id}")
                    Imports.copyWorld(world, to)
                }
                onDismiss()
            }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun day(file: File) = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(file.lastModified()))

/** Asks before [entry] is deleted for good. */
@Composable
internal fun DeleteDialog(name: String, onDismiss: () -> Unit, onDelete: () -> Unit) {
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_confirm_title)) },
        text = { Text(stringResource(R.string.delete_confirm_text, name)) },
        confirmButton = { TextButton(onClick = onDelete) { Text(stringResource(R.string.controls_delete), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The mods that have something newer, to choose which get it. */
@Composable
private fun UpdatesDialog(found: Map<String, JavaModrinth.Release>, onDismiss: () -> Unit, onUpdate: (List<JavaModrinth.Release>, replace: Boolean) -> Unit) {
    val off = remember(found) { mutableStateListOf<String>() }
    var replace by remember { mutableStateOf(true) }
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.updates_title)) },
        text = {
            Column {
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(found.entries.toList(), key = { it.key }) { (file, release) ->
                        CheckRow(file !in off, release.name.ifEmpty { release.number }, "$file → ${release.number}") { if (it) off -= file else off += file }
                    }
                }
                CheckRow(replace, stringResource(R.string.updates_replace), "") { replace = it }
            }
        },
        confirmButton = {
            TextButton(enabled = off.size < found.size, onClick = { onUpdate(found.filterKeys { it !in off }.values.toList(), replace) }) { Text(stringResource(R.string.java_update_all, found.size - off.size)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun CheckRow(checked: Boolean, title: String, detail: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Column(Modifier.weight(1f)) {
            OneLine(title, style = MaterialTheme.typography.bodyMedium)
            if (detail.isNotEmpty()) OneLine(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What the chosen version has: its own settings, mods, packs, shaders and worlds. */
@Composable
fun JavaManagePage(onDownload: () -> Unit, onDeleted: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val version = Versions.selected
    if (version == null) {
        PojarushCard {
            Text(stringResource(R.string.java_no_version))
            AreaButton(stringResource(R.string.registry_tab_download), onClick = onDownload)
        }
        return
    }
    val tabs = listOf(Content.MOD, Content.RESOURCE, Content.SHADER, Content.WORLD).filter { it != Content.MOD || version.loader.mods }
    var tab by remember(version.id) { mutableIntStateOf(0) }
    val content = tabs.getOrNull(tab - 1)
    var editing by remember(version.id) { mutableStateOf<File?>(null) }
    editing?.let { world ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) { NbtPage(world) { editing = null } }
        return
    }
    var changed by remember { mutableIntStateOf(0) }
    var copying by remember(version.id) { mutableStateOf<File?>(null) }
    copying?.let { CopyWorldDialog(it, Imports.Place(version)) { copying = null } }
    val work by Work.state.collectAsStateWithLifecycle()
    val shown by produceState<List<Entry>?>(null, version.id, content, changed, work is Work.State.Running) {
        value = content?.let { withContext(Dispatchers.IO) { entries(version, it) } }
    }
    var deleting by remember { mutableStateOf<Entry?>(null) }
    var updates by remember(version.id, content) { mutableStateOf<Map<String, JavaModrinth.Release>?>(null) }
    var looking by remember { mutableStateOf<Job?>(null) }
    val none = stringResource(R.string.java_no_updates)
    deleting?.let { entry ->
        DeleteDialog(entry.title, onDismiss = { deleting = null }) {
            deleting = null
            scope.launch {
                withContext(Dispatchers.IO) { if (entry.file.deleteRecursively()) JavaModrinth.Record(version.gameDir).remove(ModFiles.plain(entry.file.name)) }
                changed++
            }
        }
    }
    looking?.let { job ->
        fun stop() {
            job.cancel()
            looking = null
        }
        PojarushAlert(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.updates_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.updates_looking))
                    BusyBar()
                }
            },
            confirmButton = { TextButton(onClick = ::stop) { Text(stringResource(R.string.cancel)) } },
        )
    }
    updates?.let { found ->
        UpdatesDialog(found, onDismiss = { updates = null }) { chosen, replace ->
            updates = null
            Work.start(context, version.id, then = { changed++ }) { chosen.forEach { JavaModrinth.install(it, version, content ?: Content.MOD, replace) } }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 72.dp)) {
        item(key = "top") {
            PojarushCard {
                ManageTabs({ VersionIcon(version, 38) }, version.id, version.label, tabs, tab) { tab = it }
                if (content != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ImportAnything(into = Imports.Place(version), kind = content) { changed++ }
                    if (content != Content.WORLD) AreaButton(stringResource(R.string.registry_tab_download), onClick = onDownload)
                    AreaButton(stringResource(R.string.open_folder)) { FolderOpener.open(context, File(version.gameDir, content.folder).apply { mkdirs() }) }
                    if (content != Content.WORLD) AreaButton(stringResource(R.string.java_look_updates), enabled = looking == null && work !is Work.State.Running) {
                        looking = scope.launch {
                            val files = shown.orEmpty().map { it.file }.filter { it.isFile }
                            val found = withContext(Dispatchers.IO) { runCatching { JavaModrinth.updates(version, content, files) }.getOrDefault(emptyMap()) }
                            looking = null
                            if (found.isEmpty()) Toast.makeText(context, none, Toast.LENGTH_SHORT).show() else updates = found
                        }
                    }
                }
            }
        }
        item(key = "work") { WorkCard() }
        if (content == null) item(key = "settings") { VersionSettingsCard(version, onDeleted) }
        else {
            val list = shown
            if (list != null && list.isEmpty()) item(key = "empty") { Hint(stringResource(R.string.mods_empty)) }
            items(list.orEmpty(), key = { it.file.path }) { entry ->
                EntryRow(entry, onEdit = if (content == Content.WORLD) ({ editing = entry.file }) else null, onCopy = if (content == Content.WORLD) ({ copying = entry.file }) else null, onToggle = { on ->
                    scope.launch {
                        withContext(Dispatchers.IO) { entry.mod?.let { ModFiles.setOn(it, on) } }
                        changed++
                    }
                }) { deleting = entry }
            }
        }
    }
}

private val modPictures = android.util.LruCache<String, ImageBitmap>(80)

@Composable
internal fun EntryRow(entry: Entry, onEdit: (() -> Unit)? = null, onCopy: (() -> Unit)? = null, onToggle: (Boolean) -> Unit, onDelete: () -> Unit) {
    var open by remember(entry.file.path) { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val key = "${entry.file.path}:${entry.file.lastModified()}"
    val icon by produceState(modPictures.get(key), key) {
        if (value == null) value = withContext(Dispatchers.IO) {
            runCatching {
                entry.mod?.let { ModFiles.icon(it) }?.let { Pictures.decode(it, 128)?.asImageBitmap() }
                    ?: File(entry.file, "icon.png").takeIf { entry.file.isDirectory && it.isFile }?.let { Pictures.decode(it, 128)?.asImageBitmap() }
                    ?: entry.file.takeIf { it.isFile && it.extension == "zip" }?.let { f ->
                        java.util.zip.ZipFile(f).use { zip -> zip.getEntry("pack.png")?.let { e -> zip.getInputStream(e).use { Pictures.decode(it.readBytes(), 128)?.asImageBitmap() } } }
                    }
            }.getOrNull()
        }?.also { modPictures.put(key, it) }
    }
    Column(
        Modifier.fillMaxWidth().liquidGlass(shape).clip(shape).clickable(enabled = entry.mod != null) { open = !open }.padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ModIcon(icon, entry.title)
            Column(Modifier.weight(1f)) {
                OneLine(entry.title, style = MaterialTheme.typography.titleSmall)
                OneLine(entry.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                entry.issue?.let { Text(issueText(it, Versions.selected), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 2) }
            }
            entry.on?.let { Switch(checked = it, onCheckedChange = onToggle) }
            onEdit?.let { IconAction(R.drawable.ic_px_nbt, stringResource(R.string.nbt_title), size = 32.dp, onClick = it) }
            onCopy?.let { IconAction(R.drawable.ic_px_copy, stringResource(R.string.world_copy), size = 32.dp, onClick = it) }
            IconAction(R.drawable.ic_px_trash, stringResource(R.string.controls_delete), size = 32.dp, onClick = onDelete)
        }
        if (!entry.mod?.summary.isNullOrBlank()) Text(entry.mod!!.summary.trim(), style = MaterialTheme.typography.bodySmall, maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        if (open) Hint(entry.file.name)
    }
}

/** What a check found, in the player's words. */
@Composable
fun issueText(issue: ModCheck.Issue, version: InstalledVersion?): String = when (issue.kind) {
    ModCheck.Kind.LOADER -> stringResource(R.string.java_check_loader, issue.mod.name, issue.detail, version?.loader?.title.orEmpty())
    ModCheck.Kind.MIXED -> stringResource(R.string.java_check_mixed, issue.mod.name, issue.detail, version?.game.orEmpty())
    ModCheck.Kind.GAME -> stringResource(R.string.java_check_game, issue.mod.name, issue.detail)
    ModCheck.Kind.MISSING -> stringResource(R.string.java_check_missing, issue.mod.name, "${issue.detail} ${wanted(issue)}".trim())
    ModCheck.Kind.VERSION -> if (issue.present.isEmpty()) stringResource(R.string.java_check_version_any, issue.mod.name, "${issue.detail} ${wanted(issue)}".trim())
    else stringResource(R.string.java_check_version, issue.mod.name, "${issue.detail} ${wanted(issue)}".trim(), issue.present)
    ModCheck.Kind.CONFLICT -> stringResource(R.string.java_check_conflict, issue.mod.name, issue.detail)
    ModCheck.Kind.JAVA -> stringResource(R.string.java_check_java, issue.mod.name, issue.detail)
    ModCheck.Kind.TWICE -> stringResource(R.string.java_check_twice, issue.mod.name, issue.detail)
    ModCheck.Kind.PHONE -> stringResource(R.string.java_check_phone, issue.mod.name)
    ModCheck.Kind.UNKNOWN -> issue.mod.name
}

private fun wanted(issue: ModCheck.Issue) = GameRange.words(issue.wanted)

/** What made the game close, and what to do about it. */
@Composable
fun findingText(finding: JavaDoctor.Finding, version: InstalledVersion?): String = when (finding.cause) {
    JavaDoctor.Cause.MODS -> issueText(finding.issue!!, version)
    JavaDoctor.Cause.MOD -> stringResource(R.string.java_why_mod, finding.mod!!.name)
    JavaDoctor.Cause.JAVA -> stringResource(R.string.java_check_java, finding.mod?.name ?: version?.label.orEmpty(), finding.detail)
    JavaDoctor.Cause.MEMORY -> stringResource(R.string.java_why_memory)
    JavaDoctor.Cause.FEW_MEMORY -> stringResource(R.string.java_why_few_memory)
    JavaDoctor.Cause.BROKEN -> stringResource(R.string.java_why_broken, finding.detail)
    JavaDoctor.Cause.GRAPHICS -> stringResource(R.string.java_why_graphics)
    JavaDoctor.Cause.SPACE -> stringResource(R.string.java_why_space)
}

/** Before the game opens: mods that shouldn't be there, or lack others. The player closes it, has it put right or opens the game all the same. */
@Composable
fun ModIssuesDialog(issues: List<ModCheck.Issue>, version: InstalledVersion, onCancel: () -> Unit, onFix: () -> Unit, onTurnOff: (List<ModFile>) -> Unit, onOpen: () -> Unit) {
    PojarushAlert(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.java_check_title)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(issues) { Text("• " + issueText(it, version)) }
            }
        },
        confirmButton = {
            val phoneless = issues.filter { it.kind == ModCheck.Kind.PHONE }.map { it.mod }
            if (phoneless.isNotEmpty()) TextButton(onClick = { onTurnOff(phoneless) }) { Text(stringResource(R.string.java_check_off)) }
            if (issues.any(ModFix::can)) TextButton(onClick = onFix) { Text(stringResource(R.string.java_fix_install)) }
            TextButton(onClick = onOpen) { Text(stringResource(R.string.java_open_anyway)) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.java_open_cancel)) } },
    )
}

@Composable
private fun VersionSettingsCard(version: InstalledVersion, onDeleted: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = version.settings
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.registry_failed, "%s")
    fun save(next: VersionSettings) = Versions.saveSettings(context, version.id, next)
    fun run(work: () -> Unit) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { work() } }.onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
            Versions.refresh(context)
        }
    }
    val asked by produceState(0, version.id) { value = withContext(Dispatchers.IO) { runCatching { VersionJson.read(version.id).javaMajor }.getOrDefault(0) } }
    val auto = stringResource(R.string.java_automatic, "Java ${Components.javaFor(asked)}")
    if (renaming) NameDialog(stringResource(R.string.java_name), version.id, stringResource(R.string.ok), onDismiss = { renaming = false }) { name ->
        renaming = false
        run { Versions.rename(context, version.id, name) }
    }
    if (picking) PickDialog("Java", listOf("0") + Components.javas.map { it.toString() }, settings.java.toString(), onDismiss = { picking = false }, label = { if (it == "0") auto else "Java $it" }) {
        picking = false
        save(settings.copy(java = it.toInt()))
    }
    if (deleting) PojarushAlert(
        onDismissRequest = { deleting = false },
        title = { Text(stringResource(R.string.delete_confirm_title)) },
        text = { Text(stringResource(if (settings.own) R.string.java_delete_own else R.string.delete_confirm_text, version.id)) },
        confirmButton = {
            TextButton(onClick = {
                deleting = false
                run { Versions.delete(context, version.id) }
                onDeleted()
            }) { Text(stringResource(R.string.controls_delete), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.cancel)) } },
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PojarushCard {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AreaButton(stringResource(R.string.java_rename)) { renaming = true }
                AreaButton(stringResource(R.string.editor_duplicate)) { run { Versions.duplicate(context, version.id) } }
                AreaButton(stringResource(R.string.open_folder)) { FolderOpener.open(context, version.gameDir) }
                AreaButton(stringResource(R.string.controls_delete), color = MaterialTheme.colorScheme.error) { deleting = true }
            }
            SettingSwitch(stringResource(R.string.java_own_folder), settings.own, stringResource(R.string.java_own_folder_desc)) { save(settings.copy(own = it)) }
            SettingSwitch(stringResource(R.string.music_setting), settings.music, stringResource(R.string.music_setting_desc)) { save(settings.copy(music = it)) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Java", style = MaterialTheme.typography.bodyMedium)
                AreaButton(if (settings.java == 0) auto else "Java ${settings.java}") { picking = true }
            }
        }
        JavaGraphics(version)
        PojarushCard {
            LateField(stringResource(R.string.java_arguments), settings.jvm) { save(settings.copy(jvm = it)) }
            LateField(stringResource(R.string.java_server), settings.server) { save(settings.copy(server = it)) }
        }
    }
}

/** A text that is kept when the player leaves it. */
@Composable
private fun LateField(label: String, value: String, onSave: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    LaunchedEffect(text) {
        if (text == value) return@LaunchedEffect
        kotlinx.coroutines.delay(700)
        onSave(text.trim())
    }
    OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text(label) }, modifier = Modifier.fillMaxWidth())
}

/** The Minecrafts a renderer is for. */
private fun rangeOf(r: Renderer): String = if (r.min.isEmpty() && r.max.isEmpty()) "" else "Minecraft " + (if (r.max.isEmpty()) "≥ ${r.min}" else if (r.min.isEmpty()) "≤ ${r.max}" else "${r.min} – ${r.max}")

/** The renderer in use, in a button that opens the list; one that isn't made for [game] is warned about first. */
@Composable
private fun RendererChoice(renderers: List<Renderer>, options: List<String>, chosen: String, game: String?, label: @Composable (String) -> String?, onPick: (String) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    var unfit by remember { mutableStateOf<Renderer?>(null) }
    fun of(id: String) = renderers.firstOrNull { it.id == id }
    AreaButton(label(chosen) ?: of(chosen)?.name ?: chosen) { picking = true }
    val now = of(chosen)
    if (now != null && game != null && !now.fits(game)) Text(stringResource(R.string.java_renderer_unfit, now.name, game), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    if (picking) PojarushAlert(
        onDismissRequest = { picking = false },
        title = { Text(stringResource(R.string.java_renderer)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(options) { id ->
                    val one = of(id)
                    val fits = one == null || game == null || one.fits(game)
                    ChoiceRow(id == chosen, (label(id) ?: one?.name ?: id) + if (fits) "" else " ⚠", one?.let(::rangeOf).orEmpty()) {
                        picking = false
                        if (fits) onPick(id) else unfit = one
                    }
                }
                item { Hint(stringResource(R.string.java_renderer_plugins)) }
            }
        },
        confirmButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
    )
    unfit?.let { one ->
        PojarushAlert(
            onDismissRequest = { unfit = null },
            title = { Text("⚠ ${one.name}") },
            text = { Text(stringResource(R.string.java_renderer_unfit, one.name, game.orEmpty())) },
            confirmButton = {
                TextButton(onClick = {
                    unfit = null
                    onPick(one.id)
                }) { Text(stringResource(R.string.vulkan_warn_continue)) }
            },
            dismissButton = { TextButton(onClick = { unfit = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** The renderer of every version that has none of its own chosen. */
@Composable
fun DefaultRenderer() {
    val context = LocalContext.current
    Components.changes
    val renderers = remember(Components.all, Components.changes) { Renderers.all(context) }
    val settings = remember { ControlSettings(context) }
    var chosen by remember { mutableStateOf(settings.javaRenderer) }
    PojarushCard {
        CardTitle(stringResource(R.string.renderer_default))
        Hint(stringResource(R.string.renderer_default_desc))
        val automatically = stringResource(R.string.graphics_api_auto)
        RendererChoice(renderers, listOf("") + renderers.map { it.id }, chosen, null, label = { if (it.isEmpty()) automatically else null }) {
            settings.javaRenderer = it
            chosen = it
        }
        val now = renderers.firstOrNull { it.id == chosen }
        val out = if (now == null) emptyList() else Versions.all.filter { !now.fits(it.game) }
        if (out.isNotEmpty()) Text(
            stringResource(R.string.renderer_default_out, now!!.name, out.joinToString(", ") { it.id }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
    }
}

/** How a version draws: its renderer, and OpenGL or Vulkan where Minecraft has both. */
@Composable
fun JavaGraphics(version: InstalledVersion?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    if (version == null) {
        PojarushCard {
            CardTitle(stringResource(R.string.java_renderer))
            Hint(stringResource(R.string.java_no_version))
        }
        return
    }
    val settings = version.settings
    Components.changes
    val renderers = remember(Components.all, Components.changes) { Renderers.all(context) }
    val automatic = remember(renderers, version) { Renderers.forVersion(context, version.copy(settings = settings.copy(renderer = Renderers.AUTOMATIC))) }
    fun save(next: VersionSettings) = Versions.saveSettings(context, version.id, next)
    PojarushCard {
        CardTitle(stringResource(R.string.java_renderer))
        Hint(stringResource(R.string.java_renderer_desc, version.id))
        val general = renderers.firstOrNull { it.id == ControlSettings(context).javaRenderer }
        val automatically = stringResource(R.string.java_automatic, automatic?.name.orEmpty())
        val byDefault = stringResource(R.string.renderer_default) + (general?.let { " (${it.name})" } ?: "")
        RendererChoice(
            renderers, listOf("") + (if (general != null) listOf(Renderers.AUTOMATIC) else emptyList()) + renderers.map { it.id }, settings.renderer, version.game,
            label = { id -> if (id == Renderers.AUTOMATIC || id.isEmpty() && general == null) automatically else if (id.isEmpty()) byDefault else null },
        ) { save(settings.copy(renderer = it)) }
        if (settings.renderer.isEmpty() && general?.fits(version.game) == false) Text(
            stringResource(R.string.renderer_default_unfit, general.name, version.game, automatic?.name.orEmpty()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
    }
    val vulkan = remember { GraphicsApi.vulkan(context) }
    var report by remember { mutableStateOf<String?>(null) }
    PojarushCard {
        CardTitle(stringResource(R.string.graphics_api_title))
        if (GraphicsApi.hasChoice(version.game)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("auto" to R.string.graphics_api_auto, "vulkan" to R.string.graphics_api_vulkan, "opengl" to R.string.graphics_api_opengl).forEach { (id, label) ->
                FilterChip(selected = settings.api == id, onClick = { save(settings.copy(api = id)) }, label = { Text(stringResource(label)) })
            }
        } else Hint(stringResource(R.string.java_api_old, version.game))
        if (!GraphicsApi.TELLS) return@PojarushCard
        Text(
            if (vulkan == null) stringResource(R.string.vulkan_status_none) else stringResource(if (vulkan.enough) R.string.java_vulkan_ok else R.string.java_vulkan_old, vulkan.version),
            style = MaterialTheme.typography.bodySmall,
            color = if (vulkan?.enough == true) AccentText else MaterialTheme.colorScheme.error,
        )
        if (vulkan != null) AreaButton(stringResource(R.string.java_vulkan_check)) {
            scope.launch {
                // The version, the GPU and what it lacks, a line each.
                val lines = withContext(Dispatchers.IO) { if (JavaBridge.loaded) runCatching { JavaBridge.nativeVulkan(null) }.getOrNull()?.lines() else null }
                report = when {
                    lines == null -> context.getString(R.string.vulkan_status_none)
                    lines.getOrNull(2).isNullOrBlank() -> "${lines.getOrElse(1) { "" }} · Vulkan ${lines[0]}\n" + context.getString(R.string.java_vulkan_full)
                    else -> "${lines[1]} · Vulkan ${lines[0]}\n" + context.getString(R.string.java_vulkan_lacks, lines[2])
                }
            }
        }
        report?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

/** Minecraft Java's part of the play page: what is missing, and what is being done. */
@Composable
fun JavaStatus(onVersions: () -> Unit) {
    val context = LocalContext.current
    Components.changes
    WorkCard()
    if (Work.state.collectAsStateWithLifecycle().value is Work.State.Running) return
    val title = stringResource(R.string.java_parts_title)
    if (!Components.ready) PojarushCard {
        Text(stringResource(R.string.java_parts_missing), style = MaterialTheme.typography.bodyMedium)
        AreaButton(stringResource(R.string.registry_tab_download) + (Components.missing.sumOf { it.size }.takeIf { it > 0 }?.let { " (${megabytes(it)})" } ?: "")) { Components.fetchAll(context, title) }
    } else if (Versions.selected == null) PojarushCard {
        Text(stringResource(R.string.java_no_version), style = MaterialTheme.typography.bodyMedium)
        AreaButton(stringResource(R.string.registry_tab_download), onClick = onVersions)
    }
}
