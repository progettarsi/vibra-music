/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.shell

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import app.vibra.ui.onboarding.OnboardingMorphTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Lightweight root-coordinate anchor registry shared between Home (`VibraHomeScreen`,
 * `VibraClassicHome`, `VibraHomeTabletLegacy`), `VibraDock`, `VibraBrandLoader`, and
 * `OnboardingLaunchTransitionOverlay`.
 *
 * Updates write directly to [MutableStateFlow]s (no Compose Snapshot state reads during scroll),
 * ensuring `onGloballyPositioned` updates trigger **zero recompositions** on 120 Hz scrolling.
 */
@Stable
class VibraHomeAnchors {
    private val _homeLogoBounds = MutableStateFlow<Rect?>(null)
    private val _heroPlayBounds = MutableStateFlow<Rect?>(null)
    private val _dockMiniPlayerBounds = MutableStateFlow<Rect?>(null)
    private val _mobileFeedPending = MutableStateFlow(false)

    /**
     * True during the brief window on Mobile `HomeStyle.VIBRA` when `HomeViewModel` has emitted
     * `Success` while `AlgoHomeViewModel.composedFeed` is still assembling its first off-main-thread
     * layout. Observed by `MainActivity` so `VibraBrandLoader` lands directly on real blocks instead
     * of an intermediate skeleton/empty state.
     */
    val mobileFeedPending: StateFlow<Boolean> = _mobileFeedPending.asStateFlow()

    fun setMobileFeedPending(pending: Boolean) {
        if (_mobileFeedPending.value != pending) {
            _mobileFeedPending.value = pending
        }
    }

    private var _homeLogoHiddenByLoader by mutableStateOf(false)

    /**
     * Draw-phase suppression flag read ONLY inside Home's `VibraLogoMark` `graphicsLayer {}`
     * so the underlying Home logo stays hidden (`alpha = 0f`) while `VibraBrandLoader` is
     * visible or flying, returning to `1f` at exact landing (0 recompositions, 0 double logo).
     */
    val isHomeLogoHiddenByLoader: Boolean get() = _homeLogoHiddenByLoader

    fun setHomeLogoHiddenByLoader(hidden: Boolean) {
        if (_homeLogoHiddenByLoader != hidden) {
            _homeLogoHiddenByLoader = hidden
        }
    }

    val homeLogoBounds: Rect? get() = _homeLogoBounds.value
    val heroPlayBounds: Rect? get() = _heroPlayBounds.value
    val dockMiniPlayerBounds: Rect? get() = _dockMiniPlayerBounds.value

    fun updateHomeLogo(rect: Rect) {
        if (!rect.isEmpty && _homeLogoBounds.value != rect) {
            _homeLogoBounds.value = rect
        }
    }

    fun updateHeroPlay(rect: Rect) {
        if (!rect.isEmpty && _heroPlayBounds.value != rect) {
            _heroPlayBounds.value = rect
        }
    }

    fun updateDockMiniPlayer(rect: Rect) {
        if (!rect.isEmpty && _dockMiniPlayerBounds.value != rect) {
            _dockMiniPlayerBounds.value = rect
        }
    }

    fun clearHomeAnchors() {
        _homeLogoBounds.value = null
        _heroPlayBounds.value = null
    }

    fun boundsFor(target: OnboardingMorphTarget): Rect? =
        when (target) {
            OnboardingMorphTarget.HERO_PLAY -> _heroPlayBounds.value
            OnboardingMorphTarget.DOCK_PLAY -> _dockMiniPlayerBounds.value
        }

    /**
     * Suspends until a non-empty [Rect] is published for [target], or returns `null` after
     * [timeoutMs] so transitions can fall back cleanly without ever blocking navigation.
     */
    suspend fun awaitMorphTarget(
        target: OnboardingMorphTarget,
        timeoutMs: Long,
    ): Rect? {
        val flow =
            when (target) {
                OnboardingMorphTarget.HERO_PLAY -> _heroPlayBounds
                OnboardingMorphTarget.DOCK_PLAY -> _dockMiniPlayerBounds
            }
        flow.value?.takeUnless { it.isEmpty }?.let { return it }
        return withTimeoutOrNull(timeoutMs) {
            flow.first { it != null && !it.isEmpty }
        }
    }

    /**
     * Suspends until a non-empty [Rect] is published for the top Home VIBRA logo, or returns
     * `null` after [timeoutMs] for clean fade fallback.
     */
    suspend fun awaitHomeLogo(timeoutMs: Long): Rect? {
        _homeLogoBounds.value?.takeUnless { it.isEmpty }?.let { return it }
        return withTimeoutOrNull(timeoutMs) {
            _homeLogoBounds.first { it != null && !it.isEmpty }
        }
    }
}

val LocalVibraHomeAnchors = staticCompositionLocalOf<VibraHomeAnchors?> { null }
