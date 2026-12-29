/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.offline.Download
import app.vibra.domain.library.LibraryFacade
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.network.NetworkStateMonitor
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.home.HomeUiState
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.DownloadUtil
import moe.rukamori.archivetune.playback.queues.ListQueue

/** Random bag survives UI recomposition and returning from another page. */
internal class ForYouBag {
    private val played = mutableSetOf<String>()
    private var last: String? = null
    fun choose(ids: List<String>, current: String?, first: String?): String? {
        val all = ids.distinct()
        if (all.isEmpty()) return null
        var eligible = all.filterNot { it == first || it == current || it == last }
        if (eligible.isEmpty()) eligible = all.filterNot { it == current || it == last }
        if (eligible.isEmpty()) eligible = all
        played.retainAll(all.toSet())
        var fresh = eligible.filterNot { it in played }
        if (fresh.isEmpty()) { played.clear(); fresh = eligible }
        return fresh.random().also { played += it; last = it }
    }
}

/**
 * Single deterministic source of truth binding the "For You" hero subtitle/covers to the exact
 * ordered track queue launched when Play (or future Onboarding "Let's go") is tapped.
 */
data class PreparedForYouSession(
    val signature: Int,
    val offline: Boolean,
    val orderedTracks: List<MediaMetadata>,
    val proposals: List<MediaMetadata>,
    val isAdaptive: Boolean,
    val preview: ForYouPreview,
)

/**
 * Pure, JVM-testable composer ensuring [ForYouPreview.featuredArtists] and [ForYouPreview.coverUrls]
 * are always derived directly from the head of [PreparedForYouSession.orderedTracks].
 */
internal object ForYouSessionComposer {
    const val MIN_ADAPTIVE_QUEUE_SIZE = 8
    const val MAX_FEATURED_ARTISTS = 3
    const val MAX_PREVIEW_COVERS = 9

    fun extractFeaturedArtists(
        orderedTracks: List<MediaMetadata>,
        limit: Int = MAX_FEATURED_ARTISTS,
    ): List<String> {
        if (orderedTracks.isEmpty() || limit <= 0) return emptyList()
        val seen = LinkedHashSet<String>(limit)
        val result = ArrayList<String>(limit)
        for (track in orderedTracks) {
            val primary = track.artists.firstOrNull()?.name?.trim()?.takeIf { it.isNotBlank() } ?: continue
            val normalizedKey = primary.lowercase()
            if (seen.add(normalizedKey)) {
                result.add(primary)
                if (result.size >= limit) break
            }
        }
        return result
    }

    fun extractCoverUrls(
        orderedTracks: List<MediaMetadata>,
        fallbackPool: List<MediaMetadata> = emptyList(),
        limit: Int = MAX_PREVIEW_COVERS,
    ): List<String> {
        if (limit <= 0) return emptyList()
        val seen = LinkedHashSet<String>(limit)
        for (track in orderedTracks) {
            val url = track.thumbnailUrl?.trim()?.takeIf { it.isNotBlank() } ?: continue
            seen.add(url)
            if (seen.size >= limit) return seen.toList()
        }
        for (track in fallbackPool) {
            val url = track.thumbnailUrl?.trim()?.takeIf { it.isNotBlank() } ?: continue
            seen.add(url)
            if (seen.size >= limit) break
        }
        return seen.toList()
    }

    fun compose(
        signature: Int,
        offline: Boolean,
        candidates: List<MediaMetadata>,
        adaptiveTracks: List<MediaMetadata>,
        chosenFallbackId: String?,
        fallbackShuffle: (List<MediaMetadata>) -> List<MediaMetadata> = { it.shuffled() },
    ): PreparedForYouSession? {
        val useAdaptive = !offline && adaptiveTracks.size >= MIN_ADAPTIVE_QUEUE_SIZE
        val orderedTracks =
            if (useAdaptive) {
                adaptiveTracks
            } else {
                if (candidates.isEmpty()) return null
                val leadId = chosenFallbackId?.takeIf { id -> candidates.any { it.id == id } } ?: candidates.first().id
                val lead = candidates.first { it.id == leadId }
                val rest = fallbackShuffle(candidates.filterNot { it.id == leadId })
                listOf(lead) + rest
            }
        if (orderedTracks.isEmpty()) return null
        val preview =
            ForYouPreview(
                coverUrls = extractCoverUrls(orderedTracks, fallbackPool = candidates).toImmutableItems(),
                featuredArtists = extractFeaturedArtists(orderedTracks).toImmutableItems(),
            )
        return PreparedForYouSession(
            signature = signature,
            offline = offline,
            orderedTracks = orderedTracks,
            proposals = candidates,
            isAdaptive = useAdaptive,
            preview = preview,
        )
    }
}

@HiltViewModel
class ForYouViewModel @Inject constructor(
    private val library: LibraryFacade,
    private val downloads: DownloadUtil,
    private val algo: app.vibra.algo.AlgoEngine,
    networkStateMonitor: NetworkStateMonitor,
) : ViewModel() {
    val online =
        networkStateMonitor.isOnline.stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            networkStateMonitor.currentSnapshot().isOnline,
        )
    val hasDownloads =
        downloads.completedDownloadIds
            .map { it.isNotEmpty() }
            .stateIn(viewModelScope, SharingStarted.Eagerly, downloads.completedDownloadIds.value.isNotEmpty())

    private val _preparedSession = MutableStateFlow<PreparedForYouSession?>(null)
    /** Pre-computed single source of truth shared by the Hero subtitle, Hero Play, and Onboarding. */
    val preparedSession: StateFlow<PreparedForYouSession?> = _preparedSession.asStateFlow()

    private val _preview = MutableStateFlow(ForYouPreview.EMPTY)
    val preview: StateFlow<ForYouPreview> = _preview.asStateFlow()

    private val bag = ForYouBag()
    private var selecting = false
    private var lastPreviewSignature: Int = 0
    private var refreshStartSignature: Int? = null
    @Volatile private var lastHomeUi: HomeUiState? = null
    private var previewJob: Job? = null
    private val _preparingPreview = MutableStateFlow(false)
    val preparingPreview = _preparingPreview.asStateFlow()

    init {
        viewModelScope.launch {
            combine(algo.enabled, algo.mode, algo.resetEpoch) { enabled, mode, epoch ->
                Triple(enabled, mode, epoch)
            }.distinctUntilChanged().drop(1).collect {
                _preparedSession.value = null
                lastPreviewSignature = 0
                val ui = lastHomeUi
                if (ui != null) {
                    updatePreview(ui, forceRegenerate = true)
                }
            }
        }
    }

    /**
     * Recomputes the unified [PreparedForYouSession] (exact ordered playback queue + Hero covers +
     * top 3 unique artists extracted directly from that queue) off-main-thread.
     */
    fun updatePreview(
        ui: HomeUiState?,
        forceRegenerate: Boolean = false,
    ) {
        lastHomeUi = ui
        val offline = !online.value
        val sig = previewSignature(ui, offline)
        // Even an unchanged feed gets a new session on pull, keeping artwork and Play in sync.
        val refreshing = ui?.isRefreshing == true
        if (refreshing && refreshStartSignature == null) refreshStartSignature = lastPreviewSignature
        val reshuffle = !refreshing && refreshStartSignature == sig && lastPreviewSignature == sig
        if (!refreshing) refreshStartSignature = null
        if (!forceRegenerate && !reshuffle && sig == lastPreviewSignature &&
            (previewJob?.isActive == true || _preparedSession.value?.signature == sig)
        ) return
        lastPreviewSignature = sig
        previewJob?.cancel()
        _preparingPreview.value = true
        previewJob =
            viewModelScope.launch {
                try {
                    val session = withContext(Dispatchers.Default) {
                        buildSession(ui, offline, sig, currentMediaId = null)
                    }
                    if (session != null) {
                        _preparedSession.value = session
                        _preview.value = session.preview
                    } else if (ui != null && _preview.value.coverUrls.isEmpty()) {
                        val fallbackCovers = withContext(Dispatchers.Default) {
                            buildList {
                                ui.keepListening.mapNotNullTo(this) { it.coverUrl }
                                ui.homePage?.sections.orEmpty().flatMap { it.items }.mapNotNullTo(this) { it.thumbnail }
                            }.filter { it.isNotBlank() }.distinct().take(ForYouSessionComposer.MAX_PREVIEW_COVERS)
                        }
                        if (fallbackCovers.isNotEmpty() && _preview.value.coverUrls.isEmpty()) {
                            _preview.value = ForYouPreview(fallbackCovers.toImmutableItems(), emptyImmutableItems())
                        }
                    }
                } finally {
                    // A cancelled predecessor must not release the replacement preview's landing gate.
                    if (isActive) _preparingPreview.value = false
                }
            }
    }

    fun play(ui: HomeUiState?, player: PlaybackFacade?, unavailable: () -> Unit) {
        if (player == null || selecting) return
        selecting = true
        viewModelScope.launch(Dispatchers.Main) {
            try {
                val offline = !online.value
                val sig = previewSignature(ui, offline)
                val existing =
                    _preparedSession.value?.takeIf {
                        it.offline == offline && it.signature == sig && it.orderedTracks.isNotEmpty()
                    }
                val session =
                    existing ?: withContext(Dispatchers.Default) {
                        buildSession(
                            ui = ui,
                            offline = offline,
                            signature = sig,
                            currentMediaId = player.mediaMetadata.value?.id,
                        )
                    }?.also { built ->
                        lastPreviewSignature = built.signature
                        _preparedSession.value = built
                        _preview.value = built.preview
                    }
                if (session == null || session.orderedTracks.isEmpty()) {
                    unavailable()
                    return@launch
                }
                if (session.isAdaptive) {
                    algo.steering.markForYouServed(session.orderedTracks)
                    player.playQueue(
                        app.vibra.algo.steer.AlgoQueue(
                            engine = algo,
                            title = "For You",
                            first = session.orderedTracks,
                            proposals = session.proposals,
                        ),
                    )
                } else {
                    player.playQueue(
                        ListQueue(
                            title = "For You",
                            items = session.orderedTracks.lazyMediaItems { metadataOf(it) },
                        ),
                    )
                }
            } finally {
                selecting = false
            }
        }
    }

    private suspend fun buildSession(
        ui: HomeUiState?,
        offline: Boolean,
        signature: Int,
        currentMediaId: String?,
    ): PreparedForYouSession? {
        val candidates = collectCandidates(ui = ui, offline = offline)
        val first =
            ui?.quickPicks?.firstOrNull()?.id
                ?: ui?.remoteQuickPicks?.items?.filterIsInstance<SongItem>()?.firstOrNull()?.id
        val adaptive =
            if (offline || !algo.active) {
                emptyList()
            } else {
                algo.steering.forYou(
                    proposals = candidates,
                    exclude = setOfNotNull(currentMediaId),
                    size = app.vibra.algo.AlgoTuning.FOR_YOU_FIRST,
                    markServed = false,
                )
            }
        val chosen =
            if (!offline && adaptive.size >= ForYouSessionComposer.MIN_ADAPTIVE_QUEUE_SIZE) {
                null
            } else {
                bag.choose(candidates.map { it.id }, currentMediaId, first)
            }
        return ForYouSessionComposer.compose(
            signature = signature,
            offline = offline,
            candidates = candidates,
            adaptiveTracks = adaptive,
            chosenFallbackId = chosen,
        )
    }

    private suspend fun collectCandidates(
        ui: HomeUiState?,
        offline: Boolean,
    ): List<MediaMetadata> =
        withContext(Dispatchers.IO) {
            val blocked = library.getBlockedArtistIds()
            if (offline) {
                val completed = downloads.completedDownloadIds.value.ifEmpty {
                    downloads.downloads.value.filterValues { it.state == Download.STATE_COMPLETED }.keys
                }
                library.getDownloadedSongs()
                    .filter { it.id in completed && !it.song.isPodcast && it.artists.none { a -> a.id in blocked } }
                    .map { it.toMediaMetadata() }
            } else {
                val local =
                    ui?.quickPicks.orEmpty()
                        .filter { !it.song.isPodcast && it.artists.none { a -> a.id in blocked } }
                        .map { it.toMediaMetadata() }
                val remote =
                    (
                        ui?.remoteQuickPicks?.items.orEmpty() +
                            ui?.homePage?.sections.orEmpty().flatMap { it.items } +
                            ui?.similarRecommendations.orEmpty().flatMap { it.items }
                    ).filterIsInstance<SongItem>()
                        .filter { !it.isPodcast && it.artists.none { a -> a.id in blocked } }
                        .map { it.toMediaMetadata() }
                (local + remote).distinctBy { it.id }.ifEmpty {
                    val completed = downloads.completedDownloadIds.value.ifEmpty {
                        downloads.downloads.value.filterValues { it.state == Download.STATE_COMPLETED }.keys
                    }
                    library.getDownloadedSongs()
                        .filter { it.id in completed && !it.song.isPodcast && it.artists.none { a -> a.id in blocked } }
                        .map { it.toMediaMetadata() }
                }
            }
        }

    private fun previewSignature(ui: HomeUiState?, offline: Boolean): Int {
        var h = if (offline) 1 else 0
        h = 31 * h + if (algo.active) 1 else 0
        h = 31 * h + algo.currentMode.ordinal
        h = 31 * h + algo.resetEpoch.value.hashCode()
        h = 31 * h + (ui?.quickPicks?.size ?: 0)
        h = 31 * h + (ui?.quickPicks?.firstOrNull()?.id?.hashCode() ?: 0)
        h = 31 * h + (ui?.quickPicks?.lastOrNull()?.id?.hashCode() ?: 0)
        h = 31 * h + (ui?.remoteQuickPicks?.items?.size ?: 0)
        h = 31 * h + (ui?.remoteQuickPicks?.items?.firstOrNull()?.id?.hashCode() ?: 0)
        h = 31 * h + (ui?.homePage?.sections?.size ?: 0)
        h = 31 * h + (ui?.homePage?.sections?.firstOrNull()?.items?.firstOrNull()?.id?.hashCode() ?: 0)
        h = 31 * h + (ui?.similarRecommendations?.size ?: 0)
        return h
    }
}
