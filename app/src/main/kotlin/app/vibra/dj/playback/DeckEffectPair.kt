/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import moe.rukamori.archivetune.playback.EqCapabilities
import moe.rukamori.archivetune.playback.EqSettings
import timber.log.Timber

/**
 * Twin Android audio-effect chains bound independently to Deck A's and Deck B's native
 * `audioSessionId`s.
 *
 * Keeping one dedicated effect chain per permanent deck avoids Qualcomm/Samsung One UI HAL bugs
 * when two simultaneous `AudioTrack`s share a single session with `LoudnessEnhancer` / `BassBoost`,
 * while guaranteeing bit-identical EQ timbre across both decks during transitions.
 */
internal class DeckEffectPair(
    private val onCapabilitiesUpdated: (EqCapabilities?) -> Unit,
) {
    private class Chain {
        var sessionId: Int = 0
        var equalizer: Equalizer? = null
        var bassBoost: BassBoost? = null
        var virtualizer: Virtualizer? = null
        var loudnessEnhancer: LoudnessEnhancer? = null

        fun release() {
            sessionId = 0
            runCatching { equalizer?.release() }
            runCatching { bassBoost?.release() }
            runCatching { virtualizer?.release() }
            runCatching { loudnessEnhancer?.release() }
            equalizer = null
            bassBoost = null
            virtualizer = null
            loudnessEnhancer = null
        }
    }

    private val chains = arrayOf(Chain(), Chain())
    private var latestCapabilities: EqCapabilities? = null
    private var lastSettings: EqSettings? = null

    val primaryEqualizer: Equalizer?
        get() = chains[0].equalizer ?: chains[1].equalizer

    fun hasInitializedEffectsFor(deckIndex: Int, sessionId: Int): Boolean {
        val chain = chains.getOrNull(deckIndex) ?: return false
        return sessionId > 0 && chain.sessionId == sessionId && chain.equalizer != null
    }

    fun initializeForDeck(
        deckIndex: Int,
        sessionId: Int,
        settings: EqSettings,
    ): Boolean {
        if (deckIndex !in chains.indices || sessionId <= 0) return false
        lastSettings = settings
        val chain = chains[deckIndex]
        if (chain.sessionId == sessionId && chain.equalizer != null) {
            applySettingsToChain(chain, settings)
            return true
        }
        chain.release()
        chain.sessionId = sessionId
        chain.equalizer = createEffect("Equalizer", sessionId) { Equalizer(0, sessionId) }
        chain.bassBoost = createEffect("BassBoost", sessionId) { BassBoost(0, sessionId) }
        chain.virtualizer = createEffect("Virtualizer", sessionId) { Virtualizer(0, sessionId) }
        chain.loudnessEnhancer = createEffect("LoudnessEnhancer", sessionId) { LoudnessEnhancer(sessionId) }

        val eq = chain.equalizer
        if (eq != null && latestCapabilities == null) {
            latestCapabilities = readCapabilities(eq)
            onCapabilitiesUpdated(latestCapabilities)
        }
        applySettingsToChain(chain, settings)
        return eq != null
    }

    fun applySettings(settings: EqSettings) {
        lastSettings = settings
        for (chain in chains) {
            if (chain.equalizer != null) {
                applySettingsToChain(chain, settings)
            }
        }
    }

    fun releaseAll() {
        for (chain in chains) {
            chain.release()
        }
        latestCapabilities = null
        onCapabilitiesUpdated(null)
    }

    private fun applySettingsToChain(chain: Chain, settings: EqSettings) {
        val eq = chain.equalizer ?: return
        val caps = latestCapabilities
        val bandCount = caps?.bandCount ?: readValue("band count") { eq.numberOfBands.toInt() } ?: 0
        val minMb = caps?.minBandLevelMb ?: readValue("min band") { eq.bandLevelRange.getOrNull(0)?.toInt() } ?: -1500
        val maxMb = caps?.maxBandLevelMb ?: readValue("max band") { eq.bandLevelRange.getOrNull(1)?.toInt() } ?: 1500

        val levels = resampleLevelsByIndex(settings.bandLevelsMb, bandCount)
        runCatching { eq.enabled = settings.enabled }
        for (band in 0 until bandCount) {
            val levelMb = levels.getOrNull(band)?.coerceIn(minMb, maxMb) ?: 0
            runCatching { eq.setBandLevel(band.toShort(), levelMb.toShort()) }
        }

        chain.bassBoost?.let { bb ->
            runCatching { bb.enabled = settings.enabled && settings.bassBoostEnabled }
            runCatching { bb.setStrength(settings.bassBoostStrength.toShort()) }
        }
        chain.virtualizer?.let { v ->
            runCatching { v.enabled = settings.enabled && settings.virtualizerEnabled }
            runCatching { v.setStrength(settings.virtualizerStrength.toShort()) }
        }
        chain.loudnessEnhancer?.let { le ->
            val automaticHeadroomMb = -(levels.maxOrNull()?.coerceAtLeast(0) ?: 0)
            val gainMb =
                when {
                    settings.autoHeadroomEnabled -> automaticHeadroomMb
                    settings.outputGainEnabled -> settings.outputGainMb.coerceIn(-1500, 1500)
                    else -> 0
                }
            runCatching { le.setTargetGain(gainMb) }
            runCatching { le.enabled = settings.enabled && (settings.autoHeadroomEnabled || settings.outputGainEnabled) }
        }
    }

    private fun readCapabilities(eq: Equalizer): EqCapabilities {
        val bandCount = readValue("band count") { eq.numberOfBands.toInt().coerceAtLeast(0) } ?: 0
        val range = readValue("band range") { eq.bandLevelRange }
        val minMb = range?.getOrNull(0)?.toInt() ?: -1500
        val maxMb = range?.getOrNull(1)?.toInt() ?: 1500
        val center =
            (0 until bandCount).map { band ->
                (readValue("center freq") { eq.getCenterFreq(band.toShort()) } ?: 0) / 1000
            }
        val presetCount = readValue("preset count") { eq.numberOfPresets.toInt().coerceAtLeast(0) } ?: 0
        val presets =
            (0 until presetCount).map { idx ->
                readValue("preset name") { eq.getPresetName(idx.toShort()).toString() } ?: "Preset ${idx + 1}"
            }
        return EqCapabilities(
            bandCount = bandCount,
            minBandLevelMb = minMb,
            maxBandLevelMb = maxMb,
            centerFreqHz = center,
            systemPresets = presets,
        )
    }

    private fun resampleLevelsByIndex(levelsMb: List<Int>, targetCount: Int): List<Int> {
        if (targetCount <= 0) return emptyList()
        if (levelsMb.isEmpty()) return List(targetCount) { 0 }
        if (levelsMb.size == targetCount) return levelsMb
        if (targetCount == 1) return listOf(levelsMb.sum() / levelsMb.size)
        val lastIndex = levelsMb.lastIndex.toFloat().coerceAtLeast(1f)
        return List(targetCount) { i ->
            val pos = i.toFloat() * lastIndex / (targetCount - 1).toFloat()
            val lo = kotlin.math.floor(pos).toInt().coerceIn(0, levelsMb.lastIndex)
            val hi = kotlin.math.ceil(pos).toInt().coerceIn(0, levelsMb.lastIndex)
            val t = (pos - lo.toFloat()).coerceIn(0f, 1f)
            (levelsMb[lo] + ((levelsMb[hi] - levelsMb[lo]) * t)).toInt()
        }
    }

    private inline fun <T> createEffect(name: String, sessionId: Int, factory: () -> T): T? =
        runCatching(factory)
            .onFailure { Timber.tag(TAG).w(it, "%s initialization failed for audio session %d", name, sessionId) }
            .getOrNull()

    private inline fun <T> readValue(op: String, block: () -> T): T? =
        runCatching(block)
            .onFailure { Timber.tag(TAG).w(it, "Audio effect query failed: %s", op) }
            .getOrNull()

    private companion object {
        const val TAG = "DeckEffectPair"
    }
}
