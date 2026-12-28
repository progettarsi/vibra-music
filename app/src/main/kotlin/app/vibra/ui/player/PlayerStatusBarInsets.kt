/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import android.os.Build
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.core.view.WindowInsetsCompat

/**
 * Pure policy resolving the status bar height in pixels while preserving spacing even when
 * the player hides or animates the system status bar.
 */
internal fun resolveStableStatusBarTopPx(
    visibleTopPx: Int,
    ignoringVisibilityTopPx: Int,
    lastKnownNonZeroTopPx: Int,
    trustIgnoringVisibilityZero: Boolean = false,
): Int {
    val bestLive = maxOf(visibleTopPx, ignoringVisibilityTopPx)
    if (bestLive > 0) return bestLive
    if (trustIgnoringVisibilityZero) return 0
    return lastKnownNonZeroTopPx.coerceAtLeast(0)
}

/**
 * Returns the status bar top inset in pixels without subscribing to animated status bar
 * visibility transitions on API 30+, preventing per-frame recompositions and intermediate
 * shrunk-inset jumps when hiding/showing the status bar in the full player.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberStableStatusBarTopPx(): Int {
    val density = LocalDensity.current
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        return WindowInsets.statusBarsIgnoringVisibility.getTop(density)
    }
    val view = LocalView.current
    val config = LocalConfiguration.current
    val visibleTopPx = WindowInsets.statusBars.getTop(density)
    val ignoringVisibilityTopPx =
        view.rootWindowInsets?.let { raw ->
            WindowInsetsCompat
                .toWindowInsetsCompat(raw, view)
                .getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars())
                .top
        } ?: 0
    val lastKnownTopPx =
        remember(config.orientation, config.screenWidthDp, config.screenHeightDp, config.densityDpi) {
            mutableIntStateOf(0)
        }
    val resolved =
        resolveStableStatusBarTopPx(
            visibleTopPx = visibleTopPx,
            ignoringVisibilityTopPx = ignoringVisibilityTopPx,
            lastKnownNonZeroTopPx = lastKnownTopPx.intValue,
            trustIgnoringVisibilityZero = false,
        )
    if (resolved > 0 && lastKnownTopPx.intValue != resolved) {
        SideEffect { lastKnownTopPx.intValue = resolved }
    }
    return resolved
}

@Composable
internal fun rememberStableStatusBarTopDp(): Dp {
    val topPx = rememberStableStatusBarTopPx()
    return with(LocalDensity.current) { topPx.toDp() }
}

@Composable
internal fun Modifier.stableStatusBarsPadding(): Modifier = padding(top = rememberStableStatusBarTopDp())
