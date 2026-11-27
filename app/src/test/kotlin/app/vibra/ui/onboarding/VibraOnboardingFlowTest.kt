/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.onboarding

import moe.rukamori.archivetune.constants.HomeStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraOnboardingFlowTest {
    @Test
    fun `unauthenticated flow includes PickArtists in expected order`() {
        val state = OnboardingUiState()
        assertFalse(state.anyConnected)
        assertEquals(
            listOf(
                OnboardingStep.Welcome,
                OnboardingStep.Import,
                OnboardingStep.PickArtists,
                OnboardingStep.Permissions,
                OnboardingStep.HowItWorks,
                OnboardingStep.ChooseHome,
            ),
            state.steps,
        )
    }

    @Test
    fun `connected YouTube or Spotify account skips PickArtists`() {
        val ytState = OnboardingUiState(youTubeConnected = true)
        assertTrue(ytState.anyConnected)
        assertFalse(OnboardingStep.PickArtists in ytState.steps)

        val spState = OnboardingUiState(spotifyConnected = true)
        assertTrue(spState.anyConnected)
        assertFalse(OnboardingStep.PickArtists in spState.steps)
    }

    @Test
    fun `restoring backup skips PickArtists and default HomeStyle is VIBRA`() {
        val restored = OnboardingUiState(backupRestored = true)
        assertFalse(OnboardingStep.PickArtists in restored.steps)
        assertEquals(HomeStyle.VIBRA, restored.selectedHomeStyle)
    }
}
