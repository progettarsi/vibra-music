/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.library

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vibra.algo.features.TagVocabulary
import app.vibra.algo.net.OkHttpAlgoHttp
import app.vibra.algo.net.musicBrainzArtistUrl
import app.vibra.algo.net.parseMusicBrainzArtist
import app.vibra.canvas.AppleArtistArtParser
import app.vibra.canvas.AppleArtistArtRepository
import app.vibra.domain.library.LibraryFacade
import app.vibra.ui.profile.PeriodCounters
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
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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

/** Library and this-week listening for the profile and library pages. */
@HiltViewModel
class VibraLibraryViewModel
    internal constructor(
        library: LibraryFacade,
        scope: CoroutineScope?,
    ) : ViewModel() {
        @Inject
        constructor(library: LibraryFacade) : this(library, null)

        private val weekAgo = daysAgoMillis(7)
        private val _loaded = MutableStateFlow(false)
        val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

        val playlists = library.playlistsByUpdatedDateAsc().onEach { _loaded.value = true }.retainIn(this, scope, emptyList())
        val likedSongs = library.likedSongsPreview().onEach { _loaded.value = true }.retainIn(this, scope, emptyList())
        val likedCount = library.likedSongsCount().retainIn(this, scope, 0)
        val onRepeat = library.mostPlayedSongs(weekAgo, limit = 8).retainIn(this, scope, emptyList())
        val albums = library.albumsPreview().onEach { _loaded.value = true }.retainIn(this, scope, emptyList())
        val artists = library.artistsPreview().onEach { _loaded.value = true }.retainIn(this, scope, emptyList())

        /** The week's most played artist (a list of at most one). */
        val weekTopArtist = library.mostPlayedArtists(weekAgo, limit = 1).retainIn(this, scope, emptyList())
        val weekSongs = library.mostPlayedSongsStats(weekAgo, limit = 500).retainIn(this, scope, emptyList())
        val streakDays = library.distinctListeningEpochDays().map { VibraStatsAnalytics.computeStreakDays(it) }.retainIn(this, scope, 0)
    }

/** Listening stats for the selected [StatsPeriod]. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class VibraStatsViewModel
    internal constructor(
        private val library: LibraryFacade,
        private val savedState: SavedStateHandle,
        scope: CoroutineScope?,
    ) : ViewModel() {
        @Inject
        constructor(
            library: LibraryFacade,
            savedState: SavedStateHandle,
        ) : this(library, savedState, null)

        val period: StateFlow<StatsPeriod> = savedState.getStateFlow(PeriodKey, StatsPeriod.Week)

        private val from = period.map { it.days?.let(::daysAgoMillis) ?: 0L }
        private val weekStartUtcMillis =
            LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()

        val artists = from.flatMapLatest { library.mostPlayedArtists(it, limit = 8) }.retainIn(this, scope, emptyList())
        val songs = from.flatMapLatest { library.mostPlayedSongs(it, limit = 10) }.retainIn(this, scope, emptyList())
        val songStats = from.flatMapLatest { library.mostPlayedSongsStats(it, limit = 1000) }.retainIn(this, scope, emptyList())
        val albums = from.flatMapLatest { library.mostPlayedAlbums(it, limit = 6) }.retainIn(this, scope, emptyList())

        val streakDays =
            library.distinctListeningEpochDays()
                .map { VibraStatsAnalytics.computeStreakDays(it) }
                .retainIn(this, scope, 0)

        val weeklyRhythm =
            library.listeningEventsSince(weekStartUtcMillis)
                .map { VibraStatsAnalytics.computeWeeklyRhythm(it) }
                .retainIn(this, scope, WeeklyRhythm(List(7) { 0 }, -1, 0))

        val periodCounters =
            combine(
                from.flatMapLatest { start -> library.listeningEventsSince(start).map { start to it } },
                library.songFirstSeenMap(),
            ) { (start, events), firstSeen ->
                VibraStatsAnalytics.computePeriodCounters(events, firstSeen, start)
            }.retainIn(this, scope, PeriodCounters(0, 0, 0))

        /** Local persisted top genre for the active period, derived from `algo_song_tag`. */
        val topGenre: StateFlow<String?> =
            combine(songStats, artists) { statsRows, topArtists ->
                if (statsRows.isEmpty() && topArtists.isEmpty()) return@combine null
                val songPlayTime = statsRows.associate { it.id to (it.timeListened ?: 0L) }
                val artistIds = topArtists.map { it.id }
                val tags =
                    runCatching {
                        library.getTagsForSongsAndArtists(
                            songIds = statsRows.take(60).map { it.id },
                            artistIds = artistIds,
                        )
                    }.getOrDefault(emptyList())
                VibraStatsAnalytics.resolveTopGenre(
                    songPlayTimeMs = songPlayTime,
                    artistIdsRanked = artistIds,
                    tags = tags,
                )
            }.retainIn(this, scope, null)

        private val onDemandGenreCache = LinkedHashMap<String, String?>()

        /**
         * Resolves the #1 artist portrait URL following the exact Artist-screen chain:
         * 1. Apple Music high-res artist portrait ([AppleArtistArtRepository], verified via catalogue titles)
         * 2. Spotify artist portrait fallback ([Spotify.search], when authenticated)
         * 3. YouTube Music artist thumbnail fallback (upgraded to 1000×1000, or top song cover)
         */
        suspend fun resolveTopArtistPortraitUrl(): String? =
            withContext(Dispatchers.IO) {
                val topArtist = artists.value.firstOrNull()
                val topSongCover = songs.value.firstOrNull()?.song?.thumbnailUrl?.resize(1000, 1000)
                if (topArtist == null) return@withContext topSongCover

                val artistId = topArtist.id
                val artistName = topArtist.artist.name

                // 1. Apple Music (instant memory cache first, then verified lookup)
                AppleArtistArtRepository.shared.cached(artistId)?.heroUrl?.let { return@withContext it }

                val catalogueTitles =
                    buildList {
                        songs.value
                            .filter { s -> s.artists.any { it.id == artistId || it.name.equals(artistName, ignoreCase = true) } }
                            .forEach { add(it.song.title) }
                        albums.value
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
                    val appleUrl =
                        withTimeoutOrNull(4_000L) {
                            AppleArtistArtRepository.shared.artFor(
                                browseId = artistId,
                                artistName = artistName,
                                catalogueTitles = catalogueTitles,
                            )?.heroUrl
                        }
                    if (!appleUrl.isNullOrBlank()) return@withContext appleUrl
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
                if (!spotifyUrl.isNullOrBlank()) return@withContext spotifyUrl

                // 3. YouTube Music artist thumbnail fallback (high-res square), then top song cover
                ytFallbackThumb?.resize(1000, 1000) ?: topSongCover
            }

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
 * Keeps the flow's latest value for as long as [owner] lives; the database is only
 * queried while someone collects (plus a grace period across quick round trips).
 */
private fun <T> Flow<T>.retainIn(
    owner: ViewModel,
    scope: CoroutineScope?,
    initial: T,
): StateFlow<T> = stateIn(scope ?: owner.viewModelScope, SharingStarted.WhileSubscribed(StopTimeoutMillis), initial)

private const val StopTimeoutMillis = 5_000L
