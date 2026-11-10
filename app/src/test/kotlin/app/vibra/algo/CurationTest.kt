/* Vibra (2026) — GPL-3.0. */
package app.vibra.algo

import app.vibra.algo.features.SongFeatures
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ProfileView
import app.vibra.algo.score.ScoreContext
import app.vibra.algo.score.Scored
import app.vibra.algo.score.arrange
import app.vibra.algo.score.curate
import app.vibra.algo.score.drift
import app.vibra.algo.score.scoreAll
import app.vibra.algo.session.SessionState
import app.vibra.algo.session.featureVector
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CurationTest {
    private class FakeProfile(
        val songs: Map<String, Double> = emptyMap(),
        val artists: Map<String, Double> = emptyMap(),
        val tags: Map<String, Double> = emptyMap(),
        val tired: Map<String, Double> = emptyMap(),
    ) : ProfileView {
        override fun affinity(kind: AffinityKind, ref: String, bucket: Int, now: Long) =
            when (kind) {
                AffinityKind.SONG -> songs[ref]
                AffinityKind.ARTIST -> artists[ref]
                AffinityKind.TAG -> tags[ref]
            } ?: 0.0

        override fun known(songId: String) = (songs[songId] ?: 0.0) > 0.0

        override fun fatigue(songId: String, now: Long) = tired[songId] ?: 0.0
    }

    private val context = ScoreContext(bucket = 1, now = 0)

    private fun song(id: String, artist: String = "artist-$id") =
        MediaMetadata(id, "Song $id", listOf(MediaMetadata.Artist(artist, artist)), 200)

    private fun page(
        songs: List<MediaMetadata>,
        profile: ProfileView = FakeProfile(),
        session: SessionState = SessionState(),
        features: Map<String, SongFeatures> = emptyMap(),
        extra: Boolean = false,
    ) = scoreAll(songs, features, profile, session, context, extra)

    private fun List<Scored>.ids() = map { it.id }

    @Test
    fun withNothingLearnedYouTubeOrderIsKept() {
        val songs = List(12) { song("s$it") }
        val result = curate(page(songs), emptyList(), discoveryShare = 0.1, confidence = 0.0, SessionState())
        assertEquals(songs.map { it.id }, result.ids())
    }

    @Test
    fun aLovedArtistRisesAndASongSkippedJustNowIsDropped() {
        val songs = List(10) { song("s$it") }
        val profile = FakeProfile(artists = mapOf("artist-s8" to 0.9))
        val session = SessionState(skipped = setOf("s1"))
        val result = curate(page(songs, profile, session), emptyList(), 0.2, 0.0, session)
        assertFalse("s1" in result.ids())
        assertTrue(result.ids().indexOf("s8") < 4)
        assertEquals(9, result.size)
    }

    @Test
    fun whatResemblesTheRejectedMoodSinks() {
        val songs = List(8) { song("s$it") }
        val features = mapOf(
            "s0" to SongFeatures(tags = mapOf("metal" to 1f)),
            "s3" to SongFeatures(tags = mapOf("chill" to 1f)),
        )
        val session = SessionState(
            accepted = 2,
            liked = featureVector(emptyList(), mapOf("chill" to 1f)),
            disliked = featureVector(emptyList(), mapOf("metal" to 1f)),
        )
        val result = curate(page(songs, session = session, features = features), emptyList(), 0.3, 0.0, session).ids()
        assertEquals("s3", result.first())
        assertTrue(result.indexOf("s0") >= 6)
    }

    @Test
    fun aTrustedProfileWithNoAppetiteForNewMusicKeepsOnlyWhatIsKnown() {
        val known = List(10) { song("k$it") }
        val unknown = List(10) { song("n$it") }
        val profile = FakeProfile(songs = known.associate { it.id to 0.5 })
        val mixed = known.zip(unknown).flatMap { listOf(it.second, it.first) }
        val result = curate(page(mixed, profile), emptyList(), discoveryShare = 0.0, confidence = 1.0, SessionState())
        assertEquals(10, result.size)
        assertTrue(result.none { it.discovery })
    }

    @Test
    fun theQueueNeverRunsShortJustToAvoidDiscoveries() {
        val songs = List(12) { song("n$it") }
        val result = curate(page(songs), emptyList(), discoveryShare = 0.0, confidence = 1.0, SessionState())
        assertEquals(AlgoTuning.MIN_PAGE, result.size)
    }

    @Test
    fun aPausedDiscoveryShareLetsNoneThroughWhenThereIsEnoughElse() {
        val known = List(10) { song("k$it") }
        val unknown = List(5) { song("n$it") }
        val profile = FakeProfile(songs = known.associate { it.id to 0.5 })
        val session = SessionState(discoveryCooldown = 3)
        val result = curate(page(known + unknown, profile, session), emptyList(), 0.4, 1.0, session)
        assertTrue(result.none { it.discovery })
    }

    @Test
    fun theSameArtistDoesNotPlayTwiceInARowAndDiscoveriesFollowSafeTracks() {
        val known = List(6) { song("k$it", artist = if (it < 3) "same" else "other-$it") }
        val unknown = List(3) { song("n$it") }
        val profile = FakeProfile(songs = known.associate { it.id to 0.6 })
        val result = arrange(page(known + unknown, profile))
        assertFalse(result.first().discovery)
        result.zipWithNext().forEach { (a, b) ->
            assertFalse(a.discovery && b.discovery)
            assertTrue(a.candidate.artistIds.intersect(b.candidate.artistIds.toSet()).isEmpty())
        }
        assertEquals((known + unknown).map { it.id }.toSet(), result.ids().toSet())
    }

    @Test
    fun theEngineAddsItsOwnOnlyWhenTheyBeatThePage() {
        val songs = List(16) { song("s$it") }
        val favourites = List(6) { song("f$it") }
        val profile = FakeProfile(songs = favourites.take(3).associate { it.id to 0.95 })
        val extras = page(favourites, profile, extra = true)
        val result = curate(page(songs, profile), extras, 0.2, 1.0, SessionState())
        val added = result.filter { it.candidate.extra }.ids()
        assertTrue(added.isNotEmpty())
        assertTrue(added.all { it in setOf("f0", "f1", "f2") })
    }

    @Test
    fun repeatedSkipsOfTheRadioCountAsDriftAndBringInTheEnginesOwn() {
        val songs = List(12) { song("s$it") }
        val weak = List(6) { song("w$it") }
        val calm = SessionState()
        val skipping = SessionState(radioSkipStreak = 2)
        assertFalse(drift(page(songs), calm).drifting)
        assertTrue(drift(page(songs), skipping).drifting)
        assertFalse(drift(page(songs), skipping).reseed)
        assertTrue(drift(page(songs), SessionState(radioSkipStreak = 3)).reseed)
        // These extras would not beat the page on their own; drift lets them in anyway.
        val extras = scoreAll(weak, emptyMap(), FakeProfile(), skipping, context, extra = true) { _, _ -> 0.0 }
        assertTrue(curate(page(songs), extras, 0.2, 0.0, calm).none { it.candidate.extra })
        assertTrue(curate(page(songs, session = skipping), extras, 0.2, 0.0, skipping).count { it.candidate.extra } >= 2)
    }

    @Test
    fun aPageUnlikeTheSessionIsDrift() {
        val songs = List(6) { song("s$it") }
        val features = songs.associate { it.id to SongFeatures(tags = mapOf("metal" to 1f)) }
        val session = SessionState(accepted = 4, liked = featureVector(emptyList(), mapOf("chill" to 1f)))
        assertTrue(drift(page(songs, session = session, features = features), session).drifting)
        val alike = songs.associate { it.id to SongFeatures(tags = mapOf("chill" to 1f)) }
        assertFalse(drift(page(songs, session = session, features = alike), session).drifting)
    }

    @Test
    fun aSongPlayedTooMuchLatelyGivesWay() {
        val songs = listOf(song("tired"), song("fresh"))
        val profile = FakeProfile(songs = mapOf("tired" to 0.5, "fresh" to 0.5), tired = mapOf("tired" to 1.0))
        assertEquals(listOf("fresh", "tired"), arrange(page(songs, profile)).ids())
    }
}
