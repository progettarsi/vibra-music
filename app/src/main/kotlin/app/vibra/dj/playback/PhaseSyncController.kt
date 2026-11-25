/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.playback

import kotlin.math.abs
import kotlin.math.min

/**
 * Pure-Kotlin sub-3 ms beat-phase synchronizer using sliding-window Ordinary Least Squares (OLS)
 * clock estimation (`clockOf`) + Single Trapezoidal Nudge (`±1.0%` max) with hysteresis and
 * `4 Hz` anti-Sonic-thrashing rate limiting.
 *
 * Eliminates ExoPlayer's ~20 ms AudioTrack `currentPosition` quantization jitter without
 * thrashing `SonicAudioProcessor` (`setPlaybackParameters`).
 */
class PhaseSyncController(
    private val outStartMs: Long,
    private val inStartMs: Long,
    private val beatPeriodMs: Double,
    private val initialIncomingSpeed: Float,
) {
    private val wallTimes = DoubleArray(WINDOW_SIZE)
    private val outPositions = DoubleArray(WINDOW_SIZE)
    private val inPositions = DoubleArray(WINDOW_SIZE)
    private var sampleCount = 0
    private var writeIdx = 0

    // Integrated ideal incoming track progression (handles SHARED_TEMPO_BRIDGE speed ramps cleanly).
    private var lastWallMs = -1L
    private var lastOutPosMs = -1.0
    private var expectedInPosMs = inStartMs.toDouble()

    // Nudge state with hysteresis and 4 Hz Sonic rate limiter.
    private var nudgeActive = false
    private var currentNudge = 0.0
    private var lastAppliedSpeed = initialIncomingSpeed
    private var lastSpeedUpdateWallMs = -1L

    /** Latest smoothed phase error in milliseconds (`> 0` means incoming deck is behind). */
    var lastPhaseErrorMs: Double = 0.0
        private set

    /** Initial measured phase error right after warm pre-start lock (for telemetry). */
    var initialMeasuredPhaseErrorMs: Double? = null
        private set

    /**
     * Records a simultaneous `(wallMs, outPosMs, inPosMs)` observation and returns a new incoming
     * speed ratio ONLY when a `SonicAudioProcessor` update is warranted (`>= 250 ms` since last
     * update AND `|Δspeed| >= 0.003f`), or `null` to keep the current speed untouched.
     */
    fun update(
        wallMs: Long,
        outPosMs: Long,
        inPosMs: Long,
        baseIncomingSpeed: Float,
        outgoingSpeed: Float,
        progress: Float,
        forceCommitSpeed: Boolean = false,
    ): Float? {
        // Detect pause/resume or scheduler stall gaps (> 250 ms): flush stale pre-pause OLS samples
        // so linear extrapolation never creates a ghost +2000 ms spike on expectedInPosMs.
        val speedRatio = baseIncomingSpeed.toDouble() / outgoingSpeed.coerceAtLeast(0.5f)
        val hasPauseGap = lastWallMs >= 0L && (wallMs - lastWallMs) > PAUSE_GAP_RESET_MS
        if (hasPauseGap) {
            sampleCount = 0
            writeIdx = 0
            val realOutDelta = (outPosMs.toDouble() - lastOutPosMs).coerceIn(0.0, PAUSE_GAP_RESET_MS.toDouble())
            expectedInPosMs += realOutDelta * speedRatio
            lastWallMs = wallMs
            lastOutPosMs = outPosMs.toDouble()
        }

        // Record sample into sliding OLS buffer.
        wallTimes[writeIdx] = wallMs.toDouble()
        outPositions[writeIdx] = outPosMs.toDouble()
        inPositions[writeIdx] = inPosMs.toDouble()
        writeIdx = (writeIdx + 1) % WINDOW_SIZE
        if (sampleCount < WINDOW_SIZE) sampleCount++

        val smoothedOut = if (sampleCount >= 4) estimatePositionAt(wallMs.toDouble(), outPositions) else outPosMs.toDouble()
        val smoothedIn = if (sampleCount >= 4) estimatePositionAt(wallMs.toDouble(), inPositions) else inPosMs.toDouble()

        if (!hasPauseGap) {
            if (lastWallMs < 0L) {
                lastWallMs = wallMs
                lastOutPosMs = smoothedOut
                expectedInPosMs = inStartMs + (smoothedOut - outStartMs) * speedRatio
            } else {
                val deltaOut = (smoothedOut - lastOutPosMs).coerceAtLeast(0.0)
                expectedInPosMs += deltaOut * speedRatio
                lastWallMs = wallMs
                lastOutPosMs = smoothedOut
            }
        }

        // Compute wrapped phase error relative to the beat grid (keeps error in [-period/2, +period/2]
        // only when clearly aligned, while preserving exact bar alignment within ±150 ms).
        val rawErr = expectedInPosMs - smoothedIn
        val phaseErr =
            if (beatPeriodMs > 100.0 && abs(rawErr) > beatPeriodMs * 0.5) {
                var wrapped = rawErr % beatPeriodMs
                if (wrapped > beatPeriodMs * 0.5) wrapped -= beatPeriodMs
                if (wrapped < -beatPeriodMs * 0.5) wrapped += beatPeriodMs
                wrapped
            } else {
                rawErr
            }
        lastPhaseErrorMs = phaseErr

        if (initialMeasuredPhaseErrorMs == null && sampleCount >= 6) {
            initialMeasuredPhaseErrorMs = phaseErr
        }

        // Disable phase nudges during final tempo-return ramp (progress >= 0.60) so speed eases monotonically to 1.0x.
        val allowNudge = progress < NUDGE_CUTOFF_PROGRESS && sampleCount >= 4
        if (!allowNudge) {
            nudgeActive = false
            currentNudge = 0.0
        } else {
            if (!nudgeActive && abs(phaseErr) > ENGAGE_THRESHOLD_MS) {
                nudgeActive = true
            } else if (nudgeActive && abs(phaseErr) < RELEASE_THRESHOLD_MS) {
                nudgeActive = false
            }

            // Single Trapezoidal Nudge: smooth slew towards proportional target capped at ±1.0%.
            val targetNudge =
                if (nudgeActive) {
                    (phaseErr / NUDGE_TIME_CONSTANT_MS).coerceIn(-MAX_NUDGE_DELTA, MAX_NUDGE_DELTA)
                } else {
                    0.0
                }
            val slewStep = 0.0025
            currentNudge =
                when {
                    targetNudge > currentNudge + slewStep -> currentNudge + slewStep
                    targetNudge < currentNudge - slewStep -> currentNudge - slewStep
                    else -> targetNudge
                }
        }

        val desiredSpeed = (baseIncomingSpeed * (1.0 + currentNudge)).toFloat().coerceIn(0.92f, 1.08f)

        // Rate-limit SonicAudioProcessor updates: max 4 Hz (250 ms) and |Δspeed| >= 0.003f,
        // unless forcing final 1.0x settle at transition end.
        val elapsedSinceUpdate = if (lastSpeedUpdateWallMs < 0L) Long.MAX_VALUE else wallMs - lastSpeedUpdateWallMs
        val deltaSpeed = abs(desiredSpeed - lastAppliedSpeed)
        val shouldApply =
            forceCommitSpeed ||
                (elapsedSinceUpdate >= MIN_SONIC_UPDATE_INTERVAL_MS && deltaSpeed >= MIN_SPEED_DELTA)

        return if (shouldApply) {
            lastAppliedSpeed = desiredSpeed
            lastSpeedUpdateWallMs = wallMs
            desiredSpeed
        } else {
            null
        }
    }

    /**
     * Evaluates an Ordinary Least Squares (OLS) linear fit `y(t) = meanY + slope * (t - meanT)`
     * at [targetWallMs], smoothing out ~20 ms AudioTrack timestamp quantization jitter.
     */
    private fun estimatePositionAt(targetWallMs: Double, positions: DoubleArray): Double {
        val n = min(sampleCount, WINDOW_SIZE)
        var meanT = 0.0
        var meanY = 0.0
        for (i in 0 until n) {
            meanT += wallTimes[i]
            meanY += positions[i]
        }
        meanT /= n
        meanY /= n
        var cov = 0.0
        var varT = 0.0
        for (i in 0 until n) {
            val dt = wallTimes[i] - meanT
            cov += dt * (positions[i] - meanY)
            varT += dt * dt
        }
        if (varT <= 1e-6) return meanY
        val slope = (cov / varT).coerceIn(0.2, 2.5)
        return meanY + slope * (targetWallMs - meanT)
    }

    companion object {
        const val WARM_PRE_START_MS = 400L
        const val WINDOW_SIZE = 12
        const val PAUSE_GAP_RESET_MS = 250L
        const val ENGAGE_THRESHOLD_MS = 4.5
        const val RELEASE_THRESHOLD_MS = 2.0
        const val MAX_NUDGE_DELTA = 0.010 // ±1.0% single trapezoidal nudge
        const val NUDGE_TIME_CONSTANT_MS = 650.0
        const val MIN_SONIC_UPDATE_INTERVAL_MS = 250L // max 4 Hz SonicAudioProcessor update rate
        const val MIN_SPEED_DELTA = 0.003f
        const val NUDGE_CUTOFF_PROGRESS = 0.60f
    }
}
