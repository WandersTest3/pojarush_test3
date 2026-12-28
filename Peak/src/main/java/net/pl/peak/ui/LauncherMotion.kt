package net.pl.peak.ui

import androidx.compose.ui.MotionDurationScale

/** Installed only on the launcher's lifecycle-aware recomposer, never in Android settings. */
internal object LauncherMotionDurationScale : MotionDurationScale {
    override val scaleFactor: Float get() = 1f
}

/** Pure timeline shared by the intro and regression tests. */
internal object LauncherIntroTimeline {
    const val DURATION_MS = 1150

    fun logoAlpha(progress: Float): Float = (progress / 0.24f).coerceIn(0f, 1f)
    fun contentAlpha(progress: Float): Float = ((progress - 0.72f) / 0.28f).coerceIn(0f, 1f)
    fun coverAlpha(progress: Float): Float = 1f - contentAlpha(progress)
    fun logoScale(progress: Float): Float = 0.84f + 0.16f * (progress / 0.55f).coerceIn(0f, 1f)
}
