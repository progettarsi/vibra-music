/*
 * Vibra (2026) — deterministic regression tests for Local Library Immortality & Anti-Wipe Guards:
 * 1. SupervisorJob + VibraHealthLogger.exceptionHandler isolates crashes in sibling coroutines
 *    without killing the repository scope or emptying the library StateFlow.
 * 2. resilientLibraryFlow() retries transient Room errors and preserves last good state on exhaustion
 *    (never emitting emptyList() over valid data, always propagating CancellationException).
 * 3. LibrarySyncAntiWipeGuard & SpotifyLibraryFusion.isSuspiciousPlaylistListRemoval protect local
 *    playlists/songs/albums/artists from empty or truncated remote responses.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.library

import app.vibra.diagnostics.VibraHealthLogger
import app.vibra.spotify.SpotifyLibraryFusion
import app.vibra.ui.library.resilientLibraryFlow
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryImmortalityAndAntiWipeTest {
    @Test
    fun supervisorScopeExceptionInSiblingCoroutineDoesNotKillScopeOrClearLibraryFlow() =
        runBlocking {
            VibraHealthLogger.clearForTests()
            val repoScope =
                CoroutineScope(
                    SupervisorJob() + Dispatchers.Default + VibraHealthLogger.exceptionHandler("TestLibraryRepo"),
                )
            try {
                val roomSource = MutableStateFlow(listOf("Playlist A", "Playlist B"))
                val libraryFlow = roomSource.stateIn(repoScope, SharingStarted.Eagerly, emptyList())

                val boomCompleted = CompletableDeferred<Unit>()
                val crashJob =
                    repoScope.launch {
                        try {
                            throw IllegalStateException("Transient background history import failure")
                        } finally {
                            boomCompleted.complete(Unit)
                        }
                    }
                boomCompleted.await()
                crashJob.join()

                // Scope and active library StateFlow MUST still be alive and keep receiving Room updates.
                val updated = CompletableDeferred<List<String>>()
                val observer =
                    repoScope.launch {
                        libraryFlow.collect { list ->
                            if (list.size == 3) updated.complete(list)
                        }
                    }
                roomSource.value = listOf("Playlist A", "Playlist B", "Playlist C")
                assertEquals(listOf("Playlist A", "Playlist B", "Playlist C"), updated.await())
                observer.cancel()

                // Verify the uncaught error was recorded in VibraHealthLogger.
                assertTrue(
                    VibraHealthLogger.dumpRecentEvents().any {
                        it.category == "SCOPE_ERROR" && it.message.contains("TestLibraryRepo")
                    },
                )
            } finally {
                repoScope.cancel()
            }
        }

    @Test
    fun resilientLibraryFlowRetriesTransientFailureAndPreservesLastGoodSnapshotOnPermanentFailure() =
        runBlocking {
            // 1. Transient failure on first attempt recovers automatically on retry.
            val attempts = AtomicInteger(0)
            val transientFlow =
                flow {
                    if (attempts.incrementAndGet() == 1) {
                        throw IOException("SQLITE_BUSY")
                    }
                    emit(listOf("Saved Song 1", "Saved Song 2"))
                }.resilientLibraryFlow(maxRetries = 3L, retryDelayBaseMs = 1L)

            val collected = mutableListOf<List<String>>()
            transientFlow.collect { collected += it }
            assertEquals(2, attempts.get())
            assertEquals(listOf(listOf("Saved Song 1", "Saved Song 2")), collected)

            // 2. Permanent failure after a valid emission preserves the last good StateFlow snapshot (never overwrites with emptyList).
            val failingAfterEmit =
                flow {
                    emit(listOf("Album 1", "Album 2"))
                    throw IllegalStateException("Persistent DB hiccup")
                }.resilientLibraryFlow(maxRetries = 1L, retryDelayBaseMs = 1L)

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val state = failingAfterEmit.stateIn(scope, SharingStarted.Eagerly, emptyList())
                assertEquals(listOf("Album 1", "Album 2"), state.value)
            } finally {
                scope.cancel()
            }

            // 3. CancellationException is NEVER swallowed or retried.
            var cancelledRethrown = false
            try {
                flow<List<String>> {
                    throw CancellationException("caller cancelled")
                }.resilientLibraryFlow(maxRetries = 3L, retryDelayBaseMs = 1L)
                    .collect {}
            } catch (_: CancellationException) {
                cancelledRethrown = true
            }
            assertTrue("CancellationException must propagate immediately", cancelledRethrown)
        }

    @Test
    fun librarySyncAntiWipeGuardBlocksEmptyAndTruncatedResponsesWhileAllowingLegitimateChanges() {
        // Non-authoritative empty response MUST ALWAYS block removal, even for a 1-item library.
        assertFalse(
            LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                localCount = 1,
                remoteCount = 0,
                staleCount = 1,
                authoritative = false,
            ),
        )
        assertFalse(
            LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                localCount = 15,
                remoteCount = 0,
                staleCount = 15,
                authoritative = false,
            ),
        )

        // Non-authoritative mass truncation (>=60% wiped, local>=8, stale>=5) MUST be blocked.
        assertFalse(
            LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                localCount = 10,
                remoteCount = 2,
                staleCount = 8,
                authoritative = false,
            ),
        )

        // Legitimate small removal on non-authoritative sync MUST still work (no zombie playlists).
        assertTrue(
            LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                localCount = 10,
                remoteCount = 8,
                staleCount = 2,
                authoritative = false,
            ),
        )

        // Authoritative account switch with verified live session allows clearing old account data.
        assertTrue(
            LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                localCount = 50,
                remoteCount = 0,
                staleCount = 50,
                authoritative = true,
                sessionVerified = true,
            ),
        )

        // Authoritative sync with UNVERIFIED/dead session MUST NOT wipe local library!
        assertFalse(
            LibrarySyncAntiWipeGuard.shouldAllowStaleRemoval(
                localCount = 50,
                remoteCount = 0,
                staleCount = 50,
                authoritative = true,
                sessionVerified = false,
            ),
        )

        // Single-playlist truncation guard (e.g. 200 local songs -> 1 remote song from broken continuation).
        assertFalse(
            LibrarySyncAntiWipeGuard.shouldAllowPlaylistReplacement(
                localTrackCount = 200,
                remoteTrackCount = 1,
                authoritative = false,
            ),
        )
        assertFalse(
            LibrarySyncAntiWipeGuard.shouldAllowPlaylistReplacement(
                localTrackCount = 5,
                remoteTrackCount = 0,
                authoritative = false,
            ),
        )
        // Normal 2-track removal from a 20-track playlist is allowed.
        assertTrue(
            LibrarySyncAntiWipeGuard.shouldAllowPlaylistReplacement(
                localTrackCount = 20,
                remoteTrackCount = 18,
                authoritative = false,
            ),
        )
    }

    @Test
    fun spotifyPlaylistListAntiWipeGuardCatchesSmallLibraryEmptyAndMidSizeTruncation() {
        // 8 playlists -> sudden empty response MUST be blocked (catches gap below Liked Songs MIN_PREV=10).
        assertTrue(
            SpotifyLibraryFusion.isSuspiciousPlaylistListRemoval(
                prevActiveCount = 8,
                freshCount = 0,
                removableCount = 8,
            ),
        )
        // Even 1 playlist -> empty response MUST be blocked.
        assertTrue(
            SpotifyLibraryFusion.isSuspiciousPlaylistListRemoval(
                prevActiveCount = 1,
                freshCount = 0,
                removableCount = 1,
            ),
        )
        // 20 playlists -> truncated to 1 (19 removable) MUST be blocked (catches gap below MASS_REMOVAL_MIN_ITEMS=25).
        assertTrue(
            SpotifyLibraryFusion.isSuspiciousPlaylistListRemoval(
                prevActiveCount = 20,
                freshCount = 1,
                removableCount = 19,
            ),
        )
        // Legitimate deletion of 2 playlists out of 10 MUST be allowed.
        assertFalse(
            SpotifyLibraryFusion.isSuspiciousPlaylistListRemoval(
                prevActiveCount = 10,
                freshCount = 8,
                removableCount = 2,
            ),
        )
    }
}
