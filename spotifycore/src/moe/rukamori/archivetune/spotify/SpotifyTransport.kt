/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.spotify

import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.spotify.models.SpotifyPaging
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylist
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistTrack
import moe.rukamori.archivetune.spotify.models.SpotifySavedAlbum
import moe.rukamori.archivetune.spotify.models.SpotifySavedTrack
import moe.rukamori.archivetune.spotify.models.SpotifySearchResult
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import moe.rukamori.archivetune.spotify.models.SpotifyUser

/**
 * Thrown when Spotify returns HTTP 429 with a Retry-After window exceeding the
 * in-flight wait cap, or after exhausting retries. Callers persist the cooldown
 * timestamp and defer via WorkManager instead of blocking coroutines.
 */
class SpotifyRateLimitedException(
    val retryAfterSeconds: Long,
    message: String = "Spotify rate limited (retry after ${retryAfterSeconds}s)",
) : Exception(message)

/**
 * Runtime write-transport availability discovered for the current Spotify session.
 * When `sp_dc` tokens are restricted on a given route, that capability degrades
 * gracefully instead of failing in a loop.
 */
data class SpotifyWriteCapabilities(
    val libraryWrite: Boolean = true,
    val playlistCreate: Boolean = true,
    val playlistEdit: Boolean = true,
)

/**
 * Injectable Spotify network contract so sync, outbox, and fusion logic can be
 * tested deterministically without global mutable token state or live HTTP calls.
 */
interface SpotifyTransport {
    suspend fun me(): Result<SpotifyUser>

    suspend fun likedSongs(limit: Int = 50, offset: Int = 0): Result<SpotifyPaging<SpotifySavedTrack>>

    suspend fun myAlbums(limit: Int = 50, offset: Int = 0): Result<SpotifyPaging<SpotifySavedAlbum>>

    suspend fun myArtists(limit: Int = 50, offset: Int = 0): Result<SpotifyPaging<SpotifyArtist>>

    suspend fun myPlaylists(limit: Int = 50, offset: Int = 0): Result<SpotifyPaging<SpotifyPlaylist>>

    suspend fun playlist(playlistId: String): Result<SpotifyPlaylist>

    suspend fun playlistTracks(
        playlistId: String,
        limit: Int = 100,
        offset: Int = 0,
    ): Result<SpotifyPaging<SpotifyPlaylistTrack>>

    suspend fun topTracks(
        timeRange: String = "medium_term",
        limit: Int = 50,
        offset: Int = 0,
    ): Result<SpotifyPaging<SpotifyTrack>>

    suspend fun search(
        query: String,
        types: List<String> = listOf("track"),
        limit: Int = 20,
        offset: Int = 0,
    ): Result<SpotifySearchResult>

    suspend fun saveToLibrary(uris: List<String>): Result<Unit>

    suspend fun removeFromLibrary(uris: List<String>): Result<Unit>

    suspend fun createPlaylist(name: String, description: String = "", isPublic: Boolean = false): Result<SpotifyPlaylist>

    suspend fun renamePlaylist(playlistId: String, newName: String): Result<Unit>

    suspend fun addTracksToPlaylist(playlistId: String, trackUris: List<String>): Result<String?>

    suspend fun removeTracksFromPlaylist(
        playlistId: String,
        items: List<Spotify.PlaylistItemRef>,
        snapshotId: String? = null,
    ): Result<String?>

    suspend fun moveItemsInPlaylist(
        playlistId: String,
        uids: List<String>,
        beforeUid: String?,
        rangeStart: Int? = null,
        insertBefore: Int? = null,
        snapshotId: String? = null,
    ): Result<String?>

    suspend fun unfollowPlaylist(playlistId: String): Result<Unit>

    suspend fun tracksByIds(ids: List<String>): Result<List<SpotifyTrack>> = Result.success(emptyList())

    suspend fun home(sectionItemsLimit: Int = 10): Result<SpotifyHomeFeed> =
        Result.failure(UnsupportedOperationException("Spotify home feed not supported by this transport"))

    suspend fun newReleases(limit: Int = 20, offset: Int = 0): Result<SpotifyPaging<SpotifyAlbum>> =
        Result.failure(UnsupportedOperationException("Spotify new releases not supported by this transport"))

    suspend fun radioTracks(seedTrackUri: String, limit: Int = 25): Result<List<SpotifyTrack>> =
        Result.failure(UnsupportedOperationException("Spotify radio tracks not supported by this transport"))
}

/** Default production transport backed by [Spotify]. */
object SpotifyWebTransport : SpotifyTransport {
    override suspend fun me(): Result<SpotifyUser> = Spotify.me()

    override suspend fun likedSongs(limit: Int, offset: Int): Result<SpotifyPaging<SpotifySavedTrack>> =
        Spotify.likedSongs(limit = limit, offset = offset)

    override suspend fun myAlbums(limit: Int, offset: Int): Result<SpotifyPaging<SpotifySavedAlbum>> =
        Spotify.myAlbums(limit = limit, offset = offset)

    override suspend fun myArtists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyArtist>> =
        Spotify.myArtists(limit = limit, offset = offset)

    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
        Spotify.myPlaylists(limit = limit, offset = offset)

    override suspend fun playlist(playlistId: String): Result<SpotifyPlaylist> =
        Spotify.playlist(playlistId)

    override suspend fun playlistTracks(
        playlistId: String,
        limit: Int,
        offset: Int,
    ): Result<SpotifyPaging<SpotifyPlaylistTrack>> =
        Spotify.playlistTracks(playlistId = playlistId, limit = limit, offset = offset)

    override suspend fun topTracks(
        timeRange: String,
        limit: Int,
        offset: Int,
    ): Result<SpotifyPaging<SpotifyTrack>> =
        Spotify.topTracks(timeRange = timeRange, limit = limit, offset = offset)

    override suspend fun search(
        query: String,
        types: List<String>,
        limit: Int,
        offset: Int,
    ): Result<SpotifySearchResult> =
        Spotify.search(query = query, types = types, limit = limit, offset = offset)

    override suspend fun saveToLibrary(uris: List<String>): Result<Unit> =
        Spotify.saveToLibraryAdaptive(uris)

    override suspend fun removeFromLibrary(uris: List<String>): Result<Unit> =
        Spotify.removeFromLibraryAdaptive(uris)

    override suspend fun createPlaylist(
        name: String,
        description: String,
        isPublic: Boolean,
    ): Result<SpotifyPlaylist> =
        Spotify.createPlaylistAdaptive(name = name, description = description, isPublic = isPublic)

    override suspend fun renamePlaylist(playlistId: String, newName: String): Result<Unit> =
        Spotify.renamePlaylistAdaptive(playlistId = playlistId, newName = newName)

    override suspend fun addTracksToPlaylist(playlistId: String, trackUris: List<String>): Result<String?> =
        Spotify.addTracksToPlaylistAdaptive(playlistId = playlistId, trackUris = trackUris)

    override suspend fun removeTracksFromPlaylist(
        playlistId: String,
        items: List<Spotify.PlaylistItemRef>,
        snapshotId: String?,
    ): Result<String?> =
        Spotify.removeTracksFromPlaylistAdaptive(playlistId = playlistId, items = items, snapshotId = snapshotId)

    override suspend fun moveItemsInPlaylist(
        playlistId: String,
        uids: List<String>,
        beforeUid: String?,
        rangeStart: Int?,
        insertBefore: Int?,
        snapshotId: String?,
    ): Result<String?> =
        Spotify.moveItemsInPlaylistAdaptive(
            playlistId = playlistId,
            uids = uids,
            beforeUid = beforeUid,
            rangeStart = rangeStart,
            insertBefore = insertBefore,
            snapshotId = snapshotId,
        )

    override suspend fun unfollowPlaylist(playlistId: String): Result<Unit> =
        Spotify.removeFromLibraryAdaptive(listOf("spotify:playlist:$playlistId"))

    override suspend fun tracksByIds(ids: List<String>): Result<List<SpotifyTrack>> =
        Spotify.tracksByIds(ids)

    override suspend fun home(sectionItemsLimit: Int): Result<SpotifyHomeFeed> =
        Spotify.home(sectionItemsLimit = sectionItemsLimit)

    override suspend fun newReleases(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyAlbum>> =
        Spotify.newReleases(limit = limit, offset = offset).map { it.albums ?: SpotifyPaging() }

    override suspend fun radioTracks(seedTrackUri: String, limit: Int): Result<List<SpotifyTrack>> =
        Spotify.spclientRadioTracks(seedTrackUri = seedTrackUri, limit = limit)
}
