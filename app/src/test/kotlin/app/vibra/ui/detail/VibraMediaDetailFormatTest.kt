/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.detail

import androidx.compose.ui.graphics.Color
import app.vibra.ui.theme.VibraNoir
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraMediaDetailFormatTest {
    @Test
    fun formatTotalDuration_handlesMinutesHoursAndZero() {
        val fmt: (Long) -> String? = { secs ->
            VibraMediaDetailFormat.formatTotalDuration(
                totalSeconds = secs,
                formatMinutes = { "$it min" },
                formatHoursMinutes = { h, m -> "$h hr $m min" },
                formatHours = { "$it hr" },
            )
        }
        assertNull(fmt(0L))
        assertNull(fmt(-10L))
        assertEquals("1 min", fmt(15L))
        assertEquals("24 min", fmt(24L * 60L))
        assertEquals("1 hr", fmt(3600L))
        assertEquals("1 hr 12 min", fmt(72L * 60L))
    }

    @Test
    fun formatTrackDuration_handlesShortLongAndInvalid() {
        assertNull(VibraMediaDetailFormat.formatTrackDuration(null))
        assertNull(VibraMediaDetailFormat.formatTrackDuration(0))
        assertNull(VibraMediaDetailFormat.formatTrackDuration(-5))
        assertEquals("3:00", VibraMediaDetailFormat.formatTrackDuration(180))
        assertEquals("0:09", VibraMediaDetailFormat.formatTrackDuration(9))
        assertEquals("1:04:12", VibraMediaDetailFormat.formatTrackDuration(3852))
        assertEquals("3:00", VibraMediaDetailFormat.formatTrackDurationMs(180_000L))
        assertNull(VibraMediaDetailFormat.formatTrackDurationMs(0L))
    }

    @Test
    fun deriveBackdropColor_preservesNoirDarknessAndFallsBackOnGrey() {
        assertEquals(VibraNoir.Back, VibraMediaDetailFormat.deriveBackdropColor(null))
        assertEquals(VibraNoir.Back, VibraMediaDetailFormat.deriveBackdropColor(0xFF808080.toInt()))

        val purpleTinted = VibraMediaDetailFormat.deriveBackdropColor(0xFF9C27B0.toInt(), tintStrength = 0.56f)
        assertNotEquals(VibraNoir.Back, purpleTinted)
        // Must remain deeply dark so white typography stays high-contrast
        val maxChannel = maxOf(purpleTinted.red, purpleTinted.green, purpleTinted.blue)
        assertTrue("Expected dark Noir tint, got maxChannel=$maxChannel", maxChannel < 0.28f)
        assertTrue("Expected purple hue dominance", purpleTinted.blue > purpleTinted.green && purpleTinted.red > purpleTinted.green)
    }
}
