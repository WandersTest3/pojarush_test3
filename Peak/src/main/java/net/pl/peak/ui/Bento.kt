package net.pl.peak.ui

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
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.clearAndSetSemantics
import net.pl.peak.R
import net.pl.peak.controls.ControlSettings

/** The launcher's Reduce motion preference is independent of Android animation settings. */
@Composable
fun launcherMotionEnabled(): Boolean = !UiPrefs.reduceMotion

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
    PeakCard {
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

/** A skippable 2.8-second cold-open; saved state avoids replay on rotation or restore. */
@Composable
fun LauncherOpening(content: @Composable () -> Unit) {
    val enabled = launcherMotionEnabled() && UiPrefs.openingAnimation
    var finished by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(!enabled) }
    val progress = remember { Animatable(if (finished || !enabled) 1f else 0f) }
    LaunchedEffect(enabled) {
        if (enabled && !finished) {
            progress.animateTo(
                1f,
                androidx.compose.animation.core.tween(
                    LauncherIntroTimeline.DURATION_MS,
                    easing = androidx.compose.animation.core.LinearEasing,
                ),
            )
        } else progress.snapTo(1f)
        finished = true
    }
    val showing = enabled && !finished
    androidx.activity.compose.BackHandler(enabled = showing) { finished = true }
    Box(Modifier.fillMaxSize()) {
        // Compose the launcher immediately so account/storage work isn't delayed by the intro.
        Box(Modifier.fillMaxSize()
            .then(if (showing) Modifier.clearAndSetSemantics { } else Modifier)
            .graphicsLayer {
                val reveal = if (showing) LauncherIntroTimeline.contentAlpha(progress.value) else 1f
                alpha = reveal
                scaleX = 0.975f + reveal * 0.025f
                scaleY = scaleX
            }) { content() }
        if (showing) {
            val skipLabel = stringResource(R.string.launcher_intro_skip)
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { alpha = LauncherIntroTimeline.coverAlpha(progress.value) }
                    .background(peakBackgroundBrush())
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = skipLabel,
                    ) { finished = true },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.graphicsLayer {
                        alpha = LauncherIntroTimeline.logoAlpha(progress.value)
                        scaleX = LauncherIntroTimeline.logoScale(progress.value)
                        scaleY = scaleX
                        // Overshoot the center with the logo rather than only fading it in.
                        translationY = (1f - LauncherIntroTimeline.logoScale(progress.value)) * 52.dp.toPx()
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    androidx.compose.foundation.Image(
                        androidx.compose.ui.res.painterResource(R.drawable.ic_peak_logo),
                        contentDescription = null,
                        modifier = Modifier.size(120.dp),
                    )
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        letterSpacing = 6.sp,
                    )
                    Text(
                        stringResource(R.string.minecraft_rust_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Box(Modifier.width(96.dp).height(3.dp).graphicsLayer {
                        scaleX = progress.value.coerceIn(0f, 1f)
                    }.background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)))
                }
                Text(
                    skipLabel,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
