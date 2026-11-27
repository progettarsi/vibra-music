/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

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
}
