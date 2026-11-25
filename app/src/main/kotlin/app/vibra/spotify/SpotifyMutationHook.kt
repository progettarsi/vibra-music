/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import moe.rukamori.archivetune.db.MusicDatabase

/**
 * Atomic in-transaction hook invoked by [app.vibra.library.LibraryActions] inside
 * `database.withTransaction { ... }` so Vibra's local library rows and Spotify outbox rows
 * commit together atomically (with no `ON DELETE CASCADE` risk).
 */
interface SpotifyMutationHook {
    suspend fun onSongLikeChangedInTx(database: MusicDatabase, songId: String, liked: Boolean): Boolean
    suspend fun onAlbumSavedChangedInTx(database: MusicDatabase, albumId: String, saved: Boolean): Boolean
    suspend fun onArtistFollowedChangedInTx(database: MusicDatabase, artistId: String, followed: Boolean): Boolean
    suspend fun onPlaylistCreatedInTx(database: MusicDatabase, playlistId: String, name: String, publish: Boolean): Boolean
    suspend fun onPlaylistRenamedInTx(database: MusicDatabase, playlistId: String, newName: String): Boolean
    suspend fun onPlaylistSongsAddedInTx(database: MusicDatabase, playlistId: String, songIds: List<String>): Boolean
    suspend fun onPlaylistSongsRemovedInTx(database: MusicDatabase, playlistId: String, songIds: List<String>): Boolean
    suspend fun onPlaylistSongMovedInTx(
        database: MusicDatabase,
        playlistId: String,
        songId: String,
        entryId: Int,
        beforeEntryId: Int?,
        afterEntryId: Int?,
        beforeSongId: String?,
        afterSongId: String?,
        toEnd: Boolean,
    ): Boolean
    suspend fun onPlaylistBookmarkToggledInTx(database: MusicDatabase, playlistId: String, bookmarked: Boolean): Boolean
    suspend fun onPlaylistRemovedInTx(database: MusicDatabase, playlistId: String): Boolean

    /** Called immediately AFTER the transaction commits whenever any `*InTx` returned true. */
    fun notifyOutboundQueued()
}
