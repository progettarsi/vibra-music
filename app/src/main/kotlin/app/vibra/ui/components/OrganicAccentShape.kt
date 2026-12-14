/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import app.vibra.ui.theme.VibraIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.toPath
import app.vibra.ui.theme.VibraEmotionalShapes
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R

/**
 * Shared Material 3 Expressive organic accent decoration (`Cookie9Sided` from
 * [VibraEmotionalShapes.NumberOnePolygon]) used behind `#1` highlights on Profile and Stats.
 *
 * - Draws strictly via a cached `Path` inside [drawWithCache] (zero per-frame Path allocations,
 *   zero `SWPathRenderer` clip uploads during scroll).
 * - Reads [accentColor] only inside `onDrawBehind` (0 recompositions when color animates).
 */
@Composable
fun OrganicAccentBackdrop(
    accentColor: () -> Color,
    modifier: Modifier = Modifier,
    fillAlpha: Float = 0.22f,
    strokeAlpha: Float = 0.34f,
    rotationDegrees: Float = -12f,
) {
    Box(
        modifier =
            modifier
                .clearAndSetSemantics {}
                .drawWithCache {
                    val side = size.minDimension
                    if (side <= 0f) return@drawWithCache onDrawBehind {}
                    val basePath = VibraEmotionalShapes.NumberOnePolygon.toPath().asComposePath()
                    val bounds = basePath.getBounds()
                    val bw = bounds.width.coerceAtLeast(1e-3f)
                    val bh = bounds.height.coerceAtLeast(1e-3f)
                    val scaledPath =
                        Path().apply {
                            addPath(basePath)
                            transform(
                                Matrix().apply {
                                    translate(-bounds.left, -bounds.top)
                                    scale(side / bw, side / bh)
                                    translate((size.width - side) * 0.5f, (size.height - side) * 0.5f)
                                },
                            )
                        }
                    val stroke = Stroke(width = 1.25.dp.toPx())
                    val pivot = Offset(size.width * 0.5f, size.height * 0.5f)
                    onDrawBehind {
                        val tint = accentColor()
                        rotate(degrees = rotationDegrees, pivot = pivot) {
                            drawPath(path = scaledPath, color = tint.copy(alpha = fillAlpha))
                            drawPath(path = scaledPath, color = tint.copy(alpha = strokeAlpha), style = stroke)
                        }
                    }
                },
    )
}

/**
 * Shared `#1` Artist organic avatar (`Cookie9Sided`, singleton [VibraEmotionalShapes.NumberOneShape])
 * reused between Profile's `QuickStatisticsBento` and Stats' `Hero #1` for exact 1:1 visual continuity.
 */
@Composable
fun OrganicArtistAvatar(
    artworkUrl: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    sizePx: Int = SmallArtworkPx,
    participateInExpansionFlight: Boolean = false,
    entityKey: Any? = null,
) {
    val organicShape = VibraEmotionalShapes.NumberOneShape
    Box(
        modifier =
            modifier
                .size(size)
                .graphicsLayer {
                    shape = organicShape
                    clip = true
                }.background(Color(0xFF26262C)),
        contentAlignment = Alignment.Center,
    ) {
        if (!artworkUrl.isNullOrBlank()) {
            VibraArtwork(
                url = artworkUrl,
                shape = RectangleShape,
                sizePx = sizePx,
                fallbackIcon = VibraIcons.User,
                participateInExpansionFlight = participateInExpansionFlight,
                entityKey = entityKey,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                painter = painterResource(VibraIcons.User),
                contentDescription = null,
                tint = VibraNoir.Secondary,
                modifier = Modifier.size((size * 0.34f).coerceAtLeast(24.dp)),
            )
        }
    }
}
