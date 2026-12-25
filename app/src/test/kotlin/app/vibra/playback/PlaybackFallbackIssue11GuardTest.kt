/*
 * Vibra (2026) — Guard tests for Issue #11 playback fallback stage hardening:
 * 1. Signed-in fallback chain reaches PIPED through PlaybackRecoveryBackoff + PlaybackAttemptController.
 * 2. ANONYMOUS stage resolves with PlaybackAuthState.EMPTY without mutating logged-in global state.
 * 3. YTPlayerUtils metadata fallback gate opens on recoverable non-403 HTTP/payload errors without
 *    masking offline transport errors or coroutine cancellations.
 * 4. Recovery deadline & per-stage timeout caps accommodate cold BotGuard remint (~18s) plus all stages.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.get
import io.ktor.http.Headers
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.ContentConvertException
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.utils.YTPlayerUtils
import moe.rukamori.archivetune.utils.YTPlayerUtils.isOfflineOrTransportFailure
import moe.rukamori.archivetune.utils.YTPlayerUtils.shouldFallbackMetadataPlayerRequest
import moe.rukamori.archivetune.utils.potoken.BotGuardMintCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackFallbackIssue11GuardTest {
    private class StaticStatusEngine(
        private val status: HttpStatusCode,
    ) : HttpClientEngineBase("static-status-test") {
        override val config = HttpClientEngineConfig()
        override val dispatcher = Dispatchers.Unconfined

        @io.ktor.utils.io.InternalAPI
        override suspend fun execute(data: HttpRequestData): HttpResponseData =
            HttpResponseData(
                statusCode = status,
                requestTime = GMTDate(),
                headers = Headers.Empty,
                version = HttpProtocolVersion.HTTP_1_1,
                body = ByteReadChannel.Empty,
                callContext = data.executionContext,
            )
    }

    private fun ktorResponseExceptionFor(status: HttpStatusCode): Throwable =
        runBlocking {
            val client =
                HttpClient(StaticStatusEngine(status)) {
                    expectSuccess = true
                    followRedirects = false
                }
            try {
                client.get("https://music.youtube.com/youtubei/v1/player")
                error("Expected Ktor ResponseException for HTTP ${status.value}")
            } catch (failure: Throwable) {
                failure
            } finally {
                client.close()
            }
        }

    // ── Point 1: PIPED reachable for signed-in users ──────────────────────────

    @Test
    fun guardBackoffBudgetMatchesSignedInStageTransitions() {
        assertEquals(
            "PlaybackRecoveryBackoff.MAX_ATTEMPTS must match DEFAULT_DELAYS_MS.size",
            PlaybackRecoveryBackoff.DEFAULT_DELAYS_MS.size,
            PlaybackRecoveryBackoff.MAX_ATTEMPTS,
        )
        assertTrue(
            "Backoff budget must cover every signed-in transition through PIPED",
            PlaybackRecoveryBackoff.DEFAULT_DELAYS_MS.size >=
                PlaybackAttemptController.maxRecoveryTransitions(signedIn = true),
        )
    }

    @Test
    fun signedInRecoveryChainWithBackoffReachesPiped() {
        val controller = PlaybackAttemptController()
        val backoff = PlaybackRecoveryBackoff()
        val attempt = controller.begin("track-signed-in")
        var nowMs = 1_000L
        val visited = mutableListOf(attempt.stage)

        while (true) {
            val delayMs = backoff.nextBackoffDelayMs("track-signed-in") ?: break
            val next = controller.advance(attempt.id, "track-signed-in", signedIn = true, nowMs = nowMs) ?: break
            visited += next.stage
            nowMs += delayMs + 500L
        }

        assertEquals(
            listOf(
                PlaybackStage.DIRECT,
                PlaybackStage.REFRESHED,
                PlaybackStage.ANONYMOUS,
                PlaybackStage.INVIDIOUS,
                PlaybackStage.PIPED,
            ),
            visited,
        )
        assertNull(controller.advance(attempt.id, "track-signed-in", signedIn = true, nowMs = nowMs))
        assertNull(backoff.nextBackoffDelayMs("track-signed-in"))
    }

    @Test
    fun signedOutRecoveryChainWithBackoffStopsAtPipedInThreeTransitions() {
        val controller = PlaybackAttemptController()
        val backoff = PlaybackRecoveryBackoff()
        val attempt = controller.begin("track-anon")
        var nowMs = 1_000L
        val visited = mutableListOf(attempt.stage)

        while (true) {
            val delayMs = backoff.nextBackoffDelayMs("track-anon") ?: break
            val next = controller.advance(attempt.id, "track-anon", signedIn = false, nowMs = nowMs) ?: break
            visited += next.stage
            nowMs += delayMs + 500L
        }

        assertEquals(
            listOf(
                PlaybackStage.DIRECT,
                PlaybackStage.REFRESHED,
                PlaybackStage.INVIDIOUS,
                PlaybackStage.PIPED,
            ),
            visited,
        )
        assertNull(controller.advance(attempt.id, "track-anon", signedIn = false, nowMs = nowMs))
    }

    // ── Point 2: ANONYMOUS stage isolation & global auth protection ───────────

    @Test
    fun anonymousStageStripsLoginCredentialsAndIsolatesCacheFingerprint() {
        val signedInAuth =
            PlaybackAuthState(
                cookie = "SAPISID=secret123; SID=abc",
                visitorData = "CgtLOGGEDIN",
                dataSyncId = "987654||",
                accountIndex = 0,
            ).normalized()

        assertEquals(signedInAuth, effectivePlaybackAuthForStage(PlaybackStage.DIRECT, signedInAuth))
        assertEquals(signedInAuth, effectivePlaybackAuthForStage(PlaybackStage.REFRESHED, signedInAuth))

        val anonymousAuth = effectivePlaybackAuthForStage(PlaybackStage.ANONYMOUS, signedInAuth)
        assertEquals(PlaybackAuthState.EMPTY, anonymousAuth)
        assertFalse(anonymousAuth.hasLoginCookie)
        assertFalse(anonymousAuth.hasPlaybackLoginContext)
        assertNull(anonymousAuth.cookie)
        assertNull(anonymousAuth.dataSyncId)
        assertNotEquals(signedInAuth.streamCacheFingerprint, anonymousAuth.streamCacheFingerprint)
    }

    @Test
    fun anonymousAuthMutationNeverOverwritesGlobalSignedInSession() {
        val globalSignedIn =
            PlaybackAuthState(
                cookie = "SAPISID=secret123; SID=abc",
                visitorData = "CgtLOGGEDIN",
                dataSyncId = "987654||",
            ).normalized()
        val anonymousRequest = PlaybackAuthState.EMPTY
        val anonymousWithVisitor = PlaybackAuthState(visitorData = "CgtANON").normalized()

        assertFalse(YTPlayerUtils.shouldPropagateAuthMutationToGlobal(anonymousRequest, globalSignedIn))
        assertFalse(YTPlayerUtils.shouldPropagateAuthMutationToGlobal(anonymousWithVisitor, globalSignedIn))
        assertTrue(YTPlayerUtils.shouldPropagateAuthMutationToGlobal(globalSignedIn, globalSignedIn))

        // Failed-client keys for anonymous fallback are isolated from logged-in session keys.
        assertNotEquals(
            YTPlayerUtils.buildFailedClientKey("vid-1", "ANDROID_VR", anonymousRequest.streamCacheFingerprint),
            YTPlayerUtils.buildFailedClientKey("vid-1", "ANDROID_VR", globalSignedIn.streamCacheFingerprint),
        )
    }

    // ── Point 3: Metadata gate opens on recoverable non-403 without masking offline/cancel ──

    @Test
    fun metadataFallbackGateOpensOnRecoverableHttpAndDecodingErrors() {
        val recoverableStatuses =
            listOf(
                HttpStatusCode.Found, // 302
                HttpStatusCode.BadRequest, // 400
                HttpStatusCode.Unauthorized, // 401
                HttpStatusCode.Forbidden, // 403
                HttpStatusCode.NotFound, // 404
                HttpStatusCode.Gone, // 410
                HttpStatusCode.TooManyRequests, // 429
                HttpStatusCode.InternalServerError, // 500
                HttpStatusCode.BadGateway, // 502
                HttpStatusCode.ServiceUnavailable, // 503
                HttpStatusCode.GatewayTimeout, // 504
            )
        for (status in recoverableStatuses) {
            val error = ktorResponseExceptionFor(status)
            assertFalse("HTTP ${status.value} must not be classified as offline", error.isOfflineOrTransportFailure())
            assertTrue(
                "HTTP ${status.value} should trigger metadata client fallback",
                error.shouldFallbackMetadataPlayerRequest(),
            )
        }

        assertTrue(SerializationException("Unexpected HTML payload").shouldFallbackMetadataPlayerRequest())
        assertTrue(
            ContentConvertException("Failed to decode JSON", SerializationException("bad token"))
                .shouldFallbackMetadataPlayerRequest(),
        )
    }

    @Test
    fun metadataFallbackGateDoesNotMaskOfflineNetworkErrorsOrCancellations() {
        val offlineErrors =
            listOf(
                UnknownHostException("music.youtube.com"),
                ConnectException("Network is unreachable"),
                NoRouteToHostException("No route to host"),
                SocketException("Software caused connection abort"),
                SocketTimeoutException("Read timed out"),
                SSLException("Connection closed by peer"),
                EOFException("Premature EOF"),
                IOException("Wrapped network error", UnknownHostException("dns")),
                ContentConvertException("Read aborted", SocketTimeoutException("timeout")),
            )
        for (error in offlineErrors) {
            assertTrue(
                "${error.javaClass.simpleName} must be recognized as offline/transport failure",
                error.isOfflineOrTransportFailure(),
            )
            assertFalse(
                "${error.javaClass.simpleName} must NOT trigger metadata client fallback loop",
                error.shouldFallbackMetadataPlayerRequest(),
            )
        }

        val cancel = CancellationException("cancelled")
        assertFalse(cancel.isOfflineOrTransportFailure())
        assertFalse(cancel.shouldFallbackMetadataPlayerRequest())

        val timeoutCancel: TimeoutCancellationException =
            runBlocking {
                try {
                    withTimeout(1L) { kotlinx.coroutines.delay(5_000L) }
                    error("Expected TimeoutCancellationException")
                } catch (e: TimeoutCancellationException) {
                    e
                }
            }
        assertFalse(timeoutCancel.isOfflineOrTransportFailure())
        assertFalse(timeoutCancel.shouldFallbackMetadataPlayerRequest())

        val genericBug = IllegalArgumentException("unexpected state")
        assertFalse(genericBug.shouldFallbackMetadataPlayerRequest())
    }

    // ── Point 4: Recovery deadline & per-stage timeout budget ─────────────────

    @Test
    fun guardRecoveryTimeoutLeavesHeadroomAfterColdBotGuardAndAllBackoffs() {
        val coldBotGuardMs = BotGuardMintCoordinator.DEFAULT_COLD_START_TIMEOUT_MS
        val totalBackoffMs = PlaybackRecoveryBackoff.DEFAULT_DELAYS_MS.sum()
        val remainingAfterColdAndBackoffs =
            PlaybackAttemptController.RECOVERY_TIMEOUT_MS - coldBotGuardMs - totalBackoffMs

        assertTrue(
            "RECOVERY_TIMEOUT_MS (${PlaybackAttemptController.RECOVERY_TIMEOUT_MS}ms) must leave >= 20s " +
                "after cold BotGuard (${coldBotGuardMs}ms) + backoffs (${totalBackoffMs}ms) for ANONYMOUS/INVIDIOUS/PIPED",
            remainingAfterColdAndBackoffs >= 20_000L,
        )
        assertTrue(
            "REFRESHED stage cap must accommodate cold BotGuard remint (${coldBotGuardMs}ms)",
            PlaybackStageTimeoutPolicy.stageCapMs(PlaybackStage.REFRESHED) > coldBotGuardMs,
        )
    }

    @Test
    fun perStageTimeoutPolicyCapsEachStageAndRespectsSharedDeadline() {
        // DIRECT has no shared recovery deadline.
        assertEquals(
            PlaybackStageTimeoutPolicy.DIRECT_STAGE_TIMEOUT_MS,
            PlaybackStageTimeoutPolicy.computeEffectiveTimeoutMs(PlaybackStage.DIRECT, deadlineMs = null, nowMs = 1_000L),
        )

        val deadline = 1_000L + PlaybackAttemptController.RECOVERY_TIMEOUT_MS
        // With plenty of remaining deadline, each recovery stage uses its own cap so no single stage starves PIPED.
        assertEquals(
            PlaybackStageTimeoutPolicy.REFRESHED_STAGE_TIMEOUT_MS,
            PlaybackStageTimeoutPolicy.computeEffectiveTimeoutMs(PlaybackStage.REFRESHED, deadline, nowMs = 1_300L),
        )
        assertEquals(
            PlaybackStageTimeoutPolicy.ANONYMOUS_STAGE_TIMEOUT_MS,
            PlaybackStageTimeoutPolicy.computeEffectiveTimeoutMs(PlaybackStage.ANONYMOUS, deadline, nowMs = 23_300L),
        )
        assertEquals(
            PlaybackStageTimeoutPolicy.PUBLIC_RELAY_STAGE_TIMEOUT_MS,
            PlaybackStageTimeoutPolicy.computeEffectiveTimeoutMs(PlaybackStage.INVIDIOUS, deadline, nowMs = 34_300L),
        )
        assertEquals(
            PlaybackStageTimeoutPolicy.PUBLIC_RELAY_STAGE_TIMEOUT_MS,
            PlaybackStageTimeoutPolicy.computeEffectiveTimeoutMs(PlaybackStage.PIPED, deadline, nowMs = 42_000L),
        )

        // When less time remains than the stage cap, effective timeout shrinks to remaining deadline.
        assertEquals(
            3_500L,
            PlaybackStageTimeoutPolicy.computeEffectiveTimeoutMs(PlaybackStage.PIPED, deadline, nowMs = deadline - 3_500L),
        )

        // Once deadline is reached or passed, returns null so caller fails fast with PlaybackSourcesExhausted.
        assertNull(
            PlaybackStageTimeoutPolicy.computeEffectiveTimeoutMs(PlaybackStage.PIPED, deadline, nowMs = deadline),
        )
        assertNull(
            PlaybackStageTimeoutPolicy.computeEffectiveTimeoutMs(PlaybackStage.PIPED, deadline, nowMs = deadline + 1L),
        )
        assertNotNull(
            PlaybackStageTimeoutPolicy.computeEffectiveTimeoutMs(PlaybackStage.PIPED, deadline, nowMs = deadline - 1L),
        )
    }
}
