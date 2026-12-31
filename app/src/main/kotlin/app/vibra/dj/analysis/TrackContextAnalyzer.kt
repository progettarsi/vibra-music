/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.analysis

import app.vibra.dj.TrackWindowAnalysis
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Single-pass streaming musical context analyzer with strictly bounded peak memory (`<= 512 KB`
 * for a full 60 s stereo window).
 *
 * Processing pipeline (per incoming stereo/mono PCM chunk):
 * 1. **K-weighted ITU-R BS.1770 LUFS** accumulation on full-rate L/R channels.
 * 2. **2nd-order Butterworth anti-aliasing LPF + integer decimation** to ~11–12 kHz for Mid & Side.
 * 3. **512-pt Hann FFT** (`HOP = 64`, ~172 fps) feeding [OnsetEnvelope] (`values`, `low`, `midPerc`, `barNovelty`).
 * 4. **Online 7-frame / 7-bin HPSS** every 4th hop (~43 fps) separating harmonic (`H`) vs percussive (`P`).
 * 5. **3-source Hybrid VAD** (`LyricsVocalPrior` + Mid/Side center ratio in `300 Hz–3.8 kHz` +
 *    harmonic tonality + `3–7 Hz` syllabic envelope modulation) with 350 ms hangover.
 * 6. **12-bin Harmonic Chroma & Camelot Key** via [ChromaKeyEstimator].
 * 7. **500 ms curves** (`energy`, `vocal`, `perc`) + **15 s linear-regression fade-out slope**.
 */
class TrackContextStreamAnalyzer(
    private val srcSampleRate: Int,
    private val windowStartMs: Long,
    private val isTail: Boolean,
    private val vocalPrior: VocalPrior? = null,
    expectedWindowMs: Long = if (isTail) 60_000L else 45_000L,
) {
    private val decimation: Int = max(1, (srcSampleRate / OnsetEnvelope.TARGET_RATE.toDouble()).roundToInt())
    private val decimatedRate: Double = srcSampleRate.toDouble() / decimation
    private val frameRate: Double = decimatedRate / OnsetEnvelope.HOP

    // 2nd-order Butterworth anti-aliasing LPF for Mid and Side before decimation.
    private val aaMid = ButterworthLpf(cutoffHz = 0.42 * decimatedRate, sampleRate = srcSampleRate.toDouble())
    private val aaSide = ButterworthLpf(cutoffHz = 0.42 * decimatedRate, sampleRate = srcSampleRate.toDouble())
    private var decPhase = 0

    // ITU-R BS.1770 K-weighting biquad filters for L and R (pre-filter shelf + RLB HPF).
    private val kShelfL = KWeightShelf(srcSampleRate.toDouble())
    private val kShelfR = KWeightShelf(srcSampleRate.toDouble())
    private val kHpfL = KWeightHpf(srcSampleRate.toDouble())
    private val kHpfR = KWeightHpf(srcSampleRate.toDouble())
    private var kBlockSqSum = 0.0
    private var kBlockSamples = 0
    private val kBlockTargetSamples = max(1, (srcSampleRate * 0.40).roundToInt()) // 400 ms LUFS block
    private var lufsPowerSum = 0.0
    private var lufsBlockCount = 0

    // Streaming 512-sample ring buffers for Mid and Side at decimatedRate (~4 KB).
    private val midRing = FloatArray(FFT_SIZE)
    private val sideRing = FloatArray(FFT_SIZE)
    private var ringWrite = 0
    private var totalDecimatedSamples = 0L
    private var hopCountdown = FFT_SIZE

    // Reusable FFT scratch arrays (~10 KB).
    private val fft = Fft(FFT_SIZE)
    private val hann = DoubleArray(FFT_SIZE) { 0.5 - 0.5 * cos(2.0 * PI * it / FFT_SIZE) }
    private val re = DoubleArray(FFT_SIZE)
    private val im = DoubleArray(FFT_SIZE)
    private val bins = FFT_SIZE / 2
    private var prevLogMag = FloatArray(bins)
    private var currLogMag = FloatArray(bins)
    private val currMidMag = FloatArray(bins)

    // Frequency bin indices at decimatedRate.
    private val lowestBin = max(1, (30.0 * FFT_SIZE / decimatedRate).toInt())
    private val highestBin = min(bins - 1, (5_000.0 * FFT_SIZE / decimatedRate).toInt())
    private val kickTopBin = max(lowestBin + 1, (150.0 * FFT_SIZE / decimatedRate).toInt())
    private val midPercLowBin = max(kickTopBin + 1, (200.0 * FFT_SIZE / decimatedRate).toInt())
    private val midPercHighBin = min(highestBin, (2_500.0 * FFT_SIZE / decimatedRate).toInt())
    private val noveltyHighBin = min(highestBin, (4_000.0 * FFT_SIZE / decimatedRate).toInt())
    private val vocalLowBin = max(1, (300.0 * FFT_SIZE / decimatedRate).toInt())
    private val vocalHighBin = min(bins - 1, (3_800.0 * FFT_SIZE / decimatedRate).toInt())
    private val hpssBins = min(bins, 128) // covers 0..~5.5 kHz at 11.025 kHz
    private val bassTopBin = max(kickTopBin, (180.0 * FFT_SIZE / decimatedRate).toInt()).coerceAtMost(hpssBins - 1)

    // Compact primitive flux arrays (FloatArray during streaming -> ~160 KB for 60 s).
    private val maxFrames =
        (((expectedWindowMs / 1000.0) + 4.0) * frameRate).toInt().coerceIn(512, 13_000)
    private var flux = FloatArray(maxFrames)
    private var lowFlux = FloatArray(maxFrames)
    private var midPercFlux = FloatArray(maxFrames)
    private var barNovelty = FloatArray(maxFrames)
    private var frameCount = 0

    // Online 7-frame HPSS circular buffer (~3.5 KB).
    private val hpssFrames = Array(HPSS_MEDIAN_LEN) { FloatArray(hpssBins) }
    private val hpssSideEnergy = FloatArray(HPSS_MEDIAN_LEN)
    private val hpssMidVocalEnergy = FloatArray(HPSS_MEDIAN_LEN)
    private val hpssSideVocalEnergy = FloatArray(HPSS_MEDIAN_LEN)
    private val hpssTotalEnergy = FloatArray(HPSS_MEDIAN_LEN)
    private val hpssFrameTimeMs = LongArray(HPSS_MEDIAN_LEN)
    private val hpssFlatness = FloatArray(HPSS_MEDIAN_LEN)
    private var hpssWrite = 0
    private var hpssFilled = 0
    private val medianScratch = FloatArray(HPSS_MEDIAN_LEN)
    private val harmonicMask = FloatArray(hpssBins)

    // Syllabic 3–7 Hz bandpass resonator on coarse vocal-band RMS envelope (~43 fps).
    private val coarseRate = frameRate / COARSE_STRIDE
    private val syllabicBpf = SyllabicBandpass(centerHz = 5.0, q = 1.4, sampleRate = coarseRate)
    private var syllabicEnvMean = 0.0
    private var syllabicModMean = 0.0
    private var vocalHangover = 0f
    private val hangoverDecay = exp(-1.0 / (0.350 * coarseRate)).toFloat() // 350 ms hangover

    // Track-wide stereo width check (so pure mono tracks don't inflate center-ratio VAD).
    private var globalMidEnergy = 0.0
    private var globalSideEnergy = 0.0

    // Harmonic chroma & Camelot key estimator.
    private val chromaEstimator = ChromaKeyEstimator(decimatedRate, FFT_SIZE)

    // 100 ms RMS blocks (max ~700 blocks = 2.8 KB).
    private val maxRmsBlocks = ((expectedWindowMs / 100L) + 60L).toInt().coerceIn(64, 800)
    private val rms100ms = FloatArray(maxRmsBlocks)
    private var rmsBlockCount = 0
    private var rmsAccSq = 0.0
    private var rmsAccSamples = 0
    private val rmsSamplesPer100ms = max(1, (decimatedRate / 10.0).roundToInt())

    // 500 ms curve accumulators (max ~150 bins = 3.0 KB).
    private val maxCurveBins = ((expectedWindowMs / CURVE_STEP_MS) + 16L).toInt().coerceIn(16, 160)
    private val curveEnergySum = FloatArray(maxCurveBins)
    private val curveVocalSum = FloatArray(maxCurveBins)
    private val curvePercSum = FloatArray(maxCurveBins)
    private val curveBassSum = FloatArray(maxCurveBins)
    private val curveCounts = IntArray(maxCurveBins)
    private var highestCurveBin = -1

    /**
     * Feeds interleaved 16-bit PCM frames normalized to `[-1f, 1f]` (mono or stereo).
     */
    fun feedInterleaved(pcm: FloatArray, frames: Int, channels: Int) {
        if (frames <= 0 || channels <= 0) return
        val stereo = channels >= 2
        for (f in 0 until frames) {
            val base = f * channels
            val l = pcm[base]
            val r = if (stereo) pcm[base + 1] else l
            processFullRateSample(l, r)
        }
    }

    /**
     * Feeds split left/right float arrays (`right == null` for mono).
     */
    fun feedStereo(left: FloatArray, right: FloatArray?, count: Int = left.size) {
        val n = min(count, left.size)
        for (i in 0 until n) {
            val l = left[i]
            val r = if (right != null && i < right.size) right[i] else l
            processFullRateSample(l, r)
        }
    }

    /** Feeds a single stereo full-rate sample pair `[-1f, 1f]`. */
    fun processFullRateSample(l: Float, r: Float) {
        // 1. ITU-R BS.1770 K-weighting for LUFS.
        val kl = kHpfL.process(kShelfL.process(l.toDouble()))
        val kr = kHpfR.process(kShelfR.process(r.toDouble()))
        kBlockSqSum += kl * kl + kr * kr
        kBlockSamples++
        if (kBlockSamples >= kBlockTargetSamples) {
            val meanPower = kBlockSqSum / kBlockSamples
            // Absolute gate at -70 LUFS (~1e-7 power).
            if (meanPower > 1e-7) {
                lufsPowerSum += meanPower
                lufsBlockCount++
            }
            kBlockSqSum = 0.0
            kBlockSamples = 0
        }

        // 2. Mid/Side + anti-aliasing LPF + integer decimation.
        val mid = 0.5f * (l + r)
        val side = 0.5f * (l - r)
        val filtMid = if (decimation > 1) aaMid.process(mid) else mid
        val filtSide = if (decimation > 1) aaSide.process(side) else side

        decPhase++
        if (decPhase >= decimation) {
            decPhase = 0
            pushDecimatedSample(filtMid, filtSide)
        }
    }

    private fun pushDecimatedSample(mid: Float, side: Float) {
        midRing[ringWrite] = mid
        sideRing[ringWrite] = side
        ringWrite = (ringWrite + 1) and (FFT_SIZE - 1)
        totalDecimatedSamples++

        // 100 ms RMS tracking on Mid/Side combined energy.
        val sampleEnergy = mid.toDouble() * mid + side.toDouble() * side
        rmsAccSq += sampleEnergy
        rmsAccSamples++
        if (rmsAccSamples >= rmsSamplesPer100ms) {
            if (rmsBlockCount < rms100ms.size) {
                rms100ms[rmsBlockCount++] = sqrt(rmsAccSq / rmsAccSamples).toFloat()
            }
            rmsAccSq = 0.0
            rmsAccSamples = 0
        }

        hopCountdown--
        if (hopCountdown == 0) {
            hopCountdown = OnsetEnvelope.HOP
            processFftFrame()
        }
    }

    private fun processFftFrame() {
        if (frameCount >= flux.size) {
            if (flux.size >= 16_000) return
            val newCap = min(16_000, flux.size * 2)
            flux = flux.copyOf(newCap)
            lowFlux = lowFlux.copyOf(newCap)
            midPercFlux = midPercFlux.copyOf(newCap)
            barNovelty = barNovelty.copyOf(newCap)
        }

        // Transform Mid ring buffer.
        var idx = ringWrite
        for (i in 0 until FFT_SIZE) {
            re[i] = midRing[idx] * hann[i]
            im[i] = 0.0
            idx = (idx + 1) and (FFT_SIZE - 1)
        }
        fft.transform(re, im)

        var all = 0.0
        var kick = 0.0
        var midP = 0.0
        var nov = 0.0
        var midTotalE = 0.0
        var midVocalE = 0.0
        var logGeomSum = 0.0
        var vocalBinCount = 0

        val isCoarse = (frameCount % COARSE_STRIDE == 0)
        for (k in 0 until bins) {
            val mag = sqrt(re[k] * re[k] + im[k] * im[k])
            if (isCoarse) currMidMag[k] = mag.toFloat()
            if (k in lowestBin..highestBin) {
                val logMag = ln(1.0 + OnsetEnvelope.COMPRESSION * mag).toFloat()
                currLogMag[k] = logMag
                if (frameCount > 0) {
                    val diff = (logMag - prevLogMag[k]).toDouble()
                    if (diff > 0.0) {
                        all += diff
                        if (k <= kickTopBin) kick += diff
                        if (k in midPercLowBin..midPercHighBin) midP += diff
                    }
                    if (k in (kickTopBin + 1)..noveltyHighBin) {
                        nov += abs(diff)
                    }
                }
            }
            if (isCoarse && k >= lowestBin) {
                val e = mag * mag
                midTotalE += e
                if (k in vocalLowBin..vocalHighBin) {
                    midVocalE += e
                    logGeomSum += ln(e + 1e-12)
                    vocalBinCount++
                }
            }
        }

        flux[frameCount] = all.toFloat()
        lowFlux[frameCount] = kick.toFloat()
        midPercFlux[frameCount] = midP.toFloat()
        barNovelty[frameCount] = nov.toFloat()

        val swap = prevLogMag
        prevLogMag = currLogMag
        currLogMag = swap

        if (isCoarse) {
            // Transform Side ring buffer for Mid/Side vocal center-ratio.
            var sIdx = ringWrite
            for (i in 0 until FFT_SIZE) {
                re[i] = sideRing[sIdx] * hann[i]
                im[i] = 0.0
                sIdx = (sIdx + 1) and (FFT_SIZE - 1)
            }
            fft.transform(re, im)
            var sideTotalE = 0.0
            var sideVocalE = 0.0
            for (k in lowestBin..highestBin) {
                val e = re[k] * re[k] + im[k] * im[k]
                sideTotalE += e
                if (k in vocalLowBin..vocalHighBin) {
                    sideVocalE += e
                }
            }
            globalMidEnergy += midTotalE
            globalSideEnergy += sideTotalE

            val geomMean = if (vocalBinCount > 0) exp(logGeomSum / vocalBinCount) else 0.0
            val arithMean = if (vocalBinCount > 0) midVocalE / vocalBinCount else 0.0
            val flatness = if (arithMean > 1e-12) (geomMean / arithMean).coerceIn(0.0, 1.0) else 1.0

            val frameTimeSec = ((totalDecimatedSamples - FFT_SIZE / 2.0) / decimatedRate).coerceAtLeast(0.0)
            val absTimeMs = windowStartMs + (frameTimeSec * 1_000.0).roundToLong()

            pushCoarseFrame(
                absTimeMs = absTimeMs,
                midTotalE = midTotalE.toFloat(),
                sideTotalE = sideTotalE.toFloat(),
                midVocalE = midVocalE.toFloat(),
                sideVocalE = sideVocalE.toFloat(),
                flatness = flatness.toFloat(),
            )
        }

        frameCount++
    }

    private fun pushCoarseFrame(
        absTimeMs: Long,
        midTotalE: Float,
        sideTotalE: Float,
        midVocalE: Float,
        sideVocalE: Float,
        flatness: Float,
    ) {
        val dst = hpssFrames[hpssWrite]
        System.arraycopy(currMidMag, 0, dst, 0, hpssBins)
        hpssTotalEnergy[hpssWrite] = midTotalE + sideTotalE
        hpssSideEnergy[hpssWrite] = sideTotalE
        hpssMidVocalEnergy[hpssWrite] = midVocalE
        hpssSideVocalEnergy[hpssWrite] = sideVocalE
        hpssFrameTimeMs[hpssWrite] = absTimeMs
        hpssFlatness[hpssWrite] = flatness

        hpssWrite = (hpssWrite + 1) % HPSS_MEDIAN_LEN
        if (hpssFilled < HPSS_MEDIAN_LEN) hpssFilled++

        if (hpssFilled == HPSS_MEDIAN_LEN) {
            val center = (hpssWrite + HPSS_MEDIAN_LEN / 2) % HPSS_MEDIAN_LEN
            evaluateCoarseCenterFrame(center)
        }
    }

    private fun evaluateCoarseCenterFrame(center: Int) {
        val centerMag = hpssFrames[center]
        var harmEnergyTotal = 0.0
        var percEnergyTotal = 0.0
        var vocalHarmEnergy = 0.0
        var vocalTotalEnergy = 0.0
        var bassEnergyTotal = 0.0

        // Lightweight 7-frame / 7-bin online HPSS.
        for (k in lowestBin until hpssBins) {
            // Temporal median across 7 frames -> sustained harmonic estimate.
            for (t in 0 until HPSS_MEDIAN_LEN) {
                medianScratch[t] = hpssFrames[t][k]
            }
            val hVal = median7(medianScratch)

            // Frequency median spanning ±6 bins (stride 2) -> rejects close chord harmonics
            // while preserving broadband percussive transients (kick/snare/hi-hat).
            var count = 0
            for (step in -3..3) {
                val bk = (k + step * 2).coerceIn(0, hpssBins - 1)
                medianScratch[count++] = centerMag[bk]
            }
            val pVal = median7(medianScratch)

            val h2 = hVal * hVal
            val p2 = pVal * pVal
            val hMask = if (h2 + p2 > 1e-12f) h2 / (h2 + p2) else 0.5f
            harmonicMask[k] = hMask

            val e = centerMag[k].toDouble() * centerMag[k]
            harmEnergyTotal += e * hMask
            percEnergyTotal += e * (1f - hMask)
            if (k <= bassTopBin) {
                bassEnergyTotal += e
            }
            if (k in vocalLowBin..vocalHighBin) {
                vocalHarmEnergy += e * hMask
                vocalTotalEnergy += e
            }
        }

        val totalHp = harmEnergyTotal + percEnergyTotal
        val percRatio = if (totalHp > 1e-12) (percEnergyTotal / totalHp).toFloat().coerceIn(0f, 1f) else 0.5f

        // Feed harmonic-weighted magnitudes into 12-bin Camelot ChromaKeyEstimator.
        val totalFrameE = hpssTotalEnergy[center].toDouble()
        val rmsApprox = sqrt(totalFrameE / (FFT_SIZE * FFT_SIZE * 0.25))
        if (rmsApprox > 0.008) {
            chromaEstimator.accumulate(centerMag, harmonicMask, frameWeight = 1.0)
        }

        // 3-Source Hybrid VAD.
        val midVoxE = hpssMidVocalEnergy[center].toDouble()
        val sideVoxE = hpssSideVocalEnergy[center].toDouble()
        val absTimeMs = hpssFrameTimeMs[center]
        val voxRms = sqrt(midVoxE / (FFT_SIZE * FFT_SIZE * 0.25))

        // Syllabic 3–7 Hz modulation tracker.
        val modOut = abs(syllabicBpf.process(voxRms))
        syllabicEnvMean = 0.94 * syllabicEnvMean + 0.06 * voxRms
        syllabicModMean = 0.90 * syllabicModMean + 0.10 * modOut
        val modRatio = if (syllabicEnvMean > 1e-5) (syllabicModMean / syllabicEnvMean).coerceIn(0.0, 1.0) else 0.0

        val isAudibleVox = voxRms > 0.012
        val audioVocalProb =
            if (!isAudibleVox) {
                0f
            } else {
                val vocalHarmonicity = if (vocalTotalEnergy > 1e-12) (vocalHarmEnergy / vocalTotalEnergy) else 0.0
                val tonality = (1.0 - hpssFlatness[center].toDouble()).coerceIn(0.0, 1.0)
                val bandFocus = (midVoxE / (totalFrameE + 1e-12)).coerceIn(0.0, 1.0)
                val centerRatio = (midVoxE / (midVoxE + sideVoxE + 1e-12)).coerceIn(0.0, 1.0)

                // Check if stereo image actually exists; if track is mono, neutralize centerRatio.
                val isMonoTrack = globalSideEnergy < globalMidEnergy * 0.02
                val centerScore =
                    if (isMonoTrack) {
                        0.45
                    } else {
                        ((centerRatio - 0.55) / 0.35).coerceIn(0.0, 1.0)
                    }
                val harmScore = ((vocalHarmonicity - 0.35) / 0.45).coerceIn(0.0, 1.0)
                val toneScore = ((tonality - 0.30) / 0.55).coerceIn(0.0, 1.0)
                val focusScore = ((bandFocus - 0.22) / 0.45).coerceIn(0.0, 1.0)
                val modScore = ((modRatio - 0.10) / 0.28).coerceIn(0.0, 1.0)

                val rawScore =
                    0.22 * centerScore +
                        0.22 * harmScore +
                        0.14 * toneScore +
                        0.16 * focusScore +
                        0.26 * modScore
                // Gate acoustic-only vocal detection by syllabic modulation so steady centered synth
                // leads/pads don't false-trigger as continuous singing when synced lyrics are absent.
                val syllabicGate = 0.58 + 0.42 * modScore
                (rawScore * syllabicGate).toFloat().coerceIn(0f, 1f)
            }

        val lyricsHint = vocalPrior?.vocalPriorProbability(absTimeMs)
        val combinedVocal =
            if (lyricsHint != null) {
                val weighted = (0.68f * lyricsHint + 0.32f * audioVocalProb)
                // Allow unmistakable centered harmonic syllabic vocals (untranscribed ad-libs /
                // outro riffs) to break through even outside LRC intervals, while still suppressing
                // ambiguous synth/guitar passages.
                val adLibOverride = if (audioVocalProb >= 0.65f) audioVocalProb * 0.92f else 0f
                max(weighted, adLibOverride).coerceIn(0f, 1f)
            } else {
                audioVocalProb
            }

        // 350 ms hangover smoothing so brief vocal breaths don't look instrumental.
        vocalHangover = max(combinedVocal, vocalHangover * hangoverDecay)

        // Normalized energy proxy in 0..1 (dBFS mapped from -48..0 dB).
        val energyDb = if (rmsApprox > 1e-6) (20.0 * log10(rmsApprox)) else -60.0
        val normEnergy = ((energyDb + 48.0) / 48.0).toFloat().coerceIn(0f, 1f)
        val bassRms = sqrt(bassEnergyTotal / (FFT_SIZE * FFT_SIZE * 0.25))
        val bassDb = if (bassRms > 1e-6) (20.0 * log10(bassRms)) else -60.0
        val normBass = ((bassDb + 48.0) / 48.0).toFloat().coerceIn(0f, 1f)

        val relMs = (absTimeMs - windowStartMs).coerceAtLeast(0L)
        val bin = (relMs / CURVE_STEP_MS).toInt()
        if (bin in 0 until maxCurveBins) {
            curveEnergySum[bin] += normEnergy
            curveVocalSum[bin] += vocalHangover
            curvePercSum[bin] += percRatio
            curveBassSum[bin] += normBass
            curveCounts[bin]++
            if (bin > highestCurveBin) highestCurveBin = bin
        }
    }

    /** Total duration of audio actually fed into this stream analyzer, in milliseconds. */
    val decodedDurationMs: Long
        get() = ((totalDecimatedSamples.toDouble() / decimatedRate) * 1_000.0).roundToLong()

    /**
     * Finalizes the single-pass stream into a complete [TrackWindowAnalysis].
     * Returns `null` if less than 3 seconds of audio were decoded.
     */
    fun finish(isCompleteWindow: Boolean = true): TrackWindowAnalysis? {
        if (totalDecimatedSamples < (decimatedRate * 3.0).toLong() || frameCount < 16) {
            return null
        }

        // Flush partial final 100 ms RMS block if substantial.
        if (rmsAccSamples >= rmsSamplesPer100ms / 2 && rmsBlockCount < rms100ms.size) {
            rms100ms[rmsBlockCount++] = sqrt(rmsAccSq / rmsAccSamples).toFloat()
        }

        // Build quantized 500 ms curves.
        val curveLen = (highestCurveBin + 1).coerceAtLeast(0)
        val energyCurve = ByteArray(curveLen)
        val vocalCurve = ByteArray(curveLen)
        val percCurve = ByteArray(curveLen)
        val bassCurve = ByteArray(curveLen)
        for (i in 0 until curveLen) {
            val c = curveCounts[i]
            if (c > 0) {
                energyCurve[i] = ((curveEnergySum[i] / c) * 255f).roundToInt().coerceIn(0, 255).toByte()
                vocalCurve[i] = ((curveVocalSum[i] / c) * 255f).roundToInt().coerceIn(0, 255).toByte()
                percCurve[i] = ((curvePercSum[i] / c) * 255f).roundToInt().coerceIn(0, 255).toByte()
                bassCurve[i] = ((curveBassSum[i] / c) * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
        }

        // Structural landmarks from 100 ms RMS & 500 ms curves, refined by SponsorBlock skipRanges.
        val windowEndMs = windowStartMs + decodedDurationMs
        val firstAudibleRelMs = findFirstAudibleMs(rms100ms, rmsBlockCount)
        var firstAudibleMs = if (!isTail) windowStartMs + firstAudibleRelMs else 0L
        var tailQuietStartMs =
            if (isTail) {
                findTailQuietStartMs(rms100ms, rmsBlockCount)?.let { windowStartMs + it }
            } else {
                null
            }
        val skipRanges = vocalPrior?.skipRanges.orEmpty()
        if (skipRanges.isNotEmpty()) {
            if (!isTail) {
                for (r in skipRanges) {
                    if (r.first <= firstAudibleMs + 500L && r.last > firstAudibleMs) {
                        firstAudibleMs = max(firstAudibleMs, r.last)
                    }
                }
            } else {
                for (r in skipRanges) {
                    if (r.last >= windowEndMs - 1_500L && r.first in windowStartMs until windowEndMs) {
                        tailQuietStartMs = tailQuietStartMs?.let { min(it, r.first) } ?: r.first
                    }
                }
            }
        }
        val naturalFadeSlopeDb = if (isTail) computeFadeSlopeDbPerSec(rms100ms, rmsBlockCount) else 0f

        val inVocalEntryMs =
            if (!isTail) {
                detectHeadVocalEntryMs(vocalCurve, windowStartMs, vocalPrior)
            } else {
                null
            }
        val inFullDropMs =
            if (!isTail) {
                detectHeadFullDropMs(energyCurve, percCurve, windowStartMs)
            } else {
                null
            }
        val lastVocalEndMs =
            if (isTail) {
                detectTailLastVocalEndMs(vocalCurve, windowStartMs, decodedDurationMs, vocalPrior)
            } else {
                null
            }
        val outMixableStartMs =
            if (isTail) {
                detectTailMixableStartMs(
                    energyCurve = energyCurve,
                    vocalCurve = vocalCurve,
                    windowStartMs = windowStartMs,
                    lastVocalEndMs = lastVocalEndMs,
                    tailQuietStartMs = tailQuietStartMs,
                )
            } else {
                null
            }

        // Single-pass OnsetEnvelope -> BeatAnalyzer (pass vocal entry hint when available).
        val n = frameCount
        val dFlux = DoubleArray(n) { flux[it].toDouble() }
        val dLow = DoubleArray(n) { lowFlux[it].toDouble() }
        val dMidPerc = DoubleArray(n) { midPercFlux[it].toDouble() }
        val dNov = DoubleArray(n) { barNovelty[it].toDouble() }
        val envelope =
            OnsetEnvelope.fromRawFlux(
                flux = dFlux,
                lowFlux = dLow,
                midPercFlux = dMidPerc,
                barNovelty = dNov,
                frameRate = frameRate,
                firstFrameSec = (FFT_SIZE / 2.0) / decimatedRate + OnsetEnvelope.ONSET_LAG_SEC,
            )
        val localVocalEntrySec =
            inVocalEntryMs?.let { (it - windowStartMs) / 1_000.0 }?.takeIf { it >= 0.0 }
        val rawGrid = runCatching { BeatAnalyzer.analyze(envelope, vocalEntrySec = localVocalEntrySec) }.getOrNull()
        val offsetSec = windowStartMs / 1_000.0
        val shiftedGrid =
            rawGrid?.let { g ->
                if (abs(offsetSec) < 1e-6) {
                    g
                } else {
                    g.copy(
                        firstBeatSec = g.firstBeatSec + offsetSec,
                        beatsSec = DoubleArray(g.beatsSec.size) { g.beatsSec[it] + offsetSec },
                    )
                }
            }

        // LUFS & Harmonic Key.
        val lufs =
            if (lufsBlockCount > 0) {
                (-0.691 + 10.0 * log10(lufsPowerSum / lufsBlockCount)).toFloat().coerceIn(-70f, 0f)
            } else {
                null
            }
        val keyEst = chromaEstimator.estimate()

        return TrackWindowAnalysis(
            beatGrid = shiftedGrid,
            firstAudibleMs = firstAudibleMs,
            tailQuietStartMs = tailQuietStartMs,
            inVocalEntryMs = inVocalEntryMs,
            inFullDropMs = inFullDropMs,
            lastVocalEndMs = lastVocalEndMs,
            outMixableStartMs = outMixableStartMs,
            naturalFadeSlopeDb = naturalFadeSlopeDb,
            lufs = lufs,
            camelotKey = keyEst.camelotKey,
            keyConfidence = keyEst.confidence,
            chroma12 = keyEst.chroma12,
            energyCurve = energyCurve,
            vocalCurve = vocalCurve,
            percCurve = percCurve,
            bassCurve = bassCurve,
            curveStartMs = windowStartMs,
            curveStepMs = CURVE_STEP_MS,
            isCompleteWindow = isCompleteWindow,
        )
    }

    companion object {
        const val CURVE_STEP_MS = 500L
        private const val FFT_SIZE = OnsetEnvelope.WINDOW // 512
        private const val COARSE_STRIDE = 4 // ~23.2 ms @ 11.025 kHz (~43 fps)
        private const val HPSS_MEDIAN_LEN = 7

        /** Convenience offline entry point for unit tests and in-memory PCM buffers. */
        fun analyze(
            left: FloatArray,
            right: FloatArray?,
            sampleRate: Int,
            windowStartMs: Long = 0L,
            isTail: Boolean = false,
            vocalPrior: VocalPrior? = null,
        ): TrackWindowAnalysis? {
            val expectedMs = ((left.size.toDouble() / sampleRate) * 1_000.0).roundToLong().coerceAtLeast(5_000L)
            val analyzer =
                TrackContextStreamAnalyzer(
                    srcSampleRate = sampleRate,
                    windowStartMs = windowStartMs,
                    isTail = isTail,
                    vocalPrior = vocalPrior,
                    expectedWindowMs = expectedMs,
                )
            analyzer.feedStereo(left, right)
            return analyzer.finish(isCompleteWindow = true)
        }

        private fun findFirstAudibleMs(rmsBlocks: FloatArray, count: Int): Long {
            for (b in 0 until count) {
                if (rmsBlocks[b] >= 0.02f) return b * 100L
            }
            return 0L
        }

        private fun findTailQuietStartMs(rmsBlocks: FloatArray, count: Int): Long? {
            if (count < 20) return null
            var lastLoud = count - 1
            while (lastLoud > 0 && rmsBlocks[lastLoud] < 0.03f) {
                lastLoud--
            }
            val quietTailBlocks = (count - 1) - lastLoud
            return if (quietTailBlocks >= 15) (lastLoud + 1) * 100L else null
        }

        /**
         * Ordinary least-squares slope of `20 * log10(rms)` over the final 15 seconds (in dB/s).
         * Negative values (e.g. `<= -0.45 dB/s`) indicate a genuine studio fade-out.
         */
        internal fun computeFadeSlopeDbPerSec(rmsBlocks: FloatArray, count: Int): Float {
            if (count < 40) return 0f
            // Group into 500 ms (5-block) averages across the last 15 s (30 points).
            val startBlock = max(0, count - 150)
            val xs = DoubleArray(30)
            val ys = DoubleArray(30)
            var n = 0
            var b = startBlock
            while (b + 5 <= count && n < 30) {
                var sumSq = 0.0
                for (j in 0 until 5) {
                    val v = rmsBlocks[b + j].toDouble()
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / 5.0)
                if (rms > 0.0018) { // above -55 dBFS so trailing silence doesn't distort slope
                    xs[n] = (b - startBlock) * 0.1
                    ys[n] = 20.0 * log10(rms)
                    n++
                }
                b += 5
            }
            if (n < 6) return 0f
            var meanX = 0.0
            var meanY = 0.0
            for (i in 0 until n) {
                meanX += xs[i]
                meanY += ys[i]
            }
            meanX /= n
            meanY /= n
            var cov = 0.0
            var varX = 0.0
            for (i in 0 until n) {
                val dx = xs[i] - meanX
                cov += dx * (ys[i] - meanY)
                varX += dx * dx
            }
            if (varX <= 1e-6) return 0f
            return (cov / varX).toFloat().coerceIn(-6f, 6f)
        }

        private fun detectHeadVocalEntryMs(
            vocalCurve: ByteArray,
            windowStartMs: Long,
            vocalPrior: VocalPrior?,
        ): Long? {
            val lyricsFirst = vocalPrior?.takeIf { it.hasSyncedLyrics }?.firstVocalMs
            // Higher acoustic threshold when synced lyrics exist so only clear untranscribed ad-libs trigger earlier.
            val threshold = if (lyricsFirst != null) 0.58f else 0.52f
            var streak = 0
            var acousticFirst: Long? = null
            for (i in vocalCurve.indices) {
                val v = (vocalCurve[i].toInt() and 0xFF) / 255f
                if (v >= threshold) {
                    streak++
                    if (streak >= 2) {
                        acousticFirst = windowStartMs + (i - 1) * CURVE_STEP_MS
                        break
                    }
                } else {
                    streak = 0
                }
            }
            return when {
                lyricsFirst != null && acousticFirst != null -> min(lyricsFirst, acousticFirst)
                else -> lyricsFirst ?: acousticFirst
            }
        }

        private fun detectHeadFullDropMs(
            energyCurve: ByteArray,
            percCurve: ByteArray,
            windowStartMs: Long,
        ): Long? {
            if (energyCurve.size < 4) return null
            var peakEnergy = 0f
            for (b in energyCurve) peakEnergy = max(peakEnergy, (b.toInt() and 0xFF) / 255f)
            if (peakEnergy < 0.25f) return null
            val energyThresh = peakEnergy * 0.68f
            for (i in energyCurve.indices) {
                val e = (energyCurve[i].toInt() and 0xFF) / 255f
                val p = if (i < percCurve.size) (percCurve[i].toInt() and 0xFF) / 255f else 0f
                if (e >= energyThresh && p >= 0.30f) {
                    return windowStartMs + i * CURVE_STEP_MS
                }
            }
            return null
        }

        private fun detectTailLastVocalEndMs(
            vocalCurve: ByteArray,
            windowStartMs: Long,
            decodedDurationMs: Long,
            vocalPrior: VocalPrior?,
        ): Long? {
            val lyricsLast = vocalPrior?.takeIf { it.hasSyncedLyrics }?.lastVocalEndMs
            // Higher acoustic threshold (>= 2 consecutive bins at >= 0.58) catches untranscribed outro ad-libs
            // without false-triggering on instrumental reverb tails.
            val threshold = if (lyricsLast != null) 0.58f else 0.50f
            val requiredStreak = if (lyricsLast != null) 2 else 1
            var streak = 0
            var acousticEnd: Long? = null
            for (i in vocalCurve.indices.reversed()) {
                val v = (vocalCurve[i].toInt() and 0xFF) / 255f
                if (v >= threshold) {
                    streak++
                    if (streak >= requiredStreak) {
                        val endBin = i + requiredStreak
                        acousticEnd = min(windowStartMs + decodedDurationMs, windowStartMs + endBin * CURVE_STEP_MS)
                        break
                    }
                } else {
                    streak = 0
                }
            }
            return when {
                lyricsLast != null && acousticEnd != null -> max(lyricsLast, acousticEnd)
                else -> lyricsLast ?: acousticEnd
            }
        }

        private fun detectTailMixableStartMs(
            energyCurve: ByteArray,
            vocalCurve: ByteArray,
            windowStartMs: Long,
            lastVocalEndMs: Long?,
            tailQuietStartMs: Long?,
        ): Long? {
            if (energyCurve.isEmpty()) return null
            val candidateStart =
                if (lastVocalEndMs != null) {
                    max(windowStartMs, lastVocalEndMs + 500L)
                } else {
                    windowStartMs
                }
            val endLimit = tailQuietStartMs ?: (windowStartMs + energyCurve.size * CURVE_STEP_MS)
            if (candidateStart >= endLimit - 2_000L) return null
            val startBin = ((candidateStart - windowStartMs) / CURVE_STEP_MS).toInt().coerceIn(0, energyCurve.size - 1)
            for (i in startBin until energyCurve.size) {
                val e = (energyCurve[i].toInt() and 0xFF) / 255f
                val v = if (i < vocalCurve.size) (vocalCurve[i].toInt() and 0xFF) / 255f else 0f
                if (e >= 0.25f && v < 0.40f) {
                    return windowStartMs + i * CURVE_STEP_MS
                }
            }
            return null
        }

        /** Allocation-free insertion-sort median of a 7-element float array. */
        private fun median7(a: FloatArray): Float {
            for (i in 1 until 7) {
                val key = a[i]
                var j = i - 1
                while (j >= 0 && a[j] > key) {
                    a[j + 1] = a[j]
                    j--
                }
                a[j + 1] = key
            }
            return a[3]
        }
    }

    /** 2nd-order Butterworth low-pass anti-aliasing filter (Direct Form II Transposed). */
    private class ButterworthLpf(cutoffHz: Double, sampleRate: Double) {
        private val b0: Float
        private val b1: Float
        private val b2: Float
        private val a1: Float
        private val a2: Float
        private var z1 = 0f
        private var z2 = 0f

        init {
            val fc = cutoffHz.coerceIn(20.0, sampleRate * 0.45)
            val w0 = 2.0 * PI * fc / sampleRate
            val cosW0 = cos(w0)
            val alpha = sin(w0) / sqrt(2.0)
            val a0 = 1.0 + alpha
            b0 = (((1.0 - cosW0) * 0.5) / a0).toFloat()
            b1 = ((1.0 - cosW0) / a0).toFloat()
            b2 = b0
            a1 = ((-2.0 * cosW0) / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
        }

        fun process(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    /** ITU-R BS.1770 stage-1 high-shelf pre-filter (+4 dB above ~1.5 kHz, sample-rate adapted). */
    private class KWeightShelf(sampleRate: Double) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var z1 = 0.0
        private var z2 = 0.0

        init {
            val fc = 1_681.974450955533
            val gainDb = 3.999843853973347
            val q = 0.7071752369554196
            val a = exp(ln(10.0) * gainDb / 40.0)
            val w0 = 2.0 * PI * min(fc, sampleRate * 0.45) / sampleRate
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * q)
            val sqrtA2Alpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cosW0 + sqrtA2Alpha
            b0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + sqrtA2Alpha)) / a0
            b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
            b2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - sqrtA2Alpha)) / a0
            a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
            a2 = ((a + 1.0) - (a - 1.0) * cosW0 - sqrtA2Alpha) / a0
        }

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    /** ITU-R BS.1770 stage-2 RLB high-pass filter (~38 Hz, Q=0.5). */
    private class KWeightHpf(sampleRate: Double) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var z1 = 0.0
        private var z2 = 0.0

        init {
            val w0 = 2.0 * PI * 38.13547087602444 / sampleRate
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * 0.5003270373238773)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cosW0) * 0.5) / a0
            b1 = (-(1.0 + cosW0)) / a0
            b2 = b0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    /** 2nd-order constant-skirt-gain bandpass resonator for 3–7 Hz syllabic envelope modulation. */
    private class SyllabicBandpass(centerHz: Double, q: Double, sampleRate: Double) {
        private val b0: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var z1 = 0.0
        private var z2 = 0.0

        init {
            val w0 = 2.0 * PI * centerHz.coerceIn(1.0, sampleRate * 0.4) / sampleRate
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = alpha / a0
            b2 = -alpha / a0
            a1 = (-2.0 * cos(w0)) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = -a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }
}
