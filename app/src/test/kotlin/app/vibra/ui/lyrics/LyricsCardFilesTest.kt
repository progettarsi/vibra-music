/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsCardFilesTest {
    private val fixedTime = 1_700_000_000_000L

    @Test
    fun sanitizesIllegalAndControlCharsAndCollapsesSeparators() {
        val fileName = lyricsCardFileName(
            artist = "A/B\\C:D*E?F\"G<H>I|J\u0000\nK",
            title = "  Hello   ---  World?  ",
            nowMs = fixedTime,
        )
        assertEquals("VIBRA-ABCDEFGHIJK-Hello-World-$fixedTime.png", fileName)
    }

    @Test
    fun preservesUnicodeCharacters() {
        val fileName = lyricsCardFileName(
            artist = "René",
            title = "Caffè 日本語",
            nowMs = fixedTime,
        )
        assertEquals("VIBRA-René-Caffè-日本語-$fixedTime.png", fileName)
    }

    @Test
    fun truncatesLongSegmentsToMax24Chars() {
        val longArtist = "A".repeat(40)
        val longTitle = "B".repeat(35)
        val fileName = lyricsCardFileName(
            artist = longArtist,
            title = longTitle,
            nowMs = fixedTime,
        )
        val expected = "VIBRA-${"A".repeat(24)}-${"B".repeat(24)}-$fixedTime.png"
        assertEquals(expected, fileName)
        assertTrue(fileName.endsWith(".png"))
    }

    @Test
    fun omitsBlankSegmentsAndFallsBackWhenBothBlank() {
        assertEquals(
            "VIBRA-Only-Title-$fixedTime.png",
            lyricsCardFileName(title = "Only Title", artist = "   ", nowMs = fixedTime),
        )
        assertEquals(
            "VIBRA-Only-Artist-$fixedTime.png",
            lyricsCardFileName(title = "", artist = "Only Artist", nowMs = fixedTime),
        )
        assertEquals(
            "VIBRA-lyrics-$fixedTime.png",
            lyricsCardFileName(title = "///:::*?", artist = "   ", nowMs = fixedTime),
        )
        assertEquals(
            "VIBRA-lyrics-$fixedTime.png",
            lyricsCardFileName(nowMs = fixedTime),
        )
    }
}
