/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import androidx.compose.runtime.Immutable
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem

/** Ordered section identifiers rendered in Search "All" mode. */
enum class SearchOverviewSectionKind {
    SONGS,
    ARTISTS,
    ALBUMS,
    PLAYLISTS,
}

/**
 * Atomic, layout-shift-free snapshot of Search "All" results for one normalized query.
 *
 * Guarantees:
 * - The Top Result is decided and included in the VERY FIRST committed snapshot (never injected
 *   above already-visible sections 200ms later).
 * - Committed section order is append-only (late-arriving sections only append below existing ones).
 * - Within every section, committed items stay at their exact indices and late arrivals only append
 *   at the tail.
 */
@Immutable
data class SearchAllSnapshot(
    val query: String = "",
    val overview: ResolvedSearchOverview =
        ResolvedSearchOverview(
            topResult = null,
            songs = emptyList(),
            artists = emptyList(),
            albums = emptyList(),
            playlists = emptyList(),
        ),
    val sectionOrder: List<SearchOverviewSectionKind> = emptyList(),
    val hasInitialCommit: Boolean = false,
) {
    val hasAnyResult: Boolean
        get() = overview.hasAnyResult

    companion object {
        val EMPTY = SearchAllSnapshot()
    }
}

/**
 * Pure, deterministic, thread-safe Anti-CLS coordinator for Search results.
 *
 * Enforces two phases per query:
 * 1. **Pre-interaction hydration** (before the user touches or scrolls the committed list):
 *    - Allows a late-arriving `searchSummary` (past the initial coalesce timeout) to promote
 *      `topResult` from `null` to non-null instead of freezing `topResult = null` forever.
 *    - Allows dedicated category filter results (`FILTER_SONG`, `FILTER_ARTIST`, `FILTER_ALBUM`,
 *      playlists) to upgrade/re-rank top-N positions over an initial `seedSummary` so the best
 *      YouTube Music matches are not hidden past `.take(4)` / `.take(3)`.
 * 2. **Post-interaction Anti-CLS lock** (once the user touches or scrolls the results):
 *    - Never injects or replaces `topResult` above already-interacted rows.
 *    - Never reorders items at indices `0..n-1` of an already-committed section (append-only).
 *    - Never inserts a newly populated section above already-rendered sections (append-only),
 *      and defers appends while the user is actively touching/scrolling.
 */
class SearchStabilityCoordinator {
    private var current: SearchAllSnapshot = SearchAllSnapshot.EMPTY
    private var pendingDeferredUpdate: ResolvedSearchOverview? = null
    private var interactionLocked: Boolean = false

    @Synchronized
    fun snapshot(): SearchAllSnapshot = current

    @Synchronized
    fun reset(query: String): SearchAllSnapshot {
        val normalized = normalizeSearchQuery(query)
        current = SearchAllSnapshot(query = normalized)
        pendingDeferredUpdate = null
        interactionLocked = false
        return current
    }

    /** Latches strict anti-CLS append-only mode once the user interacts with or scrolls committed results. */
    @Synchronized
    fun lockOnUserInteraction() {
        if (current.hasInitialCommit) {
            interactionLocked = true
        }
    }

    @Synchronized
    fun commitInitial(
        query: String,
        overview: ResolvedSearchOverview,
    ): SearchAllSnapshot {
        val normalized = normalizeSearchQuery(query)
        val initialOrder = canonicalSectionOrder(overview)
        current =
            SearchAllSnapshot(
                query = normalized,
                overview = overview,
                sectionOrder = initialOrder,
                hasInitialCommit = true,
            )
        pendingDeferredUpdate = null
        interactionLocked = false
        return current
    }

    @Synchronized
    fun mergeLateUpdate(
        query: String,
        incoming: ResolvedSearchOverview,
        userInteractingOrScrolled: Boolean = false,
    ): SearchAllSnapshot {
        val normalized = normalizeSearchQuery(query)
        if (!current.query.equals(normalized, ignoreCase = true)) {
            return current
        }
        if (!current.hasInitialCommit) {
            return commitInitial(normalized, incoming)
        }
        if (userInteractingOrScrolled) {
            interactionLocked = true
            pendingDeferredUpdate = incoming
            return current
        }
        return if (interactionLocked) {
            applyStableAppend(incoming)
        } else {
            applyPreInteractionUpgrade(incoming)
        }
    }

    /** Flushes any deferred late update once the user stops touching/scrolling the list. */
    @Synchronized
    fun flushDeferredIfIdle(userInteractingOrScrolled: Boolean): SearchAllSnapshot {
        if (userInteractingOrScrolled) return current
        val deferred = pendingDeferredUpdate ?: return current
        pendingDeferredUpdate = null
        return if (interactionLocked) {
            applyStableAppend(deferred)
        } else {
            applyPreInteractionUpgrade(deferred)
        }
    }

    private fun applyPreInteractionUpgrade(incoming: ResolvedSearchOverview): SearchAllSnapshot {
        // Before user interaction/scroll: promote late Top Result from null -> non-null,
        // and let dedicated filter rankings upgrade top-N indices over seedSummary.
        val resolvedTop = current.overview.topResult ?: incoming.topResult

        fun matchesTop(item: YTItem): Boolean =
            resolvedTop != null && item::class == resolvedTop::class && item.id == resolvedTop.id

        // If incoming promoted a different topResult than the already-committed topResult,
        // fold incoming.topResult into the head of its category so it is never silently dropped.
        val displacedIncomingTop =
            incoming.topResult?.takeIf { !matchesTop(it) }
        val incomingSongs =
            if (displacedIncomingTop is SongItem) listOf(displacedIncomingTop) + incoming.songs else incoming.songs
        val incomingArtists =
            if (displacedIncomingTop is ArtistItem) listOf(displacedIncomingTop) + incoming.artists else incoming.artists
        val incomingAlbums =
            if (displacedIncomingTop is AlbumItem) listOf(displacedIncomingTop) + incoming.albums else incoming.albums
        val incomingPlaylists =
            if (displacedIncomingTop is PlaylistItem) listOf(displacedIncomingTop) + incoming.playlists else incoming.playlists

        val mergedSongs = upgradeUnique(current.overview.songs, incomingSongs, ::matchesTop)
        val mergedArtists = upgradeUnique(current.overview.artists, incomingArtists, ::matchesTop)
        val mergedAlbums = upgradeUnique(current.overview.albums, incomingAlbums, ::matchesTop)
        val mergedPlaylists = upgradeUnique(current.overview.playlists, incomingPlaylists, ::matchesTop)

        val upgradedOverview =
            ResolvedSearchOverview(
                topResult = resolvedTop,
                songs = mergedSongs,
                artists = mergedArtists,
                albums = mergedAlbums,
                playlists = mergedPlaylists,
            )

        current =
            current.copy(
                overview = upgradedOverview,
                sectionOrder = canonicalSectionOrder(upgradedOverview),
            )
        return current
    }

    private fun applyStableAppend(incoming: ResolvedSearchOverview): SearchAllSnapshot {
        // 1. NEVER inject or replace Top Result after user interaction (prevents downward shift).
        val lockedTop = current.overview.topResult

        fun YTItem.matchesLockedTop(): Boolean =
            lockedTop != null && this::class == lockedTop::class && this.id == lockedTop.id

        // Preserve any incoming topResult that differs from lockedTop in its category tail.
        val displacedIncomingTop =
            incoming.topResult?.takeIf { !it.matchesLockedTop() }
        val incomingSongs =
            if (displacedIncomingTop is SongItem) listOf(displacedIncomingTop) + incoming.songs else incoming.songs
        val incomingArtists =
            if (displacedIncomingTop is ArtistItem) listOf(displacedIncomingTop) + incoming.artists else incoming.artists
        val incomingAlbums =
            if (displacedIncomingTop is AlbumItem) listOf(displacedIncomingTop) + incoming.albums else incoming.albums
        val incomingPlaylists =
            if (displacedIncomingTop is PlaylistItem) listOf(displacedIncomingTop) + incoming.playlists else incoming.playlists

        // 2. Append-only per section: indices 0..n-1 stay bit-for-bit identical.
        val mergedSongs = appendUnique(current.overview.songs, incomingSongs.filterNot { it.matchesLockedTop() })
        val mergedArtists = appendUnique(current.overview.artists, incomingArtists.filterNot { it.matchesLockedTop() })
        val mergedAlbums = appendUnique(current.overview.albums, incomingAlbums.filterNot { it.matchesLockedTop() })
        val mergedPlaylists = appendUnique(current.overview.playlists, incomingPlaylists.filterNot { it.matchesLockedTop() })

        // 3. Append-only section order: existing sections never move; brand-new sections append strictly at the bottom.
        val updatedOrder = current.sectionOrder.toMutableList()
        if (mergedSongs.isNotEmpty() && SearchOverviewSectionKind.SONGS !in updatedOrder) {
            updatedOrder += SearchOverviewSectionKind.SONGS
        }
        if (mergedArtists.isNotEmpty() && SearchOverviewSectionKind.ARTISTS !in updatedOrder) {
            updatedOrder += SearchOverviewSectionKind.ARTISTS
        }
        if (mergedAlbums.isNotEmpty() && SearchOverviewSectionKind.ALBUMS !in updatedOrder) {
            updatedOrder += SearchOverviewSectionKind.ALBUMS
        }
        if (mergedPlaylists.isNotEmpty() && SearchOverviewSectionKind.PLAYLISTS !in updatedOrder) {
            updatedOrder += SearchOverviewSectionKind.PLAYLISTS
        }

        current =
            current.copy(
                overview =
                    ResolvedSearchOverview(
                        topResult = lockedTop,
                        songs = mergedSongs,
                        artists = mergedArtists,
                        albums = mergedAlbums,
                        playlists = mergedPlaylists,
                    ),
                sectionOrder = updatedOrder,
            )
        return current
    }

    private fun canonicalSectionOrder(overview: ResolvedSearchOverview): List<SearchOverviewSectionKind> =
        buildList {
            if (overview.songs.isNotEmpty()) add(SearchOverviewSectionKind.SONGS)
            if (overview.artists.isNotEmpty()) add(SearchOverviewSectionKind.ARTISTS)
            if (overview.albums.isNotEmpty()) add(SearchOverviewSectionKind.ALBUMS)
            if (overview.playlists.isNotEmpty()) add(SearchOverviewSectionKind.PLAYLISTS)
        }

    private fun <T : YTItem> upgradeUnique(
        existing: List<T>,
        incoming: List<T>,
        isTop: (T) -> Boolean,
    ): List<T> {
        val primary = incoming.filterNot(isTop)
        val fallback = existing.filterNot(isTop)
        if (primary.isEmpty()) return fallback
        if (fallback.isEmpty()) return primary.distinctBy { it.id }
        val seen = HashSet<String>(primary.size + fallback.size)
        return buildList(primary.size + fallback.size) {
            primary.forEach { if (seen.add(it.id)) add(it) }
            fallback.forEach { if (seen.add(it.id)) add(it) }
        }
    }

    private fun <T : YTItem> appendUnique(
        existing: List<T>,
        incoming: List<T>,
    ): List<T> {
        if (incoming.isEmpty()) return existing
        if (existing.isEmpty()) return incoming.distinctBy { it.id }
        val seen = existing.mapTo(HashSet(existing.size)) { it.id }
        val additions = incoming.filter { seen.add(it.id) }
        return if (additions.isEmpty()) existing else existing + additions
    }

    private fun normalizeSearchQuery(raw: String): String =
        normalizeSearchWhitespace(raw)
}
