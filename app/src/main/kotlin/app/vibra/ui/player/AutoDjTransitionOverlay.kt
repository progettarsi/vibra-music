/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.player

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import app.vibra.domain.playback.AutoDjVisualTransition
import app.vibra.ui.components.ArtworkAccent
import app.vibra.ui.components.PlayerArtworkPx
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.motion.LiquidMorphShape
import app.vibra.ui.motion.ambientMotionAllowed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pure-Kotlin kinematics for the 4-phase AutoDJ two-disc transition.
 *
 * Normalized timeline `p` in `0f..1f`:
 *  1. `0.00..0.24` — Outgoing cover morphs from full-bleed rectangle into a random MD3 Expressive
 *     shape, slides to the left deck, and eases into spin (`ease-in`).
 *  2. `0.14..0.40` — Once Deck A is compact enough (~58% of Phase 1), Deck B enters from the right
 *     (`ease-in-out`) in a distinct random MD3 Expressive shape, already matched to Deck A's
 *     angular velocity `omega`.
 *  3. `0.40..0.76` — Both discs maintain constant rotation `omega` while drifting with subtle,
 *     phase-offset floating motion.
 *  4. `0.76..1.00` — Deck A exits to the left while Deck B glides to center, expands back to
 *     full-bleed, and eases out its rotation to land upright at exactly `0°`.
 */
object AutoDjTransitionKinematics {
    const val PHASE1_END = 0.24f
    const val PHASE2_START = 0.14f
    const val PHASE2_END = 0.40f
    const val PHASE4_START = 0.76f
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
    )

    @Immutable
    data class Frame(
        val deckA: DiscTransform,
        val deckB: DiscTransform,
        val backdropAlpha: Float,
        val metadataBlurFraction: Float,
        val accentBlend: Float,
    )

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
        val morphA = easeInOutCubic(p1)
        val posEaseA = easeInOutCubic(p1)
        var ax = lerpF(0f, deckAX, posEaseA)
        var ay = lerpF(0f, deckAY, posEaseA)
        var aScale = lerpF(1f, discScale, morphA)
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
                val expandMove = easeInOutCubic(p4)
                val expandShape = easeInOutCubic(((p4 - 0.10f) / 0.90f).coerceIn(0f, 1f))
                bx = lerpF(bx, 0f, expandMove)
                by = lerpF(by, 0f, expandMove)
                bScale = lerpF(bScale, 1f, expandMove)
                morphB = 1f - expandShape
            }
        }

        val angleB = computeSpinAngleB(p, durationSec, spinDegPerSec)

        // ── Backdrop, metadata blur, and accent gradient blend ──────────────────────────────
        val backdropIn = (p / 0.14f).coerceIn(0f, 1f)
        val backdropOut = 1f - ((p - 0.84f) / 0.16f).coerceIn(0f, 1f)
        val backdropAlpha = minOf(backdropIn, backdropOut)

        val blurPhase = ((p - 0.12f) / 0.74f).coerceIn(0f, 1f)
        val metadataBlurFraction = sin(blurPhase * PI.toFloat()).coerceIn(0f, 1f)

        val accentBlend = easeInOutCubic(((p - 0.18f) / 0.64f).coerceIn(0f, 1f))

        return Frame(
            deckA = DiscTransform(ax, ay, aScale, angleA, morphA, aAlpha),
            deckB = DiscTransform(bx, by, bScale, angleB, morphB, bAlpha),
            backdropAlpha = backdropAlpha,
            metadataBlurFraction = metadataBlurFraction,
            accentBlend = accentBlend,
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

    private fun easeInOutCubic(t: Float): Float =
        if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f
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

/**
 * Full-screen AutoDJ two-disc transition overlay drawn above the player cover field and below
 * the interactive controls. Reads animated progress strictly inside draw/graphicsLayer passes
 * to stay smooth at 60/120 fps.
 */
@Composable
internal fun AutoDjTransitionOverlay(
    transition: AutoDjVisualTransition,
    coverSlot: Rect,
    outgoingAccent: ArtworkAccent,
    incomingAccent: ArtworkAccent,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val motionAllowed = ambientMotionAllowed

    // Smooth 16-33 ms service ticks across 60/120 Hz frames without overshoot.
    val smoothProgress =
        animateFloatAsState(
            targetValue = transition.progress.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 48, easing = LinearEasing),
            label = "autoDjSmoothProgress",
        )

    // Pick a distinct random pair of Material 3 Expressive shapes once per transition.
    val (morphA, morphB) =
        remember(transition.transitionId) {
            val rng = Random(transition.transitionId * 31_337L + 17L)
            val idxA = rng.nextInt(AutoDjMd3Polygons.size)
            var idxB = rng.nextInt(AutoDjMd3Polygons.size - 1)
            if (idxB >= idxA) idxB++
            Morph(FullBleedUnitSquare, AutoDjMd3Polygons[idxA]) to
                Morph(FullBleedUnitSquare, AutoDjMd3Polygons[idxB])
        }

    val slotWidthDp = with(density) { coverSlot.width.toDp() }
    val slotHeightDp = with(density) { coverSlot.height.toDp() }
    val slotWidthPx = coverSlot.width.coerceAtLeast(1f)
    val slotHeightPx = coverSlot.height.coerceAtLeast(1f)
    val floatAmpFraction = with(density) { (7.5.dp.toPx() / slotWidthPx).coerceIn(0.01f, 0.035f) }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .graphicsLayer { alpha = visibility().coerceIn(0f, 1f) },
    ) {
        // 1. Dark noir backdrop + subtle dual-track ambient glow visible while discs are shrunk.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val p = smoothProgress.value
                        val frame =
                            AutoDjTransitionKinematics.sample(
                                progress = p,
                                durationMs = transition.durationMs,
                                floatAmpFraction = if (motionAllowed) floatAmpFraction else 0f,
                            )
                        val bgAlpha = frame.backdropAlpha
                        if (bgAlpha <= 0.001f) return@drawBehind

                        drawRect(color = AutoDjNoirBackdrop.copy(alpha = bgAlpha * 0.96f))

                        // Outgoing warm/bottom-left ambient glow
                        drawRect(
                            brush =
                                Brush.radialGradient(
                                    colors =
                                        listOf(
                                            outgoingAccent.color.copy(alpha = 0.32f * bgAlpha),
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
                                            incomingAccent.color.copy(alpha = 0.28f * bgAlpha),
                                            Color.Transparent,
                                        ),
                                    center = Offset(size.width * 0.84f, size.height * 0.22f),
                                    radius = size.width * 0.85f,
                                ),
                        )
                    },
        )

        if (!motionAllowed) {
            // Reduced-motion / battery-saver fallback: clean crossfade over the cover slot.
            Box(
                modifier =
                    Modifier
                        .offset { IntOffset(coverSlot.left.roundToInt(), coverSlot.top.roundToInt()) }
                        .size(slotWidthDp, slotHeightDp)
                        .graphicsLayer { alpha = 1f - smoothProgress.value },
            ) {
                VibraArtwork(
                    url = transition.outgoingThumbnailUrl,
                    shape = RectangleShape,
                    sizePx = PlayerArtworkPx,
                    placeholderSizePx = SmallArtworkPx,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                modifier =
                    Modifier
                        .offset { IntOffset(coverSlot.left.roundToInt(), coverSlot.top.roundToInt()) }
                        .size(slotWidthDp, slotHeightDp)
                        .graphicsLayer { alpha = smoothProgress.value },
            ) {
                VibraArtwork(
                    url = transition.incomingThumbnailUrl,
                    shape = RectangleShape,
                    sizePx = PlayerArtworkPx,
                    placeholderSizePx = SmallArtworkPx,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            return
        }

        // 2. Deck A (Outgoing track — shrinks into MD3 shape, spins up, floats, exits left)
        Box(
            modifier =
                Modifier
                    .offset { IntOffset(coverSlot.left.roundToInt(), coverSlot.top.roundToInt()) }
                    .size(slotWidthDp, slotHeightDp)
                    .graphicsLayer {
                        val disc =
                            AutoDjTransitionKinematics
                                .sample(
                                    progress = smoothProgress.value,
                                    durationMs = transition.durationMs,
                                    floatAmpFraction = floatAmpFraction,
                                ).deckA
                        translationX = disc.translationXFraction * slotWidthPx
                        translationY = disc.translationYFraction * slotHeightPx
                        scaleX = disc.scale
                        scaleY = disc.scale
                        rotationZ = disc.rotationDegrees
                        alpha = disc.alpha
                        shape =
                            if (disc.morphProgress <= 0.002f) {
                                RectangleShape
                            } else {
                                LiquidMorphShape(morphA, disc.morphProgress)
                            }
                        clip = true
                    },
        ) {
            VibraArtwork(
                url = transition.outgoingThumbnailUrl,
                shape = RectangleShape,
                sizePx = PlayerArtworkPx,
                placeholderSizePx = SmallArtworkPx,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 3. Deck B (Incoming track — enters from right at synced spin, floats, centers & expands)
        Box(
            modifier =
                Modifier
                    .offset { IntOffset(coverSlot.left.roundToInt(), coverSlot.top.roundToInt()) }
                    .size(slotWidthDp, slotHeightDp)
                    .graphicsLayer {
                        val disc =
                            AutoDjTransitionKinematics
                                .sample(
                                    progress = smoothProgress.value,
                                    durationMs = transition.durationMs,
                                    floatAmpFraction = floatAmpFraction,
                                ).deckB
                        translationX = disc.translationXFraction * slotWidthPx
                        translationY = disc.translationYFraction * slotHeightPx
                        scaleX = disc.scale
                        scaleY = disc.scale
                        rotationZ = disc.rotationDegrees
                        alpha = disc.alpha
                        shape =
                            if (disc.morphProgress <= 0.002f) {
                                RectangleShape
                            } else {
                                LiquidMorphShape(morphB, disc.morphProgress)
                            }
                        clip = true
                    },
        ) {
            VibraArtwork(
                url = transition.incomingThumbnailUrl,
                shape = RectangleShape,
                sizePx = PlayerArtworkPx,
                placeholderSizePx = SmallArtworkPx,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private val AutoDjNoirBackdrop = Color(0xFF0E0E11)
