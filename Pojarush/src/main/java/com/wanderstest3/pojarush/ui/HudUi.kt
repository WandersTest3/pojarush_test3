package com.wanderstest3.pojarush.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.HudImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

object HudState {
    var version by mutableIntStateOf(0)
}

@Composable
private fun Tile(selected: Boolean, wide: Boolean = false, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.size(if (wide) 76.dp else 56.dp, 56.dp).clip(RoundedCornerShape(8.dp))
            .background(Color(0x55000000))
            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Gray, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

private val pictures = android.util.LruCache<String, ImageBitmap>(96)

@Composable
private fun Picture(file: File, size: androidx.compose.ui.unit.Dp) {
    val key = "${file.absolutePath}:${file.lastModified()}"
    val bitmap by produceState(pictures.get(key), key) {
        value = pictures.get(key) ?: withContext(Dispatchers.IO) {
            runCatching { com.wanderstest3.pojarush.Pictures.decode(file, 160)?.asImageBitmap() }.getOrNull()
        }?.also { pictures.put(key, it) }
    }
    bitmap?.let {
        Image(it, contentDescription = file.nameWithoutExtension, modifier = Modifier.size(size), contentScale = ContentScale.Fit, filterQuality = FilterQuality.None)
    }
}

@Composable
private fun FolderTile(name: String, onClick: () -> Unit) {
    Tile(selected = false, wide = true, onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_px_folder), contentDescription = null, tint = AccentText, modifier = Modifier.size(22.dp))
            Text(name, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White, modifier = Modifier.padding(horizontal = 3.dp))
        }
    }
}

/** One picker for several icon slots (normal and pressed, frame and knob): tap a slot (it
 * wiggles) and then an icon to put it there, or drag an icon onto a slot. */
@Composable
fun HudImageSlots(slots: List<Pair<String, String>>, onChange: (Int, String) -> Unit) {
    val context = LocalContext.current
    val version = HudState.version
    var active by remember { mutableStateOf(0) }
    var folder by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val (folders, files) = remember(version, folder, query) {
        if (query.isBlank()) HudImages.entries(folder) else HudImages.search(query)
    }
    val bounds = remember { mutableStateMapOf<Int, androidx.compose.ui.geometry.Rect>() }
    var dragged by remember { mutableStateOf<File?>(null) }
    var dragAt by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val before = HudImages.list().toSet()
        var total = 0
        var lastError: String? = null
        uris.forEach { uri ->
            runCatching { total += HudImages.import(context, uri) }.onFailure { lastError = it.message.orEmpty() }
        }
        if (total > 0) {
            HudState.version++
            (HudImages.list() - before).firstOrNull()?.let { f -> onChange(active, HudImages.ref(f)) }
        }
        lastError?.let { Toast.makeText(context, failed.replace("%s", it), Toast.LENGTH_LONG).show() }
    }
    val wiggle by androidx.compose.animation.core.rememberInfiniteTransition(label = "wiggle").animateFloat(
        -4f, 4f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(110), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "wiggle",
    )
    Box(Modifier.fillMaxWidth().onGloballyPositioned { origin = it.boundsInRoot().topLeft }) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                slots.forEachIndexed { i, (label, value) ->
                    val file = remember(version, value) { HudImages.file(value) }
                    val over = dragged != null && bounds[i]?.contains(dragAt) == true
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.onGloballyPositioned { bounds[i] = it.boundsInRoot() }
                            .graphicsLayer { rotationZ = if (i == active) wiggle else 0f; scaleX = if (over) 1.12f else 1f; scaleY = scaleX },
                    ) {
                        Tile(selected = i == active || over, onClick = { active = i }) {
                            file?.let { Picture(it, 48.dp) } ?: Text("+", color = Color.Gray)
                        }
                        Text(label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(76.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.take(40) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_px_search), contentDescription = null, tint = AccentText, modifier = Modifier.size(18.dp)) },
                trailingIcon = { if (query.isNotEmpty()) IconAction(R.drawable.ic_px_close, stringResource(R.string.cancel), size = 26.dp) { query = "" } },
                label = { Text(stringResource(R.string.hud_image_search)) },
            )
            if (query.isBlank() && folder.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconAction(R.drawable.ic_px_undo, stringResource(R.string.donation_back), size = 28.dp) { folder = folder.substringBeforeLast('/', "") }
                    Text(folder.replace("/", " / "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            LazyHorizontalGrid(
                rows = GridCells.Fixed(2),
                modifier = Modifier.fillMaxWidth().height(118.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(folders, key = { "d:" + it.path }) { d ->
                    FolderTile(d.name) {
                        folder = d.relativeTo(HudImages.dir()).path
                        query = ""
                    }
                }
                items(files, key = { "f:" + it.path }) { f ->
                    var at by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                    Box(
                        Modifier.onGloballyPositioned { at = it.boundsInRoot().topLeft }
                            .pointerInput(f) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { o -> dragged = f; dragAt = at + o },
                                    onDrag = { change, d -> change.consume(); dragAt += d },
                                    onDragEnd = {
                                        bounds.entries.firstOrNull { it.value.contains(dragAt) }?.let { (i, _) ->
                                            onChange(i, HudImages.ref(f))
                                            active = i
                                        }
                                        dragged = null
                                    },
                                    onDragCancel = { dragged = null },
                                )
                            }
                    ) {
                        Tile(HudImages.sameImage(slots.getOrNull(active)?.second.orEmpty(), f), onClick = { onChange(active, HudImages.ref(f)) }) { Picture(f, 48.dp) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { gallery.launch(arrayOf("image/*", "application/zip")) }) { Text(stringResource(R.string.hud_image_gallery)) }
                if (slots.getOrNull(active)?.second.orEmpty().isNotEmpty()) {
                    OutlinedButton(onClick = { onChange(active, "") }) { Text(stringResource(R.string.wallpaper_remove)) }
                }
            }
        }
        dragged?.let { f ->
            Box(Modifier.offset { androidx.compose.ui.unit.IntOffset((dragAt.x - origin.x - 28.dp.toPx()).toInt(), (dragAt.y - origin.y - 28.dp.toPx()).toInt()) }
                .graphicsLayer { alpha = 0.85f }) {
                Tile(selected = true, onClick = {}) { Picture(f, 48.dp) }
            }
        }
    }
}

@Composable
fun HudImagesSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val version = HudState.version
    val count = remember(version) { HudImages.list().size }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    val done = stringResource(R.string.hud_imported, "%s")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        var total = 0
        var lastError: String? = null
        uris.forEach { uri ->
            runCatching { total += HudImages.import(context, uri) }
                .onFailure { lastError = it.message.orEmpty() }
        }
        if (total > 0) {
            HudState.version++
            Toast.makeText(context, done.replace("%s", total.toString()), Toast.LENGTH_SHORT).show()
        }
        lastError?.let { Toast.makeText(context, failed.replace("%s", it), Toast.LENGTH_LONG).show() }
    }
    val exported = stringResource(R.string.hud_exported, "%s")
    val exportFailed = stringResource(R.string.hud_export_failed, "%s")
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { HudImages.export(context, HudImages.list(), uri) } }
            Toast.makeText(
                context,
                result.fold({ exported.replace("%s", it.toString()) }, { exportFailed.replace("%s", it.message.orEmpty()) }),
                Toast.LENGTH_LONG,
            ).show()
        }
    }
    PojarushCard {
        CardTitle(stringResource(R.string.hud_title))
        Hint(stringResource(R.string.hud_desc))
        Hint(stringResource(R.string.hud_count, count))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { picker.launch(arrayOf("image/*", "application/zip")) }) { Text(stringResource(R.string.hud_import)) }
            OutlinedButton(enabled = count > 0, onClick = { exporter.launch("Pojarush HUD images.zip") }) { Text(stringResource(R.string.hud_export)) }
        }
        Hint(stringResource(R.string.mods_folder, HudImages.dir().absolutePath))
    }
}
