/*
 * Vibra (2026) — deterministic JVM unit tests for PlayerStyleSpec presets and fallback parsing.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.compose.ui.graphics.Color
import moe.rukamori.archivetune.constants.PlayerStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerStyleSpecTest {
    @Test
    fun `vibra preset keeps wavy bar, spinning cookie play button, and cookie miniplayer with icon morph`() {
        val spec = PlayerStyleSpec.fromPreset(PlayerStyle.VIBRA)
        assertEquals(PlayerStyleSpec.Vibra, spec)
        assertEquals("vibra", spec.id)
        assertEquals(PlayerSeekBarStyle.WAVY_VIBRA, spec.seekBarStyle)
        assertEquals(PlayerPlayButtonStyle.COOKIE_ACCENT, spec.playButtonStyle)
        assertEquals(MiniPlayerArtworkStyle.COOKIE_SPINNING, spec.miniPlayerArtworkStyle)
        assertTrue(spec.morphPlayPauseIcon)
        assertFalse(spec.isCircularMiniPlayer)
        assertFalse(spec.isClassicPlayButton)
        assertTrue(spec.usesPlaybackSpin)
    }

    @Test
    fun `classic preset enables Apple line, high-contrast circle play button, and static circular miniplayer`() {
        val spec = PlayerStyleSpec.fromPreset(PlayerStyle.CLASSIC)
        assertEquals(PlayerStyleSpec.Classic, spec)
        assertEquals("classic", spec.id)
        assertEquals(PlayerSeekBarStyle.APPLE_LINE, spec.seekBarStyle)
        assertEquals(PlayerPlayButtonStyle.CIRCLE_CONTRAST, spec.playButtonStyle)
        assertEquals(MiniPlayerArtworkStyle.CIRCLE_STATIC, spec.miniPlayerArtworkStyle)
        assertTrue(spec.morphPlayPauseIcon)
        assertTrue(spec.isCircularMiniPlayer)
        assertTrue(spec.isClassicPlayButton)
        assertFalse(spec.usesPlaybackSpin)
    }

    @Test
    fun `fromStoredName parses case-insensitively and falls back safely to Vibra`() {
        assertEquals(PlayerStyleSpec.Classic, PlayerStyleSpec.fromStoredName("CLASSIC"))
        assertEquals(PlayerStyleSpec.Classic, PlayerStyleSpec.fromStoredName("classic"))
        assertEquals(PlayerStyleSpec.Vibra, PlayerStyleSpec.fromStoredName("VIBRA"))
        assertEquals(PlayerStyleSpec.Vibra, PlayerStyleSpec.fromStoredName("vibra"))
        assertEquals(PlayerStyleSpec.Vibra, PlayerStyleSpec.fromStoredName(null))
        assertEquals(PlayerStyleSpec.Vibra, PlayerStyleSpec.fromStoredName(""))
        assertEquals(PlayerStyleSpec.Vibra, PlayerStyleSpec.fromStoredName("UNKNOWN_SKIN"))
    }

    @Test
    fun `fromStoredSelection resolves Mochy external skins and falls back safely when removed or hydrating`() {
        val mochySkin =
            PlayerStyleSpec(
                id = "mochy:pack:minimal",
                seekBarStyle = PlayerSeekBarStyle.SLIM_LINE,
                playButtonStyle = PlayerPlayButtonStyle.PLAIN_GLYPH,
                miniPlayerArtworkStyle = MiniPlayerArtworkStyle.CIRCLE_STATIC,
                morphPlayPauseIcon = true,
                transportButtonStyle = PlayerTransportButtonStyle.PLAIN_GLYPH,
                fixedAccentColorArgb = 0xFF1DB954L,
                displayName = "Minimal",
                subtitle = "Mochy · Line · Minimal",
                sourceModuleId = "pack",
            )

        assertEquals("VIBRA", PlayerStyleSpec.Vibra.storageKey)
        assertEquals("CLASSIC", PlayerStyleSpec.Classic.storageKey)
        assertEquals("mochy:pack:minimal", mochySkin.storageKey)
        assertTrue(mochySkin.isExternalSkin)
        assertFalse(mochySkin.usesPlaybackSpin)
        assertFalse(mochySkin.usesCookiePlayButton)

        assertEquals(mochySkin, PlayerStyleSpec.fromStoredSelection("mochy:pack:minimal", listOf(mochySkin)))
        assertEquals(PlayerStyleSpec.Vibra, PlayerStyleSpec.fromStoredSelection("mochy:pack:minimal", emptyList()))
        assertEquals(PlayerStyleSpec.Classic, PlayerStyleSpec.fromStoredSelection("CLASSIC", listOf(mochySkin)))
    }

    @Test
    fun `resolveHighContrastOnColor and resolvePlainGlyphAccentTint guarantee WCAG AA across full gamut`() {
        val fills =
            listOf(
                Color.Black,
                Color.White,
                Color(0xFF787878),
                Color(0xFF7B7B7B),
                Color(0xFFFF5500),
                Color(0xFF1E88E5),
                Color(0xFFFFEA00),
                Color(0xFF1A237E),
                Color(0xFF1DB954),
            )
        for (fill in fills) {
            val onColor = resolveHighContrastOnColor(fill)
            val ratio = wcagContrastRatio(onColor, fill)
            assertTrue("Expected >= 4.5:1 on $fill, got $ratio (on=$onColor)", ratio >= 4.5f)
        }

        val backdrops = listOf(Color(0xFF0A0A0D), Color(0xFF787878), Color(0xFFF4F4F6))
        for (bg in backdrops) {
            for (accent in fills) {
                val glyph = resolvePlainGlyphAccentTint(accent, bg)
                val ratio = wcagContrastRatio(glyph, bg)
                assertTrue("Expected plain glyph >= 4.5:1 for accent=$accent over bg=$bg, got $ratio", ratio >= 4.5f)
            }
        }
    }
}
