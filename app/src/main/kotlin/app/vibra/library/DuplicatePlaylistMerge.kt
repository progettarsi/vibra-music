/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.library

import moe.rukamori.archivetune.db.DatabaseDao
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.db.entities.PlaylistSongMap
import java.time.LocalDateTime

internal data class DuplicateTrackMergePlan(
    val entriesToUpdate: List<PlaylistSongMap>,
    val entriesToInsert: List<PlaylistSongMap>,
)

/**
 * Total, deterministic ordering where the preferred survivor copy sorts first (`< 0`).
 *
 * Priority:
 * 1. Bookmarked (`bookmarkedAt != null`)
 * 2. Auto-sync enabled (`isAutoSync`)
 * 3. Higher `songCount`
 * 4. Currently pinned (`id in pinnedIds`)
 * 5. Newer `lastUpdateTime`
 * 6. Newer `createdAt`
 * 7. `isEditable`
 * 8. Already canonical `browseId` (no `VL` prefix / surrounding whitespace)
 * 9. Lexicographically smaller `id`
 */
internal fun duplicatePlaylistComparator(pinnedIds: Set<String> = emptySet()): Comparator<Playlist> =
    Comparator { first, second ->
        val firstBookmarked = first.playlist.bookmarkedAt != null
        val secondBookmarked = second.playlist.bookmarkedAt != null
        if (firstBookmarked != secondBookmarked) {
            return@Comparator if (firstBookmarked) -1 else 1
        }

        if (first.playlist.isAutoSync != second.playlist.isAutoSync) {
            return@Comparator if (first.playlist.isAutoSync) -1 else 1
        }

        val bySongCount = second.songCount.compareTo(first.songCount)
        if (bySongCount != 0) return@Comparator bySongCount

        val firstPinned = first.id in pinnedIds
        val secondPinned = second.id in pinnedIds
        if (firstPinned != secondPinned) {
            return@Comparator if (firstPinned) -1 else 1
        }

        val byLastUpdated = compareNullableDateTimesDesc(first.playlist.lastUpdateTime, second.playlist.lastUpdateTime)
        if (byLastUpdated != 0) return@Comparator byLastUpdated

        val byCreatedAt = compareNullableDateTimesDesc(first.playlist.createdAt, second.playlist.createdAt)
        if (byCreatedAt != 0) return@Comparator byCreatedAt

        if (first.playlist.isEditable != second.playlist.isEditable) {
            return@Comparator if (first.playlist.isEditable) -1 else 1
        }

        val firstCanonical = isCanonicalRemoteBrowseId(first.playlist.browseId)
        val secondCanonical = isCanonicalRemoteBrowseId(second.playlist.browseId)
        if (firstCanonical != secondCanonical) {
            return@Comparator if (firstCanonical) -1 else 1
        }

        first.id.compareTo(second.id)
    }

internal fun preferredPlaylistCopy(
    current: Playlist,
    candidate: Playlist,
    pinnedIds: Set<String> = emptySet(),
): Playlist =
    if (duplicatePlaylistComparator(pinnedIds).compare(candidate, current) < 0) candidate else current

/**
 * Merges local and remote metadata from [duplicates] (ordered best-to-worst) onto [survivor],
 * setting the canonical [canonicalBrowseId] and preserving user state (`bookmarkedAt`,
 * `isAutoSync`, custom cover, custom order, sort preferences, visibility, and timestamps).
 */
internal fun mergePlaylistEntityMetadata(
    survivor: PlaylistEntity,
    duplicates: List<PlaylistEntity>,
    canonicalBrowseId: String,
): PlaylistEntity {
    val all = listOf(survivor) + duplicates
    val mergedBookmarkedAt = all.mapNotNull { it.bookmarkedAt }.maxOrNull()
    val mergedIsAutoSync = survivor.isAutoSync || duplicates.any { it.isAutoSync }
    val mergedIsHidden = survivor.isHidden && duplicates.all { it.isHidden }
    val mergedCreatedAt = all.mapNotNull { it.createdAt }.minOrNull()
    val mergedLastUpdateTime = all.mapNotNull { it.lastUpdateTime }.maxOrNull()
    val mergedCustomOrder = survivor.customOrder ?: duplicates.mapNotNull { it.customOrder }.minOrNull()
    val mergedName =
        survivor.name.ifBlank {
            duplicates.firstNotNullOfOrNull { it.name.takeIf(String::isNotBlank) } ?: survivor.name
        }
    val mergedThumbnailUrl =
        when {
            survivor.hasLocalCustomCover -> survivor.thumbnailUrl
            else ->
                duplicates.firstOrNull { it.hasLocalCustomCover }?.thumbnailUrl
                    ?: survivor.thumbnailUrl?.takeIf { survivor.hasCustomCover }
                    ?: duplicates.firstOrNull { it.hasCustomCover }?.thumbnailUrl
                    ?: survivor.thumbnailUrl
                    ?: duplicates.firstNotNullOfOrNull { it.thumbnailUrl }
        }
    val (mergedSortType, mergedSortDescending) =
        if (survivor.songSortType != null) {
            survivor.songSortType to survivor.songSortDescending
        } else {
            val donorSort = duplicates.firstOrNull { it.songSortType != null }
            if (donorSort != null) {
                donorSort.songSortType to donorSort.songSortDescending
            } else {
                null to (survivor.songSortDescending ?: duplicates.firstNotNullOfOrNull { it.songSortDescending })
            }
        }
    val mergedRemoteSongCount =
        survivor.remoteSongCount?.takeIf { it > 0 }
            ?: duplicates.mapNotNull { it.remoteSongCount?.takeIf { count -> count > 0 } }.maxOrNull()
            ?: survivor.remoteSongCount
            ?: duplicates.firstNotNullOfOrNull { it.remoteSongCount }

    return survivor.copy(
        name = mergedName,
        browseId = canonicalBrowseId,
        createdAt = mergedCreatedAt,
        lastUpdateTime = mergedLastUpdateTime,
        // Keep survivor's editability: PlaylistEntity.isEditable defaults to true, so OR-ing with a
        // stale copy could mark a public third-party playlist falsely editable.
        isEditable = survivor.isEditable,
        bookmarkedAt = mergedBookmarkedAt,
        remoteSongCount = mergedRemoteSongCount,
        playEndpointParams = survivor.playEndpointParams ?: duplicates.firstNotNullOfOrNull { it.playEndpointParams },
        thumbnailUrl = mergedThumbnailUrl,
        shuffleEndpointParams = survivor.shuffleEndpointParams ?: duplicates.firstNotNullOfOrNull { it.shuffleEndpointParams },
        radioEndpointParams = survivor.radioEndpointParams ?: duplicates.firstNotNullOfOrNull { it.radioEndpointParams },
        customOrder = mergedCustomOrder,
        isLocal = false,
        isAutoSync = mergedIsAutoSync,
        songSortType = mergedSortType,
        songSortDescending = mergedSortDescending,
        isHidden = mergedIsHidden,
    )
}

/**
 * Plans a deduplicated merge of [duplicateEntriesList] into [survivorEntries] while guaranteeing
 * contiguous `0..N-1` positions, preserving distinct `setVideoId` occurrences, and enriching
 * unbound survivor entries with a matching duplicate's `setVideoId` rather than duplicating them.
 */
internal fun planDuplicateTrackMerge(
    survivorId: String,
    survivorEntries: List<PlaylistSongMap>,
    duplicateEntriesList: List<List<PlaylistSongMap>>,
): DuplicateTrackMergePlan {
    val orderedSurvivor =
        survivorEntries.sortedWith(compareBy<PlaylistSongMap>({ it.position }, { it.id }))
    val normalizedSurvivor =
        orderedSurvivor.mapIndexed { idx, entry ->
            if (entry.position == idx) entry else entry.copy(position = idx)
        }.toMutableList()
    val dirtySurvivorIndices = LinkedHashSet<Int>()
    orderedSurvivor.forEachIndexed { idx, entry ->
        if (entry.position != idx) dirtySurvivorIndices += idx
    }

    val existingSetIds = HashSet<String>(normalizedSurvivor.size)
    val existingSongIds = HashSet<String>(normalizedSurvivor.size)
    val unboundSurvivorIndicesBySongId = HashMap<String, ArrayDeque<Int>>()
    normalizedSurvivor.forEachIndexed { idx, entry ->
        existingSongIds += entry.songId
        val setId = entry.setVideoId?.takeIf(String::isNotBlank)
        if (setId != null) {
            existingSetIds += setId
        } else {
            unboundSurvivorIndicesBySongId.getOrPut(entry.songId) { ArrayDeque() }.addLast(idx)
        }
    }

    var nextPosition = normalizedSurvivor.size
    val toInsert = mutableListOf<PlaylistSongMap>()
    val unboundInsertedIndicesBySongId = HashMap<String, ArrayDeque<Int>>()

    for (dupEntries in duplicateEntriesList) {
        val orderedDup = dupEntries.sortedWith(compareBy<PlaylistSongMap>({ it.position }, { it.id }))
        for (entry in orderedDup) {
            val setId = entry.setVideoId?.takeIf(String::isNotBlank)
            if (setId != null) {
                if (setId in existingSetIds) continue
                val unboundSurvivorIdx = unboundSurvivorIndicesBySongId[entry.songId]?.removeFirstOrNull()
                if (unboundSurvivorIdx != null) {
                    normalizedSurvivor[unboundSurvivorIdx] = normalizedSurvivor[unboundSurvivorIdx].copy(setVideoId = setId)
                    dirtySurvivorIndices += unboundSurvivorIdx
                    existingSetIds += setId
                    continue
                }
                val unboundInsertedIdx = unboundInsertedIndicesBySongId[entry.songId]?.removeFirstOrNull()
                if (unboundInsertedIdx != null) {
                    toInsert[unboundInsertedIdx] = toInsert[unboundInsertedIdx].copy(setVideoId = setId)
                    existingSetIds += setId
                    continue
                }
                existingSetIds += setId
                existingSongIds += entry.songId
                toInsert +=
                    PlaylistSongMap(
                        playlistId = survivorId,
                        songId = entry.songId,
                        position = nextPosition++,
                        setVideoId = setId,
                    )
            } else {
                if (!existingSongIds.add(entry.songId)) continue
                val insertedIdx = toInsert.size
                toInsert +=
                    PlaylistSongMap(
                        playlistId = survivorId,
                        songId = entry.songId,
                        position = nextPosition++,
                        setVideoId = null,
                    )
                unboundInsertedIndicesBySongId.getOrPut(entry.songId) { ArrayDeque() }.addLast(insertedIdx)
            }
        }
    }

    val toUpdate = dirtySurvivorIndices.sorted().map { normalizedSurvivor[it] }
    return DuplicateTrackMergePlan(
        entriesToUpdate = toUpdate,
        entriesToInsert = toInsert,
    )
}

/**
 * Atomically merges a group of duplicate `PL...` / `VLPL...` playlists inside an active Room
 * transaction, returning the remapped `duplicateId -> survivorId` entries (empty if skipped).
 *
 * Transaction ordering is strict to satisfy `UNIQUE(playlist.browseId)`:
 * 1. Re-read fresh rows inside the transaction and verify protection predicates.
 * 2. Migrate tracks (`playlist_song_map`), tags (`playlist_tag_map`), and Spotify links/imports
 *    from losing duplicates to the survivor.
 * 3. Delete losing duplicate rows BEFORE updating the survivor's canonical `browseId`.
 * 4. Update the survivor with merged metadata and canonical `browseId`.
 */
internal suspend fun mergeDuplicatePlaylistGroupInTx(
    dao: DatabaseDao,
    normalizedBrowseId: String,
    pinnedIds: Set<String> = emptySet(),
    isProtected: suspend (List<Playlist>) -> Boolean = { false },
    remapSpotifyLinks: suspend (fromId: String, toId: String) -> Unit = { _, _ -> },
): Map<String, String> {
    if (normalizedBrowseId.isBlank()) return emptyMap()
    val fresh =
        dao
            .playlistsByNormalizedBrowseId(normalizedBrowseId)
            .filter { matchesNormalizedPlaylistBrowseId(it.playlist.browseId, normalizedBrowseId) }
    if (fresh.size < 2) return emptyMap()
    if (isProtected(fresh)) return emptyMap()

    val ordered = fresh.sortedWith(duplicatePlaylistComparator(pinnedIds))
    val survivor = ordered.first()
    val duplicates = ordered.drop(1)

    // 1. Merge tracks onto the survivor without creating duplicates and keeping contiguous positions.
    val survivorEntries = dao.playlistEntries(survivor.id)
    val duplicateEntriesList = duplicates.map { dup -> dao.playlistEntries(dup.id) }
    val trackPlan =
        planDuplicateTrackMerge(
            survivorId = survivor.id,
            survivorEntries = survivorEntries,
            duplicateEntriesList = duplicateEntriesList,
        )
    trackPlan.entriesToUpdate.forEach { entry -> dao.update(entry) }
    trackPlan.entriesToInsert.forEach { entry -> dao.insertPlaylistEntry(entry) }

    // 2. Merge playlist tags (playlist_tag_map has no FK CASCADE, so clean up duplicate rows explicitly).
    val migratedTags =
        duplicates.flatMap { dup ->
            dao.playlistTagMaps(dup.id).map { map ->
                map.copy(playlistId = survivor.id)
            }
        }
    if (migratedTags.isNotEmpty()) {
        dao.insertAllPlaylistTagMaps(migratedTags)
    }
    duplicates.forEach { dup ->
        dao.removeAllPlaylistTags(dup.id)
    }

    // 3. Re-point Spotify playlist links & import provenance before deleting duplicate rows.
    duplicates.forEach { dup ->
        remapSpotifyLinks(dup.id, survivor.id)
        dao.remapSpotifyPlaylistImportLocalId(dup.id, survivor.id)
        dao.deleteSpotifyImportBySource("playlist_snapshot", dup.id)
    }

    // 4. Delete losing duplicates BEFORE canonicalizing survivor.browseId to avoid UNIQUE constraint failure.
    duplicates.forEach { dup ->
        dao.delete(dup.playlist)
    }

    // 5. Persist merged metadata + canonical browseId on the survivor.
    val mergedSurvivor =
        mergePlaylistEntityMetadata(
            survivor = survivor.playlist,
            duplicates = duplicates.map { it.playlist },
            canonicalBrowseId = normalizedBrowseId,
        )
    if (mergedSurvivor != survivor.playlist) {
        dao.update(mergedSurvivor)
    }

    return duplicates.associate { dup -> dup.id to survivor.id }
}

private fun isCanonicalRemoteBrowseId(browseId: String?): Boolean {
    if (browseId.isNullOrBlank()) return false
    val normalized = normalizeRemotePlaylistBrowseId(browseId).ifBlank { browseId.trim() }
    return browseId == normalized
}

private fun compareNullableDateTimesDesc(
    first: LocalDateTime?,
    second: LocalDateTime?,
): Int {
    if (first == second) return 0
    if (first == null) return 1
    if (second == null) return -1
    return second.compareTo(first)
}
