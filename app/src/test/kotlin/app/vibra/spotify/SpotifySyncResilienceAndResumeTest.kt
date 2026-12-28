/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import app.vibra.spotify.db.SpotifyMatchCache
import app.vibra.spotify.db.SpotifyPlaylistLink
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.pages.AlbumPage
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.SpotifyRateLimitedException
import moe.rukamori.archivetune.spotify.SpotifyTrackResolveOutcome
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
import java.util.concurrent.atomic.AtomicInteger

class SpotifySyncResilienceAndResumeTest {
    private val accountId = "acc_tester"

    private fun buildTrack(idx: Int): SpotifyTrack =
        SpotifyTrack(
            id = "sp_tr_$idx",
            name = "Track Number $idx",
            artists = listOf(SpotifySimpleArtist(id = "art_$idx", name = "Artist $idx")),
            durationMs = 200_000,
        )

    private fun buildMetadata(track: SpotifyTrack): MediaMetadata =
        MediaMetadata(
            id = "yt_${track.id}",
            title = track.name,
            artists = track.artists.map { MediaMetadata.Artist(id = null, name = it.name) },
            duration = track.durationMs / 1000,
        )

    @Test
    fun `multi-page 250-track playlist survives 401 refresh, 429 cooldown and mid-import budget cutoff then completes 100 percent`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val all250Tracks = (0 until 250).map { i -> SpotifyPlaylistTrack(track = buildTrack(i), uid = "uid_$i") }
            val playlist =
                SpotifyPlaylist(
                    id = "sp_pl_big",
                    name = "Mega Workout 250",
                    owner = SpotifyPlaylistOwner(id = accountId),
                    tracks = SpotifyPlaylistTracksRef(total = 250),
                    snapshotId = "snap_250_v1",
                )

            val fetchedOffsets = mutableListOf<Int>()
            val tokenRefreshes = AtomicInteger(0)
            var trigger401OnceOnPage0 = true
            var trigger429OnceOnPage1 = true
            var virtualClockMs = 1_000_000L

            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
                        Result.success(
                            SpotifyPaging(
                                items = if (offset == 0) listOf(playlist) else emptyList(),
                                total = 1,
                                limit = limit,
                                offset = offset,
                                rawCount = if (offset == 0) 1 else 0,
                            ),
                        )

                    override suspend fun playlistTracks(
                        playlistId: String,
                        limit: Int,
                        offset: Int,
                    ): Result<SpotifyPaging<SpotifyPlaylistTrack>> {
                        if (offset == 0 && trigger401OnceOnPage0) {
                            trigger401OnceOnPage0 = false
                            return Result.failure(Spotify.SpotifyException(401, "Access token expired mid-sync"))
                        }
                        if (offset == 100 && trigger429OnceOnPage1) {
                            trigger429OnceOnPage1 = false
                            return Result.failure(SpotifyRateLimitedException(retryAfterSeconds = 25))
                        }
                        fetchedOffsets += offset
                        val slice = all250Tracks.drop(offset).take(limit)
                        // Advance simulated clock by 120s per page so we can test budget cutoff deterministically.
                        virtualClockMs += 120_000L
                        return Result.success(
                            SpotifyPaging(
                                items = slice,
                                total = all250Tracks.size,
                                limit = limit,
                                offset = offset,
                                rawCount = slice.size,
                            ),
                        )
                    }
                }

            val resolver =
                object : SpotifyExternalResolver {
                    override suspend fun resolveTrack(track: SpotifyTrack): MediaMetadata = buildMetadata(track)
                    override suspend fun resolveAlbum(album: SpotifyAlbum): AlbumPage? = null
                    override suspend fun resolveArtist(artist: SpotifyArtist): ArtistEntity? = null
                }

            // Simulate SpotifyLibraryRepository.withAuthenticatedCall single-flight 401 refresh + 1 clean retry.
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

            val engine =
                SpotifySyncEngine(
                    store = store,
                    transport = transport,
                    externalResolver = resolver,
                    authenticatedCall = authWrapper,
                    now = { virtualClockMs },
                    resolveConcurrency = 3,
                    drainerSearchPacingMs = 0L,
                )

            var persistedCursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION)
            val checkpointSaves = mutableListOf<Int>()

            // ── Run 1: Page 0 hits 401 -> refreshes token -> succeeds (0..99 saved to checkpoint),
            //           Page 1 hits 429 (Retry-After=25s) -> returns cooldown with checkpoint at offset 100!
            val run1 =
                engine.runSync(
                    accountId = accountId,
                    cursors = persistedCursors,
                    options = SpotifySyncOptions(includeTopTracks = false, timeBudgetMs = 600_000L),
                    onCheckpointPersist = { cp ->
                        persistedCursors = cp
                        cp.playlistCheckpoints["sp_pl_big"]?.let { checkpointSaves += it.lastCompletedOffset }
                    },
                )

            assertEquals("Expected single 401 token refresh", 1, tokenRefreshes.get())
            assertFalse(run1.complete)
            assertTrue(run1.needsContinuation)
            assertTrue("Expected rate-limit cooldown timestamp", run1.rateLimitedUntilMs > virtualClockMs)
            val cpAfterRun1 = persistedCursors.playlistCheckpoints["sp_pl_big"]
            assertNotNull("Checkpoint must be persisted immediately on 429", cpAfterRun1)
            assertEquals(100, cpAfterRun1!!.lastCompletedOffset)
            assertEquals(SpotifyPlaylistCheckpoint.STATUS_IN_PROGRESS, cpAfterRun1.status)
            assertEquals(100, cpAfterRun1.resolvedItems.size)
            assertEquals(100, store.songs.size)

            // ── Run 2: Resumes from offset 100 (never re-fetches offset 0!), completes page 1 (100..199),
            //           then hits timeBudgetMs (100s) -> persists checkpoint at offset 200 and returns needsContinuation!
            virtualClockMs = run1.rateLimitedUntilMs + 1_000L
            val run2 =
                engine.runSync(
                    accountId = accountId,
                    cursors = persistedCursors,
                    options = SpotifySyncOptions(includeTopTracks = false, timeBudgetMs = 100_000L),
                    onCheckpointPersist = { cp ->
                        persistedCursors = cp
                        cp.playlistCheckpoints["sp_pl_big"]?.let { checkpointSaves += it.lastCompletedOffset }
                    },
                )

            assertFalse(run2.complete)
            assertTrue(run2.needsContinuation)
            assertEquals(0L, run2.rateLimitedUntilMs)
            val cpAfterRun2 = persistedCursors.playlistCheckpoints["sp_pl_big"]
            assertNotNull(cpAfterRun2)
            assertEquals(200, cpAfterRun2!!.lastCompletedOffset)
            assertEquals(200, cpAfterRun2.resolvedItems.size)
            assertEquals(200, store.songs.size)

            // ── Run 3: Resumes from offset 200 -> fetches remaining 50 tracks (200..249) -> commits all 250 in order!
            val run3 =
                engine.runSync(
                    accountId = accountId,
                    cursors = persistedCursors,
                    options = SpotifySyncOptions(includeTopTracks = false, timeBudgetMs = 600_000L),
                    onCheckpointPersist = { cp -> persistedCursors = cp },
                )

            assertTrue("Final continuation run must complete 100%", run3.complete)
            assertFalse(run3.needsContinuation)
            assertEquals(0, run3.errors)
            assertNull("Completed checkpoint must be cleared", run3.updatedCursors.playlistCheckpoints["sp_pl_big"])
            assertEquals("Pages must be fetched strictly once each without restarting from 0", listOf(0, 100, 200), fetchedOffsets)

            val link = store.playlistLinkBySpotifyId(accountId, "sp_pl_big")
            assertNotNull(link)
            assertEquals("snap_250_v1", link!!.snapshotId)
            assertEquals(250, link.lastSyncedTrackCount)

            val importedSongIds = store.playlistSongIds(link.localPlaylistId)
            assertEquals(250, importedSongIds.size)
            assertEquals((0 until 250).map { "yt_sp_tr_$it" }, importedSongIds)
        }

    @Test
    fun `transient YTM errors on single tracks never abort playlist, never poison negative cache and never wipe local songs`() =
        runTest {
            val store = FakeSpotifySyncStore()
            // Pre-populate an existing local playlist with 3 tracks (Offline-First baseline).
            val localPl = PlaylistEntity(id = "local_pl_1", name = "Favorites", isEditable = true)
            store.insertPlaylist(localPl)
            listOf("yt_sp_tr_0", "yt_sp_tr_1", "yt_sp_tr_2").forEachIndexed { idx, sid ->
                store.songs[sid] = SongEntity(id = sid, title = "Track Number $idx", duration = 200)
                store.insertPlaylistEntry(PlaylistSongMap(playlistId = localPl.id, songId = sid, position = idx))
            }
            store.upsertPlaylistLink(
                SpotifyPlaylistLink(
                    accountId = accountId,
                    spotifyPlaylistId = "sp_pl_fav",
                    localPlaylistId = localPl.id,
                    ownerId = accountId,
                    writable = true,
                    snapshotId = "snap_old",
                    lastSyncedTrackCount = 3,
                ),
            )

            val remote5 = (0 until 5).map { i -> SpotifyPlaylistTrack(track = buildTrack(i), uid = "u$i") }
            val playlist =
                SpotifyPlaylist(
                    id = "sp_pl_fav",
                    name = "Favorites",
                    owner = SpotifyPlaylistOwner(id = accountId),
                    tracks = SpotifyPlaylistTracksRef(total = 5),
                    snapshotId = "snap_new",
                )
            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
                        Result.success(SpotifyPaging(items = if (offset == 0) listOf(playlist) else emptyList(), total = 1, rawCount = if (offset == 0) 1 else 0))

                    override suspend fun playlistTracks(playlistId: String, limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylistTrack>> =
                        Result.success(SpotifyPaging(items = if (offset == 0) remote5 else emptyList(), total = 5, rawCount = if (offset == 0) 5 else 0))
                }

            var failTrack3And4 = true
            val resolver =
                object : SpotifyExternalResolver {
                    override suspend fun resolveTrack(track: SpotifyTrack): MediaMetadata? = null
                    override suspend fun resolveTrackOutcome(track: SpotifyTrack): SpotifyTrackResolveOutcome {
                        if (failTrack3And4 && (track.id == "sp_tr_3" || track.id == "sp_tr_4")) {
                            return SpotifyTrackResolveOutcome(metadata = null, hadTransientError = true)
                        }
                        return SpotifyTrackResolveOutcome(metadata = buildMetadata(track), confidence = 0.96, hadTransientError = false)
                    }

                    override suspend fun resolveAlbum(album: SpotifyAlbum): AlbumPage? = null
                    override suspend fun resolveArtist(artist: SpotifyArtist): ArtistEntity? = null
                }

            val engine =
                SpotifySyncEngine(
                    store = store,
                    transport = transport,
                    externalResolver = resolver,
                    now = { 2_000_000L },
                    drainerSearchPacingMs = 0L,
                )

            // Run 1: tracks 3 & 4 fail transiently -> existing local tracks 0..2 MUST stay intact, negative cache MUST NOT be poisoned!
            val run1 =
                engine.runSync(
                    accountId = accountId,
                    cursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                    options = SpotifySyncOptions(includeTopTracks = false),
                )
            assertFalse(run1.complete)
            assertEquals(2, run1.errors)
            assertEquals(listOf("yt_sp_tr_0", "yt_sp_tr_1", "yt_sp_tr_2"), store.playlistSongIds(localPl.id))
            assertNull("Transient failure must NEVER write a 7-day negative cache row", store.matchBySource(SpotifyMatchCache.KIND_TRACK, "sp_tr_3"))
            assertNull("snapshotId must stay null on partial playlist so next run retries missing tracks", store.playlistLinkBySpotifyId(accountId, "sp_pl_fav")!!.snapshotId)
            assertEquals(SpotifyPlaylistCheckpoint.STATUS_PARTIAL, run1.updatedCursors.playlistCheckpoints["sp_pl_fav"]?.status)

            // Run 2: YTM recovers -> completes all 5 tracks and sets snapshot_new!
            failTrack3And4 = false
            val run2 =
                engine.runSync(
                    accountId = accountId,
                    cursors = run1.updatedCursors,
                    options = SpotifySyncOptions(includeTopTracks = false),
                )
            assertTrue(run2.complete)
            assertEquals(0, run2.errors)
            assertEquals((0 until 5).map { "yt_sp_tr_$it" }, store.playlistSongIds(localPl.id))
            assertEquals("snap_new", store.playlistLinkBySpotifyId(accountId, "sp_pl_fav")!!.snapshotId)
            assertNull(run2.updatedCursors.playlistCheckpoints["sp_pl_fav"])
        }

    @Test
    fun `unexpected empty page mid-playlist never commits truncated playlist or wipes local songs`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val existingLocal = PlaylistEntity(id = "pl_safe", name = "Roadtrip", isEditable = true)
            store.insertPlaylist(existingLocal)
            (0 until 150).forEach { i ->
                val sid = "yt_sp_tr_$i"
                store.songs[sid] = SongEntity(id = sid, title = "Track Number $i", duration = 200)
                store.insertPlaylistEntry(PlaylistSongMap(playlistId = existingLocal.id, songId = sid, position = i))
            }
            store.upsertPlaylistLink(
                SpotifyPlaylistLink(
                    accountId = accountId,
                    spotifyPlaylistId = "sp_pl_road",
                    localPlaylistId = existingLocal.id,
                    ownerId = accountId,
                    writable = true,
                    snapshotId = "snap_v1",
                    lastSyncedTrackCount = 150,
                ),
            )

            val page0Tracks = (0 until 100).map { i -> SpotifyPlaylistTrack(track = buildTrack(i), uid = "u$i") }
            val playlist =
                SpotifyPlaylist(
                    id = "sp_pl_road",
                    name = "Roadtrip",
                    owner = SpotifyPlaylistOwner(id = accountId),
                    tracks = SpotifyPlaylistTracksRef(total = 200),
                    snapshotId = "snap_v2",
                )
            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
                        Result.success(SpotifyPaging(items = if (offset == 0) listOf(playlist) else emptyList(), total = 1, rawCount = if (offset == 0) 1 else 0))

                    override suspend fun playlistTracks(playlistId: String, limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylistTrack>> =
                        if (offset == 0) {
                            Result.success(SpotifyPaging(items = page0Tracks, total = 200, limit = limit, offset = 0, rawCount = 100))
                        } else {
                            // Anomalous empty page despite total=200!
                            Result.success(SpotifyPaging(items = emptyList(), total = 200, limit = limit, offset = offset, rawCount = 0))
                        }
                }
            val resolver =
                object : SpotifyExternalResolver {
                    override suspend fun resolveTrack(track: SpotifyTrack): MediaMetadata = buildMetadata(track)
                    override suspend fun resolveAlbum(album: SpotifyAlbum): AlbumPage? = null
                    override suspend fun resolveArtist(artist: SpotifyArtist): ArtistEntity? = null
                }

            val engine = SpotifySyncEngine(store = store, transport = transport, externalResolver = resolver, now = { 3_000_000L }, drainerSearchPacingMs = 0L)
            val outcome =
                engine.runSync(
                    accountId = accountId,
                    cursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                    options = SpotifySyncOptions(includeTopTracks = false),
                )

            assertFalse(outcome.complete)
            assertTrue(outcome.errors >= 1)
            // All 150 local tracks MUST remain untouched!
            assertEquals(150, store.playlistSongIds(existingLocal.id).size)
            assertEquals("snap_v1", store.playlistLinkBySpotifyId(accountId, "sp_pl_road")!!.snapshotId)
            val cp = outcome.updatedCursors.playlistCheckpoints["sp_pl_road"]
            assertNotNull(cp)
            assertEquals(100, cp!!.lastCompletedOffset)
            assertEquals(SpotifyPlaylistCheckpoint.STATUS_IN_PROGRESS, cp.status)
        }

    @Test
    fun `liked songs persists checkpoint immediately per page and resumes cleanly after 429`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val liked120 = (0 until 120).map { i -> SpotifySavedTrack(addedAt = "2026-01-01T00:00:00Z", track = buildTrack(i)) }
            var rateLimitPage1Once = true
            val likedOffsets = mutableListOf<Int>()

            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun likedSongs(limit: Int, offset: Int): Result<SpotifyPaging<SpotifySavedTrack>> {
                        if (offset == 50 && rateLimitPage1Once) {
                            rateLimitPage1Once = false
                            return Result.failure(SpotifyRateLimitedException(retryAfterSeconds = 20))
                        }
                        likedOffsets += offset
                        val slice = liked120.drop(offset).take(limit)
                        return Result.success(SpotifyPaging(items = slice, total = liked120.size, limit = limit, offset = offset, rawCount = slice.size))
                    }
                }
            val resolver =
                object : SpotifyExternalResolver {
                    override suspend fun resolveTrack(track: SpotifyTrack): MediaMetadata = buildMetadata(track)
                    override suspend fun resolveAlbum(album: SpotifyAlbum): AlbumPage? = null
                    override suspend fun resolveArtist(artist: SpotifyArtist): ArtistEntity? = null
                }

            val engine = SpotifySyncEngine(store = store, transport = transport, externalResolver = resolver, now = { 5_000_000L }, drainerSearchPacingMs = 0L)
            var persisted = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION)

            val r1 =
                engine.runSync(
                    accountId = accountId,
                    cursors = persisted,
                    options = SpotifySyncOptions(syncPlaylists = false, includeTopTracks = false),
                    onCheckpointPersist = { persisted = it },
                )
            assertFalse(r1.complete)
            assertTrue(r1.rateLimitedUntilMs > 5_000_000L)
            assertEquals("Page 0 offset (50) must already be persisted before 429 on page 1", 50, persisted.likedResumeOffset)

            val r2 =
                engine.runSync(
                    accountId = accountId,
                    cursors = persisted,
                    options = SpotifySyncOptions(syncPlaylists = false, includeTopTracks = false),
                    onCheckpointPersist = { persisted = it },
                )
            assertTrue(r2.complete)
            assertEquals(0, persisted.likedResumeOffset)
            assertEquals(listOf(0, 50, 100), likedOffsets)
            assertEquals(120, store.songs.values.count { it.liked })
        }

    @Test
    fun `parseRetryAfterSeconds handles numeric, HTTP-date and clamps extreme values`() {
        assertEquals(12L, Spotify.parseRetryAfterSeconds("12", attempt = 0))
        assertEquals(600L, Spotify.parseRetryAfterSeconds("999999", attempt = 0))
        assertEquals(1L, Spotify.parseRetryAfterSeconds("0", attempt = 0))
        assertEquals(2L, Spotify.parseRetryAfterSeconds(null, attempt = 0))
        assertEquals(4L, Spotify.parseRetryAfterSeconds(null, attempt = 2))

        val nowMs = java.time.ZonedDateTime.parse("Wed, 21 Oct 2026 07:28:00 GMT", java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        assertEquals(30L, Spotify.parseRetryAfterSeconds("Wed, 21 Oct 2026 07:28:30 GMT", attempt = 0, nowMs = nowMs))
    }

    @Test
    fun `350-track playlist with filtered local items, duplicates and multi-playlist progress completes without 100-track cap`() =
        runTest {
            val store = FakeSpotifySyncStore()
            val small50 = (0 until 50).map { i -> SpotifyPlaylistTrack(track = buildTrack(10_000 + i), uid = "small_uid_$i") }
            val smallPlaylist =
                SpotifyPlaylist(
                    id = "sp_pl_small_50",
                    name = "Warmup 50",
                    owner = SpotifyPlaylistOwner(id = accountId),
                    tracks = SpotifyPlaylistTracksRef(total = 50),
                    snapshotId = "snap_small_50",
                )

            // 350 raw slots:
            // - indices 20, 120, 220 are local tracks (filtered inside SpotifySyncEngine)
            // - indices 40, 140, 240 are omitted from parsed `items` while `rawCount` still counts them (filtered in GQL parser)
            // - indices 215 and 330 duplicate tracks 5 and 110 with distinct playlist item UIDs
            val localIndices = setOf(20, 120, 220)
            val parserSkippedIndices = setOf(40, 140, 240)
            val duplicateSourceByIndex = mapOf(215 to 5, 330 to 110)

            val expectedOrderedIds = mutableListOf<String>()
            val rawSlots350 =
                (0 until 350).map { i ->
                    when {
                        i in parserSkippedIndices -> null
                        i in localIndices ->
                            SpotifyPlaylistTrack(
                                track = buildTrack(i).copy(isLocal = true),
                                isLocal = true,
                                uid = "local_uid_$i",
                            )
                        else -> {
                            val trackIdx = duplicateSourceByIndex[i] ?: i
                            val track = buildTrack(trackIdx)
                            expectedOrderedIds += "yt_${track.id}"
                            SpotifyPlaylistTrack(track = track, uid = "mega_uid_$i")
                        }
                    }
                }
            assertEquals(344, expectedOrderedIds.size)

            val megaPlaylist =
                SpotifyPlaylist(
                    id = "sp_pl_mega_350",
                    name = "Mega Mix 350",
                    owner = SpotifyPlaylistOwner(id = accountId),
                    tracks = SpotifyPlaylistTracksRef(total = 350),
                    snapshotId = "snap_mega_350",
                )

            val megaOffsets = mutableListOf<Int>()
            val transport =
                object : BaseFakeSpotifyTransport() {
                    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
                        Result.success(
                            SpotifyPaging(
                                items = if (offset == 0) listOf(smallPlaylist, megaPlaylist) else emptyList(),
                                total = 2,
                                limit = limit,
                                offset = offset,
                                rawCount = if (offset == 0) 2 else 0,
                            ),
                        )

                    override suspend fun playlistTracks(
                        playlistId: String,
                        limit: Int,
                        offset: Int,
                    ): Result<SpotifyPaging<SpotifyPlaylistTrack>> {
                        if (playlistId == smallPlaylist.id) {
                            val slice = small50.drop(offset).take(limit)
                            return Result.success(
                                SpotifyPaging(
                                    items = slice,
                                    total = small50.size,
                                    limit = limit,
                                    offset = offset,
                                    rawCount = slice.size,
                                ),
                            )
                        }
                        megaOffsets += offset
                        val rawSlice = rawSlots350.drop(offset).take(limit)
                        return Result.success(
                            SpotifyPaging(
                                items = rawSlice.filterNotNull(),
                                total = rawSlots350.size,
                                limit = limit,
                                offset = offset,
                                rawCount = rawSlice.size,
                            ),
                        )
                    }
                }

            val resolver =
                object : SpotifyExternalResolver {
                    override suspend fun resolveTrack(track: SpotifyTrack): MediaMetadata = buildMetadata(track)
                    override suspend fun resolveAlbum(album: SpotifyAlbum): AlbumPage? = null
                    override suspend fun resolveArtist(artist: SpotifyArtist): ArtistEntity? = null
                }

            val engine =
                SpotifySyncEngine(
                    store = store,
                    transport = transport,
                    externalResolver = resolver,
                    now = { 6_000_000L },
                    resolveConcurrency = 3,
                    drainerSearchPacingMs = 0L,
                )

            val playlistProgressEvents = mutableListOf<SpotifySyncProgress>()
            val outcome =
                engine.runSync(
                    accountId = accountId,
                    cursors = SpotifySyncCursors(retroactiveFusionDone = true, matcherVersion = SpotifySyncEngine.CURRENT_MATCHER_VERSION),
                    options = SpotifySyncOptions(includeTopTracks = false),
                    onProgress = { p ->
                        if (p.phase == "playlists" && p.currentPlaylist != null) {
                            playlistProgressEvents += p
                        }
                    },
                )

            assertTrue("Expected full sync completion", outcome.complete)
            assertEquals(0, outcome.errors)
            assertEquals(listOf(0, 100, 200, 300), megaOffsets)

            val megaLink = store.playlistLinkBySpotifyId(accountId, megaPlaylist.id)
            assertNotNull(megaLink)
            assertEquals("snap_mega_350", megaLink!!.snapshotId)
            assertEquals(344, megaLink.lastSyncedTrackCount)
            assertEquals(expectedOrderedIds, store.playlistSongIds(megaLink.localPlaylistId))

            // Verify duplicates across distant pages were both preserved.
            val importedSongs = store.playlistSongIds(megaLink.localPlaylistId)
            assertEquals(2, importedSongs.count { it == "yt_sp_tr_5" })
            assertEquals(2, importedSongs.count { it == "yt_sp_tr_110" })

            // Verify progress counter never exceeds total and reports playlist names cleanly.
            assertTrue("Expected playlist progress callbacks", playlistProgressEvents.size >= 5)
            for (event in playlistProgressEvents) {
                assertTrue(
                    "Progress processed (${event.processed}) exceeded total (${event.total}) for ${event.currentPlaylist}",
                    event.processed <= event.total,
                )
            }
            assertTrue(playlistProgressEvents.any { it.currentPlaylist == "Warmup 50" })
            assertTrue(playlistProgressEvents.any { it.currentPlaylist == "Mega Mix 350" })
        }
}
