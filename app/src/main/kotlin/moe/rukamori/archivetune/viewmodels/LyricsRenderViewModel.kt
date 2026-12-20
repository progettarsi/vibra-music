/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.viewmodels

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import app.vibra.lyrics.SponsorBlockLyricsTimeline
import moe.rukamori.archivetune.lyrics.PrepareLyricsUseCase
import moe.rukamori.archivetune.lyrics.PreparedLyrics
import moe.rukamori.archivetune.sponsorblock.ActiveSponsorBlockSegments
import moe.rukamori.archivetune.sponsorblock.SponsorBlockPlaybackController
import moe.rukamori.archivetune.utils.reportException
import javax.inject.Inject

sealed interface LyricsRenderScreenState {
    data object Loading : LyricsRenderScreenState

    @Immutable
    data class Success(
        val lyrics: PreparedLyrics,
    ) : LyricsRenderScreenState

    data object Empty : LyricsRenderScreenState

    @Immutable
    data class Error(
        val reason: LyricsRenderError,
    ) : LyricsRenderScreenState
}

enum class LyricsRenderError {
    INVALID_LYRICS,
}

/** A result belongs to the track that requested it, even while the player is rebinding. */
@Immutable
data class LyricsRenderSnapshot(val mediaId: String?, val state: LyricsRenderScreenState) {
    fun forMedia(mediaId: String): LyricsRenderScreenState =
        if (this.mediaId == mediaId) state else LyricsRenderScreenState.Loading
}

@HiltViewModel
class LyricsRenderViewModel
    @Inject
    constructor(
        private val prepareLyrics: PrepareLyricsUseCase,
        // Vibra: keep synced lyrics aligned when SponsorBlock skips non-music intro/skit/silence segments.
        private val sponsorBlockPlaybackController: SponsorBlockPlaybackController,
    ) : ViewModel() {
        private val _state = MutableStateFlow(LyricsRenderSnapshot(null, LyricsRenderScreenState.Loading))
        val state: StateFlow<LyricsRenderSnapshot> = _state.asStateFlow()

        private val _playbackPositionMs = MutableStateFlow(0L)
        val playbackPositionMs: StateFlow<Long> = _playbackPositionMs.asStateFlow()
        private val playbackClock = LyricsPlaybackClock()

        private var observationJob: Job? = null
        private var binding: Binding? = null
        private var translationVisibilityJob: Job? = null
        private var rawTimeline: SponsorBlockLyricsTimeline = SponsorBlockLyricsTimeline.Empty
        private var effectiveTimeline: SponsorBlockLyricsTimeline = SponsorBlockLyricsTimeline.Empty
        private var lastRawPositionMs: Long = 0L
        private var knownDurationMs: Long = 0L
        private var lastVocalStartMs: Long = 0L

        init {
            viewModelScope.launch {
                sponsorBlockPlaybackController.activeSegments.collect { active ->
                    applyActiveSegments(active)
                }
            }
        }

        fun onShowTranslationsChanged(show: Boolean) {
            val snapshot = _state.value
            val lyrics = (snapshot.state as? LyricsRenderScreenState.Success)?.lyrics ?: return
            if (!lyrics.hasTranslations) return
            translationVisibilityJob?.cancel()
            translationVisibilityJob = viewModelScope.launch {
                try {
                    prepareLyrics.setShowTranslations(show)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    reportException(exception)
                    if (_state.value.mediaId == snapshot.mediaId) {
                        _state.value = snapshot.copy(state = LyricsRenderScreenState.Error(LyricsRenderError.INVALID_LYRICS))
                    }
                }
            }
        }

        fun onPlaybackPositionChanged(positionMs: Long) {
            lastRawPositionMs = positionMs.coerceAtLeast(0L)
            _playbackPositionMs.value = playbackClock.reset(effectiveTimeline.toLyricsPositionMs(lastRawPositionMs))
        }

        fun onPlaybackFrame(
            positionMs: Long,
            sampleTimeNanos: Long,
            playbackSpeed: Float,
            isAdvancing: Boolean,
            durationMs: Long,
        ) {
            val rawPos = positionMs.coerceAtLeast(0L)
            lastRawPositionMs = rawPos
            if (durationMs > 0L && knownDurationMs != durationMs) {
                knownDurationMs = durationMs
                recomputeEffectiveTimeline(resetClock = false)
            }
            val timeline = effectiveTimeline
            val mappedPositionMs = timeline.toLyricsPositionMs(rawPos)
            val advancing = isAdvancing && !timeline.isInsideSkippedSegment(rawPos)
            val mappedDurationMs = timeline.toLyricsDurationMs(durationMs)
            _playbackPositionMs.value =
                playbackClock.update(mappedPositionMs, sampleTimeNanos, playbackSpeed, advancing, mappedDurationMs)
        }

        // Vibra: map a lyric line timestamp back to the raw video/player timeline for accurate seeking.
        fun toPlayerPositionMs(
            lyricsPositionMs: Long,
            maxDurationMs: Long = Long.MAX_VALUE,
        ): Long = effectiveTimeline.toPlayerPositionMs(lyricsPositionMs, maxDurationMs)

        fun bind(
            mediaId: String,
            durationMs: Long,
        ) {
            val nextBinding = Binding(mediaId, durationMs.coerceAtLeast(0L))
            if (binding == nextBinding) return

            val mediaChanged = binding?.mediaId != mediaId
            binding = nextBinding
            observationJob?.cancel()
            if (mediaChanged) {
                translationVisibilityJob?.cancel()
                lastVocalStartMs = 0L
                knownDurationMs = nextBinding.durationMs
                applyActiveSegments(sponsorBlockPlaybackController.activeSegments.value)
                _state.value = LyricsRenderSnapshot(mediaId, LyricsRenderScreenState.Loading)
            } else if (nextBinding.durationMs > 0L && knownDurationMs != nextBinding.durationMs) {
                knownDurationMs = nextBinding.durationMs
                recomputeEffectiveTimeline(resetClock = true)
            }
            observationJob =
                viewModelScope.launch {
                    prepareLyrics.observe(nextBinding.mediaId, nextBinding.durationMs).collect { result ->
                        if (binding != nextBinding) return@collect
                        val renderState =
                            result.fold(
                                onSuccess = { lyrics ->
                                    when {
                                        lyrics == null -> LyricsRenderScreenState.Loading
                                        lyrics.lines.isEmpty() -> LyricsRenderScreenState.Empty
                                        else -> LyricsRenderScreenState.Success(lyrics)
                                    }
                                },
                                onFailure = { throwable ->
                                    if (throwable is CancellationException) throw throwable
                                    reportException(throwable)
                                    LyricsRenderScreenState.Error(LyricsRenderError.INVALID_LYRICS)
                                },
                            )
                        val prepared = (renderState as? LyricsRenderScreenState.Success)?.lyrics
                        lastVocalStartMs =
                            prepared
                                ?.lines
                                ?.lastOrNull { line -> !line.isInstrumental && line.startMs >= 0L }
                                ?.startMs
                                ?: 0L
                        recomputeEffectiveTimeline(resetClock = true)
                        _state.value = LyricsRenderSnapshot(nextBinding.mediaId, renderState)
                    }
                }
        }

        private fun applyActiveSegments(active: ActiveSponsorBlockSegments) {
            val boundMediaId = binding?.mediaId
            rawTimeline =
                if (boundMediaId != null && active.mediaId == boundMediaId && active.segments.isNotEmpty()) {
                    SponsorBlockLyricsTimeline.from(active.segments)
                } else {
                    SponsorBlockLyricsTimeline.Empty
                }
            recomputeEffectiveTimeline(resetClock = true)
        }

        private fun recomputeEffectiveTimeline(resetClock: Boolean) {
            val next =
                if (rawTimeline.shouldApplyToLyrics(knownDurationMs, lastVocalStartMs)) {
                    rawTimeline
                } else {
                    SponsorBlockLyricsTimeline.Empty
                }
            if (next != effectiveTimeline) {
                effectiveTimeline = next
                if (resetClock) {
                    _playbackPositionMs.value =
                        playbackClock.reset(effectiveTimeline.toLyricsPositionMs(lastRawPositionMs))
                }
            }
        }

        private data class Binding(
            val mediaId: String,
            val durationMs: Long,
        )
    }
