/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Beat-synced stereo ping-pong filtered Echo-Out / Dub Wash-Out module.
 *
 * Routed **post-SVF and pre-dry-kill** (`out = filteredDry * dryFader + echoWet * tailGain`),
 * feeding upstream of [LoudnessCompensatorLimiter]. Because the delay feedback loop runs
 * independently of `dryFader`, closing the outgoing track's dry fader (or reaching `END_OF_STREAM`
 * on an abrupt track ending) lets warm, band-limited dub echoes dissolve organically over the
 * incoming track's Beat 1.
 *
 * Zero allocations during [processStereoFrame]; ring buffers are pre-sized once at [configure].
 */
internal class BeatSyncedEchoOut {
    private var sampleRate = 48_000
    private var bufSize = 1
    private var leftBuf = FloatArray(1)
    private var rightBuf = FloatArray(1)
    private var writePos = 0
    private var delayFrames = 18_000

    // One-pole HPF (280 Hz) + LPF (3.2 kHz) inside the feedback loop for warm dub decay
    private var hpAlpha = 0.96
    private var lpAlpha = 0.34
    private var hpInL = 0.0; private var hpOutL = 0.0; private var lpOutL = 0.0
    private var hpInR = 0.0; private var hpOutR = 0.0; private var lpOutR = 0.0

    private var holdFramesRemaining = 0

    var outL = 0.0
        private set
    var outR = 0.0
        private set

    val isTailAudible: Boolean
        get() = holdFramesRemaining > 0

    fun configure(sr: Int) {
        sampleRate = sr.coerceIn(8_000, 96_000)
        val needed = ((MAX_DELAY_MS / 1000.0) * sampleRate).roundToInt().coerceAtLeast(256) + 4
        if (leftBuf.size != needed) {
            bufSize = needed
            leftBuf = FloatArray(needed)
            rightBuf = FloatArray(needed)
        }
        val rcHp = 1.0 / (2.0 * PI * FEEDBACK_HPF_HZ)
        hpAlpha = rcHp / (rcHp + 1.0 / sampleRate.toDouble())
        lpAlpha = 1.0 - exp(-2.0 * PI * FEEDBACK_LPF_HZ / sampleRate.toDouble())
        setDelayMs(DEFAULT_DELAY_MS)
        resetState()
    }

    fun resetState() {
        leftBuf.fill(0f)
        rightBuf.fill(0f)
        writePos = 0
        hpInL = 0.0; hpOutL = 0.0; lpOutL = 0.0
        hpInR = 0.0; hpOutR = 0.0; lpOutR = 0.0
        holdFramesRemaining = 0
    }

    fun setDelayMs(delayMs: Double) {
        val clampedMs = delayMs.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)
        delayFrames = ((clampedMs / 1000.0) * sampleRate).roundToInt().coerceIn(64, bufSize - 2)
    }

    /**
     * Processes one stereo frame:
     * - [sendGain]: how much of `[inL, inR]` is injected into the echo loop (`0..1`).
     * - [feedback]: loop decay factor (`0..0.72`).
     * - [wetReturnGain]: output wet return level (`0..1`).
     * - [dryFader]: dry pass-through multiplier (`0..1`).
     */
    fun processStereoFrame(
        inL: Double,
        inR: Double,
        dryFader: Double,
        sendGain: Double,
        feedback: Double,
        wetReturnGain: Double,
    ) {
        val active = sendGain > 1e-4 || wetReturnGain > 1e-4 || holdFramesRemaining > 0
        if (!active) {
            outL = inL * dryFader
            outR = inR * dryFader
            return
        }

        var readPos = writePos - delayFrames
        if (readPos < 0) readPos += bufSize

        val delayedL = leftBuf[readPos].toDouble()
        val delayedR = rightBuf[readPos].toDouble()

        // Band-limit feedback (280 Hz HPF + 3.2 kHz LPF) and ping-pong cross-couple L <-> R
        val hpL = hpAlpha * (hpOutL + delayedL - hpInL)
        hpInL = delayedL; hpOutL = hpL
        lpOutL += (hpL - lpOutL) * lpAlpha

        val hpR = hpAlpha * (hpOutR + delayedR - hpInR)
        hpInR = delayedR; hpOutR = hpR
        lpOutR += (hpR - lpOutR) * lpAlpha

        val fb = feedback.coerceIn(0.0, MAX_FEEDBACK)
        val monoSend = 0.5 * (inL + inR) * sendGain
        // Ping-pong: initial tap enters Left, crosses to Right on subsequent echoes
        val nextL = (monoSend + lpOutR * fb).coerceIn(-2.0, 2.0)
        val nextR = (inR * sendGain * 0.35 + lpOutL * fb).coerceIn(-2.0, 2.0)

        leftBuf[writePos] = nextL.toFloat()
        rightBuf[writePos] = nextR.toFloat()
        writePos++
        if (writePos >= bufSize) writePos = 0

        // Exact integer hold counter guarantees isolated transient hits survive the full delay line.
        val writtenMag = maxOf(abs(nextL), abs(nextR))
        if (writtenMag > TAIL_SILENCE_THRESHOLD) {
            holdFramesRemaining = delayFrames + 1024
        } else if (holdFramesRemaining > 0) {
            holdFramesRemaining--
        }

        outL = inL * dryFader + delayedL * wetReturnGain
        outR = inR * dryFader + delayedR * wetReturnGain
    }

    companion object {
        const val DEFAULT_DELAY_MS = 375.0 // Dotted-8th at 120 BPM
        const val MIN_DELAY_MS = 120.0
        const val MAX_DELAY_MS = 650.0
        const val MAX_FEEDBACK = 0.70
        private const val FEEDBACK_HPF_HZ = 280.0
        private const val FEEDBACK_LPF_HZ = 3_200.0
        private const val TAIL_SILENCE_THRESHOLD = 0.0004 // ~ -68 dBFS
    }
}
