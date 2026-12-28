/*
 * Vibra (2026) — one bounded foreground resolution across native and public providers.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.constants.PlayerStreamClient
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiException
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiFailureKind
import moe.rukamori.archivetune.playback.stream.AudioStreamRequest
import moe.rukamori.archivetune.playback.stream.PlaybackHttpClient
import moe.rukamori.archivetune.playback.stream.ResolvedAudioStream
import moe.rukamori.archivetune.playback.stream.SharedPlaybackMediaHttp
import moe.rukamori.archivetune.playback.stream.StreamResolutionPriority
import moe.rukamori.archivetune.playback.stream.StreamSource
import moe.rukamori.archivetune.playback.stream.YoutubeiStreamRepository
import moe.rukamori.archivetune.utils.StreamClientUtils
import moe.rukamori.archivetune.utils.YTPlayerUtils
import moe.rukamori.archivetune.utils.potoken.BotGuardCooldownException
import moe.rukamori.archivetune.utils.potoken.BotGuardRenderProcessGoneException
import moe.rukamori.archivetune.utils.potoken.BotGuardTokenGenerator
import moe.rukamori.archivetune.utils.potoken.BrokenWebViewException
import moe.rukamori.archivetune.utils.potoken.PoTokenException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import timber.log.Timber

class PlaybackSourcesExhausted : IOException("No playable source available")

class NativeStreamRejectedException(
    val httpStatus: Int? = null,
) : IOException(
        if (httpStatus != null) "Native stream rejected (HTTP $httpStatus)" else "Native stream rejected",
    )

class PlaybackStageTimeoutException(
    val stage: PlaybackStage,
    val timeoutMs: Long,
    cause: Throwable? = null,
) : IOException("Playback stage ${stage.name} timed out after ${timeoutMs}ms", cause)

internal object PlaybackStageTimeoutPolicy {
    const val DIRECT_STAGE_TIMEOUT_MS = 25_000L
    const val REFRESHED_STAGE_TIMEOUT_MS = 22_000L
    const val ANONYMOUS_STAGE_TIMEOUT_MS = 10_000L
    const val PUBLIC_RELAY_STAGE_TIMEOUT_MS = 8_000L

    fun stageCapMs(stage: PlaybackStage): Long =
        when (stage) {
            PlaybackStage.DIRECT -> DIRECT_STAGE_TIMEOUT_MS
            PlaybackStage.REFRESHED -> REFRESHED_STAGE_TIMEOUT_MS
            PlaybackStage.ANONYMOUS -> ANONYMOUS_STAGE_TIMEOUT_MS
            PlaybackStage.INVIDIOUS, PlaybackStage.PIPED -> PUBLIC_RELAY_STAGE_TIMEOUT_MS
        }

    fun computeEffectiveTimeoutMs(
        stage: PlaybackStage,
        deadlineMs: Long?,
        nowMs: Long,
    ): Long? {
        val cap = stageCapMs(stage)
        if (deadlineMs == null) return cap
        val remaining = deadlineMs - nowMs
        if (remaining <= 0L) return null
        return minOf(cap, remaining)
    }
}

internal fun effectivePlaybackAuthForStage(
    stage: PlaybackStage,
    requestAuthState: PlaybackAuthState,
): PlaybackAuthState =
    if (stage == PlaybackStage.ANONYMOUS) PlaybackAuthState.EMPTY else requestAuthState

/**
 * Pure, JVM-testable classification & fallback orchestrator used when BotGuard PO token minting
 * times out, crashes its WebView renderer, or is in failure cooldown.
 */
internal object BotGuardFallbackPolicy {
    fun classifyFailureReason(error: Throwable): String? {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 8) {
            when (current) {
                is BotGuardRenderProcessGoneException -> return "renderProcessGone"
                is BotGuardCooldownException -> return "cooldown"
                is BrokenWebViewException -> return "brokenWebView"
                is SocketTimeoutException, is TimeoutCancellationException -> return "timeout"
                is PoTokenException -> return "poTokenError"
                is YTPlayerUtils.BotDetectionPlaybackException -> return "poTokenRejected"
                is YTPlayerUtils.BadStreamPlayerResponseException -> return "noDirectFormat"
                is NativeStreamRejectedException -> return "streamRejected"
                is YoutubeiException -> {
                    if (current.kind in setOf(
                            YoutubeiFailureKind.NO_FORMAT,
                            YoutubeiFailureKind.PO_TOKEN,
                            YoutubeiFailureKind.DECIPHER,
                        )
                    ) {
                        return "youtubeiNoStream"
                    }
                }
            }
            current = current.cause
            depth++
        }
        return null
    }

    suspend fun <T> resolveWithFallback(
        mediaId: String,
        primary: suspend () -> T,
        fallback: suspend (reason: String) -> T,
        logFallback: (String) -> Unit = { message -> Timber.tag("AudioStreamResolver").w(message) },
    ): T {
        return try {
            primary()
        } catch (cancellation: CancellationException) {
            // TimeoutCancellationException is a CancellationException subclass: treat it as a
            // recoverable timeout only when caught explicitly from a nested timeout; external
            // coroutine cancellations must propagate immediately.
            if (cancellation !is TimeoutCancellationException) throw cancellation
            val reason = "timeout"
            logFallback("BotGuard failed (reason=$reason); fallbackClientUsed for mediaId=$mediaId")
            fallback(reason)
        } catch (failure: Exception) {
            val reason = classifyFailureReason(failure) ?: throw failure
            logFallback("BotGuard failed (reason=$reason); fallbackClientUsed for mediaId=$mediaId")
            try {
                fallback(reason)
            } catch (fallbackCancellation: CancellationException) {
                if (fallbackCancellation !is TimeoutCancellationException) throw fallbackCancellation
                failure.addSuppressed(fallbackCancellation)
                throw IOException("Stream fallback client timed out after BotGuard $reason", failure)
            } catch (fallbackFailure: Exception) {
                failure.addSuppressed(fallbackFailure)
                throw failure
            }
        }
    }
}

@Singleton
class PlaybackFallbackResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val native: YoutubeiStreamRepository,
    private val sessionReset: moe.rukamori.archivetune.playback.stream.PlaybackSessionReset,
    private val publicStreams: PublicStreamRepository,
    private val attempts: PlaybackAttemptController,
) {
    private val probeHttpClient by lazy {
        PlaybackHttpClient(
            context = context,
            baseClient =
                SharedPlaybackMediaHttp.baseClient
                    .newBuilder()
                    .connectTimeout(5, TimeUnit.SECONDS)
                    .readTimeout(5, TimeUnit.SECONDS)
                    .callTimeout(7, TimeUnit.SECONDS)
                    .build(),
            connectionPool = { SharedPlaybackMediaHttp.connectionPool },
            onSharedConfigurationChanged = SharedPlaybackMediaHttp::onConfigurationChanged,
            onSharedEvictAll = SharedPlaybackMediaHttp::evictAll,
        )
    }

    internal suspend fun resolve(
        request: AudioStreamRequest,
        priority: StreamResolutionPriority,
        onNativeStreamRejected: ((mediaId: String, stream: ResolvedAudioStream, httpStatus: Int?) -> Unit)? = null,
    ): ResolvedAudioStream {
        if (request.playbackAttemptId == 0L) {
            resetNativeSessionIfRequired()
            return try {
                withTimeout(UNTRACKED_RESOLUTION_TIMEOUT_MS) {
                    resolveWithAnonymousFallback(request, priority, onNativeStreamRejected)
                }
            } catch (timeout: TimeoutCancellationException) {
                Timber.tag(TAG).w("timeout after %dms on untracked resolution for mediaId=%s", UNTRACKED_RESOLUTION_TIMEOUT_MS, request.mediaId)
                throw IOException("Audio stream resolution timed out", timeout)
            }
        }
        val attempt = attempts.current(request.mediaId)?.takeIf {
            it.id == request.playbackAttemptId && it.stage == request.recoveryStage &&
                attempts.isCurrent(it.id, request.mediaId)
        } ?: throw CancellationException("Playback attempt changed")
        val operation: suspend () -> ResolvedAudioStream = {
            attempts.beforeResolution(attempt.stage)
            when (attempt.stage) {
                PlaybackStage.INVIDIOUS, PlaybackStage.PIPED -> publicStreams.resolve(request, attempt.stage)
                else -> {
                    resetNativeSessionIfRequired()
                    val auth = effectivePlaybackAuthForStage(attempt.stage, request.authState)
                    val hedgeDelayMs = effectiveAnonymousHedgeDelayMs()
                    BotGuardFallbackPolicy.resolveWithFallback(
                        mediaId = request.mediaId,
                        primary = {
                            StreamResolutionHedge.raceWithHedge(
                                hedgeDelayMs = hedgeDelayMs,
                                enableHedge = priority == StreamResolutionPriority.FOREGROUND,
                                primary = {
                                    resolvePrimaryNativeWithProbe(
                                        request = request,
                                        auth = auth,
                                        priority = priority,
                                        allowCatalogReplacement = false,
                                        useSingle = true,
                                        onNativeStreamRejected = onNativeStreamRejected,
                                    )
                                },
                                hedge = {
                                    resolveAnonymousHedge(
                                        request = request,
                                        visitorData = auth.visitorData,
                                        onNativeStreamRejected = onNativeStreamRejected,
                                    )
                                },
                                onHedgeTriggered = {
                                    Timber.tag(TAG).w(
                                        "Primary resolution stalled >%dms; launching anonymous hedge mediaId=%s stage=%s",
                                        hedgeDelayMs,
                                        request.mediaId,
                                        attempt.stage.name,
                                    )
                                },
                                onHedgeWon = {
                                    Timber.tag(TAG).w(
                                        "Anonymous hedge won race mediaId=%s stage=%s; cancelling stalled primary",
                                        request.mediaId,
                                        attempt.stage.name,
                                    )
                                    BotGuardTokenGenerator.scheduleBackgroundPreWarm()
                                },
                                onHedgeFailed = { error ->
                                    Timber.tag(TAG).w(
                                        error,
                                        "Anonymous hedge failed mediaId=%s stage=%s",
                                        request.mediaId,
                                        attempt.stage.name,
                                    )
                                },
                            )
                        },
                        fallback = {
                            resolveViaInnerTubeFallbackClients(
                                request = request,
                                authState = auth,
                                probeResult = true,
                                onNativeStreamRejected = onNativeStreamRejected,
                            )
                        },
                    )
                }
            }
        }
        val effectiveTimeoutMs =
            PlaybackStageTimeoutPolicy.computeEffectiveTimeoutMs(
                stage = attempt.stage,
                deadlineMs = attempt.deadlineMs,
                nowMs = SystemClock.elapsedRealtime(),
            ) ?: throw PlaybackSourcesExhausted()
        val stream = try {
            withTimeout(effectiveTimeoutMs) { operation() }
        } catch (timeout: TimeoutCancellationException) {
            Timber.tag(TAG).w(
                "timeout after %dms on stage=%s mediaId=%s",
                effectiveTimeoutMs,
                attempt.stage.name,
                request.mediaId,
            )
            val deadlineExpired =
                attempt.deadlineMs?.let { SystemClock.elapsedRealtime() >= it } == true
            if (deadlineExpired) {
                throw PlaybackSourcesExhausted()
            } else {
                throw PlaybackStageTimeoutException(attempt.stage, effectiveTimeoutMs, timeout)
            }
        }
        if (!attempts.isCurrent(attempt.id, request.mediaId)) throw CancellationException("Playback attempt changed")
        return stream.copy(playbackAttemptId = attempt.id, recoveryStage = attempt.stage)
    }

    private suspend fun resolveWithAnonymousFallback(
        request: AudioStreamRequest,
        priority: StreamResolutionPriority,
        onNativeStreamRejected: ((mediaId: String, stream: ResolvedAudioStream, httpStatus: Int?) -> Unit)? = null,
    ): ResolvedAudioStream {
        var effectiveAuth = request.authState
        val hedgeDelayMs = effectiveAnonymousHedgeDelayMs()
        return BotGuardFallbackPolicy.resolveWithFallback(
            mediaId = request.mediaId,
            primary = {
                StreamResolutionHedge.raceWithHedge(
                    hedgeDelayMs = hedgeDelayMs,
                    enableHedge = priority == StreamResolutionPriority.FOREGROUND,
                    primary = {
                        try {
                            resolvePrimaryNativeWithProbe(
                                request = request,
                                auth = effectiveAuth,
                                priority = priority,
                                allowCatalogReplacement = request.allowCatalogReplacement,
                                useSingle = false,
                                onNativeStreamRejected = onNativeStreamRejected,
                            )
                        } catch (cancellation: CancellationException) {
                            throw cancellation
                        } catch (failure: Exception) {
                            if (BotGuardFallbackPolicy.classifyFailureReason(failure) != null) throw failure
                            val rejectedLogin =
                                failure is YTPlayerUtils.InvalidPlaybackLoginContextException ||
                                    (failure is moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiException &&
                                        failure.kind == moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiFailureKind.HTTP &&
                                        failure.httpStatus in setOf(401, 403))
                            val accountWithoutDirectStream =
                                failure is YTPlayerUtils.BadStreamPlayerResponseException &&
                                    (failure.cause as? moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiException)?.kind ==
                                    moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiFailureKind.NO_FORMAT
                            if (!request.authState.hasLoginCookie || (!rejectedLogin && !accountWithoutDirectStream)) throw failure
                            effectiveAuth = PlaybackAuthState.EMPTY
                            try {
                                resolvePrimaryNativeWithProbe(
                                    request = request,
                                    auth = effectiveAuth,
                                    priority = priority,
                                    allowCatalogReplacement = request.allowCatalogReplacement,
                                    useSingle = false,
                                    onNativeStreamRejected = onNativeStreamRejected,
                                )
                            } catch (anonymousFailure: Exception) {
                                if (anonymousFailure is CancellationException) throw anonymousFailure
                                if (BotGuardFallbackPolicy.classifyFailureReason(anonymousFailure) != null) throw anonymousFailure
                                failure.addSuppressed(anonymousFailure)
                                throw failure
                            }
                        }
                    },
                    hedge = {
                        resolveAnonymousHedge(
                            request = request,
                            visitorData = effectiveAuth.visitorData,
                            onNativeStreamRejected = onNativeStreamRejected,
                        )
                    },
                    onHedgeTriggered = {
                        Timber.tag(TAG).w(
                            "Untracked primary resolution stalled >%dms; launching anonymous hedge mediaId=%s",
                            hedgeDelayMs,
                            request.mediaId,
                        )
                    },
                    onHedgeWon = {
                        Timber.tag(TAG).w(
                            "Anonymous hedge won untracked race mediaId=%s; cancelling stalled primary",
                            request.mediaId,
                        )
                        BotGuardTokenGenerator.scheduleBackgroundPreWarm()
                    },
                    onHedgeFailed = { error ->
                        Timber.tag(TAG).w(
                            error,
                            "Anonymous hedge failed on untracked race mediaId=%s",
                            request.mediaId,
                        )
                    },
                )
            },
            fallback = {
                resolveViaInnerTubeFallbackClients(
                    request = request,
                    authState = effectiveAuth,
                    probeResult = true,
                    onNativeStreamRejected = onNativeStreamRejected,
                )
            },
        )
    }

    private suspend fun resolvePrimaryNativeWithProbe(
        request: AudioStreamRequest,
        auth: PlaybackAuthState,
        priority: StreamResolutionPriority,
        allowCatalogReplacement: Boolean,
        useSingle: Boolean,
        onNativeStreamRejected: ((mediaId: String, stream: ResolvedAudioStream, httpStatus: Int?) -> Unit)?,
    ): ResolvedAudioStream {
        val state = YTPlayerUtils.ensureYoutubeiPoTokensForPlayback(request.mediaId, auth)
        val effectiveRequest = request.copy(authState = state, allowCatalogReplacement = allowCatalogReplacement)
        val stream =
            if (useSingle) {
                native.resolveSingle(effectiveRequest, priority)
            } else {
                native.resolve(effectiveRequest, priority)
            }
        return try {
            probeNative(stream)
            stream.copy(preDeliveryProbed = true)
        } catch (rejected: NativeStreamRejectedException) {
            val status = rejected.httpStatus
            if (status == 403) {
                val minterGeneration = stream.gvsPoTokenMinterGeneration
                val binding = stream.gvsPoTokenBinding
                if (minterGeneration != null && binding != null) {
                    native.reportRejectedGvsPoToken(minterGeneration, binding)
                }
            }
            val refreshedPlayer =
                status == 403 &&
                    stream.playerId != null &&
                    native.refreshPlayerIfStale(stream.playerId)
            val invalidatedCachedMinter =
                status == 403 &&
                    !stream.preDeliveryProbed &&
                    stream.gvsPoTokenMinterGeneration != null &&
                    stream.gvsPoTokenBinding != null
            if (refreshedPlayer || invalidatedCachedMinter) {
                onNativeStreamRejected?.invoke(request.mediaId, stream, status)
                val retried =
                    try {
                        native.resolveSingle(effectiveRequest, priority)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (retryError: Exception) {
                        handleRejectedNativeStream(
                            mediaId = request.mediaId,
                            stream = stream,
                            httpStatus = status,
                            onNativeStreamRejected = onNativeStreamRejected,
                            reportGvsToken = false,
                        )
                        throw retryError
                    }
                try {
                    probeNative(retried)
                    retried.copy(preDeliveryProbed = true)
                } catch (retryRejected: NativeStreamRejectedException) {
                    handleRejectedNativeStream(
                        mediaId = request.mediaId,
                        stream = retried,
                        httpStatus = retryRejected.httpStatus,
                        onNativeStreamRejected = onNativeStreamRejected,
                    )
                    throw retryRejected
                }
            } else {
                handleRejectedNativeStream(
                    mediaId = request.mediaId,
                    stream = stream,
                    httpStatus = status,
                    onNativeStreamRejected = onNativeStreamRejected,
                    reportGvsToken = false,
                )
                throw rejected
            }
        }
    }

    /**
     * Lock-free, strictly anonymous direct-URL hedge launched after ~1.5s if primary resolution
     * stalls. Every candidate is probed beyond 1 MiB before winning the race.
     */
    private suspend fun resolveAnonymousHedge(
        request: AudioStreamRequest,
        visitorData: String?,
        onNativeStreamRejected: ((mediaId: String, stream: ResolvedAudioStream, httpStatus: Int?) -> Unit)?,
    ): ResolvedAudioStream {
        var lastRejection: NativeStreamRejectedException? = null
        repeat(MAX_ANONYMOUS_HEDGE_ATTEMPTS) { attemptIndex ->
            val playbackData =
                withTimeout(ANONYMOUS_HEDGE_ATTEMPT_TIMEOUT_MS) {
                    YTPlayerUtils.resolveAnonymousDirectPlaybackData(
                        videoId = request.mediaId,
                        playlistId = request.playlistId,
                        audioQuality = request.quality,
                        networkMetered = request.networkMetered,
                        pinnedFormatId = request.pinnedFormatId,
                        visitorData = visitorData,
                    )
                }
            val stream = playbackData.toFallbackResolvedAudioStream(runtimeVersion = "anonymous-hedge")
            try {
                probeNative(stream)
                YTPlayerUtils.markStreamUrlSuccessful(stream.url)
                return stream.copy(preDeliveryProbed = true)
            } catch (rejected: NativeStreamRejectedException) {
                lastRejection = rejected
                val status = rejected.httpStatus
                handleRejectedNativeStream(
                    mediaId = request.mediaId,
                    stream = stream,
                    httpStatus = status,
                    onNativeStreamRejected = onNativeStreamRejected,
                )
                Timber.tag(TAG).w(
                    "anonymousHedge rejected mediaId=%s client=%s status=%s attempt=%d/%d",
                    request.mediaId,
                    StreamProbePolicy.extractExplicitClientKey(stream.url) ?: "unknown",
                    status?.toString() ?: "io",
                    attemptIndex + 1,
                    MAX_ANONYMOUS_HEDGE_ATTEMPTS,
                )
                if (!isRetryableClientProbeRejection(status)) {
                    throw rejected
                }
            }
        }
        throw lastRejection ?: NativeStreamRejectedException()
    }

    /**
     * Deterministic non-WebView InnerTube client fallback (ANDROID_VR -> VISIONOS -> TVHTML5 -> ...).
     * Never waits on BotGuard while BotGuard is in cooldown.
     */
    private suspend fun resolveViaInnerTubeFallbackClients(
        request: AudioStreamRequest,
        authState: PlaybackAuthState = request.authState,
        probeResult: Boolean,
        onNativeStreamRejected: ((mediaId: String, stream: ResolvedAudioStream, httpStatus: Int?) -> Unit)? = null,
    ): ResolvedAudioStream {
        val connectivityManager =
            context.getSystemService(ConnectivityManager::class.java)
                ?: throw IOException("ConnectivityManager unavailable for stream fallback")
        var lastRejection: NativeStreamRejectedException? = null
        repeat(MAX_FALLBACK_CLIENT_ATTEMPTS) { attemptIndex ->
            val playbackData =
                withTimeout(FALLBACK_CLIENT_TIMEOUT_MS) {
                    YTPlayerUtils.playerResponseForPlayback(
                        videoId = request.mediaId,
                        playlistId = request.playlistId,
                        audioQuality = request.quality,
                        connectivityManager = connectivityManager,
                        preferredStreamClient = PlayerStreamClient.ANDROID_VR,
                        networkMetered = request.networkMetered,
                        authState = authState,
                    ).getOrThrow()
                }
            val stream = playbackData.toFallbackResolvedAudioStream()
            if (!probeResult) {
                Timber.tag(TAG).w(
                    "fallbackClientUsed succeeded mediaId=%s format=%d",
                    request.mediaId,
                    stream.formatId,
                )
                return stream
            }
            try {
                probeNative(stream)
                YTPlayerUtils.markStreamUrlSuccessful(stream.url)
                Timber.tag(TAG).w(
                    "fallbackClientUsed succeeded mediaId=%s format=%d attempt=%d",
                    request.mediaId,
                    stream.formatId,
                    attemptIndex + 1,
                )
                return stream.copy(preDeliveryProbed = true)
            } catch (rejected: NativeStreamRejectedException) {
                lastRejection = rejected
                val status = rejected.httpStatus
                val clientKey = StreamProbePolicy.extractExplicitClientKey(stream.url)
                Timber.tag(TAG).w(
                    "fallbackClientUsed rejected mediaId=%s client=%s status=%s attempt=%d/%d",
                    request.mediaId,
                    clientKey ?: "unknown",
                    status?.toString() ?: "io",
                    attemptIndex + 1,
                    MAX_FALLBACK_CLIENT_ATTEMPTS,
                )
                handleRejectedNativeStream(
                    mediaId = request.mediaId,
                    stream = stream,
                    httpStatus = status,
                    onNativeStreamRejected = onNativeStreamRejected,
                )
                val requestedFingerprint = authState.streamCacheFingerprint
                if (requestedFingerprint != stream.authFingerprint && isRetryableClientProbeRejection(status)) {
                    YTPlayerUtils.markStreamClientFailed(
                        videoId = request.mediaId,
                        clientKey = stream.clientKey ?: clientKey,
                        httpStatusCode = status?.takeIf { it in RETRYABLE_FALLBACK_REJECTION_CODES },
                        authFingerprint = requestedFingerprint,
                    )
                }
                if (!isRetryableClientProbeRejection(status)) {
                    throw rejected
                }
            }
        }
        throw lastRejection ?: NativeStreamRejectedException()
    }

    private fun handleRejectedNativeStream(
        mediaId: String,
        stream: ResolvedAudioStream,
        httpStatus: Int?,
        onNativeStreamRejected: ((mediaId: String, stream: ResolvedAudioStream, httpStatus: Int?) -> Unit)?,
        reportGvsToken: Boolean = true,
    ) {
        if (reportGvsToken && httpStatus == 403) {
            val minterGeneration = stream.gvsPoTokenMinterGeneration
            val binding = stream.gvsPoTokenBinding
            if (minterGeneration != null && binding != null) {
                native.reportRejectedGvsPoToken(minterGeneration, binding)
            }
        }
        if (isRetryableClientProbeRejection(httpStatus)) {
            val clientKey = stream.clientKey ?: StreamProbePolicy.extractExplicitClientKey(stream.url)
            val exclusionStatus = httpStatus?.takeIf { it in RETRYABLE_FALLBACK_REJECTION_CODES }
            if (clientKey != null) {
                YTPlayerUtils.markStreamClientFailed(
                    videoId = mediaId,
                    clientKey = clientKey,
                    httpStatusCode = exclusionStatus,
                    authFingerprint = stream.authFingerprint,
                )
            }
            YTPlayerUtils.invalidateCachedStreamUrls(mediaId)
        }
        onNativeStreamRejected?.invoke(mediaId, stream, httpStatus)
    }

    private fun isRetryableClientProbeRejection(httpStatus: Int?): Boolean =
        httpStatus != null && (httpStatus in RETRYABLE_FALLBACK_REJECTION_CODES || httpStatus in 200..299)

    private fun YTPlayerUtils.PlaybackData.toFallbackResolvedAudioStream(
        runtimeVersion: String = "innertube-fallback",
    ): ResolvedAudioStream {
        val parts = format.mimeType.split(';')
        val baseMime = parts.firstOrNull()?.trim().orEmpty().ifBlank { "audio/mp4" }
        val codecs =
            parts
                .drop(1)
                .firstOrNull { it.trim().startsWith("codecs=", ignoreCase = true) }
                ?.substringAfter('=')
                ?.trim()
                ?.trim('"')
                .orEmpty()
        val requestProfile = StreamClientUtils.resolveRequestProfile(streamUrl)
        val headers =
            buildMap {
                if (requestProfile.userAgent.isNotBlank()) put("User-Agent", requestProfile.userAgent)
                requestProfile.origin?.takeIf { it.isNotBlank() }?.let { put("Origin", it) }
                requestProfile.referer?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
            }
        val expiresAtMs =
            System.currentTimeMillis() + streamExpiresInSeconds.coerceAtLeast(30).toLong() * 1_000L
        return ResolvedAudioStream(
            url = streamUrl,
            requestHeaders = headers,
            formatId = format.itag,
            mimeType = baseMime,
            codecs = codecs,
            bitrate = format.bitrate.coerceAtLeast(0),
            sampleRate = format.audioSampleRate,
            contentLength = format.contentLength ?: 0L,
            expiresAtMs = expiresAtMs,
            authFingerprint = authFingerprint,
            source = StreamSource.YOUTUBEI,
            runtimeVersion = runtimeVersion,
            title = videoDetails?.title,
            durationSeconds = videoDetails?.lengthSeconds?.toIntOrNull(),
            thumbnailUrl = videoDetails?.thumbnail?.thumbnails?.lastOrNull()?.url,
            loudnessDb = audioConfig?.loudnessDb ?: format.loudnessDb,
            perceptualLoudnessDb = audioConfig?.perceptualLoudnessDb,
            playbackTrackingUrl = playbackTracking?.videostatsPlaybackUrl?.baseUrl,
            clientKey = clientKey,
        )
    }

    private suspend fun resetNativeSessionIfRequired() {
        sessionReset.resetIfRequired(
            softReset = {
                BotGuardTokenGenerator.onAuthStateChanged()
                native.resetSessions()
            },
            hardReset = {
                BotGuardTokenGenerator.invalidateAll()
                native.invalidateSessions()
            },
        )
    }

    private suspend fun probeNative(stream: ResolvedAudioStream) {
        if (stream.preDeliveryProbed) return
        StreamProbePolicy.probe(stream.contentLength) { byteRange ->
            executeRangeProbe(stream, byteRange)
        }
    }

    private suspend fun executeRangeProbe(
        stream: ResolvedAudioStream,
        byteRange: LongRange,
    ): StreamProbeResult =
        withContext(Dispatchers.IO) {
            val request =
                Request
                    .Builder()
                    .url(stream.url)
                    .apply {
                        stream.requestHeaders.forEach { (name, value) -> header(name, value) }
                    }.header("Range", StreamProbePolicy.rangeHeaderValue(byteRange))
                    .build()
            val call = probeHttpClient.newCall(request)
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(
                    object : Callback {
                        override fun onFailure(
                            call: Call,
                            e: IOException,
                        ) {
                            if (continuation.isActive) {
                                continuation.resumeWithException(e)
                            }
                        }

                        override fun onResponse(
                            call: Call,
                            response: Response,
                        ) {
                            response.use { res ->
                                if (!continuation.isActive) return
                                val code = res.code
                                val hasBytes =
                                    if (res.isSuccessful) {
                                        try {
                                            res.body.byteStream().read() != -1
                                        } catch (io: IOException) {
                                            if (continuation.isActive) {
                                                continuation.resumeWithException(io)
                                            }
                                            return
                                        }
                                    } else {
                                        false
                                    }
                                if (continuation.isActive) {
                                    continuation.resume(StreamProbeResult(code, hasBytes))
                                }
                            }
                        }
                    },
                )
            }
        }

    private fun effectiveAnonymousHedgeDelayMs(): Long =
        if (BotGuardTokenGenerator.isEngineWarm()) ANONYMOUS_HEDGE_DELAY_MS else COLD_ANONYMOUS_HEDGE_DELAY_MS

    private companion object {
        const val TAG = "AudioStreamResolver"
        const val UNTRACKED_RESOLUTION_TIMEOUT_MS = 30_000L
        const val FALLBACK_CLIENT_TIMEOUT_MS = 15_000L
        const val MAX_FALLBACK_CLIENT_ATTEMPTS = 3
        const val ANONYMOUS_HEDGE_DELAY_MS = StreamResolutionHedge.DEFAULT_HEDGE_DELAY_MS
        const val COLD_ANONYMOUS_HEDGE_DELAY_MS = StreamResolutionHedge.COLD_START_HEDGE_DELAY_MS
        const val ANONYMOUS_HEDGE_ATTEMPT_TIMEOUT_MS = 8_000L
        const val MAX_ANONYMOUS_HEDGE_ATTEMPTS = 3
        val RETRYABLE_FALLBACK_REJECTION_CODES = setOf(403, 404, 410, 416)
    }
}
