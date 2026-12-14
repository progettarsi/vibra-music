/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.shell

import app.vibra.ui.theme.VibraIcons
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraElevation
import app.vibra.ui.components.shadowBleedFor
import app.vibra.ui.components.vibraOuterShadow
import app.vibra.ui.components.vibraUnboundedShadowLayer
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import kotlin.math.PI
import kotlin.math.sin
import moe.rukamori.archivetune.R

/** Pure Bezier flight geometry for spec / add to queue (100% unit-testable). */
object QueueFlightGeometry {
    fun controlPoint(
        startCenter: Offset,
        endCenter: Offset,
        liftAboveHighestPx: Float,
    ): Offset {
        val midX = (startCenter.x + endCenter.x) * 0.5f + (endCenter.x - startCenter.x) * 0.20f
        val topY = minOf(startCenter.y, endCenter.y) - liftAboveHighestPx
        return Offset(midX, topY)
    }

    fun quadraticBezier(
        start: Offset,
        control: Offset,
        end: Offset,
        t: Float,
    ): Offset {
        val u = 1f - t
        val uu = u * u
        val tt = t * t
        val ut2 = 2f * u * t
        return Offset(
            x = uu * start.x + ut2 * control.x + tt * end.x,
            y = uu * start.y + ut2 * control.y + tt * end.y,
        )
    }

    /** +12% lift in the first 28% of flight, then smoothly settles to destination size. */
    fun scaleAt(
        t: Float,
        endScale: Float,
    ): Float {
        val clamped = t.coerceIn(0f, 1f)
        return if (clamped < 0.28f) {
            val liftProgress = clamped / 0.28f
            1f + 0.12f * sin(liftProgress * (PI * 0.5)).toFloat()
        } else {
            val descend = (clamped - 0.28f) / 0.72f
            1.12f + (endScale - 1.12f) * descend
        }
    }

    /** Mid-flight rotation peaking at 12 degrees. */
    fun rotationDegreesAt(t: Float): Float = 12f * sin(t.coerceIn(0f, 1f) * PI).toFloat()

    /** Corner radius morphing from 11 dp to full circle (half size). */
    fun cornerRadiusPxAt(
        t: Float,
        startCornerPx: Float,
        sizePx: Float,
    ): Float {
        val endCorner = sizePx * 0.5f
        return startCornerPx + (endCorner - startCornerPx) * t.coerceIn(0f, 1f)
    }
}

@Immutable
data class QueueFlightRequest(
    val id: Int,
    val artworkUrl: String?,
    val startBounds: Rect,
    val onLanded: () -> Unit,
)

@Stable
class QueueFlightController {
    private var nextId by mutableIntStateOf(0)
    internal var activeRequest by mutableStateOf<QueueFlightRequest?>(null)
        private set

    fun launch(
        artworkUrl: String?,
        startBounds: Rect?,
        reducedMotion: Boolean,
        onLanded: () -> Unit,
    ) {
        if (reducedMotion || startBounds == null || startBounds.width <= 0f) {
            onLanded()
            return
        }
        nextId += 1
        activeRequest =
            QueueFlightRequest(
                id = nextId,
                artworkUrl = artworkUrl,
                startBounds = startBounds,
                onLanded = onLanded,
            )
    }

    internal fun finish(id: Int) {
        if (activeRequest?.id == id) activeRequest = null
    }
}

val LocalQueueFlight = staticCompositionLocalOf<QueueFlightController?> { null }

/**
 * Full-screen overlay drawing the flying cover along a quadratic Bezier arc into the
 * miniplayer's cover bounds using graphicsLayer only (zero screen redraws beneath).
 */
@Composable
fun QueueFlightOverlay(
    controller: QueueFlightController,
    miniPlayerCoverBounds: () -> Rect?,
    shellOffset: () -> Offset,
    modifier: Modifier = Modifier,
) {
    val request = controller.activeRequest ?: return
    val reducedMotion = rememberReducedMotion()
    val density = LocalDensity.current
    val liftPx = with(density) { 140.dp.toPx() }
    val startCornerPx = with(density) { 11.dp.toPx() }
    val progress = remember(request.id) { Animatable(0f) }

    androidx.compose.runtime.DisposableEffect(request.id) {
        onDispose { controller.finish(request.id) }
    }

    LaunchedEffect(request.id) {
        try {
            if (reducedMotion) {
                request.onLanded()
                return@LaunchedEffect
            }
            progress.animateTo(1f, VibraMotion.flySpec(false))
            request.onLanded()
        } finally {
            controller.finish(request.id)
        }
    }

    val startRect = request.startBounds
    val targetRect = miniPlayerCoverBounds() ?: return
    val offset = shellOffset()
    val startCenter = startRect.center - offset
    val endCenter = targetRect.center - offset
    val control = remember(startCenter, endCenter, liftPx) { QueueFlightGeometry.controlPoint(startCenter, endCenter, liftPx) }
    val endScale = (targetRect.width / startRect.width.coerceAtLeast(1f)).coerceIn(0.25f, 1.5f)
    val widthDp = with(density) { startRect.width.toDp() }
    val heightDp = with(density) { startRect.height.toDp() }

    val flightShadowBleed = shadowBleedFor(VibraElevation.Level4)
    val flightShadowBleedPx = with(density) { flightShadowBleed.toPx() }
    val thumbShape = app.vibra.ui.theme.LocalVibraRadii.current.glassThumbShape

    Box(modifier = modifier.fillMaxSize().zIndex(1.5f).clearAndSetSemantics {}) {
        // Outer layer: unbounded shadow + flight transform (clip = false) so Level4 outer shadow
        // never gets truncated by the morphing rounded-rect clip or fade-out FBO.
        Box(
            modifier =
                Modifier
                    .size(widthDp, heightDp)
                    .vibraUnboundedShadowLayer(bleed = flightShadowBleed) {
                        val t = progress.value.coerceIn(0f, 1f)
                        val center = QueueFlightGeometry.quadraticBezier(startCenter, control, endCenter, t)
                        val s = QueueFlightGeometry.scaleAt(t, endScale)
                        val rot = QueueFlightGeometry.rotationDegreesAt(t)
                        val logicalW = (size.width - flightShadowBleedPx * 2f).coerceAtLeast(1f)
                        val logicalH = (size.height - flightShadowBleedPx * 2f).coerceAtLeast(1f)
                        transformOrigin = TransformOrigin.Center
                        translationX = center.x - logicalW * 0.5f
                        translationY = center.y - logicalH * 0.5f
                        scaleX = s
                        scaleY = s
                        rotationZ = rot
                        alpha = if (t >= 0.98f) 0f else 1f
                    }.vibraOuterShadow(VibraElevation.Level4, thumbShape, isMorphing = false),
        ) {
            // Inner layer: clipped flying artwork.
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val t = progress.value.coerceIn(0f, 1f)
                            val corner = QueueFlightGeometry.cornerRadiusPxAt(t, startCornerPx, size.minDimension)
                            shape = RoundedCornerShape(corner)
                            clip = true
                        },
            ) {
                VibraArtwork(
                    url = request.artworkUrl,
                    shape = thumbShape,
                    sizePx = SmallArtworkPx,
                    fallbackIcon = VibraIcons.MusicNote,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
