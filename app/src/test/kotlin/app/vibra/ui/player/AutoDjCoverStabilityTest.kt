/*
 * Vibra (2026) — unit tests for AutoDJ cover resolution and anti-flash cover pinning.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import app.vibra.metadata.MetadataNormalization
import app.vibra.player.resolvePreferredCoverUrl
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDjCoverStabilityTest {
    private fun sampleMetadata(
        id: String = "video-1",
        title: String = "Track",
        artist: String = "Artist",
        thumbnailUrl: String? = "https://img.example/raw-video-frame.jpg",
        album: MediaMetadata.Album? = MediaMetadata.Album(id = "MPREb_123", title = "Album Name"),
        isMusicVideo: Boolean = true,
    ): MediaMetadata =
        MediaMetadata(
            id = id,
            title = title,
            artists = listOf(MediaMetadata.Artist(id = "UC123", name = artist)),
            duration = 210,
            thumbnailUrl = thumbnailUrl,
            album = album,
            isMusicVideo = isMusicVideo,
        )

    @Test
    fun resolvePreferredCoverUrl_prefersEnrichedAlbumOverSongCoverAndRaw() {
        val meta = sampleMetadata()
        var capturedKey: String? = null
        var capturedAlias: String? = null

        val resolved =
            resolvePreferredCoverUrl(
                metadata = meta,
                peekEnrichedAlbumUrl = { key, alias ->
                    capturedKey = key
                    capturedAlias = alias
                    "https://img.example/enriched-album.jpg"
                },
                fallbackUrl = "https://img.example/fallback.jpg",
                peekCachedSongCover = { "https://img.example/song-cover.jpg" },
            )

        assertEquals("https://img.example/enriched-album.jpg", resolved)
        assertEquals(MetadataNormalization.albumEntityKey("MPREb_123"), capturedKey)
        assertEquals(MetadataNormalization.albumLookupAlias("Artist", "Album Name"), capturedAlias)
    }

    @Test
    fun resolvePreferredCoverUrl_blankEnrichedFallsThroughToCachedSongCoverForMusicVideo() {
        val meta = sampleMetadata(isMusicVideo = true)

        val resolved =
            resolvePreferredCoverUrl(
                metadata = meta,
                peekEnrichedAlbumUrl = { _, _ -> "   " },
                fallbackUrl = "https://img.example/fallback.jpg",
                peekCachedSongCover = { "https://img.example/square-song-cover.jpg" },
            )

        assertEquals("https://img.example/square-song-cover.jpg", resolved)
    }

    @Test
    fun resolvePreferredCoverUrl_nonMusicVideoIgnoresCachedSongCover() {
        val meta = sampleMetadata(isMusicVideo = false, thumbnailUrl = "https://img.example/song-raw.jpg")

        val resolved =
            resolvePreferredCoverUrl(
                metadata = meta,
                peekEnrichedAlbumUrl = { _, _ -> null },
                fallbackUrl = "https://img.example/fallback.jpg",
                peekCachedSongCover = { "https://img.example/should-not-be-used.jpg" },
            )

        assertEquals("https://img.example/song-raw.jpg", resolved)
    }

    @Test
    fun resolvePreferredCoverUrl_blankOrNullThumbnailFallsBackToFallbackUrl() {
        val blankThumb = sampleMetadata(isMusicVideo = false, thumbnailUrl = "  ")
        val nullThumb = sampleMetadata(isMusicVideo = true, thumbnailUrl = null)

        assertEquals(
            "https://img.example/fallback.jpg",
            resolvePreferredCoverUrl(
                metadata = blankThumb,
                peekEnrichedAlbumUrl = { _, _ -> null },
                fallbackUrl = "https://img.example/fallback.jpg",
                peekCachedSongCover = { null },
            ),
        )
        assertEquals(
            "https://img.example/fallback-2.jpg",
            resolvePreferredCoverUrl(
                metadata = nullThumb,
                peekEnrichedAlbumUrl = { _, _ -> null },
                fallbackUrl = "https://img.example/fallback-2.jpg",
                peekCachedSongCover = { " " },
            ),
        )
        assertEquals(
            "https://img.example/null-meta-fallback.jpg",
            resolvePreferredCoverUrl(
                metadata = null,
                peekEnrichedAlbumUrl = { _, _ -> "https://img.example/ignored.jpg" },
                fallbackUrl = "https://img.example/null-meta-fallback.jpg",
            ),
        )
        assertNull(
            resolvePreferredCoverUrl(
                metadata = null,
                peekEnrichedAlbumUrl = { _, _ -> null },
                fallbackUrl = "   ",
            ),
        )
    }

    @Test
    fun coverPinState_pinsOnFrame0AndHoldsAcrossTeardownEvenWhenMetadataUpgrades() {
        val pin = AutoDjCoverPinState()
        val deckUrl = "https://img.example/deck-b-cover.jpg"
        val lateUpgradeUrl = "https://img.example/late-enriched-cover.jpg"

        // Frame 0 before SideEffect pins: activeTransition wins deterministically.
        assertEquals(
            deckUrl,
            pin.resolve(
                currentMediaId = "track-b",
                resolvedUrl = lateUpgradeUrl,
                activeTransitionMediaId = "track-b",
                activeTransitionUrl = deckUrl,
            ),
        )

        // SideEffect pins Deck B's cover.
        pin.pin("track-b", deckUrl)

        // Overlay tears down (activeTransition == null) and metadata already has late upgrade:
        // pin still holds Deck B's cover so there is zero flash before video/canvas appears.
        assertEquals(
            deckUrl,
            pin.resolve(
                currentMediaId = "track-b",
                resolvedUrl = lateUpgradeUrl,
                activeTransitionMediaId = null,
                activeTransitionUrl = null,
            ),
        )
        assertTrue(pin.hasPendingUpgrade(currentMediaId = "track-b", resolvedUrl = lateUpgradeUrl))

        // Once motion surface is 100% opaque, clear() releases cleanly to the upgraded cover.
        pin.clear()
        assertFalse(pin.hasPendingUpgrade(currentMediaId = "track-b", resolvedUrl = lateUpgradeUrl))
        assertEquals(
            lateUpgradeUrl,
            pin.resolve(currentMediaId = "track-b", resolvedUrl = lateUpgradeUrl),
        )
    }

    @Test
    fun coverPinState_hasPendingUpgradeIsFalseWhenPreloadedCoverAlreadyMatches() {
        val pin = AutoDjCoverPinState()
        val squareAlbumUrl = "https://img.example/preloaded-square.jpg"
        pin.pin("track-b", squareAlbumUrl)

        assertFalse(pin.hasPendingUpgrade(currentMediaId = "track-b", resolvedUrl = squareAlbumUrl))
        assertFalse(pin.hasPendingUpgrade(currentMediaId = "track-b", resolvedUrl = null))
        assertFalse(pin.hasPendingUpgrade(currentMediaId = "track-b", resolvedUrl = "  "))
        assertFalse(pin.hasPendingUpgrade(currentMediaId = "track-other", resolvedUrl = "https://img.example/other.jpg"))
    }

    @Test
    fun coverPinState_doesNotOverrideOutgoingTrackOnReverseOrAbortAndClearsOnTrackChange() {
        val pin = AutoDjCoverPinState()
        pin.pin("track-b", "https://img.example/deck-b.jpg")

        // Transition reversed or aborted back to track-a: currentMediaId != pinnedMediaId.
        assertEquals(
            "https://img.example/track-a.jpg",
            pin.resolve(
                currentMediaId = "track-a",
                resolvedUrl = "https://img.example/track-a.jpg",
                activeTransitionMediaId = "track-b",
                activeTransitionUrl = "https://img.example/deck-b.jpg",
            ),
        )
        // Still visible transition -> do not clear yet.
        assertFalse(pin.shouldClearOnTrackChange(currentMediaId = "track-a", transitionVisible = true))
        // Transition gone and current track is not pinned track -> clear cleanly.
        assertTrue(pin.shouldClearOnTrackChange(currentMediaId = "track-a", transitionVisible = false))
        assertFalse(pin.shouldClearOnTrackChange(currentMediaId = "track-b", transitionVisible = false))

        pin.clear()
        assertFalse(pin.shouldClearOnTrackChange(currentMediaId = "track-a", transitionVisible = false))
    }

    @Test
    fun coverPinState_ignoresBlankInputs() {
        val pin = AutoDjCoverPinState()
        pin.pin("", "https://img.example/cover.jpg")
        assertNull(pin.pinnedMediaId)
        assertNull(pin.pinnedUrl)

        pin.pin("track-b", "   ")
        assertNull(pin.pinnedMediaId)
        assertNull(pin.pinnedUrl)
    }
}
