package net.pl.peak.ui

import androidx.compose.ui.MotionDurationScale

/** Installed only on the launcher's lifecycle-aware recomposer, never in Android settings. */
internal object LauncherMotionDurationScale : MotionDurationScale {
    override val scaleFactor: Float get() = 1f
}

/** Pure timeline shared by the intro and regression tests. */
internal object LauncherIntroTimeline {
    // Includes two visible, damped overshoots and the final crossfade; stays skippable.
    const val DURATION_MS = 2800

    fun logoAlpha(progress: Float): Float = (progress / 0.12f).coerceIn(0f, 1f)
    fun contentAlpha(progress: Float): Float = ((progress - 0.78f) / 0.22f).coerceIn(0f, 1f)
    fun coverAlpha(progress: Float): Float = 1f - contentAlpha(progress)

    private fun ease(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    private fun between(progress: Float, start: Float, end: Float, from: Float, to: Float): Float =
        from + (to - from) * ease((progress - start) / (end - start))

    fun logoScale(progress: Float): Float = when {
        progress <= 0.18f -> between(progress, 0f, 0.18f, 0.62f, 1.16f)
        progress <= 0.34f -> between(progress, 0.18f, 0.34f, 1.16f, 0.91f)
        progress <= 0.49f -> between(progress, 0.34f, 0.49f, 0.91f, 1.08f)
        progress <= 0.63f -> between(progress, 0.49f, 0.63f, 1.08f, 0.98f)
        progress <= 0.76f -> between(progress, 0.63f, 0.76f, 0.98f, 1f)
        else -> 1f
    }
}
