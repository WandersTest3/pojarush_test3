package net.pl.peak.ui

import org.junit.Assert.*
import org.junit.Test

class LauncherMotionTest {
    @Test fun launcherClockIsAlwaysNormalSpeed() {
        assertEquals(1f, LauncherMotionDurationScale.scaleFactor, 0f)
    }

    @Test fun introStartsCoveredAndEndsWithLauncherVisible() {
        assertEquals(0f, LauncherIntroTimeline.logoAlpha(0f), 0f)
        assertEquals(1f, LauncherIntroTimeline.coverAlpha(0f), 0f)
        assertEquals(0f, LauncherIntroTimeline.contentAlpha(0f), 0f)
        assertEquals(1f, LauncherIntroTimeline.logoAlpha(0.5f), 0f)
        assertEquals(0f, LauncherIntroTimeline.contentAlpha(0.5f), 0f)
        assertEquals(1f, LauncherIntroTimeline.contentAlpha(1f), 0.00001f)
        assertEquals(0f, LauncherIntroTimeline.coverAlpha(1f), 0.00001f)
        assertEquals(1f, LauncherIntroTimeline.logoScale(1f), 0.00001f)
    }

    @Test fun timelineIsBoundedAndCrossfadeIsContinuous() {
        for (step in 0..100) {
            val progress = step / 100f
            assertTrue(LauncherIntroTimeline.logoAlpha(progress) in 0f..1f)
            assertTrue(LauncherIntroTimeline.logoScale(progress) in 0.62f..1.16f)
            assertEquals(1f, LauncherIntroTimeline.coverAlpha(progress) + LauncherIntroTimeline.contentAlpha(progress), 0.00001f)
        }
        assertEquals(1.16f, LauncherIntroTimeline.logoScale(0.18f), 0.00001f)
        assertEquals(0.91f, LauncherIntroTimeline.logoScale(0.34f), 0.00001f)
        assertEquals(1.08f, LauncherIntroTimeline.logoScale(0.49f), 0.00001f)
        assertEquals(1f, LauncherIntroTimeline.logoScale(0.76f), 0.00001f)
        assertTrue(LauncherIntroTimeline.DURATION_MS in 2000..3000)
    }
}
