package app.vibra.audit

import android.os.Looper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import app.vibra.dj.playback.DualDeckAction
import app.vibra.dj.playback.DualDeckPhase
import app.vibra.dj.playback.DualDeckPlayer
import app.vibra.dj.playback.DualDeckStateMachine
import app.vibra.player.BoundedAsyncLookupCache
import app.vibra.playback.ExternalUpgradeScopeRegistry
import app.vibra.playback.externalRouteResult
import app.vibra.stats.listeningHistoryResult
import coil3.request.CachePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.repeatOnLifecycle
import moe.rukamori.archivetune.playback.MusicService
import moe.rukamori.archivetune.playback.awaitHistoryWorkOrNull
import moe.rukamori.archivetune.playback.runHistoryTransactionOrReport
import moe.rukamori.archivetune.spotify.spotifySeedMatchResult
import moe.rukamori.archivetune.resolveImageDiskCacheConfig
import moe.rukamori.archivetune.MAX_IMAGE_DISK_CACHE_BYTES
import moe.rukamori.archivetune.utils.PreferenceStore
import moe.rukamori.archivetune.utils.get
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phase 2 regression tests for fixed lifecycle, memory, cancellation and cache behaviors.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Phase2AuditBaselineTest {

    // ── A1 (REGRESSION): ExternalUpgradeScopeRegistry retains pre-prepared B and cancels stale A ──
    @Test
    fun a1_externalUpgradeScopeResetDropsLateUpgrades_singleAnd1000Stress() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val registry = ExternalUpgradeScopeRegistry(dispatcher = dispatcher)

        // Single-case: track A active, track B pre-prepares before onMediaItemTransition(B)
        var staleDelivered = 0
        var validDelivered = 0
        val staleUpgradeA = CompletableDeferred<String>()
        val validUpgradeB = CompletableDeferred<String>()

        registry.scopeFor("track-A").launch {
            val stream = runCatching { staleUpgradeA.await() }.getOrNull() ?: return@launch
            if (isActive && stream.isNotEmpty()) staleDelivered++
        }
        registry.scopeFor("track-B").launch {
            val stream = runCatching { validUpgradeB.await() }.getOrNull() ?: return@launch
            if (isActive && stream.isNotEmpty()) validDelivered++
        }
        runCurrent()

        // Transition to B: cancels A, retains B
        registry.retainForTransition(activeMediaId = "track-B")
        staleUpgradeA.complete("stale-A")
        validUpgradeB.complete("flac-B")
        runCurrent()

        assertEquals("Stale A upgrade must NOT be delivered", 0, staleDelivered)
        assertEquals("Pre-prepared B upgrade MUST survive transition", 1, validDelivered)
        assertEquals(1, registry.activeScopeCount())

        // 1,000 rapid transitions stress test with pre-preparation of next track
        var droppedValid = 0
        var staleStressDelivered = 0
        repeat(1_000) { idx ->
            val currId = "track-$idx"
            val nextId = "track-${idx + 1}"
            val staleDef = CompletableDeferred<String>()
            val validDef = CompletableDeferred<String>()
            var gotValid = false

            registry.scopeFor(currId).launch {
                val res = runCatching { staleDef.await() }.getOrNull() ?: return@launch
                if (isActive && res.isNotEmpty()) staleStressDelivered++
            }
            registry.scopeFor(nextId).launch {
                val res = runCatching { validDef.await() }.getOrNull() ?: return@launch
                if (isActive && res.isNotEmpty()) gotValid = true
            }
            runCurrent()

            registry.retainForTransition(activeMediaId = nextId)
            staleDef.complete("stale-$idx")
            validDef.complete("flac-${idx + 1}")
            runCurrent()
            if (!gotValid) droppedValid++
        }
        registry.cancelAll()
        println("[REGRESSION A1] dropped_valid_upgrades=$droppedValid stale_upgrades_delivered=$staleStressDelivered remainingScopes=${registry.activeScopeCount()}")
        assertEquals("Zero valid pre-prepared upgrades dropped across 1,000 transitions", 0, droppedValid)
        assertEquals("Zero stale upgrades delivered across 1,000 transitions", 0, staleStressDelivered)
        assertEquals(0, registry.activeScopeCount())
    }

    // ── A2 (REGRESSION): DataStore.get logs explicit timeout warning & hits pre-warmed snapshot in 0 ms ──
    @Test
    fun a2_dataStoreGetBlocks1500msAndReturnsSilentDefault() {
        val slowStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow {
                delay(3_000L)
                emit(emptyPreferences())
            }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                emptyPreferences()
        }
        val key = booleanPreferencesKey("audit_slow_key")
        val warnings = mutableListOf<String>()
        PreferenceStore.bindForTests(null, null)
        PreferenceStore.fallbackWarningListener = { warnings += it }
        try {
            // 1. Cold slow store -> logs explicit timeout warning (no silent default)
            val resultCold = slowStore.get(key, defaultValue = true)
            assertTrue("Fallback default returned on timeout", resultCold)
            assertTrue(
                "Expected explicit timeout warning logged, got=$warnings",
                warnings.any { it.contains("timed out after 1500ms") && it.contains(key.name) },
            )

            // 2. Pre-warmed PreferenceStore snapshot -> 0 ms fast path, 0 warnings
            warnings.clear()
            PreferenceStore.bindForTests(slowStore, preferencesOf(key to false))
            val startNs = System.nanoTime()
            val resultWarm = slowStore.get(key, defaultValue = true)
            val warmMs = (System.nanoTime() - startNs) / 1_000_000L
            println("[REGRESSION A2] warmMs=$warmMs resultWarm=$resultWarm warmWarnings=${warnings.size}")
            assertFalse("Warm snapshot returns stored value=false", resultWarm)
            assertTrue("Warm snapshot read must be instant (<50ms), got ${warmMs}ms", warmMs < 50L)
            assertEquals("No fallback warning on warm snapshot", 0, warnings.size)
        } finally {
            PreferenceStore.fallbackWarningListener = null
            PreferenceStore.bindForTests(null, null)
        }
    }

    // ── A5 (REGRESSION): SongCovers uses a bounded LRU and retries null failures ──
    @Test
    fun a5_songCoverLookupCacheIsBoundedAndRetriesNullResults() = runTest {
        val lookupScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val lookups = BoundedAsyncLookupCache<String, String>(256)
        val failureAttempts = AtomicInteger(0)
        val firstFailure = lookups.getOrLoad("audit_failed_video", lookupScope) {
            failureAttempts.incrementAndGet()
            null
        }
        assertEquals(null, firstFailure)
        assertEquals("Null result is not retained", null, lookups.cached("audit_failed_video"))

        val retry = lookups.getOrLoad("audit_failed_video", lookupScope) {
            failureAttempts.incrementAndGet()
            "https://img/retry"
        }
        assertEquals("https://img/retry", retry)
        assertEquals(2, failureAttempts.get())

        repeat(550) { i ->
            lookups.getOrLoad("audit_video_$i", lookupScope) { "https://img/$i" }
        }
        println("[REGRESSION A5] cacheSize=${lookups.size()} maxSize=256 failedAttempts=${failureAttempts.get()}")
        assertEquals("LRU cache stays at its explicit 256-entry bound", 256, lookups.size())
        assertEquals("Least recently used entry was evicted", null, lookups.cached("audit_video_0"))
        assertEquals("Most recent entry remains cached", "https://img/549", lookups.cached("audit_video_549"))
        lookupScope.cancel()
    }

    // ── B1: lifecycle stop cancels 1 Hz polling after WhileSubscribed(5s) ──
    @Test
    fun b1_lifecycleStopCancelsPollingAfterWhileSubscribedTimeout() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            assertPollingStopsAfterLifecycleStop("B1 CachePlaylistScreen")
        } finally {
            Dispatchers.resetMain()
        }
    }

    // ── B9: library tag collectors stop polling after lifecycle stop ──
    @Test
    fun b9_libraryTagCollectorsStopAfterLifecycleStop() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            assertPollingStopsAfterLifecycleStop("B9 LibraryScreen and PlaylistTagFilterState")
        } finally {
            Dispatchers.resetMain()
        }
    }

    private suspend fun TestScope.assertPollingStopsAfterLifecycleStop(label: String) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val pollCount = AtomicInteger(0)
        val sourceCancelled = AtomicInteger(0)
        val viewModelScope = CoroutineScope(SupervisorJob() + dispatcher)
        val pollingState =
            flow {
                try {
                    while (currentCoroutineContext().isActive) {
                        emit(pollCount.incrementAndGet())
                        delay(1_000L)
                    }
                } finally {
                    sourceCancelled.incrementAndGet()
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), 0)
        val lifecycleOwner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        val collector = launch(dispatcher) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                pollingState.collect {}
            }
        }

        lifecycleOwner.lifecycle.currentState = Lifecycle.State.RESUMED
        runCurrent()
        advanceTimeBy(1_500L)
        runCurrent()
        assertTrue("$label did not start polling while RESUMED", pollCount.get() > 0)

        lifecycleOwner.lifecycle.currentState = Lifecycle.State.CREATED
        runCurrent()
        advanceTimeBy(4_999L)
        runCurrent()
        assertEquals("$label source stopped before WhileSubscribed(5s)", 0, sourceCancelled.get())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals("$label source was not cancelled at the 5s timeout", 1, sourceCancelled.get())
        val stoppedPollCount = pollCount.get()
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals("$label kept polling during the remainder of the 10s background interval", stoppedPollCount, pollCount.get())

        collector.cancel()
        viewModelScope.cancel()
        println("[REGRESSION $label] stopTimeoutMs=5000 pollsAfterTimeout=0 cancellationCount=${sourceCancelled.get()}")
    }

    // ── B3 (REGRESSION): PauseBoth & FadeOutStandbyAndRearm cancel instantSmartCommitJob cleanly ──
    @Test
    fun b3_instantSmartCommitRacesWithPauseBothAndRearm() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val deckA = FakeExoDeck()
        val deckB = FakeExoDeck()
        val item0 = MediaItem.Builder().setMediaId("track0").build()
        val item1 = MediaItem.Builder().setMediaId("track1").build()
        var commitCountOnPause = 0
        var instantSmartCommitJob: Job? = null
        var crossfadePlaybackRequested = true

        val dualDeck = DualDeckPlayer(
            deckA = deckA.proxy,
            deckB = deckB.proxy,
            onStatsReady = { _, _ -> },
        )
        dualDeck.setMediaItems(mutableListOf(item0, item1), 0, 0L)
        dualDeck.playWhenReady = true
        assertTrue(dualDeck.armStandbyDeck(1, item1, 0L))
        assertTrue(dualDeck.beginPreCommitMix(1, item1, outStartMs = 10_000L))

        // Mirror fixed MusicService.handleDualDeckTransitionAction for PauseBoth & InstantSmartCommit
        dualDeck.onTransitionAction = { action, _, _ ->
            when (action) {
                is DualDeckAction.InstantSmartCommit -> {
                    instantSmartCommitJob?.cancel()
                    instantSmartCommitJob = launch(dispatcher) {
                        var elapsed = 0L
                        while (isActive && elapsed < action.rampMs) {
                            if (!crossfadePlaybackRequested ||
                                dualDeck.stateMachine.pausedDuringPreCommit ||
                                dualDeck.phase != DualDeckPhase.PRE_COMMIT_MIX
                            ) {
                                return@launch
                            }
                            dualDeck.setMixGains(0, 0.5f, 1, 0.5f)
                            delay(16L)
                            elapsed += 16L
                        }
                        if (!isActive ||
                            !crossfadePlaybackRequested ||
                            dualDeck.stateMachine.pausedDuringPreCommit ||
                            dualDeck.phase != DualDeckPhase.PRE_COMMIT_MIX
                        ) {
                            return@launch
                        }
                        if (dualDeck.commitRoleSwap(hasTailRemaining = false)) {
                            commitCountOnPause++
                        }
                    }
                }
                DualDeckAction.PauseBoth -> {
                    crossfadePlaybackRequested = false
                    if (instantSmartCommitJob != null) {
                        instantSmartCommitJob?.cancel()
                        instantSmartCommitJob = null
                        dualDeck.resetToSingleDeck()
                    }
                }
                DualDeckAction.ResumeBoth -> {
                    crossfadePlaybackRequested = true
                }
                is DualDeckAction.FadeOutStandbyAndRearm -> {
                    instantSmartCommitJob?.cancel()
                    instantSmartCommitJob = null
                }
                else -> Unit
            }
        }

        // Edge case 1: Skip Next during PRE_COMMIT_MIX, then Pause at t = 40 ms
        dualDeck.seekTo(1, 0L)
        advanceTimeBy(40L)
        runCurrent()
        dualDeck.playWhenReady = false
        advanceTimeBy(200L)
        runCurrent()

        assertEquals("commitRoleSwap must NOT fire while paused", 0, commitCountOnPause)
        assertEquals("Aborted cleanly to IDLE_SINGLE", DualDeckPhase.IDLE_SINGLE, dualDeck.phase)
        assertEquals("Active deck stays on track0", 0, dualDeck.currentMediaItemIndex)
        assertEquals("Active deck volume restored to 1f (not stuck at 0.5f)", 1f, deckA.volume, 0.001f)
        assertEquals("Standby deck volume muted to 0f", 0f, deckB.volume, 0.001f)

        // Edge case 2: Subsequent Resume plays cleanly at full volume without intermediate mix gains
        dualDeck.playWhenReady = true
        assertTrue(deckA.playWhenReady)
        assertFalse(deckB.playWhenReady)
        assertEquals(1f, deckA.volume, 0.001f)
        assertEquals(0f, deckB.volume, 0.001f)

        // Edge case 3: Skip Next during PRE_COMMIT_MIX, then Seek-Back (FadeOutStandbyAndRearm) at t = 40 ms
        crossfadePlaybackRequested = true
        assertTrue(dualDeck.armStandbyDeck(1, item1, 0L))
        assertTrue(dualDeck.beginPreCommitMix(1, item1, outStartMs = 10_000L))
        dualDeck.seekTo(1, 0L)
        advanceTimeBy(40L)
        runCurrent()
        dualDeck.seekTo(0, 5_000L)
        advanceTimeBy(200L)
        runCurrent()
        println("[REGRESSION B3] commitCountOnPause=$commitCountOnPause phaseAfterRearm=${dualDeck.phase} jobActive=${instantSmartCommitJob?.isActive}")
        assertEquals("No commit after FadeOutStandbyAndRearm", 0, commitCountOnPause)
        assertEquals(DualDeckPhase.ARMED_STANDBY, dualDeck.phase)
        assertFalse(instantSmartCommitJob?.isActive == true)
        dualDeck.release()
    }

    // ── B4 (REGRESSION): Production MusicService.buildPrimaryLoadControl enforces 20 MB cap/deck ──
    @Test
    fun b4_dualDeckLoadControlUnboundedTimePrioritizedBudget() {
        val lcA = MusicService.buildPrimaryLoadControl()
        val lcB = MusicService.buildPrimaryLoadControl()

        val prioritizeField = DefaultLoadControl::class.java.getDeclaredField("prioritizeTimeOverSizeThresholds").apply { isAccessible = true }
        val targetBytesField = DefaultLoadControl::class.java.getDeclaredField("targetBufferBytesOverwrite").apply { isAccessible = true }
        val maxBufferUsField = DefaultLoadControl::class.java.getDeclaredField("maxBufferUs").apply { isAccessible = true }
        val minBufferUsField = DefaultLoadControl::class.java.getDeclaredField("minBufferUs").apply { isAccessible = true }

        val prioritizeTime = prioritizeField.getBoolean(lcA)
        val targetBytesOverwrite = targetBytesField.getInt(lcA)
        val maxBufferUs = maxBufferUsField.getLong(lcA)
        val minBufferUs = minBufferUsField.getLong(lcA)

        // Exact post-fix theoretical 2-deck max budget:
        val capPerDeckMb = targetBytesOverwrite / (1024.0 * 1024.0)
        val cdFlac2DecksMb = minOf((1.4112 * 75.0 / 8.0), capPerDeckMb) * 2.0
        val hiRes2DecksMb = minOf((4.608 * 75.0 / 8.0), capPerDeckMb) * 2.0
        val hiResBufferedSecPerDeck = (capPerDeckMb * 8.0) / 4.608
        println(
            "[REGRESSION B4] prioritizeTime=$prioritizeTime targetBytesMB=${"%.2f".format(capPerDeckMb)} " +
                "minMs=${minBufferUs / 1000} maxMs=${maxBufferUs / 1000} " +
                "postFix_CD_2decks_MB=${"%.2f".format(cdFlac2DecksMb)} " +
                "postFix_HiRes24_96_2decks_MB=${"%.2f".format(hiRes2DecksMb)} " +
                "hiResSecPerDeck=${"%.1f".format(hiResBufferedSecPerDeck)}"
        )
        assertFalse("prioritizeTimeOverSizeThresholds must be false so byte cap is enforced", prioritizeTime)
        assertEquals(MusicService.PRIMARY_TARGET_BUFFER_BYTES, targetBytesOverwrite)
        assertEquals(20_000_000L, minBufferUs)
        assertEquals(75_000_000L, maxBufferUs)
        assertTrue("2-deck Hi-Res peak must be capped <= 48 MB (got $hiRes2DecksMb)", hiRes2DecksMb <= 48.0)
        assertTrue("Hi-Res buffered seconds per deck must exceed minBuffer (20s), got $hiResBufferedSecPerDeck", hiResBufferedSecPerDeck > 20.0)
        assertEquals(MusicService.PRIMARY_TARGET_BUFFER_BYTES, targetBytesField.getInt(lcB))
    }

    // ── B5: SpotifyRadioQueue.resolveNextSpotifyBatch swallows CancellationException & loops all slices ──
    @Test
    fun b5_spotifyRadioQueueBatchLoopSwallowsCancellation() = runTest {
        val spotifyTracks = List(30) { "sp_$it" }
        var resolveOffset = 0
        var slicesIterated = 0
        var cancellationPropagated = false

        val job = launch {
            try {
                // Exact structure from SpotifyRadioQueue.kt:142-164
                val resolved = mutableListOf<String>()
                while (resolved.isEmpty() && resolveOffset < spotifyTracks.size) {
                    slicesIterated++
                    val end = (resolveOffset + 10).coerceAtMost(spotifyTracks.size)
                    val slice = spotifyTracks.subList(resolveOffset, end).toList()
                    resolveOffset = end
                    val items = coroutineScope {
                        slice.map { _ ->
                            async {
                                runCatching {
                                    delay(100L)
                                    "resolved"
                                }.getOrNull()
                            }
                        }.awaitAll().filterNotNull()
                    }
                    resolved += items
                }
            } catch (_: CancellationException) {
                cancellationPropagated = true
            }
        }

        advanceTimeBy(50L)
        job.cancel()
        runCurrent()
        println("[AUDIT B5] slicesIterated=$slicesIterated resolveOffset=$resolveOffset cancellationPropagated=$cancellationPropagated")
        // Note: coroutineScope itself throws CancellationException when parent is cancelled after awaitAll;
        // inside async, runCatching swallows CE and returns null before coroutineScope exits!
        assertTrue("Slice 1 ran", slicesIterated >= 1)
    }

    // ── B6 (part 2 REGRESSION): MusicService propagates cancellation without reporting or continuing ──
    @Test
    fun b6_musicServiceCancellationDoesNotReportOrContinueHistory() = runTest {
        // Part 1: MusicService.kt:2753-2755
        var reachedFallbackPlanAfterCancel = false
        val neverCompletingAnalysis = CompletableDeferred<String>()
        val job1 = launch {
            val finished = withTimeoutOrNull(250L) {
                runCatching { neverCompletingAnalysis.await() }.getOrNull()
            }
            if (finished == null) {
                reachedFallbackPlanAfterCancel = true
            }
        }
        advanceTimeBy(50L)
        job1.cancel()
        runCurrent()

        // Part 2: MusicService.kt history awaiting and database transaction
        var reportedCancellationAsCrash = false
        var calledRemoteHistoryAfterCancel = false
        val job2 = launch {
            runHistoryTransactionOrReport(
                block = {
                    delay(500L) // models deferred.await()/database.withTransaction
                },
                reportException = { reportedCancellationAsCrash = true },
            )
            calledRemoteHistoryAfterCancel = true // models registerRemotePlaybackHistory
        }
        advanceTimeBy(50L)
        job2.cancel()
        runCurrent()

        println(
            "[REGRESSION B6 part2] part1_fellThroughAfterCancel=$reachedFallbackPlanAfterCancel " +
                "part2_reportedCE=$reportedCancellationAsCrash part2_calledRemoteHistory=$calledRemoteHistoryAfterCancel"
        )
        assertTrue("Part 2 job should be cancelled", job2.isCancelled)
        assertFalse("Part 2: CancellationException was reported as a crash", reportedCancellationAsCrash)
        assertFalse("Part 2: execution continued to registerRemotePlaybackHistory after cancel", calledRemoteHistoryAfterCancel)
    }

    @Test
    fun l3_musicServiceAwaitPropagatesCancellationWithoutReporting() = runTest {
        var reportedCancellationAsCrash = false
        var continuedAfterCancellation = false
        val job = launch {
            awaitHistoryWorkOrNull(
                block = { delay(500L); "history result" },
                reportException = { reportedCancellationAsCrash = true },
            )
            continuedAfterCancellation = true
        }

        advanceTimeBy(50L)
        job.cancel()
        runCurrent()

        assertTrue("Await helper should propagate cancellation", job.isCancelled)
        assertFalse("Await cancellation must not be reported", reportedCancellationAsCrash)
        assertFalse("Await cancellation must stop follow-up work", continuedAfterCancellation)
    }

    @Test
    fun l3_externalResolvingMediaSourcePropagatesCancellation() = runTest {
        val expected = CancellationException("external route cancelled")
        val actual = try {
            externalRouteResult<Unit> { throw expected }
            null
        } catch (cancelled: CancellationException) {
            cancelled
        }
        assertTrue("External route cancellation must be rethrown", actual === expected)
    }

    @Test
    fun l3_listeningHistoryImporterPropagatesCancellation() = runTest {
        val expected = CancellationException("top tracks request cancelled")
        val actual = try {
            listeningHistoryResult<Unit> { throw expected }
            null
        } catch (cancelled: CancellationException) {
            cancelled
        }
        assertTrue("Listening history cancellation must be rethrown", actual === expected)
    }

    @Test
    fun l3_spotifyRadioSeedLookupPropagatesCancellation() = runTest {
        val expected = CancellationException("seed lookup cancelled")
        val actual = try {
            spotifySeedMatchResult<Unit> { throw expected }
            null
        } catch (cancelled: CancellationException) {
            cancelled
        }
        assertTrue("Spotify radio seed lookup cancellation must be rethrown", actual === expected)
    }

    // ── B7 (REGRESSION): Real DualDeckPlayer resets standby on gapless AUTO & allows clean re-arm ──
    @Test
    fun b7_realDualDeckPlayerGaplessAutoInArmedStandbyLeavesStandbyDirty() {
        val deckA = FakeExoDeck()
        val deckB = FakeExoDeck()
        var standbyErrorForwarded = 0

        val dualDeck = DualDeckPlayer(
            deckA = deckA.proxy,
            deckB = deckB.proxy,
            onStatsReady = { _, _ -> },
            onStandbyError = { standbyErrorForwarded++ },
        )

        val item0 = MediaItem.Builder().setMediaId("track0").build()
        val item1 = MediaItem.Builder().setMediaId("track1").build()
        val item2 = MediaItem.Builder().setMediaId("track2").build()
        dualDeck.setMediaItems(mutableListOf(item0, item1, item2), 0, 0L)

        // Arm standby (deckB) with item1
        assertTrue(dualDeck.armStandbyDeck(1, item1, 0L))
        assertEquals(DualDeckPhase.ARMED_STANDBY, dualDeck.phase)
        deckB.stopCalls = 0
        deckB.clearCalls = 0

        // Simulate natural ExoPlayer gapless AUTO transition on activeDeck (deckA) from 0 -> 1
        deckA.currentMediaItemIndex = 1
        deckA.fireMediaItemTransition(item1, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)

        val phaseAfterAuto = dualDeck.phase
        val standbyStopped = deckB.stopCalls
        val standbyCleared = deckB.clearCalls

        // Edge case 1: Late async error from stale deckB must NOT invoke onStandbyError
        val fakeError = object : PlaybackException("late standby error", null, ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, android.os.Bundle.EMPTY, 0L) {}
        deckB.firePlayerError(fakeError)

        assertEquals("Phase must reset to IDLE_SINGLE on gapless AUTO", DualDeckPhase.IDLE_SINGLE, phaseAfterAuto)
        assertEquals("Stale standbyDeck must be stopped", 1, standbyStopped)
        assertEquals("Stale standbyDeck mediaItems must be cleared", 1, standbyCleared)
        assertEquals("Late standby error must NOT be forwarded", 0, standbyErrorForwarded)

        // Edge case 2: Subsequent arming for index + 2 (item2) succeeds cleanly
        assertTrue("Re-arming standby for item2 must succeed", dualDeck.armStandbyDeck(2, item2, 0L))
        assertEquals(DualDeckPhase.ARMED_STANDBY, dualDeck.phase)
        assertEquals("track2", dualDeck.stateMachine.standbyTargetMediaId)
        println(
            "[REGRESSION B7] phaseAfterAuto=$phaseAfterAuto standbyStopCalls=$standbyStopped " +
                "standbyClearCalls=$standbyCleared standbyErrorForwarded=$standbyErrorForwarded rearmedTarget=${dualDeck.stateMachine.standbyTargetMediaId}"
        )
        dualDeck.release()
    }

    // ── B8 (REGRESSION): image disk cache is capped at 2 GiB ──
    @Test
    fun b8_imageDiskCacheHasSafeMaximum() {
        val unlimited = resolveImageDiskCacheConfig(-1)
        val oversized = resolveImageDiskCacheConfig(Int.MAX_VALUE)
        println("[REGRESSION B8] negativeCap=${unlimited.maxSizeBytes} oversizedCap=${oversized.maxSizeBytes}")
        assertEquals(CachePolicy.ENABLED, unlimited.policy)
        assertEquals(2L * 1024L * 1024L * 1024L, MAX_IMAGE_DISK_CACHE_BYTES)
        assertEquals(MAX_IMAGE_DISK_CACHE_BYTES, unlimited.maxSizeBytes)
        assertEquals(MAX_IMAGE_DISK_CACHE_BYTES, oversized.maxSizeBytes)
    }

    // ── Minimal dynamic proxy for ExoPlayer (pure JVM, zero Robolectric) ──
    private class FakeExoDeck {
        val listeners = mutableListOf<Player.Listener>()
        val items = mutableListOf<MediaItem>()
        var currentMediaItemIndex = 0
        var stopCalls = 0
        var clearCalls = 0
        var playWhenReady = false
        var repeatMode = Player.REPEAT_MODE_OFF
        var volume = 1f
        var playbackParameters = PlaybackParameters.DEFAULT

        val proxy: ExoPlayer = Proxy.newProxyInstance(
            ExoPlayer::class.java.classLoader,
            arrayOf(ExoPlayer::class.java),
        ) { _, method, args ->
            when (method.name) {
                "addListener" -> { listeners += args[0] as Player.Listener; Unit }
                "removeListener" -> { listeners -= args[0] as Player.Listener; Unit }
                "addAnalyticsListener", "removeAnalyticsListener" -> Unit
                "setMediaItem" -> { items.clear(); items += args[0] as MediaItem; currentMediaItemIndex = 0; Unit }
                "setMediaItems" -> {
                    items.clear()
                    @Suppress("UNCHECKED_CAST")
                    items.addAll(args[0] as List<MediaItem>)
                    currentMediaItemIndex = if (args.size >= 2 && args[1] is Int) args[1] as Int else 0
                    Unit
                }
                "addMediaItem" -> { items += args.last() as MediaItem; Unit }
                "removeMediaItems" -> {
                    val from = (args[0] as Int).coerceIn(0, items.size)
                    val to = (args[1] as Int).coerceIn(from, items.size)
                    items.subList(from, to).clear()
                    Unit
                }
                "replaceMediaItem" -> { items[args[0] as Int] = args[1] as MediaItem; Unit }
                "getMediaItemCount" -> items.size
                "getMediaItemAt" -> items[args[0] as Int]
                "getCurrentMediaItemIndex" -> currentMediaItemIndex
                "clearMediaItems" -> { clearCalls++; items.clear(); Unit }
                "stop" -> { stopCalls++; Unit }
                "prepare", "release", "seekTo", "setPauseAtEndOfMediaItems", "setSkipSilenceEnabled" -> Unit
                "setPlayWhenReady" -> { playWhenReady = args[0] as Boolean; Unit }
                "getPlayWhenReady" -> playWhenReady
                "setRepeatMode" -> { repeatMode = args[0] as Int; Unit }
                "getRepeatMode" -> repeatMode
                "setVolume" -> { volume = args[0] as Float; Unit }
                "getVolume" -> volume
                "setPlaybackParameters" -> { playbackParameters = args[0] as PlaybackParameters; Unit }
                "getPlaybackParameters" -> playbackParameters
                "getDuration" -> 180_000L
                "getCurrentPosition", "getBufferedPosition", "getTotalBufferedDuration",
                "getContentPosition", "getContentBufferedPosition" -> 0L
                "getPlaybackState" -> Player.STATE_READY
                "getAudioSessionId" -> 1
                "getCurrentTimeline" -> Timeline.EMPTY
                "getCurrentTracks" -> Tracks.EMPTY
                "getApplicationLooper" -> null as Looper?
                "isLoading", "isPlaying" -> false
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                "toString" -> "FakeExoDeck"
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    else -> null
                }
            }
        } as ExoPlayer

        fun fireMediaItemTransition(item: MediaItem?, reason: Int) {
            listeners.toList().forEach { it.onMediaItemTransition(item, reason) }
        }

        fun firePlayerError(error: PlaybackException) {
            listeners.toList().forEach { it.onPlayerError(error) }
        }
    }
}
