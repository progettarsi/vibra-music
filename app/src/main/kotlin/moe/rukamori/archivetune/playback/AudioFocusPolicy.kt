/*
 * Vibra (2026) — deterministic AudioFocus state machine supporting true ducking,
 * nested transient focus losses, and delayed focus gain without spurious permanent pauses.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.playback

import android.media.AudioManager

internal enum class AudioFocusCommand {
    NONE,
    PAUSE,
    PLAY,
    ABANDON_AND_PAUSE,
}

internal data class AudioFocusTransition(
    val command: AudioFocusCommand = AudioFocusCommand.NONE,
    val volumeFactor: Float = 1f,
)

internal class AudioFocusStateMachine(
    private val duckVolumeFactor: Float = MusicService.MIN_AUDIO_FOCUS_VOLUME_FACTOR,
) {
    var hasAudioFocus: Boolean = false
        private set

    var isDucked: Boolean = false
        private set

    var wasPlayingBeforeFocusLoss: Boolean = false
        private set

    var lastFocusState: Int = AudioManager.AUDIOFOCUS_NONE
        private set

    fun onFocusRequestResult(
        result: Int,
        currentlyPlayWhenReady: Boolean,
    ): Boolean =
        when (result) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> {
                hasAudioFocus = true
                isDucked = false
                lastFocusState = AudioManager.AUDIOFOCUS_GAIN
                true
            }

            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> {
                hasAudioFocus = false
                isDucked = false
                wasPlayingBeforeFocusLoss = wasPlayingBeforeFocusLoss || currentlyPlayWhenReady
                false
            }

            else -> {
                hasAudioFocus = false
                false
            }
        }

    fun onFocusChange(
        focusChange: Int,
        currentlyPlayWhenReady: Boolean,
    ): AudioFocusTransition {
        lastFocusState = focusChange
        return when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            -> {
                hasAudioFocus = true
                isDucked = false
                val shouldResume = wasPlayingBeforeFocusLoss
                wasPlayingBeforeFocusLoss = false
                AudioFocusTransition(
                    command = if (shouldResume) AudioFocusCommand.PLAY else AudioFocusCommand.NONE,
                    volumeFactor = 1f,
                )
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // Keep focus grant and smoothly duck volume instead of pausing on notifications/navigation.
                isDucked = true
                AudioFocusTransition(
                    command = AudioFocusCommand.NONE,
                    volumeFactor = duckVolumeFactor,
                )
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasAudioFocus = false
                isDucked = false
                // Preserve an already-latched resume intent across back-to-back transient losses.
                wasPlayingBeforeFocusLoss = wasPlayingBeforeFocusLoss || currentlyPlayWhenReady
                AudioFocusTransition(
                    command = if (currentlyPlayWhenReady) AudioFocusCommand.PAUSE else AudioFocusCommand.NONE,
                    volumeFactor = 1f,
                )
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                isDucked = false
                wasPlayingBeforeFocusLoss = false
                AudioFocusTransition(
                    command = AudioFocusCommand.ABANDON_AND_PAUSE,
                    volumeFactor = 1f,
                )
            }

            else -> AudioFocusTransition(command = AudioFocusCommand.NONE, volumeFactor = if (isDucked) duckVolumeFactor else 1f)
        }
    }

    fun onUserPause() {
        wasPlayingBeforeFocusLoss = false
    }

    fun onAbandoned() {
        hasAudioFocus = false
        isDucked = false
        wasPlayingBeforeFocusLoss = false
    }
}
