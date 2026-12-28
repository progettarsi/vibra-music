/*
 * Vibra (2026) — time-bounded external plugin resolution, circuit breaker,
 * quality-aware seamless hot-swap guardrails, Wi-Fi-only downloaded track upgrade policy,
 * and deterministic rollback state tracking.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import androidx.compose.runtime.Immutable
import app.vibra.modules.core.ExternalAudioStream
import app.vibra.modules.core.ExternalStreamFormat
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.db.entities.FormatEntity

/** Normalized, comparable representation of an audio stream's technical quality. */
@Immutable
data class AudioQualityProfile(
    val tier: Int,
    val bitrateKbps: Int? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val isLossless: Boolean = false,
    val isHiRes: Boolean = false,
    val isDolbyAtmos: Boolean = false,
    val codec: String? = null,
    val qualityLabel: String = "",
) {
    companion object {
        const val TIER_UNKNOWN = 0
        const val TIER_LOSSY_LOW = 1
        const val TIER_LOSSY_STANDARD = 2
        const val TIER_LOSSY_HIGH = 3
        const val TIER_DOLBY_ATMOS = 4
        const val TIER_LOSSLESS_CD = 5
        const val TIER_HI_RES_LOSSLESS = 6

        /** Conservative minimum kbps gain required to consider a same-tier lossy stream strictly better. */
        const val MIN_LOSSY_BITRATE_GAIN_KBPS = 32

        fun fromExternalStream(stream: ExternalAudioStream): AudioQualityProfile {
            val codecNorm = stream.codec?.trim()?.uppercase().orEmpty()
            val labelNorm = stream.qualityLabel.trim().uppercase()
            val isAtmos =
                stream.isDolbyAtmos ||
                    codecNorm.contains("ATMOS") ||
                    codecNorm.contains("EAC3-JOC") ||
                    labelNorm.contains("ATMOS")
            val isLosslessCodec =
                codecNorm in setOf("FLAC", "ALAC", "WAV", "PCM", "AIFF") ||
                    labelNorm.contains("LOSSLESS") ||
                    labelNorm.contains("FLAC") ||
                    labelNorm.contains("ALAC") ||
                    labelNorm.contains("HI-RES") ||
                    labelNorm.contains("HIRES") ||
                    labelNorm.contains("24-BIT") ||
                    labelNorm.contains("24BIT")
            val isHiRes =
                isLosslessCodec && (
                    (stream.bitDepth ?: 0) >= 24 ||
                        (stream.sampleRateHz ?: 0) > 48_000 ||
                        labelNorm.contains("HI-RES") ||
                        labelNorm.contains("HIRES") ||
                        labelNorm.contains("MAX") ||
                        labelNorm.contains("MASTER") ||
                        labelNorm.contains("24-BIT") ||
                        labelNorm.contains("24BIT")
                    )
            val kbps = stream.bitrateKbps?.takeIf { it > 0 }
            val tier =
                when {
                    isHiRes -> TIER_HI_RES_LOSSLESS
                    isLosslessCodec -> TIER_LOSSLESS_CD
                    isAtmos -> TIER_DOLBY_ATMOS
                    kbps != null && kbps >= 193 -> TIER_LOSSY_HIGH
                    kbps != null && kbps >= 112 -> TIER_LOSSY_STANDARD
                    kbps != null -> TIER_LOSSY_LOW
                    labelNorm.contains("HIGH") || labelNorm.contains("320") -> TIER_LOSSY_HIGH
                    else -> TIER_UNKNOWN
                }
            return AudioQualityProfile(
                tier = tier,
                bitrateKbps = kbps,
                sampleRateHz = stream.sampleRateHz?.takeIf { it > 0 },
                bitDepth = stream.bitDepth?.takeIf { it > 0 },
                isLossless = isLosslessCodec,
                isHiRes = isHiRes,
                isDolbyAtmos = isAtmos,
                codec = stream.codec,
                qualityLabel = stream.qualityLabel,
            )
        }

        fun fromFormatEntity(
            format: FormatEntity?,
            decodedBitDepth: Int? = null,
            decodedSampleRateHz: Int? = null,
            decodedBitrateBps: Int? = null,
        ): AudioQualityProfile {
            if (format == null && decodedBitrateBps == null && decodedSampleRateHz == null && decodedBitDepth == null) {
                return AudioQualityProfile(tier = TIER_LOSSY_STANDARD, bitrateKbps = 128, qualityLabel = "Standard")
            }
            val mime = format?.mimeType?.lowercase().orEmpty()
            val codecs = format?.codecs?.lowercase().orEmpty()
            val rawBps = (decodedBitrateBps?.takeIf { it > 0 } ?: format?.bitrate?.takeIf { it > 0 })
            val kbps = rawBps?.let { (it / 1000).coerceAtLeast(1) }
            val sampleRate = decodedSampleRateHz?.takeIf { it > 0 } ?: format?.sampleRate?.takeIf { it > 0 }
            val bitDepth = decodedBitDepth?.takeIf { it > 0 }
            val isAtmos = mime.contains("eac3-joc") || codecs.contains("ec+3")
            val isLossless =
                mime.contains("flac") ||
                    mime.contains("alac") ||
                    mime.contains("wav") ||
                    mime.contains("pcm") ||
                    codecs.contains("flac") ||
                    codecs.contains("alac")
            val isHiRes = isLossless && ((bitDepth ?: 0) >= 24 || (sampleRate ?: 0) > 48_000)
            val tier =
                when {
                    isHiRes -> TIER_HI_RES_LOSSLESS
                    isLossless -> TIER_LOSSLESS_CD
                    isAtmos -> TIER_DOLBY_ATMOS
                    kbps != null && kbps >= 193 -> TIER_LOSSY_HIGH
                    kbps != null && kbps >= 112 -> TIER_LOSSY_STANDARD
                    kbps != null -> TIER_LOSSY_LOW
                    else -> TIER_LOSSY_STANDARD
                }
            val label =
                when {
                    isHiRes -> "Hi-Res Lossless"
                    isLossless -> "Lossless"
                    isAtmos -> "Dolby Atmos"
                    kbps != null -> "${kbps} kbps"
                    else -> "Standard"
                }
            return AudioQualityProfile(
                tier = tier,
                bitrateKbps = kbps,
                sampleRateHz = sampleRate,
                bitDepth = bitDepth,
                isLossless = isLossless,
                isHiRes = isHiRes,
                isDolbyAtmos = isAtmos,
                codec = format?.codecs?.takeIf { it.isNotBlank() } ?: format?.mimeType,
                qualityLabel = label,
            )
        }
    }
}

object AudioQualityComparator {
    /**
     * Conservative strict superiority check: returns true only when [candidate] is demonstrably
     * higher quality than [current]. Unknown candidate metadata never triggers a blind swap.
     */
    fun isStrictlyBetter(
        candidate: AudioQualityProfile,
        current: AudioQualityProfile,
    ): Boolean {
        if (candidate.tier <= AudioQualityProfile.TIER_UNKNOWN) return false
        if (candidate.tier > current.tier) return true
        if (candidate.tier < current.tier) return false

        // Same tier: compare concrete technical specs conservatively.
        if (candidate.isLossless && current.isLossless) {
            val candDepth = candidate.bitDepth ?: 16
            val currDepth = current.bitDepth ?: 16
            if (candDepth > currDepth) return true
            if (candDepth < currDepth) return false
            val candRate = candidate.sampleRateHz ?: 44_100
            val currRate = current.sampleRateHz ?: 44_100
            return candRate > currRate
        }
        val candKbps = candidate.bitrateKbps ?: return false
        val currKbps = current.bitrateKbps ?: return false
        return candKbps >= currKbps + AudioQualityProfile.MIN_LOSSY_BITRATE_GAIN_KBPS
    }
}

/**
 * Per-module circuit breaker: after [failureThreshold] consecutive timeouts/failures, opens
 * for [cooldownMs] so playback falls back immediately without wasting 3.5s on every track.
 * Automatically probes again once the cooldown expires.
 */
class ExternalPluginCircuitBreaker(
    private val failureThreshold: Int = DEFAULT_FAILURE_THRESHOLD,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private data class ModuleState(
        val consecutiveFailures: Int = 0,
        val openUntilMs: Long = 0L,
    )

    private val states = ConcurrentHashMap<String, ModuleState>()

    fun isOpen(moduleId: String, nowMs: Long = clockMs()): Boolean {
        val state = states[moduleId] ?: return false
        return state.consecutiveFailures >= failureThreshold && nowMs < state.openUntilMs
    }

    fun remainingCooldownMs(moduleId: String, nowMs: Long = clockMs()): Long {
        val state = states[moduleId] ?: return 0L
        if (state.consecutiveFailures < failureThreshold) return 0L
        return (state.openUntilMs - nowMs).coerceAtLeast(0L)
    }

    fun recordSuccess(moduleId: String) {
        states.remove(moduleId)
    }

    /** Records a timeout or hard error; returns true if this failure tripped/re-tripped the breaker. */
    fun recordFailure(moduleId: String, nowMs: Long = clockMs()): Boolean {
        var tripped = false
        states.compute(moduleId) { _, previous ->
            val prevCount = previous?.consecutiveFailures ?: 0
            // If a half-open probe after cooldown fails, immediately re-open the breaker.
            val nextCount =
                if (previous != null && prevCount >= failureThreshold && nowMs >= previous.openUntilMs) {
                    failureThreshold
                } else {
                    prevCount + 1
                }
            if (nextCount >= failureThreshold) {
                tripped = true
                ModuleState(consecutiveFailures = nextCount, openUntilMs = nowMs + cooldownMs)
            } else {
                ModuleState(consecutiveFailures = nextCount, openUntilMs = 0L)
            }
        }
        return tripped
    }

    fun consecutiveFailures(moduleId: String): Int = states[moduleId]?.consecutiveFailures ?: 0

    fun reset() {
        states.clear()
    }

    companion object {
        const val DEFAULT_FAILURE_THRESHOLD: Int = 3
        const val DEFAULT_COOLDOWN_MS: Long = 90_000L
    }
}

/** Result of a time-bounded hedged external plugin resolution. */
sealed interface HedgedExternalOutcome<out T> {
    /** Plugin resolved within the soft deadline (3.0–3.5s): start playback directly on plugin stream. */
    data class ImmediateExternal<T>(val value: T) : HedgedExternalOutcome<T>

    /** Plugin failed, returned nothing, or circuit breaker was open: start fast fallback immediately. */
    data object ImmediateFallback : HedgedExternalOutcome<Nothing>

    /**
     * Soft deadline elapsed while plugin is still in-flight: start fast fallback now,
     * while [backgroundUpgrade] continues up to the hard cap (12–15s) on the caller's scope.
     */
    data class FallbackWithBackgroundUpgrade<T>(
        val backgroundUpgrade: Deferred<T?>,
    ) : HedgedExternalOutcome<T>
}

/**
 * Executes a soft-timeout / hedged resolution against external plugins:
 * - Waits at most [softTimeoutMs] (default 3500 ms) before releasing the fast fallback.
 * - If still running past [softTimeoutMs], leaves a child [Deferred] running in [backgroundScope]
 *   up to [hardTimeoutMs] (default 14000 ms) so late high-quality results can trigger a seamless hot-swap.
 * - Cancelling [backgroundScope] or the returned [Deferred] immediately cancels the in-flight request.
 */
object HedgedExternalResolver {
    const val DEFAULT_SOFT_TIMEOUT_MS: Long = 3_500L
    const val DEFAULT_HARD_TIMEOUT_MS: Long = 14_000L

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun <T : Any> resolveHedged(
        backgroundScope: CoroutineScope,
        softTimeoutMs: Long = DEFAULT_SOFT_TIMEOUT_MS,
        hardTimeoutMs: Long = DEFAULT_HARD_TIMEOUT_MS,
        resolvePlugin: suspend () -> T?,
    ): HedgedExternalOutcome<T> {
        val safeSoft = softTimeoutMs.coerceAtLeast(1L)
        val safeHard = hardTimeoutMs.coerceAtLeast(safeSoft)
        val deferred: Deferred<T?> =
            backgroundScope.async {
                withTimeoutOrNull(safeHard) {
                    try {
                        resolvePlugin()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        null
                    }
                }
            }

        var completedWithinSoft = false
        var immediateValue: T? = null
        try {
            select<Unit> {
                deferred.onAwait { resolved ->
                    completedWithinSoft = true
                    immediateValue = resolved
                }
                onTimeout(safeSoft) {
                    completedWithinSoft = false
                }
            }
        } catch (cancelled: CancellationException) {
            deferred.cancel()
            throw cancelled
        }

        if (completedWithinSoft) {
            val value = immediateValue
            return if (value != null) {
                HedgedExternalOutcome.ImmediateExternal(value)
            } else {
                HedgedExternalOutcome.ImmediateFallback
            }
        }

        return HedgedExternalOutcome.FallbackWithBackgroundUpgrade(deferred)
    }
}

/** Input snapshot evaluated before executing a live seamless hot-swap. */
data class HotSwapCandidateCheck(
    val requestedMediaId: String,
    val activeMediaId: String?,
    val isJobActive: Boolean,
    val playWhenReady: Boolean,
    val currentPositionMs: Long,
    val currentDurationMs: Long?,
    val addonDurationMs: Long?,
    val currentQuality: AudioQualityProfile,
    val addonQuality: AudioQualityProfile,
    val alreadyAttemptedOrFailedForInstance: Boolean,
)

sealed interface HotSwapDecision {
    /** All 5 guardrails satisfied: proceed with micro-fade hot-swap. */
    data object ExecuteSwap : HotSwapDecision

    /** Valid higher-quality stream, but track is near the end (<20s): cache URL without interrupting playback. */
    data class CacheOnly(val reason: String) : HotSwapDecision

    /** Guardrail blocked the hot-swap completely. */
    data class Reject(val reason: String) : HotSwapDecision
}

object HotSwapGuardrails {
    const val MIN_REMAINING_MS: Long = 20_000L
    const val MAX_DURATION_DELTA_MS: Long = 2_500L
    const val HOT_SWAP_MICRO_FADE_MS: Long = 110L

    fun evaluate(check: HotSwapCandidateCheck): HotSwapDecision {
        // 1. Active media identity and structured concurrency check.
        if (!check.isJobActive || check.activeMediaId == null || check.activeMediaId != check.requestedMediaId) {
            return HotSwapDecision.Reject("track_changed_or_cancelled")
        }
        // 5. Idempotency / anti-loop guard for this playback instance.
        if (check.alreadyAttemptedOrFailedForInstance) {
            return HotSwapDecision.Reject("already_attempted_or_rolled_back")
        }
        // 2. Strict quality superiority check (avoid same-tier churn or downgrade).
        if (!AudioQualityComparator.isStrictlyBetter(check.addonQuality, check.currentQuality)) {
            return HotSwapDecision.Reject("not_strictly_better_quality")
        }
        // 4. Master / duration coherence check (avoid misaligned radio edit / video versions).
        val currDur = check.currentDurationMs?.takeIf { it > 0L }
        val addonDur = check.addonDurationMs?.takeIf { it > 0L }
        if (currDur != null && addonDur != null && abs(addonDur - currDur) > MAX_DURATION_DELTA_MS) {
            return HotSwapDecision.Reject("duration_mismatch")
        }
        // 3. Active playback & at least 20s remaining before track end.
        if (!check.playWhenReady) {
            return HotSwapDecision.CacheOnly("player_not_playing")
        }
        if (currDur != null) {
            val remainingMs = (currDur - check.currentPositionMs.coerceAtLeast(0L)).coerceAtLeast(0L)
            if (remainingMs < MIN_REMAINING_MS) {
                return HotSwapDecision.CacheOnly("less_than_20s_remaining")
            }
        }
        return HotSwapDecision.ExecuteSwap
    }
}

/** Policy gating background online quality upgrades for locally downloaded tracks. */
object DownloadedUpgradePolicy {
    fun shouldAttemptBackgroundUpgrade(
        isDownloadedLocal: Boolean,
        isNetworkConnected: Boolean,
        isNetworkUnmetered: Boolean,
        upgradeOnWifiEnabled: Boolean,
        hasActiveExternalSources: Boolean,
        alreadyBlockedForInstance: Boolean,
    ): Boolean =
        isDownloadedLocal &&
            upgradeOnWifiEnabled &&
            isNetworkConnected &&
            isNetworkUnmetered &&
            hasActiveExternalSources &&
            !alreadyBlockedForInstance
}

enum class PlaybackRollbackAnchor {
    LOCAL_DOWNLOAD,
    YOUTUBEMUSIC,
}

/**
 * Thread-safe per-playback-instance tracker preventing hot-swap ping-pong loops
 * and coordinating instant rollback to the reliable anchor (local file or InnerTube).
 */
class ExternalUpgradeSessionTracker {
    data class ActiveUpgrade(
        val instanceId: Long,
        val mediaId: String,
        val sourceId: String,
        val anchor: PlaybackRollbackAnchor,
    )

    private var instanceSeq: Long = 0L
    private var currentMediaId: String? = null
    private var activeUpgrade: ActiveUpgrade? = null
    private val blockedMediaIdsForInstance = HashSet<String>()

    @Synchronized
    fun beginTrackInstance(mediaId: String?): Long {
        instanceSeq += 1L
        currentMediaId = mediaId
        activeUpgrade = null
        blockedMediaIdsForInstance.clear()
        return instanceSeq
    }

    @Synchronized
    fun currentInstanceId(): Long = instanceSeq

    @Synchronized
    fun isBlockedForCurrentInstance(mediaId: String): Boolean =
        mediaId in blockedMediaIdsForInstance

    @Synchronized
    fun markUpgradeStarted(
        instanceId: Long,
        mediaId: String,
        sourceId: String,
        anchor: PlaybackRollbackAnchor,
    ): Boolean {
        if (instanceId != instanceSeq || currentMediaId != mediaId) return false
        if (mediaId in blockedMediaIdsForInstance) return false
        blockedMediaIdsForInstance.add(mediaId)
        activeUpgrade = ActiveUpgrade(instanceId, mediaId, sourceId, anchor)
        return true
    }

    @Synchronized
    fun activeUpgradeFor(mediaId: String): ActiveUpgrade? =
        activeUpgrade?.takeIf { it.mediaId == mediaId && it.instanceId == instanceSeq }

    /** Consumes the active upgrade state on error and latches the track as non-upgradable for this instance. */
    @Synchronized
    fun consumeForRollback(mediaId: String): ActiveUpgrade? {
        val current = activeUpgrade?.takeIf { it.mediaId == mediaId && it.instanceId == instanceSeq } ?: return null
        activeUpgrade = null
        blockedMediaIdsForInstance.add(mediaId)
        return current
    }

    @Synchronized
    fun markBlockedForCurrentInstance(mediaId: String) {
        if (currentMediaId == mediaId) {
            blockedMediaIdsForInstance.add(mediaId)
        }
    }

    @Synchronized
    fun reset() {
        instanceSeq += 1L
        currentMediaId = null
        activeUpgrade = null
        blockedMediaIdsForInstance.clear()
    }
}

/** UI-facing immutable snapshot of the active audio source & quality tier. */
@Immutable
data class ActivePlaybackQualityState(
    val mediaId: String,
    val sourceLabel: String,
    val qualityLabel: String,
    val codec: String? = null,
    val bitrateKbps: Int? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val isLossless: Boolean = false,
    val isHiRes: Boolean = false,
    val isDolbyAtmos: Boolean = false,
    val isExternal: Boolean = false,
    val isDownloadedLocal: Boolean = false,
    val isUpgradedLive: Boolean = false,
    val format: ExternalStreamFormat = ExternalStreamFormat.PROGRESSIVE,
) {
    companion object {
        fun fromExternal(
            mediaId: String,
            stream: ExternalAudioStream,
            upgradedLive: Boolean,
        ): ActivePlaybackQualityState {
            val profile = AudioQualityProfile.fromExternalStream(stream)
            return ActivePlaybackQualityState(
                mediaId = mediaId,
                sourceLabel = stream.sourceLabel,
                qualityLabel = stream.qualityLabel.ifBlank { profile.qualityLabel },
                codec = stream.codec,
                bitrateKbps = stream.bitrateKbps,
                sampleRateHz = stream.sampleRateHz,
                bitDepth = stream.bitDepth,
                isLossless = profile.isLossless,
                isHiRes = profile.isHiRes,
                isDolbyAtmos = profile.isDolbyAtmos,
                isExternal = true,
                isDownloadedLocal = false,
                isUpgradedLive = upgradedLive,
                format = stream.format,
            )
        }

        fun fromLocalOrNative(
            mediaId: String,
            format: FormatEntity?,
            isDownloadedLocal: Boolean,
            sourceLabelOverride: String? = null,
            decodedBitDepth: Int? = null,
            decodedSampleRateHz: Int? = null,
            decodedBitrateBps: Int? = null,
        ): ActivePlaybackQualityState {
            val profile =
                AudioQualityProfile.fromFormatEntity(
                    format = format,
                    decodedBitDepth = decodedBitDepth,
                    decodedSampleRateHz = decodedSampleRateHz,
                    decodedBitrateBps = decodedBitrateBps,
                )
            return ActivePlaybackQualityState(
                mediaId = mediaId,
                sourceLabel = sourceLabelOverride ?: if (isDownloadedLocal) "Offline" else "YouTube Music",
                qualityLabel = profile.qualityLabel,
                codec = profile.codec,
                bitrateKbps = profile.bitrateKbps,
                sampleRateHz = profile.sampleRateHz,
                bitDepth = profile.bitDepth,
                isLossless = profile.isLossless,
                isHiRes = profile.isHiRes,
                isDolbyAtmos = profile.isDolbyAtmos,
                isExternal = false,
                isDownloadedLocal = isDownloadedLocal,
                isUpgradedLive = false,
            )
        }
    }
}
