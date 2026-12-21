/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import app.vibra.ui.theme.WindowCornerPixels
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import app.vibra.ui.motion.rememberReducedMotion

/**
 * Pure-Kotlin kinematics for the 4-phase AutoDJ two-disc transition ("Cinematic Squircle Fold" +
 * deck-synced staggered horizontal title handoff).
 *
 * Normalized timeline `p` in `0f..1f`:
 *  1. `0.00..0.24` — Outgoing full player (backdrop + cover) folds smoothly from the device's
 *     rounded screen corners into a deep hardware squircle (`Outline.Rounded`) around `coverSlot`,
 *     then blooms seamlessly into a random MD3 Expressive shape as it slides to the left deck and
 *     eases into spin (`C2` smoothstep acceleration to `omega`). Never cuts with sharp 90° corners.
 *  2. `0.14..0.40` — Once Deck A is compact enough, Deck B enters from the right (`C2` ease)
 *     in a distinct random MD3 Expressive shape, already matched to Deck A's angular velocity
 *     `omega`.
 *  3. `0.40..0.74` — Both discs maintain constant rotation `omega` over a live dual-track blurred
 *     atmospheric backdrop while drifting with subtle, phase-offset floating motion. Around the
 *     musical commit point (`p ≈ 0.49`), the outgoing title & artist glide left behind a clean
 *     masked boundary and the incoming title & artist glide in from the right with a tight
 *     ~75 ms Title → Artist stagger.
 *  4. `0.74..1.00` — Deck A exits to the left while Deck B glides to center, relaxes its MD3
 *     petals back into a soft squircle, expands smoothly to the device's screen corners, and
 *     eases out its rotation (`C2`) to land upright at exactly `0°`.
 */
object AutoDjTransitionKinematics {
    const val PHASE1_END = 0.24f
    const val PHASE2_START = 0.14f
    const val PHASE2_END = 0.40f
    const val PHASE4_START = 0.74f
    const val DEFAULT_SPIN_DEG_PER_SEC = 16f
    const val DEFAULT_DISC_SCALE = 0.74f

    /** Normalized morph point where bounds finish settling into `coverSlot`. */
    const val BOUNDS_SETTLE_MORPH = 0.70f

    /**
     * Normalized morph point where the container is already compact and square (`ratio ≈ 1.04`)
     * with deep rounded corners (`SQUIRCLE_CORNER_RATIO`), allowing a sub-pixel continuous handoff
     * from hardware `Outline.Rounded` into `Morph(RoundedUnitSquare, md3Polygon)`.
     */
    const val POLYGON_MORPH_START = 0.58f

    /** Target corner radius fraction (`0.36 * minDim`) bridging `RoundRect` and `RoundedUnitSquare`. */
    const val SQUIRCLE_CORNER_RATIO = 0.36f

    @Immutable
    data class DiscTransform(
        val translationXFraction: Float,
        val translationYFraction: Float,
        val scale: Float,
        val rotationDegrees: Float,
        val morphProgress: Float,
        val alpha: Float,
        val rimHighlightAlpha: Float = 0f,
    )

    /** Per-line transform for the deck-synced staggered horizontal title/artist handoff. */
    @Immutable
    data class TextLineTransform(
        val alpha: Float,
        val translationXDp: Float,
        val scale: Float,
    )

    @Immutable
    data class TitleLayerTransform(
        val title: TextLineTransform,
        val artist: TextLineTransform,
    ) {
        val maxAlpha: Float get() = maxOf(title.alpha, artist.alpha)
    }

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

    @Immutable
    data class PolygonFitTransform(
        val scaleX: Float,
        val scaleY: Float,
        val translateX: Float,
        val translateY: Float,
    )

    /**
     * Normalizes any [coverSlot] (including tall portrait videoclip slots) into a canonical square
     * disc slot, top-aligned in portrait so `1080×1080` song slots and `1080×1512` video slots
     * produce the exact same disc frame with zero jump when crossing Song ↔ Video mid-spin.
     */
    fun squareDiscSlot(coverSlot: Rect): Rect {
        val side = minOf(coverSlot.width, coverSlot.height).coerceAtLeast(1f)
        val left = coverSlot.left + (coverSlot.width - side) * 0.5f
        val top = coverSlot.top
        return Rect(left, top, left + side, top + side)
    }

    /**
     * Scale factor applied to the fixed square [discSlot] artwork around top-center so that at
     * `morphProgress == 0` a tall videoclip [coverSlot] matches `FlyingCover`'s tall
     * `ContentScale.Crop` pixel-for-pixel, then relaxes smoothly to `1f` by [BOUNDS_SETTLE_MORPH]
     * — guaranteeing zero mid-spin jump when [coverSlot] flips Song ↔ Video at `p = 0.49`.
     */
    fun discArtworkScale(
        coverSlot: Rect,
        discSlot: Rect,
        morphProgress: Float,
    ): Float {
        if (coverSlot.height <= discSlot.height + 1f) return 1f
        val expandRatio = coverSlot.height / discSlot.height.coerceAtLeast(1f)
        return 1f + (expandRatio - 1f) * (1f - clipBoundsFraction(morphProgress))
    }

    /**
     * Computes the transform mapping a polygon bounding box `[polyLeft, polyTop, polyRight, polyBottom]`
     * into [bounds]. At `polyFraction == 0` it matches `Outline.Rounded(bounds)` to 0.00 px; at
     * `polyFraction == 1` it guarantees 100% isotropic uniform scaling (`scaleX == scaleY`)
     * centered in [bounds] even for odd-sided MD3 polygons like `Cookie7Sided` / `Cookie9Sided`.
     */
    fun polygonFitTransform(
        bounds: Rect,
        polyLeft: Float,
        polyTop: Float,
        polyRight: Float,
        polyBottom: Float,
        polyFraction: Float,
    ): PolygonFitTransform {
        val bw = (polyRight - polyLeft).coerceAtLeast(1e-3f)
        val bh = (polyBottom - polyTop).coerceAtLeast(1e-3f)
        val rawScaleX = bounds.width / bw
        val rawScaleY = bounds.height / bh
        val uniformScale = minOf(rawScaleX, rawScaleY)
        val t = polyFraction.coerceIn(0f, 1f)
        val sx = rawScaleX + (uniformScale - rawScaleX) * t
        val sy = rawScaleY + (uniformScale - rawScaleY) * t
        val tx = bounds.left + (bounds.width - bw * sx) * 0.5f
        val ty = bounds.top + (bounds.height - bh * sy) * 0.5f
        return PolygonFitTransform(scaleX = sx, scaleY = sy, translateX = tx, translateY = ty)
    }

    /**
     * Bounds shrink/expand progression (`0` = full viewport, `1` = `discSlot`).
     * Reaches ~96% by [POLYGON_MORPH_START] so MD3 polygon petals bloom on a near-square frame
     * without vertical stretching.
     */
    fun clipBoundsFraction(morphProgress: Float): Float =
        smootherstep((morphProgress / BOUNDS_SETTLE_MORPH).coerceIn(0f, 1f))

    /**
     * MD3 polygon morph progression (`0` = deep squircle matching `Outline.Rounded`, `1` = full
     * MD3 Expressive shape). Stays at `0` for `m <= POLYGON_MORPH_START` so the entire early fold
     * and late expansion run on 100% hardware-analytical `Outline.Rounded`.
     */
    fun clipPolygonFraction(morphProgress: Float): Float =
        smootherstep(((morphProgress - POLYGON_MORPH_START) / (1f - POLYGON_MORPH_START)).coerceIn(0f, 1f))

    /**
     * Continuous corner-radius `(rx, ry)` in pixels for the hardware `Outline.Rounded` stage
     * (`0 < m <= POLYGON_MORPH_START`). Interpolates smoothly from the physical device screen
     * corners (or a gentle soft ramp on square displays) to an exact sub-pixel match with
     * `RoundedUnitSquare` (`0.36 * bounds.width`, `0.36 * bounds.height`) at `POLYGON_MORPH_START`,
     * guaranteeing zero curvature snap on any screen aspect ratio (16:9, 21:9, foldables).
     */
    fun cornerRadiiPx(
        morphProgress: Float,
        boundsWidth: Float,
        boundsHeight: Float,
        deviceCornerPx: Float,
        minDetachedCornerPx: Float,
    ): CornerRadius {
        val m = morphProgress.coerceIn(0f, 1f)
        if (m <= 0.001f) {
            val r = deviceCornerPx.coerceAtLeast(0f)
            return CornerRadius(r, r)
        }
        val safeW = boundsWidth.coerceAtLeast(1f)
        val safeH = boundsHeight.coerceAtLeast(1f)
        val minDim = minOf(safeW, safeH)
        val minTarget = minDim * SQUIRCLE_CORNER_RATIO
        val baseCorner = deviceCornerPx.coerceIn(0f, minTarget)
        val detachedFloor = maxOf(baseCorner, minDetachedCornerPx.coerceIn(0f, minTarget))

        // On flat/square displays (deviceCornerPx == 0), gently round 0 -> detachedFloor over
        // the first 5% while bounds are still within ~1-2 px of screen edges (no snap, no 90 deg cut).
        val detachBlend = smootherstep((m / 0.05f).coerceIn(0f, 1f))
        val startCorner = lerpF(baseCorner, detachedFloor, detachBlend)
        val foldBlend = smootherstep((m / POLYGON_MORPH_START).coerceIn(0f, 1f))
        val circularR = lerpF(startCorner, minTarget, foldBlend)

        // Blend independently toward (width * ratio, height * ratio) only in the final approach to
        // POLYGON_MORPH_START (when bounds are already near-square) for a 0.00 px handoff to Morph.
        val handoffBlend = smootherstep(((m - 0.36f) / (POLYGON_MORPH_START - 0.36f)).coerceIn(0f, 1f))
        val rx = lerpF(circularR, safeW * SQUIRCLE_CORNER_RATIO, handoffBlend).coerceIn(0f, safeW * 0.49f)
        val ry = lerpF(circularR, safeH * SQUIRCLE_CORNER_RATIO, handoffBlend).coerceIn(0f, safeH * 0.49f)
        return CornerRadius(rx, ry)
    }

    /**
     * Smoothly transitions the cover artwork from its seamless bottom-faded player state (`0`) to
     * a crisp, fully opaque disc interior (`1`) as the container settles around `coverSlot`.
     */
    fun coverEdgeSolidFraction(morphProgress: Float): Float =
        smootherstep(((morphProgress - 0.42f) / 0.30f).coerceIn(0f, 1f))

    /**
     * AutoDJ surfaces stay strictly borderless (no perimeter stroke or rim highlight during fold,
     * spin, or expand) so the floating MD3 discs sit cleanly over the blurred atmospheric stage.
     */
    fun computeRimHighlightAlpha(morphProgress: Float): Float = 0f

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
            // Integral of omega * smoothstep(u / t1) du = omega * t1 * (s^3 - 0.5 * s^4):
            // C2-continuous zero-jerk ramp from 0 to omega across Phase 1.
            val s = t / t1
            val s3 = s * s * s
            return spinDegPerSec * t1 * (s3 - 0.5f * s3 * s)
        }
        val angleAtT1 = 0.5f * spinDegPerSec * t1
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

        // Integral of omega * (1 - smoothstep(u / t4Dur)) du over [0, t4Dur] = 0.5 * omega * t4Dur:
        // C2-continuous zero-jerk deceleration from omega to 0, landing upright at exactly 0 deg.
        val decelTotal = 0.5f * spinDegPerSec * t4Dur
        if (t <= t4Start) {
            return -decelTotal - spinDegPerSec * (t4Start - t)
        }
        val s = ((t - t4Start) / t4Dur).coerceIn(0f, 1f)
        val s3 = s * s * s
        val swept = spinDegPerSec * t4Dur * (s - s3 + 0.5f * s3 * s)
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
        val safeDurationMs = durationMs.coerceAtLeast(1_000L)
        val durationSec = safeDurationMs / 1_000f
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
        val moveEaseA = smootherstep(p1)
        var ax = lerpF(0f, deckAX, moveEaseA)
        var ay = lerpF(0f, deckAY, moveEaseA)
        var aScale = lerpF(1f, discScale, moveEaseA)
        var aAlpha = 1f

        val floatEnvA =
            smootherstep(((p - 0.18f) / 0.14f).coerceIn(0f, 1f)) *
                (1f - smootherstep(((p - 0.70f) / 0.12f).coerceIn(0f, 1f)))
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
            aAlpha = 1f - smootherstep(((p4 - 0.48f) / 0.52f).coerceIn(0f, 1f))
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
            val enterEase = smootherstep(p2)
            bx = lerpF(1.04f, deckBX, enterEase)
            by = lerpF(deckBY - 0.05f, deckBY, enterEase)
            bScale = lerpF(discScale * 0.84f, discScale, enterEase)
            bAlpha = smootherstep((p2 / 0.48f).coerceIn(0f, 1f))

            val floatEnvB =
                smootherstep(((p - 0.34f) / 0.14f).coerceIn(0f, 1f)) *
                    (1f - smootherstep(((p - 0.68f) / 0.10f).coerceIn(0f, 1f)))
            if (floatEnvB > 0f && floatAmpFraction > 0f) {
                val amp = floatAmpFraction * floatEnvB
                bx += amp * (sin(timeSec * 1.05f + 2.2f) * 0.72f + sin(timeSec * 2.05f) * 0.28f)
                by += amp * (cos(timeSec * 1.18f + 3.1f) * 0.78f + cos(timeSec * 1.75f) * 0.22f)
                bScale *= 1f + 0.014f * floatEnvB * cos(timeSec * 1.28f + 1.4f)
            }

            if (p4 > 0f) {
                val expandMove = smootherstep(p4)
                bx = lerpF(bx, 0f, expandMove)
                by = lerpF(by, 0f, expandMove)
                bScale = lerpF(bScale, 1f, expandMove)
                morphB = 1f - p4
            }
        }

        val angleB = computeSpinAngleB(p, durationSec, spinDegPerSec)

        // ── Live atmospheric dual-track backdrop depth envelope & accent blend ──────────────
        val backdropIn = smootherstep((p / 0.10f).coerceIn(0f, 1f))
        val backdropOut = smootherstep(((1f - p) / 0.10f).coerceIn(0f, 1f))
        val backdropAlpha = minOf(backdropIn, backdropOut)

        val blurPhase = ((p - 0.12f) / 0.74f).coerceIn(0f, 1f)
        val metadataBlurFraction = sin(blurPhase * PI.toFloat()).coerceIn(0f, 1f)

        // ── Deck-synced staggered horizontal title handoff (Option A) ───────────────────────
        // Anchored in real milliseconds so a 12 s mix stays just as crisp (~850 ms) as a 6.5 s mix,
        // while still clamping cleanly inside Phase 3 for very short transitions.
        val outSpan = (420f / safeDurationMs).coerceIn(0.055f, 0.16f)
        val inSpan = (480f / safeDurationMs).coerceIn(0.065f, 0.18f)
        val stagger = (75f / safeDurationMs).coerceIn(0.010f, 0.030f)
        val commitCenter = 0.49f
        val outTitleStart = (commitCenter - outSpan).coerceAtLeast(0.24f)
        val outArtistStart = outTitleStart + stagger
        // Incoming enters only after outgoing has faded ~75% so the two titles never ghost over each other.
        val inTitleStart = (commitCenter - outSpan * 0.25f).coerceAtLeast(outTitleStart + outSpan * 0.65f)
        val inArtistStart = inTitleStart + stagger

        val outTitleT = smootherstep(((p - outTitleStart) / outSpan).coerceIn(0f, 1f))
        val outArtistT = smootherstep(((p - outArtistStart) / outSpan).coerceIn(0f, 1f))
        val inTitleT = smootherstep(((p - inTitleStart) / inSpan).coerceIn(0f, 1f))
        val inArtistT = smootherstep(((p - inArtistStart) / inSpan).coerceIn(0f, 1f))

        val outgoingTitle =
            TitleLayerTransform(
                title =
                    TextLineTransform(
                        alpha = 1f - outTitleT,
                        translationXDp = -22f * outTitleT,
                        scale = lerpF(1f, 0.985f, outTitleT),
                    ),
                artist =
                    TextLineTransform(
                        alpha = 1f - outArtistT,
                        translationXDp = -17f * outArtistT,
                        scale = lerpF(1f, 0.990f, outArtistT),
                    ),
            )

        val incomingTitle =
            TitleLayerTransform(
                title =
                    TextLineTransform(
                        alpha = inTitleT,
                        translationXDp = 22f * (1f - inTitleT),
                        scale = lerpF(0.985f, 1f, inTitleT),
                    ),
                artist =
                    TextLineTransform(
                        alpha = inArtistT,
                        translationXDp = 17f * (1f - inArtistT),
                        scale = lerpF(0.990f, 1f, inArtistT),
                    ),
            )

        val accentBlend = smootherstep(((p - 0.18f) / 0.64f).coerceIn(0f, 1f))

        return Frame(
            deckA = DiscTransform(ax, ay, aScale, angleA, morphA, aAlpha, computeRimHighlightAlpha(morphA)),
            deckB = DiscTransform(bx, by, bScale, angleB, morphB, bAlpha, computeRimHighlightAlpha(morphB)),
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
 * Vsync-locked (60/120 Hz) progress synthesizer with smooth phase-lock toward the authoritative
 * playback progress emitted by `MusicService`. Eliminates 32 ms coroutine-tick micro-stutters and
 * velocity hitches while staying strictly synced to audio playback across pause, resume, fast
 * smart-commit ramps, and backward seeks.
 */
internal class AutoDjProgressClock {
    var value: Float = 0f
        private set
    var velocityPerSec: Float = 0f
        private set

    private var lastTarget: Float = 0f
    private var lastSyncNanos: Long = -1L
    private var observedRatePerSec: Float = 0f
    private var nominalRatePerSec: Float = 1f / 6.5f
    private var paused: Boolean = false
    private var lastFrameNanos: Long = -1L

    val isIdlePaused: Boolean
        get() = paused && abs(value - lastTarget) <= SETTLE_EPSILON

    fun reset(
        initialProgress: Float,
        durationMs: Long,
        paused: Boolean,
        nowNanos: Long,
    ) {
        val p = initialProgress.coerceIn(0f, 1f)
        value = p
        lastTarget = p
        lastSyncNanos = nowNanos
        lastFrameNanos = nowNanos
        nominalRatePerSec = 1f / (durationMs.coerceAtLeast(1_000L) / 1_000f)
        observedRatePerSec = if (paused) 0f else nominalRatePerSec
        velocityPerSec = observedRatePerSec
        this.paused = paused
    }

    fun onServiceSample(
        targetProgress: Float,
        durationMs: Long,
        paused: Boolean,
        nowNanos: Long,
    ) {
        val target = targetProgress.coerceIn(0f, 1f)
        val wasPaused = this.paused
        nominalRatePerSec = 1f / (durationMs.coerceAtLeast(1_000L) / 1_000f)
        this.paused = paused

        if (wasPaused && !paused) {
            // Reset frame anchor on resume so the first frame after a long pause does not jump.
            lastFrameNanos = nowNanos
            observedRatePerSec = nominalRatePerSec
        } else if (paused) {
            observedRatePerSec = 0f
        } else if (lastSyncNanos > 0L && nowNanos > lastSyncNanos) {
            val dtSec = (nowNanos - lastSyncNanos) / 1_000_000_000f
            val dp = target - lastTarget
            if (dtSec >= 0.008f) {
                val instantRate = dp / dtSec
                observedRatePerSec =
                    when {
                        // Fast smart-commit ramp (e.g. skip mid-mix): track accelerated rate immediately.
                        instantRate > nominalRatePerSec * 1.35f -> instantRate.coerceAtMost(8f)
                        // Backward seek during transition: track reverse motion.
                        instantRate < -0.05f -> instantRate.coerceAtLeast(-8f)
                        // Standard forward crossfade: lock to nominal rate so 32 ms timer jitter
                        // never modulates visual speed.
                        else -> nominalRatePerSec
                    }
            }
        }

        lastTarget = target
        lastSyncNanos = nowNanos
    }

    /**
     * Advances [value] to [frameNanos]. Returns `true` if [value] changed.
     */
    fun step(frameNanos: Long): Boolean {
        if (lastFrameNanos < 0L) {
            lastFrameNanos = frameNanos
            return false
        }
        val dtSec = ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastFrameNanos = frameNanos
        if (dtSec <= 0f) return false

        val prev = value
        if (paused) {
            val error = lastTarget - prev
            if (abs(error) <= SETTLE_EPSILON) {
                value = lastTarget
                velocityPerSec = 0f
                return value != prev
            }
            val factor = 1f - exp(-PAUSE_SETTLE_GAIN * dtSec)
            value = (prev + error * factor).coerceIn(0f, 1f)
            velocityPerSec = (value - prev) / dtSec
            return true
        }

        val activeRate = observedRatePerSec
        val sinceSyncSec =
            if (lastSyncNanos > 0L) {
                ((frameNanos - lastSyncNanos) / 1_000_000_000f).coerceIn(0f, MAX_EXTRAPOLATION_SEC)
            } else {
                0f
            }
        val predictedTarget = (lastTarget + activeRate * sinceSyncSec).coerceIn(0f, 1f)
        val feedForward = activeRate * dtSec
        val error = predictedTarget - (prev + feedForward)
        val gain = if (abs(error) > 0.12f) FAST_CORRECTION_GAIN else PHASE_LOCK_GAIN
        val correction = error * (1f - exp(-gain * dtSec))
        val next = (prev + feedForward + correction).coerceIn(0f, 1f)

        // Prevent micro-regressions during normal forward playback when a jittered sample lands early.
        value = if (activeRate > 0f && lastTarget >= prev - 0.015f) maxOf(prev, next) else next
        velocityPerSec = (value - prev) / dtSec
        return value != prev
    }

    companion object {
        private const val MAX_EXTRAPOLATION_SEC = 0.14f
        private const val PHASE_LOCK_GAIN = 10f
        private const val FAST_CORRECTION_GAIN = 24f
        private const val PAUSE_SETTLE_GAIN = 18f
        private const val SETTLE_EPSILON = 1e-4f
    }
}

/**
 * UI-owned visual controller for AutoDJ transitions. Synthesizes smooth 60/120 Hz vsync progress
 * in a [FloatState] so draw/graphicsLayer passes update without recomposing `VibraPlayerSheet`,
 * caches per-frame kinematics sampling, and drives velocity-preserving reverse/settle handoffs.
 */
@Stable
internal class AutoDjVisualController {
    var renderedTransition by mutableStateOf<AutoDjVisualTransition?>(null)
    val isVisible: Boolean get() = renderedTransition != null

    private val progressState = mutableFloatStateOf(0f)
    val progress: FloatState get() = progressState
    val overlayAlpha = Animatable(1f)

    private var cachedWithFloatProgress = Float.NaN
    private var cachedWithFloatDurationMs = -1L
    private var cachedWithFloatAmp = Float.NaN
    private var cachedWithFloatFrame: AutoDjTransitionKinematics.Frame? = null

    private var cachedNoFloatProgress = Float.NaN
    private var cachedNoFloatDurationMs = -1L
    private var cachedNoFloatFrame: AutoDjTransitionKinematics.Frame? = null

    internal fun setProgress(value: Float) {
        progressState.floatValue = value.coerceIn(0f, 1f)
    }

    fun sampleFrame(
        durationMs: Long,
        floatAmpFraction: Float,
    ): AutoDjTransitionKinematics.Frame {
        val p = progressState.floatValue
        if (floatAmpFraction <= 0f) {
            val cached = cachedNoFloatFrame
            if (cached != null && p == cachedNoFloatProgress && durationMs == cachedNoFloatDurationMs) {
                return cached
            }
            return AutoDjTransitionKinematics.sample(
                progress = p,
                durationMs = durationMs,
                floatAmpFraction = 0f,
            ).also {
                cachedNoFloatProgress = p
                cachedNoFloatDurationMs = durationMs
                cachedNoFloatFrame = it
            }
        }
        val cached = cachedWithFloatFrame
        if (cached != null &&
            p == cachedWithFloatProgress &&
            durationMs == cachedWithFloatDurationMs &&
            floatAmpFraction == cachedWithFloatAmp
        ) {
            return cached
        }
        return AutoDjTransitionKinematics.sample(
            progress = p,
            durationMs = durationMs,
            floatAmpFraction = floatAmpFraction,
        ).also {
            cachedWithFloatProgress = p
            cachedWithFloatDurationMs = durationMs
            cachedWithFloatAmp = floatAmpFraction
            cachedWithFloatFrame = it
        }
    }
}

@Composable
internal fun rememberAutoDjVisualController(
    transitionFlow: StateFlow<AutoDjVisualTransition>,
): AutoDjVisualController {
    val controller = remember { AutoDjVisualController() }
    val animationsDisabled = rememberReducedMotion()

    LaunchedEffect(transitionFlow, animationsDisabled) {
        val clock = AutoDjProgressClock()
        var frameLoopJob: Job? = null
        var resolutionJob: Job? = null
        var handledResolutionForId = -1L

        fun ensureFrameLoopRunning() {
            if (animationsDisabled || frameLoopJob?.isActive == true) return
            frameLoopJob =
                launch {
                    while (isActive) {
                        val keepRunning =
                            withFrameNanos { frameNanos ->
                                if (clock.step(frameNanos)) {
                                    controller.setProgress(clock.value)
                                }
                                !clock.isIdlePaused
                            }
                        if (!keepRunning) break
                    }
                }
        }

        transitionFlow.collect { t ->
            if (t.active) {
                val target = t.progress.coerceIn(0f, 1f)
                val nowNanos = System.nanoTime()
                val current = controller.renderedTransition
                if (current == null || current.transitionId != t.transitionId) {
                    resolutionJob?.cancel()
                    resolutionJob = null
                    frameLoopJob?.cancel()
                    frameLoopJob = null
                    handledResolutionForId = -1L
                    controller.overlayAlpha.snapTo(1f)
                    clock.reset(
                        initialProgress = target,
                        durationMs = t.durationMs,
                        paused = t.paused,
                        nowNanos = nowNanos,
                    )
                    controller.setProgress(clock.value)
                    controller.renderedTransition = t
                    if (!animationsDisabled && !t.paused) {
                        ensureFrameLoopRunning()
                    }
                } else {
                    if (current.outgoingMediaId != t.outgoingMediaId ||
                        current.incomingMediaId != t.incomingMediaId ||
                        current.outgoingTitle != t.outgoingTitle ||
                        current.incomingTitle != t.incomingTitle ||
                        current.durationMs != t.durationMs
                    ) {
                        controller.renderedTransition = t
                    }
                    if (animationsDisabled) {
                        controller.setProgress(target)
                    } else {
                        clock.onServiceSample(
                            targetProgress = target,
                            durationMs = t.durationMs,
                            paused = t.paused,
                            nowNanos = nowNanos,
                        )
                        if (!clock.isIdlePaused) {
                            ensureFrameLoopRunning()
                        }
                    }
                }
            } else {
                val current = controller.renderedTransition ?: return@collect
                if (t.approaching && t.transitionId == 0L) return@collect
                if (handledResolutionForId == current.transitionId) return@collect

                handledResolutionForId = current.transitionId
                frameLoopJob?.cancel()
                frameLoopJob = null
                resolutionJob?.cancel()

                val resolution =
                    if (t.transitionId == current.transitionId) {
                        t.resolution
                    } else {
                        AutoDjTransitionResolution.ABORTED
                    }
                val startProgress = controller.progress.value
                val nominalRate = 1f / (current.durationMs.coerceAtLeast(1_000L) / 1_000f)
                val carryVelocity = clock.velocityPerSec

                resolutionJob =
                    launch {
                        when (resolution) {
                            AutoDjTransitionResolution.REVERSE_TO_OUTGOING -> {
                                if (animationsDisabled) {
                                    controller.setProgress(0f)
                                } else {
                                    animate(
                                        initialValue = startProgress,
                                        targetValue = 0f,
                                        initialVelocity = carryVelocity.coerceIn(-1.5f, 0.4f),
                                        animationSpec = spring(dampingRatio = 1f, stiffness = 105f),
                                    ) { value, _ ->
                                        controller.setProgress(value)
                                    }
                                }
                                controller.renderedTransition = null
                            }

                            AutoDjTransitionResolution.COMPLETED,
                            AutoDjTransitionResolution.SETTLE_TO_INCOMING,
                            -> {
                                if (startProgress < 0.999f) {
                                    if (animationsDisabled) {
                                        controller.setProgress(1f)
                                    } else {
                                        animate(
                                            initialValue = startProgress,
                                            targetValue = 1f,
                                            initialVelocity = carryVelocity.coerceIn(nominalRate, 6f),
                                            animationSpec = spring(dampingRatio = 1f, stiffness = 200f),
                                        ) { value, _ ->
                                            controller.setProgress(value)
                                        }
                                    }
                                }
                                controller.setProgress(1f)
                                controller.renderedTransition = null
                                controller.setProgress(0f)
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
                                controller.setProgress(0f)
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

/**
 * Deeply rounded unit squircle matching [AutoDjTransitionKinematics.SQUIRCLE_CORNER_RATIO] so the
 * transition from hardware `Outline.Rounded` into `Morph(RoundedUnitSquare, md3Polygon)` at
 * [AutoDjTransitionKinematics.POLYGON_MORPH_START] is geometrically continuous with zero sharp
 * corners or curvature snap.
 */
private val RoundedUnitSquare: RoundedPolygon by lazy {
    RoundedPolygon.rectangle(
        width = 1f,
        height = 1f,
        centerX = 0.5f,
        centerY = 0.5f,
        rounding =
            CornerRounding(
                radius = AutoDjTransitionKinematics.SQUIRCLE_CORNER_RATIO,
                smoothing = 0.10f,
            ),
    )
}

private val RoundedUnitSquareBounds: FloatArray by lazy { RoundedUnitSquare.calculateBounds() }

private val AutoDjMd3PolygonBounds: List<FloatArray> by lazy {
    AutoDjMd3Polygons.map { it.calculateBounds() }
}

/**
 * Per-deck clip-shape & rim-border cache for the Cinematic Squircle Fold:
 * - At rest (`morphProgress <= 0.001`): returns [RectangleShape] (clip disabled).
 * - Squircle fold (`0.001 < m <= POLYGON_MORPH_START`): emits 100% hardware-analytical
 *   [Outline.Rounded] (`CircularRRectOp`), continuously growing from the device's physical screen
 *   corners to [AutoDjTransitionKinematics.SQUIRCLE_CORNER_RATIO] — zero sharp 90° corners and
 *   zero `SWPathRenderer` CPU rasterization!
 * - Polygon bloom (`POLYGON_MORPH_START < m < 0.999`): cycles a 4-slot ring buffer of
 *   `android.graphics.Path` + reusable `Matrix` to morph the rounded squircle into the MD3 disc
 *   with zero native allocations per frame.
 * - Settled disc (`m >= 0.999`, Phases 2 & 3): returns a memoized [Shape] reused verbatim across
 *   every rotation frame so Skia hits its cached clip path.
 */
private class DeckMorphShapeCache(
    private val slot: Rect,
    private val morph: Morph,
    private val rectBounds: FloatArray,
    private val polyBounds: FloatArray,
    private val deviceCornerPx: Float,
    private val minDetachedCornerPx: Float,
) {
    private var settledComposePath: Path? = null
    private var settledOutline: Outline? = null

    private fun ensureSettledPath(): Path {
        settledComposePath?.let { return it }
        val androidPath = morph.toPath(1f, android.graphics.Path())
        applyPolygonFitToMatrix(
            matrix = scratchMatrix,
            bounds = slot,
            polyLeft = polyBounds[0],
            polyTop = polyBounds[1],
            polyRight = polyBounds[2],
            polyBottom = polyBounds[3],
            polyFraction = 1f,
        )
        androidPath.transform(scratchMatrix)
        return androidPath.asComposePath().also {
            settledComposePath = it
            settledOutline = Outline.Generic(it)
        }
    }

    private val settledShape: Shape =
        object : Shape {
            override fun createOutline(
                size: Size,
                layoutDirection: LayoutDirection,
                density: Density,
            ): Outline {
                ensureSettledPath()
                return settledOutline!!
            }
        }

    private val ringAndroidPaths = Array(4) { android.graphics.Path() }
    private val ringComposePaths = Array(4) { ringAndroidPaths[it].asComposePath() }
    private val scratchMatrix = android.graphics.Matrix()
    private var ringCursor = 0
    private var lastDynamicPath: Path? = null

    private var activeMorphProgress = 0f
    private var lastSubmittedMorph = Float.NaN
    private var shapeToggle = false

    private val dynamicShapeA = DynamicMorphShape()
    private val dynamicShapeB = DynamicMorphShape()

    fun shapeFor(morphProgress: Float): Shape {
        if (morphProgress <= 0.001f) {
            lastSubmittedMorph = 0f
            return RectangleShape
        }
        if (morphProgress >= 0.999f) {
            lastSubmittedMorph = 1f
            return settledShape
        }
        val quantized = (morphProgress * 1000f).roundToInt() / 1000f
        if (quantized != lastSubmittedMorph) {
            lastSubmittedMorph = quantized
            activeMorphProgress = morphProgress
            shapeToggle = !shapeToggle
        }
        return if (shapeToggle) dynamicShapeA else dynamicShapeB
    }

    /**
     * Draws a crisp inner frosted specular hairline matching the exact current contour (zero FBO,
     * zero path rebuild). Because this draws inside the clipped `graphicsLayer`, an outer-half
     * clipped `2.5 dp` stroke produces a clean `1.25 dp` inner rim with flawless anti-aliasing.
     */
    fun drawRimHighlight(
        scope: DrawScope,
        morphProgress: Float,
        rimAlpha: Float,
        stroke: Stroke,
    ) {
        if (rimAlpha <= 0.002f || morphProgress <= 0.001f) return
        val size = scope.size
        if (size.width <= 1f || size.height <= 1f) return
        val color = Color.White.copy(alpha = (0.20f * rimAlpha).coerceIn(0f, 1f))

        if (morphProgress >= 0.999f) {
            scope.drawPath(path = ensureSettledPath(), color = color, style = stroke)
            return
        }

        val polyT = AutoDjTransitionKinematics.clipPolygonFraction(morphProgress)
        if (polyT <= 0.001f) {
            val viewport = Rect(0f, 0f, size.width, size.height)
            val bounds = lerp(viewport, slot, AutoDjTransitionKinematics.clipBoundsFraction(morphProgress))
            if (bounds.width <= 1f || bounds.height <= 1f) return
            val cornerRadius =
                AutoDjTransitionKinematics.cornerRadiiPx(
                    morphProgress = morphProgress,
                    boundsWidth = bounds.width,
                    boundsHeight = bounds.height,
                    deviceCornerPx = deviceCornerPx,
                    minDetachedCornerPx = minDetachedCornerPx,
                )
            scope.drawRoundRect(
                color = color,
                topLeft = Offset(bounds.left, bounds.top),
                size = Size(bounds.width, bounds.height),
                cornerRadius = cornerRadius,
                style = stroke,
            )
            return
        }

        val path = lastDynamicPath ?: return
        scope.drawPath(path = path, color = color, style = stroke)
    }

    private inner class DynamicMorphShape : Shape {
        override fun createOutline(
            size: Size,
            layoutDirection: LayoutDirection,
            density: Density,
        ): Outline {
            if (size.width <= 1f || size.height <= 1f) {
                return Outline.Rectangle(Rect.Zero)
            }
            val m = activeMorphProgress
            val viewport = Rect(0f, 0f, size.width, size.height)
            val bounds = lerp(viewport, slot, AutoDjTransitionKinematics.clipBoundsFraction(m))
            val polyT = AutoDjTransitionKinematics.clipPolygonFraction(m)
            if (polyT <= 0.001f) {
                val cornerRadius =
                    AutoDjTransitionKinematics.cornerRadiiPx(
                        morphProgress = m,
                        boundsWidth = bounds.width,
                        boundsHeight = bounds.height,
                        deviceCornerPx = deviceCornerPx,
                        minDetachedCornerPx = minDetachedCornerPx,
                    )
                lastDynamicPath = null
                return Outline.Rounded(
                    RoundRect(
                        left = bounds.left,
                        top = bounds.top,
                        right = bounds.right,
                        bottom = bounds.bottom,
                        cornerRadius = cornerRadius,
                    ),
                )
            }
            val idx = ringCursor
            ringCursor = (ringCursor + 1) and 3
            val androidPath = ringAndroidPaths[idx]
            androidPath.rewind()
            morph.toPath(polyT, androidPath)

            val b0 = rectBounds[0] + (polyBounds[0] - rectBounds[0]) * polyT
            val b1 = rectBounds[1] + (polyBounds[1] - rectBounds[1]) * polyT
            val b2 = rectBounds[2] + (polyBounds[2] - rectBounds[2]) * polyT
            val b3 = rectBounds[3] + (polyBounds[3] - rectBounds[3]) * polyT
            applyPolygonFitToMatrix(
                matrix = scratchMatrix,
                bounds = bounds,
                polyLeft = b0,
                polyTop = b1,
                polyRight = b2,
                polyBottom = b3,
                polyFraction = polyT,
            )
            androidPath.transform(scratchMatrix)
            val composePath = ringComposePaths[idx]
            lastDynamicPath = composePath
            return Outline.Generic(composePath)
        }
    }
}

/**
 * Writes the exact same isotropic-fit transform as [AutoDjTransitionKinematics.polygonFitTransform]
 * directly into [matrix] with zero per-frame object allocations (120 Hz compliant).
 */
private fun applyPolygonFitToMatrix(
    matrix: android.graphics.Matrix,
    bounds: Rect,
    polyLeft: Float,
    polyTop: Float,
    polyRight: Float,
    polyBottom: Float,
    polyFraction: Float,
) {
    val bw = (polyRight - polyLeft).coerceAtLeast(1e-3f)
    val bh = (polyBottom - polyTop).coerceAtLeast(1e-3f)
    val rawScaleX = bounds.width / bw
    val rawScaleY = bounds.height / bh
    val uniformScale = minOf(rawScaleX, rawScaleY)
    val t = polyFraction.coerceIn(0f, 1f)
    val sx = rawScaleX + (uniformScale - rawScaleX) * t
    val sy = rawScaleY + (uniformScale - rawScaleY) * t
    val tx = bounds.left + (bounds.width - bw * sx) * 0.5f
    val ty = bounds.top + (bounds.height - bh * sy) * 0.5f
    matrix.reset()
    matrix.setTranslate(-polyLeft, -polyTop)
    matrix.postScale(sx, sy)
    matrix.postTranslate(tx, ty)
}

/**
 * Full-screen AutoDJ two-disc transition overlay drawn above the player cover field and below
 * the interactive controls. Uses a live dual-track blurred atmospheric backdrop + hardware
 * squircle-to-MD3 fold with zero Offscreen FBOs to stay silky at 120 fps.
 */
@Composable
internal fun AutoDjTransitionOverlay(
    controller: AutoDjVisualController,
    coverSlot: Rect,
    titleY: Float?,
    backdropBaker: BackdropBaker,
    outgoingAccent: ArtworkAccent,
    incomingAccent: ArtworkAccent,
    screenCorners: WindowCornerPixels,
    visibility: () -> Float,
    timerBlurRadius: () -> Float = { 0f },
    outgoingThumbnailOverride: String? = null,
    modifier: Modifier = Modifier,
) {
    val transition = controller.renderedTransition ?: return
    if (coverSlot.width <= 1f || coverSlot.height <= 1f) return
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
                morphA = Morph(RoundedUnitSquare, AutoDjMd3Polygons[idxA]),
                boundsA = AutoDjMd3PolygonBounds[idxA],
                morphB = Morph(RoundedUnitSquare, AutoDjMd3Polygons[idxB]),
                boundsB = AutoDjMd3PolygonBounds[idxB],
            )
        }

    val discSlot = AutoDjTransitionKinematics.squareDiscSlot(coverSlot)
    val discWidthPx = discSlot.width.coerceAtLeast(1f)
    val discHeightPx = discSlot.height.coerceAtLeast(1f)
    val deviceCornerPx =
        maxOf(
            screenCorners.topLeft,
            screenCorners.topRight,
            screenCorners.bottomLeft,
            screenCorners.bottomRight,
        ).coerceAtLeast(0f)
    val minDetachedCornerPx = with(density) { 28.dp.toPx() }
    val activeFloatAmp =
        if (motionAllowed) {
            with(density) { (7.5.dp.toPx() / discWidthPx).coerceIn(0.01f, 0.035f) }
        } else {
            0f
        }

    val outgoingUrl = outgoingThumbnailOverride ?: transition.outgoingThumbnailUrl
    val outgoingBaked = backdropBaker.bitmap(outgoingUrl)
    val incomingBaked = backdropBaker.bitmap(transition.incomingThumbnailUrl)
    val sameBackdropUrl =
        outgoingUrl != null &&
            outgoingUrl == transition.incomingThumbnailUrl

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .clearAndSetSemantics {}
                .graphicsLayer {
                    alpha = visibility().coerceIn(0f, 1f) * controller.overlayAlpha.value
                    renderEffect = timerBlurEffect(timerBlurRadius())
                },
    ) {
        // 1. Live dual-track blurred atmospheric stage (replaces dead flat black so the blur &
        //    song palette stay genuinely alive around the folding squircle and spinning discs).
        val outgoingColor = outgoingAccent.color
        val incomingColor = incomingAccent.color
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val outgoingFallback =
                            Brush.verticalGradient(
                                colors =
                                    listOf(
                                        lerp(outgoingColor, AutoDjDeepStage, 0.35f),
                                        lerp(outgoingColor, AutoDjDeepStage, 0.72f),
                                        AutoDjDeepStage,
                                    ),
                            )
                        val incomingFallback =
                            Brush.verticalGradient(
                                colors =
                                    listOf(
                                        lerp(incomingColor, AutoDjDeepStage, 0.35f),
                                        lerp(incomingColor, AutoDjDeepStage, 0.72f),
                                        AutoDjDeepStage,
                                    ),
                            )
                        val stageDepthVignette =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        AutoDjDeepStage.copy(alpha = 0.28f),
                                        AutoDjDeepStage.copy(alpha = 0.56f),
                                    ),
                                center = Offset(size.width * 0.5f, size.height * 0.44f),
                                radius = (maxOf(size.width, size.height) * 0.72f).coerceAtLeast(1f),
                            )
                        val outgoingGlow =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        outgoingColor.copy(alpha = 0.26f),
                                        Color.Transparent,
                                    ),
                                center = Offset(size.width * 0.18f, size.height * 0.74f),
                                radius = (size.width * 0.85f).coerceAtLeast(1f),
                            )
                        val incomingGlow =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        incomingColor.copy(alpha = 0.24f),
                                        Color.Transparent,
                                    ),
                                center = Offset(size.width * 0.84f, size.height * 0.24f),
                                radius = (size.width * 0.85f).coerceAtLeast(1f),
                            )

                        onDrawBehind {
                            if (visibility() * controller.overlayAlpha.value <= 0.001f) return@onDrawBehind
                            val frame = controller.sampleFrame(transition.durationMs, activeFloatAmp)
                            val bgAlpha = frame.backdropAlpha
                            if (bgAlpha <= 0.001f) return@onDrawBehind

                            val dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
                            val mix = frame.accentBlend

                            // Base atmospheric layer (Track A blurred backdrop or palette fallback)
                            if (outgoingBaked != null) {
                                drawImage(
                                    image = outgoingBaked,
                                    srcSize = IntSize(outgoingBaked.width, outgoingBaked.height),
                                    dstSize = dstSize,
                                    alpha = bgAlpha,
                                )
                            } else {
                                drawRect(brush = outgoingFallback, alpha = bgAlpha)
                            }

                            // Crossfade into Track B's blurred atmosphere (skipped if identical artwork)
                            if (!sameBackdropUrl && mix > 0.002f) {
                                val inAlpha = (bgAlpha * mix).coerceIn(0f, 1f)
                                if (incomingBaked != null) {
                                    drawImage(
                                        image = incomingBaked,
                                        srcSize = IntSize(incomingBaked.width, incomingBaked.height),
                                        dstSize = dstSize,
                                        alpha = inAlpha,
                                    )
                                } else {
                                    drawRect(brush = incomingFallback, alpha = inAlpha)
                                }
                            }

                            // Controlled radial depth veil + subtle dual-accent ambient blooms
                            drawRect(brush = stageDepthVignette, alpha = bgAlpha)
                            drawRect(brush = outgoingGlow, alpha = bgAlpha * (1f - mix * 0.55f))
                            drawRect(brush = incomingGlow, alpha = bgAlpha * (0.45f + mix * 0.55f))
                        }
                    },
        )

        if (!motionAllowed) {
            // Reduced-motion / battery-saver fallback: clean full-bleed crossfade (backdrop + cover).
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .graphicsLayer { alpha = 1f - controller.progress.value },
            ) {
                AutoDjFullBleedScene(
                    url = outgoingUrl,
                    coverSlot = coverSlot,
                    discSlot = discSlot,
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
                        .clipToBounds()
                        .graphicsLayer { alpha = controller.progress.value },
            ) {
                AutoDjFullBleedScene(
                    url = transition.incomingThumbnailUrl,
                    coverSlot = coverSlot,
                    discSlot = discSlot,
                    titleY = titleY,
                    backdropBaker = backdropBaker,
                    accent = incomingAccent,
                    morphProgress = { 0f },
                )
            }
            return
        }

        // 2. Deck A (Outgoing track — folds smoothly via rounded squircle into MD3 shape, spins, exits left)
        AutoDjDeckSurface(
            url = outgoingUrl,
            coverSlot = coverSlot,
            discSlot = discSlot,
            titleY = titleY,
            discWidthPx = discWidthPx,
            discHeightPx = discHeightPx,
            deviceCornerPx = deviceCornerPx,
            minDetachedCornerPx = minDetachedCornerPx,
            backdropBaker = backdropBaker,
            accent = outgoingAccent,
            morph = morphA,
            polyBounds = polyBoundsA,
            visibility = visibility,
            overlayAlpha = { controller.overlayAlpha.value },
            discProvider = {
                controller.sampleFrame(transition.durationMs, activeFloatAmp).deckA
            },
        )

        // 3. Deck B (Incoming track — enters as MD3 disc, relaxes to squircle, expands to screen corners)
        AutoDjDeckSurface(
            url = transition.incomingThumbnailUrl,
            coverSlot = coverSlot,
            discSlot = discSlot,
            titleY = titleY,
            discWidthPx = discWidthPx,
            discHeightPx = discHeightPx,
            deviceCornerPx = deviceCornerPx,
            minDetachedCornerPx = minDetachedCornerPx,
            backdropBaker = backdropBaker,
            accent = incomingAccent,
            morph = morphB,
            polyBounds = polyBoundsB,
            visibility = visibility,
            overlayAlpha = { controller.overlayAlpha.value },
            discProvider = {
                controller.sampleFrame(transition.durationMs, activeFloatAmp).deckB
            },
        )
    }
}

@Composable
private fun AutoDjDeckSurface(
    url: String?,
    coverSlot: Rect,
    discSlot: Rect,
    titleY: Float?,
    discWidthPx: Float,
    discHeightPx: Float,
    deviceCornerPx: Float,
    minDetachedCornerPx: Float,
    backdropBaker: BackdropBaker,
    accent: ArtworkAccent,
    morph: Morph,
    polyBounds: FloatArray,
    visibility: () -> Float,
    overlayAlpha: () -> Float,
    discProvider: () -> AutoDjTransitionKinematics.DiscTransform,
) {
    val morphShapeCache =
        remember(discSlot, morph, polyBounds, deviceCornerPx, minDetachedCornerPx) {
            DeckMorphShapeCache(
                slot = discSlot,
                morph = morph,
                rectBounds = RoundedUnitSquareBounds,
                polyBounds = polyBounds,
                deviceCornerPx = deviceCornerPx,
                minDetachedCornerPx = minDetachedCornerPx,
            )
        }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (visibility() * overlayAlpha() <= 0.001f) {
                        alpha = 0f
                        return@graphicsLayer
                    }
                    val disc = discProvider()
                    if (disc.alpha <= 0.001f) {
                        alpha = 0f
                        return@graphicsLayer
                    }
                    transformOrigin =
                        TransformOrigin(
                            pivotFractionX = discSlot.center.x / size.width.coerceAtLeast(1f),
                            pivotFractionY = discSlot.center.y / size.height.coerceAtLeast(1f),
                        )
                    translationX = disc.translationXFraction * discWidthPx
                    translationY = disc.translationYFraction * discHeightPx
                    scaleX = disc.scale
                    scaleY = disc.scale
                    rotationZ = disc.rotationDegrees
                    alpha = disc.alpha
                    val shouldClip = disc.morphProgress > 0.001f
                    shape = if (shouldClip) morphShapeCache.shapeFor(disc.morphProgress) else RectangleShape
                    clip = shouldClip
                },
    ) {
        AutoDjFullBleedScene(
            url = url,
            coverSlot = coverSlot,
            discSlot = discSlot,
            titleY = titleY,
            backdropBaker = backdropBaker,
            accent = accent,
            morphProgress = { discProvider().morphProgress },
        )
    }
}

@Composable
private fun AutoDjFullBleedScene(
    url: String?,
    coverSlot: Rect,
    discSlot: Rect,
    titleY: Float?,
    backdropBaker: BackdropBaker,
    accent: ArtworkAccent,
    morphProgress: () -> Float,
) {
    val density = LocalDensity.current
    val baked = backdropBaker.bitmap(url)
    val coverCrop = rememberCoverCrop(url)
    val zoom = remember(url, coverCrop) { cachedCoverZoom(url) }
    val discWidthDp = with(density) { discSlot.width.toDp() }
    val discHeightDp = with(density) { discSlot.height.toDp() }
    val fallbackBrush =
        remember(accent.color) {
            Brush.verticalGradient(
                colors =
                    listOf(
                        lerp(accent.color, AutoDjDeepStage, 0.30f),
                        AutoDjDeepStage,
                    ),
            )
        }

    // Layer 1: Full-screen blurred backdrop (skipped once bounds have settled inside discSlot)
    Canvas(modifier = Modifier.fillMaxSize()) {
        if (morphProgress() >= AutoDjTransitionKinematics.BOUNDS_SETTLE_MORPH + 0.04f) return@Canvas
        if (baked != null) {
            drawImage(
                image = baked,
                srcSize = IntSize(baked.width, baked.height),
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            )
        } else {
            drawRect(brush = fallbackBrush)
        }
    }

    // Layer 2: Sharp artwork laid out in the fixed square discSlot (never re-measures when
    // coverSlot flips Song ↔ Video mid-spin) and scaled around top-center so morphProgress = 0
    // matches FlyingCover's tall ContentScale.Crop pixel-for-pixel while settling cleanly to 1f
    // inside the MD3 disc.
    Box(
        modifier =
            Modifier
                .offset { IntOffset(discSlot.left.roundToInt(), discSlot.top.roundToInt()) }
                .size(discWidthDp, discHeightDp)
                .graphicsLayer {
                    val slotScale =
                        AutoDjTransitionKinematics.discArtworkScale(
                            coverSlot = coverSlot,
                            discSlot = discSlot,
                            morphProgress = morphProgress(),
                        )
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    scaleX = slotScale
                    scaleY = slotScale
                }
                .coverEdgeFade(
                    edge = { AutoDjTransitionKinematics.coverEdgeSolidFraction(morphProgress()) },
                    bottomScrim = { coverCrop?.bottomScrim ?: MinBottomScrim },
                    titleFraction = {
                        val slotScale =
                            AutoDjTransitionKinematics.discArtworkScale(
                                coverSlot = coverSlot,
                                discSlot = discSlot,
                                morphProgress = morphProgress(),
                            )
                        titleY?.let { (it - discSlot.top) / (discSlot.height * slotScale).coerceAtLeast(1f) } ?: 1.06f
                    },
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

private val AutoDjDeepStage = Color(0xFF0A0A0E)
