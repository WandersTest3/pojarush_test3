package com.wanderstest3.pojarush.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.MojangLook
import com.wanderstest3.pojarush.Players
import com.wanderstest3.pojarush.Profile
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.SkinCatalogActivity
import com.wanderstest3.pojarush.SkinData
import com.wanderstest3.pojarush.SkinLibrary
import com.wanderstest3.pojarush.Skins
import com.wanderstest3.pojarush.controls.ControlSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** How [profile] looks, and what changes it: the skin, the cape and the arms. */
@Composable
fun LookOptions(profile: Profile) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { ControlSettings(context) }
    val data = rememberSkin(profile)
    var skins by remember { mutableStateOf(false) }
    var capes by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    LaunchedEffect(profile.key, SkinState.version) { Players.tell(context) }
    if (skins) SkinsDialog(profile) { skins = false }
    if (capes) CapesDialog(profile) { capes = false }
    fun arms(slim: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                if (profile.microsoft) withContext(Dispatchers.IO) { MojangLook.arms(profile, slim) }
                else {
                    settings.skinModel = if (slim) "slim" else "wide"
                    Skins.writeModel(profile, settings.skinModel)
                }
            }.onSuccess { SkinState.version++ }.onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
            busy = false
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (data?.skin != null) SkinViewer(data, Modifier.width(92.dp).height(190.dp)) else Box(Modifier.width(92.dp).height(190.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OneLine(profile.name, style = MaterialTheme.typography.titleSmall, color = AccentText, fontWeight = FontWeight.Bold)
            AreaButton(stringResource(R.string.skin_choose), Modifier.fillMaxWidth()) { skins = true }
            AreaButton(stringResource(R.string.cape_choose), Modifier.fillMaxWidth()) { capes = true }
            Text(stringResource(R.string.skin_arms), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val slim = data?.slim == true
                FilterChip(selected = data != null && !slim, enabled = !busy, onClick = { if (slim || data == null) arms(false) }, label = { OneLine(stringResource(R.string.skin_arms_steve)) })
                FilterChip(selected = slim, enabled = !busy, onClick = { if (!slim) arms(true) }, label = { OneLine(stringResource(R.string.skin_arms_alex)) })
            }
            if (busy) BusyBar()
        }
    }
}

/** One of the skins or capes: [picture] of it, and a trash can for what can go. */
@Composable
private fun LookCard(name: String, selected: Boolean, enabled: Boolean, onDelete: (() -> Unit)?, onClick: () -> Unit, picture: @Composable () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.fillMaxWidth().liquidGlass(shape, selected = selected).clip(shape).clickable(enabled = enabled, onClick = onClick)) {
        Column(Modifier.fillMaxWidth().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            picture()
            if (name.isNotEmpty()) OneLine(name, style = MaterialTheme.typography.labelMedium)
        }
        if (onDelete != null && !selected) IconAction(R.drawable.ic_px_trash, stringResource(R.string.controls_delete), Modifier.align(Alignment.TopEnd).padding(4.dp), size = 24.dp, onClick = onDelete)
    }
}

/** What a window that changes the look is doing, and what went wrong with it. */
private class Doing(val context: android.content.Context, val scope: kotlinx.coroutines.CoroutineScope, val failed: String) {
    var busy by mutableStateOf(false)

    fun run(work: () -> Unit, then: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { work() } }
                .onSuccess {
                    SkinState.version++
                    Players.tell(context)
                    then()
                }
                .onFailure { Toast.makeText(context, failed.replace("%s", it.message.orEmpty()), Toast.LENGTH_LONG).show() }
            busy = false
        }
    }
}

@Composable
private fun rememberDoing(): Doing {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.controls_import_failed, "%s")
    return remember { Doing(context, scope, failed) }
}

private fun bytesOf(context: android.content.Context, uri: Uri): ByteArray = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Empty file")

/** The skins that were ever put in the launcher, in 3D, for [profile] to wear one. [catalog] is for where a browser's page can be opened. */
@Composable
fun SkinGrid(profile: Profile, modifier: Modifier = Modifier, catalog: Boolean = true, onWorn: () -> Unit) {
    val context = LocalContext.current
    val doing = rememberDoing()
    var changes by remember { mutableIntStateOf(0) }
    val now = rememberSkin(profile)?.skin
    val worn by produceState("", now) { value = now?.let { withContext(Dispatchers.Default) { SkinLibrary.nameOf(it) } }.orEmpty() }
    val looks by produceState<List<SkinLibrary.Look>?>(null, changes, SkinState.version) { value = withContext(Dispatchers.IO) { SkinLibrary.all(profile, false) } }
    fun add(bytes: () -> ByteArray) = doing.run({
        val look = SkinLibrary.add(Skins.skinOf(context, bytes()), false) ?: throw IOException(context.getString(R.string.donor_skin_invalid))
        SkinLibrary.wear(context, profile, look)
    }) {
        changes++
        onWorn()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) add { bytesOf(context, uri) } }
    val site = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val file = result.data?.getStringExtra(SkinCatalogActivity.FILE)
        if (result.resultCode == Activity.RESULT_OK && file != null) add { File(file).readBytes() }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AreaButton("+  " + stringResource(R.string.skin_add), enabled = !doing.busy) { picker.launch(arrayOf("image/*")) }
            if (catalog) AreaButton(stringResource(R.string.skin_catalog), enabled = !doing.busy) { site.launch(Intent(context, SkinCatalogActivity::class.java)) }
        }
        if (doing.busy) BusyBar()
        val all = looks ?: return@Column
        if (all.isEmpty()) Hint(stringResource(R.string.skin_none))
        LazyVerticalGrid(GridCells.Adaptive(88.dp), Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(all.size, key = { all[it].file.name }) { index ->
                val look = all[index]
                LookCard("", look.file.name.removeSuffix(".png") == worn, !doing.busy, {
                    look.file.delete()
                    changes++
                }, { doing.run({ SkinLibrary.wear(context, profile, look) }, onWorn) }) {
                    SkinViewer(remember(look) { SkinData(look.picture, null, look.slim) }, Modifier.width(76.dp).height(124.dp), pixels = 4)
                }
            }
        }
    }
}

/** The skins in the floating menu of a game. The one in Rust shows another at once; Minecraft Java asks for it when a world is entered. */
@Composable
fun InGameSkins() {
    val context = LocalContext.current
    val profile = com.wanderstest3.pojarush.Accounts.profile.value ?: return
    val java = com.wanderstest3.pojarush.PojarushApp.process == "java"
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (java) Hint(stringResource(R.string.skin_java_hint))
        SkinGrid(profile, Modifier.fillMaxWidth().weight(1f), catalog = false) { if (java) Players.again(context, profile) }
    }
}

@Composable
private fun SkinsDialog(profile: Profile, onDismiss: () -> Unit) = PojarushAlert(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.skin_choose)) },
    text = { SkinGrid(profile, Modifier.fillMaxWidth().heightIn(max = 420.dp)) {} },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.donation_close)) } },
)

/** A cape to choose: one of the Microsoft account's, or one that was put in the launcher. */
private class CapeLook(val key: String, val name: String, val picture: Bitmap, val worn: Boolean, val file: File?)

/** The capes [profile] has, going round: the account's own with a Microsoft one, and else the pictures put in the launcher. */
@Composable
private fun CapesDialog(profile: Profile, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val doing = rememberDoing()
    var changes by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val capes by produceState<List<CapeLook>?>(null, changes) {
        runCatching {
            withContext(Dispatchers.IO) {
                if (profile.microsoft) MojangLook.capes(profile).mapNotNull { cape ->
                    val picture = pictureFile(cape.url).let { BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inScaled = false }) } ?: return@mapNotNull null
                    CapeLook(cape.id, cape.name, picture, cape.active, null)
                } else {
                    val all = SkinLibrary.all(profile, true)
                    val worn = Skins.capeFile(profile).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inScaled = false }) }?.let(SkinLibrary::nameOf)
                    all.map { CapeLook(it.file.name, "", it.picture, it.file.name.removeSuffix(".png") == worn, it.file) }
                }
            }
        }.onSuccess { value = it }.onFailure { error = it.message ?: it.toString() }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) doing.run({
            val cape = Skins.capeOf(context, bytesOf(context, uri))
            SkinLibrary.add(cape, true)
            Skins.wearCape(profile, cape)
        }) { changes++ }
    }
    fun wear(cape: CapeLook?) = doing.run({
        when {
            profile.microsoft -> MojangLook.cape(profile, cape?.key)
            cape?.file != null -> Skins.wearCape(profile, cape.file.readBytes())
            else -> Skins.clearCape(profile)
        }
    }) { changes++ }
    PojarushAlert(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cape_choose)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!profile.microsoft) AreaButton("+  " + stringResource(R.string.cape_add), enabled = !doing.busy) { picker.launch(arrayOf("image/*")) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                val all = capes
                if (doing.busy || all == null && error == null) BusyBar()
                if (all == null) return@Column
                if (all.isEmpty() && profile.microsoft) Hint(stringResource(R.string.cape_none_owned))
                LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (all.isNotEmpty()) item(key = "none") {
                        LookCard(stringResource(R.string.cape_none), all.none { it.worn }, !doing.busy, null, { wear(null) }) { Box(Modifier.width(76.dp).height(110.dp)) }
                    }
                    items(all.size, key = { all[it].key }) { index ->
                        val cape = all[index]
                        LookCard(cape.name, cape.worn, !doing.busy, cape.file?.let { file -> { file.delete(); changes++ } }, { wear(cape) }) {
                            CapeViewer(cape.picture, Modifier.width(76.dp).height(110.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.donation_close)) } },
    )
}
