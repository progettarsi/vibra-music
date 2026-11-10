/* Vibra (2026) — GPL-3.0. */
package app.vibra.algo

import app.vibra.algo.pool.RequestBudget
import app.vibra.algo.pool.decodeArtists
import app.vibra.algo.pool.encodeArtists
import app.vibra.algo.pool.toCandidate
import app.vibra.algo.pool.toMetadata
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ProfileView
import app.vibra.algo.score.ScoreContext
import app.vibra.algo.score.mix
import app.vibra.algo.score.scoreAll
import app.vibra.algo.session.SessionState
import app.vibra.playback.LogicalQueue
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SteeringTest {
    private fun songs(size: Int) = List(size) { MediaMetadata("id$it", "Song $it", emptyList(), 60) }

    private fun LogicalQueue.ids() = rows.map { it.metadata.id }

    @Test
    fun upcomingEntriesSwapPlacesAndEverythingElseStaysPut() {
        val queue = LogicalQueue().apply { reset(songs(8), 1) }
        val uid = queue.rows.map { it.uid }
        val revision = queue.content.revision
        assertTrue(queue.permute(listOf(uid[6], uid[3], uid[4]), after = 2))
        assertEquals(listOf("id0", "id1", "id2", "id6", "id3", "id5", "id4", "id7"), queue.ids())
        assertEquals(revision + 1, queue.content.revision)
        assertEquals("id1", queue.entry(queue.currentUid!!)!!.metadata.id)
    }

    @Test
    fun theCurrentEntryTheNextOneAndUserQueuedEntriesAreNeverMoved() {
        val queue = LogicalQueue().apply { reset(songs(6), 1) }
        val uid = queue.rows.map { it.uid }
        // Index 2 is the entry right after the current one.
        assertFalse(queue.permute(listOf(uid[4], uid[2]), after = 2))
        assertFalse(queue.permute(listOf(uid[1], uid[4]), after = 2))
        assertFalse(queue.permute(listOf(uid[3], uid[3]), after = 2))
        assertFalse(queue.permute(listOf(uid[3], 987654321L), after = 2))
        assertEquals(songs(6).map { it.id }, queue.ids())

        queue.insertUser(listOf(MediaMetadata("mine", "Mine", emptyList(), 60)), next = false)
        val mine = queue.rows.first { it.metadata.id == "mine" }.uid
        assertFalse(queue.permute(listOf(uid[5], mine), after = 1))
    }

    @Test
    fun anOrderThatChangesNothingIsNotAnEdit() {
        val queue = LogicalQueue().apply { reset(songs(6), 0) }
        val uid = queue.rows.map { it.uid }
        val revision = queue.content.revision
        assertFalse(queue.permute(listOf(uid[3], uid[4], uid[5]), after = 1))
        assertEquals(revision, queue.content.revision)
    }

    private class Known(val ids: Set<String>) : ProfileView {
        override fun affinity(kind: AffinityKind, ref: String, bucket: Int, now: Long) =
            if (kind == AffinityKind.SONG && ref in ids) 0.5 else 0.0

        override fun known(songId: String) = songId in ids

        override fun fatigue(songId: String, now: Long) = 0.0
    }

    private fun song(id: String) = MediaMetadata(id, id, listOf(MediaMetadata.Artist("artist-$id", id)), 200)

    @Test
    fun forYouIsMostlyFamiliarWithTheListenersShareOfDiscoveries() {
        val known = List(30) { song("k$it") }
        val unknown = List(30) { song("n$it") }
        val profile = Known(known.mapTo(HashSet()) { it.id })
        val scored = scoreAll(known + unknown, emptyMap(), profile, SessionState(), ScoreContext(1, 0), extra = true)
        val trusted = mix(scored, 20, discoveryShare = 0.2, confidence = 1.0, SessionState())
        assertEquals(20, trusted.size)
        assertEquals(4, trusted.count { it.discovery })
        assertFalse(trusted.first().discovery)
        assertEquals(0, mix(scored, 20, 0.0, 1.0, SessionState()).count { it.discovery })
        assertEquals(0, mix(scored, 20, 0.4, 1.0, SessionState(discoveryCooldown = 2)).count { it.discovery })
    }

    @Test
    fun withNothingKnownYetForYouStillFillsThePage() {
        val unknown = List(30) { song("n$it") }
        val scored = scoreAll(unknown, emptyMap(), Known(emptySet()), SessionState(), ScoreContext(1, 0), extra = true)
        assertEquals(20, mix(scored, 20, 0.1, confidence = 0.0, SessionState()).size)
        // A song skipped a moment ago is not offered again.
        assertTrue(mix(scored, 20, 0.1, 0.0, SessionState(skipped = setOf("n0"))).none { it.id == "n0" })
    }

    @Test
    fun aFoundSongSurvivesStorage() {
        val original =
            MediaMetadata(
                id = "x",
                title = "Title",
                artists = listOf(MediaMetadata.Artist("a1", "One"), MediaMetadata.Artist(null, "Two \"quoted\"")),
                duration = 215,
                thumbnailUrl = "thumb",
                album = MediaMetadata.Album("al", "Album"),
                explicit = true,
            )
        assertEquals(original, original.toCandidate(source = 2, seedId = "seed", weight = 0.5, now = 1).toMetadata())
        assertEquals(original.artists, decodeArtists(encodeArtists(original.artists)))
        assertTrue(decodeArtists("not json").isEmpty())
    }

    @Test
    fun theEnginesOwnRequestsStayInsideTheHourAndTheDay() {
        val hour = 60 * AlgoTuning.MINUTE_MS
        val budget = RequestBudget(perHour = 6, perDay = 10)
        assertTrue(budget.take(4, 0))
        assertFalse(budget.take(3, 1))
        assertTrue(budget.take(2, 2))
        assertFalse(budget.take(1, 3))
        assertTrue(budget.take(4, 2 * hour))
        // Ten in the day: nothing more until the first ones are a day old.
        assertFalse(budget.take(1, 4 * hour))
        assertTrue(budget.take(1, AlgoTuning.DAY_MS + 10))
    }
}
