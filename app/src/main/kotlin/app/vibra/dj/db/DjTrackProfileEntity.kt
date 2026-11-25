/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Compact persistent musical profile (~420 bytes/track) cached in Room DB (`v43`) so Auto DJ
 * skips re-decoding and FFT analysis on repeat plays (`< 1 ms` warm lookup).
 *
 * Curves (`*Curve`) are quantized `uint8` (`0..255 -> 0f..1f`) at [CURVE_STEP_MS] (500 ms) step resolution:
 * - Tail window up to 60 s -> max 120 bytes per curve
 * - Head window up to 45 s -> max 90 bytes per curve
 *
 * [tailCurveStartMs] `< 0L` indicates the tail window has not been analyzed yet;
 * [headCurveStartMs] `< 0L` indicates the head window has not been analyzed yet.
 */
@Entity(
    tableName = "dj_track_profile",
    indices = [Index("analyzedAt")],
)
data class DjTrackProfileEntity(
    @PrimaryKey val mediaId: String,
    val schemaVersion: Int,
    val analyzedAt: Long,
    val durationMs: Long,
    val bpm: Double?,
    val tailBpm: Double?,
    val headBpm: Double?,
    val tailBeatCount: Int,
    val headBeatCount: Int,
    val beatConfidence: Float,
    val gridJitterMs: Float,
    val tailFirstBeatSec: Double?,
    val headFirstBeatSec: Double?,
    val tailDownbeatMod4: Int,
    val headDownbeatMod4: Int,
    val firstAudibleMs: Long,
    val inVocalEntryMs: Long?,
    val inFullDropMs: Long?,
    val lastVocalEndMs: Long?,
    val outMixableStartMs: Long?,
    val tailQuietStartMs: Long?,
    val naturalFadeSlopeDb: Float,
    val headLufs: Float?,
    val tailLufs: Float?,
    val camelotKey: Int,
    val keyConfidence: Float,
    val tailCurveStartMs: Long,
    val headCurveStartMs: Long,
    val tailChroma12: ByteArray,
    val headChroma12: ByteArray,
    val tailEnergyCurve: ByteArray,
    val tailVocalCurve: ByteArray,
    val tailPercCurve: ByteArray,
    val headEnergyCurve: ByteArray,
    val headVocalCurve: ByteArray,
    val headPercCurve: ByteArray,
) {
    val hasTailProfile: Boolean get() = tailCurveStartMs >= 0L
    val hasHeadProfile: Boolean get() = headCurveStartMs >= 0L

    override fun equals(other: Any?): Boolean =
        other is DjTrackProfileEntity &&
            mediaId == other.mediaId &&
            schemaVersion == other.schemaVersion &&
            analyzedAt == other.analyzedAt &&
            durationMs == other.durationMs &&
            bpm == other.bpm &&
            tailBpm == other.tailBpm &&
            headBpm == other.headBpm &&
            tailBeatCount == other.tailBeatCount &&
            headBeatCount == other.headBeatCount &&
            beatConfidence == other.beatConfidence &&
            gridJitterMs == other.gridJitterMs &&
            tailFirstBeatSec == other.tailFirstBeatSec &&
            headFirstBeatSec == other.headFirstBeatSec &&
            tailDownbeatMod4 == other.tailDownbeatMod4 &&
            headDownbeatMod4 == other.headDownbeatMod4 &&
            firstAudibleMs == other.firstAudibleMs &&
            inVocalEntryMs == other.inVocalEntryMs &&
            inFullDropMs == other.inFullDropMs &&
            lastVocalEndMs == other.lastVocalEndMs &&
            outMixableStartMs == other.outMixableStartMs &&
            tailQuietStartMs == other.tailQuietStartMs &&
            naturalFadeSlopeDb == other.naturalFadeSlopeDb &&
            headLufs == other.headLufs &&
            tailLufs == other.tailLufs &&
            camelotKey == other.camelotKey &&
            keyConfidence == other.keyConfidence &&
            tailCurveStartMs == other.tailCurveStartMs &&
            headCurveStartMs == other.headCurveStartMs &&
            tailChroma12.contentEquals(other.tailChroma12) &&
            headChroma12.contentEquals(other.headChroma12) &&
            tailEnergyCurve.contentEquals(other.tailEnergyCurve) &&
            tailVocalCurve.contentEquals(other.tailVocalCurve) &&
            tailPercCurve.contentEquals(other.tailPercCurve) &&
            headEnergyCurve.contentEquals(other.headEnergyCurve) &&
            headVocalCurve.contentEquals(other.headVocalCurve) &&
            headPercCurve.contentEquals(other.headPercCurve)

    override fun hashCode(): Int {
        var result = mediaId.hashCode()
        result = 31 * result + schemaVersion
        result = 31 * result + analyzedAt.hashCode()
        result = 31 * result + tailCurveStartMs.hashCode()
        result = 31 * result + headCurveStartMs.hashCode()
        return result
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val CURVE_STEP_MS = 500L
        const val MAX_CACHED_PROFILES = 10_000
    }
}
