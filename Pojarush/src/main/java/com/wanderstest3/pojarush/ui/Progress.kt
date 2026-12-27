package com.wanderstest3.pojarush.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.Ticks
import kotlinx.coroutines.delay

/** The time in milliseconds, only as often as [step]: Material's own indicators move on every picture the screen
 * shows, for as long as a download takes. */
@Composable
private fun rememberTicks(step: Long): () -> Long {
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(step) {
        while (true) {
            delay(Ticks.wait(step))
            now = withFrameNanos { it } / 1_000_000
        }
    }
    return { now }
}

/** How far something has come. */
@Composable
fun ProgressBar(progress: Float, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    Canvas(modifier.fillMaxWidth().height(5.dp)) {
        drawRect(rest)
        drawRect(color, size = Size(size.width * progress.coerceIn(0f, 1f), size.height))
    }
}

/** That something goes on, for what doesn't say how far it is. */
@Composable
fun BusyBar(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val now = rememberTicks(Ticks.DRIFT)
    Canvas(modifier.fillMaxWidth().height(5.dp)) {
        drawRect(rest)
        val part = size.width * 0.3f
        val left = (size.width + part) * (now() % 1_800) / 1_800f - part
        val start = left.coerceAtLeast(0f)
        drawRect(color, Offset(start, 0f), Size((left + part).coerceAtMost(size.width) - start, size.height))
    }
}

/** The same in the room of an icon: eight pixels that light up in a circle. */
@Composable
fun BusyIcon(modifier: Modifier = Modifier, size: Dp = 20.dp) {
    val color = MaterialTheme.colorScheme.primary
    val now = rememberTicks(Ticks.SKIN)
    Canvas(modifier.size(size)) {
        val pixel = this.size.minDimension / 5f
        val lit = (now() / Ticks.SKIN % AROUND.size).toInt()
        AROUND.forEachIndexed { i, (column, row) ->
            val age = (lit - i + AROUND.size) % AROUND.size
            drawRect(color.copy(alpha = 1f - age * 0.11f), Offset(column * pixel, row * pixel), Size(pixel, pixel))
        }
    }
}

private val AROUND = listOf(2 to 0, 4 to 0, 4 to 2, 4 to 4, 2 to 4, 0 to 4, 0 to 2, 0 to 0)
