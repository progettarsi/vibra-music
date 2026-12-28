/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Click-free stereo beat-synced Outro Beat Looper / Beat-Repeat module.
 *
 * Continuously records normalized dry stereo audio into a pre-allocated ring buffer while idle.
 * When [processStereoFrame] receives `loopActive = true`, it freezes the most recent bar (or
 * half-bar) of length [loopLengthMs] and repeats it seamlessly with a 12 ms equal-power seam
 * crossfade against the pre-loop audio so wrap-arounds are phase-continuous and completely free
 * of clicks or pops.
 *
 * Zero allocations during [processStereoFrame]; all buffers are allocated once in [configure].
 */
internal class OutroBeatLooper {
    private var sampleRate = 48_000
    private var bufSize = 1
    private var leftBuf = FloatArray(1)
    private var rightBuf = FloatArray(1)
    private var writePos = 0
    private var recordedFrames = 0

    private var engaged = false
    private var loopStartPos = 0
    private var loopFrames = 0
    private var readOffset = 0
    private var seamFrames = 0
    private var engageBlendFrames = 0
    private var engageElapsed = 0

    var outL = 0.0
        private set
    var outR = 0.0
        private set

    val isLoopActive: Boolean
        get() = engaged

    fun configure(sr: Int) {
        sampleRate = sr.coerceIn(8_000, 96_000)
        // Reserve max loop length + seam margin so pre-loop seam audio is always available.
        val needed = ((MAX_LOOP_SEC + SEAM_SEC * 2.0) * sampleRate).roundToInt().coerceAtLeast(1024) + 16
        if (leftBuf.size != needed) {
            bufSize = needed
            leftBuf = FloatArray(needed)
            rightBuf = FloatArray(needed)
        }
        resetState()
    }

    fun resetState() {
        leftBuf.fill(0f)
        rightBuf.fill(0f)
        writePos = 0
        recordedFrames = 0
        engaged = false
        loopStartPos = 0
        loopFrames = 0
        readOffset = 0
        seamFrames = 0
        engageBlendFrames = 0
        engageElapsed = 0
        outL = 0.0
        outR = 0.0
    }

    /**
     * Processes one stereo frame. When [loopActive] is `false`, records `[inL, inR]` into the
     * rolling ring buffer and passes audio straight through. When `true`, locks and repeats the
     * last [loopLengthMs] milliseconds smoothly.
     */
    fun processStereoFrame(
        inL: Double,
        inR: Double,
        loopActive: Boolean,
        loopLengthMs: Double,
    ) {
        if (!loopActive) {
            engaged = false
            writeSample(inL, inR)
            outL = inL
            outR = inR
            return
        }

        if (!engaged) {
            val minFrames = (MIN_LOOP_SEC * sampleRate).roundToInt().coerceAtLeast(256)
            val desiredSeam = (SEAM_SEC * sampleRate).roundToInt().coerceAtLeast(32)
            val maxUsableLoop = (bufSize - desiredSeam - 4).coerceAtLeast(minFrames)
            val availableLoop = (recordedFrames - desiredSeam).coerceAtMost(maxUsableLoop)
            if (availableLoop < minFrames) {
                // Not enough audio captured yet; keep recording and pass through cleanly.
                writeSample(inL, inR)
                outL = inL
                outR = inR
                return
            }

            val requestedFrames =
                if (loopLengthMs > 0.0) {
                    ((loopLengthMs / 1000.0) * sampleRate).roundToInt()
                } else {
                    (DEFAULT_LOOP_SEC * sampleRate).roundToInt()
                }
            loopFrames = requestedFrames.coerceIn(minFrames, availableLoop)
            seamFrames = min(desiredSeam, loopFrames / 6).coerceAtLeast(16)
            loopStartPos = wrapIndex(writePos - loopFrames)
            readOffset = 0
            engageBlendFrames = seamFrames
            engageElapsed = 0
            engaged = true
        }

        val curIdx = wrapIndex(loopStartPos + readOffset)
        var sampleL = leftBuf[curIdx].toDouble()
        var sampleR = rightBuf[curIdx].toDouble()

        // Smooth equal-power seam crossfade at loop end into pre-loop audio (continues natively into loopStartPos + 0).
        val remainingInCycle = loopFrames - readOffset
        if (remainingInCycle <= seamFrames) {
            val t = (seamFrames - remainingInCycle + 1).toDouble() / (seamFrames + 1).toDouble()
            val angle = t * (PI * 0.5)
            val wCur = cos(angle)
            val wPre = sin(angle)
            val preIdx = wrapIndex(loopStartPos - remainingInCycle)
            sampleL = sampleL * wCur + leftBuf[preIdx].toDouble() * wPre
            sampleR = sampleR * wCur + rightBuf[preIdx].toDouble() * wPre
        }

        // Smooth initial handoff from live input into the first loop cycle so engagement has zero click.
        if (engageElapsed < engageBlendFrames) {
            val t = (engageElapsed + 1).toDouble() / (engageBlendFrames + 1).toDouble()
            val angle = t * (PI * 0.5)
            val wLive = cos(angle)
            val wLoop = sin(angle)
            sampleL = inL * wLive + sampleL * wLoop
            sampleR = inR * wLive + sampleR * wLoop
            engageElapsed++
        }

        readOffset++
        if (readOffset >= loopFrames) {
            readOffset = 0
        }

        outL = sampleL
        outR = sampleR
    }

    /**
     * Attempts to lock the last [loopLengthMs] of already-recorded audio right at `END_OF_STREAM`
     * if looping was requested just as the source track ended.
     */
    fun engageForEosIfReady(loopLengthMs: Double): Boolean {
        if (engaged) return true
        val minFrames = (MIN_LOOP_SEC * sampleRate).roundToInt().coerceAtLeast(256)
        val desiredSeam = (SEAM_SEC * sampleRate).roundToInt().coerceAtLeast(32)
        val maxUsableLoop = (bufSize - desiredSeam - 4).coerceAtLeast(minFrames)
        val availableLoop = (recordedFrames - desiredSeam).coerceAtMost(maxUsableLoop)
        if (availableLoop < minFrames) return false

        val requestedFrames =
            if (loopLengthMs > 0.0) {
                ((loopLengthMs / 1000.0) * sampleRate).roundToInt()
            } else {
                (DEFAULT_LOOP_SEC * sampleRate).roundToInt()
            }
        loopFrames = requestedFrames.coerceIn(minFrames, availableLoop)
        seamFrames = min(desiredSeam, loopFrames / 6).coerceAtLeast(16)
        loopStartPos = wrapIndex(writePos - loopFrames)
        readOffset = 0
        engageBlendFrames = 0
        engageElapsed = 0
        engaged = true
        return true
    }

    /** Emits the next stereo frame while draining past END_OF_STREAM (no new live input). */
    fun processEosFrame() {
        if (!engaged || loopFrames <= 0) {
            outL = 0.0
            outR = 0.0
            return
        }
        val curIdx = wrapIndex(loopStartPos + readOffset)
        var sampleL = leftBuf[curIdx].toDouble()
        var sampleR = rightBuf[curIdx].toDouble()

        val remainingInCycle = loopFrames - readOffset
        if (remainingInCycle <= seamFrames) {
            val t = (seamFrames - remainingInCycle + 1).toDouble() / (seamFrames + 1).toDouble()
            val angle = t * (PI * 0.5)
            val wCur = cos(angle)
            val wPre = sin(angle)
            val preIdx = wrapIndex(loopStartPos - remainingInCycle)
            sampleL = sampleL * wCur + leftBuf[preIdx].toDouble() * wPre
            sampleR = sampleR * wCur + rightBuf[preIdx].toDouble() * wPre
        }

        readOffset++
        if (readOffset >= loopFrames) {
            readOffset = 0
        }

        outL = sampleL
        outR = sampleR
    }

    private fun writeSample(l: Double, r: Double) {
        leftBuf[writePos] = l.toFloat()
        rightBuf[writePos] = r.toFloat()
        writePos++
        if (writePos >= bufSize) writePos = 0
        if (recordedFrames < bufSize) recordedFrames++
    }

    private fun wrapIndex(idx: Int): Int {
        var r = idx % bufSize
        if (r < 0) r += bufSize
        return r
    }

    companion object {
        const val MIN_LOOP_SEC = 0.35
        const val DEFAULT_LOOP_SEC = 2.0
        const val MAX_LOOP_SEC = 3.5
        private const val SEAM_SEC = 0.012
    }
}
