/*
 * Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** Stesse coordinate per immagine nitida e blur: la foto continua oltre il vecchio riquadro. */
internal fun DrawScope.drawArtworkField(
    slot: Rect,
    canvas: Size,
    topSpread: Float,
    bottomSpread: Float,
    picture: DrawScope.(Rect, Rect) -> Unit,
) {
    // Una fascia centrale non deformata; raccordi più fitti solo vicino ai bordi.
    val topRoll = 0.04f + 0.06f * ((topSpread - 0.1f) / 0.25f).coerceIn(0f, 1f)
    val bottomRoll = fieldBottomRoll(bottomSpread)
    val ys = FloatArray(58)
    val topEnd = slot.top + slot.height * topRoll
    val bottomStart = slot.top + slot.height * bottomRoll
    for (i in 0..24) ys[i] = topEnd * i / 24f
    ys[25] = bottomStart
    for (i in 1..32) ys[25 + i] = bottomStart + (canvas.height - bottomStart) * i / 32f
    for (i in 0 until ys.lastIndex) {
        val y0 = ys[i]
        val y1 = ys[i + 1]
        val sy0 = fieldSourceY((y0 - slot.top) / slot.height, topSpread, bottomSpread)
        val sy1 = fieldSourceY((y1 - slot.top) / slot.height, topSpread, bottomSpread)
        if (sy1 <= sy0 || y1 <= y0) continue
        val centre = (y0 + y1) / 2f
        val outside = if (centre < slot.top) (slot.top - centre) / slot.height
            else ((centre - slot.bottom) / slot.height).coerceAtLeast(0f)
        val x = extensionSource(outside, centre < slot.top, if (centre < slot.top) topSpread else bottomSpread)
        picture(Rect(slot.left, y0, slot.right, y1), Rect(x.left, sy0, x.right, sy1))
    }
}

private class FocusMaskCache {
    private var lastSlot: Rect? = null
    private var brush: Brush? = null

    fun brushFor(slot: Rect): Brush {
        val cached = brush
        if (cached != null && slot == lastSlot) {
            return cached
        }
        val stops =
            Array(65) { i ->
                val f = i / 64f
                f to Color.Black.copy(alpha = coverOpacity(f))
            }
        return Brush.verticalGradient(
            colorStops = stops,
            startY = slot.top,
            endY = slot.bottom,
        ).also {
            lastSlot = slot
            brush = it
        }
    }
}

/** Copertina nitida 1:1 nello slot senza deformazioni, sfumata sui bordi nel campo esteso. */
@Composable
internal fun UnifiedCoverField(
    content: GraphicsLayer,
    slot: Rect,
    titleY: Float,
    crop: CoverCrop?,
    visibility: () -> Float,
    offsetX: () -> Float = { 0f },
    blurRadius: () -> Float = { 0f },
) {
    val focused = rememberGraphicsLayer()
    val maskCache = remember { FocusMaskCache() }
    Canvas(Modifier.fillMaxSize().graphicsLayer {
        alpha = visibility()
        translationX = offsetX()
    }) {
        if (visibility() <= 0.001f || content.size.width <= 0 || content.size.height <= 0) return@Canvas
        val canvas = size
        val maskBrush = maskCache.brushFor(slot)
        focused.compositingStrategy = CompositingStrategy.Offscreen
        focused.record(IntSize(canvas.width.roundToInt(), canvas.height.roundToInt())) {
            clipRect(slot.left, slot.top, slot.right, slot.bottom) {
                drawCoverContent(
                    content,
                    slot,
                    Rect(0f, 0f, 1f, 1f),
                    IntSize(slot.width.roundToInt(), slot.height.roundToInt()),
                )
                val lightTop = crop?.lightTop == true
                val lightBottom = crop?.lightBottom == true
                drawBackdropScrims(
                    slot = slot,
                    canvas = canvas,
                    top = crop?.topScrim ?: MinTopScrim,
                    bottom = crop?.bottomScrim ?: MinBottomScrim,
                    titleY = titleY,
                    lightTop = lightTop,
                    lightBottom = lightBottom,
                    topColor = if (lightTop) lightScrimColor(crop?.plainTop) else Color.Black,
                    bottomColor = if (lightBottom) lightScrimColor(crop?.plainBottom) else Color.Black,
                )
                drawRect(
                    brush = maskBrush,
                    topLeft = slot.topLeft,
                    size = slot.size,
                    blendMode = BlendMode.DstIn,
                )
            }
        }
        // The blur goes on this layer itself: on a parent of the layers the cover is recorded
        // into, the cover and its field would not be drawn at all.
        focused.renderEffect = timerBlurEffect(blurRadius())
        drawLayer(focused)
    }
}
