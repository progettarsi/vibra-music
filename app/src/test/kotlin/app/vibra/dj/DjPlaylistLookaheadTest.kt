/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.db.DjTrackProfileEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class DjPlaylistLookaheadTest {
    private fun curve(len: Int, level: Float): ByteArray {
        val byteVal = (level.coerceIn(0f, 1f) * 255f).roundToInt().toByte()
        return ByteArray(len) { byteVal }
    }

    private fun profile(
        id: String,
        bpm: Double? = 124.0,
        tailBpm: Double? = bpm,
        headBpm: Double? = bpm,
        camelotKey: Int = 7, // 8A
        keyConfidence: Float = 0.85f,
        beatConfidence: Float = 0.82f,
        gridJitterMs: Float = 2.5f,
        tailEnergy: Float = 0.70f,
        headEnergy: Float = 0.70f,
        tailPerc: Float = 0.45f,
        headPerc: Float = 0.45f,
        lufs: Float = -14.0f,
        inVocalEntryMs: Long? = 12_000L,
        inFullDropMs: Long? = null,
        lastVocalEndMs: Long? = 185_000L,
        durationMs: Long = 200_000L,
    ): DjTrackProfileEntity =
        DjTrackProfileEntity(
            mediaId = id,
            schemaVersion = DjTrackProfileEntity.CURRENT_SCHEMA_VERSION,
            analyzedAt = 1_000L,
            durationMs = durationMs,
            bpm = bpm,
            tailBpm = tailBpm,
            headBpm = headBpm,
            tailBeatCount = 48,
            headBeatCount = 48,
            beatConfidence = beatConfidence,
            gridJitterMs = gridJitterMs,
            tailFirstBeatSec = 140.0,
            headFirstBeatSec = 0.5,
            tailDownbeatMod4 = 0,
            headDownbeatMod4 = 0,
            firstAudibleMs = 200L,
            inVocalEntryMs = inVocalEntryMs,
            inFullDropMs = inFullDropMs,
            lastVocalEndMs = lastVocalEndMs,
            outMixableStartMs = 186_000L,
            tailQuietStartMs = 197_000L,
            naturalFadeSlopeDb = 0.0f,
            headLufs = lufs,
            tailLufs = lufs,
            camelotKey = camelotKey,
            keyConfidence = keyConfidence,
            tailCurveStartMs = 140_000L,
            headCurveStartMs = 0L,
            tailChroma12 = ByteArray(12),
            headChroma12 = ByteArray(12),
            tailEnergyCurve = curve(40, tailEnergy),
            tailVocalCurve = ByteArray(0),
            tailPercCurve = curve(40, tailPerc),
            headEnergyCurve = curve(40, headEnergy),
            headVocalCurve = ByteArray(0),
            headPercCurve = curve(40, headPerc),
        )

    @Test
    fun `lookahead builds smooth 4-track BPM, Camelot, and energy progression over scrambled queue`() {
        val anchor = profile("anchor", bpm = 120.0, camelotKey = 7, tailEnergy = 0.65f) // 8A

        // Scrambled queue with near-equal AlgoEngine taste scores:
        // "clash" (92 BPM, tritone 2A, ambient) sits at index 0 in baseline order!
        val profiles = listOf(
            profile("clash", bpm = 92.0, camelotKey = 1, headEnergy = 0.25f, tailEnergy = 0.25f, headPerc = 0.12f, tailPerc = 0.12f),
            profile("step3", bpm = 128.0, camelotKey = 9, headEnergy = 0.78f, tailEnergy = 0.80f), // 10A
            profile("step1", bpm = 122.0, camelotKey = 7, headEnergy = 0.68f, tailEnergy = 0.70f), // 8A
            profile("step4", bpm = 131.0, camelotKey = 10, headEnergy = 0.82f, tailEnergy = 0.84f), // 11A
            profile("step2", bpm = 125.0, camelotKey = 8, headEnergy = 0.73f, tailEnergy = 0.75f), // 9A
            profile("clash2", bpm = 85.0, camelotKey = 2, headEnergy = 0.20f, tailEnergy = 0.20f, headPerc = 0.10f, tailPerc = 0.10f),
        )
        val candidates = profiles.mapIndexed { idx, p ->
            LookaheadCandidate(mediaId = p.mediaId, baseScore = 0.90 - idx * 0.002, artistIds = listOf("artist_$idx"))
        }

        val plan =
            DjPlaylistLookahead.planIndices(
                anchorProfile = anchor,
                previousArtists = listOf("anchor_artist"),
                candidates = candidates,
                profilesById = profiles.associateBy { it.mediaId },
                style = AutoDjStyle.DYNAMIC,
                horizon = 4,
            )

        assertTrue("Expected lookahead to improve scrambled queue", plan.improved)
        assertEquals(4, plan.horizonCount)
        val headIds = plan.orderedIndices.take(4).map { candidates[it].mediaId }
        assertEquals(listOf("step1", "step2", "step3", "step4"), headIds)
        assertTrue("Expected high mean transition quality (> 0.80), got ${plan.meanTransitionQuality}", plan.meanTransitionQuality > 0.80)
    }

    @Test
    fun `lookahead never overrides strongly preferred listener taste for a low-scoring track`() {
        val anchor = profile("anchor", bpm = 124.0, camelotKey = 7)
        val profiles = listOf(
            profile("loved_pop", bpm = 105.0, camelotKey = 2),      // strong listener favorite
            profile("liked_1", bpm = 124.0, camelotKey = 7),
            profile("liked_2", bpm = 125.0, camelotKey = 8),
            profile("disliked_match", bpm = 124.0, camelotKey = 7), // perfect DJ match, terrible taste score
        )
        val candidates = listOf(
            LookaheadCandidate("loved_pop", baseScore = 1.65, artistIds = listOf("a0")),
            LookaheadCandidate("liked_1", baseScore = 1.10, artistIds = listOf("a1")),
            LookaheadCandidate("liked_2", baseScore = 1.05, artistIds = listOf("a2")),
            LookaheadCandidate("disliked_match", baseScore = 0.25, artistIds = listOf("a3")),
        )

        val plan =
            DjPlaylistLookahead.planIndices(
                anchorProfile = anchor,
                previousArtists = listOf("anchor_a"),
                candidates = candidates,
                profilesById = profiles.associateBy { it.mediaId },
                horizon = 3,
            )

        val headIds = plan.orderedIndices.take(3).map { candidates[it].mediaId }
        assertTrue("Strong favorite must remain in the top 3", "loved_pop" in headIds)
        assertFalse("Low-scoring disliked track must never hijack top 3", "disliked_match" in headIds)
    }

    @Test
    fun `lookahead respects artist separation and discovery pacing`() {
        val anchor = profile("anchor", bpm = 124.0, camelotKey = 7)
        val profiles = listOf(
            profile("same_artist", bpm = 124.0, camelotKey = 7),
            profile("disc_1", bpm = 124.0, camelotKey = 7),
            profile("disc_2", bpm = 125.0, camelotKey = 7),
            profile("safe_a", bpm = 125.0, camelotKey = 8),
            profile("safe_b", bpm = 126.0, camelotKey = 8),
            profile("safe_c", bpm = 127.0, camelotKey = 9),
        )
        val candidates = listOf(
            LookaheadCandidate("same_artist", baseScore = 0.92, artistIds = listOf("anchor_artist"), discovery = false),
            LookaheadCandidate("safe_a", baseScore = 0.91, artistIds = listOf("art_sa"), discovery = false),
            LookaheadCandidate("disc_1", baseScore = 0.90, artistIds = listOf("art_d1"), discovery = true),
            LookaheadCandidate("safe_b", baseScore = 0.89, artistIds = listOf("art_sb"), discovery = false),
            LookaheadCandidate("disc_2", baseScore = 0.88, artistIds = listOf("art_d2"), discovery = true),
            LookaheadCandidate("safe_c", baseScore = 0.87, artistIds = listOf("art_sc"), discovery = false),
        )

        val plan =
            DjPlaylistLookahead.planIndices(
                anchorProfile = anchor,
                previousArtists = listOf("anchor_artist"),
                candidates = candidates,
                profilesById = profiles.associateBy { it.mediaId },
                horizon = 4,
            )

        val head = plan.orderedIndices.take(4).map { candidates[it] }
        assertFalse("Slot 0 must not repeat anchor's artist", "anchor_artist" in head[0].artistIds)
        assertFalse("Slot 0 must not open on a discovery", head[0].discovery)
        for (i in 1 until head.size) {
            assertFalse(
                "Back-to-back discoveries forbidden at $i",
                head[i - 1].discovery && head[i].discovery,
            )
        }
    }

    @Test
    fun `unanalyzed high-taste track is not buried behind lower-taste cached tracks`() {
        val anchor = profile("anchor", bpm = 124.0, camelotKey = 7)
        val profiles = mapOf(
            "cached_1" to profile("cached_1", bpm = 124.0, camelotKey = 7),
            "cached_2" to profile("cached_2", bpm = 125.0, camelotKey = 8),
            "cached_3" to profile("cached_3", bpm = 126.0, camelotKey = 8),
        )
        val candidates = listOf(
            LookaheadCandidate("brand_new_hit", baseScore = 1.25, artistIds = listOf("a0")),
            LookaheadCandidate("cached_1", baseScore = 0.90, artistIds = listOf("a1")),
            LookaheadCandidate("cached_2", baseScore = 0.88, artistIds = listOf("a2")),
            LookaheadCandidate("cached_3", baseScore = 0.86, artistIds = listOf("a3")),
        )

        val plan =
            DjPlaylistLookahead.planIndices(
                anchorProfile = anchor,
                previousArtists = listOf("anchor_a"),
                candidates = candidates,
                profilesById = profiles,
                horizon = 4,
            )

        assertEquals("brand_new_hit", candidates[plan.orderedIndices[0]].mediaId)
    }

    @Test
    fun `insufficient cache coverage or null anchor returns identity with zero churn`() {
        val anchor = profile("anchor", bpm = 124.0, camelotKey = 7)
        val candidates = List(5) { LookaheadCandidate("t$it", baseScore = 1.0 - it * 0.05, artistIds = listOf("a$it")) }

        val noAnchor = DjPlaylistLookahead.planIndices(null, emptyList(), candidates, emptyMap())
        assertFalse(noAnchor.improved)
        assertEquals(listOf(0, 1, 2, 3, 4), noAnchor.orderedIndices)

        val onlyOneCached =
            DjPlaylistLookahead.planIndices(
                anchorProfile = anchor,
                previousArtists = emptyList(),
                candidates = candidates,
                profilesById = mapOf("t0" to profile("t0")),
            )
        assertFalse(onlyOneCached.improved)
        assertEquals(listOf(0, 1, 2, 3, 4), onlyOneCached.orderedIndices)
    }

    @Test
    fun `duplicate mediaIds still return a strict permutation of all candidate indices`() {
        val anchor = profile("anchor", bpm = 120.0, camelotKey = 7)
        val profiles = mapOf(
            "bad" to profile("bad", bpm = 88.0, camelotKey = 1),
            "good" to profile("good", bpm = 122.0, camelotKey = 7),
            "next" to profile("next", bpm = 124.0, camelotKey = 8),
        )
        val candidates = listOf(
            LookaheadCandidate("bad", baseScore = 0.90, artistIds = listOf("a0")),
            LookaheadCandidate("good", baseScore = 0.89, artistIds = listOf("a1")),
            LookaheadCandidate("good", baseScore = 0.88, artistIds = listOf("a2")),
            LookaheadCandidate("next", baseScore = 0.87, artistIds = listOf("a3")),
            LookaheadCandidate("bad", baseScore = 0.86, artistIds = listOf("a4")),
        )

        val plan =
            DjPlaylistLookahead.planIndices(
                anchorProfile = anchor,
                previousArtists = listOf("anchor_a"),
                candidates = candidates,
                profilesById = profiles,
                horizon = 4,
            )

        assertEquals(candidates.size, plan.orderedIndices.size)
        assertEquals(candidates.indices.toSet(), plan.orderedIndices.toSet())
    }

    @Test
    fun `style differentiation - SMOOTH favors calm energy continuity while IMPACT rewards drop entries`() {
        val anchor = profile("anchor", bpm = 126.0, camelotKey = 7, tailEnergy = 0.55f)
        val smoothMatch = profile("smooth", bpm = 126.0, camelotKey = 7, headEnergy = 0.55f, inFullDropMs = null)
        val impactDrop = profile("impact", bpm = 128.0, camelotKey = 7, headEnergy = 0.82f, inFullDropMs = 8_000L)

        val qSmoothA = DjCompatibilityScorer.transitionQualityBetween(anchor, smoothMatch, AutoDjStyle.SMOOTH)
        val qSmoothB = DjCompatibilityScorer.transitionQualityBetween(anchor, impactDrop, AutoDjStyle.SMOOTH)
        assertTrue("SMOOTH should prefer matching energy ($qSmoothA) over +0.27 jump ($qSmoothB)", qSmoothA > qSmoothB)

        val qImpactB = DjCompatibilityScorer.transitionQualityBetween(anchor, impactDrop, AutoDjStyle.IMPACT)
        assertTrue("IMPACT should score drop entry higher than SMOOTH did ($qImpactB > $qSmoothB)", qImpactB > qSmoothB + 0.08)
    }

    @Test
    fun `lookahead planning over 14 candidates completes in under 10 ms`() {
        val anchor = profile("anchor", bpm = 124.0, camelotKey = 7)
        val profiles = List(16) { i ->
            profile(
                id = "t$i",
                bpm = 114.0 + (i % 7) * 3.0,
                camelotKey = (7 + i) % 12,
                headEnergy = 0.45f + (i % 5) * 0.1f,
                tailEnergy = 0.45f + ((i + 1) % 5) * 0.1f,
            )
        }
        val candidates = profiles.mapIndexed { i, p ->
            LookaheadCandidate(p.mediaId, baseScore = 1.0 - i * 0.01, artistIds = listOf("a$i"))
        }
        val byId = profiles.associateBy { it.mediaId }

        // Warmup
        repeat(5) {
            DjPlaylistLookahead.planIndices(anchor, listOf("anchor_a"), candidates, byId, horizon = 5)
        }
        val startNs = System.nanoTime()
        val plan = DjPlaylistLookahead.planIndices(anchor, listOf("anchor_a"), candidates, byId, horizon = 5)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        assertEquals(candidates.size, plan.orderedIndices.size)
        assertTrue("Expected < 10 ms lookahead planning, took ${"%.2f".format(elapsedMs)} ms", elapsedMs < 10.0)
    }

    @Test
    fun `interleaved low-scoring discovery at slot 3 is never evicted by a later safe track`() {
        val anchor = profile("anchor", bpm = 124.0, camelotKey = 7)
        val profiles = mapOf(
            "s0" to profile("s0", bpm = 124.0, camelotKey = 7),
            "s1" to profile("s1", bpm = 124.0, camelotKey = 7),
            "s2" to profile("s2", bpm = 124.0, camelotKey = 7),
            "disc3" to profile("disc3", bpm = 124.0, camelotKey = 7),
            "safe4" to profile("safe4", bpm = 86.0, camelotKey = 1), // bad DJ match, higher baseScore
        )
        val candidates = listOf(
            LookaheadCandidate("s0", baseScore = 0.90, artistIds = listOf("a0"), discovery = false),
            LookaheadCandidate("s1", baseScore = 0.88, artistIds = listOf("a1"), discovery = false),
            LookaheadCandidate("s2", baseScore = 0.86, artistIds = listOf("a2"), discovery = false),
            LookaheadCandidate("disc3", baseScore = 0.25, artistIds = listOf("a3"), discovery = true),
            LookaheadCandidate("safe4", baseScore = 0.74, artistIds = listOf("a4"), discovery = false),
        )

        val plan =
            DjPlaylistLookahead.planIndices(
                anchorProfile = anchor,
                previousArtists = listOf("anchor_a"),
                candidates = candidates,
                profilesById = profiles,
                horizon = 4,
            )

        assertFalse("Must not evict editorial discovery or degrade DJ quality", plan.improved)
        assertEquals("disc3", candidates[plan.orderedIndices[3]].mediaId)
    }

    @Test
    fun `high-scoring favorite artist spaced by Curation is never collapsed into back-to-back repeats`() {
        val anchor = profile("anchor", bpm = 124.0, camelotKey = 7)
        val profiles = listOf("t0", "t1", "t2", "t3", "t4").associateWith { profile(it, bpm = 124.0, camelotKey = 7) }
        val candidates = listOf(
            LookaheadCandidate("t0", baseScore = 0.90, artistIds = listOf("A1")),
            LookaheadCandidate("t1", baseScore = 0.25, artistIds = listOf("A2")),
            LookaheadCandidate("t2", baseScore = 0.88, artistIds = listOf("A1")),
            LookaheadCandidate("t3", baseScore = 0.20, artistIds = listOf("A3")),
            LookaheadCandidate("t4", baseScore = 0.86, artistIds = listOf("A1")),
        )

        val plan =
            DjPlaylistLookahead.planIndices(
                anchorProfile = anchor,
                previousArtists = listOf("A0"),
                candidates = candidates,
                profilesById = profiles,
                horizon = 4,
            )

        assertFalse("Identical DJ profiles must not reorder or collapse artist separation", plan.improved)
        val head = plan.orderedIndices.take(4).map { candidates[it] }
        for (i in 1 until head.size) {
            assertTrue(
                "Adjacent tracks must not share artist A1 at index $i",
                head[i].artistIds.none { it in head[i - 1].artistIds },
            )
        }
    }
}
