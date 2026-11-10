/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.vibra.algo.AlgoEngine
import app.vibra.algo.features.SongFeatures
import app.vibra.algo.profile.bucketOf
import app.vibra.algo.score.Candidate
import app.vibra.algo.score.ScoreContext
import app.vibra.algo.score.arrange
import app.vibra.algo.score.score
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.models.MediaMetadata

/**
 * Holds the engine's plan for the Home. The plan belongs to one load of the feed ([feedId]): the
 * shelves of that load are ranked once and the engine's own blocks are picked once. Shelves that
 * arrive later by scrolling keep the feed's order, and nothing already on the page is re-ranked,
 * so the Home never reshuffles under the listener's eyes.
 */
@HiltViewModel
class AlgoHomeViewModel @Inject constructor(
    private val algo: AlgoEngine,
) : ViewModel() {
    private val _plan = MutableStateFlow(AlgoHomePlan.EMPTY)
    val plan = _plan.asStateFlow()

    private var feedId: String? = null
    private var ranked = emptySet<String>()
    private var job: Job? = null

    /**
     * @param feedId identifies this load of the feed; a new value starts a new plan.
     * @param firstPage shelves of the feed's first page, as (block key, items).
     * @param similar the "similar to" shelves, which arrive a moment after the feed.
     */
    fun update(
        feedId: String?,
        firstPage: List<Pair<String, List<YTItem>>>,
        similar: List<Pair<String, List<YTItem>>>,
        showRotation: Boolean,
    ) {
        if (!algo.active) {
            if (_plan.value != AlgoHomePlan.EMPTY) _plan.value = AlgoHomePlan.EMPTY
            this.feedId = null
            return
        }
        val fresh = feedId != this.feedId
        if (fresh) {
            this.feedId = feedId
            ranked = firstPage.mapTo(HashSet()) { it.first }
        }
        val shelves = (firstPage.filter { it.first in ranked } + similar).filter { it.first !in _plan.value.shelfScores || fresh }
        if (!fresh && shelves.isEmpty()) return
        job?.cancel()
        job =
            viewModelScope.launch(Dispatchers.Default) {
                algo.awaitReady()
                val now = System.currentTimeMillis()
                val bucket = bucketOf(now)
                val previous = if (fresh) AlgoHomePlan.EMPTY else _plan.value
                val scores = previous.shelfScores + scoreShelves(shelves, algo.profile, bucket, now)
                val sections = if (fresh) sections(bucket, now, showRotation) else previous.sections
                // With no taste to go by every shelf scores zero: leave the feed in its own order.
                _plan.value = AlgoHomePlan(if (scores.values.any { it != 0.0 }) scores else emptyMap(), sections)
            }
    }

    private suspend fun sections(bucket: Int, now: Long, showRotation: Boolean): List<AlgoHomeSection> {
        val session = algo.session
        val context = ScoreContext(bucket, now)

        suspend fun pick(songs: List<MediaMetadata>): List<MediaMetadata> {
            if (songs.size < MIN_SONGS) return emptyList()
            val features = algo.features.loadFor(songs)
            val scored =
                songs.mapIndexed { index, song ->
                    score(
                        Candidate(song, 1.0 - index.toDouble() / songs.size, features[song.id] ?: SongFeatures.NONE, extra = true),
                        algo.profile,
                        session,
                        context,
                    )
                }
            return arrange(scored.sortedByDescending { it.score }.take(MAX_SONGS)).map { it.candidate.metadata }
        }

        val blocked = algo.pool.blockedArtists()
        fun List<MediaMetadata>.allowed() = filter { song -> song.artists.none { it.id != null && it.id in blocked } }

        val moment = pick(algo.pool.familiar(bucket, now, 40).allowed())
        val taken = moment.mapTo(HashSet()) { it.id }
        val discoveries = pick(algo.pool.found(60).allowed().filter { it.id !in taken })
        val rotation =
            if (showRotation) pick(algo.pool.faded(now, 24).allowed().filter { it.id !in taken }) else emptyList()
        return listOfNotNull(
            moment.takeIf { it.size >= MIN_SONGS }?.let { AlgoHomeSection(AlgoHomeSection.Kind.MOMENT, it) },
            discoveries.takeIf { it.size >= MIN_SONGS }?.let { AlgoHomeSection(AlgoHomeSection.Kind.DISCOVERIES, it) },
            rotation.takeIf { it.size >= MIN_SONGS }?.let { AlgoHomeSection(AlgoHomeSection.Kind.ROTATION, it) },
        )
    }

    private companion object {
        const val MIN_SONGS = 4
        const val MAX_SONGS = 12
    }
}
