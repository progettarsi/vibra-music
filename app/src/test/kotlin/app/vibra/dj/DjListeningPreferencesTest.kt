/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.analysis.BeatGrid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

class DjListeningPreferencesTest {
    private fun obs(
        bucket: DjAcousticBucket = DjAcousticBucket.POP_URBAN,
        mixDurationMs: Long = 14_000L,
        introSkippedMs: Long = 0L,
        maxSpeedShiftPct: Float = 0.01f,
        usedClubFx: Boolean = false,
        dropAlignedCue: Boolean = false,
    ) = DjTransitionObservation(
        bucket = bucket,
        mixDurationMs = mixDurationMs,
        introSkippedMs = introSkippedMs,
        maxSpeedShiftPct = maxSpeedShiftPct,
        usedClubFx = usedClubFx,
        dropAlignedCue = dropAlignedCue,
    )

    private fun curve(bins: Int, value: Float): ByteArray {
        val v = (value.coerceIn(0f, 1f) * 255f).roundToInt().toByte()
        return ByteArray(bins) { v }
    }

    private fun grid(bpm: Double, startSec: Double, count: Int): BeatGrid {
        val period = 60.0 / bpm
        return BeatGrid(
            bpm = bpm,
            firstBeatSec = startSec,
            beatsSec = DoubleArray(count) { startSec + it * period },
            gridJitterMs = 2.0,
            confidence = 0.85,
            downbeat = 0,
        )
    }

    @Test
    fun `warmup threshold keeps preferences neutral below 5 observations`() {
        val model = DjListeningPreferenceModel()
        repeat(DjListeningPreferenceModel.MIN_OBSERVATIONS - 1) {
            model.record(
                obs(introSkippedMs = 8_000L, maxSpeedShiftPct = 0.05f, usedClubFx = true),
                DjTransitionOutcome.INTRO_REWIND,
            )
        }
        val bias = model.biasFor(DjAcousticBucket.POP_URBAN)
        assertTrue("Below MIN_OBSERVATIONS bias must stay neutral", bias.isNeutral)
        assertEquals(0f, bias.maturity, 1e-5f)

        // 5th observation activates gentle maturity.
        model.record(obs(introSkippedMs = 8_000L), DjTransitionOutcome.INTRO_REWIND)
        val active = model.biasFor(DjAcousticBucket.POP_URBAN)
        assertFalse(active.isNeutral)
        assertTrue("Expected positive introProtectionBias, got ${active.introProtectionBias}", active.introProtectionBias > 0.5f)
        assertTrue("Maturity at 5 obs should still be gentle (< 0.25), got ${active.maturity}", active.maturity in 0.01f..0.25f)
    }

    @Test
    fun `per-bucket learning differentiates club vs chill acoustic preferences`() {
        val model = DjListeningPreferenceModel()
        // In CLUB_ELECTRONIC: listener loves long blends, speed shifts, and FX.
        repeat(15) {
            model.record(
                obs(
                    bucket = DjAcousticBucket.CLUB_ELECTRONIC,
                    mixDurationMs = 20_000L,
                    maxSpeedShiftPct = 0.045f,
                    usedClubFx = true,
                ),
                DjTransitionOutcome.COMPLETED,
            )
        }
        // In CHILL_ACOUSTIC: listener aborts long mixes & FX and rewinds skipped intros.
        repeat(12) {
            model.record(
                obs(
                    bucket = DjAcousticBucket.CHILL_ACOUSTIC,
                    mixDurationMs = 16_000L,
                    introSkippedMs = 6_000L,
                    maxSpeedShiftPct = 0.04f,
                    usedClubFx = true,
                ),
                DjTransitionOutcome.SKIPPED_DURING_MIX,
            )
        }
        repeat(4) {
            model.record(
                obs(bucket = DjAcousticBucket.CHILL_ACOUSTIC, introSkippedMs = 6_000L),
                DjTransitionOutcome.INTRO_REWIND,
            )
        }

        val clubBias = model.biasFor(DjAcousticBucket.CLUB_ELECTRONIC)
        val chillBias = model.biasFor(DjAcousticBucket.CHILL_ACOUSTIC)
        assertTrue("Club should prefer longer mixes than chill (${clubBias.durationBias} vs ${chillBias.durationBias})", clubBias.durationBias > chillBias.durationBias + 0.35f)
        assertTrue("Club should have higher FX affinity than chill (${clubBias.fxAffinityBias} vs ${chillBias.fxAffinityBias})", clubBias.fxAffinityBias > chillBias.fxAffinityBias + 0.35f)
        assertTrue("Chill should have stronger intro protection (${chillBias.introProtectionBias} vs ${clubBias.introProtectionBias})", chillBias.introProtectionBias > clubBias.introProtectionBias + 0.35f)
    }

    @Test
    fun `passive decay prevents old habits from permanently locking preferences`() {
        val model = DjListeningPreferenceModel()
        repeat(10) {
            model.record(obs(introSkippedMs = 7_000L), DjTransitionOutcome.INTRO_REWIND)
        }
        val peaked = model.biasFor(DjAcousticBucket.POP_URBAN).introProtectionBias
        assertTrue(peaked > 0.7f)

        // User later accepts many transitions with intro skips -> bias gradually softens.
        repeat(35) {
            model.record(obs(introSkippedMs = 6_000L), DjTransitionOutcome.COMPLETED)
        }
        val decayed = model.biasFor(DjAcousticBucket.POP_URBAN).introProtectionBias
        assertTrue("Expected introProtectionBias to decay significantly ($peaked -> $decayed)", decayed < peaked - 0.5f)
    }

    @Test
    fun `serialization round-trip preserves exact stats and rejects corrupt or unknown versions`() {
        val model = DjListeningPreferenceModel()
        repeat(8) {
            model.record(
                obs(bucket = DjAcousticBucket.CLUB_ELECTRONIC, mixDurationMs = 18_000L, usedClubFx = true),
                DjTransitionOutcome.COMPLETED,
            )
        }
        repeat(6) {
            model.record(
                obs(bucket = DjAcousticBucket.POP_URBAN, introSkippedMs = 5_000L),
                DjTransitionOutcome.INTRO_REWIND,
            )
        }
        val before = model.snapshot()
        val encoded = DjListeningPreferenceModel.serialize(before)
        val decoded = DjListeningPreferenceModel.deserialize(encoded)
        assertEquals(before, decoded)

        assertEquals(DjListeningPreferenceModel.Snapshot.EMPTY, DjListeningPreferenceModel.deserialize("v=999\nglobal,5,0.5,0,0,0"))
        assertEquals(DjListeningPreferenceModel.Snapshot.EMPTY, DjListeningPreferenceModel.deserialize("corrupt garbage"))
        assertEquals(DjListeningPreferenceModel.Snapshot.EMPTY, DjListeningPreferenceModel.deserialize(null))
    }

    @Test
    fun `DjPreferenceStore persists atomically to disk and restores on reload`() = runBlocking {
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "vibra_pref_test_${System.nanoTime()}").apply { mkdirs() }
        val file = File(tmpDir, "dj_preferences_v1.dat")
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store1 = DjPreferenceStore(file, scope1)
            store1.ensureLoaded()
            repeat(7) {
                store1.record(
                    obs(bucket = DjAcousticBucket.POP_URBAN, introSkippedMs = 6_000L),
                    DjTransitionOutcome.INTRO_REWIND,
                )
            }
            val expectedBias = store1.biasFor(DjAcousticBucket.POP_URBAN)
            assertFalse(expectedBias.isNeutral)

            store1.flushOnShutdown()
            // Wait briefly for the atomic background write to land on disk.
            val deadline = System.currentTimeMillis() + 3_000L
            while (!file.isFile && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(25L)
            }
            assertTrue("Expected persisted preferences file to exist", file.isFile)

            val store2 = DjPreferenceStore(file, scope2)
            store2.ensureLoaded()
            val restoredBias = store2.biasFor(DjAcousticBucket.POP_URBAN)
            assertEquals(expectedBias.introProtectionBias, restoredBias.introProtectionBias, 1e-3f)
            assertEquals(expectedBias.maturity, restoredBias.maturity, 1e-3f)
        } finally {
            scope1.cancel()
            scope2.cancel()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `planner integrates learned preferences gently while preserving core safety`() {
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = grid(124.0, 140.0, 120),
                lastVocalEndMs = 172_000L,
                camelotKey = 7,
                keyConfidence = 0.85f,
                energyCurve = curve(120, 0.72f),
                vocalCurve = ByteArray(120),
                percCurve = curve(120, 0.50f),
                bassCurve = curve(120, 0.55f),
                curveStartMs = 140_000L,
            )
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = grid(124.0, 0.0, 90),
                firstAudibleMs = 0L,
                inVocalEntryMs = 18_000L,
                inFullDropMs = 14_000L,
                camelotKey = 7,
                keyConfidence = 0.85f,
                energyCurve = curve(90, 0.70f),
                vocalCurve = ByteArray(90),
                percCurve = curve(90, 0.48f),
                bassCurve = curve(90, 0.52f),
                curveStartMs = 0L,
            )

        var lookedUpBucket: DjAcousticBucket? = null
        val protectIntroPref = DjPreferenceBias(introProtectionBias = 1.0f, maturity = 1.0f)
        val allowSkipPref = DjPreferenceBias(introProtectionBias = -0.2f, maturity = 1.0f)

        val planProtected =
            DjTransitionPlanner.plan(
                200_000L,
                200_000L,
                12_000L,
                outAnalysis,
                inAnalysis,
                AutoDjStyle.DYNAMIC,
                preferenceLookup = { bucket ->
                    lookedUpBucket = bucket
                    protectIntroPref
                },
            )!!
        val planSkipAllowed =
            DjTransitionPlanner.plan(
                200_000L,
                200_000L,
                12_000L,
                outAnalysis,
                inAnalysis,
                AutoDjStyle.DYNAMIC,
                preferences = allowSkipPref,
            )!!

        // Lookup bucket and stamped plan.acousticBucket must always match identically!
        assertEquals(DjAcousticBucket.CLUB_ELECTRONIC, lookedUpBucket)
        assertEquals(lookedUpBucket, planProtected.acousticBucket)
        assertEquals(0L, planProtected.vocalOverlapMs)
        assertEquals(0L, planSkipAllowed.vocalOverlapMs)
        assertTrue(
            "Expected intro-protecting pref (in=${planProtected.inStartMs}ms) to preserve more intro than allowSkip (in=${planSkipAllowed.inStartMs}ms)",
            planProtected.inStartMs < planSkipAllowed.inStartMs,
        )

        // Duration bias alone (with neutral intro protection) nudges mix duration gently within ±15%.
        val shortDurPref = DjPreferenceBias(durationBias = -1.0f, maturity = 1.0f)
        val longDurPref = DjPreferenceBias(durationBias = 1.0f, maturity = 1.0f)
        val planShort = DjTransitionPlanner.plan(200_000L, 200_000L, 12_000L, outAnalysis, inAnalysis, AutoDjStyle.SMOOTH, shortDurPref)!!
        val planLong = DjTransitionPlanner.plan(200_000L, 200_000L, 12_000L, outAnalysis, inAnalysis, AutoDjStyle.SMOOTH, longDurPref)!!
        assertTrue(
            "Expected short duration pref (${planShort.mixDurationMs}ms) <= long duration pref (${planLong.mixDurationMs}ms)",
            planShort.mixDurationMs <= planLong.mixDurationMs,
        )
    }
}
