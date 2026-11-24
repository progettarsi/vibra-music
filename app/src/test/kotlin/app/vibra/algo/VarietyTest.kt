/* Vibra (2026) — GPL-3.0. */
package app.vibra.algo

import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ExploreState
import app.vibra.algo.profile.Play
import app.vibra.algo.profile.PlayLog
import app.vibra.algo.profile.ProfileView
import app.vibra.algo.profile.freshShare
import app.vibra.algo.profile.repeatEvidence
import app.vibra.algo.profile.restFor
import app.vibra.algo.profile.rotate
import app.vibra.algo.score.ScoreContext
import app.vibra.algo.score.curate
import app.vibra.algo.score.ensureFresh
import app.vibra.algo.score.mix
import app.vibra.algo.score.scoreAll
import app.vibra.algo.session.SessionState
import app.vibra.algo.signal.Outcome
import app.vibra.algo.signal.SignalSource
import java.util.Random
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VarietyTest {
    private val minute = AlgoTuning.MINUTE_MS
    private val hour = 60 * minute
    private val day = AlgoTuning.DAY_MS
    private val now = 30 * day

    /** Every song a strong favourite; [log] says what was heard and when. */
    private class Favourites(val log: PlayLog, val favourites: Set<String>) : ProfileView {
        override fun affinity(kind: AffinityKind, ref: String, bucket: Int, now: Long) =
            if (kind == AffinityKind.SONG && ref in favourites) 0.9 else 0.0

        override fun known(songId: String) = songId in favourites

        override fun fatigue(songId: String, now: Long) = log.fatigue(songId, now)

        override fun rest(songId: String, now: Long) = log.rest(songId, now)

        override fun artistFatigue(artistIds: List<String>, now: Long) = log.artistFatigue(artistIds, now)

        override fun fresh(songId: String, now: Long) = log.fresh(songId, now)
    }

    private fun song(id: String, artist: String = "artist-$id") =
        MediaMetadata(id, "Song $id", listOf(MediaMetadata.Artist(artist, artist)), 200)

    @Test
    fun aSongRestsAfterItIsHeardEvenAcrossSessions() {
        assertEquals(1.0, restFor(now - 5 * minute, now), 0.0)
        assertEquals(1.0, restFor(now - 19 * minute, now), 0.0)
        val later = restFor(now - 2 * hour, now)
        assertTrue(later > 0.0 && later < 1.0)
        assertEquals(0.0, restFor(now - 7 * hour, now), 0.0)
        assertEquals(0.0, restFor(null, now), 0.0)
    }

    @Test
    fun tirednessGrowsWithPlaysAndSkipsDoNotTire() {
        val log = PlayLog()
        log.add(Play("a", listOf("x"), now - hour, heard = true))
        val once = log.fatigue("a", now)
        log.add(Play("a", listOf("x"), now - 30 * minute, heard = true))
        log.add(Play("a", listOf("x"), now - 10 * minute, heard = true))
        assertTrue(log.fatigue("a", now) > once)
        log.add(Play("b", listOf("y"), now - minute, heard = false))
        assertEquals(0.0, log.fatigue("b", now), 0.0)
        assertEquals(1.0, log.rest("b", now), 0.0)
        assertTrue(log.artistFatigue(listOf("x"), now) > log.artistFatigue(listOf("y"), now))
        assertFalse(log.fresh("a", now))
        assertTrue(log.fresh("never", now))
    }

    @Test
    fun aFavouriteHeardMinutesAgoLosesToOneNotHeardToday() {
        val log = PlayLog()
        log.add(Play("fav", listOf("artist-fav"), now - 10 * minute, heard = true))
        val profile = Favourites(log, setOf("fav", "other"))
        val scored =
            scoreAll(listOf(song("fav"), song("other")), emptyMap(), profile, SessionState(), ScoreContext(1, now))
        assertTrue(scored[0].score < scored[1].score)
        assertFalse(scored[0].fresh)
        assertTrue(scored[1].fresh)
    }

    @Test
    fun repeatLoversGetTheirSongsBackSoonerButNotInsideTheRestWindow() {
        val log = PlayLog()
        log.add(Play("two-hours", listOf("a"), now - 2 * hour, heard = true))
        log.add(Play("minutes", listOf("b"), now - 5 * minute, heard = true))
        val profile = Favourites(log, setOf("two-hours", "minutes"))
        val songs = listOf(song("two-hours"), song("minutes"))
        val varied = scoreAll(songs, emptyMap(), profile, SessionState(), ScoreContext(1, now, repeatAppetite = 0.0))
        val repeating = scoreAll(songs, emptyMap(), profile, SessionState(), ScoreContext(1, now, repeatAppetite = 1.0))
        assertTrue(repeating[0].score > varied[0].score)
        // Inside the window only tiredness is softened: the song still scores far below zero.
        assertTrue(repeating[1].score < 0.0)
    }

    @Test
    fun aBatchOfOldFavouritesMakesRoomForFreshSongs() {
        val log = PlayLog()
        val stale = List(10) { "old$it" }
        stale.forEach { log.add(Play(it, listOf("artist-$it"), now - 2 * day, heard = true)) }
        val profile = Favourites(log, stale.toSet() + setOf("f1", "f2", "f3", "f4"))
        val scored =
            scoreAll((stale + listOf("f1", "f2", "f3", "f4")).map { song(it) }, emptyMap(), profile, SessionState(), ScoreContext(1, now))
        val chosen = scored.take(10)
        val result = ensureFresh(chosen, scored, share = 0.3, SessionState())
        assertEquals(10, result.size)
        assertEquals(3, result.count { it.fresh })
        assertTrue(ensureFresh(chosen, scored, share = 0.0, SessionState()) === chosen)
    }

    @Test
    fun freshKnownSongsComeBeforeDiscoveriesAndSkippedOnesNeverReturn() {
        val log = PlayLog()
        val stale = List(6) { "old$it" }
        stale.forEach { log.add(Play(it, listOf("artist-$it"), now - day, heard = true)) }
        val profile = Favourites(log, stale.toSet() + "known-fresh")
        val all = (stale + listOf("known-fresh", "new1", "skipped")).map { song(it) }
        val scored = scoreAll(all, emptyMap(), profile, SessionState(), ScoreContext(1, now))
        val session = SessionState(skipped = setOf("skipped"))
        val result = ensureFresh(scored.take(6), scored, share = 0.5, session).map { it.id }
        assertTrue("known-fresh" in result)
        assertTrue("new1" in result)
        assertFalse("skipped" in result)
    }

    @Test
    fun curationAndMixKeepTheFreshShare() {
        val log = PlayLog()
        val stale = List(12) { "old$it" }
        stale.forEach { log.add(Play(it, listOf("artist-$it"), now - day, heard = true)) }
        val fresh = List(6) { "fresh$it" }
        val profile = Favourites(log, (stale + fresh).toSet())
        val context = ScoreContext(1, now)
        val page = scoreAll(stale.map { song(it) }, emptyMap(), profile, SessionState(), context)
        val extras = scoreAll(fresh.map { song(it) }, emptyMap(), profile, SessionState(), context, extra = true)
        val curated = curate(page, extras, 0.0, 1.0, SessionState(), freshShare = 0.4)
        assertTrue(curated.count { it.fresh }.toDouble() / curated.size >= 0.4)
        val mixed = mix(page + extras, 10, 0.0, 1.0, SessionState(), freshShare = 0.4)
        assertEquals(10, mixed.size)
        assertTrue(mixed.count { it.fresh } >= 4)
    }

    @Test
    fun theFreshShareFollowsTheAppetiteForRepeats() {
        assertEquals(AlgoTuning.FRESH_SHARE_MAX, freshShare(0.0), 1e-9)
        assertEquals(AlgoTuning.FRESH_SHARE_MIN, freshShare(1.0), 1e-9)
        assertTrue(freshShare(0.5) < freshShare(0.2))
    }

    @Test
    fun choosingRecentSongsAgainRaisesTheAppetiteAndSkippingThemLowersIt() {
        assertTrue(repeatEvidence(Outcome.COMPLETED, SignalSource.USER_PICK, stale = true).alpha > 0.0)
        assertTrue(repeatEvidence(Outcome.REPLAYED, SignalSource.FOR_YOU, stale = true).alpha > 0.0)
        assertTrue(repeatEvidence(Outcome.EARLY_SKIP, SignalSource.ENGINE, stale = true).beta > 0.0)
        assertTrue(repeatEvidence(Outcome.COMPLETED, SignalSource.RADIO_YT, stale = false).beta > 0.0)
        // A skip of something the listener picked says nothing about repeats.
        assertEquals(ExploreState.EMPTY, repeatEvidence(Outcome.SKIP, SignalSource.USER_PICK, stale = true))
    }

    @Test
    fun rotationVariesButFavoursTheStronger() {
        val weighted = listOf("strong" to 10.0, "weak" to 0.5, "rested" to 0.0) + List(20) { "mid$it" to 1.0 }
        val random = Random(7)
        val draws = List(200) { rotate(weighted, 5, random) }
        assertTrue(draws.none { "rested" in it })
        assertTrue(draws.count { "strong" in it } > draws.count { "weak" in it })
        assertTrue(draws.map { it.toSet() }.distinct().size > 50)
    }
}
