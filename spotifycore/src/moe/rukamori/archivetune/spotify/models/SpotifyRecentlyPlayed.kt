/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.spotify.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SpotifyRecentlyPlayedResponse(
    val items: List<SpotifyPlayHistoryItem> = emptyList(),
    val next: String? = null,
    val cursors: SpotifyPlayHistoryCursors? = null,
)

@Serializable
data class SpotifyPlayHistoryItem(
    val track: SpotifyTrack,
    @SerialName("played_at") val playedAt: String,
)

@Serializable
data class SpotifyPlayHistoryCursors(
    val after: String? = null,
    val before: String? = null,
)

@Serializable
data class SpotifyTracksBatchResponse(
    val tracks: List<SpotifyTrack?> = emptyList(),
)

/**
 * Fallback recently-played item parsed from Spotify Web Player's internal `spclient` feed
 * (`spclient.wg.spotify.com/recently-played/v3/user/{id}/recently-played`).
 */
data class SpotifySpclientRecentItem(
    val uri: String,
    val lastPlayedTimeSec: Long,
) {
    val trackId: String?
        get() = uri.removePrefix("spotify:track:").takeIf { uri.startsWith("spotify:track:") && it.isNotBlank() }
}
