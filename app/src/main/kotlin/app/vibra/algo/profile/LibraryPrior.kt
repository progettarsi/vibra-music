/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.profile

import app.vibra.algo.AlgoTuning

/** What the library says, before any listening: the raw facts the prior is computed from. */
data class LibraryFacts(
    val liked: Set<String> = emptySet(),
    val saved: Set<String> = emptySet(),
    /** Song id to the number of playlists that hold it. */
    val inPlaylists: Map<String, Int> = emptyMap(),
    val followedArtists: Set<String> = emptySet(),
    /** One entry per saved album an artist has. */
    val savedAlbumArtists: List<String> = emptyList(),
    /** Songs the account plays most on Spotify, already matched to the library. */
    val spotifyTop: Set<String> = emptySet(),
    val songArtists: Map<String, List<String>> = emptyMap(),
)

/**
 * A standing prior from the library, by song and by artist. It does not decay and it is not
 * learned: it is recomputed from the library whenever the library changes, so a like taken back
 * or a playlist deleted stops counting at once. Listening still outweighs it; this is what the
 * engine goes by before there is any listening to learn from.
 */
class LibraryPrior(
    val songs: Map<String, Double> = emptyMap(),
    val artists: Map<String, Double> = emptyMap(),
) {
    companion object {
        val EMPTY = LibraryPrior()
    }
}

internal fun libraryPrior(facts: LibraryFacts): LibraryPrior {
    val songs = HashMap<String, Double>()
    fun add(id: String, value: Double) {
        songs[id] = ((songs[id] ?: 0.0) + value).coerceAtMost(AlgoTuning.LIBRARY_SONG_CAP)
    }
    facts.liked.forEach { add(it, AlgoTuning.LIBRARY_LIKED) }
    facts.saved.forEach { add(it, AlgoTuning.LIBRARY_SAVED) }
    facts.inPlaylists.forEach { (id, count) ->
        if (count > 0) add(id, AlgoTuning.LIBRARY_PLAYLIST + if (count > 1) AlgoTuning.LIBRARY_PLAYLIST_MORE else 0.0)
    }
    facts.spotifyTop.forEach { add(it, AlgoTuning.LIBRARY_SPOTIFY_TOP) }

    // An artist counts for being followed, for each saved album, and for the songs of theirs
    // that are in the library; the last two are capped so a large discography does not swamp a follow.
    val fromSongs = HashMap<String, Double>()
    songs.forEach { (id, value) ->
        facts.songArtists[id].orEmpty().distinct().forEach { artist ->
            fromSongs[artist] = (fromSongs[artist] ?: 0.0) + value * AlgoTuning.LIBRARY_ARTIST_FROM_SONG
        }
    }
    val albums = facts.savedAlbumArtists.groupingBy { it }.eachCount()
    val artists = HashMap<String, Double>()
    (fromSongs.keys + albums.keys + facts.followedArtists).forEach { artist ->
        val value =
            (if (artist in facts.followedArtists) AlgoTuning.LIBRARY_FOLLOWED else 0.0) +
                (albums[artist] ?: 0).coerceAtMost(2) * AlgoTuning.LIBRARY_SAVED_ALBUM +
                (fromSongs[artist] ?: 0.0).coerceAtMost(AlgoTuning.LIBRARY_ARTIST_FROM_SONGS_CAP)
        if (value > 0.0) artists[artist] = value.coerceAtMost(AlgoTuning.LIBRARY_ARTIST_CAP)
    }
    return LibraryPrior(songs, artists)
}
