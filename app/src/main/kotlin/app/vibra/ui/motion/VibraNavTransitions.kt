/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.motion

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.MotionDurationScale

/**
 * Centralized iOS-style spatial depth navigation transition system for VIBRA.
 *
 * All screen transitions share one coherent depth grammar coordinated through [app.vibra.ui.shell.PageMotion]
 * and rendered strictly in the layer/draw phase inside [app.vibra.ui.shell.PageFrame] (0 recompositions
 * per frame, 0 transition blur passes, hardware rounded-rect clipping matching physical screen corners,
 * native `navigation-compose 2.10.2` Predictive Back scrubbing & zIndex ordering).
 */
object VibraNavTransitions {
    /** Apple / Emphasized smooth deceleration curve for optical ramps & non-gestural helpers. */
    val AppleEmphasizedEasing: CubicBezierEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    /** Target perceived duration (ms) for forward depth transitions. */
    const val EnterDurationMs: Int = 300

    /** Target perceived duration (ms) for pop / dismiss depth transitions. */
    const val PopDurationMs: Int = 260

    /** Predictive Back scrub duration (ms) for DepthZoom / SharedElementFriendly. */
    const val DepthGestureMillis: Int = 320

    /** Predictive Back scrub duration (ms) for OriginExpand container transforms. */
    const val OriginGestureMillis: Int = 450

    /**
     * Critically damped spring stiffnesses (`dampingRatio = 1.0f`, zero bounce, velocity-preserving
     * on mid-flight interruptions per DESIGN.md §5) calibrated to match ~290 ms Enter / ~250 ms Pop
     * perceived settle times with [VisibilityThreshold].
     */
    const val DepthEnterStiffness: Float = 460f
    const val DepthPopStiffness: Float = 620f
    const val VisibilityThreshold: Float = 0.002f

    /**
     * Critically damped spring stiffnesses dedicated to the Profile <-> Stats 3-card spatial morph
     * (`dampingRatio = 1.0f`, zero overshoot, velocity-preserving on mid-flight interruptions):
     * calibrated to match VIBRA's `Liquid.container()` physical mass (`260f` Enter / `300f` Pop)
     * so all 3 morphing cards glide effortlessly across the display at 120 Hz.
     */
    const val StatsMorphEnterStiffness: Float = 260f
    const val StatsMorphPopStiffness: Float = 300f
    const val StatsMorphVisibilityThreshold: Float = 0.001f

    /** Incoming/popping foreground scale (`0.92f <-> 1.0f`) for [VibraNavTransitionProfile.DepthZoom]. */
    const val DepthTopInitialScale: Float = 0.92f

    /** Underneath receding scale (`1.0f <-> 0.94f`) for [VibraNavTransitionProfile.DepthZoom] and [VibraNavTransitionProfile.OriginExpand]. */
    const val DepthUnderTargetScale: Float = 0.94f

    /** Underneath receding scale (`1.0f <-> 0.96f`) for [VibraNavTransitionProfile.SharedElementFriendly]. */
    const val SharedElementUnderTargetScale: Float = 0.96f

    /** Background receding scale (`1.0f <-> 0.95f`) behind full-screen overlays ([VibraNavTransitionProfile.OverlayDepth]). */
    const val OverlayUnderTargetScale: Float = 0.95f

    /** Maximum black dimming scrim alpha on the underneath screen for DepthZoom / OriginExpand. */
    const val DepthUnderMaxScrim: Float = 0.35f

    /** Maximum black dimming scrim alpha on the underneath screen for SharedElementFriendly. */
    const val SharedElementUnderMaxScrim: Float = 0.30f

    /** Share of progress over which a DepthZoom top page fades cleanly in/out (`0..0.42`). */
    const val DepthTopFadeSpan: Float = 0.42f

    /** Predictive Back linear scrub specs shaped via [app.vibra.ui.shell.PagePose.progress]. */
    val DepthGestureSpec: FiniteAnimationSpec<Float> = tween(DepthGestureMillis, easing = LinearEasing)
    val OriginGestureSpec: FiniteAnimationSpec<Float> = tween(OriginGestureMillis, easing = LinearEasing)

    /**
     * Pure route/context classifier assigning every navigation transition to a single coherent profile.
     *
     * Priority order:
     * 1. Active dedicated shared-element flight (`StatsFlight` / `MoodFlight`) -> [VibraNavTransitionProfile.SharedElementFriendly]
     * 2. Explicit [ExpansionSource] card or Dock Avatar origin -> [VibraNavTransitionProfile.OriginExpand]
     * 3. Everything else (Settings, Search/Player/Menu drill-downs, Deep links, fallbacks) -> [VibraNavTransitionProfile.DepthZoom]
     */
    fun resolveProfile(
        hasActiveStatsMorph: Boolean,
        hasActiveMoodFlight: Boolean,
        hasExplicitOrigin: Boolean,
    ): VibraNavTransitionProfile =
        when {
            hasActiveStatsMorph || hasActiveMoodFlight -> VibraNavTransitionProfile.SharedElementFriendly
            hasExplicitOrigin -> VibraNavTransitionProfile.OriginExpand
            else -> VibraNavTransitionProfile.DepthZoom
        }

    /**
     * Pure reduced-motion check combining app preference, PowerSave MAX, and Android's global
     * `Settings.Global.ANIMATOR_DURATION_SCALE == 0f` (`MotionDurationScale.scaleFactor == 0f`).
     */
    fun isReducedMotion(
        animationsDisabled: Boolean,
        powerSaveMax: Boolean,
        animatorDurationScale: Float,
    ): Boolean = animationsDisabled || powerSaveMax || !animatorDurationScale.isFinite() || animatorDurationScale <= 0f

    /** Foreground page scale for [VibraNavTransitionProfile.DepthZoom] (`0.92f -> 1.0f`). */
    fun depthTopScale(
        progress: Float,
        reducedMotion: Boolean = false,
    ): Float {
        if (reducedMotion) return 1f
        val p = progress.coerceIn(0f, 1f)
        return DepthTopInitialScale + (1f - DepthTopInitialScale) * p
    }

    /** Foreground page opacity for [VibraNavTransitionProfile.DepthZoom] (`0f -> 1f` over [DepthTopFadeSpan]). */
    fun depthTopAlpha(progress: Float): Float =
        (progress.coerceIn(0f, 1f) / DepthTopFadeSpan).coerceIn(0f, 1f)

    /** Underneath page depth scale (`1.0f -> 0.94f` for DepthZoom/OriginExpand, `1.0f -> 0.96f` for SharedElementFriendly). */
    fun depthUnderScale(
        covered: Float,
        profile: VibraNavTransitionProfile,
        reducedMotion: Boolean = false,
    ): Float {
        if (reducedMotion) return 1f
        val c = covered.coerceIn(0f, 1f)
        val target =
            when (profile) {
                VibraNavTransitionProfile.SharedElementFriendly -> SharedElementUnderTargetScale
                VibraNavTransitionProfile.OverlayDepth -> OverlayUnderTargetScale
                VibraNavTransitionProfile.DepthZoom,
                VibraNavTransitionProfile.OriginExpand,
                -> DepthUnderTargetScale
            }
        return 1f - (1f - target) * c
    }

    /** Underneath page opaque black depth dimming scrim alpha (`0f -> 0.35f` / `0.30f`). */
    fun depthUnderScrim(
        covered: Float,
        profile: VibraNavTransitionProfile,
        reducedMotion: Boolean = false,
    ): Float {
        if (reducedMotion) return 0f
        val c = covered.coerceIn(0f, 1f)
        val maxScrim =
            when (profile) {
                VibraNavTransitionProfile.SharedElementFriendly -> SharedElementUnderMaxScrim
                VibraNavTransitionProfile.DepthZoom,
                VibraNavTransitionProfile.OriginExpand,
                VibraNavTransitionProfile.OverlayDepth,
                -> DepthUnderMaxScrim
            }
        return c * maxScrim
    }

    /** Background scale (`1.0f -> 0.95f`) behind full-screen shell overlays such as the Player sheet. */
    fun overlayUnderScale(
        overlayProgress: Float,
        reducedMotion: Boolean = false,
    ): Float {
        if (reducedMotion) return 1f
        val p = overlayProgress.coerceIn(0f, 1f)
        return 1f - (1f - OverlayUnderTargetScale) * p
    }

    /**
     * Critically damped spring spec for [VibraNavTransitionProfile.DepthZoom] and
     * [VibraNavTransitionProfile.SharedElementFriendly] (interruptible, zero overshoot, velocity-preserving).
     */
    fun depthSpringSpec(
        isPop: Boolean,
        reducedMotion: Boolean,
        durationScale: Float = 1f,
        minimumDurationScale: Float = 0.85f,
    ): FiniteAnimationSpec<Float> {
        if (reducedMotion) return snap()
        val baseStiffness = if (isPop) DepthPopStiffness else DepthEnterStiffness
        val resolvedStiffness =
            if (minimumDurationScale > 0f && durationScale > 0f && durationScale < minimumDurationScale) {
                val ratio = durationScale / minimumDurationScale
                baseStiffness * ratio * ratio
            } else {
                baseStiffness
            }
        return spring(
            dampingRatio = 1.0f,
            stiffness = resolvedStiffness,
            visibilityThreshold = VisibilityThreshold,
        )
    }

    /** Composable helper resolving the current `MotionDurationScale` for spring calibration. */
    @Composable
    fun rememberDepthSpringSpec(
        isPop: Boolean,
        reducedMotion: Boolean = rememberReducedMotion(),
    ): FiniteAnimationSpec<Float> {
        val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        return depthSpringSpec(
            isPop = isPop,
            reducedMotion = reducedMotion,
            durationScale = scale,
        )
    }

    /**
     * Critically damped spring spec dedicated to Profile <-> Stats 3-card spatial morph transitions
     * (interruptible, zero overshoot, velocity-preserving at 120 Hz).
     */
    fun statsMorphSpringSpec(
        isPop: Boolean,
        reducedMotion: Boolean,
        durationScale: Float = 1f,
        minimumDurationScale: Float = 0.85f,
    ): FiniteAnimationSpec<Float> {
        if (reducedMotion) return snap()
        val baseStiffness = if (isPop) StatsMorphPopStiffness else StatsMorphEnterStiffness
        val resolvedStiffness =
            if (minimumDurationScale > 0f && durationScale > 0f && durationScale < minimumDurationScale) {
                val ratio = durationScale / minimumDurationScale
                baseStiffness * ratio * ratio
            } else {
                baseStiffness
            }
        return spring(
            dampingRatio = 1.0f,
            stiffness = resolvedStiffness,
            visibilityThreshold = StatsMorphVisibilityThreshold,
        )
    }

    /** Composable helper resolving the current `MotionDurationScale` for Profile <-> Stats morph springs. */
    @Composable
    fun rememberStatsMorphSpringSpec(
        isPop: Boolean,
        reducedMotion: Boolean = rememberReducedMotion(),
    ): FiniteAnimationSpec<Float> {
        val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        return statsMorphSpringSpec(
            isPop = isPop,
            reducedMotion = reducedMotion,
            durationScale = scale,
        )
    }
}

/** Semantic transition profile selected centrally for each navigation segment. */
enum class VibraNavTransitionProfile {
    /** Default iOS-style depth zoom (`0.92f -> 1f` top, `1f -> 0.94f` + scrim + screen-matched rounded corners under). */
    DepthZoom,

    /** Explicit card/avatar container transform (`ExpansionOverlay` / `AvatarFlight`) with iOS depth retreat under. */
    OriginExpand,

    /** Clean fade on top (no conflicting global `scaleIn`) + subtle `0.96f` retreat + rounded corners under. */
    SharedElementFriendly,

    /** Subtle `0.95f` background depth retreat + screen-matched rounded corners behind full-screen shell overlays (`VibraPlayerSheet`). */
    OverlayDepth,
}
