package com.wanderstest3.pojarush.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wanderstest3.pojarush.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The intro shown when entering the app: the logo and the name come up over the launcher's
 * background, then the whole cover fades into the home page. It plays once per launch and a
 * tap skips it; the [Intro.shown] flag lives outside any composition, so a recomposition
 * cannot replay it before the process starts again.
 */
@Composable
fun IntroOverlay() {
    if (Intro.shown) return
    val logo = remember { Animatable(0f) }
    val word = remember { Animatable(0f) }
    val line = remember { Animatable(0f) }
    val cover = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        launch {
            logo.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
        }
        delay(220)
        launch { word.animateTo(1f, tween(480, easing = FastOutSlowInEasing)) }
        delay(300)
        launch { line.animateTo(1f, tween(420, easing = FastOutSlowInEasing)) }
        delay(1150)
        cover.animateTo(0f, tween(450))
        Intro.shown = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pojarushBackgroundBrush())
            .alpha(cover.value)
            .pointerInput(Unit) { detectTapGestures { Intro.shown = true } },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(R.drawable.ic_launcher_art),
                contentDescription = null,
                modifier = Modifier
                    .size(96.dp)
                    .scale(0.85f + 0.15f * logo.value)
                    .alpha(logo.value)
                    .clip(RoundedCornerShape(22.dp)),
            )
            Spacer(Modifier.height(20.dp))
            Text(
                "Peak",
                modifier = Modifier.alpha(word.value),
                fontSize = 44.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                letterSpacing = 4.sp,
            )
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .width((160 * line.value).dp.coerceAtLeast(1.dp))
                    .height(3.dp)
                    .alpha(line.value)
                    .background(
                        Brush.horizontalGradient(listOf(Color.Transparent, Purple, Color.Transparent)),
                        RoundedCornerShape(2.dp),
                    ),
            )
        }
        Text(
            stringResource(R.string.intro_skip),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 40.dp)
                .alpha(word.value * 0.6f),
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
        )
    }
}

/** Once per process: the flag lives outside any composition, so it survives recompositions. */
private object Intro {
    var shown by mutableStateOf(false)
}
