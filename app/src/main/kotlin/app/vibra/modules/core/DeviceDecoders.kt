/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.core

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

/**
 * Checks device hardware/software decoder support (Atmos E-AC-3 JOC, high-rate FLAC)
 * and physical lossless audio output routes (for addons declaring `checkValidLossless`).
 */
object DeviceDecoders {

    private const val ATMOS_MIME = MediaFormat.MIMETYPE_AUDIO_EAC3_JOC
    private const val FLAC_MIME = MediaFormat.MIMETYPE_AUDIO_FLAC

    @Volatile
    private var cachedAtmosSupport: Boolean? = null

    @Volatile
    private var cachedMaxFlacRateHz: Int? = null

    fun supportsAtmos(): Boolean {
        cachedAtmosSupport?.let { return it }
        val supported = runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.any { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals(ATMOS_MIME, ignoreCase = true) }
            }
        }.getOrDefault(false)
        cachedAtmosSupport = supported
        return supported
    }

    fun maxFlacSampleRateHz(): Int {
        cachedMaxFlacRateHz?.let { return it }
        val maxRate = runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
                .filter { !it.isEncoder }
                .flatMap { info ->
                    info.supportedTypes
                        .filter { it.equals(FLAC_MIME, ignoreCase = true) }
                        .mapNotNull { type ->
                            runCatching { info.getCapabilitiesForType(type).audioCapabilities?.supportedSampleRateRanges?.maxOfOrNull { it.upper } }.getOrNull()
                        }
                }
                .maxOrNull() ?: 48_000
        }.getOrDefault(48_000)
        cachedMaxFlacRateHz = maxRate
        return maxRate
    }

    fun canPlay(stream: ExternalAudioStream): Boolean {
        if (stream.isDolbyAtmos && !supportsAtmos()) return false
        val rate = stream.sampleRateHz ?: return true
        val codec = stream.codec.orEmpty().uppercase()
        if (codec == "FLAC" || codec == "ALAC") {
            return rate <= maxFlacSampleRateHz()
        }
        return true
    }

    fun hasLosslessOutput(context: Context): Boolean = runCatching {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        devices.any { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_LINE_ANALOG,
                AudioDeviceInfo.TYPE_LINE_DIGITAL,
                AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_USB_ACCESSORY,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_HDMI,
                AudioDeviceInfo.TYPE_HDMI_ARC,
                AudioDeviceInfo.TYPE_HDMI_EARC,
                AudioDeviceInfo.TYPE_AUX_LINE -> true
                else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    device.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }
    }.getOrDefault(false)
}
