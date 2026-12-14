/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Active visual surface rendered in the Player artwork stage. */
enum class PlayerVisualMode {
    COVER,
    CANVAS,
    VIDEO,
}

/** Readiness lifecycle of a hardware-decoded motion surface (Video or Canvas) for the active track. */
enum class SurfaceReadiness {
    IDLE,
    LOADING,
    FIRST_FRAME_READY,
    FAILED,
}

/**
 * User-selected visual preference for the current track:
 * - [AUTO]: Canvas if enabled & available, else Video if enabled & available, else Cover.
 * - [VIDEO]: Prioritize Video when available (even when a Canvas also exists).
 * - [CANVAS]: Prioritize Canvas when available.
 * - [COVER]: Force static cover art and pause/release all motion decoders.
 */
enum class PlayerVisualPreference {
    AUTO,
    VIDEO,
    CANVAS,
    COVER,
}

/**
 * Deterministic snapshot of the Player's `Cover ↔ Video ↔ Canvas` visual state for [mediaId].
 *
 * Invariants:
 * 1. The static Cover layer stays visible underneath at all times until [displayedMode] becomes
 *    [PlayerVisualMode.VIDEO] or [PlayerVisualMode.CANVAS], which ONLY happens once the corresponding
 *    surface reaches [SurfaceReadiness.FIRST_FRAME_READY] for [mediaId].
 * 2. At most one motion surface is prepared/active at a time ([shouldPrepareVideo] and
 *    [shouldPrepareCanvas] are mutually exclusive) to protect GPU and battery at 120 Hz.
 * 3. Any decode/network failure marks only that surface [SurfaceReadiness.FAILED] and falls back
 *    cleanly to the next eligible mode or [PlayerVisualMode.COVER].
 */
@Immutable
data class PlayerVisualState(
    val mediaId: String = "",
    val ambientAllowed: Boolean = true,
    val canvasEnabled: Boolean = true,
    val videoEnabled: Boolean = true,
    val canvasAvailable: Boolean = false,
    val canvasLookupSettled: Boolean = true,
    val videoAvailable: Boolean = false,
    val userPreference: PlayerVisualPreference = PlayerVisualPreference.AUTO,
    val canvasReadiness: SurfaceReadiness = SurfaceReadiness.IDLE,
    val videoReadiness: SurfaceReadiness = SurfaceReadiness.IDLE,
) {
    val canShowCanvas: Boolean
        get() = ambientAllowed && canvasEnabled && canvasAvailable && canvasReadiness != SurfaceReadiness.FAILED

    val canShowVideo: Boolean
        get() = ambientAllowed && videoEnabled && videoAvailable && videoReadiness != SurfaceReadiness.FAILED

    /**
     * Target mode selected by policy, availability, and user preference.
     * Priority when both Video and Canvas are available:
     * - [PlayerVisualPreference.VIDEO]: VIDEO > CANVAS > COVER
     * - [PlayerVisualPreference.AUTO] / [PlayerVisualPreference.CANVAS]: CANVAS > VIDEO (once Canvas lookup settled) > COVER
     * - [PlayerVisualPreference.COVER]: COVER
     */
    val desiredMode: PlayerVisualMode
        get() =
            when (userPreference) {
                PlayerVisualPreference.COVER -> PlayerVisualMode.COVER
                PlayerVisualPreference.VIDEO ->
                    when {
                        canShowVideo -> PlayerVisualMode.VIDEO
                        canShowCanvas -> PlayerVisualMode.CANVAS
                        else -> PlayerVisualMode.COVER
                    }
                PlayerVisualPreference.CANVAS ->
                    when {
                        canShowCanvas -> PlayerVisualMode.CANVAS
                        canShowVideo && canvasLookupSettled -> PlayerVisualMode.VIDEO
                        else -> PlayerVisualMode.COVER
                    }
                PlayerVisualPreference.AUTO ->
                    when {
                        canShowCanvas -> PlayerVisualMode.CANVAS
                        canShowVideo && canvasLookupSettled -> PlayerVisualMode.VIDEO
                        else -> PlayerVisualMode.COVER
                    }
            }

    /**
     * Mode actually visible on top of the base Cover layer.
     * Never exposes an unrendered decoder surface: stays [PlayerVisualMode.COVER] until
     * [SurfaceReadiness.FIRST_FRAME_READY] is confirmed for [mediaId].
     */
    val displayedMode: PlayerVisualMode
        get() =
            when (desiredMode) {
                PlayerVisualMode.VIDEO ->
                    if (videoReadiness == SurfaceReadiness.FIRST_FRAME_READY) {
                        PlayerVisualMode.VIDEO
                    } else {
                        PlayerVisualMode.COVER
                    }
                PlayerVisualMode.CANVAS ->
                    if (canvasReadiness == SurfaceReadiness.FIRST_FRAME_READY) {
                        PlayerVisualMode.CANVAS
                    } else {
                        PlayerVisualMode.COVER
                    }
                PlayerVisualMode.COVER -> PlayerVisualMode.COVER
            }

    val shouldPrepareVideo: Boolean
        get() = desiredMode == PlayerVisualMode.VIDEO

    val shouldPrepareCanvas: Boolean
        get() = desiredMode == PlayerVisualMode.CANVAS

    /** True when the track has at least one working motion surface that the user can toggle. */
    val hasToggleableMotion: Boolean
        get() = canShowVideo || canShowCanvas
}

/**
 * Pure Kotlin state machine governing all `Cover ↔ Video ↔ Canvas` transitions with strict
 * anti-stale [mediaId] guards. Every async callback carrying an outdated `mediaId` is dropped.
 */
class PlayerVisualStateMachine(
    initialState: PlayerVisualState = PlayerVisualState(),
) {
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<PlayerVisualState> = _state.asStateFlow()

    val current: PlayerVisualState
        get() = _state.value

    /**
     * Switches to [newMediaId] and atomically resets surface readiness and per-track availability,
     * discarding any in-flight readiness from the previous track.
     */
    fun onMediaChanged(
        newMediaId: String,
        resetUserPreference: Boolean = true,
    ) {
        _state.update { prev ->
            if (prev.mediaId == newMediaId) return@update prev
            prev.copy(
                mediaId = newMediaId,
                canvasAvailable = false,
                canvasLookupSettled = false,
                videoAvailable = false,
                userPreference = if (resetUserPreference) PlayerVisualPreference.AUTO else prev.userPreference,
                canvasReadiness = SurfaceReadiness.IDLE,
                videoReadiness = SurfaceReadiness.IDLE,
            )
        }
    }

    /** Updates global motion/video/canvas permissions without clobbering readiness. */
    fun onPolicyChanged(
        ambientAllowed: Boolean,
        canvasEnabled: Boolean,
        videoEnabled: Boolean,
    ) {
        _state.update { prev ->
            if (prev.ambientAllowed == ambientAllowed &&
                prev.canvasEnabled == canvasEnabled &&
                prev.videoEnabled == videoEnabled
            ) {
                return@update prev
            }
            prev.copy(
                ambientAllowed = ambientAllowed,
                canvasEnabled = canvasEnabled,
                videoEnabled = videoEnabled,
                canvasReadiness =
                    if (!ambientAllowed || !canvasEnabled) {
                        prev.canvasReadiness.resetIfNotFailed()
                    } else {
                        prev.canvasReadiness
                    },
                videoReadiness =
                    if (!ambientAllowed || !videoEnabled) {
                        prev.videoReadiness.resetIfNotFailed()
                    } else {
                        prev.videoReadiness
                    },
            )
        }
    }

    /** Reports Canvas lookup availability for [mediaId]; ignored if stale. */
    fun onCanvasAvailability(
        mediaId: String,
        available: Boolean,
        settled: Boolean,
    ) {
        _state.update { prev ->
            if (prev.mediaId != mediaId) return@update prev
            val nextReadiness = if (!available) prev.canvasReadiness.resetIfNotFailed() else prev.canvasReadiness
            if (prev.canvasAvailable == available &&
                prev.canvasLookupSettled == settled &&
                prev.canvasReadiness == nextReadiness
            ) {
                return@update prev
            }
            prev.copy(
                canvasAvailable = available,
                canvasLookupSettled = settled,
                canvasReadiness = nextReadiness,
            )
        }
    }

    /** Reports resolved Video stream availability for [mediaId]; ignored if stale. */
    fun onVideoAvailability(
        mediaId: String,
        available: Boolean,
    ) {
        _state.update { prev ->
            if (prev.mediaId != mediaId) return@update prev
            val nextReadiness = if (!available) prev.videoReadiness.resetIfNotFailed() else prev.videoReadiness
            if (prev.videoAvailable == available && prev.videoReadiness == nextReadiness) {
                return@update prev
            }
            prev.copy(
                videoAvailable = available,
                videoReadiness = nextReadiness,
            )
        }
    }

    /** Applies an explicit user toggle (e.g., Cover ↔ Video ↔ Canvas). */
    fun selectPreference(preference: PlayerVisualPreference) {
        _state.update { prev ->
            if (prev.userPreference == preference) return@update prev
            val updated = prev.copy(userPreference = preference)
            updated.copy(
                canvasReadiness =
                    if (updated.desiredMode != PlayerVisualMode.CANVAS) {
                        updated.canvasReadiness.resetIfNotFailed()
                    } else {
                        updated.canvasReadiness
                    },
                videoReadiness =
                    if (updated.desiredMode != PlayerVisualMode.VIDEO) {
                        updated.videoReadiness.resetIfNotFailed()
                    } else {
                        updated.videoReadiness
                    },
            )
        }
    }

    /** Convenience toggle cycling cleanly across the available visual modes for the current track. */
    fun cycleUserMode() {
        val snapshot = current
        val next =
            when (snapshot.desiredMode) {
                PlayerVisualMode.COVER ->
                    when {
                        snapshot.canShowVideo -> PlayerVisualPreference.VIDEO
                        snapshot.canShowCanvas -> PlayerVisualPreference.CANVAS
                        else -> PlayerVisualPreference.COVER
                    }
                PlayerVisualMode.CANVAS ->
                    if (snapshot.canShowVideo) PlayerVisualPreference.VIDEO else PlayerVisualPreference.COVER
                PlayerVisualMode.VIDEO ->
                    PlayerVisualPreference.COVER
            }
        selectPreference(next)
    }

    /** Marks [mode] as preparing/buffering for [mediaId]; ignored if stale or already failed. */
    fun onSurfaceLoading(
        mediaId: String,
        mode: PlayerVisualMode,
    ) {
        _state.update { prev ->
            if (prev.mediaId != mediaId) return@update prev
            when (mode) {
                PlayerVisualMode.VIDEO ->
                    if (prev.videoReadiness == SurfaceReadiness.IDLE) {
                        prev.copy(videoReadiness = SurfaceReadiness.LOADING)
                    } else {
                        prev
                    }
                PlayerVisualMode.CANVAS ->
                    if (prev.canvasReadiness == SurfaceReadiness.IDLE) {
                        prev.copy(canvasReadiness = SurfaceReadiness.LOADING)
                    } else {
                        prev
                    }
                PlayerVisualMode.COVER -> prev
            }
        }
    }

    /** Confirms a real hardware frame was rendered for [mediaId]; ignored if stale or failed. */
    fun onFirstFrameRendered(
        mediaId: String,
        mode: PlayerVisualMode,
    ) {
        _state.update { prev ->
            if (prev.mediaId != mediaId) return@update prev
            when (mode) {
                PlayerVisualMode.VIDEO ->
                    if (prev.videoReadiness != SurfaceReadiness.FAILED && prev.desiredMode == PlayerVisualMode.VIDEO) {
                        prev.copy(videoReadiness = SurfaceReadiness.FIRST_FRAME_READY)
                    } else {
                        prev
                    }
                PlayerVisualMode.CANVAS ->
                    if (prev.canvasReadiness != SurfaceReadiness.FAILED && prev.desiredMode == PlayerVisualMode.CANVAS) {
                        prev.copy(canvasReadiness = SurfaceReadiness.FIRST_FRAME_READY)
                    } else {
                        prev
                    }
                PlayerVisualMode.COVER -> prev
            }
        }
    }

    /** Marks [mode] failed for [mediaId] and silently falls back to the next eligible mode / COVER. */
    fun onSurfaceFailed(
        mediaId: String,
        mode: PlayerVisualMode,
    ) {
        _state.update { prev ->
            if (prev.mediaId != mediaId) return@update prev
            when (mode) {
                PlayerVisualMode.VIDEO -> prev.copy(videoReadiness = SurfaceReadiness.FAILED)
                PlayerVisualMode.CANVAS -> prev.copy(canvasReadiness = SurfaceReadiness.FAILED)
                PlayerVisualMode.COVER -> prev
            }
        }
    }

    /** Resets a parked/released surface back to [SurfaceReadiness.IDLE] (preserving [SurfaceReadiness.FAILED]). */
    fun onSurfaceParked(
        mediaId: String,
        mode: PlayerVisualMode,
    ) {
        _state.update { prev ->
            if (prev.mediaId != mediaId) return@update prev
            when (mode) {
                PlayerVisualMode.VIDEO -> prev.copy(videoReadiness = prev.videoReadiness.resetIfNotFailed())
                PlayerVisualMode.CANVAS -> prev.copy(canvasReadiness = prev.canvasReadiness.resetIfNotFailed())
                PlayerVisualMode.COVER -> prev
            }
        }
    }
}

private fun SurfaceReadiness.resetIfNotFailed(): SurfaceReadiness =
    if (this == SurfaceReadiness.FAILED) SurfaceReadiness.FAILED else SurfaceReadiness.IDLE
