/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Authentic turntable / tape-stop deceleration effect for abrupt BPM or genre transitions.
 *
 * When `brakeProgress <= 0`, audio is recorded into a short circular buffer and passed through
 * bit-identically with negligible overhead. Once `brakeProgress` ramps `0 -> 1`, the fractional
 * read cursor decelerates quadratically (`speed = (1 - p)^2`) with linear interpolation and
 * natural tape-head high-frequency rolloff, landing cleanly at silence by `p = 1`.
 *
 * Zero allocations during [processStereoFrame]; ring buffer is pre-sized once in [configure].
 */
internal class VinylBrakeEffect {
    private var sampleRate = 48_000
    private var bufSize = 1
    private var leftBuf = FloatArray(1)
    private var rightBuf = FloatArray(1)
    private var writePos = 0

    private var engaged = false
    private var readPos = 0.0
    private var lpL = 0.0
    private var lpR = 0.0

    var outL = 0.0
        private set
    var outR = 0.0
        private set

    val isActive: Boolean
        get() = engaged

    fun configure(sr: Int) {
        sampleRate = sr.coerceIn(8_000, 96_000)
        val needed = (MAX_BUFFER_SEC * sampleRate).roundToInt().coerceAtLeast(1024) + 16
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
        engaged = false
        readPos = 0.0
        lpL = 0.0
        lpR = 0.0
        outL = 0.0
        outR = 0.0
    }

    /**
     * Processes one stereo frame with normalized [brakeProgress] in `0.0..1.0`.
     * `0.0` bypasses the effect; `0.0 -> 1.0` smoothly brakes the platter to a full stop.
     */
    fun processStereoFrame(
        inL: Double,
        inR: Double,
        brakeProgress: Double,
    ) {
        // Always record live input so engagement starts at the exact current sample with zero click.
        val currentWriteIdx = writePos
        leftBuf[currentWriteIdx] = inL.toFloat()
        rightBuf[currentWriteIdx] = inR.toFloat()
        writePos++
        if (writePos >= bufSize) writePos = 0

        if (brakeProgress <= ENGAGE_EPS) {
            engaged = false
            outL = inL
            outR = inR
            return
        }

        val p = brakeProgress.coerceIn(0.0, 1.0)
        // Quadratic platter slowdown: realistic turntable inertia curve (1.0 -> 0.0).
        val rem = 1.0 - p
        val speed = rem * rem
        if (!engaged) {
            engaged = true
            // Land directly on the just-written sample on the onset frame so readPos never
            // overtakes currentWriteIdx into the unwritten next ring-buffer slot.
            readPos = currentWriteIdx.toDouble()
            lpL = inL
            lpR = inR
        } else {
            readPos += speed
            if (readPos >= bufSize) readPos -= bufSize
        }

        // Guard against read cursor falling more than bufSize - 4 frames behind writePos.
        var lag = writePos.toDouble() - readPos
        if (lag < 0.0) lag += bufSize.toDouble()
        val maxLag = (bufSize - 4).toDouble()
        if (lag > maxLag) {
            readPos = writePos.toDouble() - maxLag
            if (readPos < 0.0) readPos += bufSize.toDouble()
        }

        val idx0 = floor(readPos).toInt().coerceIn(0, bufSize - 1)
        val idx1 = if (idx0 + 1 >= bufSize) 0 else idx0 + 1
        val frac = readPos - floor(readPos)

        val rawL = leftBuf[idx0].toDouble() * (1.0 - frac) + leftBuf[idx1].toDouble() * frac
        val rawR = rightBuf[idx0].toDouble() * (1.0 - frac) + rightBuf[idx1].toDouble() * frac

        // Natural tape/stylus high-frequency darkening as speed drops.
        val cutoffHz = (600.0 + 17_400.0 * speed).coerceIn(300.0, sampleRate * 0.45)
        val alpha = 1.0 - exp(-2.0 * PI * cutoffHz / sampleRate.toDouble())
        lpL += (rawL - lpL) * alpha
        lpR += (rawR - lpR) * alpha

        // Smooth quadratic silence landing over the final 25% so a stopped platter holds zero DC offset.
        val tailEnv =
            if (p > 0.75) {
                val t = ((1.0 - p) / 0.25).coerceIn(0.0, 1.0)
                t * t
            } else {
                1.0
            }
        outL = lpL * tailEnv
        outR = lpR * tailEnv
    }

    companion object {
        private const val MAX_BUFFER_SEC = 1.2
        private const val ENGAGE_EPS = 1e-4
    }
}
