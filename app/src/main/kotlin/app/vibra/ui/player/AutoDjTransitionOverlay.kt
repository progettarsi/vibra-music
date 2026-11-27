/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import androidx.graphics.shapes.toPath
import app.vibra.domain.playback.AutoDjTransitionResolution
import app.vibra.domain.playback.AutoDjVisualTransition
import app.vibra.ui.components.ArtworkAccent
import app.vibra.ui.components.PlayerArtworkPx
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.motion.ambientMotionAllowed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalAnimationsDisabled

/**
 * Pure-Kotlin kinematics for the 4-phase AutoDJ two-disc transition.
 *
 * Normalized timeline `p` in `0f..1f`:
 *  1. `0.00..0.24` — Outgoing full player (backdrop + cover) zooms out into a random MD3
 *     Expressive shape around the cover slot with soft feathered outer edges, slides to the
 *     left deck, and eases into spin (`ease-in`).
 *  2. `0.14..0.40` — Once Deck A is compact enough, Deck B enters from the right (`ease-in-out`)
 *     in a distinct random MD3 Expressive shape, already matched to Deck A's angular velocity
 *     `omega`.
 *  3. `0.40..0.74` — Both discs maintain constant rotation `omega` while drifting with subtle,
 *     phase-offset floating motion.
 *  4. `0.74..1.00` — Deck A exits to the left while Deck B glides to center, expands back to
 *     fill the entire player (backdrop + cover) with soft feathered outer edges, and eases out
 *     its rotation to land upright at exactly `0°`.
 */
object AutoDjTransitionKinematics {
    const val PHASE1_END = 0.24f
    const val PHASE2_START = 0.14f
    const val PHASE2_END = 0.40f
    const val PHASE4_START = 0.74f
    const val DEFAULT_SPIN_DEG_PER_SEC = 16f
    const val DEFAULT_DISC_SCALE = 0.74f

    @Immutable
    data class DiscTransform(
        val translationXFraction: Float,
        val translationYFraction: Float,
        val scale: Float,
        val rotationDegrees: Float,
        val morphProgress: Float,
        val alpha: Float,
        val edgeFeather: Float = 0f,
    )

    @Immutable
    data class TitleLayerTransform(
        val alpha: Float,
        val translationYDp: Float,
        val scale: Float,
        val blurFraction: Float,
    )

    @Immutable
    data class Frame(
        val deckA: DiscTransform,
        val deckB: DiscTransform,
        val backdropAlpha: Float,
        val metadataBlurFraction: Float,
        val accentBlend: Float,
        val outgoingTitle: TitleLayerTransform,
        val incomingTitle: TitleLayerTransform,
    )

    fun clipBoundsFraction(morphProgress: Float): Float =
        easeInOutSine((morphProgress / 0.84f).coerceIn(0f, 1f))

    fun clipPolygonFraction(morphProgress: Float): Float =
        easeInOutSine(((morphProgress - 0.10f) / 0.90f).coerceIn(0f, 1f))

    fun coverEdgeSolidFraction(morphProgress: Float): Float =
        smootherstep(((morphProgress - 0.76f) / 0.20f).coerceIn(0f, 1f))

    fun computeEdgeFeather(morphProgress: Float): Float {
        val m = morphProgress.coerceIn(0f, 1f)
        if (m <= 0.04f || m >= 0.76f) return 0f
        return when {
            m < 0.32f -> smootherstep((m - 0.04f) / 0.28f)
            m <= 0.48f -> 1f
            else -> 1f - smootherstep((m - 0.48f) / 0.28f)
        }
    }

    fun computeSpinAngleA(
        progress: Float,
        durationSec: Float,
        spinDegPerSec: Float = DEFAULT_SPIN_DEG_PER_SEC,
    ): Float {
        val p = progress.coerceIn(0f, 1f)
        val t = p * durationSec
        val t1 = PHASE1_END * durationSec
        if (t1 <= 0f) return spinDegPerSec * t
        if (t <= t1) {
            // Integral of omega * (u / t1)^2 du = omega * t^3 / (3 * t1^2) -> smooth ease-in to omega.
            return (spinDegPerSec * t * t * t) / (3f * t1 * t1)
        }
        val angleAtT1 = (spinDegPerSec * t1) / 3f
        return angleAtT1 + spinDegPerSec * (t - t1)
    }

    fun computeSpinAngleB(
        progress: Float,
        durationSec: Float,
        spinDegPerSec: Float = DEFAULT_SPIN_DEG_PER_SEC,
    ): Float {
        val p = progress.coerceIn(0f, 1f)
        val t = p * durationSec
        val t4Start = PHASE4_START * durationSec
        val t4Dur = (1f - PHASE4_START) * durationSec
        if (t4Dur <= 0f) return 0f

        // Integral of omega * (1 - u / t4Dur)^2 du over [0, t4Dur] = omega * t4Dur / 3.
        val decelTotal = (spinDegPerSec * t4Dur) / 3f
        if (t <= t4Start) {
            return -decelTotal - spinDegPerSec * (t4Start - t)
        }
        val u = (t - t4Start).coerceIn(0f, t4Dur)
        val remainingRatio = 1f - (u / t4Dur)
        val swept = spinDegPerSec * (t4Dur / 3f) * (1f - remainingRatio * remainingRatio * remainingRatio)
        return -decelTotal + swept
    }

    fun sample(
        progress: Float,
        durationMs: Long,
        floatAmpFraction: Float = 0.020f,
        discScale: Float = DEFAULT_DISC_SCALE,
        spinDegPerSec: Float = DEFAULT_SPIN_DEG_PER_SEC,
    ): Frame {
        val p = progress.coerceIn(0f, 1f)
        val durationSec = (durationMs.coerceAtLeast(1_000L)) / 1_000f
        val timeSec = p * durationSec

        // Resting diagonal DJ deck positions as fractions of slot width/height.
        val deckAX = -0.28f
        val deckAY = 0.21f
        val deckBX = 0.30f
        val deckBY = -0.05f

        val p1 = (p / PHASE1_END).coerceIn(0f, 1f)
        val p4 = ((p - PHASE4_START) / (1f - PHASE4_START)).coerceIn(0f, 1f)

        // ── Deck A (outgoing) ───────────────────────────────────────────────────────────────
        val morphA = p1
        val moveEaseA = easeInOutSine(p1)
        var ax = lerpF(0f, deckAX, moveEaseA)
        var ay = lerpF(0f, deckAY, moveEaseA)
        var aScale = lerpF(1f, discScale, moveEaseA)
        var aAlpha = 1f

        val floatEnvA =
            ((p - 0.18f) / 0.14f).coerceIn(0f, 1f) * (1f - ((p - 0.74f) / 0.10f).coerceIn(0f, 1f))
        if (floatEnvA > 0f && floatAmpFraction > 0f) {
            val amp = floatAmpFraction * floatEnvA
            ax += amp * (sin(timeSec * 1.15f) * 0.75f + cos(timeSec * 2.10f) * 0.25f)
            ay += amp * (cos(timeSec * 0.92f + 0.6f) * 0.80f + sin(timeSec * 1.85f) * 0.20f)
            aScale *= 1f + 0.014f * floatEnvA * sin(timeSec * 1.35f)
        }

        if (p4 > 0f) {
            val exitEase = easeInCubic(p4)
            ax = lerpF(ax, -1.08f, exitEase)
            ay = lerpF(ay, deckAY + 0.07f, exitEase)
            aScale = lerpF(aScale, discScale * 0.78f, exitEase)
            aAlpha = 1f - ((p4 - 0.55f) / 0.45f).coerceIn(0f, 1f)
        }

        val angleA = computeSpinAngleA(p, durationSec, spinDegPerSec)

        // ── Deck B (incoming) ───────────────────────────────────────────────────────────────
        val p2 = ((p - PHASE2_START) / (PHASE2_END - PHASE2_START)).coerceIn(0f, 1f)
        var bx = 1.06f
        var by = deckBY - 0.05f
        var bScale = discScale
        var bAlpha = 0f
        var morphB = 1f

        if (p >= PHASE2_START) {
            val enterEase = easeInOutCubic(p2)
            bx = lerpF(1.04f, deckBX, enterEase)
            by = lerpF(deckBY - 0.05f, deckBY, enterEase)
            bScale = lerpF(discScale * 0.84f, discScale, enterEase)
            bAlpha = (p2 * 3.2f).coerceIn(0f, 1f)

            val floatEnvB =
                ((p - 0.34f) / 0.14f).coerceIn(0f, 1f) * (1f - ((p - 0.74f) / 0.10f).coerceIn(0f, 1f))
            if (floatEnvB > 0f && floatAmpFraction > 0f) {
                val amp = floatAmpFraction * floatEnvB
                bx += amp * (sin(timeSec * 1.05f + 2.2f) * 0.72f + sin(timeSec * 2.05f) * 0.28f)
                by += amp * (cos(timeSec * 1.18f + 3.1f) * 0.78f + cos(timeSec * 1.75f) * 0.22f)
                bScale *= 1f + 0.014f * floatEnvB * cos(timeSec * 1.28f + 1.4f)
            }

            if (p4 > 0f) {
                val expandMove = easeInOutSine(p4)
                bx = lerpF(bx, 0f, expandMove)
                by = lerpF(by, 0f, expandMove)
                bScale = lerpF(bScale, 1f, expandMove)
                morphB = 1f - p4
            }
        }

        val angleB = computeSpinAngleB(p, durationSec, spinDegPerSec)

        // ── Opaque noir stage, dual-layer title cross-dissolve, and accent gradient blend ─────
        val backdropIn = smootherstep((p / 0.06f).coerceIn(0f, 1f))
        val backdropOut = smootherstep(((1f - p) / 0.06f).coerceIn(0f, 1f))
        val backdropAlpha = minOf(backdropIn, backdropOut)

        val blurPhase = ((p - 0.12f) / 0.74f).coerceIn(0f, 1f)
        val metadataBlurFraction = sin(blurPhase * PI.toFloat()).coerceIn(0f, 1f)

        val outT = smootherstep(((p - 0.22f) / 0.34f).coerceIn(0f, 1f))
        val outgoingTitle =
            TitleLayerTransform(
                alpha = 1f - outT,
                translationYDp = -10f * outT,
                scale = lerpF(1f, 0.965f, outT),
                blurFraction = outT,
            )

        val inT = smootherstep(((p - 0.42f) / 0.38f).coerceIn(0f, 1f))
        val incomingTitle =
            TitleLayerTransform(
                alpha = inT,
                translationYDp = 10f * (1f - inT),
                scale = lerpF(0.965f, 1f, inT),
                blurFraction = 1f - inT,
            )

        val accentBlend = easeInOutCubic(((p - 0.18f) / 0.64f).coerceIn(0f, 1f))

        return Frame(
            deckA = DiscTransform(ax, ay, aScale, angleA, morphA, aAlpha, computeEdgeFeather(morphA)),
            deckB = DiscTransform(bx, by, bScale, angleB, morphB, bAlpha, computeEdgeFeather(morphB)),
            backdropAlpha = backdropAlpha,
            metadataBlurFraction = metadataBlurFraction,
            accentBlend = accentBlend,
            outgoingTitle = outgoingTitle,
            incomingTitle = incomingTitle,
        )
    }

    /** Horizontal gradient brush sweeping from outgoing accent to incoming accent during the mix. */
    fun blendedAccentBrush(
        outgoing: Color,
        incoming: Color,
        accentBlend: Float,
    ): Brush {
        val left = lerp(outgoing, incoming, ((accentBlend - 0.35f) / 0.65f).coerceIn(0f, 1f))
        val right = lerp(outgoing, incoming, (accentBlend / 0.65f).coerceIn(0f, 1f))
        return Brush.horizontalGradient(listOf(left, right))
    }

    private fun lerpF(start: Float, end: Float, fraction: Float): Float = start + (end - start) * fraction

    private fun easeInCubic(t: Float): Float = t * t * t

    internal fun easeInOutSine(t: Float): Float =
        0.5f * (1f - cos(PI.toFloat() * t.coerceIn(0f, 1f)))

    internal fun easeInOutCubic(t: Float): Float =
        if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f
}

/**
 * UI-owned visual controller for AutoDJ transitions. Keeps `progress` in an [Animatable] so
 * draw/graphicsLayer passes update at 60/120 Hz without recomposing `VibraPlayerSheet`, and
 * drives smooth reverse/settle animations when the listener seeks back or skips during a mix.
 */
@Stable
internal class AutoDjVisualController {
    var renderedTransition by mutableStateOf<AutoDjVisualTransition?>(null)
    val isVisible: Boolean get() = renderedTransition != null
    val progress = Animatable(0f)
    val overlayAlpha = Animatable(1f)
}

@Composable
internal fun rememberAutoDjVisualController(
    transitionFlow: StateFlow<AutoDjVisualTransition>,
): AutoDjVisualController {
    val controller = remember { AutoDjVisualController() }
    val animationsDisabled = LocalAnimationsDisabled.current

    LaunchedEffect(transitionFlow, animationsDisabled) {
        var activeJob: Job? = null
        var handledResolutionForId = -1L

        transitionFlow.collect { t ->
            if (t.active) {
                val target = t.progress.coerceIn(0f, 1f)
                val current = controller.renderedTransition
                if (current == null || current.transitionId != t.transitionId) {
                    activeJob?.cancel()
                    handledResolutionForId = -1L
                    controller.renderedTransition = t
                    controller.overlayAlpha.snapTo(1f)
                    controller.progress.snapTo(target)
                } else {
                    if (current.outgoingMediaId != t.outgoingMediaId ||
                        current.incomingMediaId != t.incomingMediaId ||
                        current.outgoingTitle != t.outgoingTitle ||
                        current.incomingTitle != t.incomingTitle ||
                        current.durationMs != t.durationMs
                    ) {
                        controller.renderedTransition = t
                    }
                    activeJob?.cancel()
                    activeJob =
                        launch {
                            if (animationsDisabled) {
                                controller.progress.snapTo(target)
                            } else {
                                controller.progress.animateTo(
                                    targetValue = target,
                                    animationSpec = tween(durationMillis = 48, easing = LinearEasing),
                                )
                            }
                        }
                }
            } else {
                val current = controller.renderedTransition ?: return@collect
                if (t.approaching && t.transitionId == 0L) return@collect
                if (handledResolutionForId == current.transitionId) return@collect

                handledResolutionForId = current.transitionId
                activeJob?.cancel()

                val resolution =
                    if (t.transitionId == current.transitionId) {
                        t.resolution
                    } else {
                        AutoDjTransitionResolution.ABORTED
                    }

                activeJob =
                    launch {
                        when (resolution) {
                            AutoDjTransitionResolution.REVERSE_TO_OUTGOING -> {
                                if (animationsDisabled) {
                                    controller.progress.snapTo(0f)
                                } else {
                                    controller.progress.animateTo(
                                        targetValue = 0f,
                                        animationSpec = spring(dampingRatio = 1f, stiffness = 95f),
                                    )
                                }
                                controller.renderedTransition = null
                            }

                            AutoDjTransitionResolution.COMPLETED,
                            AutoDjTransitionResolution.SETTLE_TO_INCOMING,
                            -> {
                                if (controller.progress.value < 0.999f) {
                                    if (animationsDisabled) {
                                        controller.progress.snapTo(1f)
                                    } else {
                                        controller.progress.animateTo(
                                            targetValue = 1f,
                                            animationSpec = spring(dampingRatio = 1f, stiffness = 180f),
                                        )
                                    }
                                }
                                controller.renderedTransition = null
                            }

                            AutoDjTransitionResolution.ABORTED,
                            AutoDjTransitionResolution.NONE,
                            -> {
                                if (animationsDisabled) {
                                    controller.overlayAlpha.snapTo(0f)
                                } else {
                                    controller.overlayAlpha.animateTo(
                                        targetValue = 0f,
                                        animationSpec = spring(dampingRatio = 1f, stiffness = 400f),
                                    )
                                }
                                controller.renderedTransition = null
                                controller.overlayAlpha.snapTo(1f)
                            }
                        }
                    }
            }
        }
    }

    return controller
}

/** Expressive M3 polygon catalog for AutoDJ discs (sourced from official [MaterialShapes]). */
private val AutoDjMd3Polygons: List<RoundedPolygon> by lazy {
    listOf(
        MaterialShapes.Flower,
        MaterialShapes.Cookie9Sided,
        MaterialShapes.Cookie6Sided,
        MaterialShapes.VerySunny,
        MaterialShapes.Clover4Leaf,
        MaterialShapes.SoftBurst,
        MaterialShapes.Cookie7Sided,
    )
}

private val FullBleedUnitSquare: RoundedPolygon by lazy {
    RoundedPolygon.rectangle(
        width = 1f,
        height = 1f,
        centerX = 0.5f,
        centerY = 0.5f,
        rounding = CornerRounding(0f),
    )
}

private val FullBleedUnitSquareBounds: FloatArray by lazy { FullBleedUnitSquare.calculateBounds() }

private val AutoDjMd3PolygonBounds: List<FloatArray> by lazy {
    AutoDjMd3Polygons.map { it.calculateBounds() }
}

/**
 * Continuously morphs a clip outline from the full player viewport (`morphProgress = 0f`)
 * to the MD3 Expressive polygon inscribed in [slot] (`morphProgress = 1f`).
 */
private class ViewportToSlotMorphShape(
    private val slot: Rect,
    private val morph: Morph,
    private val rectBounds: FloatArray,
    private val polyBounds: FloatArray,
    private val morphProgress: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        if (morphProgress <= 0.001f) {
            return Outline.Rectangle(Rect(0f, 0f, size.width, size.height))
        }
        val viewport = Rect(0f, 0f, size.width, size.height)
        val bounds = lerp(viewport, slot, AutoDjTransitionKinematics.clipBoundsFraction(morphProgress))
        val polyT = AutoDjTransitionKinematics.clipPolygonFraction(morphProgress)
        val path = morph.toPath(polyT).asComposePath()
        val b0 = rectBounds[0] + (polyBounds[0] - rectBounds[0]) * polyT
        val b1 = rectBounds[1] + (polyBounds[1] - rectBounds[1]) * polyT
        val b2 = rectBounds[2] + (polyBounds[2] - rectBounds[2]) * polyT
        val b3 = rectBounds[3] + (polyBounds[3] - rectBounds[3]) * polyT
        val bw = (b2 - b0).coerceAtLeast(1e-3f)
        val bh = (b3 - b1).coerceAtLeast(1e-3f)
        val matrix =
            Matrix().apply {
                translate(bounds.left, bounds.top)
                scale(bounds.width / bw, bounds.height / bh)
                translate(-b0, -b1)
            }
        path.transform(matrix)
        return Outline.Generic(path)
    }
}

/**
 * Full-screen AutoDJ two-disc transition overlay drawn above the player cover field and below
 * the interactive controls. Reads animated progress strictly inside draw/graphicsLayer passes
 * to stay smooth at 60/120 fps.
 */
@Composable
internal fun AutoDjTransitionOverlay(
    controller: AutoDjVisualController,
    coverSlot: Rect,
    titleY: Float?,
    backdropBaker: BackdropBaker,
    outgoingAccent: ArtworkAccent,
    incomingAccent: ArtworkAccent,
    visibility: () -> Float,
    timerBlurRadius: () -> Float = { 0f },
    modifier: Modifier = Modifier,
) {
    val transition = controller.renderedTransition ?: return
    val density = LocalDensity.current
    val motionAllowed = ambientMotionAllowed

    // Pick a distinct random pair of Material 3 Expressive shapes once per transition.
    val (morphA, polyBoundsA, morphB, polyBoundsB) =
        remember(transition.transitionId) {
            val rng = Random(transition.transitionId * 31_337L + 17L)
            val idxA = rng.nextInt(AutoDjMd3Polygons.size)
            var idxB = rng.nextInt(AutoDjMd3Polygons.size - 1)
            if (idxB >= idxA) idxB++
            ShapePair(
                morphA = Morph(FullBleedUnitSquare, AutoDjMd3Polygons[idxA]),
                boundsA = AutoDjMd3PolygonBounds[idxA],
                morphB = Morph(FullBleedUnitSquare, AutoDjMd3Polygons[idxB]),
                boundsB = AutoDjMd3PolygonBounds[idxB],
            )
        }

    val slotWidthPx = coverSlot.width.coerceAtLeast(1f)
    val slotHeightPx = coverSlot.height.coerceAtLeast(1f)
    val floatAmpFraction = with(density) { (7.5.dp.toPx() / slotWidthPx).coerceIn(0.01f, 0.035f) }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = visibility().coerceIn(0f, 1f) * controller.overlayAlpha.value
                    renderEffect = timerBlurEffect(timerBlurRadius())
                },
    ) {
        // 1. Opaque noir backdrop + subtle dual-track ambient glow visible while discs are shrunk.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val p = controller.progress.value
                        val frame =
                            AutoDjTransitionKinematics.sample(
                                progress = p,
                                durationMs = transition.durationMs,
                                floatAmpFraction = if (motionAllowed) floatAmpFraction else 0f,
                            )
                        val bgAlpha = frame.backdropAlpha
                        if (bgAlpha <= 0.001f) return@drawBehind

                        drawRect(color = AutoDjNoirBackdrop.copy(alpha = bgAlpha))

                        // Outgoing warm/bottom-left ambient glow
                        drawRect(
                            brush =
                                Brush.radialGradient(
                                    colors =
                                        listOf(
                                            outgoingAccent.color.copy(alpha = 0.34f * bgAlpha),
                                            Color.Transparent,
                                        ),
                                    center = Offset(size.width * 0.18f, size.height * 0.78f),
                                    radius = size.width * 0.85f,
                                ),
                        )
                        // Incoming top-right ambient glow
                        drawRect(
                            brush =
                                Brush.radialGradient(
                                    colors =
                                        listOf(
                                            incomingAccent.color.copy(alpha = 0.30f * bgAlpha),
                                            Color.Transparent,
                                        ),
                                    center = Offset(size.width * 0.84f, size.height * 0.22f),
                                    radius = size.width * 0.85f,
                                ),
                        )
                    },
        )

        if (!motionAllowed) {
            // Reduced-motion / battery-saver fallback: clean full-bleed crossfade (backdrop + cover).
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = 1f - controller.progress.value },
            ) {
                AutoDjFullBleedScene(
                    url = transition.outgoingThumbnailUrl,
                    coverSlot = coverSlot,
                    titleY = titleY,
                    backdropBaker = backdropBaker,
                    accent = outgoingAccent,
                    morphProgress = { 0f },
                )
            }
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = controller.progress.value },
            ) {
                AutoDjFullBleedScene(
                    url = transition.incomingThumbnailUrl,
                    coverSlot = coverSlot,
                    titleY = titleY,
                    backdropBaker = backdropBaker,
                    accent = incomingAccent,
                    morphProgress = { 0f },
                )
            }
            return
        }

        // 2. Deck A (Outgoing track — unified backdrop+cover zooms out into MD3 shape, spins, exits left)
        AutoDjDeckSurface(
            url = transition.outgoingThumbnailUrl,
            coverSlot = coverSlot,
            titleY = titleY,
            slotWidthPx = slotWidthPx,
            slotHeightPx = slotHeightPx,
            backdropBaker = backdropBaker,
            accent = outgoingAccent,
            morph = morphA,
            polyBounds = polyBoundsA,
            discProvider = {
                AutoDjTransitionKinematics
                    .sample(
                        progress = controller.progress.value,
                        durationMs = transition.durationMs,
                        floatAmpFraction = floatAmpFraction,
                    ).deckA
            },
        )

        // 3. Deck B (Incoming track — enters as MD3 disc, expands to full backdrop+cover)
        AutoDjDeckSurface(
            url = transition.incomingThumbnailUrl,
            coverSlot = coverSlot,
            titleY = titleY,
            slotWidthPx = slotWidthPx,
            slotHeightPx = slotHeightPx,
            backdropBaker = backdropBaker,
            accent = incomingAccent,
            morph = morphB,
            polyBounds = polyBoundsB,
            discProvider = {
                AutoDjTransitionKinematics
                    .sample(
                        progress = controller.progress.value,
                        durationMs = transition.durationMs,
                        floatAmpFraction = floatAmpFraction,
                    ).deckB
            },
        )
    }
}

@Composable
private fun AutoDjDeckSurface(
    url: String?,
    coverSlot: Rect,
    titleY: Float?,
    slotWidthPx: Float,
    slotHeightPx: Float,
    backdropBaker: BackdropBaker,
    accent: ArtworkAccent,
    morph: Morph,
    polyBounds: FloatArray,
    discProvider: () -> AutoDjTransitionKinematics.DiscTransform,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val disc = discProvider()
                    if (disc.alpha <= 0.001f) {
                        alpha = 0f
                        return@graphicsLayer
                    }
                    transformOrigin =
                        TransformOrigin(
                            pivotFractionX = coverSlot.center.x / size.width.coerceAtLeast(1f),
                            pivotFractionY = coverSlot.center.y / size.height.coerceAtLeast(1f),
                        )
                    translationX = disc.translationXFraction * slotWidthPx
                    translationY = disc.translationYFraction * slotHeightPx
                    scaleX = disc.scale
                    scaleY = disc.scale
                    rotationZ = disc.rotationDegrees
                    alpha = disc.alpha
                    shape =
                        ViewportToSlotMorphShape(
                            slot = coverSlot,
                            morph = morph,
                            rectBounds = FullBleedUnitSquareBounds,
                            polyBounds = polyBounds,
                            morphProgress = disc.morphProgress,
                        )
                    clip = true
                },
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val feather = discProvider().edgeFeather
                        compositingStrategy =
                            if (feather > 0.001f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                    }.drawWithContent {
                        drawContent()
                        val disc = discProvider()
                        val feather = disc.edgeFeather
                        if (feather <= 0.001f) return@drawWithContent
                        val viewport = Rect(0f, 0f, size.width, size.height)
                        val bounds =
                            lerp(
                                viewport,
                                coverSlot,
                                AutoDjTransitionKinematics.clipBoundsFraction(disc.morphProgress),
                            )
                        val featherPx = minOf(bounds.width, bounds.height) * 0.075f * feather
                        if (featherPx <= 1f) return@drawWithContent

                        // Softly feather all 4 outer edges of the shrinking/expanding frame
                        drawRect(
                            brush =
                                Brush.horizontalGradient(
                                    0f to Color.Black,
                                    1f to Color.Transparent,
                                    startX = bounds.left,
                                    endX = bounds.left + featherPx,
                                ),
                            topLeft = Offset(bounds.left, bounds.top),
                            size = Size(featherPx, bounds.height),
                            blendMode = BlendMode.DstOut,
                        )
                        drawRect(
                            brush =
                                Brush.horizontalGradient(
                                    0f to Color.Transparent,
                                    1f to Color.Black,
                                    startX = bounds.right - featherPx,
                                    endX = bounds.right,
                                ),
                            topLeft = Offset(bounds.right - featherPx, bounds.top),
                            size = Size(featherPx, bounds.height),
                            blendMode = BlendMode.DstOut,
                        )
                        drawRect(
                            brush =
                                Brush.verticalGradient(
                                    0f to Color.Black,
                                    1f to Color.Transparent,
                                    startY = bounds.top,
                                    endY = bounds.top + featherPx,
                                ),
                            topLeft = Offset(bounds.left, bounds.top),
                            size = Size(bounds.width, featherPx),
                            blendMode = BlendMode.DstOut,
                        )
                        drawRect(
                            brush =
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    1f to Color.Black,
                                    startY = bounds.bottom - featherPx,
                                    endY = bounds.bottom,
                                ),
                            topLeft = Offset(bounds.left, bounds.bottom - featherPx),
                            size = Size(bounds.width, featherPx),
                            blendMode = BlendMode.DstOut,
                        )
                    },
        ) {
            AutoDjFullBleedScene(
                url = url,
                coverSlot = coverSlot,
                titleY = titleY,
                backdropBaker = backdropBaker,
                accent = accent,
                morphProgress = { discProvider().morphProgress },
            )
        }
    }
}

@Composable
private fun AutoDjFullBleedScene(
    url: String?,
    coverSlot: Rect,
    titleY: Float?,
    backdropBaker: BackdropBaker,
    accent: ArtworkAccent,
    morphProgress: () -> Float,
) {
    val density = LocalDensity.current
    val baked = backdropBaker.bitmap(url)
    val coverCrop = rememberCoverCrop(url)
    val zoom = remember(url, coverCrop) { cachedCoverZoom(url) }
    val slotWidthDp = with(density) { coverSlot.width.toDp() }
    val slotHeightDp = with(density) { coverSlot.height.toDp() }

    // Layer 1: Full-screen blurred backdrop (skipped once clipped purely inside coverSlot)
    Canvas(modifier = Modifier.fillMaxSize()) {
        if (morphProgress() >= 0.98f) return@Canvas
        if (baked != null) {
            drawImage(
                image = baked,
                srcSize = IntSize(baked.width, baked.height),
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            )
        } else {
            drawRect(
                brush =
                    Brush.verticalGradient(
                        colors =
                            listOf(
                                accent.color.copy(alpha = 0.55f),
                                AutoDjNoirBackdrop,
                            ),
                    ),
            )
        }
    }

    // Layer 2: Sharp artwork positioned at coverSlot, seamlessly fading its top/bottom edges
    // into the backdrop at morphProgress = 0, becoming a crisp solid cover inside the MD3 disc.
    Box(
        modifier =
            Modifier
                .offset { IntOffset(coverSlot.left.roundToInt(), coverSlot.top.roundToInt()) }
                .size(slotWidthDp, slotHeightDp)
                .coverEdgeFade(
                    edge = { AutoDjTransitionKinematics.coverEdgeSolidFraction(morphProgress()) },
                    bottomScrim = { coverCrop?.bottomScrim ?: MinBottomScrim },
                    titleFraction = { titleY?.let { (it - coverSlot.top) / coverSlot.height } ?: 1.06f },
                ),
    ) {
        VibraArtwork(
            url = url,
            shape = RectangleShape,
            sizePx = PlayerArtworkPx,
            placeholderSizePx = SmallArtworkPx,
            contentDescription = null,
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom.scale
                        scaleY = zoom.scale
                        translationX = zoom.shiftX * size.width
                        translationY = zoom.shiftY * size.height
                    },
        )
    }
}

private data class ShapePair(
    val morphA: Morph,
    val boundsA: FloatArray,
    val morphB: Morph,
    val boundsB: FloatArray,
)

private val AutoDjNoirBackdrop = Color(0xFF0E0E11)
