/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.haptics

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView

/**
 * Mirrors VIBRA's in-app haptic preference (`EnableHapticFeedbackKey`).
 * Provided at the root in `MainActivity` so view-backed Android haptic constants
 * honor both the user's in-app toggle and the system haptic setting.
 */
val LocalVibraHapticsEnabled = staticCompositionLocalOf { true }

/**
 * Shared [VibraHaptics] instance provided at the application shell.
 */
val LocalVibraHaptics = staticCompositionLocalOf<VibraHaptics?> { null }

/**
 * Central semantic vocabulary for tactile feedback in VIBRA v2.
 *
 * Uses native Android [HapticFeedbackConstants] via [View.performHapticFeedback] with
 * safe API-level fallbacks and NEVER passes `FLAG_IGNORE_GLOBAL_SETTING`, so both the
 * Android system haptic preference and hardware without a vibrator are handled gracefully.
 *
 * Every call is guarded by [isEnabled] (wired to VIBRA's haptic setting) and wrapped in
 * `runCatching` so missing vibrator hardware or detached views never throw.
 */
@Stable
class VibraHaptics internal constructor(
    private val view: View?,
    private val fallback: HapticFeedback?,
    private val isEnabled: () -> Boolean = { true },
) {
    /**
     * Light, crisp detent for segmented controls, filter chips, miniplayer swipe
     * threshold crossing, and fine scrub steps.
     */
    fun tick() {
        val constant =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                HapticFeedbackConstants.SEGMENT_TICK
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }
        performViewOrFallback(constant, HapticFeedbackType.SegmentTick)
    }

    /**
     * Crisp, decisive confirmation for Play/Pause, Like, Play Next, Add to Playlist,
     * and completed mutations.
     */
    fun confirm() {
        val constant =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.VIRTUAL_KEY
            }
        performViewOrFallback(constant, HapticFeedbackType.Confirm)
    }

    /**
     * Tactile cue for opening context / morph menus and track row long-press actions.
     */
    fun longPress() {
        performViewOrFallback(HapticFeedbackConstants.LONG_PRESS, HapticFeedbackType.LongPress)
    }

    /**
     * Distinct error/rejection pulse for invalid operations or tapping uncached items offline.
     */
    fun reject() {
        val constant =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.REJECT
            } else {
                HapticFeedbackConstants.LONG_PRESS
            }
        performViewOrFallback(constant, HapticFeedbackType.Reject)
    }

    /** Primary button tap (skip, navigation chrome, toolbar actions). */
    fun press() {
        val constant =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                HapticFeedbackConstants.CONTEXT_CLICK
            } else {
                HapticFeedbackConstants.VIRTUAL_KEY
            }
        performViewOrFallback(constant, HapticFeedbackType.ContextClick)
    }

    /** State toggle: crisp confirmation when enabling, lighter tick when disabling. */
    fun toggle(on: Boolean) {
        if (on) {
            confirm()
        } else {
            val constant =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    HapticFeedbackConstants.TOGGLE_OFF
                } else {
                    HapticFeedbackConstants.CLOCK_TICK
                }
            performViewOrFallback(constant, HapticFeedbackType.ToggleOff)
        }
    }

    /** Ultra-light micro tick for continuous rotary dial scrolling (e.g. timer wheel). */
    fun dialTick() {
        val constant =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }
        performViewOrFallback(constant, HapticFeedbackType.SegmentFrequentTick)
    }

    /** Stronger notch for major milestones on a rotary dial (every 5 steps / hours). */
    fun dialMajorTick() {
        tick()
    }

    /** Crisp mechanical detent when a rotary dial snaps into a target preset. */
    fun dialDetent() {
        press()
    }

    /** Crossing a drag/swipe commit threshold. */
    fun threshold() {
        tick()
    }

    /** Settling a continuous sheet/swipe gesture. */
    fun gestureEnd() {
        val constant =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.GESTURE_END
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }
        performViewOrFallback(constant, HapticFeedbackType.GestureEnd)
    }

    private fun performViewOrFallback(
        viewConstant: Int,
        fallbackType: HapticFeedbackType,
    ) {
        if (!isEnabled()) return
        val targetView = view
        if (targetView != null) {
            val handled =
                runCatching {
                    // Never pass FLAG_IGNORE_GLOBAL_SETTING: always honor system haptics setting.
                    targetView.performHapticFeedback(viewConstant)
                }.getOrDefault(false)
            if (handled) return
        }
        runCatching { fallback?.performHapticFeedback(fallbackType) }
    }
}

@Composable
fun rememberVibraHaptics(): VibraHaptics {
    val provided = LocalVibraHaptics.current
    if (provided != null) return provided
    val view = LocalView.current
    val fallback = LocalHapticFeedback.current
    val enabled = LocalVibraHapticsEnabled.current
    return remember(view, fallback, enabled) {
        VibraHaptics(
            view = view,
            fallback = fallback,
            isEnabled = { enabled },
        )
    }
}
