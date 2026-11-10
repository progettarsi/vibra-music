/* Vibra (2026) — GPL-3.0. */
package app.vibra.algo

import app.vibra.algo.db.HistoryPlay
import app.vibra.algo.db.LikedSongRef
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ExploreState
import app.vibra.algo.profile.GLOBAL_BUCKET
import app.vibra.algo.profile.applyDelta
import app.vibra.algo.profile.backfill
import app.vibra.algo.profile.decayed
import app.vibra.algo.profile.deltasFor
import app.vibra.algo.profile.discoverySlots
import app.vibra.algo.profile.exploreEvidence
import app.vibra.algo.profile.explorePrior
import app.vibra.algo.profile.outcomeDelta
import app.vibra.algo.profile.sampleBeta
import app.vibra.algo.profile.updateExplore
import app.vibra.algo.session.SessionEvent
import app.vibra.algo.session.SessionState
import app.vibra.algo.session.cosine
import app.vibra.algo.session.featureVector
import app.vibra.algo.session.reduce
import app.vibra.algo.signal.Outcome
import app.vibra.algo.signal.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Random

class ProfileTest {
    private val day = AlgoTuning.DAY_MS

    @Test
    fun aScoreHalvesEveryHalfLife() {
        assertEquals(1.0, decayed(2.0, 45 * day, 45 * day), 1e-9)
        assertEquals(2.0, decayed(2.0, 0, 45 * day), 1e-9)
        assertEquals(2.0, decayed(2.0, -5, 45 * day), 1e-9)
    }

    @Test
    fun aDeltaIsAddedToTheDecayedScore() {
        val first = applyDelta(null, 1.0, 0, 45 * day)
        val second = applyDelta(first, -0.6, 45 * day, 45 * day)
        assertEquals(0.5 - 0.6, second.score, 1e-9)
        assertEquals(1.0, second.pos, 1e-9)
        assertEquals(0.6, second.neg, 1e-9)
    }

    @Test
    fun anOutcomeSpreadsToArtistsAndTagsMoreQuietly() {
        val deltas = deltasFor("s", listOf("a1", "a2", "a1"), mapOf("chill" to 1f, "indie" to 0.5f), 1.0)
        assertEquals(1.0, deltas.single { it.kind == AffinityKind.SONG }.delta, 1e-9)
        assertEquals(2, deltas.count { it.kind == AffinityKind.ARTIST })
        assertEquals(0.5, deltas.first { it.kind == AffinityKind.ARTIST }.delta, 1e-9)
        assertEquals(0.3, deltas.single { it.ref == "chill" }.delta, 1e-6)
        assertEquals(0.15, deltas.single { it.ref == "indie" }.delta, 1e-6)
        assertTrue(deltasFor("s", listOf("a"), emptyMap(), 0.0).isEmpty())
    }

    @Test
    fun skippingAPickedSongWeighsLessThanSkippingAProposal() {
        assertTrue(
            outcomeDelta(Outcome.EARLY_SKIP, SignalSource.USER_PICK) > outcomeDelta(Outcome.EARLY_SKIP, SignalSource.RADIO_YT),
        )
        assertTrue(outcomeDelta(Outcome.LIKED, SignalSource.OTHER) > outcomeDelta(Outcome.COMPLETED, SignalSource.OTHER))
        assertEquals(0.0, outcomeDelta(Outcome.PARTIAL, SignalSource.LIST, 0.1), 1e-9)
    }

    @Test
    fun someoneWhoRepeatsStartsWithFewDiscoveries() {
        val repeats = explorePrior(distinctSongs = 4, plays = 400)
        val varied = explorePrior(distinctSongs = 380, plays = 400)
        assertEquals(AlgoTuning.EXPLORE_MIN, repeats.mean, 1e-9)
        assertTrue(varied.mean > 0.3)
        assertEquals(AlgoTuning.EXPLORE_PRIOR_STRENGTH, varied.alpha + varied.beta, 1e-9)
    }

    @Test
    fun acceptedDiscoveriesRaiseTheShareAndRejectedOnesLowerIt() {
        var open = explorePrior(50, 100)
        var closed = open
        repeat(20) {
            open = updateExplore(open, exploreEvidence(Outcome.COMPLETED))
            closed = updateExplore(closed, exploreEvidence(Outcome.EARLY_SKIP))
        }
        assertTrue(open.mean > 0.7)
        assertTrue(closed.mean < 0.05)
        assertEquals(open, updateExplore(open, exploreEvidence(Outcome.PARTIAL)))
    }

    @Test
    fun theSampledShareFollowsTheEvidenceAndStaysUnderTheCap() {
        val random = Random(7)
        val mean = (1..4_000).map { sampleBeta(2.0, 6.0, random) }.average()
        assertEquals(0.25, mean, 0.02)
        val slots = (1..500).map { discoverySlots(ExploreState(50.0, 1.0), 10, random) }
        assertTrue(slots.all { it <= 4 })
        assertTrue((1..500).map { discoverySlots(ExploreState(0.1, 30.0), 10, random) }.average() < 0.3)
        assertEquals(0, discoverySlots(ExploreState(5.0, 5.0), 0, random))
    }

    private fun event(
        id: String,
        outcome: Outcome,
        at: Long,
        tags: Map<String, Float> = emptyMap(),
        artist: String = "artist-$id",
        source: SignalSource = SignalSource.RADIO_YT,
        discovery: Boolean = false,
    ) = SessionEvent(id, listOf(artist), featureVector(listOf(artist), tags), null, outcome, source, discovery, at)

    @Test
    fun theSessionLeansTowardsWhatWasAcceptedAndAwayFromWhatWasSkipped() {
        var session = SessionState()
        session = reduce(session, event("a", Outcome.COMPLETED, 1_000, mapOf("chill" to 1f)))
        session = reduce(session, event("b", Outcome.EARLY_SKIP, 2_000, mapOf("metal" to 1f)))
        val chill = featureVector(listOf("x"), mapOf("chill" to 1f))
        val metal = featureVector(listOf("y"), mapOf("metal" to 1f))
        assertTrue(cosine(chill, session.liked) > cosine(metal, session.liked))
        assertTrue(cosine(metal, session.disliked) > cosine(chill, session.disliked))
        assertEquals(1, session.skipStreak)
        assertEquals(1, session.radioSkipStreak)
        assertTrue("b" in session.skipped)
        assertTrue("a" in session.completed)
        assertEquals("a", session.bestAccepted)
        assertEquals(listOf("a", "b"), session.recent)
    }

    @Test
    fun aCompletedTrackEndsTheSkipStreak() {
        var session = SessionState()
        session = reduce(session, event("a", Outcome.SKIP, 1_000))
        session = reduce(session, event("b", Outcome.SKIP, 2_000))
        assertEquals(2, session.radioSkipStreak)
        session = reduce(session, event("c", Outcome.COMPLETED, 3_000))
        assertEquals(0, session.skipStreak)
        assertEquals(0, session.radioSkipStreak)
    }

    @Test
    fun twoSkippedDiscoveriesPauseDiscoveriesForAWhile() {
        var session = SessionState()
        session = reduce(session, event("a", Outcome.SKIP, 1_000, discovery = true))
        assertEquals(0, session.discoveryCooldown)
        session = reduce(session, event("b", Outcome.EARLY_SKIP, 2_000, discovery = true))
        assertEquals(AlgoTuning.DISCOVERY_COOLDOWN_TRACKS, session.discoveryCooldown)
        repeat(AlgoTuning.DISCOVERY_COOLDOWN_TRACKS) {
            session = reduce(session, event("c$it", Outcome.COMPLETED, 3_000L + it))
        }
        assertEquals(0, session.discoveryCooldown)
    }

    @Test
    fun aLongPauseStartsANewSession() {
        var session = reduce(SessionState(), event("a", Outcome.SKIP, 1_000))
        val first = session.id
        session = reduce(session, event("b", Outcome.COMPLETED, 1_000 + AlgoTuning.SESSION_IDLE_MS + 1))
        assertNotEquals(first, session.id)
        assertFalse("a" in session.skipped)
        assertEquals(listOf("b"), session.recent)
    }

    @Test
    fun removingFromTheQueueIsNegativeButDoesNotCountAsAPlay() {
        val session = reduce(SessionState(), event("a", Outcome.QUEUE_REMOVED, 1_000))
        assertTrue("a" in session.skipped)
        assertTrue(session.recent.isEmpty())
        assertEquals(0, session.skipStreak)
    }

    @Test
    fun theHistoryBecomesAFirstProfile() {
        val zone = ZoneId.of("UTC")
        fun stored(time: LocalDateTime) = time.toInstant(ZoneOffset.UTC).toEpochMilli()
        val now = stored(LocalDateTime.of(2026, 11, 10, 12, 0))
        val monday = LocalDateTime.of(2026, 11, 9, 8, 0)
        val plays =
            List(10) { HistoryPlay("loved", stored(monday.minusDays(it.toLong())), 170_000, 180) } +
                HistoryPlay("tried", stored(monday), 35_000, 240)
        val result = backfill(plays, mapOf("loved" to listOf("artist")), listOf(LikedSongRef("liked", null)), now, zone)
        fun score(kind: AffinityKind, ref: String, bucket: Int) =
            result.affinities.firstOrNull { it.kind == kind.code && it.ref == ref && it.bucket == bucket }?.score ?: 0.0
        assertTrue(score(AffinityKind.SONG, "loved", GLOBAL_BUCKET) > 5.0)
        assertTrue(score(AffinityKind.ARTIST, "artist", GLOBAL_BUCKET) > 2.5)
        // Weekday mornings (bucket 1) and weekend mornings (bucket 5) both saw it.
        assertTrue(score(AffinityKind.SONG, "loved", 1) > 0.0)
        assertTrue(score(AffinityKind.SONG, "loved", 5) > 0.0)
        assertEquals(0.0, score(AffinityKind.SONG, "tried", GLOBAL_BUCKET), 1e-9)
        assertEquals(3.0, score(AffinityKind.SONG, "liked", GLOBAL_BUCKET), 1e-9)
        // Eleven plays of two songs: a listener who repeats.
        assertTrue(result.explore.single().let { it.alpha / (it.alpha + it.beta) } < 0.1)
    }
}
