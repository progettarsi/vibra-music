/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.detail

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.vibra.ui.theme.VibraNoir
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure formatting and color-derivation helpers for Album & Playlist detail screens.
 */
object VibraMediaDetailFormat {
    /**
     * Formats a total duration in seconds into a concise editorial summary like `"24 min"`,
     * `"1 hr 12 min"`, or `"2 hr"`. Returns `null` when [totalSeconds] is non-positive.
     */
    fun formatTotalDuration(
        totalSeconds: Long,
        formatMinutes: (Int) -> String,
        formatHoursMinutes: (Int, Int) -> String,
        formatHours: (Int) -> String,
    ): String? {
        if (totalSeconds <= 0L) return null
        val totalMinutes = ((totalSeconds + 30L) / 60L).toInt().coerceAtLeast(1)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours == 0 -> formatMinutes(totalMinutes)
            minutes == 0 -> formatHours(hours)
            else -> formatHoursMinutes(hours, minutes)
        }
    }

    /**
     * Derives a deep, restrained Noir backdrop color from a cover's extracted [dominantRgb].
     * Pure Kotlin RGB↔HSL conversion (zero Android framework dependency, allocation-free).
     * Keeps luminance strictly low so white typography maintains high contrast and translucent
     * `#171717` 60% glass tracklist cards read cleanly over the tinted atmosphere.
     */
    fun deriveBackdropColor(
        dominantRgb: Int?,
        baseColor: Color = VibraNoir.Back,
        tintStrength: Float = 0.42f,
    ): Color {
        if (dominantRgb == null) return baseColor
        val r = ((dominantRgb ushr 16) and 0xFF) / 255f
        val g = ((dominantRgb ushr 8) and 0xFF) / 255f
        val b = (dominantRgb and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        val l = (max + min) * 0.5f
        val sat = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f)).coerceAtLeast(0.0001f)
        if (sat < 0.08f) return baseColor

        val rawHue =
            when (max) {
                r -> ((g - b) / delta) % 6f
                g -> ((b - r) / delta) + 2f
                else -> ((r - g) / delta) + 4f
            } * 60f
        val hue = if (rawHue < 0f) rawHue + 360f else rawHue

        val restrainedSat = sat.coerceIn(0.24f, 0.62f)
        val deepLightness = 0.14f
        val tinted = hslToColor(hue, restrainedSat, deepLightness)
        return lerp(baseColor, tinted, tintStrength.coerceIn(0f, 1f))
    }

    private fun hslToColor(
        hue: Float,
        sat: Float,
        lightness: Float,
    ): Color {
        val c = (1f - abs(2f * lightness - 1f)) * sat
        val x = c * (1f - abs(((hue / 60f) % 2f) - 1f))
        val m = lightness - c * 0.5f
        val (r1, g1, b1) =
            when {
                hue < 60f -> Triple(c, x, 0f)
                hue < 120f -> Triple(x, c, 0f)
                hue < 180f -> Triple(0f, c, x)
                hue < 240f -> Triple(0f, x, c)
                hue < 300f -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
        return Color(
            red = (r1 + m).coerceIn(0f, 1f),
            green = (g1 + m).coerceIn(0f, 1f),
            blue = (b1 + m).coerceIn(0f, 1f),
            alpha = 1f,
        )
    }

    /**
     * Formats a single track duration in seconds (`"3:00"` or `"1:04:12"`).
     * Returns `null` when [seconds] is `null` or `<= 0`.
     */
    fun formatTrackDuration(seconds: Int?): String? {
        val secs = seconds ?: return null
        if (secs <= 0) return null
        val h = secs / 3600
        val m = (secs % 3600) / 60
        val s = secs % 60
        return if (h > 0) {
            "%d:%02d:%02d".format(h, m, s)
        } else {
            "%d:%02d".format(m, s)
        }
    }

    /** Formats a millisecond track duration (`SpotifyTrack.durationMs`). */
    fun formatTrackDurationMs(durationMs: Long?): String? {
        val ms = durationMs ?: return null
        if (ms <= 0L) return null
        return formatTrackDuration((ms / 1000.0).roundToInt())
    }
}
