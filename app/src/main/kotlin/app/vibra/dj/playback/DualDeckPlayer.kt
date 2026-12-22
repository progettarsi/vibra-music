/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.playback

import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.BasePlayer
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.PlaybackStats
import androidx.media3.exoplayer.analytics.PlaybackStatsListener
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.max

/**
 * Dual-deck A/B [Player] that eliminates audio repetition at the end of both Crossfade and Auto DJ
 * transitions by swapping physical deck ownership (`deckA <-> deckB`) instead of seeking the
 * primary player back to the incoming track.
 *
 * Placed directly beneath `CastPlayer` and `ProgressivePlayer`, [DualDeckPlayer] exposes a single
 * stable canonical timeline (`<= 100` items), preserves native ExoPlayer gapless transitions when
 * dual-deck mixing is inactive (e.g. inside albums), protects the fading-out tail deck during
 * `ProgressivePlayer.refill()`, and keeps `userPlaybackParameters` isolated from transient DJ
 * tempo-stretch ratios.
 */
@UnstableApi
class DualDeckPlayer(
    val deckA: ExoPlayer,
    val deckB: ExoPlayer,
    onStatsReady: (AnalyticsListener.EventTime, PlaybackStats) -> Unit,
    onActiveDeckChanged: (activeDeckIndex: Int, activeDeck: ExoPlayer) -> Unit = { _, _ -> },
    onDeckAudioSessionChanged: (deckIndex: Int, sessionId: Int) -> Unit = { _, _ -> },
    onStandbyError: (PlaybackException) -> Unit = {},
) : BasePlayer() {

    private var onStatsReadyCallback: ((AnalyticsListener.EventTime, PlaybackStats) -> Unit)? = onStatsReady
    private var onActiveDeckChangedCallback: ((activeDeckIndex: Int, activeDeck: ExoPlayer) -> Unit)? = onActiveDeckChanged
    private var onDeckAudioSessionChangedCallback: ((deckIndex: Int, sessionId: Int) -> Unit)? = onDeckAudioSessionChanged
    private var onStandbyErrorCallback: ((PlaybackException) -> Unit)? = onStandbyError

    val stateMachine = DualDeckStateMachine()

    private val decks = arrayOf(deckA, deckB)
    private val listeners = CopyOnWriteArrayList<Player.Listener>()

    private val canonicalItems = mutableListOf<MediaItem>()
    private var canonicalIndex: Int = 0
    private var canonicalRepeatMode: Int = REPEAT_MODE_OFF
    private var canonicalShuffleEnabled: Boolean = false
    private var canonicalPlaylistMetadata: MediaMetadata = MediaMetadata.EMPTY
    private var cachedTimeline: Timeline = Timeline.EMPTY
    private var cachedActiveDurationUs: Long = C.TIME_UNSET

    private var userPlaybackParameters: PlaybackParameters = PlaybackParameters.DEFAULT
    private val deckDjRatios = floatArrayOf(1f, 1f)
    private var desiredPlayWhenReady: Boolean = false
    private var userSkipSilenceEnabled: Boolean = false
    private var masterVolume: Float = 1f
    private val deckMixGains = floatArrayOf(1f, 0f)
    private var released = false

    private val suppressingDeckEvents = booleanArrayOf(false, false)
    private val deckListeners = Array<Player.Listener?>(2) { null }
    private val analyticsListeners = Array<PlaybackStatsListener?>(2) { null }

    /**
     * Tracks which deck index is currently authorized to forward playback stats. An aborted
     * standby pre-start that never committed is suppressed so History/Scrobble/Algo stay clean.
     */
    private val statsAuthorizedForDeck = booleanArrayOf(true, false)

    /** Callback notified when user transport/queue actions interrupt an active transition. */
    var onTransitionAction: ((DualDeckAction, targetIndex: Int?, positionMs: Long?) -> Unit)? = null

    /**
     * Policy hook deciding whether native ExoPlayer gapless chaining (`[current, next]`) should be
     * kept armed on `activeDeck`. When dual-deck transitions are active for the next track, native
     * chaining is withheld during `PRE_COMMIT_MIX` via `pauseAtEndOfMediaItems = true`.
     */
    var isNativeGaplessAllowed: ((outgoing: MediaItem, incoming: MediaItem) -> Boolean) = { _, _ -> true }

    val activeDeckIndex: Int
        get() = stateMachine.activeDeckIndex

    val standbyDeckIndex: Int
        get() = stateMachine.secondaryDeckIndex

    val activeDeck: ExoPlayer
        get() = decks[activeDeckIndex]

    val standbyDeck: ExoPlayer
        get() = decks[standbyDeckIndex]

    val phase: DualDeckPhase
        get() = stateMachine.phase

    val activeAudioSessionId: Int
        get() = activeDeck.audioSessionId

    init {
        for (i in decks.indices) {
            val deckIndex = i
            val deck = decks[deckIndex]
            val statsListener =
                PlaybackStatsListener(false) { eventTime, playbackStats ->
                    if (statsAuthorizedForDeck[deckIndex] && playbackStats.totalPlayTimeMs > 0L) {
                        onStatsReadyCallback?.invoke(eventTime, playbackStats)
                    }
                }
            analyticsListeners[deckIndex] = statsListener
            deck.addAnalyticsListener(statsListener)

            val listener = createDeckListener(deckIndex)
            deckListeners[deckIndex] = listener
            deck.addListener(listener)
        }
        deckA.volume = masterVolume
        deckB.volume = 0f
    }

    // ── Dual-Deck Transition API (called by MusicService) ─────────────────────────

    /**
     * Prepares [standbyDeck] with [targetItem] (at optional [cuePositionMs]) while muted and paused.
     */
    fun armStandbyDeck(
        targetCanonicalIndex: Int,
        targetItem: MediaItem,
        cuePositionMs: Long = 0L,
    ): Boolean {
        if (released) return false
        if (targetCanonicalIndex !in canonicalItems.indices) return false
        val targetUid = extractUid(targetItem)
        val alreadyArmed =
            phase == DualDeckPhase.ARMED_STANDBY &&
                stateMachine.standbyTargetIndex == targetCanonicalIndex &&
                stateMachine.standbyTargetMediaId == targetItem.mediaId &&
                stateMachine.standbyTargetUid == targetUid
        if (alreadyArmed) {
            if (cuePositionMs > 0L && standbyDeck.currentPosition < cuePositionMs - 100L) {
                standbyDeck.seekTo(cuePositionMs)
            }
            return true
        }

        if (!stateMachine.onArmStandby(targetCanonicalIndex, targetUid, targetItem.mediaId)) {
            return false
        }

        val standbyIdx = standbyDeckIndex
        val standby = decks[standbyIdx]
        statsAuthorizedForDeck[standbyIdx] = false
        deckMixGains[standbyIdx] = 0f
        suppressEvents(standbyIdx) {
            standby.playWhenReady = false
            standby.repeatMode = REPEAT_MODE_OFF
            standby.pauseAtEndOfMediaItems = false
            standby.skipSilenceEnabled = effectiveSkipSilence()
            standby.playbackParameters = userPlaybackParameters
            standby.volume = 0f
            standby.setMediaItem(targetItem, cuePositionMs.coerceAtLeast(0L))
            standby.prepare()
        }
        return true
    }

    /**
     * Transitions from `ARMED_STANDBY` into `PRE_COMMIT_MIX`: disables `SilenceSkipping`, holds
     * `activeDeck` at end-of-item so it never natively jumps ahead, and sets initial incoming speed.
     */
    fun beginPreCommitMix(
        targetCanonicalIndex: Int,
        targetItem: MediaItem,
        outStartMs: Long,
        initialIncomingDjRatio: Float = 1.0f,
    ): Boolean {
        if (released) return false
        val targetUid = extractUid(targetItem)
        if (!stateMachine.onStartPreCommitMix(targetCanonicalIndex, targetUid, targetItem.mediaId, outStartMs)) {
            return false
        }

        // Prevent activeDeck from auto-advancing, double-downloading songB, or skipping silence during the overlap.
        suppressEvents(activeDeckIndex) {
            if (activeDeck.mediaItemCount > 1) {
                activeDeck.removeMediaItems(1, activeDeck.mediaItemCount)
            }
            activeDeck.pauseAtEndOfMediaItems = true
            activeDeck.repeatMode = REPEAT_MODE_OFF
        }
        applyEffectiveSkipSilenceToBothDecks()

        deckDjRatios[activeDeckIndex] = 1f
        deckDjRatios[standbyDeckIndex] = initialIncomingDjRatio
        applyPhysicalPlaybackParameters(standbyDeckIndex)
        return true
    }

    /** Updates the standby (incoming) deck DJ speed ratio while preserving user speed and pitch. */
    fun setStandbyDjSpeedRatio(djRatio: Float) {
        if (released) return
        deckDjRatios[standbyDeckIndex] = djRatio
        applyPhysicalPlaybackParameters(standbyDeckIndex)
    }

    /** Updates the active (outgoing) deck DJ speed ratio (used for M4 Shared Tempo Bridge on instrumental outros). */
    fun setActiveDjSpeedRatio(djRatio: Float) {
        if (released) return
        deckDjRatios[activeDeckIndex] = djRatio
        applyPhysicalPlaybackParameters(activeDeckIndex)
    }

    /** Re-evaluates native ExoPlayer gapless chaining (`[current, next]`) when transition settings change. */
    fun refreshGaplessChaining() {
        if (released || phase != DualDeckPhase.IDLE_SINGLE) return
        suppressEvents(activeDeckIndex) {
            syncActiveDeckNextItemLocked(activeDeckIndex)
        }
    }

    private fun applyPhysicalPlaybackParameters(deckIndex: Int) {
        val speed = DualDeckStateMachine.physicalSpeed(userPlaybackParameters.speed, deckDjRatios[deckIndex])
        val target = PlaybackParameters(speed, userPlaybackParameters.pitch)
        val deck = decks[deckIndex]
        if (kotlin.math.abs(deck.playbackParameters.speed - speed) >= 0.001f ||
            deck.playbackParameters.pitch != target.pitch
        ) {
            deck.playbackParameters = target
        }
    }

    /** Sets per-deck mix gain multipliers (`0..1`), scaled transparently by [masterVolume]. */
    fun setMixGains(
        outgoingDeckIndex: Int,
        outgoingGain: Float,
        incomingDeckIndex: Int,
        incomingGain: Float,
    ) {
        if (released) return
        deckMixGains[outgoingDeckIndex] = outgoingGain.coerceAtLeast(0f)
        deckMixGains[incomingDeckIndex] = incomingGain.coerceAtLeast(0f)
        applyPhysicalVolumes()
    }

    /**
     * Atomically swaps `standbyDeck` into `activeDeck` at the Musical Commit Point with **0.00 ms
     * seek/handoff repetition**.
     *
     * The incoming track keeps playing uninterrupted on its own `ExoPlayer` / `AudioTrack`.
     * `DualDeckPlayer` updates `canonicalIndex`, silently chains the subsequent track for gapless
     * readiness, and emits exactly one atomic `onPositionDiscontinuity` + `onMediaItemTransition`.
     */
    fun commitRoleSwap(hasTailRemaining: Boolean): Boolean {
        if (released || phase != DualDeckPhase.PRE_COMMIT_MIX) return false
        val targetIndex = stateMachine.standbyTargetIndex
        if (targetIndex !in canonicalItems.indices) return false

        val oldActiveIdx = activeDeckIndex
        val newActiveIdx = standbyDeckIndex
        val oldIndex = canonicalIndex
        val oldItem = canonicalItems.getOrNull(oldIndex)
        val oldPosMs = decks[oldActiveIdx].currentPosition.coerceAtLeast(0L)

        // Commit state machine first so all Player getters immediately report the new active deck.
        val transitionReason = stateMachine.onCommitRoleSwap(hasTailRemaining, canonicalRepeatMode)
        canonicalIndex = targetIndex
        statsAuthorizedForDeck[newActiveIdx] = true

        val newActive = decks[newActiveIdx]
        val exiting = decks[oldActiveIdx]
        val newItem = canonicalItems[targetIndex]
        val newPosMs = newActive.currentPosition.coerceAtLeast(0L)

        // Ensure new active deck has normal end-of-item behavior and next gapless item queued.
        suppressEvents(newActiveIdx) {
            newActive.playWhenReady = desiredPlayWhenReady
            newActive.pauseAtEndOfMediaItems = false
            newActive.repeatMode =
                if (canonicalRepeatMode == REPEAT_MODE_ONE) REPEAT_MODE_ONE else REPEAT_MODE_OFF
            syncActiveDeckNextItemLocked(newActiveIdx)
        }

        if (!hasTailRemaining) {
            resetDeckToIdleStandby(oldActiveIdx)
            deckDjRatios[newActiveIdx] = 1f
            applyPhysicalPlaybackParameters(newActiveIdx)
            deckMixGains[newActiveIdx] = 1f
            deckMixGains[oldActiveIdx] = 0f
            applyPhysicalVolumes()
            applyEffectiveSkipSilenceToBothDecks()
        } else {
            // Keep exiting deck playing its instrumental tail without advancing to another item.
            exiting.pauseAtEndOfMediaItems = true
            exiting.repeatMode = REPEAT_MODE_OFF
        }

        cachedActiveDurationUs = newActive.duration.takeIf { it != C.TIME_UNSET && it > 0L }?.times(1_000L) ?: C.TIME_UNSET
        rebuildCanonicalTimeline()

        // Emit ONE atomic transition to CastPlayer -> ProgressivePlayer -> MediaSession -> MusicService.
        if (listeners.isNotEmpty()) {
            val tl = cachedTimeline
            val effectiveCommands = availableCommands
            val oldInfo = positionInfo(oldIndex, oldItem, oldPosMs)
            val newInfo = positionInfo(targetIndex, newItem, newPosMs)
            notifyListeners { listener ->
                listener.onTimelineChanged(tl, TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
                listener.onPositionDiscontinuity(oldInfo, newInfo, DISCONTINUITY_REASON_AUTO_TRANSITION)
                listener.onMediaItemTransition(newItem, transitionReason)
                listener.onAvailableCommandsChanged(effectiveCommands)
                listener.onEvents(
                    this,
                    Player.Events(
                        FlagSet.Builder()
                            .add(EVENT_TIMELINE_CHANGED)
                            .add(EVENT_POSITION_DISCONTINUITY)
                            .add(EVENT_MEDIA_ITEM_TRANSITION)
                            .add(EVENT_AVAILABLE_COMMANDS_CHANGED)
                            .build(),
                    ),
                )
            }
        }
        onActiveDeckChangedCallback?.invoke(newActiveIdx, newActive)
        return true
    }

    /** Stops and clears the exiting tail deck after `POST_COMMIT_TAIL` completes. */
    fun finishExitingTail() {
        if (released) return
        val exitingIdx = standbyDeckIndex
        stateMachine.onTailFinished()
        resetDeckToIdleStandby(exitingIdx)
        deckMixGains[activeDeckIndex] = 1f
        deckMixGains[exitingIdx] = 0f
        deckDjRatios[activeDeckIndex] = 1f
        applyPhysicalPlaybackParameters(activeDeckIndex)
        applyPhysicalVolumes()
        applyEffectiveSkipSilenceToBothDecks()
    }

    /** Cancels any armed/active transition and restores single-deck playback on [activeDeck]. */
    fun resetToSingleDeck() {
        if (released) return
        val activeIdx = activeDeckIndex
        val secondaryIdx = standbyDeckIndex
        stateMachine.resetToIdle()
        resetDeckToIdleStandby(secondaryIdx)
        deckMixGains[activeIdx] = 1f
        deckMixGains[secondaryIdx] = 0f
        deckDjRatios[activeIdx] = 1f
        suppressEvents(activeIdx) {
            decks[activeIdx].pauseAtEndOfMediaItems = false
            decks[activeIdx].repeatMode =
                if (canonicalRepeatMode == REPEAT_MODE_ONE) REPEAT_MODE_ONE else REPEAT_MODE_OFF
            applyPhysicalPlaybackParameters(activeIdx)
            syncActiveDeckNextItemLocked(activeIdx)
        }
        applyPhysicalVolumes()
        applyEffectiveSkipSilenceToBothDecks()
    }

    fun setSkipSilenceEnabled(enabled: Boolean) {
        userSkipSilenceEnabled = enabled
        applyEffectiveSkipSilenceToBothDecks()
    }

    fun setAudioOffloadEnabled(enabled: Boolean) {
        val mode =
            if (enabled) {
                TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
            } else {
                TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
            }
        for (deck in decks) {
            deck.trackSelectionParameters =
                deck.trackSelectionParameters
                    .buildUpon()
                    .setAudioOffloadPreferences(
                        TrackSelectionParameters.AudioOffloadPreferences.Builder()
                            .setAudioOffloadMode(mode)
                            .setIsGaplessSupportRequired(true)
                            .setIsSpeedChangeSupportRequired(true)
                            .build(),
                    ).build()
        }
    }

    // ── Media3 BasePlayer / Player Implementation ─────────────────────────────────

    override fun getApplicationLooper(): Looper = activeDeck.applicationLooper

    override fun addListener(listener: Player.Listener) {
        if (listener !in listeners) {
            listeners.add(listener)
        }
    }

    override fun removeListener(listener: Player.Listener) {
        listeners.remove(listener)
    }

    override fun setMediaItems(
        mediaItems: MutableList<MediaItem>,
        resetPosition: Boolean,
    ) {
        val startIndex = if (resetPosition || canonicalItems.isEmpty()) 0 else canonicalIndex.coerceIn(0, max(0, mediaItems.lastIndex))
        val startPos = if (resetPosition) C.TIME_UNSET else currentPosition
        setMediaItems(mediaItems, startIndex, startPos)
    }

    override fun setMediaItems(
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ) {
        if (released) return
        val newList = mediaItems.toList()
        val safeIndex = if (newList.isEmpty()) 0 else startIndex.coerceIn(0, newList.lastIndex)
        val newCurrentUid = newList.getOrNull(safeIndex)?.let(::extractUid)
        val newNextUid = nextIndexIn(newList, safeIndex)?.let { newList[it] }?.let(::extractUid)

        // Window-edge Skip Next via ProgressivePlayer.refill() during PRE_COMMIT_MIX -> InstantSmartCommit!
        if (phase == DualDeckPhase.PRE_COMMIT_MIX &&
            newCurrentUid != null &&
            newCurrentUid == stateMachine.standbyTargetUid &&
            (startPositionMs <= 0L || startPositionMs == C.TIME_UNSET)
        ) {
            canonicalItems.clear()
            canonicalItems.addAll(newList)
            stateMachine.updateStandbyTargetIndex(safeIndex)
            rebuildCanonicalTimeline()
            val instantAction = stateMachine.onSkipNext(safeIndex)
            if (instantAction is DualDeckAction.InstantSmartCommit) {
                val callback = onTransitionAction
                if (callback != null) {
                    callback.invoke(instantAction, safeIndex, 0L)
                    return
                }
                commitRoleSwap(hasTailRemaining = false)
                return
            }
        }

        val action = stateMachine.onQueueMutated(newCurrentUid, newNextUid)
        val keepPlayingCurrent =
            newList.isNotEmpty() &&
                newCurrentUid != null &&
                newCurrentUid == extractUid(canonicalItems.getOrNull(canonicalIndex)) &&
                (startPositionMs == C.TIME_UNSET || startPositionMs == currentPosition)

        canonicalItems.clear()
        canonicalItems.addAll(newList)
        canonicalIndex = safeIndex
        stateMachine.setActiveItem(newCurrentUid)

        if (action == DualDeckAction.KeepExitingTailAlive && keepPlayingCurrent) {
            // POST_COMMIT_TAIL + same active item: update canonical playlist and next item only!
            suppressEvents(activeDeckIndex) {
                syncActiveDeckNextItemLocked(activeDeckIndex)
            }
            rebuildCanonicalTimeline()
            notifyTimelineChanged(TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
            return
        }

        if (action != DualDeckAction.None && action != DualDeckAction.KeepExitingTailAlive) {
            onTransitionAction?.invoke(action, null, null)
            resetToSingleDeck()
        }

        val activeIdx = activeDeckIndex
        suppressEvents(activeIdx) {
            if (canonicalItems.isEmpty()) {
                decks[activeIdx].clearMediaItems()
                cachedActiveDurationUs = C.TIME_UNSET
            } else if (keepPlayingCurrent && decks[activeIdx].mediaItemCount > 0) {
                if (decks[activeIdx].getMediaItemAt(0) != canonicalItems[canonicalIndex]) {
                    decks[activeIdx].replaceMediaItem(0, canonicalItems[canonicalIndex])
                }
                syncActiveDeckNextItemLocked(activeIdx)
                if (cachedActiveDurationUs == C.TIME_UNSET) {
                    val d = decks[activeIdx].duration
                    if (d != C.TIME_UNSET && d > 0L) {
                        cachedActiveDurationUs = d * 1_000L
                    }
                }
            } else {
                val physicalItems = buildPhysicalItemsFor(canonicalIndex)
                val pos = if (startPositionMs == C.TIME_UNSET) 0L else startPositionMs.coerceAtLeast(0L)
                decks[activeIdx].setMediaItems(physicalItems, 0, pos)
                statsAuthorizedForDeck[activeIdx] = true
                cachedActiveDurationUs = C.TIME_UNSET
            }
        }
        rebuildCanonicalTimeline()
        notifyTimelineChanged(TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
    }

    override fun addMediaItems(index: Int, mediaItems: MutableList<MediaItem>) {
        if (released || mediaItems.isEmpty()) return
        val insertAt = index.coerceIn(0, canonicalItems.size)
        val wasEmpty = canonicalItems.isEmpty()
        canonicalItems.addAll(insertAt, mediaItems)
        if (!wasEmpty && insertAt <= canonicalIndex) {
            canonicalIndex += mediaItems.size
        }
        handleCanonicalPlaylistMutation(wasEmpty)
    }

    override fun moveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int) {
        if (released || canonicalItems.isEmpty()) return
        val from = fromIndex.coerceIn(0, canonicalItems.size)
        val to = toIndex.coerceIn(from, canonicalItems.size)
        if (from == to) return
        val currentItemRef = canonicalItems.getOrNull(canonicalIndex)
        val moved = canonicalItems.subList(from, to).toList()
        canonicalItems.subList(from, to).clear()
        val target = newIndex.coerceIn(0, canonicalItems.size)
        canonicalItems.addAll(target, moved)
        currentItemRef?.let { ref ->
            val found = canonicalItems.indexOfFirst { sameLogicalItem(it, ref) }
            if (found >= 0) canonicalIndex = found
        }
        handleCanonicalPlaylistMutation(wasEmpty = false)
    }

    override fun replaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: MutableList<MediaItem>) {
        if (released) return
        val from = fromIndex.coerceIn(0, canonicalItems.size)
        val to = toIndex.coerceIn(from, canonicalItems.size)
        val currentReplaced = canonicalIndex in from until to
        canonicalItems.subList(from, to).clear()
        canonicalItems.addAll(from, mediaItems)
        if (canonicalItems.isEmpty()) {
            canonicalIndex = 0
        } else if (canonicalIndex >= to) {
            canonicalIndex = (canonicalIndex - (to - from) + mediaItems.size).coerceIn(0, canonicalItems.lastIndex)
        } else {
            canonicalIndex = canonicalIndex.coerceIn(0, canonicalItems.lastIndex)
        }
        if (currentReplaced) {
            cachedActiveDurationUs = C.TIME_UNSET
            if (canonicalItems.isNotEmpty()) {
                suppressEvents(activeDeckIndex) {
                    if (activeDeck.mediaItemCount > 0) {
                        activeDeck.replaceMediaItem(0, canonicalItems[canonicalIndex])
                    } else {
                        activeDeck.setMediaItems(buildPhysicalItemsFor(canonicalIndex), 0, 0L)
                    }
                }
            }
        }
        handleCanonicalPlaylistMutation(wasEmpty = false)
    }

    /**
     * Re-creates only the active deck's physical MediaSource at [positionMs] while leaving
     * canonical queue, index, shuffle, repeat, and MediaSession metadata completely intact.
     * Used for instant rollback after a fatal active-deck error without firing spurious transitions.
     */
    fun hotSwapCurrentItemAt(
        positionMs: Long,
        playWhenReady: Boolean = true,
    ): Boolean {
        if (released || canonicalItems.isEmpty() || canonicalIndex !in canonicalItems.indices) return false
        val safePosition = positionMs.coerceAtLeast(0L)
        val physicalItems = buildPhysicalItemsFor(canonicalIndex)
        if (physicalItems.isEmpty()) return false
        suppressEvents(activeDeckIndex) {
            activeDeck.setMediaItems(physicalItems, 0, safePosition)
            activeDeck.prepare()
            activeDeck.playWhenReady = playWhenReady
        }
        return true
    }

    /**
     * Prepares the muted [standbyDeck] with the current canonical item at [cuePositionMs] while
     * [activeDeck] continues playing uninterrupted (zero-stop pre-buffered quality hot-swap).
     * Requires [DualDeckPhase.IDLE_SINGLE] so active crossfade/AutoDJ transitions are never disturbed.
     */
    fun prepareStandbyForQualityHotSwap(cuePositionMs: Long): Boolean {
        if (released || phase != DualDeckPhase.IDLE_SINGLE) return false
        if (canonicalItems.isEmpty() || canonicalIndex !in canonicalItems.indices) return false
        val currentItem = canonicalItems[canonicalIndex]
        val standbyIdx = standbyDeckIndex
        val standby = decks[standbyIdx]
        statsAuthorizedForDeck[standbyIdx] = false
        deckMixGains[standbyIdx] = 0f
        deckDjRatios[standbyIdx] = 1f
        suppressEvents(standbyIdx) {
            standby.playWhenReady = false
            standby.repeatMode =
                if (canonicalRepeatMode == REPEAT_MODE_ONE) REPEAT_MODE_ONE else REPEAT_MODE_OFF
            standby.pauseAtEndOfMediaItems = false
            standby.skipSilenceEnabled = effectiveSkipSilence()
            standby.playbackParameters = userPlaybackParameters
            standby.volume = 0f
            standby.setMediaItem(currentItem, cuePositionMs.coerceAtLeast(0L))
            standby.prepare()
        }
        return true
    }

    /** Starts playback on the muted, pre-buffered [standbyDeck] just before the equal-power crossfade. */
    fun startStandbyQualityHotSwapPlayback(): Boolean {
        if (released || phase != DualDeckPhase.IDLE_SINGLE) return false
        val standbyIdx = standbyDeckIndex
        val standby = decks[standbyIdx]
        suppressEvents(standbyIdx) {
            deckMixGains[standbyIdx] = 0f
            standby.volume = 0f
            standby.playWhenReady = desiredPlayWhenReady
        }
        return true
    }

    /**
     * Atomically promotes the already-playing [standbyDeck] to [activeDeck] after a zero-stop
     * quality hot-swap crossfade, without emitting any spurious media item transitions.
     */
    fun commitPreBufferedQualityHotSwap(): Boolean {
        if (released || phase != DualDeckPhase.IDLE_SINGLE) return false
        val oldActiveIdx = activeDeckIndex
        val newActiveIdx = standbyDeckIndex
        if (!stateMachine.swapActiveDeckInPlace()) return false
        val newActive = decks[newActiveIdx]
        statsAuthorizedForDeck[newActiveIdx] = true
        statsAuthorizedForDeck[oldActiveIdx] = false
        suppressEvents(newActiveIdx) {
            newActive.playWhenReady = desiredPlayWhenReady
            newActive.pauseAtEndOfMediaItems = false
            newActive.repeatMode =
                if (canonicalRepeatMode == REPEAT_MODE_ONE) REPEAT_MODE_ONE else REPEAT_MODE_OFF
            syncActiveDeckNextItemLocked(newActiveIdx)
        }
        deckMixGains[newActiveIdx] = 1f
        deckMixGains[oldActiveIdx] = 0f
        deckDjRatios[newActiveIdx] = 1f
        applyPhysicalPlaybackParameters(newActiveIdx)
        applyPhysicalVolumes()
        resetDeckToIdleStandby(oldActiveIdx)
        syncActiveDurationAndNotifyIfChanged(newActive)
        onActiveDeckChangedCallback?.invoke(newActiveIdx, newActive)
        return true
    }

    /** Silently tears down an aborted/failed quality hot-swap on [standbyDeck] without touching [activeDeck]. */
    fun abortPreBufferedQualityHotSwap() {
        if (released || phase != DualDeckPhase.IDLE_SINGLE) return
        val activeIdx = activeDeckIndex
        val standbyIdx = standbyDeckIndex
        resetDeckToIdleStandby(standbyIdx)
        deckMixGains[activeIdx] = 1f
        deckMixGains[standbyIdx] = 0f
        applyPhysicalVolumes()
    }

    override fun removeMediaItems(fromIndex: Int, toIndex: Int) {
        if (released || canonicalItems.isEmpty()) return
        val from = fromIndex.coerceIn(0, canonicalItems.size)
        val to = toIndex.coerceIn(from, canonicalItems.size)
        if (from == to) return
        val removedCurrent = canonicalIndex in from until to
        canonicalItems.subList(from, to).clear()
        when {
            canonicalItems.isEmpty() -> canonicalIndex = 0
            canonicalIndex >= to -> canonicalIndex -= (to - from)
            removedCurrent -> canonicalIndex = from.coerceIn(0, canonicalItems.lastIndex)
        }
        if (removedCurrent) {
            cachedActiveDurationUs = C.TIME_UNSET
            val action = stateMachine.onQueueMutated(extractUid(canonicalItems.getOrNull(canonicalIndex)), null)
            if (action != DualDeckAction.None) {
                onTransitionAction?.invoke(action, null, null)
                resetToSingleDeck()
            }
            suppressEvents(activeDeckIndex) {
                if (canonicalItems.isEmpty()) {
                    activeDeck.clearMediaItems()
                } else {
                    activeDeck.setMediaItems(buildPhysicalItemsFor(canonicalIndex), 0, 0L)
                }
            }
        }
        handleCanonicalPlaylistMutation(wasEmpty = false)
    }

    override fun seekTo(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
        isRepeatingCurrentItem: Boolean,
    ) {
        if (released || canonicalItems.isEmpty()) return
        val safeIndex = mediaItemIndex.coerceIn(0, canonicalItems.lastIndex)
        val safePos = if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L)

        // Same item seek within current track
        if (safeIndex == canonicalIndex && !isRepeatingCurrentItem) {
            val oldPosMs = activeDeck.currentPosition.coerceAtLeast(0L)
            val currentItem = canonicalItems.getOrNull(canonicalIndex)
            val action = stateMachine.onSeekWithinCurrent(safePos)
            if (action != DualDeckAction.None) {
                onTransitionAction?.invoke(action, safeIndex, safePos)
                if (action is DualDeckAction.FadeOutExitingAndSeekActive || action is DualDeckAction.FadeOutStandbyAndAbort) {
                    resetToSingleDeck()
                }
            }
            suppressEvents(activeDeckIndex) {
                activeDeck.seekTo(0, safePos)
            }
            val oldInfo = positionInfo(canonicalIndex, currentItem, oldPosMs)
            val newInfo = positionInfo(canonicalIndex, currentItem, safePos)
            notifyListeners { listener ->
                listener.onPositionDiscontinuity(oldInfo, newInfo, DISCONTINUITY_REASON_SEEK)
                listener.onEvents(
                    this,
                    Player.Events(FlagSet.Builder().add(EVENT_POSITION_DISCONTINUITY).build()),
                )
            }
            return
        }

        // Skip-next into the already-playing standby track during PRE_COMMIT_MIX -> Instant Smart Commit!
        if (phase == DualDeckPhase.PRE_COMMIT_MIX &&
            safeIndex == stateMachine.standbyTargetIndex &&
            safePos == 0L
        ) {
            val action = stateMachine.onSkipNext(safeIndex)
            if (action is DualDeckAction.InstantSmartCommit) {
                val callback = onTransitionAction
                if (callback != null) {
                    callback.invoke(action, safeIndex, 0L)
                    return
                }
                commitRoleSwap(hasTailRemaining = false)
                return
            }
        }

        // Any other item jump cancels active transition cleanly and seeks activeDeck to the new item.
        if (phase != DualDeckPhase.IDLE_SINGLE) {
            val action =
                if (safeIndex == nextIndexIn(canonicalItems, canonicalIndex)) {
                    stateMachine.onSkipNext(safeIndex)
                } else {
                    stateMachine.onSkipPrevious()
                }
            onTransitionAction?.invoke(action, safeIndex, safePos)
            resetToSingleDeck()
        }

        val oldIndex = canonicalIndex
        val oldItem = canonicalItems.getOrNull(oldIndex)
        val oldPosMs = activeDeck.currentPosition.coerceAtLeast(0L)
        canonicalIndex = safeIndex
        val newItem = canonicalItems[safeIndex]
        stateMachine.setActiveItem(extractUid(newItem))
        cachedActiveDurationUs = C.TIME_UNSET

        val activeIdx = activeDeckIndex
        suppressEvents(activeIdx) {
            decks[activeIdx].setMediaItems(buildPhysicalItemsFor(safeIndex), 0, safePos)
            statsAuthorizedForDeck[activeIdx] = true
        }
        rebuildCanonicalTimeline()

        if (listeners.isNotEmpty()) {
            val tl = cachedTimeline
            val effectiveCommands = availableCommands
            val oldInfo = positionInfo(oldIndex, oldItem, oldPosMs)
            val newInfo = positionInfo(safeIndex, newItem, safePos)
            val transitionReason =
                if (isRepeatingCurrentItem) {
                    MEDIA_ITEM_TRANSITION_REASON_REPEAT
                } else {
                    MEDIA_ITEM_TRANSITION_REASON_SEEK
                }
            notifyListeners { listener ->
                listener.onTimelineChanged(tl, TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
                listener.onPositionDiscontinuity(oldInfo, newInfo, DISCONTINUITY_REASON_SEEK)
                listener.onMediaItemTransition(newItem, transitionReason)
                listener.onAvailableCommandsChanged(effectiveCommands)
                listener.onEvents(
                    this,
                    Player.Events(
                        FlagSet.Builder()
                            .add(EVENT_TIMELINE_CHANGED)
                            .add(EVENT_POSITION_DISCONTINUITY)
                            .add(EVENT_MEDIA_ITEM_TRANSITION)
                            .add(EVENT_AVAILABLE_COMMANDS_CHANGED)
                            .build(),
                    ),
                )
            }
        }
    }

    override fun getAvailableCommands(): Player.Commands {
        val builder = activeDeck.availableCommands.buildUpon()
        for (command in effectiveCanonicalCommands()) {
            builder.add(command)
        }
        return builder.build()
    }

    internal fun effectiveCanonicalCommands(): Set<Int> =
        buildSet {
            add(COMMAND_CHANGE_MEDIA_ITEMS)
            add(COMMAND_SET_MEDIA_ITEM)
            add(COMMAND_GET_CURRENT_MEDIA_ITEM)
            add(COMMAND_GET_TIMELINE)
            if (hasNextMediaItem()) add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            if (hasPreviousMediaItem()) add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        }

    override fun prepare() {
        activeDeck.prepare()
    }

    override fun getPlaybackState(): Int {
        val state = activeDeck.playbackState
        if (phase == DualDeckPhase.PRE_COMMIT_MIX && state == STATE_ENDED) {
            return standbyDeck.playbackState
        }
        return state
    }

    override fun getPlaybackSuppressionReason(): Int = activeDeck.playbackSuppressionReason

    override fun getPlayerError(): PlaybackException? = activeDeck.playerError

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (released) return
        desiredPlayWhenReady = playWhenReady
        if (!playWhenReady) {
            val action = stateMachine.onPause()
            when (action) {
                DualDeckAction.PauseBoth -> {
                    activeDeck.playWhenReady = false
                    standbyDeck.playWhenReady = false
                    onTransitionAction?.invoke(action, null, null)
                    return
                }
                is DualDeckAction.PauseActiveAndFadeOutExiting -> {
                    onTransitionAction?.invoke(action, null, null)
                    activeDeck.playWhenReady = false
                    resetDeckToIdleStandby(standbyDeckIndex)
                    deckDjRatios[0] = 1f
                    deckDjRatios[1] = 1f
                    applyPhysicalPlaybackParameters(activeDeckIndex)
                    applyPhysicalPlaybackParameters(standbyDeckIndex)
                    activeDeck.pauseAtEndOfMediaItems = false
                    syncActiveDeckNextItemLocked(activeDeckIndex)
                    deckMixGains[activeDeckIndex] = 1f
                    deckMixGains[standbyDeckIndex] = 0f
                    applyPhysicalVolumes()
                    applyEffectiveSkipSilenceToBothDecks()
                    return
                }
                else -> Unit
            }
        } else {
            val action = stateMachine.onResume()
            if (action == DualDeckAction.ResumeBoth) {
                activeDeck.playWhenReady = true
                standbyDeck.playWhenReady = true
                onTransitionAction?.invoke(action, null, null)
                return
            }
        }
        activeDeck.playWhenReady = playWhenReady
    }

    override fun getPlayWhenReady(): Boolean = desiredPlayWhenReady

    override fun setRepeatMode(repeatMode: Int) {
        if (canonicalRepeatMode == repeatMode) return
        canonicalRepeatMode = repeatMode
        if (phase == DualDeckPhase.IDLE_SINGLE || phase == DualDeckPhase.ARMED_STANDBY) {
            suppressEvents(activeDeckIndex) {
                activeDeck.repeatMode = if (repeatMode == REPEAT_MODE_ONE) REPEAT_MODE_ONE else REPEAT_MODE_OFF
                syncActiveDeckNextItemLocked(activeDeckIndex)
            }
        }
        if (listeners.isNotEmpty()) {
            val effectiveCommands = availableCommands
            notifyListeners { listener ->
                listener.onRepeatModeChanged(repeatMode)
                listener.onAvailableCommandsChanged(effectiveCommands)
                listener.onEvents(
                    this,
                    Player.Events(
                        FlagSet.Builder()
                            .add(EVENT_REPEAT_MODE_CHANGED)
                            .add(EVENT_AVAILABLE_COMMANDS_CHANGED)
                            .build(),
                    ),
                )
            }
        }
    }

    override fun getRepeatMode(): Int = canonicalRepeatMode

    override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
        if (canonicalShuffleEnabled == shuffleModeEnabled) return
        canonicalShuffleEnabled = shuffleModeEnabled
        notifyListeners { listener ->
            listener.onShuffleModeEnabledChanged(shuffleModeEnabled)
            listener.onEvents(
                this,
                Player.Events(FlagSet.Builder().add(EVENT_SHUFFLE_MODE_ENABLED_CHANGED).build()),
            )
        }
    }

    override fun getShuffleModeEnabled(): Boolean = canonicalShuffleEnabled

    override fun isLoading(): Boolean = activeDeck.isLoading

    override fun getSeekBackIncrement(): Long = activeDeck.seekBackIncrement

    override fun getSeekForwardIncrement(): Long = activeDeck.seekForwardIncrement

    override fun getMaxSeekToPreviousPosition(): Long = activeDeck.maxSeekToPreviousPosition

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        userPlaybackParameters = playbackParameters
        applyPhysicalPlaybackParameters(0)
        applyPhysicalPlaybackParameters(1)
        notifyListeners { listener ->
            listener.onPlaybackParametersChanged(userPlaybackParameters)
            listener.onEvents(
                this,
                Player.Events(FlagSet.Builder().add(EVENT_PLAYBACK_PARAMETERS_CHANGED).build()),
            )
        }
    }

    override fun getPlaybackParameters(): PlaybackParameters = userPlaybackParameters

    override fun stop() {
        resetToSingleDeck()
        activeDeck.stop()
    }

    override fun release() {
        if (released) return
        released = true
        stateMachine.resetToIdle()
        for (i in decks.indices) {
            deckListeners[i]?.let { decks[i].removeListener(it) }
            deckListeners[i] = null
            analyticsListeners[i]?.let { decks[i].removeAnalyticsListener(it) }
            analyticsListeners[i] = null
            runCatching { decks[i].stop() }
            runCatching { decks[i].clearMediaItems() }
            runCatching { decks[i].release() }
        }
        listeners.clear()
        canonicalItems.clear()
        cachedTimeline = Timeline.EMPTY
        onStatsReadyCallback = null
        onActiveDeckChangedCallback = null
        onDeckAudioSessionChangedCallback = null
        onStandbyErrorCallback = null
        onTransitionAction = null
        isNativeGaplessAllowed = { _, _ -> true }
    }

    override fun getCurrentTracks(): Tracks = activeDeck.currentTracks

    override fun getTrackSelectionParameters(): TrackSelectionParameters = activeDeck.trackSelectionParameters

    override fun setTrackSelectionParameters(parameters: TrackSelectionParameters) {
        deckA.trackSelectionParameters = parameters
        deckB.trackSelectionParameters = parameters
    }

    override fun getMediaMetadata(): MediaMetadata =
        canonicalItems.getOrNull(canonicalIndex)?.mediaMetadata ?: activeDeck.mediaMetadata

    override fun getPlaylistMetadata(): MediaMetadata = canonicalPlaylistMetadata

    override fun setPlaylistMetadata(mediaMetadata: MediaMetadata) {
        canonicalPlaylistMetadata = mediaMetadata
        notifyListeners { it.onPlaylistMetadataChanged(mediaMetadata) }
    }

    override fun getCurrentTimeline(): Timeline = cachedTimeline

    override fun getCurrentPeriodIndex(): Int =
        if (canonicalItems.isEmpty()) 0 else canonicalIndex.coerceIn(0, canonicalItems.lastIndex)

    override fun getCurrentMediaItemIndex(): Int =
        if (canonicalItems.isEmpty()) 0 else canonicalIndex.coerceIn(0, canonicalItems.lastIndex)

    override fun getDuration(): Long = activeDeck.duration

    override fun getCurrentPosition(): Long = activeDeck.currentPosition

    override fun getBufferedPosition(): Long = activeDeck.bufferedPosition

    override fun getTotalBufferedDuration(): Long = activeDeck.totalBufferedDuration

    override fun isPlayingAd(): Boolean = false

    override fun getCurrentAdGroupIndex(): Int = C.INDEX_UNSET

    override fun getCurrentAdIndexInAdGroup(): Int = C.INDEX_UNSET

    override fun getContentPosition(): Long = activeDeck.contentPosition

    override fun getContentBufferedPosition(): Long = activeDeck.contentBufferedPosition

    override fun getAudioAttributes(): AudioAttributes = activeDeck.audioAttributes

    override fun setVolume(volume: Float) {
        masterVolume = volume.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 1f
        applyPhysicalVolumes()
    }

    override fun getVolume(): Float = masterVolume

    override fun mute() {
        setVolume(0f)
    }

    override fun unmute() {
        setVolume(1f)
    }

    override fun clearVideoSurface() = activeDeck.clearVideoSurface()

    override fun clearVideoSurface(surface: Surface?) = activeDeck.clearVideoSurface(surface)

    override fun setVideoSurface(surface: Surface?) = activeDeck.setVideoSurface(surface)

    override fun setVideoSurfaceHolder(surfaceHolder: SurfaceHolder?) = activeDeck.setVideoSurfaceHolder(surfaceHolder)

    override fun clearVideoSurfaceHolder(surfaceHolder: SurfaceHolder?) = activeDeck.clearVideoSurfaceHolder(surfaceHolder)

    override fun setVideoSurfaceView(surfaceView: SurfaceView?) = activeDeck.setVideoSurfaceView(surfaceView)

    override fun clearVideoSurfaceView(surfaceView: SurfaceView?) = activeDeck.clearVideoSurfaceView(surfaceView)

    override fun setVideoTextureView(textureView: TextureView?) = activeDeck.setVideoTextureView(textureView)

    override fun clearVideoTextureView(textureView: TextureView?) = activeDeck.clearVideoTextureView(textureView)

    override fun getVideoSize(): VideoSize = activeDeck.videoSize

    override fun getSurfaceSize(): Size = activeDeck.surfaceSize

    override fun getCurrentCues(): CueGroup = activeDeck.currentCues

    override fun getDeviceInfo(): DeviceInfo = activeDeck.deviceInfo

    override fun getDeviceVolume(): Int = activeDeck.deviceVolume

    override fun isDeviceMuted(): Boolean = activeDeck.isDeviceMuted

    @Deprecated("Deprecated in Media3")
    override fun setDeviceVolume(volume: Int) {
        @Suppress("DEPRECATION")
        activeDeck.setDeviceVolume(volume)
    }

    override fun setDeviceVolume(volume: Int, flags: Int) = activeDeck.setDeviceVolume(volume, flags)

    @Deprecated("Deprecated in Media3")
    override fun increaseDeviceVolume() {
        @Suppress("DEPRECATION")
        activeDeck.increaseDeviceVolume()
    }

    override fun increaseDeviceVolume(flags: Int) = activeDeck.increaseDeviceVolume(flags)

    @Deprecated("Deprecated in Media3")
    override fun decreaseDeviceVolume() {
        @Suppress("DEPRECATION")
        activeDeck.decreaseDeviceVolume()
    }

    override fun decreaseDeviceVolume(flags: Int) = activeDeck.decreaseDeviceVolume(flags)

    @Deprecated("Deprecated in Media3")
    override fun setDeviceMuted(muted: Boolean) {
        @Suppress("DEPRECATION")
        activeDeck.setDeviceMuted(muted)
    }

    override fun setDeviceMuted(muted: Boolean, flags: Int) = activeDeck.setDeviceMuted(muted, flags)

    override fun setAudioAttributes(audioAttributes: AudioAttributes, handleAudioFocus: Boolean) {
        deckA.setAudioAttributes(audioAttributes, handleAudioFocus)
        deckB.setAudioAttributes(audioAttributes, handleAudioFocus)
    }

    // ── Internal Deck Coordination ────────────────────────────────────────────────

    private fun createDeckListener(deckIndex: Int): Player.Listener =
        object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (released) return
                onDeckAudioSessionChangedCallback?.invoke(deckIndex, audioSessionId)
                if (deckIndex == activeDeckIndex) {
                    notifyListeners { it.onAudioSessionIdChanged(audioSessionId) }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (released) return
                if (deckIndex != activeDeckIndex) {
                    if (phase == DualDeckPhase.ARMED_STANDBY || phase == DualDeckPhase.PRE_COMMIT_MIX) {
                        onStandbyErrorCallback?.invoke(error)
                    }
                    return
                }
                notifyListeners { it.onPlayerError(error) }
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (released || deckIndex != activeDeckIndex || suppressingDeckEvents[deckIndex]) return
                if (decks[deckIndex].currentMediaItemIndex != 0) return
                syncActiveDurationAndNotifyIfChanged(decks[deckIndex])
            }

            override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
                if (released || deckIndex != activeDeckIndex || suppressingDeckEvents[deckIndex]) return
                if (listeners.isEmpty()) return
                val effectiveCommands = this@DualDeckPlayer.availableCommands
                notifyListeners { it.onAvailableCommandsChanged(effectiveCommands) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (released || deckIndex != activeDeckIndex || suppressingDeckEvents[deckIndex]) return
                // Mask early stream EOF on outgoing deck while standby is already mixing in.
                if (phase == DualDeckPhase.PRE_COMMIT_MIX && playbackState == STATE_ENDED) return
                if (playbackState == STATE_READY) {
                    syncActiveDurationAndNotifyIfChanged(decks[deckIndex])
                }
                notifyListeners { it.onPlaybackStateChanged(playbackState) }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (released || deckIndex != activeDeckIndex || suppressingDeckEvents[deckIndex]) return
                if (phase != DualDeckPhase.IDLE_SINGLE &&
                    !playWhenReady &&
                    reason == PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
                ) {
                    return
                }
                desiredPlayWhenReady = playWhenReady
                notifyListeners { it.onPlayWhenReadyChanged(playWhenReady, reason) }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (released || deckIndex != activeDeckIndex || suppressingDeckEvents[deckIndex]) return
                if (reason == DISCONTINUITY_REASON_SEEK_ADJUSTMENT || reason == DISCONTINUITY_REASON_SKIP) {
                    val item = canonicalItems.getOrNull(canonicalIndex)
                    val oldInfo = positionInfo(canonicalIndex, item, oldPosition.positionMs)
                    val newInfo = positionInfo(canonicalIndex, item, newPosition.positionMs)
                    notifyListeners { listener ->
                        listener.onPositionDiscontinuity(oldInfo, newInfo, reason)
                        listener.onEvents(
                            this@DualDeckPlayer,
                            Player.Events(FlagSet.Builder().add(EVENT_POSITION_DISCONTINUITY).build()),
                        )
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (released || deckIndex != activeDeckIndex || suppressingDeckEvents[deckIndex]) return
                if (phase == DualDeckPhase.PRE_COMMIT_MIX && !isPlaying && desiredPlayWhenReady && decks[deckIndex].playbackState == STATE_ENDED) {
                    return
                }
                notifyListeners { it.onIsPlayingChanged(isPlaying) }
            }

            override fun onIsLoadingChanged(isLoading: Boolean) {
                if (released || deckIndex != activeDeckIndex || suppressingDeckEvents[deckIndex]) return
                notifyListeners { it.onIsLoadingChanged(isLoading) }
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                if (released || deckIndex != activeDeckIndex || suppressingDeckEvents[deckIndex]) return
                notifyListeners { it.onPlaybackSuppressionReasonChanged(playbackSuppressionReason) }
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (released || deckIndex != activeDeckIndex || suppressingDeckEvents[deckIndex]) return
                notifyListeners { it.onTracksChanged(tracks) }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (released || deckIndex != activeDeckIndex || suppressingDeckEvents[deckIndex]) return
                if (phase != DualDeckPhase.IDLE_SINGLE && phase != DualDeckPhase.ARMED_STANDBY) return
                // Natural ExoPlayer gapless advance (when no dual-deck mix ran)
                if (reason == MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    val current = canonicalItems.getOrNull(canonicalIndex)
                    notifyListeners { listener ->
                        listener.onMediaItemTransition(current, MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                        listener.onEvents(
                            this@DualDeckPlayer,
                            Player.Events(
                                FlagSet.Builder()
                                    .add(EVENT_MEDIA_ITEM_TRANSITION)
                                    .build(),
                            ),
                        )
                    }
                    return
                }
                if (reason == MEDIA_ITEM_TRANSITION_REASON_AUTO && decks[deckIndex].currentMediaItemIndex > 0) {
                    val nextIdx = nextIndexIn(canonicalItems, canonicalIndex) ?: return
                    if (phase == DualDeckPhase.ARMED_STANDBY) {
                        val staleStandbyIdx = standbyDeckIndex
                        stateMachine.resetToIdle()
                        resetDeckToIdleStandby(staleStandbyIdx)
                        deckMixGains[deckIndex] = 1f
                        deckMixGains[staleStandbyIdx] = 0f
                        applyPhysicalVolumes()
                    }
                    val oldIdx = canonicalIndex
                    val oldItem = canonicalItems.getOrNull(oldIdx)
                    canonicalIndex = nextIdx
                    val newItem = canonicalItems[nextIdx]
                    stateMachine.setActiveItem(extractUid(newItem))
                    suppressEvents(deckIndex) {
                        // Drop finished index 0 without disturbing now-playing index 1, then queue next+1.
                        val currentPhysical = decks[deckIndex].currentMediaItemIndex
                        if (currentPhysical > 0) {
                            decks[deckIndex].removeMediaItems(0, currentPhysical)
                        }
                        syncActiveDeckNextItemLocked(deckIndex)
                    }
                    cachedActiveDurationUs =
                        decks[deckIndex].duration.takeIf { it != C.TIME_UNSET && it > 0L }?.times(1_000L) ?: C.TIME_UNSET
                    rebuildCanonicalTimeline()
                    if (listeners.isNotEmpty()) {
                        val tl = cachedTimeline
                        val effectiveCommands = availableCommands
                        val oldInfo = positionInfo(oldIdx, oldItem, 0L)
                        val newInfo = positionInfo(nextIdx, newItem, decks[deckIndex].currentPosition.coerceAtLeast(0L))
                        notifyListeners { listener ->
                            listener.onTimelineChanged(tl, TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
                            listener.onPositionDiscontinuity(oldInfo, newInfo, DISCONTINUITY_REASON_AUTO_TRANSITION)
                            listener.onMediaItemTransition(newItem, MEDIA_ITEM_TRANSITION_REASON_AUTO)
                            listener.onAvailableCommandsChanged(effectiveCommands)
                            listener.onEvents(
                                this@DualDeckPlayer,
                                Player.Events(
                                    FlagSet.Builder()
                                        .add(EVENT_TIMELINE_CHANGED)
                                        .add(EVENT_POSITION_DISCONTINUITY)
                                        .add(EVENT_MEDIA_ITEM_TRANSITION)
                                        .add(EVENT_AVAILABLE_COMMANDS_CHANGED)
                                        .build(),
                                ),
                            )
                        }
                    }
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (released || deckIndex != activeDeckIndex || suppressingDeckEvents[deckIndex]) return
                val filtered = FlagSet.Builder()
                val allowed =
                    intArrayOf(
                        EVENT_PLAYBACK_STATE_CHANGED,
                        EVENT_PLAY_WHEN_READY_CHANGED,
                        EVENT_IS_PLAYING_CHANGED,
                        EVENT_IS_LOADING_CHANGED,
                        EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
                        EVENT_PLAYER_ERROR,
                        EVENT_TRACKS_CHANGED,
                        EVENT_AUDIO_SESSION_ID,
                        EVENT_AVAILABLE_COMMANDS_CHANGED,
                    )
                for (flag in allowed) {
                    if (events.contains(flag)) filtered.add(flag)
                }
                val built = filtered.build()
                if (built.size() > 0) {
                    notifyListeners { it.onEvents(this@DualDeckPlayer, Player.Events(built)) }
                }
            }
        }

    private fun handleCanonicalPlaylistMutation(wasEmpty: Boolean) {
        val newCurrentUid = canonicalItems.getOrNull(canonicalIndex)?.let(::extractUid)
        val newNextUid = nextIndexIn(canonicalItems, canonicalIndex)?.let { canonicalItems[it] }?.let(::extractUid)
        val action = stateMachine.onQueueMutated(newCurrentUid, newNextUid)
        if (action != DualDeckAction.None && action != DualDeckAction.KeepExitingTailAlive) {
            onTransitionAction?.invoke(action, null, null)
            resetToSingleDeck()
        }
        val activeIdx = activeDeckIndex
        suppressEvents(activeIdx) {
            if (wasEmpty && canonicalItems.isNotEmpty()) {
                decks[activeIdx].setMediaItems(buildPhysicalItemsFor(canonicalIndex), 0, 0L)
                statsAuthorizedForDeck[activeIdx] = true
            } else if (canonicalItems.isNotEmpty()) {
                syncActiveDeckNextItemLocked(activeIdx)
            }
        }
        rebuildCanonicalTimeline()
        notifyTimelineChanged(TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
    }

    private fun buildPhysicalItemsFor(index: Int): List<MediaItem> {
        val current = canonicalItems.getOrNull(index) ?: return emptyList()
        val next = nextGaplessCandidate(index)
        return if (next != null) listOf(current, next) else listOf(current)
    }

    private fun syncActiveDeckNextItemLocked(deckIndex: Int) {
        val deck = decks[deckIndex]
        if (deck.mediaItemCount == 0 || canonicalItems.isEmpty()) return
        val next = nextGaplessCandidate(canonicalIndex)
        if (next == null) {
            if (deck.mediaItemCount > 1) {
                deck.removeMediaItems(1, deck.mediaItemCount)
            }
            return
        }
        if (deck.mediaItemCount == 1) {
            deck.addMediaItem(next)
        } else {
            if (deck.mediaItemCount > 2) {
                deck.removeMediaItems(2, deck.mediaItemCount)
            }
            if (deck.getMediaItemAt(1) != next) {
                deck.replaceMediaItem(1, next)
            }
        }
    }

    private fun nextGaplessCandidate(fromIndex: Int): MediaItem? {
        if (canonicalRepeatMode == REPEAT_MODE_ONE) return null
        val nextIdx = nextIndexIn(canonicalItems, fromIndex) ?: return null
        val current = canonicalItems.getOrNull(fromIndex) ?: return null
        val incoming = canonicalItems[nextIdx]
        return if (isNativeGaplessAllowed(current, incoming)) incoming else null
    }

    private fun nextIndexIn(list: List<MediaItem>, index: Int): Int? {
        if (list.isEmpty()) return null
        if (canonicalRepeatMode == REPEAT_MODE_ONE) return index
        val next = index + 1
        return when {
            next < list.size -> next
            canonicalRepeatMode == REPEAT_MODE_ALL && list.isNotEmpty() -> 0
            else -> null
        }
    }

    private fun resetDeckToIdleStandby(deckIndex: Int) {
        val deck = decks[deckIndex]
        deckDjRatios[deckIndex] = 1f
        suppressEvents(deckIndex) {
            deck.playWhenReady = false
            deck.pauseAtEndOfMediaItems = false
            deck.repeatMode = REPEAT_MODE_OFF
            deck.volume = 0f
            applyPhysicalPlaybackParameters(deckIndex)
            deck.stop()
            deck.clearMediaItems()
        }
        statsAuthorizedForDeck[deckIndex] = false
    }

    private fun applyPhysicalVolumes() {
        for (i in decks.indices) {
            val v = (masterVolume * deckMixGains[i]).coerceIn(0f, 1f)
            decks[i].volume = v
        }
    }

    private fun effectiveSkipSilence(): Boolean =
        userSkipSilenceEnabled &&
            phase != DualDeckPhase.PRE_COMMIT_MIX &&
            phase != DualDeckPhase.POST_COMMIT_TAIL

    private fun applyEffectiveSkipSilenceToBothDecks() {
        val effective = effectiveSkipSilence()
        deckA.skipSilenceEnabled = effective
        deckB.skipSilenceEnabled = effective
    }

    private fun rebuildCanonicalTimeline() {
        val snapshot = canonicalItems.toList()
        cachedTimeline =
            if (snapshot.isEmpty()) {
                Timeline.EMPTY
            } else {
                DualDeckCanonicalTimeline(
                    snapshot = snapshot,
                    currentIdx = canonicalIndex,
                    activeDurUs = cachedActiveDurationUs,
                )
            }
    }

    private fun syncActiveDurationAndNotifyIfChanged(deck: Player): Boolean {
        val d = deck.duration
        val nextDurUs = if (d != C.TIME_UNSET && d > 0L) d * 1_000L else C.TIME_UNSET
        if (nextDurUs == C.TIME_UNSET || nextDurUs == cachedActiveDurationUs) return false
        cachedActiveDurationUs = nextDurUs
        rebuildCanonicalTimeline()
        notifyTimelineChanged(TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
        return true
    }

    private fun notifyTimelineChanged(reason: Int) {
        if (listeners.isEmpty()) return
        val tl = cachedTimeline
        val effectiveCommands = availableCommands
        notifyListeners { listener ->
            listener.onTimelineChanged(tl, reason)
            listener.onAvailableCommandsChanged(effectiveCommands)
            listener.onEvents(
                this,
                Player.Events(
                    FlagSet.Builder()
                        .add(EVENT_TIMELINE_CHANGED)
                        .add(EVENT_AVAILABLE_COMMANDS_CHANGED)
                        .build(),
                ),
            )
        }
    }

    private fun positionInfo(index: Int, item: MediaItem?, posMs: Long): Player.PositionInfo {
        val uid: Any? = item?.let(::extractUid) ?: index
        return Player.PositionInfo(
            uid,
            index,
            item,
            uid,
            index,
            posMs,
            posMs,
            C.INDEX_UNSET,
            C.INDEX_UNSET,
        )
    }

    private inline fun suppressEvents(deckIndex: Int, block: () -> Unit) {
        val prev = suppressingDeckEvents[deckIndex]
        suppressingDeckEvents[deckIndex] = true
        try {
            block()
        } finally {
            suppressingDeckEvents[deckIndex] = prev
        }
    }

    private inline fun notifyListeners(action: (Player.Listener) -> Unit) {
        for (listener in listeners) {
            action(listener)
        }
    }

    private fun sameLogicalItem(a: MediaItem, b: MediaItem): Boolean {
        val ua = extractUid(a)
        val ub = extractUid(b)
        return if (ua != null && ub != null) ua == ub else a.mediaId == b.mediaId
    }

    private fun extractUid(item: MediaItem?): Long? = extractEntryUid(item)
}

internal fun extractEntryUid(item: MediaItem?): Long? =
    item?.mediaMetadata?.extras?.getLong(app.vibra.playback.ProgressivePlayer.ENTRY_UID, -1L)?.takeIf { it != -1L }

internal class DualDeckCanonicalTimeline(
    private val snapshot: List<MediaItem>,
    private val currentIdx: Int,
    private val activeDurUs: Long,
) : Timeline() {
    override fun getWindowCount(): Int = snapshot.size

    override fun getPeriodCount(): Int = snapshot.size

    override fun getWindow(
        windowIndex: Int,
        window: Window,
        defaultPositionProjectionUs: Long,
    ): Window {
        val item = snapshot[windowIndex]
        val durUs = if (windowIndex == currentIdx) activeDurUs else C.TIME_UNSET
        return window.set(
            extractEntryUid(item) ?: windowIndex,
            item,
            null,
            C.TIME_UNSET,
            C.TIME_UNSET,
            C.TIME_UNSET,
            true,
            false,
            null,
            0L,
            durUs,
            windowIndex,
            windowIndex,
            0L,
        )
    }

    override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period {
        val item = snapshot[periodIndex]
        val uid: Any? = if (setIds) (extractEntryUid(item) ?: periodIndex) else null
        val durUs = if (periodIndex == currentIdx) activeDurUs else C.TIME_UNSET
        return period.set(uid, uid, periodIndex, durUs, 0L)
    }

    override fun getIndexOfPeriod(uid: Any): Int {
        for (i in snapshot.indices) {
            if ((extractEntryUid(snapshot[i]) ?: i) == uid) return i
        }
        return C.INDEX_UNSET
    }

    override fun getUidOfPeriod(periodIndex: Int): Any =
        extractEntryUid(snapshot[periodIndex]) ?: periodIndex
}
