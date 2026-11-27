/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.features

import app.vibra.dj.db.DjTrackProfileEntity
import kotlin.math.abs
import kotlin.math.ln

/**
 * Acoustic features extracted locally from cached or on-device audio (via Auto DJ's
 * [app.vibra.dj.analysis.TrackContextStreamAnalyzer]). Zero network cost and works for all
 * releases regardless of AcousticBrainz's 2022 archive cutoff.
 */
internal data class LocalAudioEstimate(
    val bpm: Float?,
    val energy: Float?,
    val loudnessDb: Float?,
)

/**
 * Pure psychoacoustic feature helpers shared between on-device audio analysis, session tracking,
 * and candidate scoring:
 * - Psychoacoustic energy combining HPSS percussiveness, tempo, upper-quartile dynamics, and LUFS
 *   (so loudness-normalized acoustic ballads and energetic dance tracks separate cleanly).
 * - Octave-aware BPM matching and blending (64 BPM half-time aligns with 128 BPM).
 */
internal object LocalAudioFeatures {
    const val MIN_VALID_BPM = 40f
    const val MAX_VALID_BPM = 240f
    private const val NORM_BPM_LOW = 50f
    private const val NORM_BPM_SPAN = 150f

    /** Derives BPM, psychoacoustic energy (0..1), and LUFS from a cached [DjTrackProfileEntity]. */
    fun fromDjProfile(profile: DjTrackProfileEntity): LocalAudioEstimate {
        val rawBpm = profile.bpm ?: profile.headBpm ?: profile.tailBpm
        val bpm = rawBpm?.toFloat()?.takeIf { it in MIN_VALID_BPM..MAX_VALID_BPM && (profile.beatConfidence >= 0.22f || profile.bpm != null) }
        val lufs =
            when {
                profile.headLufs != null && profile.tailLufs != null -> (profile.headLufs + profile.tailLufs) * 0.5f
                else -> profile.headLufs ?: profile.tailLufs
            }
        val perc = combineCurves(profile.headPercCurve, profile.tailPercCurve)
        val rms = combineCurves(profile.headEnergyCurve, profile.tailEnergyCurve)
        val energy = computeAudioEnergy(bpm = bpm, percCurve = perc, energyCurve = rms, lufs = lufs)
        return LocalAudioEstimate(bpm = bpm, energy = energy, loudnessDb = lufs)
    }

    /**
     * Psychoacoustic energy in `0f..1f`. Combines four complementary cues:
     * 1. Percussiveness (HPSS `percCurve` mean) — strongest discriminator against loudness leveling.
     * 2. Tempo drive (`bpm` mapped `65..160 BPM`).
     * 3. Dynamic intensity (65% p75 + 35% mean of `energyCurve`, so quiet intros don't drag it down).
     * 4. Loudness punch (`lufs` mapped `-22..-7 LUFS`).
     */
    fun computeAudioEnergy(
        bpm: Float?,
        percCurve: ByteArray,
        energyCurve: ByteArray,
        lufs: Float?,
    ): Float? {
        var sum = 0f
        var weight = 0f

        if (percCurve.isNotEmpty()) {
            // Typical music spans ~0.12 (ambient/strings) to ~0.72 (drums/EDM/rock).
            val meanPerc = meanByte(percCurve)
            val percDrive = ((meanPerc - 0.12f) / 0.58f).coerceIn(0f, 1f)
            sum += percDrive * 0.34f
            weight += 0.34f
        }
        if (bpm != null && bpm in MIN_VALID_BPM..MAX_VALID_BPM) {
            // Fold extreme sub-65 or >180 BPM into musical perception band for energy drive.
            val perceivedBpm =
                when {
                    bpm < 65f -> bpm * 2f
                    bpm > 180f -> bpm * 0.5f
                    else -> bpm
                }
            val tempoDrive = ((perceivedBpm - 65f) / 95f).coerceIn(0f, 1f)
            sum += tempoDrive * 0.26f
            weight += 0.26f
        }
        if (energyCurve.isNotEmpty()) {
            val meanE = meanByte(energyCurve)
            val p75E = percentileByte(energyCurve, 0.75)
            // Remap from typical normalized -48..0 dB range where real music lives in ~0.35..0.85.
            val dynamicDrive = (((0.65f * p75E + 0.35f * meanE) - 0.30f) / 0.55f).coerceIn(0f, 1f)
            sum += dynamicDrive * 0.24f
            weight += 0.24f
        }
        if (lufs != null && lufs.isFinite()) {
            val lufsDrive = ((lufs + 22f) / 15f).coerceIn(0f, 1f)
            sum += lufsDrive * 0.16f
            weight += 0.16f
        }
        return if (weight < 0.25f) null else (sum / weight).coerceIn(0f, 1f)
    }

    /** Folds [candidateBpm] by 0.5x or 2.0x to whichever octave is closest to [targetBpm]. */
    fun foldBpmToNearestOctave(candidateBpm: Float, targetBpm: Float): Float {
        if (candidateBpm <= 0f || targetBpm <= 0f) return candidateBpm
        val half = candidateBpm * 0.5f
        val dbl = candidateBpm * 2.0f
        val dOrig = abs(ln(candidateBpm.toDouble() / targetBpm.toDouble()))
        val dHalf = abs(ln(half.toDouble() / targetBpm.toDouble()))
        val dDbl = abs(ln(dbl.toDouble() / targetBpm.toDouble()))
        return when {
            dHalf < dOrig && dHalf <= dDbl -> half
            dDbl < dOrig && dDbl < dHalf -> dbl
            else -> candidateBpm
        }
    }

    /**
     * Continuity score in `-0.65..1.0` between [candidateBpm] and [targetBpm] (octave-aware).
     * Within ±6% scores `+1.0`; fades smoothly to `0.0` around ±20%; distant non-octave tempos
     * (up to the half-octave ~35% clash, e.g. 142 vs 100 BPM) score down to `-0.65`.
     */
    fun octaveBpmMatch(candidateBpm: Float, targetBpm: Float): Double {
        if (candidateBpm !in MIN_VALID_BPM..MAX_VALID_BPM || targetBpm !in MIN_VALID_BPM..MAX_VALID_BPM) return 0.0
        val folded = foldBpmToNearestOctave(candidateBpm, targetBpm)
        val delta = abs(ln(folded.toDouble() / targetBpm.toDouble()))
        return when {
            delta <= 0.06 -> 1.0
            delta <= 0.18 -> 1.0 - (delta - 0.06) / 0.12
            delta <= 0.35 -> -0.65 * ((delta - 0.18) / 0.17)
            else -> -0.65
        }
    }

    /** Exponential moving average for session BPM, folding half/double-time onto the active pulse. */
    fun blendBpm(currentBpm: Float?, incomingBpm: Float, alpha: Float): Float {
        val valid = incomingBpm.coerceIn(MIN_VALID_BPM, MAX_VALID_BPM)
        val base = currentBpm ?: return valid
        val folded = foldBpmToNearestOctave(valid, base)
        return (base + (folded - base) * alpha).coerceIn(MIN_VALID_BPM, MAX_VALID_BPM)
    }

    /** Encodes BPM into `0..1` for Beta-style per-moment preference tracking. */
    fun normalizeBpm(bpm: Float): Double = ((bpm - NORM_BPM_LOW) / NORM_BPM_SPAN).toDouble().coerceIn(0.0, 1.0)

    /** Decodes a normalized `0..1` per-moment preference back into BPM. */
    fun denormalizeBpm(norm: Double): Float = (NORM_BPM_LOW + NORM_BPM_SPAN * norm.coerceIn(0.0, 1.0)).toFloat()

    private fun combineCurves(a: ByteArray, b: ByteArray): ByteArray =
        when {
            a.isEmpty() -> b
            b.isEmpty() -> a
            else -> a + b
        }

    private fun meanByte(curve: ByteArray): Float {
        var sum = 0.0
        for (b in curve) sum += (b.toInt() and 0xFF) / 255.0
        return (sum / curve.size).toFloat()
    }

    private fun percentileByte(curve: ByteArray, fraction: Double): Float {
        val sorted = IntArray(curve.size) { curve[it].toInt() and 0xFF }
        sorted.sort()
        val idx = ((sorted.size - 1) * fraction).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx] / 255f
    }
}
