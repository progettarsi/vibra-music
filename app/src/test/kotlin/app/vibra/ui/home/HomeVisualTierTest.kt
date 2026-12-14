/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import app.vibra.ui.components.VibraBlurTier
import app.vibra.ui.components.VibraRenderMode
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeVisualTierTest {
    @Test
    fun `capable API 31+ with clear guards resolves uniformly to HIGH (FULL) without intermediate MEDIUM`() {
        assertEquals(
            HomeVisualTier.HIGH,
            resolveHomeVisualTier(
                blurTier = VibraBlurTier.HIGH,
                sdkInt = 31,
                powerSaveActive = false,
                reducedMotion = false,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            HomeVisualTier.HIGH,
            resolveHomeVisualTier(
                blurTier = VibraBlurTier.LOW,
                sdkInt = 35,
                powerSaveActive = false,
                reducedMotion = false,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            HomeVisualTier.HIGH,
            resolveHomeVisualTier(
                blurTier = VibraBlurTier.HIGH,
                sdkInt = 36,
                powerSaveActive = false,
                reducedMotion = false,
                isLowRamDevice = false,
            ),
        )
    }

    @Test
    fun `legacy HomeVisualTier enum values map cleanly onto binary VibraRenderMode`() {
        assertEquals(VibraRenderMode.FULL, HomeVisualTier.HIGH.toRenderMode())
        assertEquals(VibraRenderMode.FULL, HomeVisualTier.MEDIUM.toRenderMode())
        assertEquals(VibraRenderMode.LITE, HomeVisualTier.LOW.toRenderMode())
        assertEquals(HomeVisualTier.HIGH, VibraRenderMode.FULL.toHomeVisualTier())
        assertEquals(HomeVisualTier.LOW, VibraRenderMode.LITE.toHomeVisualTier())
    }

    @Test
    fun `API below 31, powerSave, reducedMotion, lowRam, or blurTier OFF resolve to LOW (LITE)`() {
        assertEquals(
            HomeVisualTier.LOW,
            resolveHomeVisualTier(
                blurTier = VibraBlurTier.HIGH,
                sdkInt = 30,
                powerSaveActive = false,
                reducedMotion = false,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            HomeVisualTier.LOW,
            resolveHomeVisualTier(
                blurTier = VibraBlurTier.OFF,
                sdkInt = 35,
                powerSaveActive = false,
                reducedMotion = false,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            HomeVisualTier.LOW,
            resolveHomeVisualTier(
                blurTier = VibraBlurTier.HIGH,
                sdkInt = 35,
                powerSaveActive = true,
                reducedMotion = false,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            HomeVisualTier.LOW,
            resolveHomeVisualTier(
                blurTier = VibraBlurTier.HIGH,
                sdkInt = 35,
                powerSaveActive = false,
                reducedMotion = true,
                isLowRamDevice = false,
            ),
        )
        assertEquals(
            HomeVisualTier.LOW,
            resolveHomeVisualTier(
                blurTier = VibraBlurTier.HIGH,
                sdkInt = 35,
                powerSaveActive = false,
                reducedMotion = false,
                isLowRamDevice = true,
            ),
        )
    }
}
