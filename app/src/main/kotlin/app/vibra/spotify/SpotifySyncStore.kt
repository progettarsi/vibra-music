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
import kotlinx.coroutines.flow.first
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.AlbumEntity
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.pages.AlbumPage
import moe.rukamori.archivetune.models.MediaMetadata

/**
 * Thin persistence abstraction over [MusicDatabase] + [app.vibra.spotify.db.SpotifySyncDao]
 * so both [SpotifySyncEngine] and [SpotifyOutboxDrainer] can be tested deterministically
 * end-to-end on the JVM without Android/Robolectric while delegating 1:1 to Room in production.
 */
internal interface SpotifySyncStore {
    suspend fun <R> withTransaction(block: suspend SpotifySyncStore.() -> R): R

    // ── SpotifySyncDao operations ────────────────────────────────────────
    suspend fun playlistLinkBySpotifyId(accountId: String, spotifyPlaylistId: String): SpotifyPlaylistLink?
    suspend fun playlistLinkByLocalId(accountId: String, localPlaylistId: String): SpotifyPlaylistLink?
    suspend fun activeLinkedLocalPlaylistIds(accountId: String): List<String>
    suspend fun allActiveLinkedLocalPlaylistIds(): List<String>
    suspend fun unlinkedLocalPlaylistIds(accountId: String): List<String>
    suspend fun hasAnyActivePlaylistLinkForLocal(localPlaylistId: String): Boolean
    suspend fun stalePlaylistLinks(accountId: String, syncId: Long): List<SpotifyPlaylistLink>
    suspend fun upsertPlaylistLink(link: SpotifyPlaylistLink)
    suspend fun deletePlaylistLink(accountId: String, spotifyPlaylistId: String)

    suspend fun upsertRemoteState(row: SpotifyRemoteState)
    suspend fun upsertRemoteStates(rows: List<SpotifyRemoteState>)
    suspend fun remoteStatesInScope(accountId: String, kind: String, parentId: String = ""): List<SpotifyRemoteState>
    suspend fun countRemoteStatesInScope(accountId: String, kind: String, parentId: String = ""): Int
    suspend fun staleRemoteStatesInScope(accountId: String, kind: String, parentId: String, syncId: Long): List<SpotifyRemoteState>
    suspend fun remoteStateByLocalId(accountId: String, kind: String, localId: String): SpotifyRemoteState?
    suspend fun hasAnyRemoteStateForLocal(kind: String, localId: String): Boolean
    suspend fun deleteRemoteState(accountId: String, kind: String, parentId: String, remoteKey: String)
    suspend fun deleteRemoteStatesInScope(accountId: String, kind: String, parentId: String)

    suspend fun matchBySource(sourceKind: String, sourceId: String): SpotifyMatchCache?
    suspend fun allMatchesForKind(sourceKind: String): List<SpotifyMatchCache>
    suspend fun matchByLocal(sourceKind: String, localId: String): SpotifyMatchCache?
    suspend fun upsertMatch(entry: SpotifyMatchCache)
    suspend fun clearNegativeMatchCache()
    suspend fun invalidateLowConfidenceTrackMatches(minConfidence: Double)

    suspend fun upsertLibraryOutbox(row: SpotifyLibraryOutbox)
    suspend fun libraryOutboxRow(accountId: String, kind: String, localId: String): SpotifyLibraryOutbox?
    suspend fun pendingLibraryOutbox(accountId: String): List<SpotifyLibraryOutbox>
    suspend fun countBlockedLibraryOutbox(accountId: String): Int
    suspend fun isLibraryItemProtected(accountId: String, kind: String, localId: String, since: Long): Boolean
    suspend fun pruneCompletedLibraryOutbox(before: Long)

    suspend fun insertPlaylistOutbox(row: SpotifyPlaylistOutbox): Long
    suspend fun updatePlaylistOutbox(row: SpotifyPlaylistOutbox)
    suspend fun playlistOutboxById(id: Long): SpotifyPlaylistOutbox?
    suspend fun pendingPlaylistOutboxForPlaylist(accountId: String, localPlaylistId: String): List<SpotifyPlaylistOutbox>
    suspend fun pendingPlaylistOutbox(accountId: String): List<SpotifyPlaylistOutbox>
    suspend fun countBlockedPlaylistOutbox(accountId: String): Int
    suspend fun isPlaylistProtected(accountId: String, localPlaylistId: String, spotifyPlaylistId: String?, since: Long): Boolean
    suspend fun pruneCompletedPlaylistOutbox(before: Long)

    // ── Local MusicDatabase operations ───────────────────────────────────
    suspend fun catalogArtistEntities(): List<ArtistEntity>
    suspend fun getArtistById(id: String): ArtistEntity?
    suspend fun insertArtist(artist: ArtistEntity)
    suspend fun updateArtist(artist: ArtistEntity)
    suspend fun artistName(artistId: String): String?

    suspend fun catalogAlbumEntities(): List<AlbumEntity>
    suspend fun albumArtistEntities(albumId: String): List<ArtistEntity>
    suspend fun libraryAlbumEntity(albumId: String): AlbumEntity?
    suspend fun updateAlbum(album: AlbumEntity)
    suspend fun insertAlbumPage(page: AlbumPage)
    suspend fun albumLookupInfo(albumId: String): LocalAlbumLookup?

    suspend fun allNonLocalSongsSnapshot(): List<SpotifyLibraryFusion.LocalSongCandidate>
    suspend fun songExists(songId: String): Boolean
    suspend fun getSongEntity(songId: String): SongEntity?
    suspend fun getSongLookupInfo(songId: String): LocalSongLookup?
    suspend fun insertSongMetadata(metadata: MediaMetadata)
    suspend fun updateSong(song: SongEntity)

    suspend fun allPlaylistsSnapshot(): List<Playlist>
    suspend fun getPlaylistById(playlistId: String): Playlist?
    suspend fun playlistEntries(playlistId: String): List<PlaylistSongMap>
    suspend fun playlistSongIds(playlistId: String): List<String>
    suspend fun maxPlaylistSongPosition(playlistId: String): Int?
    suspend fun insertPlaylist(playlist: PlaylistEntity)
    suspend fun updatePlaylist(playlist: PlaylistEntity)
    suspend fun deletePlaylist(playlist: PlaylistEntity)
    suspend fun clearPlaylist(playlistId: String)
    suspend fun insertPlaylistEntry(map: PlaylistSongMap)

    suspend fun spotifyImport(accountId: String, kind: String, sourceId: String): SpotifyImportMap?
    suspend fun spotifyImportedIds(kind: String): List<String>
    suspend fun spotifyImportedIdsForAccount(accountId: String, kind: String): List<String>
    suspend fun hasAnySpotifyImportForLocal(kind: String, localId: String): Boolean
    suspend fun spotifyImportValue(kind: String, sourceId: String): String?
    suspend fun spotifyImportValueForAccount(accountId: String, kind: String, sourceId: String): String?
    suspend fun saveSpotifyImport(entry: SpotifyImportMap)
    suspend fun deleteSpotifyImport(kind: String, localId: String)
    suspend fun deleteSpotifyImportForAccount(accountId: String, kind: String, localId: String)
    suspend fun deleteSpotifyImportBySource(kind: String, sourceId: String)
    suspend fun deleteSpotifyImportBySourceForAccount(accountId: String, kind: String, sourceId: String)

    suspend fun clearSpotifyTopAlgo()

    data class LocalSongLookup(
        val id: String,
        val title: String,
        val artists: List<String>,
        val albumTitle: String?,
        val durationSec: Int?,
    )

    data class LocalAlbumLookup(
        val id: String,
        val title: String,
        val primaryArtist: String,
        val year: Int?,
    )
}

internal class RoomSpotifySyncStore(
    private val database: MusicDatabase,
) : SpotifySyncStore {
    private val dao get() = database.spotifySync

    override suspend fun <R> withTransaction(block: suspend SpotifySyncStore.() -> R): R =
        database.withTransaction { block(this@RoomSpotifySyncStore) }

    override suspend fun playlistLinkBySpotifyId(accountId: String, spotifyPlaylistId: String) =
        dao.playlistLinkBySpotifyId(accountId, spotifyPlaylistId)

    override suspend fun playlistLinkByLocalId(accountId: String, localPlaylistId: String) =
        dao.playlistLinkByLocalId(accountId, localPlaylistId)

    override suspend fun activeLinkedLocalPlaylistIds(accountId: String) =
        dao.activeLinkedLocalPlaylistIds(accountId)

    override suspend fun allActiveLinkedLocalPlaylistIds() =
        dao.allActiveLinkedLocalPlaylistIds()

    override suspend fun unlinkedLocalPlaylistIds(accountId: String) =
        dao.unlinkedLocalPlaylistIds(accountId)

    override suspend fun hasAnyActivePlaylistLinkForLocal(localPlaylistId: String) =
        dao.hasAnyActivePlaylistLinkForLocal(localPlaylistId)

    override suspend fun stalePlaylistLinks(accountId: String, syncId: Long) =
        dao.stalePlaylistLinks(accountId, syncId)

    override suspend fun upsertPlaylistLink(link: SpotifyPlaylistLink) =
        dao.upsertPlaylistLink(link)

    override suspend fun deletePlaylistLink(accountId: String, spotifyPlaylistId: String) =
        dao.deletePlaylistLink(accountId, spotifyPlaylistId)

    override suspend fun upsertRemoteState(row: SpotifyRemoteState) = dao.upsertRemoteState(row)

    override suspend fun upsertRemoteStates(rows: List<SpotifyRemoteState>) = dao.upsertRemoteStates(rows)

    override suspend fun remoteStatesInScope(accountId: String, kind: String, parentId: String) =
        dao.remoteStatesInScope(accountId, kind, parentId)

    override suspend fun countRemoteStatesInScope(accountId: String, kind: String, parentId: String) =
        dao.countRemoteStatesInScope(accountId, kind, parentId)

    override suspend fun staleRemoteStatesInScope(accountId: String, kind: String, parentId: String, syncId: Long) =
        dao.staleRemoteStatesInScope(accountId, kind, parentId, syncId)

    override suspend fun remoteStateByLocalId(accountId: String, kind: String, localId: String) =
        dao.remoteStateByLocalId(accountId, kind, localId)

    override suspend fun hasAnyRemoteStateForLocal(kind: String, localId: String) =
        dao.hasAnyRemoteStateForLocal(kind, localId)

    override suspend fun deleteRemoteState(accountId: String, kind: String, parentId: String, remoteKey: String) =
        dao.deleteRemoteState(accountId, kind, parentId, remoteKey)

    override suspend fun deleteRemoteStatesInScope(accountId: String, kind: String, parentId: String) =
        dao.deleteRemoteStatesInScope(accountId, kind, parentId)

    override suspend fun matchBySource(sourceKind: String, sourceId: String) =
        dao.matchBySource(sourceKind, sourceId)

    override suspend fun allMatchesForKind(sourceKind: String) = dao.allMatchesForKind(sourceKind)

    override suspend fun matchByLocal(sourceKind: String, localId: String) = dao.matchByLocal(sourceKind, localId)

    override suspend fun upsertMatch(entry: SpotifyMatchCache) = dao.upsertMatch(entry)

    override suspend fun clearNegativeMatchCache() = dao.clearNegativeMatchCache()

    override suspend fun invalidateLowConfidenceTrackMatches(minConfidence: Double) =
        dao.invalidateLowConfidenceTrackMatches(minConfidence)

    override suspend fun upsertLibraryOutbox(row: SpotifyLibraryOutbox) = dao.upsertLibraryOutbox(row)

    override suspend fun libraryOutboxRow(accountId: String, kind: String, localId: String) =
        dao.libraryOutboxRow(accountId, kind, localId)

    override suspend fun pendingLibraryOutbox(accountId: String) = dao.pendingLibraryOutbox(accountId)

    override suspend fun countBlockedLibraryOutbox(accountId: String) = dao.countBlockedLibraryOutbox(accountId)

    override suspend fun isLibraryItemProtected(accountId: String, kind: String, localId: String, since: Long) =
        dao.isLibraryItemProtected(accountId, kind, localId, since)

    override suspend fun pruneCompletedLibraryOutbox(before: Long) = dao.pruneCompletedLibraryOutbox(before)

    override suspend fun insertPlaylistOutbox(row: SpotifyPlaylistOutbox) = dao.insertPlaylistOutbox(row)

    override suspend fun updatePlaylistOutbox(row: SpotifyPlaylistOutbox) = dao.updatePlaylistOutbox(row)

    override suspend fun playlistOutboxById(id: Long) = dao.playlistOutboxById(id)

    override suspend fun pendingPlaylistOutboxForPlaylist(accountId: String, localPlaylistId: String) =
        dao.pendingPlaylistOutboxForPlaylist(accountId, localPlaylistId)

    override suspend fun pendingPlaylistOutbox(accountId: String) = dao.pendingPlaylistOutbox(accountId)

    override suspend fun countBlockedPlaylistOutbox(accountId: String) = dao.countBlockedPlaylistOutbox(accountId)

    override suspend fun isPlaylistProtected(
        accountId: String,
        localPlaylistId: String,
        spotifyPlaylistId: String?,
        since: Long,
    ) = dao.isPlaylistProtected(accountId, localPlaylistId, spotifyPlaylistId, since)

    override suspend fun pruneCompletedPlaylistOutbox(before: Long) = dao.pruneCompletedPlaylistOutbox(before)

    override suspend fun catalogArtistEntities(): List<ArtistEntity> = database.catalogArtistEntities()

    override suspend fun getArtistById(id: String): ArtistEntity? = database.getArtistById(id)

    override suspend fun insertArtist(artist: ArtistEntity) = database.insert(artist)

    override suspend fun updateArtist(artist: ArtistEntity) = database.update(artist)

    override suspend fun artistName(artistId: String): String? = database.artist(artistId).first()?.artist?.name

    override suspend fun catalogAlbumEntities(): List<AlbumEntity> = database.catalogAlbumEntities()

    override suspend fun albumArtistEntities(albumId: String): List<ArtistEntity> = database.albumArtistEntities(albumId)

    override suspend fun libraryAlbumEntity(albumId: String): AlbumEntity? = database.libraryAlbumEntity(albumId)

    override suspend fun updateAlbum(album: AlbumEntity) = database.update(album)

    override suspend fun insertAlbumPage(page: AlbumPage) = database.insert(page)

    override suspend fun albumLookupInfo(albumId: String): SpotifySyncStore.LocalAlbumLookup? {
        val albumWithSongs = database.albumWithSongs(albumId).first() ?: return null
        return SpotifySyncStore.LocalAlbumLookup(
            id = albumWithSongs.album.id,
            title = albumWithSongs.album.title,
            primaryArtist = albumWithSongs.artists.firstOrNull()?.name.orEmpty(),
            year = albumWithSongs.album.year,
        )
    }

    override suspend fun allNonLocalSongsSnapshot(): List<SpotifyLibraryFusion.LocalSongCandidate> =
        database.songsByNameAsc().first()
            .filterNot { it.song.isLocal }
            .map { song: Song ->
                SpotifyLibraryFusion.LocalSongCandidate(
                    id = song.id,
                    title = song.song.title,
                    artist = song.artists.joinToString(" ") { it.name },
                    durationSec = song.song.duration.takeIf { it > 0 },
                )
            }

    override suspend fun songExists(songId: String): Boolean = database.getSongByIdBlocking(songId) != null

    override suspend fun getSongEntity(songId: String): SongEntity? = database.getSongByIdBlocking(songId)?.song

    override suspend fun getSongLookupInfo(songId: String): SpotifySyncStore.LocalSongLookup? {
        val song = database.song(songId).first() ?: return null
        return SpotifySyncStore.LocalSongLookup(
            id = song.id,
            title = song.song.title,
            artists = song.artists.map { it.name }.filter { it.isNotBlank() },
            albumTitle = song.album?.title,
            durationSec = song.song.duration.takeIf { it > 0 },
        )
    }

    override suspend fun insertSongMetadata(metadata: MediaMetadata) = database.insert(metadata)

    override suspend fun updateSong(song: SongEntity) = database.update(song)

    override suspend fun allPlaylistsSnapshot(): List<Playlist> = database.playlistsByNameAsc().first()

    override suspend fun getPlaylistById(playlistId: String): Playlist? = database.getPlaylistById(playlistId)

    override suspend fun playlistEntries(playlistId: String): List<PlaylistSongMap> = database.playlistEntries(playlistId)

    override suspend fun playlistSongIds(playlistId: String): List<String> =
        database.playlistSongs(playlistId).first().map { it.song.id }

    override suspend fun maxPlaylistSongPosition(playlistId: String): Int? = database.maxPlaylistSongPosition(playlistId)

    override suspend fun insertPlaylist(playlist: PlaylistEntity) = database.insert(playlist)

    override suspend fun updatePlaylist(playlist: PlaylistEntity) = database.update(playlist)

    override suspend fun deletePlaylist(playlist: PlaylistEntity) = database.delete(playlist)

    override suspend fun clearPlaylist(playlistId: String) = database.clearPlaylist(playlistId)

    override suspend fun insertPlaylistEntry(map: PlaylistSongMap) = database.insert(map)

    override suspend fun spotifyImport(accountId: String, kind: String, sourceId: String): SpotifyImportMap? =
        database.spotifyImport(accountId, kind, sourceId)

    override suspend fun spotifyImportedIds(kind: String): List<String> = database.spotifyImportedIds(kind)

    override suspend fun spotifyImportedIdsForAccount(accountId: String, kind: String): List<String> =
        database.spotifyImportedIdsForAccount(accountId, kind)

    override suspend fun hasAnySpotifyImportForLocal(kind: String, localId: String): Boolean =
        database.hasAnySpotifyImportForLocal(kind, localId)

    override suspend fun spotifyImportValue(kind: String, sourceId: String): String? =
        database.spotifyImportValue(kind, sourceId)

    override suspend fun spotifyImportValueForAccount(accountId: String, kind: String, sourceId: String): String? =
        database.spotifyImportValueForAccount(accountId, kind, sourceId)

    override suspend fun saveSpotifyImport(entry: SpotifyImportMap) = database.saveSpotifyImport(entry)

    override suspend fun deleteSpotifyImport(kind: String, localId: String) = database.deleteSpotifyImport(kind, localId)

    override suspend fun deleteSpotifyImportForAccount(accountId: String, kind: String, localId: String) =
        database.deleteSpotifyImportForAccount(accountId, kind, localId)

    override suspend fun deleteSpotifyImportBySource(kind: String, sourceId: String) =
        database.deleteSpotifyImportBySource(kind, sourceId)

    override suspend fun deleteSpotifyImportBySourceForAccount(accountId: String, kind: String, sourceId: String) =
        database.deleteSpotifyImportBySourceForAccount(accountId, kind, sourceId)

    override suspend fun clearSpotifyTopAlgo() = database.algo.clearSpotifyImported(app.vibra.algo.SPOTIFY_TOP_SONG)
}
