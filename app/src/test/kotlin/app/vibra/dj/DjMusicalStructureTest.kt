/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.analysis.BeatGrid
import app.vibra.dj.analysis.TrackContextStreamAnalyzer
import app.vibra.dj.db.DjTrackProfileMapper
import app.vibra.dj.dsp.DjDeckDspProcessor
import app.vibra.dj.dsp.SharedTransitionBus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class DjMusicalStructureTest {
    private fun syntheticGrid(
        bpm: Double,
        startSec: Double,
        beatCount: Int = 80,
        downbeat: Int = 0,
        confidence: Double = 0.85,
        jitterMs: Double = 2.0,
    ): BeatGrid {
        val period = 60.0 / bpm
        val beats = DoubleArray(beatCount) { startSec + it * period }
        return BeatGrid(bpm, startSec, beats, jitterMs, confidence, downbeat)
    }

    private fun constantCurve(size: Int, value: Float): ByteArray =
        ByteArray(size) { (value.coerceIn(0f, 1f) * 255f).toInt().toByte() }

    private fun curveFromRanges(
        size: Int,
        curveStartMs: Long,
        stepMs: Long = 500L,
        baseValue: Float = 0.10f,
        ranges: List<Triple<Long, Long, Float>>,
    ): ByteArray =
        ByteArray(size) { idx ->
            val t = curveStartMs + idx * stepMs
            val v = ranges.lastOrNull { (start, end, _) -> t in start until end }?.third ?: baseValue
            (v.coerceIn(0f, 1f) * 255f).toInt().toByte()
        }

    // -------------------------------------------------------------------------
    // P1-1: Musical Structure & Multi-Bar Phrase Recognition
    // -------------------------------------------------------------------------

    @Test
    fun `MusicalStructureAnalyzer classifies INTRO, BUILD_UP, DROP, and CHORUS on head window`() {
        // 120 BPM -> 1 bar = 2.0 s; 24 bars = 48 s (96 bins @ 500 ms).
        // 0..8 s (bars 0..3): INTRO (low energy 0.35, low vocal)
        // 8..16 s (bars 4..7): BUILD_UP (energy ramp 0.38 -> 0.80)
        // 16..32 s (bars 8..15): DROP (energy 0.90, strong bass 0.86 & perc 0.72, low vocal)
        // 32..48 s (bars 16..23): CHORUS (energy 0.88, high vocal 0.84)
        val grid = syntheticGrid(bpm = 120.0, startSec = 0.0, beatCount = 96)
        val energy =
            ByteArray(96) { idx ->
                val tMs = idx * 500L
                val v =
                    when {
                        tMs < 8_000L -> 0.35f
                        tMs < 16_000L -> 0.38f + 0.42f * ((tMs - 8_000L) / 8_000f)
                        tMs < 32_000L -> 0.90f
                        else -> 0.88f
                    }
                (v * 255f).toInt().toByte()
            }
        val vocal = curveFromRanges(96, 0L, baseValue = 0.08f, ranges = listOf(Triple(32_000L, 48_000L, 0.84f)))
        val perc = curveFromRanges(96, 0L, baseValue = 0.30f, ranges = listOf(Triple(16_000L, 48_000L, 0.72f)))
        val bass = curveFromRanges(96, 0L, baseValue = 0.22f, ranges = listOf(Triple(16_000L, 48_000L, 0.86f)))

        val analysis =
            TrackWindowAnalysis(
                beatGrid = grid,
                inVocalEntryMs = 32_000L,
                inFullDropMs = 16_000L,
                energyCurve = energy,
                vocalCurve = vocal,
                percCurve = perc,
                bassCurve = bass,
                curveStartMs = 0L,
            )

        val profile = MusicalStructureAnalyzer.analyze(analysis, 0L, 48_000L, isTail = false)
        assertTrue(profile.hasStructure)
        assertTrue("Expected multi-bar phrase length >= 8 bars (got ${profile.phraseLengthBars})", profile.phraseLengthBars >= 8)
        assertEquals(MusicalSectionType.INTRO, profile.sectionAt(2_000L)?.type)
        assertEquals(MusicalSectionType.BUILD_UP, profile.sectionAt(12_000L)?.type)
        assertEquals(MusicalSectionType.DROP, profile.sectionAt(20_000L)?.type)
        assertEquals(MusicalSectionType.CHORUS, profile.sectionAt(40_000L)?.type)
    }

    @Test
    fun `MusicalStructureAnalyzer classifies CHORUS, BREAKDOWN, and OUTRO on tail window`() {
        // 120 BPM tail 132..180 s (48 s = 24 bars):
        // 132..148 s: CHORUS (high energy 0.88, high vocal 0.85)
        // 148..156 s: BREAKDOWN (dip energy 0.42, low bass 0.20, low perc 0.22, vocal 0.50)
        // 156..164 s: CHORUS (energy 0.86, vocal 0.82)
        // 164..180 s: OUTRO (instrumental, low vocal 0.08, energy 0.65)
        val grid = syntheticGrid(bpm = 120.0, startSec = 132.0, beatCount = 96)
        val energy =
            curveFromRanges(
                96,
                132_000L,
                baseValue = 0.65f,
                ranges = listOf(
                    Triple(132_000L, 148_000L, 0.88f),
                    Triple(148_000L, 156_000L, 0.42f),
                    Triple(156_000L, 164_000L, 0.86f),
                ),
            )
        val vocal =
            curveFromRanges(
                96,
                132_000L,
                baseValue = 0.08f,
                ranges = listOf(
                    Triple(132_000L, 148_000L, 0.85f),
                    Triple(148_000L, 156_000L, 0.22f),
                    Triple(156_000L, 164_000L, 0.82f),
                ),
            )
        val perc =
            curveFromRanges(
                96,
                132_000L,
                baseValue = 0.62f,
                ranges = listOf(Triple(148_000L, 156_000L, 0.20f)),
            )
        val bass =
            curveFromRanges(
                96,
                132_000L,
                baseValue = 0.72f,
                ranges = listOf(Triple(148_000L, 156_000L, 0.18f)),
            )

        val analysis =
            TrackWindowAnalysis(
                beatGrid = grid,
                lastVocalEndMs = 164_000L,
                energyCurve = energy,
                vocalCurve = vocal,
                percCurve = perc,
                bassCurve = bass,
                curveStartMs = 132_000L,
            )

        val profile = MusicalStructureAnalyzer.analyze(analysis, 132_000L, 180_000L, isTail = true)
        assertTrue(profile.hasStructure)
        assertEquals(MusicalSectionType.CHORUS, profile.sectionAt(140_000L)?.type)
        assertEquals(MusicalSectionType.BREAKDOWN, profile.sectionAt(152_000L)?.type)
        assertEquals(MusicalSectionType.OUTRO, profile.sectionAt(172_000L)?.type)
    }

    @Test
    fun `structural pairing rewards BUILD_UP into DROP higher than CHORUS clash`() {
        val buildUpOut =
            MusicalStructureProfile(
                sections = listOf(MusicalSection(MusicalSectionType.BUILD_UP, 160_000L, 176_000L, 0.70f, 0.15f, 0.60f, 0.55f, 0.28f)),
                phraseBoundariesMs = listOf(160_000L, 168_000L, 176_000L),
                phraseLengthBars = 8,
                hasStructure = true,
            )
        val dropIn =
            MusicalStructureProfile(
                sections = listOf(MusicalSection(MusicalSectionType.DROP, 0L, 24_000L, 0.90f, 0.10f, 0.75f, 0.88f, 0f)),
                phraseBoundariesMs = listOf(0L, 8_000L, 16_000L),
                phraseLengthBars = 8,
                hasStructure = true,
            )
        val chorusClash =
            MusicalStructureProfile(
                sections = listOf(MusicalSection(MusicalSectionType.CHORUS, 0L, 24_000L, 0.88f, 0.85f, 0.65f, 0.75f, 0f)),
                phraseBoundariesMs = listOf(0L, 8_000L, 16_000L),
                phraseLengthBars = 8,
                hasStructure = true,
            )
        val chorusOut =
            MusicalStructureProfile(
                sections = listOf(MusicalSection(MusicalSectionType.CHORUS, 160_000L, 176_000L, 0.88f, 0.85f, 0.65f, 0.75f, 0f)),
                phraseBoundariesMs = listOf(160_000L, 168_000L, 176_000L),
                phraseLengthBars = 8,
                hasStructure = true,
            )

        val plan = DjTransitionPlan(outStartMs = 160_000L, inStartMs = 0L, mixDurationMs = 16_000L, beatMatched = true, initialIncomingSpeed = 1f, useBassSwap = true, commitProgress = 0.50f)
        val buildToDrop = MusicalStructureAnalyzer.scoreStructuralPairing(plan, buildUpOut, dropIn)
        val chorusToChorus = MusicalStructureAnalyzer.scoreStructuralPairing(plan, chorusOut, chorusClash)

        assertTrue("Expected BUILD_UP->DROP ($buildToDrop) to decisively beat CHORUS->CHORUS ($chorusToChorus)", buildToDrop >= 0.95f && buildToDrop > chorusToChorus + 0.40f)
    }

    // -------------------------------------------------------------------------
    // P1-2: Adaptive Bass Swap (all 5 modes + TrackContextStreamAnalyzer bassCurve)
    // -------------------------------------------------------------------------

    @Test
    fun `AdaptiveBassSwapAnalyzer selects all 5 bass swap modes appropriately`() {
        val highConf =
            TransitionConfidence(
                overallScore = 0.92f,
                tier = ReliabilityTier.HIGH_SYNC,
                analysisQuality = 1f,
                rhythmReliability = 0.92f,
                harmonicReliability = 0.90f,
                structuralFeasibility = 0.95f,
                maxRecommendedDurationMs = 50_000L,
                allowBeatMatch = true,
                allowClubFx = true,
            )
        val emptyStruct = MusicalStructureProfile(emptyList(), emptyList(), 4, false)

        // 1. Two strong synced basses -> FAST_DOWNBEAT_CUT
        val strongOut = TrackWindowAnalysis(syntheticGrid(124.0, 150.0, 60), energyCurve = constantCurve(60, 0.82f), percCurve = constantCurve(60, 0.68f), bassCurve = constantCurve(60, 0.82f), curveStartMs = 150_000L)
        val strongIn = TrackWindowAnalysis(syntheticGrid(124.0, 0.0, 60), energyCurve = constantCurve(60, 0.82f), percCurve = constantCurve(60, 0.68f), bassCurve = constantCurve(60, 0.84f), curveStartMs = 0L)
        val fastCut = AdaptiveBassSwapAnalyzer.planBassSwap(
            TransitionArchetype.LONG_CLUB_BLEND, AutoDjStyle.DYNAMIC, beatMatched = true, isNaturalFade = false,
            highConf, strongOut, strongIn, emptyStruct, 160_000L, 0L, 16_000L, 1f, 1f, 0.55f, 0.50f, null,
        )
        assertEquals(BassSwapMode.FAST_DOWNBEAT_CUT, fastCut.mode)
        assertEquals(1f, fastCut.evaluate(0.15f).first, 0.01f)
        assertEquals(0f, fastCut.evaluate(0.15f).second, 0.01f)
        assertEquals(0f, fastCut.evaluate(0.70f).first, 0.01f)
        assertEquals(1f, fastCut.evaluate(0.70f).second, 0.01f)

        // 2. Outgoing bass fading -> PROGRESSIVE_HANDOFF
        val fadingBass = ByteArray(60) { i -> ((0.78f - 0.65f * (i / 59f)) * 255f).toInt().coerceIn(0, 255).toByte() }
        val fadingOut = strongOut.copy(bassCurve = fadingBass)
        val progressive = AdaptiveBassSwapAnalyzer.planBassSwap(
            TransitionArchetype.LONG_CLUB_BLEND, AutoDjStyle.DYNAMIC, beatMatched = true, isNaturalFade = false,
            highConf, fadingOut, strongIn, emptyStruct, 150_000L, 0L, 24_000L, 1f, 1f, 0.55f, 0.50f, null,
        )
        assertEquals(BassSwapMode.PROGRESSIVE_HANDOFF, progressive.mode)
        assertTrue("Progressive swap should have wider transition span", (progressive.inOpenEnd - progressive.inOpenStart) >= 0.20f)

        // 3. Unsynced / incompatible kicks with bass on both tracks -> TIGHT_KICK_SEPARATION
        val tightKick = AdaptiveBassSwapAnalyzer.planBassSwap(
            TransitionArchetype.VOCAL_HANDOFF_POCKET, AutoDjStyle.DYNAMIC, beatMatched = false, isNaturalFade = false,
            highConf, strongOut, strongIn, emptyStruct, 165_000L, 0L, 10_000L, 1f, 1f, 0.52f, 0.50f, null,
        )
        assertEquals(BassSwapMode.TIGHT_KICK_SEPARATION, tightKick.mode)
        assertTrue("A must finish cutting bass BEFORE B opens bass (zero double-kick mud)", tightKick.outCutEnd <= tightKick.inOpenStart)

        // 4. Incoming bassless intro -> PRESERVE_OUTGOING_BASS
        val basslessIntro = curveFromRanges(60, 0L, baseValue = 0.12f, ranges = listOf(Triple(11_000L, 30_000L, 0.80f)))
        val basslessIn = strongIn.copy(bassCurve = basslessIntro)
        val preserveBass = AdaptiveBassSwapAnalyzer.planBassSwap(
            TransitionArchetype.LONG_CLUB_BLEND, AutoDjStyle.DYNAMIC, beatMatched = true, isNaturalFade = false,
            highConf, strongOut, basslessIn, emptyStruct, 160_000L, 0L, 16_000L, 1f, 1f, 0.50f, 0.50f, null,
        )
        assertEquals(BassSwapMode.PRESERVE_OUTGOING_BASS, preserveBass.mode)
        val (outMid, _) = preserveBass.evaluate(0.55f)
        assertTrue("Outgoing bass must stay anchored while B intro has no bass (got $outMid)", outMid >= 0.85f)

        // 5. Imminent drop -> PRE_DROP_CLEAR
        val preDrop = AdaptiveBassSwapAnalyzer.planBassSwap(
            TransitionArchetype.PHRASE_DROP_SWAP, AutoDjStyle.DYNAMIC, beatMatched = true, isNaturalFade = false,
            highConf, strongOut, strongIn, emptyStruct, 160_000L, 0L, 16_000L, 1f, 1f, 0.60f, 0.50f, 9_600L,
        )
        assertEquals(BassSwapMode.PRE_DROP_CLEAR, preDrop.mode)
        val (outPre, inPre) = preDrop.evaluate(0.56f)
        assertTrue("Outgoing sub must clear before Beat 1 drop (got $outPre)", outPre <= 0.10f)
        assertTrue("Incoming sub must wait until Beat 1 drop (got $inPre)", inPre <= 0.05f)
        val (_, inPost) = preDrop.evaluate(0.64f)
        assertEquals("Incoming sub must slam to 1.0 after Beat 1 drop", 1f, inPost, 0.01f)
    }

    @Test
    fun `TrackContextStreamAnalyzer populates bassCurve distinguishing bass-heavy kick from treble-only intro`() {
        val sr = 48_000
        val frames = 6 * sr // 6 s
        val bassTrack = FloatArray(frames)
        val trebleTrack = FloatArray(frames)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val beatPhase = t % 0.5
            val kick = 0.55 * exp(-beatPhase * 28.0) * sin(2 * PI * 68.0 * t)
            bassTrack[f] = (kick + 0.25 * sin(2 * PI * 90.0 * t)).toFloat()
            trebleTrack[f] = (0.35 * sin(2 * PI * 1_600.0 * t) + 0.20 * sin(2 * PI * 2_400.0 * t)).toFloat()
        }

        val bassAnalysis =
            TrackContextStreamAnalyzer(sr, 0L, isTail = false, expectedWindowMs = 6_000L).apply {
                feedStereo(bassTrack, bassTrack, frames)
            }.finish(true)!!
        val trebleAnalysis =
            TrackContextStreamAnalyzer(sr, 0L, isTail = false, expectedWindowMs = 6_000L).apply {
                feedStereo(trebleTrack, trebleTrack, frames)
            }.finish(true)!!

        assertTrue("Expected non-empty bassCurve", bassAnalysis.bassCurve.isNotEmpty())
        assertTrue("Expected non-empty bassCurve", trebleAnalysis.bassCurve.isNotEmpty())
        val heavyBass = bassAnalysis.meanBassEnergy(1_000L, 5_000L)
        val noBass = trebleAnalysis.meanBassEnergy(1_000L, 5_000L)
        assertTrue("Bass-heavy track ($heavyBass) must score far higher on bassCurve than treble-only ($noBass)", heavyBass > noBass + 0.35f)
    }

    @Test
    fun `end-to-end planner attaches adaptive bassSwapProfile and musical section metadata`() {
        val outGrid = syntheticGrid(bpm = 124.0, startSec = 140.0, beatCount = 80)
        val inGrid = syntheticGrid(bpm = 124.0, startSec = 0.0, beatCount = 80)
        val outAnalysis =
            TrackWindowAnalysis(
                beatGrid = outGrid,
                lastVocalEndMs = 156_000L,
                camelotKey = 7,
                keyConfidence = 0.85f,
                energyCurve = constantCurve(80, 0.80f),
                vocalCurve = curveFromRanges(80, 140_000L, baseValue = 0.06f, ranges = listOf(Triple(140_000L, 156_000L, 0.85f))),
                percCurve = constantCurve(80, 0.65f),
                bassCurve = constantCurve(80, 0.80f),
                curveStartMs = 140_000L,
            )
        // Track B starts with a 12 s bassless pad intro, then bass kicks in at 12 s.
        val inAnalysis =
            TrackWindowAnalysis(
                beatGrid = inGrid,
                firstAudibleMs = 0L,
                inVocalEntryMs = 24_000L,
                camelotKey = 8,
                keyConfidence = 0.85f,
                energyCurve = constantCurve(80, 0.72f),
                vocalCurve = curveFromRanges(80, 0L, baseValue = 0.06f, ranges = listOf(Triple(24_000L, 40_000L, 0.85f))),
                percCurve = curveFromRanges(80, 0L, baseValue = 0.25f, ranges = listOf(Triple(12_000L, 40_000L, 0.68f))),
                bassCurve = curveFromRanges(80, 0L, baseValue = 0.14f, ranges = listOf(Triple(12_000L, 40_000L, 0.82f))),
                curveStartMs = 0L,
            )

        val plan = DjTransitionPlanner.plan(180_000L, 200_000L, 8_000L, outAnalysis, inAnalysis, AutoDjStyle.SMOOTH)!!
        assertNotNull("Plan must populate adaptive bassSwapProfile", plan.bassSwapProfile)
        assertEquals(BassSwapMode.PRESERVE_OUTGOING_BASS, plan.bassSwapProfile!!.mode)
        assertNotNull("Plan must populate outgoingSection", plan.outgoingSection)
        assertNotNull("Plan must populate incomingSection", plan.incomingSection)
    }

    // -------------------------------------------------------------------------
    // P1 Audit Regression Tests
    // -------------------------------------------------------------------------

    @Test
    fun `sectionAt uses half-open intervals so exact drop boundary returns DROP not INTRO`() {
        val profile =
            MusicalStructureProfile(
                sections = listOf(
                    MusicalSection(MusicalSectionType.INTRO, 0L, 16_000L, 0.35f, 0.05f, 0.30f, 0.20f, 0f),
                    MusicalSection(MusicalSectionType.DROP, 16_000L, 32_000L, 0.90f, 0.08f, 0.72f, 0.85f, 0f),
                ),
                phraseBoundariesMs = listOf(0L, 16_000L),
                phraseLengthBars = 8,
                hasStructure = true,
            )
        assertEquals(MusicalSectionType.DROP, profile.sectionAt(16_000L)?.type)
        assertEquals(MusicalSectionType.INTRO, profile.sectionAt(15_999L)?.type)
        assertEquals(MusicalSectionType.DROP, profile.sectionAt(32_000L)?.type)
    }

    @Test
    fun `detectMultiBarPhraseGrid never locks a 16-bar or 32-bar phrase from a single novelty spike`() {
        // 22 bars @ 120 BPM (44 s): only ONE novelty spike at bar 8 (16 s) -> cannot confirm 16-bar periodicity
        // (phase 8 only occurs once in 22 bars: bar 8, since 8 + 16 = 24 > 22!).
        val grid = syntheticGrid(bpm = 120.0, startSec = 0.0, beatCount = 88)
        val energy = curveFromRanges(88, 0L, baseValue = 0.45f, ranges = listOf(Triple(16_000L, 44_000L, 0.88f)))
        val analysis =
            TrackWindowAnalysis(
                beatGrid = grid,
                inFullDropMs = 16_000L,
                energyCurve = energy,
                vocalCurve = constantCurve(88, 0.08f),
                percCurve = constantCurve(88, 0.60f),
                bassCurve = constantCurve(88, 0.65f),
                curveStartMs = 0L,
            )
        val profile = MusicalStructureAnalyzer.analyze(analysis, 0L, 44_000L, isTail = false)
        assertTrue(
            "Single spike at bar 8 in a 22-bar window must NOT lock 16-bar or 32-bar period (got ${profile.phraseLengthBars})",
            profile.phraseLengthBars <= 8,
        )
        assertTrue("Expected at least 2 phrase boundaries", profile.phraseBoundariesMs.size >= 2)
    }

    @Test
    fun `FILTER_DROP_SLAM bass swap stays locked to slam commitProgress and never mutes solo Track B`() {
        val highConf =
            TransitionConfidence(
                overallScore = 0.44f,
                tier = ReliabilityTier.ECHO_OR_INSTRUMENTAL,
                analysisQuality = 1f,
                rhythmReliability = 0.35f,
                harmonicReliability = 0.20f,
                structuralFeasibility = 0.70f,
                maxRecommendedDurationMs = 8_000L,
                allowBeatMatch = false,
                allowClubFx = true,
            )
        val outA = TrackWindowAnalysis(syntheticGrid(130.0, 150.0, 60), energyCurve = constantCurve(60, 0.82f), percCurve = constantCurve(60, 0.68f), bassCurve = constantCurve(60, 0.80f), curveStartMs = 150_000L)
        val inB = TrackWindowAnalysis(syntheticGrid(92.0, 0.0, 60), energyCurve = constantCurve(60, 0.82f), percCurve = constantCurve(60, 0.68f), bassCurve = curveFromRanges(60, 0L, baseValue = 0.15f, ranges = listOf(Triple(4_000L, 20_000L, 0.85f))), curveStartMs = 0L)
        val inStruct =
            MusicalStructureProfile(
                sections = listOf(
                    MusicalSection(MusicalSectionType.INTRO, 0L, 3_600L, 0.40f, 0.05f, 0.30f, 0.15f, 0f),
                    MusicalSection(MusicalSectionType.DROP, 3_600L, 12_000L, 0.88f, 0.08f, 0.70f, 0.85f, 0f),
                ),
                phraseBoundariesMs = listOf(0L, 3_600L),
                phraseLengthBars = 4,
                hasStructure = true,
            )

        // Slam happens at p=0.50 (2.5 s of 5 s mix), while DROP starts later at 3.6 s (p=0.72).
        val profile = AdaptiveBassSwapAnalyzer.planBassSwap(
            TransitionArchetype.FILTER_DROP_SLAM, AutoDjStyle.IMPACT, beatMatched = false, isNaturalFade = false,
            highConf, outA, inB, inStruct, 174_000L, 0L, 5_000L, 1f, 1f, commitProgress = 0.50f, vocalSwapProgress = 0.50f, inFullDropMs = null,
        )
        val (outAtSlam, inAfterSlam) = profile.evaluate(0.54f)
        assertEquals("Track A bass must be cut by slam", 0f, outAtSlam, 0.01f)
        assertEquals("Solo Track B bass must be full right after slam", 1f, inAfterSlam, 0.01f)
    }

    // -------------------------------------------------------------------------
    // Real 48 kHz Dual-Deck DSP Low-Band (< 180 Hz) Verification
    // -------------------------------------------------------------------------

    @Test
    fun `real DSP - PRESERVE_OUTGOING_BASS prevents low-end void when Track B has bassless intro`() {
        val sr = 48_000
        val mixSec = 8.0
        val frames = (mixSec * sr).toInt()
        val lA = FloatArray(frames)
        val rA = FloatArray(frames)
        val lB = FloatArray(frames)
        val rB = FloatArray(frames)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            // Track A: steady 65 Hz sub-bass + 220 Hz chord
            val sA = (0.36 * sin(2 * PI * 65.0 * t) + 0.18 * sin(2 * PI * 220.0 * t)).toFloat()
            // Track B: bassless 880 Hz pad for 0..5.2 s (p=0..0.65), then 65 Hz sub-bass enters at 5.2 s!
            val subB = if (t >= 5.2) 0.36 * sin(2 * PI * 65.0 * t) else 0.0
            val sB = (subB + 0.18 * sin(2 * PI * 880.0 * t)).toFloat()
            lA[f] = sA; rA[f] = sA
            lB[f] = sB; rB[f] = sB
        }

        val outA = TrackWindowAnalysis(
            beatGrid = syntheticGrid(124.0, 150.0, 80),
            lastVocalEndMs = 154_000L,
            camelotKey = 7,
            keyConfidence = 0.85f,
            energyCurve = constantCurve(80, 0.80f),
            vocalCurve = constantCurve(80, 0.05f),
            percCurve = constantCurve(80, 0.65f),
            bassCurve = constantCurve(80, 0.82f),
            curveStartMs = 150_000L,
        )
        val inB = TrackWindowAnalysis(
            beatGrid = syntheticGrid(124.0, 0.0, 80),
            inVocalEntryMs = 20_000L,
            camelotKey = 7,
            keyConfidence = 0.85f,
            energyCurve = constantCurve(80, 0.72f),
            vocalCurve = constantCurve(80, 0.05f),
            percCurve = curveFromRanges(80, 0L, baseValue = 0.25f, ranges = listOf(Triple(5_200L, 40_000L, 0.68f))),
            bassCurve = curveFromRanges(80, 0L, baseValue = 0.12f, ranges = listOf(Triple(5_200L, 40_000L, 0.82f))),
            curveStartMs = 0L,
        )
        val adaptiveProfile = AdaptiveBassSwapAnalyzer.planBassSwap(
            TransitionArchetype.LONG_CLUB_BLEND, AutoDjStyle.SMOOTH, beatMatched = true, isNaturalFade = false,
            TransitionConfidence(0.92f, ReliabilityTier.HIGH_SYNC, 1f, 0.92f, 0.95f, 0.95f, 50_000L, true, true),
            outA, inB, MusicalStructureProfile(emptyList(), emptyList(), 4, false),
            160_000L, 0L, 8_000L, 1f, 1f, 0.50f, 0.50f, null,
        )
        assertEquals(BassSwapMode.PRESERVE_OUTGOING_BASS, adaptiveProfile.mode)

        val adaptivePlan = DjTransitionPlan(
            outStartMs = 160_000L, inStartMs = 0L, mixDurationMs = 8_000L,
            beatMatched = true, initialIncomingSpeed = 1f, useBassSwap = true,
            archetype = TransitionArchetype.LONG_CLUB_BLEND, style = AutoDjStyle.SMOOTH,
            commitProgress = 0.50f, bassSwapProfile = adaptiveProfile,
        )
        val naiveMidSwapPlan = adaptivePlan.copy(
            bassSwapProfile = BassSwapProfile(BassSwapMode.FAST_DOWNBEAT_CUT, 0.42f, 0.52f, 0.42f, 0.52f),
        )

        val adaptiveLowDb = renderAndMeasureLowBandDb(adaptivePlan, lA, rA, lB, rB, sr, windowStartSec = 4.0, windowEndSec = 5.0)
        val naiveLowDb = renderAndMeasureLowBandDb(naiveMidSwapPlan, lA, rA, lB, rB, sr, windowStartSec = 4.0, windowEndSec = 5.0)
        assertTrue(
            "PRESERVE_OUTGOING_BASS ($adaptiveLowDb dB) must keep low-end dramatically fuller than naive mid-swap ($naiveLowDb dB) during bassless intro",
            adaptiveLowDb > naiveLowDb + 5.0,
        )
    }

    @Test
    fun `real DSP - PRE_DROP_CLEAR creates measurable pre-drop sub tension and full Beat 1 sub impact`() {
        val sr = 48_000
        val mixSec = 6.0
        val frames = (mixSec * sr).toInt()
        val lA = FloatArray(frames)
        val rA = FloatArray(frames)
        val lB = FloatArray(frames)
        val rB = FloatArray(frames)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val sA = (0.38 * sin(2 * PI * 65.0 * t) + 0.16 * sin(2 * PI * 440.0 * t)).toFloat()
            val sB = (0.38 * sin(2 * PI * 72.0 * t) + 0.16 * sin(2 * PI * 523.25 * t)).toFloat()
            lA[f] = sA; rA[f] = sA
            lB[f] = sB; rB[f] = sB
        }

        val plan = DjTransitionPlan(
            outStartMs = 160_000L, inStartMs = 0L, mixDurationMs = 6_000L,
            beatMatched = true, initialIncomingSpeed = 1f, useBassSwap = true,
            archetype = TransitionArchetype.PHRASE_DROP_SWAP, style = AutoDjStyle.DYNAMIC,
            commitProgress = 0.60f,
            bassSwapProfile = BassSwapProfile(BassSwapMode.PRE_DROP_CLEAR, 0.44f, 0.55f, 0.585f, 0.615f),
        )
        val preDropLowDb = renderAndMeasureLowBandDb(plan, lA, rA, lB, rB, sr, windowStartSec = 3.25, windowEndSec = 3.50) // p = 0.54..0.58
        val postDropLowDb = renderAndMeasureLowBandDb(plan, lA, rA, lB, rB, sr, windowStartSec = 3.85, windowEndSec = 4.35) // p = 0.64..0.72
        assertTrue(
            "Expected >= 6 dB Beat 1 sub-bass release contrast (pre=$preDropLowDb dB, post=$postDropLowDb dB)",
            postDropLowDb - preDropLowDb >= 6.0,
        )
    }

    @Test
    fun `real DSP - TIGHT_KICK_SEPARATION prevents double-kick low-band surge on unsynced bass`() {
        val sr = 48_000
        val mixSec = 6.0
        val frames = (mixSec * sr).toInt()
        val lA = FloatArray(frames)
        val rA = FloatArray(frames)
        val lB = FloatArray(frames)
        val rB = FloatArray(frames)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            // Coherent in-phase 65 Hz sub on both decks -> simultaneous overlap would surge +6 dB!
            val s = (0.35 * sin(2 * PI * 65.0 * t) + 0.14 * sin(2 * PI * 330.0 * t)).toFloat()
            lA[f] = s; rA[f] = s
            lB[f] = s; rB[f] = s
        }

        val plan = DjTransitionPlan(
            outStartMs = 160_000L, inStartMs = 0L, mixDurationMs = 6_000L,
            beatMatched = false, initialIncomingSpeed = 1f, useBassSwap = true,
            archetype = TransitionArchetype.VOCAL_HANDOFF_POCKET, style = AutoDjStyle.DYNAMIC,
            commitProgress = 0.50f, vocalSwapProgress = 0.50f,
            bassSwapProfile = BassSwapProfile(BassSwapMode.TIGHT_KICK_SEPARATION, 0.35f, 0.47f, 0.51f, 0.59f),
        )
        val baselineLowDb = renderAndMeasureLowBandDb(plan, lA, rA, lB, rB, sr, windowStartSec = 0.3, windowEndSec = 0.9)
        var peakMidLowDb = Double.NEGATIVE_INFINITY
        var sec = 1.0
        while (sec < 5.0) {
            val db = renderAndMeasureLowBandDb(plan, lA, rA, lB, rB, sr, windowStartSec = sec, windowEndSec = sec + 0.35)
            if (db > peakMidLowDb) peakMidLowDb = db
            sec += 0.35
        }
        assertTrue(
            "TIGHT_KICK_SEPARATION must prevent +6 dB double-kick low-band surge (peak=$peakMidLowDb dB, base=$baselineLowDb dB)",
            peakMidLowDb <= baselineLowDb + 1.8,
        )
    }

    // -------------------------------------------------------------------------
    // Room v43 Cache Round-Trip & Adversarial Stress Suite
    // -------------------------------------------------------------------------

    @Test
    fun `Room v43 cached profile round-trip without persisted bassCurve still plans P0 and P1 cleanly`() {
        val sr = 48_000
        val frames = 10 * sr
        val pcm = FloatArray(frames) { f ->
            val t = f.toDouble() / sr
            val kick = 0.45 * exp(-(t % 0.5) * 32.0) * sin(2 * PI * 75.0 * t)
            (kick + 0.20 * sin(2 * PI * 220.0 * t)).toFloat()
        }
        val tailRaw = TrackContextStreamAnalyzer(sr, 170_000L, isTail = true, expectedWindowMs = 10_000L).apply {
            feedStereo(pcm, pcm, frames)
        }.finish(true)!!
        val headRaw = TrackContextStreamAnalyzer(sr, 0L, isTail = false, expectedWindowMs = 10_000L).apply {
            feedStereo(pcm, pcm, frames)
        }.finish(true)!!

        // Round-trip through Room v43 entity mapper (which does not persist bassCurve).
        val entityA = DjTrackProfileMapper.merge("trackA", 180_000L, 1_000L, null, tail = tailRaw)
        val entityB = DjTrackProfileMapper.merge("trackB", 180_000L, 1_000L, null, head = headRaw)
        val cachedOut = DjTrackProfileMapper.toTailAnalysis(entityA)!!
        val cachedIn = DjTrackProfileMapper.toHeadAnalysis(entityB)!!
        assertTrue("Legacy Room v43 mapper leaves bassCurve empty", cachedOut.bassCurve.isEmpty())
        assertTrue("Fallback bassEnergyAt must still return valid non-zero energy", cachedOut.meanBassEnergy(171_000L, 179_000L) > 0.20f)

        val plan = DjTransitionPlanner.plan(180_000L, 180_000L, 8_000L, cachedOut, cachedIn, AutoDjStyle.DYNAMIC)
        assertNotNull(plan)
        assertNotNull(plan!!.bassSwapProfile)
        assertTrue(plan.mixDurationMs in DjTransitionPlanner.MIN_DJ_DURATION_MS..DjTransitionPlanner.MAX_DJ_DURATION_MS)
    }

    @Test
    fun `adversarial edge cases - extreme durations, BPMs, half-double time, and degenerate curves never crash`() {
        val degenerateAnalyses = listOf(
            // Zero / NaN BPM, empty beatsSec
            TrackWindowAnalysis(BeatGrid(0.0, 0.0, DoubleArray(0), 0.0, 0.0, -1), lufs = Float.NaN),
            TrackWindowAnalysis(BeatGrid(Double.NaN, 0.0, doubleArrayOf(0.0), 1.0, 0.9, 0), curveStepMs = 0L),
            // 1-bin curve & curveStartMs past duration
            TrackWindowAnalysis(null, energyCurve = byteArrayOf(120), vocalCurve = byteArrayOf(80), percCurve = byteArrayOf(60), bassCurve = byteArrayOf(50), curveStartMs = 999_000L),
            // Extreme slow doom (52 BPM) & fast DnB/speedcore (174 / 210 BPM)
            TrackWindowAnalysis(syntheticGrid(52.0, 150.0, 28), energyCurve = constantCurve(30, 0.6f), vocalCurve = constantCurve(30, 0.1f), percCurve = constantCurve(30, 0.4f), bassCurve = constantCurve(30, 0.7f), curveStartMs = 150_000L),
            TrackWindowAnalysis(syntheticGrid(174.0, 0.0, 80), energyCurve = constantCurve(40, 0.85f), vocalCurve = constantCurve(40, 0.1f), percCurve = constantCurve(40, 0.75f), bassCurve = constantCurve(40, 0.85f), curveStartMs = 0L),
            TrackWindowAnalysis(syntheticGrid(87.0, 150.0, 44), energyCurve = constantCurve(40, 0.80f), vocalCurve = constantCurve(40, 0.1f), percCurve = constantCurve(40, 0.70f), bassCurve = constantCurve(40, 0.80f), curveStartMs = 150_000L),
            TrackWindowAnalysis(syntheticGrid(210.0, 0.0, 96), energyCurve = constantCurve(40, 0.90f), vocalCurve = constantCurve(40, 0.1f), percCurve = constantCurve(40, 0.85f), bassCurve = constantCurve(40, 0.88f), curveStartMs = 0L),
        )
        val durations = longArrayOf(2_800L, 5_000L, 12_000L, 180_000L)

        for (outAn in degenerateAnalyses) {
            for (inAn in degenerateAnalyses) {
                for (dur in durations) {
                    for (style in AutoDjStyle.entries) {
                        val plan = DjTransitionPlanner.plan(dur, dur, 8_000L, outAn, inAn, style)
                        if (plan != null) {
                            assertTrue(plan.mixDurationMs in DjTransitionPlanner.MIN_DJ_DURATION_MS..DjTransitionPlanner.MAX_DJ_DURATION_MS)
                            assertTrue(plan.outStartMs >= 0L)
                            assertTrue(plan.inStartMs >= 0L)
                            assertTrue(plan.commitProgress.isFinite() && plan.commitProgress in 0f..1f)
                            assertTrue(plan.vocalSwapProgress.isFinite() && plan.vocalSwapProgress in 0f..1f)
                            val (pOut, pIn) = DjTransitionPlanner.evaluateDspFrame(plan, 0.5f, 1f, 1f)
                            assertTrue(pOut.lowGain.isFinite() && pOut.dryFader.isFinite())
                            assertTrue(pIn.lowGain.isFinite() && pIn.dryFader.isFinite())
                        }
                    }
                }
            }
        }

        // Verify 87 BPM <-> 174 BPM octave folding locks exact 1.0x speed!
        val dnbOut = degenerateAnalyses[5] // 87 BPM
        val dnbIn = degenerateAnalyses[4]  // 174 BPM
        val dnbPlan = DjTransitionPlanner.plan(180_000L, 180_000L, 8_000L, dnbOut, dnbIn, AutoDjStyle.DYNAMIC)!!
        assertTrue("87 <-> 174 BPM must octave-fold and beat-match", dnbPlan.beatMatched)
        assertEquals(1.0f, dnbPlan.initialIncomingSpeed, 0.01f)
    }

    /** Renders both tracks through real DjDeckDspProcessors and measures 1-pole LPF (< 180 Hz) RMS in dBFS. */
    private fun renderAndMeasureLowBandDb(
        plan: DjTransitionPlan,
        lA: FloatArray,
        rA: FloatArray,
        lB: FloatArray,
        rB: FloatArray,
        sr: Int,
        windowStartSec: Double,
        windowEndSec: Double,
    ): Double {
        val frames = lA.size
        val bus = SharedTransitionBus()
        val dspA = DjDeckDspProcessor(0, bus)
        val dspB = DjDeckDspProcessor(1, bus)
        val fmt = androidx.media3.common.audio.AudioProcessor.AudioFormat(sr, 2, androidx.media3.common.C.ENCODING_PCM_16BIT)
        dspA.configure(fmt)
        dspB.configure(fmt)
        dspA.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)
        dspB.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)

        val block = 1024
        val inBufA = ByteBuffer.allocateDirect(block * 4).order(ByteOrder.LITTLE_ENDIAN)
        val inBufB = ByteBuffer.allocateDirect(block * 4).order(ByteOrder.LITTLE_ENDIAN)
        val sumMono = FloatArray(frames)
        var cursor = 0
        while (cursor < frames) {
            val len = min(block, frames - cursor)
            val p = cursor.toFloat() / frames.toFloat()
            val (pa, pb) = DjTransitionPlanner.evaluateDspFrame(plan, p, 1f, 1f)
            dspA.setParams(pa)
            dspB.setParams(pb)
            inBufA.clear()
            inBufB.clear()
            for (i in 0 until len) {
                inBufA.putShort((lA[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                inBufA.putShort((rA[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                inBufB.putShort((lB[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                inBufB.putShort((rB[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
            inBufA.flip()
            inBufB.flip()
            dspA.queueInput(inBufA)
            dspB.queueInput(inBufB)
            val outA = dspA.output.order(ByteOrder.LITTLE_ENDIAN)
            val outB = dspB.output.order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until len) {
                val al = if (outA.remaining() >= 4) outA.short / 32768f else 0f
                val ar = if (outA.remaining() >= 2) outA.short / 32768f else 0f
                val bl = if (outB.remaining() >= 4) outB.short / 32768f else 0f
                val br = if (outB.remaining() >= 2) outB.short / 32768f else 0f
                sumMono[cursor + i] = 0.5f * ((al + bl) + (ar + br))
            }
            cursor += len
        }

        // 2-stage 180 Hz low-pass filter on the summed output to isolate sub/kick band.
        val alpha = (2.0 * PI * 180.0 / sr) / (1.0 + 2.0 * PI * 180.0 / sr)
        var y1 = 0.0
        var y2 = 0.0
        val startF = (windowStartSec * sr).toInt().coerceIn(0, frames - 1)
        val endF = (windowEndSec * sr).toInt().coerceIn(startF + 1, frames)
        var sqSum = 0.0
        var count = 0
        for (i in 0 until endF) {
            y1 += alpha * (sumMono[i] - y1)
            y2 += alpha * (y1 - y2)
            if (i >= startF) {
                sqSum += y2 * y2
                count++
            }
        }
        val rms = sqrt(sqSum / count.coerceAtLeast(1)).coerceAtLeast(1e-6)
        return 20.0 * log10(rms)
    }
}
