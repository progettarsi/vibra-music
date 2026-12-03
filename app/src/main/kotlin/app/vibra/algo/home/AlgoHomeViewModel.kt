/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.vibra.algo.AlgoEngine
import app.vibra.algo.features.SongFeatures
import app.vibra.algo.profile.bucketOf
import app.vibra.algo.score.Candidate
import app.vibra.algo.score.ScoreContext
import app.vibra.algo.score.arrange
import app.vibra.algo.score.score
import app.vibra.canvas.AppleArtistArtRepository
import app.vibra.canvas.ArtistUpcomingReleaseRepository
import app.vibra.canvas.FollowedArtistUpcoming
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.home.HomeFeedBlender
import app.vibra.home.HomeShelf
import app.vibra.home.HomeShelfSource
import app.vibra.home.SpotifyArtistLookup
import app.vibra.home.SpotifyHomeActionResolver
import app.vibra.home.SpotifyHomeRepository
import app.vibra.spotify.db.SpotifyMatchCache
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.constants.ArtistSortType
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.spotify.SpotifyMapper
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import javax.inject.Inject

/**
 * Holds the engine's plan for the Home, including transparent YouTube + Spotify feed blending.
 *
 * The plan belongs to one load of the feed ([feedId]): the shelves of that load are blended and
 * ranked once and the engine's own blocks are picked once. Shelves that arrive later by scrolling
 * keep the feed's order, and if Spotify arrives after the listener has started scrolling, its
 * shelves are blended strictly below the fold so the Home never reshuffles under the finger.
 */
@HiltViewModel
class AlgoHomeViewModel
    @Inject
    constructor(
        private val algo: AlgoEngine,
        private val database: MusicDatabase,
        private val spotifyHome: SpotifyHomeRepository,
        private val spotifyActions: SpotifyHomeActionResolver,
    ) : ViewModel() {
        private val _plan = MutableStateFlow(AlgoHomePlan.EMPTY)
        val plan: StateFlow<AlgoHomePlan> = _plan.asStateFlow()

        /** Personalized Spotify Home feed (null when Spotify is disconnected or unavailable). */
        val spotifyFeed: StateFlow<SpotifyHomeFeed?> = spotifyHome.feed

        private val _upcomingReleases = MutableStateFlow<List<FollowedArtistUpcoming>>(emptyList())

        /** Announced upcoming releases from the listener's followed (bookmarked) artists. */
        val upcomingReleases: StateFlow<List<FollowedArtistUpcoming>> = _upcomingReleases.asStateFlow()

        private val upcomingRefreshNonce = MutableStateFlow(0)

        private var initialized = false
        private var feedId: String? = null
        private var rankedFirstPageKeys = emptySet<String>()
        private var rankedSimilarKeys = emptySet<String>()
        private var appliedSpotifySignature: String? = null
        private var job: Job? = null

        init {
            viewModelScope.launch {
                val followedFlow =
                    database
                        .artistsBookmarked(ArtistSortType.PLAY_TIME, descending = true)
                        .map { list ->
                            list
                                .asSequence()
                                .filter { it.artist.name.isNotBlank() }
                                .take(MAX_FOLLOWED_ARTISTS_FOR_UPCOMING)
                                .map { it.id to it.artist.name }
                                .toList()
                        }.distinctUntilChanged()

                combine(followedFlow, upcomingRefreshNonce) { artists, _ -> artists }
                    .collectLatest { artists ->
                        if (artists.isEmpty()) {
                            _upcomingReleases.value = emptyList()
                            return@collectLatest
                        }
                        val queries =
                            artists.map { (id, name) ->
                                val appleId = AppleArtistArtRepository.shared.cached(id)?.appleArtistId
                                Triple(id, name, appleId)
                            }
                        val resolved =
                            ArtistUpcomingReleaseRepository.shared.upcomingForArtists(
                                artists = queries,
                                maxConcurrency = 3,
                                limit = MAX_HOME_UPCOMING_RELEASES,
                            )
                        _upcomingReleases.value = resolved
                    }
            }
        }

        /** Triggers a non-blocking Spotify Home refresh alongside YouTube Home refresh. */
        fun refreshSpotifyHome(force: Boolean = true) {
            spotifyHome.refresh(force = force)
        }

        /** Refreshes upcoming releases for followed artists (clears cache when [force] is true). */
        fun refreshUpcomingReleases(force: Boolean = false) {
            if (force) {
                ArtistUpcomingReleaseRepository.shared.clearCache()
            }
            upcomingRefreshNonce.value += 1
        }

        /** Opens any Spotify Home item (Playlist, Album, or Artist) using Vibra's native screens. */
        fun openSpotifyItem(
            item: SpotifyHomeFeedItem,
            navController: NavController,
        ) {
            viewModelScope.launch {
                spotifyActions.open(item, navController)
            }
        }

        /** Starts playback of a Spotify personalized mix (e.g. Daily Mix / daylist in For You). */
        fun playSpotifyMix(
            playlist: SpotifyHomeFeedItem.Playlist,
            playback: PlaybackFacade?,
        ) {
            viewModelScope.launch {
                spotifyActions.playPlaylist(playlist, playback)
            }
        }

        /** Starts direct playback or radio for any Spotify Home item (Playlist, Album, Artist). */
        fun playSpotifyItem(
            item: SpotifyHomeFeedItem,
            playback: PlaybackFacade?,
        ) {
            viewModelScope.launch {
                spotifyActions.playItem(item, playback)
            }
        }

        /**
         * Updates the Home plan for the current feed load.
         *
         * @param feedId identifies this load of the feed; a new value starts a new plan.
         * @param firstPage YouTube shelves of the feed's first page.
         * @param similar YouTube "similar to" shelves, which arrive a moment after the feed.
         * @param spotifyFeed personalized Spotify Home feed when connected, else null.
         * @param keepListening local keep-listening items so we avoid duplicating them in shelves.
         * @param showRotation whether to compute the ROTATION block when forgottenFavorites is empty.
         * @param visibleShelfPrefix count of shelves already visible/scrolled past (0 at top of Home).
         */
        fun update(
            feedId: String?,
            firstPage: List<HomeShelf>,
            similar: List<HomeShelf>,
            spotifyFeed: SpotifyHomeFeed?,
            keepListening: List<LocalItem>,
            showRotation: Boolean,
            visibleShelfPrefix: Int = 0,
        ) {
            val spSig = spotifySignature(spotifyFeed)
            val fresh = !initialized || feedId != this.feedId
            val spotifyChanged = spSig != appliedSpotifySignature
            val newSimilar = similar.filter { it.key !in rankedSimilarKeys }

            if (!fresh && !spotifyChanged && newSimilar.isEmpty()) return

            initialized = true
            if (fresh) {
                this.feedId = feedId
                rankedFirstPageKeys = firstPage.mapTo(HashSet()) { it.key }
                rankedSimilarKeys = similar.mapTo(HashSet()) { it.key }
            } else if (newSimilar.isNotEmpty()) {
                rankedSimilarKeys = rankedSimilarKeys + newSimilar.map { it.key }
            }
            appliedSpotifySignature = spSig

            val firstPageYt =
                (similar + firstPage.filter { it.key in rankedFirstPageKeys })
                    .distinctBy { it.key }

            job?.cancel()
            job =
                viewModelScope.launch(Dispatchers.Default) {
                    val active = algo.active
                    if (active) algo.awaitReady()
                    val now = System.currentTimeMillis()
                    val bucket = bucketOf(now)
                    val previous = if (fresh) AlgoHomePlan.EMPTY else _plan.value
                    val profile = if (active) algo.profile else null

                    val (artistLookup, blockedNames) =
                        if (spotifyFeed != null) {
                            loadSpotifyScoringContext()
                        } else {
                            SpotifyArtistLookup.EMPTY to emptySet()
                        }
                    val spotifyShelves =
                        spotifyFeed?.let { HomeFeedBlender.spotifyFeedToShelves(it, blockedNames) }.orEmpty()
                    val initialSeen = HomeFeedBlender.canonicalKeysForLocalItems(keepListening)

                    val blended =
                        when {
                            fresh || visibleShelfPrefix <= 0 || previous.blendedShelves.isEmpty() ->
                                HomeFeedBlender.blendHomeShelves(
                                    youtubeShelves = firstPageYt,
                                    spotifyShelves = spotifyShelves,
                                    profile = profile,
                                    bucket = bucket,
                                    now = now,
                                    artistLookup = artistLookup,
                                    initialSeenKeys = initialSeen,
                                )

                            spotifyChanged && spotifyShelves.isEmpty() ->
                                // Spotify disconnected while viewing Home: remove Spotify shelves cleanly.
                                previous.blendedShelves.filter { it.source != HomeShelfSource.SPOTIFY }

                            spotifyChanged ->
                                // Spotify arrived after scrolling: merge strictly below the fold.
                                HomeFeedBlender.mergeLateSpotifyBelowFold(
                                    currentShelves = previous.blendedShelves,
                                    spotifyShelves = spotifyShelves,
                                    lockedPrefixCount = visibleShelfPrefix,
                                    profile = profile,
                                    bucket = bucket,
                                    now = now,
                                    artistLookup = artistLookup,
                                    initialSeenKeys = initialSeen,
                                )

                            newSimilar.isNotEmpty() -> {
                                val existingKeys = previous.blendedShelves.mapTo(HashSet()) { it.key }
                                val toAppend = newSimilar.filter { it.key !in existingKeys }
                                HomeFeedBlender.deduplicateShelves(
                                    previous.blendedShelves + toAppend,
                                    initialSeenKeys = initialSeen,
                                )
                            }

                            else -> previous.blendedShelves
                        }

                    val ytScorePairs: List<Pair<String, List<YTItem>>> =
                        firstPageYt.map { shelf ->
                            shelf.key to shelf.items.mapNotNull { (it as? app.vibra.home.HomeShelfItem.YouTube)?.item }
                        }
                    val scores =
                        if (active) {
                            val computed = scoreShelves(ytScorePairs, algo.profile, bucket, now)
                            if (computed.values.any { it != 0.0 }) computed else emptyMap()
                        } else {
                            emptyMap()
                        }
                    val sections =
                        when {
                            !active -> emptyList()
                            fresh -> sections(bucket, now, showRotation)
                            else -> previous.sections
                        }

                    val evaluatedKeys =
                        (firstPageYt.map { it.key } + spotifyShelves.map { it.key }).toSet()

                    _plan.value =
                        AlgoHomePlan(
                            feedId = feedId,
                            shelfScores = scores,
                            sections = sections,
                            blendedShelves = blended,
                            plannedKeys = evaluatedKeys,
                        )
                }
        }

        private suspend fun loadSpotifyScoringContext(): Pair<SpotifyArtistLookup, Set<String>> =
            withContext(Dispatchers.IO) {
                val cachedMatches =
                    runCatching { database.spotifySync.allMatchesForKind(SpotifyMatchCache.KIND_ARTIST) }
                        .getOrDefault(emptyList())
                val bySpotifyId = HashMap<String, String>(cachedMatches.size)
                for (row in cachedMatches) {
                    val localId = row.localId
                    if (!localId.isNullOrBlank()) {
                        bySpotifyId[row.sourceId] = localId
                    }
                }

                val localArtists =
                    runCatching { database.algo.allArtistIdNames() }
                        .getOrDefault(emptyList())
                val byName = HashMap<String, String>(localArtists.size)
                for (artist in localArtists) {
                    val norm = SpotifyMapper.normalizeArtist(artist.name)
                    if (norm.isNotEmpty()) {
                        // Prefer canonical YouTube UC... artist IDs if duplicates exist.
                        val existing = byName[norm]
                        if (existing == null || (!existing.startsWith("UC") && artist.id.startsWith("UC"))) {
                            byName[norm] = artist.id
                        }
                    }
                }

                val blockedNames =
                    runCatching { database.algo.blockedArtistNames().mapTo(HashSet()) { it.name } }
                        .getOrDefault(emptySet())

                SpotifyArtistLookup(bySpotifyArtistId = bySpotifyId, byNormalizedName = byName) to blockedNames
            }

        private suspend fun sections(
            bucket: Int,
            now: Long,
            showRotation: Boolean,
        ): List<AlgoHomeSection> {
            val session = algo.session
            val context =
                ScoreContext(
                    bucket = bucket,
                    now = now,
                    repeatAppetite = algo.profile.repeatAppetite(bucket),
                    targetEnergy = algo.profile.preferredEnergy(bucket),
                    targetBpm = algo.profile.preferredBpm(bucket),
                )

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

        private fun spotifySignature(feed: SpotifyHomeFeed?): String? {
            if (feed == null) return null
            val first = feed.sections.firstOrNull()?.sectionUri.orEmpty()
            val last = feed.sections.lastOrNull()?.sectionUri.orEmpty()
            val itemCount = feed.sections.sumOf { it.items.size }
            return "${feed.sections.size}:$itemCount:$first:$last"
        }

        private companion object {
            const val MIN_SONGS = 4
            const val MAX_SONGS = 12
            const val MAX_FOLLOWED_ARTISTS_FOR_UPCOMING = 12
            const val MAX_HOME_UPCOMING_RELEASES = 4
        }
    }
