/*
 * Vibra (2026) — Unified semantic shape system (VibraShapes / LocalVibraShapes).
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Unified `@Immutable` shape token scheme provided through [LocalVibraShapes] and
 * [VibraTheme.shapes], calibrated to [LocalVibraRadii] (`RoundingMode.AUTOMATIC` / `CLASSIC`).
 *
 * Hybrid 1B rendering strategy (`AGENTS.md` §3):
 * - **Fixed / hero / modal surfaces ([SmoothCornerShape], 60% Apple/Figma G2 smoothing, cached `Outline`)**:
 *   Player & detail hero covers ([albumCover]), bottom sheets ([sheetTop]), centered dialogs ([dialog]),
 *   anchored menus ([menu]), dialog fields ([field]), and [extraLarge] hero modals.
 * - **ALL scrolling cards, rows, tiles, and thumbnails ([RoundedCornerShape], `Outline.Rounded` -> GPU `CircularRRectOp`)**:
 *   Home banners, Bento cards, Settings groups, Stats cards, Mood cards, album/playlist grid cards,
 *   rows, thumbnails, compact tiles, and micro-badges ([large], [medium], [small], [extraSmall],
 *   [card], [innerArtwork], [row], [rowThumbnail], [glassRow], [glassTile], [homeSmallCard]).
 * - **[CircleShape] & M3 Expressive organic polygons** preserved untouched for pills, dock,
 *   artist avatars, and emotional highlights ([pill], `VibraShapes.Cookie9`, etc.).
 */
@Immutable
data class VibraShapeScheme(
    /** Modals, dialogs, primary hero surfaces (28 dp Classic, scaled with display). */
    val extraLarge: CornerBasedShape,
    /** Modal bottom sheets & contextual sheets (`topStart`/`topEnd` smooth, bottom square). */
    val sheetTop: CornerBasedShape,
    /** Home banners, Settings group containers, Bento main, Stats KPI/Rhythm, Mood & glass cards (22 dp Classic). */
    val large: CornerBasedShape,
    /** Album/playlist grid cards, secondary Bento, Profile pinned tiles (16 dp Classic). */
    val medium: CornerBasedShape,
    /** Native fast-path: 44–48 dp track row thumbnails & high-frequency list thumbs (11 dp Classic). */
    val small: CornerBasedShape,
    /** Native fast-path: micro-badges, compact tags, inline indicators & bars (8 dp Classic). */
    val extraSmall: CornerBasedShape,
    /** Capsule buttons, segmented controls, search bar, floating dock, artist avatars. */
    val pill: Shape = CircleShape,
    // ── Adaptive domain roles (pre-allocated once per VibraRadii resolution) ─────
    val card: CornerBasedShape,
    val innerArtwork: CornerBasedShape,
    val albumCover: CornerBasedShape,
    val dialog: CornerBasedShape,
    val menu: CornerBasedShape,
    val field: CornerBasedShape,
    val row: CornerBasedShape,
    val rowThumbnail: CornerBasedShape,
    val glassRow: CornerBasedShape,
    val glassTile: CornerBasedShape,
    val homeSmallCard: CornerBasedShape,
)

/** CompositionLocal supplying the active [VibraShapeScheme] resolved from [LocalVibraRadii]. */
val LocalVibraShapes = staticCompositionLocalOf { VibraRadii().toShapeScheme() }

/**
 * Single source of truth for Vibra corner geometries and M3 Expressive organic shapes.
 *
 * Semantic scale (Hybrid 1B — recommended for all new & migrated UI):
 * - [ExtraLarge] — smooth G2 `28 dp` (dialogs, modals, primary hero surfaces)
 * - [SheetTop]   — smooth G2 top-only `32 dp` (`ModalBottomSheet` & contextual sheets)
 * - [Large]      — hardware `22 dp` (scrolling Home banners, Settings groups, Bento, Stats KPI, Mood cards)
 * - [Medium]     — hardware `16 dp` (scrolling grid album/playlist cards, secondary Bento, Profile pinned tiles)
 * - [Small]      — hardware `11 dp` (44–48 dp track row thumbnails & high-frequency list items)
 * - [ExtraSmall] — hardware `8 dp`  (micro-badges, compact tags, internal bars)
 * - [Pill]       — [CircleShape]  (capsules, dock, search bar, artist avatars)
 */
object VibraShapes {
    // ── Unified semantic scale ────────────────────────────────────────────────────

    /** Modals, dialogs, primary hero surfaces (smooth G2, 28 dp Classic). */
    val ExtraLarge: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.extraLarge

    /** Bottom sheets / contextual sheets with smooth top corners only. */
    val SheetTop: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.sheetTop

    /** Scrolling Home banners, Settings containers, Bento, Stats KPI/Rhythm, Mood & glass cards (hardware `Outline.Rounded`, 22 dp Classic). */
    val Large: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.large

    /** Scrolling album/playlist grid cards, secondary Bento, Profile pinned tiles (hardware `Outline.Rounded`, 16 dp Classic). */
    val Medium: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.medium

    /** High-frequency 44–48 dp track row thumbnails in scrollable lists (native hardware `Outline.Rounded`, 11 dp Classic). */
    val Small: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.small

    /** Micro-badges, compact tags, internal bars (native hardware `Outline.Rounded`, 8 dp Classic). */
    val ExtraSmall: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.extraSmall

    /** Dock pills, capsule buttons, segmented controls, search bar, artist avatars. */
    val Pill: Shape = CircleShape

    // ── Domain-specific semantic aliases (adaptive via LocalVibraShapes) ──────────

    /** Scrolling block cards ("Rectangle" bg, hardware `Outline.Rounded`, 32 dp Classic). */
    val Card: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.card

    /** Nested artwork inside scrolling cards (concentric hardware `Outline.Rounded`, 24 dp Classic). */
    val InnerArtwork: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.innerArtwork

    /** Song row container (hardware `Outline.Rounded`, 24 dp Classic, or contextual [LocalVibraRowShapes]). */
    val Row: Shape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraRowShapes.current?.container ?: LocalVibraShapes.current.row

    /** Song row thumbnail: concentric with row inset (native hardware `Outline.Rounded`). */
    val RowThumbnail: Shape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraRowShapes.current?.thumbnail ?: LocalVibraShapes.current.rowThumbnail

    /** Album / Player hero cover (smooth 28 dp Classic). */
    val AlbumCover: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.albumCover

    /** Centred dialogs (smooth G2 matching modal hierarchy). */
    val Dialog: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.dialog

    /** Anchored dropdown menus (smooth 24 dp Classic). */
    val Menu: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.menu

    /** Groups of rows inside a fixed sheet/modal (action menus, pickers — smooth G2). */
    val SheetGroup: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.dialog

    /** Glass row highlight inside a [Large] card (hardware `Outline.Rounded`, 15 dp Classic). */
    val GlassRow: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.glassRow

    /** Compact glass tile inside grids (native hardware 11 dp Classic). */
    val GlassTile: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.glassTile

    /** Compact 3-column Home tile (native hardware 12 dp Classic). */
    val HomeSmallCard: CornerBasedShape
        @Composable
        @ReadOnlyComposable
        get() = LocalVibraShapes.current.homeSmallCard

    // ── M3 Expressive organic shape set (Figma "Shape Set" instances) ─────────────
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

    // ── Optical concentricity & hybrid helpers ────────────────────────────────────

    /**
     * Hybrid 1B hardware-analytic rounded shape factory (`Outline.Rounded` -> GPU `CircularRRectOp`)
     * for scrolling cards, covers, grid tiles, and rows (zero CPU `SWPathRenderer` uploads).
     * Fixed/hero surfaces requiring G2 squircles use [AlbumCover], [SheetTop], [Menu], [Dialog],
     * [ExtraLarge], [concentricSmooth], or [SmoothCornerShape] directly.
     */
    fun adaptive(
        radius: Dp,
        @Suppress("UNUSED_PARAMETER")
        cornerSmoothing: Float = SmoothCornerGeometry.DefaultSmoothing,
    ): CornerBasedShape = RoundedCornerShape(radius)

    /** Creates a concentric [SmoothCornerShape] nested [padding] inside a container of [outer] radius. */
    fun concentricSmooth(
        outer: Dp,
        padding: Dp,
        min: Dp = 8.dp,
        cornerSmoothing: Float = SmoothCornerGeometry.DefaultSmoothing,
    ): SmoothCornerShape = SmoothCornerShape(concentricRadius(outer, padding, min), cornerSmoothing)

    /** Creates a concentric native [RoundedCornerShape] for high-frequency nested list elements. */
    fun concentricNative(
        outer: Dp,
        padding: Dp,
        min: Dp = 6.dp,
    ): RoundedCornerShape = RoundedCornerShape(concentricRadius(outer, padding, min))
}
