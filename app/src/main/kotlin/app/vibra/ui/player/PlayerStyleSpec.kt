/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.res.stringResource
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.PlayerStyle

/** Progress bar rendering family for the full player and lyrics controls. */
enum class PlayerSeekBarStyle {
    /** Expressive M3 wavy progress track with vertical bar thumb and gap. */
    WAVY_VIBRA,

    /** Continuous Apple Music style capsule track that thickens smoothly on scrub. */
    APPLE_LINE,

    /** Minimal slim 4 dp line with a circular thumb dot (declarative Mochy `"line"`/`"slider"`). */
    SLIM_LINE,
}

/** Central Play/Pause button treatment in the full player transport deck. */
enum class PlayerPlayButtonStyle {
    /** Expressive accent Circle <-> spinning 12-sided Cookie morph. */
    COOKIE_ACCENT,

    /** Static hardware Circle with crisp high-contrast white fill and dark glyph. */
    CIRCLE_CONTRAST,

    /** Static hardware Circle filled with the cover or fixed skin accent color. */
    CIRCLE_ACCENT,

    /** Containerless large Play/Pause morph glyph directly over the backdrop. */
    PLAIN_GLYPH,
}

/** Flanking transport controls treatment (`Add`, `Prev`, `Next`, `Like`). */
enum class PlayerTransportButtonStyle {
    /** Unified Noir frosted glass circles (`PlayerCircleButton`). */
    GLASS_CIRCLE,

    /** Minimalist containerless glyphs (`VibraGlyphButton`) for plain Mochy skins. */
    PLAIN_GLYPH,
}

/** Mini-player artwork/play button silhouette in the universal Dock. */
enum class MiniPlayerArtworkStyle {
    /** Rotating 12-sided Cookie silhouette with cookie flight clip. */
    COOKIE_SPINNING,

    /** Static circular cover silhouette with hardware circular flight clip. */
    CIRCLE_STATIC,
}

/**
 * Immutable rendering contract describing the active player visual style.
 *
 * Built-in presets ([Vibra], [Classic]) and declarative Mochy player skins (`UiExtensionSlot`)
 * project onto this exact immutable contract so the 120 Hz native Compose player stays decoupled
 * from external module formats.
 */
@Immutable
data class PlayerStyleSpec(
    val id: String,
    val seekBarStyle: PlayerSeekBarStyle,
    val playButtonStyle: PlayerPlayButtonStyle,
    val miniPlayerArtworkStyle: MiniPlayerArtworkStyle,
    val morphPlayPauseIcon: Boolean = true,
    val transportButtonStyle: PlayerTransportButtonStyle = PlayerTransportButtonStyle.GLASS_CIRCLE,
    val fixedAccentColorArgb: Long? = null,
    val displayName: String = "",
    val subtitle: String = "",
    val sourceModuleId: String? = null,
    val hasDslLayout: Boolean = false,
) {
    val isCircularMiniPlayer: Boolean
        get() = miniPlayerArtworkStyle == MiniPlayerArtworkStyle.CIRCLE_STATIC

    val isClassicPlayButton: Boolean
        get() = playButtonStyle == PlayerPlayButtonStyle.CIRCLE_CONTRAST

    val usesCookiePlayButton: Boolean
        get() = playButtonStyle == PlayerPlayButtonStyle.COOKIE_ACCENT

    val isExternalSkin: Boolean
        get() = sourceModuleId != null

    /** Canonical value written to `PlayerStyleKey` in DataStore. */
    val storageKey: String
        get() =
            when {
                sourceModuleId != null -> id
                id.equals(Classic.id, ignoreCase = true) -> PlayerStyle.CLASSIC.name
                id.equals(Vibra.id, ignoreCase = true) -> PlayerStyle.VIBRA.name
                else -> id
            }

    /** True when any shell-hosted player/dock surface consumes the shared 120 Hz [PlaybackSpin]. */
    val usesPlaybackSpin: Boolean
        get() =
            miniPlayerArtworkStyle == MiniPlayerArtworkStyle.COOKIE_SPINNING ||
                playButtonStyle == PlayerPlayButtonStyle.COOKIE_ACCENT ||
                seekBarStyle == PlayerSeekBarStyle.WAVY_VIBRA

    companion object {
        const val MOCHY_PREFIX = "mochy:"

        val Vibra =
            PlayerStyleSpec(
                id = "vibra",
                seekBarStyle = PlayerSeekBarStyle.WAVY_VIBRA,
                playButtonStyle = PlayerPlayButtonStyle.COOKIE_ACCENT,
                miniPlayerArtworkStyle = MiniPlayerArtworkStyle.COOKIE_SPINNING,
                morphPlayPauseIcon = true,
                transportButtonStyle = PlayerTransportButtonStyle.GLASS_CIRCLE,
            )

        val Classic =
            PlayerStyleSpec(
                id = "classic",
                seekBarStyle = PlayerSeekBarStyle.APPLE_LINE,
                playButtonStyle = PlayerPlayButtonStyle.CIRCLE_CONTRAST,
                miniPlayerArtworkStyle = MiniPlayerArtworkStyle.CIRCLE_STATIC,
                morphPlayPauseIcon = true,
                transportButtonStyle = PlayerTransportButtonStyle.GLASS_CIRCLE,
            )

        fun fromPreset(style: PlayerStyle): PlayerStyleSpec =
            when (style) {
                PlayerStyle.VIBRA -> Vibra
                PlayerStyle.CLASSIC -> Classic
            }

        fun fromStoredName(raw: String?): PlayerStyleSpec {
            val preset = PlayerStyle.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PlayerStyle.VIBRA
            return fromPreset(preset)
        }

        /**
         * Resolves a stored `PlayerStyleKey` value against built-in presets and active external skins.
         * Never mutates preferences; falls back in-memory to [Vibra] while skins hydrate asynchronously
         * or if the source module was disabled/removed.
         */
        fun fromStoredSelection(
            raw: String?,
            externalSkins: List<PlayerStyleSpec>,
        ): PlayerStyleSpec {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return Vibra
            if (trimmed.equals(PlayerStyle.VIBRA.name, ignoreCase = true) || trimmed.equals(Vibra.id, ignoreCase = true)) {
                return Vibra
            }
            if (trimmed.equals(PlayerStyle.CLASSIC.name, ignoreCase = true) || trimmed.equals(Classic.id, ignoreCase = true)) {
                return Classic
            }
            return externalSkins.firstOrNull { it.id == trimmed || it.storageKey == trimmed } ?: Vibra
        }
    }
}

/** Immutable wrapper so Compose pickers remain skippable without extra collection dependencies. */
@Immutable
data class PlayerSkinList(
    val items: List<PlayerStyleSpec> = emptyList(),
)

/** Formats a localized summary subtitle (`<author|Mochy> · <bar> · <controls>`) at render time. */
@Composable
fun PlayerStyleSpec.localizedSubtitle(): String {
    val barTag =
        when (seekBarStyle) {
            PlayerSeekBarStyle.WAVY_VIBRA -> stringResource(R.string.vibra_player_skin_tag_wave)
            PlayerSeekBarStyle.APPLE_LINE -> stringResource(R.string.vibra_player_skin_tag_capsule)
            PlayerSeekBarStyle.SLIM_LINE -> stringResource(R.string.vibra_player_skin_tag_line)
        }
    val ctrlTag =
        when {
            transportButtonStyle == PlayerTransportButtonStyle.PLAIN_GLYPH ||
                playButtonStyle == PlayerPlayButtonStyle.PLAIN_GLYPH ->
                stringResource(R.string.vibra_player_skin_tag_minimal)
            playButtonStyle == PlayerPlayButtonStyle.COOKIE_ACCENT ->
                stringResource(R.string.vibra_player_skin_tag_cookie)
            else -> stringResource(R.string.vibra_player_skin_tag_circle)
        }
    val lead = subtitle.trim().substringBefore(" · ").ifBlank { "Mochy" }
    return "$lead · $barTag · $ctrlTag"
}

/**
 * Provides the active [PlayerStyleSpec] to the Dock, Full Player, and Lyrics controls.
 * Uses [compositionLocalOf] so switching presets in Settings recomposes only readers
 * without invalidating the entire shell `NavHost`.
 */
val LocalPlayerStyleSpec = compositionLocalOf { PlayerStyleSpec.Vibra }
