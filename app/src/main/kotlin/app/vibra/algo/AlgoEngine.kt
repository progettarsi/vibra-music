/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo

import android.content.Context
import androidx.datastore.preferences.core.emptyPreferences
import app.vibra.algo.db.AlgoSignal
import app.vibra.algo.features.FeatureFetcher
import app.vibra.algo.features.FeatureStore
import app.vibra.algo.pool.CandidatePool
import app.vibra.algo.steer.QueueSteering
import app.vibra.algo.work.AlgoMaintenanceWorker
import app.vibra.algo.profile.LibraryFacts
import app.vibra.algo.profile.ProfileStore
import app.vibra.algo.profile.backfill
import app.vibra.algo.profile.bucketOf
import app.vibra.algo.profile.deltasFor
import app.vibra.algo.profile.exploreEvidence
import app.vibra.algo.profile.libraryPrior
import app.vibra.algo.profile.outcomeDelta
import app.vibra.algo.profile.repeatEvidence
import app.vibra.algo.session.SessionEvent
import app.vibra.algo.session.SessionState
import app.vibra.algo.session.featureVector
import app.vibra.algo.session.reduce
import app.vibra.algo.signal.Outcome
import app.vibra.algo.signal.RawSignal
import app.vibra.algo.signal.SignalRecorder
import app.vibra.algo.signal.SignalSource
import app.vibra.algo.signal.classifyOutcome
import app.vibra.library.LibraryActions
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.utils.dataStore
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/** Kind under which the Spotify import records the account's most played songs. */
const val SPOTIFY_TOP_SONG = "top_song"

/** One line of the debug inspector: what the engine understood about a track. */
data class InspectorRow(
    val at: Long,
    val title: String,
    val outcome: Outcome,
    val source: SignalSource,
    val playedMs: Long,
    val durationMs: Long,
    val discovery: Boolean,
)

/**
 * The personalization engine. It learns from what the listener does and uses that to steer the
 * automatic queue, For You and the Home blocks. YouTube stays the main source of candidates; the
 * engine reorders, filters and adds to what YouTube proposes.
 *
 * Everything that changes the profile runs on one worker, in order, off the main thread.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@Singleton
class AlgoEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MusicDatabase,
    libraryActions: LibraryActions,
) {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ready = CompletableDeferred<Unit>()
    private val dao get() = database.algo

    val enabled: StateFlow<Boolean> =
        context.dataStore.data
            .catch { emit(emptyPreferences()) }
            .map { it[AlgoEnabledKey] ?: true }
            .distinctUntilChanged()
            .stateIn(main, SharingStarted.Eagerly, true)

    val active get() = enabled.value

    val profile = ProfileStore(database.algo)
    val features = FeatureStore(database.algo)

    @Volatile
    var session = SessionState()
        private set

    val signals = SignalRecorder(main, sink = ::submit)
    val pool = CandidatePool(this, context, database)
    val steering = QueueSteering(this)
    val fetcher = FeatureFetcher(this, context, database)

    private val _inspector = MutableStateFlow<List<InspectorRow>>(emptyList())
    val inspector = _inspector.asStateFlow()

    /** Completes when a signal has been folded into the profile; steering waits on the latest one. */
    @Volatile
    var lastSignal: Job = Job().apply { complete() }
        private set

    init {
        libraryActions.onLikeChanged = { id, liked -> if (active) main.launch { signals.onLikeChanged(id, liked) } }
        worker.launch { warmUp() }
    }

    /** Touching the engine early (app start) loads the profile before the first track ends. */
    fun warm() {
        if (active) AlgoMaintenanceWorker.schedule(context)
    }

    /** The daily chores: forget what is too old to matter and collect a few more tags. */
    suspend fun maintain() {
        ready.await()
        val now = System.currentTimeMillis()
        dao.pruneSignals(now - AlgoTuning.SIGNAL_RETENTION_MS)
        dao.pruneAffinities(now - AlgoTuning.AFFINITY_RETENTION_MS, AlgoTuning.AFFINITY_FLOOR)
        pool.maintain(now)
    }

    suspend fun awaitReady() = ready.await()

    private suspend fun warmUp() {
        try {
            val now = System.currentTimeMillis()
            profile.load(now)
            // An empty profile is built from the listening history the app already keeps. Whether
            // that is needed is read from the database itself, not from a setting: a restored
            // backup replaces the database and merges the settings, so a flag in the settings
            // would say "done" about a library that was never read.
            if (profile.size == 0 && dao.signalCount() == 0 && !profile.wasReset) {
                val artists = dao.songArtists().groupBy({ it.songId }, { it.artistId })
                val result = backfill(dao.historyPlays(), artists, now)
                profile.replace(result.affinities, result.explore)
            }
        } catch (error: Exception) {
            Timber.w("Algo warm-up failed: %s", error.javaClass.simpleName)
        }
        try {
            refreshLibrary()
        } catch (error: Exception) {
            Timber.w("Algo library read failed: %s", error.javaClass.simpleName)
        } finally {
            ready.complete(Unit)
        }
        if (active) pool.requestRefill()
        // The library is read again a moment after it changes: a like, a new playlist, a Spotify
        // import that just finished. Nothing is stored; the prior is recomputed from the library.
        dao.librarySignature().distinctUntilChanged().drop(1).debounce(AlgoTuning.LIBRARY_REFRESH_DELAY_MS).collect {
            try {
                refreshLibrary()
            } catch (error: Exception) {
                Timber.w("Algo library read failed: %s", error.javaClass.simpleName)
            }
        }
    }

    private suspend fun refreshLibrary() {
        profile.library =
            libraryPrior(
                LibraryFacts(
                    liked = dao.likedSongs().mapTo(HashSet()) { it.id },
                    saved = dao.savedSongIds().toHashSet(),
                    inPlaylists = dao.playlistSongCounts().associate { it.songId to it.playlists },
                    followedArtists = dao.followedArtistIds().toHashSet(),
                    savedAlbumArtists = dao.savedAlbumArtistIds(),
                    spotifyTop = dao.spotifyImported(SPOTIFY_TOP_SONG).toHashSet(),
                    songArtists = dao.songArtists().groupBy({ it.songId }, { it.artistId }),
                ),
            )
    }

    private fun submit(raw: RawSignal) {
        if (!active) return
        lastSignal = worker.launch {
            try {
                ready.await()
                process(raw)
            } catch (error: Exception) {
                Timber.w("Algo signal failed: %s", error.javaClass.simpleName)
            }
        }
    }

    private suspend fun process(raw: RawSignal) {
        val metadata = raw.metadata
        val durationMs = (metadata?.duration ?: -1).takeIf { it > 0 }?.times(1_000L) ?: 0L
        var outcome = raw.outcome ?: raw.cause?.let { classifyOutcome(raw.playedMs, durationMs, it) } ?: return
        if (outcome == Outcome.COMPLETED && raw.songId in session.completed) outcome = Outcome.REPLAYED

        val artistIds =
            metadata?.artists?.mapNotNull { it.id }?.takeIf { it.isNotEmpty() }
                ?: dao.songArtistsOf(listOf(raw.songId)).map { it.artistId }
        val songFeatures = features.load(listOf(raw.songId)) { artistIds }.getValue(raw.songId)
        val proposed =
            raw.source == SignalSource.RADIO_YT || raw.source == SignalSource.ENGINE || raw.source == SignalSource.FOR_YOU
        val discovery =
            proposed && !profile.known(raw.songId) && metadata?.liked != true && metadata?.inLibrary == null
        val bucket = bucketOf(raw.at)
        val fraction = if (durationMs > 0) raw.playedMs.toDouble() / durationMs else 0.0

        val previous = session.recent.lastOrNull()
        val sessionBefore = session.id
        session = reduce(
            session,
            SessionEvent(
                songId = raw.songId,
                artistIds = artistIds,
                vector = featureVector(artistIds, songFeatures.tags),
                energy = songFeatures.energy,
                outcome = outcome,
                source = raw.source,
                discovery = discovery,
                at = raw.at,
            ),
        )
        profile.apply(
            deltasFor(raw.songId, artistIds, songFeatures.tags, outcomeDelta(outcome, raw.source, fraction)),
            bucket,
            raw.at,
        )
        if (discovery) profile.addExplore(bucket, exploreEvidence(outcome), raw.at)
        // Read before the play is noted: was this song already heard in the last days?
        val stale = profile.stale(raw.songId, raw.at)
        if (!discovery) profile.addRepeat(bucket, repeatEvidence(outcome, raw.source, stale), raw.at)
        if (outcome.endsPlay) profile.notePlay(raw.songId, artistIds, raw.at, heard = outcome.heard)
        dao.insertSignal(
            AlgoSignal(
                songId = raw.songId,
                artistId = artistIds.firstOrNull(),
                at = raw.at,
                playedMs = raw.playedMs,
                durationMs = durationMs,
                outcome = outcome.code,
                source = raw.source.code,
                discovery = discovery,
                bucket = bucket,
                sessionId = session.id,
                prevSongId = previous,
            ),
        )
        // New candidates are looked for when something happens, never on a timer: a like, a
        // discovery that was played through, or the first track of a new session.
        if (outcome == Outcome.LIKED || (discovery && outcome.positive)) pool.requestRefill(metadata)
        else if (session.id != sessionBefore) pool.requestRefill()
        _inspector.value =
            (listOf(InspectorRow(raw.at, metadata?.title ?: raw.songId, outcome, raw.source, raw.playedMs, durationMs, discovery)) +
                _inspector.value).take(60)
    }

    /** The radio was restarted because of repeated skips; the count starts again. */
    fun clearRadioSkipStreak() {
        worker.launch { session = session.copy(radioSkipStreak = 0, skipStreak = 0) }
    }

    /** Forgets everything learned about the listener and starts again from zero. */
    suspend fun reset() {
        ready.await()
        worker.launch {
            profile.clear()
            session = SessionState()
            _inspector.value = emptyList()
        }.join()
    }
}
