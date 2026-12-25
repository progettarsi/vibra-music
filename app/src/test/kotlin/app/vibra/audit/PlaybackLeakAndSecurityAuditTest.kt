/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.audit

import androidx.media3.common.util.UnstableApi
import app.vibra.dj.StreamingWindowExtractor
import app.vibra.playback.ActivePlaybackQualityState
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.db.entities.FormatEntity
import moe.rukamori.archivetune.playback.MediaNotificationDeleteIntentStore
import moe.rukamori.archivetune.playback.MusicService
import moe.rukamori.archivetune.playback.resolveLocalOrNativePlaybackQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Regression & guard tests for P2 playback/security audit fixes:
 * 1. Native MediaCodec release when configure() or start() fails in StreamingWindowExtractor.
 * 2. Media3 single-thread contract in MusicService.refreshActivePlaybackQualityAsync.
 * 3. Removal of arbitrary PendingIntent execution from exported MusicService.onStartCommand.
 */
@OptIn(UnstableApi::class)
class PlaybackLeakAndSecurityAuditTest {

    private fun locateMainSource(relativePath: String): File =
        listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
        ).firstOrNull { it.isFile } ?: error("Could not locate $relativePath")

    // ── Bug #1: MediaCodec leak on configure() / start() failure ──

    private class FakeCodec {
        var configured = false
        var started = false
        val releaseCalls = AtomicInteger(0)
    }

    @Test
    fun bug1_createFailureDoesNotCallReleaseAndReturnsNull() {
        val releases = AtomicInteger(0)
        var failure: Throwable? = null

        val result =
            StreamingWindowExtractor.createConfiguredCodec<FakeCodec>(
                create = { throw IllegalStateException("create failed") },
                configure = { error("must not run") },
                start = { error("must not run") },
                release = { releases.incrementAndGet() },
                onFailure = { failure = it },
            )

        assertNull(result)
        assertEquals(0, releases.get())
        assertEquals("create failed", failure?.message)
    }

    @Test
    fun bug1_configureFailureReleasesAllocatedCodecAndSkipsStart() {
        val codec = FakeCodec()
        var failure: Throwable? = null

        val result =
            StreamingWindowExtractor.createConfiguredCodec(
                create = { codec },
                configure = { throw IllegalArgumentException("bad csd") },
                start = { it.started = true },
                release = { it.releaseCalls.incrementAndGet() },
                onFailure = { failure = it },
            )

        assertNull(result)
        assertFalse("start() must not run after configure() fails", codec.started)
        assertEquals("codec must be released exactly once on configure() failure", 1, codec.releaseCalls.get())
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun bug1_startFailureReleasesAllocatedCodec() {
        val codec = FakeCodec()
        var failure: Throwable? = null

        val result =
            StreamingWindowExtractor.createConfiguredCodec(
                create = { codec },
                configure = { it.configured = true },
                start = { throw IllegalStateException("codec start failed") },
                release = { it.releaseCalls.incrementAndGet() },
                onFailure = { failure = it },
            )

        assertNull(result)
        assertTrue(codec.configured)
        assertEquals("codec must be released exactly once on start() failure", 1, codec.releaseCalls.get())
        assertTrue(failure is IllegalStateException)
    }

    @Test
    fun bug1_releaseFailureIsSwallowedAndOriginalFailureReported() {
        val codec = FakeCodec()
        var failure: Throwable? = null

        val result =
            StreamingWindowExtractor.createConfiguredCodec(
                create = { codec },
                configure = { throw IllegalArgumentException("configure boom") },
                start = { it.started = true },
                release = {
                    it.releaseCalls.incrementAndGet()
                    throw RuntimeException("release boom")
                },
                onFailure = { failure = it },
            )

        assertNull(result)
        assertEquals(1, codec.releaseCalls.get())
        assertEquals("configure boom", failure?.message)
    }

    @Test
    fun bug1_happyPathReturnsStartedCodecWithoutReleasing() {
        val codec = FakeCodec()
        var failure: Throwable? = null

        val result =
            StreamingWindowExtractor.createConfiguredCodec(
                create = { codec },
                configure = { it.configured = true },
                start = { it.started = true },
                release = { it.releaseCalls.incrementAndGet() },
                onFailure = { failure = it },
            )

        assertSame(codec, result)
        assertTrue(codec.configured)
        assertTrue(codec.started)
        assertEquals(0, codec.releaseCalls.get())
        assertNull(failure)
    }

    @Test
    fun bug1_guardStreamingWindowExtractorUsesCreateConfiguredCodec() {
        val source = locateMainSource("app/vibra/dj/StreamingWindowExtractor.kt").readText()
        val createIdx = source.indexOf("fun create(")
        assertTrue("CodecStreamSession.create not found", createIdx >= 0)
        val createBody = source.substring(createIdx, (createIdx + 1200).coerceAtMost(source.length))

        assertTrue(
            "CodecStreamSession.create must initialize MediaCodec via createConfiguredCodec",
            createBody.contains("createConfiguredCodec(") && createBody.contains("release = { it.release() }"),
        )
        assertFalse(
            "CodecStreamSession.create must not use raw MediaCodec.createDecoderByType(mime).also without failure release",
            createBody.contains("MediaCodec.createDecoderByType(mime).also"),
        )
    }

    // ── Bug #2: Media3 single-thread contract in refreshActivePlaybackQualityAsync ──

    @Test
    fun bug2_resolveLocalOrNativePlaybackQualityRunsIoOnIoThreadAndPlayerCheckOnMainThread() {
        val mainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "vibra-test-main") }
        val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "vibra-test-io") }
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        try {
            val ioThreadName = AtomicReference<String>()
            val playerCheckThreadName = AtomicReference<String>()
            val resolvedThreadName = AtomicReference<String>()
            val resolvedState = AtomicReference<ActivePlaybackQualityState>()
            val sampleFormat =
                FormatEntity(
                    id = "track-1",
                    itag = 251,
                    mimeType = "audio/webm; codecs=\"opus\"",
                    codecs = "opus",
                    bitrate = 160_000,
                    sampleRate = 48_000,
                    contentLength = 4_000_000L,
                    loudnessDb = -5.0,
                    playbackUrl = null,
                )

            runBlocking(mainDispatcher) {
                resolveLocalOrNativePlaybackQuality(
                    mediaId = "track-1",
                    ioDispatcher = ioDispatcher,
                    loadFormatAndDownloaded = {
                        ioThreadName.set(Thread.currentThread().name)
                        sampleFormat to true
                    },
                    isStillCurrentAndNotExternal = {
                        playerCheckThreadName.set(Thread.currentThread().name)
                        true
                    },
                    onResolved = { state ->
                        resolvedThreadName.set(Thread.currentThread().name)
                        resolvedState.set(state)
                    },
                )
            }

            assertTrue(
                "Room/cache lookup must run on IO thread, was ${ioThreadName.get()}",
                ioThreadName.get().orEmpty().startsWith("vibra-test-io"),
            )
            assertTrue(
                "player.currentMediaItem check must run on Main thread, was ${playerCheckThreadName.get()}",
                playerCheckThreadName.get().orEmpty().startsWith("vibra-test-main"),
            )
            assertTrue(
                "State emission must run on Main thread, was ${resolvedThreadName.get()}",
                resolvedThreadName.get().orEmpty().startsWith("vibra-test-main"),
            )
            assertNotNull(resolvedState.get())
            assertEquals("track-1", resolvedState.get().mediaId)
            assertTrue(resolvedState.get().isDownloadedLocal)
        } finally {
            mainExecutor.shutdownNow()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun bug2_resolveLocalOrNativePlaybackQualityDropsStaleResultWhenTrackChanged() {
        val mainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "vibra-test-main") }
        val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "vibra-test-io") }
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        try {
            val resolvedCalls = AtomicInteger(0)
            runBlocking(mainDispatcher) {
                resolveLocalOrNativePlaybackQuality(
                    mediaId = "old-track",
                    ioDispatcher = ioDispatcher,
                    loadFormatAndDownloaded = { null to false },
                    isStillCurrentAndNotExternal = { false },
                    onResolved = { resolvedCalls.incrementAndGet() },
                )
            }
            assertEquals("Stale quality refresh must not update activePlaybackQuality", 0, resolvedCalls.get())
        } finally {
            mainExecutor.shutdownNow()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun bug2_cancelledRefreshDoesNotAccessPlayerOrEmitState() {
        val mainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "vibra-test-main") }
        val ioExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "vibra-test-io") }
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        try {
            val ioStarted = CountDownLatch(1)
            val allowIoFinish = CountDownLatch(1)
            val playerCheckCalls = AtomicInteger(0)
            val resolvedCalls = AtomicInteger(0)

            runBlocking {
                val job =
                    launch(mainDispatcher) {
                        resolveLocalOrNativePlaybackQuality(
                            mediaId = "track-cancel",
                            ioDispatcher = ioDispatcher,
                            loadFormatAndDownloaded = {
                                ioStarted.countDown()
                                allowIoFinish.await(2, TimeUnit.SECONDS)
                                null to false
                            },
                            isStillCurrentAndNotExternal = {
                                playerCheckCalls.incrementAndGet()
                                true
                            },
                            onResolved = { resolvedCalls.incrementAndGet() },
                        )
                    }
                assertTrue(ioStarted.await(2, TimeUnit.SECONDS))
                job.cancel()
                allowIoFinish.countDown()
                job.join()
                delay(20L)
            }

            assertEquals("Cancelled job must not touch player", 0, playerCheckCalls.get())
            assertEquals("Cancelled job must not emit state", 0, resolvedCalls.get())
        } finally {
            mainExecutor.shutdownNow()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun bug2_guardMusicServiceRefreshActivePlaybackQualityDoesNotTouchPlayerOnIoScope() {
        val source = locateMainSource("moe/rukamori/archivetune/playback/MusicService.kt").readText()
        val fnStart = source.indexOf("private fun refreshActivePlaybackQualityAsync(")
        assertTrue("refreshActivePlaybackQualityAsync not found", fnStart >= 0)
        val fnEnd = source.indexOf("private fun buildExternalQueryForMediaItem(", startIndex = fnStart)
        assertTrue("End of refreshActivePlaybackQualityAsync not found", fnEnd > fnStart)
        val fnBody = source.substring(fnStart, fnEnd)

        assertFalse(
            "refreshActivePlaybackQualityAsync must not launch on ioScope",
            fnBody.contains("ioScope.launch"),
        )
        assertTrue(
            "refreshActivePlaybackQualityAsync must launch on Main scope and isolate IO via resolveLocalOrNativePlaybackQuality",
            fnBody.contains("scope.launch") && fnBody.contains("resolveLocalOrNativePlaybackQuality("),
        )
    }

    // ── Bug #3: Exported MusicService must not execute arbitrary PendingIntent from Intent extras ──

    @Test
    fun bug3_deleteIntentStoreGeneratesUnique256BitTokensAndEnforcesOneShotConsume() {
        val storeA = MediaNotificationDeleteIntentStore<String>()
        val storeB = MediaNotificationDeleteIntentStore<String>()

        assertEquals("Session token must be 256-bit (64 hex chars)", 64, storeA.token.length)
        assertTrue("Session token must be lowercase hex", storeA.token.matches(Regex("[0-9a-f]{64}")))
        assertNotEquals("Each session must generate a distinct secret token", storeA.token, storeB.token)

        val token = storeA.register(MusicService.NOTIFICATION_ID, "media3-delete-intent-v1")
        assertEquals(storeA.token, token)

        // Valid token consumes once.
        assertEquals("media3-delete-intent-v1", storeA.consume(MusicService.NOTIFICATION_ID, token))
        // Replay with same valid token must return null.
        assertNull("Replaying a consumed token must return null", storeA.consume(MusicService.NOTIFICATION_ID, token))
    }

    @Test
    fun bug3_deleteIntentStoreRejectsInvalidTokensWithoutClearingLegitimateEntry() {
        val store = MediaNotificationDeleteIntentStore<String>()
        val validToken = store.register(MusicService.NOTIFICATION_ID, "legit-delete-intent")

        // Forged / missing / wrong-length tokens must all be rejected.
        assertNull(store.consume(MusicService.NOTIFICATION_ID, null))
        assertNull(store.consume(MusicService.NOTIFICATION_ID, ""))
        assertNull(store.consume(MusicService.NOTIFICATION_ID, "forged-token"))
        assertNull(store.consume(MusicService.NOTIFICATION_ID, validToken.reversed()))
        assertNull(store.consume(MusicService.NOTIFICATION_ID + 1, validToken))

        // Legitimate notification dismissal must still succeed (no DoS from forged attempts).
        assertEquals("legit-delete-intent", store.consume(MusicService.NOTIFICATION_ID, validToken))
    }

    @Test
    fun bug3_deleteIntentStoreUpdatesInPlaceAndClearsOnTeardown() {
        val store = MediaNotificationDeleteIntentStore<String>()
        val token1 = store.register(MusicService.NOTIFICATION_ID, "delete-v1")
        val token2 = store.register(MusicService.NOTIFICATION_ID, "delete-v2")
        assertEquals("Session token stays stable across notification updates", token1, token2)

        assertEquals("delete-v2", store.consume(MusicService.NOTIFICATION_ID, token1))

        store.register(MusicService.NOTIFICATION_ID, "delete-v3")
        store.clear()
        assertNull("clear() must drop stored delete intents", store.consume(MusicService.NOTIFICATION_ID, token1))
    }

    @Test
    fun bug3_guardMusicServiceAndNotificationProviderNeverPassOrExecuteExtraPendingIntent() {
        val serviceSource = locateMainSource("moe/rukamori/archivetune/playback/MusicService.kt").readText()
        val providerSource =
            locateMainSource("moe/rukamori/archivetune/playback/ArchiveTuneMediaNotificationProvider.kt").readText()

        assertFalse(
            "EXTRA_MEDIA_NOTIFICATION_DELETE_INTENT must be removed from MusicService",
            serviceSource.contains("EXTRA_MEDIA_NOTIFICATION_DELETE_INTENT"),
        )
        assertFalse(
            "EXTRA_MEDIA_NOTIFICATION_DELETE_INTENT must be removed from ArchiveTuneMediaNotificationProvider",
            providerSource.contains("EXTRA_MEDIA_NOTIFICATION_DELETE_INTENT"),
        )

        val handlerStart = serviceSource.indexOf("private fun handleMediaNotificationDismissed(")
        val onStartStart = serviceSource.indexOf("override fun onStartCommand(", startIndex = handlerStart.coerceAtLeast(0))
        assertTrue("handleMediaNotificationDismissed and onStartCommand not found", handlerStart >= 0 && onStartStart > handlerStart)

        val handlerBody = serviceSource.substring(handlerStart, onStartStart)
        assertFalse(
            "handleMediaNotificationDismissed must never deserialize a PendingIntent from Intent extras",
            handlerBody.contains("getParcelableExtra"),
        )
        assertTrue(
            "handleMediaNotificationDismissed must guard uninitialized mediaNotificationProvider",
            handlerBody.contains("::mediaNotificationProvider.isInitialized"),
        )
        assertTrue(
            "handleMediaNotificationDismissed must consume in-memory delete intent via mediaNotificationProvider",
            handlerBody.contains("mediaNotificationProvider.consumeDeleteIntent("),
        )

        val onStartHead = serviceSource.substring(onStartStart, (onStartStart + 600).coerceAtMost(serviceSource.length))
        val dismissIdx = onStartHead.indexOf("ACTION_MEDIA_NOTIFICATION_DISMISSED")
        val startedFlagIdx = onStartHead.indexOf("isPlaybackServiceStarted = true")
        val fgIdx = onStartHead.indexOf("enterForegroundForStartCommand()")
        assertTrue("ACTION_MEDIA_NOTIFICATION_DISMISSED must be checked in onStartCommand", dismissIdx >= 0)
        assertTrue(
            "ACTION_MEDIA_NOTIFICATION_DISMISSED must be handled before mutating isPlaybackServiceStarted or entering foreground",
            dismissIdx < startedFlagIdx && dismissIdx < fgIdx,
        )

        assertTrue(
            "MediaNotificationDeleteIntentStore must use constant-time MessageDigest.isEqual",
            providerSource.contains("MessageDigest.isEqual("),
        )
    }
}
