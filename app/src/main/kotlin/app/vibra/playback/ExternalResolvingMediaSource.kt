/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.playback

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.drm.ExoMediaDrm
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.MediaDrmCallback
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import app.vibra.hybrid.HybridTrackPayload
import app.vibra.hybrid.HybridTrackPlaybackResolver
import app.vibra.hybrid.isHybridAlbumId
import app.vibra.hybrid.isHybridTrackId
import app.vibra.modules.core.ExternalAudioStream
import app.vibra.modules.core.ExternalResolveResult
import app.vibra.modules.core.ExternalSourceRouter
import app.vibra.modules.core.ExternalStreamDrm
import app.vibra.modules.core.ExternalStreamFormat
import app.vibra.modules.core.ExternalTrackQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.extensions.metadata
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.IOException
import java.util.Locale
import java.util.UUID

/**
 * Wraps the native Media3 [MediaSource.Factory] with zero-overhead fast-path:
 * when no external audio module is enabled (and the item isn't an explicit `extsrc:` item),
 * it delegates directly to [baseFactory].
 */
@UnstableApi
class ExternalAwareMediaSourceFactory(
    context: android.content.Context,
    private val baseFactory: MediaSource.Factory,
    private val router: ExternalSourceRouter,
    private val database: MusicDatabase,
    private val baseOkHttpClient: OkHttpClient,
    private val isMetered: () -> Boolean,
    private val isLocallyAvailable: (String) -> Boolean = { false },
    private val backgroundUpgradeScope: (mediaId: String) -> CoroutineScope = {
        CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + Dispatchers.IO +
                app.vibra.diagnostics.VibraHealthLogger.exceptionHandler("ExternalResolvingMediaSource"),
        )
    },
    private val onLateExternalStreamReady: (mediaId: String, stream: ExternalAudioStream) -> Unit = { _, _ -> },
    private val hybridTrackResolver: HybridTrackPlaybackResolver? = null,
    private val onHybridTrackResolved: (hybridTrackId: String, resolvedVideoId: String) -> Unit = { _, _ -> },
    private val localPlaybackOverrideStore: LocalPlaybackOverrideStore? = null,
    private val localPlaybackMatchTracker: LocalPlaybackMatchTracker? = null,
    private val isPreferLocalFilesEnabled: () -> Boolean = { false },
    private val onLocalFileMatched: (mediaId: String) -> Unit = {},
) : MediaSource.Factory {

    private val appContext: android.content.Context = context.applicationContext

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory =
        apply { baseFactory.setDrmSessionManagerProvider(drmSessionManagerProvider) }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory =
        apply { baseFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy) }

    override fun getSupportedTypes(): IntArray = baseFactory.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val scheme = mediaItem.localConfiguration?.uri?.scheme?.lowercase(Locale.US)
        val isLocal = scheme == "content" || scheme == "file" || scheme == "android.resource"
        val cacheKey = mediaItem.localConfiguration?.customCacheKey ?: mediaItem.mediaId
        val isPinnedExternal = mediaItem.mediaId.startsWith(EXT_PREFIX)
        val isHybridTrack = mediaItem.mediaId.isHybridTrackId()
        if (isLocal) {
            if (cacheKey.isNotBlank()) {
                localPlaybackMatchTracker?.clear(cacheKey)
                router.clearStreamInfo(cacheKey)
            }
            return baseFactory.createMediaSource(mediaItem)
        }
        val storeLoaded = localPlaybackOverrideStore?.isLoaded == true
        val localOverride = if (cacheKey.isNotBlank() && storeLoaded) localPlaybackOverrideStore?.peekOverride(cacheKey) else null
        val shouldCheckLocalMatch =
            !isPinnedExternal &&
                localOverride !is LocalPlaybackOverride.ForceRemote &&
                (
                    (localPlaybackOverrideStore != null && !storeLoaded) ||
                        localOverride is LocalPlaybackOverride.UseLocal ||
                        isPreferLocalFilesEnabled()
                )
        // Seamless hot-swap: if MusicService staged a validated higher-quality external stream, use it directly.
        if (cacheKey.isNotBlank()) {
            router.consumeHotSwapStream(cacheKey)?.let { staged ->
                localPlaybackMatchTracker?.clear(cacheKey)
                return buildDirectExternalMediaSource(mediaItem, cacheKey, staged)
            }
        }
        // Rollback or local-first fast path: 0ms network wait for downloaded/cached or rolled-back tracks.
        // Hybrid tracks (`hybridtrk:`) and tracks eligible for local-library matching pass through ExternalResolvingMediaSource.
        if (!isHybridTrack &&
            !shouldCheckLocalMatch &&
            ((!isPinnedExternal && cacheKey.isNotBlank() && (router.isRollbackBlocked(cacheKey) || isLocallyAvailable(cacheKey))) ||
                (!isPinnedExternal && !router.hasActiveAudioSources()))
        ) {
            if (cacheKey.isNotBlank()) {
                localPlaybackMatchTracker?.clear(cacheKey)
                router.clearStreamInfo(cacheKey)
            }
            return baseFactory.createMediaSource(mediaItem)
        }
        return ExternalResolvingMediaSource(
            appContext = appContext,
            originalMediaItem = mediaItem,
            baseFactory = baseFactory,
            externalFactoryProvider = ::buildExternalFactory,
            router = router,
            database = database,
            isMetered = isMetered,
            isLocallyAvailable = isLocallyAvailable,
            backgroundUpgradeScope = backgroundUpgradeScope,
            onLateExternalStreamReady = onLateExternalStreamReady,
            hybridTrackResolver = hybridTrackResolver,
            onHybridTrackResolved = onHybridTrackResolved,
            localPlaybackOverrideStore = localPlaybackOverrideStore,
            localPlaybackMatchTracker = localPlaybackMatchTracker,
            isPreferLocalFilesEnabled = isPreferLocalFilesEnabled,
            onLocalFileMatched = onLocalFileMatched,
        )
    }

    private fun buildDirectExternalMediaSource(
        originalMediaItem: MediaItem,
        mediaId: String,
        stream: ExternalAudioStream,
    ): MediaSource {
        val builder = originalMediaItem.buildUpon()
            .setUri(Uri.parse(stream.url))
            .setCustomCacheKey("ext:${stream.sourceId}:$mediaId")
        val cleanUrl = stream.url.substringBefore('?')
        when {
            stream.format == ExternalStreamFormat.DASH || cleanUrl.endsWith(".mpd", ignoreCase = true) ->
                builder.setMimeType(MimeTypes.APPLICATION_MPD)
            stream.format == ExternalStreamFormat.HLS || cleanUrl.endsWith(".m3u8", ignoreCase = true) ->
                builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        val drmManager = (stream.drm as? ExternalStreamDrm.Widevine)?.let(::buildWidevineManagerStatic)
        val factory = buildExternalFactory(stream.headers, drmManager)
        return factory.createMediaSource(builder.build())
    }

    private fun buildExternalFactory(
        headers: Map<String, String>,
        drmManager: DrmSessionManager?,
    ): MediaSource.Factory {
        val httpFactory = OkHttpDataSource.Factory(baseOkHttpClient).apply {
            if (headers.isNotEmpty()) setDefaultRequestProperties(headers)
        }
        val dataFactory: DataSource.Factory = DefaultDataSource.Factory(appContext, httpFactory)
        return DefaultMediaSourceFactory(dataFactory)
            .setLoadErrorHandlingPolicy(PlaybackLoadErrorPolicy())
            .apply {
                if (drmManager != null) {
                    setDrmSessionManagerProvider { drmManager }
                }
            }
    }

    companion object {
        const val EXT_PREFIX = "extsrc:"
    }
}

@UnstableApi
private class ExternalResolvingMediaSource(
    private val appContext: android.content.Context,
    private val originalMediaItem: MediaItem,
    private val baseFactory: MediaSource.Factory,
    private val externalFactoryProvider: (Map<String, String>, DrmSessionManager?) -> MediaSource.Factory,
    private val router: ExternalSourceRouter,
    private val database: MusicDatabase,
    private val isMetered: () -> Boolean,
    private val isLocallyAvailable: (String) -> Boolean,
    private val backgroundUpgradeScope: (mediaId: String) -> CoroutineScope,
    private val onLateExternalStreamReady: (mediaId: String, stream: ExternalAudioStream) -> Unit,
    private val hybridTrackResolver: HybridTrackPlaybackResolver?,
    private val onHybridTrackResolved: (hybridTrackId: String, resolvedVideoId: String) -> Unit,
    private val localPlaybackOverrideStore: LocalPlaybackOverrideStore?,
    private val localPlaybackMatchTracker: LocalPlaybackMatchTracker?,
    private val isPreferLocalFilesEnabled: () -> Boolean,
    private val onLocalFileMatched: (mediaId: String) -> Unit,
) : CompositeMediaSource<Void>() {

    private var innerMediaSource: MediaSource? = null
    private var timeline: Timeline? = null
    @Volatile private var fetchError: IOException? = null
    private var fetchScope = CoroutineScope(Dispatchers.IO + Job())
    @Volatile private var playbackHandler: Handler? = null
    @Volatile private var generation = 0

    override fun prepareSourceInternal(mediaTransferListener: androidx.media3.datasource.TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        playbackHandler = Handler(Looper.myLooper() ?: Looper.getMainLooper())
        val gen = ++generation
        fetchScope.cancel()
        fetchScope = CoroutineScope(Dispatchers.IO + Job())
        fetchError = null

        fetchScope.launch {
            try {
                val mediaId = originalMediaItem.mediaId
                if (mediaId.startsWith(ExternalAwareMediaSourceFactory.EXT_PREFIX)) {
                    localPlaybackMatchTracker?.clear(mediaId)
                    resolvePinned(gen, mediaId)
                    return@launch
                }

                // Vibra: check user override or quality-prioritized local library match before any network/remote resolution.
                val localMatch = resolveLocalLibraryMatch(mediaId)
                if (localMatch != null) {
                    router.clearStreamInfo(mediaId)
                    localPlaybackMatchTracker?.markActive(
                        ActiveLocalPlaybackMatch(
                            mediaId = mediaId,
                            localSongId = localMatch.localSong.id,
                            localTitle = localMatch.localSong.title,
                            localArtist = localMatch.localSong.artists.joinToString { it.name }.takeIf { it.isNotBlank() },
                            qualityBadge = localMatch.qualityRank.badgeLabel,
                            isManual = localMatch.isManual,
                        ),
                    )
                    onLocalFileMatched(mediaId)
                    val localItem =
                        originalMediaItem
                            .buildUpon()
                            .setUri(Uri.parse(localMatch.localSong.id))
                            .setCustomCacheKey(null)
                            .build()
                    prepareInner(gen, baseFactory, localItem)
                    return@launch
                } else {
                    localPlaybackMatchTracker?.clear(mediaId)
                }

                if (mediaId.isHybridTrackId()) {
                    resolveHybridTrack(gen, mediaId)
                    return@launch
                }

                val cacheKey = originalMediaItem.localConfiguration?.customCacheKey ?: mediaId
                if ((cacheKey.isNotBlank() && (router.isRollbackBlocked(cacheKey) || isLocallyAvailable(cacheKey))) ||
                    !router.hasActiveAudioSources()
                ) {
                    if (cacheKey.isNotBlank()) router.clearStreamInfo(cacheKey)
                    prepareInner(gen, baseFactory, originalMediaItem)
                    return@launch
                }

                val query = buildQuery(mediaId)
                if (query == null) {
                    prepareInner(gen, baseFactory, originalMediaItem)
                    return@launch
                }

                val upgradeScope = backgroundUpgradeScope(mediaId)
                val hedged = externalRouteResult {
                    router.routePlaybackHedged(
                        mediaId = mediaId,
                        query = query,
                        backgroundScope = upgradeScope,
                        isMetered = isMetered(),
                    )
                }.getOrElse {
                    Timber.w(it, "External route failed for %s", mediaId)
                    if (router.isYouTubeEnabled()) ExternalSourceRouter.HedgedRoute.ImmediateYouTube else ExternalSourceRouter.HedgedRoute.Exhausted
                }

                when (hedged) {
                    is ExternalSourceRouter.HedgedRoute.ImmediateExternal -> prepareExternalStream(gen, mediaId, hedged.stream)
                    ExternalSourceRouter.HedgedRoute.ImmediateYouTube -> prepareInner(gen, baseFactory, originalMediaItem)
                    is ExternalSourceRouter.HedgedRoute.YouTubeWithBackgroundUpgrade -> {
                        // Soft deadline elapsed: start fast YouTube fallback immediately while plugin continues up to 14s.
                        prepareInner(gen, baseFactory, originalMediaItem)
                        upgradeScope.launch {
                            val lateStream = runCatching { hedged.upgrade.await() }.getOrNull() ?: return@launch
                            onLateExternalStreamReady(mediaId, lateStream)
                        }
                    }
                    ExternalSourceRouter.HedgedRoute.Exhausted -> {
                        reportFetchError(gen, IOException("No external or YouTube source available"))
                    }
                }
            } catch (cancelled: CancellationException) {
                if (!isActive || gen != generation) throw cancelled
                Timber.w(cancelled, "External/hybrid media source resolution cancelled for %s", originalMediaItem.mediaId)
                reportFetchError(gen, IOException(cancelled.message ?: "Media source resolution cancelled", cancelled))
            } catch (error: Throwable) {
                Timber.w(error, "Failed to resolve external/hybrid media source for %s", originalMediaItem.mediaId)
                if (isActive && gen == generation) {
                    val ioError = (error as? IOException) ?: IOException(error.message ?: "Media source resolution failed", error)
                    reportFetchError(gen, ioError)
                }
            }
        }
    }

    private suspend fun resolveLocalLibraryMatch(mediaId: String): LocalMatchResult? {
        if (mediaId.isBlank()) return null
        val override = localPlaybackOverrideStore?.getOverride(mediaId)
        if (override is LocalPlaybackOverride.ForceRemote) return null
        val autoEnabled = isPreferLocalFilesEnabled()
        if (override == null && !autoEnabled) return null

        if (override is LocalPlaybackOverride.UseLocal) {
            val manualSong =
                runCatching { database.getSongByIdBlocking(override.localSongId) }
                    .getOrNull()
                    ?.takeIf { it.song.isLocal }
                    ?: return null
            if (!isReadableLocalUri(manualSong.id)) return null
            return LocalMatchResult(
                localSong = manualSong,
                isManual = true,
                score = 1.0,
                qualityRank = LocalLibraryPlaybackMatcher.rankLocalSongQuality(manualSong),
            )
        }

        val query = buildQuery(mediaId) ?: return null
        val localSongs = runCatching { database.localSongs().first() }.getOrDefault(emptyList())
        if (localSongs.isEmpty()) return null
        val match =
            LocalLibraryPlaybackMatcher.findMatch(
                targetMediaId = mediaId,
                title = query.title,
                artists = query.artists,
                durationSeconds = query.durationMs?.div(1_000L)?.toInt(),
                localSongs = localSongs,
                autoMatchEnabled = autoEnabled,
                override = null,
            ) ?: return null
        return match.takeIf { isReadableLocalUri(it.localSong.id) }
    }

    private fun isReadableLocalUri(rawUri: String): Boolean =
        runCatching {
            val uri = Uri.parse(rawUri)
            when (uri.scheme?.lowercase(Locale.US)) {
                "content" -> appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
                "file" -> uri.path?.let { java.io.File(it).canRead() } ?: false
                else -> false
            }
        }.getOrDefault(false)

    private suspend fun resolveHybridTrack(gen: Int, mediaId: String) {
        val meta = originalMediaItem.metadata
        val query = buildQuery(mediaId)

        // 1. If external audio plugins are active, try hedged routing first (e.g. lossless plugins).
        var pendingUpgradeScope: CoroutineScope? = null
        var pendingUpgrade: kotlinx.coroutines.Deferred<ExternalAudioStream?>? = null
        if (query != null && router.hasActiveAudioSources()) {
            val upgradeScope = backgroundUpgradeScope(mediaId)
            val hedged =
                externalRouteResult {
                    router.routePlaybackHedged(
                        mediaId = mediaId,
                        query = query,
                        backgroundScope = upgradeScope,
                        isMetered = isMetered(),
                    )
                }.getOrNull()
            when (hedged) {
                is ExternalSourceRouter.HedgedRoute.ImmediateExternal -> {
                    prepareExternalStream(gen, mediaId, hedged.stream)
                    return
                }
                is ExternalSourceRouter.HedgedRoute.YouTubeWithBackgroundUpgrade -> {
                    pendingUpgradeScope = upgradeScope
                    pendingUpgrade = hedged.upgrade
                }
                else -> Unit
            }
        }

        // 2. Lazy fail-closed YouTube resolution (FILTER_SONG -> FILTER_VIDEO fallback) ONLY on play.
        val resolver = hybridTrackResolver
        val match = if (resolver != null && meta != null) resolver.resolve(meta) else null
        if (match == null || match.videoId.isBlank()) {
            // Fail-closed on YTM: if an external lossless plugin is still resolving, await it before failing.
            val fallbackStream = pendingUpgrade?.let { runCatching { it.await() }.getOrNull() }
            if (fallbackStream != null) {
                prepareExternalStream(gen, mediaId, fallbackStream)
                return
            }
            reportFetchError(
                gen,
                IOException(
                    if (resolver == null || meta == null) {
                        "Hybrid track resolver unavailable"
                    } else {
                        "No matching YouTube Music stream for hybrid track"
                    },
                ),
            )
            return
        }
        onHybridTrackResolved(mediaId, match.videoId)
        val resolvedItem =
            originalMediaItem
                .buildUpon()
                .setUri(match.videoId)
                .setCustomCacheKey(match.videoId)
                .build()
        prepareInner(gen, baseFactory, resolvedItem)

        // Only launch late hot-swap AFTER YouTube playback has been prepared cleanly.
        val lateUpgrade = pendingUpgrade
        val lateScope = pendingUpgradeScope
        if (lateUpgrade != null && lateScope != null) {
            lateScope.launch {
                val lateStream = runCatching { lateUpgrade.await() }.getOrNull() ?: return@launch
                onLateExternalStreamReady(mediaId, lateStream)
            }
        }
    }

    private suspend fun resolvePinned(gen: Int, mediaId: String) {
        val rest = mediaId.removePrefix(ExternalAwareMediaSourceFactory.EXT_PREFIX)
        val sep = rest.indexOf(':')
        if (sep <= 0) {
            reportFetchError(gen, IOException("Invalid external track id"))
            return
        }
        val moduleId = rest.substring(0, sep)
        val trackId = rest.substring(sep + 1)
        val directUrl = originalMediaItem.localConfiguration?.uri?.toString()
            ?.takeIf { it.startsWith("http", ignoreCase = true) }
        when (val res = router.resolvePinned(mediaId, moduleId, trackId, directUrl, isMetered())) {
            is ExternalResolveResult.Found -> prepareExternalStream(gen, mediaId, res.stream)
            is ExternalResolveResult.NotFound -> reportFetchError(gen, IOException(res.reason))
            is ExternalResolveResult.Unavailable -> reportFetchError(gen, IOException(res.reason))
            ExternalResolveResult.BitChordAuthRequired -> reportFetchError(gen, IOException("Requires official BitChord app"))
        }
    }

    private fun prepareExternalStream(gen: Int, mediaId: String, stream: ExternalAudioStream) {
        val builder = originalMediaItem.buildUpon()
            .setUri(Uri.parse(stream.url))
            .setCustomCacheKey("ext:${stream.sourceId}:$mediaId")

        val cleanUrl = stream.url.substringBefore('?')
        when {
            stream.format == ExternalStreamFormat.DASH || cleanUrl.endsWith(".mpd", ignoreCase = true) ->
                builder.setMimeType(MimeTypes.APPLICATION_MPD)
            stream.format == ExternalStreamFormat.HLS || cleanUrl.endsWith(".m3u8", ignoreCase = true) ->
                builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }

        val handler = playbackHandler ?: Handler(Looper.getMainLooper())
        handler.post {
            if (gen != generation) return@post
            val drmManager = (stream.drm as? ExternalStreamDrm.Widevine)?.let(::buildWidevineManager)
            val factory = externalFactoryProvider(stream.headers, drmManager)
            val source = factory.createMediaSource(builder.build())
            innerMediaSource = source
            prepareChildSource(null, source)
        }
    }

    private fun reportFetchError(gen: Int, error: IOException) {
        val handler = playbackHandler ?: Handler(Looper.getMainLooper())
        handler.post {
            if (gen != generation) return@post
            fetchError = error
        }
    }

    private fun prepareInner(gen: Int, factory: MediaSource.Factory, item: MediaItem) {
        val handler = playbackHandler ?: Handler(Looper.getMainLooper())
        handler.post {
            if (gen != generation) return@post
            val source = factory.createMediaSource(item)
            innerMediaSource = source
            prepareChildSource(null, source)
        }
    }

    private fun buildWidevineManager(widevine: ExternalStreamDrm.Widevine): DrmSessionManager? =
        buildWidevineManagerStatic(widevine)

    private suspend fun buildQuery(mediaId: String): ExternalTrackQuery? {
        val isHybrid = mediaId.isHybridTrackId()
        val effectiveVideoId = mediaId.takeUnless { isHybrid }
        originalMediaItem.metadata?.let { itemMeta ->
            val title = itemMeta.title.trim()
            if (title.isNotEmpty()) {
                val hybridPayload =
                    if (isHybrid) {
                        lookupHybridTrackPayload(
                            hybridTrackId = mediaId,
                            hybridAlbumId = itemMeta.album?.id,
                        )
                    } else {
                        null
                    }
                val cleanArtists =
                    itemMeta.artists
                        .map { it.name.trim() }
                        .filter { it.isNotEmpty() }
                        .ifEmpty { hybridPayload?.artists.orEmpty().map { it.trim() }.filter { it.isNotEmpty() } }
                val durationMs =
                    itemMeta.duration.takeIf { it > 0 }?.times(1_000L)
                        ?: hybridPayload?.durationSec?.takeIf { it > 0 }?.times(1_000L)
                return ExternalTrackQuery(
                    title = title,
                    artists = cleanArtists,
                    album = itemMeta.album?.title?.takeIf { it.isNotBlank() },
                    durationMs = durationMs,
                    isrc = hybridPayload?.isrc?.takeIf { it.isNotBlank() },
                    videoId = effectiveVideoId,
                )
            }
        }
        val meta = originalMediaItem.mediaMetadata
        val metaTitle = meta.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val metaArtist = meta.artist?.toString()?.takeIf { it.isNotBlank() }
        if (metaTitle != null) {
            val artists = metaArtist
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            return ExternalTrackQuery(
                title = metaTitle,
                artists = artists,
                album = meta.albumTitle?.toString()?.takeIf { it.isNotBlank() },
                videoId = effectiveVideoId,
            )
        }
        if (isHybrid) return null
        val dbSong = runCatching { database.getSongByIdBlocking(mediaId) }.getOrNull() ?: return null
        return ExternalTrackQuery(
            title = dbSong.song.title,
            artists = dbSong.artists.map { it.name },
            album = dbSong.album?.title,
            durationMs = dbSong.song.duration.takeIf { it > 0 }?.times(1000L),
            videoId = mediaId,
        )
    }

    private suspend fun lookupHybridTrackPayload(
        hybridTrackId: String,
        hybridAlbumId: String?,
    ): HybridTrackPayload? {
        if (!hybridAlbumId.isHybridAlbumId()) return null
        val entity =
            runCatching { database.metadataEnrichment.getHybridAlbum(hybridAlbumId!!) }.getOrNull()
                ?: return null
        val tracks =
            runCatching { HYBRID_JSON.decodeFromString<List<HybridTrackPayload>>(entity.tracksJson) }
                .getOrNull()
                ?: return null
        return tracks.firstOrNull { it.hybridTrackId == hybridTrackId }
    }

    override fun maybeThrowSourceInfoRefreshError() {
        fetchError?.let { throw it }
        super.maybeThrowSourceInfoRefreshError()
    }

    override fun onChildSourceInfoRefreshed(
        childSourceId: Void?,
        mediaSource: MediaSource,
        newTimeline: Timeline,
    ) {
        timeline = newTimeline
        refreshSourceInfo(newTimeline)
    }

    override fun createPeriod(id: MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
        checkNotNull(innerMediaSource).createPeriod(id, allocator, startPositionUs)

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        innerMediaSource?.releasePeriod(mediaPeriod)
    }

    override fun releaseSourceInternal() {
        generation++
        fetchScope.cancel()
        innerMediaSource = null
        timeline = null
        super.releaseSourceInternal()
    }

    override fun getMediaItem(): MediaItem = originalMediaItem

    private companion object {
        val HYBRID_JSON = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }
    }
}

internal suspend fun <T> externalRouteResult(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }

@UnstableApi
private fun buildWidevineManagerStatic(widevine: ExternalStreamDrm.Widevine): DrmSessionManager? =
    runCatching {
        val callback = object : MediaDrmCallback {
            override fun executeProvisionRequest(
                uuid: UUID,
                request: ExoMediaDrm.ProvisionRequest,
            ): MediaDrmCallback.Response = throw UnsupportedOperationException("Widevine provisioning not supported")

            override fun executeKeyRequest(
                uuid: UUID,
                request: ExoMediaDrm.KeyRequest,
            ): MediaDrmCallback.Response =
                MediaDrmCallback.Response(widevine.acquireLicense(request.data))
        }
        DefaultDrmSessionManager.Builder()
            .setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
            .build(callback)
    }.onFailure {
        Timber.w(it, "Failed to initialize Widevine DrmSessionManager")
    }.getOrNull()
