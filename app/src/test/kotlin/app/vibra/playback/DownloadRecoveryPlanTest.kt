/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.playback

import org.junit.Assert.*
import org.junit.Test

class DownloadRecoveryPlanTest {
    @Test fun anonymousDownloadTriesEachStageOnceAndStops() {
        val plan = DownloadRecoveryPlan(false)
        val seen = mutableListOf(plan.stage)
        while (plan.advance()) seen += plan.stage
        assertEquals(listOf(PlaybackStage.DIRECT, PlaybackStage.REFRESHED, PlaybackStage.INVIDIOUS, PlaybackStage.PIPED), seen)
        assertTrue(plan.exhausted)
        assertFalse(plan.advance())
    }

    @Test fun signedInDownloadHasOneAnonymousRetryAndIndependentState() {
        val first = DownloadRecoveryPlan(true)
        val second = DownloadRecoveryPlan(true)
        assertTrue(first.advance())
        assertTrue(first.advance())
        assertEquals(PlaybackStage.ANONYMOUS, first.stage)
        assertEquals(PlaybackStage.DIRECT, second.stage)
        assertFalse(second.exhausted)
    }

    @Test fun externalPreferredPlanFallsBackToYouTubeDirectBeforeRefreshedAndStops() {
        val plan = DownloadRecoveryPlan(signedIn = false, preferExternal = true, allowYouTubeFallback = true)
        assertTrue(plan.shouldTryExternal)
        assertEquals(PlaybackStage.DIRECT, plan.stage)

        // Exiting external phase without active source lands on YouTube DIRECT, not REFRESHED.
        assertTrue(plan.advance())
        assertFalse(plan.shouldTryExternal)
        assertEquals(PlaybackStage.DIRECT, plan.stage)

        val youtubeStages = mutableListOf(plan.stage)
        while (plan.advance()) youtubeStages += plan.stage
        assertEquals(
            listOf(PlaybackStage.DIRECT, PlaybackStage.REFRESHED, PlaybackStage.INVIDIOUS, PlaybackStage.PIPED),
            youtubeStages,
        )
        assertTrue(plan.exhausted)
        assertFalse(plan.shouldTryExternal)
        assertFalse(plan.advance())
    }

    @Test fun externalFailuresTrackSkipIdsAndRespectMaxExternalFailuresBound() {
        val plan =
            DownloadRecoveryPlan(
                signedIn = false,
                preferExternal = true,
                allowYouTubeFallback = true,
                maxExternalFailures = 2,
            )

        plan.markExternalActive("mod-a")
        val first = plan.advanceWithFailure()
        assertTrue(first.advanced)
        assertEquals("mod-a", first.failedExternalSourceId)
        assertTrue(plan.shouldTryExternal)
        assertEquals(setOf("mod-a"), plan.failedExternalIds())

        plan.markExternalActive("mod-b")
        val second = plan.advanceWithFailure()
        assertTrue(second.advanced)
        assertEquals("mod-b", second.failedExternalSourceId)
        // Reached maxExternalFailures: exit external phase and enter YouTube DIRECT.
        assertFalse(plan.shouldTryExternal)
        assertEquals(PlaybackStage.DIRECT, plan.stage)
        assertEquals(setOf("mod-a", "mod-b"), plan.failedExternalIds())
    }

    @Test fun externalOnlyPlanExhaustsWithoutTouchingYouTubeWhenFallbackDisabled() {
        val plan =
            DownloadRecoveryPlan(
                signedIn = true,
                preferExternal = true,
                allowYouTubeFallback = false,
                maxExternalFailures = 2,
            )

        plan.markExternalActive("mod-a")
        val first = plan.advanceWithFailure()
        assertTrue(first.advanced)
        assertEquals("mod-a", first.failedExternalSourceId)
        assertTrue(plan.shouldTryExternal)

        plan.markExternalActive("mod-b")
        val second = plan.advanceWithFailure()
        assertFalse(second.advanced)
        assertEquals("mod-b", second.failedExternalSourceId)
        assertTrue(plan.exhausted)
        assertFalse(plan.shouldTryExternal)
        assertFalse(plan.advance())
    }

    @Test fun markExternalUnavailableKeepsYouTubeDirectOrExhaustsWhenDisabled() {
        val withFallback = DownloadRecoveryPlan(signedIn = false, preferExternal = true, allowYouTubeFallback = true)
        withFallback.markExternalUnavailable()
        assertFalse(withFallback.shouldTryExternal)
        assertFalse(withFallback.exhausted)
        assertEquals(PlaybackStage.DIRECT, withFallback.stage)

        val noFallback = DownloadRecoveryPlan(signedIn = false, preferExternal = true, allowYouTubeFallback = false)
        noFallback.markExternalUnavailable()
        assertFalse(noFallback.shouldTryExternal)
        assertTrue(noFallback.exhausted)
        assertFalse(noFallback.advance())
    }

    @Test fun disabledExternalAndDisabledYouTubeStartsExhausted() {
        val plan = DownloadRecoveryPlan(signedIn = false, preferExternal = false, allowYouTubeFallback = false)
        assertTrue(plan.exhausted)
        assertFalse(plan.shouldTryExternal)
        assertFalse(plan.advance())
    }
}
