/*
 * Vibra (2026) — LastWave Lyrics API DTO models.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.lyrics.lastwave

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LastWaveLyricsResponse(
    val id: Long = 0L,
    val title: String = "",
    val artist: String = "",
    val album: String? = null,
    @SerialName("durationMs")
    val durationMs: Long? = null,
    @SerialName("syncType")
    val syncType: String? = null,
    val source: String? = null,
    val lines: List<LastWaveLine> = emptyList(),
)

@Serializable
data class LastWaveLine(
    val start: Long? = null,
    val end: Long? = null,
    val text: String = "",
    @SerialName("isBg")
    val isBg: Boolean = false,
    val vocalist: String? = null,
    val romanized: String? = null,
    val words: List<LastWaveWord>? = null,
)

@Serializable
data class LastWaveWord(
    val text: String = "",
    val start: Long? = null,
    val end: Long? = null,
)
