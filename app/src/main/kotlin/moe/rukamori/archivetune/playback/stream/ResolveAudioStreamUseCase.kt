/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback.stream

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.WorkerThread
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiNetworkConfiguration
import moe.rukamori.archivetune.utils.YTPlayerUtils
import timber.log.Timber
import java.io.InterruptedIOException
import java.net.ConnectException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

@Singleton
class ResolveAudioStreamUseCase
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val youtubeiRepository: YoutubeiStreamRepository,
        private val sessionReset: PlaybackSessionReset,
        private val fallbackResolver: app.vibra.playback.PlaybackFallbackResolver,
        private val playbackAttempts: app.vibra.playback.PlaybackAttemptController,
    ) {
        internal data class CacheKey(
            val mediaId: String,
            val quality: String,
            val networkMetered: Boolean,
            val purpose: StreamPurpose,
            val authFingerprint: String,
            val pinnedFormatId: Int?,
            val requiresSongMetadata: Boolean,
            val artworkVideo: Boolean,
            val playbackAttemptId: Long,
            val recoveryStage: app.vibra.playback.PlaybackStage,
            val allowCatalogReplacement: Boolean,
            val network: YoutubeiNetworkConfiguration,
        )

        private data class InFlightKey(
            val cacheKey: CacheKey,
            val priority: StreamResolutionPriority,
        )

        private enum class ResolutionConsumer {
            PLAYBACK,
            PRELOAD,
        }

        private class InFlightResolution(
            val deferred: Deferred<ResolvedAudioStream>,
            var playbackOwners: Int = 0,
            var preloadOwners: Int = 0,
        )

        private sealed interface ResolutionLease {
            data class Cached(val stream: ResolvedAudioStream) : ResolutionLease

            data class Active(
                val key: InFlightKey,
                val resolution: InFlightResolution,
            ) : ResolutionLease
        }

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val cache = ConcurrentHashMap<CacheKey, ResolvedAudioStream>()
        private val inFlightLock = Any()
        private val inFlight = mutableMapOf<InFlightKey, InFlightResolution>()

        suspend operator fun invoke(request: AudioStreamRequest): ResolvedAudioStream =
            resolve(request, ResolutionConsumer.PLAYBACK)

        suspend fun preload(request: AudioStreamRequest) {
            resolve(request, ResolutionConsumer.PRELOAD)
        }

        private suspend fun resolve(
            request: AudioStreamRequest,
            consumer: ResolutionConsumer,
        ): ResolvedAudioStream {
            // Vibra: preloads/downloads never inherit a foreground recovery or contact public relays.
            val attempt = if (consumer == ResolutionConsumer.PLAYBACK && request.purpose == StreamPurpose.PLAYBACK) {
                playbackAttempts.current(request.mediaId)?.takeIf {
                    playbackAttempts.isCurrent(it.id, request.mediaId)
                }
            } else null
            val effectiveRequest = request.copy(
                playbackAttemptId = attempt?.id ?: 0L,
                recoveryStage = attempt?.stage ?: app.vibra.playback.PlaybackStage.DIRECT,
                allowCatalogReplacement = request.allowCatalogReplacement && request.purpose != StreamPurpose.PLAYBACK,
            )
            val key = effectiveRequest.cacheKey()
            val priority = effectiveRequest.resolutionPriority(consumer)
            val lease = acquireResolution(key, effectiveRequest, consumer, priority)
            if (lease is ResolutionLease.Cached) return lease.stream

            val activeLease = lease as ResolutionLease.Active
            val resolution = activeLease.resolution
            return try {
                resolution.deferred.start()
                resolution.deferred.await()
            } finally {
                releaseResolution(activeLease.key, resolution, consumer)
            }
        }

        private fun acquireResolution(
            key: CacheKey,
            request: AudioStreamRequest,
            consumer: ResolutionConsumer,
            priority: StreamResolutionPriority,
        ): ResolutionLease {
            var preloadsToCancel: List<Deferred<ResolvedAudioStream>> = emptyList()
            val lease =
                synchronized(inFlightLock) {
                    cache[key]?.let { cached ->
                        if (isFresh(cached)) return@synchronized ResolutionLease.Cached(cached)
                        cache.remove(key, cached)
                    }

                    val requestedInFlightKey = InFlightKey(key, priority)
                    val alternateInFlightKey =
                        InFlightKey(
                            cacheKey = key,
                            priority =
                                when (priority) {
                                    StreamResolutionPriority.FOREGROUND -> StreamResolutionPriority.BACKGROUND
                                    StreamResolutionPriority.BACKGROUND -> StreamResolutionPriority.FOREGROUND
                                },
                        )
                    val reusableInFlightKey =
                        requestedInFlightKey.takeIf(inFlight::containsKey)
                            ?: alternateInFlightKey.takeIf(inFlight::containsKey)
                    if (reusableInFlightKey != null) {
                        inFlight[reusableInFlightKey]?.let { resolution ->
                            resolution.addOwner(consumer)
                            return@synchronized ResolutionLease.Active(reusableInFlightKey, resolution)
                        }
                    }

                    if (priority == StreamResolutionPriority.FOREGROUND) {
                        val obsoletePreloads =
                            inFlight.entries
                                .filter { (inFlightKey, resolution) ->
                                    inFlightKey.priority == StreamResolutionPriority.BACKGROUND &&
                                        resolution.hasOnlyPreloadOwners() &&
                                        !resolution.deferred.isCompleted
                                }.map { (inFlightKey, resolution) -> inFlightKey to resolution }
                        preloadsToCancel =
                            obsoletePreloads.mapNotNull { (inFlightKey, resolution) ->
                                if (inFlight.remove(inFlightKey, resolution)) {
                                    resolution.deferred
                                } else {
                                    null
                                }
                            }
                    }

                    lateinit var resolution: InFlightResolution
                    val deferred =
                        scope.async(start = CoroutineStart.LAZY) {
                            val resolved =
                                resolveUncached(
                                    request = request,
                                    priority = priority,
                                )
                            val resolutionContext = coroutineContext
                            resolutionContext.ensureActive()
                            synchronized(inFlightLock) {
                                resolutionContext.ensureActive()
                                if (
                                    inFlight[requestedInFlightKey] !== resolution ||
                                    !resolution.hasOwners()
                                ) {
                                    throw CancellationException(
                                        "Audio stream resolution no longer has active consumers",
                                    )
                                }
                                if (key.network != playbackNetworkConfiguration(context)) {
                                    throw ConnectException("Playback network changed during stream resolution")
                                }
                                storeResolvedStream(key, resolved)
                            }
                            resolved
                        }

                    resolution = InFlightResolution(deferred)
                    resolution.addOwner(consumer)
                    deferred.invokeOnCompletion {
                        synchronized(inFlightLock) {
                            if (inFlight[requestedInFlightKey] === resolution) {
                                inFlight.remove(requestedInFlightKey)
                            }
                        }
                    }
                    inFlight[requestedInFlightKey] = resolution
                    ResolutionLease.Active(requestedInFlightKey, resolution)
                }
            preloadsToCancel.forEach { deferred -> deferred.cancel() }
            return lease
        }

        private fun releaseResolution(
            key: InFlightKey,
            resolution: InFlightResolution,
            consumer: ResolutionConsumer,
        ) {
            val deferredToCancel =
                synchronized(inFlightLock) {
                    resolution.removeOwner(consumer)
                    if (
                        resolution.playbackOwners == 0 &&
                        resolution.preloadOwners == 0 &&
                        !resolution.deferred.isCompleted &&
                        inFlight[key] === resolution
                    ) {
                        inFlight.remove(key)
                        resolution.deferred
                    } else {
                        null
                    }
                }
            deferredToCancel?.cancel()
        }

        private fun InFlightResolution.addOwner(consumer: ResolutionConsumer) {
            when (consumer) {
                ResolutionConsumer.PLAYBACK -> playbackOwners += 1
                ResolutionConsumer.PRELOAD -> preloadOwners += 1
            }
        }

        private fun InFlightResolution.hasOwners(): Boolean =
            playbackOwners > 0 || preloadOwners > 0

        private fun InFlightResolution.hasOnlyPreloadOwners(): Boolean =
            playbackOwners == 0 && preloadOwners > 0

        private fun InFlightResolution.removeOwner(consumer: ResolutionConsumer) {
            when (consumer) {
                ResolutionConsumer.PLAYBACK -> playbackOwners -= 1
                ResolutionConsumer.PRELOAD -> preloadOwners -= 1
            }
        }

        @WorkerThread
        fun resolveBlocking(request: AudioStreamRequest): ResolvedAudioStream {
            check(Looper.myLooper() != Looper.getMainLooper())
            val startedAt = SystemClock.elapsedRealtime()
            Timber.tag(TAG).d(
                "Resolving mediaId=%s purpose=%s",
                request.mediaId,
                request.purpose,
            )
            val future = scope.future { invoke(request) }
            return try {
                future.get(BLOCKING_HARD_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS).also {
                    Timber.tag(TAG).d("Resolution delivered elapsedMs=%d", SystemClock.elapsedRealtime() - startedAt)
                }
            } catch (throwable: java.util.concurrent.TimeoutException) {
                future.cancel(true)
                Timber.tag(TAG).w(
                    "timeout hard ceiling (%dms) reached in resolveBlocking mediaId=%s purpose=%s",
                    BLOCKING_HARD_TIMEOUT_MS,
                    request.mediaId,
                    request.purpose,
                )
                throw java.net.SocketTimeoutException("Audio stream resolution exceeded ${BLOCKING_HARD_TIMEOUT_MS}ms").apply {
                    initCause(throwable)
                }
            } catch (throwable: InterruptedException) {
                future.cancel(true)
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Audio stream resolution interrupted").apply {
                    initCause(throwable)
                }
            } catch (throwable: ExecutionException) {
                future.cancel(true)
                val cause = throwable.cause ?: throwable
                if (cause is CancellationException) {
                    throw InterruptedIOException("Audio stream resolution was invalidated").apply {
                        initCause(cause)
                    }
                }
                throw cause
            } catch (throwable: CancellationException) {
                future.cancel(true)
                throw InterruptedIOException("Audio stream resolution was cancelled").apply {
                    initCause(throwable)
                }
            } catch (throwable: Throwable) {
                future.cancel(true)
                throw throwable
            }
        }

        fun invalidate(mediaId: String, purpose: StreamPurpose? = null) {
            val deferredsToCancel =
                synchronized(inFlightLock) {
                    cache.keys.removeIf { it.mediaId == mediaId && (purpose == null || it.purpose == purpose) }
                    inFlight.keys
                        .filter {
                            it.cacheKey.mediaId == mediaId &&
                                (purpose == null || it.cacheKey.purpose == purpose)
                        }
                        .mapNotNull { inFlight.remove(it)?.deferred }
                }
            deferredsToCancel.forEach { it.cancel() }
        }

        fun invalidateUrl(url: String) {
            cache.entries.removeIf { it.value.url == url }
        }

        /** Records a fresh native URL rejection, excludes its client, and evicts affected cache entries. */
        fun reportRejectedStream(
            url: String,
            httpStatusCode: Int? = 403,
        ): Boolean {
            var rejectedPlayerId: String? = null
            var rejectedMediaId: String? = null
            var rejectedAuthFingerprint: String? = null
            var rejectedClientKey: String? = null
            val handled =
                synchronized(inFlightLock) {
                    val notExpired = !YTPlayerUtils.isExpiredOrNearExpiredStreamUrl(url)
                    if (notExpired) {
                        val matchingEntry =
                            cache.entries.firstOrNull { (_, value) ->
                                value.url == url && value.source == StreamSource.YOUTUBEI
                            }
                        rejectedPlayerId = matchingEntry?.value?.playerId
                        rejectedMediaId = matchingEntry?.key?.mediaId
                        rejectedAuthFingerprint = matchingEntry?.value?.authFingerprint
                        rejectedClientKey = matchingEntry?.value?.clientKey
                    }
                    val gvsHandled =
                        reportRejectedCachedStream(url, cache, youtubeiRepository::reportRejectedGvsPoToken)
                    // Vibra: also evict non-GVS rejected streams (e.g. fallback/hedge clients) from cache.
                    val urlEvicted = notExpired && cache.entries.removeIf { it.value.url == url }
                    gvsHandled || urlEvicted
                }
            // Vibra: exclude the rejected client for 10 min and invalidate YTPlayerUtils stream URL caches.
            if (!YTPlayerUtils.isExpiredOrNearExpiredStreamUrl(url)) {
                val mediaId = rejectedMediaId
                if (mediaId != null) {
                    val clientKey = rejectedClientKey ?: app.vibra.playback.StreamProbePolicy.extractExplicitClientKey(url)
                    if (clientKey != null) {
                        YTPlayerUtils.markStreamClientFailed(
                            videoId = mediaId,
                            clientKey = clientKey,
                            httpStatusCode = httpStatusCode,
                            authFingerprint =
                                rejectedAuthFingerprint
                                    ?: moe.rukamori.archivetune.innertube.YouTube.currentPlaybackAuthState().streamCacheFingerprint,
                        )
                    }
                    YTPlayerUtils.invalidateCachedStreamUrls(mediaId)
                }
            }
            rejectedPlayerId?.let { playerId ->
                scope.launch {
                    runCatching { youtubeiRepository.refreshPlayerIfStale(playerId) }
                }
            }
            return handled
        }

        /** Cancels cached/in-flight streams; the next native resolution performs one shared reset. */
        fun invalidateSession() {
            sessionReset.requestReset()
            clear()
        }

        /** Cancels cached/in-flight streams on auth change without tearing down warm runtimes. */
        fun invalidateForAuthChange() {
            sessionReset.requestSoftReset()
            clear()
        }

        /** Marks a pending auth soft reset as already performed (e.g. by App's auth collector). */
        fun consumePendingSoftReset() {
            sessionReset.clearSoftReset()
        }

        fun peek(request: AudioStreamRequest): ResolvedAudioStream? {
            val key = request.cacheKey()
            val resolved = cache[key] ?: return null
            if (isFresh(resolved)) return resolved
            cache.remove(key, resolved)
            return null
        }

        fun clear() {
            val deferredsToCancel =
                synchronized(inFlightLock) {
                    cache.clear()
                    inFlight.values.map(InFlightResolution::deferred).also { inFlight.clear() }
                }
            deferredsToCancel.forEach { it.cancel() }
        }

        private suspend fun resolveUncached(
            request: AudioStreamRequest,
            priority: StreamResolutionPriority,
        ): ResolvedAudioStream =
            fallbackResolver.resolve(
                request = request,
                priority = priority,
                onNativeStreamRejected = { mediaId, rejectedStream, httpStatus ->
                    // Vibra: evict stale cached entries for this mediaId (and poisoned minter generation on 403).
                    synchronized(inFlightLock) {
                        cache.keys.removeIf { it.mediaId == mediaId }
                        if (httpStatus == 403) {
                            rejectedStream.gvsPoTokenMinterGeneration?.let { generation ->
                                cache.entries.removeIf { it.value.gvsPoTokenMinterGeneration == generation }
                            }
                        }
                    }
                },
            )

        private fun AudioStreamRequest.resolutionPriority(
            consumer: ResolutionConsumer,
        ): StreamResolutionPriority =
            if (consumer == ResolutionConsumer.PLAYBACK && purpose == StreamPurpose.PLAYBACK) {
                StreamResolutionPriority.FOREGROUND
            } else {
                StreamResolutionPriority.BACKGROUND
            }

        private fun AudioStreamRequest.cacheKey(): CacheKey =
            CacheKey(
                mediaId = mediaId,
                quality = quality.name,
                networkMetered = networkMetered,
                purpose = purpose,
                authFingerprint = authState.streamCacheFingerprint,
                pinnedFormatId = pinnedFormatId,
                requiresSongMetadata = requiresSongMetadata,
                artworkVideo = artworkVideo,
                playbackAttemptId = playbackAttemptId,
                recoveryStage = recoveryStage,
                allowCatalogReplacement = allowCatalogReplacement,
                network = playbackNetworkConfiguration(context),
            )

        private fun storeResolvedStream(
            key: CacheKey,
            resolved: ResolvedAudioStream,
        ) {
            putResolvedStream(key, resolved)
            if (resolved.source == StreamSource.YOUTUBEI && key.playbackAttemptId == 0L) {
                val alternatePurpose =
                    when (key.purpose) {
                        StreamPurpose.PLAYBACK -> StreamPurpose.DOWNLOAD
                        StreamPurpose.DOWNLOAD -> StreamPurpose.PLAYBACK
                    }
                putResolvedStream(
                    key.copy(
                        purpose = alternatePurpose,
                        requiresSongMetadata = false,
                    ),
                    resolved,
                )
            }
            Timber.tag(TAG).d(
                "Resolved %s via %s (%s)",
                key.mediaId,
                resolved.source,
                resolved.runtimeVersion ?: "native",
            )
            if (cache.size <= MAX_CACHE_ENTRIES) return
            cache.entries.removeIf { !isFresh(it.value) }
            val excess = cache.size - MAX_CACHE_ENTRIES
            if (excess <= 0) return
            cache.entries
                .sortedBy { it.value.expiresAtMs }
                .take(excess)
                .forEach { entry -> cache.remove(entry.key, entry.value) }
        }

        private fun putResolvedStream(
            key: CacheKey,
            resolved: ResolvedAudioStream,
        ) {
            cache[key] = resolved
            cache[
                key.copy(
                    authFingerprint = resolved.authFingerprint,
                ),
            ] = resolved
        }

        private fun isFresh(stream: ResolvedAudioStream): Boolean =
            app.vibra.playback.StreamUrlExpiryGuard.isFresh(
                url = stream.url,
                expiresAtMs = stream.expiresAtMs,
                safetyMarginMs = STREAM_EXPIRY_SAFETY_MS,
            )

        private companion object {
            const val TAG = "AudioStreamResolver"
            const val STREAM_EXPIRY_SAFETY_MS = app.vibra.playback.StreamUrlExpiryGuard.DEFAULT_SAFETY_MARGIN_MS
            const val MAX_CACHE_ENTRIES = 256
            const val BLOCKING_HARD_TIMEOUT_MS = 35_000L
        }
    }

/** Vibra: shares deferred resets between playback and the independent download fallback. */
@Singleton
class PlaybackSessionReset @Inject constructor() {
    private val mutex = Mutex()
    private val sessionResetRequired = AtomicBoolean(false)
    private val softResetRequired = AtomicBoolean(false)

    /** Coalesces pending requests; an invalidation arriving during a reset remains pending. */
    fun requestReset() {
        sessionResetRequired.set(true)
    }

    /** Coalesces auth-only soft resets; upgraded to hard reset if [requestReset] is also called. */
    fun requestSoftReset() {
        softResetRequired.set(true)
    }

    /** Clears a pending soft reset once already executed, preserving any pending hard reset. */
    fun clearSoftReset() {
        softResetRequired.set(false)
    }

    internal suspend fun resetIfRequired(reset: suspend () -> Unit): Boolean =
        resetIfRequired(softReset = reset, hardReset = reset)

    internal suspend fun resetIfRequired(
        softReset: suspend () -> Unit,
        hardReset: suspend () -> Unit,
    ): Boolean {
        mutex.lock()
        try {
            val hard = sessionResetRequired.getAndSet(false)
            val soft = softResetRequired.getAndSet(false)
            if (!hard && !soft) return false
            try {
                if (hard) hardReset() else softReset()
            } catch (failure: Throwable) {
                if (hard) sessionResetRequired.set(true) else softResetRequired.set(true)
                throw failure
            }
            return true
        } finally {
            mutex.unlock()
        }
    }
}

internal fun <K> reportRejectedCachedStream(
    url: String,
    cache: MutableMap<K, ResolvedAudioStream>,
    report: (Long, GvsPoTokenBinding) -> Unit,
): Boolean {
    if (YTPlayerUtils.isExpiredOrNearExpiredStreamUrl(url)) return false
    val rejected = cache.values.firstOrNull { it.url == url && it.source == StreamSource.YOUTUBEI } ?: return false
    val binding = rejected.gvsPoTokenBinding ?: return false
    val generation = rejected.gvsPoTokenMinterGeneration ?: return false
    report(generation, binding)
    cache.entries.removeIf { it.value.gvsPoTokenMinterGeneration == generation }
    return true
}
