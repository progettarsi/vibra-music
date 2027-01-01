/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.constants.HistorySource
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.EventWithSong
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.pages.HistoryPage
import moe.rukamori.archivetune.utils.reportException
import timber.log.Timber
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject

@HiltViewModel
class HistoryViewModel
    @Inject
    constructor(
        val database: MusicDatabase,
    ) : ViewModel() {
        var historySource = MutableStateFlow(HistorySource.LOCAL)
        private val _remoteHistoryState = MutableStateFlow<RemoteHistoryUiState>(RemoteHistoryUiState.Loading)
        val remoteHistoryState: StateFlow<RemoteHistoryUiState> = _remoteHistoryState
        val events = MutableStateFlow<Map<DateAgo, List<EventWithSong>>>(emptyMap())
        val isLoadingMoreEvents = MutableStateFlow(false)
        val canLoadMoreEvents = MutableStateFlow(true)

        private val today = LocalDate.now()
        private val thisMonday = today.with(DayOfWeek.MONDAY)
        private val lastMonday = thisMonday.minusDays(7)
        private val store =
            HistoryEventStore(
                today = today,
                thisMonday = thisMonday,
                lastMonday = lastMonday,
                eventsFlow = events,
                isLoadingMoreFlow = isLoadingMoreEvents,
                canLoadMoreFlow = canLoadMoreEvents,
                fetchPage = { limit, offset -> database.events(limit = limit, offset = offset) },
                deleteByIds = { ids -> database.deleteEventsByIds(ids) },
                fetchPageBefore = { beforeId, limit ->
                    if (beforeId == null) {
                        database.events(limit = limit, offset = 0)
                    } else {
                        database.eventsBefore(beforeId = beforeId, limit = limit)
                    }
                },
            )

        init {
            loadMoreEvents()
        }

        fun loadMoreEvents() {
            if (isLoadingMoreEvents.value || !canLoadMoreEvents.value) return
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    store.loadMore()
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Throwable) {
                    reportException(exception)
                }
            }
        }

        fun fetchRemoteHistory() {
            _remoteHistoryState.value = RemoteHistoryUiState.Loading
            viewModelScope.launch(Dispatchers.IO) {
                YouTube
                    .musicHistory()
                    .onSuccess {
                        _remoteHistoryState.value = it.toRemoteUiState()
                    }.onFailure {
                        _remoteHistoryState.value = RemoteHistoryUiState.Error
                        reportException(it)
                    }
            }
        }

        /**
         * Fetches remote history without transitioning the UI to a Loading state.
         *
         * - [RemoteHistoryUiState.Error]   → delegates to [fetchRemoteHistory] (user sees spinner)
         * - [RemoteHistoryUiState.Loading] → fetches silently; transitions to Error on failure
         * - [RemoteHistoryUiState.Empty]   → fetches silently; transitions to Error on failure
         * - [RemoteHistoryUiState.Success] → fetches silently; keeps cached data + logs warning on failure
         *
         * Call from a coroutine context (e.g. LaunchedEffect or viewModelScope.launch).
         */
        suspend fun fetchRemoteHistorySilent() {
            val snapshot = _remoteHistoryState.value

            if (snapshot is RemoteHistoryUiState.Error) {
                fetchRemoteHistory()
                return
            }

            withContext(Dispatchers.IO) {
                try {
                    val page = YouTube.musicHistory().getOrThrow()
                    _remoteHistoryState.value = page.toRemoteUiState()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.tag("History").w(e, "Silent remote history fetch failed")
                    when (snapshot) {
                        is RemoteHistoryUiState.Success -> {
                            // Keep cached data; don't disrupt the user
                        }

                        is RemoteHistoryUiState.Loading,
                        is RemoteHistoryUiState.Empty,
                        -> {
                            _remoteHistoryState.value = RemoteHistoryUiState.Error
                        }
                    }
                }
            }
        }

        private fun HistoryPage.toRemoteUiState(): RemoteHistoryUiState =
            if (sections?.any { it.songs.isNotEmpty() } == true) {
                RemoteHistoryUiState.Success(this)
            } else {
                RemoteHistoryUiState.Empty
            }

        /**
         * Non-suspend wrapper for call sites that are not already in a coroutine
         * (e.g. click handlers in Compose).
         */
        fun enqueueSilentFetch() {
            viewModelScope.launch(Dispatchers.IO) {
                fetchRemoteHistorySilent()
            }
        }

        fun removeEventsFromHistory(eventIds: List<Long>) {
            val uniqueEventIds = eventIds.distinct()
            if (uniqueEventIds.isEmpty()) return

            viewModelScope.launch(Dispatchers.IO) {
                try {
                    store.removeAndReload(uniqueEventIds)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Throwable) {
                    reportException(exception)
                }
            }
        }
    }

internal class HistoryEventStore(
    private val today: LocalDate,
    private val thisMonday: LocalDate,
    private val lastMonday: LocalDate,
    private val eventsFlow: MutableStateFlow<Map<DateAgo, List<EventWithSong>>>,
    private val isLoadingMoreFlow: MutableStateFlow<Boolean>,
    private val canLoadMoreFlow: MutableStateFlow<Boolean>,
    private val fetchPage: suspend (limit: Int, offset: Int) -> List<EventWithSong>,
    private val deleteByIds: suspend (List<Long>) -> Unit,
    private val pageSize: Int = HISTORY_PAGE_SIZE,
    private val fetchPageBefore: (suspend (beforeId: Long?, limit: Int) -> List<EventWithSong>)? = null,
) {
    private val mutex = Mutex()
    private val buckets = LinkedHashMap<DateAgo, MutableList<EventWithSong>>()
    private val seenSongIdsByBucket = HashMap<DateAgo, HashSet<String>>()
    private val frozenBuckets = HashMap<DateAgo, List<EventWithSong>>()
    private var loadedCount = 0
    private var lastEventId: Long? = null

    private val dateAgoComparator =
        compareBy<DateAgo> { dateAgo ->
            when (dateAgo) {
                DateAgo.Today -> 0L
                DateAgo.Yesterday -> 1L
                DateAgo.ThisWeek -> 2L
                DateAgo.LastWeek -> 3L
                is DateAgo.Other -> ChronoUnit.DAYS.between(dateAgo.date, today)
            }
        }

    suspend fun loadMore() {
        mutex.withLock {
            loadNextPageLocked()
        }
    }

    suspend fun removeAndReload(uniqueEventIds: List<Long>) {
        if (uniqueEventIds.isEmpty()) return
        mutex.withLock {
            deleteByIds(uniqueEventIds)
            buckets.clear()
            seenSongIdsByBucket.clear()
            frozenBuckets.clear()
            loadedCount = 0
            lastEventId = null
            eventsFlow.value = emptyMap()
            canLoadMoreFlow.value = true
            loadNextPageLocked()
        }
    }

    private suspend fun loadNextPageLocked() {
        if (isLoadingMoreFlow.value || !canLoadMoreFlow.value) return
        isLoadingMoreFlow.value = true
        try {
            val page =
                fetchPageBefore?.invoke(lastEventId, pageSize)
                    ?: fetchPage(pageSize, loadedCount)
            loadedCount += page.size
            page.lastOrNull()?.let { lastEventId = it.event.id }

            if (page.isNotEmpty()) {
                val touchedBuckets = HashSet<DateAgo>(4)
                for (i in page.indices) {
                    val item = page[i]
                    val dateAgo = resolveDateAgo(item)
                    val seen = seenSongIdsByBucket.getOrPut(dateAgo) { HashSet() }
                    if (seen.add(item.song.id)) {
                        buckets.getOrPut(dateAgo) { ArrayList() }.add(item)
                        touchedBuckets.add(dateAgo)
                    }
                }
                if (touchedBuckets.isNotEmpty()) {
                    for (dateAgo in touchedBuckets) {
                        frozenBuckets[dateAgo] = buckets.getValue(dateAgo).toList()
                    }
                    val sortedKeys = buckets.keys.sortedWith(dateAgoComparator)
                    val snapshot = LinkedHashMap<DateAgo, List<EventWithSong>>(sortedKeys.size)
                    for (i in sortedKeys.indices) {
                        val key = sortedKeys[i]
                        snapshot[key] = frozenBuckets.getValue(key)
                    }
                    eventsFlow.value = java.util.Collections.unmodifiableMap(snapshot)
                }
            }
            canLoadMoreFlow.value = page.size == pageSize
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Throwable) {
            canLoadMoreFlow.value = false
            throw exception
        } finally {
            isLoadingMoreFlow.value = false
        }
    }

    private fun resolveDateAgo(item: EventWithSong): DateAgo {
        val date = item.event.timestamp.toLocalDate()
        val daysAgo = ChronoUnit.DAYS.between(date, today).toInt()
        return when {
            daysAgo == 0 -> DateAgo.Today
            daysAgo == 1 -> DateAgo.Yesterday
            date >= thisMonday -> DateAgo.ThisWeek
            date >= lastMonday -> DateAgo.LastWeek
            else -> DateAgo.Other(date.withDayOfMonth(1))
        }
    }
}

private const val HISTORY_PAGE_SIZE = 100

sealed interface RemoteHistoryUiState {
    data object Loading : RemoteHistoryUiState

    data class Success(
        val page: HistoryPage,
    ) : RemoteHistoryUiState

    data object Empty : RemoteHistoryUiState

    data object Error : RemoteHistoryUiState
}

sealed class DateAgo {
    data object Today : DateAgo()

    data object Yesterday : DateAgo()

    data object ThisWeek : DateAgo()

    data object LastWeek : DateAgo()

    class Other(
        val date: LocalDate,
    ) : DateAgo() {
        override fun equals(other: Any?): Boolean {
            if (other is Other) return date == other.date
            return super.equals(other)
        }

        override fun hashCode(): Int = date.hashCode()
    }
}
