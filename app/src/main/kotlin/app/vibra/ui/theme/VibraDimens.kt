/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.theme

import androidx.compose.ui.unit.dp

/**
 * Spacing and sizing tokens measured from the Figma frames (402 × 874 pt artboards,
 * which map 1:1 to dp on a typical 400–412 dp wide phone).
 */
object VibraDimens {
    /** Horizontal page gutter: every card starts at x = 20 (layout grid 20/362/20). */
    val Gutter = 20.dp

    /** Vertical gap between cards and sections. */
    val CardGap = 12.dp
    val SectionGap = 24.dp

    /** Homepage mobile vertical rhythm: 20 dp between independent sections, 5 dp inside coupled sections & grids. */
    val HomeSectionGap = 20.dp
    val HomeIntraSectionGap = 5.dp

    /** Gap between song rows inside legacy cards. */
    val RowGap = 10.dp

    /** Height of the song row inside grouped glass cards (Figma "Song"). */
    val RowHeight = 63.dp

    /** Artwork thumbnail in a 63 dp song row. */
    val RowThumbnail = 48.dp

    /** Floating glass dock height (slightly compact so the centre mini-player pill gets extra width). */
    val DockHeight = 60.dp

    /** Gap between dock pills. */
    val DockGap = 8.dp

    /** Space between the dock and the bottom navigation bar inset. */
    val DockBottomMargin = 16.dp

    /** Topbar floating glass button height (48 dp). */
    val TopBarButtonHeight = 48.dp

    /** Standard glass pill / icon button height (56 dp). */
    val PillButtonHeight = 56.dp

    /** Filter chip minimum height (44 dp stadium, aligned with Apple HIG 44 pt touch target). */
    val ChipHeight = 44.dp

    /** Settings row minimum height (56 dp). */
    val SettingsRowMinHeight = 56.dp

    /** Onboarding primary CTA height (70 dp). */
    val OnboardingCtaHeight = 70.dp

    /** Outer glass container radius (22 dp). */
    val GlassRadius = 22.dp
    val GlassRowRadius = 15.dp
    val GlassTileRadius = 11.dp

    /** Round icon buttons in action rows (56 dp). */
    val ActionButton = 56.dp

    /** Gap between paired Play and Shuffle buttons in hero action rows. */
    val PlayShuffleGap = 6.dp

    /** Large primary action height (56 dp in Noir redesign). */
    val PrimaryActionHeight = 56.dp

    /** Cookie play button of the full player (preserved). */
    val PlayerPlayButton = 96.dp

    /** Progress line thickness (preserved). */
    val ProgressTrack = 4.dp
}
