/*
 * Vibra (2026) — GPL-3.0.
 */

package app.vibra.ui.player

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

class PlaybackProgressTest {
    @Test
    fun fraction_isPositionOverDuration() {
        assertEquals(0.25f, PlaybackProgress(positionMs = 30_000, durationMs = 120_000).fraction, 1e-6f)
    }

    @Test
    fun fraction_isZeroWhenDurationUnknown() {
        assertEquals(0f, PlaybackProgress(positionMs = 5_000, durationMs = 0).fraction, 0f)
    }

    @Test
    fun fraction_isClampedWhenPositionOvershoots() {
        assertEquals(1f, PlaybackProgress(positionMs = 200_000, durationMs = 120_000).fraction, 0f)
    }

    @Test
    fun updateOptimistic_updatesPositionImmediatelyAndClampsToDuration() {
        val player = fakePlayer(positionMs = 10_000L, durationMs = 100_000L)
        val state = PlaybackPositionState(player)
        assertEquals(10_000L, state.progress.positionMs)

        state.updateOptimistic(65_000L)
        assertEquals(65_000L, state.progress.positionMs)
        assertEquals(0.65f, state.progress.fraction, 1e-6f)

        state.updateOptimistic(250_000L)
        assertEquals(100_000L, state.progress.positionMs)

        state.updateOptimistic(-5_000L)
        assertEquals(0L, state.progress.positionMs)
    }

    @Test
    fun resample_preservesLastProgressWhenPlayerReleased() {
        var player: Player? = fakePlayer(positionMs = 42_000L, durationMs = 120_000L)
        val state = PlaybackPositionState { player }
        assertEquals(42_000L, state.progress.positionMs)
        assertEquals(120_000L, state.progress.durationMs)

        player = null
        state.resample()
        assertEquals(42_000L, state.progress.positionMs)
        assertEquals(120_000L, state.progress.durationMs)
    }

    private fun fakePlayer(
        positionMs: Long,
        durationMs: Long,
    ): Player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            when (method.name) {
                "getCurrentPosition" -> positionMs
                "getDuration" -> durationMs
                else -> null
            }
        } as Player
}
