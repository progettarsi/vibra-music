/*
 * Vibra (2026) — quality-prioritized local library matcher and per-track override store
 * for playing device-local audio files seamlessly inside YouTube playlists and queues.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.playback

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.Immutable
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.db.entities.FormatEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.utils.FuzzyMatcher
import moe.rukamori.archivetune.utils.isLocalMediaId
import org.json.JSONObject
import timber.log.Timber

/** User override for how a specific non-local track resolves against the local library. */
@Immutable
sealed interface LocalPlaybackOverride {
    /** Explicitly play the chosen local song URI instead of auto-matching or remote streaming. */
    @Immutable
    data class UseLocal(val localSongId: String) : LocalPlaybackOverride

    /** Explicitly bypass auto-matching and stream from YouTube/remote sources for this track. */
    @Immutable
    data object ForceRemote : LocalPlaybackOverride
}

/** Comparable quality ranking for choosing the highest-quality local file among valid matches. */
@Immutable
data class LocalAudioQualityRank(
    val tier: Int,
    val sampleRateHz: Int,
    val effectiveBitrateBps: Int,
    val contentLength: Long,
    val isLossless: Boolean,
    val isHiRes: Boolean,
    val badgeLabel: String,
) : Comparable<LocalAudioQualityRank> {
    override fun compareTo(other: LocalAudioQualityRank): Int {
        if (tier != other.tier) return tier.compareTo(other.tier)
        if (sampleRateHz != other.sampleRateHz) return sampleRateHz.compareTo(other.sampleRateHz)
        if (effectiveBitrateBps != other.effectiveBitrateBps) {
            return effectiveBitrateBps.compareTo(other.effectiveBitrateBps)
        }
        return contentLength.compareTo(other.contentLength)
    }

    companion object {
        const val TIER_UNKNOWN = 0
        const val TIER_LOSSY_LOW = 1
        const val TIER_LOSSY_STANDARD = 2
        const val TIER_LOSSY_HIGH = 3
        const val TIER_LOSSLESS = 5
        const val TIER_HI_RES_LOSSLESS = 6
    }
}

@Immutable
data class LocalMatchResult(
    val localSong: Song,
    val isManual: Boolean,
    val score: Double,
    val qualityRank: LocalAudioQualityRank,
)

@Immutable
data class ActiveLocalPlaybackMatch(
    val mediaId: String,
    val localSongId: String,
    val localTitle: String,
    val localArtist: String?,
    val qualityBadge: String,
    val isManual: Boolean,
)

object LocalLibraryPlaybackMatcher {
    const val MIN_TITLE_SCORE = 0.85
    const val MIN_ARTIST_SCORE = 0.72
    const val MIN_COMBINED_SCORE = 0.88
    const val MAX_DURATION_DELTA_SECONDS = 6

    private val LosslessTokens = setOf("flac", "wav", "wave", "alac", "pcm", "aiff")

    internal fun isLocalUriId(id: String): Boolean {
        val trimmed = id.trim()
        return trimmed.startsWith("content://", ignoreCase = true) ||
            trimmed.startsWith("file://", ignoreCase = true) ||
            trimmed.startsWith("android.resource://", ignoreCase = true) ||
            trimmed.isLocalMediaId()
    }

    fun rankLocalSongQuality(song: Song): LocalAudioQualityRank =
        rankFormatQuality(format = song.format, durationSeconds = song.song.duration)

    fun rankFormatQuality(
        format: FormatEntity?,
        durationSeconds: Int,
    ): LocalAudioQualityRank {
        val mime = format?.mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val codecs = format?.codecs?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val sampleRate = format?.sampleRate?.takeIf { it > 0 } ?: 0
        val contentLength = format?.contentLength?.takeIf { it > 0L } ?: 0L
        val reportedBitrate = format?.bitrate?.takeIf { it > 0 } ?: 0
        val estimatedBitrate =
            if (reportedBitrate > 0) {
                reportedBitrate
            } else if (contentLength > 0L && durationSeconds > 0) {
                ((contentLength * 8L) / durationSeconds.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            } else {
                0
            }
        val kbps = estimatedBitrate / 1_000

        val isLossless =
            LosslessTokens.any { token -> mime.contains(token) || codecs.contains(token) } ||
                // ALAC in M4A container often reports audio/mp4 with high bitrate (> 550 kbps) before first decode.
                ((mime == "audio/mp4" || mime == "audio/x-m4a") && kbps >= 550)
        val isHiRes = isLossless && (sampleRate > 48_000 || kbps >= 1_800)

        val tier =
            when {
                isHiRes -> LocalAudioQualityRank.TIER_HI_RES_LOSSLESS
                isLossless -> LocalAudioQualityRank.TIER_LOSSLESS
                kbps >= 224 -> LocalAudioQualityRank.TIER_LOSSY_HIGH
                (mime.contains("opus") || codecs.contains("opus") || mime.contains("aac") || mime.contains("mp4")) && kbps >= 160 ->
                    LocalAudioQualityRank.TIER_LOSSY_HIGH
                kbps >= 112 -> LocalAudioQualityRank.TIER_LOSSY_STANDARD
                kbps > 0 -> LocalAudioQualityRank.TIER_LOSSY_LOW
                mime.isNotEmpty() || codecs.isNotEmpty() -> LocalAudioQualityRank.TIER_LOSSY_STANDARD
                else -> LocalAudioQualityRank.TIER_UNKNOWN
            }

        val badgeLabel =
            when {
                mime.contains("flac") || codecs.contains("flac") -> if (isHiRes) "HI-RES FLAC" else "FLAC"
                mime.contains("wav") || mime.contains("wave") || codecs.contains("pcm") -> if (isHiRes) "HI-RES WAV" else "WAV"
                mime.contains("alac") || codecs.contains("alac") -> if (isHiRes) "HI-RES ALAC" else "ALAC"
                isLossless -> if (isHiRes) "HI-RES" else "LOSSLESS"
                mime.contains("opus") || codecs.contains("opus") -> if (kbps > 0) "OPUS ${kbps}k" else "OPUS"
                mime.contains("mpeg") || mime.contains("mp3") -> if (kbps > 0) "MP3 ${kbps}k" else "MP3"
                mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> if (kbps > 0) "AAC ${kbps}k" else "AAC"
                mime.contains("ogg") || mime.contains("vorbis") -> if (kbps > 0) "OGG ${kbps}k" else "OGG"
                kbps > 0 -> "${kbps}k"
                else -> "LOCAL"
            }

        return LocalAudioQualityRank(
            tier = tier,
            sampleRateHz = sampleRate,
            effectiveBitrateBps = estimatedBitrate,
            contentLength = contentLength,
            isLossless = isLossless,
            isHiRes = isHiRes,
            badgeLabel = badgeLabel,
        )
    }

    fun findMatch(
        targetMediaId: String,
        title: String,
        artists: List<String>,
        durationSeconds: Int?,
        localSongs: List<Song>,
        autoMatchEnabled: Boolean,
        override: LocalPlaybackOverride?,
    ): LocalMatchResult? {
        if (targetMediaId.isBlank() || isLocalUriId(targetMediaId)) return null

        when (override) {
            LocalPlaybackOverride.ForceRemote -> return null
            is LocalPlaybackOverride.UseLocal -> {
                val manualSong =
                    localSongs.firstOrNull { it.song.isLocal && it.id == override.localSongId }
                        ?: return null
                return LocalMatchResult(
                    localSong = manualSong,
                    isManual = true,
                    score = 1.0,
                    qualityRank = rankLocalSongQuality(manualSong),
                )
            }
            null -> Unit
        }

        if (!autoMatchEnabled) return null
        val normalizedTargetTitle = FuzzyMatcher.normalize(title)
        if (normalizedTargetTitle.isEmpty()) return null
        val cleanArtists = artists.map(String::trim).filter(String::isNotEmpty)
        val normalizedTargetArtists = cleanArtists.map(FuzzyMatcher::normalize).filter(String::isNotEmpty)
        val targetDuration = durationSeconds?.takeIf { it > 0 }

        var best: LocalMatchResult? = null
        var bestDurationDelta = Int.MAX_VALUE

        for (candidate in localSongs) {
            if (!candidate.song.isLocal) continue
            val normalizedCandidateTitle = FuzzyMatcher.normalize(candidate.title)
            if (normalizedCandidateTitle.isEmpty()) continue

            val titleScore = FuzzyMatcher.jaroWinkler(title, candidate.title)
            if (titleScore < MIN_TITLE_SCORE) continue

            val candidateArtistNames = candidate.artists.map { it.name.trim() }.filter(String::isNotEmpty)
            if (normalizedTargetArtists.isNotEmpty() && candidateArtistNames.isNotEmpty()) {
                val bestArtistScore =
                    candidateArtistNames.maxOf { candArtist ->
                        cleanArtists.maxOf { reqArtist -> FuzzyMatcher.jaroWinkler(candArtist, reqArtist) }
                    }
                if (bestArtistScore < MIN_ARTIST_SCORE) continue
            }

            val combinedScore = FuzzyMatcher.songScore(candidate, title, cleanArtists)
            if (!FuzzyMatcher.isMatch(combinedScore, MIN_COMBINED_SCORE)) continue

            val candDuration = candidate.song.duration.takeIf { it > 0 }
            val durationDelta =
                if (targetDuration != null && candDuration != null) {
                    val delta = abs(targetDuration - candDuration)
                    if (delta > MAX_DURATION_DELTA_SECONDS) continue
                    delta
                } else {
                    Int.MAX_VALUE
                }

            val rank = rankLocalSongQuality(candidate)
            val current = LocalMatchResult(
                localSong = candidate,
                isManual = false,
                score = combinedScore,
                qualityRank = rank,
            )

            if (best == null || isPreferredCandidate(current, durationDelta, best, bestDurationDelta)) {
                best = current
                bestDurationDelta = durationDelta
            }
        }

        return best
    }

    private fun isPreferredCandidate(
        candidate: LocalMatchResult,
        candidateDurationDelta: Int,
        incumbent: LocalMatchResult,
        incumbentDurationDelta: Int,
    ): Boolean {
        val qualityCmp = candidate.qualityRank.compareTo(incumbent.qualityRank)
        if (qualityCmp != 0) return qualityCmp > 0
        if (candidate.score != incumbent.score) return candidate.score > incumbent.score
        return candidateDurationDelta < incumbentDurationDelta
    }

    /** Ranks scanned local songs for the per-track manual picker dialog. */
    fun rankLocalCandidatesForPicker(
        query: String,
        targetTitle: String,
        targetArtists: List<String>,
        localSongs: List<Song>,
        limit: Int = 80,
    ): List<Pair<Song, LocalAudioQualityRank>> {
        val locals = localSongs.filter { it.song.isLocal }
        if (locals.isEmpty()) return emptyList()
        val trimmedQuery = query.trim()
        val normalizedQuery = FuzzyMatcher.normalize(trimmedQuery)

        val scored =
            locals.mapNotNull { candidate ->
                val rank = rankLocalSongQuality(candidate)
                if (normalizedQuery.isEmpty()) {
                    val matchScore = FuzzyMatcher.songScore(candidate, targetTitle, targetArtists)
                    Triple(candidate, rank, matchScore)
                } else {
                    val hayTitle = FuzzyMatcher.normalize(candidate.title)
                    val hayArtist = FuzzyMatcher.normalize(candidate.artists.joinToString(" ") { it.name })
                    val hayAlbum = FuzzyMatcher.normalize(candidate.song.albumName.orEmpty())
                    val tokens = normalizedQuery.split(' ').filter(String::isNotEmpty)
                    val combinedHay = "$hayTitle $hayArtist $hayAlbum"
                    val substringHit = tokens.all { token -> combinedHay.contains(token) }
                    val fuzzyHit = FuzzyMatcher.jaroWinkler(trimmedQuery, candidate.title)
                    val artistFuzzy =
                        candidate.artists.maxOfOrNull { FuzzyMatcher.jaroWinkler(trimmedQuery, it.name) } ?: 0.0
                    val score = maxOf(fuzzyHit, artistFuzzy * 0.9) + if (substringHit) 0.5 else 0.0
                    if (!substringHit && score < 0.55) null else Triple(candidate, rank, score)
                }
            }

        return scored
            .sortedWith(
                compareByDescending<Triple<Song, LocalAudioQualityRank, Double>> { (_, _, score) ->
                    // Group strong matches (>= 0.85) together so quality wins within the same song,
                    // while still keeping closer matches above unrelated tracks.
                    if (score >= 0.85) 1 else 0
                }.thenByDescending { (_, rank, score) ->
                    if (score >= 0.85) rank.tier else 0
                }.thenByDescending { (_, _, score) ->
                    score
                }.thenByDescending { (_, rank, _) ->
                    rank
                },
            )
            .take(limit)
            .map { (song, rank, _) -> song to rank }
    }
}

@Singleton
class LocalPlaybackOverrideStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val file = AtomicFile(File(context.filesDir, FILE_NAME))
    private val lock = Any()
    @Volatile private var loaded = false
    private val _overrides = MutableStateFlow<Map<String, LocalPlaybackOverride>>(emptyMap())
    val overrides: StateFlow<Map<String, LocalPlaybackOverride>> = _overrides.asStateFlow()

    val isLoaded: Boolean
        get() = loaded

    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            _overrides.value = readFromDiskLocked()
            loaded = true
        }
    }

    /** Non-blocking in-memory read safe for Main-thread fast-path checks; returns null if not loaded yet. */
    fun peekOverride(mediaId: String): LocalPlaybackOverride? {
        if (mediaId.isBlank() || !loaded) return null
        return _overrides.value[mediaId]
    }

    fun getOverride(mediaId: String): LocalPlaybackOverride? {
        if (mediaId.isBlank()) return null
        ensureLoaded()
        return _overrides.value[mediaId]
    }

    fun hasManualLocalOverride(mediaId: String): Boolean =
        getOverride(mediaId) is LocalPlaybackOverride.UseLocal

    suspend fun setManualLocal(
        mediaId: String,
        localSongId: String,
    ) {
        if (mediaId.isBlank() || localSongId.isBlank()) return
        updateMap { it[mediaId] = LocalPlaybackOverride.UseLocal(localSongId) }
    }

    suspend fun setForceRemote(mediaId: String) {
        if (mediaId.isBlank()) return
        updateMap { it[mediaId] = LocalPlaybackOverride.ForceRemote }
    }

    suspend fun clearOverride(mediaId: String) {
        if (mediaId.isBlank()) return
        updateMap { it.remove(mediaId) }
    }

    private suspend fun updateMap(mutate: (MutableMap<String, LocalPlaybackOverride>) -> Unit) {
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                if (!loaded) {
                    _overrides.value = readFromDiskLocked()
                    loaded = true
                }
                val next = LinkedHashMap(_overrides.value)
                mutate(next)
                writeToDiskLocked(next)
                _overrides.value = next.toMap()
            }
        }
    }

    private fun readFromDiskLocked(): Map<String, LocalPlaybackOverride> =
        runCatching {
            if (!file.baseFile.exists()) return emptyMap()
            val text = String(file.readFully(), StandardCharsets.UTF_8)
            if (text.isBlank()) return emptyMap()
            val root = JSONObject(text)
            val result = LinkedHashMap<String, LocalPlaybackOverride>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val raw = root.optString(key, "").trim()
                if (raw == REMOTE_SENTINEL) {
                    result[key] = LocalPlaybackOverride.ForceRemote
                } else if (raw.isNotEmpty()) {
                    result[key] = LocalPlaybackOverride.UseLocal(raw)
                }
            }
            result
        }.onFailure {
            Timber.w(it, "Failed to read local playback overrides")
        }.getOrDefault(emptyMap())

    private fun writeToDiskLocked(map: Map<String, LocalPlaybackOverride>) {
        val root = JSONObject()
        map.forEach { (mediaId, override) ->
            when (override) {
                LocalPlaybackOverride.ForceRemote -> root.put(mediaId, REMOTE_SENTINEL)
                is LocalPlaybackOverride.UseLocal -> root.put(mediaId, override.localSongId)
            }
        }
        val payload = root.toString().toByteArray(StandardCharsets.UTF_8)
        val out = file.startWrite()
        try {
            out.write(payload)
            out.flush()
            file.finishWrite(out)
        } catch (t: Throwable) {
            file.failWrite(out)
            throw t
        }
    }

    private companion object {
        const val FILE_NAME = "vibra_local_playback_overrides.json"
        const val REMOTE_SENTINEL = "__REMOTE__"
    }
}

@Singleton
class LocalPlaybackMatchTracker @Inject constructor() {
    private val _activeMatches = MutableStateFlow<Map<String, ActiveLocalPlaybackMatch>>(emptyMap())
    val activeMatches: StateFlow<Map<String, ActiveLocalPlaybackMatch>> = _activeMatches.asStateFlow()

    fun markActive(match: ActiveLocalPlaybackMatch) {
        _activeMatches.update { current ->
            val next = LinkedHashMap(current)
            next.remove(match.mediaId)
            next[match.mediaId] = match
            while (next.size > MAX_ENTRIES) {
                val oldestKey = next.keys.firstOrNull() ?: break
                next.remove(oldestKey)
            }
            next
        }
    }

    fun clear(mediaId: String) {
        if (mediaId.isBlank()) return
        _activeMatches.update { current ->
            if (mediaId !in current) current else current - mediaId
        }
    }

    fun activeFor(mediaId: String): ActiveLocalPlaybackMatch? = _activeMatches.value[mediaId]

    private companion object {
        const val MAX_ENTRIES = 64
    }
}
