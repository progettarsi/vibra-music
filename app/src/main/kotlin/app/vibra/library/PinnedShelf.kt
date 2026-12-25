/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.library

import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

/**
 * Local persistence keys for the Profile screen's customizable 2-column Pinned Shelf.
 * Stored as plain DataStore preferences (view-level layout choice, keeping Room untouched).
 */
val ProfilePinnedShelfKey = stringPreferencesKey("vibraProfilePinnedShelf")
val LegacyPinnedPlaylistsMigratedKey = booleanPreferencesKey("vibraLegacyPinnedPlaylistsMigrated")
internal val LegacyProfilePinnedShelfCustomizedKey = booleanPreferencesKey("vibraProfilePinnedShelfCustomized")

enum class PinnedItemKind(val wire: String) {
    Playlist("playlist"),
    Album("album"),
    Artist("artist"),
    Liked("liked"),
    ;

    companion object {
        fun fromWire(value: String): PinnedItemKind? = entries.firstOrNull { it.wire == value }
    }
}

enum class PinnedTileSize(
    val wire: String,
    val columnSpan: Int,
) {
    Compact("1x1", 1),
    Wide("2x1", 2),
    ;

    companion object {
        fun fromWire(value: String): PinnedTileSize? = entries.firstOrNull { it.wire == value }
    }
}

@Immutable
data class PinnedShelfEntry(
    val kind: PinnedItemKind,
    val id: String,
    val size: PinnedTileSize = PinnedTileSize.Compact,
) {
    val stableKey: String
        get() = "${kind.wire}:$id"
}

@Immutable
data class PlacedPinnedTile<T>(
    val item: T,
    val entry: PinnedShelfEntry,
    val userIndex: Int,
    /** Effective column span in the 2-column grid (1 or 2), guaranteed to leave zero orphan cells. */
    val effectiveSpan: Int,
)

const val LikedShelfItemId = "liked"
const val MaxPinnedShelfItems = 12

/**
 * Maximum allowed height-to-width aspect ratio for any Pinned Shelf tile (`height <= width * 1.15f`).
 * Prevents overly tall/narrow vertical cards during in-place resize and responsive layouts.
 */
const val MaxPinnedTileHeightToWidthRatio = 1.15f

/**
 * Pure visibility predicate for the Profile Pinned Shelf section: when empty, the section must
 * collapse completely to `0.dp` (no orphan header or empty placeholder card).
 */
fun shouldShowPinnedSection(pinnedCount: Int): Boolean = pinnedCount > 0

/**
 * Pure geometric rules for in-place Pinned tile sizing & anti-vertical aspect validation.
 */
object PinnedTileGeometry {
    /** Wide (`2x1`) nominal height in dp. */
    const val WideHeightDp: Float = 104f

    /** True only when [widthDp] and [heightDp] are strictly positive and `height <= width * 1.15f`. */
    fun isAspectRatioAllowed(
        widthDp: Float,
        heightDp: Float,
    ): Boolean =
        widthDp.isFinite() &&
            heightDp.isFinite() &&
            widthDp > 0f &&
            heightDp > 0f &&
            heightDp <= widthDp * MaxPinnedTileHeightToWidthRatio

    /**
     * Clamps [desiredHeightDp] so a tile of width [widthDp] never exceeds
     * [MaxPinnedTileHeightToWidthRatio]. Returns `0f` for invalid non-positive widths.
     */
    fun clampHeightForWidth(
        widthDp: Float,
        desiredHeightDp: Float,
    ): Float {
        if (!widthDp.isFinite() || widthDp <= 0f || !desiredHeightDp.isFinite()) return 0f
        val maxAllowed = widthDp * MaxPinnedTileHeightToWidthRatio
        return desiredHeightDp.coerceIn(1f.coerceAtMost(maxAllowed), maxAllowed)
    }

    /**
     * Resolves a safe height in dp for [size] rendered across [effectiveSpan] columns given
     * [tileWidthDp], guaranteeing `height <= width * 1.15f`.
     */
    fun resolveTileHeightDp(
        size: PinnedTileSize,
        effectiveSpan: Int,
        tileWidthDp: Float,
    ): Float {
        if (!tileWidthDp.isFinite() || tileWidthDp <= 0f) return WideHeightDp
        val desired =
            if (effectiveSpan >= 2 || size == PinnedTileSize.Wide) {
                WideHeightDp
            } else {
                // Compact 1x1: square aspect ratio (1.0 <= 1.15)
                tileWidthDp
            }
        return clampHeightForWidth(tileWidthDp, desired)
    }

    /** Toggles cleanly between the two proportionate presets (`Compact 1x1` <-> `Wide 2x1`). */
    fun toggleSize(current: PinnedTileSize): PinnedTileSize =
        when (current) {
            PinnedTileSize.Compact -> PinnedTileSize.Wide
            PinnedTileSize.Wide -> PinnedTileSize.Compact
        }
}

fun decodePinnedShelf(raw: String): List<PinnedShelfEntry> {
    if (raw.isBlank()) return emptyList()
    val seen = LinkedHashSet<String>()
    return buildList {
        for (line in raw.lines()) {
            if (line.isBlank()) continue
            val parts = line.split('\t')
            if (parts.size != 3) continue
            val kind = PinnedItemKind.fromWire(parts[0].trim()) ?: continue
            val size = PinnedTileSize.fromWire(parts[1].trim()) ?: continue
            val id = parts[2].trim()
            if (id.isEmpty()) continue
            val entry = PinnedShelfEntry(kind = kind, id = id, size = size)
            if (seen.add(entry.stableKey)) {
                add(entry)
            }
        }
    }
}

fun encodePinnedShelf(entries: List<PinnedShelfEntry>): String {
    val seen = LinkedHashSet<String>()
    return buildList {
        for (entry in entries) {
            if (entry.id.isBlank()) continue
            if (seen.add(entry.stableKey)) {
                add("${entry.kind.wire}\t${entry.size.wire}\t${entry.id}")
            }
        }
    }.joinToString("\n")
}

/**
 * Pins [kind]/[id] to the shelf (or updates its size if already present), keeping order deterministic.
 */
fun pinShelfItem(
    entries: List<PinnedShelfEntry>,
    kind: PinnedItemKind,
    id: String,
    size: PinnedTileSize = PinnedTileSize.Compact,
): List<PinnedShelfEntry> {
    val key = "${kind.wire}:$id"
    val existingIndex = entries.indexOfFirst { it.stableKey == key }
    if (existingIndex >= 0) {
        return entries.mapIndexed { index, entry ->
            if (index == existingIndex) entry.copy(size = size) else entry
        }
    }
    val updated = entries + PinnedShelfEntry(kind = kind, id = id, size = size)
    return if (updated.size <= MaxPinnedShelfItems) updated else updated.take(MaxPinnedShelfItems)
}

fun unpinShelfItem(
    entries: List<PinnedShelfEntry>,
    kind: PinnedItemKind,
    id: String,
): List<PinnedShelfEntry> {
    val key = "${kind.wire}:$id"
    return entries.filterNot { it.stableKey == key }
}

fun setShelfItemSize(
    entries: List<PinnedShelfEntry>,
    kind: PinnedItemKind,
    id: String,
    size: PinnedTileSize,
): List<PinnedShelfEntry> {
    val key = "${kind.wire}:$id"
    return entries.map { entry ->
        if (entry.stableKey == key) entry.copy(size = size) else entry
    }
}

fun moveShelfItem(
    entries: List<PinnedShelfEntry>,
    kind: PinnedItemKind,
    id: String,
    delta: Int,
): List<PinnedShelfEntry> {
    if (delta == 0) return entries
    val key = "${kind.wire}:$id"
    val from = entries.indexOfFirst { it.stableKey == key }
    if (from < 0) return entries
    val to = (from + delta).coerceIn(0, entries.lastIndex)
    if (from == to) return entries
    val mutable = entries.toMutableList()
    val moved = mutable.removeAt(from)
    mutable.add(to, moved)
    return mutable
}

/**
 * Remaps playlist IDs on the Profile Pinned Shelf according to [idMap] (`duplicateId -> survivorId`),
 * preserving non-playlist entries, shelf order, and deduplicating when both copies were pinned
 * (preferring the survivor's existing tile size if already present).
 */
fun remapPinnedShelfPlaylistIds(
    entries: List<PinnedShelfEntry>,
    idMap: Map<String, String>,
): List<PinnedShelfEntry> {
    if (entries.isEmpty() || idMap.isEmpty()) return entries
    val survivorSizes =
        entries
            .asSequence()
            .filter { it.kind == PinnedItemKind.Playlist && it.id !in idMap }
            .associate { it.id to it.size }
    val seen = LinkedHashSet<String>(entries.size)
    return buildList(entries.size) {
        for (entry in entries) {
            val mapped =
                if (entry.kind == PinnedItemKind.Playlist) {
                    val targetId = idMap[entry.id] ?: entry.id
                    if (targetId == entry.id) {
                        entry
                    } else {
                        entry.copy(id = targetId, size = survivorSizes[targetId] ?: entry.size)
                    }
                } else {
                    entry
                }
            if (seen.add(mapped.stableKey)) {
                add(mapped)
            }
        }
    }
}

/**
 * Converts legacy newline-delimited pinned playlist IDs ([PinnedPlaylistsKey]) into
 * [PinnedShelfEntry] items, preserving order, trimming whitespace, deduplicating, dropping
 * blank or delimiter-corrupted entries, and capping at [MaxPinnedShelfItems].
 */
fun migrateLegacyPinnedPlaylistIdsToShelfEntries(
    legacyPinnedPlaylistIds: List<String>,
): List<PinnedShelfEntry> {
    val seen = LinkedHashSet<String>()
    return buildList {
        for (rawId in legacyPinnedPlaylistIds) {
            val id = rawId.trim()
            if (id.isEmpty() || '\t' in id || '\n' in id || '\r' in id) continue
            if (seen.add(id)) {
                add(PinnedShelfEntry(kind = PinnedItemKind.Playlist, id = id, size = PinnedTileSize.Compact))
                if (size >= MaxPinnedShelfItems) break
            }
        }
    }
}

/**
 * Returns `true` when the one-time migration from legacy [PinnedPlaylistsKey] into
 * [ProfilePinnedShelfKey] has not yet been recorded.
 */
fun shouldMigrateLegacyPinnedPlaylists(currentData: Preferences): Boolean =
    currentData[LegacyPinnedPlaylistsMigratedKey] != true

/**
 * Pure, idempotent one-time migration from legacy [PinnedPlaylistsKey] into [ProfilePinnedShelfKey].
 *
 * - If [LegacyPinnedPlaylistsMigratedKey] is already `true`, returns [currentData] unchanged.
 * - If the user has already written or customized the shelf ([ProfilePinnedShelfKey] is present,
 *   including `""` when emptied voluntarily, or legacy [LegacyProfilePinnedShelfCustomizedKey] is
 *   `true`), leaves the shelf untouched and records [LegacyPinnedPlaylistsMigratedKey] = `true`.
 * - Otherwise migrates any non-empty legacy [PinnedPlaylistsKey] entries into
 *   [ProfilePinnedShelfKey] (keeping [PinnedPlaylistsKey] aligned) and records
 *   [LegacyPinnedPlaylistsMigratedKey] = `true`.
 */
fun migrateLegacyPinnedPlaylists(currentData: Preferences): Preferences {
    if (!shouldMigrateLegacyPinnedPlaylists(currentData)) return currentData
    val alreadyHasShelfChoice =
        currentData.contains(ProfilePinnedShelfKey) ||
            currentData[LegacyProfilePinnedShelfCustomizedKey] == true
    return currentData.toMutablePreferences().apply {
        if (!alreadyHasShelfChoice) {
            val legacyIds = decodePinnedPlaylists(currentData[PinnedPlaylistsKey].orEmpty())
            val migratedEntries = migrateLegacyPinnedPlaylistIdsToShelfEntries(legacyIds)
            if (migratedEntries.isNotEmpty()) {
                this[ProfilePinnedShelfKey] = encodePinnedShelf(migratedEntries)
                this[PinnedPlaylistsKey] = encodePinnedPlaylists(migratedEntries.map { it.id })
            }
        }
        this[LegacyPinnedPlaylistsMigratedKey] = true
    }
}

/**
 * DataStore [DataMigration] executing [migrateLegacyPinnedPlaylists] atomically during store
 * initialization, strictly before any UI read or edit can observe or overwrite preferences.
 */
object LegacyPinnedPlaylistsDataMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        shouldMigrateLegacyPinnedPlaylists(currentData)

    override suspend fun migrate(currentData: Preferences): Preferences =
        migrateLegacyPinnedPlaylists(currentData)

    override suspend fun cleanUp() {}
}

/**
 * Deterministic 2-column packer that preserves user order as closely as possible while
 * guaranteeing ZERO orphan empty cells (neither mid-grid before a `2x1` tile nor trailing
 * after an odd count of `1x1` tiles).
 *
 * Strategy:
 * - A `Wide (2x1)` tile occupies a full row (`effectiveSpan = 2`).
 * - A `Compact (1x1)` tile pairs with the next available `Compact (1x1)` tile (`1 + 1 = 2`).
 * - If a `Wide (2x1)` tile arrives while one `Compact` tile is waiting, the packer pulls the
 *   first subsequent `Compact` tile up to close the row cleanly (`1 + 1`), then places the `Wide`
 *   tile on the next row.
 * - If no partner `Compact` tile exists anywhere later in the list, the lone `Compact` tile is
 *   visually promoted to `effectiveSpan = 2` (without mutating its persisted [PinnedShelfEntry.size])
 *   so it automatically pairs again as soon as another `Compact` tile is pinned.
 */
fun <T> layoutPinnedShelf(
    items: List<T>,
    entryOf: (T) -> PinnedShelfEntry,
): List<PlacedPinnedTile<T>> {
    if (items.isEmpty()) return emptyList()
    val indexed = items.mapIndexed { index, item -> Triple(index, item, entryOf(item)) }
    val consumed = BooleanArray(indexed.size)
    val placed = ArrayList<PlacedPinnedTile<T>>(indexed.size)

    for (i in indexed.indices) {
        if (consumed[i]) continue
        val (userIdx, item, entry) = indexed[i]
        consumed[i] = true
        if (entry.size == PinnedTileSize.Wide) {
            placed += PlacedPinnedTile(item = item, entry = entry, userIndex = userIdx, effectiveSpan = 2)
        } else {
            // Find the nearest unconsumed Compact partner to complete this 2-column row.
            var partnerIdx = -1
            for (j in (i + 1) until indexed.size) {
                if (!consumed[j] && indexed[j].third.size == PinnedTileSize.Compact) {
                    partnerIdx = j
                    break
                }
            }
            if (partnerIdx >= 0) {
                consumed[partnerIdx] = true
                val (pUserIdx, pItem, pEntry) = indexed[partnerIdx]
                placed += PlacedPinnedTile(item = item, entry = entry, userIndex = userIdx, effectiveSpan = 1)
                placed += PlacedPinnedTile(item = pItem, entry = pEntry, userIndex = pUserIdx, effectiveSpan = 1)
            } else {
                // Lone unpaired Compact tile: promote visually to span 2 so there is never an orphan hole.
                placed += PlacedPinnedTile(item = item, entry = entry, userIndex = userIdx, effectiveSpan = 2)
            }
        }
    }
    return placed
}
