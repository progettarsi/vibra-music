/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import app.vibra.power.PowerSaveLevel
import app.vibra.ui.theme.VibraNoir
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraBlurPolicyTest {
    @Test
    fun `real blur enabled on API 31+ when all guards are clear`() {
        assertTrue(
            VibraBlurPolicy.shouldUseRealBlur(
                sdkInt = 31,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = false,
            ),
        )
        assertTrue(
            VibraBlurPolicy.shouldUseRealBlur(
                sdkInt = 35,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = false,
            ),
        )
    }

    @Test
    fun `real blur disabled on API 30 and below`() {
        assertFalse(
            VibraBlurPolicy.shouldUseRealBlur(
                sdkInt = 30,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = false,
            ),
        )
    }

    @Test
    fun `real blur disabled when reducedMotion, lowRam, or powerSave active`() {
        assertFalse(
            VibraBlurPolicy.shouldUseRealBlur(
                sdkInt = 34,
                reducedMotion = true,
                isLowRamDevice = false,
                powerSaveActive = false,
            ),
        )
        assertFalse(
            VibraBlurPolicy.shouldUseRealBlur(
                sdkInt = 34,
                reducedMotion = false,
                isLowRamDevice = true,
                powerSaveActive = false,
            ),
        )
        assertFalse(
            VibraBlurPolicy.shouldUseRealBlur(
                sdkInt = 34,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = true,
            ),
        )
    }

    @Test
    fun `stackedBlur sums overlapping blur radii and caps at MaxStackedBlur`() {
        assertEquals(20.dp, VibraBlurTokens.stackedBlur(0.dp, VibraBlurTokens.SurfaceBlur))
        assertEquals(32.dp, VibraBlurTokens.stackedBlur(0.dp, VibraBlurTokens.DockBlur))
        assertEquals(34.dp, VibraBlurTokens.stackedBlur(VibraBlurTokens.OverlayScrimBlur, VibraBlurTokens.SurfaceBlur))
        assertEquals(35.dp, VibraBlurTokens.stackedBlur(VibraBlurTokens.EdgeFadeBlur, VibraBlurTokens.SurfaceBlur))
        assertEquals(40.dp, VibraBlurTokens.stackedBlur(VibraBlurTokens.SearchBackdropBlur, VibraBlurTokens.SurfaceBlur))
        assertEquals(VibraBlurTokens.MaxStackedBlur, VibraBlurTokens.stackedBlur(34.dp, VibraBlurTokens.SurfaceBlur))
    }

    @Test
    fun `quantizedEdgeBlur steps cleanly in 5 dp increments`() {
        assertEquals(0.dp, VibraBlurTokens.quantizedEdgeBlur(0f))
        assertEquals(5.dp, VibraBlurTokens.quantizedEdgeBlur(0.35f))
        assertEquals(10.dp, VibraBlurTokens.quantizedEdgeBlur(0.65f))
        assertEquals(15.dp, VibraBlurTokens.quantizedEdgeBlur(1f))
        assertEquals(15.dp, VibraBlurTokens.quantizedEdgeBlur(1.5f))
    }

    @Test
    fun `compositeOverlayTint and VibraBlurStackContext push preserve dark scrim depth`() {
        val base = VibraBlurStackContext()
        val scrimLayer = base.push(addedBlur = VibraBlurTokens.OverlayScrimBlur, addedTint = VibraNoir.Scrim)
        assertEquals(14.dp, scrimLayer.accumulatedBlur)
        assertEquals(VibraNoir.Scrim, scrimLayer.backdropTint)

        val modalCardLayer = scrimLayer.push(addedBlur = VibraBlurTokens.SurfaceBlur, addedTint = VibraNoir.Surface)
        assertEquals(34.dp, modalCardLayer.accumulatedBlur)
        // SrcOver alpha: 0.70 + 0.45 * (1 - 0.70) = 0.835
        assertEquals(0.835f, modalCardLayer.backdropTint.alpha, 0.01f)

        val nestedControlLayer = modalCardLayer.push(addedBlur = VibraBlurTokens.SurfaceBlur, addedTint = VibraNoir.Surface)
        assertEquals(VibraBlurTokens.MaxStackedBlur, nestedControlLayer.accumulatedBlur)
        assertTrue(nestedControlLayer.backdropTint.alpha > modalCardLayer.backdropTint.alpha)

        assertEquals(VibraNoir.Surface, compositeOverlayTint(Color.Transparent, VibraNoir.Surface))
        assertEquals(VibraNoir.Scrim, compositeOverlayTint(VibraNoir.Scrim, Color.Transparent))
    }

    @Test
    fun `resolveRenderMode enforces binary FULL vs LITE boundary and respects probeDowngraded and preferences`() {
        // API < 31 always resolves to LITE regardless of preference
        assertEquals(
            VibraRenderMode.LITE,
            VibraBlurPolicy.resolveRenderMode(
                sdkInt = 30,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = false,
                preference = VibraRenderModePreference.FULL,
            ),
        )
        // Clear guards on API 31+ resolve to FULL (including mid-range & flagship unified)
        assertEquals(
            VibraRenderMode.FULL,
            VibraBlurPolicy.resolveRenderMode(
                sdkInt = 31,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = false,
            ),
        )
        assertEquals(
            VibraRenderMode.FULL,
            VibraBlurPolicy.resolveRenderMode(
                sdkInt = 35,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = false,
            ),
        )
        // PowerSave, low-RAM, reducedMotion, or probeDowngraded drop AUTO cleanly to LITE
        assertEquals(
            VibraRenderMode.LITE,
            VibraBlurPolicy.resolveRenderMode(
                sdkInt = 35,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = true,
            ),
        )
        assertEquals(
            VibraRenderMode.LITE,
            VibraBlurPolicy.resolveRenderMode(
                sdkInt = 35,
                reducedMotion = false,
                isLowRamDevice = true,
                powerSaveActive = false,
            ),
        )
        assertEquals(
            VibraRenderMode.LITE,
            VibraBlurPolicy.resolveRenderMode(
                sdkInt = 35,
                reducedMotion = true,
                isLowRamDevice = false,
                powerSaveActive = false,
                preference = VibraRenderModePreference.FULL,
            ),
        )
        assertEquals(
            VibraRenderMode.LITE,
            VibraBlurPolicy.resolveRenderMode(
                sdkInt = 35,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = false,
                probeDowngraded = true,
            ),
        )
        // Explicit LITE preference forces LITE even on flagship hardware
        assertEquals(
            VibraRenderMode.LITE,
            VibraBlurPolicy.resolveRenderMode(
                sdkInt = 35,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = false,
                preference = VibraRenderModePreference.LITE,
            ),
        )
    }

    @Test
    fun `legacy stored tier strings and enums map safely onto binary FULL vs LITE without crashing`() {
        for (raw in listOf("FULL", "HIGH", "ULTRA", "MEDIUM", "NORMAL", "STANDARD", " high ")) {
            assertEquals("Expected FULL for legacy value '$raw'", VibraRenderModePreference.FULL, VibraRenderModePreference.fromStoredValue(raw))
        }
        for (raw in listOf("LITE", "LOW", "OFF", "MINIMAL", "MAX", "BATTERY", "POWER_SAVE", "powersave")) {
            assertEquals("Expected LITE for legacy value '$raw'", VibraRenderModePreference.LITE, VibraRenderModePreference.fromStoredValue(raw))
        }
        for (raw in listOf(null, "", "   ", "AUTO", "AUTOMATIC", "SYSTEM", "DEFAULT", "UNKNOWN_LEGACY_V99")) {
            assertEquals("Expected AUTO for value '$raw'", VibraRenderModePreference.AUTO, VibraRenderModePreference.fromStoredValue(raw))
        }

        assertEquals(VibraRenderMode.FULL, VibraBlurTier.HIGH.toRenderMode())
        assertEquals(VibraRenderMode.FULL, VibraBlurTier.LOW.toRenderMode())
        assertEquals(VibraRenderMode.LITE, VibraBlurTier.OFF.toRenderMode())
        assertEquals(VibraBlurTier.HIGH, VibraRenderMode.FULL.toLegacyBlurTier())
        assertEquals(VibraBlurTier.OFF, VibraRenderMode.LITE.toLegacyBlurTier())

        assertEquals(VibraRenderMode.FULL, PowerSaveLevel.OFF.toRenderMode())
        assertEquals(VibraRenderMode.LITE, PowerSaveLevel.NORMAL.toRenderMode())
        assertEquals(VibraRenderMode.LITE, PowerSaveLevel.MAX.toRenderMode())
    }

    @Test
    fun `legacy resolveTier collapses strictly onto HIGH (FULL) or OFF (LITE)`() {
        assertEquals(
            VibraBlurTier.OFF,
            VibraBlurPolicy.resolveTier(
                sdkInt = 30,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = false,
                mediaPerformanceClass = 33,
                socModel = "SM8650",
            ),
        )
        assertEquals(
            VibraBlurTier.OFF,
            VibraBlurPolicy.resolveTier(
                sdkInt = 35,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = true,
                mediaPerformanceClass = 34,
                socModel = "SM8750",
            ),
        )
        // All capable API 31+ devices unify onto FULL (legacy HIGH) regardless of SoC string
        for (soc in listOf("SM8450", "SM8650", "SM8750", "SM7450", "MT6878", "")) {
            assertEquals(
                "Expected unified FULL (HIGH) tier for capable device SoC $soc",
                VibraBlurTier.HIGH,
                VibraBlurPolicy.resolveTier(
                    sdkInt = 34,
                    reducedMotion = false,
                    isLowRamDevice = false,
                    powerSaveActive = false,
                    mediaPerformanceClass = 0,
                    socModel = soc,
                ),
            )
        }
        // Probe downgrade drops FULL -> LITE (legacy OFF)
        assertEquals(
            VibraBlurTier.OFF,
            VibraBlurPolicy.resolveTier(
                sdkInt = 35,
                reducedMotion = false,
                isLowRamDevice = false,
                powerSaveActive = false,
                mediaPerformanceClass = 34,
                socModel = "SM8750",
                probeDowngraded = true,
            ),
        )
    }

    @Test
    fun `evaluateFrameDurations flags sustained jank and passes smooth 120 Hz runs`() {
        val budget120Hz = 8_333_333L // 8.33 ms
        val smooth = LongArray(60) { 6_200_000L }
        assertFalse(evaluateFrameDurations(smooth, smooth.size, budget120Hz))

        // Occasional single hitch (< 25% and p90 still within budget) should not downgrade
        val occasionalHitch = LongArray(60) { idx -> if (idx < 4) 16_000_000L else 6_500_000L }
        assertFalse(evaluateFrameDurations(occasionalHitch, occasionalHitch.size, budget120Hz))

        // Sustained jank (> 25% frames above 1.5x budget) triggers downgrade
        val janky = LongArray(60) { idx -> if (idx < 20) 14_000_000L else 7_000_000L }
        assertTrue(evaluateFrameDurations(janky, janky.size, budget120Hz))

        // High p90 (> 1.8x budget) triggers downgrade even with <= 25% janky frames
        val highP90 = LongArray(60) { idx -> if (idx < 8) 17_000_000L else 7_000_000L }
        assertTrue(evaluateFrameDurations(highP90, highP90.size, budget120Hz))
    }

    @Test
    fun `computeRegionBoundsPx expands inner strip edges by bleed and clamps safely`() {
        // density = 3f, MaxStackedBlur = 44 dp -> bleedPx = 132 px
        assertEquals(0 to 2400, computeRegionBoundsPx(VibraBlurRegion.Full, hostHeightPx = 2400, density = 3f))
        assertEquals(
            0 to 732,
            computeRegionBoundsPx(VibraBlurRegion.TopStrip(200.dp), hostHeightPx = 2400, density = 3f),
        )
        assertEquals(
            (2400 - 912) to 912,
            computeRegionBoundsPx(VibraBlurRegion.BottomStrip(260.dp), hostHeightPx = 2400, density = 3f),
        )
        // Small host clamps to [0, hostHeightPx]
        assertEquals(
            0 to 400,
            computeRegionBoundsPx(VibraBlurRegion.TopStrip(200.dp), hostHeightPx = 400, density = 3f),
        )
        assertEquals(
            0 to 400,
            computeRegionBoundsPx(VibraBlurRegion.BottomStrip(260.dp), hostHeightPx = 400, density = 3f),
        )
    }

    @Test
    fun `computeGraduatedBandPlan builds seamless 2-band plan and residual sigma math`() {
        assertEquals(4f, computeResidualSigma(targetSigmaPx = 5f, preSigmaPx = 3f), 0.001f)
        assertEquals(0f, computeResidualSigma(targetSigmaPx = 2f, preSigmaPx = 3f), 0.001f)

        for (edge in listOf(EdgePosition.Top, EdgePosition.Bottom)) {
            val plan = computeGraduatedBandPlan(edge = edge, edgeHeightPx = 480, maxRadiusPx = 45f)
            assertEquals(2, plan.size)
            val band0 = plan[0]
            val band1 = plan[1]
            assertEquals(2, band0.downscale)
            assertEquals(4, band1.downscale)
            // Band 1 fades in strictly inside Band 0's opaque region (zero SrcOver seam darkening)
            assertTrue(band1.fadeInStartU >= band0.fadeInEndU)
            assertTrue(band1.fadeInEndU <= band0.uEnd)
            // Full coverage of [0, 480] with no uncovered gap and proper capture padding
            val minDraw = minOf(band0.drawStartPx, band1.drawStartPx)
            val maxDraw = maxOf(band0.drawEndPx, band1.drawEndPx)
            assertEquals(0, minDraw)
            assertEquals(480, maxDraw)
            for (b in plan) {
                assertTrue(b.captureStartPx <= b.drawStartPx)
                assertTrue(b.captureEndPx >= b.drawEndPx)
                assertTrue(b.preSigmaScaledPx >= 0.5f)
            }
            // Outer screen edge is clamped to real bounds (no off-screen #171717 bleed into extreme margins)
            if (edge == EdgePosition.Top) {
                assertEquals(0, band1.captureStartPx)
                assertTrue(band0.captureEndPx > band0.drawEndPx)
            } else {
                assertEquals(480, band1.captureEndPx)
                assertTrue(band0.captureStartPx < band0.drawStartPx)
            }
        }
        // Monotonic curve peaks at u = 1.0 (never peaks in the middle)
        assertEquals(0f, graduatedBlurCurve(0f), 0.001f)
        assertTrue(graduatedBlurCurve(0.5f) < graduatedBlurCurve(0.8f))
        assertTrue(graduatedBlurCurve(0.8f) < graduatedBlurCurve(1.0f))
        assertEquals(1f, graduatedBlurCurve(1f), 0.001f)
    }

    @Test
    fun `micro-grain token is dark-calibrated and uses 128px tile`() {
        assertEquals(128, VibraFrostGrain.TILE_SIZE)
        assertTrue(VibraBlurTokens.SurfaceGrainAlpha in 0.012f..0.022f)
    }

    @Test
    fun `vibraGroupedItemShape uses hardware RoundedCornerShape for caps and RectangleShape for Middle`() {
        assertTrue(vibraGroupedItemShape(GroupedItemPosition.Single, 22.dp) is RoundedCornerShape)
        assertTrue(vibraGroupedItemShape(GroupedItemPosition.First, 22.dp) is RoundedCornerShape)
        assertTrue(vibraGroupedItemShape(GroupedItemPosition.Last, 22.dp) is RoundedCornerShape)
        assertEquals(RectangleShape, vibraGroupedItemShape(GroupedItemPosition.Middle, 22.dp))
    }
}
