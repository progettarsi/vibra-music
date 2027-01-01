/*
 * Vibra (2026) — Batch 2 unit tests for search concurrency, pagination, cache TTL, input sanitization, and history dedup.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.vibra.modules.core.ExternalCatalogTrack
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.db.DatabaseDao
import moe.rukamori.archivetune.db.entities.SearchHistory
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_COMMUNITY_PLAYLIST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_FEATURED_PLAYLIST
import moe.rukamori.archivetune.innertube.YouTube.SearchFilter.Companion.FILTER_SONG
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.SearchResult
import moe.rukamori.archivetune.innertube.pages.SearchSummary
import moe.rukamori.archivetune.innertube.pages.SearchSummaryPage
import moe.rukamori.archivetune.viewmodels.OnlineSearchGateway
import moe.rukamori.archivetune.viewmodels.OnlineSearchViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchBatch2Test {
    private fun song(id: String, explicit: Boolean = false) =
        SongItem(
            id = id,
            title = "Song $id",
            artists = listOf(Artist("Artist", "UC_1")),
            thumbnail = "https://img/$id.jpg",
            explicit = explicit,
        )

    private fun playlist(id: String) =
        PlaylistItem(
            id = id,
            title = "Playlist $id",
            author = Artist("Author", null),
            songCountText = "10 songs",
            thumbnail = "https://img/$id.jpg",
            playEndpoint = null,
            shuffleEndpoint = null,
            radioEndpoint = null,
        )

    private fun newUnconfinedScope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test
    fun coldSearchSharesOneAffinityReadAcrossConcurrentRankedFilters() {
        val scope = newUnconfinedScope()
        val release = CompletableDeferred<Unit>()
        var loads = 0
        val requested = mutableSetOf<YouTube.SearchFilter>()
        try {
            val vm = OnlineSearchViewModel(
                initialQuery = "",
                gateway = OnlineSearchGateway(
                    searchSummary = { Result.success(SearchSummaryPage(emptyList())) },
                    search = { _, filter ->
                        requested.add(filter)
                        Result.success(SearchResult(listOf(song("track")), null))
                    },
                    loadLocalAffinity = {
                        loads++
                        release.await()
                        SearchLocalAffinity.EMPTY
                    },
                    logFailure = { _, _ -> },
                    logLoadMoreFailure = { _, _ -> },
                ),
                externalScope = scope,
            )
            vm.submitQuery("first")
            assertTrue(requested.size >= 3)
            assertEquals(1, loads)
            release.complete(Unit)
            assertEquals("track", vm.viewStateMap[FILTER_SONG.value]?.items?.single()?.id)
            vm.submitQuery("next")
            assertEquals(1, loads)
        } finally {
            scope.cancel()
        }
    }

    // ── S-10: Shared whitespace normalization ─────────────────────────────────────

    @Test
    fun `normalizeSearchWhitespace collapses multiple spaces and matches OnlineSearchViewModel query`() {
        val scope = newUnconfinedScope()
        try {
            val vm =
                OnlineSearchViewModel(
                    initialQuery = "",
                    gateway =
                        OnlineSearchGateway(
                            searchSummary = { Result.success(SearchSummaryPage(emptyList())) },
                            search = { _, _ -> Result.success(SearchResult(emptyList(), null)) },
                            logFailure = { _, _ -> },
                            logLoadMoreFailure = { _, _ -> },
                        ),
                    externalScope = scope,
                )

            assertEquals("led zeppelin", normalizeSearchWhitespace("  led   zeppelin\t "))
            vm.submitQuery("  led   zeppelin  ")
            assertEquals("led zeppelin", vm.query)
            assertTrue(vm.query.equals(normalizeSearchWhitespace("led  zeppelin"), ignoreCase = true))
        } finally {
            scope.cancel()
        }
    }

    // ── S-09: Safe, cancellable, deduplicated & recoverable loadMore ──────────────

    @Test
    fun `loadMore prevents duplicate concurrent requests, discards stale query responses, and recovers on retry`() {
        val scope = newUnconfinedScope()
        try {
            val continuationCalls = AtomicInteger(0)
            var pendingContinuation = CompletableDeferred<Result<SearchResult>>()

            val vm =
                OnlineSearchViewModel(
                    initialQuery = "",
                    gateway =
                        OnlineSearchGateway(
                            searchSummary = { Result.success(SearchSummaryPage(emptyList())) },
                            search = { q, filter ->
                                if (filter == FILTER_SONG) {
                                    Result.success(SearchResult(listOf(song("${q}_1")), continuation = "tok_$q"))
                                } else {
                                    Result.success(SearchResult(emptyList(), null))
                                }
                            },
                            searchContinuation = { _ ->
                                continuationCalls.incrementAndGet()
                                pendingContinuation.await()
                            },
                            logFailure = { _, _ -> },
                            logLoadMoreFailure = { _, _ -> },
                        ),
                    externalScope = scope,
                )

            vm.submitQuery("alpha")
            vm.filter.value = FILTER_SONG

            // 1. Trigger loadMore twice while first continuation is still in flight -> only 1 call!
            vm.loadMore()
            vm.loadMore()
            assertEquals(1, continuationCalls.get())
            assertTrue(vm.isLoadingMore(FILTER_SONG))

            // 2. Fail the continuation -> error is exposed, auto-loadMore suppressed, retry recovers!
            pendingContinuation.complete(Result.failure(IOException("offline")))
            assertFalse(vm.isLoadingMore(FILTER_SONG))
            assertNotNull(vm.loadMoreFailureOf(FILTER_SONG))

            vm.loadMore(isRetry = false)
            assertEquals("Auto loadMore must stay suppressed while error is shown", 1, continuationCalls.get())

            pendingContinuation = CompletableDeferred()
            vm.loadMore(isRetry = true)
            assertEquals(2, continuationCalls.get())
            assertNull(vm.loadMoreFailureOf(FILTER_SONG))
            pendingContinuation.complete(Result.success(SearchResult(listOf(song("alpha_2")), continuation = "tok_alpha_2")))
            assertEquals(listOf("alpha_1", "alpha_2"), vm.viewStateMap[FILTER_SONG.value]?.items?.map { it.id })

            // 3. Start another continuation, then switch query before it completes -> stale page is discarded!
            val staleContinuation = CompletableDeferred<Result<SearchResult>>()
            pendingContinuation = staleContinuation
            vm.loadMore()
            assertEquals(3, continuationCalls.get())

            vm.submitQuery("beta")
            vm.filter.value = FILTER_SONG
            staleContinuation.complete(Result.success(SearchResult(listOf(song("alpha_stale")), continuation = null)))

            assertEquals("beta", vm.query)
            assertEquals(listOf("beta_1"), vm.viewStateMap[FILTER_SONG.value]?.items?.map { it.id })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `loadMore on COMBINED_PLAYLISTS_FILTER_VALUE paginates Community tail without splicing above Community`() {
        val scope = newUnconfinedScope()
        try {
            val continuationTokens = mutableListOf<String>()
            val vm =
                OnlineSearchViewModel(
                    initialQuery = "",
                    gateway =
                        OnlineSearchGateway(
                            searchSummary = { Result.success(SearchSummaryPage(emptyList())) },
                            search = { _, filter ->
                                when (filter) {
                                    FILTER_FEATURED_PLAYLIST ->
                                        Result.success(SearchResult(listOf(playlist("feat_1")), continuation = "tok_feat_2"))
                                    FILTER_COMMUNITY_PLAYLIST ->
                                        Result.success(SearchResult(listOf(playlist("comm_1")), continuation = "tok_comm_2"))
                                    else -> Result.success(SearchResult(emptyList(), null))
                                }
                            },
                            searchContinuation = { token ->
                                continuationTokens += token
                                Result.success(SearchResult(listOf(playlist("comm_2")), continuation = null))
                            },
                            logFailure = { _, _ -> },
                            logLoadMoreFailure = { _, _ -> },
                        ),
                    externalScope = scope,
                )

            val combinedFilter = YouTube.SearchFilter(OnlineSearchViewModel.COMBINED_PLAYLISTS_FILTER_VALUE)
            vm.submitQuery("indie")
            vm.filter.value = combinedFilter
            assertEquals(listOf("feat_1", "comm_1"), vm.combinedPlaylistItems().map { it.id })
            assertTrue(vm.isCombinedPlaylistsLoaded())
            assertNull(vm.failureOf(combinedFilter))
            assertSame(vm.combinedPlaylistItems(), vm.combinedPlaylistItems())

            vm.loadMore()
            assertEquals(listOf("tok_comm_2"), continuationTokens)
            assertEquals(listOf("feat_1", "comm_1", "comm_2"), vm.combinedPlaylistItems().map { it.id })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `loadMore isolates in-flight flag across rapid filter switches A to B to A`() {
        val scope = newUnconfinedScope()
        try {
            val calls = AtomicInteger(0)
            val firstCall = CompletableDeferred<Result<SearchResult>>()
            val secondCall = CompletableDeferred<Result<SearchResult>>()

            val vm =
                OnlineSearchViewModel(
                    initialQuery = "",
                    gateway =
                        OnlineSearchGateway(
                            searchSummary = { Result.success(SearchSummaryPage(emptyList())) },
                            search = { _, filter ->
                                if (filter == FILTER_SONG) {
                                    Result.success(SearchResult(listOf(song("s1")), continuation = "tok_s2"))
                                } else {
                                    Result.success(SearchResult(emptyList(), null))
                                }
                            },
                            searchContinuation = {
                                if (calls.incrementAndGet() == 1) firstCall.await() else secondCall.await()
                            },
                            logFailure = { _, _ -> },
                            logLoadMoreFailure = { _, _ -> },
                        ),
                    externalScope = scope,
                )

            vm.submitQuery("bresh")
            vm.filter.value = FILTER_SONG
            vm.loadMore() // job1 starts (loadMoreNonce = 1)
            assertTrue(vm.isLoadingMore(FILTER_SONG))

            // Switch A -> B -> A and trigger loadMore again (job2 starts, loadMoreNonce = 3)
            vm.filter.value = FILTER_COMMUNITY_PLAYLIST
            vm.filter.value = FILTER_SONG
            vm.loadMore()
            assertTrue(vm.isLoadingMore(FILTER_SONG))
            assertEquals(2, calls.get())

            // Even if job1 resolves late, job2's loading flag remains intact until job2 itself finishes.
            firstCall.complete(Result.success(SearchResult(listOf(song("stale")), null)))
            assertTrue(vm.isLoadingMore(FILTER_SONG))

            secondCall.complete(Result.success(SearchResult(listOf(song("s2")), null)))
            assertFalse(vm.isLoadingMore(FILTER_SONG))
            assertEquals(listOf("s1", "s2"), vm.viewStateMap[FILTER_SONG.value]?.items?.map { it.id })
        } finally {
            scope.cancel()
        }
    }

    // ── S-10 & S-17: Nonce-safe rapid query switches, cancelSearch, preference invalidation ──

    @Test
    fun `rapid query switches keep nonce-bound loading flags isolated and cancelSearch resets in-flight state`() {
        val scope = newUnconfinedScope()
        try {
            val q1Songs = CompletableDeferred<Result<SearchResult>>()
            val q2Songs = CompletableDeferred<Result<SearchResult>>()
            val songCalls = mutableListOf<String>()

            val vm =
                OnlineSearchViewModel(
                    initialQuery = "",
                    gateway =
                        OnlineSearchGateway(
                            searchSummary = { Result.success(SearchSummaryPage(emptyList())) },
                            search = { q, filter ->
                                if (filter == FILTER_SONG) {
                                    songCalls += q
                                    when (q) {
                                        "first" -> q1Songs.await()
                                        "second" -> q2Songs.await()
                                        else -> Result.success(SearchResult(listOf(song("${q}_ok")), null))
                                    }
                                } else {
                                    Result.success(SearchResult(emptyList(), null))
                                }
                            },
                            logFailure = { _, _ -> },
                            logLoadMoreFailure = { _, _ -> },
                        ),
                    externalScope = scope,
                )

            vm.submitQuery("first")
            vm.submitQuery("second")
            // Complete q2 while q1 was cancelled -> q2 populates cleanly without stale overwrite.
            q2Songs.complete(Result.success(SearchResult(listOf(song("second_1")), null)))
            assertEquals(listOf("second_1"), vm.viewStateMap[FILTER_SONG.value]?.items?.map { it.id })

            // Cancelling search clears state so reopening and submitting "second" fetches fresh data.
            vm.cancelSearch()
            assertEquals("", vm.query)
            assertTrue(vm.viewStateMap.isEmpty())

            vm.submitQuery("third")
            assertEquals(listOf("third_ok"), vm.viewStateMap[FILTER_SONG.value]?.items?.map { it.id })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `preference changes invalidate cached OnlineSearchViewModel results and re-apply filters`() {
        val scope = newUnconfinedScope()
        try {
            var hideExplicit = false
            val prefsFlow = MutableSharedFlow<Any>(extraBufferCapacity = 1)
            val summaryCalls = AtomicInteger(0)
            val explicitSong = song("exp_1", explicit = true)
            val cleanSong = song("clean_1", explicit = false)

            val vm =
                OnlineSearchViewModel(
                    initialQuery = "",
                    gateway =
                        OnlineSearchGateway(
                            searchSummary = {
                                summaryCalls.incrementAndGet()
                                Result.success(SearchSummaryPage(listOf(SearchSummary("Songs", listOf(explicitSong, cleanSong)))))
                            },
                            search = { _, filter ->
                                if (filter == FILTER_SONG) {
                                    Result.success(SearchResult(listOf(explicitSong, cleanSong), null))
                                } else {
                                    Result.success(SearchResult(emptyList(), null))
                                }
                            },
                            readHideExplicit = { hideExplicit },
                            preferencesInvalidationFlow = prefsFlow,
                            logFailure = { _, _ -> },
                            logLoadMoreFailure = { _, _ -> },
                        ),
                    externalScope = scope,
                )

            vm.submitQuery("bresh")
            assertEquals(listOf("exp_1", "clean_1"), vm.viewStateMap[FILTER_SONG.value]?.items?.map { it.id })
            assertEquals(1, summaryCalls.get())

            // Toggle HideExplicit preference while active -> invalidates and reloads without explicit track!
            hideExplicit = true
            prefsFlow.tryEmit("hideExplicit=true")
            assertEquals(2, summaryCalls.get())
            assertEquals(listOf("clean_1"), vm.viewStateMap[FILTER_SONG.value]?.items?.map { it.id })

            // When overlay is idle/cancelled and preference changes, next submitQuery with same query does not early-return.
            vm.cancelSearch()
            prefsFlow.tryEmit("hideExplicit=false")
            hideExplicit = false
            vm.submitQuery("bresh")
            assertEquals(3, summaryCalls.get())
            assertEquals(listOf("exp_1", "clean_1"), vm.viewStateMap[FILTER_SONG.value]?.items?.map { it.id })
        } finally {
            scope.cancel()
        }
    }

    // ── S-10 & S-11: TimedLruCache TTL, thread-safe LiveSearchController.cache, no localItems ──

    @Test
    fun `TimedLruCache expires entries after 60 seconds and evicts beyond capacity`() {
        var now = 0L
        val cache = TimedLruCache<String>(maxEntries = 2, ttlMs = 60_000L, nowMillis = { now })

        cache.put("a", "val_a")
        now = 59_999L
        assertEquals("val_a", cache.get("a"))

        now = 60_000L
        assertNull("Entry must expire at 60_000 ms", cache.get("a"))

        cache.put("k1", "1")
        cache.put("k2", "2")
        cache.put("k3", "3")
        assertNull(cache.get("k1"))
        assertEquals("2", cache.get("k2"))
        assertEquals("3", cache.get("k3"))
    }

    @Test
    fun `LiveSearchController handles concurrent cache access safely and skips localItems when null`() {
        val pool = Executors.newFixedThreadPool(4)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val controller =
                LiveSearchController<String, String, String>(
                    scope = scope,
                    history = { flowOf(emptyList()) },
                    localItems = null,
                    suggestions = { q -> listOf("s:$q") },
                    results = { q -> listOf("r:$q") },
                    pause = {},
                )

            val failure = AtomicReference<Throwable?>(null)
            val latch = CountDownLatch(4)
            repeat(4) { worker ->
                pool.execute {
                    try {
                        for (i in 0 until 40) {
                            controller.updateQuery("query_${(worker + i) % 10}", immediate = true)
                            if (i % 7 == 0) controller.retry()
                            if (i % 13 == 0) controller.invalidate()
                        }
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS))
            assertNull("Concurrent LiveSearchController cache access must never throw", failure.get())
            assertTrue(controller.state.value.localItems.isEmpty())
            controller.cancel()
        } finally {
            scope.cancel()
            pool.shutdownNow()
        }
    }

    // ── S-20: Paste >200 chars & TextRange clamp + Case-insensitive search_history dedup ──

    @Test
    fun `sanitizeSearchInput replaces newlines, truncates past 200 chars, and clamps selection and composition`() {
        val longPaste = "line1\r\nline2\n" + "a".repeat(250)
        val input =
            TextFieldValue(
                text = longPaste,
                selection = TextRange(240, 260),
                composition = TextRange(195, 220),
            )

        val sanitized = sanitizeSearchInput(input, maxLength = 200)
        assertEquals(200, sanitized.text.length)
        assertFalse(sanitized.text.contains('\n'))
        assertFalse(sanitized.text.contains('\r'))
        assertTrue(sanitized.text.startsWith("line1 line2 "))
        assertEquals(TextRange(200, 200), sanitized.selection)
        assertEquals(TextRange(195, 200), sanitized.composition)

        // Composition fully past truncation bound collapses cleanly to null.
        val outOfBoundsComp =
            TextFieldValue(
                text = "x".repeat(230),
                selection = TextRange(230),
                composition = TextRange(210, 225),
            )
        val sanitized2 = sanitizeSearchInput(outOfBoundsComp, maxLength = 200)
        assertEquals(200, sanitized2.text.length)
        assertEquals(TextRange(200), sanitized2.selection)
        assertNull(sanitized2.composition)
    }

    @Test
    fun `DatabaseDao upsertSearchHistory deduplicates case-insensitively and promotes latest entry`() {
        val rows = mutableListOf<SearchHistory>()
        var nextId = 1L
        val dao =
            java.lang.reflect.Proxy.newProxyInstance(
                DatabaseDao::class.java.classLoader,
                arrayOf(DatabaseDao::class.java),
            ) { proxy, method, args ->
                when (method.name) {
                    "deleteSearchHistoryIgnoreCase" -> {
                        val target = args[0] as String
                        rows.removeAll { it.query.equals(target, ignoreCase = true) }
                        Unit
                    }
                    "insert" -> {
                        val entry = args[0] as SearchHistory
                        rows.add(entry.copy(id = nextId++))
                        Unit
                    }
                    "upsertSearchHistory" -> {
                        // Invoke Kotlin interface default implementation on DatabaseDao.DefaultImpls
                        val defaultImpls = Class.forName("${DatabaseDao::class.java.name}\$DefaultImpls")
                        val impl = defaultImpls.getMethod("upsertSearchHistory", DatabaseDao::class.java, String::class.java)
                        impl.invoke(null, proxy, args[0])
                    }
                    else -> throw UnsupportedOperationException(method.name)
                }
            } as DatabaseDao

        dao.upsertSearchHistory("Bresh")
        dao.upsertSearchHistory("Led  Zeppelin")
        dao.upsertSearchHistory("  bresh  ")
        dao.upsertSearchHistory("   ")

        assertEquals(2, rows.size)
        assertEquals("Led Zeppelin", rows[0].query)
        assertEquals("bresh", rows[1].query)
        assertTrue("Re-inserted query must have a higher id so ORDER BY id DESC puts it first", rows[1].id > rows[0].id)
    }

    // ── S-06: ExternalCatalogTrack canonical mediaId ──────────────────────────────

    @Test
    fun `ExternalCatalogTrack builds extsrc mediaId matching ExternalSourceRouter pinned route`() {
        val track =
            ExternalCatalogTrack(
                moduleId = "saavn",
                moduleName = "JioSaavn",
                trackId = "trk_42",
                title = "Test Track",
                artist = "Test Artist",
                directStreamUrl = "https://cdn.example/stream.mp3",
            )
        assertEquals("extsrc:saavn:trk_42", track.toExternalMediaId())
    }
}
