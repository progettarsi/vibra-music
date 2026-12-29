/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.tuner

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.SpringSpec
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.unit.Dp
import app.vibra.ui.motion.LiquidSheetState
import app.vibra.ui.player.OkLab

/**
 * Zero-allocation compile-time no-op stub for `release` (and benchmark/nightly) builds.
 * No UI tuner state, sliders, or overlay classes enter the release classpath.
 */
object PlayerUiTunerBridge {
    fun fingerprint(): Long = 0L

    fun backdropBlurDp(default: Dp): Dp = default

    fun backdropBlurAlpha(default: Float): Float = default

    fun backdropBlurTint(default: Color): Color = default

    fun backdropBlurTileMode(default: TileMode): TileMode = default

    fun effectiveControlsPaddingH(default: Dp): Dp = default

    fun effectiveLightBottom(default: Boolean): Boolean = default

    fun effectiveVeilStartFraction(default: Float): Float = default

    fun effectiveVeilEndFraction(default: Float): Float = default

    internal fun effectiveVeilLab(defaultLab: OkLab): OkLab = defaultLab

    fun effectiveScrimGrainAlpha(default: Float): Float = default

    fun effectiveExpandSpring(default: SpringSpec<Float>): SpringSpec<Float> = default

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun applyStudioAUniforms(shader: RuntimeShader): Boolean = false
}

@Composable
fun VibraPlayerTunerOverlayHost(
    sheet: LiquidSheetState,
    isPlayerVisible: Boolean,
    onRequestRebake: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // No-op in release builds.
}
