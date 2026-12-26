package com.wanderstest3.pojarush.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wanderstest3.pojarush.GithubAccount
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlLayouts
import com.wanderstest3.pojarush.controls.ControlSettings
import com.wanderstest3.pojarush.controls.HudPicture
import com.wanderstest3.pojarush.controls.HudSite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class HudWindow { GET, MINE, POST }

private fun openPage(context: Context, address: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) }
}

/** The mods site's HUDs, from the controls page: those to download, and the player's own to post. */
@Composable
fun HudSiteCard(settings: ControlSettings, onLayouts: () -> Unit) {
    val context = LocalContext.current
    var window by rememberSaveable { mutableStateOf<HudWindow?>(null) }
    // The HUD being updated, with the layout chosen now.
    var updating by remember { mutableStateOf<HudSite.Hud?>(null) }
    val asked by HudSite.toPost.collectAsStateWithLifecycle()
    LaunchedEffect(asked) {
        if (asked == null) return@LaunchedEffect
        HudSite.toPost.value = null
        updating = null
        window = HudWindow.POST
    }
    when (window) {
        HudWindow.GET -> HudCatalogDialog(onDismiss = { window = null }) { id ->
            settings.layout = id
            onLayouts()
        }
        HudWindow.MINE -> MyHudsDialog(onDismiss = { window = null }, onPost = {
            updating = null
            window = HudWindow.POST
        }) {
            updating = it
            window = HudWindow.POST
        }
        HudWindow.POST -> HudPostDialog(settings, updating) {
            updating = null
            window = null
        }
        null -> {}
    }
    PojarushCard {
        CardTitle(stringResource(R.string.hud_site_title))
        Hint(stringResource(R.string.hud_site_body))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AreaButton(stringResource(R.string.hud_site_download)) { window = HudWindow.GET }
            AreaButton(stringResource(R.string.hud_site_post)) {
                updating = null
                window = HudWindow.POST
            }
            AreaButton(stringResource(R.string.hud_site_mine)) { window = HudWindow.MINE }
        }
        if (window != HudWindow.POST) HudSending()
    }
}

/** What is being sent to the site, and how it ended. */
@Composable
private fun HudSending() {
    val context = LocalContext.current
    val state by HudSite.state.collectAsStateWithLifecycle()
    when (val s = state) {
        HudSite.State.Idle -> {}
        is HudSite.State.Running -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val words = when (s.step) {
                HudSite.Step.PREPARE -> R.string.hud_step_prepare
                HudSite.Step.SEND -> R.string.hud_step_send
                HudSite.Step.CHECK -> R.string.hud_step_check
                HudSite.Step.LIVE -> R.string.hud_step_live
            }
            Text("${s.name}: ${stringResource(words)}", style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(progress = { (s.step.ordinal + 0.5f) / HudSite.Step.entries.size }, modifier = Modifier.fillMaxWidth())
        }
        is HudSite.State.Done -> Ended(stringResource(if (s.page == null) R.string.hud_deleted else R.string.hud_done, s.name), false, s.page?.let { page -> { openPage(context, page) } })
        is HudSite.State.Refused -> Ended(stringResource(R.string.hud_refused, s.why), true, null)
        is HudSite.State.Late -> Ended(stringResource(R.string.hud_late), false, null)
        HudSite.State.SignInAgain -> {
            LaunchedEffect(Unit) { GithubAccount.signOut(context) }
            Ended(stringResource(R.string.hud_login_again), true, null)
        }
    }
}

@Composable
private fun Ended(text: String, wrong: Boolean, onPage: (() -> Unit)?) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = if (wrong) MaterialTheme.colorScheme.error else AccentText)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onPage != null) AreaButton(stringResource(R.string.hud_open_page), onClick = onPage)
        AreaButton(stringResource(R.string.ok)) { HudSite.seen() }
    }
}

/** The site's HUDs, asked again each time [version] changes; null while they are. */
@Composable
private fun rememberHuds(version: Int): Result<List<HudSite.Hud>>? {
    var found by remember { mutableStateOf<Result<List<HudSite.Hud>>?>(null) }
    LaunchedEffect(version) {
        found = null
        found = withContext(Dispatchers.IO) { runCatching { HudSite.list() } }
    }
    return found
}

@Composable
private fun HudRow(hud: HudSite.Hud, buttons: @Composable () -> Unit) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(12.dp)
    val picture = rememberPicture(hud.picture, 640)
    Row(
        Modifier.fillMaxWidth().liquidGlass(shape).clip(shape).clickable { openPage(context, hud.page) }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.weight(0.42f).widthIn(max = 260.dp).aspectRatio(2f).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
            if (picture != null) Image(picture, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        Column(Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OneLine(hud.name, style = MaterialTheme.typography.titleSmall)
            OneLine(
                listOf(hud.owners.firstOrNull().orEmpty(), "${hud.downloads} ⬇", hud.updated.take(10)).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (hud.summary.isNotBlank()) Text(hud.summary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { buttons() }
        }
    }
}

/** Every HUD of the site: a tap on Download puts it among the player's layouts and picks it. */
@Composable
private fun HudCatalogDialog(onDismiss: () -> Unit, onGot: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var getting by remember { mutableStateOf<String?>(null) }
    val found = rememberHuds(version)
    val got = stringResource(R.string.hud_site_got, "%s")
    val failed = stringResource(R.string.registry_failed, "%s")
    PojarushAlert(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(),
        title = { Text(stringResource(R.string.hud_site_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchField(query, Modifier.fillMaxWidth()) { query = it }
                val words = query.trim().lowercase()
                val shown = found?.getOrNull()?.filter { hud -> words.isEmpty() || (listOf(hud.name, hud.summary) + hud.owners).any { words in it.lowercase() } }
                if (found == null) LoadingRow()
                found?.exceptionOrNull()?.let {
                    Hint(failed.replace("%s", it.message.orEmpty()))
                    AreaButton(stringResource(R.string.registry_refresh)) { version++ }
                }
                if (shown != null && shown.isEmpty()) Hint(stringResource(R.string.registry_empty))
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shown.orEmpty(), key = { it.id }) { hud ->
                        HudRow(hud) {
                            AreaButton(stringResource(R.string.registry_tab_download), enabled = getting == null) {
                                getting = hud.id
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) { runCatching { HudSite.download(hud) } }
                                    getting = null
                                    result.onSuccess {
                                        onGot(it)
                                        Toast.makeText(context, got.replace("%s", hud.name), Toast.LENGTH_LONG).show()
                                    }.onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

/** The question before a sign-in, which happens in the player's browser. */
@Composable
private fun GithubSignIn() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.hud_login_body))
        AreaButton(stringResource(R.string.hud_login_go)) {
            scope.launch {
                val page = withContext(Dispatchers.Default) { GithubAccount.page(context) }
                openPage(context, page.toString())
            }
        }
    }
}

/** What the player has on the site, to update or take down. */
@Composable
private fun MyHudsDialog(onDismiss: () -> Unit, onPost: () -> Unit, onUpdate: (HudSite.Hud) -> Unit) {
    val context = LocalContext.current
    val login = GithubAccount.login
    val state by HudSite.state.collectAsStateWithLifecycle()
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(state) { if (state is HudSite.State.Done) version++ }
    val found = rememberHuds(version)
    var most by remember { mutableIntStateOf(3) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { HudSite.rules().most } }.onSuccess { most = it } }
    val mine = found?.getOrNull()?.filter { it.isOf(login) }
    var deleting by remember { mutableStateOf<HudSite.Hud?>(null) }
    deleting?.let { hud ->
        PojarushAlert(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_confirm_title)) },
            text = { Text(stringResource(R.string.hud_delete_confirm, hud.name)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    HudSite.delete(hud)
                }) { Text(stringResource(R.string.controls_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
        return
    }
    val busy = state is HudSite.State.Running
    PojarushAlert(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(),
        title = { Text(stringResource(R.string.hud_site_mine) + if (login != null && mine != null) " (${mine.size}/$most)" else "") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (login == null) GithubSignIn() else {
                    Text(stringResource(R.string.hud_login_done, login), style = MaterialTheme.typography.bodySmall)
                    HudSending()
                    if (found == null) LoadingRow()
                    found?.exceptionOrNull()?.let { Hint(stringResource(R.string.registry_failed, it.message.orEmpty())) }
                    if (mine != null && mine.isEmpty()) Hint(stringResource(R.string.hud_mine_none))
                    mine.orEmpty().forEach { hud ->
                        HudRow(hud) {
                            AreaButton(stringResource(R.string.registry_update), enabled = !busy) { onUpdate(hud) }
                            AreaButton(stringResource(R.string.controls_delete), enabled = !busy, color = MaterialTheme.colorScheme.error) { deleting = hud }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
        dismissButton = {
            if (login != null) Row {
                TextButton(onClick = { GithubAccount.signOut(context) }) { Text(stringResource(R.string.hud_logout)) }
                if (mine != null && mine.size < most) TextButton(enabled = !busy, onClick = onPost) { Text(stringResource(R.string.hud_site_post)) }
            }
        },
    )
}

/** Sends the chosen layout to the site: the player writes what it is, the launcher takes its picture. */
@Composable
private fun HudPostDialog(settings: ControlSettings, updating: HudSite.Hud?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val login = GithubAccount.login
    val defaultName = stringResource(R.string.controls_default_name)
    val state by HudSite.state.collectAsStateWithLifecycle()
    val found = rememberHuds(0)
    var most by remember { mutableIntStateOf(3) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { HudSite.rules().most } }.onSuccess { most = it } }
    val id = remember { settings.layout }
    val layout = remember { ControlLayouts.load(context, id, defaultName) }
    val picture = remember { runCatching { HudPicture.of(context, layout) }.getOrNull() }
    var name by rememberSaveable { mutableStateOf(updating?.name ?: layout.name) }
    var summary by rememberSaveable { mutableStateOf(updating?.summary ?: layout.info.description.lineSequence().first().take(160)) }
    var description by rememberSaveable { mutableStateOf(updating?.description ?: layout.info.description) }
    var sent by remember { mutableStateOf(false) }
    val all = found?.getOrNull().orEmpty()
    val hud = updating?.id ?: HudSite.idOf(name)
    val there = all.firstOrNull { it.id == hud }
    val mine = all.filter { it.isOf(login) }
    val own = id.startsWith("file:")
    val problem = when {
        !own -> stringResource(R.string.hud_post_own)
        there != null && !there.isOf(login) -> stringResource(R.string.hud_taken, there.name)
        there == null && mine.size >= most -> stringResource(R.string.hud_post_full, most)
        else -> null
    }
    val busy = state is HudSite.State.Running
    PojarushAlert(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(),
        title = { Text(if (there != null && there.isOf(login)) stringResource(R.string.hud_post_update, there.name) else stringResource(R.string.hud_site_post)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (login == null) {
                    GithubSignIn()
                    return@Column
                }
                if (sent) {
                    HudSending()
                    return@Column
                }
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (own) {
                    picture?.let { PostPicture(it) }
                    OutlinedTextField(
                        value = name, onValueChange = { name = it.take(60) }, singleLine = true, readOnly = updating != null,
                        label = { Text(stringResource(R.string.layout_name)) }, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = summary, onValueChange = { summary = it.take(160) }, singleLine = true,
                        label = { Text(stringResource(R.string.hud_post_summary)) }, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = description, onValueChange = { description = it.take(5000) }, minLines = 2,
                        label = { Text(stringResource(R.string.controls_info_description)) }, modifier = Modifier.fillMaxWidth(),
                    )
                    Hint(stringResource(R.string.hud_post_terms))
                }
            }
        },
        confirmButton = {
            if (login != null && !sent && own) TextButton(
                enabled = !busy && problem == null && picture != null && found?.isSuccess == true && hud.isNotEmpty() && summary.isNotBlank(),
                onClick = {
                    sent = true
                    HudSite.publish(context, id, defaultName, hud, name.trim(), summary.trim(), description.trim(), picture!!, there != null)
                },
            ) { Text(stringResource(if (there != null) R.string.registry_update else R.string.hud_post_send)) }
            else TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { if (login != null && !sent && own) TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PostPicture(picture: Bitmap) {
    Image(
        remember(picture) { picture.asImageBitmap() }, contentDescription = null, contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).aspectRatio(picture.width.toFloat() / picture.height, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(10.dp)),
    )
    Hint(stringResource(R.string.hud_post_picture))
}
