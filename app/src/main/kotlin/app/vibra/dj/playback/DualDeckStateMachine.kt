/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.playback

import androidx.media3.common.Player

/**
 * Deterministic phase of the dual-deck A/B playback lifecycle.
 */
enum class DualDeckPhase {
    /** Single active deck plays normally (including native ExoPlayer gapless album transitions). */
    IDLE_SINGLE,

    /** Standby deck is pre-prepared with the next track at its cue point, muted and paused. */
    ARMED_STANDBY,

    /** Both decks are audible; UI/MediaSession still shows the outgoing track (`activeDeck`). */
    PRE_COMMIT_MIX,

    /**
     * Role swap has committed: incoming track is now `activeDeck` (UI/Lyrics/Notification already
     * switched) while the previous track finishes fading out its instrumental tail on `exitingDeck`.
     */
    POST_COMMIT_TAIL,
}

/**
 * Exact action that [DualDeckPlayer] must execute in response to a user or queue event.
 */
sealed interface DualDeckAction {
    data object None : DualDeckAction

    data object PauseBoth : DualDeckAction

    data object ResumeBoth : DualDeckAction

    data class PauseActiveAndFadeOutExiting(val fadeMs: Long = 50L) : DualDeckAction

    data class FadeOutStandbyAndRearm(val fadeMs: Long = 50L) : DualDeckAction

    data class FadeOutStandbyAndAbort(val fadeMs: Long = 50L) : DualDeckAction

    data class FadeOutExitingAndSeekActive(val fadeMs: Long = 50L) : DualDeckAction

    data class InstantSmartCommit(val rampMs: Long = 160L) : DualDeckAction

    data class FadeOutExitingAndAdvanceActive(val fadeMs: Long = 40L) : DualDeckAction

    data class FadeOutSecondaryAndSeekPrevious(val fadeMs: Long = 40L) : DualDeckAction

    data class FadeOutStandbyAndInvalidate(val fadeMs: Long = 100L) : DualDeckAction

    /** Queue mutated beyond the currently active track during POST_COMMIT_TAIL: keep tail alive! */
    data object KeepExitingTailAlive : DualDeckAction

    data object AbortAll : DualDeckAction
}

/**
 * Pure-Kotlin state machine governing A/B deck ownership, commit transitions, and deterministic
 * user-control behavior with zero Android framework dependencies.
 */
class DualDeckStateMachine {
    var phase: DualDeckPhase = DualDeckPhase.IDLE_SINGLE
        private set

    /** Index of the currently active deck (`0` = deckA, `1` = deckB). */
    var activeDeckIndex: Int = 0
        private set

    val secondaryDeckIndex: Int
        get() = 1 - activeDeckIndex

    var activeUid: Long? = null
        private set

    var standbyTargetIndex: Int = -1
        private set

    var standbyTargetUid: Long? = null
        private set

    var standbyTargetMediaId: String? = null
        private set

    var outStartMs: Long = Long.MAX_VALUE
        private set

    var pausedDuringPreCommit: Boolean = false
        private set

    fun setActiveItem(uid: Long?) {
        activeUid = uid
    }

    fun updateStandbyTargetIndex(newIndex: Int) {
        if (phase == DualDeckPhase.ARMED_STANDBY || phase == DualDeckPhase.PRE_COMMIT_MIX) {
            standbyTargetIndex = newIndex
        }
    }

    fun onArmStandby(
        targetCanonicalIndex: Int,
        targetUid: Long?,
        targetMediaId: String,
        plannedOutStartMs: Long = Long.MAX_VALUE,
    ): Boolean {
        if (phase != DualDeckPhase.IDLE_SINGLE && phase != DualDeckPhase.ARMED_STANDBY) return false
        phase = DualDeckPhase.ARMED_STANDBY
        standbyTargetIndex = targetCanonicalIndex
        standbyTargetUid = targetUid
        standbyTargetMediaId = targetMediaId
        outStartMs = plannedOutStartMs
        pausedDuringPreCommit = false
        return true
    }

    fun onStartPreCommitMix(
        targetCanonicalIndex: Int,
        targetUid: Long?,
        targetMediaId: String,
        plannedOutStartMs: Long,
    ): Boolean {
        if (phase != DualDeckPhase.IDLE_SINGLE && phase != DualDeckPhase.ARMED_STANDBY) return false
        phase = DualDeckPhase.PRE_COMMIT_MIX
        standbyTargetIndex = targetCanonicalIndex
        standbyTargetUid = targetUid
        standbyTargetMediaId = targetMediaId
        outStartMs = plannedOutStartMs
        pausedDuringPreCommit = false
        return true
    }

    /**
     * Atomically swaps deck ownership (`standbyDeck` becomes `activeDeck`) at the Musical Commit
     * Point (or end of plain crossfade).
     *
     * @param hasTailRemaining true if the outgoing deck still has a post-commit instrumental tail
     *   to fade out; false if the transition finishes right at commit.
     * @param repeatMode current canonical repeat mode; determines the Media3 transition reason so
     *   [app.vibra.playback.ProgressivePlayer] never swallows `REPEAT_MODE_ONE` events.
     * @return Media3 `Player.MediaItemTransitionReason` to emit atomically.
     */
    fun onCommitRoleSwap(
        hasTailRemaining: Boolean,
        repeatMode: Int,
    ): Int {
        check(phase == DualDeckPhase.PRE_COMMIT_MIX) { "Cannot commit role swap from phase=$phase" }
        activeDeckIndex = 1 - activeDeckIndex
        activeUid = standbyTargetUid
        standbyTargetIndex = -1
        standbyTargetUid = null
        standbyTargetMediaId = null
        outStartMs = Long.MAX_VALUE
        pausedDuringPreCommit = false
        phase = if (hasTailRemaining) DualDeckPhase.POST_COMMIT_TAIL else DualDeckPhase.IDLE_SINGLE
        return commitTransitionReason(repeatMode)
    }

    fun onTailFinished() {
        if (phase == DualDeckPhase.POST_COMMIT_TAIL) {
            phase = DualDeckPhase.IDLE_SINGLE
        }
    }

    /**
     * Atomically swaps active deck ownership in place while staying in [DualDeckPhase.IDLE_SINGLE].
     * Used by zero-stop pre-buffered quality hot-swap once the standby deck is buffered and aligned
     * to the live playback position.
     */
    fun swapActiveDeckInPlace(): Boolean {
        if (phase != DualDeckPhase.IDLE_SINGLE) return false
        activeDeckIndex = 1 - activeDeckIndex
        return true
    }

    fun onPause(): DualDeckAction =
        when (phase) {
            DualDeckPhase.IDLE_SINGLE, DualDeckPhase.ARMED_STANDBY -> DualDeckAction.None
            DualDeckPhase.PRE_COMMIT_MIX -> {
                pausedDuringPreCommit = true
                DualDeckAction.PauseBoth
            }
            DualDeckPhase.POST_COMMIT_TAIL -> {
                phase = DualDeckPhase.IDLE_SINGLE
                DualDeckAction.PauseActiveAndFadeOutExiting(fadeMs = 50L)
            }
        }

    fun onResume(): DualDeckAction =
        when (phase) {
            DualDeckPhase.PRE_COMMIT_MIX -> {
                if (pausedDuringPreCommit) {
                    pausedDuringPreCommit = false
                    DualDeckAction.ResumeBoth
                } else {
                    DualDeckAction.None
                }
            }
            else -> DualDeckAction.None
        }

    fun onSeekWithinCurrent(positionMs: Long): DualDeckAction =
        when (phase) {
            DualDeckPhase.IDLE_SINGLE -> DualDeckAction.None
            DualDeckPhase.ARMED_STANDBY -> DualDeckAction.None
            DualDeckPhase.PRE_COMMIT_MIX -> {
                pausedDuringPreCommit = false
                if (outStartMs != Long.MAX_VALUE && positionMs < outStartMs - 1_000L) {
                    phase = DualDeckPhase.ARMED_STANDBY
                    DualDeckAction.FadeOutStandbyAndRearm(fadeMs = 50L)
                } else {
                    clearStandbyTarget()
                    phase = DualDeckPhase.IDLE_SINGLE
                    DualDeckAction.FadeOutStandbyAndAbort(fadeMs = 50L)
                }
            }
            DualDeckPhase.POST_COMMIT_TAIL -> {
                phase = DualDeckPhase.IDLE_SINGLE
                DualDeckAction.FadeOutExitingAndSeekActive(fadeMs = 50L)
            }
        }

    fun onSkipNext(requestedTargetIndex: Int? = null): DualDeckAction =
        when (phase) {
            DualDeckPhase.IDLE_SINGLE -> DualDeckAction.None
            DualDeckPhase.ARMED_STANDBY -> {
                clearStandbyTarget()
                phase = DualDeckPhase.IDLE_SINGLE
                DualDeckAction.AbortAll
            }
            DualDeckPhase.PRE_COMMIT_MIX -> {
                val matchesStandby = requestedTargetIndex == null || requestedTargetIndex == standbyTargetIndex
                if (matchesStandby) {
                    DualDeckAction.InstantSmartCommit(rampMs = 160L)
                } else {
                    clearStandbyTarget()
                    phase = DualDeckPhase.IDLE_SINGLE
                    DualDeckAction.AbortAll
                }
            }
            DualDeckPhase.POST_COMMIT_TAIL -> {
                phase = DualDeckPhase.IDLE_SINGLE
                DualDeckAction.FadeOutExitingAndAdvanceActive(fadeMs = 40L)
            }
        }

    fun onSkipPrevious(): DualDeckAction =
        when (phase) {
            DualDeckPhase.IDLE_SINGLE -> DualDeckAction.None
            DualDeckPhase.ARMED_STANDBY, DualDeckPhase.PRE_COMMIT_MIX -> {
                clearStandbyTarget()
                phase = DualDeckPhase.IDLE_SINGLE
                DualDeckAction.FadeOutSecondaryAndSeekPrevious(fadeMs = 40L)
            }
            DualDeckPhase.POST_COMMIT_TAIL -> {
                phase = DualDeckPhase.IDLE_SINGLE
                DualDeckAction.FadeOutSecondaryAndSeekPrevious(fadeMs = 40L)
            }
        }

    /**
     * Evaluates a queue mutation (edit, reorder, Play Next, or `ProgressivePlayer.refill()`).
     *
     * Crucially, in [DualDeckPhase.POST_COMMIT_TAIL], mutations beyond the active track (such as
     * window-edge `refill()`) MUST NOT disturb the fading-out instrumental tail of the previous track.
     */
    fun onQueueMutated(
        newCurrentUid: Long?,
        newNextUid: Long?,
    ): DualDeckAction =
        when (phase) {
            DualDeckPhase.IDLE_SINGLE -> {
                activeUid = newCurrentUid
                DualDeckAction.None
            }
            DualDeckPhase.ARMED_STANDBY -> {
                activeUid = newCurrentUid
                if (standbyTargetUid != null && newNextUid == standbyTargetUid) {
                    DualDeckAction.None
                } else {
                    clearStandbyTarget()
                    phase = DualDeckPhase.IDLE_SINGLE
                    DualDeckAction.AbortAll
                }
            }
            DualDeckPhase.PRE_COMMIT_MIX -> {
                val sameActive = activeUid == null || newCurrentUid == activeUid
                val sameStandby = standbyTargetUid != null && newNextUid == standbyTargetUid
                if (sameActive && sameStandby) {
                    DualDeckAction.None
                } else {
                    activeUid = newCurrentUid
                    clearStandbyTarget()
                    phase = DualDeckPhase.IDLE_SINGLE
                    DualDeckAction.FadeOutStandbyAndInvalidate(fadeMs = 100L)
                }
            }
            DualDeckPhase.POST_COMMIT_TAIL -> {
                val sameActive = activeUid == null || newCurrentUid == activeUid
                if (sameActive) {
                    DualDeckAction.KeepExitingTailAlive
                } else {
                    activeUid = newCurrentUid
                    phase = DualDeckPhase.IDLE_SINGLE
                    DualDeckAction.AbortAll
                }
            }
        }

    fun onCastConnected(): DualDeckAction {
        if (phase == DualDeckPhase.IDLE_SINGLE) return DualDeckAction.None
        clearStandbyTarget()
        phase = DualDeckPhase.IDLE_SINGLE
        return DualDeckAction.AbortAll
    }

    fun resetToIdle() {
        clearStandbyTarget()
        phase = DualDeckPhase.IDLE_SINGLE
    }

    private fun clearStandbyTarget() {
        standbyTargetIndex = -1
        standbyTargetUid = null
        standbyTargetMediaId = null
        outStartMs = Long.MAX_VALUE
        pausedDuringPreCommit = false
    }

    companion object {
        fun commitTransitionReason(repeatMode: Int): Int =
            if (repeatMode == Player.REPEAT_MODE_ONE) {
                Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            } else {
                Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
            }

        fun physicalSpeed(
            userSpeed: Float,
            djRatio: Float,
        ): Float = (userSpeed * djRatio).coerceIn(0.5f, 2.0f)
    }
}
