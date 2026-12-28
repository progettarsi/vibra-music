/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.mediainfo

import app.vibra.mediainfo.TrackDetailsExtras
import app.vibra.mediainfo.TrackDetailsMapper
import app.vibra.modules.core.ExternalSourceRouter
import app.vibra.playback.LocalPlaybackMatchTracker
import app.vibra.spotify.db.SpotifyMatchCache
import app.vibra.spotify.db.SpotifyRemoteState
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.utils.isLocalMediaId

class MediaInfoRepository @Inject constructor(
    private val database: MusicDatabase,
    private val externalSourceRouter: ExternalSourceRouter,
    private val localPlaybackMatchTracker: LocalPlaybackMatchTracker,
) {
    // Vibra: enrich local track details with provenance, AutoDJ/Algo audio analysis, and personal listening stats.
    private data class TrackEnrichmentSnapshot(
        val spotifyTrackId: String?,
        val hasSpotifyLink: Boolean,
        val algoFeature: app.vibra.algo.db.AlgoSongFeature?,
        val algoTags: List<app.vibra.algo.db.AlgoSongTag>,
        val djProfile: app.vibra.dj.db.DjTrackProfileEntity?,
    )

    // Vibra: cancellation-safe DB query helper so coroutine cancellation is never swallowed.
    private suspend inline fun <T> queryOrNull(block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }

    private fun loadEnrichment(videoId: String): Flow<TrackEnrichmentSnapshot> = flow {
        val spotifyMatch = queryOrNull {
            database.spotifySync.matchByLocal(SpotifyMatchCache.KIND_TRACK, videoId)
        }
        val spotifyImportId = spotifyMatch?.sourceId ?: queryOrNull {
            database.spotifyImportSourceIdForLocal(videoId)
        }
        val hasSpotifyRemote = spotifyImportId != null || (queryOrNull {
            database.spotifySync.hasAnyRemoteStateForLocal(SpotifyRemoteState.KIND_LIKED_TRACK, videoId) ||
                database.spotifySync.hasAnyRemoteStateForLocal(SpotifyRemoteState.KIND_PLAYLIST_ITEM, videoId)
        } ?: false)
        val algoFeature = queryOrNull { database.algo.features(listOf(videoId)).firstOrNull() }
        val algoTags = queryOrNull { database.algo.tags(listOf(videoId)) }.orEmpty()
        val djProfile = queryOrNull { database.dj.get(videoId) }
        emit(
            TrackEnrichmentSnapshot(
                spotifyTrackId = spotifyImportId,
                hasSpotifyLink = hasSpotifyRemote,
                algoFeature = algoFeature,
                algoTags = algoTags,
                djProfile = djProfile,
            ),
        )
    }

    fun observeLocal(videoId: String): Flow<LocalMediaInfo> =
        combine(
            database.song(videoId),
            database.format(videoId),
            externalSourceRouter.activeStreamInfo,
            localPlaybackMatchTracker.activeMatches,
            combine(database.observeSongListeningStats(videoId), loadEnrichment(videoId)) { stats, enrich -> stats to enrich },
        ) { song, format, activeStreams, activeLocalMatches, (listeningStats, enrichment) ->
            val matchedLocal = activeLocalMatches[videoId]
            val matchedLocalFormat =
                matchedLocal?.let { match ->
                    queryOrNull { database.getFormatByIdBlocking(match.localSongId) }
                }
            val ext = if (matchedLocal == null) activeStreams[videoId] else null
            val resolvedFormat = when {
                matchedLocal != null -> {
                    val fmt = matchedLocalFormat
                    MediaInfoFormat(
                        itag = 0,
                        mimeType = fmt?.mimeType?.takeIf(String::isNotBlank) ?: matchedLocal.qualityBadge,
                        codecs = fmt?.codecs?.takeIf(String::isNotBlank) ?: matchedLocal.qualityBadge,
                        bitrate = fmt?.bitrate ?: 0,
                        sampleRate = fmt?.sampleRate,
                        loudnessDb = fmt?.loudnessDb ?: format?.loudnessDb ?: format?.perceptualLoudnessDb,
                        contentLength = fmt?.contentLength ?: 0L,
                        sourceLabel = "Local (${matchedLocal.qualityBadge})",
                    )
                }
                ext != null -> {
                    MediaInfoFormat(
                        itag = 0,
                        mimeType = ext.mimeType ?: ext.qualityLabel,
                        codecs = ext.codec ?: ext.qualityLabel,
                        bitrate = ext.bitrateBps ?: 0,
                        sampleRate = ext.sampleRateHz,
                        loudnessDb = format?.loudnessDb ?: format?.perceptualLoudnessDb,
                        contentLength = 0L,
                        sourceLabel = ext.sourceLabel,
                        bitDepth = ext.bitDepth,
                    )
                }
                else -> {
                    format?.let {
                        MediaInfoFormat(
                            itag = it.itag,
                            mimeType = it.mimeType,
                            codecs = it.codecs,
                            bitrate = it.bitrate,
                            sampleRate = it.sampleRate,
                            loudnessDb = it.loudnessDb ?: it.perceptualLoudnessDb,
                            contentLength = it.contentLength,
                        )
                    }
                }
            }
            val isLocal = song?.song?.isLocal == true || videoId.isLocalMediaId()
            val extras = TrackDetailsExtras(
                source = TrackDetailsMapper.resolveSource(
                    isLocal = isLocal,
                    hasSpotifyLink = enrichment.hasSpotifyLink,
                    spotifyTrackId = enrichment.spotifyTrackId,
                    isMusicVideo = song?.song?.isMusicVideo == true,
                    isPodcast = song?.song?.isPodcast == true,
                    externalAudioSource = matchedLocal?.let { "Local (${it.qualityBadge})" } ?: ext?.sourceLabel,
                ),
                analysis = TrackDetailsMapper.resolveAudioAnalysis(
                    feature = enrichment.algoFeature,
                    djProfile = enrichment.djProfile,
                    tags = enrichment.algoTags,
                    formatLoudnessDb = resolvedFormat?.loudnessDb,
                ),
                personalStats = TrackDetailsMapper.resolvePersonalStats(
                    row = listeningStats,
                    songTotalPlayTimeMs = song?.song?.totalPlayTime ?: 0L,
                ),
            )
            LocalMediaInfo(
                title = song?.title,
                artists = song?.artists?.takeIf { it.isNotEmpty() }?.joinToString { it.name },
                artwork = song?.thumbnailUrl,
                isLocal = isLocal,
                albumName = song?.song?.albumName,
                durationSeconds = song?.song?.duration?.takeIf { it > 0 },
                format = resolvedFormat,
                extras = extras,
            )
        }.flowOn(Dispatchers.IO)

    suspend fun metadata(videoId: String): MediaInfoMetadata = withContext(Dispatchers.IO) {
        val info = YouTube.getMediaMetadata(videoId)
        MediaInfoMetadata(
            title = info.title,
            author = info.author,
            artwork = info.authorThumbnail,
            description = info.description?.takeIf(String::isNotBlank),
            subscribers = info.subscribers,
        )
    }

    suspend fun statistics(videoId: String): MediaInfoStatistics = withContext(Dispatchers.IO) {
        val statistics = YouTube.getMediaStatistics(videoId)
        MediaInfoStatistics(
            views = statistics.viewCount,
            likes = statistics.likes,
            dislikes = statistics.dislikes,
        )
    }
}
