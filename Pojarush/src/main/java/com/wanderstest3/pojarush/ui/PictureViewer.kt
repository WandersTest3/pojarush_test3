package com.wanderstest3.pojarush.ui

import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.wanderstest3.pojarush.Fullscreen
import com.wanderstest3.pojarush.Pictures
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.javaedition.JavaModrinth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val CLOSEST = 10f
private const val CLOSER = 3f

/** A project's pictures over the whole screen, each as big as it was sent. Two fingers or a double tap bring one
 * closer, and a finger to the side goes on to the next. */
@Composable
fun PictureViewer(shots: List<JavaModrinth.Shot>, first: Int, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // A window as big as the screen shows Android's bars again, unless it hides them too.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window) { window?.let(Fullscreen::apply) }
        var at by remember { mutableIntStateOf(first.coerceIn(shots.indices)) }
        var scale by remember(at) { mutableFloatStateOf(1f) }
        var offset by remember(at) { mutableStateOf(Offset.Zero) }
        var size by remember { mutableStateOf(IntSize.Zero) }
        val shot = shots[at]
        // The small one is there at once, and the whole one takes its place.
        val picture by produceState<Pair<Drawable?, Boolean>>(null to false, at) {
            for (url in listOf(shot.url, shot.original).distinct()) {
                val drawn = withContext(Dispatchers.IO) { runCatching { Pictures.whole(pictureFile(url)) }.getOrNull() }
                value = (drawn ?: value.first) to (url == shot.original)
            }
        }
        fun go(by: Int) {
            at = (at + by).coerceIn(shots.indices)
        }
        /** Around [center], the point between the fingers. */
        fun zoom(to: Float, center: Offset, moved: Offset = Offset.Zero) {
            val next = to.coerceIn(1f, CLOSEST)
            val middle = Offset(size.width / 2f, size.height / 2f)
            val wanted = (offset - (center - middle)) * (next / scale) + (center - middle) + moved
            // No further than the picture goes.
            val room = Offset(size.width * (next - 1f) / 2f, size.height * (next - 1f) / 2f)
            scale = next
            offset = Offset(wanted.x.coerceIn(-room.x, room.x), wanted.y.coerceIn(-room.y, room.y))
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black).onSizeChanged { size = it }
                .pointerInput(at) { detectTapGestures(onDoubleTap = { zoom(if (scale > 1.05f) 1f else CLOSER, it) }) }
                .pointerInput(at) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var aside = 0f
                        var fingers = 1
                        do {
                            val event = awaitPointerEvent()
                            val pan = event.calculatePan()
                            fingers = maxOf(fingers, event.changes.count { it.pressed })
                            aside += pan.x
                            if (fingers > 1 || scale > 1f) {
                                zoom(scale * event.calculateZoom(), event.calculateCentroid().takeIf { it != Offset.Unspecified } ?: Offset(size.width / 2f, size.height / 2f), pan)
                                if (pan != Offset.Zero || fingers > 1) event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                        if (fingers == 1 && scale <= 1f && abs(aside) > size.width / 8f) go(if (aside < 0) 1 else -1)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
                factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                update = { view ->
                    if (view.drawable !== picture.first) {
                        view.setImageDrawable(picture.first)
                        (picture.first as? Animatable)?.start()
                    }
                },
            )
            if (!picture.second) BusyIcon(Modifier.align(Alignment.BottomCenter).padding(18.dp))
            if (shots.size > 1) {
                if (at > 0) IconAction(R.drawable.ic_px_chevron_left, stringResource(R.string.registry_prev), Modifier.align(Alignment.CenterStart).padding(12.dp), size = 40.dp, tint = Color.White) { go(-1) }
                if (at < shots.lastIndex) IconAction(R.drawable.ic_px_chevron_right, stringResource(R.string.registry_next), Modifier.align(Alignment.CenterEnd).padding(12.dp), size = 40.dp, tint = Color.White) { go(1) }
            }
            Row(Modifier.align(Alignment.TopEnd).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (shots.size > 1) Text("${at + 1} / ${shots.size}", color = Color.White, style = MaterialTheme.typography.labelLarge)
                IconAction(R.drawable.ic_px_close, stringResource(R.string.overlay_close), size = 40.dp, tint = Color.White, onClick = onDismiss)
            }
            val said = listOf(shot.title, shot.text).filter { it.isNotBlank() }.joinToString(" · ")
            if (said.isNotEmpty() && scale <= 1f) Text(
                said, color = Color.White, style = MaterialTheme.typography.bodySmall, maxLines = 3,
                modifier = Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}
