/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.vibra.algo.features.TagVocabulary
import app.vibra.algo.net.OkHttpAlgoHttp
import app.vibra.algo.net.musicBrainzArtistUrl
import app.vibra.algo.net.parseMusicBrainzArtist
import app.vibra.canvas.AppleArtistArtParser
import app.vibra.canvas.AppleArtistArtRepository
import app.vibra.domain.library.LibraryFacade
import app.vibra.domain.settings.rememberVibraSetting
import app.vibra.library.pinnedFirst
import app.vibra.spotify.SpotifyFolderRepository
import app.vibra.spotify.SpotifyResolvedFolder
import app.vibra.spotify.SpotifySyncRepository
import app.vibra.spotify.SpotifySyncState
import app.vibra.ui.profile.PeriodCounters
import app.vibra.ui.profile.PeriodRhythm
import app.vibra.ui.profile.StatsPeriod
import app.vibra.ui.profile.VibraStatsAnalytics
import app.vibra.ui.profile.WeeklyRhythm
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.ui.utils.resize

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  PAGE DATA — the library and listening rows behind the profile, library and stats
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  These pages used to read the database straight from composition. A page leaves
 *  composition when another one opens on top of it, so coming back restarted every flow
 *  empty: for a few frames the list had only its first rows, Compose clamped the restored
 *  scroll position to the top, and the rows (and the position) came back a moment later —
 *  the page jumped up and then down again in the middle of the back transition.
 *
 *  A ViewModel lives as long as its page is in the back stack and its StateFlows keep the
 *  last rows, so a page that comes back is complete in its very first frame and its list
 *  restores its own position. (Room keeps them current while the page is shown.)
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/**
 * Tracks initial Room stream readiness across the 4 primary library collections so the UI never
 * flashes an empty state just because one collection (e.g. albums) emitted `emptyList()` while
 * playlists or liked songs are still querying SQLite.
 */
internal class LibraryReadinessTracker {
    private val settledMask = java.util.concurrent.atomic.AtomicInteger(0)
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    fun onEmission(sourceBit: Int, isNonEmpty: Boolean) {
        if (isNonEmpty) {
            _loaded.value = true
            return
        }
        val mask = settledMask.updateAndGet { it or sourceBit }
        if ((mask and ALL_PRIMARY_MASK) == ALL_PRIMARY_MASK) {
            _loaded.value = true
        }
    }

    companion object {
        const val BIT_PLAYLISTS = 1 shl 0
        const val BIT_LIKED = 1 shl 1
        const val BIT_ALBUMS = 1 shl 2
        const val BIT_ARTISTS = 1 shl 3
        const val ALL_PRIMARY_MASK = BIT_PLAYLISTS or BIT_LIKED or BIT_ALBUMS or BIT_ARTISTS
    }
}

/** Library and this-week listening for the profile and library pages. */
@HiltViewModel
class VibraLibraryViewModel
    internal constructor(
        private val library: LibraryFacade,
        private val scope: CoroutineScope?,
        spotifySync: SpotifySyncRepository? = null,
        private val spotifyFolderRepository: SpotifyFolderRepository? = null,
    ) : ViewModel() {
        @Inject
        constructor(
            library: LibraryFacade,
            spotifySync: SpotifySyncRepository,
            spotifyFolderRepository: SpotifyFolderRepository,
        ) : this(library, null, spotifySync, spotifyFolderRepository)

        private val weekAgo = daysAgoMillis(7)
        private val statsPrewarmStarted = AtomicBoolean(false)
        private val readiness = LibraryReadinessTracker()
        val loaded: StateFlow<Boolean> = readiness.loaded

        /**
         * Quietly pre-warms the Week [StatsSnapshotCache] and `#1` artist [app.vibra.performance.ArtworkPalettes]
         * off the Main Thread while Profile sits idle, so even the very first tap into Your Stats opens
         * with Frame 0 real data + real accent color (zero skeleton flash, zero blue->accent flash,
         * zero mid-transition Room recomposition spike at 120 Hz).
         */
        fun prewarmWeekStatsSnapshot(
            context: android.content.Context? = null,
            topArtistArtworkUrl: String? = null,
        ) {
            if (scope != null) return
            if (!statsPrewarmStarted.compareAndSet(false, true)) return
            viewModelScope.launch(Dispatchers.Default) {
                delay(350L)
                try {
                    val alreadyCached = StatsSnapshotCache.initialWeekUiState
                    var resolvedThumb = topArtistArtworkUrl?.takeIf { it.isNotBlank() }
                    if (alreadyCached == null) {
                        val start = daysAgoMillis(7)
                        val songs = library.mostPlayedMusicSongs(start, limit = 20).first()
                        val songStats = library.mostPlayedMusicSongsStats(start, limit = 100).first()
                        val artists = library.mostPlayedMusicArtists(start, limit = 10).first()
                        val albums = library.mostPlayedMusicAlbums(start, limit = 6).first()
                        val events = library.musicListeningEventsSince(start).first()
                        val firstSeen = library.musicSongFirstSeenMap().first()
                        val epochDays = library.distinctMusicListeningEpochDays().first()
                        val streak = VibraStatsAnalytics.computeStreakDays(epochDays)
                        val counters = VibraStatsAnalytics.computePeriodCounters(events, firstSeen, start)
                        val rhythm = VibraStatsAnalytics.computePeriodRhythm(events, StatsPeriod.Week)
                        val exactMinutes = VibraStatsAnalytics.msToMinutes(events.sumOf { it.playTimeMs.coerceAtLeast(0L) })
                        val snap =
                            PeriodSnapshot(
                                period = StatsPeriod.Week,
                                songs = songs,
                                playCounts = songStats.associate { it.id to it.songCountListened },
                                artists = artists,
                                albums = albums,
                                totalMinutes = exactMinutes,
                                rhythm = rhythm,
                                periodCounters = counters,
                                topGenre = null,
                            )
                        val topArtist = artists.firstOrNull()
                        val topSong = songs.firstOrNull()
                        val topArtistSnap =
                            if (topArtist != null || topSong != null) {
                                val name = topArtist?.artist?.name ?: topSong?.artists?.firstOrNull()?.name
                                if (name != null) {
                                    StatsTopArtistSnapshot(
                                        artistId = topArtist?.id,
                                        name = name,
                                        imageUrl = topArtist?.thumbnailUrl?.takeIf { it.isNotBlank() } ?: topSong?.song?.thumbnailUrl?.takeIf { it.isNotBlank() },
                                        minutes = VibraStatsAnalytics.msToMinutes(topArtist?.timeListened?.toLong() ?: 0L),
                                    )
                                } else {
                                    null
                                }
                            } else {
                                null
                            }
                        if (resolvedThumb == null) {
                            resolvedThumb = topArtistSnap?.imageUrl
                        }
                        StatsSnapshotCache.record(
                            period = StatsPeriod.Week,
                            snapshot = snap,
                            uiState =
                                StatsUiState(
                                    period = StatsPeriod.Week,
                                    isLoading = false,
                                    songs = snap.songs,
                                    playCounts = snap.playCounts,
                                    artists = snap.artists,
                                    albums = snap.albums,
                                    totalMinutes = snap.totalMinutes,
                                    streakDays = streak,
                                    rhythm = snap.rhythm,
                                    periodCounters = snap.periodCounters,
                                    topGenre = null,
                                    topArtist = topArtistSnap,
                                ),
                            streakDays = streak,
                        )
                    } else if (resolvedThumb == null) {
                        resolvedThumb = alreadyCached.topArtist?.imageUrl
                    }
                    // Pre-warm #1 artist palette off Main Thread so Frame 0 of StatsFlightOverlay &
                    // VibraStatsScreen start with the exact harmonized accent (zero blue->accent flash).
                    if (context != null && !resolvedThumb.isNullOrBlank() && app.vibra.performance.ArtworkPalettes.peek(resolvedThumb) == null) {
                        app.vibra.performance.ArtworkPalettes.load(context.applicationContext, resolvedThumb)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // Best-effort prewarm; VibraStatsViewModel handles live loading & retries.
                }
            }
        }

        val spotifySyncState: StateFlow<SpotifySyncState> =
            spotifySync?.state ?: MutableStateFlow(SpotifySyncState())
        val spotifyFolders: StateFlow<List<SpotifyResolvedFolder>> =
            spotifyFolderRepository?.folders ?: MutableStateFlow(emptyList())

        fun refreshSpotifyFolders() {
            spotifyFolderRepository?.refresh(force = true)
        }

        val playlists =
            library.playlistsByUpdatedDateAsc()
                .onEach { readiness.onEmission(LibraryReadinessTracker.BIT_PLAYLISTS, it.isNotEmpty()) }
                .retainEagerIn(this, scope, emptyList())
        val likedSongs =
            library.likedSongsPreview()
                .onEach { readiness.onEmission(LibraryReadinessTracker.BIT_LIKED, it.isNotEmpty()) }
                .retainEagerIn(this, scope, emptyList())
        val allLikedSongs =
            library.allLikedSongs()
                .onEach { readiness.onEmission(LibraryReadinessTracker.BIT_LIKED, it.isNotEmpty()) }
                .retainEagerIn(this, scope, emptyList())
        val likedCount = library.likedSongsCount().retainEagerIn(this, scope, 0)
        val onRepeat = library.mostPlayedMusicSongs(weekAgo, limit = 8).retainIn(this, scope, emptyList())
        val albums =
            library.albumsPreview()
                .onEach { readiness.onEmission(LibraryReadinessTracker.BIT_ALBUMS, it.isNotEmpty()) }
                .retainEagerIn(this, scope, emptyList())
        val allAlbums =
            library.allAlbums()
                .onEach { readiness.onEmission(LibraryReadinessTracker.BIT_ALBUMS, it.isNotEmpty()) }
                .retainEagerIn(this, scope, emptyList())
        val artists =
            library.artistsPreview()
                .onEach { readiness.onEmission(LibraryReadinessTracker.BIT_ARTISTS, it.isNotEmpty()) }
                .retainEagerIn(this, scope, emptyList())
        val allArtists =
            library.allArtists()
                .onEach { readiness.onEmission(LibraryReadinessTracker.BIT_ARTISTS, it.isNotEmpty()) }
                .retainEagerIn(this, scope, emptyList())

        /** The week's most played music artist (podcast-filtered, 1:1 with Your Stats v2). */
        val weekTopArtist =
            library.mostPlayedMusicArtists(weekAgo, limit = 1)
                .onEach { if (scope == null) ProfileQuickStatsCache.weekTopArtist = it }
                .retainEagerIn(
                    this,
                    scope,
                    if (scope == null) ProfileQuickStatsCache.weekTopArtist else emptyList(),
                )
        val weekSongs = library.mostPlayedMusicSongsStats(weekAgo, limit = 500).retainIn(this, scope, emptyList())
        val weekMinutes =
            library.musicListeningEventsSince(weekAgo)
                .map { events -> VibraStatsAnalytics.msToMinutes(events.sumOf { it.playTimeMs.coerceAtLeast(0L) }) }
                .onEach { if (scope == null) ProfileQuickStatsCache.weekMinutes = it }
                .retainEagerIn(
                    this,
                    scope,
                    if (scope == null) ProfileQuickStatsCache.weekMinutes else 0,
                )
        val listeningPresence: StateFlow<ProfileListeningPresence> =
            library.distinctMusicListeningEpochDays()
                .map { days ->
                    ProfileListeningPresence(
                        hasListeningHistory = days.isNotEmpty(),
                        streakDays = VibraStatsAnalytics.computeStreakDays(days),
                    )
                }
                .distinctUntilChanged()
                .onEach {
                    if (scope == null) {
                        ProfileQuickStatsCache.hasListeningStats = it.hasListeningHistory
                        ProfileQuickStatsCache.streakDays = it.streakDays
                    }
                }
                .retainEagerIn(
                    this,
                    scope,
                    if (scope == null) {
                        ProfileListeningPresence(
                            hasListeningHistory = ProfileQuickStatsCache.hasListeningStats,
                            streakDays = ProfileQuickStatsCache.streakDays,
                        )
                    } else {
                        ProfileListeningPresence()
                    },
                )
        val hasListeningStats: Flow<Boolean> =
            listeningPresence
                .map { it.hasListeningHistory }
                .distinctUntilChanged()
        val streakDays: Flow<Int> =
            listeningPresence
                .map { it.streakDays }
                .distinctUntilChanged()
    }

@Immutable
data class ProfileListeningPresence(
    val hasListeningHistory: Boolean = false,
    val streakDays: Int = 0,
)

/**
 * Process-scoped snapshot of the Profile quick-stats bento (top artist, weekly minutes, streak).
 *
 * Profile is pushed/popped on the NavHost back stack, so its [VibraLibraryViewModel] is recreated
 * on every reopen. Seeding the ViewModel's StateFlows from this cache eliminates the blank/loading
 * flash on Frame 0 while Room still refreshes the live values immediately via [retainEagerIn].
 */
internal object ProfileQuickStatsCache {
    @Volatile
    var hasListeningStats: Boolean = false

    @Volatile
    var weekTopArtist: List<Artist> = emptyList()

    @Volatile
    var weekMinutes: Int = 0

    @Volatile
    var streakDays: Int = 0
}

/**
 * Process-scoped snapshot cache for Your Stats v2 so opening Stats (first time after Profile
 * pre-warm or any repeat open) renders real Frame 0 data with zero skeleton flash and zero
 * mid-transition Room recomposition spike during the 120 Hz opening morph.
 */
internal object StatsSnapshotCache {
    @Volatile
    var snapshots: Map<StatsPeriod, PeriodSnapshot> = emptyMap()

    @Volatile
    var streakDays: Int = 0

    @Volatile
    var portraitsByArtistId: Map<String, String> = emptyMap()

    @Volatile
    var initialWeekUiState: StatsUiState? = null

    fun record(
        period: StatsPeriod,
        snapshot: PeriodSnapshot,
        uiState: StatsUiState,
        streakDays: Int,
        portraits: Map<String, String> = portraitsByArtistId,
    ) {
        snapshots = snapshots + (period to snapshot)
        this.streakDays = streakDays
        if (portraits.isNotEmpty()) {
            portraitsByArtistId = portraits
        }
        if (period == StatsPeriod.Week) {
            initialWeekUiState = uiState
        }
    }
}

/**
 * Immutable `#1` artist snapshot paired atomically with a specific [StatsPeriod].
 * [imageUrl] is guaranteed to belong strictly to [artistId] (never carried over from another artist).
 */
@Immutable
data class StatsTopArtistSnapshot(
    val artistId: String?,
    val name: String,
    val imageUrl: String?,
    val minutes: Int,
)

/** Immutable consolidated UI snapshot for Your Stats v2 (guarantees Compose skippability). */
@Immutable
data class StatsUiState(
    val period: StatsPeriod = StatsPeriod.Week,
    val isLoading: Boolean = true,
    val songs: List<Song> = emptyList(),
    val playCounts: Map<String, Int> = emptyMap(),
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val totalMinutes: Int = 0,
    val streakDays: Int = 0,
    val rhythm: PeriodRhythm = PeriodRhythm(emptyList(), -1, 0),
    val periodCounters: PeriodCounters = PeriodCounters(0, 0, 0),
    val topGenre: String? = null,
    val topArtist: StatsTopArtistSnapshot? = null,
) {
    val isEmpty: Boolean
        get() = !isLoading && songs.isEmpty() && artists.isEmpty() && totalMinutes == 0
}

internal data class PeriodSnapshot(
    val period: StatsPeriod,
    val songs: List<Song>,
    val playCounts: Map<String, Int>,
    val artists: List<Artist>,
    val albums: List<Album>,
    val totalMinutes: Int,
    val rhythm: PeriodRhythm,
    val periodCounters: PeriodCounters,
    val topGenre: String?,
)

/** Listening stats for the selected [StatsPeriod], strictly filtered to music (podcasts excluded). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class VibraStatsViewModel
    internal constructor(
        private val library: LibraryFacade,
        private val savedState: SavedStateHandle,
        scope: CoroutineScope?,
        private val metadataEnrichmentRegistry: app.vibra.metadata.MetadataEnrichmentRegistry? = null,
        private val artistPortraitResolver: (suspend (artist: Artist, songs: List<Song>, albums: List<Album>) -> String?)? = null,
    ) : ViewModel() {
        @Inject
        constructor(
            library: LibraryFacade,
            savedState: SavedStateHandle,
            metadataEnrichmentRegistry: app.vibra.metadata.MetadataEnrichmentRegistry,
        ) : this(library, savedState, null, metadataEnrichmentRegistry, null)

        private val effectiveScope: CoroutineScope = scope ?: viewModelScope
        private val offloadToDefault: Boolean = scope == null

        val period: StateFlow<StatsPeriod> = savedState.getStateFlow(PeriodKey, StatsPeriod.Week)

        private val from = period.map { it.days?.let(::daysAgoMillis) ?: 0L }
        private val weekStartUtcMillis =
            LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()

        val artists = from.flatMapLatest { library.mostPlayedMusicArtists(it, limit = 10) }.retainIn(this, scope, emptyList())
        val songs = from.flatMapLatest { library.mostPlayedMusicSongs(it, limit = 20) }.retainIn(this, scope, emptyList())
        val songStats = from.flatMapLatest { library.mostPlayedMusicSongsStats(it, limit = 1000) }.retainIn(this, scope, emptyList())
        val albums = from.flatMapLatest { library.mostPlayedMusicAlbums(it, limit = 6) }.retainIn(this, scope, emptyList())

        val streakDays =
            library.distinctMusicListeningEpochDays()
                .map { VibraStatsAnalytics.computeStreakDays(it) }
                .retainIn(this, scope, 0)

        val weeklyRhythm =
            library.musicListeningEventsSince(weekStartUtcMillis)
                .map { VibraStatsAnalytics.computeWeeklyRhythm(it) }
                .retainIn(this, scope, WeeklyRhythm(List(7) { 0 }, -1, 0))

        val periodCounters =
            combine(
                from.flatMapLatest { start -> library.musicListeningEventsSince(start).map { start to it } },
                library.musicSongFirstSeenMap(),
            ) { (start, events), firstSeen ->
                VibraStatsAnalytics.computePeriodCounters(events, firstSeen, start)
            }.retainIn(this, scope, PeriodCounters(0, 0, 0))

        /** Local persisted top genre for the active period, derived from `algo_song_tag`. */
        val topGenre: StateFlow<String?> =
            combine(songStats, artists) { statsRows, topArtists ->
                computeTopGenre(statsRows, topArtists)
            }.retainIn(this, scope, null)

        /** Per-period in-memory snapshot cache enabling 0 ms period switching with zero stale tearing. */
        private val periodSnapshotsCache =
            MutableStateFlow(if (scope == null) StatsSnapshotCache.snapshots else emptyMap())
        private val prewarmStarted = AtomicBoolean(false)

        /**
         * Strictly entity-keyed (`artistId -> portraitUrl`) map.
         * Out-of-order async portrait resolutions only ever write to their own `artistId` key and
         * can NEVER overwrite or leak into a different period's `#1` artist.
         */
        private val resolvedPortraitsByArtistId =
            MutableStateFlow(if (scope == null) StatsSnapshotCache.portraitsByArtistId else emptyMap())
        private val portraitRequestsInFlight = ConcurrentHashMap.newKeySet<String>()

        private val enrichmentEntriesFlow: Flow<Map<String, app.vibra.metadata.EnrichedMetadata>> =
            metadataEnrichmentRegistry?.entries ?: MutableStateFlow(emptyMap())

        private suspend fun computeTopGenre(
            statsRows: List<moe.rukamori.archivetune.db.entities.SongWithStats>,
            topArtists: List<Artist>,
        ): String? {
            if (statsRows.isEmpty() && topArtists.isEmpty()) return null
            val songPlayTime = statsRows.associate { it.id to (it.timeListened ?: 0L) }
            val artistIds = topArtists.map { it.id }
            val tags =
                runCatching {
                    library.getTagsForSongsAndArtists(
                        songIds = statsRows.take(60).map { it.id },
                        artistIds = artistIds,
                    )
                }.getOrDefault(emptyList())
            return VibraStatsAnalytics.resolveTopGenre(
                songPlayTimeMs = songPlayTime,
                artistIdsRanked = artistIds,
                tags = tags,
            )
        }

        private fun observePeriodSnapshot(targetPeriod: StatsPeriod): Flow<PeriodSnapshot> {
            val start = targetPeriod.days?.let(::daysAgoMillis) ?: 0L
            val coreFlow =
                combine(
                    library.mostPlayedMusicSongs(start, limit = 20),
                    library.mostPlayedMusicSongsStats(start, limit = 100),
                    library.mostPlayedMusicArtists(start, limit = 10),
                    library.mostPlayedMusicAlbums(start, limit = 6),
                ) { topSongs, topStats, topArtists, topAlbums ->
                    CorePeriodBundle(
                        songs = topSongs,
                        songStats = topStats,
                        artists = topArtists,
                        albums = topAlbums,
                    )
                }
            val eventsFlow =
                combine(
                    library.musicListeningEventsSince(start),
                    library.musicSongFirstSeenMap(),
                ) { events, firstSeen ->
                    val counters = VibraStatsAnalytics.computePeriodCounters(events, firstSeen, start)
                    val rhythm = VibraStatsAnalytics.computePeriodRhythm(events, targetPeriod)
                    val exactMinutes = VibraStatsAnalytics.msToMinutes(events.sumOf { it.playTimeMs.coerceAtLeast(0L) })
                    Triple(exactMinutes, rhythm, counters)
                }
            return combine(coreFlow, eventsFlow) { core, (exactMinutes, rhythm, counters) ->
                val genre = computeTopGenre(core.songStats, core.artists)
                PeriodSnapshot(
                    period = targetPeriod,
                    songs = core.songs,
                    playCounts = core.songStats.associate { it.id to it.songCountListened },
                    artists = core.artists,
                    albums = core.albums,
                    totalMinutes = exactMinutes,
                    rhythm = rhythm,
                    periodCounters = counters,
                    topGenre = genre,
                )
            }
        }

        private fun startPrewarmIfNeeded() {
            if (!prewarmStarted.compareAndSet(false, true)) return
            effectiveScope.launch {
                // Defer multi-period Room prewarm off the Main Thread until after the Profile -> Stats
                // opening morph settles so Frame 0..24 stay strictly inside the 8.33 ms 120 Hz budget.
                if (offloadToDefault) {
                    delay(450L)
                }
                val prewarmBlock: suspend () -> Unit = {
                    for (target in StatsPeriod.entries) {
                        if (target == period.value || target in periodSnapshotsCache.value) continue
                        try {
                            val snap = observePeriodSnapshot(target).first()
                            periodSnapshotsCache.update { cache ->
                                if (target in cache) cache else cache + (target to snap)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            // Best-effort prewarm; active period flow handles retries via resilientLibraryFlow.
                        }
                    }
                }
                if (offloadToDefault) {
                    withContext(Dispatchers.Default) { prewarmBlock() }
                } else {
                    prewarmBlock()
                }
            }
        }

        private fun maybeResolveTopArtistPortraitAsync(snap: PeriodSnapshot) {
            val topArtist = snap.artists.firstOrNull() ?: return
            val artistId = topArtist.id
            if (artistId.isBlank()) return
            if (artistId in resolvedPortraitsByArtistId.value) return
            val artistKey = app.vibra.metadata.MetadataNormalization.artistEntityKey(artistId)
            val artistAlias = app.vibra.metadata.MetadataNormalization.artistLookupAlias(topArtist.artist.name)
            if (metadataEnrichmentRegistry?.peekImageUrl(artistKey, artistAlias) != null) return
            // Only trigger background portrait resolution when a custom resolver is supplied (tests)
            // or when the production enrichment registry is wired.
            if (artistPortraitResolver == null && metadataEnrichmentRegistry == null) return
            if (!portraitRequestsInFlight.add(artistId)) return

            effectiveScope.launch {
                try {
                    val resolved =
                        if (artistPortraitResolver != null) {
                            artistPortraitResolver.invoke(topArtist, snap.songs, snap.albums)
                        } else {
                            resolvePortraitForArtistInternal(topArtist, snap.songs, snap.albums)
                        }
                    if (!resolved.isNullOrBlank()) {
                        recordResolvedArtistPortrait(artistId, resolved)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // Fallback thumbnail remains active for this artist.
                } finally {
                    portraitRequestsInFlight.remove(artistId)
                }
            }
        }

        internal fun recordResolvedArtistPortrait(
            artistId: String,
            portraitUrl: String,
        ) {
            if (artistId.isBlank() || portraitUrl.isBlank()) return
            resolvedPortraitsByArtistId.update { current ->
                if (current[artistId] == portraitUrl) current else current + (artistId to portraitUrl)
            }
        }

        private fun buildTopArtistSnapshot(
            snap: PeriodSnapshot,
            portraitsByArtistId: Map<String, String>,
        ): StatsTopArtistSnapshot? {
            val topArtist = snap.artists.firstOrNull()
            val topSong = snap.songs.firstOrNull()
            if (topArtist == null && topSong == null) return null

            val artistId = topArtist?.id
            val artistName =
                topArtist?.artist?.name
                    ?: topSong?.artists?.firstOrNull()?.name
                    ?: return null
            val fallbackSongThumb = topSong?.song?.thumbnailUrl?.takeIf { it.isNotBlank() }

            val imageUrl =
                if (artistId != null) {
                    portraitsByArtistId[artistId]?.takeIf { it.isNotBlank() }
                        ?: metadataEnrichmentRegistry?.peekImageUrl(
                            entityKey = app.vibra.metadata.MetadataNormalization.artistEntityKey(artistId),
                            lookupAlias = app.vibra.metadata.MetadataNormalization.artistLookupAlias(artistName),
                        )?.takeIf { it.isNotBlank() }
                        ?: topArtist.thumbnailUrl?.takeIf { it.isNotBlank() }
                        ?: fallbackSongThumb
                } else {
                    fallbackSongThumb
                }

            return StatsTopArtistSnapshot(
                artistId = artistId,
                name = artistName,
                imageUrl = imageUrl,
                minutes = VibraStatsAnalytics.msToMinutes(topArtist?.timeListened?.toLong() ?: 0L),
            )
        }

        private val periodSnapshot: Flow<PeriodSnapshot> =
            period
                .onStart { startPrewarmIfNeeded() }
                .flatMapLatest { activePeriod ->
                    flow {
                        periodSnapshotsCache.value[activePeriod]?.let { cached ->
                            maybeResolveTopArtistPortraitAsync(cached)
                            emit(cached)
                        }
                        observePeriodSnapshot(activePeriod).collect { fresh ->
                            periodSnapshotsCache.update { cache ->
                                if (cache[activePeriod] == fresh) cache else cache + (activePeriod to fresh)
                            }
                            maybeResolveTopArtistPortraitAsync(fresh)
                            emit(fresh)
                        }
                    }
                }

        /** Single reactive atomic UI state cancelling stale period queries immediately via `flatMapLatest`. */
        val uiState: StateFlow<StatsUiState> =
            combine(
                periodSnapshot,
                streakDays,
                resolvedPortraitsByArtistId,
                enrichmentEntriesFlow,
            ) { snap, streak, portraitsByArtistId, _ ->
                val state =
                    StatsUiState(
                        period = snap.period,
                        isLoading = false,
                        songs = snap.songs,
                        playCounts = snap.playCounts,
                        artists = snap.artists,
                        albums = snap.albums,
                        totalMinutes = snap.totalMinutes,
                        streakDays = streak,
                        rhythm = snap.rhythm,
                        periodCounters = snap.periodCounters,
                        topGenre = snap.topGenre,
                        topArtist = buildTopArtistSnapshot(snap, portraitsByArtistId),
                    )
                if (scope == null) {
                    StatsSnapshotCache.record(
                        period = snap.period,
                        snapshot = snap,
                        uiState = state,
                        streakDays = streak,
                        portraits = portraitsByArtistId,
                    )
                }
                state
            }.distinctUntilChanged().retainIn(
                this,
                scope,
                if (scope == null && period.value == StatsPeriod.Week) {
                    StatsSnapshotCache.initialWeekUiState ?: StatsUiState()
                } else {
                    StatsUiState()
                },
            )

        private val onDemandGenreCache = LinkedHashMap<String, String?>()

        /**
         * Resolves the #1 artist portrait URL for the currently displayed period snapshot following
         * the exact Artist-screen chain, and caches the result strictly under that `artistId`.
         */
        suspend fun resolveTopArtistPortraitUrl(): String? {
            val state = uiState.value
            val topArtist = state.artists.firstOrNull() ?: artists.value.firstOrNull()
            val currentSongs = state.songs.ifEmpty { songs.value }
            val currentAlbums = state.albums.ifEmpty { albums.value }
            val topSongCover = currentSongs.firstOrNull()?.song?.thumbnailUrl?.resize(1000, 1000)
            if (topArtist == null) return topSongCover

            resolvedPortraitsByArtistId.value[topArtist.id]?.takeIf { it.isNotBlank() }?.let { return it }

            val resolved =
                if (artistPortraitResolver != null) {
                    artistPortraitResolver.invoke(topArtist, currentSongs, currentAlbums)
                } else {
                    resolvePortraitForArtistInternal(topArtist, currentSongs, currentAlbums)
                }
            if (!resolved.isNullOrBlank()) {
                recordResolvedArtistPortrait(topArtist.id, resolved)
                return resolved
            }
            return topArtist.thumbnailUrl?.takeIf { it.isNotBlank() }?.resize(1000, 1000) ?: topSongCover
        }

        private suspend fun resolvePortraitForArtistInternal(
            topArtist: Artist,
            periodSongs: List<Song>,
            periodAlbums: List<Album>,
        ): String? =
            withContext(Dispatchers.IO) {
                val topSongCover = periodSongs.firstOrNull()?.song?.thumbnailUrl?.resize(1000, 1000)
                val artistId = topArtist.id
                val artistName = topArtist.artist.name

                // 0. Global persistent enrichment registry (instant O(1), survives restarts)
                val artistKey = app.vibra.metadata.MetadataNormalization.artistEntityKey(artistId)
                val artistAlias = app.vibra.metadata.MetadataNormalization.artistLookupAlias(artistName)
                metadataEnrichmentRegistry?.peekImageUrl(artistKey, artistAlias)?.let { return@withContext it }

                // 1. Apple Music (instant memory cache first, then verified lookup)
                AppleArtistArtRepository.shared.cached(artistId)?.let { cachedArt ->
                    metadataEnrichmentRegistry?.recordAppleArtistArt(artistId, artistName, cachedArt)
                    return@withContext cachedArt.heroUrl
                }

                val catalogueTitles =
                    buildList {
                        periodSongs
                            .filter { s -> s.artists.any { it.id == artistId || it.name.equals(artistName, ignoreCase = true) } }
                            .forEach { add(it.song.title) }
                        periodAlbums
                            .filter { a -> a.artists.any { it.id == artistId || it.name.equals(artistName, ignoreCase = true) } }
                            .forEach { add(it.album.title) }
                        runCatching { library.getArtistSongs(artistId) }
                            .getOrDefault(emptyList())
                            .forEach { add(it.song.title) }
                    }.distinct().toMutableList()

                var ytFallbackThumb = topArtist.thumbnailUrl?.takeIf { it.isNotBlank() }

                // If local library lacks catalogue titles (or YT thumbnail), fetch artist page once
                if (catalogueTitles.isEmpty() || ytFallbackThumb == null) {
                    val page =
                        withTimeoutOrNull(3_000L) {
                            runCatching { YouTube.artist(artistId).getOrNull() }.getOrNull()
                        }
                    if (page != null) {
                        if (ytFallbackThumb == null) {
                            ytFallbackThumb = page.artist.thumbnail
                        }
                        page.sections.forEach { section ->
                            section.items.forEach { item ->
                                when (item) {
                                    is SongItem -> catalogueTitles.add(item.title)
                                    is AlbumItem -> catalogueTitles.add(item.title)
                                    else -> Unit
                                }
                            }
                        }
                    }
                }

                if (catalogueTitles.isNotEmpty() && !AppleArtistArtRepository.shared.hasSettled(artistId)) {
                    val appleArt =
                        withTimeoutOrNull(4_000L) {
                            AppleArtistArtRepository.shared.artFor(
                                browseId = artistId,
                                artistName = artistName,
                                catalogueTitles = catalogueTitles,
                            )
                        }
                    if (appleArt != null && appleArt.heroUrl.isNotBlank()) {
                        metadataEnrichmentRegistry?.recordAppleArtistArt(artistId, artistName, appleArt)
                        return@withContext appleArt.heroUrl
                    }
                }

                // 2. Spotify artist image fallback (when authenticated)
                val spotifyUrl =
                    if (Spotify.isAuthenticated()) {
                        withTimeoutOrNull(3_000L) {
                            try {
                                val expectedKey = AppleArtistArtParser.matchKey(artistName)
                                val result = Spotify.search(query = artistName, types = listOf("artist"), limit = 5).getOrNull()
                                val match =
                                    result?.artists?.items?.firstOrNull {
                                        AppleArtistArtParser.matchKey(it.name) == expectedKey
                                    } ?: result?.artists?.items?.firstOrNull()
                                match?.images
                                    ?.maxByOrNull { (it.width ?: 0) * (it.height ?: 0) }
                                    ?.url
                                    ?.takeIf { it.isNotBlank() }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                null
                            }
                        }
                    } else {
                        null
                    }
                if (!spotifyUrl.isNullOrBlank()) {
                    metadataEnrichmentRegistry?.record(
                        app.vibra.metadata.EnrichedMetadata(
                            entityKey = artistKey,
                            entityType = app.vibra.metadata.EnrichmentEntityType.ARTIST,
                            lookupAlias = artistAlias,
                            source = app.vibra.metadata.EnrichmentSource.SPOTIFY,
                            imageUrl = spotifyUrl,
                        ),
                        immediateFlush = true,
                    )
                    return@withContext spotifyUrl
                }

                // 3. YouTube Music artist thumbnail fallback (high-res square), then top song cover
                ytFallbackThumb?.resize(1000, 1000) ?: topSongCover
            }

        private data class CorePeriodBundle(
            val songs: List<Song>,
            val songStats: List<moe.rukamori.archivetune.db.entities.SongWithStats>,
            val artists: List<Artist>,
            val albums: List<Album>,
        )

        /**
         * Returns the top genre for the active period, falling back to a quick MusicBrainz / Spotify
         * artist lookup if the local `algo_song_tag` table has not tagged the user's top artists yet.
         */
        suspend fun resolveTopGenreForExport(locale: Locale = Locale.getDefault()): String? {
            topGenre.value?.takeIf { it.isNotBlank() }?.let { return it }
            val topArtists = artists.value.take(3)
            if (topArtists.isEmpty()) return null
            val cacheKey = "${topArtists.joinToString(",") { it.id }}|${locale.language}"
            synchronized(onDemandGenreCache) {
                if (cacheKey in onDemandGenreCache) return onDemandGenreCache[cacheKey]
            }
            val resolved =
                withContext(Dispatchers.IO) {
                    // Try MusicBrainz artist tags for top artists
                    for (artist in topArtists) {
                        val mbGenre =
                            withTimeoutOrNull(2_500L) {
                                try {
                                    val body = OkHttpAlgoHttp.get(musicBrainzArtistUrl(artist.artist.name), 32_000L)
                                    val found = parseMusicBrainzArtist(body)
                                    val bestTag = found?.let { TagVocabulary.strongest(it.tags, limit = 3) }?.firstOrNull()?.first
                                    bestTag?.let { VibraStatsAnalytics.formatGenreDisplayName(it, locale) }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                        if (!mbGenre.isNullOrBlank()) return@withContext mbGenre
                    }
                    // Fallback to Spotify artist genres when authenticated
                    if (Spotify.isAuthenticated()) {
                        val primaryName = topArtists.first().artist.name
                        withTimeoutOrNull(2_500L) {
                            try {
                                val expectedKey = AppleArtistArtParser.matchKey(primaryName)
                                val res = Spotify.search(query = primaryName, types = listOf("artist"), limit = 5).getOrNull()
                                val match =
                                    res?.artists?.items?.firstOrNull {
                                        AppleArtistArtParser.matchKey(it.name) == expectedKey
                                    } ?: res?.artists?.items?.firstOrNull()
                                match?.genres?.firstOrNull()?.let {
                                    VibraStatsAnalytics.formatGenreDisplayName(it, locale)
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                null
                            }
                        }
                    } else {
                        null
                    }
                }
            synchronized(onDemandGenreCache) {
                onDemandGenreCache[cacheKey] = resolved
            }
            return resolved
        }

        fun select(period: StatsPeriod) {
            savedState[PeriodKey] = period
        }

        private companion object {
            const val PeriodKey = "period"
        }
    }

/** The engine stores event timestamps as LocalDateTime-at-UTC epoch millis. */
private fun daysAgoMillis(days: Long): Long = LocalDateTime.now().minusDays(days).toInstant(ZoneOffset.UTC).toEpochMilli()

/**
 * Resiliently retains a Room library [Flow] inside a [StateFlow]:
 * - Retries transient SQLite busy/I/O failures with bounded backoff before terminating upstream.
 * - Never emits an empty fallback on failure — always preserves the last good StateFlow value.
 * - Always rethrows [CancellationException].
 */
internal fun <T> Flow<T>.resilientLibraryFlow(
    maxRetries: Long = 5L,
    retryDelayBaseMs: Long = 250L,
): Flow<T> =
    retryWhen { cause, attempt ->
        if (cause is CancellationException || attempt >= maxRetries) {
            false
        } else {
            app.vibra.diagnostics.VibraHealthLogger.warn(
                "LIBRARY_FLOW",
                "Room library flow transient error (attempt ${attempt + 1}/$maxRetries): ${cause.javaClass.simpleName}",
                cause,
            )
            delay(retryDelayBaseMs * (attempt + 1))
            true
        }
    }.catch { cause ->
        if (cause is CancellationException) throw cause
        app.vibra.diagnostics.VibraHealthLogger.error(
            "LIBRARY_FLOW",
            "Room library flow exhausted retries; preserving last emitted snapshot: ${cause.javaClass.simpleName}",
            cause,
        )
    }

/**
 * Keeps the Room library flow eagerly warm for the entire ViewModel lifetime so tab/back-stack
 * transitions never trigger a WhileSubscribed unsubscribe/resubscribe empty window, while
 * [resilientLibraryFlow] preserves the last good snapshot on any transient SQLite error.
 */
private fun <T> Flow<T>.retainEagerIn(
    owner: ViewModel,
    scope: CoroutineScope?,
    initial: T,
): StateFlow<T> =
    resilientLibraryFlow()
        .distinctUntilChanged()
        .let { flow -> if (scope == null) flow.flowOn(Dispatchers.Default) else flow }
        .stateIn(scope ?: owner.viewModelScope, SharingStarted.Eagerly, initial)

/**
 * Keeps the flow's latest value for as long as [owner] lives; the database is only
 * queried while someone collects (plus a grace period across quick round trips).
 */
private fun <T> Flow<T>.retainIn(
    owner: ViewModel,
    scope: CoroutineScope?,
    initial: T,
): StateFlow<T> =
    resilientLibraryFlow()
        .distinctUntilChanged()
        .let { flow -> if (scope == null) flow.flowOn(Dispatchers.Default) else flow }
        .stateIn(scope ?: owner.viewModelScope, SharingStarted.WhileSubscribed(StopTimeoutMillis), initial)

private const val StopTimeoutMillis = 5_000L

/** Snapshot of the user's library used by Profile / Library sections. */
@Immutable
data class LibraryData(
    val playlists: List<Playlist>,
    val likedSongs: List<Song>,
    val likedCount: Int,
    val onRepeat: List<Song>,
    val albums: List<Album>,
    val artists: List<Artist>,
    val isLoaded: Boolean = true,
) {
    val isEmpty: Boolean
        get() = playlists.isEmpty() && likedSongs.isEmpty() && onRepeat.isEmpty() && albums.isEmpty() && artists.isEmpty()
}

/** Full (untruncated) library snapshot used by the integrated Profile screen. */
@Composable
fun rememberFullLibraryData(viewModel: VibraLibraryViewModel = hiltViewModel()): LibraryData {
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val liked by viewModel.allLikedSongs.collectAsStateWithLifecycle()
    val likedCount by viewModel.likedCount.collectAsStateWithLifecycle()
    val onRepeat by viewModel.onRepeat.collectAsStateWithLifecycle()
    val albums by viewModel.allAlbums.collectAsStateWithLifecycle()
    val artists by viewModel.allArtists.collectAsStateWithLifecycle()
    val isLoaded by viewModel.loaded.collectAsStateWithLifecycle()
    val shelfRaw by rememberVibraSetting(app.vibra.library.ProfilePinnedShelfKey, "")
    val pinned =
        remember(shelfRaw) {
            app.vibra.library
                .decodePinnedShelf(shelfRaw)
                .asSequence()
                .filter { it.kind == app.vibra.library.PinnedItemKind.Playlist }
                .map { it.id }
                .toList()
        }
    return LibraryData(
        playlists = remember(playlists, pinned) { playlists.asReversed().pinnedFirst(pinned) { it.id } },
        likedSongs = liked,
        likedCount = maxOf(likedCount, liked.size),
        onRepeat = onRepeat,
        albums = albums,
        artists = artists,
        isLoaded = isLoaded,
    )
}

/** Computes a monotonic 0..1 progress fraction across Spotify sync phases. */
internal fun spotifySyncProgressFraction(state: SpotifySyncState): Float {
    val withinPhase =
        if (state.total > 0) (state.processed.toFloat() / state.total.toFloat()).coerceIn(0f, 1f) else 0.5f
    return when (state.phase) {
        "pushing" -> 0.06f
        "playlists" -> 0.08f + withinPhase * 0.27f
        "artists" -> 0.35f + withinPhase * 0.15f
        "albums" -> 0.50f + withinPhase * 0.15f
        "songs" -> 0.65f + withinPhase * 0.33f
        "complete" -> 1f
        else -> 0.04f
    }.coerceIn(0.02f, 0.99f)
}
