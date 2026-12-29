/*
 * Vibra (2026) — LastWave LyricsProvider bridge for ArchiveTune/Vibra lyrics chain.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.lyrics.lastwave

import android.content.Context
import moe.rukamori.archivetune.BuildConfig
import moe.rukamori.archivetune.constants.EnableLastWaveLyricsKey
import moe.rukamori.archivetune.lyrics.LyricsProvider
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.get

object LastWaveLyricsProvider : LyricsProvider {
    private const val VIBRA_REPO_URL = "https://github.com/progettarsi/vibra-music"
    private const val FALLBACK_STAGGER_MS = 750L

    private val client: LastWaveClient by lazy {
        LastWaveClient(
            userAgent = "Vibra/${BuildConfig.VERSION_NAME} ($VIBRA_REPO_URL)",
        )
    }

    override val name: String = "LastWave"

    override val fallbackStaggerMs: Long = FALLBACK_STAGGER_MS

    override fun isEnabled(context: Context): Boolean = context.dataStore[EnableLastWaveLyricsKey] ?: true

    override suspend fun getLyrics(
        id: String,
        title: String,
        artist: String,
        album: String?,
        duration: Int,
    ): Result<String> =
        client.getLyrics(
            videoId = id,
            title = title,
            artist = artist,
            album = album,
            durationSeconds = duration,
        )
}
