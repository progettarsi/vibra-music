/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.content.Context
import app.vibra.algo.AlgoEngine
import app.vibra.algo.profile.bucketOf
import app.vibra.metadata.MetadataEnrichmentRegistry
import app.vibra.player.resolvePreferredCoverUrl
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import timber.log.Timber

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface VibraQuickPicksWidgetEntryPoint {
    fun musicDatabase(): MusicDatabase

    fun algoEngine(): AlgoEngine

    fun metadataEnrichmentRegistry(): MetadataEnrichmentRegistry
}

/**
 * Offline-first data loader for the Quick Picks adaptive widget.
 * Combines live/cached Home Quick Picks, `app.vibra.algo.AlgoEngine` moment & discovery candidates,
 * and local Room DB (`quickPicks`, `recentSongs`, `mostPlayedSongs`, `likedSongsPreview`, `allSongs`)
 * so the widget stays fresh even when MusicService is stopped or the device is offline.
 */
internal object VibraQuickPicksRepository {
    private const val ALGO_READY_TIMEOUT_MS = 1_200L
    private const val THIRTY_DAYS_MS = 30L * 24L * 60L * 60L * 1_000L

    suspend fun loadQuickPickPool(
        context: Context,
        externalHomeCandidates: List<QuickPickCandidate> = emptyList(),
        previousSnapshot: QuickPicksWidgetSnapshot = QuickPicksWidgetSnapshot.Empty,
        nowMs: Long = System.currentTimeMillis(),
    ): List<QuickPickWidgetItem> =
        withContext(Dispatchers.IO) {
            val entryPoint =
                runCatching {
                    EntryPointAccessors.fromApplication(
                        context.applicationContext,
                        VibraQuickPicksWidgetEntryPoint::class.java,
                    )
                }.onFailure { error ->
                    Timber.tag("VibraWidget").w(error, "QuickPicks EntryPoint unavailable")
                }.getOrNull()

            val database = entryPoint?.musicDatabase()
            val algo = entryPoint?.algoEngine()
            val enrichmentRegistry = entryPoint?.metadataEnrichmentRegistry()

            val blockedArtistIds =
                runCatching { database?.getBlockedArtistIds()?.toSet().orEmpty() }
                    .getOrDefault(emptySet())
            val blockedArtistNames =
                runCatching { database?.algo?.blockedArtistNames()?.mapTo(HashSet()) { it.name }.orEmpty() }
                    .getOrDefault(emptySet())

            val candidates = ArrayList<QuickPickCandidate>(64)

            // 1. Live Home Quick Picks (when pushed from HomeViewModel)
            candidates += externalHomeCandidates

            // 2. AlgoEngine offline-first personalized candidates (familiar for current time bucket + discoveries)
            if (algo != null && algo.active) {
                val ready = withTimeoutOrNull(ALGO_READY_TIMEOUT_MS) { algo.awaitReady() } != null
                if (ready) {
                    val bucket = bucketOf(nowMs)
                    val familiar =
                        runCatching { algo.pool.familiar(bucket, nowMs, 16) }
                            .getOrDefault(emptyList())
                    val found =
                        runCatching { algo.pool.found(12) }
                            .getOrDefault(emptyList())
                    familiar.forEach { meta ->
                        candidates += meta.toCandidate(enrichmentRegistry, blockedArtistIds)
                    }
                    found.forEach { meta ->
                        candidates += meta.toCandidate(enrichmentRegistry, blockedArtistIds)
                    }
                }
            }

            // 3. Local Room DB Quick Picks + Recent + Most Played + Liked + All Songs fallback
            if (database != null) {
                runCatching { database.quickPicks(nowMs).first() }
                    .getOrDefault(emptyList())
                    .take(24)
                    .forEach { song ->
                        candidates += song.toCandidate(enrichmentRegistry, blockedArtistIds)
                    }

                runCatching { database.recentSongs(limit = 24).first() }
                    .getOrDefault(emptyList())
                    .forEach { song ->
                        candidates += song.toCandidate(enrichmentRegistry, blockedArtistIds)
                    }

                runCatching { database.mostPlayedSongs(nowMs - THIRTY_DAYS_MS, limit = 20).first() }
                    .getOrDefault(emptyList())
                    .forEach { song ->
                        candidates += song.toCandidate(enrichmentRegistry, blockedArtistIds)
                    }

                runCatching { database.likedSongsPreview(limit = 16).first() }
                    .getOrDefault(emptyList())
                    .forEach { song ->
                        candidates += song.toCandidate(enrichmentRegistry, blockedArtistIds)
                    }

                if (candidates.size < VibraQuickPicksSelector.DEFAULT_POOL_LIMIT) {
                    runCatching { database.allSongs().first() }
                        .getOrDefault(emptyList())
                        .take(24)
                        .forEach { song ->
                            candidates += song.toCandidate(enrichmentRegistry, blockedArtistIds)
                        }
                }
            }

            // 4. Preserve previously persisted picks as a low-priority tail if offline DB was sparse,
            //    while always re-validating against current Room artist block flags & IDs.
            val previousDbSongsById =
                if (database != null && previousSnapshot.items.isNotEmpty()) {
                    runCatching {
                        database.getSongsByIds(previousSnapshot.items.map { it.songId }).associateBy { it.id }
                    }.getOrDefault(emptyMap())
                } else {
                    emptyMap()
                }
            previousSnapshot.items.forEach { item ->
                val dbSong = previousDbSongsById[item.songId]
                val mergedArtistIds =
                    buildSet {
                        item.artistIds.forEach { id -> if (id.isNotBlank()) add(id) }
                        dbSong?.artists?.forEach { artist -> if (artist.id.isNotBlank()) add(artist.id) }
                    }
                val hasBlockedInDb =
                    dbSong?.artists?.any { it.blockedAt != null || it.id in blockedArtistIds } == true
                candidates +=
                    QuickPickCandidate(
                        songId = item.songId,
                        title = item.title,
                        artist = item.artist,
                        artistIds = mergedArtistIds,
                        artworkUrl = item.artworkUrl,
                        fallbackArtworkUrl = item.fallbackArtworkUrl,
                        albumId = item.albumId,
                        albumTitle = item.albumTitle,
                        durationSec = item.durationSec,
                        isExplicit = item.isExplicit,
                        isPodcast = dbSong?.song?.isPodcast == true,
                        hasBlockedArtist = hasBlockedInDb,
                    )
            }

            val previousCacheBySongId =
                previousSnapshot.items.associate { item ->
                    item.songId to (item.candidateArtworkUrls().firstOrNull() to item.artCachePath)
                }

            VibraQuickPicksSelector.buildQuickPickPool(
                candidates = candidates,
                maxCount = VibraQuickPicksSelector.DEFAULT_POOL_LIMIT,
                maxPerArtist = VibraQuickPicksSelector.DEFAULT_MAX_PER_ARTIST,
                previousCacheBySongId = previousCacheBySongId,
                blockedArtistIds = blockedArtistIds,
                blockedArtistNames = blockedArtistNames,
            )
        }

    fun candidatesFromSongs(
        songs: List<Song>,
        enrichmentRegistry: MetadataEnrichmentRegistry? = null,
        blockedArtistIds: Set<String> = emptySet(),
    ): List<QuickPickCandidate> = songs.map { it.toCandidate(enrichmentRegistry, blockedArtistIds) }

    fun candidatesFromSongItems(
        items: List<SongItem>,
        blockedArtistIds: Set<String> = emptySet(),
    ): List<QuickPickCandidate> =
        items.map { item ->
            val artistLine = item.artists.joinToString(", ") { it.name }.trim()
            val primaryArtistId = item.artists.firstOrNull()?.id ?: item.artists.firstOrNull()?.name
            val artistIds = item.artists.mapNotNull { artist -> artist.id?.takeIf(String::isNotBlank) }.toSet()
            val hasBlocked = item.artists.any { artist -> artist.id != null && artist.id in blockedArtistIds }
            QuickPickCandidate(
                songId = item.id,
                title = item.title,
                artist = artistLine,
                artistIds = artistIds,
                primaryArtistKey = primaryArtistId,
                artworkUrl = item.thumbnail.takeIf { it.isNotBlank() },
                fallbackArtworkUrl = null,
                albumId = item.album?.id,
                albumTitle = item.album?.name,
                durationSec = item.duration ?: -1,
                isExplicit = item.explicit,
                isPodcast = item.isPodcast,
                hasBlockedArtist = hasBlocked,
            )
        }

    private fun Song.toCandidate(
        enrichmentRegistry: MetadataEnrichmentRegistry?,
        blockedArtistIds: Set<String>,
    ): QuickPickCandidate {
        val meta = toMediaMetadata()
        val artistIds = artists.mapNotNull { it.id.takeIf(String::isNotBlank) }.toSet()
        val hasBlocked =
            artists.any { it.blockedAt != null || it.id in blockedArtistIds }
        val rawFallback = song.thumbnailUrl?.takeIf { it.isNotBlank() }
        val preferred =
            resolvePreferredCoverUrl(
                metadata = meta,
                enrichmentRegistry = enrichmentRegistry,
                fallbackUrl = rawFallback,
            )
        return QuickPickCandidate(
            songId = song.id,
            title = song.title,
            artist = artists.joinToString(", ") { it.name }.trim(),
            artistIds = artistIds,
            primaryArtistKey = artists.firstOrNull()?.id ?: artists.firstOrNull()?.name,
            artworkUrl = preferred,
            fallbackArtworkUrl = rawFallback?.takeIf { it != preferred },
            albumId = album?.id ?: song.albumId,
            albumTitle = album?.title ?: song.albumName,
            durationSec = song.duration,
            isExplicit = song.explicit,
            isPodcast = song.isPodcast,
            hasBlockedArtist = hasBlocked,
        )
    }

    private fun MediaMetadata.toCandidate(
        enrichmentRegistry: MetadataEnrichmentRegistry?,
        blockedArtistIds: Set<String>,
    ): QuickPickCandidate {
        val artistIds = artists.mapNotNull { it.id?.takeIf(String::isNotBlank) }.toSet()
        val hasBlocked = artists.any { it.id != null && it.id in blockedArtistIds }
        val rawFallback = thumbnailUrl?.takeIf { it.isNotBlank() }
        val preferred =
            resolvePreferredCoverUrl(
                metadata = this,
                enrichmentRegistry = enrichmentRegistry,
                fallbackUrl = rawFallback,
            )
        return QuickPickCandidate(
            songId = id,
            title = title,
            artist = artists.joinToString(", ") { it.name }.trim(),
            artistIds = artistIds,
            primaryArtistKey = artists.firstOrNull()?.id ?: artists.firstOrNull()?.name,
            artworkUrl = preferred,
            fallbackArtworkUrl = rawFallback?.takeIf { it != preferred },
            albumId = album?.id,
            albumTitle = album?.title,
            durationSec = duration,
            isExplicit = explicit,
            isPodcast = isPodcast,
            hasBlockedArtist = hasBlocked,
        )
    }
}
