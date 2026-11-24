/* Vibra (2026) — GPL-3.0. */
package app.vibra.algo

import app.vibra.algo.features.TagVocabulary
import app.vibra.algo.features.estimateEnergy
import app.vibra.algo.features.mergeTags
import app.vibra.algo.home.AlgoHomePlan
import app.vibra.algo.net.acousticBrainzLowUrl
import app.vibra.algo.net.firstObjects
import app.vibra.algo.net.musicBrainzArtistUrl
import app.vibra.algo.net.musicBrainzRecordingUrl
import app.vibra.algo.net.parseAcousticHigh
import app.vibra.algo.net.parseAcousticLow
import app.vibra.algo.net.parseMusicBrainzRecording
import app.vibra.algo.net.parseMusicBrainzArtist
import app.vibra.algo.net.parseSimilarArtists
import app.vibra.algo.net.parseTopRecordings
import app.vibra.algo.net.plainTitle
import org.junit.Assert.assertEquals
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
    fun aRecordingIsIdentifiedFromTheStartOfAnAnswerCutShort() {
        val id = "b1a9c0e9-d987-4042-ae91-78d6a3267d69"
        val body =
            """{"created":"x","count":234,"offset":0,"recordings":[{"id":"$id","score":100,""" +
                """"artist-credit-id":"edbf1ee2-3861-3d95-b971-8f243cbc7e54","title":"Bohemian Rhapsody","length":355106,""" +
                """"artist-credit":[{"name":"Queen","artist":{"id":"0383dadf-2a4e-4d10-a46a-e9e041da8eb3"}}],"releases":[{"id":"90d2"""
        assertEquals(id, parseMusicBrainzRecording(body, 355))
        assertEquals(id, parseMusicBrainzRecording(body, 0))
        // Same title, another length: a live take or an edit, not this song.
        assertNull(parseMusicBrainzRecording(body, 200))
        assertNull(parseMusicBrainzRecording(body.replace("\"score\":100", "\"score\":70"), 355))
        assertNull(parseMusicBrainzRecording("""{"created":"x","count":0,"recordings":[]}""", 355))
        assertNull(parseMusicBrainzRecording(null, 355))
        assertTrue(musicBrainzRecordingUrl("Song (Official Video)", "Artist").contains("recording%3A%22Song%22+AND+artist%3A%22Artist%22"))
    }

    @Test
    fun acousticBrainzGivesTempoAndMoodAndSaysNothingAboutWhatItNeverHeard() {
        val low = """{"m1":{"0":{"lowlevel":{"average_loudness":0.125},"rhythm":{"bpm":140.28}}},"m2":{"0":{"rhythm":{"bpm":0}}}}"""
        val rhythm = parseAcousticLow(low)
        assertEquals(140.28, rhythm.getValue("m1").bpm!!, 1e-9)
        assertEquals(0.125, rhythm.getValue("m1").loudness!!, 1e-9)
        assertNull(rhythm.getValue("m2").bpm)
        assertTrue(parseAcousticLow("""{"mbid_mapping":{}}""").isEmpty())
        assertTrue(parseAcousticLow("oops").isEmpty())

        val high =
            """{"m1":{"0":{"highlevel":{"mood_relaxed":{"all":{"not_relaxed":0.02,"relaxed":0.98},"value":"relaxed"},""" +
                """"mood_party":{"all":{"not_party":0.52,"party":0.48}},"mood_aggressive":{"all":{"aggressive":0.12,"not_aggressive":0.88}},""" +
                """"mood_sad":{"all":{"not_sad":0.38,"sad":0.62}}},"metadata":{}}},"mbid_mapping":{}}"""
        val moods = parseAcousticHigh(high).getValue("m1").moods
        assertEquals(0.98, moods.getValue("relaxed"), 1e-9)
        assertEquals(0.48, moods.getValue("party"), 1e-9)
        assertEquals(1, parseAcousticHigh(high).size)

        val (tags, energy) = TagVocabulary.fromAcoustic(moods)
        assertEquals(setOf("chill", "sad"), tags.map { it.first }.toSet())
        assertTrue(energy!! < 0.25f)
        val (none, unknown) = TagVocabulary.fromAcoustic(emptyMap())
        assertTrue(none.isEmpty())
        assertNull(unknown)
        assertTrue(acousticBrainzLowUrl(listOf("a", "b")).contains("recording_ids=a;b&features=rhythm.bpm"))
    }

    @Test
    fun youTubeTitlesAreCleanedBeforeAskingOtherServices() {
        assertEquals("Song", plainTitle("Song (Official Video)"))
        assertEquals("Song", plainTitle("Song [Official Audio] (feat. Someone)"))
        assertEquals("Song", plainTitle("Song feat. Someone"))
        assertEquals("Song", plainTitle("Song - Remastered 2011"))
        assertEquals("Song (Part II)", plainTitle("Song (Part II)"))
        assertEquals("(Official Video)", plainTitle("(Official Video)"))
    }

    @Test
    fun theHomePlanPutsRankedShelvesFirstAndLeavesTheRestAlone() {
        val shelves = listOf("a", "b", "c", "d", "e")
        assertEquals(shelves, AlgoHomePlan.EMPTY.order(shelves) { it })
        val plan = AlgoHomePlan(shelfScores = mapOf("a" to 0.1, "c" to 0.6, "d" to 0.3))
        assertEquals(listOf("c", "d", "a", "b", "e"), plan.order(shelves) { it })
    }
}
