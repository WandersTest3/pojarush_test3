package com.wanderstest3.pojarush.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.wanderstest3.pojarush.javaedition.Components
import com.wanderstest3.pojarush.javaedition.Content
import com.wanderstest3.pojarush.javaedition.GraphicsApi
import com.wanderstest3.pojarush.javaedition.InstalledVersion
import com.wanderstest3.pojarush.javaedition.Installer
import com.wanderstest3.pojarush.javaedition.JavaBridge
import com.wanderstest3.pojarush.javaedition.JavaFiles
import com.wanderstest3.pojarush.javaedition.JavaModrinth
import com.wanderstest3.pojarush.javaedition.Loader
import com.wanderstest3.pojarush.javaedition.ModCheck
import com.wanderstest3.pojarush.javaedition.ModFile
import com.wanderstest3.pojarush.javaedition.ModFiles
import com.wanderstest3.pojarush.javaedition.Renderers
import com.wanderstest3.pojarush.javaedition.VersionJson
import com.wanderstest3.pojarush.javaedition.VersionSettings
import com.wanderstest3.pojarush.javaedition.Versions
import com.wanderstest3.pojarush.javaedition.Work
import kotlinx.coroutines.Dispatchers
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
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (Versions.all.isEmpty()) item { Text(stringResource(R.string.java_no_version)) }
                items(Versions.all, key = { it.id }) { version ->
                    ChoiceRow(Versions.selected?.id == version.id, version.id, version.label, icon = { VersionIcon(version, 34) }) { Versions.select(context, version.id) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
        dismissButton = {
            Row {
                TextButton(onClick = onDownload) { Text(stringResource(R.string.registry_tab_download)) }
                if (Versions.selected != null) TextButton(onClick = onManage) { Text(stringResource(R.string.java_manage)) }
            }
        },
    )
}

/** One file or world of a version, as the manager lists it. */
private data class Entry(val file: File, val title: String, val detail: String, val on: Boolean?, val mod: ModFile? = null, val issue: ModCheck.Issue? = null)

private fun entries(version: InstalledVersion, content: Content): List<Entry> {
    val folder = File(version.gameDir, content.folder)
    if (content == Content.MOD) {
        val issues = ModCheck.of(version).groupBy { it.mod.file }
        return ModFiles.list(version).map { mod ->
            Entry(mod.file, mod.name, listOf(mod.version, mod.authors, mod.loaders.joinToString(", ") { it.title }, megabytes(mod.file.length())).filter { it.isNotBlank() }.joinToString(" · "), mod.on, mod, issues[mod.file]?.firstOrNull())
        }
    }
    return folder.listFiles { f ->
        !f.name.startsWith(".") && if (content == Content.WORLD) f.isDirectory && File(f, "level.dat").isFile else f.isDirectory || f.extension.lowercase() in content.extensions
    }.orEmpty().sortedBy { it.name.lowercase() }.map { f ->
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(if (content == Content.WORLD) File(f, "level.dat").lastModified() else f.lastModified()))
        Entry(f, f.name.removeSuffix(".zip"), day + " · " + megabytes(JavaFiles.sizeOf(f)), null)
    }
}

/** What the chosen version has: mods, packs, shaders, worlds, and its own settings. */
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
    // One past the lists: the settings.
    var tab by remember(version.id) { mutableIntStateOf(0) }
    val content = tabs.getOrNull(tab)
    var changed by remember { mutableIntStateOf(0) }
    val work by Work.state.collectAsStateWithLifecycle()
    val shown by produceState<List<Entry>?>(null, version.id, content, changed, work is Work.State.Running) {
        value = content?.let { withContext(Dispatchers.IO) { entries(version, it) } }
    }
    var deleting by remember { mutableStateOf<Entry?>(null) }
    var updates by remember(version.id, content) { mutableStateOf<Map<String, JavaModrinth.Release>?>(null) }
    var looking by remember { mutableStateOf(false) }
    val none = stringResource(R.string.java_no_updates)
    deleting?.let { entry ->
        PojarushAlert(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_confirm_title)) },
            text = { Text(stringResource(R.string.delete_confirm_text, entry.title)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        withContext(Dispatchers.IO) { if (entry.file.deleteRecursively()) JavaModrinth.Record(version.gameDir).remove(ModFiles.plain(entry.file.name)) }
                        changed++
                    }
                }) { Text(stringResource(R.string.controls_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 72.dp)) {
        item(key = "top") {
            PojarushCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    VersionIcon(version, 38)
                    Column(Modifier.weight(1f)) {
                        OneLine(version.id, style = MaterialTheme.typography.titleMedium, color = AccentText)
                        OneLine(version.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tabs.forEachIndexed { i, one -> FilterChip(selected = tab == i, onClick = { tab = i }, label = { OneLine(stringResource(one.title)) }) }
                    FilterChip(selected = content == null, onClick = { tab = tabs.size }, label = { OneLine(stringResource(R.string.java_settings)) })
                }
                if (content != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ImportAnything { changed++ }
                    if (content != Content.WORLD) AreaButton(stringResource(R.string.registry_tab_download), onClick = onDownload)
                    AreaButton(stringResource(R.string.open_folder)) { FolderOpener.open(context, File(version.gameDir, content.folder).apply { mkdirs() }) }
                    val found = updates
                    if (content != Content.WORLD) AreaButton(
                        if (found.isNullOrEmpty()) stringResource(R.string.java_look_updates) else stringResource(R.string.java_update_all, found.size),
                        enabled = !looking && work !is Work.State.Running,
                    ) {
                        if (found.isNullOrEmpty()) {
                            looking = true
                            scope.launch {
                                updates = withContext(Dispatchers.IO) { runCatching { JavaModrinth.updates(version, content, shown.orEmpty().map { it.file }.filter { it.isFile }) }.getOrDefault(emptyMap()) }
                                looking = false
                                if (updates.isNullOrEmpty()) Toast.makeText(context, none, Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            updates = null
                            Work.start(context, version.id, then = { changed++ }) { found.values.forEach { JavaModrinth.install(it, version, content) } }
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
                EntryRow(entry, updates?.get(ModFiles.plain(entry.file.name)), onToggle = { on ->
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
private fun EntryRow(entry: Entry, update: JavaModrinth.Release?, onToggle: (Boolean) -> Unit, onDelete: () -> Unit) {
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
                update?.let { OneLine("→ ${it.number}", style = MaterialTheme.typography.labelSmall, color = AccentText) }
            }
            entry.on?.let { Switch(checked = it, onCheckedChange = onToggle) }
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
    ModCheck.Kind.GAME -> stringResource(R.string.java_check_game, issue.mod.name, issue.detail)
    ModCheck.Kind.MISSING -> stringResource(R.string.java_check_missing, issue.mod.name, issue.detail)
    ModCheck.Kind.TWICE -> stringResource(R.string.java_check_twice, issue.mod.name, issue.detail)
    ModCheck.Kind.PHONE -> stringResource(R.string.java_check_phone, issue.mod.name)
    ModCheck.Kind.UNKNOWN -> issue.mod.name
}

/** Before the game opens: mods that shouldn't be there. The player closes it or opens the game all the same. */
@Composable
fun ModIssuesDialog(issues: List<ModCheck.Issue>, version: InstalledVersion, onCancel: () -> Unit, onTurnOff: (List<ModFile>) -> Unit, onOpen: () -> Unit) {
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
                AreaButton(stringResource(R.string.java_repair), enabled = !Work.busy) { Work.start(context, version.id) { Installer.complete(version.id, thorough = true) } }
                AreaButton(stringResource(R.string.open_folder)) { FolderOpener.open(context, version.gameDir) }
                AreaButton(stringResource(R.string.controls_delete), color = MaterialTheme.colorScheme.error) { deleting = true }
            }
            SettingSwitch(stringResource(R.string.java_own_folder), settings.own, stringResource(R.string.java_own_folder_desc)) { save(settings.copy(own = it)) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Java", style = MaterialTheme.typography.bodyMedium)
                AreaButton(if (settings.java == 0) auto else "Java ${settings.java}") { picking = true }
            }
            LateField(stringResource(R.string.java_arguments), settings.jvm) { save(settings.copy(jvm = it)) }
            LateField(stringResource(R.string.java_server), settings.server) { save(settings.copy(server = it)) }
        }
        JavaGraphics(version)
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
    val automatic = remember(renderers, version) { Renderers.forVersion(context, version.copy(settings = settings.copy(renderer = ""))) }
    fun save(next: VersionSettings) = Versions.saveSettings(context, version.id, next)
    PojarushCard {
        CardTitle(stringResource(R.string.java_renderer))
        Hint(stringResource(R.string.java_renderer_desc, version.id))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = settings.renderer.isEmpty(), onClick = { save(settings.copy(renderer = "")) }, label = { OneLine(stringResource(R.string.java_automatic, automatic?.name.orEmpty())) })
            renderers.forEach { r ->
                FilterChip(selected = settings.renderer == r.id, onClick = { save(settings.copy(renderer = r.id)) }, label = { OneLine(if (r.fits(version.game)) r.name else "${r.name} ⚠") })
            }
        }
        renderers.firstOrNull { it.id == settings.renderer }?.takeIf { !it.fits(version.game) }?.let {
            Text(stringResource(R.string.java_renderer_unfit, it.name, version.game), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Hint(stringResource(R.string.java_renderer_plugins))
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
fun JavaStatus(onParts: () -> Unit, onVersions: () -> Unit) {
    Components.changes
    WorkCard()
    if (Work.state.collectAsStateWithLifecycle().value is Work.State.Running) return
    if (!Components.ready) PojarushCard {
        Text(stringResource(R.string.java_parts_missing), style = MaterialTheme.typography.bodyMedium)
        AreaButton(stringResource(R.string.java_parts_title), onClick = onParts)
    } else if (Versions.selected == null) PojarushCard {
        Text(stringResource(R.string.java_no_version), style = MaterialTheme.typography.bodyMedium)
        AreaButton(stringResource(R.string.registry_tab_download), onClick = onVersions)
    }
}
