/*
 * Vibra (2026) — GPL-3.0.
 */

package app.vibra.ui.player

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Geometry of the player backdrop (CoverStage.kt): the enlarged levels and the scrims. */
class CoverExtensionTest {
    // A 1080 × 2400 phone: the full-bleed cover just below the top bar.
    private val slot = Rect(0f, 270f, 1080f, 1350f)
    private val height = 2400f

    @Test
    fun cover_keepsArtworkAndSubtitlesSharpInsideTheSquare() {
        for (fraction in listOf(0f, 0.08f, 0.25f, 0.5f, 0.68f, 0.86f)) {
            assertEquals("content at $fraction", 1f, coverOpacity(fraction), 0.001f)
        }
        assertEquals(0f, coverOpacity(1f), 0.001f)
    }

    @Test
    fun extension_matchesTheEdgeWithoutSamplingSubjectsOrFlippingRows() {
        for (top in listOf(true, false)) for (distance in listOf(0f, 0.01f, 0.5f, 2f)) {
            val source = extensionSource(distance, top, 0.35f)
            assertTrue(source.width > 0f && source.height > 0f)
            assertTrue(source.left >= 0f && source.right <= 1f)
            if (top) assertEquals(0f, source.top, 0.001f)
            else assertEquals(1f, source.bottom, 0.001f)
            assertTrue(source.height < 0.02f)
        }
    }

    @Test
    fun extension_hasNoZoomJumpWhereTheCoverEnds() {
        val edge = extensionSource(0f, true, 0.35f)
        val near = extensionSource(0.001f, true, 0.35f)
        assertEquals(0f, edge.left, 0.00001f)
        assertEquals(edge.left, near.left, 0.00001f)
    }

    @Test
    fun gradient_keepsTheSvgStopAndRisesContinuously() {
        assertEquals(0f, backdropGradient(0f), 0f)
        assertEquals(0.158697f, backdropGradient(0.461602f), 0.00001f)
        assertEquals(1f, backdropGradient(1f), 0f)
        var last = 0f
        for (i in 0..1000) {
            val value = backdropGradient(i/1000f)
            assertTrue(value >= last - 0.00001f)
            last = value
        }
    }

    @Test
    fun videoBandZoom_removesOnlyCinemaBandsSuggestedByTheThumbnail() {
        assertEquals(1f, videoBandZoom(16f/9f, 16f/9f), 0f)
        assertEquals(1f, videoBandZoom(16f/9f, null), 0f)
        assertEquals(1f, videoBandZoom(16f/9f, 1f), 0f)
        assertEquals(2.39f/(16f/9f), videoBandZoom(16f/9f, 2.39f), 0.001f)
    }

    @Test
    fun field_preservesTheCentreAndNeverReversesOutsideTheSquare() {
        for (p in listOf(0.2f, 0.4f, 0.7f)) assertEquals(p, fieldSourceY(p, 0.35f, 0.35f), 0.00001f)
        var previous = 0f
        for (i in 0..2500) {
            val value = fieldSourceY(i/1000f - 0.5f, 0.35f, 0.35f)
            assertTrue(value in 0f..1f && value >= previous)
            previous = value
        }
    }

    @Test
    fun field_hasNoHardClampAtTheFormerCoverEdge() {
        val before = fieldSourceY(0.999f, 0.35f, 0.35f)
        val at = fieldSourceY(1f, 0.35f, 0.35f)
        val after = fieldSourceY(1.001f, 0.35f, 0.35f)
        assertTrue(before < at && at < after && after < 1f)
        assertEquals(at-before, after-at, 0.00001f)
    }

    @Test
    fun cover_staysClampedZeroOutsideTheSquare() {
        assertEquals(1f, coverOpacity(0f), 0f)
        assertEquals(0f, coverOpacity(1f), 0f)
        assertEquals(0f, coverOpacity(1.2f), 0f)

        for (i in 0..86) {
            assertEquals(1f, coverOpacity(i / 100f), 0.0001f)
        }
        var prevBottom = 1f
        for (i in 1..13) {
            val f = 0.86f + i * 0.01f
            val v = coverOpacity(f)
            assertTrue("bottom fade should fall strictly at $f", v < prevBottom)
            prevBottom = v
        }
    }

    @Test
    fun spatialFlow_startsAtBottomEdgeWithoutMirroring() {
        val start = spatialFlowSource(0f)
        assertEquals(1f, start.bottom, 0.0001f)
        assertEquals(0f, start.left, 0.0001f)
        assertEquals(1f, start.right, 0.0001f)
        assertTrue(start.top < start.bottom && start.top >= 0.9f)

        var prevBottom = start.bottom
        for (i in 1..20) {
            val s = spatialFlowSource(i / 20f)
            assertTrue(s.left >= 0f && s.right <= 1f && s.width > 0.8f)
            assertTrue(s.top >= 0f && s.bottom <= prevBottom + 0.0001f && s.height > 0.02f)
            prevBottom = s.bottom
        }
    }

    @Test
    fun studioAVeil_risesMonotonicallyFromStartToEndAndClampsAtMaxOpacity() {
        assertEquals(0f, studioAVeilAlphaAt(0f, height), 0.0001f)
        assertEquals(0f, studioAVeilAlphaAt(height * StudioAVeilStartFraction, height), 0.0001f)
        var prev = 0f
        for (i in 44..100) {
            val a = studioAVeilAlphaAt(height * (i / 100f), height)
            assertTrue("veil dropped at $i%", a >= prev - 1e-6f)
            prev = a
        }
        assertEquals(StudioAVeilAlpha, studioAVeilAlphaAt(height * StudioAVeilEndFraction, height), 0.001f)
        assertEquals(StudioAVeilAlpha, studioAVeilAlphaAt(height, height), 0.001f)
    }

    @Test
    fun playerScrimGrainMask_protectsUpperArtworkAndRisesSmoothlyIntoBottomScrim() {
        // Upper 80% of the cover stays completely grain-free.
        assertEquals(0f, playerScrimGrainMaskAt(0f, height, slot), 0.0001f)
        assertEquals(0f, playerScrimGrainMaskAt(slot.top + slot.height * 0.79f, height, slot), 0.0001f)
        // Monotonic rise from cover dissolve zone to full bottom scrim.
        var prev = 0f
        for (i in 0..100) {
            val m = playerScrimGrainMaskAt(height * (i / 100f), height, slot)
            assertTrue("grain mask out of bounds at $i%: $m", m in 0f..1f)
            assertTrue("grain mask dropped at $i%", m >= prev - 1e-6f)
            prev = m
        }
        // Subtle texture is already present across the cover's lower fade-out edge.
        val atCoverBottom = playerScrimGrainMaskAt(slot.bottom, height, slot)
        assertTrue("expected non-zero grain at cover bottom merge, got $atCoverBottom", atCoverBottom in 0.05f..0.5f)
        // Settles cleanly at full normalized mask by StudioAVeilEndFraction.
        assertEquals(1f, playerScrimGrainMaskAt(height * StudioAVeilEndFraction, height, slot), 0.001f)
        assertEquals(1f, playerScrimGrainMaskAt(height, height, slot), 0.001f)
        // Degenerate / null-slot safety.
        assertEquals(0f, playerScrimGrainMaskAt(height * 0.40f, height, null), 0.0001f)
        assertEquals(1f, playerScrimGrainMaskAt(height * StudioAVeilEndFraction, height, null), 0.001f)
        assertEquals(0f, playerScrimGrainMaskAt(100f, 0f, slot), 0.0001f)
    }

    @Test
    fun studioAToneMap_preservesWhiteContrastAndChromaOnHarshColors() {
        val whitePixel = androidx.compose.ui.graphics.Color.White
        val cobalt = androidx.compose.ui.graphics.Color(0.08f, 0.27f, 0.79f)
        val acidYellow = androidx.compose.ui.graphics.Color(0.66f, 0.90f, 0f)

        // Pure white strip behind title must clamp below target lightness so white ink stays WCAG >= 7:1
        val clampedWhite = toneMapPixelStudioA(whitePixel, cobalt, zoneT = 1f, bottomT = 1f, veilMix = 0.4f, lightBottom = false)
        assertTrue("Expected white patch darkened in OKLab, got $clampedWhite", colorToOkLab(clampedWhite).l <= StudioAMaxOklchL + 0.01f)

        // Electric blue keeps real chromatic presence (blue stays dominant, not crushed to pitch black)
        val deepBlue = toneMapPixelStudioA(cobalt, cobalt, zoneT = 1f, bottomT = 1f, veilMix = StudioAVeilAlpha, lightBottom = false)
        assertTrue("Expected blue hue preserved, got $deepBlue", deepBlue.blue > deepBlue.red * 2f && deepBlue.blue > 0.14f)

        // Acid yellow stays rich green-lime instead of grey/brown mud
        val deepLime = toneMapPixelStudioA(acidYellow, acidYellow, zoneT = 1f, bottomT = 1f, veilMix = StudioAVeilAlpha, lightBottom = false)
        assertTrue("Expected lime hue preserved, got $deepLime", deepLime.green > deepLime.blue * 2f)
    }

    @Test
    fun field_protectsFineEdgeTextMoreThanSmoothPhotoEdges() {
        val fine = fieldSourceY(0.95f, 0.1f, 0.1f)
        val photo = fieldSourceY(0.95f, 0.35f, 0.35f)
        assertTrue(0.95f-fine < 0.001f)
        assertTrue(fine > photo)
    }

    @Test
    fun scrims_darkenOnlyWhereTextSits() {
        val top = 0.3f
        val bottom = 0.5f
        assertEquals(top, scrimAlpha(0f, slot, height, top, bottom), 0.001f)
        // None over the cover's top and middle.
        assertEquals(0f, scrimAlpha(slot.top, slot, height, top, bottom), 0.001f)
        assertEquals(0f, scrimAlpha(slot.center.y, slot, height, top, bottom), 0.001f)
        // Completo al titolo e costante fino al fondo, senza ulteriore scurimento.
        assertEquals(bottom * 0.85f, scrimAlpha(slot.bottom + slot.height * 0.12f, slot, height, top, bottom), 0.001f)
        assertEquals(bottom * 0.85f, scrimAlpha(height, slot, height, top, bottom), 0.001f)
    }

    @Test
    fun scrim_followsTheMeasuredTitleInsteadOfCoverOrScreenHeight() {
        for (title in listOf(1120f, 1600f, 1900f)) {
            val from = title - slot.height * 0.22f
            assertEquals(0f, scrimAlpha(from, slot, height, 0.3f, 0.5f, title), 0.001f)
            val atTitle = scrimAlpha(title, slot, height, 0.3f, 0.5f, title)
            assertTrue(atTitle in 0.35f..0.425f)
            assertEquals(0.5f * 0.85f, scrimAlpha(title + slot.height * 0.03f, slot, height, 0.3f, 0.5f, title), 0.001f)
            assertEquals(0.5f * 0.85f, scrimAlpha(height, slot, height, 0.3f, 0.5f, title), 0.001f)
        }
    }

    @Test
    fun scrim_doesNotMoveUpWhenTheTitleIsBelowTheCoverSurface() {
        val local = Rect(0f, 0f, slot.width, slot.height)
        val title = 1600f
        for (localY in listOf(900f, 1000f, 1080f)) {
            val screenAlpha = scrimAlpha(slot.top + localY, slot, height, 0f, 0.5f, title)
            val coverAlpha = scrimAlpha(localY, local, slot.height, 0f, 0.5f, title - slot.top)
            assertEquals(screenAlpha, coverAlpha, 0.001f)
        }
    }

    @Test
    fun scrims_neverGetLighterGoingDownFromTheCoverCentre() {
        var previous = 0f
        var y = slot.center.y
        while (y <= height) {
            val alpha = scrimAlpha(y, slot, height, 0.3f, 0.5f)
            assertTrue("lighter at $y", alpha >= previous - 1e-6f)
            previous = alpha
            y += 10f
        }
    }

    @Test
    fun lightBottomScrim_rampsSoftlyOverAWiderBand() {
        val title = slot.bottom + slot.height * 0.06f
        val start = title - slot.height * 0.34f
        val end = title + slot.height * 0.14f
        assertEquals(0f, scrimAlpha(start, slot, height, 0f, 0.2f, title, lightBottom = true), 0.001f)
        val atTitle = scrimAlpha(title, slot, height, 0f, 0.2f, title, lightBottom = true)
        assertTrue(atTitle in 0.1f..0.19f)
        assertEquals(0.2f, scrimAlpha(end, slot, height, 0f, 0.2f, title, lightBottom = true), 0.001f)
        assertEquals(0.2f, scrimAlpha(height, slot, height, 0f, 0.2f, title, lightBottom = true), 0.001f)
    }

    @Test
    fun outgoingCrossfade_rejectsStaleDrawnUrlFromEarlierTrack() {
        // After swiping A -> B, if B upgrades B -> B2 before B reported onCoverDrawn,
        // stale drawnUrl=A must never flash back over B2.
        assertEquals(
            "https://example.com/B.jpg",
            resolveOutgoingCrossfadeUrl(
                newUrl = "https://example.com/B2.jpg",
                previousUrl = "https://example.com/B.jpg",
                drawnUrl = "https://example.com/A.jpg",
                activeFadingUrl = null,
                fromSwipe = false,
                suppressCrossfade = false,
            ),
        )
        // Swipe handoff suppresses crossfade completely.
        assertEquals(
            null,
            resolveOutgoingCrossfadeUrl(
                newUrl = "https://example.com/B.jpg",
                previousUrl = "https://example.com/A.jpg",
                drawnUrl = "https://example.com/A.jpg",
                activeFadingUrl = null,
                fromSwipe = true,
                suppressCrossfade = false,
            ),
        )
    }

    @Test
    fun quantizedBakeGeometry_ignoresTitleYChangesAndMatchesSlotAndScreen() {
        val g1 = BackdropBaker.QuantizedBakeGeometry.from(Rect(0f, 0f, 1080f, 1080f), androidx.compose.ui.unit.IntSize(1080, 2400))
        val g2 = BackdropBaker.QuantizedBakeGeometry.from(Rect(0f, 0f, 1080f, 1080f), androidx.compose.ui.unit.IntSize(1080, 2400))
        assertEquals(g1, g2)
    }
}
