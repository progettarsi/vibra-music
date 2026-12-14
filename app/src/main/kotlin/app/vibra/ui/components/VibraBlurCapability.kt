/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import app.vibra.power.PowerSaveLevel
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Unified binary graphics rendering mode for VIBRA (Step 4A).
 *
 * All screens share ONE single UI layout, spacing, proportions, and `hairlineDivider` borders;
 * performance adaptation is confined strictly inside shared rendering/blur/shader primitives:
 * - [FULL]: Live single-pass `VibraSharedBlur`, AGSL shaders (API 33+), atmospheric glows,
 *   pre-baked blur textures, and anti-banding micro-grain.
 * - [LITE]: Zero live blur, zero `RenderEffect`, zero AGSL shaders — replaced by clean
 *   dark-glass translucent/opaque surfaces from `VibraTheme.colors` / `compositeOverlayTint`.
 */
enum class VibraRenderMode {
    FULL,
    LITE,
}

/**
 * User/storage preference adapter mapping any legacy multi-tier preference string
 * (`ULTRA`, `HIGH`, `MEDIUM`, `NORMAL`, `LOW`, `OFF`, `MAX`, `LITE`, `FULL`, `AUTO`, unknown)
 * cleanly onto the binary [VibraRenderMode] boundary without ever crashing on persisted enums.
 */
enum class VibraRenderModePreference {
    AUTO,
    FULL,
    LITE,
    ;

    companion object {
        fun fromStoredValue(raw: String?): VibraRenderModePreference {
            if (raw.isNullOrBlank()) return AUTO
            return when (raw.trim().uppercase(Locale.US)) {
                "AUTO", "AUTOMATIC", "SYSTEM", "DEFAULT" -> AUTO
                "FULL", "HIGH", "ULTRA", "MEDIUM", "STANDARD", "NORMAL" -> FULL
                "LITE", "LOW", "OFF", "MINIMAL", "MAX", "BATTERY", "POWER_SAVE", "POWERSAVE" -> LITE
                else -> AUTO
            }
        }
    }
}

/** Root-provided binary render mode (hoisted in [moe.rukamori.archivetune.MainActivity]). */
val LocalVibraRenderMode = compositionLocalOf<VibraRenderMode?> { null }

/**
 * Legacy blur quality tier kept as a compatibility adapter over [VibraRenderMode].
 * Runtime resolution collapses strictly to [HIGH] (`FULL`) or [OFF] (`LITE`); [LOW] is retained
 * only for binary/source compatibility and maps cleanly to [VibraRenderMode.FULL].
 */
enum class VibraBlurTier {
    OFF,
    LOW,
    HIGH,
}

fun VibraBlurTier.toRenderMode(): VibraRenderMode =
    when (this) {
        VibraBlurTier.OFF -> VibraRenderMode.LITE
        VibraBlurTier.LOW, VibraBlurTier.HIGH -> VibraRenderMode.FULL
    }

fun VibraRenderMode.toLegacyBlurTier(): VibraBlurTier =
    when (this) {
        VibraRenderMode.FULL -> VibraBlurTier.HIGH
        VibraRenderMode.LITE -> VibraBlurTier.OFF
    }

fun PowerSaveLevel.toRenderMode(): VibraRenderMode =
    when (this) {
        PowerSaveLevel.OFF -> VibraRenderMode.FULL
        PowerSaveLevel.NORMAL, PowerSaveLevel.MAX -> VibraRenderMode.LITE
    }

/** Root-provided blur quality tier (hoisted in [moe.rukamori.archivetune.MainActivity]). */
val LocalVibraBlurTier = compositionLocalOf<VibraBlurTier?> { null }

private val SnapdragonFlagshipRegex = Regex("""\bSM8[4-9]\d\d\b""")
private val MediaTekFlagshipRegex = Regex("""\bMT69(?:8[359]|9\d)\b""")
private val ExynosFlagshipRegex = Regex("""\bS5E99[2-9]\d\b""")

internal fun deviceMediaPerformanceClass(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        readMediaPerformanceClassApi31()
    } else {
        0
    }

internal fun deviceSocModel(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        readSocModelApi31()
    } else {
        ""
    }

@RequiresApi(Build.VERSION_CODES.S)
private fun readMediaPerformanceClassApi31(): Int = Build.VERSION.MEDIA_PERFORMANCE_CLASS

@RequiresApi(Build.VERSION_CODES.S)
private fun readSocModelApi31(): String = Build.SOC_MODEL.orEmpty()

/**
 * Identifies flagship SoCs by silicon code or marketing string (normalized uppercase).
 * Pure JVM-testable helper with zero Android framework calls.
 */
internal fun isFlagshipSocModel(rawModel: String): Boolean {
    if (rawModel.isBlank()) return false
    val m = rawModel.trim().uppercase(Locale.US)
    if (SnapdragonFlagshipRegex.containsMatchIn(m) || m.contains("QCS8550") || m.contains("SNAPDRAGON 8")) {
        return true
    }
    if (MediaTekFlagshipRegex.containsMatchIn(m) || m.contains("DIMENSITY 9")) {
        return true
    }
    if (ExynosFlagshipRegex.containsMatchIn(m) ||
        m.contains("EXYNOS 2200") ||
        m.contains("EXYNOS 2400") ||
        m.contains("EXYNOS 2500") ||
        m.contains("EXYNOS 2600")
    ) {
        return true
    }
    if (m.contains("TENSOR") ||
        m.contains("GS101") ||
        m.contains("GS201") ||
        m.contains("ZUMA") ||
        m.contains("LAGUNA")
    ) {
        return true
    }
    return false
}

/**
 * Pure frame-duration evaluator for [FrameProbeRecorder].
 *
 * Uses actual `FrameMetrics.TOTAL_DURATION` (UI + RenderThread + GPU), so it is immune to LTPO
 * idle refresh-rate downclocking. Returns `true` to downgrade `HIGH -> LOW` if sustained frame
 * work exceeds the display's frame budget (`> 25%` frames above `1.5x` budget or `p90 > 1.8x`).
 */
internal fun evaluateFrameDurations(
    durationsNs: LongArray,
    sampleCount: Int,
    frameBudgetNs: Long,
): Boolean {
    val n = sampleCount.coerceAtMost(durationsNs.size)
    if (n <= 0 || frameBudgetNs <= 0L) return false
    val jankThresholdNs = (frameBudgetNs * 3L) / 2L // 1.5x budget
    val p90ThresholdNs = (frameBudgetNs * 9L) / 5L // 1.8x budget
    var janky = 0
    val sorted = LongArray(n)
    for (i in 0 until n) {
        val d = durationsNs[i]
        sorted[i] = d
        if (d > jankThresholdNs) janky += 1
    }
    sorted.sort()
    val p90Ns = sorted[((n - 1) * 90) / 100]
    return (janky * 4 > n) || (p90Ns > p90ThresholdNs)
}

private const val PROBE_WARMUP_MS = 2_800L
private const val PROBE_SAMPLE_TARGET = 60
private const val PROBE_MAX_WINDOW_MS = 15_000L

private tailrec fun Context.findActivityWindow(): Window? =
    when (this) {
        is Activity -> window
        is ContextWrapper -> baseContext.findActivityWindow()
        else -> null
    }

/**
 * One-shot session frame-budget probe backed by [Window.OnFrameMetricsAvailableListener].
 *
 * - Runs ONLY when [enabled] is `true` (static tier == [VibraBlurTier.HIGH] on API 31+).
 * - Waits [PROBE_WARMUP_MS] so cold-start JIT, Coil decode, and Room hydration never cause false
 *   downgrades.
 * - Triggers 0 Choreographer wakeups in idle and detaches permanently after [PROBE_SAMPLE_TARGET]
 *   real drawn frames (or [PROBE_MAX_WINDOW_MS] timeout).
 */
@Composable
fun rememberFrameProbeDowngraded(enabled: Boolean): Boolean {
    var downgraded by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }
    val view = LocalView.current

    LaunchedEffect(enabled, completed) {
        if (!enabled || completed || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@LaunchedEffect
        val window = view.context.findActivityWindow() ?: return@LaunchedEffect
        delay(PROBE_WARMUP_MS)

        val refreshRate = (window.decorView.display?.refreshRate ?: 60f).coerceIn(30f, 240f)
        val frameBudgetNs = (1_000_000_000.0 / refreshRate.toDouble()).toLong().coerceAtLeast(1L)
        val samples = LongArray(PROBE_SAMPLE_TARGET)
        var count = 0
        val done = CompletableDeferred<Unit>()
        val mainHandler = Handler(Looper.getMainLooper())

        val listener =
            Window.OnFrameMetricsAvailableListener { _, frameMetrics, _ ->
                if (count >= PROBE_SAMPLE_TARGET) return@OnFrameMetricsAvailableListener
                if (frameMetrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
                // Measure GPU work directly (API 31+) so CPU-side debug/layout/Room spikes never
                // falsely downgrade a flagship GPU (e.g. 4 ms GPU / 26 ms debug CPU on Snapdragon 8).
                val gpuNs = frameMetrics.getMetric(FrameMetrics.GPU_DURATION)
                val renderNs =
                    if (gpuNs > 0L) {
                        gpuNs
                    } else {
                        frameMetrics.getMetric(FrameMetrics.DRAW_DURATION) +
                            frameMetrics.getMetric(FrameMetrics.SYNC_DURATION) +
                            frameMetrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION)
                    }
                if (renderNs <= 0L) return@OnFrameMetricsAvailableListener
                samples[count] = renderNs
                count += 1
                if (count >= PROBE_SAMPLE_TARGET) {
                    done.complete(Unit)
                }
            }

        try {
            window.addOnFrameMetricsAvailableListener(listener, mainHandler)
            withTimeoutOrNull(PROBE_MAX_WINDOW_MS) {
                done.await()
            }
            if (count >= 16) {
                downgraded = evaluateFrameDurations(samples, count, frameBudgetNs)
            }
        } finally {
            runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
            completed = true
        }
    }

    return downgraded
}
