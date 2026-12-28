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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * Stesse coordinate per immagine nitida e blur. Sopra la copertina i bordi continuano come
 * prima; sotto, la copertina resta intatta (nessuna deformazione) e prosegue in un flusso
 * spaziale 2D non specchiato della fascia inferiore (sinistra/centro/destra coerenti con l'opera),
 * pronto per il progressive blur e il tone mapping OKLCH (Studio A+).
 */
internal fun DrawScope.drawArtworkField(
    slot: Rect,
    canvas: Size,
    topSpread: Float,
    picture: DrawScope.(Rect, Rect) -> Unit,
) {
    // Raccordi più fitti solo vicino al bordo superiore; il resto del quadrato è 1:1.
    val topRoll = 0.04f + 0.06f * ((topSpread - 0.1f) / 0.25f).coerceIn(0f, 1f)
    val topEnd = slot.top + slot.height * topRoll
    val ys = FloatArray(26)
    for (i in 0..24) ys[i] = topEnd * i / 24f
    ys[25] = slot.bottom
    for (i in 0 until ys.lastIndex) {
        val y0 = ys[i]
        val y1 = ys[i + 1]
        val sy0 = if (y0 >= topEnd) (y0 - slot.top) / slot.height else fieldSourceY((y0 - slot.top) / slot.height, topSpread, topSpread)
        val sy1 = if (y1 >= topEnd) (y1 - slot.top) / slot.height else fieldSourceY((y1 - slot.top) / slot.height, topSpread, topSpread)
        if (sy1 <= sy0 || y1 <= y0) continue
        val centre = (y0 + y1) / 2f
        val outside = if (centre < slot.top) (slot.top - centre) / slot.height else 0f
        val x = extensionSource(outside, true, topSpread)
        picture(Rect(slot.left, y0, slot.right, y1), Rect(x.left, sy0, x.right, sy1))
    }
    // Flusso spaziale 2D sotto la copertina: nessuna inversione speculare, colori sinistra/destra coerenti.
    val belowH = canvas.height - slot.bottom
    if (belowH > 1f) {
        for (i in 0 until SpatialFlowStrips) {
            val t0 = i / SpatialFlowStrips.toFloat()
            val t1 = (i + 1) / SpatialFlowStrips.toFloat()
            val dy0 = slot.bottom + t0 * belowH
            val dy1 = (slot.bottom + t1 * belowH + 0.5f).coerceAtMost(canvas.height)
            val src = spatialFlowSource(t0)
            picture(Rect(slot.left, dy0, slot.right, dy1), src)
        }
    }
}

/** Fascia sorgente normalizzata (0..1) per il flusso spaziale 2D a profondità [t] (0 = bordo inferiore, 1 = fondo). */
internal fun spatialFlowSource(t: Float): Rect {
    val f = t.coerceIn(0f, 1f)
    val eased = smootherstep(f)
    val sy1 = 1f - 0.14f * eased
    val sh = (0.03f + 0.16f * f).coerceAtLeast(0.02f)
    val sy0 = (sy1 - sh).coerceAtLeast(0f)
    val inset = 0.08f * eased
    return Rect(inset, sy0, 1f - inset, sy1)
}

/** Numero di strisce del flusso spaziale 2D sotto la copertina (senza riflesso specchiato). */
private const val SpatialFlowStrips = 28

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
    ready: () -> Boolean = { true },
) {
    val focused = rememberGraphicsLayer()
    val maskCache = remember { FocusMaskCache() }
    Canvas(Modifier.fillMaxSize().graphicsLayer {
        alpha = visibility()
        translationX = offsetX()
    }) {
        if (!ready() || visibility() <= 0.001f || content.size.width <= 0 || content.size.height <= 0) return@Canvas
        if (slot.width <= 0f || slot.height <= 0f) return@Canvas
        val canvas = size
        val slotWidthPx = slot.width.roundToInt().coerceAtLeast(1)
        val slotHeightPx = slot.height.roundToInt().coerceAtLeast(1)
        val maskBrush = maskCache.brushFor(slot)
        // Size the offscreen DstIn FBO strictly to `slot` (~46% of viewport) instead of full screen.
        focused.compositingStrategy = CompositingStrategy.Offscreen
        focused.record(IntSize(slotWidthPx, slotHeightPx)) {
            translate(left = -slot.left, top = -slot.top) {
                clipRect(slot.left, slot.top, slot.right, slot.bottom) {
                    drawCoverContent(
                        content,
                        slot,
                        Rect(0f, 0f, 1f, 1f),
                        IntSize(slotWidthPx, slotHeightPx),
                    )
                    if (slot.top > 0f) {
                        val topColor = if (crop?.lightTop == true) lightScrimColor(crop.plainTop) else Color.Black
                        drawBackdropScrims(
                            slot = slot,
                            canvas = canvas,
                            top = crop?.topScrim ?: MinTopScrim,
                            bottom = 0f,
                            titleY = titleY,
                            lightTop = crop?.lightTop == true,
                            lightBottom = false,
                            topColor = topColor,
                        )
                    }
                    drawRect(
                        brush = maskBrush,
                        topLeft = slot.topLeft,
                        size = slot.size,
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
        }
        // The blur goes on this layer itself: on a parent of the layers the cover is recorded
        // into, the cover and its field would not be drawn at all.
        focused.renderEffect = timerBlurEffect(blurRadius())
        translate(left = slot.left, top = slot.top) {
            drawLayer(focused)
        }
    }
}
