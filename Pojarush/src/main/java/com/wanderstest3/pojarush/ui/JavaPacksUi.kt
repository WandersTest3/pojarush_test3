package com.wanderstest3.pojarush.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.javaedition.Content
import com.wanderstest3.pojarush.javaedition.InstalledVersion
import com.wanderstest3.pojarush.javaedition.JavaModrinth
import com.wanderstest3.pojarush.javaedition.Loader
import com.wanderstest3.pojarush.javaedition.Modpacks
import com.wanderstest3.pojarush.javaedition.Mojang
import com.wanderstest3.pojarush.javaedition.Versions
import com.wanderstest3.pojarush.javaedition.Work
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

val Content.title: Int
    get() = when (this) {
        Content.MOD -> R.string.mods_tab_mods
        Content.MODPACK -> R.string.java_tab_modpacks
        Content.RESOURCE -> R.string.mods_tab_resource
        Content.SHADER -> R.string.mods_tab_shaders
        Content.WORLD -> R.string.java_worlds
    }

/** One tab of Modrinth: what is searched, for which Minecraft, and what was found. */
class ProjectCatalog(val content: Content) {
    var query by mutableStateOf("")
    var game by mutableStateOf("")
    var loader by mutableStateOf<Loader?>(null)
    var page by mutableIntStateOf(0)
    var found by mutableStateOf(JavaModrinth.Page(emptyList(), 0))
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var reload by mutableIntStateOf(0)
    var chosen by mutableStateOf<JavaModrinth.Project?>(null)
    val pages: Int get() = ((found.total + JavaModrinth.PAGE - 1) / JavaModrinth.PAGE).coerceAtLeast(1)
}

/** The Java area's packs page: Minecraft itself, and everything Modrinth has for it. */
@Composable
fun JavaPacksPage(import: @Composable () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val games = remember { GameCatalog() }
    val catalogs = remember { Content.catalog.map { ProjectCatalog(it) } }
    val catalog = catalogs.getOrNull(tab - 1)
    val list = rememberLazyListState()
    LaunchedEffect(tab, catalog?.page, catalog?.query, games.kind) { list.scrollToItem(0) }
    games.chosen?.let { InstallDialog(it) { games.chosen = null } }
    catalog?.chosen?.let { ProjectDialog(it, catalog.game) { catalog.chosen = null } }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 72.dp)) {
        item(key = "tabs") {
            PojarushCard {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { OneLine(stringResource(R.string.java_versions)) })
                    catalogs.forEachIndexed { i, c ->
                        FilterChip(selected = tab == i + 1, onClick = { tab = i + 1 }, label = { OneLine(stringResource(c.content.title)) })
                    }
                    Box(Modifier.align(Alignment.CenterVertically)) { import() }
                }
                if (catalog == null) GameCatalogControls(games) else ProjectControls(catalog)
            }
        }
        item(key = "work") { WorkCard() }
        if (catalog == null) gameCatalog(games) else projects(catalog)
    }
}

@Composable
private fun ProjectControls(c: ProjectCatalog) {
    val context = LocalContext.current
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(c, c.query, c.game, c.loader, c.page, c.reload) {
        if (c.query.isNotBlank()) delay(400)
        c.loading = true
        c.error = null
        runCatching { withContext(Dispatchers.IO) { JavaModrinth.search(c.content, c.query, c.game, c.loader, c.page * JavaModrinth.PAGE) } }.onSuccess { c.found = it }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            c.found = JavaModrinth.Page(emptyList(), 0)
            c.error = it.message ?: it.javaClass.simpleName
        }
        c.loading = false
    }
    val any = stringResource(R.string.java_any_version)
    if (picking) GamePicker(c.game, any, onDismiss = { picking = false }) {
        c.game = it
        c.page = 0
        picking = false
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = c.game.isNotEmpty(), onClick = { picking = true }, label = { OneLine(if (c.game.isEmpty()) any else "Minecraft ${c.game}") })
        if (c.content == Content.MOD || c.content == Content.MODPACK) Loader.entries.filter { it.modrinth != null }.forEach { loader ->
            FilterChip(selected = c.loader == loader, onClick = {
                c.loader = if (c.loader == loader) null else loader
                c.page = 0
            }, label = { OneLine(loader.title) })
        }
        AreaButton(stringResource(R.string.registry_open_site), Modifier.align(Alignment.CenterVertically)) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://modrinth.com/${c.content.type}s"))) }
        }
    }
    SearchField(c.query, Modifier.fillMaxWidth()) {
        c.query = it
        c.page = 0
    }
    c.error?.let {
        Hint(stringResource(R.string.registry_failed, it))
        AreaButton(stringResource(R.string.registry_refresh)) { c.reload++ }
    }
    if (c.loading) LoadingRow()
}

/** Any of Minecraft's releases, those the player has first. */
@Composable
fun GamePicker(selected: String, any: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val games by produceState(emptyList<String>()) {
        val mine = Versions.all.map { it.game }.distinct()
        value = mine
        value = (mine + withContext(Dispatchers.IO) { runCatching { Mojang.games() }.getOrDefault(emptyList()) }.filter { it.kind == Mojang.Kind.RELEASE }.map { it.id }).distinct()
    }
    PickDialog("Minecraft", listOf("") + games, selected, onDismiss, label = { it.ifEmpty { any } }, onPick = onPick)
}

private fun LazyListScope.projects(c: ProjectCatalog) {
    val shown = c.found.projects
    if (shown.isEmpty() && !c.loading && c.error == null) item(key = "none") { Hint(stringResource(R.string.registry_empty)) }
    if (c.pages > 1) item(key = "pager-top") { ProjectPager(c) }
    items(shown, key = { "${it.content}:${it.id}" }) { ProjectRow(it) { c.chosen = it } }
    if (c.pages > 1 && shown.size > 6) item(key = "pager-bottom") { ProjectPager(c) }
}

@Composable
private fun ProjectPager(c: ProjectCatalog) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AreaButton(stringResource(R.string.registry_prev), enabled = !c.loading && c.page > 0) { c.page-- }
        Text(stringResource(R.string.registry_page, c.page + 1, c.pages), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        AreaButton(stringResource(R.string.registry_next), enabled = !c.loading && c.page + 1 < c.pages) { c.page++ }
    }
}

private fun count(n: Long): String = if (n >= 1_000_000) "%.1fM".format(n / 1e6) else if (n >= 1000) "%.1fK".format(n / 1e3) else n.toString()

@Composable
private fun ProjectRow(project: JavaModrinth.Project, onInstall: () -> Unit) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(12.dp)
    val icon = rememberPicture(project.icon, 128)
    val busy = Work.state.collectAsStateWithLifecycle().value is Work.State.Running
    Column(
        Modifier.fillMaxWidth().liquidGlass(shape).clip(shape).clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(project.page))) } }.padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ModIcon(icon, project.title)
            Column(Modifier.weight(1f)) {
                Text(project.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.basicMarquee())
                val loaders = Loader.entries.filter { it.modrinth != null && it.modrinth in project.loaders }.joinToString(", ") { it.title }
                OneLine(
                    listOf(project.author, "${count(project.downloads)} ⬇", loaders, project.games.lastOrNull().orEmpty()).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AreaButton(stringResource(R.string.registry_tab_download), enabled = !busy, onClick = onInstall)
        }
        if (project.summary.isNotBlank()) Text(project.summary, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** The versions something of [content] can go into. */
fun targets(content: Content): List<InstalledVersion> = if (content == Content.MOD) Versions.all.filter { it.loader.mods } else Versions.all

/** Which version [project] goes into, and which of its files: the newest that fits, or an older one. */
@Composable
private fun ProjectDialog(project: JavaModrinth.Project, wantedGame: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val pack = project.content == Content.MODPACK
    val places = remember { targets(project.content) }
    var place by remember { mutableStateOf(places.firstOrNull { it.id == Versions.selected?.id } ?: places.firstOrNull()) }
    var game by remember { mutableStateOf(wantedGame) }
    var picking by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<JavaModrinth.Release?>(null) }
    val target = place
    // The files that fit, newest first; null while they are asked.
    val releases by produceState<Result<List<JavaModrinth.Release>>?>(null, target, game) {
        value = null
        value = if (!pack && target == null) Result.success(emptyList()) else runCatching {
            withContext(Dispatchers.IO) {
                if (pack) JavaModrinth.releases(project.id, game)
                else JavaModrinth.releases(project.id, target!!.game, if (project.content == Content.MOD) JavaModrinth.namesOf(target.loader) else emptyList())
            }
        }
        release = value?.getOrNull()?.let { all -> all.firstOrNull { it.channel == "release" } ?: all.firstOrNull() }
    }
    val any = stringResource(R.string.java_any_version)
    if (picking) {
        GamePicker(game, any, onDismiss = { picking = false }) {
            game = it
            picking = false
        }
        return
    }
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(project.title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (pack) item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = game.isNotEmpty(), onClick = { picking = true }, label = { OneLine(if (game.isEmpty()) any else "Minecraft $game") })
                    }
                } else {
                    item { Text(stringResource(R.string.java_for_version), style = MaterialTheme.typography.titleSmall, color = AccentText) }
                    if (places.isEmpty()) item { Text(stringResource(if (project.content == Content.MOD) R.string.java_for_none else R.string.java_no_version), color = MaterialTheme.colorScheme.error) }
                    items(places, key = { "place:" + it.id }) { version ->
                        ChoiceRow(place?.id == version.id, version.id, version.label, icon = { VersionIcon(version, 30) }) { place = version }
                    }
                }
                val result = releases
                if (pack || target != null) item { Text(stringResource(R.string.java_files), style = MaterialTheme.typography.titleSmall, color = AccentText, modifier = Modifier.padding(top = 8.dp)) }
                when {
                    result == null -> if (pack || target != null) item { LoadingRow() }
                    result.isFailure -> item { Hint(stringResource(R.string.registry_failed, result.exceptionOrNull()?.message.orEmpty())) }
                    result.getOrThrow().isEmpty() -> if (target != null || pack) item { Hint(stringResource(R.string.java_files_none, if (pack) game else target!!.label)) }
                    else -> items(result.getOrThrow(), key = { "file:" + it.id }) { one ->
                        ChoiceRow(
                            release?.id == one.id, one.number.ifEmpty { one.name },
                            listOf(one.day, if (one.games.size > 4) "Minecraft ${one.games.first()} – ${one.games.last()}" else "Minecraft ${one.games.joinToString(", ")}", one.channel.takeIf { it != "release" }.orEmpty(), megabytes(one.size)).filter { it.isNotEmpty() }.joinToString(" · "),
                        ) { release = one }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = release != null && !Work.busy, onClick = {
                val one = release ?: return@TextButton
                Work.start(context, project.title, then = { Versions.refresh(context) }) {
                    if (pack) {
                        val id = Modpacks.download(context, project, one)
                        withContext(Dispatchers.Main) {
                            Versions.refresh(context)
                            Versions.select(context, id)
                        }
                    } else JavaModrinth.install(one, target!!, project.content)
                }
                onDismiss()
            }) { Text(stringResource(R.string.registry_install)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun ChoiceRow(selected: Boolean, title: String, detail: String, icon: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        icon?.invoke()
        Column(Modifier.weight(1f)) {
            OneLine(title, style = MaterialTheme.typography.bodyMedium)
            if (detail.isNotEmpty()) OneLine(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
