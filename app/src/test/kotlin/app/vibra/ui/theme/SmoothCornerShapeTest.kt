/*
 * Vibra (2026) — Unit tests for SmoothCornerShape, SmoothCornerGeometry, concentricRadius, and VibraShapes.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmoothCornerShapeTest {
    private val density = Density(1f)

    @Test
    fun sizeZeroAndMinimalOrNonFiniteDimensionsNeverThrowOrProduceNaN() {
        val shape = SmoothCornerShape(24.dp)
        val degenerateSizes =
            listOf(
                Size.Zero,
                Size(0f, 120f),
                Size(120f, 0f),
                Size(-10f, 50f),
                Size(Float.NaN, 100f),
                Size(100f, Float.POSITIVE_INFINITY),
            )
        for (size in degenerateSizes) {
            val outline = shape.createOutline(size, LayoutDirection.Ltr, density)
            assertTrue("Expected Outline.Rectangle for degenerate size $size", outline is Outline.Rectangle)
            val geom = SmoothCornerGeometry.compute(size.width, size.height, 24f, 24f, 24f, 24f)
            assertTrue(geom.isPureRectangle)
            assertFalse(geom.width.isNaN() || geom.height.isNaN())
        }

        // Tiny valid size clamps cleanly without NaN or self-intersection.
        val tinyOutline = shape.createOutline(Size(1f, 1f), LayoutDirection.Ltr, density)
        assertTrue("1x1 with 24dp radius saturates into circular arc fast-path", tinyOutline is Outline.Rounded)
        val rr = (tinyOutline as Outline.Rounded).roundRect
        assertEquals(0.5f, rr.topLeftCornerRadius.x, 0.001f)
        assertFalse(rr.topLeftCornerRadius.x.isNaN())
    }

    @Test
    fun elongatedRectangleWithLargeRadiusClampsCleanlyWithoutSelfIntersection() {
        val shape = SmoothCornerShape(32.dp)
        val size = Size(400f, 40f)

        val geom = SmoothCornerGeometry.compute(400f, 40f, 32f, 32f, 32f, 32f)
        assertEquals(20f, geom.topLeft.radius, 0.001f)
        assertEquals(0f, geom.topLeft.effectiveSmoothing, 0.001f)
        assertTrue("Saturated height should collapse to pure rounded rect fast-path", geom.isPureRoundedRect)
        assertTrue(geom.topLeft.p + geom.topRight.p <= 400f + 0.001f)
        assertTrue(geom.topLeft.p + geom.bottomLeft.p <= 40f + 0.001f)

        val outline = shape.createOutline(size, LayoutDirection.Ltr, density)
        assertTrue("Elongated 400x40 with 32dp radius must take Outline.Rounded fast-path", outline is Outline.Rounded)
        val rr = (outline as Outline.Rounded).roundRect
        assertEquals(20f, rr.topLeftCornerRadius.x, 0.001f)
        assertEquals(20f, rr.bottomRightCornerRadius.x, 0.001f)
    }

    @Test
    fun asymmetricSheetRadiiAndRtlMirroringEmitBoundedFiniteCommands() {
        // Bottom sheet shape: only topStart and topEnd rounded.
        val sheetGeom =
            SmoothCornerGeometry.compute(
                width = 360f,
                height = 500f,
                topLeft = 28f,
                topRight = 28f,
                bottomRight = 0f,
                bottomLeft = 0f,
                smoothing = 0.6f,
            )
        assertFalse(sheetGeom.isPureRectangle)
        assertFalse(sheetGeom.isPureRoundedRect)
        assertTrue(sheetGeom.bottomLeft.isSharp && sheetGeom.bottomRight.isSharp)
        assertEquals(0.6f, sheetGeom.topLeft.effectiveSmoothing, 0.001f)
        assertEquals(0.6f, sheetGeom.topRight.effectiveSmoothing, 0.001f)

        val commands = mutableListOf<String>()
        val sink =
            object : SmoothCornerGeometry.PathSink {
                private fun assertInBounds(x: Float, y: Float) {
                    assertTrue("x=$x finite and in [0, 360]", x.isFinite() && x >= -0.001f && x <= 360.001f)
                    assertTrue("y=$y finite and in [0, 500]", y.isFinite() && y >= -0.001f && y <= 500.001f)
                }

                override fun moveTo(x: Float, y: Float) {
                    assertInBounds(x, y)
                    commands += "M"
                }

                override fun lineTo(x: Float, y: Float) {
                    assertInBounds(x, y)
                    commands += "L"
                }

                override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
                    assertInBounds(x1, y1)
                    assertInBounds(x2, y2)
                    assertInBounds(x3, y3)
                    commands += "C"
                }

                override fun arcTo(rect: Rect, startAngleDegrees: Float, sweepAngleDegrees: Float) {
                    assertTrue(rect.left.isFinite() && rect.top.isFinite() && rect.right.isFinite() && rect.bottom.isFinite())
                    assertTrue(startAngleDegrees.isFinite() && sweepAngleDegrees.isFinite() && sweepAngleDegrees > 0f)
                    commands += "A"
                }

                override fun close() {
                    commands += "Z"
                }
            }
        SmoothCornerGeometry.emitPath(sheetGeom, sink)
        assertEquals("M", commands.first())
        assertEquals("Z", commands.last())
        assertTrue("Expected cubic Bézier shoulders", commands.count { it == "C" } == 4)
        assertTrue("Expected central circular arcs for 2 top corners", commands.count { it == "A" } == 2)

        // Asymmetric radii in LTR vs RTL (verified through pure-Kotlin resolveGeometry + extractCornerRadiiPx).
        val asymmetricShape =
            SmoothCornerShape(
                topStart = 28.dp,
                topEnd = 12.dp,
                bottomEnd = 6.dp,
                bottomStart = 0.dp,
                cornerSmoothing = 0.6f,
            )
        val ltrGeom = asymmetricShape.resolveGeometry(Size(200f, 200f), LayoutDirection.Ltr, density)
        assertEquals(28f, ltrGeom.topLeft.radius, 0.001f)
        assertEquals(12f, ltrGeom.topRight.radius, 0.001f)
        assertEquals(6f, ltrGeom.bottomRight.radius, 0.001f)
        assertEquals(0f, ltrGeom.bottomLeft.radius, 0.001f)
        assertTrue(ltrGeom.bottomLeft.isSharp)

        val rtlGeom = asymmetricShape.resolveGeometry(Size(200f, 200f), LayoutDirection.Rtl, density)
        assertEquals(12f, rtlGeom.topLeft.radius, 0.001f)
        assertEquals(28f, rtlGeom.topRight.radius, 0.001f)
        assertEquals(0f, rtlGeom.bottomRight.radius, 0.001f)
        assertEquals(6f, rtlGeom.bottomLeft.radius, 0.001f)
        assertTrue(rtlGeom.bottomRight.isSharp)

        val zeroSmoothAsymmetric =
            SmoothCornerShape(
                topStart = 28.dp,
                topEnd = 12.dp,
                bottomEnd = 6.dp,
                bottomStart = 0.dp,
                cornerSmoothing = 0f,
            )
        assertTrue(zeroSmoothAsymmetric.resolveGeometry(Size(200f, 200f), LayoutDirection.Rtl, density).isPureRoundedRect)

        val rtlRadii = extractCornerRadiiPx(asymmetricShape, Size(200f, 200f), LayoutDirection.Rtl, density)!!
        assertEquals(12f, rtlRadii.topLeft, 0.001f)
        assertEquals(28f, rtlRadii.topRight, 0.001f)
        assertEquals(0f, rtlRadii.bottomRight, 0.001f)
        assertEquals(6f, rtlRadii.bottomLeft, 0.001f)
    }

    @Test
    fun fastPathsReturnOutlineRoundedForZeroSmoothingAndOutlineRectangleForZeroRadii() {
        val zeroSmooth = SmoothCornerShape(22.dp, cornerSmoothing = 0f)
        val roundedOutline = zeroSmooth.createOutline(Size(300f, 200f), LayoutDirection.Ltr, density)
        assertTrue("cornerSmoothing == 0f must return Outline.Rounded fast-path", roundedOutline is Outline.Rounded)
        assertEquals(22f, (roundedOutline as Outline.Rounded).roundRect.topLeftCornerRadius.x, 0.001f)

        val tinySmooth = SmoothCornerShape(22.dp, cornerSmoothing = 0.0005f)
        assertTrue(tinySmooth.createOutline(Size(300f, 200f), LayoutDirection.Ltr, density) is Outline.Rounded)

        val zeroRadii = SmoothCornerShape(0.dp, cornerSmoothing = 0.6f)
        val rectOutline = zeroRadii.createOutline(Size(300f, 200f), LayoutDirection.Ltr, density)
        assertTrue("0.dp radii must return Outline.Rectangle fast-path", rectOutline is Outline.Rectangle)
        assertEquals(Rect(0f, 0f, 300f, 200f), (rectOutline as Outline.Rectangle).rect)
    }

    @Test
    fun equalityHashCodeCopyAndCacheKeyBehaveDeterministically() {
        val a = SmoothCornerShape(22.dp, cornerSmoothing = 0.6f)
        val b = SmoothCornerShape(22.dp, cornerSmoothing = 0.6f)
        val c = SmoothCornerShape(22.dp, cornerSmoothing = 0.4f)
        val d = SmoothCornerShape(16.dp, cornerSmoothing = 0.6f)

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)
        assertNotEquals(a, d)
        assertEquals(0.6f, a.copy().cornerSmoothing, 0f)

        val k1 = SmoothCornerOutlineCache.keyOf(200f, 100f, 22f, 22f, -0f, 0f, 0.6f)
        val k2 = SmoothCornerOutlineCache.keyOf(200f, 100f, 22f, 22f, 0f, 0f, 0.6f)
        val k3 = SmoothCornerOutlineCache.keyOf(201f, 100f, 22f, 22f, 0f, 0f, 0.6f)
        assertEquals(k1, k2)
        assertNotEquals(k1, k3)
    }

    @Test
    fun concentricRadiusAndVibraShapeSchemeRespectHybridTokens() {
        assertEquals(12.dp, concentricRadius(outer = 22.dp, padding = 10.dp))
        assertEquals(8.dp, concentricRadius(outer = 12.dp, padding = 10.dp))
        assertEquals(6.dp, concentricRadius(outer = 10.dp, padding = 12.dp, min = 6.dp))

        for (base in listOf(24.dp, 32.dp, 40.dp)) {
            val scheme = VibraRadii(base).toShapeScheme()
            // Fixed / hero / modal surfaces stay on cached G2 SmoothCornerShape.
            assertTrue(scheme.extraLarge is SmoothCornerShape)
            assertTrue(scheme.sheetTop is SmoothCornerShape)
            assertTrue(scheme.dialog is SmoothCornerShape)
            assertTrue(scheme.menu is SmoothCornerShape)
            assertTrue(scheme.field is SmoothCornerShape)
            assertTrue(scheme.albumCover is SmoothCornerShape)

            // Hybrid 1B: ALL scrolling cards, rows, tiles, thumbnails & micro-badges stay on native RoundedCornerShape.
            assertTrue(scheme.large is RoundedCornerShape)
            assertTrue(scheme.medium is RoundedCornerShape)
            assertTrue(scheme.small is RoundedCornerShape)
            assertTrue(scheme.extraSmall is RoundedCornerShape)
            assertTrue(scheme.card is RoundedCornerShape)
            assertTrue(scheme.innerArtwork is RoundedCornerShape)
            assertTrue(scheme.row is RoundedCornerShape)
            assertTrue(scheme.rowThumbnail is RoundedCornerShape)
            assertTrue(scheme.glassRow is RoundedCornerShape)
            assertTrue(scheme.glassTile is RoundedCornerShape)
            assertTrue(scheme.homeSmallCard is RoundedCornerShape)
            assertEquals(CircleShape, scheme.pill)
        }

        assertTrue(VibraShapes.adaptive(22.dp) is RoundedCornerShape)
        assertTrue(VibraShapes.adaptive(16.dp) is RoundedCornerShape)
        assertTrue(VibraShapes.adaptive(11.dp) is RoundedCornerShape)
        assertTrue(VibraShapes.adaptive(8.dp) is RoundedCornerShape)
        assertTrue(VibraShapes.concentricSmooth(22.dp, 8.dp) is SmoothCornerShape)
        assertTrue(VibraShapes.concentricNative(22.dp, 8.dp) is RoundedCornerShape)
    }
}
