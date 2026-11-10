/* Vibra (2026) — GPL-3.0. */
package app.vibra.algo

import app.vibra.algo.profile.bucketOf
import app.vibra.algo.signal.AdvanceCause
import app.vibra.algo.signal.AlgoOrigin
import app.vibra.algo.signal.Outcome
import app.vibra.algo.signal.QueueKind
import app.vibra.algo.signal.SignalSource
import app.vibra.algo.signal.classifyOutcome
import app.vibra.algo.signal.sourceOf
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class SignalsTest {
    private val threeMinutes = 180_000L

    @Test
    fun aNaturalEndCountsAsCompletedOnceEnoughWasHeard() {
        assertEquals(Outcome.COMPLETED, classifyOutcome(175_000, threeMinutes, AdvanceCause.AUTO))
        assertEquals(Outcome.COMPLETED, classifyOutcome(31_000, threeMinutes, AdvanceCause.CROSSFADE))
        assertEquals(Outcome.PARTIAL, classifyOutcome(5_000, threeMinutes, AdvanceCause.AUTO))
        // Half of a short track is enough even under thirty seconds.
        assertEquals(Outcome.COMPLETED, classifyOutcome(21_000, 40_000, AdvanceCause.AUTO))
    }

    @Test
    fun aNextIsAnEarlySkipASkipOrAListenDependingOnHowFarItGot() {
        assertEquals(Outcome.EARLY_SKIP, classifyOutcome(4_000, threeMinutes, AdvanceCause.USER_NEXT))
        assertEquals(Outcome.EARLY_SKIP, classifyOutcome(15_000, 600_000, AdvanceCause.USER_NEXT))
        assertEquals(Outcome.SKIP, classifyOutcome(60_000, threeMinutes, AdvanceCause.USER_NEXT))
        assertEquals(Outcome.COMPLETED, classifyOutcome(150_000, threeMinutes, AdvanceCause.USER_NEXT))
    }

    @Test
    fun leavingForAnotherChoiceIsNeverANegative() {
        for (cause in listOf(AdvanceCause.USER_JUMP, AdvanceCause.NEW_QUEUE, AdvanceCause.USER_PREV)) {
            assertEquals(Outcome.PARTIAL, classifyOutcome(3_000, threeMinutes, cause))
            assertEquals(Outcome.COMPLETED, classifyOutcome(170_000, threeMinutes, cause))
        }
    }

    @Test
    fun anUnexplainedJumpSaysNothing() {
        assertNull(classifyOutcome(3_000, threeMinutes, AdvanceCause.RECOVERY))
        assertNull(classifyOutcome(170_000, threeMinutes, AdvanceCause.UNKNOWN))
    }

    @Test
    fun anUnknownDurationFallsBackToPlayedTime() {
        assertEquals(Outcome.COMPLETED, classifyOutcome(40_000, 0, AdvanceCause.AUTO))
        assertEquals(Outcome.EARLY_SKIP, classifyOutcome(4_000, 0, AdvanceCause.USER_NEXT))
        assertEquals(Outcome.SKIP, classifyOutcome(40_000, 0, AdvanceCause.USER_NEXT))
        assertEquals(Outcome.COMPLETED, classifyOutcome(130_000, -1, AdvanceCause.USER_NEXT))
    }

    @Test
    fun theSourceOfATrackFollowsWhoPlacedIt() {
        val song = MediaMetadata("a", "A", emptyList(), 180)
        assertEquals(SignalSource.USER_PICK, sourceOf(song, firstOfQueue = true, QueueKind.RADIO))
        assertEquals(SignalSource.USER_PICK, sourceOf(song.copy(userQueued = true), false, QueueKind.RADIO))
        assertEquals(SignalSource.RADIO_YT, sourceOf(song, false, QueueKind.RADIO))
        assertEquals(SignalSource.RADIO_YT, sourceOf(song.copy(algoOrigin = AlgoOrigin.RADIO), false, QueueKind.LIST))
        assertEquals(SignalSource.ENGINE, sourceOf(song.copy(algoOrigin = AlgoOrigin.ENGINE), false, QueueKind.RADIO))
        assertEquals(SignalSource.FOR_YOU, sourceOf(song, false, QueueKind.FOR_YOU))
        assertEquals(SignalSource.LIST, sourceOf(song, false, QueueKind.LIST))
    }

    @Test
    fun theWeekIsCutIntoEightMoments() {
        // 2026-11-09 is a Monday.
        assertEquals(1, bucketOf(LocalDateTime.of(2026, 11, 9, 8, 0)))
        assertEquals(2, bucketOf(LocalDateTime.of(2026, 11, 9, 13, 0)))
        assertEquals(3, bucketOf(LocalDateTime.of(2026, 11, 9, 19, 0)))
        assertEquals(4, bucketOf(LocalDateTime.of(2026, 11, 9, 23, 30)))
        // After midnight the night still belongs to the day before.
        assertEquals(4, bucketOf(LocalDateTime.of(2026, 11, 10, 2, 0)))
        assertEquals(5, bucketOf(LocalDateTime.of(2026, 11, 14, 9, 0)))
        assertEquals(7, bucketOf(LocalDateTime.of(2026, 11, 15, 20, 0)))
        // Friday night is already the weekend, Sunday night is not.
        assertEquals(8, bucketOf(LocalDateTime.of(2026, 11, 13, 23, 0)))
        assertEquals(8, bucketOf(LocalDateTime.of(2026, 11, 15, 1, 0)))
        assertEquals(4, bucketOf(LocalDateTime.of(2026, 11, 15, 23, 0)))
    }
}
