/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinnedShelfTest {
    @Test
    fun encodeAndDecodeRoundTripPreservesOrderSizesAndDeduplicates() {
        val entries =
            listOf(
                PinnedShelfEntry(PinnedItemKind.Playlist, "pl-1", PinnedTileSize.Wide),
                PinnedShelfEntry(PinnedItemKind.Album, "MPREb_123", PinnedTileSize.Compact),
                PinnedShelfEntry(PinnedItemKind.Artist, "UC_abc", PinnedTileSize.Compact),
                PinnedShelfEntry(PinnedItemKind.Playlist, "pl-1", PinnedTileSize.Compact), // duplicate ignored
            )
        val encoded = encodePinnedShelf(entries)
        val decoded = decodePinnedShelf("$encoded\n\nmalformed_line\nunknown\t1x1\tx")
        assertEquals(entries.take(3), decoded)
        assertEquals(emptyList<PinnedShelfEntry>(), decodePinnedShelf(""))
    }

    @Test
    fun pinUnpinResizeAndReorderMutationsAreDeterministic() {
        var shelf = emptyList<PinnedShelfEntry>()
        shelf = pinShelfItem(shelf, PinnedItemKind.Playlist, "p1", PinnedTileSize.Wide)
        shelf = pinShelfItem(shelf, PinnedItemKind.Album, "a1", PinnedTileSize.Compact)
        shelf = pinShelfItem(shelf, PinnedItemKind.Artist, "ar1", PinnedTileSize.Compact)

        assertEquals(listOf("p1", "a1", "ar1"), shelf.map { it.id })

        shelf = setShelfItemSize(shelf, PinnedItemKind.Album, "a1", PinnedTileSize.Wide)
        assertEquals(PinnedTileSize.Wide, shelf[1].size)

        shelf = moveShelfItem(shelf, PinnedItemKind.Artist, "ar1", delta = -1)
        assertEquals(listOf("p1", "ar1", "a1"), shelf.map { it.id })

        shelf = moveShelfItem(shelf, PinnedItemKind.Playlist, "p1", delta = -1) // boundary no-op
        assertEquals(listOf("p1", "ar1", "a1"), shelf.map { it.id })

        shelf = unpinShelfItem(shelf, PinnedItemKind.Artist, "ar1")
        assertEquals(listOf("p1", "a1"), shelf.map { it.id })
    }

    @Test
    fun layoutPinnedShelfEliminatesMidGridAndTrailingOrphans() {
        // Case 1: [Compact A, Wide B, Compact C] -> pairs A+C on row 1, then Wide B on row 2
        val mixed =
            listOf(
                PinnedShelfEntry(PinnedItemKind.Playlist, "A", PinnedTileSize.Compact),
                PinnedShelfEntry(PinnedItemKind.Album, "B", PinnedTileSize.Wide),
                PinnedShelfEntry(PinnedItemKind.Artist, "C", PinnedTileSize.Compact),
            )
        val placedMixed = layoutPinnedShelf(mixed) { it }
        assertEquals(listOf("A", "C", "B"), placedMixed.map { it.entry.id })
        assertEquals(listOf(1, 1, 2), placedMixed.map { it.effectiveSpan })
        assertEveryRowFillsTwoColumns(placedMixed)

        // Case 2: Odd number of Compact tiles -> final unpaired tile visually promoted to span 2
        val oddCompact =
            listOf(
                PinnedShelfEntry(PinnedItemKind.Playlist, "1", PinnedTileSize.Compact),
                PinnedShelfEntry(PinnedItemKind.Album, "2", PinnedTileSize.Compact),
                PinnedShelfEntry(PinnedItemKind.Artist, "3", PinnedTileSize.Compact),
            )
        val placedOdd = layoutPinnedShelf(oddCompact) { it }
        assertEquals(listOf("1", "2", "3"), placedOdd.map { it.entry.id })
        assertEquals(listOf(1, 1, 2), placedOdd.map { it.effectiveSpan })
        // Persisted preference on item 3 remains Compact
        assertEquals(PinnedTileSize.Compact, placedOdd[2].entry.size)
        assertEveryRowFillsTwoColumns(placedOdd)

        // Case 3: Single Compact tile -> promoted to span 2
        val single = listOf(PinnedShelfEntry(PinnedItemKind.Album, "solo", PinnedTileSize.Compact))
        val placedSingle = layoutPinnedShelf(single) { it }
        assertEquals(listOf(2), placedSingle.map { it.effectiveSpan })
        assertEveryRowFillsTwoColumns(placedSingle)
    }

    @Test
    fun emptyPinnedSectionIsCompletelyHiddenAndAspectConstraintsBlockVerticalTiles() {
        assertFalse(shouldShowPinnedSection(0))
        assertFalse(shouldShowPinnedSection(-1))
        assertTrue(shouldShowPinnedSection(1))
        assertTrue(shouldShowPinnedSection(3))

        // Valid proportionate ratios (<= 1.15f)
        assertTrue(PinnedTileGeometry.isAspectRatioAllowed(widthDp = 160f, heightDp = 160f)) // 1:1
        assertTrue(PinnedTileGeometry.isAspectRatioAllowed(widthDp = 340f, heightDp = 104f)) // 2:1
        assertTrue(PinnedTileGeometry.isAspectRatioAllowed(widthDp = 100f, heightDp = 115f)) // exact 1.15x limit

        // Excessively tall vertical proportions (> 1.15f) and invalid sizes must be blocked
        assertFalse(PinnedTileGeometry.isAspectRatioAllowed(widthDp = 100f, heightDp = 116f))
        assertFalse(PinnedTileGeometry.isAspectRatioAllowed(widthDp = 100f, heightDp = 220f))
        assertFalse(PinnedTileGeometry.isAspectRatioAllowed(widthDp = 0f, heightDp = 100f))
        assertFalse(PinnedTileGeometry.isAspectRatioAllowed(widthDp = 100f, heightDp = 0f))

        // Clamp strictly caps vertical overshoot while preserving valid preset heights
        assertEquals(115f, PinnedTileGeometry.clampHeightForWidth(widthDp = 100f, desiredHeightDp = 240f), 0.01f)
        assertEquals(104f, PinnedTileGeometry.clampHeightForWidth(widthDp = 340f, desiredHeightDp = 104f), 0.01f)
        assertEquals(
            160f,
            PinnedTileGeometry.resolveTileHeightDp(PinnedTileSize.Compact, effectiveSpan = 1, tileWidthDp = 160f),
            0.01f,
        )
        assertEquals(
            104f,
            PinnedTileGeometry.resolveTileHeightDp(PinnedTileSize.Wide, effectiveSpan = 2, tileWidthDp = 340f),
            0.01f,
        )
        assertEquals(PinnedTileSize.Wide, PinnedTileGeometry.toggleSize(PinnedTileSize.Compact))
        assertEquals(PinnedTileSize.Compact, PinnedTileGeometry.toggleSize(PinnedTileSize.Wide))
    }

    @Test
    fun remapPinnedShelfPlaylistIdsMigratesDuplicatesDeduplicatesAndPreservesNonPlaylists() {
        val entries =
            listOf(
                PinnedShelfEntry(PinnedItemKind.Album, "LP_DUP", PinnedTileSize.Compact), // Album with same id must stay untouched
                PinnedShelfEntry(PinnedItemKind.Playlist, "LP_DUP", PinnedTileSize.Wide),
                PinnedShelfEntry(PinnedItemKind.Artist, "UC_1", PinnedTileSize.Compact),
                PinnedShelfEntry(PinnedItemKind.Playlist, "LP_KEEP", PinnedTileSize.Compact),
            )

        // 1. Only duplicate pinned -> survivor inherits slot & Wide size.
        val singlePinned = entries.take(3)
        assertEquals(
            listOf(
                PinnedShelfEntry(PinnedItemKind.Album, "LP_DUP", PinnedTileSize.Compact),
                PinnedShelfEntry(PinnedItemKind.Playlist, "LP_SURV", PinnedTileSize.Wide),
                PinnedShelfEntry(PinnedItemKind.Artist, "UC_1", PinnedTileSize.Compact),
            ),
            remapPinnedShelfPlaylistIds(singlePinned, mapOf("LP_DUP" to "LP_SURV")),
        )

        // 2. Both duplicate and survivor pinned -> deduplicates and preserves survivor's existing size.
        val bothPinned =
            listOf(
                PinnedShelfEntry(PinnedItemKind.Playlist, "LP_DUP", PinnedTileSize.Wide),
                PinnedShelfEntry(PinnedItemKind.Artist, "UC_1", PinnedTileSize.Compact),
                PinnedShelfEntry(PinnedItemKind.Playlist, "LP_SURV", PinnedTileSize.Compact),
            )
        assertEquals(
            listOf(
                PinnedShelfEntry(PinnedItemKind.Playlist, "LP_SURV", PinnedTileSize.Compact),
                PinnedShelfEntry(PinnedItemKind.Artist, "UC_1", PinnedTileSize.Compact),
            ),
            remapPinnedShelfPlaylistIds(bothPinned, mapOf("LP_DUP" to "LP_SURV")),
        )

        // 3. No matching IDs -> unchanged.
        assertEquals(entries, remapPinnedShelfPlaylistIds(entries, mapOf("LP_OTHER" to "LP_SURV")))
    }

    private fun <T> assertEveryRowFillsTwoColumns(placed: List<PlacedPinnedTile<T>>) {
        var col = 0
        for (tile in placed) {
            assertTrue("Span must be 1 or 2", tile.effectiveSpan == 1 || tile.effectiveSpan == 2)
            if (col + tile.effectiveSpan > 2) {
                throw AssertionError("Orphan gap detected before ${tile.entry.id}: current row had $col column(s)")
            }
            col = (col + tile.effectiveSpan) % 2
        }
        assertEquals("Trailing orphan gap detected on final row", 0, col)
    }
}
