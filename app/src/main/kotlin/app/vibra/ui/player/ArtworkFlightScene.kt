/*
 * Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.player

import android.graphics.Path as AndroidPath
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import androidx.graphics.shapes.toPath
import kotlin.math.roundToInt

/** Campo unico: riempie il player, poi si ritaglia nel pulsante. Stessa posa nei due sensi. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ArtworkFlightScene(
    slot: Rect,
    cookie: () -> Rect,
    source: GraphicsLayer,
    frame: () -> ArtworkFlightFrame,
    container: () -> Rect,
    enabled: Boolean = true,
    startCornerRounding: Float = PlayerTransitionMath.DEFAULT_FLIGHT_START_CORNER_ROUNDING,
    containerCornerPxAtHalf: Float = 96f,
    content: @Composable BoxScope.() -> Unit,
) {
    val cropState = remember(frame) { derivedStateOf(structuralEqualityPolicy()) { frame().tail } }
    // Deeply rounded squircle matching FLIGHT_SQUIRCLE_CORNER_RATIO so the handoff from hardware
    // Outline.Rounded (tail <= 0.42) into Morph(squircle, Cookie12Sided) has 0.00 px corner snap.
    val squircle =
        remember {
            RoundedPolygon.rectangle(
                width = 1f,
                height = 1f,
                centerX = 0.5f,
                centerY = 0.5f,
                rounding =
                    androidx.graphics.shapes.CornerRounding(
                        radius = PlayerTransitionMath.FLIGHT_SQUIRCLE_CORNER_RATIO,
                        smoothing = 0.10f,
                    ),
            )
        }
    val cookiePolygon = MaterialShapes.Cookie12Sided
    val morph = remember(squircle) { Morph(squircle, cookiePolygon) }
    val squircleBounds = remember(squircle) { squircle.calculateBounds() }
    val cookieBounds = remember { cookiePolygon.calculateBounds() }
    val tailPaint = remember { Paint() }
    val clipBuffers = remember { FlightClipBuffers() }
    Box(Modifier.fillMaxSize()
        .graphicsLayer {
            val f = frame()
            alpha = if (artworkInMiniPlayer(f.progress)) 0f else 1f
            compositingStrategy = CompositingStrategy.Auto
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
            if (enabled) {
                val pose = artworkFlightPose(slot, cookie(), Rect(Offset.Zero, size), container(), f.progress)
                scaleX = pose.scale
                scaleY = pose.scale
                translationX = pose.translation.x
                translationY = pose.translation.y
                clip = f.tail > 0f
                if (clip) {
                    val startCornerInSource =
                        if (pose.scale > 0.01f) containerCornerPxAtHalf / pose.scale else containerCornerPxAtHalf
                    shape =
                        FlightClip(
                            bounds = pose.cropInSource,
                            morph = morph,
                            squircleBounds = squircleBounds,
                            cookieBounds = cookieBounds,
                            tail = f.tail,
                            angle = PlayerTransitionMath.effectiveFlightAngle(f.angle, f.tail),
                            startCornerPx = startCornerInSource,
                            buffers = clipBuffers,
                        )
                }
            } else {
                scaleX = 1f; scaleY = 1f
                translationX = 0f; translationY = 0f
                clip = false
            }
        }
        .drawWithContent {
            drawContent()
            if (enabled) {
                // Fade the solid square cover overlay in only after the clip has folded near `slot`
                // (polyT > 0) so no horizontal seam at slot.bottom ever appears across a tall container.
                val polyT = PlayerTransitionMath.flightPolygonFraction(cropState.value)
                if (polyT >= 0.999f) {
                    drawCoverContent(source, slot, Rect(0f, 0f, 1f, 1f), IntSize(slot.width.roundToInt(), slot.height.roundToInt()))
                    drawRect(Color.Black.copy(alpha = 0.32f), slot.topLeft, slot.size)
                } else if (polyT > 0.001f) {
                    tailPaint.alpha = polyT
                    drawContext.canvas.saveLayer(slot, tailPaint)
                    drawCoverContent(source, slot, Rect(0f, 0f, 1f, 1f), IntSize(slot.width.roundToInt(), slot.height.roundToInt()))
                    drawRect(Color.Black.copy(alpha = 0.32f * polyT), slot.topLeft, slot.size)
                    drawContext.canvas.restore()
                }
            }
        }, content = content)
}

private class FlightClipBuffers {
    val androidPath = AndroidPath()
    val composePath = androidPath.asComposePath()
    val bounds = FloatArray(4)
    val matrix = Matrix()
}

/**
 * 2-stage continuous clip from container-matched hardware `Outline.Rounded` (all 4 corners equally
 * rounded, zero rotation overhang) into the rotating MD3 `Cookie12Sided` of the Miniplayer.
 */
private class FlightClip(
    val bounds: Rect,
    val morph: Morph,
    val squircleBounds: FloatArray,
    val cookieBounds: FloatArray,
    val tail: Float,
    val angle: Float,
    val startCornerPx: Float,
    val buffers: FlightClipBuffers,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        if (tail <= 0f) return Outline.Rectangle(bounds)
        val polyT = PlayerTransitionMath.flightPolygonFraction(tail)
        if (polyT <= 0.001f) {
            val (rx, ry) =
                PlayerTransitionMath.flightRoundedCornerRadiiPx(
                    tail = tail,
                    boundsWidth = bounds.width,
                    boundsHeight = bounds.height,
                    startCornerPx = startCornerPx,
                )
            return Outline.Rounded(
                RoundRect(
                    left = bounds.left,
                    top = bounds.top,
                    right = bounds.right,
                    bottom = bounds.bottom,
                    cornerRadius = CornerRadius(rx, ry),
                ),
            )
        }
        buffers.androidPath.rewind()
        morph.toPath(progress = polyT, path = buffers.androidPath)
        val path = buffers.composePath
        val b = buffers.bounds
        for (i in 0..3) {
            b[i] = squircleBounds[i] + (cookieBounds[i] - squircleBounds[i]) * polyT
        }
        val bw = (b[2] - b[0]).coerceAtLeast(1e-3f)
        val bh = (b[3] - b[1]).coerceAtLeast(1e-3f)
        buffers.matrix.apply {
            reset()
            translate(bounds.center.x, bounds.center.y)
            rotateZ(angle)
            translate(-bounds.width / 2f, -bounds.height / 2f)
            scale(bounds.width / bw, bounds.height / bh)
            translate(-b[0], -b[1])
        }
        path.transform(buffers.matrix)
        return Outline.Generic(path)
    }
}

/** Stessa sagoma per fondo, immagine, controlli e verifiche debug. */
internal class PlayerContainerShape(
    private val bounds: Rect,
    private val corners: app.vibra.ui.theme.WindowCornerPixels,
    private val from: Float = 0f,
    private val progress: Float = 1f,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(corners.roundRect(bounds, from, progress))
}
