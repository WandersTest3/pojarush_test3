package com.wanderstest3.pojarush.ui

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import com.wanderstest3.pojarush.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.controls.ControlLayouts
import java.io.File

private val thumbCache = android.util.LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(48)

/// A small thumbnail of an image or a video's first frame, decoded off the main thread
/// (downsampled to about the tile's size) and kept in memory, so opening a page with a
/// gallery never waits on it.
@Composable
private fun rememberThumb(file: File): androidx.compose.ui.graphics.ImageBitmap? {
    val key = file.absolutePath + ":" + file.lastModified()
    val state = androidx.compose.runtime.produceState(thumbCache.get(key), key) {
        if (value != null) return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val bitmap = if (ControlLayouts.isVideo(file.name)) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        if (android.os.Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 128, 128)
                        else retriever.frameAtTime
                    } finally {
                        retriever.release()
                    }
                } else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 128) sample *= 2
                    BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                }
                bitmap?.asImageBitmap()?.also { thumbCache.put(key, it) }
            }.getOrNull()
        }
    }
    return state.value
}

/// A row of past imports for a media slot (mouse cursor, wallpaper, floating
/// menu icon) that keeps every file the user has chosen before, so switching
/// back to an earlier one is one tap instead of re-importing it. [current]
/// is the active file's absolute path; tapping a thumbnail selects it,
/// tapping its × removes it from history (and clears the slot if it was the
/// active one).
@Composable
fun HistoryGallery(
    files: List<File>,
    current: String,
    onSelect: (File) -> Unit,
    onDelete: (File) -> Unit,
) {
    if (files.isEmpty()) return
    var pending by remember { mutableStateOf<File?>(null) }
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        files.forEach { f ->
            HistoryThumb(f, current == f.absolutePath, onClick = { onSelect(f) }, onDelete = { pending = f })
        }
    }
    pending?.let { f ->
        com.wanderstest3.pojarush.ui.PojarushAlert(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.delete_confirm_title)) },
            text = { Text(stringResource(R.string.delete_confirm_text, f.name)) },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    onDelete(f)
                }) { Text(stringResource(R.string.controls_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun HistoryThumb(file: File, selected: Boolean, onClick: () -> Unit, onDelete: () -> Unit) {
    val bitmap = rememberThumb(file)
    Box(modifier = Modifier.size(44.dp)) {
        Box(
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(6.dp))
                .background(Color(0x55000000))
                .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Gray, RoundedCornerShape(6.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(bitmap, contentDescription = file.name, modifier = Modifier.size(38.dp), contentScale = ContentScale.Crop, filterQuality = FilterQuality.None)
            }
        }
        Canvas(
            modifier = Modifier.size(18.dp).align(Alignment.TopEnd)
                .clip(CircleShape)
                .background(Color(0xCC000000))
                .clickable(onClick = onDelete),
        ) {
            val arm = size.minDimension * 0.22f
            val c = center
            val w = 1.6.dp.toPx()
            drawLine(Color.White, Offset(c.x - arm, c.y - arm), Offset(c.x + arm, c.y + arm), w, StrokeCap.Round)
            drawLine(Color.White, Offset(c.x - arm, c.y + arm), Offset(c.x + arm, c.y - arm), w, StrokeCap.Round)
        }
    }
}
