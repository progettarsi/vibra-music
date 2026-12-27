/*
 * Vibra (2026) — Unit tests for LastWaveTtmlSerializer and TTMLParser/LyricsUtils compatibility.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.lyrics.lastwave

import moe.rukamori.archivetune.betterlyrics.TTMLParser
import moe.rukamori.archivetune.lyrics.LyricsUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastWaveTtmlSerializerTest {
    @Test
    fun wordSyncTrailingSpacesAndMissingWordEndRoundTripsCleanly() {
        val response =
            LastWaveLyricsResponse(
                title = "Cenere",
                artist = "Lazza",
                durationMs = 208_000L,
                syncType = "word",
                lines =
                    listOf(
                        LastWaveLine(
                            start = 330L,
                            end = 2_380L,
                            text = "Heaven is a lie",
                            words =
                                listOf(
                                    LastWaveWord(text = "Heaven ", start = 330L),
                                    LastWaveWord(text = "is ", start = 821L),
                                    LastWaveWord(text = "a ", start = 1_182L),
                                    LastWaveWord(text = "lie", start = 1_410L),
                                ),
                        ),
                    ),
            )

        val ttml = LastWaveTtmlSerializer.serialize(response)
        assertNotNull(ttml)
        ttml!!
        assertTrue(LyricsUtils.isTtml(ttml))
        assertTrue(LyricsUtils.hasWordSyncedLyrics(ttml))

        val parsed = TTMLParser.parseTTML(ttml)
        assertEquals(1, parsed.size)
        assertEquals("Heaven is a lie", parsed[0].text)
        assertEquals(4, parsed[0].words.size)
        assertEquals("Heaven is a lie", parsed[0].words.joinToString("") { it.text })
        assertTrue(parsed[0].words.all { it.endTime > it.startTime })
    }

    @Test
    fun wordSyncLeadingSpacesAndCjkPreservedWithoutExtraSpaces() {
        val response =
            LastWaveLyricsResponse(
                title = "KICK BACK",
                artist = "Kenshi Yonezu",
                durationMs = 191_000L,
                syncType = "word",
                lines =
                    listOf(
                        LastWaveLine(
                            start = 9_476L,
                            end = 11_800L,
                            text = "努力 未来 A BEAUTIFUL STAR",
                            words =
                                listOf(
                                    LastWaveWord(text = "努力", start = 9_476L, end = 9_921L),
                                    LastWaveWord(text = " 未来", start = 10_092L, end = 10_511L),
                                    LastWaveWord(text = " A", start = 10_665L, end = 10_809L),
                                    LastWaveWord(text = " BEAUTIFUL", start = 10_809L, end = 11_292L),
                                    LastWaveWord(text = " STAR", start = 11_292L, end = 11_800L),
                                ),
                        ),
                    ),
            )

        val ttml = LastWaveTtmlSerializer.serialize(response)!!
        assertTrue(LyricsUtils.hasWordSyncedLyrics(ttml))

        val parsed = TTMLParser.parseTTML(ttml)
        assertEquals(1, parsed.size)
        assertEquals("努力 未来 A BEAUTIFUL STAR", parsed[0].text)
        assertEquals("努力 未来 A BEAUTIFUL STAR", parsed[0].words.joinToString("") { it.text })
    }

    @Test
    fun hyphenatedSyllablesAndLastWordEqualToLineEndStayValid() {
        // Real payload pattern observed on Geolier ("I P' Me, Tu P' Te"): last word start == line.end.
        val response =
            LastWaveLyricsResponse(
                title = "I P' Me, Tu P' Te",
                artist = "Geolier",
                durationMs = 187_000L,
                syncType = "word",
                lines =
                    listOf(
                        LastWaveLine(
                            start = 3_234L,
                            end = 3_977L,
                            text = "Yeah-yeah, yeah-yeah",
                            words =
                                listOf(
                                    LastWaveWord(text = "Yeah-", start = 3_234L),
                                    LastWaveWord(text = "yeah, ", start = 3_374L),
                                    LastWaveWord(text = "yeah-", start = 3_745L),
                                    LastWaveWord(text = "yeah", start = 3_977L),
                                ),
                        ),
                        LastWaveLine(
                            start = 185_500L,
                            end = 185_593L,
                            text = "I' pe'mmé, tu pe'tté",
                            words =
                                listOf(
                                    LastWaveWord(text = "I' ", start = 185_500L),
                                    LastWaveWord(text = "pe'mmé, ", start = 185_531L),
                                    LastWaveWord(text = "tu ", start = 185_570L),
                                    LastWaveWord(text = "pe'tté", start = 185_593L),
                                ),
                        ),
                        LastWaveLine(
                            start = 186_500L,
                            end = null,
                            text = "Fine",
                            words = listOf(LastWaveWord(text = "Fine", start = 186_500L)),
                        ),
                    ),
            )

        val ttml = LastWaveTtmlSerializer.serialize(response)!!
        val parsed = TTMLParser.parseTTML(ttml)
        assertEquals(3, parsed.size)
        assertEquals("Yeah-yeah, yeah-yeah", parsed[0].words.joinToString("") { it.text })
        assertEquals(4, parsed[0].words.size)
        assertEquals(4, parsed[1].words.size)
        assertEquals("pe'tté", parsed[1].words.last().text)
        assertTrue(parsed[1].words.last().endTime > parsed[1].words.last().startTime)
        assertEquals(1, parsed[2].words.size)
        assertTrue(parsed[2].endTime > parsed[2].startTime)
    }

    @Test
    fun spacesRecoveredFromLineTextWhenWordsOmitWhitespace() {
        val response =
            LastWaveLyricsResponse(
                syncType = "word",
                lines =
                    listOf(
                        LastWaveLine(
                            start = 1_000L,
                            end = 3_000L,
                            text = "Hello world",
                            words =
                                listOf(
                                    LastWaveWord(text = "Hello", start = 1_000L, end = 1_800L),
                                    LastWaveWord(text = "world", start = 2_000L, end = 3_000L),
                                ),
                        ),
                    ),
            )

        val ttml = LastWaveTtmlSerializer.serialize(response)!!
        val parsed = TTMLParser.parseTTML(ttml)
        assertEquals(1, parsed.size)
        assertEquals("Hello world", parsed[0].text)
        assertEquals("Hello world", parsed[0].words.joinToString("") { it.text })
    }

    @Test
    fun mixedNullWordsInsideWordSyncTrackKeepsAllLines() {
        val response =
            LastWaveLyricsResponse(
                syncType = "word",
                lines =
                    listOf(
                        LastWaveLine(start = 3_340L, end = 6_790L, text = "Ooh, ooh", words = null),
                        LastWaveLine(
                            start = 80_880L,
                            end = 85_010L,
                            text = "Ooh, ooh",
                            isBg = true,
                            words = listOf(LastWaveWord(text = "Ooh, ooh", start = 80_880L, end = 85_010L)),
                        ),
                    ),
            )

        val ttml = LastWaveTtmlSerializer.serialize(response)!!
        assertTrue(LyricsUtils.hasWordSyncedLyrics(ttml))

        val parsed = TTMLParser.parseTTML(ttml)
        assertEquals(2, parsed.size)
        assertEquals("Ooh, ooh", parsed[0].text)
        assertTrue(parsed[0].words.isEmpty())
        assertEquals("Ooh, ooh", parsed[1].text)
        assertEquals(1, parsed[1].words.size)
        assertTrue(parsed[1].words[0].isBackground)
    }

    @Test
    fun lineSyncWithBackgroundVocalistAndRomanizedNeverScoresAsWordSync() {
        val response =
            LastWaveLyricsResponse(
                syncType = "line",
                lines =
                    listOf(
                        LastWaveLine(
                            start = 10_000L,
                            end = 14_000L,
                            text = "Main line",
                            vocalist = "v2",
                            romanized = "Mein lain",
                        ),
                        LastWaveLine(
                            start = 15_000L,
                            end = 18_000L,
                            text = "(Background vocal)",
                            isBg = true,
                            vocalist = "v1",
                        ),
                    ),
            )

        val ttml = LastWaveTtmlSerializer.serialize(response)!!
        assertTrue(LyricsUtils.isTtml(ttml))
        assertFalse(LyricsUtils.hasWordSyncedLyrics(ttml))

        val parsed = TTMLParser.parseTTML(ttml)
        assertEquals(2, parsed.size)
        assertEquals("Main line", parsed[0].text)
        assertEquals("v2", parsed[0].agent)
        assertEquals("Mein lain", parsed[0].providerRomanizedText)
        assertEquals("(Background vocal)", parsed[1].text)
        assertEquals("v1", parsed[1].agent)
        assertTrue(parsed[1].text.isNotBlank())
    }

    @Test
    fun plainOrUnknownSyncTypeNeverSynthesizesTtmlLineSync() {
        val response =
            LastWaveLyricsResponse(
                syncType = "plain",
                lines =
                    listOf(
                        LastWaveLine(start = null, text = "First plain line"),
                        LastWaveLine(start = null, text = "Second plain line"),
                    ),
            )

        val output = LastWaveTtmlSerializer.serialize(response)
        assertEquals("First plain line\nSecond plain line", output)
        assertFalse(LyricsUtils.isTtml(output!!))
        assertFalse(LyricsUtils.isLineSyncedLrc(output))
        assertFalse(LyricsUtils.hasWordSyncedLyrics(output))
    }

    @Test
    fun syncedTypeWithMissingStartTimestampsFallsBackToPlainText() {
        val response =
            LastWaveLyricsResponse(
                syncType = "line",
                lines =
                    listOf(
                        LastWaveLine(start = null, text = "Untimed line 1"),
                        LastWaveLine(start = null, text = "Untimed line 2"),
                    ),
            )

        val output = LastWaveTtmlSerializer.serialize(response)
        assertEquals("Untimed line 1\nUntimed line 2", output)
        assertFalse(LyricsUtils.isTtml(output!!))
    }

    @Test
    fun xmlSpecialCharactersAndIllegalControlCharsAreSafelyEscaped() {
        val response =
            LastWaveLyricsResponse(
                syncType = "word",
                lines =
                    listOf(
                        LastWaveLine(
                            start = 1_000L,
                            end = 3_000L,
                            text = "Rock & <Roll> \"Now\" 'Yes'\u0000",
                            words =
                                listOf(
                                    LastWaveWord(text = "Rock & ", start = 1_000L, end = 1_500L),
                                    LastWaveWord(text = "<Roll> \"Now\" 'Yes'\u0000", start = 1_500L, end = 3_000L),
                                ),
                        ),
                    ),
            )

        val ttml = LastWaveTtmlSerializer.serialize(response)!!
        val parsed = TTMLParser.parseTTML(ttml)
        assertEquals(1, parsed.size)
        assertEquals("Rock & <Roll> \"Now\" 'Yes'", parsed[0].text)
    }

    @Test
    fun emptyLinesReturnsNull() {
        assertNull(LastWaveTtmlSerializer.serialize(LastWaveLyricsResponse(syncType = "word", lines = emptyList())))
    }
}
