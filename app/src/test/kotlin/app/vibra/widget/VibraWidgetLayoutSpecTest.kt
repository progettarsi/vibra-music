/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraWidgetLayoutSpecTest {
    @Test
    fun `standard 4x5 grid uses 28dp outer, 16dp padding, 22dp right margin, and exact 12dp concentric cover radius`() {
        val spec = VibraWidgetLayoutSpec.resolve4x2(widthDp = 340, heightDp = 164)
        assertFalse(spec.isCompact)
        assertEquals(340, spec.widthDp)
        assertEquals(164, spec.heightDp)
        assertEquals(28, spec.outerRadiusDp)
        assertEquals(16, spec.paddingDp)
        assertEquals(22, spec.paddingEndDp)
        assertEquals(20, spec.coverToColumnGapDp)
        assertEquals(12, spec.coverRadiusDp)
        assertEquals(spec.outerRadiusDp - spec.paddingDp, spec.coverRadiusDp)
        assertTrue("Expected full-height square cover ~126..136dp, got ${spec.coverSizeDp}", spec.coverSizeDp in 126..136)
    }

    @Test
    fun `wide 342x145dp launcher grid stays standard with airy cover sizing`() {
        val spec = VibraWidgetLayoutSpec.resolve4x2(widthDp = 342, heightDp = 145)
        assertFalse(spec.isCompact)
        assertEquals(16, spec.paddingDp)
        assertEquals(22, spec.paddingEndDp)
        assertEquals(113, spec.coverSizeDp)
    }

    @Test
    fun `compact 5x6 grid switches to compact layout with concentric 11dp cover radius`() {
        val spec = VibraWidgetLayoutSpec.resolve4x2(widthDp = 270, heightDp = 130)
        assertTrue(spec.isCompact)
        assertEquals(24, spec.outerRadiusDp)
        assertEquals(13, spec.paddingDp)
        assertEquals(16, spec.paddingEndDp)
        assertEquals(14, spec.coverToColumnGapDp)
        assertEquals(11, spec.coverRadiusDp)
        assertEquals(spec.outerRadiusDp - spec.paddingDp, spec.coverRadiusDp)
        assertTrue("Expected compact square cover ~98..108dp, got ${spec.coverSizeDp}", spec.coverSizeDp in 98..108)
    }

    @Test
    fun `missing launcher bounds fall back safely to standard 128dp cover`() {
        val spec = VibraWidgetLayoutSpec.resolve4x2(widthDp = 0, heightDp = 0)
        assertFalse(spec.isCompact)
        assertEquals(340, spec.widthDp)
        assertEquals(164, spec.heightDp)
        assertEquals(128, spec.coverSizeDp)
    }

    @Test
    fun `2x2 spec preserves exact aspect ratio and outer squircle radius`() {
        val square = VibraWidgetLayoutSpec.resolve2x2(widthDp = 164, heightDp = 164)
        assertEquals(164, square.widthDp)
        assertEquals(164, square.heightDp)
        assertEquals(28, square.outerRadiusDp)

        val smartLauncher = VibraWidgetLayoutSpec.resolve2x2(widthDp = 199, heightDp = 145)
        assertEquals(199, smartLauncher.widthDp)
        assertEquals(145, smartLauncher.heightDp)
        assertEquals(28, smartLauncher.outerRadiusDp)

        val compact = VibraWidgetLayoutSpec.resolve2x2(widthDp = 120, heightDp = 120)
        assertEquals(24, compact.outerRadiusDp)

        val fallback = VibraWidgetLayoutSpec.resolve2x2(widthDp = 0, heightDp = 0)
        assertEquals(164, fallback.widthDp)
        assertEquals(164, fallback.heightDp)
        assertEquals(28, fallback.outerRadiusDp)
    }

    @Test
    fun `opacity percent clamps strictly to 35 to 80 percent`() {
        assertEquals(35, VibraWidgetConfig(blurOpacityPercent = 10).clampedOpacityPercent)
        assertEquals(80, VibraWidgetConfig(blurOpacityPercent = 99).clampedOpacityPercent)
        assertEquals(58, VibraWidgetConfig().clampedOpacityPercent)
    }

    @Test
    fun `palette cache key stays identical across Play and Pause toggles and invalidates on track change`() {
        val keyA = VibraWidgetSnapshot.buildTrackKey("song_123", "https://example.com/a.jpg")
        val keyASame = VibraWidgetSnapshot.buildTrackKey("song_123", "https://example.com/a.jpg")
        val keyB = VibraWidgetSnapshot.buildTrackKey("song_456", "https://example.com/b.jpg")

        assertTrue(VibraWidgetLayoutSpec.shouldReuseCachedArtworkAndPalette(keyA, keyASame))
        assertFalse(VibraWidgetLayoutSpec.shouldReuseCachedArtworkAndPalette(keyA, keyB))
        assertFalse(VibraWidgetLayoutSpec.shouldReuseCachedArtworkAndPalette(null, keyA))
        assertNull(VibraWidgetSnapshot.buildTrackKey(null, null))
    }

    @Test
    fun `artwork inSampleSize downscales large covers cleanly without overshooting`() {
        assertEquals(1, VibraWidgetArtworkLoader.computeInSampleSize(320, 320, 320))
        assertEquals(2, VibraWidgetArtworkLoader.computeInSampleSize(1080, 1080, 320))
        assertEquals(4, VibraWidgetArtworkLoader.computeInSampleSize(2048, 2048, 320))
    }
}
