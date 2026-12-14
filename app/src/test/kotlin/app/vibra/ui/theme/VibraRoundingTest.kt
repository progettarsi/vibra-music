/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class VibraRoundingTest {
    @Test fun medianUsesAllFourCornersAndConvertsPixelsToDp() {
        assertEquals(35.dp, resolveVibraRadii(RoundingMode.AUTOMATIC, listOf(60, 64, 76, 100), 2f).base)
        assertEquals(38.dp, resolveVibraRadii(RoundingMode.AUTOMATIC, listOf(null, 76, null, null), 2f).base)
    }

    @Test fun squareAndUnavailableAreDifferentInputs() {
        assertEquals(24.dp, resolveVibraRadii(RoundingMode.AUTOMATIC, listOf(0, 0, 0, 0), 3f).base)
        assertEquals(32.dp, resolveVibraRadii(RoundingMode.AUTOMATIC, listOf(null, null, null, null), 3f).base)
        assertEquals(32.dp, resolveVibraRadii(RoundingMode.AUTOMATIC, emptyList(), 3f).base)
    }

    @Test fun boundsClassicAndInvalidInputsAreSafe() {
        assertEquals(24.dp, resolveVibraRadii(RoundingMode.AUTOMATIC, listOf(12), 3f).base)
        assertEquals(40.dp, resolveVibraRadii(RoundingMode.AUTOMATIC, listOf(900), 3f).base)
        assertEquals(32.dp, resolveVibraRadii(RoundingMode.CLASSIC, listOf(900), 3f).base)
        for (density in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(32.dp, resolveVibraRadii(RoundingMode.AUTOMATIC, listOf(100), density).base)
        }
        assertEquals(32.dp, resolveVibraRadii(RoundingMode.AUTOMATIC, listOf(-1), 1f).base)
    }

    @Test fun rolesAndConcentricInsetsRemainCorrectThroughoutTheRange() {
        for (base in 24..40) {
            val radii = VibraRadii(base.dp)
            assertEquals(base * 0.75f, radii.row.value, 0.001f)
            assertEquals(base * 0.625f, radii.field.value, 0.001f)
            assertEquals(base * 0.875f, radii.albumCover.value, 0.001f)
            assertEquals(radii.card, radii.innerArtwork + 8.dp)
            assertEquals(radii.row, radii.rowThumbnail + 8.dp)
            assertEquals(radii.base.coerceAtMost(38.dp), radii.sheet)
            assertEquals(0.dp, radii.inset(4.dp, 8.dp))
        }
        assertEquals(16.dp, VibraRadii().rowThumbnail)
        assertEquals(32.dp, VibraRadii().sheet)
        assertEquals(38.dp, VibraRadii(40.dp).sheet)
        assertEquals(12.dp, VibraRadii().homeSmallCard)
        assertEquals(9.dp, VibraRadii(24.dp).homeSmallCard)
        assertEquals(15.dp, VibraRadii(40.dp).homeSmallCard)
        assertEquals(12.dp, VibraRadii().concentricInner(22.dp, 10.dp))
        assertEquals(6.dp, VibraRadii().concentricInner(10.dp, 12.dp, minRadius = 6.dp))
        assertEquals(8.dp, VibraRadii().concentricInner(14.dp, 10.dp, minRadius = 8.dp))
    }

    @Test fun continuousCornerGeometryMaintainsG2BoundsAndNeverOverlapsEdges() {
        val geom =
            ContinuousCornerGeometry.compute(
                width = 200f,
                height = 120f,
                topLeft = 24f,
                topRight = 24f,
                bottomRight = 24f,
                bottomLeft = 24f,
            )
        assertFalse(geom.isPureRectangle)
        assertFalse(geom.isPureRoundedRect)
        for (c in listOf(geom.topLeft, geom.topRight, geom.bottomRight, geom.bottomLeft)) {
            assertEquals(24f, c.radius, 0.001f)
            assertEquals(ContinuousCornerGeometry.DefaultSmoothing, c.effectiveSmoothing, 0.001f)
            assertTrue("p > x1 > x2 > arcStartU", c.p > c.x1 && c.x1 > c.x2 && c.x2 > c.arcStartU)
            assertTrue("arcStartV > 0", c.arcStartV > 0f)
        }
        assertTrue(geom.topLeft.p + geom.topRight.p <= geom.width + 0.001f)
        assertTrue(geom.bottomLeft.p + geom.bottomRight.p <= geom.width + 0.001f)
        assertTrue(geom.topLeft.p + geom.bottomLeft.p <= geom.height + 0.001f)
        assertTrue(geom.topRight.p + geom.bottomRight.p <= geom.height + 0.001f)
    }

    @Test fun continuousCornerCollapsesToPureArcForStadiumsAndRectForZero() {
        val pill =
            ContinuousCornerGeometry.compute(
                width = 200f,
                height = 60f,
                topLeft = 30f,
                topRight = 30f,
                bottomRight = 30f,
                bottomLeft = 30f,
            )
        assertTrue("Full pill should take pure circular arc fast-path", pill.isPureRoundedRect)
        assertEquals(0f, pill.topLeft.effectiveSmoothing, 0.001f)

        val rect = ContinuousCornerGeometry.compute(100f, 100f, 0f, 0f, 0f, 0f)
        assertTrue("Zero radii should take pure rectangle fast-path", rect.isPureRectangle)
    }

    @Test fun continuousCornerAsymmetricSheetNeverOverlapsTopEdge() {
        val sheet =
            ContinuousCornerGeometry.compute(
                width = 80f,
                height = 120f,
                topLeft = 32f,
                topRight = 32f,
                bottomRight = 0f,
                bottomLeft = 0f,
            )
        assertTrue(sheet.topLeft.p + sheet.topRight.p <= sheet.width + 0.001f)
        assertTrue(sheet.bottomLeft.isSharp && sheet.bottomRight.isSharp)
        assertTrue(sheet.topLeft.effectiveSmoothing < ContinuousCornerGeometry.DefaultSmoothing)
    }

    @Test fun extractCornerRadiiSupportsContinuousAndMirrorsRtl() {
        val shape = ContinuousRoundedCornerShape(topStart = 20.dp, topEnd = 10.dp, bottomEnd = 6.dp, bottomStart = 2.dp)
        val ltr = extractCornerRadiiPx(shape, Size(200f, 200f), LayoutDirection.Ltr, Density(1f))!!
        assertEquals(20f, ltr.topLeft, 0.001f)
        assertEquals(10f, ltr.topRight, 0.001f)
        assertEquals(6f, ltr.bottomRight, 0.001f)
        assertEquals(2f, ltr.bottomLeft, 0.001f)

        val rtl = extractCornerRadiiPx(shape, Size(200f, 200f), LayoutDirection.Rtl, Density(1f))!!
        assertEquals(10f, rtl.topLeft, 0.001f)
        assertEquals(20f, rtl.topRight, 0.001f)
        assertEquals(2f, rtl.bottomRight, 0.001f)
        assertEquals(6f, rtl.bottomLeft, 0.001f)
    }

    @Test fun insetRoundedShapePreservesContinuousFamily() {
        val outer = VibraRadii(32.dp).albumCoverShape
        val child = insetRoundedShape(outer, 7.dp)
        assertTrue(child is ContinuousRoundedCornerShape)
        val radii = extractCornerRadiiPx(child, Size(100f, 100f), LayoutDirection.Ltr, Density(1f))!!
        assertEquals(21f, radii.topLeft, 0.001f)
    }

    @Test fun hybrid1BUsesHardwareRoundedShapesForScrollingAndSmoothForFixedHeroSurfaces() {
        for (base in listOf(24.dp, 32.dp, 40.dp)) {
            val radii = VibraRadii(base)
            // All scrolling card, row, tile, and thumbnail shapes use native hardware RoundedCornerShape.
            assertTrue(radii.glassCardShape is RoundedCornerShape)
            assertTrue(radii.glassRowShape is RoundedCornerShape)
            assertTrue(radii.glassTileShape is RoundedCornerShape)
            assertTrue(radii.glassThumbShape is RoundedCornerShape)
            assertTrue(radii.homeSmallCardShape is RoundedCornerShape)
            assertTrue(radii.cardShape is RoundedCornerShape)
            assertTrue(radii.innerArtworkShape is RoundedCornerShape)
            assertTrue(radii.rowShapes.container is RoundedCornerShape)
            assertTrue(radii.rowShapes.thumbnail is RoundedCornerShape)
            assertTrue(insetRoundedShape(radii.glassCardShape, 8.dp) is RoundedCornerShape)

            val material = radii.materialShapes()
            assertTrue(material.extraSmall is RoundedCornerShape)
            assertTrue(material.small is RoundedCornerShape)
            assertTrue(material.medium is RoundedCornerShape)
            assertTrue(material.large is RoundedCornerShape)
            assertTrue(material.extraLarge is RoundedCornerShape)

            // Fixed / hero / modal surfaces stay on cached SmoothCornerShape.
            assertTrue(radii.albumCoverShape is SmoothCornerShape)
            assertTrue(radii.sheetShape is SmoothCornerShape)
            assertTrue(radii.menuShape is SmoothCornerShape)
            assertTrue(radii.dialogShape is SmoothCornerShape)
            assertTrue(radii.fieldShape is SmoothCornerShape)
        }
    }

    @Test fun inheritedArtworkSubtractsSpacingAfterScalingAndHonoursCustomParents() {
        for (base in listOf(24, 32, 40)) {
            val outer = VibraRadii(base.dp).scaled(26.dp)
            val child = insetRoundedShape(RoundedCornerShape(outer), 12.dp)
            val outline = child.createOutline(Size(72f, 72f), LayoutDirection.Ltr, Density(1f)) as Outline.Rounded
            assertEquals(outer.value - 12f, outline.roundRect.topLeftCornerRadius.x, 0.001f)
        }
    }

    @Test fun smallChildrenNormalizeRadiiToTheirAvailableSize() {
        val outline = RoundedCornerShape(VibraRadii(40.dp).innerArtwork)
            .createOutline(Size(24f, 24f), LayoutDirection.Ltr, Density(1f)) as Outline.Rounded
        assertEquals(12f, outline.roundRect.topLeftCornerRadius.x, 0.001f)
    }

    @Test fun windowCornersKeepTheirPhysicalPositions() {
        val shape = WindowCornerRadii(10.dp, 20.dp, 30.dp, 40.dp).shape()
        // AbsoluteRoundedCornerShape keeps these slots physical in both layout directions.
        assertEquals(10f, shape.topStart.toPx(Size(200f, 200f), Density(1f)), 0f)
        assertEquals(20f, shape.topEnd.toPx(Size(200f, 200f), Density(1f)), 0f)
        assertEquals(30f, shape.bottomEnd.toPx(Size(200f, 200f), Density(1f)), 0f)
        assertEquals(40f, shape.bottomStart.toPx(Size(200f, 200f), Density(1f)), 0f)
    }

    @Test fun physicalMorphHasTheSameEndpointsForForegroundAndBackground() {
        val window = WindowCornerRadii(10.dp, 20.dp, 30.dp, 40.dp)
        val pixels = window.pixels(Density(2f))
        for (progress in listOf(0f, 0.5f, 1f)) {
            val foreground = pixels.roundRect(Rect(0f, 0f, 400f, 800f), 56f, progress)
            val background = window.shape(28.dp, progress)
            val size = Size(400f, 800f)
            val density = Density(2f)
            assertEquals(background.topStart.toPx(size, density), foreground.topLeftCornerRadius.x, 0f)
            assertEquals(background.topEnd.toPx(size, density), foreground.topRightCornerRadius.x, 0f)
            assertEquals(background.bottomEnd.toPx(size, density), foreground.bottomRightCornerRadius.x, 0f)
            assertEquals(background.bottomStart.toPx(size, density), foreground.bottomLeftCornerRadius.x, 0f)
        }
        assertEquals(5f, pixels.roundRect(Rect(0f, 0f, 10f, 20f)).bottomLeftCornerRadius.x, 0f)
    }
}
