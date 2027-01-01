/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.performance

import org.junit.Assert.assertEquals
import org.junit.Test
import java.text.Collator
import java.util.Locale

class SortKeysCollationTest {
    private data class TrackRow(
        val id: String,
        val title: String,
        val artists: List<String>,
    )

    @Test
    fun matchesCollatorCompareAcrossAccentsTiesAndEmptyStrings() {
        val rows =
            listOf(
                TrackRow("1", "Café", listOf("Zucchero")),
                TrackRow("2", "", emptyList()),
                TrackRow("3", "cafe", listOf("Èlia")),
                TrackRow("4", "CAFE", listOf("Elia")),
                TrackRow("5", "Álvaro", listOf("Alice", "Bob")),
                TrackRow("6", "Alvaro", listOf("Alice")),
                TrackRow("7", "Über", listOf("")),
                TrackRow("8", "Uber", listOf("Björk")),
                TrackRow("9", "cafe", listOf("Álvaro")),
                TrackRow("10", "Boat", listOf("Alvaro")),
            )

        for (locale in listOf(Locale.US, Locale.ITALIAN, Locale.FRENCH, Locale.GERMAN)) {
            val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }

            val expectedByTitle = rows.sortedWith(compareBy(collator) { it.title })
            val actualByTitle = rows.sortedByCollationKey(collator) { it.title }
            assertEquals("Title mismatch for $locale", expectedByTitle, actualByTitle)

            val expectedByArtist =
                rows.sortedWith(
                    compareBy(collator) { row -> row.artists.joinToString("") },
                )
            val actualByArtist =
                rows.sortedByCollationKey(collator) { row -> row.artists.joinToString("") }
            assertEquals("Artist mismatch for $locale", expectedByArtist, actualByArtist)
        }
    }

    @Test
    fun tieBreakerMatchesBinaryPreSortFollowedByStableCollation() {
        val rows =
            listOf(
                TrackRow("1", "cafe", emptyList()),
                TrackRow("2", "Café", emptyList()),
                TrackRow("3", "CAFE", emptyList()),
                TrackRow("4", "café", emptyList()),
                TrackRow("5", "Boat", emptyList()),
                TrackRow("6", "boat", emptyList()),
                TrackRow("7", "", emptyList()),
            )
        val collator = Collator.getInstance(Locale.US).apply { strength = Collator.PRIMARY }

        // SQLite `ORDER BY title` (binary UTF-16 order) followed by stable primary-strength Collator sort.
        val expected = rows.sortedBy { it.title }.sortedWith(compareBy(collator) { it.title })
        val actual = rows.sortedByCollationKey(collator, key = { it.title }, tieBreaker = { it.title })
        assertEquals(expected, actual)
    }

    @Test
    fun handlesEmptyAndSingleElementListsAndEvaluatesKeyOnce() {
        val collator = Collator.getInstance(Locale.US).apply { strength = Collator.PRIMARY }

        assertEquals(emptyList<String>(), emptyList<String>().sortedByCollationKey(collator) { it })

        var singleCount = 0
        val single = listOf("Solo").sortedByCollationKey(collator) {
            singleCount++
            it
        }
        assertEquals(listOf("Solo"), single)
        assertEquals(1, singleCount)

        var dupCount = 0
        val duplicates = listOf("Same", "Same", "Other", "Same").sortedByCollationKey(collator) {
            dupCount++
            it
        }
        assertEquals(listOf("Other", "Same", "Same", "Same"), duplicates)
        assertEquals(4, dupCount)
    }
}
