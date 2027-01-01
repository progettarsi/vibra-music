/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.local

import app.vibra.performance.sortedByCollationKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import moe.rukamori.archivetune.db.entities.Song
import java.text.Collator
import java.time.LocalDateTime
import java.util.Locale

internal enum class LocalSongSortType {
    MODIFIED,
    NAME,
    ARTIST,
    ALBUM,
}

// Filtering a stable order preserves ties, including the reversed order used for descending lists.
// Keeping `descending` downstream of the sort stage makes direction flips O(1) via `asReversed()`.
internal fun Flow<List<Song>>.localSongResults(
    query: Flow<String>,
    sortType: LocalSongSortType,
    descending: Flow<Boolean>,
    locale: Locale,
): Flow<List<Song>> =
    map { songs -> songs.sortedForLocalLibrary(sortType, locale) }
        .combine(descending.distinctUntilChanged()) { sorted, desc ->
            if (desc) sorted.asReversed() else sorted
        }.combine(query.conflate().distinctUntilChanged()) { songs, text ->
            if (text.isBlank()) {
                songs
            } else {
                songs.filter { song ->
                    song.song.title.contains(text, ignoreCase = true) ||
                        song.song.albumName.orEmpty().contains(text, ignoreCase = true) ||
                        song.artists.any { artist -> artist.name.contains(text, ignoreCase = true) }
                }
            }
        }.flowOn(Dispatchers.Default)

internal fun Flow<List<Song>>.localSongResults(
    query: Flow<String>,
    sortType: LocalSongSortType,
    descending: Boolean,
    locale: Locale,
): Flow<List<Song>> = localSongResults(query, sortType, flowOf(descending), locale)

private fun List<Song>.sortedForLocalLibrary(sortType: LocalSongSortType, locale: Locale): List<Song> {
    if (size < 2) return this
    fun collator() = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
    return when (sortType) {
        LocalSongSortType.MODIFIED -> sortedBy { it.song.dateModified ?: LocalDateTime.MIN }
        LocalSongSortType.NAME -> sortedByCollationKey(collator()) { it.song.title }
        LocalSongSortType.ARTIST -> sortedByCollationKey(collator()) { song -> song.artists.joinToString("") { it.name } }
        LocalSongSortType.ALBUM -> sortedByCollationKey(collator()) { it.song.albumName.orEmpty() }
    }
}
