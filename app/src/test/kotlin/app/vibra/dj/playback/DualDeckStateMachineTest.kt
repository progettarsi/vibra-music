/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.playback

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DualDeckStateMachineTest {
    @Test
    fun `full lifecycle swaps active deck without reset and finishes tail cleanly`() {
        val sm = DualDeckStateMachine()
        sm.setActiveItem(100L)
        assertEquals(DualDeckPhase.IDLE_SINGLE, sm.phase)
        assertEquals(0, sm.activeDeckIndex)

        assertTrue(sm.onArmStandby(targetCanonicalIndex = 1, targetUid = 101L, targetMediaId = "B", plannedOutStartMs = 150_000L))
        assertEquals(DualDeckPhase.ARMED_STANDBY, sm.phase)

        assertTrue(sm.onStartPreCommitMix(targetCanonicalIndex = 1, targetUid = 101L, targetMediaId = "B", plannedOutStartMs = 150_000L))
        assertEquals(DualDeckPhase.PRE_COMMIT_MIX, sm.phase)

        val reason = sm.onCommitRoleSwap(hasTailRemaining = true, repeatMode = Player.REPEAT_MODE_OFF)
        assertEquals(Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, reason)
        assertEquals(1, sm.activeDeckIndex)
        assertEquals(0, sm.secondaryDeckIndex)
        assertEquals(101L, sm.activeUid)
        assertEquals(DualDeckPhase.POST_COMMIT_TAIL, sm.phase)

        sm.onTailFinished()
        assertEquals(DualDeckPhase.IDLE_SINGLE, sm.phase)
        assertEquals(1, sm.activeDeckIndex)
    }

    @Test
    fun `repeat mode one emits REPEAT transition reason so ProgressivePlayer forwards it`() {
        val sm = DualDeckStateMachine()
        sm.setActiveItem(42L)
        sm.onStartPreCommitMix(targetCanonicalIndex = 0, targetUid = 42L, targetMediaId = "A", plannedOutStartMs = 170_000L)

        val reason = sm.onCommitRoleSwap(hasTailRemaining = false, repeatMode = Player.REPEAT_MODE_ONE)
        assertEquals(Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT, reason)
        assertEquals(DualDeckPhase.IDLE_SINGLE, sm.phase)
        assertEquals(1, sm.activeDeckIndex)
    }

    @Test
    fun `pause and resume in PRE_COMMIT_MIX vs POST_COMMIT_TAIL behave deterministically`() {
        val sm = DualDeckStateMachine()
        sm.setActiveItem(1L)
        sm.onStartPreCommitMix(1, 2L, "B", 120_000L)

        assertEquals(DualDeckAction.PauseBoth, sm.onPause())
        assertEquals(DualDeckPhase.PRE_COMMIT_MIX, sm.phase)
        assertEquals(DualDeckAction.ResumeBoth, sm.onResume())
        assertEquals(DualDeckPhase.PRE_COMMIT_MIX, sm.phase)

        sm.onCommitRoleSwap(hasTailRemaining = true, repeatMode = Player.REPEAT_MODE_OFF)
        val pauseTail = sm.onPause()
        assertTrue(pauseTail is DualDeckAction.PauseActiveAndFadeOutExiting)
        assertEquals(DualDeckPhase.IDLE_SINGLE, sm.phase)
    }

    @Test
    fun `seek before outStartMs in PRE_COMMIT_MIX re-arms standby while seek in POST_COMMIT_TAIL kills tail`() {
        val sm = DualDeckStateMachine()
        sm.setActiveItem(1L)
        sm.onStartPreCommitMix(1, 2L, "B", 150_000L)

        val rearm = sm.onSeekWithinCurrent(positionMs = 100_000L)
        assertTrue(rearm is DualDeckAction.FadeOutStandbyAndRearm)
        assertEquals(DualDeckPhase.ARMED_STANDBY, sm.phase)

        sm.onStartPreCommitMix(1, 2L, "B", 150_000L)
        sm.onCommitRoleSwap(hasTailRemaining = true, repeatMode = Player.REPEAT_MODE_OFF)
        val seekB = sm.onSeekWithinCurrent(positionMs = 30_000L)
        assertTrue(seekB is DualDeckAction.FadeOutExitingAndSeekActive)
        assertEquals(DualDeckPhase.IDLE_SINGLE, sm.phase)
    }

    @Test
    fun `skip next in PRE_COMMIT_MIX triggers InstantSmartCommit and in POST_COMMIT_TAIL advances cleanly`() {
        val sm = DualDeckStateMachine()
        sm.setActiveItem(1L)
        sm.onStartPreCommitMix(1, 2L, "B", 150_000L)

        val instant = sm.onSkipNext(requestedTargetIndex = 1)
        assertEquals(DualDeckAction.InstantSmartCommit(160L), instant)

        sm.onCommitRoleSwap(hasTailRemaining = true, repeatMode = Player.REPEAT_MODE_OFF)
        val advance = sm.onSkipNext(requestedTargetIndex = 2)
        assertTrue(advance is DualDeckAction.FadeOutExitingAndAdvanceActive)
        assertEquals(DualDeckPhase.IDLE_SINGLE, sm.phase)
    }

    @Test
    fun `refill queue mutation in POST_COMMIT_TAIL preserves exitingDeck tail when active uid unchanged`() {
        val sm = DualDeckStateMachine()
        sm.setActiveItem(10L)
        sm.onStartPreCommitMix(1, 11L, "B", 140_000L)
        sm.onCommitRoleSwap(hasTailRemaining = true, repeatMode = Player.REPEAT_MODE_OFF)

        // ProgressivePlayer.refill() changes future window items while active uid remains 11L
        val action = sm.onQueueMutated(newCurrentUid = 11L, newNextUid = 99L)
        assertEquals(DualDeckAction.KeepExitingTailAlive, action)
        assertEquals(DualDeckPhase.POST_COMMIT_TAIL, sm.phase)
    }

    @Test
    fun `queue mutation in PRE_COMMIT_MIX invalidates standby only if next uid changed`() {
        val sm = DualDeckStateMachine()
        sm.setActiveItem(10L)
        sm.onStartPreCommitMix(1, 11L, "B", 140_000L)

        assertEquals(DualDeckAction.None, sm.onQueueMutated(newCurrentUid = 10L, newNextUid = 11L))
        assertEquals(DualDeckPhase.PRE_COMMIT_MIX, sm.phase)

        val invalidated = sm.onQueueMutated(newCurrentUid = 10L, newNextUid = 77L)
        assertTrue(invalidated is DualDeckAction.FadeOutStandbyAndInvalidate)
        assertEquals(DualDeckPhase.IDLE_SINGLE, sm.phase)
    }

    @Test
    fun `physicalSpeed combines user speed and dj ratio within safe bounds`() {
        assertEquals(1.26f, DualDeckStateMachine.physicalSpeed(1.2f, 1.05f), 1e-4f)
        assertEquals(2.0f, DualDeckStateMachine.physicalSpeed(2.0f, 1.06f), 1e-4f)
        assertEquals(0.5f, DualDeckStateMachine.physicalSpeed(0.5f, 0.94f), 1e-4f)
    }

    @Test
    fun `window-edge refill skip next updates standby target index and triggers InstantSmartCommit`() {
        val sm = DualDeckStateMachine()
        sm.setActiveItem(100L)
        sm.onStartPreCommitMix(targetCanonicalIndex = 90, targetUid = 101L, targetMediaId = "B", plannedOutStartMs = 150_000L)

        // ProgressivePlayer window shift re-centers target B from index 90 to index 50
        sm.updateStandbyTargetIndex(50)
        assertEquals(50, sm.standbyTargetIndex)
        assertEquals(DualDeckAction.InstantSmartCommit(160L), sm.onSkipNext(requestedTargetIndex = 50))
    }

    @Test
    fun `cast connection aborts any active dual-deck phase cleanly`() {
        val sm = DualDeckStateMachine()
        sm.setActiveItem(1L)
        sm.onStartPreCommitMix(1, 2L, "B", 140_000L)

        assertEquals(DualDeckAction.AbortAll, sm.onCastConnected())
        assertEquals(DualDeckPhase.IDLE_SINGLE, sm.phase)
        assertEquals(DualDeckAction.None, sm.onCastConnected())
    }
}
