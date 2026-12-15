/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.stats

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import app.vibra.algo.AlgoEngine
import app.vibra.algo.SPOTIFY_TOP_SONG
import app.vibra.algo.db.HistoryPlay
import app.vibra.spotify.SpotifyImportMap
import app.vibra.spotify.db.SpotifyMatchCache
import app.vibra.stats.db.EventSource
import app.vibra.stats.db.ExternalStatSource
import app.vibra.stats.db.ExternalStatType
import app.vibra.stats.db.ExternalTopStatEntity
import app.vibra.stats.db.LocalSongLookupRow
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.constants.InnerTubeCookieKey
import moe.rukamori.archivetune.constants.LastFMSessionKey
import moe.rukamori.archivetune.constants.LastFMUsernameKey
import moe.rukamori.archivetune.constants.SpotifyActiveAccountIdKey
import moe.rukamori.archivetune.constants.SpotifySpDcKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.Event
import moe.rukamori.archivetune.db.entities.PlayCountEntity
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import moe.rukamori.archivetune.lastfm.LastFM
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.scrobbling.LastFmServiceConfig
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.SpotifyLibraryRepository
import moe.rukamori.archivetune.spotify.SpotifyMapper
import moe.rukamori.archivetune.spotify.SpotifyPlaybackResolver
import moe.rukamori.archivetune.spotify.SpotifyRateLimitedException
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import moe.rukamori.archivetune.utils.dataStore
import timber.log.Timber
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton

data class ListeningImportSummary(
    val source: String,
    val fetched: Int = 0,
    val insertedEvents: Int = 0,
    val upgradedEvents: Int = 0,
    val skippedDuplicates: Int = 0,
    val unmatched: Int = 0,
    val topStatsSaved: Int = 0,
    val warnings: List<String> = emptyList(),
)

data class ListeningImportStatus(
    val ytmRunning: Boolean = false,
    val lastFmRunning: Boolean = false,
    val spotifyRunning: Boolean = false,
    val lastYtmSummary: ListeningImportSummary? = null,
    val lastLastFmSummary: ListeningImportSummary? = null,
    val lastSpotifySummary: ListeningImportSummary? = null,
) {
    val isAnyRunning: Boolean
        get() = ytmRunning || lastFmRunning || spotifyRunning
}

/**
 * Multi-source listening history & top-stats importer for YouTube Music, Last.fm, and Spotify.
 *
 * Guarantees:
 * - **Timezone consistency**: converts Last.fm / Spotify UTC timestamps to local wall clock so they
 *   align with `MusicService` (`LocalDateTime.now()` stored as UTC millis) for accurate ±5 min
 *   deduplication and hourly/daily charts.
 * - **Commutative deduplication**: exact sources (`LOCAL > LASTFM > SPOTIFY_RECENT`) suppress
 *   duplicates within ±5 min AND upgrade any coarse `YTM_HISTORY` event on the same calendar day
 *   in-place (zero double-counting regardless of login order).
 * - **Resumable Last.fm sync**: tracks incremental forward cursor separately from historical
 *   backfill cursor, never advancing the forward cursor on partial page failure, and prioritizes
 *   remote song resolution by descending play frequency.
 * - **Hardened Spotify sync**: runs inside [SpotifyLibraryRepository.withAuthenticatedCall] for
 *   automatic token refresh, enforces REST cooldowns + TTLs + inter-request spacing, and falls back
 *   to Web Player `spclient` endpoints if REST returns 403.
 * - **Algorithm integration**: feeds newly imported plays into [AlgoEngine.ingestExternalHistory]
 *   and updates `SPOTIFY_TOP_SONG` priors.
 */
@Singleton
class ListeningHistoryImporter
    @Inject
    constructor(
        private val database: MusicDatabase,
        private val algoEngine: AlgoEngine,
        private val spotifyLibrary: SpotifyLibraryRepository,
        @ApplicationContext private val context: Context,
    ) {
        private val ytmMutex = Mutex()
        private val lastFmMutex = Mutex()
        private val spotifyMutex = Mutex()

        private val _status = MutableStateFlow(ListeningImportStatus())
        val status: StateFlow<ListeningImportStatus> = _status.asStateFlow()

        // ── 1. YouTube Music (FEmusic_history + continuations) ──────────────

        suspend fun importYouTubeMusicHistory(maxPages: Int = DEFAULT_YTM_MAX_PAGES): ListeningImportSummary =
            withContext(Dispatchers.IO) {
                if (!ytmMutex.tryLock()) {
                    return@withContext ListeningImportSummary(EventSource.YTM_HISTORY)
                }
                _status.value = _status.value.copy(ytmRunning = true)
                val warnings = mutableListOf<String>()
                try {
                    val cookie = context.dataStore.data.first()[InnerTubeCookieKey]
                    if (!hasYouTubeLoginCookie(cookie)) {
                        return@withContext ListeningImportSummary(EventSource.YTM_HISTORY)
                    }

                    val now = LocalDateTime.now()
                    val allSections = mutableListOf<Pair<String, List<SongItem>>>()
                    var currentSectionTitle = ""
                    var page =
                        YouTube.musicHistory().getOrElse { e ->
                            if (e is CancellationException) throw e
                            Timber.w(e, "YTM history initial fetch failed")
                            warnings += "initial_fetch:${e.javaClass.simpleName}"
                            return@withContext ListeningImportSummary(EventSource.YTM_HISTORY, warnings = warnings)
                        }

                    var pageCount = 0
                    val seenContinuations = HashSet<String>()
                    while (true) {
                        pageCount++
                        page.sections.orEmpty().forEach { section ->
                            val title = section.title.ifBlank { currentSectionTitle }
                            if (section.title.isNotBlank()) currentSectionTitle = section.title
                            if (section.songs.isNotEmpty()) {
                                allSections += title to section.songs
                            }
                        }
                        val nextToken = page.continuation
                        if (nextToken.isNullOrBlank() || pageCount >= maxPages || !seenContinuations.add(nextToken)) {
                            break
                        }
                        delay(YTM_PAGE_DELAY_MS)
                        page =
                            YouTube.musicHistoryContinuation(nextToken).getOrElse { e ->
                                if (e is CancellationException) throw e
                                Timber.w(e, "YTM history continuation page %d failed", pageCount + 1)
                                warnings += "page_${pageCount + 1}:${e.javaClass.simpleName}"
                                break
                            }
                    }

                    // Group songs by parsed calendar bucket while preserving newest-first order.
                    val songsByBucket = LinkedHashMap<HistoryTimeBucket, MutableList<SongItem>>()
                    allSections.forEachIndexed { sectionIndex, (title, songs) ->
                        val bucket =
                            YtmHistoryDateParser.parseSectionTitle(
                                rawTitle = title,
                                now = now,
                                fallbackSectionIndex = sectionIndex + 1,
                            )
                        val list = songsByBucket.getOrPut(bucket) { mutableListOf() }
                        songs.forEach { song ->
                            if (song.id.length == YOUTUBE_VIDEO_ID_LENGTH) {
                                list += song
                            }
                        }
                    }

                    var fetched = 0
                    var inserted = 0
                    var skipped = 0
                    val newlyImportedPlays = mutableListOf<HistoryPlay>()

                    for ((bucket, bucketSongs) in songsByBucket) {
                        fetched += bucketSongs.size
                        val songOccurrences = LinkedHashMap<String, MutableList<Pair<Int, SongItem>>>()
                        bucketSongs.forEachIndexed { idx, song ->
                            songOccurrences.getOrPut(song.id) { mutableListOf() }.add(idx to song)
                        }

                        for ((songId, occurrences) in songOccurrences) {
                            val highPrecisionCount =
                                database.statsImport.countEventsBySourcesInWindow(
                                    songId = songId,
                                    fromMs = bucket.startUtcMs,
                                    toMs = bucket.endUtcMs,
                                    sources = EventSource.HIGH_PRECISION_SOURCES,
                                )
                            val existingYtmCount =
                                database.statsImport.countEventsBySourcesInWindow(
                                    songId = songId,
                                    fromMs = bucket.startUtcMs,
                                    toMs = bucket.endUtcMs,
                                    sources = listOf(EventSource.YTM_HISTORY),
                                )
                            val toInsert =
                                EventDeduplicator.ytmExcessCountToInsert(
                                    ytmOccurrencesInBucket = occurrences.size,
                                    existingHighPrecisionCount = highPrecisionCount,
                                    existingYtmCount = existingYtmCount,
                                )
                            skipped += (occurrences.size - toInsert).coerceAtLeast(0)
                            if (toInsert <= 0) continue

                            val sampleSong = occurrences.first().second
                            ensureSongRow(sampleSong.toMediaMetadata())

                            val existingSongDuration = database.song(songId).firstOrNull()?.song?.duration
                            val durationSec =
                                sampleSong.duration?.takeIf { it > 0 }
                                    ?: existingSongDuration?.takeIf { it > 0 }
                                    ?: -1
                            val playTimeMs = EventDeduplicator.estimatedPlayTimeMs(durationSec)

                            for (i in 0 until toInsert) {
                                val (indexInBucket, _) = occurrences[i]
                                val ordinal = existingYtmCount + i
                                val externalKey = "ytm:${bucket.key}:$songId:$ordinal"
                                if (database.statsImport.existsBySourceAndExternalKey(EventSource.YTM_HISTORY, externalKey)) {
                                    skipped++
                                    continue
                                }
                                val timestamp = bucket.timestampForItem(indexInBucket)
                                persistImportedEvent(
                                    songId = songId,
                                    timestamp = timestamp,
                                    playTimeMs = playTimeMs,
                                    source = EventSource.YTM_HISTORY,
                                    externalKey = externalKey,
                                )
                                inserted++
                                newlyImportedPlays +=
                                    HistoryPlay(
                                        songId = songId,
                                        timestamp = timestamp.toInstant(ZoneOffset.UTC).toEpochMilli(),
                                        playTime = playTimeMs,
                                        duration = durationSec,
                                    )
                            }
                        }
                    }

                    if (newlyImportedPlays.isNotEmpty()) {
                        algoEngine.ingestExternalHistory(newlyImportedPlays)
                    }

                    val summary =
                        ListeningImportSummary(
                            source = EventSource.YTM_HISTORY,
                            fetched = fetched,
                            insertedEvents = inserted,
                            skippedDuplicates = skipped,
                            warnings = warnings,
                        )
                    _status.value = _status.value.copy(lastYtmSummary = summary)
                    Timber.i("YTM history import done (pages=%d): %s", pageCount, summary)
                    summary
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "YTM history import failed")
                    ListeningImportSummary(EventSource.YTM_HISTORY, warnings = warnings + e.javaClass.simpleName)
                } finally {
                    _status.value = _status.value.copy(ytmRunning = false)
                    ytmMutex.unlock()
                }
            }

        // ── 2. Last.fm (resumable recent tracks + top charts + AlgoEngine) ──

        suspend fun importLastFmHistory(
            usernameOverride: String? = null,
            maxPages: Int = DEFAULT_LASTFM_MAX_PAGES,
            forceFull: Boolean = false,
        ): ListeningImportSummary =
            withContext(Dispatchers.IO) {
                if (!lastFmMutex.tryLock()) {
                    return@withContext ListeningImportSummary(EventSource.LASTFM)
                }
                _status.value = _status.value.copy(lastFmRunning = true)
                val warnings = mutableListOf<String>()
                try {
                    val prefs = context.dataStore.data.first()
                    val serviceConfig = LastFmServiceConfig.fromPreferences(prefs)
                    val username = (usernameOverride ?: prefs[LastFMUsernameKey]).orEmpty().trim()
                    val sessionKey = prefs[LastFMSessionKey]
                    if (username.isBlank() || !serviceConfig.initialized) {
                        return@withContext ListeningImportSummary(EventSource.LASTFM)
                    }
                    serviceConfig.apply(sessionKey)

                    val newestKey = lastFmNewestCursorKey(username)
                    val oldestKey = lastFmOldestCursorKey(username)
                    val backfillDoneKey = lastFmBackfillDoneKey(username)

                    val savedNewestUts = if (forceFull) 0L else (prefs[newestKey] ?: 0L)
                    val savedOldestUts = if (forceFull) 0L else (prefs[oldestKey] ?: 0L)
                    val backfillDone = if (forceFull) false else (prefs[backfillDoneKey] ?: false)

                    val collectedScrobbles = mutableListOf<RawExternalScrobble>()
                    var newestSeenInForward = savedNewestUts
                    var forwardCompletedCleanly = true

                    // Phase A: Forward incremental sync (new scrobbles since savedNewestUts).
                    val forwardMaxPages = if (savedNewestUts > 0L) 5 else maxPages
                    val forwardResult =
                        fetchLastFmPages(
                            username = username,
                            maxPages = forwardMaxPages,
                            fromEpochSec = savedNewestUts.takeIf { it > 0L }?.plus(1L),
                            toEpochSec = null,
                            warnings = warnings,
                        )
                    collectedScrobbles += forwardResult.scrobbles
                    forwardCompletedCleanly = forwardResult.completedWithoutError
                    forwardResult.maxUts?.let { if (it > newestSeenInForward) newestSeenInForward = it }

                    var oldestSeen =
                        listOfNotNull(savedOldestUts.takeIf { it > 0L }, forwardResult.minUts).minOrNull() ?: 0L
                    var nextBackfillDone =
                        backfillDone || (savedNewestUts == 0L && forwardResult.reachedEndOfHistory)

                    // Phase B: Resumable historical backfill if initial sweep didn't finish.
                    val remainingPageBudget = (maxPages - forwardResult.pagesFetched).coerceAtLeast(0)
                    if (!nextBackfillDone && remainingPageBudget > 0 && oldestSeen > 1L) {
                        val backfillResult =
                            fetchLastFmPages(
                                username = username,
                                maxPages = remainingPageBudget,
                                fromEpochSec = null,
                                toEpochSec = oldestSeen - 1L,
                                warnings = warnings,
                            )
                        collectedScrobbles += backfillResult.scrobbles
                        backfillResult.minUts?.let { minUts ->
                            if (oldestSeen == 0L || minUts < oldestSeen) oldestSeen = minUts
                        }
                        if (backfillResult.reachedEndOfHistory) {
                            nextBackfillDone = true
                        }
                    }

                    // Deduplicate raw batch by (uts, normalized artist, normalized title).
                    val uniqueScrobbles =
                        collectedScrobbles
                            .distinctBy { Triple(it.uts, normalizedTrackKey(it.artist, it.title), it.title) }

                    // Frequency-prioritized resolution: resolve the most-played unique tracks first
                    // so our YouTube search budget unlocks the maximum possible number of events!
                    val localIndex = buildLocalSongIndex(database.statsImport.localSongLookupRows())
                    val remoteResolutionCache = HashMap<String, ResolvedSong?>()
                    var remoteSearchBudget = LASTFM_REMOTE_SEARCH_CAP

                    val keyFrequency =
                        uniqueScrobbles
                            .groupingBy { normalizedTrackKey(it.artist, it.title) }
                            .eachCount()
                    val representativeByKey =
                        uniqueScrobbles
                            .groupBy { normalizedTrackKey(it.artist, it.title) }
                            .mapValues { (_, list) -> list.first() }
                    val orderedKeysToResolve =
                        keyFrequency.entries
                            .sortedByDescending { it.value }
                            .map { it.key }

                    for (key in orderedKeysToResolve) {
                        if (localIndex.containsKey(key)) continue
                        if (remoteSearchBudget <= 0) break
                        val sample = representativeByKey[key] ?: continue
                        resolveExternalTrack(
                            title = sample.title,
                            artist = sample.artist,
                            durationMs = 0,
                            localIndex = localIndex,
                            remoteCache = remoteResolutionCache,
                            canSearchRemote = { remoteSearchBudget > 0 },
                            onRemoteSearchConsumed = { remoteSearchBudget-- },
                        )
                    }

                    var inserted = 0
                    var upgraded = 0
                    var skipped = 0
                    var unmatched = 0
                    val newlyImportedPlays = mutableListOf<HistoryPlay>()

                    for (scrobble in uniqueScrobbles) {
                        val key = normalizedTrackKey(scrobble.artist, scrobble.title)
                        val resolved =
                            localIndex[key]?.let { ResolvedSong(it.songId, it.duration) }
                                ?: remoteResolutionCache[key]
                        if (resolved == null) {
                            unmatched++
                            continue
                        }

                        val wallClock = EventDeduplicator.instantToWallClock(Instant.ofEpochSecond(scrobble.uts))
                        val externalKey = "lastfm:${scrobble.uts}:${resolved.songId}"
                        val playTimeMs = EventDeduplicator.estimatedPlayTimeMs(resolved.durationSec)

                        when (
                            upsertOrUpgradeExactEvent(
                                songId = resolved.songId,
                                wallClock = wallClock,
                                playTimeMs = playTimeMs,
                                source = EventSource.LASTFM,
                                externalKey = externalKey,
                            )
                        ) {
                            ExactWriteOutcome.INSERTED -> {
                                inserted++
                                newlyImportedPlays +=
                                    HistoryPlay(
                                        songId = resolved.songId,
                                        timestamp = wallClock.storedTimestampMs,
                                        playTime = playTimeMs,
                                        duration = resolved.durationSec,
                                    )
                            }
                            ExactWriteOutcome.UPGRADED_YTM -> {
                                upgraded++
                            }
                            ExactWriteOutcome.DUPLICATE -> {
                                skipped++
                            }
                        }
                    }

                    // Persist cursors ONLY for phases that completed cleanly so no pages are ever lost.
                    context.dataStore.edit { mutablePrefs ->
                        if (forwardCompletedCleanly && newestSeenInForward > 0L) {
                            mutablePrefs[newestKey] = newestSeenInForward
                        }
                        if (oldestSeen > 0L) {
                            mutablePrefs[oldestKey] = oldestSeen
                        }
                        if (nextBackfillDone) {
                            mutablePrefs[backfillDoneKey] = true
                        }
                    }

                    // Snapshot Last.fm top charts (12month & overall) for Wrapped enrichment.
                    val topStatsSaved = importLastFmTopCharts(username, localIndex, warnings)

                    if (newlyImportedPlays.isNotEmpty()) {
                        algoEngine.ingestExternalHistory(newlyImportedPlays)
                    }

                    val summary =
                        ListeningImportSummary(
                            source = EventSource.LASTFM,
                            fetched = uniqueScrobbles.size,
                            insertedEvents = inserted,
                            upgradedEvents = upgraded,
                            skippedDuplicates = skipped,
                            unmatched = unmatched,
                            topStatsSaved = topStatsSaved,
                            warnings = warnings,
                        )
                    _status.value = _status.value.copy(lastLastFmSummary = summary)
                    Timber.i("Last.fm history import done: %s", summary)
                    summary
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Last.fm history import failed")
                    ListeningImportSummary(EventSource.LASTFM, warnings = warnings + e.javaClass.simpleName)
                } finally {
                    _status.value = _status.value.copy(lastFmRunning = false)
                    lastFmMutex.unlock()
                }
            }

        // ── 3. Spotify (authenticated, rate-limit safe, spclient fallbacks) ─

        suspend fun importSpotifyListeningStats(forceFull: Boolean = false): ListeningImportSummary =
            withContext(Dispatchers.IO) {
                if (!spotifyMutex.tryLock()) {
                    return@withContext ListeningImportSummary(EventSource.SPOTIFY_RECENT)
                }
                _status.value = _status.value.copy(spotifyRunning = true)
                val warnings = mutableListOf<String>()
                try {
                    val prefs = context.dataStore.data.first()
                    if (prefs[SpotifySpDcKey].isNullOrBlank()) {
                        return@withContext ListeningImportSummary(EventSource.SPOTIFY_RECENT)
                    }
                    val nowMs = System.currentTimeMillis()
                    val cooldownUntil = prefs[SPOTIFY_STATS_COOLDOWN_KEY] ?: 0L
                    if (!forceFull && cooldownUntil > nowMs) {
                        Timber.d("Spotify listening stats skipped — cooldown active (%ds left)", (cooldownUntil - nowMs) / 1000L)
                        return@withContext ListeningImportSummary(EventSource.SPOTIFY_RECENT)
                    }

                    val accountId = prefs[SpotifyActiveAccountIdKey].orEmpty().ifBlank { "default" }
                    val topSyncKey = spotifyTopSyncKey(accountId)
                    val recentSyncKey = spotifyRecentSyncKey(accountId)
                    val lastTopSync = prefs[topSyncKey] ?: 0L
                    val lastRecentSync = prefs[recentSyncKey] ?: 0L
                    val shouldSyncTop = forceFull || (nowMs - lastTopSync) >= SPOTIFY_TOP_STATS_TTL_MS
                    val shouldSyncRecent = forceFull || (nowMs - lastRecentSync) >= SPOTIFY_RECENT_TTL_MS
                    if (!shouldSyncTop && !shouldSyncRecent) {
                        return@withContext ListeningImportSummary(EventSource.SPOTIFY_RECENT)
                    }

                    val localIndex = buildLocalSongIndex(database.statsImport.localSongLookupRows())
                    val remoteCache = HashMap<String, ResolvedSong?>()
                    var topTrackResolveBudget = SPOTIFY_TOP_TRACK_SEARCH_CAP
                    var recentResolveBudget = SPOTIFY_RECENT_SEARCH_CAP

                    var topStatsSaved = 0
                    var topSyncSucceededAny = false
                    var recentSyncAttemptedAndClean = false
                    var rateLimited = false
                    val matchedTopTracksForAlgo = mutableListOf<Pair<String, String>>()

                    suspend fun handleRateLimit(e: SpotifyRateLimitedException) {
                        rateLimited = true
                        val retryMs = (e.retryAfterSeconds.coerceAtLeast(30L)) * 1_000L
                        val until = System.currentTimeMillis() + retryMs
                        context.dataStore.edit { it[SPOTIFY_STATS_COOLDOWN_KEY] = until }
                        warnings += "rate_limited_${e.retryAfterSeconds}s"
                        Timber.w("Spotify listening stats rate-limited (429), cooling down for %ds", e.retryAfterSeconds)
                    }

                    // Resolve current Spotify userId (from prefs or GQL profileAttributes) for spclient fallback.
                    var spotifyUserId: String? = accountId.takeUnless { it == "default" }
                    suspend fun ensureSpotifyUserId(): String? {
                        if (!spotifyUserId.isNullOrBlank()) return spotifyUserId
                        spotifyUserId =
                            runCatching {
                                spotifyLibrary.withAuthenticatedCall { Spotify.me().getOrThrow().id }
                            }.getOrNull()?.takeIf { it.isNotBlank() }
                        return spotifyUserId
                    }

                    // ── Phase A: Top Tracks & Top Artists (short / medium / long term) ──
                    if (shouldSyncTop) {
                        val timeRanges = listOf("short_term", "medium_term", "long_term")
                        var restTopTracksForbidden = false
                        var restTopArtistsForbidden = false

                        for (range in timeRanges) {
                            if (rateLimited) break

                            // Top Tracks
                            if (!restTopTracksForbidden) {
                                val tracksRes =
                                    listeningHistoryResult {
                                        spotifyLibrary.withAuthenticatedCall {
                                            Spotify.topTracks(timeRange = range, limit = 50).getOrThrow()
                                        }
                                    }

                                tracksRes.onSuccess { paging ->
                                    topSyncSucceededAny = true
                                    val entities =
                                        paging.items.mapIndexed { idx, track ->
                                            val localId =
                                                resolveLocalOnly(track, localIndex)
                                                    ?: if (idx < 25 && topTrackResolveBudget > 0) {
                                                        resolveSpotifyTrackForHistory(
                                                            track = track,
                                                            localIndex = localIndex,
                                                            remoteCache = remoteCache,
                                                            canSearchRemote = { topTrackResolveBudget > 0 },
                                                            onRemoteSearchConsumed = { topTrackResolveBudget-- },
                                                        )?.songId
                                                    } else {
                                                        null
                                                    }
                                            if (localId != null) {
                                                matchedTopTracksForAlgo += track.id to localId
                                            }
                                            ExternalTopStatEntity(
                                                source = ExternalStatSource.SPOTIFY,
                                                entityType = ExternalStatType.TRACK,
                                                timeRange = range,
                                                rank = idx + 1,
                                                externalId = track.id,
                                                localId = localId,
                                                title = track.name,
                                                subtitle = track.artists.joinToString(", ") { it.name }.ifBlank { null },
                                                thumbnailUrl = SpotifyMapper.getTrackThumbnail(track),
                                                playCount = null,
                                                genres = null,
                                                fetchedAt = nowMs,
                                            )
                                        }
                                    database.statsImport.replaceTopStats(
                                        source = ExternalStatSource.SPOTIFY,
                                        entityType = ExternalStatType.TRACK,
                                        timeRange = range,
                                        items = entities,
                                    )
                                    topStatsSaved += entities.size
                                }.onFailure { e ->
                                    if (e is CancellationException) throw e
                                    when (e) {
                                        is SpotifyRateLimitedException -> handleRateLimit(e)
                                        is Spotify.SpotifyException -> {
                                            Timber.w("Spotify topTracks(%s) failed HTTP %d: %s", range, e.statusCode, e.message)
                                            warnings += "topTracks_$range:http_${e.statusCode}"
                                            if (e.statusCode == 403) restTopTracksForbidden = true
                                        }
                                        else -> {
                                            Timber.w(e, "Spotify topTracks(%s) failed", range)
                                            warnings += "topTracks_$range:${e.javaClass.simpleName}"
                                        }
                                    }
                                }
                                if (!rateLimited) delay(SPOTIFY_REST_SPACING_MS)
                            }

                            if (rateLimited) break

                            // Top Artists
                            if (!restTopArtistsForbidden) {
                                val artistsRes =
                                    runCatching {
                                        spotifyLibrary.withAuthenticatedCall {
                                            Spotify.topArtists(timeRange = range, limit = 50).getOrThrow()
                                        }
                                    }
                                artistsRes.onSuccess { paging ->
                                    topSyncSucceededAny = true
                                    topStatsSaved += saveSpotifyTopArtists(range, paging.items, nowMs)
                                }.onFailure { e ->
                                    if (e is CancellationException) throw e
                                    when (e) {
                                        is SpotifyRateLimitedException -> handleRateLimit(e)
                                        is Spotify.SpotifyException -> {
                                            Timber.w("Spotify topArtists(%s) failed HTTP %d: %s", range, e.statusCode, e.message)
                                            warnings += "topArtists_$range:http_${e.statusCode}"
                                            if (e.statusCode == 403) restTopArtistsForbidden = true
                                        }
                                        else -> {
                                            Timber.w(e, "Spotify topArtists(%s) failed", range)
                                            warnings += "topArtists_$range:${e.javaClass.simpleName}"
                                        }
                                    }
                                }
                                if (!rateLimited) delay(SPOTIFY_REST_SPACING_MS)
                            }
                        }

                        // Fallback: if REST me/top/artists returned 403, try Web Player spclient profile top artists.
                        if (restTopArtistsForbidden && !rateLimited) {
                            val uid = ensureSpotifyUserId()
                            if (!uid.isNullOrBlank()) {
                                runCatching {
                                    spotifyLibrary.withAuthenticatedCall {
                                        Spotify.spclientProfileTopArtists(uid, limit = 50).getOrThrow()
                                    }
                                }.onSuccess { fallbackArtists ->
                                    if (fallbackArtists.isNotEmpty()) {
                                        topSyncSucceededAny = true
                                        topStatsSaved += saveSpotifyTopArtists("short_term", fallbackArtists, nowMs)
                                        Timber.i("Spotify spclient fallback recovered %d top artists", fallbackArtists.size)
                                    }
                                }.onFailure { e ->
                                    if (e is CancellationException) throw e
                                    if (e is SpotifyRateLimitedException) {
                                        handleRateLimit(e)
                                    } else {
                                        Timber.w(e, "Spotify spclient topArtists fallback failed")
                                        warnings += "spclient_topArtists:${e.javaClass.simpleName}"
                                    }
                                }
                            }
                        }

                        // Persist resolved Spotify top tracks into spotify_import (SPOTIFY_TOP_SONG) for AlgoEngine.
                        if (matchedTopTracksForAlgo.isNotEmpty()) {
                            val distinctMatched = matchedTopTracksForAlgo.distinctBy { it.second }
                            database.withTransaction {
                                database.algo.clearSpotifyImported(SPOTIFY_TOP_SONG)
                                distinctMatched.forEach { (sourceId, localId) ->
                                    saveSpotifyImport(
                                        SpotifyImportMap(
                                            accountId = accountId,
                                            kind = SPOTIFY_TOP_SONG,
                                            sourceId = sourceId,
                                            localId = localId,
                                            updatedAt = nowMs,
                                        ),
                                    )
                                }
                            }
                        }
                    }

                    // ── Phase B: Recently Played (REST v1 + spclient fallback) ──
                    var fetched = 0
                    var inserted = 0
                    var upgraded = 0
                    var skipped = 0
                    var unmatched = 0
                    val newlyImportedPlays = mutableListOf<HistoryPlay>()

                    if (shouldSyncRecent && !rateLimited) {
                        val recentPairs = mutableListOf<Pair<SpotifyTrack, Instant>>()
                        var restRecentForbidden = false

                        val recentRes =
                            runCatching {
                                spotifyLibrary.withAuthenticatedCall {
                                    Spotify.recentlyPlayed(limit = 50).getOrThrow()
                                }
                            }
                        recentRes.onSuccess { recent ->
                            recentSyncAttemptedAndClean = true
                            recent.items.forEach { item ->
                                val playedAt = runCatching { Instant.parse(item.playedAt) }.getOrNull()
                                if (playedAt != null) recentPairs += item.track to playedAt
                            }
                        }.onFailure { e ->
                            if (e is CancellationException) throw e
                            when (e) {
                                is SpotifyRateLimitedException -> handleRateLimit(e)
                                is Spotify.SpotifyException -> {
                                    Timber.w("Spotify recentlyPlayed failed HTTP %d: %s", e.statusCode, e.message)
                                    warnings += "recentlyPlayed:http_${e.statusCode}"
                                    if (e.statusCode == 403 || e.statusCode == 404) restRecentForbidden = true
                                }
                                else -> {
                                    Timber.w(e, "Spotify recentlyPlayed failed")
                                    warnings += "recentlyPlayed:${e.javaClass.simpleName}"
                                }
                            }
                        }

                        // Fallback: Web Player spclient recently-played + batch track lookup.
                        if (restRecentForbidden && !rateLimited) {
                            val uid = ensureSpotifyUserId()
                            if (!uid.isNullOrBlank()) {
                                runCatching {
                                    spotifyLibrary.withAuthenticatedCall {
                                        Spotify.spclientRecentlyPlayed(uid, limit = 50).getOrThrow()
                                    }
                                }.onSuccess { contexts ->
                                    val trackEntries = contexts.mapNotNull { ctx ->
                                        val tid = ctx.trackId ?: return@mapNotNull null
                                        tid to Instant.ofEpochSecond(ctx.lastPlayedTimeSec)
                                    }
                                    if (trackEntries.isNotEmpty()) {
                                        delay(SPOTIFY_REST_SPACING_MS)
                                        val tracksById =
                                            runCatching {
                                                spotifyLibrary.withAuthenticatedCall {
                                                    Spotify.tracksByIds(trackEntries.map { it.first }).getOrThrow()
                                                }
                                            }.getOrDefault(emptyList()).associateBy { it.id }
                                        trackEntries.forEach { (tid, playedAt) ->
                                            tracksById[tid]?.let { track -> recentPairs += track to playedAt }
                                        }
                                        if (recentPairs.isNotEmpty()) {
                                            recentSyncAttemptedAndClean = true
                                            Timber.i("Spotify spclient fallback recovered %d recently played tracks", recentPairs.size)
                                        }
                                    }
                                }.onFailure { e ->
                                    if (e is CancellationException) throw e
                                    if (e is SpotifyRateLimitedException) {
                                        handleRateLimit(e)
                                    } else {
                                        Timber.w(e, "Spotify spclient recentlyPlayed fallback failed")
                                        warnings += "spclient_recentlyPlayed:${e.javaClass.simpleName}"
                                    }
                                }
                            }
                        }

                        for ((track, playedInstant) in recentPairs) {
                            fetched++
                            val resolved =
                                resolveSpotifyTrackForHistory(
                                    track = track,
                                    localIndex = localIndex,
                                    remoteCache = remoteCache,
                                    canSearchRemote = { recentResolveBudget > 0 },
                                    onRemoteSearchConsumed = { recentResolveBudget-- },
                                )
                            if (resolved == null) {
                                unmatched++
                                continue
                            }

                            val wallClock = EventDeduplicator.instantToWallClock(playedInstant)
                            val externalKey = "spotify:${playedInstant.toEpochMilli()}:${resolved.songId}"
                            val durationSec =
                                resolved.durationSec.takeIf { it > 0 }
                                    ?: (track.durationMs / 1000).takeIf { it > 0 }
                                    ?: -1
                            val playTimeMs = EventDeduplicator.estimatedPlayTimeMs(durationSec)

                            when (
                                upsertOrUpgradeExactEvent(
                                    songId = resolved.songId,
                                    wallClock = wallClock,
                                    playTimeMs = playTimeMs,
                                    source = EventSource.SPOTIFY_RECENT,
                                    externalKey = externalKey,
                                )
                            ) {
                                ExactWriteOutcome.INSERTED -> {
                                    inserted++
                                    newlyImportedPlays +=
                                        HistoryPlay(
                                            songId = resolved.songId,
                                            timestamp = wallClock.storedTimestampMs,
                                            playTime = playTimeMs,
                                            duration = durationSec,
                                        )
                                }
                                ExactWriteOutcome.UPGRADED_YTM -> {
                                    upgraded++
                                }
                                ExactWriteOutcome.DUPLICATE -> {
                                    skipped++
                                }
                            }
                        }
                    }

                    // Persist per-account TTL timestamps so we don't hammer Spotify REST on every foreground resume.
                    context.dataStore.edit { mutablePrefs ->
                        if (shouldSyncTop && topSyncSucceededAny && !rateLimited) {
                            mutablePrefs[topSyncKey] = System.currentTimeMillis()
                        }
                        if (shouldSyncRecent && recentSyncAttemptedAndClean && !rateLimited) {
                            mutablePrefs[recentSyncKey] = System.currentTimeMillis()
                        }
                    }

                    val hasNewTopPriors = matchedTopTracksForAlgo.isNotEmpty()
                    if (newlyImportedPlays.isNotEmpty() || hasNewTopPriors) {
                        algoEngine.ingestExternalHistory(
                            plays = newlyImportedPlays,
                            refreshLibraryPrior = hasNewTopPriors,
                        )
                    }

                    val summary =
                        ListeningImportSummary(
                            source = EventSource.SPOTIFY_RECENT,
                            fetched = fetched,
                            insertedEvents = inserted,
                            upgradedEvents = upgraded,
                            skippedDuplicates = skipped,
                            unmatched = unmatched,
                            topStatsSaved = topStatsSaved,
                            warnings = warnings,
                        )
                    _status.value = _status.value.copy(lastSpotifySummary = summary)
                    Timber.i("Spotify listening stats import done: %s", summary)
                    summary
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Spotify listening stats import failed")
                    ListeningImportSummary(EventSource.SPOTIFY_RECENT, warnings = warnings + e.javaClass.simpleName)
                } finally {
                    _status.value = _status.value.copy(spotifyRunning = false)
                    spotifyMutex.unlock()
                }
            }

        // ── Shared helpers ──────────────────────────────────────────────────

        private suspend fun saveSpotifyTopArtists(
            range: String,
            artists: List<SpotifyArtist>,
            nowMs: Long,
        ): Int {
            val entities =
                artists.mapIndexed { idx, artist ->
                    ExternalTopStatEntity(
                        source = ExternalStatSource.SPOTIFY,
                        entityType = ExternalStatType.ARTIST,
                        timeRange = range,
                        rank = idx + 1,
                        externalId = artist.id,
                        localId = null,
                        title = artist.name,
                        subtitle = null,
                        thumbnailUrl = artist.images.firstOrNull()?.url,
                        playCount = null,
                        genres = artist.genres.takeIf { it.isNotEmpty() }?.joinToString(","),
                        fetchedAt = nowMs,
                    )
                }
            database.statsImport.replaceTopStats(
                source = ExternalStatSource.SPOTIFY,
                entityType = ExternalStatType.ARTIST,
                timeRange = range,
                items = entities,
            )
            return entities.size
        }

        private suspend fun fetchLastFmPages(
            username: String,
            maxPages: Int,
            fromEpochSec: Long?,
            toEpochSec: Long?,
            warnings: MutableList<String>,
        ): LastFmFetchResult {
            val scrobbles = mutableListOf<RawExternalScrobble>()
            var currentPage = 1
            var totalPages = 1
            var pagesFetched = 0
            var completedWithoutError = true
            var reachedEndOfHistory = false
            var maxUts: Long? = null
            var minUts: Long? = null

            while (currentPage <= maxPages && currentPage <= totalPages) {
                if (currentPage > 1) delay(LASTFM_PAGE_DELAY_MS)
                val response =
                    LastFM
                        .getRecentTracks(
                            username = username,
                            page = currentPage,
                            limit = 200,
                            fromEpochSeconds = fromEpochSec,
                            toEpochSeconds = toEpochSec,
                        ).getOrElse { e ->
                            if (e is CancellationException) throw e
                            Timber.w(e, "Last.fm recent tracks page %d failed", currentPage)
                            warnings += "lastfm_page_$currentPage:${e.javaClass.simpleName}"
                            completedWithoutError = false
                            break
                        }
                pagesFetched++
                totalPages = response.recenttracks.attr?.totalPages?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                val tracks = response.recenttracks.track
                if (tracks.isEmpty()) {
                    reachedEndOfHistory = true
                    break
                }
                for (track in tracks) {
                    if (track.isNowPlaying) continue
                    val uts = track.timestampSeconds ?: continue
                    val title = track.name.trim()
                    val artist = track.artist?.text.orEmpty().trim()
                    if (title.isBlank() || artist.isBlank()) continue
                    if (maxUts == null || uts > maxUts) maxUts = uts
                    if (minUts == null || uts < minUts) minUts = uts
                    scrobbles += RawExternalScrobble(title = title, artist = artist, uts = uts)
                }
                if (currentPage >= totalPages) {
                    reachedEndOfHistory = true
                    break
                }
                currentPage++
            }

            return LastFmFetchResult(
                scrobbles = scrobbles,
                pagesFetched = pagesFetched,
                completedWithoutError = completedWithoutError,
                reachedEndOfHistory = completedWithoutError && reachedEndOfHistory,
                maxUts = maxUts,
                minUts = minUts,
            )
        }

        private suspend fun importLastFmTopCharts(
            username: String,
            localIndex: Map<String, LocalSongLookupRow>,
            warnings: MutableList<String>,
        ): Int {
            val nowMs = System.currentTimeMillis()
            var saved = 0
            for (period in listOf("12month", "overall")) {
                delay(LASTFM_PAGE_DELAY_MS)
                LastFM.getTopTracks(username = username, period = period, limit = 50).onSuccess { resp ->
                    val entities =
                        resp.toptracks.track.mapIndexed { idx, track ->
                            val artistName = track.artist?.name.orEmpty()
                            val localId = localIndex[normalizedTrackKey(artistName, track.name)]?.songId
                            ExternalTopStatEntity(
                                source = ExternalStatSource.LASTFM,
                                entityType = ExternalStatType.TRACK,
                                timeRange = period,
                                rank = track.attr?.rank?.toIntOrNull()?.takeIf { it > 0 } ?: (idx + 1),
                                externalId = "${artistName.lowercase()}|${track.name.lowercase()}",
                                localId = localId,
                                title = track.name,
                                subtitle = artistName.ifBlank { null },
                                thumbnailUrl = null,
                                playCount = track.playcount.toIntOrNull(),
                                genres = null,
                                fetchedAt = nowMs,
                            )
                        }
                    database.statsImport.replaceTopStats(
                        source = ExternalStatSource.LASTFM,
                        entityType = ExternalStatType.TRACK,
                        timeRange = period,
                        items = entities,
                    )
                    saved += entities.size
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    Timber.w(e, "Last.fm topTracks(%s) failed", period)
                    warnings += "lastfm_topTracks_$period:${e.javaClass.simpleName}"
                }

                delay(LASTFM_PAGE_DELAY_MS)
                LastFM.getTopArtists(username = username, period = period, limit = 50).onSuccess { resp ->
                    val entities =
                        resp.topartists.artist.mapIndexed { idx, artist ->
                            ExternalTopStatEntity(
                                source = ExternalStatSource.LASTFM,
                                entityType = ExternalStatType.ARTIST,
                                timeRange = period,
                                rank = artist.attr?.rank?.toIntOrNull()?.takeIf { it > 0 } ?: (idx + 1),
                                externalId = artist.name.lowercase(),
                                localId = null,
                                title = artist.name,
                                subtitle = null,
                                thumbnailUrl = null,
                                playCount = artist.playcount.toIntOrNull(),
                                genres = null,
                                fetchedAt = nowMs,
                            )
                        }
                    database.statsImport.replaceTopStats(
                        source = ExternalStatSource.LASTFM,
                        entityType = ExternalStatType.ARTIST,
                        timeRange = period,
                        items = entities,
                    )
                    saved += entities.size
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    Timber.w(e, "Last.fm topArtists(%s) failed", period)
                    warnings += "lastfm_topArtists_$period:${e.javaClass.simpleName}"
                }
            }
            return saved
        }

        /**
         * Atomically deduplicates an exact-timestamp event (`LASTFM` / `SPOTIFY_RECENT`) against
         * existing events in ±5 min, and upgrades any coarse `YTM_HISTORY` event on the same local
         * calendar day in-place so total play counts never double regardless of login order.
         */
        private suspend fun upsertOrUpgradeExactEvent(
            songId: String,
            wallClock: WallClockEventTime,
            playTimeMs: Long,
            source: String,
            externalKey: String,
        ): ExactWriteOutcome =
            database.withTransaction {
                if (statsImport.existsBySourceAndExternalKey(source, externalKey)) {
                    return@withTransaction ExactWriteOutcome.DUPLICATE
                }
                val nearby =
                    statsImport.eventsForSongInWindow(
                        songId = songId,
                        fromMs = wallClock.storedTimestampMs - EventDeduplicator.EXACT_DEDUPE_WINDOW_MS,
                        toMs = wallClock.storedTimestampMs + EventDeduplicator.EXACT_DEDUPE_WINDOW_MS,
                    )
                if (!EventDeduplicator.shouldInsertExactEvent(source, externalKey, wallClock.storedTimestampMs, nearby)) {
                    return@withTransaction ExactWriteOutcome.DUPLICATE
                }

                // If a coarse YTM_HISTORY event exists for this song on the same day, upgrade it
                // in-place with the exact timestamp instead of inserting a duplicate play.
                val coarseYtmOnSameDay =
                    statsImport.findNearestEventBySourceInWindow(
                        songId = songId,
                        source = EventSource.YTM_HISTORY,
                        fromMs = wallClock.dayStartMs,
                        toMs = wallClock.dayEndMs,
                        targetMs = wallClock.storedTimestampMs,
                    )
                if (coarseYtmOnSameDay != null) {
                    statsImport.upgradeEventInPlace(
                        eventId = coarseYtmOnSameDay.id,
                        timestampMs = wallClock.storedTimestampMs,
                        playTimeMs = playTimeMs,
                        source = source,
                        externalKey = externalKey,
                    )
                    val playTimeDelta = playTimeMs - coarseYtmOnSameDay.playTime
                    if (playTimeDelta != 0L) {
                        getSongByIdBlocking(songId)?.song?.let { currentSong ->
                            update(currentSong.copy(totalPlayTime = (currentSong.totalPlayTime + playTimeDelta).coerceAtLeast(0L)))
                        }
                    }
                    return@withTransaction ExactWriteOutcome.UPGRADED_YTM
                }

                insert(
                    Event(
                        songId = songId,
                        timestamp = wallClock.localDateTime,
                        playTime = playTimeMs,
                        source = source,
                        externalKey = externalKey,
                    ),
                )
                val year = wallClock.localDateTime.year
                val month = wallClock.localDateTime.monthValue
                val oldCount = getPlayCountByMonth(songId, year, month).first()
                if (oldCount <= 0) {
                    insert(PlayCountEntity(songId, year, month, 0))
                }
                incrementPlayCount(songId, year, month)
                getSongByIdBlocking(songId)?.song?.let { currentSong ->
                    update(currentSong.copy(totalPlayTime = currentSong.totalPlayTime + playTimeMs))
                }
                ExactWriteOutcome.INSERTED
            }

        private suspend fun persistImportedEvent(
            songId: String,
            timestamp: LocalDateTime,
            playTimeMs: Long,
            source: String,
            externalKey: String,
        ) {
            database.withTransaction {
                insert(
                    Event(
                        songId = songId,
                        timestamp = timestamp,
                        playTime = playTimeMs,
                        source = source,
                        externalKey = externalKey,
                    ),
                )
                val year = timestamp.year
                val month = timestamp.monthValue
                val oldCount = getPlayCountByMonth(songId, year, month).first()
                if (oldCount <= 0) {
                    insert(PlayCountEntity(songId, year, month, 0))
                }
                incrementPlayCount(songId, year, month)
                getSongByIdBlocking(songId)?.song?.let { currentSong ->
                    update(currentSong.copy(totalPlayTime = currentSong.totalPlayTime + playTimeMs))
                }
            }
        }

        private suspend fun ensureSongRow(metadata: MediaMetadata) {
            val existing = database.song(metadata.id).firstOrNull()
            if (existing == null) {
                database.withTransaction {
                    if (getSongByIdBlocking(metadata.id) == null) {
                        insert(metadata)
                    }
                }
            }
        }

        private suspend fun resolveSpotifyTrackForHistory(
            track: SpotifyTrack,
            localIndex: MutableMap<String, LocalSongLookupRow>,
            remoteCache: MutableMap<String, ResolvedSong?>,
            canSearchRemote: () -> Boolean,
            onRemoteSearchConsumed: () -> Unit,
        ): ResolvedSong? {
            resolveLocalOnly(track, localIndex)?.let { localId ->
                val dur = database.song(localId).firstOrNull()?.song?.duration ?: (track.durationMs / 1000)
                return ResolvedSong(localId, dur)
            }
            val key = normalizedTrackKey(track.artists.firstOrNull()?.name.orEmpty(), track.name)
            if (remoteCache.containsKey(key)) return remoteCache[key]
            if (!canSearchRemote()) return null
            onRemoteSearchConsumed()
            val metadata =
                runCatching { SpotifyPlaybackResolver.resolveToMetadata(track, minScore = EXTERNAL_MATCH_THRESHOLD_WITH_DURATION) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            val resolved =
                metadata?.let {
                    ensureSongRow(it)
                    val row = LocalSongLookupRow(it.id, it.title, it.artists.firstOrNull()?.name, it.duration)
                    localIndex[key] = row
                    ResolvedSong(it.id, it.duration)
                }
            remoteCache[key] = resolved
            return resolved
        }

        private suspend fun resolveLocalOnly(
            track: SpotifyTrack,
            localIndex: Map<String, LocalSongLookupRow>,
        ): String? {
            database.spotifySync
                .matchBySource(SpotifyMatchCache.KIND_TRACK, track.id)
                ?.localId
                ?.let { cachedId ->
                    if (database.song(cachedId).firstOrNull() != null) return cachedId
                }
            val key = normalizedTrackKey(track.artists.firstOrNull()?.name.orEmpty(), track.name)
            return localIndex[key]?.songId
        }

        private suspend fun resolveExternalTrack(
            title: String,
            artist: String,
            durationMs: Int,
            localIndex: MutableMap<String, LocalSongLookupRow>,
            remoteCache: MutableMap<String, ResolvedSong?>,
            canSearchRemote: () -> Boolean,
            onRemoteSearchConsumed: () -> Unit,
        ): ResolvedSong? {
            val key = normalizedTrackKey(artist, title)
            localIndex[key]?.let { row ->
                return ResolvedSong(row.songId, row.duration)
            }
            if (remoteCache.containsKey(key)) return remoteCache[key]
            if (!canSearchRemote()) return null
            onRemoteSearchConsumed()

            val query = "$artist $title".trim()
            val searchPage =
                YouTube
                    .search(query, YouTube.SearchFilter.FILTER_SONG)
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            val candidates = searchPage?.items.orEmpty().filterIsInstance<SongItem>()
            val threshold =
                if (durationMs > 0) EXTERNAL_MATCH_THRESHOLD_WITH_DURATION else EXTERNAL_MATCH_THRESHOLD_NO_DURATION
            val best =
                candidates
                    .map { candidate ->
                        val score =
                            EventDeduplicator.bestExternalTrackMatchScore(
                                targetTitle = title,
                                targetArtist = artist,
                                targetDurationMs = durationMs,
                                candidateTitle = candidate.title,
                                candidateArtists = candidate.artists.map { it.name },
                                candidateDurationSec = candidate.duration,
                            )
                        candidate to score
                    }.maxByOrNull { it.second }
                    ?.takeIf { it.second >= threshold }
                    ?.first

            val resolved =
                best?.let { songItem ->
                    val metadata = songItem.toMediaMetadata()
                    ensureSongRow(metadata)
                    localIndex[key] =
                        LocalSongLookupRow(
                            songId = metadata.id,
                            title = metadata.title,
                            artistName = metadata.artists.firstOrNull()?.name,
                            duration = metadata.duration,
                        )
                    ResolvedSong(metadata.id, metadata.duration)
                }
            remoteCache[key] = resolved
            return resolved
        }

        private fun buildLocalSongIndex(rows: List<LocalSongLookupRow>): MutableMap<String, LocalSongLookupRow> {
            val index = HashMap<String, LocalSongLookupRow>(rows.size)
            for (row in rows) {
                val artist = row.artistName.orEmpty()
                val key = normalizedTrackKey(artist, row.title)
                if (key.isNotBlank() && !index.containsKey(key)) {
                    index[key] = row
                }
            }
            return index
        }

        private fun normalizedTrackKey(
            artist: String,
            title: String,
        ): String {
            val normArtist = SpotifyMapper.normalizeArtist(artist)
            val normTitle = SpotifyMapper.normalizeTitle(title)
            return "$normArtist|$normTitle"
        }

        private fun lastFmNewestCursorKey(username: String) =
            longPreferencesKey("lastfm_history_newest_uts_${username.lowercase()}")

        private fun lastFmOldestCursorKey(username: String) =
            longPreferencesKey("lastfm_history_oldest_uts_${username.lowercase()}")

        private fun lastFmBackfillDoneKey(username: String) =
            booleanPreferencesKey("lastfm_history_backfill_done_${username.lowercase()}")

        private fun spotifyTopSyncKey(accountId: String) =
            longPreferencesKey("spotify_top_stats_last_sync_${accountId.lowercase()}")

        private fun spotifyRecentSyncKey(accountId: String) =
            longPreferencesKey("spotify_recent_last_sync_${accountId.lowercase()}")

        private enum class ExactWriteOutcome {
            INSERTED,
            UPGRADED_YTM,
            DUPLICATE,
        }

        private data class RawExternalScrobble(
            val title: String,
            val artist: String,
            val uts: Long,
        )

        private data class LastFmFetchResult(
            val scrobbles: List<RawExternalScrobble>,
            val pagesFetched: Int,
            val completedWithoutError: Boolean,
            val reachedEndOfHistory: Boolean,
            val maxUts: Long?,
            val minUts: Long?,
        )

        private data class ResolvedSong(
            val songId: String,
            val durationSec: Int,
        )

        companion object {
            private const val YOUTUBE_VIDEO_ID_LENGTH = 11
            private const val DEFAULT_YTM_MAX_PAGES = 12
            private const val DEFAULT_LASTFM_MAX_PAGES = 15
            private const val LASTFM_REMOTE_SEARCH_CAP = 150
            private const val SPOTIFY_TOP_TRACK_SEARCH_CAP = 30
            private const val SPOTIFY_RECENT_SEARCH_CAP = 50
            private const val EXTERNAL_MATCH_THRESHOLD_WITH_DURATION = 0.72
            private const val EXTERNAL_MATCH_THRESHOLD_NO_DURATION = 0.68
            private const val YTM_PAGE_DELAY_MS = 150L
            private const val LASTFM_PAGE_DELAY_MS = 250L
            private const val SPOTIFY_REST_SPACING_MS = 400L
            private const val SPOTIFY_TOP_STATS_TTL_MS = 6 * 60 * 60 * 1_000L
            private const val SPOTIFY_RECENT_TTL_MS = 15 * 60 * 1_000L

            private val SPOTIFY_STATS_COOLDOWN_KEY = longPreferencesKey("spotify_stats_cooldown_until_ms")
        }
    }

internal suspend fun <T> listeningHistoryResult(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }
