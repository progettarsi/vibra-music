/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import moe.rukamori.archivetune.spotify.SpotifyMapper
import moe.rukamori.archivetune.spotify.SpotifyTrackScorer
import moe.rukamori.archivetune.spotify.models.SpotifyAlbum
import moe.rukamori.archivetune.spotify.models.SpotifyArtist
import moe.rukamori.archivetune.spotify.models.SpotifyTrack
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.min

/**
 * Pure matching, fusion, and 3-way reconciliation rules shared by [SpotifySyncEngine] and
 * [SpotifyOutboxDrainer]. Kept free of Android/Room framework types for deterministic unit tests.
 */
object SpotifyLibraryFusion {
    const val INBOUND_TRACK_THRESHOLD = SpotifyTrackScorer.SONG_MIN_THRESHOLD
    const val OUTBOUND_TRACK_THRESHOLD = SpotifyTrackScorer.OUTBOUND_MIN_THRESHOLD
    const val ALBUM_FUSION_THRESHOLD = 0.78
    const val ARTIST_FUSION_THRESHOLD = 0.90

    const val MASS_REMOVAL_MIN_ITEMS = 25
    const val MASS_REMOVAL_RATIO = 0.20
    const val PLAYLIST_MASS_REMOVAL_MIN_SIZE = 10
    const val PLAYLIST_MASS_REMOVAL_RATIO = 0.50
    const val NON_EMPTY_GUARD_MIN_PREV = 10

    data class LocalSongCandidate(
        val id: String,
        val title: String,
        val artist: String,
        val durationSec: Int?,
    )

    data class LocalAlbumCandidate(
        val id: String,
        val title: String,
        val primaryArtist: String,
        val year: Int?,
    )

    data class LocalArtistCandidate(
        val id: String,
        val name: String,
    )

    data class MatchResult(
        val id: String,
        val confidence: Double,
    )

    /**
     * Conservative automatic playlist fusion policy (Carbon-approved):
     * - Never auto-fuses playlists explicitly unlinked by the user.
     * - Never auto-fuses empty playlists (0 songs on either side) to prevent accidental
     *   cross-account pollution; those can still be linked manually from the playlist menu.
     * - Auto-fuses only on strong name + track overlap evidence or very high track overlap.
     */
    fun shouldAutoFusePlaylist(
        spotifyName: String,
        localName: String,
        spotifySongIds: Collection<String>,
        localSongIds: Collection<String>,
        unlinkedByUser: Boolean = false,
    ): Boolean {
        if (unlinkedByUser) return false
        val remoteSet = spotifySongIds.toSet()
        val localSet = localSongIds.toSet()
        if (remoteSet.isEmpty() || localSet.isEmpty()) return false

        val shared = remoteSet.count { it in localSet }
        if (shared == 0) return false
        val minSize = min(remoteSet.size, localSet.size)
        val unionSize = remoteSet.size + localSet.size - shared
        val containment = shared.toDouble() / minSize.toDouble()
        val jaccard = shared.toDouble() / unionSize.toDouble()

        val normRemote = SpotifyMapper.normalizePlaylistName(spotifyName)
        val normLocal = SpotifyMapper.normalizePlaylistName(localName)
        val sameName = normRemote.isNotEmpty() && normRemote == normLocal

        return when {
            sameName && shared >= 3 && containment >= 0.70 && jaccard >= 0.55 -> true
            sameName && shared >= 2 && containment >= 0.67 && jaccard >= 0.60 -> true
            shared >= 5 && jaccard >= 0.85 -> true
            else -> false
        }
    }

    /**
     * Circuit breaker preventing silent library wipes on API glitches or truncated responses.
     */
    fun isSuspiciousMassRemoval(
        previousCount: Int,
        removedCount: Int,
        isPlaylist: Boolean = false,
    ): Boolean {
        if (removedCount <= 0 || previousCount <= 0) return false
        if (isPlaylist) {
            return previousCount >= PLAYLIST_MASS_REMOVAL_MIN_SIZE &&
                removedCount.toDouble() / previousCount.toDouble() > PLAYLIST_MASS_REMOVAL_RATIO
        }
        return removedCount > MASS_REMOVAL_MIN_ITEMS &&
            removedCount.toDouble() / previousCount.toDouble() > MASS_REMOVAL_RATIO
    }

    /** Rejects a sudden empty remote response when the previous sweep had >= 10 items. */
    fun isNonEmptyGuardTriggered(
        previousCount: Int,
        freshCount: Int,
    ): Boolean = previousCount >= NON_EMPTY_GUARD_MIN_PREV && freshCount == 0

    /**
     * Dedicated circuit breaker for Spotify's playlist list (`syncPlaylists`), where users
     * frequently own fewer than 10–25 playlists so the Liked Songs thresholds are too loose:
     * - Always blocks wiping ALL active playlists on a sudden empty remote response (`prevActiveCount > 0 && freshCount == 0`).
     * - Blocks suspicious >50% truncation sweeps once the user has at least 5 active Spotify playlists.
     */
    fun isSuspiciousPlaylistListRemoval(
        prevActiveCount: Int,
        freshCount: Int,
        removableCount: Int,
    ): Boolean {
        if (prevActiveCount <= 0) return false
        if (freshCount <= 0) return true
        if (removableCount <= 0) return false
        return prevActiveCount >= 5 && removableCount >= 3 && removableCount * 2 > prevActiveCount
    }

    /** Matches an incoming Spotify track against already-stored Room songs before hitting YouTube search. */
    fun findLocalSongMatch(
        track: SpotifyTrack,
        candidates: List<LocalSongCandidate>,
        minScore: Double = INBOUND_TRACK_THRESHOLD,
    ): MatchResult? {
        if (candidates.isEmpty() || track.name.isBlank()) return null
        val expected =
            SpotifyTrackScorer.TrackSpec(
                title = track.name,
                artists = track.artists.map { it.name }.filter { it.isNotBlank() },
                album = track.album?.name?.takeIf { it.isNotBlank() },
                durationMs = track.durationMs,
                isrc = track.isrc,
            )
        var bestId: String? = null
        var bestScore = -1.0
        for (candidate in candidates) {
            val eval =
                SpotifyTrackScorer.evaluate(
                    expected = expected,
                    candidate =
                        SpotifyTrackScorer.CandidateSpec(
                            title = candidate.title,
                            artists = listOf(candidate.artist).filter { it.isNotBlank() },
                            durationSec = candidate.durationSec,
                        ),
                    minThreshold = minScore,
                )
            if (eval.accepted && eval.score > bestScore) {
                bestScore = eval.score
                bestId = candidate.id
                if (bestScore >= SpotifyMapper.earlyExitThreshold()) break
            }
        }
        return if (bestId != null && bestScore >= minScore) MatchResult(bestId, bestScore) else null
    }

    /** Matches a Vibra/YouTube track against Spotify search candidates for outbound pushback (anti-cover gated). */
    fun findSpotifyTrackMatch(
        localTitle: String,
        localArtist: String,
        localDurationSec: Int?,
        candidates: List<SpotifyTrack>,
        minScore: Double = OUTBOUND_TRACK_THRESHOLD,
        localArtists: List<String> = listOf(localArtist).filter { it.isNotBlank() },
        localAlbum: String? = null,
    ): MatchResult? {
        if (candidates.isEmpty() || localTitle.isBlank()) return null
        val durationMs = (localDurationSec ?: 0).coerceAtLeast(0) * 1000
        val expected =
            SpotifyTrackScorer.TrackSpec(
                title = localTitle,
                artists = localArtists,
                album = localAlbum?.takeIf { it.isNotBlank() },
                durationMs = durationMs,
            )
        var bestId: String? = null
        var bestScore = -1.0
        for (candidate in candidates) {
            if (candidate.id.isBlank() || candidate.isLocal) continue
            val candidateDurationSec = if (candidate.durationMs > 0) candidate.durationMs / 1000 else null
            val eval =
                SpotifyTrackScorer.evaluate(
                    expected = expected,
                    candidate =
                        SpotifyTrackScorer.CandidateSpec(
                            title = candidate.name,
                            artists = candidate.artists.map { it.name }.filter { it.isNotBlank() },
                            album = candidate.album?.name,
                            durationSec = candidateDurationSec,
                        ),
                    minThreshold = minScore,
                )
            if (eval.accepted && eval.score > bestScore) {
                bestScore = eval.score
                bestId = candidate.id
                if (bestScore >= SpotifyMapper.earlyExitThreshold()) break
            }
        }
        return if (bestId != null && bestScore >= minScore) MatchResult(bestId, bestScore) else null
    }

    /** Matches an incoming Spotify saved album against existing Room albums (edition-aware). */
    fun findLocalAlbumMatch(
        spotifyAlbum: SpotifyAlbum,
        candidates: List<LocalAlbumCandidate>,
        minScore: Double = ALBUM_FUSION_THRESHOLD,
    ): MatchResult? {
        if (candidates.isEmpty() || spotifyAlbum.name.isBlank()) return null
        val spArtist = spotifyAlbum.artists.firstOrNull()?.name.orEmpty()
        val spYear = parseReleaseYear(spotifyAlbum.releaseDate)
        var bestId: String? = null
        var bestScore = -1.0
        for (candidate in candidates) {
            val score =
                SpotifyMapper.albumMatchScore(
                    titleA = spotifyAlbum.name,
                    artistA = spArtist,
                    yearA = spYear,
                    titleB = candidate.title,
                    artistB = candidate.primaryArtist,
                    yearB = candidate.year,
                )
            if (score > bestScore) {
                bestScore = score
                bestId = candidate.id
            }
        }
        return if (bestId != null && bestScore >= minScore) MatchResult(bestId, bestScore) else null
    }

    /** Reverse matches a Vibra album against Spotify search results. */
    fun findSpotifyAlbumMatch(
        localTitle: String,
        localArtist: String,
        localYear: Int?,
        candidates: List<SpotifyAlbum>,
        minScore: Double = ALBUM_FUSION_THRESHOLD,
    ): MatchResult? {
        if (candidates.isEmpty() || localTitle.isBlank()) return null
        var bestId: String? = null
        var bestScore = -1.0
        for (candidate in candidates) {
            if (candidate.id.isBlank()) continue
            val score =
                SpotifyMapper.albumMatchScore(
                    titleA = localTitle,
                    artistA = localArtist,
                    yearA = localYear,
                    titleB = candidate.name,
                    artistB = candidate.artists.firstOrNull()?.name.orEmpty(),
                    yearB = parseReleaseYear(candidate.releaseDate),
                )
            if (score > bestScore) {
                bestScore = score
                bestId = candidate.id
            }
        }
        return if (bestId != null && bestScore >= minScore) MatchResult(bestId, bestScore) else null
    }

    /** Matches an incoming Spotify followed artist against existing Room artists (Kana-safe). */
    fun findLocalArtistMatch(
        spotifyArtist: SpotifyArtist,
        candidates: List<LocalArtistCandidate>,
        minScore: Double = ARTIST_FUSION_THRESHOLD,
    ): MatchResult? {
        if (candidates.isEmpty() || spotifyArtist.name.isBlank()) return null
        val normTarget = SpotifyMapper.normalizeArtist(spotifyArtist.name)
        if (normTarget.isEmpty()) return null
        // Exact normalized match wins immediately.
        candidates.firstOrNull { SpotifyMapper.normalizeArtist(it.name) == normTarget }?.let {
            return MatchResult(it.id, 1.0)
        }
        var bestId: String? = null
        var bestScore = -1.0
        for (candidate in candidates) {
            val score = SpotifyMapper.artistMatchScore(spotifyArtist.name, candidate.name)
            if (score > bestScore) {
                bestScore = score
                bestId = candidate.id
            }
        }
        return if (bestId != null && bestScore >= minScore) MatchResult(bestId, bestScore) else null
    }

    /** Reverse matches a Vibra artist against Spotify search results. */
    fun findSpotifyArtistMatch(
        localName: String,
        candidates: List<SpotifyArtist>,
        minScore: Double = ARTIST_FUSION_THRESHOLD,
    ): MatchResult? {
        if (candidates.isEmpty() || localName.isBlank()) return null
        val normTarget = SpotifyMapper.normalizeArtist(localName)
        if (normTarget.isEmpty()) return null
        candidates.firstOrNull { it.id.isNotBlank() && SpotifyMapper.normalizeArtist(it.name) == normTarget }?.let {
            return MatchResult(it.id, 1.0)
        }
        var bestId: String? = null
        var bestScore = -1.0
        for (candidate in candidates) {
            if (candidate.id.isBlank()) continue
            val score = SpotifyMapper.artistMatchScore(localName, candidate.name)
            if (score > bestScore) {
                bestScore = score
                bestId = candidate.id
            }
        }
        return if (bestId != null && bestScore >= minScore) MatchResult(bestId, bestScore) else null
    }

    /**
     * 3-way playlist tracklist reconciliation (duplicate-aware):
     * - [previousRemote] is the multiset/list of canonical local song IDs last observed on Spotify.
     * - [freshRemote] is the newly pulled canonical local song IDs from Spotify (in order).
     * - [currentLocal] is Vibra's current local playlist song IDs (in order).
     *
     * On first fusion ([isInitialFusion] = true): takes the union, keeping Spotify's order first
     * and appending local-only songs (emitting [toPushToSpotify] and [toPushToYtm]).
     * On incremental syncs: applies remote additions and remote removals (respecting multiset counts
     * for duplicate tracks) while preserving local-only songs that were never in [previousRemote].
     */
    data class PlaylistReconcilePlan(
        val mergedSongIds: List<String>,
        val toPushToSpotify: List<String>,
        val toPushToYtmAdd: List<String>,
        val toPushToYtmRemove: List<String>,
        val removedCount: Int,
    )

    fun reconcilePlaylistTracks(
        previousRemote: List<String>,
        freshRemote: List<String>,
        currentLocal: List<String>,
        isInitialFusion: Boolean,
        canPushToSpotify: Boolean,
        canPushToYtm: Boolean,
    ): PlaylistReconcilePlan {
        if (isInitialFusion) {
            val remoteCounts = freshRemote.groupingBy { it }.eachCount().toMutableMap()
            val localExtras = mutableListOf<String>()
            for (songId in currentLocal) {
                val remaining = remoteCounts[songId] ?: 0
                if (remaining > 0) {
                    remoteCounts[songId] = remaining - 1
                } else {
                    localExtras += songId
                }
            }
            val localCounts = currentLocal.groupingBy { it }.eachCount().toMutableMap()
            val remoteExtras = mutableListOf<String>()
            for (songId in freshRemote) {
                val remaining = localCounts[songId] ?: 0
                if (remaining > 0) {
                    localCounts[songId] = remaining - 1
                } else {
                    remoteExtras += songId
                }
            }
            return PlaylistReconcilePlan(
                mergedSongIds = freshRemote + localExtras,
                toPushToSpotify = if (canPushToSpotify) localExtras else emptyList(),
                toPushToYtmAdd = if (canPushToYtm) remoteExtras else emptyList(),
                toPushToYtmRemove = emptyList(),
                removedCount = 0,
            )
        }

        // Compute multiset diff between previousRemote and freshRemote.
        val prevCounts = previousRemote.groupingBy { it }.eachCount()
        val freshCounts = freshRemote.groupingBy { it }.eachCount()

        val removedMultiset = mutableMapOf<String, Int>()
        var totalRemoved = 0
        for ((songId, prevCount) in prevCounts) {
            val freshCount = freshCounts[songId] ?: 0
            if (prevCount > freshCount) {
                val delta = prevCount - freshCount
                removedMultiset[songId] = delta
                totalRemoved += delta
            }
        }

        // Identify local-only extras (occurrences in currentLocal that were not in previousRemote).
        val prevBudget = prevCounts.toMutableMap()
        val localExtras = mutableListOf<String>()
        for (songId in currentLocal) {
            val budget = prevBudget[songId] ?: 0
            if (budget > 0) {
                prevBudget[songId] = budget - 1
            } else {
                localExtras += songId
            }
        }

        // Merged order: freshRemote + retained local extras not already represented in freshRemote.
        val retainedLocalExtras = mutableListOf<String>()
        val existingFreshSet = freshRemote.groupingBy { it }.eachCount().toMutableMap()
        for (songId in previousRemote) {
            val c = existingFreshSet[songId] ?: 0
            if (c > 0) existingFreshSet[songId] = c - 1
        }
        for (songId in localExtras) {
            val freshAddedCount = existingFreshSet[songId] ?: 0
            if (freshAddedCount > 0) {
                existingFreshSet[songId] = freshAddedCount - 1
            } else {
                retainedLocalExtras += songId
            }
        }

        val ytmAdd = mutableListOf<String>()
        val localCountMap = currentLocal.groupingBy { it }.eachCount().toMutableMap()
        for (songId in freshRemote) {
            val c = localCountMap[songId] ?: 0
            if (c > 0) {
                localCountMap[songId] = c - 1
            } else {
                ytmAdd += songId
            }
        }
        val ytmRemove =
            buildList {
                for ((songId, count) in removedMultiset) {
                    repeat(count) { add(songId) }
                }
            }

        return PlaylistReconcilePlan(
            mergedSongIds = freshRemote + retainedLocalExtras,
            toPushToSpotify = emptyList(),
            toPushToYtmAdd = if (canPushToYtm) ytmAdd else emptyList(),
            toPushToYtmRemove = if (canPushToYtm) ytmRemove else emptyList(),
            removedCount = totalRemoved,
        )
    }

    /** Generates a deterministic duplicate-safe `remoteKey` for playlist items. */
    fun playlistItemRemoteKey(
        trackId: String,
        uid: String?,
        occurrenceIndex: Int,
    ): String = uid?.takeIf { it.isNotBlank() } ?: "$trackId#$occurrenceIndex"

    fun parseReleaseYear(releaseDate: String?): Int? =
        releaseDate?.trim()?.take(4)?.toIntOrNull()?.takeIf { it in 1900..2100 }

    fun parseIsoToLocalDateTime(iso: String?): LocalDateTime? =
        iso?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching {
                LocalDateTime.ofInstant(Instant.parse(raw), ZoneId.systemDefault())
            }.getOrNull()
        }
}
