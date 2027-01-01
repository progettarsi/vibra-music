/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.metadata

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import app.vibra.canvas.AppleArtistArt
import app.vibra.canvas.AppleArtistArtRepository
import app.vibra.diagnostics.VibraHealthLogger
import app.vibra.metadata.db.EnrichmentAndHybridDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.SpotifyMapper
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Provider hook interface so [MetadataEnrichmentRegistry] stays cleanly unit-testable. */
interface MetadataEnrichmentProvider {
    suspend fun fetchArtist(
        browseId: String,
        artistName: String,
        catalogueTitles: Collection<String>,
    ): EnrichedMetadata?

    suspend fun fetchAlbum(
        albumId: String,
        albumTitle: String,
        artistName: String,
        includeMotion: Boolean,
    ): EnrichedMetadata?
}

/**
 * Default multi-provider enrichment pipeline enforcing strict quality priority:
 * `APPLE_MUSIC (30) > SPOTIFY (20) > YTM (10)`.
 * Spotify is queried only as an opportunistic fallback when [Spotify.isAuthenticated] is true.
 */
@Singleton
class DefaultMetadataEnrichmentProvider
    @Inject
    constructor(
        private val appleCatalogClient: AppleCatalogClient,
    ) : MetadataEnrichmentProvider {
        override suspend fun fetchArtist(
            browseId: String,
            artistName: String,
            catalogueTitles: Collection<String>,
        ): EnrichedMetadata? {
            val entityKey = MetadataNormalization.artistEntityKey(browseId)
            val alias = MetadataNormalization.artistLookupAlias(artistName)

            // 1. Apple Music (priority 30, works for 100% of users without login)
            val appleArt: AppleArtistArt? =
                if (catalogueTitles.isNotEmpty()) {
                    runCatchingCancellable {
                        AppleArtistArtRepository.shared.artFor(
                            browseId = browseId,
                            artistName = artistName,
                            catalogueTitles = catalogueTitles,
                        )
                    }.getOrNull()
                } else {
                    AppleArtistArtRepository.shared.cached(browseId)
                }

            if (appleArt != null && appleArt.heroUrl.isNotBlank()) {
                return EnrichedMetadata(
                    entityKey = entityKey,
                    entityType = EnrichmentEntityType.ARTIST,
                    lookupAlias = alias,
                    source = EnrichmentSource.APPLE_MUSIC,
                    imageUrl = appleArt.heroUrl,
                    animatedArtworkUrl = appleArt.videoUrl,
                    logoUrl = appleArt.logoUrl,
                    logoAspect = appleArt.logoAspect,
                    externalId = appleArt.appleArtistId.toString(),
                    bgColor = appleArt.background,
                    accentColor = appleArt.accent,
                )
            }

            // 2. Spotify fallback (priority 20, only when user is authenticated)
            if (Spotify.isAuthenticated()) {
                val spotifyUrl =
                    runCatchingCancellable {
                        val search = Spotify.search(query = artistName, types = listOf("artist"), limit = 5).getOrNull()
                        val best =
                            search?.artists?.items?.firstOrNull { candidate ->
                                MetadataNormalization.artistsMatchSafely(artistName, candidate.name) &&
                                    candidate.images.isNotEmpty()
                            }
                        best?.let { artist ->
                            val url = artist.images.maxByOrNull { it.width ?: 0 }?.url
                            if (!url.isNullOrBlank()) artist.id to url else null
                        }
                    }.getOrNull()
                if (spotifyUrl != null) {
                    return EnrichedMetadata(
                        entityKey = entityKey,
                        entityType = EnrichmentEntityType.ARTIST,
                        lookupAlias = alias,
                        source = EnrichmentSource.SPOTIFY,
                        imageUrl = spotifyUrl.second,
                        externalId = spotifyUrl.first,
                    )
                }
            }
            return null
        }

        override suspend fun fetchAlbum(
            albumId: String,
            albumTitle: String,
            artistName: String,
            includeMotion: Boolean,
        ): EnrichedMetadata? {
            val entityKey = MetadataNormalization.albumEntityKey(albumId)
            val alias = MetadataNormalization.albumLookupAlias(artistName, albumTitle)

            // 1. Apple Music (priority 30, login-free)
            val apple =
                runCatchingCancellable {
                    appleCatalogClient.lookupAlbumEnrichment(
                        albumTitle = albumTitle,
                        artistName = artistName,
                        includeMotion = includeMotion,
                    )
                }.getOrNull()
            if (apple != null && apple.coverUrl.isNotBlank()) {
                return EnrichedMetadata(
                    entityKey = entityKey,
                    entityType = EnrichmentEntityType.ALBUM,
                    lookupAlias = alias,
                    source = EnrichmentSource.APPLE_MUSIC,
                    imageUrl = apple.coverUrl,
                    animatedArtworkUrl = apple.motionUrl,
                    animatedFallbackUrl = apple.motionFallbackUrl,
                    animatedPortraitUrl = apple.motionPortraitUrl,
                    externalId = apple.appleAlbumId,
                )
            }

            // 2. Spotify fallback (priority 20, only if authenticated)
            if (Spotify.isAuthenticated()) {
                val spotifyHit =
                    runCatchingCancellable {
                        val search =
                            Spotify.search(
                                query = "$artistName $albumTitle",
                                types = listOf("album"),
                                limit = 5,
                            ).getOrNull()
                        val best =
                            search?.albums?.items?.firstOrNull { candidate ->
                                val candArtist = candidate.artists.firstOrNull()?.name.orEmpty()
                                MetadataNormalization.artistsMatchSafely(artistName, candArtist) &&
                                    MetadataNormalization.titlesMatchSafely(albumTitle, candidate.name) &&
                                    candidate.images.isNotEmpty()
                            }
                        best?.let { album ->
                            val url =
                                album.images.maxByOrNull { it.width ?: 0 }?.url
                                    ?: album.images.firstOrNull()?.url
                            if (!url.isNullOrBlank()) album.id to url else null
                        }
                    }.getOrNull()
                if (spotifyHit != null) {
                    return EnrichedMetadata(
                        entityKey = entityKey,
                        entityType = EnrichmentEntityType.ALBUM,
                        lookupAlias = alias,
                        source = EnrichmentSource.SPOTIFY,
                        imageUrl = spotifyHit.second,
                        externalId = spotifyHit.first,
                    )
                }
            }
            return null
        }

        private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
            try {
                Result.success(block())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Result.failure(t)
            }
    }

/**
 * Global persistent single source of truth for enriched artwork and visual metadata across VIBRA.
 *
 * Architecture guarantees:
 * - **Single Source of Truth**: stored solely in `metadata_enrichment` Room table; never mutates
 *   `ArtistEntity` or `AlbumEntity` (zero cascading Room invalidations across Home/Library).
 * - **Strict Priority**: `APPLE_MUSIC (30) > SPOTIFY (20) > YTM (10) > NEGATIVE (0)`.
 * - **Reactive O(1) Memory Map with Batched StateFlow Updates**: multiple rapid writes are coalesced
 *   into a single map publication instead of copying the map on every single row.
 * - **Non-Blocking UI & Anti Rate-Limit**: synchronous `peek*` at frame 0, `inFlight` deduplication
 *   per `entityKey`, `Semaphore(3)` concurrency cap, and 6-hour negative cache.
 * - **Animated Artwork Isolation**: `peekImageUrl`/`observeImageUrl` ONLY ever return static image URLs;
 *   animated URLs are exposed exclusively through [peekAnimatedArtwork] for Detail and Player views.
 */
@Singleton
class MetadataEnrichmentRegistry internal constructor(
    private val dao: EnrichmentAndHybridDao?,
    private val provider: MetadataEnrichmentProvider,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val hitTtlMs: Long = DEFAULT_HIT_TTL_MS,
    private val negativeTtlMs: Long = DEFAULT_NEGATIVE_TTL_MS,
    private val batchFlushWindowMs: Long = DEFAULT_BATCH_FLUSH_MS,
    maxConcurrentRequests: Int = MAX_CONCURRENT_REQUESTS,
    preloadOnInit: Boolean = true,
) {
    @Inject
    constructor(
        database: MusicDatabase,
        provider: DefaultMetadataEnrichmentProvider,
    ) : this(
        dao = database.metadataEnrichment,
        provider = provider,
    )

    private val scope =
        CoroutineScope(
            SupervisorJob() + ioDispatcher + VibraHealthLogger.exceptionHandler("MetadataEnrichmentRegistry"),
        )

    private val _entries = MutableStateFlow<Map<String, EnrichedMetadata>>(emptyMap())
    val entries: StateFlow<Map<String, EnrichedMetadata>> = _entries.asStateFlow()

    private val _revision = mutableIntStateOf(0)

    /** Monotonic Compose snapshot revision incremented only when enriched entries are published. */
    val revision: Int
        get() = _revision.intValue

    /** Secondary O(1) index from normalized `lookupAlias` -> `entityKey`. */
    private val aliasIndex = ConcurrentHashMap<String, String>()

    /** Pending map mutations buffered for batched StateFlow emission. */
    private val batchLock = Any()
    private val pendingMutations = LinkedHashMap<String, EnrichedMetadata>()
    private var flushJob: Job? = null

    /** Deduplication of active network lookups per entityKey. */
    private val inFlight = ConcurrentHashMap<String, Deferred<EnrichedMetadata?>>()
    private val networkSemaphore = Semaphore(permits = maxConcurrentRequests)

    init {
        if (preloadOnInit && dao != null) {
            scope.launch {
                runCatching {
                    val now = clock()
                    val rows = dao.getAllValidEnrichments(now)
                    if (rows.isNotEmpty()) {
                        val loaded = LinkedHashMap<String, EnrichedMetadata>(rows.size)
                        for (row in rows) {
                            val model = EnrichedMetadata.fromEntity(row)
                            loaded[model.entityKey] = model
                            model.lookupAlias?.let { alias ->
                                aliasIndex[alias] = model.entityKey
                            }
                        }
                        synchronized(batchLock) {
                            // Merge any records written before preload completed (keeping higher priority / newer).
                            val merged = LinkedHashMap<String, EnrichedMetadata>(loaded.size + _entries.value.size)
                            merged.putAll(loaded)
                            for ((k, v) in _entries.value) {
                                val existing = merged[k]
                                if (existing == null || shouldAccept(existing, v, now)) {
                                    merged[k] = v
                                }
                            }
                            _entries.value = merged
                            bumpRevision()
                        }
                    }
                    dao.pruneExpiredEnrichments(now)
                }
            }
        }
    }

    // ── O(1) Synchronous Lookups (Frame 0, Zero Blocking) ────────────────

    fun peek(
        entityKey: String?,
        lookupAlias: String? = null,
    ): EnrichedMetadata? {
        val now = clock()
        val map = _entries.value
        val byKey = entityKey?.let { map[it] }?.takeIf { !it.isExpired(now) }
        if (byKey != null) return byKey
        if (!lookupAlias.isNullOrBlank()) {
            val mappedKey = aliasIndex[lookupAlias]
            val byAlias = mappedKey?.let { map[it] }?.takeIf { !it.isExpired(now) }
            if (byAlias != null) return byAlias
        }
        return null
    }

    /** Static image URL only (never animated video URLs — safe for Home/Search/Library/MiniPlayer). */
    fun peekImageUrl(
        entityKey: String?,
        lookupAlias: String? = null,
    ): String? {
        val entry = peek(entityKey, lookupAlias) ?: return null
        if (entry.source == EnrichmentSource.NEGATIVE) return null
        return entry.imageUrl?.takeIf { it.isNotBlank() }
    }

    /** Animated artwork triple — MUST ONLY be used in Detail screens and Full Player. */
    fun peekAnimatedArtwork(
        entityKey: String?,
        lookupAlias: String? = null,
    ): Triple<String, String?, String?>? {
        val entry = peek(entityKey, lookupAlias) ?: return null
        val primary = entry.animatedArtworkUrl?.takeIf { it.isNotBlank() } ?: return null
        return Triple(primary, entry.animatedFallbackUrl, entry.animatedPortraitUrl)
    }

    /**
     * Reactive per-entity static image URL selector.
     * Only emits when this specific entity's resolved static image URL changes,
     * so Compose recomposes strictly the affected card (zero list-wide churn).
     */
    fun observeImageUrl(
        entityKey: String?,
        lookupAlias: String? = null,
    ): Flow<String?> =
        entries
            .map { map ->
                val now = clock()
                val resolved =
                    entityKey?.let { map[it] }?.takeIf { !it.isExpired(now) }
                        ?: lookupAlias?.let { aliasIndex[it] }?.let { map[it] }?.takeIf { !it.isExpired(now) }
                if (resolved == null || resolved.source == EnrichmentSource.NEGATIVE) {
                    null
                } else {
                    resolved.imageUrl?.takeIf { it.isNotBlank() }
                }
            }.distinctUntilChanged()

    // ── Write / Record API (Strict Priority + Batched StateFlow) ─────────

    /**
     * Records a single enrichment candidate if it strictly respects quality precedence
     * (`APPLE_MUSIC > SPOTIFY > YTM`) or replaces an expired entry.
     *
     * @param immediateFlush when true (e.g. active detail screen just resolved artwork),
     *        flushes the StateFlow immediately so returning to Home reflects it at 0ms.
     */
    fun record(
        candidate: EnrichedMetadata,
        immediateFlush: Boolean = false,
    ): Boolean {
        val accepted = stageCandidate(candidate) ?: return false
        if (immediateFlush || batchFlushWindowMs <= 0L) {
            flushPendingBatch()
        } else {
            scheduleBatchedFlush()
        }
        persistAsync(listOf(accepted))
        return true
    }

    /**
     * Records multiple enrichment candidates atomically in a single StateFlow map copy
     * and a single batched Room transaction.
     */
    fun recordBatch(candidates: Collection<EnrichedMetadata>): Int {
        if (candidates.isEmpty()) return 0
        val acceptedList = ArrayList<EnrichedMetadata>(candidates.size)
        for (candidate in candidates) {
            stageCandidate(candidate)?.let { acceptedList.add(it) }
        }
        if (acceptedList.isEmpty()) return 0
        flushPendingBatch()
        persistAsync(acceptedList)
        return acceptedList.size
    }

    /** Convenience hook for [ArtistViewModel] once [AppleArtistArtRepository] succeeds. */
    fun recordAppleArtistArt(
        browseId: String,
        artistName: String,
        art: AppleArtistArt,
    ) {
        if (browseId.isBlank() || art.heroUrl.isBlank()) return
        record(
            EnrichedMetadata(
                entityKey = MetadataNormalization.artistEntityKey(browseId),
                entityType = EnrichmentEntityType.ARTIST,
                lookupAlias = MetadataNormalization.artistLookupAlias(artistName),
                source = EnrichmentSource.APPLE_MUSIC,
                imageUrl = art.heroUrl,
                animatedArtworkUrl = art.videoUrl,
                logoUrl = art.logoUrl,
                logoAspect = art.logoAspect,
                externalId = art.appleArtistId.toString(),
                bgColor = art.background,
                accentColor = art.accent,
            ),
            immediateFlush = true,
        )
    }

    // ── Background Enrichment (Deduplicated + Semaphore + Negative Cache) ─

    suspend fun enrichArtist(
        browseId: String,
        artistName: String,
        catalogueTitles: Collection<String> = emptyList(),
    ): EnrichedMetadata? {
        if (browseId.isBlank() || artistName.isBlank()) return null
        val key = MetadataNormalization.artistEntityKey(browseId)
        val alias = MetadataNormalization.artistLookupAlias(artistName)

        peek(key, alias)?.let { existing ->
            if (existing.source == EnrichmentSource.APPLE_MUSIC || existing.source == EnrichmentSource.NEGATIVE) {
                return existing.takeIf { it.source != EnrichmentSource.NEGATIVE }
            }
            if (existing.source == EnrichmentSource.SPOTIFY && catalogueTitles.isEmpty()) {
                return existing
            }
        }

        return runDeduplicated(key) {
            val fetched =
                networkSemaphore.withPermit {
                    provider.fetchArtist(browseId, artistName, catalogueTitles)
                }
            if (fetched != null && !fetched.imageUrl.isNullOrBlank()) {
                record(fetched, immediateFlush = true)
                fetched
            } else {
                recordNegative(key, EnrichmentEntityType.ARTIST, alias)
                null
            }
        }
    }

    suspend fun enrichAlbum(
        albumId: String,
        albumTitle: String,
        artistName: String,
        includeMotion: Boolean = false,
    ): EnrichedMetadata? {
        if (albumId.isBlank() || albumTitle.isBlank() || artistName.isBlank()) return null
        val key = MetadataNormalization.albumEntityKey(albumId)
        val alias = MetadataNormalization.albumLookupAlias(artistName, albumTitle)

        peek(key, alias)?.let { existing ->
            val hasNeededMotion = !includeMotion || !existing.animatedArtworkUrl.isNullOrBlank()
            if (existing.source == EnrichmentSource.APPLE_MUSIC && hasNeededMotion) {
                return existing
            }
            if (existing.source == EnrichmentSource.NEGATIVE) {
                return null
            }
        }

        return runDeduplicated(key) {
            val fetched =
                networkSemaphore.withPermit {
                    provider.fetchAlbum(albumId, albumTitle, artistName, includeMotion)
                }
            if (fetched != null && !fetched.imageUrl.isNullOrBlank()) {
                record(fetched, immediateFlush = true)
                fetched
            } else {
                recordNegative(key, EnrichmentEntityType.ALBUM, alias)
                null
            }
        }
    }

    /** Forces any buffered StateFlow batch to publish immediately (primarily for tests/lifecycle). */
    fun flushNow() = flushPendingBatch()

    // ── Internals ────────────────────────────────────────────────────────

    private suspend fun runDeduplicated(
        key: String,
        block: suspend () -> EnrichedMetadata?,
    ): EnrichedMetadata? {
        val deferred =
            inFlight.computeIfAbsent(key) {
                scope.async {
                    try {
                        block()
                    } finally {
                        inFlight.remove(key)
                    }
                }
            }
        return deferred.await()
    }

    private fun recordNegative(
        entityKey: String,
        entityType: EnrichmentEntityType,
        alias: String?,
    ) {
        val now = clock()
        val negative =
            EnrichedMetadata(
                entityKey = entityKey,
                entityType = entityType,
                lookupAlias = alias,
                source = EnrichmentSource.NEGATIVE,
                updatedAtMs = now,
                expiresAtMs = now + negativeTtlMs,
            )
        record(negative, immediateFlush = false)
    }

    private fun stageCandidate(rawCandidate: EnrichedMetadata): EnrichedMetadata? {
        val now = clock()
        val ttl =
            if (rawCandidate.source == EnrichmentSource.NEGATIVE) {
                negativeTtlMs
            } else {
                hitTtlMs
            }
        val stamped =
            rawCandidate.copy(
                updatedAtMs = if (rawCandidate.updatedAtMs > 0L) rawCandidate.updatedAtMs else now,
                expiresAtMs = if (rawCandidate.expiresAtMs > now) rawCandidate.expiresAtMs else now + ttl,
            )

        synchronized(batchLock) {
            val existing = pendingMutations[stamped.entityKey] ?: _entries.value[stamped.entityKey]
            if (existing != null && !shouldAccept(existing, stamped, now)) {
                return null
            }
            // Merge non-null auxiliary fields (e.g. animatedArtworkUrl/logoUrl/externalId) if same or higher source.
            val merged =
                if (existing != null && !existing.isExpired(now) && existing.source == stamped.source) {
                    stamped.copy(
                        imageUrl = stamped.imageUrl ?: existing.imageUrl,
                        animatedArtworkUrl = stamped.animatedArtworkUrl ?: existing.animatedArtworkUrl,
                        animatedFallbackUrl = stamped.animatedFallbackUrl ?: existing.animatedFallbackUrl,
                        animatedPortraitUrl = stamped.animatedPortraitUrl ?: existing.animatedPortraitUrl,
                        logoUrl = stamped.logoUrl ?: existing.logoUrl,
                        logoAspect = stamped.logoAspect ?: existing.logoAspect,
                        externalId = stamped.externalId ?: existing.externalId,
                        bgColor = stamped.bgColor ?: existing.bgColor,
                        accentColor = stamped.accentColor ?: existing.accentColor,
                        lookupAlias = stamped.lookupAlias ?: existing.lookupAlias,
                    )
                } else {
                    stamped
                }
            pendingMutations[merged.entityKey] = merged
            merged.lookupAlias?.takeIf { it.isNotBlank() && merged.source != EnrichmentSource.NEGATIVE }?.let { alias ->
                val currentKey = aliasIndex[alias]
                val currentForAlias = currentKey?.let { pendingMutations[it] ?: _entries.value[it] }
                if (currentForAlias == null || currentForAlias.isExpired(now) || merged.source.priority >= currentForAlias.source.priority) {
                    aliasIndex[alias] = merged.entityKey
                }
            }
            return merged
        }
    }

    private fun scheduleBatchedFlush() {
        synchronized(batchLock) {
            if (flushJob?.isActive == true) return
            flushJob =
                scope.launch {
                    delay(batchFlushWindowMs)
                    flushPendingBatch()
                }
        }
    }

    private fun flushPendingBatch() {
        synchronized(batchLock) {
            if (pendingMutations.isEmpty()) return
            val updated = LinkedHashMap<String, EnrichedMetadata>(_entries.value.size + pendingMutations.size)
            updated.putAll(_entries.value)
            updated.putAll(pendingMutations)
            pendingMutations.clear()
            flushJob?.cancel()
            flushJob = null
            _entries.value = updated
            bumpRevision()
        }
    }

    private fun bumpRevision() {
        Snapshot.withMutableSnapshot {
            _revision.intValue += 1
        }
    }

    private fun persistAsync(items: List<EnrichedMetadata>) {
        val targetDao = dao ?: return
        scope.launch {
            runCatching {
                val entities = items.map { it.toEntity() }
                if (entities.size == 1) {
                    targetDao.upsertEnrichment(entities.first())
                } else {
                    targetDao.upsertEnrichments(entities)
                }
            }
        }
    }

    companion object {
        const val DEFAULT_HIT_TTL_MS = 14L * 24L * 60L * 60L * 1000L // 14 days
        const val DEFAULT_NEGATIVE_TTL_MS = 6L * 60L * 60L * 1000L // 6 hours
        const val DEFAULT_BATCH_FLUSH_MS = 45L
        const val MAX_CONCURRENT_REQUESTS = 3

        internal fun shouldAccept(
            existing: EnrichedMetadata,
            candidate: EnrichedMetadata,
            nowMs: Long,
        ): Boolean {
            if (existing.isExpired(nowMs)) return true
            if (candidate.source == EnrichmentSource.NEGATIVE) {
                // Never overwrite any valid positive record with a negative cache entry.
                return existing.source == EnrichmentSource.NEGATIVE
            }
            if (candidate.source.priority > existing.source.priority) return true
            return candidate.source.priority == existing.source.priority
        }
    }
}
