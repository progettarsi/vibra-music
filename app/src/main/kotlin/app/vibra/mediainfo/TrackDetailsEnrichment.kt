/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.mediainfo

import androidx.compose.runtime.Immutable
import app.vibra.algo.db.AlgoSongFeature
import app.vibra.algo.db.AlgoSongTag
import app.vibra.algo.features.FeatureSource
import app.vibra.algo.features.LocalAudioFeatures
import app.vibra.algo.features.TagVocabulary
import app.vibra.algo.features.estimateEnergy
import app.vibra.algo.features.mergeTags
import app.vibra.dj.db.DjTrackProfileEntity
import com.google.common.collect.ImmutableList
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Raw personal listening counters queried from Room for one track. */
data class SongListeningStatsRow(
    val eventCount: Int = 0,
    val eventPlayTimeMs: Long = 0L,
    val lastPlayedEpochMillis: Long? = null,
    val lifetimePlayCount: Int = 0,
)

enum class TrackSourceKind {
    YOUTUBE,
    SPOTIFY,
    LOCAL,
}

enum class TrackEnergyLevel {
    LOW,
    MEDIUM,
    HIGH,
}

@Immutable
data class TrackSourceInfo(
    val kind: TrackSourceKind,
    val isMusicVideo: Boolean = false,
    val isPodcast: Boolean = false,
    val externalAudioSource: String? = null,
    val spotifyTrackId: String? = null,
)

@Immutable
data class TrackAudioAnalysis(
    val bpm: Int?,
    val energyPercent: Int?,
    val energyLevel: TrackEnergyLevel?,
    val musicalKey: String?,
    val camelotCode: String?,
    val tags: ImmutableList<String>,
) {
    val keyDisplay: String?
        get() = when {
            musicalKey != null && camelotCode != null -> "$musicalKey · $camelotCode"
            musicalKey != null -> musicalKey
            camelotCode != null -> camelotCode
            else -> null
        }
}

@Immutable
data class TrackPersonalStats(
    val playCount: Int,
    val totalPlayTimeMs: Long,
    val lastPlayedEpochMillis: Long?,
)

@Immutable
data class TrackDetailsExtras(
    val source: TrackSourceInfo,
    val analysis: TrackAudioAnalysis?,
    val personalStats: TrackPersonalStats?,
)

/**
 * Pure domain mappers and formatters for the unified Track Details dialog (`ShowMediaInfo`).
 */
object TrackDetailsMapper {
    private const val MAX_VISIBLE_TAGS = 6
    private const val MIN_KEY_CONFIDENCE = 0.15f

    // Camelot Wheel 0..11 = 1A..12A (minor), 12..23 = 1B..12B (major)
    // Mirrors app.vibra.dj.analysis.ChromaKeyEstimator.
    private val CAMELOT_TO_MUSICAL_KEY = arrayOf(
        "A♭m", "E♭m", "B♭m", "Fm", "Cm", "Gm", "Dm", "Am", "Em", "Bm", "F♯m", "C♯m",
        "B", "F♯", "D♭", "A♭", "E♭", "B♭", "F", "C", "G", "D", "A", "E",
    )

    fun resolveSource(
        isLocal: Boolean,
        hasSpotifyLink: Boolean,
        spotifyTrackId: String?,
        isMusicVideo: Boolean = false,
        isPodcast: Boolean = false,
        externalAudioSource: String? = null,
    ): TrackSourceInfo {
        val kind = when {
            isLocal -> TrackSourceKind.LOCAL
            hasSpotifyLink || !spotifyTrackId.isNullOrBlank() -> TrackSourceKind.SPOTIFY
            else -> TrackSourceKind.YOUTUBE
        }
        return TrackSourceInfo(
            kind = kind,
            isMusicVideo = !isLocal && isMusicVideo,
            isPodcast = !isLocal && isPodcast,
            externalAudioSource = externalAudioSource?.takeIf(String::isNotBlank),
            spotifyTrackId = if (kind == TrackSourceKind.SPOTIFY) spotifyTrackId?.takeIf(String::isNotBlank) else null,
        )
    }

    fun resolveAudioAnalysis(
        feature: AlgoSongFeature?,
        djProfile: DjTrackProfileEntity?,
        tags: List<AlgoSongTag>,
        formatLoudnessDb: Double?,
    ): TrackAudioAnalysis? {
        val mergedTags = mergeTags(tags.map { it.tag to it.weight.toFloat() })
        val djEstimate = djProfile?.let { LocalAudioFeatures.fromDjProfile(it) }
        val hasLocalFeature = feature != null && (feature.sources and FeatureSource.LOCAL_AUDIO) != 0

        val validBpmRange = LocalAudioFeatures.MIN_VALID_BPM..LocalAudioFeatures.MAX_VALID_BPM
        val rawBpm = when {
            hasLocalFeature && feature.bpm != null && feature.bpm.toFloat() in validBpmRange -> feature.bpm.toFloat()
            djEstimate?.bpm != null -> djEstimate.bpm
            else -> feature?.bpm?.toFloat()?.takeIf { it in validBpmRange }
        }
        val bpm = rawBpm?.takeIf { it in validBpmRange }?.roundToInt()

        val safeLoudnessDb =
            djEstimate?.loudnessDb?.toDouble()?.takeIf { it.isFinite() }
                ?: feature?.loudness?.takeIf { it.isFinite() }
                ?: formatLoudnessDb?.takeIf { it.isFinite() }

        val rawEnergy = when {
            hasLocalFeature && feature.energy?.isFinite() == true -> feature.energy.toFloat()
            djEstimate?.energy?.isFinite() == true -> djEstimate.energy
            feature?.energy?.isFinite() == true -> feature.energy.toFloat()
            else -> estimateEnergy(
                fromTags = TagVocabulary.energy(mergedTags),
                bpm = rawBpm,
                loudnessDb = safeLoudnessDb,
            )
        }?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)

        val energyPercent = rawEnergy?.let { (it * 100f).roundToInt().coerceIn(0, 100) }
        val energyLevel = energyPercent?.let(::classifyEnergy)

        val validKey = djProfile
            ?.takeIf { it.camelotKey in CAMELOT_TO_MUSICAL_KEY.indices && it.keyConfidence >= MIN_KEY_CONFIDENCE }
            ?.camelotKey
        val musicalKey = validKey?.let { CAMELOT_TO_MUSICAL_KEY[it] }
        val camelotCode = validKey?.let(::formatCamelotCode)

        val visibleTags = formatVisibleTags(mergedTags)

        if (bpm == null && energyPercent == null && musicalKey == null && visibleTags.isEmpty()) {
            return null
        }

        return TrackAudioAnalysis(
            bpm = bpm,
            energyPercent = energyPercent,
            energyLevel = energyLevel,
            musicalKey = musicalKey,
            camelotCode = camelotCode,
            tags = ImmutableList.copyOf(visibleTags),
        )
    }

    fun resolvePersonalStats(
        row: SongListeningStatsRow?,
        songTotalPlayTimeMs: Long = 0L,
    ): TrackPersonalStats? {
        val playCount = maxOf(row?.eventCount ?: 0, row?.lifetimePlayCount ?: 0).coerceAtLeast(0)
        val totalPlayTimeMs = maxOf(songTotalPlayTimeMs, row?.eventPlayTimeMs ?: 0L).coerceAtLeast(0L)
        val lastPlayed = row?.lastPlayedEpochMillis?.takeIf { it > 0L }
        if (playCount == 0 && totalPlayTimeMs == 0L && lastPlayed == null) {
            return null
        }
        return TrackPersonalStats(
            playCount = playCount,
            totalPlayTimeMs = totalPlayTimeMs,
            lastPlayedEpochMillis = lastPlayed,
        )
    }

    fun formatCamelotCode(camelotKey: Int): String? {
        if (camelotKey !in CAMELOT_TO_MUSICAL_KEY.indices) return null
        return if (camelotKey < 12) {
            "${camelotKey + 1}A"
        } else {
            "${camelotKey - 11}B"
        }
    }

    fun formatMusicalKey(camelotKey: Int): String? =
        CAMELOT_TO_MUSICAL_KEY.getOrNull(camelotKey)

    fun classifyEnergy(percent: Int): TrackEnergyLevel =
        when {
            percent < 38 -> TrackEnergyLevel.LOW
            percent < 70 -> TrackEnergyLevel.MEDIUM
            else -> TrackEnergyLevel.HIGH
        }

    fun formatVisibleTags(
        mergedTags: Map<String, Float>,
        limit: Int = MAX_VISIBLE_TAGS,
    ): List<String> =
        mergedTags.entries
            .asSequence()
            .filter { (tag, weight) -> tag.isNotBlank() && weight > 0f }
            .sortedWith(compareByDescending<Map.Entry<String, Float>> { it.value }.thenBy { it.key })
            .map { formatTagLabel(it.key) }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(limit)
            .toList()

    fun formatTagLabel(raw: String): String {
        val cleaned = raw.trim().replace(Regex("\\s+"), " ")
        return when (cleaned.lowercase(Locale.ROOT)) {
            "feelgood" -> "Feel-good"
            "r&b" -> "R&B"
            "edm" -> "EDM"
            "lo-fi", "lofi" -> "Lo-Fi"
            "hip hop", "hip-hop" -> "Hip-Hop"
            else -> cleaned.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
            }
        }
    }

    fun formatListeningDuration(durationMs: Long): String? {
        if (durationMs <= 0L) return null
        val totalSeconds = durationMs / 1_000L
        if (totalSeconds <= 0L) return null
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
            hours > 0L -> "${hours}h"
            minutes > 0L && seconds > 0L && hours == 0L && minutes < 10L -> "${minutes}m ${seconds}s"
            minutes > 0L -> "${minutes}m"
            else -> "${seconds}s"
        }
    }

    fun formatLastPlayed(
        epochMillis: Long,
        locale: Locale,
        @Suppress("UNUSED_PARAMETER") zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        // Room stores LocalDateTime via ZoneOffset.UTC (Converters.dateToTimestamp), so decode
        // back with ZoneOffset.UTC to preserve the recorded local wall-clock time.
        val formatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(locale)
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneOffset.UTC).format(formatter)
    }

    fun formatPlayCount(count: Int, locale: Locale): String =
        NumberFormat.getIntegerInstance(locale).format(count)

    fun formatLoudnessDb(loudnessDb: Double, locale: Locale): String {
        val normalized = if (loudnessDb == 0.0 || abs(loudnessDb) < 0.05) 0.0 else loudnessDb
        return String.format(locale, "%.1f dB", normalized)
    }
}
