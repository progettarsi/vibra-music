/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.db.DjTrackProfileEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DjCompatibilityScorerTest {
    private fun profile(
        id: String,
        bpm: Double? = 124.0,
        camelotKey: Int = 7, // 8A (Am)
        keyConfidence: Float = 0.85f,
        chroma: ByteArray = ByteArray(12),
    ): DjTrackProfileEntity =
        DjTrackProfileEntity(
            mediaId = id,
            schemaVersion = DjTrackProfileEntity.CURRENT_SCHEMA_VERSION,
            analyzedAt = 1_000L,
            durationMs = 210_000L,
            bpm = bpm,
            tailBpm = bpm,
            headBpm = bpm,
            tailBeatCount = 48,
            headBeatCount = 48,
            beatConfidence = 0.85f,
            gridJitterMs = 2.0f,
            tailFirstBeatSec = 150.0,
            headFirstBeatSec = 0.5,
            tailDownbeatMod4 = 0,
            headDownbeatMod4 = 0,
            firstAudibleMs = 200L,
            inVocalEntryMs = 12_000L,
            inFullDropMs = 8_000L,
            lastVocalEndMs = 185_000L,
            outMixableStartMs = 186_000L,
            tailQuietStartMs = 206_000L,
            naturalFadeSlopeDb = 0.0f,
            headLufs = -14.0f,
            tailLufs = -14.0f,
            camelotKey = camelotKey,
            keyConfidence = keyConfidence,
            tailCurveStartMs = 150_000L,
            headCurveStartMs = 0L,
            tailChroma12 = chroma,
            headChroma12 = chroma,
            tailEnergyCurve = ByteArray(0),
            tailVocalCurve = ByteArray(0),
            tailPercCurve = ByteArray(0),
            headEnergyCurve = ByteArray(0),
            headVocalCurve = ByteArray(0),
            headPercCurve = ByteArray(0),
        )

    @Test
    fun `exact BPM and same Camelot key yields near-maximum bonus`() {
        val anchor = profile("anchor", bpm = 124.0, camelotKey = 7) // 8A
        val match = profile("match", bpm = 124.0, camelotKey = 7) // 8A
        val bonus = DjCompatibilityScorer.bonusBetween(anchor, match)
        assertEquals(DjCompatibilityScorer.MAX_BONUS, bonus, 0.002)
    }

    @Test
    fun `octave-folded BPM and adjacent Camelot key yields strong bonus`() {
        val anchor = profile("anchor", bpm = 128.0, camelotKey = 7) // 8A
        val halfTime = profile("half", bpm = 64.0, camelotKey = 8) // 9A
        val bonus = DjCompatibilityScorer.bonusBetween(anchor, halfTime)
        assertTrue("Expected > 0.075 for octave-fold + adjacent Camelot, got $bonus", bonus > 0.075)
        assertTrue(bonus <= DjCompatibilityScorer.MAX_BONUS)
    }

    @Test
    fun `distant BPM and clashing Camelot key yields zero bonus`() {
        val anchor = profile("anchor", bpm = 128.0, camelotKey = 7) // 8A
        val clash = profile("clash", bpm = 92.0, camelotKey = 1) // 2A (tritone, 6 steps away)
        val bonus = DjCompatibilityScorer.bonusBetween(anchor, clash)
        assertEquals(0.0, bonus, 0.001)
    }

    @Test
    fun `scoreBatch ignores null anchor, excludes self, and favors compatible candidates`() {
        assertTrue(DjCompatibilityScorer.scoreBatch(null, listOf(profile("a"))).isEmpty())

        val anchor = profile("anchor", bpm = 122.0, camelotKey = 4) // 5A
        val compatible = profile("good", bpm = 124.0, camelotKey = 16) // 5B (relative major)
        val bridge = profile("bridge", bpm = 132.0, camelotKey = 5) // 6A, ~8% BPM delta -> shared bridge
        val clash = profile("clash", bpm = 85.0, camelotKey = 10) // 11A (tritone)

        val scores = DjCompatibilityScorer.scoreBatch(anchor, listOf(anchor, compatible, bridge, clash))
        assertTrue("anchor must not appear in scores", "anchor" !in scores)
        assertTrue("clash should be filtered out or negligible", (scores["clash"] ?: 0.0) <= 0.001)
        assertTrue("compatible should score higher than bridge", (scores["good"] ?: 0.0) > (scores["bridge"] ?: 0.0))
        assertTrue("bridge should still receive positive tie-breaker", (scores["bridge"] ?: 0.0) > 0.02)
    }
}
