/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraModalHostTest {
    private fun entry(id: String) =
        VibraModalEntry(
            id = id,
            onDismiss = {},
            content = {},
        )

    @Test
    fun `stacked dialogs keep parent entry intact while child is shown and dismissed`() {
        val state = VibraModalHostState()
        val parent = entry("lyrics_menu")
        val child = entry("search_lyrics_dialog")
        val grandChild = entry("search_results_dialog")

        state.show(parent)
        state.show(child)
        state.show(grandChild)

        assertTrue(state.isVisible)
        assertEquals(listOf("lyrics_menu", "search_lyrics_dialog", "search_results_dialog"), state.entries.map { it.id })

        state.dismiss("search_results_dialog")
        assertEquals(listOf("lyrics_menu", "search_lyrics_dialog"), state.entries.map { it.id })

        state.dismiss("search_lyrics_dialog")
        assertEquals(listOf("lyrics_menu"), state.entries.map { it.id })

        state.dismiss("lyrics_menu")
        assertFalse(state.isVisible)
        assertTrue(state.entries.isEmpty())
    }

    @Test
    fun `showing an existing entry updates in place without duplicating or reordering`() {
        val state = VibraModalHostState()
        val parent = entry("parent")
        val child = entry("child")

        state.show(parent)
        state.show(child)
        state.show(parent.copy(dismissOnOutsideTap = false))

        assertEquals(listOf("parent", "child"), state.entries.map { it.id })
        assertFalse(state.entries[0].dismissOnOutsideTap)
    }

    @Test
    fun `modal scrim intercepts input only while an active entry exists`() {
        assertTrue(shouldInterceptModalScrimInput(hasActiveEntry = true))
        assertFalse(shouldInterceptModalScrimInput(hasActiveEntry = false))
    }
}
