/*
 * Vibra (2026) — deterministic regression tests for GitHub issue #12 (PL/VLPL sync dedup):
 * 1. `preferredPlaylistCopy` prioritizes bookmarked and auto-sync copies over unbookmarked copies
 *    with more cached tracks, preventing followed playlists from being deleted.
 * 2. `mergePlaylistEntityMetadata` preserves local metadata (`bookmarkedAt`, `isAutoSync`, custom
 *    cover, custom order, sort preference, visibility, timestamps) and canonicalizes `browseId`.
 * 3. `planDuplicateTrackMerge` merges tracks without creating duplicates, enriches unbound entries
 *    with `setVideoId`, preserves distinct `setVideoId` repeats, and guarantees contiguous `0..N-1`
 *    positions.
 * 4. `mergeDuplicatePlaylistGroupInTx` merges tracks, tags, and Spotify links atomically, deletes
 *    duplicates BEFORE canonicalizing `survivor.browseId` (satisfying `UNIQUE(playlist.browseId)`),
 *    leaves local playlists (`browseId == null`) untouched, and skips protected groups.
 * 5. Guard test ensures `SyncUtils.cleanupDuplicatePlaylists` keeps all invariants intact.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.library

import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.db.DatabaseDao
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.db.entities.PlaylistTagMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.time.LocalDateTime

class SyncDuplicatePlaylistMergeTest {
    @Test
    fun preferredPlaylistCopy_prefersBookmarkedAndAutoSyncOverHigherSongCount() {
        val t1 = LocalDateTime.of(2026, 12, 20, 10, 0)
        val t2 = LocalDateTime.of(2026, 12, 21, 10, 0)

        // Core issue #12 scenario: VL copy is bookmarked but empty, PL copy has 100 tracks but is unbookmarked.
        val vlBookmarkedEmpty =
            playlist(
                id = "LP_VL_BOOKMARKED",
                browseId = "VLPL_ABC",
                songCount = 0,
                bookmarkedAt = t1,
                lastUpdateTime = t1,
            )
        val plUnbookmarkedFull =
            playlist(
                id = "LP_PL_FULL",
                browseId = "PL_ABC",
                songCount = 100,
                bookmarkedAt = null,
                lastUpdateTime = t2,
            )
        assertEquals("LP_VL_BOOKMARKED", preferredPlaylistCopy(plUnbookmarkedFull, vlBookmarkedEmpty).id)
        assertEquals("LP_VL_BOOKMARKED", preferredPlaylistCopy(vlBookmarkedEmpty, plUnbookmarkedFull).id)

        // Both bookmarked: auto-sync copy wins even when it has fewer tracks.
        val autoSyncCopy =
            playlist(
                id = "LP_AUTOSYNC",
                browseId = "VLPL_ABC",
                songCount = 0,
                bookmarkedAt = t1,
                isAutoSync = true,
            )
        val nonAutoSyncCopy =
            playlist(
                id = "LP_MANUAL",
                browseId = "PL_ABC",
                songCount = 50,
                bookmarkedAt = t2,
                isAutoSync = false,
            )
        assertEquals("LP_AUTOSYNC", preferredPlaylistCopy(nonAutoSyncCopy, autoSyncCopy).id)
        assertEquals("LP_AUTOSYNC", preferredPlaylistCopy(autoSyncCopy, nonAutoSyncCopy).id)
    }

    @Test
    fun preferredPlaylistCopy_tieBreaksBySongCountPinnedDatesEditableCanonicalAndId() {
        val t1 = LocalDateTime.of(2026, 12, 20, 10, 0)
        val t2 = LocalDateTime.of(2026, 12, 21, 10, 0)

        val moreSongs = playlist(id = "LP_B", browseId = "VLPL_1", songCount = 20, bookmarkedAt = t1)
        val fewerSongs = playlist(id = "LP_A", browseId = "PL_1", songCount = 5, bookmarkedAt = t2)
        assertEquals("LP_B", preferredPlaylistCopy(fewerSongs, moreSongs).id)

        // Equal bookmark/autoSync/songCount -> pinned copy wins.
        val pinned = playlist(id = "LP_Z", browseId = "VLPL_1", songCount = 10, bookmarkedAt = t1, lastUpdateTime = t1)
        val unpinned = playlist(id = "LP_A", browseId = "PL_1", songCount = 10, bookmarkedAt = t1, lastUpdateTime = t2)
        assertEquals("LP_Z", preferredPlaylistCopy(unpinned, pinned, pinnedIds = setOf("LP_Z")).id)

        // Equal everything except canonical browseId -> canonical PL wins over VLPL.
        val canonical = playlist(id = "LP_Z", browseId = "PL_1", songCount = 10, bookmarkedAt = t1, lastUpdateTime = t1, createdAt = t1)
        val legacyVl = playlist(id = "LP_A", browseId = "VLPL_1", songCount = 10, bookmarkedAt = t1, lastUpdateTime = t1, createdAt = t1)
        assertEquals("LP_Z", preferredPlaylistCopy(legacyVl, canonical).id)
    }

    @Test
    fun mergePlaylistEntityMetadata_preservesLocalMetadataCustomCoverAndCanonicalBrowseId() {
        val older = LocalDateTime.of(2026, 1, 10, 9, 0)
        val newer = LocalDateTime.of(2026, 12, 24, 18, 30)

        val survivor =
            PlaylistEntity(
                id = "LP_SURVIVOR",
                name = "Road Trip",
                browseId = "VLPL_ROAD",
                createdAt = newer,
                lastUpdateTime = older,
                isEditable = false,
                bookmarkedAt = older,
                remoteSongCount = null,
                playEndpointParams = null,
                thumbnailUrl = "https://yt.example/default.jpg",
                shuffleEndpointParams = "shuf-survivor",
                radioEndpointParams = null,
                customOrder = null,
                isLocal = false,
                isAutoSync = false,
                songSortType = null,
                songSortDescending = null,
                isHidden = true,
            )
        val duplicate =
            PlaylistEntity(
                id = "LP_DUP",
                name = "Road Trip Old",
                browseId = "PL_ROAD",
                createdAt = older,
                lastUpdateTime = newer,
                isEditable = true, // Stale default must NOT make a non-editable survivor editable.
                bookmarkedAt = newer,
                remoteSongCount = 100,
                playEndpointParams = "play-dup",
                thumbnailUrl = "content://media/external/images/custom_cover",
                shuffleEndpointParams = "shuf-dup",
                radioEndpointParams = "radio-dup",
                customOrder = 3,
                isLocal = false,
                isAutoSync = true,
                songSortType = "NAME",
                songSortDescending = true,
                isHidden = false,
            )

        val merged = mergePlaylistEntityMetadata(survivor, listOf(duplicate), canonicalBrowseId = "PL_ROAD")

        assertEquals("LP_SURVIVOR", merged.id)
        assertEquals("PL_ROAD", merged.browseId)
        assertEquals("Road Trip", merged.name)
        assertEquals(older, merged.createdAt)
        assertEquals(newer, merged.lastUpdateTime)
        assertEquals(newer, merged.bookmarkedAt)
        assertFalse("Must preserve survivor editability instead of blindly OR-ing", merged.isEditable)
        assertTrue(merged.isAutoSync)
        assertFalse("Visible duplicate prevents merged playlist from staying hidden", merged.isHidden)
        assertEquals(100, merged.remoteSongCount)
        assertEquals("content://media/external/images/custom_cover", merged.thumbnailUrl)
        assertEquals(3, merged.customOrder)
        assertEquals("NAME", merged.songSortType)
        assertEquals(true, merged.songSortDescending)
        assertEquals("play-dup", merged.playEndpointParams)
        assertEquals("shuf-survivor", merged.shuffleEndpointParams)
        assertEquals("radio-dup", merged.radioEndpointParams)
    }

    @Test
    fun mergePlaylistEntityMetadata_keepsUnbookmarkedWhenNoCopyIsBookmarked() {
        val t = LocalDateTime.of(2026, 12, 20, 10, 0)
        val survivor = PlaylistEntity(id = "LP_1", name = "Old", browseId = "PL_1", bookmarkedAt = null, createdAt = t, lastUpdateTime = t)
        val dup = PlaylistEntity(id = "LP_2", name = "Old", browseId = "VLPL_1", bookmarkedAt = null, createdAt = t, lastUpdateTime = t)

        val merged = mergePlaylistEntityMetadata(survivor, listOf(dup), canonicalBrowseId = "PL_1")
        assertNull(merged.bookmarkedAt)
        assertEquals("PL_1", merged.browseId)
    }

    @Test
    fun planDuplicateTrackMerge_mergesDeduplicatesEnrichesSetIdsAndGuaranteesContiguousPositions() {
        // 1. Empty survivor receives all duplicate tracks in order at positions 0..2.
        val emptyPlan =
            planDuplicateTrackMerge(
                survivorId = "LP_S",
                survivorEntries = emptyList(),
                duplicateEntriesList =
                    listOf(
                        listOf(
                            PlaylistSongMap(id = 10, playlistId = "LP_D", songId = "s1", position = 0, setVideoId = "set1"),
                            PlaylistSongMap(id = 11, playlistId = "LP_D", songId = "s2", position = 1, setVideoId = "set2"),
                            PlaylistSongMap(id = 12, playlistId = "LP_D", songId = "s3", position = 2, setVideoId = null),
                        ),
                    ),
            )
        assertTrue(emptyPlan.entriesToUpdate.isEmpty())
        assertEquals(listOf("s1", "s2", "s3"), emptyPlan.entriesToInsert.map { it.songId })
        assertEquals(listOf(0, 1, 2), emptyPlan.entriesToInsert.map { it.position })
        assertEquals(listOf("set1", "set2", null), emptyPlan.entriesToInsert.map { it.setVideoId })

        // 2. Non-empty survivor with a position gap (0, 5) + unbound entry + duplicate with overlap & distinct setVideoId repeat.
        val survivorEntries =
            listOf(
                PlaylistSongMap(id = 1, playlistId = "LP_S", songId = "s1", position = 0, setVideoId = "set1"),
                PlaylistSongMap(id = 2, playlistId = "LP_S", songId = "s2", position = 5, setVideoId = null),
            )
        val dupEntries =
            listOf(
                // Exact setVideoId duplicate -> skipped.
                PlaylistSongMap(id = 20, playlistId = "LP_D", songId = "s1", position = 0, setVideoId = "set1"),
                // Enriches unbound s2 entry on survivor instead of duplicating.
                PlaylistSongMap(id = 21, playlistId = "LP_D", songId = "s2", position = 1, setVideoId = "set2"),
                // Legitimate second occurrence of s1 with distinct setVideoId -> appended.
                PlaylistSongMap(id = 22, playlistId = "LP_D", songId = "s1", position = 2, setVideoId = "set1_reprise"),
                // Unbound duplicate of already-present s2 -> skipped.
                PlaylistSongMap(id = 23, playlistId = "LP_D", songId = "s2", position = 3, setVideoId = null),
                // Brand new track without setVideoId -> appended.
                PlaylistSongMap(id = 24, playlistId = "LP_D", songId = "s3", position = 4, setVideoId = null),
            )

        val plan = planDuplicateTrackMerge("LP_S", survivorEntries, listOf(dupEntries))
        assertEquals(
            listOf(PlaylistSongMap(id = 2, playlistId = "LP_S", songId = "s2", position = 1, setVideoId = "set2")),
            plan.entriesToUpdate,
        )
        assertEquals(listOf("s1", "s3"), plan.entriesToInsert.map { it.songId })
        assertEquals(listOf(2, 3), plan.entriesToInsert.map { it.position })
        assertEquals(listOf("set1_reprise", null), plan.entriesToInsert.map { it.setVideoId })

        // 3. Multi-duplicate merge on empty survivor: unbound track from dup1 is enriched by bound track from dup2 without duplicating.
        val multiDupPlan =
            planDuplicateTrackMerge(
                survivorId = "LP_S",
                survivorEntries = emptyList(),
                duplicateEntriesList =
                    listOf(
                        listOf(PlaylistSongMap(id = 30, playlistId = "LP_D1", songId = "s1", position = 0, setVideoId = null)),
                        listOf(PlaylistSongMap(id = 31, playlistId = "LP_D2", songId = "s1", position = 0, setVideoId = "set1_resolved")),
                    ),
            )
        assertTrue(multiDupPlan.entriesToUpdate.isEmpty())
        assertEquals(1, multiDupPlan.entriesToInsert.size)
        assertEquals("s1", multiDupPlan.entriesToInsert.single().songId)
        assertEquals(0, multiDupPlan.entriesToInsert.single().position)
        assertEquals("set1_resolved", multiDupPlan.entriesToInsert.single().setVideoId)
    }

    @Test
    fun mergeDuplicatePlaylistGroupInTx_preservesBookmarkedVlCopyMergesTracksTagsSpotifyLinksWithoutUniqueViolation() =
        runTest {
            val store = FakeDuplicateMergeStore()
            val t1 = LocalDateTime.of(2026, 12, 20, 10, 0)
            val t2 = LocalDateTime.of(2026, 12, 21, 10, 0)

            // VL copy is bookmarked & auto-sync but empty.
            store.putPlaylist(
                PlaylistEntity(
                    id = "LP_VL",
                    name = "Followed Mix",
                    browseId = "VLPL_123",
                    bookmarkedAt = t2,
                    isAutoSync = true,
                    isEditable = false,
                    createdAt = t2,
                    lastUpdateTime = t2,
                ),
            )
            // PL copy is unbookmarked (has canonical browseId!) with 100 tracks and user tags.
            store.putPlaylist(
                PlaylistEntity(
                    id = "LP_PL",
                    name = "Followed Mix",
                    browseId = "PL_123",
                    bookmarkedAt = null,
                    isAutoSync = false,
                    isEditable = false,
                    createdAt = t1,
                    lastUpdateTime = t1,
                    remoteSongCount = 100,
                ),
            )
            repeat(100) { idx ->
                store.addTrack(
                    PlaylistSongMap(
                        playlistId = "LP_PL",
                        songId = "song_$idx",
                        position = idx,
                        setVideoId = "set_$idx",
                    ),
                )
            }
            store.addTag(PlaylistTagMap(playlistId = "LP_PL", tagId = "TAG_WORKOUT"))
            store.addTag(PlaylistTagMap(playlistId = "LP_VL", tagId = "TAG_FAV"))
            store.spotifyImportLinks["LP_PL"] = "sp_pl_1"
            store.spotifySnapshots += "LP_PL"

            // Local playlist without browseId must never be touched.
            store.putPlaylist(
                PlaylistEntity(
                    id = "LP_LOCAL",
                    name = "My Local Mix",
                    browseId = null,
                    bookmarkedAt = t1,
                    isLocal = true,
                ),
            )
            store.addTrack(PlaylistSongMap(playlistId = "LP_LOCAL", songId = "local_song", position = 0))

            val remappedSpotifyLinks = mutableListOf<Pair<String, String>>()
            val remapped =
                mergeDuplicatePlaylistGroupInTx(
                    dao = store.dao,
                    normalizedBrowseId = "PL_123",
                    remapSpotifyLinks = { from, to -> remappedSpotifyLinks += from to to },
                )

            // Survivor is LP_VL (bookmarked + autoSync), remapped LP_PL -> LP_VL, browseId canonicalized to PL_123.
            assertEquals(mapOf("LP_PL" to "LP_VL"), remapped)
            assertNull(store.playlist("LP_PL"))
            val survivor = store.playlist("LP_VL")
            assertNotNull(survivor)
            assertEquals("PL_123", survivor!!.browseId)
            assertEquals(t2, survivor.bookmarkedAt)
            assertTrue(survivor.isAutoSync)
            assertEquals(t1, survivor.createdAt)
            assertEquals(100, survivor.remoteSongCount)

            // All 100 tracks migrated contiguously 0..99, zero left on deleted duplicate.
            val survivorTracks = store.entriesFor("LP_VL")
            assertEquals(100, survivorTracks.size)
            assertEquals((0 until 100).toList(), survivorTracks.map { it.position })
            assertEquals("song_0", survivorTracks.first().songId)
            assertEquals("song_99", survivorTracks.last().songId)
            assertTrue(store.entriesFor("LP_PL").isEmpty())

            // Tags merged without duplicates and cleaned up on deleted duplicate.
            assertEquals(setOf("TAG_FAV", "TAG_WORKOUT"), store.tagsFor("LP_VL"))
            assertTrue(store.tagsFor("LP_PL").isEmpty())

            // Spotify links & import provenance remapped, stale snapshot cleared.
            assertEquals(listOf("LP_PL" to "LP_VL"), remappedSpotifyLinks)
            assertEquals("sp_pl_1", store.spotifyImportLinks["LP_VL"])
            assertFalse("LP_PL" in store.spotifyImportLinks)
            assertFalse("LP_PL" in store.spotifySnapshots)

            // Local playlist completely untouched.
            assertNotNull(store.playlist("LP_LOCAL"))
            assertEquals(listOf("local_song"), store.entriesFor("LP_LOCAL").map { it.songId })
        }

    @Test
    fun mergeDuplicatePlaylistGroupInTx_handlesThreeCopiesAndSkipsProtectedGroup() =
        runTest {
            val store = FakeDuplicateMergeStore()
            val t1 = LocalDateTime.of(2026, 12, 20, 10, 0)
            store.putPlaylist(PlaylistEntity(id = "LP_1", name = "Mix", browseId = "VLPL_TRI", bookmarkedAt = t1))
            store.putPlaylist(PlaylistEntity(id = "LP_2", name = "Mix", browseId = "PL_TRI", bookmarkedAt = null))
            store.putPlaylist(PlaylistEntity(id = "LP_3", name = "Mix", browseId = " VLPL_TRI ", bookmarkedAt = null, isAutoSync = true))
            store.addTrack(PlaylistSongMap(playlistId = "LP_1", songId = "s1", position = 0, setVideoId = "set1"))
            store.addTrack(PlaylistSongMap(playlistId = "LP_2", songId = "s2", position = 0, setVideoId = "set2"))
            store.addTrack(PlaylistSongMap(playlistId = "LP_3", songId = "s3", position = 0, setVideoId = "set3"))

            // 1. When protected by LibraryActions (e.g., pending edit/follow/contents), nothing changes.
            val skipped =
                mergeDuplicatePlaylistGroupInTx(
                    dao = store.dao,
                    normalizedBrowseId = "PL_TRI",
                    isProtected = { true },
                )
            assertTrue(skipped.isEmpty())
            assertEquals(3, store.playlistCount())

            // 2. When unprotected, all 3 merge cleanly into LP_1 (bookmarked) inheriting s2, s3 and isAutoSync.
            val merged =
                mergeDuplicatePlaylistGroupInTx(
                    dao = store.dao,
                    normalizedBrowseId = "PL_TRI",
                    isProtected = { false },
                )
            assertEquals(mapOf("LP_2" to "LP_1", "LP_3" to "LP_1"), merged)
            assertEquals(1, store.playlistCount())
            val survivor = store.playlist("LP_1")!!
            assertEquals("PL_TRI", survivor.browseId)
            assertTrue(survivor.isAutoSync)
            assertEquals(listOf("s1", "s3", "s2"), store.entriesFor("LP_1").map { it.songId })
            assertEquals(listOf(0, 1, 2), store.entriesFor("LP_1").map { it.position })
        }

    @Test
    fun guard_syncUtilsCleanupDuplicatePlaylistsUsesAtomicMergeProtectionAndPinRemap() {
        val syncUtils = locate("moe/rukamori/archivetune/utils/SyncUtils.kt").readText()
        val cleanupStart = syncUtils.indexOf("suspend fun cleanupDuplicatePlaylists()")
        assertTrue("cleanupDuplicatePlaylists must exist in SyncUtils.kt", cleanupStart >= 0)
        val cleanupEnd = syncUtils.indexOf("private fun canonicalPlaylistCopies", startIndex = cleanupStart)
        assertTrue("canonicalPlaylistCopies must follow cleanupDuplicatePlaylists", cleanupEnd > cleanupStart)
        val cleanupBody = syncUtils.substring(cleanupStart, cleanupEnd)

        assertFalse(
            "cleanupDuplicatePlaylists must not filter out unbookmarked duplicates via playlistsByNameAsc()",
            cleanupBody.contains("playlistsByNameAsc()"),
        )
        assertTrue(
            "cleanupDuplicatePlaylists must query all remote-backed playlists via playlistsWithBrowseId()",
            cleanupBody.contains("database.playlistsWithBrowseId()"),
        )
        assertTrue(
            "cleanupDuplicatePlaylists must serialize with duplicateCleanupMutex (never playlistSyncMutex)",
            cleanupBody.contains("duplicateCleanupMutex.withLock") && !cleanupBody.contains("playlistSyncMutex.withLock"),
        )
        assertTrue(
            "cleanupDuplicatePlaylists must guard against LibraryActions edits, mutations, LOCAL_CONTENTS, and Spotify outbox",
            cleanupBody.contains("libraryActions.protectsPlaylist(") &&
                cleanupBody.contains("libraryActions.protects(") &&
                cleanupBody.contains("libraryActions.hasPendingPlaylistContents(") &&
                cleanupBody.contains("hasProtectedPlaylistOutbox("),
        )
        assertTrue(
            "cleanupDuplicatePlaylists must delegate DB merge to mergeDuplicatePlaylistGroupInTx",
            cleanupBody.contains("mergeDuplicatePlaylistGroupInTx("),
        )
        assertTrue(
            "cleanupDuplicatePlaylists must remap ProfilePinnedShelfKey and PinnedPlaylistsKey after commit",
            cleanupBody.contains("ProfilePinnedShelfKey") &&
                cleanupBody.contains("PinnedPlaylistsKey") &&
                cleanupBody.contains("remapPinnedShelfPlaylistIds(") &&
                cleanupBody.contains("remapPinnedPlaylistIds("),
        )
    }

    private fun playlist(
        id: String,
        browseId: String?,
        songCount: Int,
        bookmarkedAt: LocalDateTime? = null,
        isAutoSync: Boolean = false,
        lastUpdateTime: LocalDateTime? = null,
        createdAt: LocalDateTime? = null,
        isEditable: Boolean = false,
    ): Playlist =
        Playlist(
            playlist =
                PlaylistEntity(
                    id = id,
                    name = "Playlist $id",
                    browseId = browseId,
                    bookmarkedAt = bookmarkedAt,
                    isAutoSync = isAutoSync,
                    lastUpdateTime = lastUpdateTime,
                    createdAt = createdAt,
                    isEditable = isEditable,
                ),
            songCount = songCount,
            songThumbnails = emptyList(),
        )

    private fun locate(relativePath: String): File =
        listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
        ).firstOrNull { it.isFile } ?: error("Could not locate $relativePath")

    /**
     * In-memory [DatabaseDao] proxy that enforces Room's `UNIQUE(playlist.browseId)` constraint and
     * `ON DELETE CASCADE` on `playlist_song_map` so transaction operation ordering is verified.
     */
    private class FakeDuplicateMergeStore {
        private val playlistsById = linkedMapOf<String, PlaylistEntity>()
        private val entries = mutableListOf<PlaylistSongMap>()
        private val tagMaps = mutableListOf<PlaylistTagMap>()
        val spotifyImportLinks = linkedMapOf<String, String>()
        val spotifySnapshots = linkedSetOf<String>()
        private var nextEntryId = 1

        fun putPlaylist(entity: PlaylistEntity) {
            enforceUniqueBrowseId(entity)
            playlistsById[entity.id] = entity
        }

        fun addTrack(map: PlaylistSongMap) {
            entries += map.copy(id = if (map.id > 0) map.id else nextEntryId++)
        }

        fun addTag(map: PlaylistTagMap) {
            if (tagMaps.none { it.playlistId == map.playlistId && it.tagId == map.tagId }) {
                tagMaps += map
            }
        }

        fun playlist(id: String): PlaylistEntity? = playlistsById[id]

        fun playlistCount(): Int = playlistsById.size

        fun entriesFor(playlistId: String): List<PlaylistSongMap> =
            entries.filter { it.playlistId == playlistId }.sortedWith(compareBy({ it.position }, { it.id }))

        fun tagsFor(playlistId: String): Set<String> =
            tagMaps.filter { it.playlistId == playlistId }.mapTo(LinkedHashSet()) { it.tagId }

        private fun enforceUniqueBrowseId(entity: PlaylistEntity) {
            val bid = entity.browseId ?: return
            val conflict = playlistsById.values.firstOrNull { it.id != entity.id && it.browseId == bid }
            if (conflict != null) {
                throw IllegalStateException("UNIQUE constraint failed: playlist.browseId ($bid already held by ${conflict.id})")
            }
        }

        val dao: DatabaseDao =
            Proxy.newProxyInstance(
                DatabaseDao::class.java.classLoader,
                arrayOf(DatabaseDao::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "playlistsByNormalizedBrowseId" -> {
                        val normalized = args[0] as String
                        playlistsById.values
                            .filter { entity ->
                                val raw = entity.browseId?.trim()
                                raw == normalized || raw == "VL$normalized"
                            }
                            .map { entity ->
                                Playlist(
                                    playlist = entity,
                                    songCount = entriesFor(entity.id).size,
                                    songThumbnails = emptyList(),
                                )
                            }
                    }

                    "playlistEntries" -> entriesFor(args[0] as String)

                    "insertPlaylistEntry" -> {
                        val map = args[0] as PlaylistSongMap
                        val assignedId = nextEntryId++
                        entries += map.copy(id = assignedId)
                        assignedId.toLong()
                    }

                    "playlistTagMaps" -> {
                        val playlistId = args[0] as String
                        tagMaps.filter { it.playlistId == playlistId }
                    }

                    "insertAllPlaylistTagMaps" -> {
                        @Suppress("UNCHECKED_CAST")
                        val maps = args[0] as List<PlaylistTagMap>
                        maps.forEach(::addTag)
                        Unit
                    }

                    "removeAllPlaylistTags" -> {
                        val playlistId = args[0] as String
                        tagMaps.removeAll { it.playlistId == playlistId }
                        Unit
                    }

                    "remapSpotifyPlaylistImportLocalId" -> {
                        val fromId = args[0] as String
                        val toId = args[1] as String
                        val source = spotifyImportLinks.remove(fromId)
                        if (source != null) spotifyImportLinks[toId] = source
                        Unit
                    }

                    "deleteSpotifyImportBySource" -> {
                        val kind = args[0] as String
                        val sourceId = args[1] as String
                        if (kind == "playlist_snapshot") spotifySnapshots.remove(sourceId)
                        Unit
                    }

                    "update" -> {
                        when (val entity = args[0]) {
                            is PlaylistEntity -> {
                                putPlaylist(entity)
                                Unit
                            }

                            is PlaylistSongMap -> {
                                val idx = entries.indexOfFirst { it.id == entity.id }
                                require(idx >= 0) { "Entry ${entity.id} not found for update" }
                                entries[idx] = entity
                                Unit
                            }

                            else -> throw UnsupportedOperationException("Unexpected update(${entity?.javaClass?.name})")
                        }
                    }

                    "delete" -> {
                        when (val entity = args[0]) {
                            is PlaylistEntity -> {
                                playlistsById.remove(entity.id)
                                // Simulate ForeignKey ON DELETE CASCADE on playlist_song_map.
                                entries.removeAll { it.playlistId == entity.id }
                                Unit
                            }

                            else -> throw UnsupportedOperationException("Unexpected delete(${entity?.javaClass?.name})")
                        }
                    }

                    else -> throw UnsupportedOperationException("Unexpected DatabaseDao call: ${method.name}")
                }
            } as DatabaseDao
    }
}
