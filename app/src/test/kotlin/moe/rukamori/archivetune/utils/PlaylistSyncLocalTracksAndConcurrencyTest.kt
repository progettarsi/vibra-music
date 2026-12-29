/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.utils

import app.vibra.library.MOVE
import app.vibra.library.PlaylistEdit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.db.DatabaseDao
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

class PlaylistSyncLocalTracksAndConcurrencyTest {
    private fun remoteSong(id: String, setId: String? = "set-$id") =
        MediaMetadata(
            id = id,
            title = "Remote $id",
            artists = emptyList(),
            duration = 180,
            setVideoId = setId,
        )

    private fun entry(
        id: Int,
        songId: String,
        position: Int,
        setId: String? = if (songId.startsWith("local:")) null else "set-$songId",
        playlistId: String = "pl-1",
    ) = PlaylistSongMap(
        id = id,
        playlistId = playlistId,
        songId = songId,
        position = position,
        setVideoId = setId,
    )

    private fun List<MergedPlaylistItem>.songIds(): List<String> =
        map { item ->
            when (item) {
                is MergedPlaylistItem.LocalEntry -> item.entry.songId
                is MergedPlaylistItem.RemoteSong -> item.song.id
            }
        }

    // --- Pure deterministic merge tests ---

    @Test
    fun mergePreservedLocalEntries_noLocalSongs_returnsReconciledRemoteOrder() {
        val existing = listOf(entry(1, "r1", 0), entry(2, "r2", 1))
        val reconciled = listOf(remoteSong("r3"), remoteSong("r1"), remoteSong("r2"))

        val merged = mergePreservedLocalEntries(existing, emptySet(), reconciled)

        assertEquals(listOf("r3", "r1", "r2"), merged.songIds())
        assertTrue(merged.all { it is MergedPlaylistItem.RemoteSong })
    }

    @Test
    fun mergePreservedLocalEntries_prependedLocalTracksStayAtTopAcrossPromotionsAndReorders() {
        val existing =
            listOf(
                entry(10, "local:1", 0),
                entry(11, "local:2", 1),
                entry(12, "r1", 2),
                entry(13, "r2", 3),
            )
        val localIds = setOf("local:1", "local:2")
        val reconciled = listOf(remoteSong("r3"), remoteSong("r2"), remoteSong("r1"))

        val merged = mergePreservedLocalEntries(existing, localIds, reconciled)

        assertEquals(listOf("local:1", "local:2", "r3", "r2", "r1"), merged.songIds())
    }

    @Test
    fun mergePreservedLocalEntries_middleAndTailLocalsStayAnchoredToPrecedingRemoteTrack() {
        val existing =
            listOf(
                entry(1, "r1", 0),
                entry(2, "local:mid1", 1),
                entry(3, "local:mid2", 2),
                entry(4, "r2", 3),
                entry(5, "local:tail", 4),
            )
        val localIds = setOf("local:mid1", "local:mid2", "local:tail")
        // Remote adds r3 promoted to top; r1 and r2 survive.
        val reconciled = listOf(remoteSong("r3"), remoteSong("r1"), remoteSong("r2"))

        val merged = mergePreservedLocalEntries(existing, localIds, reconciled)

        assertEquals(listOf("r3", "r1", "local:mid1", "local:mid2", "r2", "local:tail"), merged.songIds())
    }

    @Test
    fun mergePreservedLocalEntries_deletedPrecedingRemoteFallsBackToNearestEarlierSurvivingOrLeading() {
        val existing =
            listOf(
                entry(1, "r1", 0),
                entry(2, "local:afterR1", 1),
                entry(3, "r2", 2),
                entry(4, "r3", 3),
                entry(5, "local:afterR3", 4),
                entry(6, "r4", 5),
            )
        val localIds = setOf("local:afterR1", "local:afterR3")
        // r1 and r3 deleted on YouTube; only r2 and r4 survive.
        val reconciled = listOf(remoteSong("r2"), remoteSong("r4"))

        val merged = mergePreservedLocalEntries(existing, localIds, reconciled)

        // local:afterR1 has no earlier surviving remote -> leading; local:afterR3 falls back to r2.
        assertEquals(listOf("local:afterR1", "r2", "local:afterR3", "r4"), merged.songIds())
    }

    @Test
    fun mergePreservedLocalEntries_allRemoteReplacedOrEmptiedPreservesAllLocalsInOrder() {
        val existing =
            listOf(
                entry(1, "r1", 0),
                entry(2, "local:1", 1),
                entry(3, "r2", 2),
                entry(4, "local:2", 3),
            )
        val localIds = setOf("local:1", "local:2")

        val replaced = mergePreservedLocalEntries(existing, localIds, listOf(remoteSong("r9"), remoteSong("r10")))
        assertEquals(listOf("local:1", "local:2", "r9", "r10"), replaced.songIds())

        val emptied = mergePreservedLocalEntries(existing, localIds, emptyList())
        assertEquals(listOf("local:1", "local:2"), emptied.songIds())
    }

    @Test
    fun mergePreservedLocalEntries_duplicateRemoteTracksUseDistinctSetVideoIdForAnchoring() {
        val existing =
            listOf(
                entry(1, "r1", 0, setId = "s1"),
                entry(2, "local:afterFirst", 1),
                entry(3, "r1", 2, setId = "s2"),
                entry(4, "local:afterSecond", 3),
            )
        val localIds = setOf("local:afterFirst", "local:afterSecond")
        // Second occurrence moved before first occurrence remotely.
        val reconciled = listOf(remoteSong("r1", setId = "s2"), remoteSong("r1", setId = "s1"))

        val merged = mergePreservedLocalEntries(existing, localIds, reconciled)

        assertEquals(listOf("r1", "local:afterSecond", "r1", "local:afterFirst"), merged.songIds())
    }

    // --- End-to-end transaction tests via in-memory DatabaseDao proxy ---

    @Test
    fun fastPath_inSyncRemoteWithInterleavedLocalSongs_updatesRemoteOnlyWithoutClearingOrDuplicating() =
        runTest {
            val store = FakePlaylistSyncStore()
            store.putPlaylist("pl-1", browseId = "PL_REMOTE", isEditable = true)
            store.putSong("local:1", isLocal = true)
            store.putSong("local:2", isLocal = true)
            store.putSong("r1", isLocal = false)
            store.putSong("r2", isLocal = false)

            val localId1 = store.addEntry("pl-1", "local:1", position = 0, setVideoId = null)
            val remoteId1 = store.addEntry("pl-1", "r1", position = 1, setVideoId = null)
            val localId2 = store.addEntry("pl-1", "local:2", position = 2, setVideoId = null)
            val remoteId2 = store.addEntry("pl-1", "r2", position = 3, setVideoId = "old-s2")

            val synced =
                updateInSyncRemotePlaylistInTx(
                    dao = store.dao,
                    playlistId = "pl-1",
                    remoteSongs = listOf(remoteSong("r1", setId = "new-s1"), remoteSong("r2", setId = "new-s2")),
                )

            assertTrue("Fast-path must recognize remote IDs match even with interleaved local songs", synced)
            assertEquals(0, store.clearPlaylistCalls)
            assertEquals(0, store.clearRemoteEntriesCalls)

            val entries = store.entriesFor("pl-1")
            assertEquals(listOf("local:1", "r1", "local:2", "r2"), entries.map { it.songId })
            assertEquals(listOf(0, 1, 2, 3), entries.map { it.position })
            assertEquals(listOf(localId1, remoteId1, localId2, remoteId2), entries.map { it.id })
            assertEquals(listOf(null, "new-s1", null, "new-s2"), entries.map { it.setVideoId })
        }

    @Test
    fun fullSync_preservesLocalTracksAcrossRepeatedSyncsWithoutDuplicatesAndWithAlignedMoveEdits() =
        runTest {
            val store = FakePlaylistSyncStore()
            store.putPlaylist("pl-1", browseId = "VLPL_FUSED", isEditable = true)
            store.putSong("local:top", isLocal = true)
            store.putSong("local:mid", isLocal = true)
            store.putSong("r1", isLocal = false)
            store.putSong("r2", isLocal = false)

            val localTopRowId = store.addEntry("pl-1", "local:top", position = 0, setVideoId = null)
            store.addEntry("pl-1", "r1", position = 1, setVideoId = "s1")
            val localMidRowId = store.addEntry("pl-1", "local:mid", position = 2, setVideoId = null)
            store.addEntry("pl-1", "r2", position = 3, setVideoId = "s2")

            // Sync 1: YouTube appends r3 at end -> reconcile promotes r3 above r1/r2.
            val progress1 = mutableListOf<Pair<Int, Int>>()
            val outcome1 =
                applyRemotePlaylistSyncInTx(
                    dao = store.dao,
                    playlistId = "pl-1",
                    browseId = "VLPL_FUSED",
                    remoteSongs = listOf(remoteSong("r1", "s1"), remoteSong("r2", "s2"), remoteSong("r3", "s3")),
                    authoritative = false,
                    account = "acc-1",
                    onProgress = { done, total -> progress1 += done to total },
                )

            assertTrue(outcome1.applied)
            assertTrue(outcome1.enqueuedMoves)
            assertEquals(0, store.clearPlaylistCalls)
            assertEquals(1, store.clearRemoteEntriesCalls)
            assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), progress1)

            val after1 = store.entriesFor("pl-1")
            assertEquals(listOf("local:top", "r3", "r1", "local:mid", "r2"), after1.map { it.songId })
            assertEquals(listOf(0, 1, 2, 3, 4), after1.map { it.position })
            // Original local PlaylistSongMap primary keys must be preserved in-place.
            assertEquals(localTopRowId, after1.first { it.songId == "local:top" }.id)
            assertEquals(localMidRowId, after1.first { it.songId == "local:mid" }.id)

            // Verify MOVE edit targets the exact newly inserted remote entry IDs (never shifted by local:top).
            assertEquals(1, store.enqueuedEdits.size)
            val moveEdit = store.enqueuedEdits.single()
            assertEquals(MOVE, moveEdit.kind)
            assertEquals("PL_FUSED", moveEdit.remoteId)
            assertEquals("r3", moveEdit.videoId)
            assertEquals("s3", moveEdit.setId)
            assertEquals(after1.first { it.songId == "r3" }.id, moveEdit.entryId)
            assertEquals(after1.first { it.songId == "r1" }.id, moveEdit.afterId)
            assertEquals("s1", moveEdit.afterSetId)

            // Sync 2: YouTube removes r1 -> local:mid falls back to r3; no duplicates.
            val outcome2 =
                applyRemotePlaylistSyncInTx(
                    dao = store.dao,
                    playlistId = "pl-1",
                    browseId = "VLPL_FUSED",
                    remoteSongs = listOf(remoteSong("r3", "s3"), remoteSong("r2", "s2")),
                    authoritative = false,
                    account = "acc-1",
                )
            assertTrue(outcome2.applied)
            val after2 = store.entriesFor("pl-1")
            assertEquals(listOf("local:top", "r3", "local:mid", "r2"), after2.map { it.songId })
            assertEquals(listOf(0, 1, 2, 3), after2.map { it.position })
            assertEquals(localTopRowId, after2.first { it.songId == "local:top" }.id)
            assertEquals(localMidRowId, after2.first { it.songId == "local:mid" }.id)

            // Sync 3: Repeated sync with identical remote state is idempotent (zero duplicates).
            val outcome3 =
                applyRemotePlaylistSyncInTx(
                    dao = store.dao,
                    playlistId = "pl-1",
                    browseId = "VLPL_FUSED",
                    remoteSongs = listOf(remoteSong("r3", "s3"), remoteSong("r2", "s2")),
                    authoritative = false,
                    account = "acc-1",
                )
            assertTrue(outcome3.applied)
            val after3 = store.entriesFor("pl-1")
            assertEquals(listOf("local:top", "r3", "local:mid", "r2"), after3.map { it.songId })
            assertEquals(listOf(0, 1, 2, 3), after3.map { it.position })
            assertEquals(localTopRowId, after3.first { it.songId == "local:top" }.id)
            assertEquals(localMidRowId, after3.first { it.songId == "local:mid" }.id)
        }

    @Test
    fun antiWipeGuard_countsOnlyRemoteTracksSoLocalMajorityPlaylistStillSyncsWhileTrueRemoteTruncationBlocks() =
        runTest {
            // Case 1: 12 local songs + 2 remote songs -> YTM returns 3 remote songs (must NOT trigger anti-wipe).
            val localHeavyStore = FakePlaylistSyncStore()
            localHeavyStore.putPlaylist("pl-local-heavy", browseId = "PL_LH", isEditable = true)
            repeat(12) { idx ->
                val id = "local:$idx"
                localHeavyStore.putSong(id, isLocal = true)
                localHeavyStore.addEntry("pl-local-heavy", id, position = idx, setVideoId = null)
            }
            localHeavyStore.putSong("r1", isLocal = false)
            localHeavyStore.putSong("r2", isLocal = false)
            localHeavyStore.addEntry("pl-local-heavy", "r1", position = 12, setVideoId = "s1")
            localHeavyStore.addEntry("pl-local-heavy", "r2", position = 13, setVideoId = "s2")

            val localHeavyOutcome =
                applyRemotePlaylistSyncInTx(
                    dao = localHeavyStore.dao,
                    playlistId = "pl-local-heavy",
                    browseId = "PL_LH",
                    remoteSongs = listOf(remoteSong("r1", "s1"), remoteSong("r2", "s2"), remoteSong("r3", "s3")),
                    authoritative = false,
                    account = null,
                )
            assertTrue("Majority-local playlist must not trigger remote truncation anti-wipe", localHeavyOutcome.applied)
            assertEquals(15, localHeavyStore.entriesFor("pl-local-heavy").size)
            assertEquals(12, localHeavyStore.entriesFor("pl-local-heavy").count { it.songId.startsWith("local:") })

            // Case 2: 12 remote songs + 2 local songs -> YTM returns only 1 remote song (must trigger anti-wipe).
            val truncatedStore = FakePlaylistSyncStore()
            truncatedStore.putPlaylist("pl-trunc", browseId = "PL_TR", isEditable = true)
            repeat(12) { idx ->
                val id = "r$idx"
                truncatedStore.putSong(id, isLocal = false)
                truncatedStore.addEntry("pl-trunc", id, position = idx, setVideoId = "s$idx")
            }
            truncatedStore.putSong("local:a", isLocal = true)
            truncatedStore.putSong("local:b", isLocal = true)
            truncatedStore.addEntry("pl-trunc", "local:a", position = 12, setVideoId = null)
            truncatedStore.addEntry("pl-trunc", "local:b", position = 13, setVideoId = null)

            var blockedArgs: Pair<Int, Int>? = null
            val truncatedOutcome =
                applyRemotePlaylistSyncInTx(
                    dao = truncatedStore.dao,
                    playlistId = "pl-trunc",
                    browseId = "PL_TR",
                    remoteSongs = listOf(remoteSong("r0", "s0")),
                    authoritative = false,
                    account = null,
                    onAntiWipeBlocked = { localRemote, remote -> blockedArgs = localRemote to remote },
                )
            assertFalse("Suspicious remote truncation (12 -> 1) must be blocked", truncatedOutcome.applied)
            assertEquals(12 to 1, blockedArgs)
            assertEquals(14, truncatedStore.entriesFor("pl-trunc").size)
        }

    @Test
    fun emptyRemoteClear_preservesAndCompactsDeviceLocalEntries() =
        runTest {
            val store = FakePlaylistSyncStore()
            store.putPlaylist("pl-empty", browseId = "PL_EMPTY", isEditable = true)
            store.putSong("r1", isLocal = false)
            store.putSong("local:1", isLocal = true)
            store.putSong("r2", isLocal = false)
            store.putSong("local:2", isLocal = true)

            store.addEntry("pl-empty", "r1", position = 0, setVideoId = "s1")
            val local1Id = store.addEntry("pl-empty", "local:1", position = 1, setVideoId = null)
            store.addEntry("pl-empty", "r2", position = 2, setVideoId = "s2")
            val local2Id = store.addEntry("pl-empty", "local:2", position = 3, setVideoId = null)

            clearRemotePlaylistOnEmptyInTx(dao = store.dao, playlistId = "pl-empty")

            assertEquals(0, store.clearPlaylistCalls)
            assertEquals(1, store.clearRemoteEntriesCalls)
            val remaining = store.entriesFor("pl-empty")
            assertEquals(listOf("local:1", "local:2"), remaining.map { it.songId })
            assertEquals(listOf(0, 1), remaining.map { it.position })
            assertEquals(listOf(local1Id, local2Id), remaining.map { it.id })
        }

    @Test
    fun fullSync_defensivelyAvoidsDuplicatesIfRemoteSongIdCollidesWithLocalSongId() =
        runTest {
            val store = FakePlaylistSyncStore()
            store.putPlaylist("pl-col", browseId = "PL_COL", isEditable = true)
            store.putSong("shared-id", isLocal = true)
            store.putSong("r1", isLocal = false)

            val localRowId = store.addEntry("pl-col", "shared-id", position = 0, setVideoId = null)
            store.addEntry("pl-col", "r1", position = 1, setVideoId = "s1")

            val outcome =
                applyRemotePlaylistSyncInTx(
                    dao = store.dao,
                    playlistId = "pl-col",
                    browseId = "PL_COL",
                    remoteSongs = listOf(remoteSong("shared-id", "s-col"), remoteSong("r1", "s1"), remoteSong("r2", "s2")),
                    authoritative = false,
                    account = null,
                )

            assertTrue(outcome.applied)
            val entries = store.entriesFor("pl-col")
            assertEquals(1, entries.count { it.songId == "shared-id" })
            assertEquals(localRowId, entries.first { it.songId == "shared-id" }.id)
            assertEquals(listOf("shared-id", "r2", "r1"), entries.map { it.songId })
        }

    // --- Concurrency & Guard tests ---

    @Test
    fun concurrencyModel_playlistSyncMutexSerializesSyncsWhileRemoteFetchNeverHoldsDbWriteSemaphore() =
        runTest {
            val playlistSyncMutex = Mutex()
            val dbWriteSemaphore = Semaphore(2)
            val activePlaylistSyncs = AtomicInteger(0)
            val maxConcurrentPlaylistSyncs = AtomicInteger(0)

            val fetchStarted = CompletableDeferred<Unit>()
            val releaseFetch = CompletableDeferred<Unit>()

            val firstSync =
                async {
                    playlistSyncMutex.withLock {
                        val concurrent = activePlaylistSyncs.incrementAndGet()
                        maxConcurrentPlaylistSyncs.accumulateAndGet(concurrent, ::maxOf)
                        try {
                            // Network fetch runs OUTSIDE dbWriteSemaphore.
                            fetchStarted.complete(Unit)
                            releaseFetch.await()
                            // DB write acquires semaphore AFTER network fetch (lock order: playlistSyncMutex -> dbWriteSemaphore).
                            dbWriteSemaphore.withPermit {
                                // Room transaction critical section
                            }
                        } finally {
                            activePlaylistSyncs.decrementAndGet()
                        }
                    }
                }

            val overlappingSync =
                async {
                    fetchStarted.await()
                    playlistSyncMutex.withLock {
                        val concurrent = activePlaylistSyncs.incrementAndGet()
                        maxConcurrentPlaylistSyncs.accumulateAndGet(concurrent, ::maxOf)
                        try {
                            dbWriteSemaphore.withPermit {
                                // Room transaction critical section
                            }
                        } finally {
                            activePlaylistSyncs.decrementAndGet()
                        }
                    }
                }

            fetchStarted.await()
            // While firstSync is suspended on a slow 30s remote fetch, ALL dbWriteSemaphore permits must remain free!
            assertEquals(2, dbWriteSemaphore.availablePermits)
            val writerJob =
                launch {
                    dbWriteSemaphore.withPermit {
                        dbWriteSemaphore.withPermit {
                            assertEquals(0, dbWriteSemaphore.availablePermits)
                        }
                    }
                }
            writerJob.join()
            assertEquals(2, dbWriteSemaphore.availablePermits)

            releaseFetch.complete(Unit)
            firstSync.await()
            overlappingSync.await()

            assertEquals(
                "playlistSyncMutex must strictly serialize overlapping playlist sync operations",
                1,
                maxConcurrentPlaylistSyncs.get(),
            )
            assertEquals(2, dbWriteSemaphore.availablePermits)
        }

    @Test
    fun guard_syncAutoSyncPlaylistsUsesPlaylistSyncMutexAndKeepsNetworkFetchOutsideDbWriteSemaphore() {
        val syncUtils = locate("moe/rukamori/archivetune/utils/SyncUtils.kt").readText()

        val autoSyncStart = syncUtils.indexOf("suspend fun syncAutoSyncPlaylists(")
        val syncNowStart = syncUtils.indexOf("suspend fun syncPlaylistNow(", startIndex = autoSyncStart)
        assertTrue("syncAutoSyncPlaylists not found", autoSyncStart >= 0 && syncNowStart > autoSyncStart)
        val autoSyncBody = syncUtils.substring(autoSyncStart, syncNowStart)

        assertTrue(
            "syncAutoSyncPlaylists must acquire playlistSyncMutex.withLock",
            autoSyncBody.contains("playlistSyncMutex.withLock"),
        )
        assertFalse(
            "syncAutoSyncPlaylists must NOT wrap syncPlaylist in dbWriteSemaphore.withPermit",
            autoSyncBody.contains("dbWriteSemaphore.withPermit"),
        )
        assertTrue(
            "syncAutoSyncPlaylists must always rethrow CancellationException",
            autoSyncBody.contains("if (e is CancellationException) throw e"),
        )

        val syncPlaylistStart = syncUtils.indexOf("private suspend fun syncPlaylist(")
        val mergedItemStart = syncUtils.indexOf("internal sealed interface MergedPlaylistItem", startIndex = syncPlaylistStart)
        assertTrue("syncPlaylist not found", syncPlaylistStart >= 0 && mergedItemStart > syncPlaylistStart)
        val syncPlaylistBody = syncUtils.substring(syncPlaylistStart, mergedItemStart)

        assertFalse(
            "syncPlaylist must NEVER call clearPlaylist() (which wipes device-local songs)",
            syncPlaylistBody.contains("clearPlaylist("),
        )
        val fetchIdx = syncPlaylistBody.indexOf("YouTube.playlist(")
        val firstSemaphoreIdx = syncPlaylistBody.indexOf("dbWriteSemaphore.withPermit")
        assertTrue("syncPlaylist must perform YouTube.playlist() fetch", fetchIdx >= 0)
        assertTrue(
            "syncPlaylist must acquire dbWriteSemaphore.withPermit only AFTER the YouTube.playlist() network fetch",
            firstSemaphoreIdx > fetchIdx,
        )

        val daoSource = locate("moe/rukamori/archivetune/db/DatabaseDao.kt").readText()
        val clearRemoteIdx = daoSource.indexOf("fun clearRemotePlaylistEntries(")
        assertTrue("DatabaseDao.clearRemotePlaylistEntries not found", clearRemoteIdx >= 0)
        val clearRemoteBlock = daoSource.substring((clearRemoteIdx - 320).coerceAtLeast(0), clearRemoteIdx)
        assertTrue(
            "DatabaseDao.clearRemotePlaylistEntries must exclude isLocal = 1 songs in SQL",
            clearRemoteBlock.contains("isLocal = 1"),
        )
    }

    private fun locate(relativePath: String): File =
        listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
        ).firstOrNull { it.isFile } ?: error("Could not locate $relativePath")

    /**
     * In-memory [DatabaseDao] proxy simulating `playlist_song_map`, `song` (`isLocal` flag),
     * `playlist`, and `playlist_edit` tables for deterministic JVM testing of playlist sync transactions.
     */
    private class FakePlaylistSyncStore {
        private val playlistsById = linkedMapOf<String, PlaylistEntity>()
        private val songsById = linkedMapOf<String, SongEntity>()
        private val entries = mutableListOf<PlaylistSongMap>()
        val enqueuedEdits = mutableListOf<PlaylistEdit>()
        private var nextEntryId = 100
        private var nextEditId = 1L
        var clearPlaylistCalls: Int = 0
        var clearRemoteEntriesCalls: Int = 0

        fun putPlaylist(id: String, browseId: String?, isEditable: Boolean) {
            playlistsById[id] = PlaylistEntity(id = id, name = "Playlist $id", browseId = browseId, isEditable = isEditable)
        }

        fun putSong(id: String, isLocal: Boolean) {
            songsById[id] = SongEntity(id = id, title = "Song $id", isLocal = isLocal)
        }

        fun addEntry(playlistId: String, songId: String, position: Int, setVideoId: String?): Int {
            val id = nextEntryId++
            entries += PlaylistSongMap(id = id, playlistId = playlistId, songId = songId, position = position, setVideoId = setVideoId)
            return id
        }

        fun entriesFor(playlistId: String): List<PlaylistSongMap> =
            entries.filter { it.playlistId == playlistId }.sortedWith(compareBy({ it.position }, { it.id }))

        val dao: DatabaseDao =
            Proxy.newProxyInstance(
                DatabaseDao::class.java.classLoader,
                arrayOf(DatabaseDao::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "getPlaylistById" -> {
                        val id = args[0] as String
                        playlistsById[id]?.let { entity ->
                            Playlist(playlist = entity, songCount = entriesFor(id).size, songThumbnails = emptyList())
                        }
                    }

                    "playlistEntries" -> {
                        val id = args[0] as String
                        entriesFor(id)
                    }

                    "playlistLocalSongIds" -> {
                        val playlistId = args[0] as String
                        entries
                            .asSequence()
                            .filter { it.playlistId == playlistId }
                            .map { it.songId }
                            .filter { songsById[it]?.isLocal == true }
                            .distinct()
                            .toList()
                    }

                    "clearPlaylist" -> {
                        clearPlaylistCalls += 1
                        val playlistId = args[0] as String
                        entries.removeAll { it.playlistId == playlistId }
                        Unit
                    }

                    "clearRemotePlaylistEntries" -> {
                        clearRemoteEntriesCalls += 1
                        val playlistId = args[0] as String
                        entries.removeAll { it.playlistId == playlistId && songsById[it.songId]?.isLocal != true }
                        Unit
                    }

                    "getSongByIdBlocking" -> {
                        val songId = args[0] as String
                        songsById[songId]?.let { Song(song = it, artists = emptyList()) }
                    }

                    "insert" -> {
                        val first = args[0]
                        if (first is MediaMetadata) {
                            if (songsById[first.id]?.isLocal != true) {
                                songsById[first.id] = SongEntity(id = first.id, title = first.title, duration = first.duration, isLocal = false)
                            }
                            Unit
                        } else {
                            throw UnsupportedOperationException("Unexpected insert(${first?.javaClass?.name})")
                        }
                    }

                    "update" -> {
                        when {
                            args.size == 1 && args[0] is PlaylistSongMap -> {
                                val updated = args[0] as PlaylistSongMap
                                val idx = entries.indexOfFirst { it.id == updated.id }
                                require(idx >= 0) { "PlaylistSongMap id=${updated.id} not found for update" }
                                entries[idx] = updated
                                Unit
                            }

                            args.size == 2 && args[0] is Song && args[1] is MediaMetadata -> {
                                val existing = args[0] as Song
                                val meta = args[1] as MediaMetadata
                                if (!existing.song.isLocal) {
                                    songsById[existing.id] = existing.song.copy(title = meta.title, duration = meta.duration)
                                }
                                Unit
                            }

                            else -> throw UnsupportedOperationException("Unexpected update(${args.map { it?.javaClass?.simpleName }})")
                        }
                    }

                    "insertPlaylistEntry" -> {
                        val map = args[0] as PlaylistSongMap
                        val id = nextEntryId++
                        entries += map.copy(id = id)
                        id.toLong()
                    }

                    "enqueuePlaylistEdit" -> {
                        val edit = args[0] as PlaylistEdit
                        val id = nextEditId++
                        enqueuedEdits += edit.copy(id = id)
                        id
                    }

                    else -> throw UnsupportedOperationException("Unexpected DatabaseDao call: ${method.name}")
                }
            } as DatabaseDao
    }
}
