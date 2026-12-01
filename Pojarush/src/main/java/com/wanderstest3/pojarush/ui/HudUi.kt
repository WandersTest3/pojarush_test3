package com.wanderstest3.pojarush.ui

import android.graphics.BitmapFactory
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.HudImages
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

@Composable
private fun Picture(file: File, size: androidx.compose.ui.unit.Dp) {
    val bitmap = remember(file.absolutePath, file.lastModified()) {
        runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
    }
    if (bitmap != null) {
        Image(bitmap, contentDescription = file.nameWithoutExtension, modifier = Modifier.size(size), contentScale = ContentScale.Fit, filterQuality = FilterQuality.None)
    }
}

@Composable
private fun FolderTile(name: String, onClick: () -> Unit) {
    Tile(selected = false, wide = true, onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("📁", fontSize = 20.sp)
            Text(name, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White, modifier = Modifier.padding(horizontal = 3.dp))
        }
    }
}

@Composable
fun HudImagePicker(label: String, value: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    val version = HudState.version
    var folder by remember { mutableStateOf(HudImages.folderOf(value)) }
    var query by remember { mutableStateOf("") }
    val (folders, files) = remember(version, folder, query) {
        if (query.isBlank()) HudImages.entries(folder) else HudImages.search(query)
    }
    val current = remember(version, value) { HudImages.file(value) }
    val failed = stringResource(R.string.controls_import_failed, "%s")
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val before = HudImages.list().toSet()
        var total = 0
        var lastError: String? = null
        uris.forEach { uri ->
            runCatching { total += HudImages.import(context, uri) }
                .onFailure { lastError = it.message.orEmpty() }
        }
        if (total > 0) {
            HudState.version++
            (HudImages.list() - before).firstOrNull()?.let { f -> onChange(HudImages.ref(f)) }
        }
        lastError?.let { Toast.makeText(context, failed.replace("%s", it), Toast.LENGTH_LONG).show() }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile(selected = false, onClick = {}) { current?.let { Picture(it, 48.dp) } ?: Text("—", color = Color.Gray) }
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Hint(if (value.isEmpty()) stringResource(R.string.hud_image_none) else value.substringAfterLast('/'))
        }
    }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it.take(40) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        leadingIcon = { Text("🔍") },
        trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text("✕") } },
        label = { Text(stringResource(R.string.hud_image_search)) },
    )
    if (query.isBlank() && folder.isNotEmpty()) {
        TextButton(onClick = { folder = folder.substringBeforeLast('/', "") }) {
            Text("↩  ${folder.replace("/", " / ")}", maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            val ref = HudImages.ref(f)
            Tile(value == ref || value == f.nameWithoutExtension || value == f.name, onClick = { onChange(ref) }) { Picture(f, 48.dp) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { gallery.launch(arrayOf("image/*", "application/zip")) }) { Text(stringResource(R.string.hud_image_gallery)) }
        if (value.isNotEmpty()) OutlinedButton(onClick = { onChange("") }) { Text(stringResource(R.string.wallpaper_remove)) }
    }
}

@Composable
fun HudImagesSettings() {
    val context = LocalContext.current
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
    PojarushCard {
        CardTitle(stringResource(R.string.hud_title))
        Hint(stringResource(R.string.hud_desc))
        Hint(stringResource(R.string.hud_count, count))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { picker.launch(arrayOf("image/*", "application/zip")) }) { Text(stringResource(R.string.hud_import)) }
            OutlinedButton(onClick = { FolderOpener.open(context, HudImages.dir()) }) { Text(stringResource(R.string.open_folder)) }
        }
        Hint(stringResource(R.string.mods_folder, HudImages.dir().absolutePath))
    }
}
