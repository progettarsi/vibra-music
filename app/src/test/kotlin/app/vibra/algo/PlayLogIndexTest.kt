/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.algo

import app.vibra.algo.profile.Play
import app.vibra.algo.profile.PlayLog
import app.vibra.algo.profile.restFor
import kotlin.math.pow
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayLogIndexTest {
    private val now = 5 * AlgoTuning.PLAY_LOG_MS

    @Test
    fun indexedLookupsMatchOrderedScansAfterImportsSkipsAndExpiry() {
        val random = Random(23)
        val log = PlayLog()
        val all = mutableListOf<Play>()
        fun play(at: Long) = Play(
            "s${random.nextInt(32)}",
            List(random.nextInt(4)) { "a${random.nextInt(30)}" },
            at,
            heard = random.nextBoolean(),
            voluntary = random.nextBoolean(),
        )
        val imported = List(130) { play(now - random.nextLong(AlgoTuning.PLAY_LOG_MS)) }
        log.replace(imported)
        all.addAll(imported.sortedBy { it.at })
        fun verify(time: Long) {
            for (id in 0..32) {
                val song = "s$id"
                val rows = all.filter { it.songId == song }
                val last = rows.lastOrNull()?.at
                assertEquals(last, log.lastPlayed(song))
                assertEquals(restFor(last, time), log.rest(song, time), 0.0)
                assertEquals(last == null || time - last > AlgoTuning.FRESH_MS, log.fresh(song, time))
                val heard = rows.filter { it.heard }
                val recent = heard.filter { time - it.at in 0L..AlgoTuning.PLAY_LOG_MS }
                val fatigue = heard.sumOf { weight(time - it.at, AlgoTuning.FATIGUE_HALF_LIFE_MS) }
                assertEquals((AlgoTuning.FATIGUE_PER_PLAY * fatigue).coerceAtMost(1.0), log.fatigue(song, time), 0.0)
                assertEquals(momentum(recent, time, false), log.songMomentum(song, time), 0.0)
                val repeats = recent.sumOf {
                    val w = if (it.voluntary) 1.0 else AlgoTuning.VOLUNTARY_LOOP_NON_VOLUNTARY_WEIGHT
                    w * weight(time - it.at, AlgoTuning.MOMENTUM_HALF_LIFE_MS)
                }
                val threshold = AlgoTuning.VOLUNTARY_LOOP_THRESHOLD
                val span = (AlgoTuning.VOLUNTARY_LOOP_SATURATION - threshold).coerceAtLeast(0.5)
                val relief = if (repeats < threshold) 0.0 else ((repeats - threshold) / span).coerceIn(0.25, 1.0)
                assertEquals(relief, log.voluntaryLoopRelief(song, time), 0.0)
                for (ids in listOf(listOf("a$id"), listOf("a$id", "a1", "a$id", "absent"))) {
                    val matches = all.filter { it.heard && it.artistIds.any(ids::contains) }
                    val total = matches.sumOf { weight(time - it.at, AlgoTuning.ARTIST_FATIGUE_HALF_LIFE_MS) }
                    val artistFatigue = (AlgoTuning.ARTIST_FATIGUE_PER_PLAY * total).coerceAtMost(1.0)
                    assertEquals(artistFatigue, log.artistFatigue(ids, time), 0.0)
                    val recentMatches = matches.filter { time - it.at in 0L..AlgoTuning.PLAY_LOG_MS }
                    assertEquals(momentum(recentMatches, time, true), log.artistMomentum(ids, time), 0.0)
                }
            }
        }
        verify(now)
        fun append(play: Play) {
            log.add(play)
            all.add(play)
            while (play.at - all.first().at > AlgoTuning.PLAY_LOG_MS) all.removeAt(0)
        }
        val repeat = Play("s1", listOf("a1", "a2", "a1"), now, heard = true)
        append(repeat)
        append(repeat)
        append(repeat.copy(at = now - 1, heard = false))
        verify(now)
        repeat(150) { i ->
            val time = now + i * AlgoTuning.PLAY_LOG_MS / 100
            append(play(time))
            if (i % 25 == 0) verify(time)
        }
        append(play(now * 2))
        verify(now * 2)
        log.clear()
        all.clear()
        verify(now)
        append(repeat)
        verify(now)
        log.replace(emptyList())
        all.clear()
        verify(now)
    }

    private fun weight(age: Long, halfLife: Long) = 2.0.pow(-age.coerceAtLeast(0).toDouble() / halfLife)

    private fun momentum(plays: List<Play>, time: Long, artist: Boolean): Double {
        val sum = plays.sumOf {
            val w = if (it.voluntary) AlgoTuning.VOLUNTARY_PLAY_WEIGHT else 1.0
            w * weight(time - it.at, AlgoTuning.MOMENTUM_HALF_LIFE_MS)
        }
        val min = if (artist) AlgoTuning.MOMENTUM_ARTIST_MIN_WEIGHT else AlgoTuning.MOMENTUM_SONG_MIN_WEIGHT
        val max = if (artist) AlgoTuning.MOMENTUM_ARTIST_SATURATION else AlgoTuning.MOMENTUM_SONG_SATURATION
        return if (sum < min) 0.0 else ((sum - 1.0) / (max - 1.0).coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
    }
}
