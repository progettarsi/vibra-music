/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.motion

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.power.PowerSave
import app.vibra.power.PowerSaveLevel
import moe.rukamori.archivetune.LocalAnimationsDisabled

/**
 * Centralized spring tokens for the vibra Noir redesign.
 * All springs are interruptible and preserve velocity across mid-flight reversals.
 */
object VibraMotion {
    @Composable
    fun <T> dialog(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 1.0f, stiffness = 1500f)

    @Composable
    fun <T> fly(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 1.0f, stiffness = 200f)

    @Composable
    fun <T> land(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 0.5f, stiffness = 1500f)

    @Composable
    fun <T> expand(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 0.8f, stiffness = 400f)

    @Composable
    fun <T> press(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 0.65f, stiffness = 900f)

    @Composable
    fun <T> screen(): FiniteAnimationSpec<T> =
        if (rememberReducedMotion()) snap() else spring(dampingRatio = 1.0f, stiffness = 420f)

    /** Non-composable helpers for Imperative Animatable launches inside coroutines. */
    fun <T> dialogSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 1.0f, stiffness = 1500f)

    /** Expressive physical spring for bottom-anchored modal popups & sheets (subtle overshoot). */
    fun <T> sheetSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 0.78f, stiffness = 380f)

    /** Faster exit spring so closing popups feels decisive and never drags. */
    fun <T> sheetExitSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 1.0f, stiffness = 680f)

    fun <T> flySpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 1.0f, stiffness = 200f)

    fun <T> landSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 0.5f, stiffness = 1500f)

    fun <T> expandSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 0.8f, stiffness = 400f)
}

@Composable
fun rememberReducedMotion(): Boolean {
    val animationsDisabled = LocalAnimationsDisabled.current
    val powerSave by PowerSave.level.collectAsStateWithLifecycle()
    return animationsDisabled || powerSave == PowerSaveLevel.MAX
}

/**
 * Centralized Mochy-Music / Apple Music-style stretchy hero zoom tokens & pure layer-phase math
 * shared across Playlist/Album covers, Artist portrait + video, and the Home For You 3×3 grid.
 *
 * Always evaluated strictly inside `Modifier.graphicsLayer {}` (0 recompositions, 0 relayouts,
 * 0 FBO reallocations per frame at 120 Hz) and anchored at top-center (`TransformOrigin(0.5f, 0f)`)
 * with scale >= 1f so full-bleed artwork never detaches from the top edge or exposes side seams.
 */
object VibraHeroZoom {
    /** Top-center pivot keeps y = 0 flush to the screen top while stretching downward on pull. */
    val Origin: TransformOrigin = TransformOrigin(0.5f, 0f)

    /** Pull-down zoom delta at normalized pull == 1.0f (refresh threshold / comfortable overscroll). */
    const val PullZoomAtThreshold: Float = 0.16f

    /** Soft cap on pull-down zoom delta at extreme rubber-band overpull (pull == 1.5f -> 1.24x). */
    const val MaxPullZoom: Float = 0.24f

    /** Subtle cinematic zoom-in delta as the hero collapses on scroll (0f -> 1f). */
    const val ScrollZoom: Float = 0.08f

    /** Softer harmonic zoom ratio for secondary pre-blurred atmosphere layers. */
    const val AtmosphereZoomRatio: Float = 0.5f

    /** Maximum normalized pull accepted from pull-to-refresh or elastic overscroll. */
    const val MaxPull: Float = 1.5f

    /** Gentle elastic downward feed yield on screens without pull-to-refresh. */
    val ElasticOverscrollTravel: Dp = 44.dp

    /**
     * Computes hero layer scale (`>= 1f`) from pull-down overscroll and header collapse progress.
     * Returns `1f` whenever [reducedMotion] is active (`LocalAnimationsDisabled` or `PowerSaveLevel.MAX`).
     */
    fun scale(
        pull: Float,
        scrollProgress: Float,
        reducedMotion: Boolean,
        pullStrength: Float = PullZoomAtThreshold,
        scrollStrength: Float = ScrollZoom,
    ): Float {
        if (reducedMotion) return 1f
        val clampedPull = pull.coerceIn(0f, MaxPull)
        val clampedScroll = scrollProgress.coerceIn(0f, 1f)
        // Ease-out quadratic curve on scroll so the push-in responds smoothly from the first pixels.
        val easedScroll = 1f - (1f - clampedScroll) * (1f - clampedScroll)
        val pullDelta = (clampedPull * pullStrength).coerceAtMost(MaxPullZoom)
        val scrollDelta = easedScroll * scrollStrength
        return 1f + pullDelta + scrollDelta
    }
}
