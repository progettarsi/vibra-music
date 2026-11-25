/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.playback

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PhaseSyncControllerTest {
    @Test
    fun `converges 18 ms initial phase offset to under 3 ms despite 20 ms clock quantization without thrashing Sonic`() {
        val controller =
            PhaseSyncController(
                outStartMs = 100_000L,
                inStartMs = 2_000L,
                beatPeriodMs = 500.0,
                initialIncomingSpeed = 1.0f,
            )

        // Simulate realistic dual AudioTracks: deck B starts 18 ms behind deck A,
        // and both report positions quantized to 20 ms AudioTrack timestamp steps.
        var trueOutPos = 100_000.0
        var trueInPos = 2_000.0 - 18.0
        var appliedInSpeed = 1.0f
        var sonicUpdates = 0
        var lastUpdateWall = -1_000L

        val totalMs = 5_000L
        val tickMs = 32L
        var wall = 0L
        while (wall <= totalMs) {
            val quantOut = ((trueOutPos / 20.0).toLong() * 20L)
            val quantIn = ((trueInPos / 20.0).toLong() * 20L)
            val progress = (wall.toFloat() / 10_000f).coerceIn(0f, 1f)
            val nextSpeed =
                controller.update(
                    wallMs = wall,
                    outPosMs = quantOut,
                    inPosMs = quantIn,
                    baseIncomingSpeed = 1.0f,
                    outgoingSpeed = 1.0f,
                    progress = progress,
                )
            if (nextSpeed != null) {
                assertTrue(
                    "Sonic updates must respect 250 ms (<= 4 Hz) cooldown (delta=${wall - lastUpdateWall} ms)",
                    wall - lastUpdateWall >= PhaseSyncController.MIN_SONIC_UPDATE_INTERVAL_MS,
                )
                assertTrue(
                    "Speed delta must be >= 0.003f to avoid Sonic thrashing",
                    abs(nextSpeed - appliedInSpeed) >= PhaseSyncController.MIN_SPEED_DELTA - 1e-5f,
                )
                appliedInSpeed = nextSpeed
                lastUpdateWall = wall
                sonicUpdates++
            }
            trueOutPos += tickMs
            trueInPos += tickMs * appliedInSpeed
            wall += tickMs
        }

        val finalTrueErrorMs = abs((2_000.0 + (trueOutPos - 100_000.0)) - trueInPos)
        assertTrue("Expected convergence to < 3.0 ms, got $finalTrueErrorMs ms", finalTrueErrorMs < 3.0)
        assertTrue("Expected bounded Sonic updates (<= 12 over 5 s), got $sonicUpdates", sonicUpdates in 1..12)
    }

    @Test
    fun `ignores sub-deadband phase noise with zero Sonic updates`() {
        val controller =
            PhaseSyncController(
                outStartMs = 50_000L,
                inStartMs = 1_000L,
                beatPeriodMs = 480.0,
                initialIncomingSpeed = 1.02f,
            )

        var updates = 0
        for (step in 0..100) {
            val wall = step * 32L
            val outPos = 50_000L + wall
            // 2.0 ms steady error (inside 4.5 ms hysteresis deadband)
            val inPos = 1_000L + (wall * 1.02 - 2.0).toLong()
            val next =
                controller.update(
                    wallMs = wall,
                    outPosMs = outPos,
                    inPosMs = inPos,
                    baseIncomingSpeed = 1.02f,
                    outgoingSpeed = 1.0f,
                    progress = step / 300f,
                )
            if (next != null) updates++
        }
        assertTrue("Expected zero Sonic updates inside deadband, got $updates", updates == 0)
    }

    @Test
    fun `pause and resume gap flushes OLS buffer without ghost phase spike`() {
        val controller =
            PhaseSyncController(
                outStartMs = 100_000L,
                inStartMs = 2_000L,
                beatPeriodMs = 500.0,
                initialIncomingSpeed = 1.0f,
            )

        var wall = 0L
        var outPos = 100_000L
        var inPos = 2_000L
        // Play cleanly in sync for 640 ms
        repeat(20) {
            controller.update(wall, outPos, inPos, 1.0f, 1.0f, 0.10f)
            wall += 32L
            outPos += 32L
            inPos += 32L
        }

        // User pauses for 5 seconds: wall clock jumps +5000 ms while both deck positions freeze!
        wall += 5_000L
        repeat(15) {
            val next = controller.update(wall, outPos, inPos, 1.0f, 1.0f, 0.20f)
            assertTrue("Expected zero ghost nudge after pause/resume, got speed=$next", next == null)
            assertTrue(
                "Expected near-zero phase error after pause/resume, got ${controller.lastPhaseErrorMs} ms",
                abs(controller.lastPhaseErrorMs) < 3.0,
            )
            wall += 32L
            outPos += 32L
            inPos += 32L
        }
    }
}
