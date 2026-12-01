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

    /** Smooth critically-damped spring for bottom-anchored modal popups & sheets. */
    fun <T> sheetSpec(reducedMotion: Boolean = false): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else spring(dampingRatio = 0.94f, stiffness = 460f)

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
