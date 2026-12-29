/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.hybrid

import app.vibra.cache.CachedAlbumDetail
import app.vibra.cache.DetailPageCache
import app.vibra.diagnostics.VibraHealthLogger
import app.vibra.metadata.AppleAlbumSummary
import app.vibra.metadata.AppleCatalogClient
import app.vibra.metadata.EnrichedMetadata
import app.vibra.metadata.EnrichmentEntityType
import app.vibra.metadata.EnrichmentSource
import app.vibra.metadata.MetadataEnrichmentRegistry
import app.vibra.metadata.MetadataNormalization
import app.vibra.metadata.db.EnrichmentAndHybridDao
import app.vibra.metadata.db.HybridAlbumEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.AlbumEntity
import moe.rukamori.archivetune.db.entities.AlbumWithSongs
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.spotify.Spotify
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class HybridTrackPayload(
    val hybridTrackId: String,
    val trackNumber: Int,
    val discNumber: Int = 1,
    val title: String,
    val artists: List<String>,
    val durationSec: Int,
    val explicit: Boolean = false,
    val isrc: String? = null,
)

data class HybridAlbumCandidate(
    val hybridAlbumId: String,
    val provider: HybridProvider,
    val externalAlbumId: String,
    val title: String,
    val artistName: String,
    val year: Int?,
    val releaseDate: String?,
    val albumType: String,
    val coverUrl: String?,
    val explicit: Boolean,
) {
    fun toAlbumItem(artistBrowseId: String? = null): AlbumItem =
        AlbumItem(
            browseId = hybridAlbumId,
            playlistId = "",
            title = title,
            artists = listOf(Artist(name = artistName, id = artistBrowseId)),
            year = year,
            thumbnail = coverUrl.orEmpty(),
            explicit = explicit,
        )
}

/**
 * Discovers albums published on Spotify / Apple Music that are absent as albums on YouTube Music
 * (e.g. *Casa Gospel* by thasup), deduplicates safely without substring matching, and loads
 * album metadata + tracklists WITHOUT resolving individual tracks on YouTube until play time.
 */
@Singleton
class HybridAlbumResolver internal constructor(
    private val dao: EnrichmentAndHybridDao?,
    private val appleCatalogClient: AppleCatalogClient,
    private val detailPageCache: DetailPageCache,
    private val enrichmentRegistry: MetadataEnrichmentRegistry,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(
        database: MusicDatabase,
        appleCatalogClient: AppleCatalogClient,
        detailPageCache: DetailPageCache,
        enrichmentRegistry: MetadataEnrichmentRegistry,
    ) : this(
        dao = database.metadataEnrichment,
        appleCatalogClient = appleCatalogClient,
        detailPageCache = detailPageCache,
        enrichmentRegistry = enrichmentRegistry,
    )

    private val scope =
        CoroutineScope(
            SupervisorJob() + ioDispatcher + VibraHealthLogger.exceptionHandler("HybridAlbumResolver"),
        )
    private val semaphore = Semaphore(permits = 2)

    private val artistInFlight = ConcurrentHashMap<String, Deferred<List<HybridAlbumCandidate>>>()
    private val artistCache = ConcurrentHashMap<String, Pair<Long, List<HybridAlbumCandidate>>>()

    private val searchInFlight = ConcurrentHashMap<String, Deferred<List<HybridAlbumCandidate>>>()
    private val searchCache = ConcurrentHashMap<String, Pair<Long, List<HybridAlbumCandidate>>>()

    private val detailInFlight = ConcurrentHashMap<String, Deferred<AlbumWithSongs?>>()

    // ── 1. Artist Discography Discovery ──────────────────────────────────

    suspend fun findMissingArtistReleases(
        artistBrowseId: String,
        artistName: String,
        existingYtmAlbums: List<AlbumItem>,
        knownCatalogueTitles: Collection<String>,
    ): List<AlbumItem> {
        if (artistBrowseId.isBlank() || artistName.isBlank()) return emptyList()

        val allExternal = loadExternalArtistReleases(artistBrowseId, artistName, knownCatalogueTitles)
        if (allExternal.isEmpty()) return emptyList()

        val missing = filterMissingFromYtm(allExternal, existingYtmAlbums)
        if (missing.isEmpty()) return emptyList()

        // Batch-register HD covers in MetadataEnrichmentRegistry so Search/Home/Detail reuse them immediately.
        val enrichments =
            missing.mapNotNull { cand ->
                val cover = cand.coverUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                EnrichedMetadata(
                    entityKey = MetadataNormalization.albumEntityKey(cand.hybridAlbumId),
                    entityType = EnrichmentEntityType.ALBUM,
                    lookupAlias = MetadataNormalization.albumLookupAlias(cand.artistName, cand.title),
                    source =
                        if (cand.provider == HybridProvider.APPLE) {
                            EnrichmentSource.APPLE_MUSIC
                        } else {
                            EnrichmentSource.SPOTIFY
                        },
                    imageUrl = cover,
                    externalId = cand.externalAlbumId,
                )
            }
        enrichmentRegistry.recordBatch(enrichments)

        return missing
            .sortedByDescending { it.year ?: 0 }
            .map { it.toAlbumItem(artistBrowseId) }
    }

    private suspend fun loadExternalArtistReleases(
        artistBrowseId: String,
        artistName: String,
        knownCatalogueTitles: Collection<String>,
    ): List<HybridAlbumCandidate> {
        val now = clock()
        artistCache[artistBrowseId]?.let { (ts, cached) ->
            if (now - ts < ARTIST_DISCOGRAPHY_TTL_MS) return cached
        }

        val deferred =
            artistInFlight.computeIfAbsent(artistBrowseId) {
                scope.async {
                    try {
                        semaphore.withPermit {
                            fetchExternalArtistReleasesInternal(artistBrowseId, artistName, knownCatalogueTitles)
                        }
                    } finally {
                        artistInFlight.remove(artistBrowseId)
                    }
                }
            }
        return deferred.await()
    }

    private suspend fun fetchExternalArtistReleasesInternal(
        artistBrowseId: String,
        artistName: String,
        knownCatalogueTitles: Collection<String>,
    ): List<HybridAlbumCandidate> {
        val now = clock()

        // Try persisted hybrid albums for this artist first if fresh.
        val persisted =
            runCatchingCancellable {
                dao?.getHybridAlbumsForArtist(artistBrowseId, now).orEmpty()
            }.getOrDefault(emptyList())
        if (persisted.isNotEmpty()) {
            val mapped =
                persisted.mapNotNull { entity ->
                    val provider = HybridProvider.fromWire(entity.source) ?: return@mapNotNull null
                    HybridAlbumCandidate(
                        hybridAlbumId = entity.hybridAlbumId,
                        provider = provider,
                        externalAlbumId = entity.externalAlbumId,
                        title = entity.title,
                        artistName = entity.artistName,
                        year = entity.year,
                        releaseDate = entity.releaseDate,
                        albumType = entity.albumType,
                        coverUrl = entity.coverUrl,
                        explicit = entity.explicit,
                    )
                }
            if (mapped.isNotEmpty()) {
                artistCache[artistBrowseId] = now to mapped
                return mapped
            }
        }

        // Provider order: Spotify primary when authenticated (most complete catalog), Apple Music/iTunes fallback (works for 100% users).
        var candidates: List<HybridAlbumCandidate> = emptyList()
        if (Spotify.isAuthenticated()) {
            candidates = fetchSpotifyArtistReleases(artistName)
        }
        if (candidates.isEmpty()) {
            val knownAppleId =
                enrichmentRegistry
                    .peek(MetadataNormalization.artistEntityKey(artistBrowseId))
                    ?.takeIf { it.source == EnrichmentSource.APPLE_MUSIC }
                    ?.externalId
                    ?.toLongOrNull()
            val (_, appleAlbums) =
                appleCatalogClient.fetchArtistDiscography(
                    artistName = artistName,
                    catalogueTitles = knownCatalogueTitles,
                    knownAppleArtistId = knownAppleId,
                )
            candidates = appleAlbums.map { it.toHybridCandidate() }
        }

        val dedupedExternal = deduplicateCandidates(candidates)
        artistCache[artistBrowseId] = now to dedupedExternal
        return dedupedExternal
    }

    private suspend fun fetchSpotifyArtistReleases(artistName: String): List<HybridAlbumCandidate> {
        val search =
            runCatchingCancellable {
                Spotify.search(query = artistName, types = listOf("artist"), limit = 5).getOrNull()
            }.getOrNull() ?: return emptyList()

        val matchedArtist =
            search.artists?.items?.firstOrNull { candidate ->
                MetadataNormalization.artistsMatchSafely(artistName, candidate.name)
            } ?: return emptyList()

        val discography =
            runCatchingCancellable {
                Spotify.artistDiscography(matchedArtist.id).getOrNull()
            }.getOrNull().orEmpty()

        return discography
            .filter { !it.albumType.equals("compilation", ignoreCase = true) }
            .mapNotNull { album ->
                if (album.id.isBlank() || album.name.isBlank()) return@mapNotNull null
                val cover = album.images.maxByOrNull { it.width ?: 0 }?.url
                HybridAlbumCandidate(
                    hybridAlbumId = HybridIds.albumId(HybridProvider.SPOTIFY, album.id),
                    provider = HybridProvider.SPOTIFY,
                    externalAlbumId = album.id,
                    title = album.name,
                    artistName = album.artists.firstOrNull()?.name?.takeIf { it.isNotBlank() } ?: matchedArtist.name,
                    year = album.releaseDate?.take(4)?.toIntOrNull(),
                    releaseDate = album.releaseDate,
                    albumType = album.albumType?.uppercase() ?: "ALBUM",
                    coverUrl = cover,
                    explicit = false,
                )
            }
    }

    // ── 2. Search Album Discovery ────────────────────────────────────────

    suspend fun findMissingSearchAlbums(
        query: String,
        existingYtmAlbums: List<AlbumItem>,
        maxResults: Int = 3,
    ): List<AlbumItem> {
        val trimmed = query.trim()
        if (trimmed.length < 3) return emptyList()
        val cacheKey = MetadataNormalization.normalizeTitle(trimmed)
        if (cacheKey.isEmpty()) return emptyList()

        val now = clock()
        val external =
            searchCache[cacheKey]
                ?.takeIf { now - it.first < SEARCH_CACHE_TTL_MS }
                ?.second
                ?: searchInFlight.computeIfAbsent(cacheKey) {
                    scope.async {
                        try {
                            semaphore.withPermit {
                                fetchExternalSearchAlbums(trimmed).also { found ->
                                    searchCache[cacheKey] = clock() to found
                                }
                            }
                        } finally {
                            searchInFlight.remove(cacheKey)
                        }
                    }
                }.await()

        if (external.isEmpty()) return emptyList()

        val missing =
            filterMissingFromYtm(external, existingYtmAlbums)
                .filter { isRelevantToSearchQuery(trimmed, it) }
                .take(maxResults)

        if (missing.isEmpty()) return emptyList()

        enrichmentRegistry.recordBatch(
            missing.mapNotNull { cand ->
                val cover = cand.coverUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                EnrichedMetadata(
                    entityKey = MetadataNormalization.albumEntityKey(cand.hybridAlbumId),
                    entityType = EnrichmentEntityType.ALBUM,
                    lookupAlias = MetadataNormalization.albumLookupAlias(cand.artistName, cand.title),
                    source =
                        if (cand.provider == HybridProvider.APPLE) {
                            EnrichmentSource.APPLE_MUSIC
                        } else {
                            EnrichmentSource.SPOTIFY
                        },
                    imageUrl = cover,
                    externalId = cand.externalAlbumId,
                )
            },
        )
        return missing.map { it.toAlbumItem() }
    }

    private suspend fun fetchExternalSearchAlbums(query: String): List<HybridAlbumCandidate> {
        var candidates: List<HybridAlbumCandidate> = emptyList()
        if (Spotify.isAuthenticated()) {
            val search =
                runCatchingCancellable {
                    Spotify.search(query = query, types = listOf("album"), limit = 6).getOrNull()
                }.getOrNull()
            candidates =
                search?.albums?.items.orEmpty().mapNotNull { album ->
                    if (album.id.isBlank() || album.name.isBlank()) return@mapNotNull null
                    val cover = album.images.maxByOrNull { it.width ?: 0 }?.url
                    HybridAlbumCandidate(
                        hybridAlbumId = HybridIds.albumId(HybridProvider.SPOTIFY, album.id),
                        provider = HybridProvider.SPOTIFY,
                        externalAlbumId = album.id,
                        title = album.name,
                        artistName = album.artists.firstOrNull()?.name.orEmpty(),
                        year = album.releaseDate?.take(4)?.toIntOrNull(),
                        releaseDate = album.releaseDate,
                        albumType = album.albumType?.uppercase() ?: "ALBUM",
                        coverUrl = cover,
                        explicit = false,
                    )
                }
        }
        if (candidates.isEmpty()) {
            candidates = appleCatalogClient.searchAlbums(query, limit = 6).map { it.toHybridCandidate() }
        }
        return deduplicateCandidates(candidates)
    }

    // ── 3. Load Hybrid Album Detail & Tracklist (ZERO YTM Track Calls!) ──

    suspend fun loadHybridAlbumDetail(
        hybridAlbumId: String,
        artistBrowseIdHint: String? = null,
    ): AlbumWithSongs? =
        withContext(ioDispatcher) {
            val ref = HybridIds.parseAlbumId(hybridAlbumId) ?: return@withContext null

            // 1. In-memory DetailPageCache (0ms)
            detailPageCache.peekAlbum(hybridAlbumId).valueOrNull()?.albumWithSongs?.let {
                return@withContext it
            }

            // 2. Persisted Room `hybrid_album_cache`
            val now = clock()
            val stored = runCatchingCancellable { dao?.getHybridAlbum(hybridAlbumId) }.getOrNull()
            if (stored != null && stored.expiresAtMs > now) {
                val model = entityToAlbumWithSongs(stored)
                if (model != null) {
                    detailPageCache.putAlbum(
                        CachedAlbumDetail(
                            albumId = hybridAlbumId,
                            albumWithSongs = model,
                            isHybrid = true,
                        ),
                    )
                    return@withContext model
                }
            }

            // 3. Single external fetch (deduplicated), NEVER resolving individual tracks against YTM here.
            val deferred =
                detailInFlight.computeIfAbsent(hybridAlbumId) {
                    scope.async {
                        try {
                            semaphore.withPermit {
                                fetchAndCacheHybridAlbum(ref, hybridAlbumId, artistBrowseIdHint)
                            }
                        } finally {
                            detailInFlight.remove(hybridAlbumId)
                        }
                    }
                }
            deferred.await()
        }

    private suspend fun fetchAndCacheHybridAlbum(
        ref: HybridAlbumRef,
        hybridAlbumId: String,
        artistBrowseIdHint: String?,
    ): AlbumWithSongs? {
        val now = clock()
        val entity: HybridAlbumEntity? =
            when (ref.provider) {
                HybridProvider.SPOTIFY -> {
                    val album =
                        runCatchingCancellable { Spotify.album(ref.externalId).getOrNull() }.getOrNull()
                            ?: return null
                    val tracks =
                        album.tracks?.items.orEmpty().mapIndexed { idx, track ->
                            val trackExtId =
                                track.id.takeIf { it.isNotBlank() } ?: "${ref.externalId}_${idx + 1}"
                            HybridTrackPayload(
                                hybridTrackId = HybridIds.trackId(HybridProvider.SPOTIFY, trackExtId),
                                trackNumber = track.trackNumber?.takeIf { it > 0 } ?: (idx + 1),
                                discNumber = 1,
                                title = track.name,
                                artists = track.artists.map { it.name }.filter { it.isNotBlank() },
                                durationSec = (track.durationMs / 1000).coerceAtLeast(0),
                                explicit = track.explicit,
                                isrc = null,
                            )
                        }
                    if (tracks.isEmpty()) return null
                    val cover = album.images.maxByOrNull { it.width ?: 0 }?.url
                    HybridAlbumEntity(
                        hybridAlbumId = hybridAlbumId,
                        source = HybridProvider.SPOTIFY.wireName,
                        externalAlbumId = ref.externalId,
                        title = album.name,
                        artistName = album.artists.firstOrNull()?.name.orEmpty(),
                        artistBrowseId = artistBrowseIdHint,
                        year = album.releaseDate?.take(4)?.toIntOrNull(),
                        releaseDate = album.releaseDate,
                        albumType = album.albumType?.uppercase() ?: "ALBUM",
                        coverUrl = cover,
                        explicit = tracks.any { it.explicit },
                        tracksJson = JSON.encodeToString(tracks),
                        updatedAtMs = now,
                        expiresAtMs = now + HYBRID_ALBUM_TTL_MS,
                    )
                }
                HybridProvider.APPLE -> {
                    val detail = appleCatalogClient.fetchAlbumWithTracks(ref.externalId) ?: return null
                    val tracks =
                        detail.tracks.mapIndexed { idx, track ->
                            HybridTrackPayload(
                                hybridTrackId = HybridIds.trackId(HybridProvider.APPLE, track.appleTrackId),
                                trackNumber = track.trackNumber.takeIf { it > 0 } ?: (idx + 1),
                                discNumber = track.discNumber.takeIf { it > 0 } ?: 1,
                                title = track.title,
                                artists = listOf(track.artistName).filter { it.isNotBlank() },
                                durationSec = (track.durationMs / 1000L).toInt().coerceAtLeast(0),
                                explicit = track.explicit,
                                isrc = track.isrc,
                            )
                        }
                    if (tracks.isEmpty()) return null
                    HybridAlbumEntity(
                        hybridAlbumId = hybridAlbumId,
                        source = HybridProvider.APPLE.wireName,
                        externalAlbumId = ref.externalId,
                        title = detail.summary.title,
                        artistName = detail.summary.artistName,
                        artistBrowseId = artistBrowseIdHint,
                        year = detail.summary.year,
                        releaseDate = detail.summary.releaseDate,
                        albumType = detail.summary.albumType,
                        coverUrl = detail.summary.coverUrl,
                        explicit = detail.summary.explicit || tracks.any { it.explicit },
                        tracksJson = JSON.encodeToString(tracks),
                        updatedAtMs = now,
                        expiresAtMs = now + HYBRID_ALBUM_TTL_MS,
                    )
                }
            }

        if (entity == null) return null

        runCatchingCancellable { dao?.upsertHybridAlbum(entity) }
        entity.coverUrl?.takeIf { it.isNotBlank() }?.let { cover ->
            enrichmentRegistry.record(
                EnrichedMetadata(
                    entityKey = MetadataNormalization.albumEntityKey(hybridAlbumId),
                    entityType = EnrichmentEntityType.ALBUM,
                    lookupAlias = MetadataNormalization.albumLookupAlias(entity.artistName, entity.title),
                    source =
                        if (ref.provider == HybridProvider.APPLE) {
                            EnrichmentSource.APPLE_MUSIC
                        } else {
                            EnrichmentSource.SPOTIFY
                        },
                    imageUrl = cover,
                    externalId = ref.externalId,
                ),
                immediateFlush = true,
            )
        }

        val model = entityToAlbumWithSongs(entity) ?: return null
        detailPageCache.putAlbum(
            CachedAlbumDetail(
                albumId = hybridAlbumId,
                albumWithSongs = model,
                isHybrid = true,
            ),
        )
        return model
    }

    private fun entityToAlbumWithSongs(entity: HybridAlbumEntity): AlbumWithSongs? {
        val tracks =
            runCatching { JSON.decodeFromString<List<HybridTrackPayload>>(entity.tracksJson) }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: return null

        val artistEntity =
            ArtistEntity(
                id = entity.artistBrowseId?.takeIf { it.isNotBlank() } ?: "hybrid_artist:${MetadataNormalization.normalizeArtist(entity.artistName)}",
                name = entity.artistName,
                thumbnailUrl = null,
            )
        val albumEntity =
            AlbumEntity(
                id = entity.hybridAlbumId,
                playlistId = null,
                title = entity.title,
                year = entity.year,
                thumbnailUrl = entity.coverUrl,
                songCount = tracks.size,
                duration = tracks.sumOf { it.durationSec },
                explicit = entity.explicit,
                isLocal = false,
            )
        val songs =
            tracks.map { track ->
                val trackArtists =
                    track.artists
                        .ifEmpty { listOf(entity.artistName) }
                        .mapIndexed { idx, name ->
                            if (idx == 0 && MetadataNormalization.artistsMatchSafely(name, entity.artistName)) {
                                artistEntity
                            } else {
                                ArtistEntity(
                                    id = "hybrid_artist:${MetadataNormalization.normalizeArtist(name)}",
                                    name = name,
                                )
                            }
                        }
                Song(
                    song =
                        SongEntity(
                            id = track.hybridTrackId,
                            title = track.title,
                            duration = track.durationSec,
                            thumbnailUrl = entity.coverUrl,
                            albumId = entity.hybridAlbumId,
                            albumName = entity.title,
                            explicit = track.explicit,
                            year = entity.year,
                            isLocal = false,
                        ),
                    artists = trackArtists,
                    album = albumEntity,
                )
            }
        return AlbumWithSongs(
            album = albumEntity,
            artists = listOf(artistEntity),
            songs = songs,
        )
    }

    private fun AppleAlbumSummary.toHybridCandidate(): HybridAlbumCandidate =
        HybridAlbumCandidate(
            hybridAlbumId = HybridIds.albumId(HybridProvider.APPLE, appleAlbumId),
            provider = HybridProvider.APPLE,
            externalAlbumId = appleAlbumId,
            title = title,
            artistName = artistName,
            year = year,
            releaseDate = releaseDate,
            albumType = albumType,
            coverUrl = coverUrl,
            explicit = explicit,
        )

    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Result.failure(t)
        }

    companion object {
        private const val ARTIST_DISCOGRAPHY_TTL_MS = 24L * 60L * 60L * 1000L // 24 hours
        private const val SEARCH_CACHE_TTL_MS = 5L * 60L * 1000L // 5 minutes
        private const val HYBRID_ALBUM_TTL_MS = 14L * 24L * 60L * 60L * 1000L // 14 days
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

        internal fun albumMatchesExistingYtm(
            candidateTitle: String,
            candidateArtist: String,
            existingYtmAlbums: List<AlbumItem>,
        ): Boolean =
            existingYtmAlbums.any { ytm ->
                val titleMatches = MetadataNormalization.titlesMatchSafely(candidateTitle, ytm.title)
                if (!titleMatches) {
                    false
                } else {
                    val ytmArtist = ytm.artists?.firstOrNull()?.name.orEmpty()
                    // If YTM item has no artist label (common in artist discography shelves), title match suffices.
                    ytmArtist.isBlank() ||
                        candidateArtist.isBlank() ||
                        MetadataNormalization.artistsMatchSafely(candidateArtist, ytmArtist)
                }
            }

        /**
         * Filters out any external release that already exists on YouTube Music using strictly safe
         * title + artist matching (exact normalized match, OR Jaccard >= 0.85 ONLY when both titles
         * have >= 3 tokens; NEVER substring matching).
         */
        internal fun filterMissingFromYtm(
            external: List<HybridAlbumCandidate>,
            existingYtmAlbums: List<AlbumItem>,
        ): List<HybridAlbumCandidate> {
            if (external.isEmpty()) return emptyList()
            if (existingYtmAlbums.isEmpty()) return external
            return external.filterNot { candidate ->
                albumMatchesExistingYtm(candidate.title, candidate.artistName, existingYtmAlbums)
            }
        }

        /** Filters resolved hybrid [AlbumItem]s against YTM search albums using artist + title matching. */
        fun filterMissingAlbumItemsFromYtm(
            external: List<AlbumItem>,
            existingYtmAlbums: List<AlbumItem>,
        ): List<AlbumItem> {
            if (external.isEmpty()) return emptyList()
            if (existingYtmAlbums.isEmpty()) return external
            return external.filterNot { candidate ->
                albumMatchesExistingYtm(
                    candidateTitle = candidate.title,
                    candidateArtist = candidate.artists?.firstOrNull()?.name.orEmpty(),
                    existingYtmAlbums = existingYtmAlbums,
                )
            }
        }

        internal fun deduplicateCandidates(candidates: List<HybridAlbumCandidate>): List<HybridAlbumCandidate> {
            val result = mutableListOf<HybridAlbumCandidate>()
            for (cand in candidates) {
                val alreadySeen =
                    result.any { existing ->
                        MetadataNormalization.artistsMatchSafely(existing.artistName, cand.artistName) &&
                            MetadataNormalization.titlesMatchSafely(existing.title, cand.title)
                    }
                if (!alreadySeen) {
                    result.add(cand)
                }
            }
            return result
        }

        /**
         * Ensures search-injected hybrid albums are genuinely relevant to the user's query
         * (at least one meaningful query token matches the album title or artist, or normalized exact match).
         */
        internal fun isRelevantToSearchQuery(
            query: String,
            candidate: HybridAlbumCandidate,
        ): Boolean {
            val normQuery = MetadataNormalization.normalizeTitle(query)
            if (normQuery.isEmpty()) return false
            if (MetadataNormalization.titlesMatchSafely(normQuery, candidate.title)) return true
            if (MetadataNormalization.artistsMatchSafely(normQuery, candidate.artistName)) return true

            val queryTokens = MetadataNormalization.tokens(normQuery).filter { it.length >= 2 }
            if (queryTokens.isEmpty()) return false
            val titleTokens = MetadataNormalization.tokens(MetadataNormalization.normalizeTitle(candidate.title)).toSet()
            val artistTokens = MetadataNormalization.tokens(MetadataNormalization.normalizeArtist(candidate.artistName)).toSet()
            val combined = titleTokens + artistTokens
            val matched = queryTokens.count { it in combined }
            // Require either all query tokens matched (for multi-word queries like "thasup casa gospel")
            // or at least 60% of tokens AND at least one title token matched.
            return matched == queryTokens.size ||
                (queryTokens.any { it in titleTokens } && matched.toDouble() / queryTokens.size >= 0.6)
        }
    }
}
