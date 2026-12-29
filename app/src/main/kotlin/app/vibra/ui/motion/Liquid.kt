/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.motion

import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import kotlin.math.roundToInt
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  LIQUID MOTION — Vibra's universal physics layer
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  Design rules (M3 Expressive "Motion physics"):
 *   1. Everything moves on springs, never on fixed-duration tweens. A spring can be
 *      interrupted at any time and keeps its velocity, so a gesture can hand over to an
 *      animation (and vice versa) without a visible seam.
 *   2. Two spring families:
 *        • SPATIAL  – position, size, corner radius, shape morphs. May overshoot a little,
 *                     which is what makes surfaces feel elastic/"liquid".
 *        • EFFECTS  – colour, alpha, blur. Critically damped: no overshoot.
 *      Each family comes in FAST / DEFAULT / SLOW, picked by how far the element travels.
 *   3. The springs come from MaterialTheme.motionScheme, which VibraTheme sets to
 *      MotionScheme.expressive() — or to an instant scheme when the user disables
 *      animations. System "remove animations" (animator scale 0) is honoured by Compose
 *      itself. So there is exactly ONE switch for reduced motion, and every Liquid API
 *      respects it automatically.
 *
 *  Building blocks in this package:
 *   • Liquid.*                  – typed access to the spring tokens.
 *   • LiquidScope / liquid()    – drop-in "layout morphing": wrap any Row/Box/Column in
 *                                 LiquidScope { … } and tag children with Modifier.liquid();
 *                                 whenever their size or position changes (a sibling
 *                                 appears, spacing changes, a slot expands) they spring to
 *                                 the new bounds instead of jumping.
 *   • GooSurface (LiquidGoo.kt) – renders the background pills of tagged children as one
 *                                 metaball surface, so neighbours visibly melt together and
 *                                 pinch apart while they move.
 *   • LiquidSheetState          – gesture + spring driven 0..1 progress used by the player.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/** Exposes the active [MotionScheme] to Modifier.Node implementations without `composed {}`. */
val LocalVibraMotionScheme = staticCompositionLocalOf<MotionScheme> { MotionScheme.expressive() }

/** How far/fast an element travels; selects the matching spring token. */
enum class LiquidSpeed { Fast, Default, Slow }

/** Typed access to the M3 Expressive spring tokens of the current theme. */
object Liquid {
    @Composable
    fun <T> spatial(speed: LiquidSpeed = LiquidSpeed.Default): FiniteAnimationSpec<T> =
        MaterialTheme.motionScheme.spatial(speed)

    @Composable
    fun <T> effects(speed: LiquidSpeed = LiquidSpeed.Default): FiniteAnimationSpec<T> =
        MaterialTheme.motionScheme.effects(speed)

    /**
     * Spring for large container transforms (player, profile, queue): the slow spatial
     * stiffness without its overshoot. A full-screen surface that overshoots reads as a
     * "bounce" of everything inside it, so containers settle critically damped.
     */
    @Composable
    fun <T> container(
        minimumDurationScale: Float = 0f,
        stiffness: Float = ContainerStiffness,
        visibilityThreshold: T? = null,
    ): FiniteAnimationSpec<T> {
        if (rememberReducedMotion()) return snap()
        val scale = if (minimumDurationScale > 0f) {
            rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        } else {
            1f
        }
        val resolvedStiffness = compensateSpringStiffness(stiffness, scale, minimumDurationScale)
        return spring(
            dampingRatio = 1f,
            stiffness = resolvedStiffness,
            visibilityThreshold = visibilityThreshold,
        )
    }

    /** Current Android Animator duration scale from the active Compose coroutine context. */
    @Composable
    fun systemMotionDurationScale(): Float =
        rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f

    /**
     * Spatial spring with a minimum duration scale floor (default [LyricsMinimumDurationScale] = 0.85f)
     * so Lyrics transitions stay legible and fluid when Android's Animator scale is set to `0.5x`,
     * while still snapping instantly when [rememberReducedMotion] is active (`0x`).
     */
    @Composable
    fun <T> lyricsSpatial(
        speed: LiquidSpeed = LiquidSpeed.Default,
        minimumDurationScale: Float = LyricsMinimumDurationScale,
    ): FiniteAnimationSpec<T> {
        if (rememberReducedMotion()) return snap()
        val base = MaterialTheme.motionScheme.spatial<T>(speed)
        return compensateSpringSpec(base, systemMotionDurationScale(), minimumDurationScale)
    }

    /**
     * Effects spring with a minimum duration scale floor for Lyrics fades/blurs at `0.5x` scale.
     */
    @Composable
    fun <T> lyricsEffects(
        speed: LiquidSpeed = LiquidSpeed.Default,
        minimumDurationScale: Float = LyricsMinimumDurationScale,
    ): FiniteAnimationSpec<T> {
        if (rememberReducedMotion()) return snap()
        val base = MaterialTheme.motionScheme.effects<T>(speed)
        return compensateSpringSpec(base, systemMotionDurationScale(), minimumDurationScale)
    }

    /**
     * Timed tween with a minimum duration scale floor for Lyrics reveals/skeletons at `0.5x` scale.
     */
    @Composable
    fun <T> lyricsTween(
        durationMillis: Int,
        easing: Easing = FastOutSlowInEasing,
        minimumDurationScale: Float = LyricsMinimumDurationScale,
    ): FiniteAnimationSpec<T> {
        val reduced = rememberReducedMotion()
        val resolved = compensateDurationMillis(durationMillis, systemMotionDurationScale(), reduced, minimumDurationScale)
        return if (resolved <= 0) snap() else tween(durationMillis = resolved, easing = easing)
    }
}

private const val ContainerStiffness = 300f

/** Minimum effective duration scale floor applied to Lyrics choreography (smooth at 0.5x, snaps at 0x). */
const val LyricsMinimumDurationScale: Float = 0.85f

/**
 * Pure effective duration scale after applying [minScale] floor.
 * Returns `0f` when [reducedMotion] is active or [systemScale] <= 0f (instant snap).
 */
fun effectiveLyricsDurationScale(
    systemScale: Float,
    reducedMotion: Boolean,
    minScale: Float = LyricsMinimumDurationScale,
): Float {
    if (reducedMotion || systemScale <= 0f) return 0f
    return maxOf(systemScale, minScale)
}

/**
 * Pure spring stiffness compensation: because spring duration is proportional to `1 / sqrt(stiffness)`,
 * scaling stiffness by `(systemScale / minScale)^2` keeps effective wall-clock duration at `minScale`
 * when Android's Animator duration scale is set below `minScale` (e.g. `0.5x`).
 */
fun compensateSpringStiffness(
    stiffness: Float,
    systemScale: Float,
    minScale: Float = LyricsMinimumDurationScale,
): Float {
    if (minScale <= 0f || systemScale <= 0f || systemScale >= minScale) return stiffness
    val ratio = systemScale / minScale
    return stiffness * ratio * ratio
}

/**
 * Pure tween duration compensation so wall-clock duration (`compensated * systemScale`) respects
 * [minScale] when `0f < systemScale < minScale`, and returns `0` when [reducedMotion] or `systemScale <= 0f`.
 */
fun compensateDurationMillis(
    baseDurationMs: Int,
    systemScale: Float,
    reducedMotion: Boolean,
    minScale: Float = LyricsMinimumDurationScale,
): Int {
    if (reducedMotion || systemScale <= 0f || baseDurationMs <= 0) return 0
    if (minScale <= 0f || systemScale >= minScale) return baseDurationMs
    return (baseDurationMs * (minScale / systemScale)).roundToInt().coerceAtLeast(baseDurationMs)
}

private fun <T> compensateSpringSpec(
    spec: FiniteAnimationSpec<T>,
    systemScale: Float,
    minScale: Float,
): FiniteAnimationSpec<T> {
    if (spec !is SpringSpec<T> || systemScale <= 0f || systemScale >= minScale) return spec
    return spring(
        dampingRatio = spec.dampingRatio,
        stiffness = compensateSpringStiffness(spec.stiffness, systemScale, minScale),
        visibilityThreshold = spec.visibilityThreshold,
    )
}

fun <T> MotionScheme.spatial(speed: LiquidSpeed): FiniteAnimationSpec<T> =
    when (speed) {
        LiquidSpeed.Fast -> fastSpatialSpec()
        LiquidSpeed.Default -> defaultSpatialSpec()
        LiquidSpeed.Slow -> slowSpatialSpec()
    }

fun <T> MotionScheme.effects(speed: LiquidSpeed): FiniteAnimationSpec<T> =
    when (speed) {
        LiquidSpeed.Fast -> fastEffectsSpec()
        LiquidSpeed.Default -> defaultEffectsSpec()
        LiquidSpeed.Slow -> slowEffectsSpec()
    }

/**
 * Scope in which layout changes are animated with spatial springs.
 *
 * Internally this is a Compose [LookaheadScope]: the layout is first resolved at its final
 * state ("lookahead"), then every child tagged with [liquid] animates from where it was to
 * where it will be. That makes the morph universal — callers simply change their layout
 * (weights, spacing, visibility) and the physics happens for free.
 */
@Stable
class LiquidScope internal constructor(
    private val lookaheadScope: LookaheadScope,
    private val motionScheme: MotionScheme,
) {
    private val transforms =
        LiquidSpeed.entries.associateWith { speed ->
            BoundsTransform { _: Rect, target: Rect ->
                // Expressive spatial springs overshoot slightly (~1.5 %). That is the
                // liquid "settle", but a surface collapsing to zero size would overshoot
                // into a *negative* size, which layout rejects. Collapsing bounds therefore
                // use the critically-damped effects spring of the same speed.
                if (target.width < 1f || target.height < 1f) {
                    motionScheme.effects<Rect>(speed)
                } else {
                    motionScheme.spatial<Rect>(speed)
                }
            }
        }

    /** Springs this element's size and position whenever its layout changes. */
    fun Modifier.liquid(speed: LiquidSpeed = LiquidSpeed.Default): Modifier =
        this.animateBounds(
            lookaheadScope = lookaheadScope,
            boundsTransform = transforms.getValue(speed),
        )
}

/** Creates a [LiquidScope] for [content]; see the file header for the design rationale. */
@Composable
fun LiquidScope(content: @Composable LiquidScope.() -> Unit) {
    val motionScheme = MaterialTheme.motionScheme
    LookaheadScope {
        val scope = remember(this, motionScheme) { LiquidScope(this, motionScheme) }
        scope.content()
    }
}

/**
 * A one-shot elastic kick for feedback that a tap alone would not show (a quick tap can
 * release before press feedback has visibly squished). [kick] pushes the value to 1 on a
 * fast spatial spring and lets it fall back to 0 on the default one, whose overshoot gives
 * the little rebound. Map it to any transform with [nudge].
 */
@Stable
class LiquidNudge internal constructor(
    internal var scope: CoroutineScope? = null,
    internal var out: FiniteAnimationSpec<Float>? = null,
    internal var back: FiniteAnimationSpec<Float>? = null,
) {
    private var animatable by mutableStateOf<Animatable<Float, AnimationVector1D>?>(null)
    private var activeToken = 0
    internal var isLayerActive by mutableStateOf(false)

    val currentValue: Float
        get() = animatable?.value ?: 0f

    internal fun bind(
        scope: CoroutineScope,
        out: FiniteAnimationSpec<Float>,
        back: FiniteAnimationSpec<Float>,
    ) {
        this.scope = scope
        this.out = out
        this.back = back
    }

    private fun ensureAnimatable(): Animatable<Float, AnimationVector1D> =
        animatable ?: Animatable(0f).also { animatable = it }

    fun kick() {
        val activeScope = scope ?: return
        val outSpec = out ?: return
        val backSpec = back ?: return
        val anim = ensureAnimatable()
        val token = ++activeToken
        isLayerActive = true
        activeScope.launch {
            try {
                anim.animateTo(1f, outSpec)
                anim.animateTo(0f, backSpec)
            } finally {
                if (token == activeToken && !anim.isRunning && kotlin.math.abs(anim.value) <= 0.0001f) {
                    isLayerActive = false
                }
            }
        }
    }

    /**
     * Holds the kick at its peak while a finger stays down: the element squishes on the fast
     * spring and waits there. [release] lets it spring back. A new call interrupts the running one
     * (Animatable cancels the previous animation), so press/release never fight.
     */
    fun press() {
        val activeScope = scope ?: return
        val outSpec = out ?: return
        val anim = ensureAnimatable()
        ++activeToken
        isLayerActive = true
        activeScope.launch { anim.animateTo(1f, outSpec) }
    }

    /** The bounce-back of [press], on the default spring whose overshoot gives the rebound. */
    fun release() {
        val activeScope = scope ?: return
        val backSpec = back ?: return
        val anim = animatable ?: return
        val token = ++activeToken
        activeScope.launch {
            try {
                anim.animateTo(0f, backSpec)
            } finally {
                if (token == activeToken && !anim.isRunning && kotlin.math.abs(anim.value) <= 0.0001f) {
                    isLayerActive = false
                }
            }
        }
    }

    /** Clears any in-flight value if this nudge was driven by [detachingScope] whose coroutines are being cancelled. */
    internal fun resetIfBoundTo(detachingScope: CoroutineScope) {
        if (scope !== detachingScope) return
        ++activeToken
        scope = null
        animatable = null
        isLayerActive = false
    }
}

@Composable
fun rememberLiquidNudge(): LiquidNudge {
    val scope = rememberCoroutineScope()
    val out = Liquid.spatial<Float>(LiquidSpeed.Fast)
    val back = Liquid.spatial<Float>(LiquidSpeed.Default)
    return remember(scope, out, back) { LiquidNudge(scope, out, back) }
}

/**
 * Applies [nudge]: at the peak of a kick the element is scaled by `1 - squash` and moved
 * by [shift] (e.g. a skip button leaning towards the side it skips to).
 */
fun Modifier.nudge(
    nudge: LiquidNudge,
    squash: Float = 0f,
    shift: Dp = 0.dp,
): Modifier =
    graphicsLayer {
        val v = nudge.currentValue
        val scale = 1f - squash * v
        scaleX = scale
        scaleY = scale
        translationX = shift.toPx() * v
    }
