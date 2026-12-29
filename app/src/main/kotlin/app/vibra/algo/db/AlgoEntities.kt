/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// None of these tables points at `song` with a foreign key: the engine also knows songs that were
// never played, and a signal must survive the song row being cleaned up.

/** How one play ended. */
@Entity(tableName = "algo_signal", indices = [Index("songId"), Index("at")])
data class AlgoSignal(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: String,
    val artistId: String?,
    val at: Long,
    val playedMs: Long,
    val durationMs: Long,
    val outcome: Int,
    val source: Int,
    val discovery: Boolean,
    val bucket: Int,
    val sessionId: Long,
    val prevSongId: String?,
)

/** Decaying taste score of a song, artist or tag; bucket 0 is "always", 1..8 a moment of the week. */
@Entity(tableName = "algo_affinity", primaryKeys = ["kind", "ref", "bucket"])
data class AlgoAffinity(
    val kind: Int,
    val ref: String,
    val bucket: Int,
    val score: Double,
    val pos: Double,
    val neg: Double,
    val updatedAt: Long,
)

/** How open the listener is to new music in one moment of the week. */
@Entity(tableName = "algo_explore")
data class AlgoExplore(
    @PrimaryKey val bucket: Int,
    val alpha: Double,
    val beta: Double,
    val updatedAt: Long,
)

@Entity(tableName = "algo_song_feature")
data class AlgoSongFeature(
    @PrimaryKey val songId: String,
    val energy: Double?,
    val bpm: Double?,
    val loudness: Double?,
    val mbid: String?,
    val sources: Int,
    val status: Int,
    val fetchedAt: Long,
)

@Entity(tableName = "algo_song_tag", primaryKeys = ["songId", "tag"], indices = [Index("tag")])
data class AlgoSongTag(
    val songId: String,
    val tag: String,
    val weight: Double,
    val source: Int,
)

/** A song the engine found by itself, with enough data to play it without a `song` row. */
@Entity(tableName = "algo_candidate", indices = [Index("servedAt")])
data class AlgoCandidate(
    @PrimaryKey val songId: String,
    val title: String,
    val artistsJson: String,
    val albumId: String?,
    val albumTitle: String?,
    val duration: Int,
    val thumbnailUrl: String?,
    val explicit: Boolean,
    val source: Int,
    val seedId: String?,
    val weight: Double,
    val discovery: Boolean,
    val addedAt: Long,
    val servedAt: Long?,
)

/**
 * Persistent impression & click ledger for Home items (albums, playlists, artists, songs), keyed by
 * [app.vibra.home.HomeFeedBlender.canonicalIdentityKey]. Tracks repeated exposures without clicks so
 * persistently ignored items cool down and rotate out across app restarts.
 */
@Entity(tableName = "algo_home_impression", indices = [Index("lastShownAt")])
data class AlgoHomeImpression(
    @PrimaryKey val canonicalKey: String,
    val ignoredCount: Int,
    val lastShownAt: Long,
    val lastClickedAt: Long?,
)
