/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

import app.vibra.equalizer.VibraEqualizerEngine
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow

// Vibra: delegates directly to the in-process 10-band EQ DSP engine (no HAL / WeakReference).
@Singleton
class EqualizerPlaybackController
    @Inject
    constructor(
        private val engine: VibraEqualizerEngine,
    ) {
        val capabilities: EqCapabilities
            get() = engine.capabilities

        val isCastActive: StateFlow<Boolean>
            get() = engine.isCastActive

        fun previewLive(settings: EqSettings) {
            engine.applyLiveSettings(settings)
        }
    }
