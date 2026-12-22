/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.lyrics

import androidx.compose.runtime.saveable.SaverScope
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsCardTest {
    private val darkCardBackgroundArgb = 0xFF121215.toInt()
    private val allowAllScope = SaverScope { true }

    @Test
    fun buildLyricsCardSubtitlePrefersArtistsOverAlbum() {
        assertEquals(
            "Radiohead",
            buildLyricsCardSubtitle(listOf("Radiohead"), "OK Computer"),
        )
        assertEquals(
            "Daft Punk, Pharrell Williams",
            buildLyricsCardSubtitle(listOf("  Daft Punk  ", "", "Pharrell Williams"), "RAM"),
        )
    }

    @Test
    fun buildLyricsCardSubtitleFallsBackToAlbumWhenArtistBlank() {
        assertEquals(
            "Random Access Memories",
            buildLyricsCardSubtitle(emptyList(), "  Random Access Memories  "),
        )
        assertEquals(
            "Discovery",
            buildLyricsCardSubtitle(listOf("   ", ""), "Discovery"),
        )
        assertEquals("", buildLyricsCardSubtitle(emptyList(), null))
        assertEquals("", buildLyricsCardSubtitle(listOf(" "), "   "))
    }

    @Test
    fun computeVibraLogoSizePreservesAspectRatioAndGuardsNonPositive() {
        val expectedRatio = VibraLogoViewportWidth / VibraLogoViewportHeight
        for (targetHeight in listOf(46, 64)) {
            val (width, height) = computeVibraLogoSize(targetHeight)
            assertEquals(targetHeight, height)
            val actualRatio = width.toFloat() / height.toFloat()
            assertTrue(
                "Expected ratio ~$expectedRatio for height=$targetHeight, got $actualRatio ($width x $height)",
                abs(actualRatio - expectedRatio) < 0.02f,
            )
        }
        assertEquals(1 to 1, computeVibraLogoSize(0))
        assertEquals(1 to 1, computeVibraLogoSize(-24))
    }

    @Test
    fun resolveCoverCardPaletteMeetsWcagContrastAcrossColors() {
        val testColors = listOf(
            0xFFE53935.toInt(), // vivid red
            0xFFFDD835.toInt(), // yellow
            0xFF0D47A1.toInt(), // deep blue
            0xFF000000.toInt(), // pure black
            0xFFFFFFFF.toInt(), // pure white
            0xFF808080.toInt(), // mid-grey
        )
        for (raw in testColors) {
            val palette = resolveCoverCardPalette(raw)
            val topContrast = wcagContrast(palette.inkArgb, palette.topArgb)
            val bottomContrast = wcagContrast(palette.inkArgb, palette.bottomArgb)
            assertTrue(
                "Top contrast too low for 0x${raw.toUInt().toString(16)}: $topContrast",
                topContrast >= 4.5,
            )
            assertTrue(
                "Bottom contrast too low for 0x${raw.toUInt().toString(16)}: $bottomContrast",
                bottomContrast >= 4.5,
            )
        }
    }

    @Test
    fun resolveCoverCardPaletteLiftsDesaturatedCoversAwayFromDark() {
        val desaturated = listOf(
            0xFF000000.toInt(),
            0xFFFFFFFF.toInt(),
            0xFF808080.toInt(),
        )
        val darkLum = relativeLuminance(darkCardBackgroundArgb)
        for (raw in desaturated) {
            val palette = resolveCoverCardPalette(raw)
            val topHsl = argbToHsl(palette.topArgb)
            val bottomHsl = argbToHsl(palette.bottomArgb)
            assertTrue(
                "Top saturation should be >= 0.24 for 0x${raw.toUInt().toString(16)}, got ${topHsl[1]}",
                topHsl[1] >= 0.24f,
            )
            assertTrue(
                "Bottom saturation should be >= 0.24 for 0x${raw.toUInt().toString(16)}, got ${bottomHsl[1]}",
                bottomHsl[1] >= 0.24f,
            )
            val lumDiff = abs(relativeLuminance(palette.topArgb) - darkLum)
            assertTrue(
                "Desaturated cover palette should differ clearly in luminance/chromaticity from Dark (lumDiff=$lumDiff)",
                lumDiff > 0.03 && topHsl[1] >= 0.24f,
            )
        }
    }

    @Test
    fun asPlainTextAndHasTranslationsHandleTranslationsAndGaps() {
        val content = LyricsCardContent(
            title = "Song Title",
            subtitle = "Artist Name",
            coverUrl = "https://example.com/cover.jpg",
            verses = listOf(
                LyricsCardVerse(text = "First line", translation = "Prima riga", hasGapBefore = false),
                LyricsCardVerse(text = "Second line", translation = null, hasGapBefore = false),
                LyricsCardVerse(text = "Fourth line", translation = "Quarta riga", hasGapBefore = true),
            ),
        )
        assertTrue(content.hasTranslations)
        assertEquals(
            "First line\nSecond line\n…\nFourth line\n\n— Song Title — Artist Name",
            content.asPlainText(includeTranslation = false),
        )
        assertEquals(
            "First line\nPrima riga\nSecond line\n…\nFourth line\nQuarta riga\n\n— Song Title — Artist Name",
            content.asPlainText(includeTranslation = true),
        )

        val noTranslations = content.copy(
            verses = content.verses.map { it.copy(translation = "   ") },
        )
        assertFalse(noTranslations.hasTranslations)
    }

    @Test
    fun lyricsCardContentSaverRoundTripsContentAndNull() {
        val original = LyricsCardContent(
            title = "Midnight",
            subtitle = "The Band",
            coverUrl = "https://example.com/art.png",
            verses = listOf(
                LyricsCardVerse("Verse one", "Verso uno", hasGapBefore = false),
                LyricsCardVerse("Verse three", null, hasGapBefore = true),
            ),
            rawCoverColor = 0xFF336699.toInt(),
        )
        val saved = with(LyricsCardContentSaver) { allowAllScope.save(original) }
        val restored = LyricsCardContentSaver.restore(saved!!)
        assertEquals(original, restored)

        val savedNull = with(LyricsCardContentSaver) { allowAllScope.save(null) }
        assertNull(LyricsCardContentSaver.restore(savedNull!!))
    }
}
