/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import app.vibra.spotify.db.SpotifyPlaylistLink
import app.vibra.spotify.db.SpotifyRemoteState
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.pages.AlbumPage
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyPaging
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylist
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistOwner
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistTrack
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistTracksRef
import moe.rukamori.archivetune.spotify.models.SpotifySavedTrack
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifySyncIntegrityTest {
    private fun buildTrack(idx: Int, idPrefix: String = "sp_tr_"): SpotifyTrack =
        SpotifyTrack(
            id = "$idPrefix$idx",
            name = "Track Number $idx",
            artists = listOf(SpotifySimpleArtist(id = "art_$idx", name = "Artist $idx")),
            durationMs = 200_000,
        )

    private fun buildMetadata(track: SpotifyTrack, localId: String = "yt_${track.id}"): MediaMetadata =
        MediaMetadata(
            id = localId,
            title = track.name,
            artists = track.artists.map { MediaMetadata.Artist(id = null, name = it.name) },
            duration = track.durationMs / 1000,
        )

    private fun directResolver(idOverride: (SpotifyTrack) -> String = { "yt_${it.id}" }): SpotifyExternalResolver =
        object : SpotifyExternalResolver {
            override suspend fun resolveTrack(track: SpotifyTrack): MediaMetadata = buildMetadata(track, idOverride(track))
            override suspend fun resolveAlbum(album: SpotifyAlbum): AlbumPage? = null
            override suspend fun resolveArtist(artist: SpotifyArtist): ArtistEntity? = null
        }

    @Test
    fun `retroactive fusion respects syncPlaylists preference and isolates accounts`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val ytm = PlaylistEntity(id = "ytm_pl", name = "Gym", browseId = "VL_GYM", isEditable = true)
            val otherAccPl = PlaylistEntity(id = "sp_acc_a_pl", name = "Gym", isLocal = false, isEditable = false)
            store.insertPlaylist(ytm)
            store.insertPlaylist(otherAccPl)

            val sharedIds = (0 until 5).map { "yt_sp_tr_$it" }
            sharedIds.forEachIndexed { i, sid ->
                store.songs[sid] = SongEntity(id = sid, title = "Track Number $i", duration = 200)
                store.insertPlaylistEntry(PlaylistSongMap(playlistId = ytm.id, songId = sid, position = i))
                store.insertPlaylistEntry(PlaylistSongMap(playlistId = otherAccPl.id, songId = sid, position = i))
            }
            store.saveSpotifyImport(SpotifyImportMap("acc_a", "playlist", "sp_remote_a", otherAccPl.id, 1L))
            store.saveSpotifyImport(
                SpotifyImportMap("acc_a", "playlist_snapshot", otherAccPl.id, playlistSnapshot(sharedIds), 1L),
            )

            val engine =
                SpotifySyncEngine(
                    store = store,
                    transport = BaseFakeSpotifyTransport(),
                    externalResolver = directResolver(),
                    now = { 10_000L },
                    drainerSearchPacingMs = 0L,
                )

            // Account B with syncPlaylists = false must never run retroactive cleanup or touch account A's playlist.
            val outcomeDisabled =
                engine.runSync(
                    accountId = "acc_b",
                    cursors = SpotifySyncCursors(retroactiveFusionDone = false, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                    options = SpotifySyncOptions(syncPlaylists = false, includeTopTracks = false),
                )
            assertTrue(outcomeDisabled.complete)
            assertFalse(outcomeDisabled.updatedCursors.retroactiveFusionDone)
            assertNotNull(store.getPlaylistById(otherAccPl.id))
            assertEquals(5, store.playlistSongIds(ytm.id).size)

            // Even with syncPlaylists = true, account B must never delete account A's imported playlist.
            val outcomeEnabled =
                engine.runSync(
                    accountId = "acc_b",
                    cursors = SpotifySyncCursors(retroactiveFusionDone = false, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                    options = SpotifySyncOptions(syncPlaylists = true, includeTopTracks = false),
                )
            assertTrue(outcomeEnabled.complete)
            assertNotNull("Account A's playlist must survive account B's sync", store.getPlaylistById(otherAccPl.id))
            assertEquals(5, store.playlistSongIds(ytm.id).size)
        }

    @Test
    fun `5-track Spotify playlist sharing songs with 100-track local playlist never auto-fuses or queues 95 pushes`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val archive = PlaylistEntity(id = "local_archive", name = "Archive", isLocal = true, isEditable = true)
            store.insertPlaylist(archive)
            (0 until 100).forEach { i ->
                val sid = "yt_sp_tr_$i"
                store.songs[sid] = SongEntity(id = sid, title = "Track Number $i", duration = 200)
                store.insertPlaylistEntry(PlaylistSongMap(playlistId = archive.id, songId = sid, position = i))
            }

            val top5Tracks = (0 until 5).map { i -> SpotifyPlaylistTrack(track = buildTrack(i), uid = "u$i") }
            val spTop5 =
                SpotifyPlaylist(
                    id = "sp_top5",
                    name = "Top 5",
                    owner = SpotifyPlaylistOwner(id = "acc_1"),
                    tracks = SpotifyPlaylistTracksRef(total = 5),
                    snapshotId = "snap_top5",
                )
            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
                        Result.success(
                            SpotifyPaging(
                                items = if (offset == 0) listOf(spTop5) else emptyList(),
                                total = 1,
                                rawCount = if (offset == 0) 1 else 0,
                            ),
                        )

                    override suspend fun playlistTracks(
                        playlistId: String,
                        limit: Int,
                        offset: Int,
                    ): Result<SpotifyPaging<SpotifyPlaylistTrack>> =
                        Result.success(
                            SpotifyPaging(
                                items = if (offset == 0) top5Tracks else emptyList(),
                                total = 5,
                                rawCount = if (offset == 0) 5 else 0,
                            ),
                        )
                }

            val engine =
                SpotifySyncEngine(
                    store = store,
                    transport = transport,
                    externalResolver = directResolver(),
                    now = { 20_000L },
                    drainerSearchPacingMs = 0L,
                )

            val outcome =
                engine.runSync(
                    accountId = "acc_1",
                    cursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                    options = SpotifySyncOptions(bilateralEnabled = true, includeTopTracks = false),
                )

            assertTrue(outcome.complete)
            assertEquals("Both playlists must stay separate", 2, store.playlists.size)
            assertEquals("Archive", store.getPlaylistById(archive.id)!!.playlist.name)
            assertTrue("Local archive must stay local", store.getPlaylistById(archive.id)!!.playlist.isLocal)
            assertTrue("Zero outbound Spotify pushes must be enqueued", store.playlistOutbox.isEmpty())
        }

    @Test
    fun `disappearing remote playlist preserves user-owned or edited copy and removes only untouched import`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val userOwned = PlaylistEntity(id = "pl_user_owned", name = "My Edited Mix", isLocal = false, isEditable = true)
            val untouched = PlaylistEntity(id = "pl_untouched", name = "Spotify Only", isLocal = false, isEditable = false)
            val survivor = PlaylistEntity(id = "pl_survivor", name = "Still On Spotify", isLocal = false, isEditable = true)
            store.insertPlaylist(userOwned)
            store.insertPlaylist(untouched)
            store.insertPlaylist(survivor)

            listOf("yt_sp_tr_0", "yt_sp_tr_1").forEachIndexed { idx, sid ->
                store.songs[sid] = SongEntity(id = sid, title = "Track Number $idx", duration = 200)
                store.insertPlaylistEntry(PlaylistSongMap(playlistId = userOwned.id, songId = sid, position = idx))
                store.insertPlaylistEntry(PlaylistSongMap(playlistId = untouched.id, songId = sid, position = idx))
                store.insertPlaylistEntry(PlaylistSongMap(playlistId = survivor.id, songId = sid, position = idx))
            }
            // Extra local track added to userOwned + explicit user-owned snapshot marker
            store.songs["yt_local_extra"] = SongEntity(id = "yt_local_extra", title = "Local Bonus", duration = 180)
            store.insertPlaylistEntry(PlaylistSongMap(playlistId = userOwned.id, songId = "yt_local_extra", position = 2))

            store.upsertPlaylistLink(
                SpotifyPlaylistLink("acc_1", "sp_gone_edited", userOwned.id, "acc_1", true, "s1", 2, lastSeenSyncId = 1L),
            )
            store.upsertPlaylistLink(
                SpotifyPlaylistLink("acc_1", "sp_gone_untouched", untouched.id, "acc_1", false, "s2", 2, lastSeenSyncId = 1L),
            )
            store.upsertPlaylistLink(
                SpotifyPlaylistLink("acc_1", "sp_survivor", survivor.id, "acc_1", true, "s3", 2, lastSeenSyncId = 1L),
            )
            store.saveSpotifyImport(SpotifyImportMap("acc_1", "playlist", "sp_gone_edited", userOwned.id, 1L))
            store.saveSpotifyImport(SpotifyImportMap("acc_1", "playlist_snapshot", userOwned.id, "user-owned", 1L))
            store.saveSpotifyImport(SpotifyImportMap("acc_1", "playlist", "sp_gone_untouched", untouched.id, 1L))
            store.saveSpotifyImport(
                SpotifyImportMap("acc_1", "playlist_snapshot", untouched.id, playlistSnapshot(listOf("yt_sp_tr_0", "yt_sp_tr_1")), 1L),
            )

            val spSurvivor =
                SpotifyPlaylist(
                    id = "sp_survivor",
                    name = "Still On Spotify",
                    owner = SpotifyPlaylistOwner(id = "acc_1"),
                    tracks = SpotifyPlaylistTracksRef(total = 2),
                    snapshotId = "s3",
                )
            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
                        Result.success(
                            SpotifyPaging(
                                items = if (offset == 0) listOf(spSurvivor) else emptyList(),
                                total = 1,
                                rawCount = if (offset == 0) 1 else 0,
                            ),
                        )
                }

            val engine =
                SpotifySyncEngine(
                    store = store,
                    transport = transport,
                    externalResolver = directResolver(),
                    now = { 30_000L },
                    drainerSearchPacingMs = 0L,
                )
            val outcome =
                engine.runSync(
                    accountId = "acc_1",
                    cursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                    options = SpotifySyncOptions(includeTopTracks = false),
                )

            assertTrue(outcome.complete)
            assertNull("Link to disappeared edited playlist should be removed", store.playlistLinkBySpotifyId("acc_1", "sp_gone_edited"))
            val preserved = store.getPlaylistById(userOwned.id)
            assertNotNull("User-edited playlist must NEVER be deleted on remote disappearance", preserved)
            assertTrue("Preserved playlist should revert to local editable", preserved!!.playlist.isLocal && preserved.playlist.isEditable)
            assertEquals(3, store.playlistSongIds(userOwned.id).size)
            assertNull("Untouched Spotify-only import can still be cleaned up", store.getPlaylistById(untouched.id))
        }

    @Test
    fun `mid-sweep liked songs shift suspends destructive unlikes and restarts cleanly`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val likedList = (0..100).map { i -> SpotifySavedTrack(addedAt = "2026-01-01T00:00:00Z", track = buildTrack(i)) }.toMutableList()
            // Pre-seed previous sync state for all 101 liked tracks.
            likedList.forEachIndexed { i, saved ->
                val localId = "yt_${saved.track.id}"
                store.songs[localId] = SongEntity(id = localId, title = saved.track.name, duration = 200, liked = true)
                store.upsertRemoteState(
                    SpotifyRemoteState(
                        accountId = "acc_1",
                        kind = SpotifyRemoteState.KIND_LIKED_TRACK,
                        parentId = "",
                        remoteKey = saved.track.id,
                        remoteId = saved.track.id,
                        localId = localId,
                        position = i,
                        lastSeenSyncId = 1L,
                        updatedAt = 1L,
                    ),
                )
            }

            var mutateAfterPage0 = true
            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun likedSongs(limit: Int, offset: Int): Result<SpotifyPaging<SpotifySavedTrack>> {
                        val slice = likedList.drop(offset).take(limit)
                        val totalNow = likedList.size
                        if (offset == 0 && mutateAfterPage0) {
                            mutateAfterPage0 = false
                            // Simulate user unliking track 0 between page 0 and page 1 -> total drops 101->100,
                            // so track 50 shifts to index 49 and disappears from offset=50!
                            likedList.removeAt(0)
                        }
                        return Result.success(
                            SpotifyPaging(items = slice, total = totalNow, limit = limit, offset = offset, rawCount = slice.size),
                        )
                    }
                }

            var clock = 40_000L
            val engine =
                SpotifySyncEngine(
                    store = store,
                    transport = transport,
                    externalResolver = directResolver(),
                    now = {
                        clock += 1_000L
                        clock
                    },
                    drainerSearchPacingMs = 0L,
                )

            val run1 =
                engine.runSync(
                    accountId = "acc_1",
                    cursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                    options = SpotifySyncOptions(syncPlaylists = false, includeTopTracks = false),
                )

            assertFalse("Unstable sweep must not finalize removals", run1.complete)
            assertTrue("Unstable sweep should schedule continuation from offset 0", run1.needsContinuation)
            assertEquals(0, run1.updatedCursors.likedResumeOffset)
            assertTrue("Track 50 must NEVER be mistakenly unliked due to pagination shift", store.songs["yt_sp_tr_50"]!!.liked)

            // Run 2 on the now-stable 100-item list cleanly unlikes ONLY track 0 and keeps track 50 liked!
            val run2 =
                engine.runSync(
                    accountId = "acc_1",
                    cursors = run1.updatedCursors,
                    options = SpotifySyncOptions(syncPlaylists = false, includeTopTracks = false),
                )
            assertTrue(run2.complete)
            assertFalse("Track 0 was genuinely unliked and should now be removed", store.songs["yt_sp_tr_0"]!!.liked)
            assertTrue("Track 50 must remain liked", store.songs["yt_sp_tr_50"]!!.liked)
        }

    @Test
    fun `equal-total head shift during multi-page liked songs sweep aborts stale unlike via head verification`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val likedList = (0..100).map { i -> SpotifySavedTrack(addedAt = "2026-01-01T00:00:00Z", track = buildTrack(i)) }.toMutableList()
            likedList.forEachIndexed { i, saved ->
                val localId = "yt_${saved.track.id}"
                store.songs[localId] = SongEntity(id = localId, title = saved.track.name, duration = 200, liked = true)
                store.upsertRemoteState(
                    SpotifyRemoteState(
                        accountId = "acc_1",
                        kind = SpotifyRemoteState.KIND_LIKED_TRACK,
                        parentId = "",
                        remoteKey = saved.track.id,
                        remoteId = saved.track.id,
                        localId = localId,
                        position = i,
                        lastSeenSyncId = 1L,
                        updatedAt = 1L,
                    ),
                )
            }

            var shiftHeadOnce = true
            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun likedSongs(limit: Int, offset: Int): Result<SpotifyPaging<SpotifySavedTrack>> {
                        val slice = likedList.drop(offset).take(limit)
                        val totalNow = likedList.size
                        if (offset == 0 && shiftHeadOnce) {
                            shiftHeadOnce = false
                            // Unlike index 0 and like a brand-new track at the end -> total stays 101,
                            // but track 50 shifts to index 49 and is skipped at offset=50!
                            likedList.removeAt(0)
                            likedList.add(SpotifySavedTrack(addedAt = "2026-01-02T00:00:00Z", track = buildTrack(999)))
                        }
                        return Result.success(
                            SpotifyPaging(items = slice, total = totalNow, limit = limit, offset = offset, rawCount = slice.size),
                        )
                    }
                }

            val engine =
                SpotifySyncEngine(
                    store = store,
                    transport = transport,
                    externalResolver = directResolver(),
                    now = { 45_000L },
                    drainerSearchPacingMs = 0L,
                )

            val run1 =
                engine.runSync(
                    accountId = "acc_1",
                    cursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                    options = SpotifySyncOptions(syncPlaylists = false, includeTopTracks = false),
                )
            assertFalse("Head digest change must prevent shifted stale unlike", run1.complete)
            assertTrue(run1.needsContinuation)
            assertTrue("Track 50 must remain liked", store.songs["yt_sp_tr_50"]!!.liked)
        }

    @Test
    fun `removing one of two Spotify editions mapped to same local song keeps song liked until last edition is removed`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val sharedLocalId = "yt_shared_song"
            store.songs[sharedLocalId] = SongEntity(id = sharedLocalId, title = "Track Number 0", duration = 200, liked = true)
            store.upsertRemoteState(
                SpotifyRemoteState("acc_1", SpotifyRemoteState.KIND_LIKED_TRACK, "", "sp_ed_1", "sp_ed_1", sharedLocalId, 0, null, 1L, 1L),
            )
            store.upsertRemoteState(
                SpotifyRemoteState("acc_1", SpotifyRemoteState.KIND_LIKED_TRACK, "", "sp_ed_2", "sp_ed_2", sharedLocalId, 1, null, 1L, 1L),
            )

            var remoteEditions = listOf(SpotifySavedTrack(addedAt = "2026-01-01T00:00:00Z", track = buildTrack(0, idPrefix = "sp_ed_").copy(id = "sp_ed_1")))
            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun likedSongs(limit: Int, offset: Int): Result<SpotifyPaging<SpotifySavedTrack>> {
                        val slice = remoteEditions.drop(offset).take(limit)
                        return Result.success(
                            SpotifyPaging(items = slice, total = remoteEditions.size, limit = limit, offset = offset, rawCount = slice.size),
                        )
                    }
                }

            var clock = 50_000L
            val engine =
                SpotifySyncEngine(
                    store = store,
                    transport = transport,
                    externalResolver = directResolver { sharedLocalId },
                    now = {
                        clock += 1_000L
                        clock
                    },
                    drainerSearchPacingMs = 0L,
                )

            // Sync 1: sp_ed_2 removed, sp_ed_1 still present -> song MUST stay liked!
            val r1 =
                engine.runSync(
                    accountId = "acc_1",
                    cursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                    options = SpotifySyncOptions(syncPlaylists = false, includeTopTracks = false, forceFullSweep = true),
                )
            assertTrue(r1.complete)
            assertTrue("Song must remain liked while sp_ed_1 is still active", store.songs[sharedLocalId]!!.liked)
            assertEquals(1, store.remoteStatesInScope("acc_1", SpotifyRemoteState.KIND_LIKED_TRACK, "").size)

            // Sync 2: sp_ed_1 also removed -> now the last edition is gone so song IS unliked!
            remoteEditions = emptyList()
            val r2 =
                engine.runSync(
                    accountId = "acc_1",
                    cursors = r1.updatedCursors,
                    options = SpotifySyncOptions(syncPlaylists = false, includeTopTracks = false, forceFullSweep = true),
                )
            assertTrue(r2.complete)
            assertFalse("Song should be unliked once the last Spotify edition is removed", store.songs[sharedLocalId]!!.liked)
        }

    @Test
    fun `user-created playlist linked without spotify import row stays user-owned when remote copy disappears`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val createdLocal = PlaylistEntity(id = "pl_created_locally", name = "My Local Mix", isLocal = true, isEditable = true)
            val survivor = PlaylistEntity(id = "pl_other", name = "Other", isLocal = false, isEditable = true)
            store.insertPlaylist(createdLocal)
            store.insertPlaylist(survivor)
            store.songs["yt_sp_tr_0"] = SongEntity(id = "yt_sp_tr_0", title = "Track Number 0", duration = 200)
            store.insertPlaylistEntry(PlaylistSongMap(playlistId = createdLocal.id, songId = "yt_sp_tr_0", position = 0))
            store.insertPlaylistEntry(PlaylistSongMap(playlistId = survivor.id, songId = "yt_sp_tr_0", position = 0))
            // Bound via outbound create/manual link: has SpotifyPlaylistLink, NO spotify_import rows!
            store.upsertPlaylistLink(
                SpotifyPlaylistLink("acc_1", "sp_created_1", createdLocal.id, "acc_1", true, "snap_old", 1, lastSeenSyncId = 1L),
            )
            store.upsertPlaylistLink(
                SpotifyPlaylistLink("acc_1", "sp_other", survivor.id, "acc_1", true, "snap_o", 1, lastSeenSyncId = 1L),
            )

            val spCreated =
                SpotifyPlaylist(
                    id = "sp_created_1",
                    name = "My Local Mix",
                    owner = SpotifyPlaylistOwner(id = "acc_1"),
                    tracks = SpotifyPlaylistTracksRef(total = 1),
                    snapshotId = "snap_v2",
                )
            val spOther =
                SpotifyPlaylist(
                    id = "sp_other",
                    name = "Other",
                    owner = SpotifyPlaylistOwner(id = "acc_1"),
                    tracks = SpotifyPlaylistTracksRef(total = 1),
                    snapshotId = "snap_o",
                )
            var remoteLists = listOf(spCreated, spOther)
            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
                        Result.success(
                            SpotifyPaging(
                                items = if (offset == 0) remoteLists else emptyList(),
                                total = remoteLists.size,
                                rawCount = if (offset == 0) remoteLists.size else 0,
                            ),
                        )

                    override suspend fun playlistTracks(
                        playlistId: String,
                        limit: Int,
                        offset: Int,
                    ): Result<SpotifyPaging<SpotifyPlaylistTrack>> =
                        Result.success(
                            SpotifyPaging(
                                items = if (offset == 0) listOf(SpotifyPlaylistTrack(track = buildTrack(0), uid = "u0")) else emptyList(),
                                total = 1,
                                rawCount = if (offset == 0) 1 else 0,
                            ),
                        )
                }

            var clock = 60_000L
            val engine =
                SpotifySyncEngine(
                    store = store,
                    transport = transport,
                    externalResolver = directResolver(),
                    now = {
                        clock += 1_000L
                        clock
                    },
                    drainerSearchPacingMs = 0L,
                )

            // Sync 1 pulls matching tracks into the user-created playlist -> must remain marked user-owned!
            val r1 =
                engine.runSync(
                    accountId = "acc_1",
                    cursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                    options = SpotifySyncOptions(includeTopTracks = false),
                )
            assertTrue(r1.complete)
            assertEquals("user-owned", store.spotifyImportValueForAccount("acc_1", "playlist_snapshot", createdLocal.id))

            // Sync 2: remote copy disappears -> user-created local playlist MUST survive!
            remoteLists = listOf(spOther)
            val r2 =
                engine.runSync(
                    accountId = "acc_1",
                    cursors = r1.updatedCursors,
                    options = SpotifySyncOptions(includeTopTracks = false),
                )
            assertTrue(r2.complete)
            assertNotNull("Locally created playlist must survive remote deletion", store.getPlaylistById(createdLocal.id))
        }

    @Test
    fun `truncated multi-page playlist list returning total=0 on page 1 never deletes unseen playlists`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val allPlaylists =
                (0 until 55).map { i ->
                    val pl = PlaylistEntity(id = "pl_$i", name = "PL $i", isLocal = false, isEditable = false)
                    store.insertPlaylist(pl)
                    store.upsertPlaylistLink(
                        SpotifyPlaylistLink("acc_1", "sp_pl_$i", pl.id, "acc_1", false, "s_$i", 0, lastSeenSyncId = 1L),
                    )
                    store.saveSpotifyImport(SpotifyImportMap("acc_1", "playlist", "sp_pl_$i", pl.id, 1L))
                    store.saveSpotifyImport(SpotifyImportMap("acc_1", "playlist_snapshot", pl.id, playlistSnapshot(emptyList()), 1L))
                    SpotifyPlaylist(
                        id = "sp_pl_$i",
                        name = "PL $i",
                        owner = SpotifyPlaylistOwner(id = "acc_1"),
                        tracks = SpotifyPlaylistTracksRef(total = 0),
                        snapshotId = "s_$i",
                    )
                }

            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
                        if (offset == 0) {
                            Result.success(SpotifyPaging(items = allPlaylists.take(50), total = 55, limit = limit, offset = 0, rawCount = 50))
                        } else {
                            // Truncated page 1 reporting total=0!
                            Result.success(SpotifyPaging(items = emptyList(), total = 0, limit = limit, offset = offset, rawCount = 0))
                        }
                }

            val engine =
                SpotifySyncEngine(
                    store = store,
                    transport = transport,
                    externalResolver = directResolver(),
                    now = { 70_000L },
                    drainerSearchPacingMs = 0L,
                )

            engine.runSync(
                accountId = "acc_1",
                cursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                options = SpotifySyncOptions(includeTopTracks = false),
            )
            assertEquals("All 55 playlists must survive a truncated page 1", 55, store.playlists.size)
        }
}
