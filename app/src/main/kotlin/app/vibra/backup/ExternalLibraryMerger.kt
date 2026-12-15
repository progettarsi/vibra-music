/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.backup

import androidx.sqlite.db.SupportSQLiteDatabase
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.PlaylistEntity

/**
 * Merges an [ExternalLibrarySnapshot] into Vibra's live [SupportSQLiteDatabase] without
 * overwriting existing library items, touching Vibra-exclusive tables (`algo_*`, `dj_*`,
 * `spotify_*`, `library_mutation`, `playlist_edit`, `lyrics`), or modifying DataStore settings.
 *
 * Caller is responsible for wrapping [merge] inside a Room / SQLite transaction.
 * Repeated imports of the same snapshot are idempotent.
 */
object ExternalLibraryMerger {
    fun merge(
        db: SupportSQLiteDatabase,
        snapshot: ExternalLibrarySnapshot,
        nowMs: Long = System.currentTimeMillis(),
    ): ExternalImportSummary {
        var artistsAdded = 0
        var albumsAdded = 0
        var songsAdded = 0
        var songsUpdated = 0
        var playlistsImported = 0
        var eventsAdded = 0
        var playCountsMerged = 0
        var searchesAdded = 0

        // Index existing artists by id and lowercase name to avoid duplicates.
        val artistIdById = HashMap<String, String>()
        val artistIdByLowerName = HashMap<String, String>()
        db.query("SELECT id, name FROM artist").use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1)?.trim().orEmpty()
                artistIdById[id] = id
                if (name.isNotEmpty()) {
                    artistIdByLowerName.putIfAbsent(name.lowercase(), id)
                }
            }
        }

        fun ensureArtist(artist: ExternalArtist): String? {
            val cleanName = artist.name.trim()
            if (cleanName.isEmpty()) return null
            val cleanId = artist.id?.trim()?.takeIf { it.isNotEmpty() }
            val existingId =
                cleanId?.let { artistIdById[it] }
                    ?: artistIdByLowerName[cleanName.lowercase()]
            if (existingId != null) {
                if (artist.thumbnailUrl != null || artist.bookmarkedAt != null) {
                    db.execSQL(
                        "UPDATE artist SET " +
                            "thumbnailUrl = COALESCE(thumbnailUrl, ?), " +
                            "bookmarkedAt = COALESCE(bookmarkedAt, ?) " +
                            "WHERE id = ?",
                        arrayOf<Any?>(artist.thumbnailUrl, artist.bookmarkedAt, existingId),
                    )
                }
                return existingId
            }
            val newId = cleanId ?: ArtistEntity.generateArtistId()
            db.execSQL(
                "INSERT OR IGNORE INTO artist (id, name, thumbnailUrl, channelId, lastUpdateTime, bookmarkedAt, blockedAt, isLocal) " +
                    "VALUES (?, ?, ?, ?, ?, ?, NULL, 0)",
                arrayOf<Any?>(
                    newId,
                    cleanName,
                    artist.thumbnailUrl,
                    artist.channelId,
                    nowMs,
                    artist.bookmarkedAt,
                ),
            )
            artistIdById[newId] = newId
            artistIdByLowerName.putIfAbsent(cleanName.lowercase(), newId)
            artistsAdded++
            return newId
        }

        // 1. Merge artists
        snapshot.artists.forEach { ensureArtist(it) }

        // 2. Merge albums (+ album_artist_map when available)
        val hasAlbumArtistMap =
            db.query("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'album_artist_map'").use { cursor ->
                cursor.moveToNext()
            }
        val existingAlbumIds = HashSet<String>()
        db.query("SELECT id FROM album").use { cursor ->
            while (cursor.moveToNext()) {
                cursor.getString(0)?.let(existingAlbumIds::add)
            }
        }
        for (album in snapshot.albums) {
            val cleanId = album.id.trim()
            val cleanTitle = album.title.trim()
            if (cleanId.isEmpty() || cleanTitle.isEmpty()) continue
            val effectiveAlbumBookmarkedAt = album.bookmarkedAt ?: album.inLibrary ?: album.likedDate
            if (cleanId in existingAlbumIds) {
                db.execSQL(
                    "UPDATE album SET " +
                        "playlistId = COALESCE(playlistId, ?), " +
                        "year = COALESCE(year, ?), " +
                        "thumbnailUrl = COALESCE(thumbnailUrl, ?), " +
                        "bookmarkedAt = COALESCE(bookmarkedAt, ?), " +
                        "likedDate = COALESCE(likedDate, ?), " +
                        "inLibrary = COALESCE(inLibrary, ?) " +
                        "WHERE id = ?",
                    arrayOf<Any?>(
                        album.playlistId,
                        album.year,
                        album.thumbnailUrl,
                        effectiveAlbumBookmarkedAt,
                        album.likedDate,
                        album.inLibrary,
                        cleanId,
                    ),
                )
            } else {
                db.execSQL(
                    "INSERT OR IGNORE INTO album " +
                        "(id, playlistId, title, year, thumbnailUrl, themeColor, songCount, duration, explicit, " +
                        "lastUpdateTime, bookmarkedAt, likedDate, inLibrary, isLocal) " +
                        "VALUES (?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?, 0)",
                    arrayOf<Any?>(
                        cleanId,
                        album.playlistId,
                        cleanTitle,
                        album.year,
                        album.thumbnailUrl,
                        album.songCount.coerceAtLeast(0),
                        album.durationSec.coerceAtLeast(0),
                        if (album.explicit) 1 else 0,
                        nowMs,
                        effectiveAlbumBookmarkedAt,
                        album.likedDate,
                        album.inLibrary,
                    ),
                )
                existingAlbumIds.add(cleanId)
                albumsAdded++
            }
            if (hasAlbumArtistMap && album.artists.isNotEmpty()) {
                album.artists.forEachIndexed { orderIndex, artist ->
                    val artistId = ensureArtist(artist) ?: return@forEachIndexed
                    db.execSQL(
                        "INSERT OR IGNORE INTO album_artist_map (albumId, artistId, `order`) VALUES (?, ?, ?)",
                        arrayOf<Any>(cleanId, artistId, orderIndex),
                    )
                }
            }
        }

        // 3. Merge songs (+ song_artist_map and song_album_map)
        val existingSongIds = HashSet<String>()
        db.query("SELECT id FROM song").use { cursor ->
            while (cursor.moveToNext()) {
                cursor.getString(0)?.let(existingSongIds::add)
            }
        }

        for (song in snapshot.songs) {
            if (song.isLocal) continue
            val songId = song.id.trim()
            if (songId.isEmpty()) continue
            val cleanTitle = song.title.trim().ifEmpty { songId }
            val cleanAlbumId = song.albumId?.trim()?.takeIf { it.isNotEmpty() }
            val cleanAlbumName = song.albumName?.trim()?.takeIf { it.isNotEmpty() }
            val effectiveLikedDate =
                when {
                    song.liked -> song.likedDate ?: nowMs
                    else -> null
                }
            val effectiveInLibrary =
                song.inLibrary ?: if (song.liked) effectiveLikedDate else null

            if (songId in existingSongIds) {
                db.execSQL(
                    "UPDATE song SET " +
                        "duration = CASE WHEN duration <= 0 AND ? > 0 THEN ? ELSE duration END, " +
                        "thumbnailUrl = COALESCE(thumbnailUrl, ?), " +
                        "albumId = COALESCE(albumId, ?), " +
                        "albumName = COALESCE(albumName, ?), " +
                        "explicit = CASE WHEN explicit != 0 OR ? != 0 THEN 1 ELSE 0 END, " +
                        "year = COALESCE(year, ?), " +
                        "liked = CASE WHEN liked != 0 OR ? != 0 THEN 1 ELSE 0 END, " +
                        "likedDate = COALESCE(likedDate, ?), " +
                        "totalPlayTime = CASE WHEN ? > totalPlayTime THEN ? ELSE totalPlayTime END, " +
                        "inLibrary = COALESCE(inLibrary, ?), " +
                        "isMusicVideo = CASE WHEN isMusicVideo != 0 OR ? != 0 THEN 1 ELSE 0 END, " +
                        "isPodcast = CASE WHEN isPodcast != 0 OR ? != 0 THEN 1 ELSE 0 END " +
                        "WHERE id = ?",
                    arrayOf<Any?>(
                        song.durationSec,
                        song.durationSec,
                        song.thumbnailUrl,
                        cleanAlbumId,
                        cleanAlbumName,
                        if (song.explicit) 1 else 0,
                        song.year,
                        if (song.liked) 1 else 0,
                        effectiveLikedDate,
                        song.totalPlayTimeMs.coerceAtLeast(0L),
                        song.totalPlayTimeMs.coerceAtLeast(0L),
                        effectiveInLibrary,
                        if (song.isMusicVideo) 1 else 0,
                        if (song.isPodcast) 1 else 0,
                        songId,
                    ),
                )
                songsUpdated++
            } else {
                db.execSQL(
                    "INSERT OR IGNORE INTO song " +
                        "(id, title, titleOverride, duration, thumbnailUrl, albumId, albumName, albumArtist, " +
                        "trackNumber, discNumber, explicit, year, date, dateModified, liked, likedDate, " +
                        "totalPlayTime, inLibrary, dateDownload, isMusicVideo, isPodcast, isLocal) " +
                        "VALUES (?, ?, 0, ?, ?, ?, ?, NULL, NULL, NULL, ?, ?, NULL, NULL, ?, ?, ?, ?, NULL, ?, ?, 0)",
                    arrayOf<Any?>(
                        songId,
                        cleanTitle,
                        song.durationSec,
                        song.thumbnailUrl,
                        cleanAlbumId,
                        cleanAlbumName,
                        if (song.explicit) 1 else 0,
                        song.year,
                        if (song.liked) 1 else 0,
                        effectiveLikedDate,
                        song.totalPlayTimeMs.coerceAtLeast(0L),
                        effectiveInLibrary,
                        if (song.isMusicVideo) 1 else 0,
                        if (song.isPodcast) 1 else 0,
                    ),
                )
                existingSongIds.add(songId)
                songsAdded++
            }

            song.artists.forEachIndexed { position, artist ->
                val artistId = ensureArtist(artist) ?: return@forEachIndexed
                db.execSQL(
                    "INSERT OR IGNORE INTO song_artist_map (songId, artistId, position) VALUES (?, ?, ?)",
                    arrayOf<Any>(songId, artistId, position),
                )
            }

            if (cleanAlbumId != null && cleanAlbumId in existingAlbumIds) {
                db.execSQL(
                    "INSERT OR IGNORE INTO song_album_map (songId, albumId, `index`) VALUES (?, ?, 0)",
                    arrayOf<Any>(songId, cleanAlbumId),
                )
            }
        }

        // 4. Merge playlists (respecting Vibra's UNIQUE index on playlist.browseId)
        val playlistIdByBrowseId = HashMap<String, String>()
        val localPlaylistIdByLowerName = HashMap<String, String>()
        db.query("SELECT id, name, browseId FROM playlist").use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1)?.trim().orEmpty()
                val browseId = if (cursor.isNull(2)) null else cursor.getString(2)?.trim()?.takeIf { it.isNotEmpty() }
                if (browseId != null) {
                    playlistIdByBrowseId[browseId] = id
                } else if (name.isNotEmpty()) {
                    localPlaylistIdByLowerName.putIfAbsent(name.lowercase(), id)
                }
            }
        }

        for (playlist in snapshot.playlists) {
            val cleanName = playlist.name.trim()
            if (cleanName.isEmpty()) continue
            val effectiveBrowseId =
                if (playlist.localCopy) null else playlist.browseId?.trim()?.takeIf { it.isNotEmpty() }

            val existingTargetId =
                if (effectiveBrowseId != null) {
                    playlistIdByBrowseId[effectiveBrowseId]
                } else {
                    localPlaylistIdByLowerName[cleanName.lowercase()]
                }
            val effectiveBookmarkedAt = playlist.bookmarkedAt ?: playlist.createdAt ?: nowMs
            val isNewPlaylist = existingTargetId == null
            val targetPlaylistId =
                existingTargetId?.also { existingId ->
                    db.execSQL(
                        "UPDATE playlist SET " +
                            "bookmarkedAt = COALESCE(bookmarkedAt, ?), " +
                            "thumbnailUrl = COALESCE(thumbnailUrl, ?) " +
                            "WHERE id = ?",
                        arrayOf<Any?>(effectiveBookmarkedAt, playlist.thumbnailUrl, existingId),
                    )
                } ?: run {
                    val newId = PlaylistEntity.generatePlaylistId()
                    db.execSQL(
                        "INSERT INTO playlist " +
                            "(id, name, browseId, createdAt, lastUpdateTime, isEditable, bookmarkedAt, " +
                            "remoteSongCount, playEndpointParams, thumbnailUrl, shuffleEndpointParams, " +
                            "radioEndpointParams, customOrder, isLocal, isAutoSync, songSortType, songSortDescending, isHidden) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, NULL, NULL, ?, NULL, NULL, NULL, 0, 0, NULL, NULL, 0)",
                        arrayOf<Any?>(
                            newId,
                            cleanName,
                            effectiveBrowseId,
                            playlist.createdAt ?: nowMs,
                            playlist.lastUpdateTime ?: nowMs,
                            if (playlist.isEditable) 1 else 0,
                            effectiveBookmarkedAt,
                            playlist.thumbnailUrl,
                        ),
                    )
                    if (effectiveBrowseId != null) {
                        playlistIdByBrowseId[effectiveBrowseId] = newId
                    } else {
                        localPlaylistIdByLowerName[cleanName.lowercase()] = newId
                    }
                    newId
                }

            val existingPlaylistSongs = HashSet<String>()
            var maxPosition = -1
            db.query(
                "SELECT songId, position FROM playlist_song_map WHERE playlistId = ?",
                arrayOf<Any>(targetPlaylistId),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let(existingPlaylistSongs::add)
                    val pos = cursor.getInt(1)
                    if (pos > maxPosition) maxPosition = pos
                }
            }

            var nextPos = maxPosition + 1
            var songsAddedToPlaylist = 0
            for (rawSongId in playlist.songIds) {
                val songId = rawSongId.trim()
                if (songId.isEmpty() || songId !in existingSongIds) continue
                if (existingPlaylistSongs.add(songId)) {
                    db.execSQL(
                        "INSERT INTO playlist_song_map (playlistId, songId, position, setVideoId) VALUES (?, ?, ?, NULL)",
                        arrayOf<Any>(targetPlaylistId, songId, nextPos++),
                    )
                    songsAddedToPlaylist++
                }
            }
            if (isNewPlaylist || songsAddedToPlaylist > 0) {
                playlistsImported++
            }
        }

        // 5. Merge listening events (deduplicated by songId + timestamp)
        val existingEventKeys = HashSet<Pair<String, Long>>()
        if (snapshot.events.isNotEmpty()) {
            db.query("SELECT songId, timestamp FROM event").use { cursor ->
                while (cursor.moveToNext()) {
                    val sid = cursor.getString(0) ?: continue
                    val ts = cursor.getLong(1)
                    existingEventKeys.add(sid to ts)
                }
            }
        }
        for (event in snapshot.events) {
            val songId = event.songId.trim()
            if (songId.isEmpty() || songId !in existingSongIds) continue
            if (event.timestampMs <= 0L || event.playTimeMs <= 0L) continue
            if (existingEventKeys.add(songId to event.timestampMs)) {
                db.execSQL(
                    "INSERT INTO event (songId, timestamp, playTime) VALUES (?, ?, ?)",
                    arrayOf<Any>(songId, event.timestampMs, event.playTimeMs),
                )
                eventsAdded++
            }
        }

        // 6. Merge monthly play counts (idempotent via MAX on composite PK (song, year, month))
        if (snapshot.playCounts.isNotEmpty()) {
            val existingCounts = HashMap<Triple<String, Int, Int>, Int>()
            db.query("SELECT song, year, month, count FROM playCount").use { cursor ->
                while (cursor.moveToNext()) {
                    val sid = cursor.getString(0) ?: continue
                    existingCounts[Triple(sid, cursor.getInt(1), cursor.getInt(2))] = cursor.getInt(3)
                }
            }
            for (pc in snapshot.playCounts) {
                val songId = pc.songId.trim()
                if (songId.isEmpty() || songId !in existingSongIds) continue
                if (pc.year <= 0 || pc.month !in 1..12 || pc.count <= 0) continue
                val key = Triple(songId, pc.year, pc.month)
                val current = existingCounts[key]
                val mergedCount = if (current == null) pc.count else maxOf(current, pc.count)
                if (current == null || mergedCount != current) {
                    db.execSQL(
                        "INSERT OR REPLACE INTO playCount (song, year, month, count) VALUES (?, ?, ?, ?)",
                        arrayOf<Any>(songId, pc.year, pc.month, mergedCount),
                    )
                    existingCounts[key] = mergedCount
                    playCountsMerged++
                }
            }
        }

        // 7. Merge search history (UNIQUE on query)
        if (snapshot.searchHistory.isNotEmpty()) {
            val existingQueries = HashSet<String>()
            db.query("SELECT query FROM search_history").use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let(existingQueries::add)
                }
            }
            for (rawQuery in snapshot.searchHistory) {
                val query = rawQuery.trim()
                if (query.isEmpty()) continue
                if (existingQueries.add(query)) {
                    db.execSQL("INSERT OR IGNORE INTO search_history (query) VALUES (?)", arrayOf<Any>(query))
                    searchesAdded++
                }
            }
        }

        return ExternalImportSummary(
            source = snapshot.source,
            songsAdded = songsAdded,
            songsUpdated = songsUpdated,
            playlistsImported = playlistsImported,
            artistsAdded = artistsAdded,
            albumsAdded = albumsAdded,
            eventsAdded = eventsAdded,
            playCountsMerged = playCountsMerged,
            searchesAdded = searchesAdded,
        )
    }
}
