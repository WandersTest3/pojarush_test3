package com.wanderstest3.pojarush.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wanderstest3.pojarush.R
import com.wanderstest3.pojarush.controls.ControlSettings

/** Read once by the theme, refreshed on resume, rather than querying Settings for every button. */
val LocalSystemMotionAllowed = staticCompositionLocalOf { true }

/** No timer loops: springs run only during entry or a press. */
@Composable
fun launcherMotionEnabled(): Boolean = !UiPrefs.reduceMotion && LocalSystemMotionAllowed.current

fun Modifier.jellyClick(enabled: Boolean = true, role: Role? = Role.Button, onClick: () -> Unit): Modifier = composed {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val animate = launcherMotionEnabled() && UiPrefs.jellyBounce
    val scale by animateFloatAsState(
        if (pressed && enabled && animate) 0.96f else 1f,
        if (animate) spring(dampingRatio = 0.48f, stiffness = 450f) else androidx.compose.animation.core.snap(),
        label = "Jelly press",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = if (animate) 1f + (1f - scale) * 0.45f else 1f
    }.clickable(interactionSource = interactions, indication = LocalIndication.current, enabled = enabled, role = role, onClick = onClick)
}

@Composable
fun BentoEntrance(identity: Any, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val enabled = launcherMotionEnabled() && UiPrefs.jellyBounce
    val progress = remember(identity) { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(identity, enabled) {
        if (enabled) progress.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 280f))
        else progress.snapTo(1f)
    }
    Box(modifier.graphicsLayer {
        alpha = progress.value.coerceIn(0f, 1f)
        scaleX = 0.97f + progress.value * 0.03f
        scaleY = 0.97f + progress.value * 0.03f
        translationY = (1f - progress.value) * 18.dp.toPx()
    }) { content() }
}

/** Responsive bento rows; narrow windows keep cards full width instead of squeezing controls. */
@Composable
fun BentoGrid(vararg tiles: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 600.dp) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            tiles.toList().chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { tile -> Box(Modifier.weight(1f)) { tile() } }
                    if (row.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
fun MotionSettings(settings: ControlSettings) {
    PojarushCard {
        CardTitle(stringResource(R.string.bento_motion))
        SettingSwitch(stringResource(R.string.bento_jelly), UiPrefs.jellyBounce) {
            settings.jellyBounce = it; UiPrefs.jellyBounce = it
        }
        SettingSwitch(stringResource(R.string.bento_opening), UiPrefs.openingAnimation) {
            settings.openingAnimation = it; UiPrefs.openingAnimation = it
        }
        SettingSwitch(stringResource(R.string.bento_reduce_motion), UiPrefs.reduceMotion) {
            settings.reduceMotion = it; UiPrefs.reduceMotion = it
        }
        Hint(stringResource(R.string.bento_motion_hint))
    }
}

/** A brief logo reveal, once per activity creation; never delays account or game preparation. */
@Composable
fun LauncherOpening(content: @Composable () -> Unit) {
    val enabled = launcherMotionEnabled() && UiPrefs.openingAnimation
    var finished by remember { mutableStateOf(!enabled) }
    val reveal = remember { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(enabled) {
        if (enabled && !finished) reveal.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = 180f))
        finished = true
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = if (finished) 1f else reveal.value.coerceIn(0f, 1f)
            scaleX = if (finished) 1f else 0.93f + reveal.value * 0.07f
            scaleY = scaleX
        }) { content() }
        if (!finished) {
            Column(
                Modifier.align(Alignment.Center).graphicsLayer {
                    alpha = (1f - reveal.value).coerceIn(0f, 1f)
                    scaleX = 0.8f + reveal.value * 0.3f; scaleY = scaleX
                }, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(R.drawable.ic_peak_logo), null, Modifier.size(80.dp),
                )
                Text("PEAK", style = MaterialTheme.typography.headlineMedium)
            }
        }
    }
}
