/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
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
        // SrcOver alpha: 0.60 + 0.45 * (1 - 0.60) = 0.78
        assertEquals(0.78f, modalCardLayer.backdropTint.alpha, 0.01f)

        val nestedControlLayer = modalCardLayer.push(addedBlur = VibraBlurTokens.SurfaceBlur, addedTint = VibraNoir.Surface)
        assertEquals(VibraBlurTokens.MaxStackedBlur, nestedControlLayer.accumulatedBlur)
        assertTrue(nestedControlLayer.backdropTint.alpha > modalCardLayer.backdropTint.alpha)

        assertEquals(VibraNoir.Surface, compositeOverlayTint(Color.Transparent, VibraNoir.Surface))
        assertEquals(VibraNoir.Scrim, compositeOverlayTint(VibraNoir.Scrim, Color.Transparent))
    }
}
