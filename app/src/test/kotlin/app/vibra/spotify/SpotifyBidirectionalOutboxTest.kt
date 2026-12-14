/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import app.vibra.spotify.db.SpotifyLibraryOutbox
import app.vibra.spotify.db.SpotifyMatchCache
import app.vibra.spotify.db.SpotifyPlaylistLink
import app.vibra.spotify.db.SpotifyPlaylistOutbox
import app.vibra.spotify.db.SpotifyRemoteState
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.pages.AlbumPage
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyPaging
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylist
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistOwner
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistTrack
import moe.rukamori.archivetune.spotify.models.SpotifySearchResult
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class SpotifyBidirectionalOutboxTest {
    private val accountId = "acc_bi"

    @Test
    fun `offline queued mutations retry transient failures with backoff then drain strictly in FIFO order`() =
        runTest {
            val store = FakeSpotifySyncStore()
            var nowMs = 10_000_000L

            store.insertPlaylist(PlaylistEntity(id = "loc_pl_1", name = "Offline Mix", isEditable = true))
            store.songs["yt_s1"] = SongEntity(id = "yt_s1", title = "Blinding Lights", duration = 200)
            store.songLookups["yt_s1"] =
                SpotifySyncStore.LocalSongLookup("yt_s1", "Blinding Lights", listOf("The Weeknd"), "After Hours", 200)
            store.upsertMatch(
                SpotifyMatchCache(
                    sourceKind = SpotifyMatchCache.KIND_TRACK,
                    sourceId = "sp_t1",
                    localId = "yt_s1",
                    confidence = 0.98,
                    updatedAt = nowMs,
                ),
            )

            // Enqueue offline: CREATE -> ADD -> RENAME + Like song
            store.insertPlaylistOutbox(
                SpotifyPlaylistOutbox(
                    accountId = accountId,
                    localPlaylistId = "loc_pl_1",
                    action = SpotifyPlaylistOutbox.ACTION_CREATE,
                    value = "Offline Mix",
                    revision = "rev_create",
                    createdAt = nowMs,
                ),
            )
            store.insertPlaylistOutbox(
                SpotifyPlaylistOutbox(
                    accountId = accountId,
                    localPlaylistId = "loc_pl_1",
                    action = SpotifyPlaylistOutbox.ACTION_ADD,
                    songId = "yt_s1",
                    revision = "rev_add",
                    createdAt = nowMs + 1,
                ),
            )
            store.insertPlaylistOutbox(
                SpotifyPlaylistOutbox(
                    accountId = accountId,
                    localPlaylistId = "loc_pl_1",
                    action = SpotifyPlaylistOutbox.ACTION_RENAME,
                    value = "Online Mix",
                    revision = "rev_rename",
                    createdAt = nowMs + 2,
                ),
            )
            store.upsertLibraryOutbox(
                SpotifyLibraryOutbox(
                    accountId = accountId,
                    kind = SpotifyRemoteState.KIND_LIKED_TRACK,
                    localId = "yt_s1",
                    remoteId = "sp_t1",
                    desired = true,
                    revision = "rev_like",
                    createdAt = nowMs,
                ),
            )

            val callOrder = mutableListOf<String>()
            var failCreateOnce = true
            var createdRemoteId: String? = null

            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun saveToLibrary(uris: List<String>): Result<Unit> {
                        callOrder += "SAVE_LIBRARY:${uris.joinToString(",")}"
                        return Result.success(Unit)
                    }

                    override suspend fun createPlaylist(name: String, description: String, isPublic: Boolean): Result<SpotifyPlaylist> {
                        if (failCreateOnce) {
                            failCreateOnce = false
                            return Result.failure(IOException("temporary offline reset"))
                        }
                        callOrder += "CREATE:$name"
                        createdRemoteId = "sp_created_1"
                        return Result.success(
                            SpotifyPlaylist(id = "sp_created_1", name = name, description = description, snapshotId = "snap_c1"),
                        )
                    }

                    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
                        Result.success(SpotifyPaging(items = emptyList(), total = 0, rawCount = 0))

                    override suspend fun addTracksToPlaylist(playlistId: String, trackUris: List<String>): Result<String?> {
                        callOrder += "ADD:$playlistId:${trackUris.joinToString(",")}"
                        return Result.success("snap_c2")
                    }

                    override suspend fun renamePlaylist(playlistId: String, newName: String): Result<Unit> {
                        callOrder += "RENAME:$playlistId:$newName"
                        return Result.success(Unit)
                    }
                }

            val drainer = SpotifyOutboxDrainer(store = store, transport = transport, now = { nowMs }, searchPacingMs = 0L)

            // Drain 1: Library like succeeds; CREATE hits transient IOException -> schedules retry backoff, ADD & RENAME wait in FIFO order!
            val d1 = drainer.drain(accountId)
            assertEquals(1, d1.completedLibrary)
            assertEquals(0, d1.completedPlaylist)
            assertEquals(3, d1.remainingPending)
            assertEquals(listOf("SAVE_LIBRARY:spotify:track:sp_t1"), callOrder)

            val createRow = store.playlistOutbox.first { it.action == SpotifyPlaylistOutbox.ACTION_CREATE }
            assertEquals(1, createRow.attemptCount)
            assertNotNull("Transient failure must schedule exponential retry", createRow.nextAttemptAt)
            assertFalse(createRow.blocked)

            // Drain 2 after backoff window: CREATE -> ADD -> RENAME all execute strictly in order!
            nowMs = createRow.nextAttemptAt!! + 1_000L
            val d2 = drainer.drain(accountId)
            assertEquals(3, d2.completedPlaylist)
            assertEquals(0, d2.remainingPending)
            assertEquals(0, d2.blockedCount)
            assertEquals(
                listOf(
                    "SAVE_LIBRARY:spotify:track:sp_t1",
                    "CREATE:Offline Mix",
                    "ADD:sp_created_1:spotify:track:sp_t1",
                    "RENAME:sp_created_1:Online Mix",
                ),
                callOrder,
            )
            val link = store.playlistLinkByLocalId(accountId, "loc_pl_1")
            assertNotNull(link)
            assertEquals(createdRemoteId, link!!.spotifyPlaylistId)
            assertEquals("snap_c2", link.snapshotId)
        }

    @Test
    fun `outbound reverse resolution blocks covers and never silently drops unmatched tracks`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val nowMs = 20_000_000L

            store.upsertPlaylistLink(
                SpotifyPlaylistLink(
                    accountId = accountId,
                    spotifyPlaylistId = "sp_pl_sync",
                    localPlaylistId = "loc_pl_sync",
                    ownerId = accountId,
                    writable = true,
                    snapshotId = "snap_1",
                ),
            )
            // Song 1 has no cached Spotify URI; Spotify search returns Karaoke cover + Original -> Original must win!
            store.songs["yt_orig"] = SongEntity(id = "yt_orig", title = "Starboy", duration = 230)
            store.songLookups["yt_orig"] =
                SpotifySyncStore.LocalSongLookup("yt_orig", "Starboy", listOf("The Weeknd", "Daft Punk"), "Starboy", 230)

            // Song 2 only has a Tribute cover on Spotify -> MUST be blocked, NEVER silently marked completed!
            store.songs["yt_cover_only"] = SongEntity(id = "yt_cover_only", title = "Rare Track", duration = 210)
            store.songLookups["yt_cover_only"] =
                SpotifySyncStore.LocalSongLookup("yt_cover_only", "Rare Track", listOf("Real Artist"), null, 210)

            val add1Id =
                store.insertPlaylistOutbox(
                    SpotifyPlaylistOutbox(
                        accountId = accountId,
                        localPlaylistId = "loc_pl_sync",
                        spotifyPlaylistId = "sp_pl_sync",
                        action = SpotifyPlaylistOutbox.ACTION_ADD,
                        songId = "yt_orig",
                        revision = "r1",
                        createdAt = nowMs,
                    ),
                )
            val add2Id =
                store.insertPlaylistOutbox(
                    SpotifyPlaylistOutbox(
                        accountId = accountId,
                        localPlaylistId = "loc_pl_sync",
                        spotifyPlaylistId = "sp_pl_sync",
                        action = SpotifyPlaylistOutbox.ACTION_ADD,
                        songId = "yt_cover_only",
                        revision = "r2",
                        createdAt = nowMs + 1,
                    ),
                )

            val pushedUris = mutableListOf<String>()
            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun search(query: String, types: List<String>, limit: Int, offset: Int): Result<SpotifySearchResult> {
                        val tracks =
                            if (query.contains("Starboy")) {
                                listOf(
                                    SpotifyTrack(
                                        id = "sp_karaoke",
                                        name = "Starboy (Karaoke Version)",
                                        artists = listOf(SpotifySimpleArtist(name = "Karaoke Stars")),
                                        durationMs = 230_000,
                                    ),
                                    SpotifyTrack(
                                        id = "sp_real_starboy",
                                        name = "Starboy",
                                        artists = listOf(SpotifySimpleArtist(name = "The Weeknd"), SpotifySimpleArtist(name = "Daft Punk")),
                                        durationMs = 230_000,
                                    ),
                                )
                            } else {
                                listOf(
                                    SpotifyTrack(
                                        id = "sp_tribute_only",
                                        name = "Rare Track (Tribute Version)",
                                        artists = listOf(SpotifySimpleArtist(name = "Tribute Band")),
                                        durationMs = 210_000,
                                    ),
                                )
                            }
                        return Result.success(SpotifySearchResult(tracks = SpotifyPaging(items = tracks, total = tracks.size)))
                    }

                    override suspend fun addTracksToPlaylist(playlistId: String, trackUris: List<String>): Result<String?> {
                        pushedUris += trackUris
                        return Result.success("snap_2")
                    }
                }

            val drainer = SpotifyOutboxDrainer(store = store, transport = transport, now = { nowMs }, searchPacingMs = 0L)
            val result = drainer.drain(accountId)

            assertEquals(listOf("spotify:track:sp_real_starboy"), pushedUris)
            assertEquals(1, result.completedPlaylist)
            assertEquals(1, result.blockedCount)
            assertNotNull("Matched song must be marked completed", store.playlistOutboxById(add1Id)!!.completedAt)
            val blockedRow = store.playlistOutboxById(add2Id)!!
            assertNull("Unmatched song must NOT be silently marked completed", blockedRow.completedAt)
            assertTrue("Unmatched song must be explicitly blocked", blockedRow.blocked)
            assertEquals("sp_real_starboy", store.matchByLocal(SpotifyMatchCache.KIND_TRACK, "yt_orig")?.sourceId)
        }

    @Test
    fun `pull never overwrites local playlist or advances snapshotId while outbox has pending mutations`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val nowMs = 30_000_000L

            // Local playlist has 2 songs (existing + newly added offline song pending in outbox).
            val localPl = PlaylistEntity(id = "loc_protected", name = "My Mix", isEditable = true)
            store.insertPlaylist(localPl)
            store.songs["yt_old"] = SongEntity(id = "yt_old", title = "Old Track", duration = 200)
            store.songs["yt_local_new"] = SongEntity(id = "yt_local_new", title = "New Local Track", duration = 180)
            store.insertPlaylistEntry(PlaylistSongMap(playlistId = localPl.id, songId = "yt_old", position = 0))
            store.insertPlaylistEntry(PlaylistSongMap(playlistId = localPl.id, songId = "yt_local_new", position = 1))
            store.upsertPlaylistLink(
                SpotifyPlaylistLink(
                    accountId = accountId,
                    spotifyPlaylistId = "sp_pl_prot",
                    localPlaylistId = localPl.id,
                    ownerId = accountId,
                    writable = true,
                    snapshotId = "snap_v1",
                    lastSyncedTrackCount = 1,
                ),
            )
            // Pending outbox mutation whose nextAttemptAt is in the future (backing off after transient error).
            store.insertPlaylistOutbox(
                SpotifyPlaylistOutbox(
                    accountId = accountId,
                    localPlaylistId = localPl.id,
                    spotifyPlaylistId = "sp_pl_prot",
                    action = SpotifyPlaylistOutbox.ACTION_ADD,
                    songId = "yt_local_new",
                    revision = "rev_pending",
                    createdAt = nowMs - 1_000L,
                    attemptCount = 1,
                    nextAttemptAt = nowMs + 60_000L,
                ),
            )

            val remotePlaylist =
                SpotifyPlaylist(
                    id = "sp_pl_prot",
                    name = "My Mix",
                    owner = SpotifyPlaylistOwner(id = accountId),
                    snapshotId = "snap_v2_remote_change",
                )
            val remoteTrack =
                SpotifyTrack(id = "sp_old", name = "Old Track", artists = listOf(SpotifySimpleArtist(name = "Artist")), durationMs = 200_000)

            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
                        Result.success(SpotifyPaging(items = if (offset == 0) listOf(remotePlaylist) else emptyList(), total = 1, rawCount = if (offset == 0) 1 else 0))

                    override suspend fun playlistTracks(playlistId: String, limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylistTrack>> =
                        Result.success(
                            SpotifyPaging(
                                items = if (offset == 0) listOf(SpotifyPlaylistTrack(track = remoteTrack, uid = "u_old")) else emptyList(),
                                total = 1,
                                rawCount = if (offset == 0) 1 else 0,
                            ),
                        )
                }
            val resolver =
                object : SpotifyExternalResolver {
                    override suspend fun resolveTrack(track: SpotifyTrack): MediaMetadata =
                        MediaMetadata(id = "yt_old", title = track.name, artists = emptyList(), duration = 200)

                    override suspend fun resolveAlbum(album: SpotifyAlbum): AlbumPage? = null
                    override suspend fun resolveArtist(artist: SpotifyArtist): ArtistEntity? = null
                }

            val engine = SpotifySyncEngine(store = store, transport = transport, externalResolver = resolver, now = { nowMs }, drainerSearchPacingMs = 0L)
            engine.runSync(
                accountId = accountId,
                cursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                options = SpotifySyncOptions(includeTopTracks = false),
            )

            // Local playlist MUST keep yt_local_new untouched!
            assertEquals(listOf("yt_old", "yt_local_new"), store.playlistSongIds(localPl.id))
            // snapshotId MUST stay snap_v1 (NOT snap_v2_remote_change) so remote changes aren't skipped after outbox finishes!
            assertEquals("snap_v1", store.playlistLinkBySpotifyId(accountId, "sp_pl_prot")!!.snapshotId)
        }

    @Test
    fun `stale snapshot 409 on REMOVE refreshes snapshot once and succeeds, while 403 marks playlist read-only without loops`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val nowMs = 40_000_000L

            // Playlist A: stale snapshot 409 recovery + 401 refresh mid-pagination of fetchRemoteSnapshot
            store.upsertPlaylistLink(
                SpotifyPlaylistLink(accountId, "sp_pl_a", "loc_pl_a", accountId, writable = true, snapshotId = "snap_stale"),
            )
            store.upsertMatch(SpotifyMatchCache(SpotifyMatchCache.KIND_TRACK, "sp_tr_rem", "yt_rem", 0.99, 0L, nowMs))
            val remId =
                store.insertPlaylistOutbox(
                    SpotifyPlaylistOutbox(
                        accountId = accountId,
                        localPlaylistId = "loc_pl_a",
                        spotifyPlaylistId = "sp_pl_a",
                        action = SpotifyPlaylistOutbox.ACTION_REMOVE,
                        songId = "yt_rem",
                        revision = "rev_rem",
                        createdAt = nowMs,
                    ),
                )

            // Playlist B: 403 Forbidden (read-only / revoked collab)
            store.upsertPlaylistLink(
                SpotifyPlaylistLink(accountId, "sp_pl_b", "loc_pl_b", "other_owner", writable = true, snapshotId = "snap_b"),
            )
            val rename403Id =
                store.insertPlaylistOutbox(
                    SpotifyPlaylistOutbox(
                        accountId = accountId,
                        localPlaylistId = "loc_pl_b",
                        spotifyPlaylistId = "sp_pl_b",
                        action = SpotifyPlaylistOutbox.ACTION_RENAME,
                        value = "Not Allowed",
                        revision = "rev_403",
                        createdAt = nowMs,
                    ),
                )

            val snapshotsSentOnRemove = mutableListOf<String?>()
            var failRemove409Once = true
            var fail401OnceOnSnapshotPage1 = true
            val tokenRefreshes = AtomicInteger(0)

            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun playlist(playlistId: String): Result<SpotifyPlaylist> =
                        Result.success(
                            SpotifyPlaylist(
                                id = playlistId,
                                name = "Pl A",
                                snapshotId = if (failRemove409Once) "snap_stale" else "snap_fresh",
                            ),
                        )

                    override suspend fun playlistTracks(playlistId: String, limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylistTrack>> {
                        if (offset == 100 && fail401OnceOnSnapshotPage1) {
                            fail401OnceOnSnapshotPage1 = false
                            return Result.failure(Spotify.SpotifyException(401, "Expired token on page 1"))
                        }
                        return if (offset == 0) {
                            val page0 = (0 until 100).map { i -> SpotifyPlaylistTrack(track = SpotifyTrack(id = "t_$i"), uid = "u_$i") }
                            Result.success(SpotifyPaging(items = page0, total = 101, limit = limit, offset = 0, rawCount = 100))
                        } else {
                            Result.success(
                                SpotifyPaging(
                                    items = listOf(SpotifyPlaylistTrack(track = SpotifyTrack(id = "sp_tr_rem"), uid = "u_rem")),
                                    total = 101,
                                    limit = limit,
                                    offset = 100,
                                    rawCount = 1,
                                ),
                            )
                        }
                    }

                    override suspend fun removeTracksFromPlaylist(
                        playlistId: String,
                        items: List<Spotify.PlaylistItemRef>,
                        snapshotId: String?,
                    ): Result<String?> {
                        snapshotsSentOnRemove += snapshotId
                        if (failRemove409Once) {
                            failRemove409Once = false
                            return Result.failure(Spotify.SpotifyException(409, "Stale snapshot_id"))
                        }
                        return Result.success("snap_after_remove")
                    }

                    override suspend fun renamePlaylist(playlistId: String, newName: String): Result<Unit> =
                        Result.failure(Spotify.SpotifyException(403, "Forbidden"))
                }

            val authWrapper: suspend (suspend () -> Unit) -> Unit = { block ->
                try {
                    block()
                } catch (e: Spotify.SpotifyException) {
                    if (e.statusCode == 401) {
                        tokenRefreshes.incrementAndGet()
                        block()
                    } else {
                        throw e
                    }
                }
            }

            val drainer = SpotifyOutboxDrainer(store = store, transport = transport, authenticatedCall = authWrapper, now = { nowMs }, searchPacingMs = 0L)
            val result = drainer.drain(accountId)

            assertEquals("Expected 401 refresh during page 1 of fetchRemoteSnapshot", 1, tokenRefreshes.get())
            assertEquals(listOf("snap_stale", "snap_fresh"), snapshotsSentOnRemove)
            assertNotNull("REMOVE must complete after stale snapshot refresh", store.playlistOutboxById(remId)!!.completedAt)
            assertEquals("snap_after_remove", store.playlistLinkByLocalId(accountId, "loc_pl_a")!!.snapshotId)

            // Playlist B 403 must degrade cleanly without infinite retry
            assertFalse(result.capabilities.playlistEdit)
            assertEquals(1, result.blockedCount)
            assertEquals(0, result.remainingPending)
            assertTrue(store.playlistOutboxById(rename403Id)!!.blocked)
            assertFalse("Playlist B link must be marked read-only after 403", store.playlistLinkByLocalId(accountId, "loc_pl_b")!!.writable)
        }
}
