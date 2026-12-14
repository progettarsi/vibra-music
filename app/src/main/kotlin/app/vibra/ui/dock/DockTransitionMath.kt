/*
 * Vibra (2026) — pure layout & animation math for the universal floating Dock.
 * Kept Android-free so every geometry invariant and transition curve is covered by JVM unit tests.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.dock

import kotlin.math.roundToInt

/**
 * Single-pass pixel geometry for the 3 Dock pills (`leading`, `miniPlayer`, `search`).
 * Hidden pills are always measured at `pillSizePx` and shifted off-axis so icons never squish.
 */
internal data class DockPillsLayout(
    val leadingX: Int,
    val leadingWidth: Int,
    val leadingAlpha: Float,
    val miniX: Int,
    val miniWidth: Int,
    val searchX: Int,
    val searchWidth: Int,
    val searchAlpha: Float,
)

/**
 * Synchronized cross-scale, rotation, and opacity pose for the Leading Dock pill's
 * Avatar/Settings ↔ `X` close-search morph (`searchProgress: 0f → 1f`).
 */
internal data class DockLeadingMorphPose(
    val browseAlpha: Float,
    val browseScale: Float,
    val browseRotationDeg: Float,
    val closeAlpha: Float,
    val closeScale: Float,
    val closeRotationDeg: Float,
)

/**
 * Lateral slide-out + subtle scale & fade for Profile and Search pills as the Player expands.
 */
internal data class DockSideExitPose(
    val translationXPx: Float,
    val scale: Float,
    val alpha: Float,
)

/**
 * Pure 120 Hz choreography math for Dock ↔ Search, Dock ↔ Player, and `MiniPlayerProgressBar`.
 */
internal object DockTransitionMath {
    private fun smootherstep(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * t * (t * (t * 6f - 15f) + 10f)
    }

    /**
     * Computes exact integer horizontal positions and widths for all 3 Dock pills in one pass
     * without `LookaheadScope`. Guarantees zero overlap, exact [gapPx] spacing, and minimum
     * `pillSizePx` width on every pill across Browse, Search, Confirm/Undo, and Scrub/MiniPlayerOnly.
     */
    fun computeLayout(
        totalWidthPx: Int,
        pillSizePx: Int,
        gapPx: Int,
        searchProgress: Float,
        confirmProgress: Float,
        sideHiddenProgress: Float,
    ): DockPillsLayout {
        val pill = pillSizePx.coerceAtLeast(1)
        val gap = gapPx.coerceAtLeast(0)
        val total = totalWidthPx.coerceAtLeast(pill)
        val sp = searchProgress.coerceIn(0f, 1f)
        val hp = sideHiddenProgress.coerceIn(0f, 1f) * (1f - sp)
        val cp = confirmProgress.coerceIn(0f, 1f) * (1f - sp) * (1f - hp)
        val expandRight = maxOf(cp, hp)

        val pillF = pill.toFloat()
        val gapF = gap.toFloat()
        val totalF = total.toFloat()
        val strideF = pillF + gapF

        val leadingX = (-strideF * hp).roundToInt()
        val leadingAlpha = (1f - smootherstep((hp / 0.70f).coerceIn(0f, 1f))).coerceIn(0f, 1f)

        val browseMiniRight = (totalF - strideF).coerceAtLeast(strideF + pillF)
        val searchMiniRight = (strideF + pillF).coerceAtMost(totalF)
        val browseToSearchRight = browseMiniRight + (searchMiniRight - browseMiniRight) * sp

        val miniLeftF = strideF * (1f - hp)
        val miniRightF = browseToSearchRight + (totalF - browseToSearchRight) * expandRight
        val miniX = miniLeftF.roundToInt()
        val miniWidth = (miniRightF - miniLeftF).roundToInt().coerceIn(pill, total)

        val searchX = miniX + miniWidth + gap
        val searchWidth =
            if (expandRight <= 0.0001f) {
                (total - searchX).coerceAtLeast(pill)
            } else {
                val baseW = (totalF - (browseToSearchRight + gapF)).coerceAtLeast(pillF)
                (baseW + (pillF - baseW) * expandRight).roundToInt().coerceAtLeast(pill)
            }
        val searchAlpha = (1f - smootherstep((expandRight / 0.70f).coerceIn(0f, 1f))).coerceIn(0f, 1f)

        return DockPillsLayout(
            leadingX = leadingX,
            leadingWidth = pill,
            leadingAlpha = leadingAlpha,
            miniX = miniX,
            miniWidth = miniWidth,
            searchX = searchX,
            searchWidth = searchWidth,
            searchAlpha = searchAlpha,
        )
    }

    /** Opacity of the Leading pill when sliding out during Scrub / `miniPlayerOnly`. */
    fun leadingLayoutAlpha(
        sideHiddenProgress: Float,
        searchProgress: Float,
    ): Float {
        val sp = searchProgress.coerceIn(0f, 1f)
        val hp = sideHiddenProgress.coerceIn(0f, 1f) * (1f - sp)
        return (1f - smootherstep((hp / 0.70f).coerceIn(0f, 1f))).coerceIn(0f, 1f)
    }

    /** Opacity of the Search pill when sliding out during Undo confirmation or Scrub / `miniPlayerOnly`. */
    fun searchLayoutAlpha(
        confirmProgress: Float,
        sideHiddenProgress: Float,
        searchProgress: Float,
    ): Float {
        val sp = searchProgress.coerceIn(0f, 1f)
        val hp = sideHiddenProgress.coerceIn(0f, 1f) * (1f - sp)
        val cp = confirmProgress.coerceIn(0f, 1f) * (1f - sp) * (1f - hp)
        val expandRight = maxOf(cp, hp)
        return (1f - smootherstep((expandRight / 0.70f).coerceIn(0f, 1f))).coerceIn(0f, 1f)
    }

    /**
     * Fades Miniplayer title, artist, and progress bar completely within the first 35% of Search
     * retraction (`searchProgress: 0f → 0.35f`) so text never squishes into the 60 dp Play circle.
     */
    fun miniPlayerDetailsAlpha(searchProgress: Float): Float =
        1f - smootherstep((searchProgress / 0.35f).coerceIn(0f, 1f))

    /**
     * Crossfades the Search `BasicTextField` & placeholder only once the pill exceeds its minimum
     * comfortable width (`searchProgress: 0.42f → 0.92f`), preventing squeezed or wrapped text.
     */
    fun searchFieldRevealAlpha(searchProgress: Float): Float =
        smootherstep(((searchProgress - 0.42f) / 0.50f).coerceIn(0f, 1f))

    /**
     * Continuous Avatar/Settings ↔ `X` morph inside the Leading Dock pill.
     * Keeps photo avatars unrotated (`rotateBrowseIcon = false`) while rotating Settings/icon and `X` (`-45° → 0°`).
     */
    fun leadingMorphPose(
        searchProgress: Float,
        rotateBrowseIcon: Boolean,
    ): DockLeadingMorphPose {
        val sp = searchProgress.coerceIn(0f, 1f)
        val browseOut = smootherstep((sp / 0.50f).coerceIn(0f, 1f))
        val browseTransform = smootherstep((sp / 0.60f).coerceIn(0f, 1f))
        val closeIn = smootherstep(((sp - 0.30f) / 0.70f).coerceIn(0f, 1f))
        return DockLeadingMorphPose(
            browseAlpha = 1f - browseOut,
            browseScale = 1f - 0.28f * browseTransform,
            browseRotationDeg = if (rotateBrowseIcon) 20f * browseTransform else 0f,
            closeAlpha = closeIn,
            closeScale = 0.55f + 0.45f * closeIn,
            closeRotationDeg = -45f * (1f - closeIn),
        )
    }

    /**
     * Lateral outward glide + subtle scale & fade for Profile (left) and Search (right) pills
     * while the Player expands (`playerProgress: 0f → 0.48f`), reversing smoothly on close.
     */
    fun dockSideExitPose(
        playerProgress: Float,
        slideDistancePx: Float,
        isLeading: Boolean,
    ): DockSideExitPose {
        val t = smootherstep((playerProgress / 0.48f).coerceIn(0f, 1f))
        val sign = if (isLeading) -1f else 1f
        return DockSideExitPose(
            translationXPx = sign * slideDistancePx.coerceAtLeast(0f) * t,
            scale = 1f - 0.12f * t,
            alpha = (1f - t * 1.15f).coerceIn(0f, 1f),
        )
    }

    /**
     * Opacity of the Miniplayer glass pill shell underneath the Player container:
     * stays `1f` for `p <= 0.08f` (seamless cross-blend target at landing), then fades smoothly
     * across `[0.08f, 0.16f]` well before `dockChromeBlurEnabled` turns off at `0.52f`.
     */
    fun dockMiniPlayerShellAlpha(playerProgress: Float): Float {
        val p = playerProgress.coerceIn(0f, 1f)
        if (p <= 0.08f) return 1f
        if (p >= 0.16f) return 0f
        return 1f - smootherstep(((p - 0.08f) / 0.08f).coerceIn(0f, 1f))
    }

    /** Smooth landing fade for `MiniPlayerProgressBar` across `playerProgress ∈ [0f, 0.08f]`. */
    fun miniPlayerProgressLandingAlpha(playerProgress: Float): Float =
        1f - smootherstep((playerProgress / 0.08f).coerceIn(0f, 1f))

    /**
     * Maps playback [fraction] to visual pixel width starting past the left circular chord
     * (`~22%` of pill height, capped at `12%` of width) so a slim `4.5 dp` bar is already clearly
     * visible at `2%` playback instead of being clipped away by the 30 dp circular endcap.
     */
    fun miniPlayerProgressWidthPx(
        fraction: Float,
        pillWidthPx: Float,
        pillHeightPx: Float,
    ): Float {
        val f = fraction.coerceIn(0f, 1f)
        if (f <= 0f || pillWidthPx <= 0f) return 0f
        val chordInset = (pillHeightPx.coerceAtLeast(0f) * 0.22f).coerceAtMost(pillWidthPx * 0.12f)
        return (chordInset + (pillWidthPx - chordInset) * f).coerceIn(0f, pillWidthPx)
    }

    /** Soft edge fade-in at track start (`0% → 1.5%`). */
    fun miniPlayerProgressEdgeAlpha(fraction: Float): Float = (fraction / 0.015f).coerceIn(0f, 1f)
}
