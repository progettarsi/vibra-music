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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.constants.PlayerStreamClient
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiException
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiFailureKind
import moe.rukamori.archivetune.playback.stream.AudioStreamRequest
import moe.rukamori.archivetune.playback.stream.PlaybackHttpClient
import moe.rukamori.archivetune.playback.stream.ResolvedAudioStream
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
import okhttp3.OkHttpClient
import okhttp3.Request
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
                OkHttpClient
                    .Builder()
                    .connectTimeout(5, TimeUnit.SECONDS)
                    .readTimeout(5, TimeUnit.SECONDS)
                    .callTimeout(7, TimeUnit.SECONDS)
                    .build(),
        )
    }

    internal suspend fun resolve(request: AudioStreamRequest, priority: StreamResolutionPriority): ResolvedAudioStream {
        if (request.playbackAttemptId == 0L) {
            resetNativeSessionIfRequired()
            return try {
                withTimeout(UNTRACKED_RESOLUTION_TIMEOUT_MS) {
                    resolveWithAnonymousFallback(request, priority)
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
                    BotGuardFallbackPolicy.resolveWithFallback(
                        mediaId = request.mediaId,
                        primary = {
                            val state = YTPlayerUtils.ensureYoutubeiPoTokensForPlayback(request.mediaId, auth)
                            val stream =
                                native.resolveSingle(
                                    request.copy(authState = state, allowCatalogReplacement = false),
                                    priority,
                                )
                            try {
                                probeNative(stream)
                                stream
                            } catch (rejected: NativeStreamRejectedException) {
                                val usedPlayerId = stream.playerId
                                if (
                                    rejected.httpStatus == 403 &&
                                    usedPlayerId != null &&
                                    native.refreshPlayerIfStale(usedPlayerId)
                                ) {
                                    native
                                        .resolveSingle(
                                            request.copy(authState = state, allowCatalogReplacement = false),
                                            priority,
                                        ).also { probeNative(it) }
                                } else {
                                    throw rejected
                                }
                            }
                        },
                        fallback = {
                            resolveViaInnerTubeFallbackClients(
                                request = request,
                                authState = auth,
                                probeResult = true,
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
    ): ResolvedAudioStream {
        var effectiveAuth = request.authState
        return BotGuardFallbackPolicy.resolveWithFallback(
            mediaId = request.mediaId,
            primary = {
                try {
                    native.resolve(
                        request.copy(
                            authState = YTPlayerUtils.ensureYoutubeiPoTokensForPlayback(request.mediaId, effectiveAuth),
                        ),
                        priority,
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
                        native.resolve(
                            request.copy(
                                authState = YTPlayerUtils.ensureYoutubeiPoTokensForPlayback(request.mediaId, effectiveAuth),
                            ),
                            priority,
                        )
                    } catch (anonymousFailure: Exception) {
                        if (anonymousFailure is CancellationException) throw anonymousFailure
                        if (BotGuardFallbackPolicy.classifyFailureReason(anonymousFailure) != null) throw anonymousFailure
                        failure.addSuppressed(anonymousFailure)
                        throw failure
                    }
                }
            },
            fallback = {
                resolveViaInnerTubeFallbackClients(
                    request = request,
                    authState = effectiveAuth,
                    probeResult = true,
                )
            },
        )
    }

    /**
     * Deterministic non-WebView InnerTube client fallback (ANDROID_VR -> VISIONOS -> TVHTML5 -> ...).
     * Never waits on BotGuard while BotGuard is in cooldown.
     */
    private suspend fun resolveViaInnerTubeFallbackClients(
        request: AudioStreamRequest,
        authState: PlaybackAuthState = request.authState,
        probeResult: Boolean,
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
                return stream
            } catch (rejected: NativeStreamRejectedException) {
                lastRejection = rejected
                val status = rejected.httpStatus
                val clientKey = StreamClientUtils.resolveRequestProfile(stream.url).clientKey
                Timber.tag(TAG).w(
                    "fallbackClientUsed rejected mediaId=%s client=%s status=%s attempt=%d/%d",
                    request.mediaId,
                    clientKey,
                    status?.toString() ?: "io",
                    attemptIndex + 1,
                    MAX_FALLBACK_CLIENT_ATTEMPTS,
                )
                if (status != null && status in RETRYABLE_FALLBACK_REJECTION_CODES) {
                    YTPlayerUtils.markStreamClientFailed(
                        videoId = request.mediaId,
                        clientKey = clientKey,
                        httpStatusCode = status,
                        authFingerprint = stream.authFingerprint,
                    )
                    val requestedFingerprint = authState.streamCacheFingerprint
                    if (requestedFingerprint != stream.authFingerprint) {
                        YTPlayerUtils.markStreamClientFailed(
                            videoId = request.mediaId,
                            clientKey = clientKey,
                            httpStatusCode = status,
                            authFingerprint = requestedFingerprint,
                        )
                    }
                    YTPlayerUtils.invalidateCachedStreamUrls(request.mediaId)
                } else {
                    throw rejected
                }
            }
        }
        throw lastRejection ?: NativeStreamRejectedException()
    }

    private fun YTPlayerUtils.PlaybackData.toFallbackResolvedAudioStream(): ResolvedAudioStream {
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
            runtimeVersion = "innertube-fallback",
            title = videoDetails?.title,
            durationSeconds = videoDetails?.lengthSeconds?.toIntOrNull(),
            thumbnailUrl = videoDetails?.thumbnail?.thumbnails?.lastOrNull()?.url,
            loudnessDb = audioConfig?.loudnessDb ?: format.loudnessDb,
            perceptualLoudnessDb = audioConfig?.perceptualLoudnessDb,
            playbackTrackingUrl = playbackTracking?.videostatsPlaybackUrl?.baseUrl,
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

    private suspend fun probeNative(stream: ResolvedAudioStream) = withContext(Dispatchers.IO) {
        if (stream.gvsPoTokenMinterGeneration != null) return@withContext
        try {
            val probeOffset = if (stream.contentLength > 1_000_000L) stream.contentLength - 1L else 0L
            val probeRange = if (probeOffset > 0L) "bytes=$probeOffset-$probeOffset" else "bytes=0-1023"
            val request = Request.Builder().url(stream.url).apply {
                stream.requestHeaders.forEach { (name, value) -> header(name, value) }
            }.header("Range", probeRange).build()
            probeHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw NativeStreamRejectedException(response.code)
                }
                if (response.body.byteStream().read() == -1) {
                    throw NativeStreamRejectedException(response.code)
                }
            }
        } catch (rejected: NativeStreamRejectedException) {
            throw rejected
        } catch (_: IOException) {
            throw NativeStreamRejectedException(null)
        }
    }

    private companion object {
        const val TAG = "AudioStreamResolver"
        const val UNTRACKED_RESOLUTION_TIMEOUT_MS = 30_000L
        const val FALLBACK_CLIENT_TIMEOUT_MS = 15_000L
        const val MAX_FALLBACK_CLIENT_ATTEMPTS = 3
        val RETRYABLE_FALLBACK_REJECTION_CODES = setOf(403, 404, 410, 416)
    }
}
