package com.wanderstest3.pojarush.ui

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.BiasAlignment
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.Pictures
import com.wanderstest3.pojarush.PojarushApp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.music.Lyrics
import com.wanderstest3.pojarush.music.LyricsFinder
import com.wanderstest3.pojarush.music.MusicLibrary
import com.wanderstest3.pojarush.music.MusicPlayer
import com.wanderstest3.pojarush.music.Playlist
import com.wanderstest3.pojarush.music.Repeat
import com.wanderstest3.pojarush.music.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val pictures = android.util.LruCache<String, ImageBitmap>(48)

@Composable
private fun rememberCover(track: Track?, side: Int): ImageBitmap? {
    val file = track?.cover ?: return null
    val key = "${file.path}@$side"
    val picture by produceState(pictures.get(key), key) {
        value = pictures.get(key) ?: withContext(Dispatchers.IO) { runCatching { Pictures.decode(file, side)?.asImageBitmap() }.getOrNull() }?.also { pictures.put(key, it) }
    }
    return picture
}

/** Two colors that are always the same for the same [name]. */
private fun colorsOf(name: String): Pair<Color, Color> {
    val hue = (name.hashCode().toLong() and 0xFFFF).toFloat() % 360f
    return Color.hsv(hue, 0.60f, 0.78f) to Color.hsv((hue + 48f) % 360f, 0.72f, 0.34f)
}

/** A song's picture; one without any gets a few pixels of its own. */
@Composable
private fun Cover(track: Track?, side: Int, modifier: Modifier) {
    val picture = rememberCover(track, side)
    if (picture != null) return Image(picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    val name = track?.id.orEmpty()
    val (one, two) = remember(name) { colorsOf(name) }
    val pixels = remember(name) { java.util.Random(name.hashCode().toLong()).let { r -> List(32) { r.nextFloat() < 0.45f } } }
    Box(
        modifier.drawBehind {
            drawRect(Brush.linearGradient(listOf(one, two)))
            val cell = Size(size.width / 8f, size.height / 8f)
            pixels.forEachIndexed { i, on ->
                if (!on) return@forEachIndexed
                val (x, y) = i % 4 to i / 4
                for (column in listOf(x, 7 - x)) drawRect(Color.White.copy(alpha = 0.13f), Offset(column * cell.width, y * cell.height), cell)
            }
        },
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(R.drawable.ic_px_music), contentDescription = null, tint = Color.White, modifier = Modifier.fillMaxSize(0.42f)) }
}

private fun clock(ms: Long): String = (ms / 1000).coerceAtLeast(0).let { s -> if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

/** The music player, in the launcher and in the floating menu of a game: what plays on the left, and the songs, the
 * playlists and the sound on the right. */
@Composable
fun MusicPage() {
    val context = LocalContext.current
    val player = remember { MusicPlayer.of(context) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { MusicLibrary.load(context) }
        player.refresh()
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val left = (maxWidth * 0.36f).coerceIn(180.dp, 290.dp)
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NowPlaying(player, Modifier.width(left).fillMaxHeight())
            Library(player, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun NowPlaying(player: MusicPlayer, modifier: Modifier) {
    val track = player.track
    val picture = rememberCover(track, 640)
    val tint = remember(track?.id, picture) { picture?.let { Color(Bitmap.createScaledBitmap(it.asAndroidBitmap(), 1, 1, true).getPixel(0, 0)) } ?: colorsOf(track?.id.orEmpty()).first }
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.liquidGlass(shape).clip(shape).background(Brush.verticalGradient(listOf(tint.copy(alpha = 0.50f), Color.Transparent))).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Cover(track, 640, Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(14.dp)))
        }
        OneLine(track?.title ?: stringResource(R.string.music_empty), Modifier.padding(top = 4.dp), MaterialTheme.typography.titleSmall, Color.White, FontWeight.Bold)
        if (!track?.artist.isNullOrEmpty()) OneLine(track!!.artist, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.75f))
        Progress(player)
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            // As large as there is room for, so that the middle one is always in the middle.
            val side = ((maxWidth - 60.dp) / 4).coerceIn(24.dp, 40.dp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Tap(R.drawable.ic_px_shuffle, stringResource(R.string.music_shuffle), on = player.shuffle, size = side) { player.changeShuffle() }
                Tap(R.drawable.ic_px_previous, stringResource(R.string.music_previous), size = side, tint = Color.White) { player.previous() }
                val icon = pixels(22.dp)
                val room = LocalDensity.current.run { 11.dp.roundToPx().toDp() }
                Box(
                    Modifier.clip(CircleShape).background(Strong).clickable(enabled = track != null) { player.toggle() }.padding(room),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(if (player.playing) R.drawable.ic_px_pause else R.drawable.ic_px_play), tint = Color.White, modifier = Modifier.size(icon),
                        contentDescription = stringResource(if (player.playing) R.string.music_pause else R.string.music_play),
                    )
                }
                Tap(R.drawable.ic_px_next, stringResource(R.string.music_next), size = side, tint = Color.White) { player.next() }
                val one = player.repeat == Repeat.ONE
                Tap(if (one) R.drawable.ic_px_repeat_one else R.drawable.ic_px_repeat, stringResource(if (one) R.string.music_repeat_one else R.string.music_repeat), on = player.repeat != Repeat.OFF, size = side) { player.changeRepeat() }
            }
        }
    }
}

/** About [size], so that each of an icon's 16 pixels takes whole ones of the screen: any other size draws one side of it thicker. */
@Composable
private fun pixels(size: Dp): Dp = LocalDensity.current.run { (maxOf(1, (size.toPx() / 16f).roundToInt()) * 16).toDp() }

/** An icon to press; [on] says that what it does is active. */
@Composable
private fun Tap(icon: Int, label: String, on: Boolean = true, size: Dp = 34.dp, tint: Color = if (on) AccentText else Color.White.copy(alpha = 0.45f), onClick: () -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = label, tint = tint, modifier = Modifier.size(pixels(size * 0.55f)))
    }
}

@Composable
private fun Progress(player: MusicPlayer) {
    val track = player.track
    val length = track?.length ?: 0L
    var position by remember(track?.id) { mutableLongStateOf(player.position) }
    var dragged by remember(track?.id) { mutableStateOf<Float?>(null) }
    LaunchedEffect(track?.id, player.playing) {
        do {
            position = player.position
            delay(500)
        } while (player.playing)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val shown = dragged?.let { (it * length).toLong() } ?: position.coerceAtMost(maxOf(length, 0L))
        Text(clock(shown), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.75f))
        ThinSlider(
            value = if (length > 0) shown.toFloat() / length else 0f, onValueChange = { dragged = it },
            onValueChangeFinished = {
                dragged?.let {
                    position = (it * length).toLong()
                    player.seek(position)
                }
                dragged = null
            },
            range = 0f..1f, modifier = Modifier.weight(1f), marks = emptyList(),
        )
        Text(clock(length), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.75f))
    }
}

private enum class Tab(val label: Int) { Songs(R.string.music_songs), Playlists(R.string.music_playlists), Words(R.string.music_words), Sound(R.string.music_sound) }

/** The songs whose heart was touched, as the playlist they are. */
@Composable
private fun favorites() = Playlist(MusicLibrary.FAVORITES, stringResource(R.string.music_favorites), MusicLibrary.favorites)

@Composable
private fun Library(player: MusicPlayer, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(Tab.Songs) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val failed = stringResource(R.string.menu_music_failed, "%s")
    /** Changes the library out of the main thread, and tells what went wrong. */
    fun change(what: () -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { runCatching(what) }.onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
            player.refresh()
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> change { uris.forEach { MusicLibrary.add(context, it) } } }
    val loved = favorites()
    val list = (if (open == loved.id) loved else MusicLibrary.playlists.firstOrNull { it.id == open }).takeIf { tab == Tab.Playlists }
    if (list != null) BackHandler { open = null }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tab.entries.forEach { one ->
                    FilterChip(selected = tab == one, onClick = {
                        if (tab == one) open = null
                        tab = one
                    }, label = { OneLine(stringResource(one.label)) })
                }
            }
            // An open playlist has its own, for the songs that are here already.
            if (list == null) IconAction(R.drawable.ic_px_add, stringResource(R.string.music_add), size = 34.dp) { picker.launch(arrayOf("audio/*")) }
        }
        when (tab) {
            Tab.Songs -> Songs(player, "", ::change) { picker.launch(arrayOf("audio/*")) }
            Tab.Playlists -> if (list == null) Playlists(::change) { open = it } else PlaylistPage(player, list, ::change) { open = null }
            Tab.Words -> WordsPage(player)
            Tab.Sound -> SoundPage(player)
        }
    }
}

@Composable
private fun Songs(player: MusicPlayer, source: String, change: (() -> Unit) -> Unit, onAdd: (() -> Unit)? = null) {
    var query by rememberSaveable(source) { mutableStateOf("") }
    val all = MusicLibrary.of(source)
    if (all.isEmpty()) return Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
        Icon(painterResource(if (source.isEmpty()) R.drawable.ic_px_music else R.drawable.ic_px_heart), contentDescription = null, tint = AccentText, modifier = Modifier.size(44.dp))
        Text(stringResource(R.string.music_empty), style = MaterialTheme.typography.titleSmall)
        if (onAdd != null) {
            Hint(stringResource(R.string.music_empty_desc))
            AreaButton(stringResource(R.string.music_add), onClick = onAdd)
        }
    }
    val shown = query.trim().let { words -> if (words.isEmpty()) all else all.filter { words.lowercase() in "${it.title} ${it.artist} ${it.album}".lowercase() } }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        if (all.size > 6) item(key = "search") { SearchField(query, Modifier.fillMaxWidth().padding(bottom = 6.dp)) { query = it } }
        items(shown, key = { it.id }) { Song(player, it, source, null, change) }
    }
}

@Composable
private fun Song(player: MusicPlayer, track: Track, source: String, list: Playlist?, change: (() -> Unit) -> Unit) {
    val current = player.track?.id == track.id
    val shape = RoundedCornerShape(12.dp)
    val loved = track.id in MusicLibrary.favorites
    var menu by remember { mutableStateOf(false) }
    if (menu) SongMenu(track, list, change) { menu = false }
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (current) Purple.copy(alpha = 0.40f) else Color.Transparent).clickable { player.play(track, source) }.padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Cover(track, 128, Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)))
        Column(Modifier.weight(1f)) {
            OneLine(track.title, style = MaterialTheme.typography.bodyMedium, color = if (current) AccentText else Color.Unspecified, fontWeight = if (current) FontWeight.Bold else null)
            val detail = listOf(track.artist, track.album).filter { it.isNotEmpty() }.joinToString(" · ")
            if (detail.isNotEmpty()) OneLine(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (track.length > 0) Text(clock(track.length), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Tap(if (loved) R.drawable.ic_px_heart_full else R.drawable.ic_px_heart, stringResource(R.string.music_favorites), on = loved) { change { MusicLibrary.favorite(track, !loved) } }
        Tap(R.drawable.ic_px_more, stringResource(R.string.controls_details), tint = MaterialTheme.colorScheme.onSurfaceVariant) { menu = true }
    }
}

@Composable
private fun MenuRow(icon: Int, label: String, color: Color = Color.Unspecified, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = if (color == Color.Unspecified) AccentText else color, modifier = Modifier.size(18.dp))
        OneLine(label, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

/** What can be done with a song; [list] is the playlist it was touched in. */
@Composable
private fun SongMenu(track: Track, list: Playlist?, change: (() -> Unit) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var page by remember { mutableStateOf("") }
    fun done(what: () -> Unit) {
        change(what)
        onDismiss()
    }
    val picture = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> if (uri != null) done { MusicLibrary.cover(context, track, uri) } }
    when (page) {
        "delete" -> DeleteDialog(track.title, onDismiss) { done { MusicLibrary.delete(track) } }
        "edit" -> {
            var title by remember { mutableStateOf(track.title) }
            var artist by remember { mutableStateOf(track.artist) }
            PojarushAlert(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.music_edit)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.java_name)) })
                        OutlinedTextField(artist, { artist = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.music_artist)) })
                    }
                },
                confirmButton = { TextButton(enabled = title.isNotBlank(), onClick = { done { MusicLibrary.rename(track, title, artist) } }) { Text(stringResource(R.string.ok)) } },
                dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
            )
        }
        "new" -> NameDialog(stringResource(R.string.music_new_playlist), "", stringResource(R.string.ok), onDismiss) { done { MusicLibrary.create(it, listOf(track.id)) } }
        "add" -> PojarushAlert(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.music_add_to)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    item { MenuRow(R.drawable.ic_px_add, stringResource(R.string.music_new_playlist)) { page = "new" } }
                    items(MusicLibrary.playlists, key = { it.id }) { one ->
                        val there = track.id in one.tracks
                        CheckRow(there, one.name, stringResource(R.string.music_count, one.tracks.size)) { change { MusicLibrary.update(one.copy(tracks = if (there) one.tracks - track.id else one.tracks + track.id)) } }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
        )
        else -> PojarushAlert(
            onDismissRequest = onDismiss,
            title = { OneLine(track.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MenuRow(R.drawable.ic_px_playlist, stringResource(R.string.music_add_to)) { page = "add" }
                    if (list != null) {
                        val at = list.tracks.indexOf(track.id)
                        fun move(by: Int) = change { MusicLibrary.update(list.copy(tracks = (list.tracks - track.id).toMutableList().apply { add(at + by, track.id) })) }
                        if (at > 0) MenuRow(R.drawable.ic_px_chevron_up, stringResource(R.string.music_up)) { move(-1) }
                        if (at < list.tracks.lastIndex) MenuRow(R.drawable.ic_px_chevron_down, stringResource(R.string.music_down)) { move(1) }
                        MenuRow(R.drawable.ic_px_close, stringResource(R.string.music_remove)) { done { MusicLibrary.update(list.copy(tracks = list.tracks - track.id)) } }
                    }
                    MenuRow(R.drawable.ic_px_image, stringResource(R.string.music_cover)) { picture.launch(arrayOf("image/*")) }
                    MenuRow(R.drawable.ic_px_edit, stringResource(R.string.music_edit)) { page = "edit" }
                    MenuRow(R.drawable.ic_px_trash, stringResource(R.string.controls_delete), MaterialTheme.colorScheme.error) { page = "delete" }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** A playlist's picture: those of its first songs. */
@Composable
private fun PlaylistCover(list: Playlist, modifier: Modifier) {
    val songs = MusicLibrary.of(list.id)
    if (songs.size < 4) Cover(songs.firstOrNull(), 256, modifier)
    else Column(modifier) {
        songs.take(4).chunked(2).forEach { two -> Row(Modifier.weight(1f)) { two.forEach { Cover(it, 256, Modifier.weight(1f).fillMaxHeight()) } } }
    }
}

@Composable
private fun Playlists(change: (() -> Unit) -> Unit, onOpen: (String) -> Unit) {
    val loved = favorites()
    var naming by remember { mutableStateOf(false) }
    if (naming) NameDialog(stringResource(R.string.music_new_playlist), "", stringResource(R.string.ok), onDismiss = { naming = false }) { name ->
        naming = false
        change { MusicLibrary.create(name) }
    }
    val shape = RoundedCornerShape(14.dp)
    LazyVerticalGrid(GridCells.Adaptive(118.dp), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        item(key = "new") {
            Column(Modifier.liquidGlass(shape).clip(shape).clickable { naming = true }.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_px_add), contentDescription = null, tint = AccentText, modifier = Modifier.fillMaxSize(0.4f)) }
                OneLine(stringResource(R.string.music_new_playlist), style = MaterialTheme.typography.labelLarge)
                OneLine("", style = MaterialTheme.typography.labelSmall)
            }
        }
        items(listOf(loved) + MusicLibrary.playlists, key = { it.id }) { list ->
            Column(Modifier.liquidGlass(shape).clip(shape).clickable { onOpen(list.id) }.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PlaylistCover(list, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)))
                OneLine(list.name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                OneLine(stringResource(R.string.music_count, list.tracks.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PlaylistPage(player: MusicPlayer, list: Playlist, change: (() -> Unit) -> Unit, onBack: () -> Unit) {
    var window by remember { mutableStateOf("") }
    when (window) {
        "name" -> NameDialog(stringResource(R.string.java_rename), list.name, stringResource(R.string.ok), onDismiss = { window = "" }) { name ->
            window = ""
            change { MusicLibrary.update(list.copy(name = name)) }
        }
        "delete" -> DeleteDialog(list.name, onDismiss = { window = "" }) {
            window = ""
            change { MusicLibrary.remove(list) }
        }
        "songs" -> {
            val chosen = remember { mutableStateListOf<String>().apply { addAll(list.tracks) } }
            PojarushAlert(
                onDismissRequest = { window = "" },
                title = { Text(stringResource(R.string.music_add_songs)) },
                text = {
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        if (MusicLibrary.tracks.isEmpty()) item { Hint(stringResource(R.string.music_empty_desc)) }
                        items(MusicLibrary.tracks, key = { it.id }) { track -> CheckRow(track.id in chosen, track.title, track.artist) { if (it) chosen += track.id else chosen -= track.id } }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        window = ""
                        change { MusicLibrary.update(list.copy(tracks = chosen.toList())) }
                    }) { Text(stringResource(R.string.ok)) }
                },
                dismissButton = { TextButton(onClick = { window = "" }) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconAction(R.drawable.ic_px_chevron_left, stringResource(R.string.donation_back), size = 32.dp, onClick = onBack)
            PlaylistCover(list, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
            Column(Modifier.weight(1f)) {
                OneLine(list.name, style = MaterialTheme.typography.titleSmall, color = AccentText, fontWeight = FontWeight.Bold)
                OneLine(stringResource(R.string.music_count, list.tracks.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (list.tracks.isNotEmpty()) IconAction(R.drawable.ic_px_play, stringResource(R.string.music_play), size = 32.dp) { player.playAll(list.id) }
            IconAction(R.drawable.ic_px_add, stringResource(R.string.music_add_songs), size = 32.dp) { window = "songs" }
            // The favorites are always there, by their name.
            if (list.id != MusicLibrary.FAVORITES) {
                IconAction(R.drawable.ic_px_edit, stringResource(R.string.java_rename), size = 32.dp) { window = "name" }
                IconAction(R.drawable.ic_px_trash, stringResource(R.string.controls_delete), size = 32.dp) { window = "delete" }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            itemsIndexed(MusicLibrary.of(list.id), key = { _, track -> track.id }) { _, track -> Song(player, track, list.id, list, change) }
        }
    }
}

/** The words of what plays: the line being sung is lit and stays in the middle, and one touched plays from there. */
@Composable
private fun WordsPage(player: MusicPlayer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { ControlSettings(player.app) }
    val track = player.track
    var online by remember { mutableStateOf(settings.musicWordsOnline) }
    var changes by remember { mutableIntStateOf(0) }
    var looking by remember(track?.id) { mutableStateOf(true) }
    var words by remember(track?.id) { mutableStateOf<Lyrics?>(null) }
    LaunchedEffect(track?.id, online, changes) {
        looking = true
        words = track?.let { withContext(Dispatchers.IO) { runCatching { LyricsFinder.find(it, online) }.getOrNull() } }
        looking = false
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null && track != null) scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.toString(Charsets.UTF_8).orEmpty()
                    LyricsFinder.keep(track, requireNotNull(Lyrics.parse(text.take(200_000))).let { text })
                }
            }.onFailure { Toast.makeText(context, R.string.music_words_bad, Toast.LENGTH_LONG).show() }
            changes++
        }
    }
    val found = words
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (found != null) Words(player, found)
            else if (looking && track != null) Hint(stringResource(R.string.music_words_looking))
            else Hint(stringResource(if (track == null) R.string.music_empty else R.string.music_words_none))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) {
                SettingSwitch(stringResource(R.string.music_words_online, "lrclib.net"), online) {
                    online = it
                    settings.musicWordsOnline = it
                }
            }
            if (track != null) IconAction(R.drawable.ic_px_add, stringResource(R.string.music_words_add), size = 32.dp) { picker.launch(arrayOf("*/*")) }
        }
    }
}

@Composable
private fun Words(player: MusicPlayer, words: Lyrics) {
    val list = rememberLazyListState()
    var line by remember(words) { mutableIntStateOf(-1) }
    LaunchedEffect(words, player.playing) {
        do {
            line = words.current(player.position + 150)
            delay(120)
        } while (words.timed)
    }
    LaunchedEffect(line) {
        if (line < 0 || list.isScrollInProgress) return@LaunchedEffect
        list.animateScrollToItem(line, -list.layoutInfo.viewportSize.height / 3)
    }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(top = 12.dp, bottom = 140.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(words.lines) { i, one ->
            // What is sung is lit and a little larger, what was sung stays brighter than what comes.
            val light by animateColorAsState(if (!words.timed) Color.White.copy(alpha = 0.90f) else if (i == line) Color.White else if (i < line) Color.White.copy(alpha = 0.60f) else Color.White.copy(alpha = 0.32f), label = "line")
            val size by animateFloatAsState(if (i == line) 1f else 0.90f, label = "line")
            Text(
                one.text.ifEmpty { "♪" },
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = one.at >= 0) {
                    line = i
                    player.playFrom(one.at)
                }.padding(horizontal = 8.dp, vertical = 5.dp).graphicsLayer {
                    scaleX = size
                    scaleY = size
                    transformOrigin = TransformOrigin(0f, 0.5f)
                },
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = light,
            )
        }
    }
}

/** How strong [effect] is. */
@Composable
private fun strength(effect: Int) = stringResource(R.string.music_strength, stringResource(effect))

/** Whether the game tells what song comes on, how large and where, with a small screen that shows it. */
@Composable
private fun SongTitleSettings(player: MusicPlayer, settings: ControlSettings) {
    var on by remember { mutableStateOf(settings.musicTitle) }
    var size by remember { mutableFloatStateOf(settings.musicTitleSize) }
    var x by remember { mutableFloatStateOf(settings.musicTitleX) }
    var y by remember { mutableFloatStateOf(settings.musicTitleY) }
    val percent = { v: Float -> "${Math.round(v * 100)}%" }
    SettingSwitch(stringResource(R.string.music_title), on) {
        on = it
        settings.musicTitle = it
    }
    if (!on) return
    Box(Modifier.fillMaxWidth().widthIn(max = 420.dp).aspectRatio(2.1f).clip(RoundedCornerShape(10.dp)).background(Brush.verticalGradient(listOf(Color(0xFF6FA8E0), Color(0xFF4E8A4A))))) {
        SongPill(player.track, size * 0.55f, Modifier.align(BiasAlignment(x * 2f - 1f, y * 2f - 1f)).padding(4.dp))
    }
    SettingSlider(stringResource(R.string.editor_size), size, 0.50f..2.00f, 0.05f, percent, default = 1f) {
        size = it
        settings.musicTitleSize = it
    }
    SettingSlider(stringResource(R.string.music_title_x), x, 0f..1f, 0.05f, percent, default = 0.50f) {
        x = it
        settings.musicTitleX = it
    }
    SettingSlider(stringResource(R.string.music_title_y), y, 0f..1f, 0.05f, percent, default = 0.15f) {
        y = it
        settings.musicTitleY = it
    }
}

/** A song's picture and, to the right of it, its name. */
@Composable
private fun SongPill(track: Track?, size: Float, modifier: Modifier) {
    val shape = RoundedCornerShape((10 * size).dp)
    Row(
        modifier.clip(shape).background(Color.Black.copy(alpha = 0.62f)).border(1.dp, UiPrefs.accent.copy(alpha = 0.80f), shape).padding((5 * size).dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((8 * size).dp),
    ) {
        Cover(track, 128, Modifier.size((34 * size).dp).clip(RoundedCornerShape((6 * size).dp)))
        Column(Modifier.widthIn(max = (230 * size).dp).padding(end = (6 * size).dp)) {
            val title = MaterialTheme.typography.labelLarge
            val artist = MaterialTheme.typography.labelSmall
            OneLine(track?.title ?: stringResource(R.string.nav_music), style = title.copy(fontSize = title.fontSize * size, lineHeight = title.lineHeight * size), color = Color.White, fontWeight = FontWeight.Bold)
            if (!track?.artist.isNullOrEmpty()) OneLine(track!!.artist, style = artist.copy(fontSize = artist.fontSize * size, lineHeight = artist.lineHeight * size), color = Color.White.copy(alpha = 0.75f))
        }
    }
}

/** Over the game: what song just came on, for a few seconds. */
@Composable
fun SongTitle(settings: ControlSettings) {
    val context = LocalContext.current
    val player = remember { MusicPlayer.of(context) }
    var shown by remember { mutableStateOf<Track?>(null) }
    var seen by remember { mutableStateOf(false) }
    val last = remember { arrayOfNulls<String>(1) }
    val now = player.track
    LaunchedEffect(now?.id) {
        val before = last[0]
        last[0] = now?.id
        // The one that was already playing when the game opened isn't news.
        if (now == null || before == null || before == now.id || !player.playing || !settings.musicTitle) return@LaunchedEffect
        shown = now
        seen = true
        delay(4500)
        seen = false
    }
    Box(Modifier.fillMaxSize().padding(8.dp)) {
        AnimatedVisibility(seen, Modifier.align(BiasAlignment(settings.musicTitleX * 2f - 1f, settings.musicTitleY * 2f - 1f)), enter = fadeIn() + slideInVertically { -it }, exit = fadeOut() + slideOutVertically { -it }) {
            SongPill(shown, settings.musicTitleSize, Modifier)
        }
    }
}

@Composable
private fun SoundPage(player: MusicPlayer) {
    val settings = remember { ControlSettings(player.app) }
    var muffled by remember { mutableStateOf(settings.musicMuffled) }
    var bass by remember { mutableStateOf(settings.musicBassOn) }
    var reverb by remember { mutableStateOf(settings.musicReverbOn) }
    val percent = { v: Float -> "${Math.round(v * 100)}%" }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PojarushCard {
            SettingSwitch(stringResource(R.string.music_muffled), muffled) {
                muffled = it
                settings.musicMuffled = it
                player.applyEffects()
            }
            if (muffled) SettingSlider(strength(R.string.music_muffled), settings.musicMuffle, 0.10f..1.00f, 0.05f, percent, default = 0.40f) {
                settings.musicMuffle = it
                player.applyEffects()
            }
            SettingSwitch(stringResource(R.string.music_bass), bass) {
                bass = it
                settings.musicBassOn = it
                player.applyEffects()
            }
            if (bass) SettingSlider(strength(R.string.music_bass), settings.musicBass, 0.10f..1.00f, 0.05f, percent, default = 0.80f) {
                settings.musicBass = it
                player.applyEffects()
            }
            SettingSwitch(stringResource(R.string.music_reverb), reverb) {
                reverb = it
                settings.musicReverbOn = it
                player.applyEffects()
            }
            if (reverb) SettingSlider(strength(R.string.music_reverb), settings.musicReverb, 0.10f..1.00f, 0.05f, percent, default = 0.60f) {
                settings.musicReverb = it
                player.applyEffects()
            }
            SettingSlider(stringResource(R.string.music_speed), settings.musicSpeed, 0.80f..1.20f, 0.05f, { "%.2fx".format(it) }, default = 1.00f) {
                settings.musicSpeed = it
                player.applyEffects()
            }
        }
        PojarushCard {
            SettingSlider(stringResource(R.string.menu_music_volume), player.volume, 0f..1f, 0.05f, percent, default = if (PojarushApp.inGame) 0.60f else 0.80f) { player.volume = it }
            if (!PojarushApp.inGame) SettingSlider(stringResource(R.string.game_music_volume), settings.gameMusicVolume, 0f..1f, 0.05f, percent, default = 0.60f) { settings.gameMusicVolume = it }
            SettingSwitch(stringResource(R.string.music_behind), settings.musicBehind) { settings.musicBehind = it }
        }
        PojarushCard { SongTitleSettings(player, settings) }
    }
}
