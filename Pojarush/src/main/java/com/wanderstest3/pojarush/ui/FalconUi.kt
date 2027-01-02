package com.wanderstest3.pojarush.ui

import com.wanderstest3.pojarush.javaedition.Content
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.BoxWithConstraints
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.Accounts
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.falcon.Falcon
import com.wanderstest3.pojarush.falcon.FalconPlatform
import com.wanderstest3.pojarush.javaedition.JavaFiles
import com.wanderstest3.pojarush.javaedition.Work
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** What the C++ area says on the Play page: what is missing to play, or what is being downloaded. */
@Composable
fun FalconStatus() {
    val context = LocalContext.current
    val work by Work.state.collectAsStateWithLifecycle()
    val profile by Accounts.profile.collectAsStateWithLifecycle()
    WorkCard()
    if (work is Work.State.Running) return
    val why = when {
        !Falcon.here(context) -> stringResource(R.string.falcon_not_here)
        profile?.microsoft != true -> stringResource(R.string.falcon_account)
        !Falcon.installed -> stringResource(R.string.falcon_missing, Falcon.GAME)
        else -> null
    }
    if (why != null) PojarushCard {
        CardTitle("Falcon ${Falcon.GAME}")
        Text(why, style = MaterialTheme.typography.bodySmall)
    }
}

/** What pressing Play does in the C++ area: whether an account is needed first, and else the download or the game. */
fun playFalcon(context: Context, onNeedAccount: () -> Unit) {
    val player = Accounts.profile.value
    if (player?.microsoft != true) {
        Toast.makeText(context, R.string.falcon_account, Toast.LENGTH_LONG).show()
        return onNeedAccount()
    }
    if (!Falcon.here(context)) return Toast.makeText(context, R.string.falcon_not_here, Toast.LENGTH_LONG).show()
    val opens = Falcon.installed
    Work.start(context, "Falcon ${Falcon.GAME}") {
        if (!opens) return@start Falcon.install(context)
        Work.step(context.getString(R.string.java_opening))
        Falcon.prepare(context, player)
        withContext(Dispatchers.Main) { FalconPlatform.start(context) }
    }
}

private enum class FalconTab(val label: Int, val folder: File, val kind: String, val content: Content? = null) {
    Mods(R.string.mods_tab_mods, Falcon.mods, ".wasm"),
    Packs(R.string.mods_tab_resource, Falcon.packs, ".zip", Content.RESOURCE),
    Shaders(R.string.mods_tab_shaders, Falcon.shaders, ".zip", Content.SHADER),
}

private fun add(context: Context, tab: FalconTab, uri: Uri): String {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()
    if (!name.endsWith(tab.kind, ignoreCase = true)) throw IOException(context.getString(R.string.falcon_wrong_file, tab.kind))
    val out = File(tab.folder.apply { mkdirs() }, JavaFiles.safeName(name))
    context.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: throw IOException(name)
    return out.name
}

/** Falcon's mods, resource packs and shader packs. Which ones are on is chosen in the game. */
@Composable
fun FalconPacksPage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(FalconTab.Mods) }
    var changes by remember { mutableIntStateOf(0) }
    var deleting by remember { mutableStateOf<File?>(null) }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    val got = stringResource(R.string.registry_installed_toast, "%s")
    val found by produceState(emptyList<File>(), tab, changes) {
        value = withContext(Dispatchers.IO) { tab.folder.listFiles { f -> f.isDirectory || f.name.endsWith(tab.kind, ignoreCase = true) }.orEmpty().sortedBy { it.name.lowercase() } }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch {
            uris.forEach { uri ->
                withContext(Dispatchers.IO) { runCatching { add(context, tab, uri) } }
                    .onSuccess { Toast.makeText(context, got.replace("%s", it), Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
            }
            changes++
        }
    }
    deleting?.let { file ->
        DeleteDialog(file.name, onDismiss = { deleting = null }) {
            deleting = null
            file.deleteRecursively()
            changes++
        }
    }
    val catalogs = remember { FalconTab.entries.mapNotNull { one -> one.content?.let { one to ProjectCatalog(it, cpp = true) } }.toMap() }
    var browsing by rememberSaveable { mutableStateOf(true) }
    val catalog = catalogs[tab]?.takeIf { browsing }
    val work by Work.state.collectAsStateWithLifecycle()
    LaunchedEffect(work) { if (work is Work.State.Done) changes++ }
    if (catalog != null) {
        catalog.chosen?.let { ProjectDialog(it, catalog) { catalog.chosen = null } }
        catalog.open?.let { return ModrinthPage(it, catalog) }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FalconTab.entries.forEach { one -> FilterChip(selected = tab == one, onClick = { tab = one }, label = { OneLine(stringResource(one.label)) }) }
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            if (tab.content != null) {
                FilterChip(selected = browsing, onClick = { browsing = true }, label = { OneLine(stringResource(R.string.registry_tab_download)) })
                FilterChip(selected = !browsing, onClick = { browsing = false }, label = { OneLine(stringResource(R.string.registry_installed)) })
            }
            IconAction(R.drawable.ic_px_add, stringResource(R.string.falcon_add, tab.kind), size = 34.dp) { picker.launch(arrayOf("*/*")) }
        }
        if (catalog != null) return@Column FalconCatalog(catalog)
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 60.dp)) {
            item(key = "about") { Hint(stringResource(if (tab == FalconTab.Mods) R.string.falcon_mods_hint else R.string.falcon_packs_hint)) }
            if (found.isEmpty()) item(key = "none") { AreaButton(stringResource(R.string.falcon_add, tab.kind)) { picker.launch(arrayOf("*/*")) } }
            items(found, key = { it.path }) { file ->
                PojarushCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        OneLine(file.name, Modifier.weight(1f), MaterialTheme.typography.titleSmall)
                        IconAction(R.drawable.ic_px_trash, stringResource(R.string.controls_delete), size = 32.dp) { deleting = file }
                    }
                }
            }
        }
    }
}

/** What Modrinth has for Falcon, which reads the same resource packs and Iris shaders as Minecraft Java. */
@Composable
private fun FalconCatalog(catalog: ProjectCatalog) {
    val list = rememberLazyListState()
    LaunchedEffect(catalog, catalog.page, catalog.query) { list.scrollToItem(0) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = columnsFor(maxWidth)
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "search") { PojarushCard { ProjectControls(catalog) } }
            item(key = "work") { WorkCard() }
            projects(catalog, columns)
        }
    }
}

/** How much Falcon's files take, and the way to get that back. */
@Composable
fun FalconManagePage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var changes by remember { mutableIntStateOf(0) }
    var deleting by remember { mutableStateOf(false) }
    val work by Work.state.collectAsStateWithLifecycle()
    val taken by produceState(0L, changes, work) { value = withContext(Dispatchers.IO) { Falcon.size() } }
    if (deleting) DeleteDialog("Falcon ${Falcon.GAME}", onDismiss = { deleting = false }) {
        deleting = false
        scope.launch {
            withContext(Dispatchers.IO) { Falcon.remove() }
            changes++
        }
    }
    WorkCard()
    PojarushCard {
        CardTitle("Falcon ${Falcon.GAME}")
        Text(stringResource(R.string.falcon_about, Falcon.GAME), style = MaterialTheme.typography.bodySmall)
        Text(megabytes(taken), style = MaterialTheme.typography.bodySmall, color = AccentText)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AreaButton("GitHub") { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(Falcon.SITE))) } }
            if (taken > 0 && work !is Work.State.Running) AreaButton(stringResource(R.string.controls_delete)) { deleting = true }
        }
        Hint(Falcon.CREDIT)
        Hint(stringResource(R.string.falcon_license))
    }
}
