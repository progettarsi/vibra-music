/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.mediainfo

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import app.vibra.mediainfo.TrackDetailsExtras
import com.google.common.collect.ImmutableList

@Immutable
sealed interface MediaInfoState<out T> {
    data object Loading : MediaInfoState<Nothing>

    @Immutable
    data class Success<T>(val data: T) : MediaInfoState<T>

    data object Empty : MediaInfoState<Nothing>

    @Immutable
    data class Error(val reason: MediaInfoError) : MediaInfoState<Nothing>
}

enum class MediaInfoError {
    Network,
    Unavailable,
}

@Immutable
data class LocalMediaInfo(
    val title: String?,
    val artists: String?,
    val artwork: String?,
    val isLocal: Boolean,
    val format: MediaInfoFormat?,
    val albumName: String? = null,
    val durationSeconds: Int? = null,
    // Vibra: unified provenance, audio analysis (AutoDJ/Algo), and personal listening stats.
    val extras: TrackDetailsExtras? = null,
)

@Immutable
data class MediaInfoFormat(
    val itag: Int,
    val mimeType: String,
    val codecs: String,
    val bitrate: Int,
    val sampleRate: Int?,
    val loudnessDb: Double?,
    val contentLength: Long,
    val sourceLabel: String? = null,
    val bitDepth: Int? = null,
)

@Immutable
data class MediaInfoMetadata(
    val title: String?,
    val author: String?,
    val artwork: String?,
    val description: String?,
    val subscribers: String?,
)

@Immutable
data class MediaInfoStatistics(
    val views: Int?,
    val likes: Int?,
    val dislikes: Int?,
)

@Immutable
data class MediaInfoData(
    val local: MediaInfoState<LocalMediaInfo>,
    val metadata: MediaInfoState<MediaInfoMetadata>,
    val statistics: MediaInfoState<MediaInfoStatistics>,
)

@Immutable
data class MediaInfoDetail(@param:StringRes val labelRes: Int, val value: String?)

@Immutable
data class MediaInfoMetric(
    @param:StringRes val labelRes: Int,
    val value: String?,
    val displayValue: String? = value,
)

@Immutable
data class MediaInfoUiModel(
    val videoId: String,
    val title: String,
    val subtitle: String?,
    val artwork: String?,
    val isLocal: Boolean,
    val metadata: MediaInfoState<MediaInfoMetadata>,
    val descriptionState: MediaInfoState<String>,
    val technicalDetails: MediaInfoState<ImmutableList<MediaInfoDetail>>,
    val statistics: MediaInfoState<MediaInfoStatistics>,
    val overview: ImmutableList<MediaInfoDetail>,
    val metrics: ImmutableList<MediaInfoMetric>,
    // Vibra: unified provenance, audio analysis (AutoDJ/Algo), and personal listening stats.
    val extras: TrackDetailsExtras? = null,
)

sealed interface MediaInfoEvent {
    data class Copy(val value: String) : MediaInfoEvent
}
