/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min

/**
 * Real-time musical DSP processor for each permanent deck (`deckA`, `deckB`) of Auto DJ & Crossfade v2.
 *
 * Operates in 3 explicit modes:
 * - [Mode.BYPASS_DRY]: bit-exact raw buffer copy (`0.00%` CPU, zero per-sample math).
 * - [Mode.PLAIN_CROSSFADE]: lightweight path for standard Crossfade (`< 0.1%` CPU: track
 *   normalization, mix fader, and soft-knee peak limiter `-0.3 dBFS`).
 * - [Mode.AUTO_DJ_FULL]: full 7-stage musical chain (`< 0.6%` CPU):
 *   1. Track normalization (`Float32`, lifting the `1.0f` `AudioTrack.setVolume` clamp)
 *   2. Phase-coherent 3-band LR4 crossover (`130 Hz` / `3.8 kHz`, `+Low + Mid + High` with `A2(3.8 kHz)` on `Low`)
 *   3. Post-sum Mid/Side Dynamic Vocal Pocket (`1.1 kHz` on `Mid` only, with automatic mono-track guard)
 *   4. Cytomic TPT State-Variable Filter (HPF wash-in / LPF fade-out)
 *   5. Post-SVF / pre-dry-kill Beat-Synced Echo-Out (drains cleanly past `END_OF_STREAM`)
 *   6. Zero-Dip bus loudness compensation via [SharedTransitionBus]
 *   7. Transparent soft-knee peak limiter (`<= -0.2 dBFS` ceiling)
 *
 * **Zero-Notch Bypass:** when transitioning between [Mode.AUTO_DJ_FULL] and [Mode.BYPASS_DRY], the
 * LR4 crossover frequencies glide smoothly out of the audible band over 50 ms (`f1: 130 -> 8 Hz`,
 * `f2: 3800 -> 0.45 * sr`) at unity gains instead of blending `wet` and `dry` linearly (which
 * would cause a `-∞ dB` phase-cancellation notch at 130 Hz and 3.8 kHz).
 *
 * **Thread-safety & Performance:** lock-free volatile parameter snapshot, 0 heap allocations in
 * [queueInput], filter coefficients sub-stepped every 64 frames (~1.33 ms at 48 kHz).
 */
@UnstableApi
class DjDeckDspProcessor(
    private val deckIndex: Int,
    private val bus: SharedTransitionBus,
) : BaseAudioProcessor() {

    enum class Mode {
        BYPASS_DRY,
        PLAIN_CROSSFADE,
        AUTO_DJ_FULL,
    }

    /**
     * Immutable target control snapshot published atomically from the control coroutine and read
     * lock-free on the audio thread.
     */
    data class Params(
        val mode: Mode = Mode.BYPASS_DRY,
        val normalizationGain: Float = 1f,
        val dryFader: Float = 1f,
        val lowGain: Float = 1f,
        val midGain: Float = 1f,
        val highGain: Float = 1f,
        val midVocalPocketDb: Float = 0f,
        val yieldsToPartnerVocal: Boolean = false,
        val svfMode: Int = SVF_BYPASS,
        val svfCutoffHz: Float = 20_000f,
        val svfQ: Float = 0.75f,
        val echoSendGain: Float = 0f,
        val echoFeedback: Float = 0.52f,
        val echoWetReturnGain: Float = 0f,
        val echoDelayMs: Float = 375f,
        /** Engages seamless beat-synced outro looping when outgoing track lacks tail room. */
        val outroLoopActive: Boolean = false,
        /** Loop length in milliseconds (typically 1 bar = 4 beats or 2 beats). */
        val outroLoopLengthMs: Float = 0f,
        /** Normalized turntable/tape-stop deceleration progress (`0f` = off, `0f..1f` = braking). */
        val vinylBrakeProgress: Float = 0f,
    ) {
        companion object {
            const val SVF_BYPASS = 0
            const val SVF_LOW_PASS = 1
            const val SVF_HIGH_PASS = 2

            val DRY = Params(mode = Mode.BYPASS_DRY)
        }
    }

    @Volatile
    private var targetParams: Params = Params.DRY

    @Volatile
    private var snapNextBlockDryFaderToZero = false

    private val lr4 = LinkwitzRiley3Band()
    private val vocalPocket = MidSideVocalPocket()
    private val svf = CytomicSvf()
    private val echoOut = BeatSyncedEchoOut()
    private val outroLooper = OutroBeatLooper()
    private val vinylBrake = VinylBrakeEffect()
    private val limiter = LoudnessCompensatorLimiter()

    private var sampleRate = 48_000
    private var channelCount = 2
    private var gainSmoothCoeff = 0.0014

    // Smoothed audio-thread scalar states (never touched from Main thread!)
    private var curNormGain = 1.0
    private var curDryFader = 1.0
    private var curLowGain = 1.0
    private var curMidGain = 1.0
    private var curHighGain = 1.0
    private var curVocalPocketDb = 0.0
    private var curSvfCutoffLog = ln(20_000.0)
    private var lastSvfMode = CytomicSvf.Mode.BYPASS
    private var curEchoSend = 0.0
    private var curEchoWet = 0.0

    // Zero-notch LR4 bypass sweep state (`0.0` = bypassed out of band, `1.0` = active 130/3800 Hz)
    private var lr4Engaged = false
    private var lr4SweepPos = 0.0
    private var lr4SweepStepPerBlock = 0.027

    private var subBlockCounter = 0
    private var eosTailFramesRemaining = 0

    /** Atomically updates target DSP parameters from any thread without locking or filter resets. */
    fun setParams(params: Params) {
        targetParams = params
    }

    /** Arms a standby deck in muted mode so pre-buffered prepare() frames are exact digital silence. */
    fun prepareStandbyMuted(normalizationGain: Float = 1f) {
        val clampedNorm = normalizationGain.takeIf { it.isFinite() }?.coerceIn(0.25f, 1.5f) ?: 1f
        snapNextBlockDryFaderToZero = true
        bus.clearDeckStats(deckIndex)
        targetParams =
            Params(
                mode = Mode.PLAIN_CROSSFADE,
                normalizationGain = clampedNorm,
                dryFader = 0f,
            )
    }

    /** Requests a smooth, click-free return to dry bypass (never resets filter states from Main thread). */
    fun requestDryBypass(normalizationGain: Float = 1f) {
        val clampedNorm = normalizationGain.takeIf { it.isFinite() }?.coerceIn(0.25f, 1.5f) ?: 1f
        val mode = if (abs(clampedNorm - 1f) > 0.002f) Mode.PLAIN_CROSSFADE else Mode.BYPASS_DRY
        targetParams =
            Params(
                mode = mode,
                normalizationGain = clampedNorm,
                dryFader = 1f,
            )
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            inputAudioFormat.sampleRate <= 0 ||
            inputAudioFormat.channelCount !in 1..2
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        // ~15 ms smoothing time constant for gain parameters
        gainSmoothCoeff = 1.0 - exp(-1.0 / (0.015 * sampleRate.toDouble()))
        // 160 ms exponential frequency glide eliminates DF2T biquad modulation transients (< 0.4 dB).
        val blocksInSweep = (0.160 * sampleRate.toDouble() / SUB_BLOCK_FRAMES).coerceAtLeast(1.0)
        lr4SweepStepPerBlock = 1.0 / blocksInSweep

        lr4.configure(sampleRate)
        vocalPocket.configure(sampleRate)
        svf.configure(sampleRate)
        echoOut.configure(sampleRate)
        outroLooper.configure(sampleRate)
        vinylBrake.configure(sampleRate)
        limiter.configure(sampleRate)
        lr4Engaged = false
        lr4SweepPos = 0.0
        subBlockCounter = 0
        eosTailFramesRemaining = 0
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val p = targetParams
        if (snapNextBlockDryFaderToZero && p.dryFader <= 1e-4f) {
            curDryFader = 0.0
            curNormGain = p.normalizationGain.toDouble().coerceIn(0.25, 1.5)
            snapNextBlockDryFaderToZero = false
        } else if (p.dryFader > 1e-4f) {
            snapNextBlockDryFaderToZero = false
        }
        val bytesPerFrame = 2 * channelCount
        val frameCount = remaining / bytesPerFrame
        if (frameCount <= 0) return

        val out = replaceOutputBuffer(remaining)

        // Fast-path bit-exact bypass (0.00% CPU) once all sweeps, gains, and echo tails have settled.
        if (canFastBypass(p)) {
            curNormGain = 1.0
            curDryFader = 1.0
            curLowGain = 1.0
            curMidGain = 1.0
            curHighGain = 1.0
            lr4Engaged = false
            lr4SweepPos = 0.0
            bus.clearDeckStats(deckIndex)
            out.put(inputBuffer)
            out.flip()
            return
        }

        val wantAutoDj =
            p.mode == Mode.AUTO_DJ_FULL ||
                lr4Engaged ||
                echoOut.isTailAudible ||
                outroLooper.isLoopActive ||
                vinylBrake.isActive
        if (p.mode == Mode.AUTO_DJ_FULL && !lr4Engaged) {
            // Engage LR4 starting from out-of-band frequencies so phase entry has zero notch/click.
            lr4Engaged = true
            lr4SweepPos = 0.0
            lr4.resetState()
            lr4.updateCutoffs(LinkwitzRiley3Band.MIN_BYPASS_F1_HZ, lr4.maxSafeHighCutoffHz(), force = true)
        }

        if (!wantAutoDj) {
            processPlainCrossfadeBlock(inputBuffer, out, frameCount, p)
        } else {
            processFullAutoDjBlock(inputBuffer, out, frameCount, p)
        }

        if (inputBuffer.hasRemaining()) {
            out.put(inputBuffer)
        }
        out.flip()
    }

    override fun onQueueEndOfStream() {
        // Drain beat-synced outro loop (up to 8 s) and/or echo tail (up to 2.8 s) cleanly past EOF.
        val p = targetParams
        val loopRequested =
            p.mode == Mode.AUTO_DJ_FULL &&
                p.outroLoopActive &&
                (p.dryFader > 1e-3f || curDryFader > 1e-3)
        val loopDraining =
            loopRequested &&
                (outroLooper.isLoopActive || outroLooper.engageForEosIfReady(p.outroLoopLengthMs.toDouble()))
        if (loopDraining) {
            eosTailFramesRemaining = (MAX_EOS_LOOP_TAIL_SEC * sampleRate).toInt()
            emitNextEosTailChunk()
        } else if (echoOut.isTailAudible) {
            eosTailFramesRemaining = (MAX_EOS_ECHO_TAIL_SEC * sampleRate).toInt()
            emitNextEosTailChunk()
        } else {
            eosTailFramesRemaining = 0
            bus.clearDeckStats(deckIndex)
        }
    }

    override fun getOutput(): ByteBuffer {
        val buf = super.getOutput()
        val hasEosAudio = echoOut.isTailAudible || (outroLooper.isLoopActive && targetParams.outroLoopActive && (targetParams.dryFader > 1e-3f || curDryFader > 1e-3))
        if (!buf.hasRemaining() && eosTailFramesRemaining > 0 && hasEosAudio) {
            emitNextEosTailChunk()
            return super.getOutput()
        }
        return buf
    }

    override fun isEnded(): Boolean {
        val p = targetParams
        val loopStillAudible = outroLooper.isLoopActive && p.outroLoopActive && (p.dryFader > 1e-3f || curDryFader > 1e-3)
        return super.isEnded() && (eosTailFramesRemaining <= 0 || (!echoOut.isTailAudible && !loopStillAudible))
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        lr4.resetState()
        vocalPocket.resetState()
        svf.resetState()
        echoOut.resetState()
        outroLooper.resetState()
        vinylBrake.resetState()
        limiter.resetState()
        val p = targetParams
        curNormGain = p.normalizationGain.toDouble()
        curDryFader = p.dryFader.toDouble()
        if (p.dryFader <= 1e-4f) {
            snapNextBlockDryFaderToZero = false
        }
        curLowGain = p.lowGain.toDouble()
        curMidGain = p.midGain.toDouble()
        curHighGain = p.highGain.toDouble()
        curVocalPocketDb = p.midVocalPocketDb.toDouble()
        curSvfCutoffLog = ln(p.svfCutoffHz.toDouble().coerceIn(20.0, sampleRate * 0.45))
        curEchoSend = p.echoSendGain.toDouble()
        curEchoWet = p.echoWetReturnGain.toDouble()
        lr4Engaged = p.mode == Mode.AUTO_DJ_FULL
        lr4SweepPos = if (lr4Engaged) 1.0 else 0.0
        if (lr4Engaged) {
            lr4.updateCutoffs(LinkwitzRiley3Band.DEFAULT_LOW_CROSSOVER_HZ, LinkwitzRiley3Band.DEFAULT_HIGH_CROSSOVER_HZ, force = true)
        }
        subBlockCounter = 0
        eosTailFramesRemaining = 0
        lastSvfMode = CytomicSvf.Mode.BYPASS
        bus.clearDeckStats(deckIndex)
    }

    override fun onReset() {
        lr4.resetState()
        vocalPocket.resetState()
        svf.resetState()
        echoOut.resetState()
        outroLooper.resetState()
        vinylBrake.resetState()
        limiter.resetState()
        targetParams = Params.DRY
        snapNextBlockDryFaderToZero = false
        curNormGain = 1.0
        curDryFader = 1.0
        curLowGain = 1.0
        curMidGain = 1.0
        curHighGain = 1.0
        curVocalPocketDb = 0.0
        curEchoSend = 0.0
        curEchoWet = 0.0
        lr4Engaged = false
        lr4SweepPos = 0.0
        eosTailFramesRemaining = 0
        lastSvfMode = CytomicSvf.Mode.BYPASS
        bus.clearDeckStats(deckIndex)
    }

    private fun canFastBypass(p: Params): Boolean {
        if (p.mode != Mode.BYPASS_DRY) return false
        if (lr4Engaged || echoOut.isTailAudible || outroLooper.isLoopActive || vinylBrake.isActive) return false
        if (p.outroLoopActive || p.vinylBrakeProgress > 1e-4f) return false
        return abs(curNormGain - 1.0) < SETTLE_EPS &&
            abs(curDryFader - 1.0) < SETTLE_EPS &&
            abs(p.normalizationGain - 1f) < SETTLE_EPS &&
            abs(p.dryFader - 1f) < SETTLE_EPS
    }

    private fun processPlainCrossfadeBlock(
        input: ByteBuffer,
        output: ByteBuffer,
        frameCount: Int,
        p: Params,
    ) {
        val smooth = gainSmoothCoeff
        val targetNorm = p.normalizationGain.toDouble().coerceIn(0.25, 1.5)
        val targetFader = p.dryFader.toDouble().coerceIn(0.0, 1.5)
        val stereo = channelCount == 2

        for (i in 0 until frameCount) {
            curNormGain += (targetNorm - curNormGain) * smooth
            curDryFader += (targetFader - curDryFader) * smooth

            if (subBlockCounter == 0) {
                val myRms = limiter.measuredRmsLinear
                val myPrePeak = limiter.measuredPrePeakLinear
                bus.publishDeckStats(deckIndex, myRms, 0f, SUB_BLOCK_FRAMES.toLong(), myPrePeak)
                limiter.updateBusMakeup(
                    compensationActive = bus.compensationActive,
                    compensationStrength = bus.compensationStrength.toDouble(),
                    myRms = myRms.toDouble(),
                    partnerRms = bus.getPartnerRms(deckIndex).toDouble(),
                    targetBusRms = bus.getTargetBusRms().toDouble(),
                    myPrePeak = myPrePeak.toDouble(),
                    partnerPrePeak = bus.getPartnerPeak(deckIndex).toDouble(),
                )
            }
            subBlockCounter = (subBlockCounter + 1) and SUB_BLOCK_MASK

            val inL = input.short.toDouble() * INV_PCM16
            val inR = if (stereo) input.short.toDouble() * INV_PCM16 else inL

            limiter.processStereoFrame(inL, inR, curNormGain * curDryFader)
            output.putShort(floatToPcm16(limiter.outL))
            if (stereo) {
                output.putShort(floatToPcm16(limiter.outR))
            }
        }
    }

    private fun processFullAutoDjBlock(
        input: ByteBuffer,
        output: ByteBuffer,
        frameCount: Int,
        p: Params,
    ) {
        val smooth = gainSmoothCoeff
        val targetNorm = p.normalizationGain.toDouble().coerceIn(0.25, 1.5)
        val targetDry = p.dryFader.toDouble().coerceIn(0.0, 1.5)
        val targetLow = if (p.mode == Mode.AUTO_DJ_FULL) p.lowGain.toDouble().coerceIn(0.0, 1.5) else 1.0
        val targetMid = if (p.mode == Mode.AUTO_DJ_FULL) p.midGain.toDouble().coerceIn(0.0, 1.5) else 1.0
        val targetHigh = if (p.mode == Mode.AUTO_DJ_FULL) p.highGain.toDouble().coerceIn(0.0, 1.5) else 1.0
        val targetPocket = if (p.mode == Mode.AUTO_DJ_FULL) p.midVocalPocketDb.toDouble() else 0.0
        val targetEchoSend = if (p.mode == Mode.AUTO_DJ_FULL) p.echoSendGain.toDouble().coerceIn(0.0, 1.0) else 0.0
        val targetEchoWet = if (p.mode == Mode.AUTO_DJ_FULL) p.echoWetReturnGain.toDouble().coerceIn(0.0, 1.2) else 0.0
        val targetSvfLog = ln(p.svfCutoffHz.toDouble().coerceIn(20.0, sampleRate * 0.45))
        val wantLoop = p.mode == Mode.AUTO_DJ_FULL && p.outroLoopActive
        val loopMs = p.outroLoopLengthMs.toDouble()
        val brakeProgress = if (p.mode == Mode.AUTO_DJ_FULL) p.vinylBrakeProgress.toDouble().coerceIn(0.0, 1.0) else 0.0
        val stereo = channelCount == 2

        echoOut.setDelayMs(p.echoDelayMs.toDouble())

        for (i in 0 until frameCount) {
            curNormGain += (targetNorm - curNormGain) * smooth
            curDryFader += (targetDry - curDryFader) * smooth
            curLowGain += (targetLow - curLowGain) * smooth
            curMidGain += (targetMid - curMidGain) * smooth
            curHighGain += (targetHigh - curHighGain) * smooth
            curVocalPocketDb += (targetPocket - curVocalPocketDb) * smooth
            curSvfCutoffLog += (targetSvfLog - curSvfCutoffLog) * smooth
            curEchoSend += (targetEchoSend - curEchoSend) * smooth
            curEchoWet += (targetEchoWet - curEchoWet) * smooth

            if (subBlockCounter == 0) {
                updateSubBlockFilters(p)
            }
            subBlockCounter = (subBlockCounter + 1) and SUB_BLOCK_MASK

            val inL = (input.short.toDouble() * INV_PCM16) * curNormGain
            val inR = if (stereo) (input.short.toDouble() * INV_PCM16) * curNormGain else inL

            // Stage 1b: Optional beat-synced outro loop capture/repeat (pre-EQ/SVF/Echo).
            outroLooper.processStereoFrame(inL, inR, wantLoop, loopMs)

            // Stage 1c: Optional turntable / tape-stop brake (pre-SVF/Echo so echo catches brake tail).
            vinylBrake.processStereoFrame(outroLooper.outL, outroLooper.outR, brakeProgress)

            // Stage 2 & 3: Phase-coherent LR4 3-band split & positive-polarity sum
            lr4.processStereoFrame(vinylBrake.outL, vinylBrake.outR, curLowGain, curMidGain, curHighGain)

            // Stage 4: Post-sum Mid/Side dynamic vocal pocket (with mono guard)
            vocalPocket.processStereoFrame(lr4.outL, lr4.outR)

            // Stage 5: Cytomic TPT SVF (HPF wash-in / LPF fade-out)
            svf.processStereoFrame(vocalPocket.outL, vocalPocket.outR)

            // Stage 6: Post-SVF / pre-dry-kill Beat-Synced Echo-Out
            echoOut.processStereoFrame(
                inL = svf.outL,
                inR = svf.outR,
                dryFader = curDryFader,
                sendGain = curEchoSend,
                feedback = p.echoFeedback.toDouble(),
                wetReturnGain = curEchoWet,
            )

            // Stage 7: Zero-Dip Bus Makeup + Soft-Knee Peak Limiter (-0.3 dBFS)
            limiter.processStereoFrame(echoOut.outL, echoOut.outR, externalGain = 1.0)

            output.putShort(floatToPcm16(limiter.outL))
            if (stereo) {
                output.putShort(floatToPcm16(limiter.outR))
            }
        }
    }

    private fun updateSubBlockFilters(p: Params) {
        // Advance zero-notch LR4 frequency sweep (entry 0 -> 1 or exit 1 -> 0 once band gains settled at 1.0)
        val gainsUnity =
            abs(curLowGain - 1.0) < 0.005 &&
                abs(curMidGain - 1.0) < 0.005 &&
                abs(curHighGain - 1.0) < 0.005
        if (p.mode == Mode.AUTO_DJ_FULL) {
            if (lr4SweepPos < 1.0) {
                lr4SweepPos = (lr4SweepPos + lr4SweepStepPerBlock).coerceAtMost(1.0)
                applyLr4SweepCutoffs(lr4SweepPos)
            }
        } else if (gainsUnity && abs(curVocalPocketDb) < 0.08 && !echoOut.isTailAudible) {
            if (lr4SweepPos > 0.0) {
                lr4SweepPos = (lr4SweepPos - lr4SweepStepPerBlock).coerceAtLeast(0.0)
                applyLr4SweepCutoffs(lr4SweepPos)
            }
            if (lr4SweepPos <= 0.0) {
                lr4Engaged = false
            }
        }

        // Cross-deck real-time vocal sidechain pocket deepening (up to -3.0 dB extra if partner sings)
        var effectivePocketDb = curVocalPocketDb
        if (p.yieldsToPartnerVocal && p.mode == Mode.AUTO_DJ_FULL) {
            val partnerVocal = bus.getPartnerVocalRms(deckIndex)
            if (partnerVocal > VOCAL_SIDECHAIN_THRESHOLD) {
                val extra = ((partnerVocal - VOCAL_SIDECHAIN_THRESHOLD) / 0.12f).coerceIn(0f, 1f) * -3.0
                effectivePocketDb += extra
            }
        }
        vocalPocket.updateGainDb(effectivePocketDb)

        val svfMode =
            if (p.mode != Mode.AUTO_DJ_FULL) {
                CytomicSvf.Mode.BYPASS
            } else {
                when (p.svfMode) {
                    Params.SVF_LOW_PASS -> CytomicSvf.Mode.LOW_PASS
                    Params.SVF_HIGH_PASS -> CytomicSvf.Mode.HIGH_PASS
                    else -> CytomicSvf.Mode.BYPASS
                }
            }
        // Snap cutoff to exact initial frequency when engaging SVF from BYPASS so HPF/LPF never
        // sweeps transiently from a stale 20 kHz idle cutoff.
        if (svfMode != CytomicSvf.Mode.BYPASS && lastSvfMode == CytomicSvf.Mode.BYPASS) {
            curSvfCutoffLog = ln(p.svfCutoffHz.toDouble().coerceIn(20.0, sampleRate * 0.45))
        }
        lastSvfMode = svfMode
        svf.update(svfMode, exp(curSvfCutoffLog), p.svfQ.toDouble())

        val myRms = limiter.measuredRmsLinear
        val myVocalRms = vocalPocket.measuredVocalRms
        val myPrePeak = limiter.measuredPrePeakLinear
        bus.publishDeckStats(deckIndex, myRms, myVocalRms, SUB_BLOCK_FRAMES.toLong(), myPrePeak)
        limiter.updateBusMakeup(
            compensationActive = bus.compensationActive,
            compensationStrength = bus.compensationStrength.toDouble(),
            myRms = myRms.toDouble(),
            partnerRms = bus.getPartnerRms(deckIndex).toDouble(),
            targetBusRms = bus.getTargetBusRms().toDouble(),
            myPrePeak = myPrePeak.toDouble(),
            partnerPrePeak = bus.getPartnerPeak(deckIndex).toDouble(),
        )
    }

    private fun applyLr4SweepCutoffs(sweepPos: Double) {
        // Exponential frequency glide preserves constant octave speed with 1.000 dB flat sum at every step.
        val f1Lo = LinkwitzRiley3Band.MIN_BYPASS_F1_HZ
        val f1Hi = LinkwitzRiley3Band.DEFAULT_LOW_CROSSOVER_HZ
        val f2Lo = LinkwitzRiley3Band.DEFAULT_HIGH_CROSSOVER_HZ
        val f2Hi = lr4.maxSafeHighCutoffHz()

        val f1 = exp(ln(f1Lo) + (ln(f1Hi) - ln(f1Lo)) * sweepPos)
        val f2 = exp(ln(f2Hi) + (ln(f2Lo) - ln(f2Hi)) * sweepPos)
        lr4.updateCutoffs(f1, f2)
    }

    private fun emitNextEosTailChunk() {
        val p = targetParams
        val loopActiveNow = outroLooper.isLoopActive && p.outroLoopActive && (p.dryFader > 1e-3f || curDryFader > 1e-3)
        val frames = min(EOS_CHUNK_FRAMES, eosTailFramesRemaining)
        if (frames <= 0 || (!echoOut.isTailAudible && !loopActiveNow)) {
            eosTailFramesRemaining = 0
            bus.clearDeckStats(deckIndex)
            return
        }
        eosTailFramesRemaining -= frames
        val stereo = channelCount == 2
        val out = replaceOutputBuffer(frames * 2 * channelCount)
        if (loopActiveNow) {
            // Continue driving full DSP choreography over the looping outro past track EOF.
            val smooth = gainSmoothCoeff
            val targetDry = p.dryFader.toDouble().coerceIn(0.0, 1.5)
            val targetLow = p.lowGain.toDouble().coerceIn(0.0, 1.5)
            val targetMid = p.midGain.toDouble().coerceIn(0.0, 1.5)
            val targetHigh = p.highGain.toDouble().coerceIn(0.0, 1.5)
            val targetPocket = p.midVocalPocketDb.toDouble()
            val targetEchoSend = p.echoSendGain.toDouble().coerceIn(0.0, 1.0)
            val targetEchoWet = p.echoWetReturnGain.toDouble().coerceIn(0.0, 1.2)
            val targetSvfLog = ln(p.svfCutoffHz.toDouble().coerceIn(20.0, sampleRate * 0.45))
            val brakeProgress = p.vinylBrakeProgress.toDouble().coerceIn(0.0, 1.0)
            echoOut.setDelayMs(p.echoDelayMs.toDouble())
            for (i in 0 until frames) {
                curDryFader += (targetDry - curDryFader) * smooth
                curLowGain += (targetLow - curLowGain) * smooth
                curMidGain += (targetMid - curMidGain) * smooth
                curHighGain += (targetHigh - curHighGain) * smooth
                curVocalPocketDb += (targetPocket - curVocalPocketDb) * smooth
                curSvfCutoffLog += (targetSvfLog - curSvfCutoffLog) * smooth
                curEchoSend += (targetEchoSend - curEchoSend) * smooth
                curEchoWet += (targetEchoWet - curEchoWet) * smooth
                if (subBlockCounter == 0) {
                    updateSubBlockFilters(p)
                }
                subBlockCounter = (subBlockCounter + 1) and SUB_BLOCK_MASK
                outroLooper.processEosFrame()
                vinylBrake.processStereoFrame(outroLooper.outL, outroLooper.outR, brakeProgress)
                lr4.processStereoFrame(vinylBrake.outL, vinylBrake.outR, curLowGain, curMidGain, curHighGain)
                vocalPocket.processStereoFrame(lr4.outL, lr4.outR)
                svf.processStereoFrame(vocalPocket.outL, vocalPocket.outR)
                echoOut.processStereoFrame(
                    inL = svf.outL,
                    inR = svf.outR,
                    dryFader = curDryFader,
                    sendGain = curEchoSend,
                    feedback = p.echoFeedback.toDouble(),
                    wetReturnGain = curEchoWet,
                )
                limiter.processStereoFrame(echoOut.outL, echoOut.outR, externalGain = 1.0)
                out.putShort(floatToPcm16(limiter.outL))
                if (stereo) {
                    out.putShort(floatToPcm16(limiter.outR))
                }
            }
        } else {
            val smooth = gainSmoothCoeff
            val targetEchoWet =
                if (p.mode == Mode.AUTO_DJ_FULL) {
                    p.echoWetReturnGain.toDouble().coerceIn(0.0, 1.2)
                } else {
                    curEchoWet.coerceIn(0.0, 1.2)
                }
            for (i in 0 until frames) {
                curEchoWet += (targetEchoWet - curEchoWet) * smooth
                if (subBlockCounter == 0) {
                    val myRms = limiter.measuredRmsLinear
                    val myPrePeak = limiter.measuredPrePeakLinear
                    bus.publishDeckStats(deckIndex, myRms, 0f, SUB_BLOCK_FRAMES.toLong(), myPrePeak)
                    limiter.updateBusMakeup(
                        compensationActive = bus.compensationActive,
                        compensationStrength = bus.compensationStrength.toDouble(),
                        myRms = myRms.toDouble(),
                        partnerRms = bus.getPartnerRms(deckIndex).toDouble(),
                        targetBusRms = bus.getTargetBusRms().toDouble(),
                        myPrePeak = myPrePeak.toDouble(),
                        partnerPrePeak = bus.getPartnerPeak(deckIndex).toDouble(),
                    )
                }
                subBlockCounter = (subBlockCounter + 1) and SUB_BLOCK_MASK
                echoOut.processStereoFrame(
                    inL = 0.0,
                    inR = 0.0,
                    dryFader = 0.0,
                    sendGain = 0.0,
                    feedback = p.echoFeedback.toDouble(),
                    wetReturnGain = curEchoWet,
                )
                limiter.processStereoFrame(echoOut.outL, echoOut.outR, externalGain = 1.0)
                out.putShort(floatToPcm16(limiter.outL))
                if (stereo) {
                    out.putShort(floatToPcm16(limiter.outR))
                }
            }
        }
        if (eosTailFramesRemaining <= 0 || (!echoOut.isTailAudible && !loopActiveNow)) {
            bus.clearDeckStats(deckIndex)
        }
        out.flip()
    }

    private fun floatToPcm16(sample: Double): Short {
        val scaled = (sample * 32767.0).coerceIn(-32768.0, 32767.0)
        return scaled.toInt().toShort()
    }

    companion object {
        private const val SUB_BLOCK_FRAMES = 64
        private const val SUB_BLOCK_MASK = SUB_BLOCK_FRAMES - 1
        private const val INV_PCM16 = 1.0 / 32768.0
        private const val SETTLE_EPS = 1e-4
        private const val VOCAL_SIDECHAIN_THRESHOLD = 0.045f
        private const val MAX_EOS_ECHO_TAIL_SEC = 2.8
        private const val MAX_EOS_LOOP_TAIL_SEC = 8.0
        private const val EOS_CHUNK_FRAMES = 512
    }
}
