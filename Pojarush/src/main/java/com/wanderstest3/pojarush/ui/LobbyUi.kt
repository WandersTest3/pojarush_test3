package com.wanderstest3.pojarush.ui

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.LauncherId
import com.wanderstest3.pojarush.Profile
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.SkinData
import com.wanderstest3.pojarush.Skins
import com.wanderstest3.pojarush.multiplayer.Friends
import com.wanderstest3.pojarush.multiplayer.Member
import com.wanderstest3.pojarush.multiplayer.Terracotta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Who was seen coming into the lobby already: nobody comes in twice. */
private val arrived = mutableStateListOf<String>()

/** Where somebody of the lobby stands: [x] of its width, and how many steps back. */
internal data class Standing(val x: Float, val back: Int)

/** The first two are in front, one on each side, and all others behind, between them: three in the first row and four in the next ones. */
internal fun standing(index: Int, count: Int): Standing {
    if (index == 0) return Standing(0.31f, 0)
    if (index == 1) return Standing(0.69f, 0)
    var left = index - 2
    var behind = count - 2
    var row = 1
    while (true) {
        val most = if (row == 1) 3 else 4
        if (left < most) {
            val here = minOf(most, behind)
            val spread = if (row == 1) 0.13f else 0.15f
            return Standing(0.5f + (left - (here - 1) / 2f) * spread, row)
        }
        left -= most
        behind -= most
        row++
    }
}

/** The players of the lobby on the home page, this one first. */
@Composable
fun LobbyStage(profile: Profile?, state: Friends.State, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val mine = remember { LauncherId.hash(LauncherId.get(context)).take(32) }
    val members = state.members.sortedBy { if (it.id == mine) 0 else 1 }.ifEmpty { listOfNotNull(profile?.let { Member(mine, it.name, "pojarush") }) }
    LaunchedEffect(members) { arrived.retainAll(members.map { it.id }) }
    BoxWithConstraints(modifier) {
        val wide = maxWidth
        val tall = maxHeight
        members.forEachIndexed { i, member ->
            key(member.id) {
                val place = standing(i, members.size)
                val x by animateFloatAsState(place.x, tween(450), label = "x")
                val step by animateFloatAsState(place.back.toFloat(), tween(450), label = "back")
                val height = tall * 0.95f * (1f - 0.20f * step).coerceAtLeast(0.3f)
                val width = height * 0.80f
                Box(Modifier.zIndex(-place.back.toFloat()).offset(wide * x - width / 2, tall - height - tall * 0.055f * step).size(width, height)) {
                    if (i == 0) {
                        HomeSkin(profile, Modifier.fillMaxSize())
                        if (!Openings.waiting) Name(member, height)
                    } else Guest(member, height, place.back, if (x > 0.52f) 25f else if (x < 0.48f) -25f else 0f)
                }
            }
        }
        if (members.size == 1 && state.kind == Friends.Kind.HOSTING) Text(
            stringResource(R.string.lobby_waiting), Modifier.align(Alignment.Center).offset(x = wide * 0.19f),
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.Guest(member: Member, height: Dp, back: Int, facing: Float) {
    val data = rememberLook(member)
    val come = member.id in arrived
    val opening = member.opening.takeIf { it == Openings.CAVE || it == Openings.MLG }
    if (data?.skin == null) {
        if (data != null) LaunchedEffect(Unit) { arrived += member.id }
    } else if (!come && opening != null) {
        PlayerOpening(data, Modifier.fillMaxSize(), opening) { if (member.id !in arrived) arrived += member.id }
        return
    } else {
        LaunchedEffect(Unit) { if (member.id !in arrived) arrived += member.id }
        val seen by animateFloatAsState(if (come) 1f else 0f, tween(220), label = "seen")
        SkinViewer(
            data, Modifier.fillMaxSize().alpha(seen), crouches = true, spin = false, startAngle = if (opening != null) OpeningScene.LOOKS else facing, restAngle = facing,
            smooth = back == 0, pixels = if (back == 0) 6 else 4, light = 1f - 0.14f * back.coerceAtMost(3),
        )
    }
    Name(member, height)
}

/** The name over the head, as in the game: with the icon of the launcher before it. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.Name(member: Member, height: Dp) {
    val icon = rememberIcon(member.launcher)
    Column(Modifier.align(Alignment.TopCenter).offset(y = height * 0.075f - 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 5.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) Image(icon, contentDescription = member.launcher, Modifier.size(14.dp), filterQuality = if (member.launcher == "pojarush") FilterQuality.None else FilterQuality.Medium)
            OneLine(member.name, style = MaterialTheme.typography.labelLarge, color = Color.White)
            if (member.playing) Box(Modifier.size(7.dp).background(Color(0xFF58D68D)))
        }
    }
}

@Composable
private fun rememberIcon(launcher: String): ImageBitmap? {
    val context = LocalContext.current
    return remember(launcher) { if (launcher.isEmpty()) null else runCatching { context.assets.open("java/players/$launcher.png").use { BitmapFactory.decodeStream(it)!!.asImageBitmap() } }.getOrNull() }
}

@Composable
private fun rememberLook(member: Member): SkinData? {
    val look by produceState<SkinData?>(null, member.skin, member.cape, member.slim) {
        value = withContext(Dispatchers.IO) {
            fun picture(hash: String) = if (hash.isEmpty()) null else Friends.textures.get(hash)?.let { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inScaled = false }) }
            val skin = picture(member.skin)
            SkinData(skin ?: Skins.defaultSkin(member.slim), picture(member.cape), member.slim)
        }
    }
    return look
}

/** What the lobby is at, beside Play: its code, to send to friends, and the way out. */
@Composable
fun LobbyBar(state: Friends.State, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    val leader = state.members.firstOrNull { it.host }?.name.orEmpty()
    val (title, text) = when (state.kind) {
        Friends.Kind.HOSTING -> state.room to if (state.world.open) listOf(stringResource(R.string.lobby_world_open), state.world.game).filter { it.isNotEmpty() }.joinToString(" · ") else stringResource(R.string.lobby_open_hint)
        Friends.Kind.JOINED -> stringResource(R.string.multiplayer_joined) to
            if (state.world.open) listOf(stringResource(R.string.lobby_go_in), state.world.game).filter { it.isNotEmpty() }.joinToString(" · ") else stringResource(R.string.lobby_wait_world, leader)
        Friends.Kind.DOWNLOADING -> stringResource(R.string.lobby_title) to stringResource(R.string.multiplayer_downloading, (state.part * 100).toInt())
        else -> stringResource(R.string.lobby_title) to stringResource(R.string.multiplayer_connecting)
    }
    Row(
        modifier.height(46.dp).liquidGlass(shape).clip(shape).clickable(onClick = onOpen).padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            OneLine(title, style = MaterialTheme.typography.titleSmall, color = AccentText, fontWeight = FontWeight.Bold)
            OneLine(text, style = MaterialTheme.typography.bodySmall)
        }
        if (state.kind == Friends.Kind.HOSTING) IconAction(R.drawable.ic_px_copy, stringResource(R.string.multiplayer_copy), size = 30.dp) { copy(context, state.room) }
        IconAction(R.drawable.ic_px_close, stringResource(R.string.multiplayer_leave), size = 30.dp, tint = Color(0xFFFF5252)) { Friends.leave(context) }
    }
}

/** Makes a lobby or goes into one, from the home page. */
@Composable
fun FriendsDialog(onDismiss: () -> Unit) {
    val state by Friends.state.collectAsStateWithLifecycle()
    val began = remember { state.on }
    // The lobby is seen on the page behind.
    LaunchedEffect(state.on) { if (state.on && !began) onDismiss() }
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lobby_title)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { MultiplayerPage() } },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.donation_close)) } },
    )
}

/** Says why a lobby ended that nobody left. */
@Composable
fun FriendsHost() {
    val context = LocalContext.current
    val state by Friends.state.collectAsStateWithLifecycle()
    val failed = stringResource(R.string.multiplayer_failed, state.reason)
    LaunchedEffect(state.kind) {
        if (state.kind != Friends.Kind.FAILED) return@LaunchedEffect
        Toast.makeText(context, failed, Toast.LENGTH_LONG).show()
        Friends.forget()
    }
}
