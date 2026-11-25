/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.db

import app.vibra.dj.TrackWindowAnalysis
import app.vibra.dj.analysis.BeatGrid
import kotlin.math.max

/**
 * Pure-Kotlin bidirectional mapper between [DjTrackProfileEntity] (Room DB `v43`) and
 * [TrackWindowAnalysis] for tail and head windows (`< 0.1 ms` warm reconstruction).
 */
object DjTrackProfileMapper {
    fun toTailAnalysis(entity: DjTrackProfileEntity): TrackWindowAnalysis? {
        if (!entity.hasTailProfile) return null
        val grid =
            reconstructBeatGrid(
                bpm = entity.tailBpm ?: entity.bpm,
                firstBeatSec = entity.tailFirstBeatSec,
                beatCount = entity.tailBeatCount,
                gridJitterMs = entity.gridJitterMs.toDouble(),
                confidence = entity.beatConfidence.toDouble(),
                downbeat = entity.tailDownbeatMod4,
            )
        return TrackWindowAnalysis(
            beatGrid = grid,
            firstAudibleMs = entity.firstAudibleMs,
            tailQuietStartMs = entity.tailQuietStartMs,
            lastVocalEndMs = entity.lastVocalEndMs,
            outMixableStartMs = entity.outMixableStartMs,
            naturalFadeSlopeDb = entity.naturalFadeSlopeDb,
            lufs = entity.tailLufs,
            camelotKey = entity.camelotKey,
            keyConfidence = entity.keyConfidence,
            chroma12 = entity.tailChroma12.copyOf(12),
            energyCurve = entity.tailEnergyCurve,
            vocalCurve = entity.tailVocalCurve,
            percCurve = entity.tailPercCurve,
            curveStartMs = entity.tailCurveStartMs,
            curveStepMs = DjTrackProfileEntity.CURVE_STEP_MS,
            isCompleteWindow = true,
        )
    }

    fun toHeadAnalysis(entity: DjTrackProfileEntity): TrackWindowAnalysis? {
        if (!entity.hasHeadProfile) return null
        val grid =
            reconstructBeatGrid(
                bpm = entity.headBpm ?: entity.bpm,
                firstBeatSec = entity.headFirstBeatSec,
                beatCount = entity.headBeatCount,
                gridJitterMs = entity.gridJitterMs.toDouble(),
                confidence = entity.beatConfidence.toDouble(),
                downbeat = entity.headDownbeatMod4,
            )
        return TrackWindowAnalysis(
            beatGrid = grid,
            firstAudibleMs = entity.firstAudibleMs,
            inVocalEntryMs = entity.inVocalEntryMs,
            inFullDropMs = entity.inFullDropMs,
            lufs = entity.headLufs,
            camelotKey = entity.camelotKey,
            keyConfidence = entity.keyConfidence,
            chroma12 = entity.headChroma12.copyOf(12),
            energyCurve = entity.headEnergyCurve,
            vocalCurve = entity.headVocalCurve,
            percCurve = entity.headPercCurve,
            curveStartMs = entity.headCurveStartMs,
            curveStepMs = DjTrackProfileEntity.CURVE_STEP_MS,
            isCompleteWindow = true,
        )
    }

    /**
     * Merges a newly analyzed tail or head [TrackWindowAnalysis] into an optional [existing]
     * [DjTrackProfileEntity], preserving the opposite half if it was already cached.
     */
    fun merge(
        mediaId: String,
        durationMs: Long,
        nowMs: Long,
        existing: DjTrackProfileEntity?,
        tail: TrackWindowAnalysis? = null,
        head: TrackWindowAnalysis? = null,
    ): DjTrackProfileEntity {
        val base = existing?.takeIf { it.schemaVersion == DjTrackProfileEntity.CURRENT_SCHEMA_VERSION }
        val tailGrid = tail?.beatGrid
        val headGrid = head?.beatGrid

        val resolvedTailBpm = tailGrid?.bpm ?: base?.tailBpm
        val resolvedHeadBpm = headGrid?.bpm ?: base?.headBpm
        val resolvedBpm =
            when {
                tailGrid?.isBeatMatchable == true -> tailGrid.bpm
                headGrid?.isBeatMatchable == true -> headGrid.bpm
                else -> base?.bpm ?: resolvedTailBpm ?: resolvedHeadBpm
            }
        val resolvedConf =
            max(
                tailGrid?.confidence?.toFloat() ?: 0f,
                max(headGrid?.confidence?.toFloat() ?: 0f, base?.beatConfidence ?: 0f),
            )
        val resolvedJitter =
            when {
                tailGrid != null && headGrid != null -> minOf(tailGrid.gridJitterMs, headGrid.gridJitterMs).toFloat()
                tailGrid != null -> tailGrid.gridJitterMs.toFloat()
                headGrid != null -> headGrid.gridJitterMs.toFloat()
                else -> base?.gridJitterMs ?: 99f
            }

        val bestKeySource =
            listOfNotNull(
                tail?.takeIf { it.camelotKey in 0..23 }?.let { it.camelotKey to it.keyConfidence },
                head?.takeIf { it.camelotKey in 0..23 }?.let { it.camelotKey to it.keyConfidence },
                base?.takeIf { it.camelotKey in 0..23 }?.let { it.camelotKey to it.keyConfidence },
            ).maxByOrNull { it.second }

        return DjTrackProfileEntity(
            mediaId = mediaId,
            schemaVersion = DjTrackProfileEntity.CURRENT_SCHEMA_VERSION,
            analyzedAt = nowMs,
            durationMs = max(durationMs, base?.durationMs ?: 0L),
            bpm = resolvedBpm,
            tailBpm = resolvedTailBpm,
            headBpm = resolvedHeadBpm,
            tailBeatCount = tailGrid?.beatsSec?.size ?: base?.tailBeatCount ?: 0,
            headBeatCount = headGrid?.beatsSec?.size ?: base?.headBeatCount ?: 0,
            beatConfidence = resolvedConf,
            gridJitterMs = resolvedJitter,
            tailFirstBeatSec = tailGrid?.firstBeatSec ?: base?.tailFirstBeatSec,
            headFirstBeatSec = headGrid?.firstBeatSec ?: base?.headFirstBeatSec,
            tailDownbeatMod4 = tailGrid?.downbeat ?: base?.tailDownbeatMod4 ?: -1,
            headDownbeatMod4 = headGrid?.downbeat ?: base?.headDownbeatMod4 ?: -1,
            firstAudibleMs = head?.firstAudibleMs ?: base?.firstAudibleMs ?: 0L,
            inVocalEntryMs = head?.inVocalEntryMs ?: base?.inVocalEntryMs,
            inFullDropMs = head?.inFullDropMs ?: base?.inFullDropMs,
            lastVocalEndMs = tail?.lastVocalEndMs ?: base?.lastVocalEndMs,
            outMixableStartMs = tail?.outMixableStartMs ?: base?.outMixableStartMs,
            tailQuietStartMs = tail?.tailQuietStartMs ?: base?.tailQuietStartMs,
            naturalFadeSlopeDb = tail?.naturalFadeSlopeDb ?: base?.naturalFadeSlopeDb ?: 0f,
            headLufs = head?.lufs ?: base?.headLufs,
            tailLufs = tail?.lufs ?: base?.tailLufs,
            camelotKey = bestKeySource?.first ?: -1,
            keyConfidence = bestKeySource?.second ?: 0f,
            tailCurveStartMs = tail?.curveStartMs ?: base?.tailCurveStartMs ?: -1L,
            headCurveStartMs = head?.curveStartMs ?: base?.headCurveStartMs ?: -1L,
            tailChroma12 = tail?.chroma12?.copyOf(12) ?: base?.tailChroma12 ?: ByteArray(12),
            headChroma12 = head?.chroma12?.copyOf(12) ?: base?.headChroma12 ?: ByteArray(12),
            tailEnergyCurve = tail?.energyCurve ?: base?.tailEnergyCurve ?: ByteArray(0),
            tailVocalCurve = tail?.vocalCurve ?: base?.tailVocalCurve ?: ByteArray(0),
            tailPercCurve = tail?.percCurve ?: base?.tailPercCurve ?: ByteArray(0),
            headEnergyCurve = head?.energyCurve ?: base?.headEnergyCurve ?: ByteArray(0),
            headVocalCurve = head?.vocalCurve ?: base?.headVocalCurve ?: ByteArray(0),
            headPercCurve = head?.percCurve ?: base?.headPercCurve ?: ByteArray(0),
        )
    }

    private fun reconstructBeatGrid(
        bpm: Double?,
        firstBeatSec: Double?,
        beatCount: Int,
        gridJitterMs: Double,
        confidence: Double,
        downbeat: Int,
    ): BeatGrid? {
        if (bpm == null || bpm <= 0.0 || firstBeatSec == null || beatCount < 4) return null
        val periodSec = 60.0 / bpm
        val beats = DoubleArray(beatCount) { i -> firstBeatSec + i * periodSec }
        return BeatGrid(
            bpm = bpm,
            firstBeatSec = firstBeatSec,
            beatsSec = beats,
            gridJitterMs = gridJitterMs,
            confidence = confidence,
            downbeat = downbeat.takeIf { it in 0 until beatCount } ?: -1,
        )
    }
}
