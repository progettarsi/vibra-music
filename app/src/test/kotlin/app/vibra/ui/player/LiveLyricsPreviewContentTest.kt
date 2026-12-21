/*
 * Vibra (2026) — GPL-3.0.
 */

package app.vibra.ui.player

import moe.rukamori.archivetune.lyrics.LyricsEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveLyricsPreviewContentTest {
    @Test
    fun beforeFirstVocalLine_showsInstrumentalDotsUntilItsTimestamp() {
        val entries = listOf(LyricsEntry(time = 1_200L, text = "First line"))

        assertEquals(LiveLyricsPreviewContent.Instrumental, liveLyricsPreviewContentAt(entries, 0L))
        assertEquals(LiveLyricsPreviewContent.Instrumental, liveLyricsPreviewContentAt(entries, 1_199L))
        assertEquals(LiveLyricsPreviewContent.Line("First line"), liveLyricsPreviewContentAt(entries, 1_200L))
    }

    @Test
    fun previewFollowsInstrumentalBreakAndResumesAtNextVocalLine() {
        val entries =
            listOf(
                LyricsEntry(time = 0L, text = "First line"),
                LyricsEntry(time = 3_000L, text = "", isInstrumental = true, durationMs = 5_000L),
                LyricsEntry(time = 8_000L, text = "Next line"),
            )

        assertEquals(LiveLyricsPreviewContent.Line("First line"), liveLyricsPreviewContentAt(entries, 2_999L))
        assertEquals(LiveLyricsPreviewContent.Instrumental, liveLyricsPreviewContentAt(entries, 3_000L))
        assertEquals(LiveLyricsPreviewContent.Line("Next line"), liveLyricsPreviewContentAt(entries, 8_000L))
    }

    @Test
    fun previewVisibility_preservesSlotDuringBriefDbQueryAfterTrackChange() {
        // Switching tracks while the previous track had lyrics must not collapse to 0 dp for 1-3 frames.
        assertEquals(
            true to true,
            resolveLiveLyricsPreviewVisibility(
                hasSyncedEntries = false,
                currentPreview = LiveLyricsPreviewContent.None,
                hasUnsyncedLyrics = false,
                isLoadingLyrics = false,
                dbResolved = false,
                wasVisible = true,
            ),
        )
        // Once DB confirms no lyrics and no fetch is running, collapse cleanly.
        assertEquals(
            false to false,
            resolveLiveLyricsPreviewVisibility(
                hasSyncedEntries = false,
                currentPreview = LiveLyricsPreviewContent.None,
                hasUnsyncedLyrics = false,
                isLoadingLyrics = false,
                dbResolved = true,
                wasVisible = true,
            ),
        )
        // Synced lyrics always render loaded immediately (not loading).
        assertEquals(
            true to false,
            resolveLiveLyricsPreviewVisibility(
                hasSyncedEntries = true,
                currentPreview = LiveLyricsPreviewContent.Instrumental,
                hasUnsyncedLyrics = false,
                isLoadingLyrics = false,
                dbResolved = true,
                wasVisible = false,
            ),
        )
    }
}
