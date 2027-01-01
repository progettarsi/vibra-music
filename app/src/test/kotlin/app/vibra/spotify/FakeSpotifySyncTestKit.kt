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
import moe.rukamori.archivetune.db.entities.AlbumEntity
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.pages.AlbumPage
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.spotify.Spotify
import moe.rukamori.archivetune.spotify.SpotifyTransport
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyPaging
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylist
import moe.rukamori.archivetune.spotify.models.SpotifyPlaylistTrack
import moe.rukamori.archivetune.spotify.models.SpotifySavedAlbum
import moe.rukamori.archivetune.spotify.models.SpotifySavedTrack
import moe.rukamori.archivetune.spotify.models.SpotifySearchResult
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import moe.rukamori.archivetune.spotify.models.SpotifyUser
import java.util.concurrent.atomic.AtomicLong

/** Thread-safe in-memory [SpotifySyncStore] backing deterministic end-to-end sync/outbox tests. */
internal class FakeSpotifySyncStore : SpotifySyncStore {
    val playlistLinks = mutableListOf<SpotifyPlaylistLink>()
    val remoteStates = mutableListOf<SpotifyRemoteState>()
    val matchCache = mutableMapOf<Pair<String, String>, SpotifyMatchCache>()
    val libraryOutbox = mutableMapOf<Triple<String, String, String>, SpotifyLibraryOutbox>()
    val playlistOutbox = mutableListOf<SpotifyPlaylistOutbox>()
    private val nextOutboxId = AtomicLong(1L)

    val artists = mutableMapOf<String, ArtistEntity>()
    val albums = mutableMapOf<String, AlbumEntity>()
    val songs = mutableMapOf<String, SongEntity>()
    val songLookups = mutableMapOf<String, SpotifySyncStore.LocalSongLookup>()
    val playlists = mutableMapOf<String, PlaylistEntity>()
    val playlistEntriesMap = mutableMapOf<String, MutableList<PlaylistSongMap>>()
    val spotifyImports = mutableListOf<SpotifyImportMap>()

    override suspend fun <R> withTransaction(block: suspend SpotifySyncStore.() -> R): R = block(this)

    override suspend fun playlistLinkBySpotifyId(accountId: String, spotifyPlaylistId: String): SpotifyPlaylistLink? =
        synchronized(this) {
            playlistLinks.firstOrNull { it.accountId == accountId && it.spotifyPlaylistId == spotifyPlaylistId }
        }

    override suspend fun playlistLinkByLocalId(accountId: String, localPlaylistId: String): SpotifyPlaylistLink? =
        synchronized(this) {
            playlistLinks.firstOrNull { it.accountId == accountId && it.localPlaylistId == localPlaylistId && !it.unlinkedByUser }
        }

    override suspend fun activeLinkedLocalPlaylistIds(accountId: String): List<String> =
        synchronized(this) {
            playlistLinks.filter { it.accountId == accountId && !it.unlinkedByUser }.map { it.localPlaylistId }.distinct()
        }

    override suspend fun allActiveLinkedLocalPlaylistIds(): List<String> =
        synchronized(this) {
            playlistLinks.filter { !it.unlinkedByUser }.map { it.localPlaylistId }.distinct()
        }

    override suspend fun unlinkedLocalPlaylistIds(accountId: String): List<String> =
        synchronized(this) {
            playlistLinks.filter { it.accountId == accountId && it.unlinkedByUser }.map { it.localPlaylistId }.distinct()
        }

    override suspend fun hasAnyActivePlaylistLinkForLocal(localPlaylistId: String): Boolean =
        synchronized(this) {
            playlistLinks.any { it.localPlaylistId == localPlaylistId && !it.unlinkedByUser }
        }

    override suspend fun stalePlaylistLinks(accountId: String, syncId: Long): List<SpotifyPlaylistLink> =
        synchronized(this) {
            playlistLinks.filter { it.accountId == accountId && !it.unlinkedByUser && it.lastSeenSyncId < syncId }
        }

    override suspend fun upsertPlaylistLink(link: SpotifyPlaylistLink) {
        synchronized(this) {
            playlistLinks.removeAll { it.accountId == link.accountId && it.spotifyPlaylistId == link.spotifyPlaylistId }
            playlistLinks += link
        }
    }

    override suspend fun deletePlaylistLink(accountId: String, spotifyPlaylistId: String) {
        synchronized(this) {
            playlistLinks.removeAll { it.accountId == accountId && it.spotifyPlaylistId == spotifyPlaylistId }
        }
    }

    override suspend fun upsertRemoteState(row: SpotifyRemoteState) {
        synchronized(this) {
            remoteStates.removeAll {
                it.accountId == row.accountId &&
                    it.kind == row.kind &&
                    it.parentId == row.parentId &&
                    it.remoteKey == row.remoteKey
            }
            remoteStates += row
        }
    }

    override suspend fun upsertRemoteStates(rows: List<SpotifyRemoteState>) {
        rows.forEach { upsertRemoteState(it) }
    }

    override suspend fun remoteStatesInScope(accountId: String, kind: String, parentId: String): List<SpotifyRemoteState> =
        synchronized(this) {
            remoteStates
                .filter { it.accountId == accountId && it.kind == kind && it.parentId == parentId }
                .sortedBy { it.position }
        }

    override suspend fun countRemoteStatesInScope(accountId: String, kind: String, parentId: String): Int =
        remoteStatesInScope(accountId, kind, parentId).size

    override suspend fun staleRemoteStatesInScope(
        accountId: String,
        kind: String,
        parentId: String,
        syncId: Long,
    ): List<SpotifyRemoteState> =
        synchronized(this) {
            remoteStates.filter {
                it.accountId == accountId &&
                    it.kind == kind &&
                    it.parentId == parentId &&
                    it.lastSeenSyncId < syncId
            }
        }

    override suspend fun remoteStateByLocalId(accountId: String, kind: String, localId: String): SpotifyRemoteState? =
        synchronized(this) {
            remoteStates.firstOrNull { it.accountId == accountId && it.kind == kind && it.localId == localId }
        }

    override suspend fun hasAnyRemoteStateForLocal(kind: String, localId: String): Boolean =
        synchronized(this) {
            remoteStates.any { it.kind == kind && it.localId == localId }
        }

    override suspend fun deleteRemoteState(accountId: String, kind: String, parentId: String, remoteKey: String) {
        synchronized(this) {
            remoteStates.removeAll {
                it.accountId == accountId && it.kind == kind && it.parentId == parentId && it.remoteKey == remoteKey
            }
        }
    }

    override suspend fun deleteRemoteStatesInScope(accountId: String, kind: String, parentId: String) {
        synchronized(this) {
            remoteStates.removeAll { it.accountId == accountId && it.kind == kind && it.parentId == parentId }
        }
    }

    override suspend fun matchBySource(sourceKind: String, sourceId: String): SpotifyMatchCache? =
        synchronized(this) { matchCache[sourceKind to sourceId] }

    override suspend fun allMatchesForKind(sourceKind: String): List<SpotifyMatchCache> =
        synchronized(this) { matchCache.values.filter { it.sourceKind == sourceKind } }

    override suspend fun matchByLocal(sourceKind: String, localId: String): SpotifyMatchCache? =
        synchronized(this) {
            matchCache.values
                .filter { it.sourceKind == sourceKind && it.localId == localId }
                .sortedWith(compareByDescending<SpotifyMatchCache> { it.confidence }.thenByDescending { it.updatedAt })
                .firstOrNull()
        }

    override suspend fun upsertMatch(entry: SpotifyMatchCache) {
        synchronized(this) { matchCache[entry.sourceKind to entry.sourceId] = entry }
    }

    override suspend fun clearNegativeMatchCache() {
        synchronized(this) {
            matchCache.entries.forEach { (k, v) ->
                if (v.localId == null) matchCache[k] = v.copy(unmatchedUntil = 0L)
            }
        }
    }

    override suspend fun invalidateLowConfidenceTrackMatches(minConfidence: Double) {
        synchronized(this) {
            val keysToRemove =
                matchCache.entries
                    .filter { it.value.sourceKind == SpotifyMatchCache.KIND_TRACK && (it.value.localId == null || it.value.confidence < minConfidence) }
                    .map { it.key }
            keysToRemove.forEach { matchCache.remove(it) }
        }
    }

    override suspend fun upsertLibraryOutbox(row: SpotifyLibraryOutbox) {
        synchronized(this) { libraryOutbox[Triple(row.accountId, row.kind, row.localId)] = row }
    }

    override suspend fun libraryOutboxRow(accountId: String, kind: String, localId: String): SpotifyLibraryOutbox? =
        synchronized(this) { libraryOutbox[Triple(accountId, kind, localId)] }

    override suspend fun pendingLibraryOutbox(accountId: String): List<SpotifyLibraryOutbox> =
        synchronized(this) {
            libraryOutbox.values
                .filter { it.accountId == accountId && it.completedAt == null && !it.blocked }
                .sortedBy { it.createdAt }
        }

    override suspend fun countBlockedLibraryOutbox(accountId: String): Int =
        synchronized(this) {
            libraryOutbox.values.count { it.accountId == accountId && it.completedAt == null && it.blocked }
        }

    override suspend fun isLibraryItemProtected(accountId: String, kind: String, localId: String, since: Long): Boolean =
        synchronized(this) {
            libraryOutbox.values.any {
                it.accountId == accountId &&
                    it.kind == kind &&
                    it.localId == localId &&
                    !it.blocked &&
                    (it.completedAt == null || it.completedAt >= since)
            }
        }

    override suspend fun pruneCompletedLibraryOutbox(before: Long) {
        synchronized(this) {
            libraryOutbox.entries.removeIf { it.value.completedAt != null && it.value.completedAt!! < before }
        }
    }

    override suspend fun insertPlaylistOutbox(row: SpotifyPlaylistOutbox): Long =
        synchronized(this) {
            val id = if (row.id > 0L) row.id else nextOutboxId.getAndIncrement()
            playlistOutbox += row.copy(id = id)
            id
        }

    override suspend fun updatePlaylistOutbox(row: SpotifyPlaylistOutbox) {
        synchronized(this) {
            val idx = playlistOutbox.indexOfFirst { it.id == row.id }
            if (idx >= 0) playlistOutbox[idx] = row
        }
    }

    override suspend fun playlistOutboxById(id: Long): SpotifyPlaylistOutbox? =
        synchronized(this) { playlistOutbox.firstOrNull { it.id == id } }

    override suspend fun pendingPlaylistOutboxForPlaylist(accountId: String, localPlaylistId: String): List<SpotifyPlaylistOutbox> =
        synchronized(this) {
            playlistOutbox
                .filter { it.accountId == accountId && it.localPlaylistId == localPlaylistId && it.completedAt == null }
                .sortedBy { it.id }
        }

    override suspend fun pendingPlaylistOutbox(accountId: String): List<SpotifyPlaylistOutbox> =
        synchronized(this) {
            playlistOutbox
                .filter { it.accountId == accountId && it.completedAt == null && !it.blocked }
                .sortedBy { it.id }
        }

    override suspend fun countBlockedPlaylistOutbox(accountId: String): Int =
        synchronized(this) {
            playlistOutbox.count { it.accountId == accountId && it.completedAt == null && it.blocked }
        }

    override suspend fun isPlaylistProtected(
        accountId: String,
        localPlaylistId: String,
        spotifyPlaylistId: String?,
        since: Long,
    ): Boolean =
        synchronized(this) {
            playlistOutbox.any {
                it.accountId == accountId &&
                    (it.localPlaylistId == localPlaylistId || (spotifyPlaylistId != null && it.spotifyPlaylistId == spotifyPlaylistId)) &&
                    !it.blocked &&
                    (it.completedAt == null || it.completedAt >= since)
            }
        }

    override suspend fun pruneCompletedPlaylistOutbox(before: Long) {
        synchronized(this) {
            playlistOutbox.removeAll { it.completedAt != null && it.completedAt < before }
        }
    }

    override suspend fun catalogArtistEntities(): List<ArtistEntity> = synchronized(this) { artists.values.toList() }

    override suspend fun getArtistById(id: String): ArtistEntity? = synchronized(this) { artists[id] }

    override suspend fun insertArtist(artist: ArtistEntity) {
        synchronized(this) { artists[artist.id] = artist }
    }

    override suspend fun updateArtist(artist: ArtistEntity) {
        synchronized(this) { artists[artist.id] = artist }
    }

    override suspend fun artistName(artistId: String): String? = synchronized(this) { artists[artistId]?.name }

    override suspend fun catalogAlbumEntities(): List<AlbumEntity> = synchronized(this) { albums.values.toList() }

    override suspend fun albumArtistEntities(albumId: String): List<ArtistEntity> = emptyList()

    override suspend fun libraryAlbumEntity(albumId: String): AlbumEntity? = synchronized(this) { albums[albumId] }

    override suspend fun updateAlbum(album: AlbumEntity) {
        synchronized(this) { albums[album.id] = album }
    }

    override suspend fun insertAlbumPage(page: AlbumPage) {}

    override suspend fun albumLookupInfo(albumId: String): SpotifySyncStore.LocalAlbumLookup? = null

    override suspend fun allNonLocalSongsSnapshot(): List<SpotifyLibraryFusion.LocalSongCandidate> =
        synchronized(this) {
            songs.values.filterNot { it.isLocal }.map { s ->
                val lookup = songLookups[s.id]
                SpotifyLibraryFusion.LocalSongCandidate(
                    id = s.id,
                    title = s.title,
                    artist = lookup?.artists?.joinToString(" ").orEmpty(),
                    durationSec = s.duration.takeIf { it > 0 },
                )
            }
        }

    override suspend fun songExists(songId: String): Boolean = synchronized(this) { songId in songs }

    override suspend fun getSongEntity(songId: String): SongEntity? = synchronized(this) { songs[songId] }

    override suspend fun getSongLookupInfo(songId: String): SpotifySyncStore.LocalSongLookup? =
        synchronized(this) {
            songLookups[songId] ?: songs[songId]?.let {
                SpotifySyncStore.LocalSongLookup(
                    id = it.id,
                    title = it.title,
                    artists = emptyList(),
                    albumTitle = it.albumName,
                    durationSec = it.duration.takeIf { d -> d > 0 },
                )
            }
        }

    override suspend fun insertSongMetadata(metadata: MediaMetadata) {
        synchronized(this) {
            songs[metadata.id] =
                SongEntity(
                    id = metadata.id,
                    title = metadata.title,
                    duration = metadata.duration,
                    thumbnailUrl = metadata.thumbnailUrl,
                    albumName = metadata.album?.title,
                )
            songLookups[metadata.id] =
                SpotifySyncStore.LocalSongLookup(
                    id = metadata.id,
                    title = metadata.title,
                    artists = metadata.artists.map { it.name },
                    albumTitle = metadata.album?.title,
                    durationSec = metadata.duration.takeIf { it > 0 },
                )
        }
    }

    override suspend fun updateSong(song: SongEntity) {
        synchronized(this) { songs[song.id] = song }
    }

    override suspend fun allPlaylistsSnapshot(): List<Playlist> =
        synchronized(this) {
            playlists.values.map { pl ->
                val entries = playlistEntriesMap[pl.id].orEmpty()
                Playlist(playlist = pl, songCount = entries.size, songThumbnails = emptyList())
            }
        }

    override suspend fun getPlaylistById(playlistId: String): Playlist? =
        synchronized(this) {
            val pl = playlists[playlistId] ?: return null
            val entries = playlistEntriesMap[playlistId].orEmpty()
            Playlist(playlist = pl, songCount = entries.size, songThumbnails = emptyList())
        }

    override suspend fun playlistEntries(playlistId: String): List<PlaylistSongMap> =
        synchronized(this) { playlistEntriesMap[playlistId].orEmpty().sortedBy { it.position } }

    override suspend fun playlistSongIds(playlistId: String): List<String> =
        playlistEntries(playlistId).map { it.songId }

    override suspend fun maxPlaylistSongPosition(playlistId: String): Int? =
        synchronized(this) { playlistEntriesMap[playlistId]?.maxOfOrNull { it.position } }

    override suspend fun insertPlaylist(playlist: PlaylistEntity) {
        synchronized(this) { playlists[playlist.id] = playlist }
    }

    override suspend fun updatePlaylist(playlist: PlaylistEntity) {
        synchronized(this) { playlists[playlist.id] = playlist }
    }

    override suspend fun deletePlaylist(playlist: PlaylistEntity) {
        synchronized(this) {
            playlists.remove(playlist.id)
            playlistEntriesMap.remove(playlist.id)
        }
    }

    override suspend fun clearPlaylist(playlistId: String) {
        synchronized(this) { playlistEntriesMap[playlistId]?.clear() }
    }

    override suspend fun insertPlaylistEntry(map: PlaylistSongMap) {
        synchronized(this) {
            playlistEntriesMap.getOrPut(map.playlistId) { mutableListOf() }.add(map)
        }
    }

    override suspend fun spotifyImport(accountId: String, kind: String, sourceId: String): SpotifyImportMap? =
        synchronized(this) {
            spotifyImports.firstOrNull { it.accountId == accountId && it.kind == kind && it.sourceId == sourceId }
        }

    override suspend fun spotifyImportedIds(kind: String): List<String> =
        synchronized(this) { spotifyImports.filter { it.kind == kind }.map { it.localId } }

    override suspend fun spotifyImportedIdsForAccount(accountId: String, kind: String): List<String> =
        synchronized(this) { spotifyImports.filter { it.accountId == accountId && it.kind == kind }.map { it.localId }.distinct() }

    override suspend fun hasAnySpotifyImportForLocal(kind: String, localId: String): Boolean =
        synchronized(this) { spotifyImports.any { it.kind == kind && it.localId == localId } }

    override suspend fun spotifyImportValue(kind: String, sourceId: String): String? =
        synchronized(this) { spotifyImports.firstOrNull { it.kind == kind && it.sourceId == sourceId }?.localId }

    override suspend fun spotifyImportValueForAccount(accountId: String, kind: String, sourceId: String): String? =
        synchronized(this) {
            spotifyImports.firstOrNull { it.accountId == accountId && it.kind == kind && it.sourceId == sourceId }?.localId
        }

    override suspend fun saveSpotifyImport(entry: SpotifyImportMap) {
        synchronized(this) {
            spotifyImports.removeAll { it.accountId == entry.accountId && it.kind == entry.kind && it.sourceId == entry.sourceId }
            spotifyImports += entry
        }
    }

    override suspend fun deleteSpotifyImport(kind: String, localId: String) {
        synchronized(this) { spotifyImports.removeAll { it.kind == kind && it.localId == localId } }
    }

    override suspend fun deleteSpotifyImportForAccount(accountId: String, kind: String, localId: String) {
        synchronized(this) { spotifyImports.removeAll { it.accountId == accountId && it.kind == kind && it.localId == localId } }
    }

    override suspend fun deleteSpotifyImportBySource(kind: String, sourceId: String) {
        synchronized(this) { spotifyImports.removeAll { it.kind == kind && it.sourceId == sourceId } }
    }

    override suspend fun deleteSpotifyImportBySourceForAccount(accountId: String, kind: String, sourceId: String) {
        synchronized(this) { spotifyImports.removeAll { it.accountId == accountId && it.kind == kind && it.sourceId == sourceId } }
    }

    override suspend fun clearSpotifyTopAlgo() {}
}

/** Open base [SpotifyTransport] fake with sensible empty defaults so tests override only what they need. */
internal open class BaseFakeSpotifyTransport : SpotifyTransport {
    override suspend fun me(): Result<SpotifyUser> = Result.success(SpotifyUser(id = "user_1", displayName = "Tester"))

    override suspend fun likedSongs(limit: Int, offset: Int): Result<SpotifyPaging<SpotifySavedTrack>> =
        Result.success(SpotifyPaging(items = emptyList(), total = 0, limit = limit, offset = offset, rawCount = 0))

    override suspend fun myAlbums(limit: Int, offset: Int): Result<SpotifyPaging<SpotifySavedAlbum>> =
        Result.success(SpotifyPaging(items = emptyList(), total = 0, limit = limit, offset = offset, rawCount = 0))

    override suspend fun myArtists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyArtist>> =
        Result.success(SpotifyPaging(items = emptyList(), total = 0, limit = limit, offset = offset, rawCount = 0))

    override suspend fun myPlaylists(limit: Int, offset: Int): Result<SpotifyPaging<SpotifyPlaylist>> =
        Result.success(SpotifyPaging(items = emptyList(), total = 0, limit = limit, offset = offset, rawCount = 0))

    override suspend fun playlist(playlistId: String): Result<SpotifyPlaylist> =
        Result.success(SpotifyPlaylist(id = playlistId, name = "Playlist $playlistId", snapshotId = "snap_1"))

    override suspend fun playlistTracks(
        playlistId: String,
        limit: Int,
        offset: Int,
    ): Result<SpotifyPaging<SpotifyPlaylistTrack>> =
        Result.success(SpotifyPaging(items = emptyList(), total = 0, limit = limit, offset = offset, rawCount = 0))

    override suspend fun topTracks(timeRange: String, limit: Int, offset: Int): Result<SpotifyPaging<SpotifyTrack>> =
        Result.success(SpotifyPaging(items = emptyList(), total = 0, limit = limit, offset = offset, rawCount = 0))

    override suspend fun search(
        query: String,
        types: List<String>,
        limit: Int,
        offset: Int,
    ): Result<SpotifySearchResult> = Result.success(SpotifySearchResult())

    override suspend fun saveToLibrary(uris: List<String>): Result<Unit> = Result.success(Unit)

    override suspend fun removeFromLibrary(uris: List<String>): Result<Unit> = Result.success(Unit)

    override suspend fun createPlaylist(name: String, description: String, isPublic: Boolean): Result<SpotifyPlaylist> =
        Result.success(SpotifyPlaylist(id = "sp_new", name = name, description = description, snapshotId = "snap_new"))

    override suspend fun renamePlaylist(playlistId: String, newName: String): Result<Unit> = Result.success(Unit)

    override suspend fun addTracksToPlaylist(playlistId: String, trackUris: List<String>): Result<String?> =
        Result.success("snap_add")

    override suspend fun removeTracksFromPlaylist(
        playlistId: String,
        items: List<Spotify.PlaylistItemRef>,
        snapshotId: String?,
    ): Result<String?> = Result.success("snap_remove")

    override suspend fun moveItemsInPlaylist(
        playlistId: String,
        uids: List<String>,
        beforeUid: String?,
        rangeStart: Int?,
        insertBefore: Int?,
        snapshotId: String?,
    ): Result<String?> = Result.success("snap_move")

    override suspend fun unfollowPlaylist(playlistId: String): Result<Unit> = Result.success(Unit)
}
