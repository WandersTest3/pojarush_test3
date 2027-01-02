package com.wanderstest3.pojarush.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.PojarushApp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.falcon.Falcon
import com.wanderstest3.pojarush.controls.Games
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.horizon.Modrinth
import com.wanderstest3.pojarush.horizon.PackKind
import com.wanderstest3.pojarush.horizon.RustVersion
import com.wanderstest3.pojarush.javaedition.BlockIcons
import com.wanderstest3.pojarush.javaedition.Content
import com.wanderstest3.pojarush.javaedition.InstalledVersion
import com.wanderstest3.pojarush.javaedition.JavaLaunch
import com.wanderstest3.pojarush.javaedition.JavaLink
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

/** One tab of Modrinth: what is searched, for which Minecraft, and what was found. [rust] is the Rust game's, and [cpp] Falcon's. */
class ProjectCatalog(val content: Content, val rust: Boolean = false, /** The only place its files go, when a game is open. */ val only: Target? = null, val cpp: Boolean = false) {
    var query by mutableStateOf("")
    var game by mutableStateOf(only?.game.orEmpty())
    var loader by mutableStateOf<Loader?>(null)
    var page by mutableIntStateOf(0)
    var found by mutableStateOf(JavaModrinth.Page(emptyList(), 0))
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var reload by mutableIntStateOf(0)
    var chosen by mutableStateOf<JavaModrinth.Project?>(null)
    /** The one whose page is open. */
    var open by mutableStateOf<JavaModrinth.Project?>(null)
    val pages: Int get() = ((found.total + JavaModrinth.PAGE - 1) / JavaModrinth.PAGE).coerceAtLeast(1)
}

/** Where something of a catalog goes: a version of Minecraft Java, the Minecraft in Rust, or with neither Falcon. */
class Target(val java: InstalledVersion? = null, val rust: RustVersion? = null) {
    val id: String get() = java?.id ?: rust?.let { "rust:${it.game}" } ?: "cpp"
    val title: String get() = java?.id ?: rust?.let { "Minecraft ${it.game}" } ?: "Falcon ${Falcon.GAME}"
    val detail: String get() = java?.label ?: if (rust != null) "Rust" else "C++"
    val game: String get() = java?.game ?: rust?.game ?: Falcon.GAME

    @Composable
    fun Icon(size: Int) = if (java != null) VersionIcon(java, size) else BlockIcon(BlockIcons.of(game), size, "Minecraft")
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
    games.chosen?.let { InstallDialog(it, games.loader) { games.chosen = null } }
    if (catalog != null) {
        catalog.chosen?.let { ProjectDialog(it, catalog) { catalog.chosen = null } }
        catalog.open?.let {
            ModrinthPage(it, catalog)
            return
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = columnsFor(maxWidth)
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 60.dp)) {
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
            if (catalog == null) gameCatalog(games, columns) else projects(catalog, columns)
        }
        ToTopButton(list, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
    }
}

@Composable
fun ProjectControls(c: ProjectCatalog) {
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
    if (picking) GamePicker(c.game, onDismiss = { picking = false }) {
        c.game = it
        c.page = 0
        picking = false
    }
    // With a game open its version is the only one, and the browser would leave it.
    if (c.only == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // The Minecrafts in Rust take the same ones, and the download asks which.
        if (!c.rust) FilterChip(selected = c.game.isNotEmpty(), onClick = { picking = true }, label = { OneLine(if (c.game.isEmpty()) stringResource(R.string.game_version) else "Minecraft ${c.game}") })
        if (c.content == Content.MOD || c.content == Content.MODPACK) Loader.entries.filter { it.modrinth != null }.forEach { loader ->
            FilterChip(selected = c.loader == loader, onClick = {
                c.loader = if (c.loader == loader) null else loader
                c.page = 0
            }, label = { OneLine(loader.title) })
        }
        AreaButton(stringResource(R.string.registry_open_site), Modifier.align(Alignment.CenterVertically)) {
            openSite(context, "https://modrinth.com/${c.content.type}s")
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

/** Any version of Minecraft, the newest first, with the snapshots if the player wants them. */
@Composable
fun GamePicker(selected: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var snapshots by rememberSaveable { mutableStateOf(false) }
    val games by produceState(emptyList<Mojang.Game>()) { value = withContext(Dispatchers.IO) { runCatching { Mojang.games() }.getOrDefault(emptyList()) } }
    val any = stringResource(R.string.java_any_version)
    PickDialog(
        stringResource(R.string.game_version), listOf("") + games.filter { it.kind == Mojang.Kind.RELEASE || snapshots && it.kind == Mojang.Kind.SNAPSHOT }.map { it.id },
        selected, onDismiss, label = { it.ifEmpty { any } }, top = { SnapshotSwitch(snapshots) { snapshots = it } }, onPick = onPick,
    )
}

@Composable
private fun SnapshotSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.show_snapshots), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Switch(checked = on, onCheckedChange = onChange)
    }
}

fun LazyListScope.projects(c: ProjectCatalog, columns: Int) {
    val shown = c.found.projects
    if (shown.isEmpty() && !c.loading && c.error == null) item(key = "none") { Hint(stringResource(R.string.registry_empty)) }
    if (c.pages > 1) item(key = "pager-top") { Pager(c.page, c.pages, c.loading) { c.page = it } }
    grid(shown, columns, { "${it.content}:${it.id}" }) { project, modifier ->
        val busy = Work.state.collectAsStateWithLifecycle().value is Work.State.Running
        ProjectCard(shownOf(project), modifier, stringResource(R.string.registry_tab_download), enabled = !busy, onAction = { c.chosen = project }) { c.open = project }
    }
    if (c.pages > 1 && shown.size > 6) item(key = "pager-bottom") { Pager(c.page, c.pages, c.loading) { c.page = it } }
}

@Composable
fun Pager(page: Int, pages: Int, loading: Boolean, onPage: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AreaButton(stringResource(R.string.registry_prev), enabled = !loading && page > 0) { onPage(page - 1) }
        Text(stringResource(R.string.registry_page, page + 1, pages), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        AreaButton(stringResource(R.string.registry_next), enabled = !loading && page + 1 < pages) { onPage(page + 1) }
    }
}

fun count(n: Long): String = if (n >= 1_000_000) "%.1fM".format(n / 1e6) else if (n >= 1000) "%.1fK".format(n / 1e3) else n.toString()

private fun shownOf(project: JavaModrinth.Project) = Shown(
    "${project.content}:${project.id}", project.title, project.summary,
    listOf(project.author, "${count(project.downloads)} ⬇", Loader.entries.filter { it.modrinth != null && it.modrinth in project.loaders }.joinToString(", ") { it.title }).filter { it.isNotBlank() }.joinToString(" · "),
    project.icon, project.banner, project.color,
)

/** A project of Modrinth's inside the launcher, with everything its page there has. */
@Composable
fun ModrinthPage(project: JavaModrinth.Project, c: ProjectCatalog) {
    val context = LocalContext.current
    val busy = Work.state.collectAsStateWithLifecycle().value is Work.State.Running
    var file by remember { mutableStateOf<JavaModrinth.Release?>(null) }
    file?.let { ProjectDialog(project, c, it) { file = null } }
    ProjectPage(
        shownOf(project), project.page, load = { read(context, project) }, action = stringResource(R.string.registry_tab_download), enabled = !busy,
        onAction = { c.chosen = project }, onBack = { c.open = null },
        files = {
            val releases by produceState<Result<List<JavaModrinth.Release>>?>(null, project.id) { value = runCatching { withContext(Dispatchers.IO) { JavaModrinth.releases(project.id) } } }
            var channel by rememberSaveable { mutableStateOf("") }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ChannelChips(channel) { channel = it }
                ReleaseList(releases, channel, null, Modifier.fillMaxSize()) { file = it }
            }
        },
    )
}

private fun read(context: Context, project: JavaModrinth.Project): ProjectDetails {
    val d = JavaModrinth.details(project)
    fun side(value: String) = when (value) {
        "required" -> context.getString(R.string.page_required)
        "optional" -> context.getString(R.string.page_optional)
        "unsupported" -> context.getString(R.string.page_unsupported)
        else -> ""
    }
    val releases = d.project.games.filter { Regex("[0-9.]+").matches(it) }.sortedWith { a, b -> Mojang.compare(b, a) }
    return ProjectDetails(
        d.body, d.gallery,
        listOf(
            context.getString(R.string.page_downloads) to java.text.NumberFormat.getInstance().format(d.project.downloads),
            context.getString(R.string.page_followers) to java.text.NumberFormat.getInstance().format(d.followers),
            context.getString(R.string.page_authors) to d.members.ifEmpty { listOf(project.author) }.joinToString(", "),
            context.getString(R.string.mod_menu_license) to d.license,
            "Minecraft" to releases.joinToString(", "),
            context.getString(R.string.page_loaders) to d.project.loaders.joinToString(", ") { it.replaceFirstChar(Char::uppercase) },
            context.getString(R.string.page_client) to side(d.client),
            context.getString(R.string.page_server) to side(d.server),
            context.getString(R.string.page_categories) to d.categories.joinToString(", "),
            context.getString(R.string.page_published) to d.published,
            context.getString(R.string.page_updated) to d.updated,
        ),
        d.links,
    )
}

/** The versions something of [content] can go into. */
fun targets(content: Content): List<InstalledVersion> = if (content == Content.MOD) Versions.all.filter { it.loader.mods } else Versions.all

private val CHANNELS = listOf("release" to "Release", "beta" to "Beta", "alpha" to "Alpha")

/** Which kinds of files are shown; tapping the one that is on shows them all again. */
@Composable
private fun ChannelChips(channel: String, onChange: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CHANNELS.forEach { (id, name) -> FilterChip(selected = channel == id, onClick = { onChange(if (channel == id) "" else id) }, label = { OneLine(name) }) }
    }
}

@Composable
private fun ReleaseList(releases: Result<List<JavaModrinth.Release>>?, channel: String, chosen: String?, modifier: Modifier, empty: @Composable () -> Unit = { Hint(stringResource(R.string.registry_empty)) }, onPick: (JavaModrinth.Release) -> Unit) {
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val shown = releases?.getOrNull().orEmpty().filter { channel.isEmpty() || it.channel == channel }
        when {
            releases == null -> item { LoadingRow() }
            releases.isFailure -> item { Hint(stringResource(R.string.registry_failed, releases.exceptionOrNull()?.message.orEmpty())) }
            shown.isEmpty() -> item { empty() }
        }
        items(shown, key = { "file:" + it.id }) { one ->
            ChoiceRow(
                chosen == one.id, one.number.ifEmpty { one.name },
                listOf(
                    one.day, if (one.games.size > 4) "Minecraft ${one.games.first()} – ${one.games.last()}" else "Minecraft ${one.games.joinToString(", ")}",
                    one.loaders.filter { l -> Loader.entries.any { it.modrinth == l } }.joinToString(", "), one.channel.takeIf { it != "release" }.orEmpty(), megabytes(one.size),
                ).filter { it.isNotEmpty() }.joinToString(" · "),
            ) { onPick(one) }
        }
    }
}

/** Which version [project] goes into on the left, and which of its files on the right. What has no
 * file for that version can be downloaded all the same. */
@Composable
fun ProjectDialog(project: JavaModrinth.Project, c: ProjectCatalog, wanted: JavaModrinth.Release? = null, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val pack = project.content == Content.MODPACK
    val places = remember { if (c.only != null) listOf(c.only) else if (c.cpp) listOf(Target()) else if (c.rust) RustVersion.entries.map { Target(rust = it) } else targets(project.content).map { Target(java = it) } }
    var place by remember {
        mutableStateOf(places.firstOrNull { wanted != null && it.game in wanted.games } ?: places.firstOrNull { if (c.rust) it.rust == HorizonManager.version else it.java?.id == Versions.selected?.id } ?: places.firstOrNull())
    }
    var snapshots by rememberSaveable { mutableStateOf(false) }
    // The Minecrafts a modpack has, the newest first.
    val games by produceState(emptyList<Mojang.Game>()) {
        if (pack) value = withContext(Dispatchers.IO) { runCatching { Mojang.games() }.getOrDefault(emptyList()) }.filter { it.id in project.games }
    }
    val shownGames = games.filter { it.kind == Mojang.Kind.RELEASE || snapshots }
    var game by remember { mutableStateOf(wanted?.games?.lastOrNull() ?: c.game) }
    LaunchedEffect(games) { if (pack && games.isNotEmpty() && games.none { it.id == game }) game = (games.firstOrNull { it.kind == Mojang.Kind.RELEASE } ?: games.first()).id }
    var release by remember { mutableStateOf(wanted) }
    var channel by rememberSaveable { mutableStateOf("") }
    var anyway by remember { mutableStateOf(wanted != null) }
    var askMusic by remember { mutableStateOf(false) }
    val target = place
    // The files that fit, newest first; null while they are asked.
    val releases by produceState<Result<List<JavaModrinth.Release>>?>(null, target, game, anyway) {
        value = null
        value = if (if (pack) game.isEmpty() else target == null) Result.success(emptyList()) else runCatching {
            withContext(Dispatchers.IO) {
                when {
                    anyway -> JavaModrinth.releases(project.id)
                    pack -> JavaModrinth.releases(project.id, game)
                    project.content == Content.MOD -> target!!.java?.let { JavaModrinth.mods(project.id, it) } ?: JavaModrinth.releases(project.id, target.game)
                    else -> JavaModrinth.releases(project.id, target!!.game)
                }
            }
        }
        val all = value?.getOrNull().orEmpty()
        if (all.none { it.id == release?.id }) release = all.firstOrNull { it.channel == "release" } ?: all.firstOrNull()
    }
    // Another kind of file: the newest of it is the one chosen.
    LaunchedEffect(channel, releases) {
        if (channel.isNotEmpty() && release?.channel != channel) releases?.getOrNull()?.firstOrNull { it.channel == channel }?.let { release = it }
    }
    fun install(music: Boolean) {
        val one = release ?: return
        Work.start(context, project.title, then = { Versions.refresh(context) }) {
            when {
                pack -> {
                    val id = Modpacks.download(context, project, one, music)
                    withContext(Dispatchers.Main) {
                        Versions.refresh(context)
                        Versions.select(context, id)
                        Work.ready = id
                    }
                }
                target?.rust != null -> Modrinth.install(if (project.content == Content.SHADER) PackKind.SHADER else PackKind.RESOURCE, one, target.rust, Work.bytes(project.title))
                target?.java == null -> Falcon.add(one, project.content, Work.bytes(project.title))
                else -> JavaModrinth.install(one, target.java, project.content)
            }
        }
        onDismiss()
    }
    if (askMusic) {
        MusicDialog(onDismiss = { askMusic = false }) { install(it) }
        return
    }
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { OneLine(project.title) },
        text = {
            Halves(
                left = {
                    Text(stringResource(if (pack) R.string.game_version else R.string.java_for_version), style = MaterialTheme.typography.titleSmall, color = AccentText)
                    if (pack && games.any { it.kind != Mojang.Kind.RELEASE }) SnapshotSwitch(snapshots) { snapshots = it }
                    LazyColumn(Modifier.fillMaxWidth()) {
                        if (pack) items(shownGames, key = { "game:" + it.id }) { one ->
                            ChoiceRow(game == one.id, one.id, "") {
                                game = one.id
                                anyway = false
                            }
                        }
                        else {
                            if (places.isEmpty()) item { Text(stringResource(if (project.content == Content.MOD) R.string.java_for_none else R.string.java_no_version), color = MaterialTheme.colorScheme.error) }
                            items(places, key = { "place:" + it.id }) { one ->
                                ChoiceRow(place?.id == one.id, one.title, one.detail, icon = { one.Icon(28) }) {
                                    place = one
                                    anyway = false
                                }
                            }
                        }
                    }
                },
                right = {
                    Text(stringResource(R.string.java_files), style = MaterialTheme.typography.titleSmall, color = AccentText)
                    ChannelChips(channel) { channel = it }
                    if (anyway && target != null && release?.let { target.game !in it.games } == true) Text(stringResource(R.string.install_anyway_warn, target.title), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    ReleaseList(releases, channel, release?.id, Modifier.fillMaxWidth(), empty = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (pack || target != null) Hint(stringResource(R.string.java_files_none, if (pack) game else target?.title.orEmpty()))
                            if (!anyway && !pack && target != null && releases?.getOrNull()?.isEmpty() == true) AreaButton(stringResource(R.string.install_anyway)) { anyway = true }
                        }
                    }) { release = it }
                },
            )
        },
        confirmButton = {
            val there = release?.takeIf { one -> releases?.getOrNull().orEmpty().any { it.id == one.id } && (channel.isEmpty() || one.channel == channel) }
            TextButton(enabled = there != null && !Work.busy && (pack || target != null), onClick = { if (pack) askMusic = true else install(true) }) { Text(stringResource(R.string.registry_install)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A window's content split down the middle. */
@Composable
fun Halves(left: @Composable ColumnScope.() -> Unit, right: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(max = 420.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), content = left)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), content = right)
    }
}

/** Before a Minecraft is downloaded: whether its music comes too. */
@Composable
fun MusicDialog(onDismiss: () -> Unit, onChoose: (Boolean) -> Unit) {
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.music_question)) },
        text = { Text(stringResource(R.string.music_question_desc)) },
        confirmButton = { TextButton(onClick = { onChoose(true) }) { Text(stringResource(R.string.music_with)) } },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                TextButton(onClick = { onChoose(false) }) { Text(stringResource(R.string.music_without)) }
            }
        },
    )
}

/** One of a list to choose from. [more] is shown at the end of the chosen one, inside its border. */
@Composable
fun ChoiceRow(selected: Boolean, title: String, detail: String, icon: (@Composable () -> Unit)? = null, more: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val chosen = selected && more != null
    Row(
        Modifier.fillMaxWidth().clip(shape).then(if (chosen) Modifier.background(Purple.copy(alpha = 0.35f)).border(1.5.dp, preciseAccent(UiPrefs.accent), shape) else Modifier)
            .clickable(onClick = onClick).padding(end = if (chosen) 6.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        icon?.invoke()
        Column(Modifier.weight(1f)) {
            OneLine(title, style = MaterialTheme.typography.bodyMedium)
            if (detail.isNotEmpty()) OneLine(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selected) more?.invoke()
    }
}

/** Resource packs and shaders for the game that is open, in its floating menu. */
@Composable
fun InGameDownloads(settings: com.wanderstest3.pojarush.controls.ControlSettings, onLayout: () -> Unit) {
    var controls by rememberSaveable { mutableStateOf(false) }
    if (controls) return Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AreaButton(stringResource(R.string.ingame_packs)) { controls = false }
        HudCatalog(Modifier.weight(1f)) {
            settings.layout = it
            onLayout()
        }
    }
    val target by produceState<Target?>(null) {
        value = withContext(Dispatchers.IO) { if (PojarushApp.process == "falcon") Target() else if (Games.link is JavaLink) JavaLaunch.last()?.let { Target(java = it) } else Target(rust = HorizonManager.version) }
    }
    val where = target ?: return LoadingRow()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val catalogs = remember(where) { listOf(Content.RESOURCE, Content.SHADER).map { ProjectCatalog(it, rust = where.rust != null, only = where) } }
    val catalog = catalogs[tab]
    val list = rememberLazyListState()
    val context = LocalContext.current
    val work by Work.state.collectAsStateWithLifecycle()
    LaunchedEffect(work) {
        if (work is Work.State.Done) {
            android.widget.Toast.makeText(context, context.getString(R.string.ingame_packs_hint), android.widget.Toast.LENGTH_LONG).show()
            Work.seen()
        }
    }
    LaunchedEffect(tab, catalog.page, catalog.query) { list.scrollToItem(0) }
    catalog.chosen?.let { ProjectDialog(it, catalog) { catalog.chosen = null } }
    catalog.open?.let {
        ModrinthPage(it, catalog)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = columnsFor(maxWidth)
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 60.dp)) {
            item(key = "tabs") {
                PojarushCard {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        catalogs.forEachIndexed { i, c -> FilterChip(selected = tab == i, onClick = { tab = i }, label = { OneLine(stringResource(c.content.title)) }) }
                        FilterChip(selected = false, onClick = { controls = true }, label = { OneLine(stringResource(R.string.nav_controls)) })
                        Text("Minecraft ${where.game}", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleSmall, color = AccentText)
                    }
                    ProjectControls(catalog)
                }
            }
            item(key = "work") { WorkCard() }
            projects(catalog, columns)
            item(key = "hint") { Hint(stringResource(R.string.ingame_packs_hint)) }
        }
        ToTopButton(list, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
    }
}
