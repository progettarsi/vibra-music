/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.dj.analysis.BeatGrid
import kotlin.math.min

/**
 * Multi-dimensional musical context for either the tail (last ~60 s) of an outgoing track
 * or the head (first ~45 s) of an incoming track.
 *
 * All timestamps are in absolute track milliseconds (or seconds inside [beatGrid]).
 * Curves (`energyCurve`, `vocalCurve`, `percCurve`) are quantized `uint8` (`0..255 -> 0f..1f`)
 * sampled every [curveStepMs] (500 ms) starting at [curveStartMs].
 */
data class TrackWindowAnalysis(
    val beatGrid: BeatGrid?,
    val firstAudibleMs: Long = 0L,
    val tailQuietStartMs: Long? = null,
    val inVocalEntryMs: Long? = null,
    val inFullDropMs: Long? = null,
    val lastVocalEndMs: Long? = null,
    val outMixableStartMs: Long? = null,
    /** Linear regression slope of dBFS over the final 15 s (negative for natural fade-outs, dB/s). */
    val naturalFadeSlopeDb: Float = 0f,
    /** ITU-R BS.1770 K-weighted integrated loudness for this window, or `null` if silent. */
    val lufs: Float? = null,
    /** Camelot Wheel key `0..11` (`1A..12A`), `12..23` (`1B..12B`), or `-1` if unknown. */
    val camelotKey: Int = -1,
    val keyConfidence: Float = 0f,
    val chroma12: ByteArray = ByteArray(12),
    val energyCurve: ByteArray = ByteArray(0),
    val vocalCurve: ByteArray = ByteArray(0),
    val percCurve: ByteArray = ByteArray(0),
    /** Low-frequency (30–180 Hz) bass energy curve quantized `uint8` (`0..255 -> 0f..1f`), empty on legacy cached rows. */
    val bassCurve: ByteArray = ByteArray(0),
    val curveStartMs: Long = 0L,
    val curveStepMs: Long = 500L,
    /**
     * `true` only when the full requested window (or end of track) was decoded without cache
     * truncation. Partial/truncated windows must never be persisted to Room DB or LRU cache.
     */
    val isCompleteWindow: Boolean = true,
) {
    /** Interpolates quantized `uint8` curve value in `[0f, 1f]` at absolute [trackMs]. */
    fun sampleCurveAt(curve: ByteArray, trackMs: Long, defaultValue: Float = 0f): Float {
        if (curve.isEmpty() || curveStepMs <= 0L) return defaultValue
        val pos = (trackMs - curveStartMs).toDouble() / curveStepMs.toDouble()
        if (pos <= 0.0) return (curve[0].toInt() and 0xFF) / 255f
        val last = curve.size - 1
        if (pos >= last) return (curve[last].toInt() and 0xFF) / 255f
        val idx = pos.toInt()
        val frac = (pos - idx).toFloat()
        val a = (curve[idx].toInt() and 0xFF) / 255f
        val b = (curve[min(last, idx + 1)].toInt() and 0xFF) / 255f
        return a + (b - a) * frac
    }

    fun vocalProbAt(trackMs: Long): Float = sampleCurveAt(vocalCurve, trackMs, defaultValue = 0f)

    fun energyAt(trackMs: Long): Float = sampleCurveAt(energyCurve, trackMs, defaultValue = 0.5f)

    fun percussiveRatioAt(trackMs: Long): Float = sampleCurveAt(percCurve, trackMs, defaultValue = 0.5f)

    /** Low-frequency (30–180 Hz) bass energy in `[0f, 1f]`, falling back to `energy * perc` when [bassCurve] is absent. */
    fun bassEnergyAt(trackMs: Long): Float {
        if (bassCurve.isNotEmpty()) return sampleCurveAt(bassCurve, trackMs, defaultValue = 0.5f)
        if (energyCurve.isEmpty()) return 0.5f
        val e = energyAt(trackMs)
        val p = percussiveRatioAt(trackMs)
        return (e * (0.45f + 0.55f * p)).coerceIn(0f, 1f)
    }

    /** Mean bass energy across `[startMs, endMs]`. */
    fun meanBassEnergy(startMs: Long, endMs: Long): Float {
        if (endMs <= startMs || (bassCurve.isEmpty() && energyCurve.isEmpty())) return 0.5f
        var sum = 0f
        var count = 0
        var t = startMs
        val step = curveStepMs.coerceAtLeast(100L)
        while (t <= endMs) {
            sum += bassEnergyAt(t)
            count++
            t += step
        }
        return if (count == 0) 0.5f else sum / count
    }

    /** Mean vocal probability across `[startMs, endMs]`. */
    fun meanVocalProb(startMs: Long, endMs: Long): Float {
        if (vocalCurve.isEmpty() || endMs <= startMs) return 0f
        var sum = 0f
        var count = 0
        var t = startMs
        val step = curveStepMs.coerceAtLeast(100L)
        while (t <= endMs) {
            sum += vocalProbAt(t)
            count++
            t += step
        }
        return if (count == 0) 0f else sum / count
    }

    override fun equals(other: Any?): Boolean =
        other is TrackWindowAnalysis &&
            beatGrid == other.beatGrid &&
            firstAudibleMs == other.firstAudibleMs &&
            tailQuietStartMs == other.tailQuietStartMs &&
            inVocalEntryMs == other.inVocalEntryMs &&
            inFullDropMs == other.inFullDropMs &&
            lastVocalEndMs == other.lastVocalEndMs &&
            outMixableStartMs == other.outMixableStartMs &&
            naturalFadeSlopeDb == other.naturalFadeSlopeDb &&
            lufs == other.lufs &&
            camelotKey == other.camelotKey &&
            keyConfidence == other.keyConfidence &&
            chroma12.contentEquals(other.chroma12) &&
            energyCurve.contentEquals(other.energyCurve) &&
            vocalCurve.contentEquals(other.vocalCurve) &&
            percCurve.contentEquals(other.percCurve) &&
            bassCurve.contentEquals(other.bassCurve) &&
            curveStartMs == other.curveStartMs &&
            curveStepMs == other.curveStepMs &&
            isCompleteWindow == other.isCompleteWindow

    override fun hashCode(): Int {
        var result = beatGrid?.hashCode() ?: 0
        result = 31 * result + firstAudibleMs.hashCode()
        result = 31 * result + (tailQuietStartMs?.hashCode() ?: 0)
        result = 31 * result + camelotKey
        result = 31 * result + curveStartMs.hashCode()
        return result
    }
}
