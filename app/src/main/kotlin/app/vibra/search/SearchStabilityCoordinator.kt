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
 * Enforces:
 * 1. Atomic initial snapshot commit (Top Result + initial sections emitted together).
 * 2. Strict Sticky Top-Stability on late async arrivals (category filters, hybrid Spotify/Apple
 *    albums, late summary updates):
 *    - Never injects a Top Result above already-rendered rows.
 *    - Never replaces or reorders items at indices `0..n-1` of an already-committed section.
 *    - Never inserts a newly populated section above already-rendered sections; appends at bottom
 *      only (and defers even bottom appends while the user is actively interacting/scrolling if
 *      requested).
 */
class SearchStabilityCoordinator {
    private var current: SearchAllSnapshot = SearchAllSnapshot.EMPTY
    private var pendingDeferredUpdate: ResolvedSearchOverview? = null

    @Synchronized
    fun snapshot(): SearchAllSnapshot = current

    @Synchronized
    fun reset(query: String): SearchAllSnapshot {
        val normalized = normalizeSearchQuery(query)
        current = SearchAllSnapshot(query = normalized)
        pendingDeferredUpdate = null
        return current
    }

    @Synchronized
    fun commitInitial(
        query: String,
        overview: ResolvedSearchOverview,
    ): SearchAllSnapshot {
        val normalized = normalizeSearchQuery(query)
        val initialOrder =
            buildList {
                if (overview.songs.isNotEmpty()) add(SearchOverviewSectionKind.SONGS)
                if (overview.artists.isNotEmpty()) add(SearchOverviewSectionKind.ARTISTS)
                if (overview.albums.isNotEmpty()) add(SearchOverviewSectionKind.ALBUMS)
                if (overview.playlists.isNotEmpty()) add(SearchOverviewSectionKind.PLAYLISTS)
            }
        current =
            SearchAllSnapshot(
                query = normalized,
                overview = overview,
                sectionOrder = initialOrder,
                hasInitialCommit = true,
            )
        pendingDeferredUpdate = null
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
            pendingDeferredUpdate = incoming
            return current
        }
        return applyStableAppend(incoming)
    }

    /** Flushes any deferred late update once the user stops touching/scrolling the list. */
    @Synchronized
    fun flushDeferredIfIdle(userInteractingOrScrolled: Boolean): SearchAllSnapshot {
        if (userInteractingOrScrolled) return current
        val deferred = pendingDeferredUpdate ?: return current
        pendingDeferredUpdate = null
        return applyStableAppend(deferred)
    }

    private fun applyStableAppend(incoming: ResolvedSearchOverview): SearchAllSnapshot {
        // 1. NEVER inject or replace Top Result after initial commit (prevents 120dp downward shift).
        val lockedTop = current.overview.topResult

        fun YTItem.matchesLockedTop(): Boolean =
            lockedTop != null && this::class == lockedTop::class && this.id == lockedTop.id

        // 2. Append-only per section: indices 0..n-1 stay bit-for-bit identical.
        val mergedSongs = appendUnique(current.overview.songs, incoming.songs.filterNot { it.matchesLockedTop() })
        val mergedArtists = appendUnique(current.overview.artists, incoming.artists.filterNot { it.matchesLockedTop() })
        val mergedAlbums = appendUnique(current.overview.albums, incoming.albums.filterNot { it.matchesLockedTop() })
        val mergedPlaylists = appendUnique(current.overview.playlists, incoming.playlists.filterNot { it.matchesLockedTop() })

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
        raw.trim().replace(Regex("\\s+"), " ")
}
