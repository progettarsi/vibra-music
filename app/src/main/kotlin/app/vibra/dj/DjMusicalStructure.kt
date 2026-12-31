/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.analysis.BeatGrid
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** High-level musical section classification for phrase-aware transition planning. */
enum class MusicalSectionType {
    INTRO,
    VERSE,
    PRE_CHORUS,
    CHORUS,
    BREAKDOWN,
    BUILD_UP,
    DROP,
    OUTRO,
}

/** A contiguous structural phrase or section detected inside an analyzed track window. */
data class MusicalSection(
    val type: MusicalSectionType,
    val startMs: Long,
    val endMs: Long,
    val meanEnergy: Float,
    val meanVocal: Float,
    val meanPerc: Float,
    val meanBass: Float,
    val energySlope: Float,
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/**
 * Multi-bar phrase and section map extracted from a [TrackWindowAnalysis] (`energyCurve`,
 * `vocalCurve`, `percCurve`, `bassCurve`, and [BeatGrid]).
 */
data class MusicalStructureProfile(
    val sections: List<MusicalSection>,
    /** Phrase boundary timestamps (8-, 16-, or 32-bar downbeats when beat-matched). */
    val phraseBoundariesMs: List<Long>,
    /** Dominant structural phrase length in bars (4, 8, 16, or 32). */
    val phraseLengthBars: Int,
    val hasStructure: Boolean,
) {
    fun sectionAt(trackMs: Long): MusicalSection? =
        sections.firstOrNull { trackMs >= it.startMs && trackMs < it.endMs }
            ?: sections.lastOrNull()?.takeIf { trackMs == it.endMs }
            ?: sections.minByOrNull { min(abs(trackMs - it.startMs), abs(trackMs - it.endMs)) }

    fun firstOf(vararg types: MusicalSectionType): MusicalSection? =
        sections.firstOrNull { it.type in types }

    fun lastOf(vararg types: MusicalSectionType): MusicalSection? =
        sections.lastOrNull { it.type in types }

    fun isNearPhraseBoundary(trackMs: Long, toleranceMs: Long = 220L): Boolean =
        phraseBoundariesMs.any { abs(it - trackMs) <= toleranceMs }
}

/**
 * Strategy selected by [AdaptiveBassSwapAnalyzer] based on outgoing & incoming low-frequency
 * energy curves, beat-match state, and imminent drops.
 */
enum class BassSwapMode {
    /** Both tracks carry strong synced bass: crisp swap right on the downbeat. */
    FAST_DOWNBEAT_CUT,

    /** Outgoing bass is fading or soft: progressive low-end handoff. */
    PROGRESSIVE_HANDOFF,

    /** Unsynced or incompatible kicks with bass on both decks: zero-overlap low separation. */
    TIGHT_KICK_SEPARATION,

    /** Incoming intro lacks bass: keep outgoing bass anchored until incoming bass/drop enters. */
    PRESERVE_OUTGOING_BASS,

    /** Incoming drop imminent: clear outgoing sub-bass 1-2 beats before Beat 1 impact. */
    PRE_DROP_CLEAR,
}

/**
 * Continuous adaptive low-band crossover choreography consumed by `DjTransitionPlanner.evaluateDspFrame`.
 */
data class BassSwapProfile(
    val mode: BassSwapMode = BassSwapMode.PROGRESSIVE_HANDOFF,
    val outCutStart: Float = 0.40f,
    val outCutEnd: Float = 0.60f,
    val inOpenStart: Float = 0.40f,
    val inOpenEnd: Float = 0.60f,
    val inLowFloor: Float = 0.0f,
    val outLowFloor: Float = 0.0f,
    val outBassEnergy: Float = 0.5f,
    val inBassEnergy: Float = 0.5f,
) {
    /** Evaluates `(outgoingLowGain, incomingLowGain)` in `0f..1f` at normalized [progress]. */
    fun evaluate(progress: Float): Pair<Float, Float> {
        val p = progress.coerceIn(0f, 1f)
        val outT = smoothstep(outCutStart, outCutEnd, p)
        val inT = smoothstep(inOpenStart, inOpenEnd, p)
        val outLow = (1f - (1f - outLowFloor) * outT).coerceIn(0f, 1f)
        val inLow = (inLowFloor + (1f - inLowFloor) * inT).coerceIn(0f, 1f)
        return outLow to inLow
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

/**
 * P1-1: Recognizes musical phrases (8-, 16-, and 32-bar structures) and high-level sections
 * (`INTRO`, `VERSE`, `PRE_CHORUS`, `CHORUS`, `BREAKDOWN`, `BUILD_UP`, `DROP`, `OUTRO`) directly
 * from the already-extracted 500 ms curves and beat grid without re-decoding audio.
 */
object MusicalStructureAnalyzer {
    private const val FALLBACK_BLOCK_MS = 4_000L

    fun analyze(
        analysis: TrackWindowAnalysis?,
        windowStartMs: Long,
        windowEndMs: Long,
        isTail: Boolean,
    ): MusicalStructureProfile {
        if (analysis == null || analysis.energyCurve.size < 6 || windowEndMs <= windowStartMs + 1_500L) {
            return MusicalStructureProfile(
                sections = emptyList(),
                phraseBoundariesMs = emptyList(),
                phraseLengthBars = 4,
                hasStructure = false,
            )
        }

        val curveStart = analysis.curveStartMs
        val curveEnd = curveStart + analysis.energyCurve.size * analysis.curveStepMs
        val effStartMs = max(windowStartMs, curveStart)
        val effEndMs = min(windowEndMs, curveEnd)
        if (effEndMs <= effStartMs + 1_500L) {
            return MusicalStructureProfile(emptyList(), emptyList(), 4, false)
        }

        // 1. Detect multi-bar phrase grid (8, 16, or 32 bars) when a reliable beat grid exists.
        val grid = analysis.beatGrid?.takeIf { it.isBeatMatchable && it.beatsSec.size >= 16 }
        val (phraseLengthBars, phraseBoundariesMs, blockEdges) =
            if (grid != null) {
                detectMultiBarPhraseGrid(grid, analysis, effStartMs, effEndMs)
            } else {
                val edges = buildFixedEdges(effStartMs, effEndMs, FALLBACK_BLOCK_MS)
                Triple(4, edges, edges)
            }

        if (blockEdges.size < 2) {
            return MusicalStructureProfile(emptyList(), phraseBoundariesMs, phraseLengthBars, false)
        }

        // 2. Measure features per structural block.
        data class RawBlock(
            val startMs: Long,
            val endMs: Long,
            val energy: Float,
            val vocal: Float,
            val perc: Float,
            val bass: Float,
            val slope: Float,
            val relPos: Float,
        )

        val blocks = ArrayList<RawBlock>(blockEdges.size - 1)
        val spanMs = (effEndMs - effStartMs).coerceAtLeast(1L).toFloat()
        for (i in 0 until blockEdges.lastIndex) {
            val s = blockEdges[i]
            val e = blockEdges[i + 1]
            if (e <= s + 250L) continue
            val mEnergy = meanOf(s, e, analysis.curveStepMs) { analysis.energyAt(it) }
            val mVocal = meanOf(s, e, analysis.curveStepMs) { analysis.vocalProbAt(it) }
            val mPerc = meanOf(s, e, analysis.curveStepMs) { analysis.percussiveRatioAt(it) }
            val mBass = meanOf(s, e, analysis.curveStepMs) { analysis.bassEnergyAt(it) }
            val quarter = ((e - s) / 4L).coerceAtLeast(250L)
            val halfStep = (analysis.curveStepMs / 2L).coerceAtLeast(100L)
            val eStart = meanOf(s, min(e - halfStep, s + quarter), analysis.curveStepMs) { analysis.energyAt(it) }
            val eEnd = meanOf(max(s, e - quarter), max(s, e - halfStep), analysis.curveStepMs) { analysis.energyAt(it) }
            val slope = (eEnd - eStart).coerceIn(-1f, 1f)
            val midPos = ((s + e) * 0.5f - effStartMs) / spanMs
            blocks.add(RawBlock(s, e, mEnergy, mVocal, mPerc, mBass, slope, midPos.coerceIn(0f, 1f)))
        }

        if (blocks.isEmpty()) {
            return MusicalStructureProfile(emptyList(), phraseBoundariesMs, phraseLengthBars, false)
        }

        val sortedEnergies = blocks.map { it.energy }.sorted()
        val sortedBass = blocks.map { it.bass }.sorted()
        val p75Energy = sortedEnergies[((sortedEnergies.size - 1) * 3) / 4].coerceAtLeast(0.20f)
        val p75Bass = sortedBass[((sortedBass.size - 1) * 3) / 4].coerceAtLeast(0.18f)
        val maxEnergy = sortedEnergies.last().coerceAtLeast(0.20f)
        val dropMs = analysis.inFullDropMs

        // 3. Classify each block into MusicalSectionType using local + neighbor context.
        val rawTypes = Array(blocks.size) { MusicalSectionType.VERSE }
        for (i in blocks.indices) {
            val b = blocks[i]
            val prev = blocks.getOrNull(i - 1)
            val next = blocks.getOrNull(i + 1)
            val containsDrop = dropMs != null && dropMs in (b.startMs - 750L)..(b.endMs - 250L)
            val nextIsHighPeak = next != null && next.energy >= p75Energy * 0.90f && (next.energy - b.energy) >= 0.08f
            val prevEnergyJump = prev != null && (b.energy - prev.energy) >= 0.14f

            rawTypes[i] =
                when {
                    // Explicit or unmistakable DROP: high energy + strong drums/bass + impact jump or landmark.
                    (containsDrop || (b.energy >= maxEnergy * 0.88f && (prevEnergyJump || b.perc >= 0.48f))) &&
                        b.perc >= 0.36f &&
                        b.bass >= p75Bass * 0.80f &&
                        b.vocal < 0.50f ->
                        MusicalSectionType.DROP

                    // BUILD_UP: genuine rising energy ramp into a high-energy peak/drop (never a flat low-bass breakdown).
                    (b.slope >= 0.14f || (nextIsHighPeak && b.slope >= 0.09f)) &&
                        (nextIsHighPeak || (!isTail && b.energy < maxEnergy * 0.92f)) &&
                        !(b.energy <= p75Energy * 0.58f && b.bass < p75Bass * 0.45f && b.slope < 0.16f) &&
                        !(isTail && i == blocks.lastIndex) ->
                        MusicalSectionType.BUILD_UP

                    // CHORUS: high energy with active lead vocals.
                    b.energy >= p75Energy * 0.86f && b.vocal >= 0.40f ->
                        MusicalSectionType.CHORUS

                    // PRE_CHORUS: vocals rising in energy or directly preceding a peak/chorus.
                    b.vocal >= 0.38f && (b.slope >= 0.08f || nextIsHighPeak) ->
                        MusicalSectionType.PRE_CHORUS

                    // INTRO: opening low-vocal region of head window before the main peak.
                    !isTail && i <= blocks.size / 2 && b.vocal < 0.38f &&
                        (b.energy < p75Energy * 0.88f || (dropMs != null && b.endMs <= dropMs + 500L)) ->
                        MusicalSectionType.INTRO

                    // OUTRO: trailing low-vocal region of tail window (post-chorus/post-vocal or fading).
                    isTail && b.vocal < 0.36f &&
                        (i >= blocks.size / 2 || (analysis.lastVocalEndMs != null && b.startMs >= analysis.lastVocalEndMs - 500L)) ->
                        MusicalSectionType.OUTRO

                    // BREAKDOWN: noticeable energy & low-end dip between active sections.
                    b.energy <= p75Energy * 0.68f && (b.bass < p75Bass * 0.72f || b.perc < 0.35f) ->
                        MusicalSectionType.BREAKDOWN

                    // High-energy instrumental body -> DROP; vocal body -> VERSE.
                    b.vocal < 0.36f && b.energy >= p75Energy * 0.88f && b.perc >= 0.42f ->
                        MusicalSectionType.DROP

                    else -> MusicalSectionType.VERSE
                }
        }

        // Refine PRE_CHORUS when a vocal block immediately precedes a CHORUS or DROP.
        for (i in 0 until blocks.lastIndex) {
            if (rawTypes[i] == MusicalSectionType.VERSE &&
                blocks[i].vocal >= 0.38f &&
                (rawTypes[i + 1] == MusicalSectionType.CHORUS || rawTypes[i + 1] == MusicalSectionType.DROP) &&
                blocks[i + 1].energy >= blocks[i].energy + 0.06f
            ) {
                rawTypes[i] = MusicalSectionType.PRE_CHORUS
            }
        }

        // 4. Merge adjacent blocks of identical type into contiguous MusicalSection spans.
        val merged = ArrayList<MusicalSection>(blocks.size)
        var i = 0
        while (i < blocks.size) {
            val type = rawTypes[i]
            val start = blocks[i].startMs
            var end = blocks[i].endMs
            var eSum = 0f
            var vSum = 0f
            var pSum = 0f
            var bSum = 0f
            var durSum = 0f
            val firstE = blocks[i].energy
            var lastE = blocks[i].energy
            while (i < blocks.size && rawTypes[i] == type) {
                val blk = blocks[i]
                val w = (blk.endMs - blk.startMs).coerceAtLeast(1L).toFloat()
                end = blk.endMs
                eSum += blk.energy * w
                vSum += blk.vocal * w
                pSum += blk.perc * w
                bSum += blk.bass * w
                durSum += w
                lastE = blk.energy
                i++
            }
            val inv = 1f / durSum.coerceAtLeast(1f)
            merged.add(
                MusicalSection(
                    type = type,
                    startMs = start,
                    endMs = end,
                    meanEnergy = (eSum * inv).coerceIn(0f, 1f),
                    meanVocal = (vSum * inv).coerceIn(0f, 1f),
                    meanPerc = (pSum * inv).coerceIn(0f, 1f),
                    meanBass = (bSum * inv).coerceIn(0f, 1f),
                    energySlope = (lastE - firstE).coerceIn(-1f, 1f),
                ),
            )
        }

        return MusicalStructureProfile(
            sections = merged,
            phraseBoundariesMs = phraseBoundariesMs,
            phraseLengthBars = phraseLengthBars,
            hasStructure = merged.isNotEmpty(),
        )
    }

    /**
     * Evaluates musical structural compatibility (`0f..1f`) between outgoing and incoming sections
     * for a candidate transition, rewarding iconic DJ pairings such as `BUILD_UP -> DROP` and
     * `OUTRO -> INTRO`, plus 8/16/32-bar phrase alignment.
     */
    fun scoreStructuralPairing(
        plan: DjTransitionPlan,
        outStructure: MusicalStructureProfile,
        inStructure: MusicalStructureProfile,
    ): Float {
        if (!outStructure.hasStructure && !inStructure.hasStructure) return 0.65f

        val outCommitMs = plan.outStartMs + (plan.mixDurationMs * plan.commitProgress).roundToLong()
        val inCommitMs = plan.inStartMs + (plan.mixDurationMs * plan.commitProgress * plan.initialIncomingSpeed).roundToLong()
        val outStartSec = outStructure.sectionAt(plan.outStartMs)
        // Outgoing concludes a phrase up to commitProgress; incoming launches a phrase at commitProgress.
        val outCommitSec = outStructure.sectionAt(max(plan.outStartMs, outCommitMs - 1L))
        val inStartSec = inStructure.sectionAt(plan.inStartMs)
        val inCommitSec = inStructure.sectionAt(inCommitMs)

        val outType = outCommitSec?.type ?: outStartSec?.type
        val inType = inCommitSec?.type ?: inStartSec?.type

        var score =
            when {
                // Iconic club crescendo -> incoming drop right on Beat 1!
                outType == MusicalSectionType.BUILD_UP && inType == MusicalSectionType.DROP -> 1.00f
                // Classic transparent blend: outro riding into intro or breakdown.
                outType == MusicalSectionType.OUTRO &&
                    (inType == MusicalSectionType.INTRO || inType == MusicalSectionType.BREAKDOWN) -> 0.94f
                // High-impact outro/breakdown launching straight into a drop or build-up.
                (outType == MusicalSectionType.OUTRO || outType == MusicalSectionType.BREAKDOWN) &&
                    (inType == MusicalSectionType.DROP || inType == MusicalSectionType.BUILD_UP) ->
                    if (plan.style == AutoDjStyle.SMOOTH) 0.78f else 0.92f
                // Pre-chorus/chorus concluding into clean incoming drop/intro/verse.
                (outType == MusicalSectionType.PRE_CHORUS || outType == MusicalSectionType.CHORUS) &&
                    (inType == MusicalSectionType.DROP || inType == MusicalSectionType.INTRO) -> 0.86f
                // Breakdown-to-breakdown or outro-to-verse smooth continuity.
                outType == MusicalSectionType.BREAKDOWN && inType == MusicalSectionType.INTRO -> 0.90f
                outType == MusicalSectionType.OUTRO && inType == MusicalSectionType.VERSE -> 0.82f
                outType == MusicalSectionType.DROP && inType == MusicalSectionType.DROP -> 0.80f
                // Clashing main hooks (chorus over chorus) or abandoning a build-up into a dead intro.
                outType == MusicalSectionType.CHORUS && inType == MusicalSectionType.CHORUS -> 0.38f
                outType == MusicalSectionType.BUILD_UP && inType == MusicalSectionType.INTRO -> 0.45f
                else -> 0.72f
            }

        // Reward multi-bar phrase boundary alignment (8-, 16-, or 32-bar phrasing).
        val outAligned =
            outStructure.isNearPhraseBoundary(plan.outStartMs) ||
                outStructure.isNearPhraseBoundary(outCommitMs)
        val inAligned =
            inStructure.isNearPhraseBoundary(plan.inStartMs) ||
                inStructure.isNearPhraseBoundary(inCommitMs)
        if (outAligned && inAligned) {
            val phraseScale =
                when {
                    max(outStructure.phraseLengthBars, inStructure.phraseLengthBars) >= 16 -> 0.12f
                    max(outStructure.phraseLengthBars, inStructure.phraseLengthBars) >= 8 -> 0.09f
                    else -> 0.05f
                }
            score += phraseScale
        } else if (outAligned || inAligned) {
            score += 0.04f
        }

        // Extra reward when an incoming BUILD_UP culminates in an incoming DROP right at commitProgress.
        if (inStartSec?.type == MusicalSectionType.BUILD_UP && inCommitSec?.type == MusicalSectionType.DROP) {
            score += 0.06f
        }

        return score.coerceIn(0f, 1f)
    }

    private fun detectMultiBarPhraseGrid(
        grid: BeatGrid,
        analysis: TrackWindowAnalysis,
        effStartMs: Long,
        effEndMs: Long,
    ): Triple<Int, List<Long>, List<Long>> {
        val downbeatOffset = grid.downbeat.takeIf { it in grid.beatsSec.indices } ?: 0
        val barTimesMs = ArrayList<Long>()
        var i = downbeatOffset
        while (i < grid.beatsSec.size) {
            val tMs = (grid.beatsSec[i] * 1_000.0).roundToLong()
            if (tMs in effStartMs..effEndMs) {
                barTimesMs.add(tMs)
            }
            i += 4
        }
        if (barTimesMs.size < 4) {
            val edges = buildFixedEdges(effStartMs, effEndMs, FALLBACK_BLOCK_MS)
            return Triple(4, edges, edges)
        }

        // Compute multi-feature novelty at each bar downbeat.
        val novelty = DoubleArray(barTimesMs.size) { idx ->
            val tMs = barTimesMs[idx]
            val eDiff = abs(analysis.energyAt(tMs + 1_000L) - analysis.energyAt(tMs - 1_000L))
            val pDiff = abs(analysis.percussiveRatioAt(tMs + 1_000L) - analysis.percussiveRatioAt(tMs - 1_000L))
            val vDiff = abs(analysis.vocalProbAt(tMs + 1_000L) - analysis.vocalProbAt(tMs - 1_000L))
            val bDiff = abs(analysis.bassEnergyAt(tMs + 1_000L) - analysis.bassEnergyAt(tMs - 1_000L))
            var score = eDiff + 0.6 * pDiff + 0.5 * vDiff + 0.4 * bDiff
            val anchorMs = analysis.inFullDropMs ?: analysis.inVocalEntryMs ?: analysis.lastVocalEndMs
            if (anchorMs != null && abs(tMs - anchorMs) <= 450L) score += 1.2
            score
        }
        val globalMeanNov = novelty.average().coerceAtLeast(1e-4)

        // Evaluate candidate phrase lengths (32, 16, 8, 4 bars); require at least 2 occurrences of
        // the winning phase for > 4-bar phrases so a single novelty spike never locks a bogus period.
        var chosenBars = 4
        var chosenPhase = 0
        val candidateLengths = intArrayOf(32, 16, 8, 4)
        for (lenBars in candidateLengths) {
            if (lenBars > 4 && barTimesMs.size < lenBars + 4) continue
            val phaseSums = DoubleArray(lenBars)
            val phaseCounts = IntArray(lenBars)
            for (b in barTimesMs.indices) {
                val ph = b % lenBars
                phaseSums[ph] += novelty[b]
                phaseCounts[ph]++
            }
            var bestPh = -1
            var bestMean = -1.0
            val minPhaseHits = if (lenBars > 4) 2 else 1
            for (ph in 0 until lenBars) {
                if (phaseCounts[ph] < minPhaseHits) continue
                val m = phaseSums[ph] / phaseCounts[ph]
                if (m > bestMean) {
                    bestMean = m
                    bestPh = ph
                }
            }
            if (bestPh < 0) continue
            val requiredRatio =
                when (lenBars) {
                    32 -> 1.35
                    16 -> 1.22
                    8 -> 1.12
                    else -> 0.0
                }
            if (bestMean >= globalMeanNov * requiredRatio) {
                chosenBars = lenBars
                chosenPhase = bestPh
                break
            }
        }

        val phraseBoundaries = ArrayList<Long>()
        for (b in barTimesMs.indices) {
            if (b % chosenBars == chosenPhase) {
                phraseBoundaries.add(barTimesMs[b])
            }
        }

        // Section analysis uses 4-bar blocks (or 8-bar for 32-bar tracks) so sections resolve cleanly.
        val blockStepBars = if (chosenBars >= 32) 8 else 4
        val blockEdges = ArrayList<Long>()
        blockEdges.add(effStartMs)
        for (b in barTimesMs.indices) {
            if (b % blockStepBars == (chosenPhase % blockStepBars)) {
                val t = barTimesMs[b]
                if (t > blockEdges.last() + 1_500L && t < effEndMs - 1_500L) {
                    blockEdges.add(t)
                }
            }
        }
        blockEdges.add(effEndMs)

        return Triple(chosenBars, phraseBoundaries, blockEdges)
    }

    private fun buildFixedEdges(startMs: Long, endMs: Long, stepMs: Long): List<Long> {
        val edges = ArrayList<Long>()
        var t = startMs
        while (t < endMs - 1_500L) {
            edges.add(t)
            t += stepMs
        }
        edges.add(endMs)
        return edges
    }

    private inline fun meanOf(
        startMs: Long,
        endMs: Long,
        stepMs: Long,
        sample: (Long) -> Float,
    ): Float {
        val step = stepMs.coerceAtLeast(250L)
        var sum = 0f
        var count = 0
        var t = startMs
        while (t <= endMs) {
            sum += sample(t)
            count++
            t += step
        }
        return if (count == 0) 0f else sum / count
    }
}

/**
 * P1-2: Adaptive low-frequency bass swap policy analyzing outgoing & incoming bass energy curves,
 * kick compatibility, bassless intros, fading outros, and imminent drops.
 */
object AdaptiveBassSwapAnalyzer {
    private const val STRONG_BASS_THRESH = 0.56f
    private const val MODERATE_BASS_THRESH = 0.40f
    private const val WEAK_INTRO_BASS_THRESH = 0.28f

    fun planBassSwap(
        archetype: TransitionArchetype,
        style: AutoDjStyle,
        beatMatched: Boolean,
        isNaturalFade: Boolean,
        confidence: TransitionConfidence,
        outgoing: TrackWindowAnalysis?,
        incoming: TrackWindowAnalysis?,
        inStructure: MusicalStructureProfile,
        outStartMs: Long,
        inStartMs: Long,
        mixDurationMs: Long,
        outSpeed: Float,
        inSpeed: Float,
        commitProgress: Float,
        vocalSwapProgress: Float,
        inFullDropMs: Long?,
    ): BassSwapProfile {
        val safeMixMs = mixDurationMs.coerceAtLeast(1L)
        val outEndMs = outStartMs + (safeMixMs * outSpeed).roundToLong()
        val inEndMs = inStartMs + (safeMixMs * inSpeed).roundToLong()

        val hasBassContext =
            (outgoing != null && (outgoing.bassCurve.isNotEmpty() || outgoing.energyCurve.isNotEmpty())) &&
                (incoming != null && (incoming.bassCurve.isNotEmpty() || incoming.energyCurve.isNotEmpty()))

        val outBass = outgoing?.meanBassEnergy(outStartMs, outEndMs) ?: 0.5f
        val inBass = incoming?.meanBassEnergy(inStartMs, inEndMs) ?: 0.5f

        // Special fixed-character archetypes retain their transparent fade / ambient low floors.
        if (archetype == TransitionArchetype.NATURAL_FADEOUT_BRIDGE || isNaturalFade) {
            return BassSwapProfile(
                mode = BassSwapMode.PROGRESSIVE_HANDOFF,
                outCutStart = 0.45f,
                outCutEnd = 0.90f,
                inOpenStart = 0.15f,
                inOpenEnd = 0.65f,
                inLowFloor = 0.35f,
                outLowFloor = 0.45f,
                outBassEnergy = outBass,
                inBassEnergy = inBass,
            )
        }

        if (confidence.tier == ReliabilityTier.NATURAL_CLEAN_FADE) {
            return BassSwapProfile(
                mode = BassSwapMode.PROGRESSIVE_HANDOFF,
                outCutStart = 0.25f,
                outCutEnd = 0.78f,
                inOpenStart = 0.22f,
                inOpenEnd = 0.75f,
                inLowFloor = 0.15f,
                outLowFloor = 0.15f,
                outBassEnergy = outBass,
                inBassEnergy = inBass,
            )
        }

        if (!hasBassContext) {
            return defaultProfileForArchetype(archetype, style, commitProgress, vocalSwapProgress, outBass, inBass)
        }

        val outFirstHalfBass = outgoing.meanBassEnergy(outStartMs, outStartMs + ((outEndMs - outStartMs) / 2L))
        val outSecondHalfBass = outgoing.meanBassEnergy(outStartMs + ((outEndMs - outStartMs) / 2L), outEndMs)
        val outBassSlope = outSecondHalfBass - outFirstHalfBass

        val earlySpanMs = (safeMixMs * 0.40f * inSpeed).roundToLong().coerceAtLeast(500L)
        val inEarlyBass = incoming.meanBassEnergy(inStartMs, inStartMs + earlySpanMs)
        val inLateBass = incoming.meanBassEnergy(inStartMs + earlySpanMs, inEndMs)

        // Check for an imminent drop on Track B (landmark or detected DROP section inside 0.35..0.78).
        val dropTargetMs =
            inFullDropMs
                ?: inStructure.firstOf(MusicalSectionType.DROP)?.startMs
        val dropProgress =
            dropTargetMs
                ?.let { ((it - inStartMs) / inSpeed.coerceAtLeast(0.5f)) / safeMixMs.toFloat() }
                ?.takeIf { it in 0.36f..0.78f }
        val inPostDropBass =
            if (dropTargetMs != null) {
                incoming.meanBassEnergy(dropTargetMs, min(inEndMs, dropTargetMs + 4_000L))
            } else {
                inLateBass
            }

        val swapCenter =
            when (archetype) {
                TransitionArchetype.VOCAL_HANDOFF_POCKET -> vocalSwapProgress.coerceIn(0.32f, 0.68f)
                TransitionArchetype.PHRASE_DROP_SWAP -> commitProgress.coerceIn(0.45f, 0.74f)
                TransitionArchetype.FILTER_DROP_SLAM -> commitProgress.coerceIn(0.42f, 0.62f)
                else -> commitProgress.coerceIn(0.44f, 0.64f)
            }

        // FILTER_DROP_SLAM dry-cuts A right at swapCenter (slam) and launches B solo immediately:
        // lock low-band handover strictly to swapCenter so solo Track B is never muted on low-end.
        if (archetype == TransitionArchetype.FILTER_DROP_SLAM) {
            val mode =
                if (dropProgress != null && inPostDropBass >= 0.45f) {
                    BassSwapMode.PRE_DROP_CLEAR
                } else {
                    BassSwapMode.TIGHT_KICK_SEPARATION
                }
            return BassSwapProfile(
                mode = mode,
                outCutStart = (swapCenter - 0.14f).coerceAtLeast(0.10f),
                outCutEnd = (swapCenter - 0.02f).coerceAtLeast(0.16f),
                inOpenStart = (swapCenter - 0.02f).coerceAtLeast(0.16f),
                inOpenEnd = (swapCenter + 0.02f).coerceAtMost(0.95f),
                inLowFloor = 0f,
                outLowFloor = 0f,
                outBassEnergy = outBass,
                inBassEnergy = inBass,
            )
        }

        // Case 1: Imminent Drop -> clear outgoing low-end 1-2 beats before Beat 1 impact!
        if ((archetype == TransitionArchetype.PHRASE_DROP_SWAP ||
                (dropProgress != null && style != AutoDjStyle.SMOOTH && inPostDropBass >= 0.45f)) &&
            archetype != TransitionArchetype.AMBIENT_HARMONIC_MORPH
        ) {
            // For PHRASE_DROP_SWAP, always lock the sub-bass drop strictly to commitProgress so bass
            // release and dry drop cut fire simultaneously on Beat 1.
            val drop =
                if (archetype == TransitionArchetype.PHRASE_DROP_SWAP) {
                    swapCenter
                } else {
                    (dropProgress ?: swapCenter).coerceIn(0.40f, 0.74f)
                }
            val preStart = if (archetype == TransitionArchetype.PHRASE_DROP_SWAP) 0.16f else 0.13f
            val preEnd = if (archetype == TransitionArchetype.PHRASE_DROP_SWAP) 0.05f else 0.03f
            return BassSwapProfile(
                mode = BassSwapMode.PRE_DROP_CLEAR,
                outCutStart = (drop - preStart).coerceAtLeast(0.12f),
                outCutEnd = (drop - preEnd).coerceAtLeast(0.18f),
                inOpenStart = (drop - 0.015f).coerceAtLeast(0.20f),
                inOpenEnd = (drop + 0.015f).coerceAtMost(0.95f),
                inLowFloor = 0f,
                outLowFloor = 0f,
                outBassEnergy = outBass,
                inBassEnergy = inBass,
            )
        }

        // Case 2: Bassless intro on B while A still carries solid bass -> hold A's bass until B's bass arrives!
        if (inEarlyBass < WEAK_INTRO_BASS_THRESH && outFirstHalfBass >= MODERATE_BASS_THRESH) {
            val bassEntryProgress = findBassEntryProgress(incoming, inStartMs, inEndMs, inSpeed, safeMixMs)
            val handoff = (bassEntryProgress ?: (swapCenter + 0.10f)).coerceIn(0.42f, 0.80f)
            return BassSwapProfile(
                mode = BassSwapMode.PRESERVE_OUTGOING_BASS,
                outCutStart = (handoff - 0.06f).coerceAtLeast(0.28f),
                outCutEnd = (handoff + 0.04f).coerceAtMost(0.90f),
                inOpenStart = (handoff - 0.05f).coerceAtLeast(0.28f),
                inOpenEnd = (handoff + 0.05f).coerceAtMost(0.92f),
                inLowFloor = if (archetype == TransitionArchetype.AMBIENT_HARMONIC_MORPH) 0.15f else 0f,
                outLowFloor = if (archetype == TransitionArchetype.AMBIENT_HARMONIC_MORPH) 0.15f else 0f,
                outBassEnergy = outBass,
                inBassEnergy = inBass,
            )
        }

        // Case 3: Incompatible / unsynced kicks with bass on both tracks -> tight zero-overlap separation!
        val jitteryGrids =
            (outgoing.beatGrid != null && outgoing.beatGrid.gridJitterMs >= 10.0) ||
                (incoming.beatGrid != null && incoming.beatGrid.gridJitterMs >= 10.0)
        if ((!beatMatched || jitteryGrids) &&
            outBass >= MODERATE_BASS_THRESH &&
            inBass >= MODERATE_BASS_THRESH &&
            archetype != TransitionArchetype.AMBIENT_HARMONIC_MORPH
        ) {
            return BassSwapProfile(
                mode = BassSwapMode.TIGHT_KICK_SEPARATION,
                outCutStart = (swapCenter - 0.15f).coerceAtLeast(0.15f),
                outCutEnd = (swapCenter - 0.03f).coerceAtLeast(0.22f),
                inOpenStart = (swapCenter + 0.01f).coerceAtMost(0.84f),
                inOpenEnd = (swapCenter + 0.09f).coerceAtMost(0.94f),
                inLowFloor = 0f,
                outLowFloor = 0f,
                outBassEnergy = outBass,
                inBassEnergy = inBass,
            )
        }

        // Case 4: Outgoing bass naturally fading out -> progressive introduction of B's bass!
        if (outBassSlope <= -0.14f ||
            (outSecondHalfBass < 0.34f && inLateBass >= 0.42f) ||
            archetype == TransitionArchetype.AMBIENT_HARMONIC_MORPH
        ) {
            val isAmbient = archetype == TransitionArchetype.AMBIENT_HARMONIC_MORPH
            return BassSwapProfile(
                mode = BassSwapMode.PROGRESSIVE_HANDOFF,
                outCutStart = if (isAmbient) 0.22f else (swapCenter - 0.18f).coerceAtLeast(0.20f),
                outCutEnd = if (isAmbient) 0.78f else (swapCenter + 0.16f).coerceAtMost(0.86f),
                inOpenStart = if (isAmbient) 0.22f else (swapCenter - 0.14f).coerceAtLeast(0.22f),
                inOpenEnd = if (isAmbient) 0.78f else (swapCenter + 0.14f).coerceAtMost(0.84f),
                inLowFloor = if (isAmbient) 0.15f else 0f,
                outLowFloor = if (isAmbient) 0.15f else 0f,
                outBassEnergy = outBass,
                inBassEnergy = inBass,
            )
        }

        // Case 5: Two strong synced basses -> crisp downbeat cut!
        if (beatMatched && outBass >= STRONG_BASS_THRESH && inBass >= STRONG_BASS_THRESH) {
            return if (style == AutoDjStyle.SMOOTH) {
                BassSwapProfile(
                    mode = BassSwapMode.FAST_DOWNBEAT_CUT,
                    outCutStart = (swapCenter - 0.06f).coerceAtLeast(0.25f),
                    outCutEnd = (swapCenter + 0.04f).coerceAtMost(0.75f),
                    inOpenStart = (swapCenter - 0.04f).coerceAtLeast(0.25f),
                    inOpenEnd = (swapCenter + 0.06f).coerceAtMost(0.75f),
                    outBassEnergy = outBass,
                    inBassEnergy = inBass,
                )
            } else {
                BassSwapProfile(
                    mode = BassSwapMode.FAST_DOWNBEAT_CUT,
                    outCutStart = (swapCenter - 0.09f).coerceAtLeast(0.25f),
                    outCutEnd = (swapCenter - 0.02f).coerceAtLeast(0.30f),
                    inOpenStart = (swapCenter - 0.015f).coerceAtLeast(0.30f),
                    inOpenEnd = (swapCenter + 0.025f).coerceAtMost(0.78f),
                    outBassEnergy = outBass,
                    inBassEnergy = inBass,
                )
            }
        }

        return defaultProfileForArchetype(archetype, style, commitProgress, vocalSwapProgress, outBass, inBass)
    }

    private fun findBassEntryProgress(
        incoming: TrackWindowAnalysis,
        inStartMs: Long,
        inEndMs: Long,
        inSpeed: Float,
        safeMixMs: Long,
    ): Float? {
        val step = incoming.curveStepMs.coerceAtLeast(250L)
        var t = inStartMs + step
        var streak = 0
        while (t <= inEndMs) {
            if (incoming.bassEnergyAt(t) >= 0.36f) {
                streak++
                if (streak >= 2) {
                    val entryMs = t - step
                    val relMs = (entryMs - inStartMs) / inSpeed.coerceAtLeast(0.5f)
                    return (relMs / safeMixMs.toFloat()).coerceIn(0.35f, 0.85f)
                }
            } else {
                streak = 0
            }
            t += step
        }
        return null
    }

    private fun defaultProfileForArchetype(
        archetype: TransitionArchetype,
        style: AutoDjStyle,
        commitProgress: Float,
        vocalSwapProgress: Float,
        outBass: Float,
        inBass: Float,
    ): BassSwapProfile {
        val isSmooth = style == AutoDjStyle.SMOOTH
        return when (archetype) {
            TransitionArchetype.LONG_CLUB_BLEND -> {
                val c = commitProgress.coerceIn(0.44f, 0.64f)
                if (isSmooth) {
                    BassSwapProfile(BassSwapMode.PROGRESSIVE_HANDOFF, 0.42f, 0.54f, 0.42f, 0.54f, 0f, 0f, outBass, inBass)
                } else {
                    BassSwapProfile(
                        BassSwapMode.FAST_DOWNBEAT_CUT,
                        (c - 0.11f).coerceAtLeast(0.25f),
                        (c - 0.03f).coerceAtLeast(0.30f),
                        (c - 0.015f).coerceAtLeast(0.30f),
                        (c + 0.025f).coerceAtMost(0.75f),
                        0f,
                        0f,
                        outBass,
                        inBass,
                    )
                }
            }

            TransitionArchetype.PHRASE_DROP_SWAP -> {
                val drop = commitProgress.coerceIn(0.45f, 0.74f)
                BassSwapProfile(
                    BassSwapMode.PRE_DROP_CLEAR,
                    (drop - 0.16f).coerceAtLeast(0.12f),
                    (drop - 0.05f).coerceAtLeast(0.18f),
                    (drop - 0.015f).coerceAtLeast(0.20f),
                    (drop + 0.015f).coerceAtMost(0.95f),
                    0f,
                    0f,
                    outBass,
                    inBass,
                )
            }

            TransitionArchetype.AMBIENT_HARMONIC_MORPH ->
                BassSwapProfile(BassSwapMode.PROGRESSIVE_HANDOFF, 0.22f, 0.78f, 0.22f, 0.78f, 0.15f, 0.15f, outBass, inBass)

            TransitionArchetype.NATURAL_FADEOUT_BRIDGE ->
                BassSwapProfile(BassSwapMode.PROGRESSIVE_HANDOFF, 0.45f, 0.90f, 0.15f, 0.65f, 0.35f, 0.45f, outBass, inBass)

            TransitionArchetype.VOCAL_HANDOFF_POCKET -> {
                val swap = vocalSwapProgress.coerceIn(0.32f, 0.68f)
                if (isSmooth) {
                    BassSwapProfile(
                        BassSwapMode.PROGRESSIVE_HANDOFF,
                        (swap - 0.06f).coerceAtLeast(0.15f),
                        (swap + 0.06f).coerceAtMost(0.85f),
                        (swap - 0.06f).coerceAtLeast(0.15f),
                        (swap + 0.06f).coerceAtMost(0.85f),
                        0f,
                        0f,
                        outBass,
                        inBass,
                    )
                } else {
                    BassSwapProfile(
                        BassSwapMode.FAST_DOWNBEAT_CUT,
                        (swap - 0.08f).coerceAtLeast(0.15f),
                        (swap - 0.01f).coerceAtLeast(0.20f),
                        (swap - 0.01f).coerceAtLeast(0.20f),
                        (swap + 0.03f).coerceAtMost(0.88f),
                        0f,
                        0f,
                        outBass,
                        inBass,
                    )
                }
            }

            TransitionArchetype.FILTER_DROP_SLAM -> {
                val slam = commitProgress.coerceIn(0.42f, 0.62f)
                BassSwapProfile(
                    BassSwapMode.TIGHT_KICK_SEPARATION,
                    (slam - 0.14f).coerceAtLeast(0.10f),
                    (slam - 0.02f).coerceAtLeast(0.16f),
                    (slam - 0.02f).coerceAtLeast(0.16f),
                    (slam + 0.02f).coerceAtMost(0.95f),
                    0f,
                    0f,
                    outBass,
                    inBass,
                )
            }
        }
    }
}
