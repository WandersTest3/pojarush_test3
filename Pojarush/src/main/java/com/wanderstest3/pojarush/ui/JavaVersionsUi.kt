package com.wanderstest3.pojarush.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.javaedition.Art
import com.wanderstest3.pojarush.javaedition.BlockIcons
import com.wanderstest3.pojarush.javaedition.Installer
import com.wanderstest3.pojarush.javaedition.Loader
import com.wanderstest3.pojarush.javaedition.Loaders
import com.wanderstest3.pojarush.javaedition.Mojang
import com.wanderstest3.pojarush.javaedition.OptiFine
import com.wanderstest3.pojarush.javaedition.Versions
import com.wanderstest3.pojarush.javaedition.Work
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Minecraft's versions to download, as the player filtered them. */
class GameCatalog {
    var games by mutableStateOf<List<Mojang.Game>>(emptyList())
    var pictures by mutableStateOf<Map<String, String>>(emptyMap())
    var kind by mutableStateOf(Mojang.Kind.RELEASE)
    /** Only those made for April's first. */
    var jokes by mutableStateOf(false)
    var query by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var reload by mutableIntStateOf(0)
    var chosen by mutableStateOf<Mojang.Game?>(null)
    /** Only the versions this loader has something for, which are [able] once they were asked for. */
    var loader by mutableStateOf<Loader?>(null)
    var able by mutableStateOf<Set<String>?>(null)
    /** What is written comes first by itself, then the releases that have it. */
    val shown: List<Mojang.Game> get() = query.trim().let { words ->
        val all = able?.let { some -> games.filter { it.id in some } } ?: games
        if (words.isEmpty()) all.filter { if (jokes) Mojang.isJoke(it) else it.kind == kind }
        else all.filter { words in it.id }.sortedBy { if (it.id == words) 0 else if (it.kind == Mojang.Kind.RELEASE) 1 else 2 }
    }
}

@Composable
fun GameCatalogControls(c: GameCatalog) {
    LaunchedEffect(c.reload) {
        c.loading = true
        c.error = null
        runCatching { withContext(Dispatchers.IO) { Mojang.games() } }.onSuccess { c.games = it }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            c.error = it.message ?: it.javaClass.simpleName
        }
        c.loading = false
        c.pictures = withContext(Dispatchers.IO) { Art.of(c.games) }
    }
    LaunchedEffect(c.loader, c.reload) {
        val loader = c.loader
        c.able = null
        if (loader != null) runCatching { withContext(Dispatchers.IO) { Loaders.games(loader) } }.onSuccess { c.able = it }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            c.error = it.message ?: it.javaClass.simpleName
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
        listOf(Mojang.Kind.RELEASE to R.string.java_kind_release, Mojang.Kind.SNAPSHOT to R.string.java_kind_snapshot, Mojang.Kind.OLD to R.string.java_kind_old).forEach { (kind, label) ->
            FilterChip(selected = !c.jokes && c.kind == kind && c.query.isBlank(), onClick = { c.kind = kind; c.jokes = false; c.query = "" }, label = { OneLine(stringResource(label)) })
        }
        FilterChip(selected = c.jokes && c.query.isBlank(), onClick = { c.jokes = true; c.query = "" }, label = { OneLine(stringResource(R.string.java_kind_jokes)) })
        LoaderFilter(c.loader) { c.loader = it }
    }
    SearchField(c.query, Modifier.fillMaxWidth()) { c.query = it }
    c.error?.let {
        Hint(stringResource(R.string.registry_failed, it))
        AreaButton(stringResource(R.string.registry_refresh)) { c.reload++ }
    }
    if (c.loading && c.games.isEmpty() || c.loader != null && c.able == null && c.error == null) LoadingRow()
}

/** The loader a catalog is filtered by, in a chip that opens the list of them. */
@Composable
private fun LoaderFilter(chosen: Loader?, onPick: (Loader?) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    if (picking) PojarushAlert(
        onDismissRequest = { picking = false },
        title = { Text(stringResource(R.string.filter_loader)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(listOf(null) + Loader.entries.filter { it != Loader.VANILLA }) { loader ->
                    ChoiceRow(chosen == loader, loader?.title ?: stringResource(R.string.filter_all), "", icon = { LoaderIcon(loader ?: Loader.VANILLA, 28) }) {
                        picking = false
                        onPick(loader)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
    )
    FilterChip(
        selected = chosen != null, onClick = { picking = true }, label = { OneLine(chosen?.title ?: stringResource(R.string.filter_loader)) },
        leadingIcon = chosen?.let { { LoaderIcon(it, 18) } },
        trailingIcon = { Icon(painterResource(R.drawable.ic_px_chevron_down), contentDescription = null, tint = AccentText, modifier = Modifier.size(12.dp)) },
    )
}

/** The loaders to filter by; a tap on the one that is on turns the filter off. */
@Composable
fun LoaderChips(loaders: List<Loader>, chosen: Loader?, onPick: (Loader?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        loaders.forEach { loader ->
            FilterChip(
                selected = chosen == loader, onClick = { onPick(if (chosen == loader) null else loader) },
                leadingIcon = { LoaderIcon(loader, 18) }, label = { OneLine(loader.title) },
            )
        }
    }
}

@Composable
fun SearchField(query: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    androidx.compose.foundation.text.BasicTextField(
        value = query, onValueChange = onChange, singleLine = true, modifier = modifier.height(38.dp),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(AccentText),
    ) { field ->
        Row(
            Modifier.border(1.dp, MaterialTheme.colorScheme.outline, shape).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(painterResource(R.drawable.ic_px_search), contentDescription = null, tint = AccentText, modifier = Modifier.size(16.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) Text(stringResource(R.string.registry_search), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                field()
            }
            if (query.isNotEmpty()) IconAction(R.drawable.ic_px_close, stringResource(R.string.cancel), size = 26.dp) { onChange("") }
        }
    }
}

@Composable
fun LoadingRow() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BusyIcon()
        Hint(stringResource(R.string.registry_loading))
    }
}

/** The versions with their pictures, in rows. */
fun LazyListScope.gameCatalog(c: GameCatalog, columns: Int) {
    grid(c.shown, columns, { "game:" + it.id }) { game, modifier -> GameCard(game.id, game.day, c.pictures[game.id], modifier) { c.chosen = game } }
}

@Composable
fun GameCard(title: String, detail: String, picture: String?, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val image = rememberPicture(picture, 720)
    Box(modifier.aspectRatio(1.9f).liquidGlass(shape).clip(shape).clickable(onClick = onClick)) {
        if (image != null) Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Purple.copy(alpha = 0.75f), Color(0xFF14101C)))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f))))
        Row(Modifier.align(Alignment.BottomStart).padding(horizontal = 8.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BlockIcon(BlockIcons.of(title), 28, "Minecraft")
            Column {
                OneLine(title, style = MaterialTheme.typography.titleSmall, color = Color.White, fontWeight = FontWeight.Bold)
                Text(detail, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.75f), maxLines = 1)
            }
        }
    }
}

/** What to install [game] with, and under which name. */
@Composable
fun InstallDialog(game: Mojang.Game, wanted: Loader? = null, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val busy = Work.state.collectAsStateWithLifecycle().value is Work.State.Running
    var loader by remember { mutableStateOf(wanted ?: Loader.VANILLA) }
    // The loaders that have something for this version; null while they are asked.
    var there by remember { mutableStateOf<Set<Loader>?>(null) }
    var builds by remember { mutableStateOf<List<Loaders.Build>?>(null) }
    var build by remember { mutableStateOf<Loaders.Build?>(null) }
    var picking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf(false) }
    /** OptiFine's page, for when the launcher doesn't find the file there by itself. */
    var page by remember { mutableStateOf<String?>(null) }
    var looking by remember { mutableStateOf(false) }
    var askMusic by remember { mutableStateOf(false) }
    var music by remember { mutableStateOf(true) }

    LaunchedEffect(game) {
        there = withContext(Dispatchers.IO) {
            coroutineScope {
                Loader.entries.map { l -> async { l.takeIf { runCatching { Loaders.games(l)?.contains(game.id) ?: true }.getOrDefault(true) } } }.awaitAll().filterNotNull().toSet()
            }
        }
    }
    LaunchedEffect(loader) {
        builds = null
        build = null
        error = null
        if (loader == Loader.VANILLA) return@LaunchedEffect
        runCatching { withContext(Dispatchers.IO) { Loaders.builds(loader, game.id) } }.onSuccess { list ->
            builds = list
            build = list.firstOrNull { it.stable } ?: list.firstOrNull()
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            error = it.message ?: it.javaClass.simpleName
        }
    }
    val suggested = if (loader == Loader.VANILLA) game.id else "${game.id} ${loader.title}"
    val chosenName = if (typed) name else suggested

    fun install(number: String, before: () -> Unit = {}) {
        Work.start(context, "Minecraft $chosenName", then = { Versions.refresh(context) }) {
            Work.step(number)
            before()
            val id = Installer.install(context, game.id, loader, number, chosenName, music)
            withContext(Dispatchers.Main) {
                Versions.refresh(context)
                Versions.select(context, id)
                Work.ready = id
            }
        }
        onDismiss()
    }

    fun optifine(file: String) {
        if (OptiFine.downloaded(file).isFile) return install(file)
        looking = true
        scope.launch {
            val link = withContext(Dispatchers.IO) { OptiFine.link(file) }
            looking = false
            if (link == null) page = file else install(file) { OptiFine.fetch(link, OptiFine.downloaded(file)) }
        }
    }

    page?.let { file ->
        OptiFinePage(file, onDismiss = { page = null }) { url, cookies, agent ->
            page = null
            install(file) { OptiFine.fetch(url, OptiFine.downloaded(file), cookies, agent) }
        }
        return
    }
    if (askMusic) {
        MusicDialog(onDismiss = { askMusic = false }) { chosen ->
            askMusic = false
            music = chosen
            val number = build?.version.orEmpty()
            if (loader == Loader.OPTIFINE) optifine(number) else install(number)
        }
        return
    }
    if (picking) {
        PickDialog(stringResource(R.string.java_loader_version, loader.title), builds.orEmpty().map { it.version }, build?.version, onDismiss = { picking = false }) { version ->
            build = builds?.firstOrNull { it.version == version }
            picking = false
        }
        return
    }
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text("Minecraft ${game.id}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Loader.entries.forEach { l ->
                        val able = there?.contains(l) ?: (l == Loader.VANILLA)
                        FilterChip(
                            selected = loader == l, enabled = able, onClick = { loader = l },
                            leadingIcon = { LoaderIcon(l, 20) },
                            label = { OneLine(l.title) },
                        )
                    }
                }
                if (there == null) LoadingRow()
                if (loader != Loader.VANILLA) when {
                    error != null -> Text(stringResource(R.string.registry_failed, error!!), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    builds == null -> LoadingRow()
                    builds!!.isEmpty() -> Hint(stringResource(R.string.java_loader_none, loader.title, game.id))
                    else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.java_loader_version, loader.title), style = MaterialTheme.typography.bodyMedium)
                        AreaButton(build?.version.orEmpty(), Modifier.weight(1f, fill = false)) { picking = true }
                    }
                }
                if (loader != Loader.VANILLA) OutlinedTextField(
                    value = chosenName,
                    onValueChange = {
                        name = it
                        typed = true
                    },
                    singleLine = true,
                    label = { Text(stringResource(R.string.java_name)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && !looking && (loader == Loader.VANILLA || build != null) && chosenName.isNotBlank(), onClick = { askMusic = true }) { Text(stringResource(R.string.registry_install)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** One of a list, which may be long. */
@Composable
fun PickDialog(title: String, options: List<String>, selected: String?, onDismiss: () -> Unit, label: (String) -> String = { it }, top: (@Composable () -> Unit)? = null, onPick: (String) -> Unit) {
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
            top?.invoke()
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(options) { option ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(option) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option == selected, onClick = { onPick(option) })
                        OneLine(label(option))
                    }
                }
            }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** OptiFine's own download page: its author gives the file nowhere else. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OptiFinePage(file: String, onDismiss: () -> Unit, onFile: (url: String, cookies: String, agent: String) -> Unit) {
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text("OptiFine") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Hint(stringResource(R.string.java_optifine_page))
            AndroidView(
                modifier = Modifier.fillMaxWidth().heightIn(min = 260.dp, max = 460.dp).clip(RoundedCornerShape(10.dp)),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        fun take(url: String): Boolean {
                            if (!OptiFine.isFile(url)) return false
                            onFile(url, CookieManager.getInstance().getCookie(url).orEmpty(), settings.userAgentString)
                            return true
                        }
                        webViewClient = object : WebViewClient() {
                            // What the page's advertisements open stays out of the launcher.
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                take(request.url.toString()) || request.url.host?.removePrefix("www.") != "optifine.net"
                        }
                        setDownloadListener { url, _, _, _, _ -> take(url) }
                        loadUrl(OptiFine.page(file))
                    }
                },
                onRelease = { it.destroy() },
            )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
