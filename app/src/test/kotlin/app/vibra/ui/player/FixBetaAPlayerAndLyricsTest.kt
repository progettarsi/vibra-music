/*
 * Vibra (2026) — deterministic JVM unit tests for Fix Beta A (Player, Queue, Lyrics, Edge Blur).
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.computeSingleBandGraduatedPlan
import app.vibra.ui.components.graduatedEdgeAlphaEnvelope
import app.vibra.ui.motion.LyricsMinimumDurationScale
import app.vibra.ui.motion.compensateDurationMillis
import app.vibra.ui.motion.compensateSpringStiffness
import app.vibra.ui.motion.effectiveLyricsDurationScale
import app.vibra.ui.theme.WindowCornerPixels
import moe.rukamori.archivetune.lyrics.LyricsEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FixBetaAPlayerAndLyricsTest {
    @Test
    fun `favourite button guarantees WCAG AA 4_5 contrast across extreme accents and backdrops`() {
        val extremeAccents =
            listOf(
                "pure_white" to Color(0xFFFFFFFF),
                "pastel_pink" to Color(0xFFFFD6E5),
                "neon_yellow" to Color(0xFFFFFF00),
                "light_cyan" to Color(0xFF7DF9FF),
                "saturated_red" to Color(0xFFD91E36),
                "deep_crimson" to Color(0xFF6B0F1A),
                "deep_cobalt" to Color(0xFF1428A0),
                "pure_black" to Color(0xFF000000),
                "mid_grey" to Color(0xFF777777),
            )
        val extremeBackdrops =
            listOf(
                "noir_black" to Color(0xFF0F0F11),
                "deep_navy" to Color(0xFF131B2E),
                "mid_grey_bg" to Color(0xFF7A7A7A),
                "bright_red_bg" to Color(0xFFE63946),
                "bright_yellow_bg" to Color(0xFFFFEE58),
                "pure_white_bg" to Color(0xFFFFFFFF),
            )

        for ((accentName, accentColor) in extremeAccents) {
            for ((bgName, bgColor) in extremeBackdrops) {
                for (liked in listOf(false, true)) {
                    val resolved =
                        resolveFavouriteButtonColors(
                            accentColor = accentColor,
                            backdropColor = bgColor,
                            liked = liked,
                        )
                    val ratio = wcagContrastRatio(resolved.iconTint, resolved.effectiveBackground)
                    assertTrue(
                        "WCAG contrast < 4.5 for accent=$accentName backdrop=$bgName liked=$liked: ratio=$ratio",
                        ratio >= FAVOURITE_MIN_ICON_CONTRAST,
                    )
                }
            }
        }
    }

    @Test
    fun `player closing interpolates all 4 corners monotonically and keeps full-bleed backdrop covering target width`() {
        val viewport = Rect(0f, 0f, 1080f, 2400f)
        val pill = Rect(224f, 2137f, 856f, 2284f)
        val slot = Rect(0f, 0f, 1080f, 1080f)
        val cookie = Rect(240f, 2153f, 355f, 2268f)
        val screenCorners =
            PlayerTransitionMath.resolvePlayerScreenCorners(
                raw = WindowCornerPixels(topLeft = 104f, topRight = 104f, bottomRight = 104f, bottomLeft = 104f),
                fallbackRadiusPx = 102f,
            )
        val pillCornerPx = 73.5f

        var prevTL = Float.MAX_VALUE
        var prevTR = Float.MAX_VALUE
        var prevBR = Float.MAX_VALUE
        var prevBL = Float.MAX_VALUE

        for (step in 100 downTo 0) {
            val p = step / 100f
            val container = playerContainerRect(pill, viewport, p)
            val corners =
                PlayerTransitionMath.containerCornerRadiiPx(
                    screenCorners = screenCorners,
                    pillCornerPx = pillCornerPx,
                    containerWidthPx = container.width,
                    containerHeightPx = container.height,
                    progress = p,
                )
            // All 4 corners stay strictly positive (never sharp 90°) and monotonic from screen -> pill.
            assertTrue("topLeft monotonic at p=$p", corners.topLeft <= prevTL + 0.01f && corners.topLeft > 0f)
            assertTrue("topRight monotonic at p=$p", corners.topRight <= prevTR + 0.01f && corners.topRight > 0f)
            assertTrue("bottomRight monotonic at p=$p", corners.bottomRight <= prevBR + 0.01f && corners.bottomRight > 0f)
            assertTrue("bottomLeft monotonic at p=$p", corners.bottomLeft <= prevBL + 0.01f && corners.bottomLeft > 0f)
            assertEquals("Top and bottom corners stay balanced", corners.topLeft, corners.bottomLeft, 0.01f)
            assertEquals("Left and right corners stay balanced", corners.topRight, corners.bottomRight, 0.01f)
            prevTL = corners.topLeft
            prevTR = corners.topRight
            prevBR = corners.bottomRight
            prevBL = corners.bottomLeft

            // Full-bleed cover field never narrows below the target crop width (zero right-side cutoff).
            val pose = artworkFlightPose(slot, cookie, viewport, container, p)
            assertTrue("field.width >= crop.width at p=$p", pose.field.width + 0.01f >= pose.crop.width)
            assertTrue("field.right >= crop.right at p=$p", pose.field.right + 0.01f >= pose.crop.right)
            assertTrue("field.left <= crop.left at p=$p", pose.field.left <= pose.crop.left + 0.01f)
        }

        // Rotation stays strictly 0 during the rectangular early fold (tail <= FLIGHT_POLYGON_MORPH_START),
        // preventing rotated rectangle corners from extending outside [0..width].
        assertEquals(0f, PlayerTransitionMath.effectiveFlightAngle(14f, tail = 0.0f), 0.0001f)
        assertEquals(0f, PlayerTransitionMath.effectiveFlightAngle(14f, tail = 0.25f), 0.0001f)
        assertEquals(0f, PlayerTransitionMath.effectiveFlightAngle(14f, tail = PlayerTransitionMath.FLIGHT_POLYGON_MORPH_START), 0.0001f)
        assertEquals(14f, PlayerTransitionMath.effectiveFlightAngle(14f, tail = 1.0f), 0.0001f)

        // Seamless 0 px corner handoff at FLIGHT_POLYGON_MORPH_START into RoundedUnitSquare.
        val (rx, ry) =
            PlayerTransitionMath.flightRoundedCornerRadiiPx(
                tail = PlayerTransitionMath.FLIGHT_POLYGON_MORPH_START,
                boundsWidth = 700f,
                boundsHeight = 900f,
                startCornerPx = 90f,
            )
        assertEquals(700f * PlayerTransitionMath.FLIGHT_SQUIRCLE_CORNER_RATIO, rx, 0.05f)
        assertEquals(900f * PlayerTransitionMath.FLIGHT_SQUIRCLE_CORNER_RATIO, ry, 0.05f)
    }

    @Test
    fun `live lyrics preview shows 3 dots on intro, mid-song instrumental gap, and outro`() {
        val entries =
            listOf(
                LyricsEntry(time = 6_000L, text = "Opening verse", durationMs = 3_000L),
                // 5_000 ms instrumental gap from 9_000 ms to 14_000 ms (no explicit instrumental row inserted)
                LyricsEntry(time = 14_000L, text = "Final chorus", durationMs = 4_000L),
            )
        val songDurationMs = 30_000L // 12_000 ms outro after 18_000 ms

        // Intro (before first verse)
        assertEquals(LiveLyricsPreviewContent.Instrumental, liveLyricsPreviewContentAt(entries, 0L, songDurationMs))
        assertEquals(LiveLyricsPreviewContent.Instrumental, liveLyricsPreviewContentAt(entries, 5_999L, songDurationMs))

        // First verse
        assertEquals(LiveLyricsPreviewContent.Line("Opening verse"), liveLyricsPreviewContentAt(entries, 6_000L, songDurationMs))
        assertEquals(LiveLyricsPreviewContent.Line("Opening verse"), liveLyricsPreviewContentAt(entries, 8_999L, songDurationMs))

        // Mid-song instrumental break (>= 4s gap)
        assertEquals(LiveLyricsPreviewContent.Instrumental, liveLyricsPreviewContentAt(entries, 9_000L, songDurationMs))
        assertEquals(LiveLyricsPreviewContent.Instrumental, liveLyricsPreviewContentAt(entries, 13_999L, songDurationMs))

        // Final chorus
        assertEquals(LiveLyricsPreviewContent.Line("Final chorus"), liveLyricsPreviewContentAt(entries, 14_000L, songDurationMs))
        assertEquals(LiveLyricsPreviewContent.Line("Final chorus"), liveLyricsPreviewContentAt(entries, 17_999L, songDurationMs))

        // Outro (after final chorus with >= 4s remaining)
        assertEquals(LiveLyricsPreviewContent.Instrumental, liveLyricsPreviewContentAt(entries, 18_000L, songDurationMs))
        assertEquals(LiveLyricsPreviewContent.Instrumental, liveLyricsPreviewContentAt(entries, 29_000L, songDurationMs))
    }

    @Test
    fun `lyrics animation 0_5x duration scale floor compensates smoothly and disables at 0x or reducedMotion`() {
        // At 0.5x system scale: clamped up to LyricsMinimumDurationScale (0.85x)
        assertEquals(LyricsMinimumDurationScale, effectiveLyricsDurationScale(0.5f, reducedMotion = false), 0.0001f)
        val compensatedMs = compensateDurationMillis(baseDurationMs = 300, systemScale = 0.5f, reducedMotion = false)
        // Effective wall-clock duration = compensatedMs * 0.5 ~= 300 * 0.85 = 255 ms
        assertEquals(255f, compensatedMs * 0.5f, 1.5f)
        val compensatedStiffness = compensateSpringStiffness(stiffness = 400f, systemScale = 0.5f)
        assertTrue("Stiffness lowers at 0.5x so spring stays fluid", compensatedStiffness < 400f)
        val expectedRatio = 0.5f / LyricsMinimumDurationScale
        assertEquals(400f * expectedRatio * expectedRatio, compensatedStiffness, 0.01f)

        // At 1.0x normal scale: untouched
        assertEquals(1.0f, effectiveLyricsDurationScale(1.0f, reducedMotion = false), 0.0001f)
        assertEquals(300, compensateDurationMillis(300, systemScale = 1.0f, reducedMotion = false))
        assertEquals(400f, compensateSpringStiffness(400f, systemScale = 1.0f), 0.001f)

        // At 0.0x or reducedMotion == true: immediate snap (0f / 0 ms)
        assertEquals(0f, effectiveLyricsDurationScale(0f, reducedMotion = false), 0.0001f)
        assertEquals(0f, effectiveLyricsDurationScale(0.5f, reducedMotion = true), 0.0001f)
        assertEquals(0, compensateDurationMillis(300, systemScale = 0f, reducedMotion = false))
        assertEquals(0, compensateDurationMillis(300, systemScale = 0.5f, reducedMotion = true))
    }

    @Test
    fun `queue list stays invisible during initial translation and vanishes first when closing`() {
        // Opening: strictly 0f during cover/title flight (0..0.78f) and 1f at end (1.0f)
        for (p in listOf(0f, 0.20f, 0.50f, 0.72f, 0.78f)) {
            assertEquals(0f, QueueTransitionMath.listContentAlpha(p, isClosing = false), 0.0001f)
            assertEquals(0f, QueueTransitionMath.rowAlpha(p, isClosing = false, rank = 0), 0.0001f)
            assertEquals(0f, QueueTransitionMath.rowAlpha(p, isClosing = false, rank = 3), 0.0001f)
        }
        assertTrue(QueueTransitionMath.listContentAlpha(0.90f, isClosing = false) in 0.1f..0.95f)
        assertEquals(1f, QueueTransitionMath.listContentAlpha(1.0f, isClosing = false), 0.0001f)
        assertEquals(1f, QueueTransitionMath.rowAlpha(1.0f, isClosing = false, rank = 5), 0.0001f)

        // Zero visual doubling: flying player title is already 0f before queue list starts fading in
        for (i in 0..100) {
            val p = i / 100f
            val overlap = QueueTransitionMath.flyingPlayerTitleAlpha(p) * QueueTransitionMath.listContentAlpha(p, isClosing = false)
            assertEquals("No title/queue overlap at p=$p", 0f, overlap, 0.0001f)
        }

        // Closing: list finishes disappearing completely by 0.72f before cover/title return to center
        assertEquals(1f, QueueTransitionMath.listContentAlpha(1.0f, isClosing = true), 0.0001f)
        assertTrue(QueueTransitionMath.listContentAlpha(0.86f, isClosing = true) in 0.1f..0.9f)
        assertEquals(0f, QueueTransitionMath.listContentAlpha(0.72f, isClosing = true), 0.0001f)
        assertEquals(0f, QueueTransitionMath.listContentAlpha(0.50f, isClosing = true), 0.0001f)
    }

    @Test
    fun `single-band graduated edge blur dissolves strictly to zero before geometric bounds`() {
        for (edge in listOf(EdgePosition.Top, EdgePosition.Bottom)) {
            val plan = computeSingleBandGraduatedPlan(edge = edge, edgeHeightPx = 444, maxRadiusPx = 45f)
            assertEquals(1, plan.size)
            val band = plan.single()
            assertEquals(0, band.drawStartPx)
            assertEquals(444, band.drawEndPx)
            // Inner zero-alpha buffer (u <= 0.05) and outer zero-alpha buffer (u >= 0.93)
            assertEquals(0f, graduatedEdgeAlphaEnvelope(0.00f, band.fadeInStartU, band.fadeInEndU, fadeOuterEdge = true), 0.0001f)
            assertEquals(0f, graduatedEdgeAlphaEnvelope(0.04f, band.fadeInStartU, band.fadeInEndU, fadeOuterEdge = true), 0.0001f)
            assertTrue(graduatedEdgeAlphaEnvelope(0.50f, band.fadeInStartU, band.fadeInEndU, fadeOuterEdge = true) > 0.95f)
            assertEquals(0f, graduatedEdgeAlphaEnvelope(0.94f, band.fadeInStartU, band.fadeInEndU, fadeOuterEdge = true), 0.0001f)
            assertEquals(0f, graduatedEdgeAlphaEnvelope(1.00f, band.fadeInStartU, band.fadeInEndU, fadeOuterEdge = true), 0.0001f)
        }
    }
}
