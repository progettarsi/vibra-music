/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.equalizer

import app.vibra.equalizer.dsp.EqDspParams
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import moe.rukamori.archivetune.playback.EqCapabilities
import moe.rukamori.archivetune.playback.EqSettings

/**
 * Lightweight singleton state holder shared between UI/Repository and [MusicService]'s per-deck
 * [app.vibra.equalizer.dsp.VibraEqualizerAudioProcessor] instances.
 *
 * Holds only thread-safe parameter snapshots, deterministic capabilities, and Cast status — never
 * owns `AudioProcessor` instances so each [MusicService] lifecycle manages its own deck processors.
 */
@Singleton
class VibraEqualizerEngine
    @Inject
    constructor() {
        @Volatile
        var currentParams: EqDspParams = EqDspParams.FLAT
            private set

        val capabilities: EqCapabilities =
            EqCapabilities(
                bandCount = EqDspParams.BAND_COUNT,
                minBandLevelMb = EqDspParams.MIN_BAND_LEVEL_MB,
                maxBandLevelMb = EqDspParams.MAX_BAND_LEVEL_MB,
                centerFreqHz = EqDspParams.ISO_10_BAND_FREQUENCIES_HZ,
                systemPresets = emptyList(),
            )

        private val _isCastActive = MutableStateFlow(false)
        val isCastActive: StateFlow<Boolean> = _isCastActive.asStateFlow()

        /** Publishes [settings] immediately and lock-free to all active audio processors. */
        fun applyLiveSettings(settings: EqSettings) {
            currentParams = EqDspParams.fromEqSettings(settings)
        }

        fun setCastActive(active: Boolean) {
            _isCastActive.value = active
        }
    }
