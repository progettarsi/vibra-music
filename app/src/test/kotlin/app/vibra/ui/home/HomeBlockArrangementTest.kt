/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeBlockArrangementTest {
    private data class FakeBlock(
        val id: String,
        val family: Int,
        val denseGrid: Boolean = false,
    )

    @Test
    fun `separates consecutive blocks with the same visual family`() {
        val input =
            listOf(
                FakeBlock("a1", family = 4, denseGrid = true),
                FakeBlock("a2", family = 4, denseGrid = true),
                FakeBlock("spot", family = 7, denseGrid = false),
                FakeBlock("orbit", family = 9, denseGrid = false),
            )

        val arranged = arrangeHomeModules(input, visualFamilyOf = { it.family }, isDenseGrid = { it.denseGrid })

        assertEquals(input.map { it.id }.toSet(), arranged.map { it.id }.toSet())
        for (i in 1 until arranged.size) {
            assertTrue(
                "Expected no adjacent identical visual families, got ${arranged.map { it.family }}",
                arranged[i].family != arranged[i - 1].family,
            )
        }
    }

    @Test
    fun `breaks runs of more than two dense cover grids with lighter functional blocks`() {
        val input =
            listOf(
                FakeBlock("quick", family = 1, denseGrid = true),
                FakeBlock("large", family = 4, denseGrid = true),
                FakeBlock("quad", family = 5, denseGrid = true),
                FakeBlock("large2", family = 4, denseGrid = true),
                FakeBlock("resume", family = 6, denseGrid = false),
                FakeBlock("similar", family = 8, denseGrid = false),
            )

        val arranged = arrangeHomeModules(input, visualFamilyOf = { it.family }, isDenseGrid = { it.denseGrid })

        assertEquals(input.size, arranged.size)
        var maxRun = 0
        var run = 0
        for (block in arranged) {
            if (block.denseGrid) {
                run++
                if (run > maxRun) maxRun = run
            } else {
                run = 0
            }
        }
        assertTrue("Expected max consecutive dense grid run <= 2, got $maxRun in $arranged", maxRun <= 2)
    }

    @Test
    fun `enforces universal cooldown distance across all visual families`() {
        val input =
            listOf(
                FakeBlock("songs1", family = 3),
                FakeBlock("spot1", family = 7),
                FakeBlock("songs2", family = 3),
                FakeBlock("orbit1", family = 9),
                FakeBlock("songsAlt1", family = 11),
                FakeBlock("similar1", family = 8),
            )

        val arranged = arrangeHomeModules(input, visualFamilyOf = { it.family }, isDenseGrid = { it.denseGrid })

        assertEquals(input.map { it.id }.toSet(), arranged.map { it.id }.toSet())
        for (i in arranged.indices) {
            val start = (i - 2).coerceAtLeast(0)
            for (prev in start until i) {
                assertTrue(
                    "Expected minFamilyGap=2 cooldown without nearby repeats, got ${arranged.map { it.family }}",
                    arranged[i].family != arranged[prev].family,
                )
            }
        }
    }

    @Test
    fun `gracefully falls back to non-adjacent alternation when only two families exist`() {
        val input =
            listOf(
                FakeBlock("s1", family = 3),
                FakeBlock("s2", family = 3),
                FakeBlock("a1", family = 11),
                FakeBlock("a2", family = 11),
            )

        val arranged = arrangeHomeModules(input, visualFamilyOf = { it.family }, isDenseGrid = { it.denseGrid })

        assertEquals(input.map { it.id }.toSet(), arranged.map { it.id }.toSet())
        for (i in 1 until arranged.size) {
            assertTrue(
                "Expected no adjacent identical families even with 2 families, got ${arranged.map { it.family }}",
                arranged[i].family != arranged[i - 1].family,
            )
        }
    }

    @Test
    fun `handles empty, single, and homogeneous lists safely`() {
        val empty: List<FakeBlock> = emptyList()
        assertEquals(empty, arrangeHomeModules(empty, { it.family }, { it.denseGrid }))

        val single = listOf(FakeBlock("only", family = 7))
        assertEquals(single, arrangeHomeModules(single, { it.family }, { it.denseGrid }))

        val homogeneous = listOf(FakeBlock("d1", 10), FakeBlock("d2", 10), FakeBlock("d3", 10))
        assertEquals(homogeneous, arrangeHomeModules(homogeneous, { it.family }, { it.denseGrid }))
    }
}
