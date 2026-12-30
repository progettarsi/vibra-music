/*
 * Vibra (2026) — deterministic regression tests for GitHub issue #5 (Empty playlists after Follow/Save):
 * 1. Room's `Converters` truncates `LocalDateTime` to milliseconds; `toggleRemotePlaylistInTx` must
 *    seed tracks atomically inside the same transaction so sub-millisecond clock differences never
 *    skip populating `playlist_song_map`.
 * 2. Multi-page playlists seed the loaded page immediately and append the remaining tail once
 *    `CONTENTS` completes, without corrupting locally reordered playlists.
 * 3. Re-following an existing unbookmarked empty playlist seeds tracks or enqueues `CONTENTS`;
 *    un-following cancels pending `CONTENTS` fetches.
 * 4. Optional `VL` browseId prefixes are normalized consistently.
 * 5. Explicit/on-demand `syncPlaylistNow` permits anonymous / sync-disabled fetches of public
 *    remote playlists while background sync stays strictly gated on an active signed-in session.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.library

import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.db.Converters
import moe.rukamori.archivetune.db.DatabaseDao
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.PlaylistContinuationPage
import moe.rukamori.archivetune.innertube.pages.PlaylistPage
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.LocalDateTime

class FollowPlaylistSeedingTest {
    @Test
    fun roomConvertersTruncateSubMillisecondNanos_andAtomicFollowStillSeedsAllTracks() =
        runTest {
            val converters = Converters()
            val subMillisTime = LocalDateTime.of(2026, 12, 22, 13, 5, 12, 482_719_000)
            val roundTripped = converters.fromTimestamp(converters.dateToTimestamp(subMillisTime))
            assertNotEquals(
                "Room millisecond conversion truncates sub-millisecond nanos",
                subMillisTime,
                roundTripped,
            )

            val store = FakePlaylistFollowStore()
            val likedCalls = mutableListOf<Triple<String, String, Boolean>>()
            val contentsCalls = mutableListOf<Triple<String, String, Boolean>>()

            val remotePlaylist = samplePlaylistItem(id = "PL_SHARED_123", title = "Road Trip", countText = "1,631 songs")
            val songs =
                listOf(
                    sampleSongItem("vid1", "Track 1", setVideoId = "set1"),
                    sampleSongItem("vid2", "Track 2", setVideoId = "set2"),
                    sampleSongItem("vid3", "Track 3", setVideoId = "set3"),
                )

            val saved =
                toggleRemotePlaylistInTx(
                    dao = store.dao,
                    playlist = remotePlaylist,
                    songs = songs,
                    hasMoreSongs = false,
                    enqueuePlaylistLike = { remoteId, localId, desired ->
                        likedCalls += Triple(remoteId, localId, desired)
                    },
                    enqueueContents = { remoteId, localId, desired ->
                        contentsCalls += Triple(remoteId, localId, desired)
                    },
                )

            assertNotNull(saved.bookmarkedAt)
            assertEquals("PL_SHARED_123", saved.browseId)
            assertEquals(1631, saved.remoteSongCount)
            assertEquals(listOf("vid1", "vid2", "vid3"), store.songIdsFor(saved.id))
            assertEquals(listOf(0, 1, 2), store.entriesFor(saved.id).map { it.position })
            assertEquals(listOf("set1", "set2", "set3"), store.entriesFor(saved.id).map { it.setVideoId })
            assertEquals(listOf(Triple("PL_SHARED_123", saved.id, true)), likedCalls)
            assertTrue("All tracks were already seeded so CONTENTS is unnecessary", contentsCalls.isEmpty())
        }

    @Test
    fun followMultiPagePlaylist_seedsFirstPageImmediatelyAndAppendsTailOnContentsCompletion() =
        runTest {
            val store = FakePlaylistFollowStore()
            val contentsCalls = mutableListOf<Triple<String, String, Boolean>>()
            val page1 =
                listOf(
                    sampleSongItem("vid1", "Track 1", setVideoId = "s1"),
                    sampleSongItem("vid2", "Track 2", setVideoId = "s2"),
                )
            val page2 =
                listOf(
                    sampleSongItem("vid3", "Track 3", setVideoId = "s3"),
                    sampleSongItem("vid4", "Track 4", setVideoId = "s4"),
                )
            val page3 =
                listOf(
                    sampleSongItem("vid5", "Track 5", setVideoId = "s5"),
                    // Same songId as vid1, but distinct setVideoId (legitimate duplicate entry in playlist).
                    sampleSongItem("vid1", "Track 1 reprise", setVideoId = "s6"),
                )

            val saved =
                toggleRemotePlaylistInTx(
                    dao = store.dao,
                    playlist = samplePlaylistItem(id = "PL_LONG", title = "Long Mix", countText = "2.145 brani"),
                    songs = page1,
                    hasMoreSongs = true,
                    enqueuePlaylistLike = { _, _, _ -> },
                    enqueueContents = { remoteId, localId, desired ->
                        contentsCalls += Triple(remoteId, localId, desired)
                    },
                )

            assertEquals(2145, saved.remoteSongCount)
            assertEquals(listOf("vid1", "vid2"), store.songIdsFor(saved.id))
            assertEquals(listOf(Triple("PL_LONG", saved.id, true)), contentsCalls)

            // Re-committing page 1 (e.g. after process restart) inserts 0 duplicates.
            assertEquals(
                0,
                seedPlaylistTracks(dao = store.dao, playlistId = saved.id, songs = page1, appendMissing = true),
            )
            // Streaming page 2 and page 3 commits each chunk incrementally with monotonic positions.
            assertEquals(
                2,
                seedPlaylistTracks(dao = store.dao, playlistId = saved.id, songs = page2, appendMissing = true),
            )
            assertEquals(
                2,
                seedPlaylistTracks(dao = store.dao, playlistId = saved.id, songs = page3, appendMissing = true),
            )
            assertEquals(listOf("vid1", "vid2", "vid3", "vid4", "vid5", "vid1"), store.songIdsFor(saved.id))
            assertEquals(listOf(0, 1, 2, 3, 4, 5), store.entriesFor(saved.id).map { it.position })
        }

    @Test
    fun followPlaylistWithEmptyInitialSongs_enqueuesContentsFetch() =
        runTest {
            val store = FakePlaylistFollowStore()
            val contentsCalls = mutableListOf<Triple<String, String, Boolean>>()

            val saved =
                toggleRemotePlaylistInTx(
                    dao = store.dao,
                    playlist = samplePlaylistItem(id = "PL_DEFERRED", title = "Deferred"),
                    songs = emptyList(),
                    hasMoreSongs = false,
                    enqueuePlaylistLike = { _, _, _ -> },
                    enqueueContents = { remoteId, localId, desired ->
                        contentsCalls += Triple(remoteId, localId, desired)
                    },
                )

            assertNotNull(saved.bookmarkedAt)
            assertTrue(store.songIdsFor(saved.id).isEmpty())
            assertEquals(listOf(Triple("PL_DEFERRED", saved.id, true)), contentsCalls)
        }

    @Test
    fun reFollowExistingEmptyUnbookmarkedPlaylist_seedsLoadedSongsOrEnqueuesContents() =
        runTest {
            val store = FakePlaylistFollowStore()
            val existing =
                PlaylistEntity(
                    id = "LP_OLD_EMPTY",
                    name = "Previously Unsaved",
                    browseId = "PL_EXISTING",
                    isEditable = false,
                    bookmarkedAt = null,
                )
            store.putPlaylist(existing)

            val songs = listOf(sampleSongItem("vid10", "Recovered Song"))
            val contentsCalls = mutableListOf<Triple<String, String, Boolean>>()
            val updated =
                toggleRemotePlaylistInTx(
                    dao = store.dao,
                    playlist = samplePlaylistItem(id = "PL_EXISTING", title = "Previously Unsaved"),
                    songs = songs,
                    hasMoreSongs = false,
                    enqueuePlaylistLike = { _, _, _ -> },
                    enqueueContents = { remoteId, localId, desired ->
                        contentsCalls += Triple(remoteId, localId, desired)
                    },
                )

            assertEquals("LP_OLD_EMPTY", updated.id)
            assertNotNull(updated.bookmarkedAt)
            assertEquals(listOf("vid10"), store.songIdsFor("LP_OLD_EMPTY"))
            assertTrue(contentsCalls.isEmpty())

            // Re-following another empty unbookmarked playlist when songs haven't loaded yet enqueues CONTENTS.
            val emptyExisting =
                PlaylistEntity(
                    id = "LP_OLD_EMPTY_2",
                    name = "Empty Again",
                    browseId = "PL_EXISTING_2",
                    isEditable = false,
                    bookmarkedAt = null,
                )
            store.putPlaylist(emptyExisting)
            toggleRemotePlaylistInTx(
                dao = store.dao,
                playlist = samplePlaylistItem(id = "PL_EXISTING_2", title = "Empty Again"),
                songs = emptyList(),
                hasMoreSongs = false,
                enqueuePlaylistLike = { _, _, _ -> },
                enqueueContents = { remoteId, localId, desired ->
                    contentsCalls += Triple(remoteId, localId, desired)
                },
            )
            assertEquals(listOf(Triple("PL_EXISTING_2", "LP_OLD_EMPTY_2", true)), contentsCalls)
        }

    @Test
    fun unfollowBookmarkedPlaylist_clearsBookmarkAndCancelsPendingContentsMutation() =
        runTest {
            val store = FakePlaylistFollowStore()
            val bookmarked =
                PlaylistEntity(
                    id = "LP_ACTIVE",
                    name = "Active",
                    browseId = "PL_ACTIVE",
                    isEditable = false,
                    bookmarkedAt = LocalDateTime.of(2026, 12, 22, 12, 0),
                )
            store.putPlaylist(bookmarked)
            store.pendingMutations["PL_ACTIVE"] =
                LibraryMutation(
                    account = "",
                    target = "contents",
                    targetId = "PL_ACTIVE",
                    localId = "LP_ACTIVE",
                    desired = true,
                    revision = "rev-1",
                    createdAt = 1000L,
                    completedAt = null,
                )

            val likedCalls = mutableListOf<Triple<String, String, Boolean>>()
            val contentsCalls = mutableListOf<Triple<String, String, Boolean>>()
            val result =
                toggleRemotePlaylistInTx(
                    dao = store.dao,
                    playlist = samplePlaylistItem(id = "PL_ACTIVE", title = "Active"),
                    songs = listOf(sampleSongItem("vid1", "Track 1")),
                    enqueuePlaylistLike = { remoteId, localId, desired ->
                        likedCalls += Triple(remoteId, localId, desired)
                    },
                    enqueueContents = { remoteId, localId, desired ->
                        contentsCalls += Triple(remoteId, localId, desired)
                    },
                )

            assertNull(result.bookmarkedAt)
            assertTrue("Unfollowing must not seed tracks", store.songIdsFor("LP_ACTIVE").isEmpty())
            assertEquals(listOf(Triple("PL_ACTIVE", "LP_ACTIVE", false)), likedCalls)
            assertEquals(listOf(Triple("PL_ACTIVE", "LP_ACTIVE", false)), contentsCalls)
        }

    @Test
    fun vlPrefixedPlaylistId_isNormalizedAndReusesLegacyRow() =
        runTest {
            assertEquals("PLabc123", normalizeRemotePlaylistBrowseId("  VLPLabc123  "))
            assertEquals("PLabc123", normalizeRemotePlaylistBrowseId("PLabc123"))
            assertEquals("LM", normalizeRemotePlaylistBrowseId("VLLM"))

            val store = FakePlaylistFollowStore()
            store.putPlaylist(
                PlaylistEntity(
                    id = "LP_LEGACY_VL",
                    name = "Legacy",
                    browseId = "VLPLabc123",
                    isEditable = false,
                    bookmarkedAt = null,
                ),
            )

            val updated =
                toggleRemotePlaylistInTx(
                    dao = store.dao,
                    playlist = samplePlaylistItem(id = "VLPLabc123", title = "Legacy Updated"),
                    songs = listOf(sampleSongItem("vid1", "One")),
                    enqueuePlaylistLike = { _, _, _ -> },
                    enqueueContents = { _, _, _ -> },
                )

            assertEquals("LP_LEGACY_VL", updated.id)
            assertEquals("PLabc123", updated.browseId)
            assertEquals(1, store.playlistCount())
            assertEquals(listOf("vid1"), store.songIdsFor("LP_LEGACY_VL"))
        }

    @Test
    fun parseRemoteSongCount_handlesLocalizedThousandsSeparators() {
        assertEquals(1631, parseRemoteSongCount("1,631 songs"))
        assertEquals(2145, parseRemoteSongCount("2.145 brani"))
        assertEquals(1631, parseRemoteSongCount("1 631 titres"))
        assertEquals(1234, parseRemoteSongCount("1\u00A0234 brani"))
        assertEquals(500, parseRemoteSongCount("500+ songs"))
        assertEquals(100, parseRemoteSongCount("100 brani"))
        assertEquals(100, parseRemoteSongCount("100 2024"))
        assertEquals(1, parseRemoteSongCount("1.2K"))
        assertEquals(3, parseRemoteSongCount("3.5 hours"))
        assertNull(parseRemoteSongCount(null))
        assertNull(parseRemoteSongCount("No songs"))
    }

    @Test
    fun reFollowPartialNonEditablePlaylistWithoutHasMoreFlag_stillEnqueuesContents() =
        runTest {
            val store = FakePlaylistFollowStore()
            store.putPlaylist(
                PlaylistEntity(
                    id = "LP_PARTIAL",
                    name = "Big Mix",
                    browseId = "PL_PARTIAL",
                    isEditable = false,
                    remoteSongCount = 1500,
                    bookmarkedAt = null,
                ),
            )
            seedPlaylistTracks(
                dao = store.dao,
                playlistId = "LP_PARTIAL",
                songs = listOf(sampleSongItem("vid1", "Track 1", setVideoId = "s1")),
            )

            val contentsCalls = mutableListOf<Triple<String, String, Boolean>>()
            val updated =
                toggleRemotePlaylistInTx(
                    dao = store.dao,
                    playlist = samplePlaylistItem(id = "PL_PARTIAL", title = "Big Mix", countText = "1,500 songs"),
                    songs = emptyList(),
                    hasMoreSongs = false,
                    enqueuePlaylistLike = { _, _, _ -> },
                    enqueueContents = { remoteId, localId, desired ->
                        contentsCalls += Triple(remoteId, localId, desired)
                    },
                )

            assertNotNull(updated.bookmarkedAt)
            assertEquals(1500, updated.remoteSongCount)
            assertEquals(listOf(Triple("PL_PARTIAL", "LP_PARTIAL", true)), contentsCalls)

            // Re-following a partial non-editable playlist with page-1 songs fills missing page-1 tracks
            // before page-2 streaming resumes.
            val store2 = FakePlaylistFollowStore()
            store2.putPlaylist(
                PlaylistEntity(
                    id = "LP_PARTIAL_P1",
                    name = "Partial Page 1",
                    browseId = "PL_PARTIAL_P1",
                    isEditable = false,
                    remoteSongCount = 200,
                    bookmarkedAt = null,
                ),
            )
            seedPlaylistTracks(
                dao = store2.dao,
                playlistId = "LP_PARTIAL_P1",
                songs = listOf(sampleSongItem("vid1", "Track 1", setVideoId = "s1")),
            )
            val page1Full =
                listOf(
                    sampleSongItem("vid1", "Track 1", setVideoId = "s1"),
                    sampleSongItem("vid2", "Track 2", setVideoId = "s2"),
                )
            toggleRemotePlaylistInTx(
                dao = store2.dao,
                playlist = samplePlaylistItem(id = "PL_PARTIAL_P1", title = "Partial Page 1", countText = "200 songs"),
                songs = page1Full,
                hasMoreSongs = true,
                enqueuePlaylistLike = { _, _, _ -> },
                enqueueContents = { _, _, _ -> },
            )
            assertEquals(listOf("vid1", "vid2"), store2.songIdsFor("LP_PARTIAL_P1"))
        }

    @Test
    fun streamRemotePlaylistContents_skipsPage1WhenInitialContinuationSucceeds_andFallsBackWhenExpired() =
        runTest {
            val store = FakePlaylistFollowStore()
            store.putPlaylist(
                PlaylistEntity(
                    id = "LP_STREAM",
                    name = "Streamed",
                    browseId = "PL_STREAM",
                    isEditable = false,
                    bookmarkedAt = LocalDateTime.of(2026, 12, 22, 12, 0),
                ),
            )
            val page1 = listOf(sampleSongItem("v1", "S1", "s1"), sampleSongItem("v2", "S2", "s2"))
            val page2 = listOf(sampleSongItem("v3", "S3", "s3"), sampleSongItem("v4", "S4", "s4"))
            val page3 = listOf(sampleSongItem("v5", "S5", "s5"))
            seedPlaylistTracks(store.dao, "LP_STREAM", page1)

            // 1. Happy path: valid initialContinuation skips fetchFirstPage.
            var firstPageCalls = 0
            streamRemotePlaylistContents(
                hasSeededEntries = { store.entriesFor("LP_STREAM").isNotEmpty() },
                initialContinuation = "cont-2",
                fetchFirstPage = {
                    firstPageCalls++
                    PlaylistPage(samplePlaylistItem("PL_STREAM", "Streamed", "5 songs"), page1, "cont-2", null)
                },
                fetchNextPage = { token ->
                    when (token) {
                        "cont-2" -> PlaylistContinuationPage(page2, "cont-3")
                        "cont-3" -> PlaylistContinuationPage(page3, null)
                        else -> error("Unexpected token $token")
                    }
                },
                commitPage = { songs, _ ->
                    seedPlaylistTracks(store.dao, "LP_STREAM", songs, appendMissing = true)
                    true
                },
            )
            assertEquals(0, firstPageCalls)
            assertEquals(listOf("v1", "v2", "v3", "v4", "v5"), store.songIdsFor("LP_STREAM"))

            // 2. Expired initialContinuation (e.g. HTTP 400): falls back to fetchFirstPage without rejecting.
            val store2 = FakePlaylistFollowStore()
            store2.putPlaylist(
                PlaylistEntity(
                    id = "LP_EXPIRED",
                    name = "Expired",
                    browseId = "PL_EXPIRED",
                    isEditable = false,
                    bookmarkedAt = LocalDateTime.of(2026, 12, 22, 12, 0),
                ),
            )
            seedPlaylistTracks(store2.dao, "LP_EXPIRED", page1)
            var fallbackFirstPageCalls = 0
            streamRemotePlaylistContents(
                hasSeededEntries = { store2.entriesFor("LP_EXPIRED").isNotEmpty() },
                initialContinuation = "expired-token",
                fetchFirstPage = {
                    fallbackFirstPageCalls++
                    PlaylistPage(samplePlaylistItem("PL_EXPIRED", "Expired", "5 songs"), page1, "fresh-2", null)
                },
                fetchNextPage = { token ->
                    when (token) {
                        "expired-token" -> throw IllegalStateException("HTTP 400 expired continuation")
                        "fresh-2" -> PlaylistContinuationPage(page2, "fresh-3")
                        "fresh-3" -> PlaylistContinuationPage(page3, null)
                        else -> error("Unexpected token $token")
                    }
                },
                commitPage = { songs, _ ->
                    seedPlaylistTracks(store2.dao, "LP_EXPIRED", songs, appendMissing = true)
                    true
                },
            )
            assertEquals(1, fallbackFirstPageCalls)
            assertEquals(listOf("v1", "v2", "v3", "v4", "v5"), store2.songIdsFor("LP_EXPIRED"))
        }

    @Test
    fun streamRemotePlaylistContents_retriesAfterMidStreamFailureWithoutDuplicates_andStopsOnUnfollow() =
        runTest {
            val store = FakePlaylistFollowStore()
            store.putPlaylist(
                PlaylistEntity(
                    id = "LP_RETRY",
                    name = "Retry",
                    browseId = "PL_RETRY",
                    isEditable = false,
                    bookmarkedAt = LocalDateTime.of(2026, 12, 22, 12, 0),
                ),
            )
            val page1 = listOf(sampleSongItem("v1", "S1", "s1"))
            val page2 = listOf(sampleSongItem("v2", "S2", "s2"))
            val page3 = listOf(sampleSongItem("v3", "S3", "s3"))

            // First attempt fails on page 3 after committing pages 1 and 2.
            var failedOnce = false
            try {
                streamRemotePlaylistContents(
                    hasSeededEntries = { false },
                    initialContinuation = null,
                    fetchFirstPage = {
                        PlaylistPage(samplePlaylistItem("PL_RETRY", "Retry", "3 songs"), page1, "c2", null)
                    },
                    fetchNextPage = { token ->
                        when (token) {
                            "c2" -> PlaylistContinuationPage(page2, "c3")
                            "c3" -> throw IOException("network drop")
                            else -> error("Unexpected $token")
                        }
                    },
                    commitPage = { songs, _ ->
                        seedPlaylistTracks(store.dao, "LP_RETRY", songs, appendMissing = true)
                        true
                    },
                )
            } catch (_: IOException) {
                failedOnce = true
            }
            assertTrue(failedOnce)
            assertEquals(listOf("v1", "v2"), store.songIdsFor("LP_RETRY"))

            // Retry from page 1 appends only page 3 with zero duplicates.
            streamRemotePlaylistContents(
                hasSeededEntries = { true },
                initialContinuation = null,
                fetchFirstPage = {
                    PlaylistPage(samplePlaylistItem("PL_RETRY", "Retry", "3 songs"), page1, "c2", null)
                },
                fetchNextPage = { token ->
                    when (token) {
                        "c2" -> PlaylistContinuationPage(page2, "c3")
                        "c3" -> PlaylistContinuationPage(page3, null)
                        else -> error("Unexpected $token")
                    }
                },
                commitPage = { songs, _ ->
                    seedPlaylistTracks(store.dao, "LP_RETRY", songs, appendMissing = true)
                    true
                },
            )
            assertEquals(listOf("v1", "v2", "v3"), store.songIdsFor("LP_RETRY"))
            assertEquals(listOf(0, 1, 2), store.entriesFor("LP_RETRY").map { it.position })

            // Unfollow mid-stream (commitPage returns false) halts further continuation calls immediately.
            var nextPageCalls = 0
            streamRemotePlaylistContents(
                hasSeededEntries = { false },
                initialContinuation = null,
                fetchFirstPage = {
                    PlaylistPage(samplePlaylistItem("PL_RETRY", "Retry", "3 songs"), page1, "c2", null)
                },
                fetchNextPage = {
                    nextPageCalls++
                    PlaylistContinuationPage(page2, "c3")
                },
                commitPage = { _, _ -> false },
            )
            assertEquals(0, nextPageCalls)
        }

    @Test
    fun resolveSongsToSeed_deduplicatesByEntryKeyEvenWhenHideVideoFilteredPage1() {
        // Simulate page 1 where vid2 was filtered out by HideVideoKey on OnlinePlaylistScreen,
        // leaving only vid1 and vid3 seeded before CONTENTS streams the unfiltered playlist.
        val existingEntries =
            listOf(
                PlaylistSongMap(id = 1, playlistId = "LP1", songId = "vid1", position = 0, setVideoId = "s1"),
                PlaylistSongMap(id = 2, playlistId = "LP1", songId = "vid3", position = 1, setVideoId = "s3"),
            )
        val incoming =
            listOf(
                sampleSongItem("vid1", "One", setVideoId = "s1"),
                sampleSongItem("vid2", "Video Two", setVideoId = "s2"),
                sampleSongItem("vid3", "Three", setVideoId = "s3"),
                sampleSongItem("vid4", "Four", setVideoId = "s4"),
            )
        assertTrue(
            resolveSongsToSeed(
                existingEntries = existingEntries,
                incomingSongs = incoming,
                appendMissing = false,
            ).isEmpty(),
        )
        assertEquals(
            listOf("vid2", "vid4"),
            resolveSongsToSeed(
                existingEntries = existingEntries,
                incomingSongs = incoming,
                appendMissing = true,
            ).map { it.id },
        )
    }

    @Test
    fun onDemandPlaylistSyncSessionPolicy_allowsAnonymousAndSyncOffWhileProtectingAccountSwitches() {
        // Explicit/on-demand sync (allowAnonymous = true): works logged out or with YTM sync off
        // as long as the real account identity didn't drift mid-fetch.
        assertTrue(
            shouldAllowPlaylistSyncSession(
                allowAnonymous = true,
                syncStillEnabled = false,
                refreshAccount = null,
                sessionIsCurrent = false,
                identityIsCurrent = true,
            ),
        )
        // Explicit/on-demand sync when YTM sync is off (refreshAccount == null) MUST abort if real
        // account identity changed mid-fetch (e.g. account switch or login while YtmSyncKey == false).
        assertFalse(
            shouldAllowPlaylistSyncSession(
                allowAnonymous = true,
                syncStillEnabled = false,
                refreshAccount = null,
                sessionIsCurrent = false,
                identityIsCurrent = false,
            ),
        )
        // Explicit/on-demand sync when logged in: succeeds if account hasn't changed.
        assertTrue(
            shouldAllowPlaylistSyncSession(
                allowAnonymous = true,
                syncStillEnabled = true,
                refreshAccount = "acct-hash",
                sessionIsCurrent = true,
                identityIsCurrent = true,
            ),
        )
        // Explicit/on-demand sync when logged in: aborts if user switched accounts mid-fetch.
        assertFalse(
            shouldAllowPlaylistSyncSession(
                allowAnonymous = true,
                syncStillEnabled = true,
                refreshAccount = "acct-hash",
                sessionIsCurrent = false,
                identityIsCurrent = false,
            ),
        )
        // Background sync (allowAnonymous = false): remains strictly gated on signed-in + sync enabled.
        assertFalse(
            shouldAllowPlaylistSyncSession(
                allowAnonymous = false,
                syncStillEnabled = true,
                refreshAccount = null,
                sessionIsCurrent = false,
            ),
        )
        assertFalse(
            shouldAllowPlaylistSyncSession(
                allowAnonymous = false,
                syncStillEnabled = false,
                refreshAccount = "acct-hash",
                sessionIsCurrent = true,
            ),
        )
        assertTrue(
            shouldAllowPlaylistSyncSession(
                allowAnonymous = false,
                syncStillEnabled = true,
                refreshAccount = "acct-hash",
                sessionIsCurrent = true,
            ),
        )
    }

    @Test
    fun streamRemotePlaylistContents_sectionFallbackPropagatesErrorsAfterRealPagination_andRethrowsRetryableInitialError() =
        runTest {
            val store = FakePlaylistFollowStore()
            store.putPlaylist(
                PlaylistEntity(
                    id = "LP_FALLBACK",
                    name = "Fallback",
                    browseId = "PL_FALLBACK",
                    isEditable = false,
                    bookmarkedAt = LocalDateTime.of(2026, 12, 22, 12, 0),
                ),
            )
            val p1 = listOf(sampleSongItem("v1", "S1", "s1"))
            val p2 = listOf(sampleSongItem("v2", "S2", "s2"))

            // 1. Section fallback with zero tracks on page 2 stops cleanly without throwing.
            streamRemotePlaylistContents(
                hasSeededEntries = { false },
                initialContinuation = null,
                fetchFirstPage = {
                    PlaylistPage(samplePlaylistItem("PL_FALLBACK", "Fallback", "1 song"), p1, null, "sec-suggestions")
                },
                fetchNextPage = { PlaylistContinuationPage(emptyList(), "sec-next") },
                commitPage = { songs, _ ->
                    seedPlaylistTracks(store.dao, "LP_FALLBACK", songs, appendMissing = true)
                    true
                },
            )
            assertEquals(listOf("v1"), store.songIdsFor("LP_FALLBACK"))

            // 2. Once section fallback yields tracks on page 2, a failure on page 3 MUST throw (no silent truncation).
            val failure =
                runCatching {
                    streamRemotePlaylistContents(
                        hasSeededEntries = { false },
                        initialContinuation = null,
                        fetchFirstPage = {
                            PlaylistPage(samplePlaylistItem("PL_FALLBACK", "Fallback", "3 songs"), p1, null, "sec-p2")
                        },
                        fetchNextPage = { token ->
                            when (token) {
                                "sec-p2" -> PlaylistContinuationPage(p2, "sec-p3")
                                "sec-p3" -> throw IOException("network drop on page 3")
                                else -> error("Unexpected $token")
                            }
                        },
                        commitPage = { songs, _ ->
                            seedPlaylistTracks(store.dao, "LP_FALLBACK", songs, appendMissing = true)
                            true
                        },
                    )
                }.exceptionOrNull()
            assertTrue("Expected IOException after real multi-page pagination confirmed", failure is IOException)
            assertEquals(listOf("v1", "v2"), store.songIdsFor("LP_FALLBACK"))

            // 3. Retryable error on initialContinuation rethrows without wasting a redundant fetchFirstPage call.
            var firstPageCalls = 0
            val initialFailure =
                runCatching {
                    streamRemotePlaylistContents(
                        hasSeededEntries = { true },
                        initialContinuation = "cont-2",
                        fetchFirstPage = {
                            firstPageCalls++
                            PlaylistPage(samplePlaylistItem("PL_FALLBACK", "Fallback", "3 songs"), p1, "cont-2", null)
                        },
                        fetchNextPage = { throw IOException("transient offline") },
                        commitPage = { _, _ -> true },
                    )
                }.exceptionOrNull()
            assertTrue(initialFailure is IOException)
            assertEquals(0, firstPageCalls)

            // 4. Hitting 500 pages with a non-null continuation throws instead of silently truncating.
            val limitFailure =
                runCatching {
                    var idx = 0
                    streamRemotePlaylistContents(
                        hasSeededEntries = { false },
                        initialContinuation = null,
                        fetchFirstPage = {
                            PlaylistPage(samplePlaylistItem("PL_FALLBACK", "Fallback", "99999 songs"), p1, "page-1", null)
                        },
                        fetchNextPage = {
                            idx++
                            PlaylistContinuationPage(
                                songs = listOf(sampleSongItem("t$idx", "T$idx", "set$idx")),
                                continuation = "page-${idx + 1}",
                            )
                        },
                        commitPage = { _, _ -> true },
                    )
                }.exceptionOrNull()
            assertNotNull("Exceeding 500 pages must fail explicitly instead of silently truncating", limitFailure)
        }

    @Test
    fun matchesNormalizedPlaylistBrowseId_handlesVlPrefixesForCanApply() {
        assertTrue(matchesNormalizedPlaylistBrowseId("PLabc123", "PLabc123"))
        assertTrue(matchesNormalizedPlaylistBrowseId("VLPLabc123", "PLabc123"))
        assertTrue(matchesNormalizedPlaylistBrowseId("PLabc123", "VLPLabc123"))
        assertTrue(matchesNormalizedPlaylistBrowseId("  VLPLabc123 ", "  PLabc123 "))
        assertFalse(matchesNormalizedPlaylistBrowseId("PLother", "PLabc123"))
        assertFalse(matchesNormalizedPlaylistBrowseId(null, "PLabc123"))
        assertFalse(matchesNormalizedPlaylistBrowseId("", "PLabc123"))
    }

    @Test
    fun clearPendingPlaylistContentsInTx_clearsPendingLocalContentsAndContinuationsOnRemove() =
        runTest {
            val store = FakePlaylistFollowStore()
            val pendingContinuations = mutableMapOf("rev-1" to "cont-page-2", "rev-other" to "cont-keep")
            store.pendingMutations["PL_DEL"] =
                LibraryMutation(
                    account = "",
                    target = "contents",
                    targetId = "PL_DEL",
                    localId = "LP_DEL",
                    desired = true,
                    revision = "rev-1",
                    createdAt = 1_000L,
                    completedAt = null,
                )
            store.pendingMutations["PL_KEEP"] =
                LibraryMutation(
                    account = "",
                    target = "contents",
                    targetId = "PL_KEEP",
                    localId = "LP_KEEP",
                    desired = true,
                    revision = "rev-other",
                    createdAt = 1_000L,
                    completedAt = null,
                )

            val cleared =
                clearPendingPlaylistContentsInTx(
                    dao = store.dao,
                    playlistId = "LP_DEL",
                    browseId = "VLPL_DEL",
                    pendingContinuations = pendingContinuations,
                    completedAt = 5_000L,
                )

            assertEquals(1, cleared)
            assertFalse("rev-1" in pendingContinuations)
            assertEquals("cont-keep", pendingContinuations["rev-other"])
            assertEquals(false, store.pendingMutations["PL_DEL"]?.desired)
            assertEquals(5_000L, store.pendingMutations["PL_DEL"]?.completedAt)
            assertEquals(true, store.pendingMutations["PL_KEEP"]?.desired)
            assertNull(store.pendingMutations["PL_KEEP"]?.completedAt)
        }

    @Test
    fun adoptReadOnlyPlaylistAsLocalInTx_detachesSharedYouTubePlaylistAndClearsRemoteBindings() =
        runTest {
            val store = FakePlaylistFollowStore()
            val nowTime = LocalDateTime.of(2026, 12, 30, 15, 0)
            val shared =
                PlaylistEntity(
                    id = "LP_SHARED",
                    name = "mix 1",
                    browseId = "VLPL_SHARED_123",
                    thumbnailUrl = "https://example.com/cover.jpg",
                    isEditable = false,
                    bookmarkedAt = LocalDateTime.of(2026, 12, 29, 10, 0),
                    remoteSongCount = 176,
                    playEndpointParams = "play_p",
                    shuffleEndpointParams = "shuf_p",
                    radioEndpointParams = "rad_p",
                    isAutoSync = true,
                    isHidden = true,
                )
            store.putPlaylist(shared)
            seedPlaylistTracks(
                dao = store.dao,
                playlistId = "LP_SHARED",
                songs =
                    listOf(
                        sampleSongItem("vid1", "Song 1", setVideoId = "set-1"),
                        sampleSongItem("vid2", "Song 2", setVideoId = "set-2"),
                    ),
            )
            val pendingContinuations = mutableMapOf("rev-stream" to "cont-2")
            store.pendingMutations["PL_SHARED_123"] =
                LibraryMutation(
                    account = "",
                    target = "contents",
                    targetId = "PL_SHARED_123",
                    localId = "LP_SHARED",
                    desired = true,
                    revision = "rev-stream",
                    createdAt = 1_000L,
                    completedAt = null,
                )
            val unbookmarked = mutableListOf<Pair<String, String>>()

            val adopted =
                adoptReadOnlyPlaylistAsLocalInTx(
                    dao = store.dao,
                    playlist = shared,
                    nowTime = nowTime,
                    completedAt = 9_000L,
                    pendingContinuations = pendingContinuations,
                    enqueuePlaylistUnbookmark = { remoteId, localId -> unbookmarked += remoteId to localId },
                )

            assertNull(adopted.browseId)
            assertTrue(adopted.isEditable)
            assertNotNull(adopted.bookmarkedAt)
            assertFalse(adopted.isAutoSync)
            assertFalse(adopted.isHidden)
            assertNull(adopted.remoteSongCount)
            assertNull(adopted.playEndpointParams)
            assertNull(adopted.shuffleEndpointParams)
            assertNull(adopted.radioEndpointParams)
            assertEquals("https://example.com/cover.jpg", adopted.thumbnailUrl)
            assertEquals(listOf("PL_SHARED_123" to "LP_SHARED"), unbookmarked)
            assertTrue(pendingContinuations.isEmpty())
            assertEquals(9_000L, store.pendingMutations["PL_SHARED_123"]?.completedAt)
            assertTrue(store.entriesFor("LP_SHARED").all { it.setVideoId == null })
            assertEquals(listOf("vid1", "vid2"), store.songIdsFor("LP_SHARED"))
        }

    @Test
    fun adoptReadOnlyPlaylistAsLocalInTx_autoSavesUnbookmarkedPlaylistWithoutRemoteUnbookmark() =
        runTest {
            val store = FakePlaylistFollowStore()
            val nowTime = LocalDateTime.of(2026, 12, 30, 15, 5)
            val unbookmarkedShared =
                PlaylistEntity(
                    id = "LP_AUTOSYNC_ONLY",
                    name = "Shared Link",
                    browseId = "PL_UNBOOKMARKED",
                    isEditable = false,
                    bookmarkedAt = null,
                    isAutoSync = true,
                )
            store.putPlaylist(unbookmarkedShared)
            val unbookmarkedCalls = mutableListOf<Pair<String, String>>()

            val adopted =
                adoptReadOnlyPlaylistAsLocalInTx(
                    dao = store.dao,
                    playlist = unbookmarkedShared,
                    nowTime = nowTime,
                    completedAt = 9_500L,
                    pendingContinuations = mutableMapOf(),
                    enqueuePlaylistUnbookmark = { remoteId, localId -> unbookmarkedCalls += remoteId to localId },
                )

            assertNull(adopted.browseId)
            assertTrue(adopted.isEditable)
            assertEquals(nowTime, adopted.bookmarkedAt)
            assertFalse(adopted.isAutoSync)
            assertTrue(unbookmarkedCalls.isEmpty())
        }

    @Test
    fun guard_libraryActionsAndOnlinePlaylistFlowPreventEmptyFollowRegression() {
        val libraryActions = locate("app/vibra/library/LibraryActions.kt").readText()
        assertFalse(
            "LibraryActions must not compare in-memory bookmarkedAt against Room-truncated bookmarkedAt",
            libraryActions.contains("current.bookmarkedAt == created.bookmarkedAt"),
        )

        val onlinePlaylistScreen =
            locate("moe/rukamori/archivetune/ui/screens/playlist/OnlinePlaylistScreen.kt").readText()
        assertTrue(
            "OnlinePlaylistScreen must use atomic viewModel.saveSnapshot() when saving a playlist",
            onlinePlaylistScreen.contains("val snapshot = viewModel.saveSnapshot()") &&
                onlinePlaylistScreen.contains("hasMoreSongs = snapshot.continuation != null"),
        )

        val playlistMenu =
            locate("moe/rukamori/archivetune/ui/menu/YouTubePlaylistMenu.kt").readText()
        assertTrue(
            "YouTubePlaylistMenu must pass hasMoreSongs when saving a playlist",
            playlistMenu.contains("hasMoreSongs = continuation != null"),
        )
    }

    private fun locate(relativePath: String): File =
        listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
        ).firstOrNull { it.isFile } ?: error("Could not locate $relativePath")

    private fun samplePlaylistItem(
        id: String,
        title: String,
        countText: String? = null,
    ): PlaylistItem =
        PlaylistItem(
            id = id,
            title = title,
            author = Artist(name = "Creator", id = "UC123"),
            songCountText = countText,
            thumbnail = "https://example.com/thumb.jpg",
            playEndpoint = null,
            shuffleEndpoint = null,
            radioEndpoint = null,
            isEditable = false,
        )

    private fun sampleSongItem(
        id: String,
        title: String,
        setVideoId: String? = null,
    ): SongItem =
        SongItem(
            id = id,
            title = title,
            artists = listOf(Artist(name = "Artist", id = "UC_ARTIST")),
            thumbnail = "https://example.com/$id.jpg",
            duration = 180,
            setVideoId = setVideoId,
        )

    /**
     * In-memory [DatabaseDao] proxy that faithfully round-trips [PlaylistEntity] timestamps through
     * Room's [Converters] (millisecond truncation), exercising the exact Android 17 / JVM 9+ failure mode.
     */
    private class FakePlaylistFollowStore {
        private val converters = Converters()
        private val playlistsById = linkedMapOf<String, PlaylistEntity>()
        private val songsById = linkedMapOf<String, MediaMetadata>()
        private val entries = mutableListOf<PlaylistSongMap>()
        val pendingMutations = linkedMapOf<String, LibraryMutation>()
        private var nextMapId = 1

        fun putPlaylist(entity: PlaylistEntity) {
            playlistsById[entity.id] = roundTrip(entity)
        }

        fun playlistCount(): Int = playlistsById.size

        fun entriesFor(playlistId: String): List<PlaylistSongMap> =
            entries.filter { it.playlistId == playlistId }.sortedBy { it.position }

        fun songIdsFor(playlistId: String): List<String> = entriesFor(playlistId).map { it.songId }

        private fun roundTrip(entity: PlaylistEntity): PlaylistEntity =
            entity.copy(
                createdAt = converters.fromTimestamp(converters.dateToTimestamp(entity.createdAt)),
                lastUpdateTime = converters.fromTimestamp(converters.dateToTimestamp(entity.lastUpdateTime)),
                bookmarkedAt = converters.fromTimestamp(converters.dateToTimestamp(entity.bookmarkedAt)),
            )

        val dao: DatabaseDao =
            Proxy.newProxyInstance(
                DatabaseDao::class.java.classLoader,
                arrayOf(DatabaseDao::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "playlistEntityByBrowseId" -> {
                        val browseId = args[0] as String
                        playlistsById.values.firstOrNull { it.browseId == browseId }
                    }

                    "getPlaylistById" -> {
                        val id = args[0] as String
                        playlistsById[id]?.let { entity ->
                            Playlist(
                                playlist = entity,
                                songCount = entriesFor(id).size,
                                songThumbnails = emptyList(),
                            )
                        }
                    }

                    "playlistSongIdsForAutoDownload" -> {
                        val id = args[0] as String
                        songIdsFor(id)
                    }

                    "playlistEntries" -> {
                        val id = args[0] as String
                        entriesFor(id)
                    }

                    "libraryMutation" -> {
                        val targetId = args[2] as String
                        pendingMutations[targetId]
                    }

                    "pendingLibraryMutations" -> {
                        val account = args[0] as String
                        pendingMutations.values.filter {
                            it.account == account && it.completedAt == null && !it.rejected
                        }
                    }

                    "saveLibraryMutation" -> {
                        val mutation = args[0] as LibraryMutation
                        pendingMutations[mutation.targetId] = mutation
                        Unit
                    }

                    "insert" -> {
                        when (val first = args[0]) {
                            is PlaylistEntity -> {
                                if (first.id !in playlistsById) {
                                    putPlaylist(first)
                                }
                                Unit
                            }

                            is MediaMetadata -> {
                                songsById[first.id] = first
                                Unit
                            }

                            is PlaylistSongMap -> {
                                entries += first.copy(id = nextMapId++)
                                Unit
                            }

                            else -> throw UnsupportedOperationException("Unexpected insert(${first?.javaClass?.name})")
                        }
                    }

                    "update" -> {
                        when {
                            args.size == 1 && args[0] is PlaylistEntity -> {
                                putPlaylist(args[0] as PlaylistEntity)
                                Unit
                            }

                            args.size == 1 && args[0] is PlaylistSongMap -> {
                                val updated = args[0] as PlaylistSongMap
                                val idx = entries.indexOfFirst { it.id == updated.id }
                                if (idx >= 0) entries[idx] = updated
                                Unit
                            }

                            args.size == 2 && args[0] is PlaylistEntity && args[1] is PlaylistItem -> {
                                val entity = args[0] as PlaylistEntity
                                val item = args[1] as PlaylistItem
                                putPlaylist(
                                    entity.copy(
                                        name = item.title,
                                        browseId = item.id,
                                        thumbnailUrl = if (entity.hasLocalCustomCover) entity.thumbnailUrl else item.thumbnail,
                                        isEditable = item.isEditable,
                                        remoteSongCount = parseRemoteSongCount(item.songCountText),
                                        playEndpointParams = item.playEndpoint?.params,
                                        shuffleEndpointParams = item.shuffleEndpoint?.params,
                                        radioEndpointParams = item.radioEndpoint?.params,
                                    ),
                                )
                                Unit
                            }

                            else -> throw UnsupportedOperationException("Unexpected update(${args.map { it?.javaClass?.simpleName }})")
                        }
                    }

                    else -> throw UnsupportedOperationException("Unexpected DatabaseDao call: ${method.name}")
                }
            } as DatabaseDao
    }
}
