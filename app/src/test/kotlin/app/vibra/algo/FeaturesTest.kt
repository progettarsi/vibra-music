/* Vibra (2026) — GPL-3.0. */
package app.vibra.algo

import app.vibra.algo.features.TagVocabulary
import app.vibra.algo.features.estimateEnergy
import app.vibra.algo.features.mergeTags
import app.vibra.algo.home.AlgoHomePlan
import app.vibra.algo.net.deezerSearchUrl
import app.vibra.algo.net.firstObjects
import app.vibra.algo.net.musicBrainzArtistUrl
import app.vibra.algo.net.parseDeezerSearch
import app.vibra.algo.net.parseDeezerTrack
import app.vibra.algo.net.parseMusicBrainzArtist
import app.vibra.algo.net.parseSimilarArtists
import app.vibra.algo.net.parseTopRecordings
import app.vibra.algo.net.plainTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeaturesTest {
    @Test
    fun categoryTitlesInEitherLanguageBecomeTheSameMood() {
        assertEquals("chill", TagVocabulary.category("Chill"))
        assertEquals("chill", TagVocabulary.category("Relax"))
        assertEquals("workout", TagVocabulary.category("Allenamento"))
        assertEquals("energy", TagVocabulary.category("Energia"))
        assertEquals("sleep", TagVocabulary.category("Sonno"))
        assertEquals("party", TagVocabulary.category("Festa"))
        // A genre the vocabulary does not list is kept under its own name.
        assertEquals("k-pop", TagVocabulary.category(" K-Pop "))
        assertNull(TagVocabulary.category(" "))
    }

    @Test
    fun tagsAboutTheListenerAreDroppedAndTheStrongestGenresKept() {
        assertNull(TagVocabulary.genre("seen live"))
        assertNull(TagVocabulary.genre("1975"))
        assertEquals("progressive rock", TagVocabulary.genre(" Progressive  Rock"))
        val kept = TagVocabulary.strongest(listOf("rock" to 45, "pop" to 2, "progressive rock" to 7, "seen live" to 30, "british" to 9))
        assertEquals(listOf("rock", "british", "progressive rock", "pop"), kept.map { it.first })
        assertEquals(1f, kept.first().second, 1e-6f)
        assertEquals(0.2f, kept.last().second, 1e-6f)
    }

    @Test
    fun energyComesFromMoodGenreTempoAndABitOfLoudness() {
        assertTrue(TagVocabulary.energyOf("heavy metal")!! > TagVocabulary.energyOf("soft rock")!!)
        assertTrue(TagVocabulary.energyOf("workout")!! > 0.8f)
        assertNull(TagVocabulary.energyOf("british"))
        val calm = TagVocabulary.energy(mapOf("ambient" to 1f, "british" to 1f))!!
        val loud = TagVocabulary.energy(mapOf("punk" to 1f, "rock" to 0.5f))!!
        assertTrue(calm < 0.3f && loud > 0.7f)
        assertNull(TagVocabulary.energy(mapOf("british" to 1f)))

        assertNull(estimateEnergy(null, null, null))
        // Loudness alone says too little.
        assertNull(estimateEnergy(null, null, 3.0))
        assertEquals(0.9f, estimateEnergy(0.9f, null, null)!!, 1e-6f)
        assertTrue(estimateEnergy(0.9f, 170f, null)!! > estimateEnergy(0.9f, 80f, null)!!)
        assertEquals(mapOf("rock" to 0.8f, "pop" to 0.4f), mergeTags(listOf("rock" to 0.5f, "rock" to 0.8f, "pop" to 0.4f)))
    }

    @Test
    fun aMusicBrainzArtistIsReadOnlyWhenTheMatchIsClose() {
        val body =
            """{"created":"x","count":3,"artists":[{"id":"0383dadf","score":100,"name":"Queen",""" +
                """"tags":[{"count":45,"name":"rock"},{"count":2,"name":"pop"}]}]}"""
        val artist = parseMusicBrainzArtist(body)!!
        assertEquals("0383dadf", artist.mbid)
        assertEquals(listOf("rock" to 45, "pop" to 2), artist.tags)
        assertNull(parseMusicBrainzArtist(body.replace("\"score\":100", "\"score\":60")))
        assertNull(parseMusicBrainzArtist("""{"artists":[]}"""))
        assertNull(parseMusicBrainzArtist("<html>503</html>"))
        assertNull(parseMusicBrainzArtist(null))
        assertTrue(musicBrainzArtistUrl("AC/DC \"live\"").contains("artist%3A%22AC%2FDC+live%22"))
    }

    @Test
    fun listenBrainzAnswersAreReadEvenWhenCutShort() {
        val similar =
            """[{"artist_mbid":"m1","name":"David Bowie","score":11147,"gender":null},""" +
                """{"artist_mbid":"m2","name":"The \"Fab\" Four","score":1},{"artist_mbid":"m3","na"""
        assertEquals(listOf("m1" to "David Bowie", "m2" to "The \"Fab\" Four"), parseSimilarArtists(similar).map { it.mbid to it.name })
        val top =
            """[{"artist_name":"Queen","recording_name":"Bohemian Rhapsody","release_color":{"red":1},"tags":[{"tag":"a"}]},""" +
                """{"artist_name":"Queen","recording_name":"Don't Stop Me Now"},{"artist_name":"Queen","recording_name":"Third"}]"""
        assertEquals(listOf("Bohemian Rhapsody", "Don't Stop Me Now"), parseTopRecordings(top, limit = 2).map { it.title })
        assertTrue(firstObjects("not json at all", 3).isEmpty())
        assertEquals(listOf("""{"a":"}{"}"""), firstObjects("""[{"a":"}{"},{"b":""", 5))
    }

    @Test
    fun deezerMatchesOnArtistAndLengthAndTreatsZeroTempoAsUnknown() {
        val search =
            """{"data":[{"id":1,"duration":200,"artist":{"name":"Someone Else"}},""" +
                """{"id":2,"duration":354,"artist":{"name":"Queen"}}],"total":2}"""
        assertEquals(2L, parseDeezerSearch(search, "Queen", 355))
        assertNull(parseDeezerSearch(search, "Queen", 120))
        assertNull(parseDeezerSearch("""{"data":[],"total":0}""", "Queen", 355))
        assertEquals(128.0, parseDeezerTrack("""{"id":3,"bpm":128.0,"gain":-9.5}""")!!.bpm!!, 1e-9)
        val unknown = parseDeezerTrack("""{"id":3135556,"bpm":0,"gain":-12.4}""")
        assertNotNull(unknown)
        assertNull(unknown!!.bpm)
        assertEquals(-12.4, unknown.gain!!, 1e-9)
        assertNull(parseDeezerTrack("""{"error":{"code":800}}"""))
    }

    @Test
    fun youTubeTitlesAreCleanedBeforeAskingOtherServices() {
        assertEquals("Song", plainTitle("Song (Official Video)"))
        assertEquals("Song", plainTitle("Song [Official Audio] (feat. Someone)"))
        assertEquals("Song", plainTitle("Song feat. Someone"))
        assertEquals("Song", plainTitle("Song - Remastered 2011"))
        assertEquals("Song (Part II)", plainTitle("Song (Part II)"))
        assertEquals("(Official Video)", plainTitle("(Official Video)"))
        assertTrue(deezerSearchUrl("Song (Official Video)", "Artist").endsWith("q=Artist+Song&limit=3"))
    }

    @Test
    fun theHomePlanPutsRankedShelvesFirstAndLeavesTheRestAlone() {
        val shelves = listOf("a", "b", "c", "d", "e")
        assertEquals(shelves, AlgoHomePlan.EMPTY.order(shelves) { it })
        val plan = AlgoHomePlan(shelfScores = mapOf("a" to 0.1, "c" to 0.6, "d" to 0.3))
        assertEquals(listOf("c", "d", "a", "b", "e"), plan.order(shelves) { it })
    }
}
