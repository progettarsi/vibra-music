/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Shape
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

/** Corner radii and expressive shapes used by the design. */
object VibraShapes {
    /** Home/profile cards ("Rectangle" bg, radius 32). */
    val Card: Shape @Composable get() = LocalVibraRadii.current.cardShape

    /** Nested artwork inside cards (cover cards 22–24). */
    val InnerArtwork: Shape @Composable get() = LocalVibraRadii.current.innerArtworkShape

    /** Song row container (radius 24). */
    val Row: Shape @Composable get() = LocalVibraRowShapes.current?.container ?: LocalVibraRadii.current.rowShapes.container

    /** Song row thumbnail: the row radius minus its 8 dp inset. */
    val RowThumbnail: Shape @Composable get() = LocalVibraRowShapes.current?.thumbnail ?: LocalVibraRadii.current.rowShapes.thumbnail

    /** Album hero cover. */
    val AlbumCover: Shape @Composable get() = LocalVibraRadii.current.albumCoverShape

    /** Bottom sheets / list containers ("Rectangle 18" with top corners 32). */
    val SheetTop: Shape @Composable get() = LocalVibraRadii.current.sheetShape

    /** Dock pills are full stadiums. */
    val Pill: Shape = CircleShape

    /** Centred dialogs (same radius as Material's AlertDialog, so both families match). */
    val Dialog: Shape @Composable get() = LocalVibraRadii.current.cardShape

    /** Anchored dropdown menus. */
    val Menu: Shape @Composable get() = LocalVibraRadii.current.menuShape

    /** Groups of rows inside a sheet (action menus, pickers). */
    val SheetGroup: Shape @Composable get() = LocalVibraRadii.current.cardShape

    // ── M3 Expressive shape set (Figma "Shape Set" instances) ──────────────────────
    // MaterialShapes.toShape() is composable (it caches the outline per composition).

    /** "For you" genre covers and favourites artwork. */
    val Cookie9: Shape @Composable get() = MaterialShapes.Cookie9Sided.toShape()

    /** Playlist hero cover (soft pentagon). */
    val Pentagon: Shape @Composable get() = MaterialShapes.Pentagon.toShape()

    /** Profile picture frame (flower). */
    val Flower: Shape @Composable get() = MaterialShapes.Flower.toShape()

    /** Playlist card artwork (soft burst). */
    val SoftBurst: Shape @Composable get() = MaterialShapes.SoftBurst.toShape()

    /** "For you" large cover blob. */
    val Sunny: Shape @Composable get() = MaterialShapes.Sunny.toShape()
}
