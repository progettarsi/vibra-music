/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.mood

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath

/**
 * Single reusable Material 3 Expressive organic shape for Mood surfaces:
 * shared across Search `MoodGlassCard`, `MoodFlightOverlay`, `VibraMoodScreen` Hero,
 * and the collapsed `28.dp` TopBar miniature.
 *
 * Caches normalized [Path] and luminous 2-stop [Brush] strictly inside [drawWithCache]
 * (zero per-frame allocations, zero clip-layer overhead, decorative semantics cleared).
 */
@Composable
fun MoodOrganicShape(
    polygon: RoundedPolygon,
    baseColor: Color,
    highlightColor: Color,
    modifier: Modifier = Modifier,
    alphaProvider: () -> Float = { 1f },
) {
    val unitPath = remember(polygon) { polygon.toPath().asComposePath() }
    val bounds = remember(polygon) { polygon.calculateBounds() }

    Box(
        modifier =
            modifier
                .clearAndSetSemantics {}
                .drawWithCache {
                    val bw = (bounds[2] - bounds[0]).coerceAtLeast(1e-3f)
                    val bh = (bounds[3] - bounds[1]).coerceAtLeast(1e-3f)
                    val scaledPath =
                        Path().apply {
                            addPath(unitPath)
                            val matrix =
                                Matrix().apply {
                                    scale(size.width / bw, size.height / bh)
                                    translate(-bounds[0], -bounds[1])
                                }
                            transform(matrix)
                        }
                    val brush =
                        Brush.linearGradient(
                            0.00f to highlightColor,
                            0.38f to baseColor,
                            1.00f to baseColor,
                            start = Offset(size.width, 0f),
                            end = Offset(0f, size.height),
                        )
                    onDrawBehind {
                        val a = alphaProvider().coerceIn(0f, 1f)
                        if (a > 0.001f) {
                            drawPath(path = scaledPath, brush = brush, alpha = a)
                        }
                    }
                },
    )
}
