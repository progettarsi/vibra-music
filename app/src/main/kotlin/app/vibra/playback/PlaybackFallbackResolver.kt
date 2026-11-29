/*
 * Vibra (2026) — one bounded foreground resolution across native and public providers.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import android.content.Context
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.playback.stream.AudioStreamRequest
import moe.rukamori.archivetune.playback.stream.PlaybackHttpClient
import moe.rukamori.archivetune.playback.stream.ResolvedAudioStream
import moe.rukamori.archivetune.playback.stream.StreamResolutionPriority
import moe.rukamori.archivetune.playback.stream.YoutubeiStreamRepository
import moe.rukamori.archivetune.utils.YTPlayerUtils
import moe.rukamori.archivetune.utils.potoken.BotGuardTokenGenerator
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

class PlaybackSourcesExhausted : IOException("No playable source available")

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
            return resolveWithAnonymousFallback(request, priority)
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
                    val auth = if (attempt.stage == PlaybackStage.ANONYMOUS) PlaybackAuthState() else request.authState
                    val state = YTPlayerUtils.ensureYoutubeiPoTokensForPlayback(request.mediaId, auth)
                    native.resolveSingle(request.copy(authState = state, allowCatalogReplacement = false), priority)
                        .also { if (attempt.stage != PlaybackStage.DIRECT) probeNative(it) }
                }
            }
        }
        val stream = try {
            attempt.deadlineMs?.let { deadline ->
                withTimeout((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1L)) { operation() }
            } ?: operation()
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            throw PlaybackSourcesExhausted()
        }
        if (!attempts.isCurrent(attempt.id, request.mediaId)) throw CancellationException("Playback attempt changed")
        return stream.copy(playbackAttemptId = attempt.id, recoveryStage = attempt.stage)
    }

    private suspend fun resolveWithAnonymousFallback(
        request: AudioStreamRequest,
        priority: StreamResolutionPriority,
    ): ResolvedAudioStream {
        return try {
            native.resolve(
                request.copy(
                    authState = YTPlayerUtils.ensureYoutubeiPoTokensForPlayback(request.mediaId, request.authState),
                ),
                priority,
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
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
            try {
                native.resolve(
                    request.copy(
                        authState = YTPlayerUtils.ensureYoutubeiPoTokensForPlayback(request.mediaId, PlaybackAuthState.EMPTY),
                    ),
                    priority,
                )
            } catch (anonymousFailure: Exception) {
                if (anonymousFailure is CancellationException) throw anonymousFailure
                failure.addSuppressed(anonymousFailure)
                throw failure
            }
        }
    }

    private suspend fun resetNativeSessionIfRequired() {
        sessionReset.resetIfRequired {
            BotGuardTokenGenerator.invalidateAll()
            native.invalidateSessions()
        }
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
                if (!response.isSuccessful || response.body.byteStream().read() == -1) throw IOException()
            }
        } catch (_: IOException) {
            throw IOException("Native stream rejected")
        }
    }
}
