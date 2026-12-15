/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.backup

import moe.rukamori.archivetune.backup.BackupArchiveCategory

enum class ExternalBackupSource(
    val displayName: String,
) {
    BITCHORD("BitChord"),
    MOCHY("Mochy Music"),
    METROLIST("Metrolist"),
    ARCHIVETUNE("ArchiveTune"),
    OPENTUNE("OpenTune"),
    OUTERTUNE("OuterTune"),
    INNERTUNE("InnerTune"),
    SIMPMUSIC("SimpMusic"),
    KREATE("Kreate"),
    VIMUSIC("ViMusic / RiMusic"),
    PRISM("Prism"),
    EXTERNAL_LIBRARY("External Backup"),
}

enum class InvalidBackupReason {
    FILE_NOT_FOUND,
    UNSUPPORTED_FORMAT,
    MISSING_CONTENT,
    CORRUPTED,
    TOO_LARGE,
}

data class ExternalBackupPreview(
    val songCount: Int,
    val playlistCount: Int,
    val artistCount: Int,
    val albumCount: Int,
    val historyCount: Int,
) {
    val isEmpty: Boolean
        get() = songCount == 0 && playlistCount == 0 && artistCount == 0 && albumCount == 0 && historyCount == 0
}

sealed interface DetectedBackup {
    data class NativeVibra(
        val availableCategories: Set<BackupArchiveCategory>,
        val manifest: VibraBackupManifest? = null,
    ) : DetectedBackup

    data class External(
        val source: ExternalBackupSource,
        val preview: ExternalBackupPreview,
    ) : DetectedBackup

    data class Invalid(
        val reason: InvalidBackupReason,
        val detail: String? = null,
    ) : DetectedBackup
}

data class ExternalArtist(
    val id: String?,
    val name: String,
    val thumbnailUrl: String? = null,
    val channelId: String? = null,
    val bookmarkedAt: Long? = null,
)

data class ExternalAlbum(
    val id: String,
    val title: String,
    val artists: List<ExternalArtist> = emptyList(),
    val playlistId: String? = null,
    val year: Int? = null,
    val thumbnailUrl: String? = null,
    val songCount: Int = 0,
    val durationSec: Int = 0,
    val explicit: Boolean = false,
    val bookmarkedAt: Long? = null,
    val likedDate: Long? = null,
    val inLibrary: Long? = null,
)

data class ExternalSong(
    val id: String,
    val title: String,
    val artists: List<ExternalArtist> = emptyList(),
    val albumId: String? = null,
    val albumName: String? = null,
    val durationSec: Int = -1,
    val thumbnailUrl: String? = null,
    val explicit: Boolean = false,
    val year: Int? = null,
    val liked: Boolean = false,
    val likedDate: Long? = null,
    val inLibrary: Long? = null,
    val totalPlayTimeMs: Long = 0L,
    val isLocal: Boolean = false,
    val isMusicVideo: Boolean = false,
    val isPodcast: Boolean = false,
)

data class ExternalPlaylist(
    val name: String,
    val browseId: String? = null,
    val songIds: List<String> = emptyList(),
    val isEditable: Boolean = true,
    val createdAt: Long? = null,
    val lastUpdateTime: Long? = null,
    val bookmarkedAt: Long? = null,
    val thumbnailUrl: String? = null,
    val localCopy: Boolean = false,
)

data class ExternalEvent(
    val songId: String,
    val timestampMs: Long,
    val playTimeMs: Long,
)

data class ExternalPlayCount(
    val songId: String,
    val year: Int,
    val month: Int,
    val count: Int,
)

data class ExternalLibrarySnapshot(
    val source: ExternalBackupSource,
    val songs: List<ExternalSong> = emptyList(),
    val artists: List<ExternalArtist> = emptyList(),
    val albums: List<ExternalAlbum> = emptyList(),
    val playlists: List<ExternalPlaylist> = emptyList(),
    val events: List<ExternalEvent> = emptyList(),
    val playCounts: List<ExternalPlayCount> = emptyList(),
    val searchHistory: List<String> = emptyList(),
) {
    fun toPreview(): ExternalBackupPreview =
        ExternalBackupPreview(
            songCount = songs.count { !it.isLocal && it.id.isNotBlank() },
            playlistCount = playlists.size,
            artistCount = artists.size,
            albumCount = albums.size,
            historyCount = events.size + playCounts.size,
        )
}

data class ExternalImportSummary(
    val source: ExternalBackupSource,
    val songsAdded: Int,
    val songsUpdated: Int,
    val playlistsImported: Int,
    val artistsAdded: Int,
    val albumsAdded: Int,
    val eventsAdded: Int,
    val playCountsMerged: Int,
    val searchesAdded: Int,
)
