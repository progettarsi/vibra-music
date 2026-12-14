/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.core

import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.playback.ExternalPluginCircuitBreaker
import app.vibra.playback.HedgedExternalOutcome
import app.vibra.playback.HedgedExternalResolver
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

data class ActiveExternalStreamInfo(
    val sourceId: String,
    val sourceLabel: String,
    val qualityLabel: String,
    val codec: String?,
    val mimeType: String? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val bitrateBps: Int? = null,
    val format: ExternalStreamFormat = ExternalStreamFormat.PROGRESSIVE,
)

/**
 * Walks enabled external audio modules in configured priority order with parallel fan-out
 * and falls back transparently to YouTube Music when enabled.
 */
@Singleton
class ExternalSourceRouter @Inject constructor(
    private val registry: VibraModuleRegistry,
) {
    private val resolveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val circuitBreaker = ExternalPluginCircuitBreaker()

    private data class CachedExternalStream(
        val stream: ExternalAudioStream,
        val cachedAtMs: Long,
    )

    private val cachedExternalStreams = ConcurrentHashMap<String, CachedExternalStream>()
    private val stagedHotSwapStreams = ConcurrentHashMap<String, ExternalAudioStream>()
    private val rollbackBlockedMediaIds = ConcurrentHashMap.newKeySet<String>()

    private val _activeStreamInfo = MutableStateFlow<Map<String, ActiveExternalStreamInfo>>(emptyMap())
    val activeStreamInfo: StateFlow<Map<String, ActiveExternalStreamInfo>> = _activeStreamInfo.asStateFlow()

    private val _lastRouteNotes = MutableStateFlow<Map<String, String>>(emptyMap())
    val lastRouteNotes: StateFlow<Map<String, String>> = _lastRouteNotes.asStateFlow()

    sealed interface Route {
        data class External(val stream: ExternalAudioStream) : Route
        data object YouTube : Route
        data object Exhausted : Route
    }

    sealed interface HedgedRoute {
        data class ImmediateExternal(val stream: ExternalAudioStream) : HedgedRoute
        data object ImmediateYouTube : HedgedRoute
        data object Exhausted : HedgedRoute
        data class YouTubeWithBackgroundUpgrade(val upgrade: Deferred<ExternalAudioStream?>) : HedgedRoute
    }

    fun hasActiveAudioSources(): Boolean = registry.hasActiveAudioModules()

    fun isYouTubeEnabled(): Boolean = registry.youtubeEnabled.value

    fun stageHotSwapStream(mediaId: String, stream: ExternalAudioStream) {
        stagedHotSwapStreams[mediaId] = stream
        cacheExternalStream(mediaId, stream)
    }

    fun consumeHotSwapStream(mediaId: String): ExternalAudioStream? =
        stagedHotSwapStreams.remove(mediaId)

    fun cacheExternalStream(mediaId: String, stream: ExternalAudioStream) {
        val now = System.currentTimeMillis()
        cachedExternalStreams[mediaId] = CachedExternalStream(stream, now)
        if (cachedExternalStreams.size > MAX_CACHED_EXTERNAL_STREAMS) {
            cachedExternalStreams.entries.removeIf { now - it.value.cachedAtMs > EXTERNAL_STREAM_CACHE_TTL_MS }
        }
    }

    fun peekCachedStream(mediaId: String, nowMs: Long = System.currentTimeMillis()): ExternalAudioStream? {
        val entry = cachedExternalStreams[mediaId] ?: return null
        if (nowMs - entry.cachedAtMs > EXTERNAL_STREAM_CACHE_TTL_MS) {
            cachedExternalStreams.remove(mediaId, entry)
            return null
        }
        return entry.stream
    }

    fun invalidateCachedStream(mediaId: String) {
        cachedExternalStreams.remove(mediaId)
        stagedHotSwapStreams.remove(mediaId)
    }

    fun markRollbackBlocked(mediaId: String) {
        rollbackBlockedMediaIds.add(mediaId)
        stagedHotSwapStreams.remove(mediaId)
        cachedExternalStreams.remove(mediaId)
        clearStreamInfo(mediaId)
    }

    fun clearRollbackBlock(mediaId: String) {
        rollbackBlockedMediaIds.remove(mediaId)
    }

    fun isRollbackBlocked(mediaId: String): Boolean = mediaId in rollbackBlockedMediaIds

    fun recordActiveExternalStream(mediaId: String, stream: ExternalAudioStream) {
        recordStreamInfo(mediaId, stream)
    }

    fun reportExternalPlaybackFailure(sourceId: String) {
        circuitBreaker.recordFailure(sourceId)
    }

    /**
     * Time-bounded hedged routing for online playback:
     * - Returns cached/prefetched high-quality external stream immediately when available.
     * - Enforces a 3.5s soft deadline so audio always starts within 3–4s via YouTube fallback.
     * - If an external plugin is still resolving past 3.5s, lets it continue up to 14s on
     *   [backgroundScope] so [MusicService] can evaluate hot-swap guardrails.
     */
    suspend fun routePlaybackHedged(
        mediaId: String,
        query: ExternalTrackQuery,
        backgroundScope: CoroutineScope,
        skipIds: Set<String> = emptySet(),
        isMetered: Boolean = false,
        softTimeoutMs: Long = HedgedExternalResolver.DEFAULT_SOFT_TIMEOUT_MS,
        hardTimeoutMs: Long = HedgedExternalResolver.DEFAULT_HARD_TIMEOUT_MS,
    ): HedgedRoute {
        peekCachedStream(mediaId)?.let { cached ->
            if (cached.sourceId !in skipIds && DeviceDecoders.canPlay(cached)) {
                recordStreamInfo(mediaId, cached)
                return HedgedRoute.ImmediateExternal(cached)
            }
        }
        val order = registry.playbackOrder.value
        val activeCandidates = candidateExternalModuleIds(order, skipIds)
        if (activeCandidates.isEmpty()) {
            clearStreamInfo(mediaId)
            return if (registry.youtubeEnabled.value && VibraModuleRegistry.YOUTUBE_ID !in skipIds) {
                HedgedRoute.ImmediateYouTube
            } else {
                HedgedRoute.Exhausted
            }
        }

        // If YouTube fallback is disabled, use the full hard budget directly (no fast fallback exists).
        if (!registry.youtubeEnabled.value || VibraModuleRegistry.YOUTUBE_ID in skipIds) {
            return when (
                val route =
                    walkOrder(
                        order = order,
                        query = query,
                        skipIds = skipIds,
                        isMetered = isMetered,
                        timeoutMs = hardTimeoutMs,
                        accept = { stream -> DeviceDecoders.canPlay(stream) },
                    )
            ) {
                is Route.External -> {
                    cacheExternalStream(mediaId, route.stream)
                    recordStreamInfo(mediaId, route.stream)
                    HedgedRoute.ImmediateExternal(route.stream)
                }
                Route.YouTube -> {
                    clearStreamInfo(mediaId)
                    HedgedRoute.ImmediateYouTube
                }
                Route.Exhausted -> {
                    clearStreamInfo(mediaId)
                    HedgedRoute.Exhausted
                }
            }
        }

        val outcome =
            HedgedExternalResolver.resolveHedged(
                backgroundScope = backgroundScope,
                softTimeoutMs = softTimeoutMs,
                hardTimeoutMs = hardTimeoutMs,
            ) {
                val route =
                    walkOrder(
                        order = order,
                        query = query,
                        skipIds = skipIds,
                        isMetered = isMetered,
                        timeoutMs = hardTimeoutMs,
                        accept = { stream -> DeviceDecoders.canPlay(stream) },
                    )
                (route as? Route.External)?.stream?.also { resolved ->
                    cacheExternalStream(mediaId, resolved)
                }
            }

        return when (outcome) {
            is HedgedExternalOutcome.ImmediateExternal -> {
                recordStreamInfo(mediaId, outcome.value)
                HedgedRoute.ImmediateExternal(outcome.value)
            }
            HedgedExternalOutcome.ImmediateFallback -> {
                clearStreamInfo(mediaId)
                HedgedRoute.ImmediateYouTube
            }
            is HedgedExternalOutcome.FallbackWithBackgroundUpgrade -> {
                clearStreamInfo(mediaId)
                HedgedRoute.YouTubeWithBackgroundUpgrade(outcome.backgroundUpgrade)
            }
        }
    }

    /** Background quality upgrade lookup (e.g. for locally downloaded tracks on unmetered Wi-Fi). */
    suspend fun resolveBackgroundUpgrade(
        mediaId: String,
        query: ExternalTrackQuery,
        isMetered: Boolean = false,
        hardTimeoutMs: Long = HedgedExternalResolver.DEFAULT_HARD_TIMEOUT_MS,
    ): ExternalAudioStream? {
        peekCachedStream(mediaId)?.let { cached ->
            if (DeviceDecoders.canPlay(cached)) return cached
        }
        val order = registry.playbackOrder.value
        if (candidateExternalModuleIds(order, emptySet()).isEmpty()) return null
        val route =
            walkOrder(
                order = order,
                query = query,
                skipIds = emptySet(),
                isMetered = isMetered,
                timeoutMs = hardTimeoutMs,
                accept = { stream -> DeviceDecoders.canPlay(stream) },
            )
        return (route as? Route.External)?.stream?.also { resolved ->
            cacheExternalStream(mediaId, resolved)
        }
    }

    /** Pre-fetches the external high-quality stream for the upcoming queue track, honoring circuit-breaker and timeout. */
    suspend fun prefetchPlayback(
        mediaId: String,
        query: ExternalTrackQuery,
        isMetered: Boolean = false,
    ): ExternalAudioStream? {
        if (isRollbackBlocked(mediaId)) return null
        return resolveBackgroundUpgrade(
            mediaId = mediaId,
            query = query,
            isMetered = isMetered,
            hardTimeoutMs = HedgedExternalResolver.DEFAULT_HARD_TIMEOUT_MS,
        )
    }

    private fun candidateExternalModuleIds(
        order: List<String>,
        skipIds: Set<String>,
    ): List<String> {
        val entriesById = registry.entries.value.associateBy { it.id }
        val candidates = mutableListOf<String>()
        for (id in order) {
            if (id in skipIds) continue
            if (id == VibraModuleRegistry.YOUTUBE_ID) break
            if (circuitBreaker.isOpen(id)) {
                setRouteNote(id, "Cooldown: temporary circuit-breaker")
                continue
            }
            val entry = entriesById[id]
            if (entry != null && entry.isActiveAudio && entry.module is AudioSourceCapability) {
                candidates += id
            }
        }
        return candidates
    }

    suspend fun routePlayback(
        mediaId: String,
        query: ExternalTrackQuery,
        skipIds: Set<String> = emptySet(),
        isMetered: Boolean = false,
    ): Route = walkOrder(
        order = registry.playbackOrder.value,
        query = query,
        skipIds = skipIds,
        isMetered = isMetered,
        timeoutMs = PLAYBACK_BUDGET_MS,
        accept = { stream -> DeviceDecoders.canPlay(stream) },
    ).also { route ->
        if (route is Route.External) {
            recordStreamInfo(mediaId, route.stream)
        } else {
            clearStreamInfo(mediaId)
        }
    }

    suspend fun routeDownload(
        query: ExternalTrackQuery,
        skipIds: Set<String> = emptySet(),
    ): Route {
        val order = if (registry.separateDownloadOrder.value) {
            registry.downloadOrder.value
        } else {
            registry.playbackOrder.value
        }
        return walkOrder(
            order = order,
            query = query,
            skipIds = skipIds,
            isMetered = false,
            timeoutMs = DOWNLOAD_BUDGET_MS,
            accept = { stream ->
                stream.allowsDownload &&
                    stream.format == ExternalStreamFormat.PROGRESSIVE &&
                    stream.drm == null &&
                    DeviceDecoders.canPlay(stream)
            },
        )
    }

    suspend fun resolvePinned(
        mediaId: String,
        moduleId: String,
        trackId: String,
        directStreamUrl: String? = null,
        isMetered: Boolean = false,
    ): ExternalResolveResult {
        val entry = registry.entry(moduleId)
            ?: return ExternalResolveResult.Unavailable("Module not installed")
        if (!entry.enabled) return ExternalResolveResult.Unavailable("Module disabled")
        val cap = entry.module as? AudioSourceCapability
            ?: return ExternalResolveResult.Unavailable("No audio capability")
        val res = cap.resolveById(trackId, entry.picks, directStreamUrl, isMetered)
        when (res) {
            is ExternalResolveResult.Found -> {
                val safe = ModuleUrlGuard.sanitizeStream(res.stream)
                    ?: return ExternalResolveResult.Unavailable("Stream blocked").also {
                        setRouteNote(moduleId, "Skipped: Stream blocked by security guard")
                    }
                if (!DeviceDecoders.canPlay(safe)) {
                    setRouteNote(moduleId, "Skipped: Unsupported codec on this device")
                    return ExternalResolveResult.Unavailable("Unsupported codec on this device")
                }
                setRouteNote(moduleId, "Playing · ${safe.qualityLabel}")
                recordStreamInfo(mediaId, safe)
                return ExternalResolveResult.Found(safe)
            }
            is ExternalResolveResult.NotFound -> setRouteNote(moduleId, "Skipped: ${res.reason}")
            is ExternalResolveResult.Unavailable -> setRouteNote(moduleId, "Skipped: ${res.reason}")
            ExternalResolveResult.BitChordAuthRequired -> {
                setRouteNote(moduleId, "Skipped: Requires official BitChord app")
                registry.refreshAll()
            }
        }
        return res
    }

    suspend fun searchCatalogs(query: String, limitPerModule: Int = 20): List<ExternalCatalogTrack> =
        withContext(Dispatchers.IO) {
            val active = registry.entries.value.filter { it.isActiveAudio && it.module is CatalogSearchCapability }
            if (active.isEmpty() || query.isBlank()) return@withContext emptyList()
            coroutineScope {
                active.map { entry ->
                    async {
                        withTimeoutOrNull(SEARCH_BUDGET_MS) {
                            runCatching {
                                (entry.module as CatalogSearchCapability).searchCatalog(query, entry.picks, limitPerModule)
                            }.getOrDefault(emptyList())
                        }.orEmpty()
                    }
                }.awaitAll().flatten()
            }
        }

    suspend fun lookupMetadata(query: ExternalTrackQuery): ExternalTrackMetadata? =
        withContext(Dispatchers.IO) {
            val sources = registry.activeMetadataModules()
            if (sources.isEmpty()) return@withContext null
            val answers = coroutineScope {
                sources.map { mod ->
                    async {
                        withTimeoutOrNull(METADATA_BUDGET_MS) {
                            runCatching { mod.metadata(query) }.getOrNull()
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            if (answers.isEmpty()) return@withContext null
            ExternalTrackMetadata(
                album = answers.firstNotNullOfOrNull { it.album },
                releaseDate = answers.firstNotNullOfOrNull { it.releaseDate },
                genres = answers.firstOrNull { it.genres.isNotEmpty() }?.genres.orEmpty(),
                writers = answers.firstOrNull { it.writers.isNotEmpty() }?.writers.orEmpty(),
                producers = answers.firstOrNull { it.producers.isNotEmpty() }?.producers.orEmpty(),
                label = answers.firstNotNullOfOrNull { it.label },
                about = answers.firstNotNullOfOrNull { it.about?.takeIf(String::isNotBlank) },
                coverUrl = answers.firstNotNullOfOrNull { it.coverUrl?.takeIf(ModuleUrlGuard::isSafeRemoteUrl) },
                isrc = answers.firstNotNullOfOrNull { it.isrc },
            )
        }

    private suspend fun walkOrder(
        order: List<String>,
        query: ExternalTrackQuery,
        skipIds: Set<String>,
        isMetered: Boolean,
        timeoutMs: Long,
        accept: (ExternalAudioStream) -> Boolean,
    ): Route = withContext(Dispatchers.IO) {
        val entriesById = registry.entries.value.associateBy { it.id }
        val asked = mutableListOf<String>()
        for (id in order) {
            if (id in skipIds) continue
            if (id == VibraModuleRegistry.YOUTUBE_ID) {
                if (registry.youtubeEnabled.value) asked += id
                break
            }
            val entry = entriesById[id]
            if (entry != null && entry.isActiveAudio && entry.module is AudioSourceCapability) {
                if (circuitBreaker.isOpen(id)) {
                    setRouteNote(id, "Cooldown: temporary circuit-breaker")
                    continue
                }
                asked += id
            }
        }
        if (asked.isEmpty()) {
            return@withContext if (registry.youtubeEnabled.value && VibraModuleRegistry.YOUTUBE_ID !in skipIds) {
                Route.YouTube
            } else {
                Route.Exhausted
            }
        }

        val startedAt = System.currentTimeMillis()
        val deferreds = asked.mapNotNull { id ->
            val entry = entriesById[id] ?: return@mapNotNull null
            val cap = entry.module as? AudioSourceCapability ?: return@mapNotNull null
            id to resolveScope.async {
                runCatching { cap.resolve(query, entry.picks, isMetered) }
                    .onFailure { if (it !is CancellationException) Timber.tag(TAG).w(it, "Module %s failed", id) }
                    .getOrNull()
            }
        }.toMap()

        try {
            for (id in asked) {
                if (id == VibraModuleRegistry.YOUTUBE_ID) return@withContext Route.YouTube
                val deferred = deferreds[id] ?: continue
                val remaining = (timeoutMs - (System.currentTimeMillis() - startedAt)).coerceAtLeast(1L)
                val result = withTimeoutOrNull(remaining) { deferred.await() }
                when (result) {
                    null -> {
                        circuitBreaker.recordFailure(id)
                        setRouteNote(id, "Skipped: Timed out")
                    }
                    is ExternalResolveResult.Found -> {
                        circuitBreaker.recordSuccess(id)
                        val safe = ModuleUrlGuard.sanitizeStream(result.stream)
                        if (safe == null) {
                            setRouteNote(id, "Skipped: Stream blocked by security guard")
                            continue
                        }
                        if (!accept(safe)) {
                            setRouteNote(id, "Skipped: Unsupported codec on this device")
                            continue
                        }
                        setRouteNote(id, "Playing · ${safe.qualityLabel}")
                        return@withContext Route.External(safe)
                    }
                    is ExternalResolveResult.NotFound -> {
                        circuitBreaker.recordSuccess(id)
                        setRouteNote(id, "Skipped: ${result.reason}")
                    }
                    is ExternalResolveResult.Unavailable -> {
                        circuitBreaker.recordFailure(id)
                        setRouteNote(id, "Skipped: ${result.reason}")
                    }
                    ExternalResolveResult.BitChordAuthRequired -> setRouteNote(id, "Skipped: Requires official BitChord app")
                }
            }
            return@withContext if (registry.youtubeEnabled.value && VibraModuleRegistry.YOUTUBE_ID !in skipIds) {
                Route.YouTube
            } else {
                Route.Exhausted
            }
        } finally {
            deferreds.values.forEach { it.cancel() }
            val healthChanged = asked.any { id ->
                id != VibraModuleRegistry.YOUTUBE_ID &&
                    entriesById[id]?.let { it.module.health() != it.health } == true
            }
            if (healthChanged) {
                registry.refreshAll()
            }
        }
    }

    fun updateDecodedFormat(
        mediaId: String,
        mimeType: String?,
        codecs: String?,
        sampleRateHz: Int?,
        bitrateBps: Int?,
        bitDepth: Int?,
    ) {
        val current = _activeStreamInfo.value[mediaId] ?: return
        val normalizedMime = mimeType?.takeIf { it.isNotBlank() } ?: current.mimeType
        val refinedCodec = codecs?.takeIf { it.isNotBlank() }
            ?: codecFromMime(normalizedMime)
            ?: current.codec
        val updated = current.copy(
            codec = refinedCodec,
            mimeType = normalizedMime,
            sampleRateHz = sampleRateHz?.takeIf { it > 0 } ?: current.sampleRateHz,
            bitDepth = bitDepth?.takeIf { it > 0 } ?: current.bitDepth,
            bitrateBps = bitrateBps?.takeIf { it > 0 } ?: current.bitrateBps,
        )
        if (updated != current) {
            _activeStreamInfo.value = _activeStreamInfo.value + (mediaId to updated)
        }
    }

    private fun setRouteNote(moduleId: String, note: String) {
        _lastRouteNotes.value = _lastRouteNotes.value + (moduleId to note)
    }

    private fun recordStreamInfo(mediaId: String, stream: ExternalAudioStream) {
        _activeStreamInfo.value = _activeStreamInfo.value + (
            mediaId to ActiveExternalStreamInfo(
                sourceId = stream.sourceId,
                sourceLabel = stream.sourceLabel,
                qualityLabel = stream.qualityLabel,
                codec = stream.codec,
                mimeType = mimeFromStream(stream.codec, stream.format),
                sampleRateHz = stream.sampleRateHz,
                bitDepth = stream.bitDepth,
                bitrateBps = stream.bitrateKbps?.times(1000),
                format = stream.format,
            )
            )
    }

    private fun mimeFromStream(codec: String?, format: ExternalStreamFormat): String? =
        when (codec?.uppercase()) {
            "FLAC" -> "audio/flac"
            "ALAC" -> "audio/alac"
            "AAC" -> "audio/mp4a-latm"
            "DOLBY ATMOS" -> "audio/eac3-joc"
            "MP3" -> "audio/mpeg"
            "OPUS" -> "audio/opus"
            "E-AC-3" -> "audio/eac3"
            "AC-3" -> "audio/ac3"
            else -> when (format) {
                ExternalStreamFormat.DASH -> "application/dash+xml"
                ExternalStreamFormat.HLS -> "application/x-mpegURL"
                ExternalStreamFormat.PROGRESSIVE -> null
            }
        }

    private fun codecFromMime(mime: String?): String? =
        when (mime?.substringBefore(';')?.trim()?.lowercase()) {
            "audio/flac" -> "FLAC"
            "audio/alac" -> "ALAC"
            "audio/mp4a-latm", "audio/aac" -> "AAC"
            "audio/eac3-joc" -> "DOLBY ATMOS"
            "audio/mpeg" -> "MP3"
            "audio/opus" -> "Opus"
            "audio/eac3" -> "E-AC-3"
            "audio/ac3" -> "AC-3"
            else -> null
        }

    fun clearStreamInfo(mediaId: String) {
        if (mediaId in _activeStreamInfo.value) {
            _activeStreamInfo.value = _activeStreamInfo.value - mediaId
        }
    }

    companion object {
        private const val TAG = "ExternalSourceRouter"
        private const val PLAYBACK_BUDGET_MS = 12_000L
        private const val DOWNLOAD_BUDGET_MS = 20_000L
        private const val SEARCH_BUDGET_MS = 8_000L
        private const val METADATA_BUDGET_MS = 10_000L
        private const val EXTERNAL_STREAM_CACHE_TTL_MS = 10 * 60 * 1_000L
        private const val MAX_CACHED_EXTERNAL_STREAMS = 64
    }
}
