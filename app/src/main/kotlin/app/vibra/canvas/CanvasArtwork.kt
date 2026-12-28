/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 *
 * Canvas / motion artwork: the model is modelled on BitChord's CanvasArtwork
 * (github.com/kushagrasinghx/BitChord, GPL-3.0), rewritten for Vibra.
 */

package app.vibra.canvas

import androidx.compose.runtime.Immutable

/** The catalogue / upstream source a clip came from. */
enum class CanvasSource {
    APPLE,
    BOIDU_APPLE,
    BOIDU_SPOTIFY,
    M8TEC,
    TIDAL,
    COMMUNITY,
    EXTERNAL,
}

/** Visual format of an animated artwork clip. */
enum class CanvasFormat {
    APPLE_TALL,
    SPOTIFY_CANVAS,
    APPLE_SQUARE,
    OTHER_PORTRAIT,
    OTHER_SQUARE,
}

/** User-configurable format preference for animated artwork in the Now Playing screen. */
enum class CanvasFormatPriority(val storedValue: String) {
    /** Default: Apple Music Tall > Spotify Canvas > Apple Music Square 1:1. */
    AUTO("AUTO"),

    /** Prefer 9:16 Spotify Canvas before Apple Music Tall / Square. */
    FULLSCREEN_CANVAS("FULLSCREEN_CANVAS"),

    /** Prefer Apple Music Tall (3:4) editorial motion, then Square, then Spotify Canvas. */
    APPLE_TALL("APPLE_TALL"),

    /** Prefer Square 1:1 inside the cover frame (never stretches full-screen). */
    SQUARE_COVER("SQUARE_COVER"),
    ;

    companion object {
        fun fromStoredValue(raw: String?): CanvasFormatPriority =
            entries.firstOrNull { it.storedValue.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

/** What is playing, reduced to what a lookup needs. Built from MediaMetadata (see toCanvasQuery). */
data class CanvasQuery(
    val mediaId: String,
    val title: String,
    val artists: List<String>,
    val album: String? = null,
    val durationSec: Int? = null,
    val isrc: String? = null,
    val spotifyTrackId: String? = null,
)

/** A provider's raw answer. It is verified against the [CanvasQuery] before it becomes a [CanvasArtwork]. */
data class CanvasCandidate(
    val url: String,
    val fallbackUrl: String? = null,
    val title: String?,
    val artist: String?,
    val album: String?,
    /** The vertical (3:4 or 9:16) rendition, when available: the phone player runs it full screen. */
    val portraitUrl: String? = null,
    val portraitFallbackUrl: String? = null,
    val format: CanvasFormat? = null,
    val durationSec: Int? = null,
    /** True when the candidate comes from album-level editorial motion rather than a track match. */
    val albumFallback: Boolean = false,
    /** True when an upstream endpoint doesn't echo track title/artist (e.g. Spotify Canvas proxy). */
    val trustedTrackMatch: Boolean = false,
)

/**
 * A short looping clip that stands in for the cover of the track [mediaId].
 *
 * [mediaId] is part of the value on purpose: two tracks of one album share a cover URL but not
 * necessarily a clip, so the presentation layer keys on this and never on the cover.
 * [fallbackUrl] is a second rendition tried once if [url] will not play.
 */
@Immutable
data class CanvasArtwork(
    val mediaId: String,
    val url: String,
    val fallbackUrl: String? = null,
    val source: CanvasSource,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    /** The vertical (3:4 or 9:16) rendition. When present the player shows the clip full screen, not inside the cover. */
    val portraitUrl: String? = null,
    val portraitFallbackUrl: String? = null,
    val format: CanvasFormat = defaultFormat(source, portraitUrl),
) {
    /**
     * What to play. Full screen takes the vertical rendition (and its fallback if any): a square
     * one stretched over a phone screen would be cropped to a sliver. The cover takes [url] and
     * its alternate.
     */
    fun playbackUrls(portrait: Boolean): List<String> =
        if (portrait && portraitUrl != null) {
            listOfNotNull(portraitUrl, portraitFallbackUrl)
        } else {
            listOfNotNull(url, fallbackUrl)
        }

    /** Whether this clip should render full-screen behind the player controls for [priority]. */
    fun shouldRenderFullScreen(
        priority: CanvasFormatPriority = CanvasFormatPriority.AUTO,
        landscape: Boolean = false,
    ): Boolean = !landscape && priority != CanvasFormatPriority.SQUARE_COVER && portraitUrl != null

    companion object {
        fun defaultFormat(source: CanvasSource, portraitUrl: String?): CanvasFormat =
            when (source) {
                CanvasSource.BOIDU_SPOTIFY -> CanvasFormat.SPOTIFY_CANVAS
                CanvasSource.APPLE, CanvasSource.BOIDU_APPLE, CanvasSource.M8TEC ->
                    if (portraitUrl != null) CanvasFormat.APPLE_TALL else CanvasFormat.APPLE_SQUARE
                CanvasSource.TIDAL, CanvasSource.COMMUNITY, CanvasSource.EXTERNAL ->
                    if (portraitUrl != null) CanvasFormat.OTHER_PORTRAIT else CanvasFormat.OTHER_SQUARE
            }
    }
}

/**
 * Unified provider interface for animated artwork & Canvas resolution.
 * Extends legacy [CanvasProvider] so existing providers and tests stay 100% compatible.
 */
interface AnimatedArtworkProvider : CanvasProvider {
    val providerId: String
        get() = source.name.lowercase()

    val supportedFormats: Set<CanvasFormat>
        get() = setOf(CanvasFormat.OTHER_SQUARE)

    suspend fun find(query: CanvasQuery, normalized: NormalizedArtworkQuery): CanvasCandidate?

    override suspend fun find(query: CanvasQuery): CanvasCandidate? =
        find(query, ArtworkQueryNormalizer.normalize(query))
}
