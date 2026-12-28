/*
 * Vibra (2026) — deterministic JVM unit tests for PlayPauseMorphGeometry.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayPauseMorphGeometryTest {
    @Test
    fun `clampProgress bounds spring overshoot and non-finite inputs safely`() {
        assertEquals(0f, PlayPauseMorphGeometry.clampProgress(-0.25f), 0.0001f)
        assertEquals(0f, PlayPauseMorphGeometry.clampProgress(0f), 0.0001f)
        assertEquals(0.42f, PlayPauseMorphGeometry.clampProgress(0.42f), 0.0001f)
        assertEquals(1f, PlayPauseMorphGeometry.clampProgress(1f), 0.0001f)
        assertEquals(1f, PlayPauseMorphGeometry.clampProgress(1.18f), 0.0001f)
        assertEquals(0f, PlayPauseMorphGeometry.clampProgress(Float.NaN), 0.0001f)
        assertEquals(0f, PlayPauseMorphGeometry.clampProgress(Float.POSITIVE_INFINITY), 0.0001f)
    }

    @Test
    fun `single play path is active at rest and matches split halves outer silhouette with C1 rounded tip`() {
        assertTrue(PlayPauseMorphGeometry.useSinglePlayPath(0f))
        assertTrue(PlayPauseMorphGeometry.useSinglePlayPath(-0.08f))
        assertTrue(PlayPauseMorphGeometry.useSinglePlayPath(0.001f))
        assertFalse(PlayPauseMorphGeometry.useSinglePlayPath(0.01f))
        assertFalse(PlayPauseMorphGeometry.useSinglePlayPath(1f))

        val single = PlayPauseMorphGeometry.QuadBuffer()
        PlayPauseMorphGeometry.fillSinglePlay(single)

        // C1 tangent continuity at the right tip: TipTop (21.4, 10.2) -> TipBottom (21.4, 13.8)
        // has span 3.6, and both corners have trim 1.8 = exactly half span, meeting at (21.4, 12.0).
        assertEquals(single.x[1], single.x[2], 0.0001f)
        val tipSpan = single.y[2] - single.y[1]
        assertEquals(tipSpan * 0.5f, single.trim[1], 0.0001f)
        assertEquals(tipSpan * 0.5f, single.trim[2], 0.0001f)
        assertEquals(12.0f, (single.y[1] + single.y[2]) * 0.5f, 0.0001f)

        // Left & right halves at p = 0 match outer bounds of the single Play glyph cleanly.
        val left = PlayPauseMorphGeometry.QuadBuffer()
        val right = PlayPauseMorphGeometry.QuadBuffer()
        PlayPauseMorphGeometry.fillLeftHalf(0f, left)
        PlayPauseMorphGeometry.fillRightHalf(0f, right)

        assertEquals(single.x[0], left.x[0], 0.0001f)
        assertEquals(single.y[0], left.y[0], 0.0001f)
        assertEquals(single.x[3], left.x[3], 0.0001f)
        assertEquals(single.y[3], left.y[3], 0.0001f)
        assertEquals(single.x[1], right.x[1], 0.0001f)
        assertEquals(single.y[1], right.y[1], 0.0001f)
        assertEquals(single.x[2], right.x[2], 0.0001f)
        assertEquals(single.y[2], right.y[2], 0.0001f)
        assertTrue("Anti-seam overlap is positive at p = 0", PlayPauseMorphGeometry.seamOverlap(0f) > 0f)
        assertTrue("Left internal edge overlaps slightly past right internal edge at p = 0", left.x[1] > right.x[0])
    }

    @Test
    fun `pause endpoint at p equals 1 matches exact ic_solar_pause_bold geometry with zero overlap`() {
        assertEquals(0f, PlayPauseMorphGeometry.seamOverlap(1f), 0.0001f)
        assertEquals(0f, PlayPauseMorphGeometry.seamOverlap(1.12f), 0.0001f)

        val left = PlayPauseMorphGeometry.QuadBuffer()
        val right = PlayPauseMorphGeometry.QuadBuffer()
        PlayPauseMorphGeometry.fillLeftHalf(1f, left)
        PlayPauseMorphGeometry.fillRightHalf(1f, right)

        // Left Pause bar: x in [5.5, 11.0], y in [3.0, 21.0], r = 2.25
        assertEquals(5.5f, left.x[0], 0.0001f)
        assertEquals(11.0f, left.x[1], 0.0001f)
        assertEquals(11.0f, left.x[2], 0.0001f)
        assertEquals(5.5f, left.x[3], 0.0001f)
        assertEquals(3.0f, left.y[0], 0.0001f)
        assertEquals(3.0f, left.y[1], 0.0001f)
        assertEquals(21.0f, left.y[2], 0.0001f)
        assertEquals(21.0f, left.y[3], 0.0001f)
        for (i in 0 until 4) {
            assertEquals(2.25f, left.trim[i], 0.0001f)
        }

        // Right Pause bar: x in [13.0, 18.5], y in [3.0, 21.0], r = 2.25
        assertEquals(13.0f, right.x[0], 0.0001f)
        assertEquals(18.5f, right.x[1], 0.0001f)
        assertEquals(18.5f, right.x[2], 0.0001f)
        assertEquals(13.0f, right.x[3], 0.0001f)
        assertEquals(3.0f, right.y[0], 0.0001f)
        assertEquals(3.0f, right.y[1], 0.0001f)
        assertEquals(21.0f, right.y[2], 0.0001f)
        assertEquals(21.0f, right.y[3], 0.0001f)
        for (i in 0 until 4) {
            assertEquals(2.25f, right.trim[i], 0.0001f)
        }

        // Clean 2.0 unit gap between Pause bars
        assertEquals(2.0f, right.x[0] - left.x[1], 0.0001f)
    }

    @Test
    fun `intermediate morph frames stay finite, vertically symmetric, and non-negative in trim`() {
        val left = PlayPauseMorphGeometry.QuadBuffer()
        val right = PlayPauseMorphGeometry.QuadBuffer()
        for (step in 0..20) {
            val p = step / 20f
            PlayPauseMorphGeometry.fillLeftHalf(p, left)
            PlayPauseMorphGeometry.fillRightHalf(p, right)
            for (i in 0 until 4) {
                assertTrue("left.x[$i] finite at $p", left.x[i].isFinite())
                assertTrue("left.y[$i] finite at $p", left.y[i].isFinite())
                assertTrue("left.trim[$i] >= 0 at $p", left.trim[i] >= 0f)
                assertTrue("right.x[$i] finite at $p", right.x[i].isFinite())
                assertTrue("right.y[$i] finite at $p", right.y[i].isFinite())
                assertTrue("right.trim[$i] >= 0 at $p", right.trim[i] >= 0f)
            }
            // Vertical symmetry about y = 12.0 across the entire morph
            assertEquals(24.0f, left.y[0] + left.y[3], 0.001f)
            assertEquals(24.0f, left.y[1] + left.y[2], 0.001f)
            assertEquals(24.0f, right.y[0] + right.y[3], 0.001f)
            assertEquals(24.0f, right.y[1] + right.y[2], 0.001f)
        }
    }
}
