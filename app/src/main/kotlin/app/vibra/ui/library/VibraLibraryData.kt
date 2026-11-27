/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.library

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vibra.domain.library.LibraryFacade
import app.vibra.ui.profile.StatsPeriod
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import app.vibra.ui.profile.PeriodCounters
import app.vibra.ui.profile.VibraStatsAnalytics
import app.vibra.ui.profile.WeeklyRhythm
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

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
        library: LibraryFacade,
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
