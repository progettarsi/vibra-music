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
    circularTarget: Boolean = false,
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
    val clipRing = remember(morph, squircleBounds, cookieBounds) { FlightClipRingBuffer(morph, squircleBounds, cookieBounds) }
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
                        clipRing.next(
                            bounds = pose.cropInSource,
                            tail = f.tail,
                            angle = if (circularTarget) 0f else PlayerTransitionMath.effectiveFlightAngle(f.angle, f.tail),
                            startCornerPx = startCornerInSource,
                            circularTarget = circularTarget,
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

private class FlightClipRingBuffer(
    morph: Morph,
    squircleBounds: FloatArray,
    cookieBounds: FloatArray,
) {
    private val slots = Array(3) { FlightClipSlot(morph, squircleBounds, cookieBounds) }
    private var cursor = 0

    fun next(
        bounds: Rect,
        tail: Float,
        angle: Float,
        startCornerPx: Float,
        circularTarget: Boolean,
    ): Shape {
        cursor = (cursor + 1) % slots.size
        return slots[cursor].apply {
            this.bounds = bounds
            this.tail = tail
            this.angle = angle
            this.startCornerPx = startCornerPx
            this.circularTarget = circularTarget
        }
    }
}

/**
 * 2-stage continuous clip from container-matched hardware `Outline.Rounded` (all 4 corners equally
 * rounded, zero rotation overhang) into either the rotating MD3 `Cookie12Sided` (Vibra) or a
 * 100% hardware-analytic `CircleShape` (Classic) of the Miniplayer.
 * Three pre-allocated slots rotate round-robin so RenderThread never races `androidPath.rewind()`.
 */
private class FlightClipSlot(
    private val morph: Morph,
    private val squircleBounds: FloatArray,
    private val cookieBounds: FloatArray,
) : Shape {
    private val androidPath = AndroidPath()
    private val composePath = androidPath.asComposePath()
    private val boundsArray = FloatArray(4)
    private val matrix = Matrix()

    var bounds: Rect = Rect.Zero
    var tail: Float = 0f
    var angle: Float = 0f
    var startCornerPx: Float = 0f
    var circularTarget: Boolean = false

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        if (tail <= 0f) return Outline.Rectangle(bounds)
        if (circularTarget) {
            val (rx, ry) =
                PlayerTransitionMath.flightCircularCornerRadiiPx(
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
        androidPath.rewind()
        morph.toPath(progress = polyT, path = androidPath)
        val b = boundsArray
        for (i in 0..3) {
            b[i] = squircleBounds[i] + (cookieBounds[i] - squircleBounds[i]) * polyT
        }
        val bw = (b[2] - b[0]).coerceAtLeast(1e-3f)
        val bh = (b[3] - b[1]).coerceAtLeast(1e-3f)
        matrix.apply {
            reset()
            translate(bounds.center.x, bounds.center.y)
            rotateZ(angle)
            translate(-bounds.width / 2f, -bounds.height / 2f)
            scale(bounds.width / bw, bounds.height / bh)
            translate(-b[0], -b[1])
        }
        composePath.transform(matrix)
        return Outline.Generic(composePath)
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
