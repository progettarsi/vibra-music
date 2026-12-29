/*
 * Vibra (2026) — 120 Hz runtime clock, scrub state, lyric clock, font loader, Solar icon catalog,
 * and Mochy-compatible keyframe/easing sampler for Mochy DSL.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player.mochy

import android.content.Context
import android.graphics.Typeface
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Typeface as ComposeTypeface
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.vibra.modules.mochy.skin.MochyAnimateSpec
import app.vibra.modules.mochy.skin.MochyBackground
import app.vibra.modules.mochy.skin.MochyBlock
import app.vibra.modules.mochy.skin.MochyButtonKind
import app.vibra.modules.mochy.skin.MochyConditionContext
import app.vibra.modules.mochy.skin.MochyConditionEvaluator
import app.vibra.modules.mochy.skin.MochyKeyframeSpec
import app.vibra.modules.mochy.skin.MochyKeyframeTrack
import app.vibra.modules.mochy.skin.MochyPoseProp
import app.vibra.modules.mochy.skin.MochySheetKind
import app.vibra.modules.mochy.skin.MochySkinBundleStore
import app.vibra.modules.mochy.skin.MochySkinDslParser
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraSans
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/**
 * Shared 120 Hz draw-phase clock for active Mochy DSL shaders and keyframe animations.
 *
 * Strictly halts when the player is closed, dragging, covered by overlays, in reduced-motion
 * mode, or after a brief (~250 ms) smooth audio-envelope decay on pause (0 redraws in idle).
 */
@Stable
internal class MochySkinClock {
    val timeSecState = mutableFloatStateOf(0f)
    val wallSecState = mutableFloatStateOf(0f)
    val audioEnvelopeState = mutableFloatStateOf(0f)

    var timeSec: Float
        get() = timeSecState.floatValue
        internal set(value) {
            timeSecState.floatValue = value
        }

    var wallSec: Float
        get() = wallSecState.floatValue
        internal set(value) {
            wallSecState.floatValue = value
        }

    var audioEnvelope: Float
        get() = audioEnvelopeState.floatValue
        internal set(value) {
            audioEnvelopeState.floatValue = value
        }
}

/**
 * Shared scrub & 120 Hz smooth playback position state connecting interactive `progress` overlays,
 * `progress-metal.agsl` shaders, `{elapsed}`/`{remaining}` labels, and `MochyLyricClock`.
 */
@Stable
internal class MochyScrubState(
    private val nowUptimeMs: () -> Long = { SystemClock.uptimeMillis() },
) {
    val playbackFractionState = mutableFloatStateOf(0f)
    val playbackPositionMsState = mutableLongStateOf(0L)
    val durationMsState = mutableLongStateOf(0L)
    val scrubFractionState = mutableFloatStateOf(0f)
    val isScrubbingState = mutableStateOf(false)

    private var anchorPositionMs: Long = 0L
    private var anchorUptimeMs: Long = 0L
    private var playbackSpeed: Float = 1f
    private var graceTargetMs: Long = 0L
    private var graceUntilUptimeMs: Long = 0L

    fun updatePlayback(
        positionMs: Long,
        durationMs: Long,
        speed: Float = 1f,
    ) {
        val now = nowUptimeMs()
        val safeDur = durationMs.coerceAtLeast(0L)
        val safePos = if (safeDur > 0L) positionMs.coerceIn(0L, safeDur) else positionMs.coerceAtLeast(0L)
        durationMsState.longValue = safeDur
        playbackSpeed = speed.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.25f, 4f) ?: 1f

        if (now < graceUntilUptimeMs && abs(safePos - graceTargetMs) > 1_200L) {
            return
        }
        if (now < graceUntilUptimeMs && abs(safePos - graceTargetMs) <= 1_200L) {
            graceUntilUptimeMs = 0L
        }

        anchorPositionMs = safePos
        anchorUptimeMs = now
        playbackPositionMsState.longValue = safePos
        val frac = if (safeDur > 0L) (safePos.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f) else 0f
        playbackFractionState.floatValue = frac
    }

    fun startScrub(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        scrubFractionState.floatValue = clamped
        isScrubbingState.value = true
    }

    fun updateScrub(fraction: Float) {
        scrubFractionState.floatValue = fraction.coerceIn(0f, 1f)
    }

    fun finishScrub(): Long {
        val frac = scrubFractionState.floatValue.coerceIn(0f, 1f)
        val dur = durationMsState.longValue
        val effectiveFrac = if (dur > 0L) frac else 0f
        val targetMs = if (dur > 0L) (frac * dur).toLong().coerceIn(0L, dur) else 0L
        val now = nowUptimeMs()
        playbackFractionState.floatValue = effectiveFrac
        playbackPositionMsState.longValue = targetMs
        anchorPositionMs = targetMs
        anchorUptimeMs = now
        graceTargetMs = targetMs
        graceUntilUptimeMs = if (dur > 0L) now + POST_SEEK_GRACE_MS else 0L
        isScrubbingState.value = false
        return targetMs
    }

    fun cancelScrub() {
        isScrubbingState.value = false
    }

    fun displayFraction(): Float {
        if (isScrubbingState.value) return scrubFractionState.floatValue
        return playbackFractionState.floatValue
    }

    fun displayPositionMs(): Long {
        val dur = durationMsState.longValue
        if (isScrubbingState.value && dur > 0L) {
            return (scrubFractionState.floatValue * dur).toLong().coerceIn(0L, dur)
        }
        val basePos = playbackPositionMsState.longValue
        return if (dur > 0L) basePos.coerceIn(0L, dur) else basePos
    }

    fun displayPositionMsSmooth(
        clock: MochySkinClock,
        isPlaying: Boolean,
    ): Long {
        val dur = durationMsState.longValue
        if (isScrubbingState.value) {
            val frac = scrubFractionState.floatValue.coerceIn(0f, 1f)
            return if (dur > 0L) (frac * dur).toLong().coerceIn(0L, dur) else 0L
        }
        val basePos = playbackPositionMsState.longValue
        val now = nowUptimeMs()
        if (now < graceUntilUptimeMs) {
            return if (dur > 0L) basePos.coerceIn(0L, dur) else basePos
        }
        if (!isPlaying) return basePos
        clock.timeSecState.floatValue
        val elapsedMs = (now - anchorUptimeMs).coerceIn(0L, MAX_EXTRAPOLATION_MS)
        val projected = anchorPositionMs + (elapsedMs * playbackSpeed).toLong()
        return if (dur > 0L) projected.coerceIn(0L, dur) else projected.coerceAtLeast(0L)
    }

    fun displayFractionSmooth(
        clock: MochySkinClock,
        isPlaying: Boolean,
    ): Float {
        if (isScrubbingState.value) return scrubFractionState.floatValue.coerceIn(0f, 1f)
        val dur = durationMsState.longValue
        if (dur <= 0L) return displayFraction()
        val smoothMs = displayPositionMsSmooth(clock, isPlaying)
        return (smoothMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
    }

    companion object {
        internal const val POST_SEEK_GRACE_MS = 500L
        internal const val MAX_EXTRAPOLATION_MS = 450L
    }
}

@Immutable
internal data class MochyTimedWord(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

/** One timed lyric line used by [MochyLyricClock] for 120 Hz `clock: "line"` / `"word"` animations. */
@Immutable
internal data class MochyTimedLyric(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translation: String? = null,
    val words: List<MochyTimedWord> = emptyList(),
)

/**
 * Pure JVM-testable continuous lyric clock computing `lineIndex`, `lineProgress`, `wordIndex`,
 * and `wordProgress` (`0f..1f`) across the actual duration of each sung line/word.
 */
@Stable
internal class MochyLyricClock(
    val lines: List<MochyTimedLyric> = emptyList(),
    val plainLines: List<String> = emptyList(),
) {
    val hasContent: Boolean
        get() = lines.isNotEmpty() || plainLines.isNotEmpty()

    fun lineIndex(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.lastIndex
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].startMs <= positionMs + 120L) {
                best = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return best
    }

    fun lineProgress(positionMs: Long): Float {
        if (lines.isEmpty()) return 0f
        val idx = lineIndex(positionMs)
        val entry = lines.getOrNull(idx) ?: return 0f
        val span = (entry.endMs - entry.startMs).coerceAtLeast(1L)
        return ((positionMs - entry.startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    fun wordIndex(positionMs: Long): Int {
        val entry = lines.getOrNull(lineIndex(positionMs)) ?: return -1
        val words = entry.words
        if (words.isEmpty()) return -1
        var best = -1
        for (i in words.indices) {
            if (positionMs < words[i].startMs) break
            best = i
        }
        return best
    }

    fun wordProgress(positionMs: Long): Float {
        val entry = lines.getOrNull(lineIndex(positionMs)) ?: return 0f
        val words = entry.words
        if (words.isEmpty()) return lineProgress(positionMs)
        val wi = wordIndex(positionMs)
        val w = words.getOrNull(wi) ?: return lineProgress(positionMs)
        val span = (w.endMs - w.startMs).coerceAtLeast(1L)
        return ((positionMs - w.startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    fun currentWordText(positionMs: Long): String {
        val entry = lines.getOrNull(lineIndex(positionMs)) ?: return ""
        val wi = wordIndex(positionMs)
        return entry.words.getOrNull(wi)?.text?.trim().orEmpty()
    }

    fun isSinging(positionMs: Long): Boolean {
        val idx = lineIndex(positionMs)
        val entry = lines.getOrNull(idx) ?: return false
        return positionMs in entry.startMs..entry.endMs
    }

    companion object {
        const val DEFAULT_LAST_LINE_MS = 5_000L
    }
}

@Immutable
internal data class MochyUpcomingItem(
    val title: String,
    val artist: String,
    val lengthFormatted: String,
    val artworkUrl: String?,
)

@Immutable
internal data class MochyQueueItem(
    val index: Int,
    val mediaId: String,
    val title: String,
    val artist: String,
    val durationFormatted: String,
    val artworkUrl: String?,
    val isCurrent: Boolean,
)

@Immutable
internal data class MochyLyricsSnippet(
    val hasLyrics: Boolean = false,
    val currentLine: String = "",
    val nextLine: String = "",
    val prevLine: String = "",
    val translation: String = "",
    val currentWord: String = "",
    val lineIndex: Int = -1,
)

@Immutable
internal data class MochyStyleTones(
    val played: Color,
    val remaining: Color,
    val ink: Color,
    val inkSoft: Color,
    val chip: Color,
)

/**
 * Pure JVM-testable HSL tone generator matching Mochy-Music `rememberStyleTones` (`StyleKit.kt:115-128`):
 * `saturation = (hsl[1] * 0.42f).coerceIn(0.06f, 0.24f)`, `played = tone(0.45f)`, `remaining = tone(0.30f)`,
 * `ink = 0xFFF1ECEC`, `inkSoft = 0xFFF1ECEC @ 0.62`, `chip = White @ 0.22`.
 */
internal fun computeMochyStyleTones(seed: Color): MochyStyleTones {
    val r = seed.red.coerceIn(0f, 1f)
    val g = seed.green.coerceIn(0f, 1f)
    val b = seed.blue.coerceIn(0f, 1f)
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val l = (max + min) * 0.5f
    val s =
        if (delta < 1e-6f) {
            0f
        } else {
            (delta / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
        }
    val rawHue =
        when {
            delta < 1e-6f -> 0f
            max == r -> (((g - b) / delta) % 6f) * 60f
            max == g -> (((b - r) / delta) + 2f) * 60f
            else -> (((r - g) / delta) + 4f) * 60f
        }
    val hue = ((rawHue % 360f) + 360f) % 360f
    val sat = (s * 0.42f).coerceIn(0.06f, 0.24f)

    fun hslTone(lightness: Float): Color {
        val c = (1f - abs(2f * lightness - 1f)) * sat
        val hSector = hue / 60f
        val x = c * (1f - abs((hSector % 2f) - 1f))
        val m = lightness - c * 0.5f
        val (r1, g1, b1) =
            when {
                hSector < 1f -> Triple(c, x, 0f)
                hSector < 2f -> Triple(x, c, 0f)
                hSector < 3f -> Triple(0f, c, x)
                hSector < 4f -> Triple(0f, x, c)
                hSector < 5f -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
        return Color(
            red = (r1 + m).coerceIn(0f, 1f),
            green = (g1 + m).coerceIn(0f, 1f),
            blue = (b1 + m).coerceIn(0f, 1f),
            alpha = 1f,
        )
    }

    return MochyStyleTones(
        played = hslTone(0.45f),
        remaining = hslTone(0.30f),
        ink = Color(0xFFF1ECEC),
        inkSoft = Color(0xFFF1ECEC).copy(alpha = 0.62f),
        chip = Color.White.copy(alpha = 0.22f),
    )
}

/** Normalizes raw ExoPlayer/MIME codec identifiers (e.g. `mp4a.40.2`) into compact Mochy badges (`AAC`, `OPUS`, `FLAC`). */
internal fun normalizeMochyCodec(
    raw: String?,
    isLossless: Boolean,
): String {
    val clean = raw?.trim()?.lowercase()?.removePrefix("audio/")?.takeIf { it.isNotEmpty() }
        ?: return if (isLossless) "FLAC" else "OPUS"
    return when {
        clean.startsWith("mp4a") || "aac" in clean -> "AAC"
        "opus" in clean -> "OPUS"
        "flac" in clean -> "FLAC"
        "alac" in clean -> "ALAC"
        "mp3" in clean || "mpeg" in clean -> "MP3"
        "vorbis" in clean || "ogg" in clean -> "OGG"
        "pcm" in clean || "wav" in clean -> "PCM"
        "ec-3" in clean || "ac-3" in clean || "eac3" in clean -> "DOLBY"
        else -> clean.substringBefore('.').substringBefore(';').uppercase().take(6)
    }
}

@Immutable
internal data class MochyRuntimeSnapshot(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUrl: String?,
    val isPlaying: Boolean,
    val isLiked: Boolean,
    val isShuffle: Boolean,
    val isRepeatAll: Boolean,
    val isRepeatOne: Boolean,
    val hasNext: Boolean,
    val hasPrevious: Boolean,
    val queuePosition: Int,
    val queueSize: Int,
    val prevTitle: String = "",
    val prevArtist: String = "",
    val prevLengthFormatted: String = "",
    val prevArtworkUrl: String? = null,
    val upcoming: List<MochyUpcomingItem>,
    val queueItems: List<MochyQueueItem> = emptyList(),
    val codec: String,
    val kbps: String,
    val isLossless: Boolean,
    val qualityLabel: String = if (isLossless) "Lossless" else "Lossy",
    val deviceName: String,
    val volumeFraction: Float,
    val volumePercent: Int,
    val queueTitle: String = "",
    val sampleRateKhz: String = "48",
    val bits: String = if (isLossless) "24" else "16",
    val year: String = "",
    val genres: String = "",
    val about: String = "",
    val inLibrary: Boolean = false,
    val isDownloaded: Boolean = false,
    val isPinned: Boolean = false,
) {
    fun upcomingCoverUrl(indexZeroBased: Int): String? =
        upcoming.getOrNull(indexZeroBased)?.artworkUrl
}

@Stable
internal class MochySkinActions(
    val onPlayPause: () -> Unit,
    val onPlay: () -> Unit = onPlayPause,
    val onPause: () -> Unit = onPlayPause,
    val onNext: () -> Unit,
    val onPrevious: () -> Unit,
    val onLike: () -> Unit,
    val onShuffle: () -> Unit,
    val onRepeat: () -> Unit,
    val onLyrics: () -> Unit,
    val onLyricsOptions: () -> Unit = onLyrics,
    val onQueue: () -> Unit,
    val onSelectQueueItem: (Int) -> Unit = {},
    val onAddToPlaylist: () -> Unit,
    val onSleepTimer: () -> Unit,
    val onDownload: () -> Unit,
    val onShare: () -> Unit,
    val onSongDetails: () -> Unit,
    val onAlbum: () -> Unit,
    val onArtist: () -> Unit = {},
    val onMenu: () -> Unit,
    val onOtherMenu: () -> Unit = onMenu,
    val onCustomise: () -> Unit,
    val onEqualizer: () -> Unit,
    val onSpeed: () -> Unit = onOtherMenu,
    val onOutput: () -> Unit,
    val onRotate: () -> Unit = {},
    val onToggleLibrary: () -> Unit = {},
    val onRadio: () -> Unit = {},
    val onVolumeStep: (Int) -> Unit = {},
    val onToggleMute: () -> Unit = {},
    val onNavigateSettings: () -> Unit = {},
    val onNavigateSearch: () -> Unit = {},
    val onNavigateHome: () -> Unit = {},
    val onClose: () -> Unit,
    val onSeekTo: (Long) -> Unit,
    val onSeekRelative: (Long) -> Unit = {},
    val onVolumeChange: (Float) -> Unit,
    val onToggleSetting: (String) -> Unit,
    val onSetSetting: (String, String?) -> Unit = { key, _ -> onToggleSetting(key) },
    val onOpenCustomSheet: (String) -> Unit = {},
)

@Immutable
internal data class MochyFontSet(
    val regular: FontFamily = VibraSans,
    val bold: FontFamily = VibraSans,
)

@Composable
internal fun rememberMochyFontSet(
    bundleDirPath: String?,
    regularRelPath: String?,
    boldRelPath: String?,
): MochyFontSet {
    var fontSet by remember(bundleDirPath, regularRelPath, boldRelPath) {
        mutableStateOf(MochyFontSet())
    }
    LaunchedEffect(bundleDirPath, regularRelPath, boldRelPath) {
        if (bundleDirPath.isNullOrBlank() || (regularRelPath.isNullOrBlank() && boldRelPath.isNullOrBlank())) {
            fontSet = MochyFontSet()
            return@LaunchedEffect
        }
        val loaded =
            withContext(Dispatchers.IO) {
                val bundleDir = File(bundleDirPath)
                val regTf =
                    regularRelPath?.let { rel ->
                        MochySkinBundleStore.resolveAssetFile(bundleDir, rel)?.let { file ->
                            runCatching { Typeface.createFromFile(file) }.getOrNull()
                        }
                    }
                val boldTf =
                    boldRelPath?.let { rel ->
                        MochySkinBundleStore.resolveAssetFile(bundleDir, rel)?.let { file ->
                            runCatching { Typeface.createFromFile(file) }.getOrNull()
                        }
                    }
                val regFamily = regTf?.let { FontFamily(ComposeTypeface(it)) } ?: VibraSans
                val boldFamily = boldTf?.let { FontFamily(ComposeTypeface(it)) } ?: regFamily
                MochyFontSet(regular = regFamily, bold = boldFamily)
            }
        fontSet = loaded
    }
    return fontSet
}

@Composable
internal fun DriveMochySkinClock(
    clock: MochySkinClock,
    canTickProvider: () -> Boolean,
    needsLiveClock: Boolean,
    isPlaying: Boolean,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(clock, canTickProvider, needsLiveClock, isPlaying, lifecycleOwner) {
        snapshotFlow { canTickProvider() }
            .distinctUntilChanged()
            .collectLatest { canTick ->
                if (!canTick) {
                    if (!isPlaying) clock.audioEnvelope = 0f
                    return@collectLatest
                }
                if (!needsLiveClock && (isPlaying || clock.audioEnvelope <= 0.001f)) {
                    if (!isPlaying && clock.audioEnvelope != 0f) clock.audioEnvelope = 0f
                    return@collectLatest
                }
                lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    var lastNanos = -1L
                    while (true) {
                        var shouldContinue = true
                        withFrameNanos { frameNanos ->
                            val dt =
                                if (lastNanos < 0L) {
                                    0f
                                } else {
                                    ((frameNanos - lastNanos) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                                }
                            lastNanos = frameNanos
                            if (needsLiveClock || clock.audioEnvelope > 0.001f) {
                                clock.wallSec = (clock.wallSec + dt) % 10_000f
                                if (isPlaying || clock.audioEnvelope > 0.001f) {
                                    clock.timeSec = (clock.timeSec + dt) % 10_000f
                                }
                            }
                            val targetEnv = if (isPlaying) 1f else 0f
                            val blendRate = if (isPlaying) 8f else 14f
                            val nextEnv = lerp(clock.audioEnvelope, targetEnv, (dt * blendRate).coerceIn(0f, 1f))
                            if (!isPlaying && nextEnv <= 0.002f) {
                                clock.audioEnvelope = 0f
                                if (!needsLiveClock) shouldContinue = false
                            } else {
                                clock.audioEnvelope = nextEnv
                            }
                        }
                        if (!shouldContinue) break
                    }
                }
            }
    }
}

internal fun doesVisibleTreeNeedLiveClock(
    blocks: List<MochyBlock>,
    ctx: MochyConditionContext,
    isPlaying: Boolean,
    isScrubbing: Boolean,
    background: MochyBackground? = null,
): Boolean {
    if (background != null) {
        if (background.type == "shader" && !background.shaderPath.isNullOrBlank() && (isPlaying || isScrubbing)) {
            return true
        }
        for (layer in background.layers) {
            val effType = if (layer.type == "livecover") layer.fallbackType else layer.type
            val effShader = if (layer.type == "livecover") layer.fallbackShaderPath else layer.shaderPath
            if (effType == "shader" && !effShader.isNullOrBlank() && (isPlaying || isScrubbing)) {
                return true
            }
            if (effType == "image" && layer.driftSpeed > 0f && isPlaying) {
                return true
            }
        }
    }
    for (block in blocks) {
        if (!MochyConditionEvaluator.evaluate(block.common.whenExpr, ctx)) continue
        if (block.common.motions.isNotEmpty() && isPlaying) return true
        if (isPlaying && block.common.onTriggers.any { it.event == "beat" }) return true
        val animList =
            if (block.common.animations.isNotEmpty()) {
                block.common.animations
            } else {
                listOfNotNull(block.common.animate)
            }
        for (anim in animList) {
            val animLive =
                when (anim.clock) {
                    "time" -> isPlaying || anim.run == "always"
                    "line", "word" -> isPlaying && ctx.hasLyrics
                    "progress" -> isPlaying || isScrubbing
                    "level", "bass", "mid", "treble" -> isPlaying
                    else -> false
                }
            if (animLive) return true
        }
        when (block) {
            is MochyBlock.CoverBlock -> {
                if (block.spin && isPlaying) return true
            }
            is MochyBlock.ShaderBlock -> {
                val dotsMode = block.uniforms["dotsMode"]
                val isStaticDots = dotsMode != null && dotsMode in 0.5f..1.5f
                if (!isStaticDots && (isPlaying || isScrubbing)) {
                    return true
                }
            }
            is MochyBlock.ProgressBlock -> {
                if (isPlaying || isScrubbing) return true
            }
            is MochyBlock.VisualizerBlock -> {
                if (isPlaying) return true
            }
            is MochyBlock.LyricsBlock -> {
                if (block.sweep && isPlaying && ctx.hasLyrics) return true
            }
            is MochyBlock.StackBlock ->
                if (doesVisibleTreeNeedLiveClock(block.blocks, ctx, isPlaying, isScrubbing)) return true
            is MochyBlock.ColumnBlock ->
                if (doesVisibleTreeNeedLiveClock(block.blocks, ctx, isPlaying, isScrubbing)) return true
            is MochyBlock.RowBlock ->
                if (doesVisibleTreeNeedLiveClock(block.blocks, ctx, isPlaying, isScrubbing)) return true
            is MochyBlock.BoxBlock ->
                if (doesVisibleTreeNeedLiveClock(block.blocks, ctx, isPlaying, isScrubbing)) return true
            is MochyBlock.ScrollBlock ->
                if (doesVisibleTreeNeedLiveClock(block.blocks, ctx, isPlaying, isScrubbing)) return true
            else -> Unit
        }
    }
    return false
}

/** Zero-allocation pose accumulator matching Mochy-Music `PoseSum` (offsets/rotations add, scale/alpha multiply). */
internal class MochyPoseSum {
    var x: Float = 0f
    var y: Float = 0f
    var scaleX: Float = 1f
    var scaleY: Float = 1f
    var rotate: Float = 0f
    var rotateX: Float = 0f
    var rotateY: Float = 0f
    var alpha: Float = 1f
    var blur: Float = 0f

    fun reset() {
        x = 0f
        y = 0f
        scaleX = 1f
        scaleY = 1f
        rotate = 0f
        rotateX = 0f
        rotateY = 0f
        alpha = 1f
        blur = 0f
    }

    fun add(
        prop: MochyPoseProp,
        value: Float,
        weight: Float = 1f,
    ) {
        if (prop.multiplies) {
            val factor = 1f + (value - 1f) * weight
            when (prop) {
                MochyPoseProp.Scale -> {
                    scaleX *= factor
                    scaleY *= factor
                }
                MochyPoseProp.ScaleX -> scaleX *= factor
                MochyPoseProp.ScaleY -> scaleY *= factor
                else -> alpha *= factor
            }
            return
        }
        val v = value * weight
        when (prop) {
            MochyPoseProp.X -> x += v
            MochyPoseProp.Y -> y += v
            MochyPoseProp.Rotate -> rotate += v
            MochyPoseProp.RotateX -> rotateX += v
            MochyPoseProp.RotateY -> rotateY += v
            MochyPoseProp.Blur -> blur += v
            else -> Unit
        }
    }
}

/** Mutable scratch holder for zero-allocation 120 FPS keyframe sampling inside `graphicsLayer`. */
internal class MutableKeyframeSample(
    var x: Float = 0f,
    var y: Float = 0f,
    var scale: Float = 1f,
    var scaleX: Float = 1f,
    var scaleY: Float = 1f,
    var rotate: Float = 0f,
    var rotateX: Float = 0f,
    var rotateY: Float = 0f,
    var opacity: Float = 1f,
    var blur: Float = 0f,
)

/** Sampled transform values from a [MochyKeyframeSpec] at normalized fraction `t in [0, 1]`. */
internal data class KeyframeSample(
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotate: Float = 0f,
    val rotateX: Float = 0f,
    val rotateY: Float = 0f,
    val opacity: Float = 1f,
    val blur: Float = 0f,
)

/**
 * Pure JVM-testable Mochy-Music easing & keyframe evaluator supporting all CSS/Mochy easings
 * (`linear`, `ease`, `easeIn`, `easeOut`, `easeInOut`, `smooth`/`standard`, `back`/`overshoot`,
 * `anticipate`, `bounce`, `elastic`, `steps(n)`, `cubic-bezier(x1,y1,x2,y2)`), `repeat` modes
 * (`once`, `loop`, `pingpong`), and per-property tracks with neutral endpoint completion.
 */
internal object MochyKeyframeSampler {
    private val NUMBER_PATTERN = Regex("""-?\d+(?:\.\d+)?""")
    private val EASE = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
    private val EASE_IN = CubicBezierEasing(0.42f, 0f, 1f, 1f)
    private val EASE_OUT = CubicBezierEasing(0f, 0f, 0.58f, 1f)
    private val EASE_IN_OUT = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
    private val BACK = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
    private val ANTICIPATE = CubicBezierEasing(0.36f, 0f, 0.66f, -0.56f)
    private val BOUNCE =
        Easing { t ->
            val n = 7.5625f
            val d = 2.75f
            when {
                t < 1f / d -> n * t * t
                t < 2f / d -> (t - 1.5f / d).let { n * it * it + 0.75f }
                t < 2.5f / d -> (t - 2.25f / d).let { n * it * it + 0.9375f }
                else -> (t - 2.625f / d).let { n * it * it + 0.984375f }
            }
        }
    private val ELASTIC =
        Easing { t ->
            if (t <= 0f || t >= 1f) t else (2.0.pow(-10.0 * t) * sin((t * 10.0 - 0.75) * (2.0 * PI / 3.0)) + 1.0).toFloat()
        }

    fun resolveEasing(raw: String?): Easing {
        val text = raw?.trim()?.lowercase() ?: return FastOutSlowInEasing
        if (text.startsWith("cubic-bezier(") || text.startsWith("cubicbezier(")) {
            val nums = NUMBER_PATTERN.findAll(text.substringAfter('(')).mapNotNull { it.value.toFloatOrNull() }.toList()
            if (nums.size == 4) {
                return CubicBezierEasing(
                    nums[0].coerceIn(0f, 1f),
                    nums[1].coerceIn(-2f, 3f),
                    nums[2].coerceIn(0f, 1f),
                    nums[3].coerceIn(-2f, 3f),
                )
            }
            return FastOutSlowInEasing
        }
        if (text.startsWith("steps(")) {
            val count = NUMBER_PATTERN.find(text)?.value?.toFloatOrNull()?.toInt()?.coerceIn(1, 60)
            if (count != null) {
                return Easing { t -> if (t >= 1f) 1f else floor(t * count) / count }
            }
            return FastOutSlowInEasing
        }
        return when (text.replace("-", "").replace("_", "").replace(" ", "")) {
            "linear" -> LinearEasing
            "ease" -> EASE
            "easein" -> EASE_IN
            "easeout" -> EASE_OUT
            "easeinout" -> EASE_IN_OUT
            "smooth", "standard" -> FastOutSlowInEasing
            "back", "overshoot", "easeoutback" -> BACK
            "anticipate", "easeinback" -> ANTICIPATE
            "bounce" -> BOUNCE
            "elastic" -> ELASTIC
            else -> FastOutSlowInEasing
        }
    }

    /** Evaluates time-based animation progress `0..1` honoring `delayMs`, `durationMs`, and `repeat` (`once`/`loop`/`pingpong`). */
    fun timelinePosition(
        elapsedMs: Float,
        durationMs: Int,
        delayMs: Int = 0,
        repeat: String = "loop",
    ): Float {
        val run = elapsedMs - delayMs
        if (run <= 0f) return 0f
        val cycles = run / durationMs.coerceAtLeast(1)
        return when (repeat.trim().lowercase()) {
            "once", "1", "none" -> cycles.coerceAtMost(1f)
            "pingpong", "alternate", "yoyo", "bounce" -> (cycles % 2f).let { if (it > 1f) 2f - it else it }
            else -> cycles - cycles.toInt()
        }
    }

    fun timelinePosition(
        spec: MochyAnimateSpec,
        elapsedMs: Float,
    ): Float = timelinePosition(elapsedMs, spec.durationMs, spec.delayMs, spec.repeat)

    fun evaluateTrack(
        track: MochyKeyframeTrack,
        t: Float,
        fallbackEasing: String = "linear",
    ): Float {
        val at = track.fractions
        val values = track.values
        if (at.isEmpty()) return track.prop.neutral
        if (t <= at[0]) return values[0]
        val last = at.lastIndex
        if (t >= at[last]) return values[last]
        var i = 0
        while (i < last - 1 && t >= at[i + 1]) i++
        val span = (at[i + 1] - at[i]).coerceAtLeast(0.0001f)
        val rawLocal = ((t - at[i]) / span).coerceIn(0f, 1f)
        val eased = resolveEasing(track.easings.getOrNull(i) ?: fallbackEasing).transform(rawLocal)
        return values[i] + (values[i + 1] - values[i]) * eased
    }

    fun addToPose(
        spec: MochyKeyframeSpec,
        fraction: Float,
        defaultEasing: String = "linear",
        pose: MochyPoseSum,
        weight: Float = 1f,
    ) {
        val t = fraction.coerceIn(0f, 1f)
        if (spec.tracks.isNotEmpty()) {
            for (i in spec.tracks.indices) {
                val track = spec.tracks[i]
                pose.add(track.prop, evaluateTrack(track, t, defaultEasing), weight)
            }
            return
        }
        val scratch = MutableKeyframeSample()
        sampleStopsInto(spec, t, defaultEasing, scratch)
        pose.add(MochyPoseProp.X, scratch.x, weight)
        pose.add(MochyPoseProp.Y, scratch.y, weight)
        pose.add(MochyPoseProp.Scale, scratch.scale, weight)
        pose.add(MochyPoseProp.ScaleX, scratch.scaleX, weight)
        pose.add(MochyPoseProp.ScaleY, scratch.scaleY, weight)
        pose.add(MochyPoseProp.Rotate, scratch.rotate, weight)
        pose.add(MochyPoseProp.RotateX, scratch.rotateX, weight)
        pose.add(MochyPoseProp.RotateY, scratch.rotateY, weight)
        pose.add(MochyPoseProp.Opacity, scratch.opacity, weight)
        pose.add(MochyPoseProp.Blur, scratch.blur, weight)
    }

    fun sampleInto(
        spec: MochyKeyframeSpec,
        fraction: Float,
        defaultEasing: String = "linear",
        out: MutableKeyframeSample,
    ) {
        val t = fraction.coerceIn(0f, 1f)
        if (spec.tracks.isNotEmpty()) {
            out.x = 0f
            out.y = 0f
            out.scale = 1f
            out.scaleX = 1f
            out.scaleY = 1f
            out.rotate = 0f
            out.rotateX = 0f
            out.rotateY = 0f
            out.opacity = 1f
            out.blur = 0f
            for (i in spec.tracks.indices) {
                val track = spec.tracks[i]
                val v = evaluateTrack(track, t, defaultEasing)
                when (track.prop) {
                    MochyPoseProp.X -> out.x = v
                    MochyPoseProp.Y -> out.y = v
                    MochyPoseProp.Scale -> out.scale = v
                    MochyPoseProp.ScaleX -> out.scaleX = v
                    MochyPoseProp.ScaleY -> out.scaleY = v
                    MochyPoseProp.Rotate -> out.rotate = v
                    MochyPoseProp.RotateX -> out.rotateX = v
                    MochyPoseProp.RotateY -> out.rotateY = v
                    MochyPoseProp.Opacity -> out.opacity = v
                    MochyPoseProp.Blur -> out.blur = v
                }
            }
            return
        }
        sampleStopsInto(spec, t, defaultEasing, out)
    }

    private fun sampleStopsInto(
        spec: MochyKeyframeSpec,
        t: Float,
        defaultEasing: String,
        out: MutableKeyframeSample,
    ) {
        val stops = spec.stops
        if (stops.isEmpty()) {
            out.x = 0f
            out.y = 0f
            out.scale = 1f
            out.scaleX = 1f
            out.scaleY = 1f
            out.rotate = 0f
            out.rotateX = 0f
            out.rotateY = 0f
            out.opacity = 1f
            out.blur = 0f
            return
        }
        if (stops.size == 1) {
            val s = stops[0]
            out.x = s.x ?: 0f
            out.y = s.y ?: 0f
            out.scale = s.scale ?: 1f
            out.scaleX = s.scaleX ?: 1f
            out.scaleY = s.scaleY ?: 1f
            out.rotate = s.rotate ?: 0f
            out.rotateX = s.rotateX ?: 0f
            out.rotateY = s.rotateY ?: 0f
            out.opacity = s.opacity ?: 1f
            out.blur = s.blur ?: 0f
            return
        }
        var prev = stops[0]
        var next = stops[stops.lastIndex]
        for (i in 0 until stops.lastIndex) {
            if (t >= stops[i].fraction && t <= stops[i + 1].fraction) {
                prev = stops[i]
                next = stops[i + 1]
                break
            }
        }
        val span = (next.fraction - prev.fraction).coerceAtLeast(1e-5f)
        val rawLocal = ((t - prev.fraction) / span).coerceIn(0f, 1f)
        val eased = resolveEasing(prev.easing ?: next.easing ?: defaultEasing).transform(rawLocal)
        out.x = lerp(prev.x ?: 0f, next.x ?: (prev.x ?: 0f), eased)
        out.y = lerp(prev.y ?: 0f, next.y ?: (prev.y ?: 0f), eased)
        out.scale = lerp(prev.scale ?: 1f, next.scale ?: (prev.scale ?: 1f), eased)
        out.scaleX = lerp(prev.scaleX ?: 1f, next.scaleX ?: (prev.scaleX ?: 1f), eased)
        out.scaleY = lerp(prev.scaleY ?: 1f, next.scaleY ?: (prev.scaleY ?: 1f), eased)
        out.rotate = lerp(prev.rotate ?: 0f, next.rotate ?: (prev.rotate ?: 0f), eased)
        out.rotateX = lerp(prev.rotateX ?: 0f, next.rotateX ?: (prev.rotateX ?: 0f), eased)
        out.rotateY = lerp(prev.rotateY ?: 0f, next.rotateY ?: (prev.rotateY ?: 0f), eased)
        out.opacity = lerp(prev.opacity ?: 1f, next.opacity ?: (prev.opacity ?: 1f), eased)
        out.blur = lerp(prev.blur ?: 0f, next.blur ?: (prev.blur ?: 0f), eased)
    }

    fun sample(
        spec: MochyKeyframeSpec,
        fraction: Float,
        defaultEasing: String = "linear",
    ): KeyframeSample {
        val scratch = MutableKeyframeSample()
        sampleInto(spec, fraction, defaultEasing, scratch)
        return KeyframeSample(
            x = scratch.x,
            y = scratch.y,
            scale = scratch.scale,
            scaleX = scratch.scaleX,
            scaleY = scratch.scaleY,
            rotate = scratch.rotate,
            rotateX = scratch.rotateX,
            rotateY = scratch.rotateY,
            opacity = scratch.opacity,
            blur = scratch.blur,
        )
    }
}

/**
 * Exhaustive Solar Icon (`VibraIcons.*`) mapping for all 58 Mochy [MochyButtonKind] values.
 * Zero Material Icons, zero accidental fallback to `MenuDots` on known controls (e.g. `Repeat`).
 */
@DrawableRes
internal fun solarIconForButton(
    kind: MochyButtonKind,
    active: Boolean = false,
    isRepeatOne: Boolean = false,
): Int =
    when (kind) {
        MochyButtonKind.PlayPause -> if (active) VibraIcons.Pause else VibraIcons.Play
        MochyButtonKind.Play -> VibraIcons.Play
        MochyButtonKind.Pause -> VibraIcons.Pause
        MochyButtonKind.Previous -> VibraIcons.SkipPreviousBold
        MochyButtonKind.Next -> VibraIcons.SkipNextBold
        MochyButtonKind.Like -> if (active) VibraIcons.HeartFilled else VibraIcons.Heart
        MochyButtonKind.Shuffle -> VibraIcons.Shuffle
        MochyButtonKind.Repeat -> if (isRepeatOne) VibraIcons.RepeatOne else VibraIcons.Repeat
        MochyButtonKind.Lyrics -> VibraIcons.LyricsBubble
        MochyButtonKind.Queue -> VibraIcons.Queue
        MochyButtonKind.Forward, MochyButtonKind.Forward30 -> VibraIcons.RewindForward
        MochyButtonKind.Rewind, MochyButtonKind.Rewind30 -> VibraIcons.RewindBack
        MochyButtonKind.Restart -> VibraIcons.Restart
        MochyButtonKind.OtherMenu -> VibraIcons.MenuDotsVertical
        MochyButtonKind.Artist -> VibraIcons.User
        MochyButtonKind.Album -> VibraIcons.Album
        MochyButtonKind.Menu -> VibraIcons.MenuDots
        MochyButtonKind.Customise, MochyButtonKind.EditPlayer -> VibraIcons.Tuning
        MochyButtonKind.Close -> VibraIcons.ChevronDown
        MochyButtonKind.Editor, MochyButtonKind.LyricsEditor, MochyButtonKind.SongEdit -> VibraIcons.Pen
        MochyButtonKind.Equalizer -> VibraIcons.Tuning2
        MochyButtonKind.AudioLab -> VibraIcons.Soundwave
        MochyButtonKind.FloatingLyrics -> VibraIcons.LyricsBubble
        MochyButtonKind.Library -> if (active) VibraIcons.MusicLibraryBold else VibraIcons.MusicLibrary
        MochyButtonKind.Download -> if (active) VibraIcons.CloudCheck else VibraIcons.Download
        MochyButtonKind.Pin -> if (active) VibraIcons.PinBold else VibraIcons.Pin
        MochyButtonKind.Radio -> VibraIcons.Radio
        MochyButtonKind.Share -> VibraIcons.Share
        MochyButtonKind.SleepTimer -> VibraIcons.MoonSleep
        MochyButtonKind.Output -> VibraIcons.Speaker
        MochyButtonKind.Speed -> VibraIcons.Speedometer
        MochyButtonKind.SongDetails, MochyButtonKind.StreamInfo -> VibraIcons.InfoCircle
        MochyButtonKind.AddToPlaylist, MochyButtonKind.CreatePlaylist -> VibraIcons.PlaylistAdd
        MochyButtonKind.LyricsProvider -> VibraIcons.LyricsBubble
        MochyButtonKind.LyricsOffset -> VibraIcons.ClockCircle
        MochyButtonKind.LyricsTranslation -> VibraIcons.Global
        MochyButtonKind.VideoQuality, MochyButtonKind.CanvasQuality, MochyButtonKind.VideoPicker, MochyButtonKind.FullVideo ->
            VibraIcons.Play
        MochyButtonKind.Devices -> VibraIcons.WifiRouter
        MochyButtonKind.VolumeUp -> VibraIcons.VolumeLoud
        MochyButtonKind.VolumeDown -> VibraIcons.VolumeSmall
        MochyButtonKind.Mute -> VibraIcons.VolumeCross
        MochyButtonKind.OpenPlayer -> VibraIcons.ChevronUp
        MochyButtonKind.Rotate -> VibraIcons.Refresh
        MochyButtonKind.Settings -> VibraIcons.Settings
        MochyButtonKind.Search -> VibraIcons.Search
        MochyButtonKind.Home -> VibraIcons.Home
        MochyButtonKind.Back -> VibraIcons.Back
        MochyButtonKind.Unlock -> VibraIcons.Key
    }

/** Exhaustive Solar Icon (`VibraIcons.*`) mapping for all 24 Mochy [MochySheetKind] values. */
@DrawableRes
internal fun solarIconForSheet(kind: MochySheetKind): Int =
    when (kind) {
        MochySheetKind.PlayerMenu -> VibraIcons.MenuDots
        MochySheetKind.SleepTimer -> VibraIcons.MoonSleep
        MochySheetKind.Output -> VibraIcons.Speaker
        MochySheetKind.Devices -> VibraIcons.WifiRouter
        MochySheetKind.Speed -> VibraIcons.Speedometer
        MochySheetKind.SongDetails, MochySheetKind.StreamInfo -> VibraIcons.InfoCircle
        MochySheetKind.Share -> VibraIcons.Share
        MochySheetKind.AddToPlaylist, MochySheetKind.CreatePlaylist -> VibraIcons.PlaylistAdd
        MochySheetKind.LyricsProvider -> VibraIcons.LyricsBubble
        MochySheetKind.LyricsOffset -> VibraIcons.ClockCircle
        MochySheetKind.LyricsTranslation -> VibraIcons.Global
        MochySheetKind.LyricsEditor, MochySheetKind.SongEdit -> VibraIcons.Pen
        MochySheetKind.Customise, MochySheetKind.EditPlayer -> VibraIcons.Tuning
        MochySheetKind.SongMenu, MochySheetKind.PlaylistMenu -> VibraIcons.Queue
        MochySheetKind.ArtistMenu -> VibraIcons.User
        MochySheetKind.VideoQuality, MochySheetKind.CanvasQuality, MochySheetKind.VideoPicker -> VibraIcons.Play
        MochySheetKind.ModulePage -> VibraIcons.Layers
    }

/** Resolves the best Solar Icon for any DSL action/sheet/page/toggle target. */
@DrawableRes
internal fun solarIconForTarget(
    action: String?,
    sheet: String?,
    page: String?,
    openSheet: String?,
    toggleSetting: String?,
    setFieldKey: String?,
    active: Boolean,
    isRepeatOne: Boolean,
): Int {
    MochySkinDslParser.resolveButtonKind(action)?.let {
        return solarIconForButton(it, active = active, isRepeatOne = isRepeatOne)
    }
    MochySkinDslParser.resolveSheetKind(sheet)?.let {
        return solarIconForSheet(it)
    }
    MochySkinDslParser.resolveSheetKind(openSheet)?.let {
        return solarIconForSheet(it)
    }
    if (!page.isNullOrBlank() || !openSheet.isNullOrBlank()) return VibraIcons.Tuning
    if (!toggleSetting.isNullOrBlank() || !setFieldKey.isNullOrBlank()) return VibraIcons.Tuning
    return VibraIcons.MusicNote
}

/** Pure state resolver matching Mochy-Music `rememberTargetOn`. */
internal fun isMochyTargetActive(
    action: String?,
    sheet: String?,
    toggleSetting: String?,
    setFieldKey: String?,
    setFieldValue: String?,
    snapshot: MochyRuntimeSnapshot,
    settings: Map<String, String>,
): Boolean {
    val btnKind = MochySkinDslParser.resolveButtonKind(action ?: sheet)
    if (btnKind != null) {
        return when (btnKind) {
            MochyButtonKind.PlayPause, MochyButtonKind.Play -> snapshot.isPlaying
            MochyButtonKind.Pause -> !snapshot.isPlaying
            MochyButtonKind.Like -> snapshot.isLiked
            MochyButtonKind.Shuffle -> snapshot.isShuffle
            MochyButtonKind.Repeat -> snapshot.isRepeatAll || snapshot.isRepeatOne
            MochyButtonKind.Library -> snapshot.inLibrary
            MochyButtonKind.Download -> snapshot.isDownloaded
            MochyButtonKind.Pin -> snapshot.isPinned
            else -> false
        }
    }
    if (!toggleSetting.isNullOrBlank()) {
        val cur = settings[toggleSetting]?.trim()
        return cur.equals("true", ignoreCase = true) || cur == "1"
    }
    if (!setFieldKey.isNullOrBlank()) {
        val cur = settings[setFieldKey]?.trim()
        return if (setFieldValue == null) {
            cur.equals("true", ignoreCase = true)
        } else {
            cur.equals(setFieldValue, ignoreCase = true)
        }
    }
    return false
}

internal fun resolveOutputDeviceLabel(context: Context): String {
    val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "Speaker"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val preferred =
            outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
            }
                ?: outputs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_DEVICE
                }
        if (preferred != null) {
            val prod = preferred.productName?.toString()?.trim()
            if (!prod.isNullOrEmpty() && !prod.equals(Build.MODEL, ignoreCase = true)) {
                return prod.take(24)
            }
            return when (preferred.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_BLE_SPEAKER,
                -> "Bluetooth"
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_USB_DEVICE,
                -> "USB Audio"
                else -> "Headphones"
            }
        }
    }
    return "Speaker"
}

internal fun sampleProceduralAudioBandsInto(
    timeSec: Float,
    envelope: Float,
    out: FloatArray,
) {
    if (envelope <= 0.001f) {
        out[0] = 0f
        out[1] = 0f
        out[2] = 0f
        out[3] = 0f
        return
    }
    val t = timeSec.toDouble()
    val bass = (0.48 + 0.34 * sin(t * 2.15 * PI) * sin(t * 1.075 * PI) + 0.18 * cos(t * 0.72 * PI)).toFloat().coerceIn(0f, 1f) * envelope
    val mid = (0.42 + 0.32 * sin(t * 3.1 * PI + 0.9) + 0.22 * cos(t * 1.85 * PI + 0.4)).toFloat().coerceIn(0f, 1f) * envelope
    val treble = (0.34 + 0.36 * sin(t * 4.7 * PI + 1.7) + 0.24 * cos(t * 2.9 * PI + 2.1)).toFloat().coerceIn(0f, 1f) * envelope
    val level = (bass * 0.45f + mid * 0.35f + treble * 0.20f).coerceIn(0f, 1f)
    out[0] = level
    out[1] = bass
    out[2] = mid
    out[3] = treble
}

internal fun sampleProceduralAudioBands(
    timeSec: Float,
    envelope: Float,
): FloatArray {
    val out = FloatArray(4)
    sampleProceduralAudioBandsInto(timeSec, envelope, out)
    return out
}

internal fun mapFontWeight(weight: String): FontWeight =
    when (weight.lowercase()) {
        "thin" -> FontWeight.Thin
        "light" -> FontWeight.Light
        "medium" -> FontWeight.Medium
        "semibold", "semi_bold", "demibold" -> FontWeight.SemiBold
        "bold" -> FontWeight.Bold
        "extrabold", "extra_bold" -> FontWeight.ExtraBold
        "black", "heavy" -> FontWeight.Black
        else -> FontWeight.Normal
    }

internal fun formatTimeMMSS(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1_000L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "$min:${sec.toString().padStart(2, '0')}"
}
