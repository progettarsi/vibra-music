/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.dj.analysis

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Tempo and beat positions of a stretch of audio, as a DJ would need them to line two songs up.
 *
 * Times are in seconds from the start of the analysed audio. [beatsSec] are the beats the tracker followed;
 * [firstBeatSec] + n · [periodSec] is the straight grid that fits them best, and [gridJitterMs] says how far
 * the real beats wander from that grid (a few ms for programmed music, tens of ms for a live band).
 * [downbeat] is the index in [beatsSec] of the first beat that probably starts a bar (4/4 assumed), or -1.
 */
data class BeatGrid(
    val bpm: Double,
    val firstBeatSec: Double,
    val beatsSec: DoubleArray,
    val gridJitterMs: Double,
    val confidence: Double,
    val downbeat: Int,
) {
    val periodSec: Double get() = 60.0 / bpm

    /**
     * Whether this grid is trustworthy enough to beat-match on.
     * Supports both standard windows (>= 24 beats) and slow tempos (65–85 BPM) with >= 14 beats
     * when beat confidence is higher and grid jitter is tighter.
     */
    val isBeatMatchable: Boolean
        get() =
            (confidence >= MATCHABLE_CONFIDENCE && gridJitterMs < MATCHABLE_JITTER_MS && beatsSec.size >= MATCHABLE_BEATS) ||
                (confidence >= ADAPTIVE_CONFIDENCE && gridJitterMs < ADAPTIVE_JITTER_MS && beatsSec.size >= ADAPTIVE_MIN_BEATS)

    companion object {
        const val MATCHABLE_CONFIDENCE = 0.3
        const val MATCHABLE_JITTER_MS = 15.0
        const val MATCHABLE_BEATS = 24

        const val ADAPTIVE_CONFIDENCE = 0.35
        const val ADAPTIVE_JITTER_MS = 12.0
        const val ADAPTIVE_MIN_BEATS = 14
    }

    /** The grid beat nearest to [timeSec]. */
    fun nearestGridBeatSec(timeSec: Double): Double {
        val n = ((timeSec - firstBeatSec) / periodSec).roundToInt()
        return firstBeatSec + n * periodSec
    }

    override fun equals(other: Any?): Boolean =
        other is BeatGrid && bpm == other.bpm && firstBeatSec == other.firstBeatSec &&
            beatsSec.contentEquals(other.beatsSec) && downbeat == other.downbeat

    override fun hashCode(): Int = 31 * bpm.hashCode() + beatsSec.contentHashCode()
}

/**
 * Beat tracking after D. Ellis, "Beat Tracking by Dynamic Programming" (2007): an onset envelope, a global tempo
 * from its autocorrelation (weighted towards ~120 BPM, where listeners tap), then the beat sequence that best
 * balances strong onsets against a steady spacing. Pure Kotlin, no allocations per frame beyond a few arrays;
 * a minute of audio takes tens of milliseconds on a desktop JVM.
 */
object BeatAnalyzer {
    private const val MIN_BPM = 50.0
    private const val MAX_BPM = 220.0
    private const val PREFERRED_BPM = 120.0
    private const val PREFERENCE_OCTAVES = 1.0
    private const val TIGHTNESS = 100.0
    private val METER_RATIOS = doubleArrayOf(0.75, 4.0 / 3.0, 2.0 / 3.0)
    private const val METER_SWITCH_MARGIN = 1.15

    fun analyze(
        mono: FloatArray,
        sampleRate: Int,
        vocalEntrySec: Double? = null,
    ): BeatGrid? = analyze(OnsetEnvelope.compute(mono, sampleRate), vocalEntrySec = vocalEntrySec)

    internal fun analyze(
        envelope: OnsetEnvelope,
        vocalEntrySec: Double? = null,
    ): BeatGrid? {
        val baseOnset = envelope.values
        if (baseOnset.size < envelope.frameRate * 3) return null // under ~3 s there is no tempo to speak of

        val (onset, tempo) = selectBestOnsetAndTempo(envelope) ?: return null
        val rawBeats = trackBeats(onset, tempo.periodFrames)
        if (rawBeats.size < 4) return null

        // Each beat refined to a fraction of a frame on its onset peak, then a straight line through them all:
        // the slope is a far finer period than any autocorrelation lag.
        val rawRefined = DoubleArray(rawBeats.size) { refinePeak(onset, rawBeats[it]) }
        val fullFit = fitLinearGrid(rawRefined)
        var slope = fullFit.slope
        var intercept = fullFit.intercept
        var jitterMs = fullFit.rmseFrames / envelope.frameRate * 1000.0
        var beats = rawBeats
        var refined = rawRefined
        var effectiveClarity = tempo.clarity.coerceIn(0.0, 1.0)

        // When a track has a beatless intro/outro/breakdown inside the 45-60 s analysis window,
        // wandering DP beats in the beatless stretch inflate full-window OLS jitter and skew BPM.
        // Recover the locked quantized rhythmic core via inlier consensus when a clear majority/run locks tightly.
        if (jitterMs > 12.0 && rawBeats.size >= BeatGrid.ADAPTIVE_MIN_BEATS) {
            val robust = fitRobustInlierGrid(rawBeats, rawRefined, tempo.periodFrames, envelope.frameRate)
            if (robust != null &&
                robust.jitterMs < jitterMs * 0.70 &&
                robust.jitterMs < BeatGrid.MATCHABLE_JITTER_MS
            ) {
                val candBpm = 60.0 / (robust.slope / envelope.frameRate)
                if (candBpm in MIN_BPM..MAX_BPM) {
                    slope = robust.slope
                    intercept = robust.intercept
                    jitterMs = robust.jitterMs
                    beats = robust.inlierBeats
                    refined = robust.inlierRefined
                    val localClarity =
                        localAutocorrClarity(
                            onset = onset,
                            startFrame = beats.first(),
                            endFrame = beats.last(),
                            lag = slope.roundToInt(),
                        )
                    val weightedLocal = localClarity * (0.65 + 0.35 * robust.inlierRatio)
                    effectiveClarity = max(effectiveClarity, weightedLocal).coerceIn(0.0, 1.0)
                }
            }
        }

        val periodSec = slope / envelope.frameRate
        val beatsSec = DoubleArray(refined.size) { envelope.frameTimeSec(refined[it]) }

        val confidence = effectiveClarity * exp(-jitterMs / 40.0)
        return BeatGrid(
            bpm = 60.0 / periodSec,
            firstBeatSec = envelope.frameTimeSec(intercept),
            beatsSec = beatsSec,
            gridJitterMs = jitterMs,
            confidence = confidence,
            downbeat =
                guessDownbeat(
                    low = envelope.low,
                    midPerc = envelope.midPerc,
                    barNovelty = envelope.barNovelty,
                    beats = beats,
                    beatsSec = beatsSec,
                    vocalEntrySec = vocalEntrySec,
                ),
        )
    }

    internal class Tempo(val periodFrames: Double, val clarity: Double)

    private class LinearGridFit(
        val slope: Double,
        val intercept: Double,
        val rmseFrames: Double,
    )

    private class RobustGridFit(
        val slope: Double,
        val intercept: Double,
        val jitterMs: Double,
        val inlierBeats: IntArray,
        val inlierRefined: DoubleArray,
        val inlierRatio: Double,
    )

    /**
     * Picks between broadband onset flux and kick-reinforced onset (`0.60 * values + 0.40 * low`,
     * re-normalized to unit RMS for DP tightness invariance). Kick reinforcement only wins when
     * loud vocals/melody dilute broadband periodicity while 30-150 Hz drums remain strongly periodic.
     */
    private fun selectBestOnsetAndTempo(envelope: OnsetEnvelope): Pair<DoubleArray, Tempo>? {
        val base = envelope.values
        val baseTempo = estimatePeriod(base, envelope.frameRate) ?: return null
        val low = envelope.low
        if (low.size != base.size) return base to baseTempo

        var lowSq = 0.0
        for (v in low) lowSq += v * v
        if (lowSq / low.size < 1e-4) return base to baseTempo

        val blended = DoubleArray(base.size) { 0.60 * base[it] + 0.40 * low[it] }
        var sumSq = 0.0
        for (v in blended) sumSq += v * v
        val std = sqrt(sumSq / blended.size)
        if (std <= 1e-12) return base to baseTempo
        for (i in blended.indices) blended[i] /= std

        val blendedTempo = estimatePeriod(blended, envelope.frameRate) ?: return base to baseTempo
        return if (blendedTempo.clarity > baseTempo.clarity * 1.12) {
            blended to blendedTempo
        } else {
            base to baseTempo
        }
    }

    private fun fitLinearGrid(refined: DoubleArray): LinearGridFit {
        val n = refined.size
        var meanI = 0.0
        var meanF = 0.0
        for (i in 0 until n) {
            meanI += i
            meanF += refined[i]
        }
        meanI /= n
        meanF /= n
        var cov = 0.0
        var varI = 0.0
        for (i in 0 until n) {
            cov += (i - meanI) * (refined[i] - meanF)
            varI += (i - meanI) * (i - meanI)
        }
        val slope = if (varI > 1e-12) cov / varI else 1.0
        val intercept = meanF - slope * meanI
        var residual = 0.0
        for (i in 0 until n) {
            val d = refined[i] - (intercept + slope * i)
            residual += d * d
        }
        return LinearGridFit(slope, intercept, sqrt(residual / n))
    }

    /**
     * Finds the longest strictly contiguous run of tracked beats whose consecutive intervals stay
     * within ±28 ms of [periodFrames], then fits an untrimmed OLS line over ALL beats in that run.
     *
     * Because the returned slice is strictly contiguous (zero skipped slots, zero outlier dropping),
     * 4/4 bar-phase parity (`index % 4`) is preserved verbatim for [guessDownbeat] and downstream
     * bar snapping, and high-jitter live/rubato tracks cannot be cherry-picked into a fake tight grid.
     */
    private fun fitRobustInlierGrid(
        beats: IntArray,
        refined: DoubleArray,
        periodFrames: Double,
        frameRate: Double,
    ): RobustGridFit? {
        if (periodFrames <= 1.0 || beats.size < BeatGrid.ADAPTIVE_MIN_BEATS) return null
        val n = beats.size
        val stepTolFrames = 0.028 * frameRate

        var bestStart = 0
        var bestLen = 1
        var curStart = 0
        for (i in 1 until n) {
            val gap = refined[i] - refined[i - 1]
            if (abs(gap - periodFrames) <= stepTolFrames) {
                val len = i - curStart + 1
                if (len > bestLen) {
                    bestLen = len
                    bestStart = curStart
                }
            } else {
                curStart = i
            }
        }

        val runRatio = bestLen.toDouble() / n.toDouble()
        if (bestLen < BeatGrid.ADAPTIVE_MIN_BEATS || runRatio < 0.35) return null

        val runBeats = beats.copyOfRange(bestStart, bestStart + bestLen)
        val runRefined = refined.copyOfRange(bestStart, bestStart + bestLen)
        val fit = fitLinearGrid(runRefined)
        val jitterMs = fit.rmseFrames / frameRate * 1000.0
        return RobustGridFit(
            slope = fit.slope,
            intercept = fit.intercept,
            jitterMs = jitterMs,
            inlierBeats = runBeats,
            inlierRefined = runRefined,
            inlierRatio = runRatio,
        )
    }

    /** Normalized autocorrelation at [lag] computed strictly over the active rhythmic span. */
    private fun localAutocorrClarity(
        onset: DoubleArray,
        startFrame: Int,
        endFrame: Int,
        lag: Int,
    ): Double {
        if (lag <= 0) return 0.0
        val lo = startFrame.coerceIn(0, onset.size - 1)
        val hi = endFrame.coerceIn(lo, onset.size - 1)
        val len = hi - lo + 1
        if (len < lag * 4) return 0.0
        var ac0 = 0.0
        for (i in lo..hi) ac0 += onset[i] * onset[i]
        ac0 /= len
        if (ac0 <= 1e-12) return 0.0
        var acLag = 0.0
        val count = len - lag
        for (i in lo..(hi - lag)) acLag += onset[i] * onset[i + lag]
        acLag /= count
        return (acLag / ac0).coerceIn(0.0, 1.0)
    }

    /**
     * Global period in frames. The raw autocorrelation is weighted by a log-Gaussian around [PREFERRED_BPM] and
     * reinforced by its double (Ellis' "TPS2"), which settles most half/double-tempo doubts; then [resolveMeter].
     * For long windows (>= 24 s) with low full-window clarity (e.g. a beatless intro or outro), also checks
     * active sub-windows so the rhythmic half sets the tracker period cleanly.
     */
    internal fun estimatePeriod(onset: DoubleArray, frameRate: Double): Tempo? {
        val full = estimatePeriodWindow(onset, frameRate) ?: return null
        val minSubWindow = (24.0 * frameRate).toInt()
        if (onset.size < minSubWindow || full.clarity >= 0.35) return full

        val half = onset.size / 2
        val quarter = onset.size / 4
        val candidates =
            arrayOf(
                estimatePeriodWindow(onset.copyOfRange(0, half), frameRate),
                estimatePeriodWindow(onset.copyOfRange(half, onset.size), frameRate),
                estimatePeriodWindow(onset.copyOfRange(quarter, quarter + half), frameRate),
            )
        var best = full
        for (c in candidates) {
            if (c != null && c.clarity > best.clarity && c.clarity > full.clarity * 1.25 && c.clarity >= 0.22) {
                best = c
            }
        }
        return best
    }

    private fun estimatePeriodWindow(onset: DoubleArray, frameRate: Double): Tempo? {
        val minLag = max(1, (frameRate * 60.0 / MAX_BPM).toInt())
        val maxLag = (frameRate * 60.0 / MIN_BPM).toInt() + 1
        val needed = 2 * maxLag + 2
        if (onset.size <= needed) return estimateShort(onset, frameRate, minLag, min(maxLag, onset.size / 2))

        val ac = autocorrelation(onset, needed)
        val preferredLag = frameRate * 60.0 / PREFERRED_BPM
        fun weighted(lag: Int): Double {
            val octaves = ln(lag / preferredLag) / ln(2.0)
            return ac[lag] * exp(-0.5 * (octaves / PREFERENCE_OCTAVES) * (octaves / PREFERENCE_OCTAVES))
        }

        var best2 = -1
        var bestScore2 = Double.NEGATIVE_INFINITY
        for (lag in minLag..maxLag) {
            val tps2 = weighted(lag) + 0.5 * weighted(2 * lag) +
                0.25 * weighted(2 * lag - 1) + 0.25 * weighted(2 * lag + 1)
            if (tps2 > bestScore2) { bestScore2 = tps2; best2 = lag }
        }
        val lag = best2
        val period = resolveMeter(onset, refineLag(ac, lag), minLag.toDouble(), maxLag.toDouble())
        val chosen = period.roundToInt().coerceIn(1, ac.size - 1)
        return Tempo(period, clarity = (ac[chosen] / ac[0]).coerceAtLeast(0.0))
    }

    /**
     * Autocorrelation alone often mistakes swung or triplet hi-hats for the beat (3:4 and 2:3 errors). A straight
     * comb at the true period lands on kicks and snares every time; at a 3:4 or 2:3 relative it keeps sliding onto
     * off-beats. So the strongest comb among those relatives wins, if it beats the first guess clearly.
     */
    internal fun resolveMeter(onset: DoubleArray, period: Double, minLag: Double, maxLag: Double): Double {
        val base = combStrength(onset, period)
        var best = period
        var bestScore = base
        for (ratio in METER_RATIOS) {
            val candidate = period * ratio
            if (candidate < minLag || candidate > maxLag) continue
            val score = combStrength(onset, candidate)
            if (score > bestScore && score > base * METER_SWITCH_MARGIN) {
                best = candidate
                bestScore = score
            }
        }
        return best
    }

    /** Mean onset strength along the best-placed straight grid of the given period (frames). */
    internal fun combStrength(onset: DoubleArray, period: Double): Double {
        val phases = max(1, period.toInt())
        var best = Double.NEGATIVE_INFINITY
        for (phase in 0 until phases) {
            var sum = 0.0
            var count = 0
            var t = phase.toDouble()
            while (t < onset.size - 1) {
                val i = t.toInt()
                val f = t - i
                sum += onset[i] * (1 - f) + onset[i + 1] * f
                count++
                t += period
            }
            if (count > 0) best = max(best, sum / count)
        }
        return best
    }

    /** Short clips (loops of a few bars): no room for multiples, plain weighted autocorrelation. */
    private fun estimateShort(onset: DoubleArray, frameRate: Double, minLag: Int, maxLag: Int): Tempo? {
        if (maxLag <= minLag + 2) return null
        val ac = autocorrelation(onset, maxLag + 2)
        val preferredLag = frameRate * 60.0 / PREFERRED_BPM
        var best = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (lag in minLag..maxLag) {
            val octaves = ln(lag / preferredLag) / ln(2.0)
            val score = ac[lag] * exp(-0.5 * (octaves / PREFERENCE_OCTAVES) * (octaves / PREFERENCE_OCTAVES))
            if (score > bestScore) { bestScore = score; best = lag }
        }
        if (best < 0) return null
        val period = resolveMeter(onset, refineLag(ac, best), minLag.toDouble(), maxLag.toDouble())
        val chosen = period.roundToInt().coerceIn(1, ac.size - 1)
        return Tempo(period, clarity = (ac[chosen] / ac[0]).coerceAtLeast(0.0))
    }

    private fun autocorrelation(x: DoubleArray, lags: Int): DoubleArray {
        val n = x.size
        return DoubleArray(min(lags, n)) { lag ->
            var sum = 0.0
            for (i in 0 until n - lag) sum += x[i] * x[i + lag]
            sum / (n - lag) // unbiased: long lags aren't penalised for overlapping less
        }
    }

    /** Sub-frame position of the onset peak at (or right next to) [frame]. */
    private fun refinePeak(onset: DoubleArray, frame: Int): Double {
        var peak = frame
        if (frame > 0 && onset[frame - 1] > onset[peak]) peak = frame - 1
        if (frame + 1 < onset.size && onset[frame + 1] > onset[peak]) peak = frame + 1
        if (peak <= 0 || peak + 1 >= onset.size) return peak.toDouble()
        return peak + parabolicOffset(onset[peak - 1], onset[peak], onset[peak + 1])
    }

    private fun parabolicOffset(a: Double, b: Double, c: Double): Double {
        val denominator = a - 2 * b + c
        if (abs(denominator) < 1e-12) return 0.0
        return (0.5 * (a - c) / denominator).coerceIn(-0.5, 0.5)
    }

    /** Parabolic interpolation around an autocorrelation peak, for a sub-frame period. */
    private fun refineLag(ac: DoubleArray, lag: Int): Double {
        if (lag <= 0 || lag + 1 >= ac.size) return lag.toDouble()
        return lag + parabolicOffset(ac[lag - 1], ac[lag], ac[lag + 1])
    }

    /**
     * Dynamic programming: each frame's best score is its onset strength plus the best predecessor roughly one
     * period earlier, penalised by how far the gap strays from the period (log-squared). Backtracking from the
     * strongest late frame gives the beat sequence. Returns frame indices, ascending.
     */
    internal fun trackBeats(onset: DoubleArray, period: Double): IntArray {
        val n = onset.size
        val score = DoubleArray(n)
        val back = IntArray(n) { -1 }
        val reachFar = (2.0 * period).roundToInt()
        val reachNear = max(1, (0.5 * period).roundToInt())
        for (t in 0 until n) {
            var best = Double.NEGATIVE_INFINITY
            var from = -1
            for (p in max(0, t - reachFar)..(t - reachNear)) {
                val gap = ln((t - p) / period)
                val candidate = score[p] - TIGHTNESS * gap * gap
                if (candidate > best) { best = candidate; from = p }
            }
            if (from >= 0 && best > 0) {
                score[t] = onset[t] + best
                back[t] = from
            } else {
                score[t] = onset[t]
            }
        }

        // Start from the last local maximum that is still a solid one (librosa's rule), not from noise at the end.
        val peaks = (1 until n - 1).filter { score[it] > score[it - 1] && score[it] >= score[it + 1] }
        if (peaks.isEmpty()) return IntArray(0)
        val median = peaks.map { score[it] }.sorted()[peaks.size / 2]
        var t = peaks.lastOrNull { score[it] > 0.5 * median } ?: peaks.last()

        val beats = ArrayList<Int>()
        while (t >= 0) {
            beats.add(t)
            t = back[t]
        }
        beats.reverse()

        // Drop weak beats at the edges (silence or a fade before the music really starts or after it ends):
        // librosa's rule, a beat must reach half the RMS onset strength of all beats.
        val strength = DoubleArray(beats.size) { i ->
            var peak = Double.NEGATIVE_INFINITY
            for (f in max(0, beats[i] - 2)..min(n - 1, beats[i] + 2)) peak = max(peak, onset[f])
            peak
        }
        val threshold = 0.5 * sqrt(strength.sumOf { it * it } / strength.size)
        var first = 0
        var last = beats.size - 1
        while (first < last && strength[first] < threshold) first++
        while (last > first && strength[last] < threshold) last--
        return beats.subList(first, last + 1).toIntArray()
    }

    /** Legacy kick-only downbeat guess kept for direct unit testing. */
    internal fun guessDownbeat(low: DoubleArray, beats: IntArray): Int =
        guessDownbeat(
            low = low,
            midPerc = DoubleArray(low.size),
            barNovelty = DoubleArray(low.size),
            beats = beats,
            beatsSec = DoubleArray(0),
            vocalEntrySec = null,
        )

    /**
     * Multi-cue 4/4 bar-start (Beat 1) estimator:
     * 1. Kick accent (`low`, 30–150 Hz) — strong on Beat 1 in Pop/Rock/Hip-Hop.
     * 2. Snare/clap backbeat contrast (`midPerc`, 200–2500 Hz) — resolves Beat 1/3 vs Beat 2/4
     *    in four-on-the-floor House/Techno/EDM where the kick hits every beat equally.
     * 3. 4-beat bar novelty (`barNovelty`, 150–4000 Hz) — chords, pads, and crashes shift on Beat 1.
     * 4. Optional [vocalEntrySec] hint — lead vocal entries strongly favor Beat 1.
     */
    internal fun guessDownbeat(
        low: DoubleArray,
        midPerc: DoubleArray,
        barNovelty: DoubleArray,
        beats: IntArray,
        beatsSec: DoubleArray,
        vocalEntrySec: Double?,
    ): Int {
        if (beats.size < 8) return -1
        val lowSums = DoubleArray(4)
        val midSums = DoubleArray(4)
        val novSums = DoubleArray(4)
        val counts = IntArray(4)
        for (i in beats.indices) {
            val phase = i % 4
            var lowPeak = Double.NEGATIVE_INFINITY
            var midPeak = Double.NEGATIVE_INFINITY
            var novPeak = Double.NEGATIVE_INFINITY
            val lo = max(0, beats[i] - 2)
            val hi = min(low.size - 1, beats[i] + 2)
            for (f in lo..hi) {
                lowPeak = max(lowPeak, low[f])
                if (f < midPerc.size) midPeak = max(midPeak, midPerc[f])
                if (f < barNovelty.size) novPeak = max(novPeak, barNovelty[f])
            }
            lowSums[phase] += if (lowPeak.isFinite()) lowPeak else 0.0
            midSums[phase] += if (midPeak.isFinite()) midPeak else 0.0
            novSums[phase] += if (novPeak.isFinite()) novPeak else 0.0
            counts[phase]++
        }
        val lowMean = DoubleArray(4) { lowSums[it] / max(1, counts[it]) }
        val midMean = DoubleArray(4) { midSums[it] / max(1, counts[it]) }
        val novMean = DoubleArray(4) { novSums[it] / max(1, counts[it]) }

        // Optional vocal-entry hint: mild bonus to the beat phase nearest vocal entry (within ±150 ms).
        val vocalBonus = DoubleArray(4)
        if (vocalEntrySec != null && beatsSec.size == beats.size) {
            var nearestIdx = -1
            var nearestDist = Double.MAX_VALUE
            for (i in beatsSec.indices) {
                val d = abs(beatsSec[i] - vocalEntrySec)
                if (d < nearestDist) {
                    nearestDist = d
                    nearestIdx = i
                }
            }
            if (nearestIdx >= 0 && nearestDist <= 0.15) {
                vocalBonus[nearestIdx % 4] = 0.35
            }
        }

        val scores = DoubleArray(4) { p ->
            val backbeatContrast =
                0.5 * ((midMean[(p + 1) % 4] + midMean[(p + 3) % 4]) - (midMean[p] + midMean[(p + 2) % 4]))
            val kickAccent = lowMean[p]
            val chordChange = novMean[p]
            // Kick accent leads when present; backbeat contrast separates 1/3 vs 2/4; novelty + vocal separate 1 vs 3.
            1.0 * kickAccent + 0.55 * backbeatContrast + 0.65 * chordChange + vocalBonus[p]
        }

        val best = scores.indices.maxByOrNull { scores[it] } ?: return -1
        val others = scores.indices.filter { it != best }.map { scores[it] }.average()
        return if (scores[best] - others > 0.25) best else -1
    }
}
