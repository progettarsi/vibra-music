/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.motion

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraRevealOnEnterTest {
    @Test
    fun `reducedMotion immediately yields settled final state (alpha 1, translationY 0, scale 1)`() {
        val initial = VibraRevealMath.initialProgress(alreadyRevealed = false, reducedMotion = true)
        assertEquals(1f, initial, 0.0001f)

        val frame = VibraRevealMath.evaluate(rawProgress = initial, driftPx = 54f, minScale = 0.975f)
        assertEquals(1f, frame.alpha, 0.0001f)
        assertEquals(0f, frame.translationY, 0.0001f)
        assertEquals(1f, frame.scale, 0.0001f)
    }

    @Test
    fun `already-revealed item mounts at settled state to prevent scroll-back flicker`() {
        val initial = VibraRevealMath.initialProgress(alreadyRevealed = true, reducedMotion = false)
        assertEquals(1f, initial, 0.0001f)

        val firstTime = VibraRevealMath.initialProgress(alreadyRevealed = false, reducedMotion = false)
        assertEquals(0f, firstTime, 0.0001f)
    }

    @Test
    fun `evaluate produces monotonic upward rise, fade, and subtle micro-scale`() {
        val driftPx = 54f
        val start = VibraRevealMath.evaluate(0f, driftPx = driftPx, minScale = 0.975f)
        val mid = VibraRevealMath.evaluate(0.5f, driftPx = driftPx, minScale = 0.975f)
        val end = VibraRevealMath.evaluate(1f, driftPx = driftPx, minScale = 0.975f)

        assertEquals(0f, start.alpha, 0.0001f)
        assertEquals(driftPx, start.translationY, 0.0001f)
        assertEquals(0.975f, start.scale, 0.0001f)

        assertEquals(0.5f, mid.alpha, 0.001f)
        assertEquals(driftPx * 0.5f, mid.translationY, 0.05f)
        assertTrue(mid.scale > start.scale && mid.scale < end.scale)

        assertEquals(1f, end.alpha, 0.0001f)
        assertEquals(0f, end.translationY, 0.0001f)
        assertEquals(1f, end.scale, 0.0001f)
    }

    @Test
    fun `VibraRevealSession tracks items once per session, bounds memory, and resets cleanly`() {
        val session = VibraRevealSession(maxEntries = 3)
        assertFalse(session.isRevealed("block_a"))
        session.markRevealed("block_a")
        assertTrue(session.isRevealed("block_a"))

        session.markRevealed("block_b")
        session.markRevealed("block_c")
        session.markRevealed("block_d")
        // Oldest entry evicted when exceeding maxEntries
        assertFalse(session.isRevealed("block_a"))
        assertTrue(session.isRevealed("block_d"))

        session.reset()
        assertFalse(session.isRevealed("block_b"))
        assertFalse(session.isRevealed("block_c"))
        assertFalse(session.isRevealed("block_d"))
    }

    @Test
    fun `VibraRevealOnEnter uses zero blur, zero RenderEffect, and zero Offscreen compositing`() {
        val file =
            listOf(
                File("src/main/kotlin/app/vibra/ui/motion/VibraRevealOnEnter.kt"),
                File("app/src/main/kotlin/app/vibra/ui/motion/VibraRevealOnEnter.kt"),
            ).firstOrNull { it.isFile } ?: error("Could not locate VibraRevealOnEnter.kt")
        val code =
            file
                .readText()
                .replace(Regex("""/\*.*?\*/""", setOf(RegexOption.DOT_MATCHES_ALL)), "")
                .replace(Regex("""//[^\n]*"""), "")
        assertFalse("VibraRevealOnEnter must never allocate RenderEffect", code.contains("renderEffect"))
        assertFalse("VibraRevealOnEnter must never call .blur()", code.contains(".blur("))
        assertFalse("VibraRevealOnEnter must never use CompositingStrategy.Offscreen", code.contains("CompositingStrategy.Offscreen"))
        assertFalse("VibraRevealOnEnter must use ModifierNodeElement instead of deprecated composed {}", code.contains("composed {"))
        assertTrue("VibraRevealOnEnter must be implemented as a ModifierNodeElement", code.contains("ModifierNodeElement<"))
        assertTrue(
            "VibraRevealOnEnter must respect LocalReducedMotion and LocalAnimationsDisabled",
            code.contains("LocalReducedMotion") && code.contains("LocalAnimationsDisabled"),
        )
        assertTrue(
            "VibraRevealOnEnter must short-circuit settled items directly via place(0, 0) and animate active items via placeWithLayer",
            code.contains("placeable.place(0, 0)") && code.contains("placeWithLayer("),
        )
        assertTrue("VibraRevealOnEnter must use VibraMotion.revealOnEnterSpec", code.contains("VibraMotion.revealOnEnterSpec("))
    }
}
