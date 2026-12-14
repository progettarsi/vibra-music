/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import android.os.Build
import androidx.compose.runtime.Composable
import app.vibra.ui.components.VibraBlurPolicy
import app.vibra.ui.components.VibraBlurTier
import app.vibra.ui.components.VibraRenderMode
import app.vibra.ui.components.rememberVibraRenderMode
import app.vibra.ui.components.toRenderMode

/**
 * Legacy Home visual tier adapter collapsed strictly onto the binary [VibraRenderMode] boundary
 * (`FULL` -> [HIGH], `LITE` -> [LOW]).
 *
 * Kept only for source/serialization compatibility — all Home rendering primitives now read
 * [rememberVibraRenderMode] directly without plumbing tier parameters through screen composables.
 */
enum class HomeVisualTier {
    HIGH,
    MEDIUM,
    LOW,
}

fun HomeVisualTier.toRenderMode(): VibraRenderMode =
    when (this) {
        HomeVisualTier.HIGH, HomeVisualTier.MEDIUM -> VibraRenderMode.FULL
        HomeVisualTier.LOW -> VibraRenderMode.LITE
    }

fun VibraRenderMode.toHomeVisualTier(): HomeVisualTier =
    when (this) {
        VibraRenderMode.FULL -> HomeVisualTier.HIGH
        VibraRenderMode.LITE -> HomeVisualTier.LOW
    }

/**
 * Pure JVM-testable binary adapter delegating to [VibraBlurPolicy.resolveRenderMode].
 * Never produces the legacy intermediate [HomeVisualTier.MEDIUM] tier.
 */
internal fun resolveHomeVisualTier(
    blurTier: VibraBlurTier,
    sdkInt: Int,
    powerSaveActive: Boolean,
    reducedMotion: Boolean,
    isLowRamDevice: Boolean,
): HomeVisualTier {
    if (blurTier.toRenderMode() == VibraRenderMode.LITE) {
        return HomeVisualTier.LOW
    }
    return VibraBlurPolicy
        .resolveRenderMode(
            sdkInt = sdkInt,
            reducedMotion = reducedMotion,
            isLowRamDevice = isLowRamDevice,
            powerSaveActive = powerSaveActive,
        ).toHomeVisualTier()
}

@Composable
fun rememberHomeVisualTier(): HomeVisualTier = rememberVibraRenderMode().toHomeVisualTier()
