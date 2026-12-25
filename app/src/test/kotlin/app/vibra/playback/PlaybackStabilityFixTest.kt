/*
 * Vibra (2026) — regression tests for playback interruption fixes:
 * AudioFocus ducking/nested transient loss, selective Media3 retry policy,
 * ChunkedDataSource premature-EOF resume, stable network identity, and
 * mid-track recovery budget reset after stable playback.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import android.media.AudioManager
import android.net.Uri
import android.net.testUri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import moe.rukamori.archivetune.playback.AudioFocusCommand
import moe.rukamori.archivetune.playback.AudioFocusStateMachine
import moe.rukamori.archivetune.playback.ChunkedDataSource
import moe.rukamori.archivetune.playback.stream.stableNetworkIdentity
import moe.rukamori.archivetune.utils.YTPlayerUtils
import moe.rukamori.archivetune.utils.potoken.BotGuardCooldownException
import moe.rukamori.archivetune.utils.potoken.BrokenWebViewException
import moe.rukamori.archivetune.utils.potoken.PoTokenException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.net.SocketTimeoutException

class PlaybackStabilityFixTest {
    private fun dummyUri(): Uri = testUri()
    @Test
    fun audioFocusDuckingLowersVolumeWithoutPausingAndRestoresOnGain() {
        val sm = AudioFocusStateMachine(duckVolumeFactor = 0.2f)
        assertTrue(sm.onFocusRequestResult(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, currentlyPlayWhenReady = true))

        val duck = sm.onFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, currentlyPlayWhenReady = true)
        assertEquals(AudioFocusCommand.NONE, duck.command)
        assertEquals(0.2f, duck.volumeFactor, 1e-4f)
        assertTrue(sm.hasAudioFocus)
        assertTrue(sm.isDucked)

        val gain = sm.onFocusChange(AudioManager.AUDIOFOCUS_GAIN, currentlyPlayWhenReady = true)
        assertEquals(AudioFocusCommand.NONE, gain.command)
        assertEquals(1f, gain.volumeFactor, 1e-4f)
        assertFalse(sm.isDucked)
    }

    @Test
    fun audioFocusNestedTransientLossesPreserveResumeIntent() {
        val sm = AudioFocusStateMachine(duckVolumeFactor = 0.2f)
        sm.onFocusRequestResult(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, currentlyPlayWhenReady = true)

        // First transient loss while playing pauses and latches resume intent.
        val first = sm.onFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, currentlyPlayWhenReady = true)
        assertEquals(AudioFocusCommand.PAUSE, first.command)
        assertTrue(sm.wasPlayingBeforeFocusLoss)

        // Second transient loss arrives while already paused -> must NOT wipe resume intent.
        val second = sm.onFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, currentlyPlayWhenReady = false)
        assertEquals(AudioFocusCommand.NONE, second.command)
        assertTrue(sm.wasPlayingBeforeFocusLoss)

        val gain = sm.onFocusChange(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, currentlyPlayWhenReady = false)
        assertEquals(AudioFocusCommand.PLAY, gain.command)
        assertEquals(1f, gain.volumeFactor, 1e-4f)
        assertFalse(sm.wasPlayingBeforeFocusLoss)
    }

    @Test
    fun audioFocusDelayedRequestResumesWhenGainArrivesUnlessUserPaused() {
        val sm = AudioFocusStateMachine()
        assertFalse(sm.onFocusRequestResult(AudioManager.AUDIOFOCUS_REQUEST_DELAYED, currentlyPlayWhenReady = true))
        assertTrue(sm.wasPlayingBeforeFocusLoss)

        val gain = sm.onFocusChange(AudioManager.AUDIOFOCUS_GAIN, currentlyPlayWhenReady = false)
        assertEquals(AudioFocusCommand.PLAY, gain.command)

        // User manual pause cancels auto-resume.
        sm.onFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, currentlyPlayWhenReady = true)
        sm.onUserPause()
        val gainAfterManualPause = sm.onFocusChange(AudioManager.AUDIOFOCUS_GAIN, currentlyPlayWhenReady = false)
        assertEquals(AudioFocusCommand.NONE, gainAfterManualPause.command)
    }

    @Test
    fun audioFocusPermanentLossDoesNotAutoResume() {
        val sm = AudioFocusStateMachine()
        sm.onFocusRequestResult(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, currentlyPlayWhenReady = true)

        val loss = sm.onFocusChange(AudioManager.AUDIOFOCUS_LOSS, currentlyPlayWhenReady = true)
        assertEquals(AudioFocusCommand.ABANDON_AND_PAUSE, loss.command)
        assertFalse(sm.wasPlayingBeforeFocusLoss)

        val gain = sm.onFocusChange(AudioManager.AUDIOFOCUS_GAIN, currentlyPlayWhenReady = false)
        assertEquals(AudioFocusCommand.NONE, gain.command)
    }

    @Test
    fun audioFocusTransientPauseCallbackDoesNotClearResumeIntent() {
        val sm = AudioFocusStateMachine()
        assertTrue(sm.onFocusRequestResult(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, currentlyPlayWhenReady = true))

        // External app (e.g. WhatsApp voice recording) takes transient audio focus.
        val loss = sm.onFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, currentlyPlayWhenReady = true)
        assertEquals(AudioFocusCommand.PAUSE, loss.command)
        assertTrue(sm.wasPlayingBeforeFocusLoss)

        // MusicService pauses ExoPlayer programmatically, which triggers onPlayWhenReadyChanged(false, USER_REQUEST).
        sm.onProgrammaticPauseForFocus()
        assertFalse(sm.onUserRequestPauseCallback())
        assertTrue(sm.wasPlayingBeforeFocusLoss)

        // Focus returns after recording ends -> playback must resume automatically.
        val gain = sm.onFocusChange(AudioManager.AUDIOFOCUS_GAIN, currentlyPlayWhenReady = false)
        assertEquals(AudioFocusCommand.PLAY, gain.command)
        assertFalse(sm.wasPlayingBeforeFocusLoss)

        // A genuine user pause afterward is still recognized as a user pause.
        sm.onPlaybackResumed()
        assertTrue(sm.onUserRequestPauseCallback())
    }

    @Test
    fun audioFocusDelayedRequestPauseCallbackPreservesResumeIntent() {
        val sm = AudioFocusStateMachine()
        assertFalse(sm.onFocusRequestResult(AudioManager.AUDIOFOCUS_REQUEST_DELAYED, currentlyPlayWhenReady = true))
        assertTrue(sm.wasPlayingBeforeFocusLoss)

        // ensureAudioFocusForActivePlayback() pauses the player while waiting for delayed focus.
        sm.onProgrammaticPauseForFocus()
        assertFalse(sm.onUserRequestPauseCallback())
        assertTrue(sm.wasPlayingBeforeFocusLoss)

        val gain = sm.onFocusChange(AudioManager.AUDIOFOCUS_GAIN, currentlyPlayWhenReady = false)
        assertEquals(AudioFocusCommand.PLAY, gain.command)
    }

    @Test
    fun loadErrorPolicyRetriesTransientErrorsAndFailsFastOnStreamRejections() {
        assertEquals(250L, PlaybackLoadErrorPolicy.retryDelayMsFor(SocketTimeoutException("timeout"), 1))
        assertEquals(750L, PlaybackLoadErrorPolicy.retryDelayMsFor(EOFException("premature"), 2))
        assertEquals(1_500L, PlaybackLoadErrorPolicy.retryDelayMsFor(SocketTimeoutException("timeout"), 3))
        assertEquals(C.TIME_UNSET, PlaybackLoadErrorPolicy.retryDelayMsFor(SocketTimeoutException("timeout"), 4))

        val spec = DataSpec.Builder().setUri(dummyUri()).build()
        val http503 = HttpDataSource.InvalidResponseCodeException(503, "Unavailable", null, emptyMap(), spec, ByteArray(0))
        val http403 = HttpDataSource.InvalidResponseCodeException(403, "Forbidden", null, emptyMap(), spec, ByteArray(0))
        assertEquals(250L, PlaybackLoadErrorPolicy.retryDelayMsFor(http503, 1))
        assertEquals(C.TIME_UNSET, PlaybackLoadErrorPolicy.retryDelayMsFor(http403, 1))

        assertEquals(C.TIME_UNSET, PlaybackLoadErrorPolicy.retryDelayMsFor(Cache.CacheException("mismatch"), 1))
        assertEquals(C.TIME_UNSET, PlaybackLoadErrorPolicy.retryDelayMsFor(PlaybackSourcesExhausted(), 1))
        assertEquals(
            C.TIME_UNSET,
            PlaybackLoadErrorPolicy.retryDelayMsFor(
                YTPlayerUtils.LoginRequiredForPlaybackException("id", "url", "age"),
                1,
            ),
        )
        assertEquals(C.TIME_UNSET, PlaybackLoadErrorPolicy.retryDelayMsFor(BotGuardCooldownException(10_000L), 1))
        assertEquals(C.TIME_UNSET, PlaybackLoadErrorPolicy.retryDelayMsFor(PoTokenException("js error"), 1))
        assertEquals(C.TIME_UNSET, PlaybackLoadErrorPolicy.retryDelayMsFor(BrokenWebViewException("broken"), 1))
        assertEquals(C.TIME_UNSET, PlaybackLoadErrorPolicy.retryDelayMsFor(PublicStreamFailure(502), 1))
        assertEquals(C.TIME_UNSET, PlaybackLoadErrorPolicy.retryDelayMsFor(NativeStreamRejectedException(403), 1))
        assertEquals(
            C.TIME_UNSET,
            PlaybackLoadErrorPolicy.retryDelayMsFor(PlaybackStageTimeoutException(PlaybackStage.REFRESHED, 22_000L), 1),
        )
        val compoundTimeoutWithRejectedFallback =
            SocketTimeoutException("BotGuard timed out").apply {
                addSuppressed(NativeStreamRejectedException(403))
            }
        assertEquals(
            C.TIME_UNSET,
            PlaybackLoadErrorPolicy.retryDelayMsFor(compoundTimeoutWithRejectedFallback, 1),
        )
    }

    @Test
    fun chunkedDataSourceResumesTransparentlyOnPrematureEofMidChunk() {
        val payload = ByteArray(100) { it.toByte() }
        val flakyUpstream =
            object : DataSource {
                private var position = 0
                private var stopAt = 0
                private var openCount = 0

                override fun addTransferListener(transferListener: TransferListener) = Unit

                override fun open(dataSpec: DataSpec): Long {
                    openCount++
                    position = dataSpec.position.toInt()
                    val requestedEnd = (dataSpec.position + dataSpec.length).toInt().coerceAtMost(payload.size)
                    // First open simulates googlevideo closing connection early after 35 bytes.
                    stopAt = if (openCount == 1) minOf(position + 35, requestedEnd) else requestedEnd
                    return dataSpec.length
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (position >= stopAt) return C.RESULT_END_OF_INPUT
                    val count = minOf(length, stopAt - position)
                    System.arraycopy(payload, position, buffer, offset, count)
                    position += count
                    return count
                }

                override fun getUri(): Uri? = null

                override fun close() = Unit
            }

        val chunked = ChunkedDataSource(flakyUpstream, chunkLength = 80L)
        val spec = DataSpec.Builder().setUri(dummyUri()).setPosition(0L).setLength(100L).build()
        chunked.open(spec)
        val out = ByteArray(100)
        var total = 0
        while (total < out.size) {
            val n = chunked.read(out, total, out.size - total)
            assertTrue("Expected bytes, got $n at $total", n > 0)
            total += n
        }
        assertEquals(C.RESULT_END_OF_INPUT, chunked.read(ByteArray(8), 0, 8))
        chunked.close()
        assertArrayEquals(payload, out)
    }

    @Test
    fun chunkedDataSourceThrowsEofWhenZeroBytesDelivered() {
        val emptyUpstream =
            object : DataSource {
                override fun addTransferListener(transferListener: TransferListener) = Unit

                override fun open(dataSpec: DataSpec): Long = dataSpec.length

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = C.RESULT_END_OF_INPUT

                override fun getUri(): Uri? = null

                override fun close() = Unit
            }

        val chunked = ChunkedDataSource(emptyUpstream, chunkLength = 80L)
        chunked.open(DataSpec.Builder().setUri(dummyUri()).setPosition(0L).setLength(50L).build())
        assertThrows(EOFException::class.java) {
            chunked.read(ByteArray(16), 0, 16)
        }
        chunked.close()
    }

    @Test
    fun playbackAttemptControllerResetsStageAfterStablePlayback() {
        val controller = PlaybackAttemptController()
        val attempt = controller.begin("long-track")
        // Initial recovery reaches INVIDIOUS and then plays stably.
        assertNotNull(controller.advance(attempt.id, "long-track", signedIn = true, nowMs = 1_000L))
        assertNotNull(controller.advance(attempt.id, "long-track", signedIn = true, nowMs = 2_000L))
        val invidious = controller.advance(attempt.id, "long-track", signedIn = true, nowMs = 3_000L)
        assertEquals(PlaybackStage.INVIDIOUS, invidious?.stage)

        controller.ready(attempt.id, "long-track", nowMs = 5_000L)
        // After 20s of steady playback, a new mid-track drop starts cleanly from REFRESHED with a new deadline.
        val recovered = controller.advance(attempt.id, "long-track", signedIn = true, nowMs = 25_000L)
        assertNotNull(recovered)
        assertEquals(PlaybackStage.REFRESHED, recovered?.stage)
        assertEquals(25_000L + PlaybackAttemptController.RECOVERY_TIMEOUT_MS, recovered?.deadlineMs)
    }

    @Test
    fun stableNetworkIdentityIgnoresDnsOrderAndDetectsRealRouteChanges() {
        val a = stableNetworkIdentity(42L, "wlan0", null, listOf("8.8.8.8", "1.1.1.1"))
        val b = stableNetworkIdentity(42L, "wlan0", null, listOf("1.1.1.1", "8.8.8.8"))
        val c = stableNetworkIdentity(43L, "rmnet0", null, listOf("1.1.1.1", "8.8.8.8"))
        val d = stableNetworkIdentity(42L, "wlan0", "proxy:8080", listOf("1.1.1.1", "8.8.8.8"))
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertNotEquals(a, d)
    }
}
