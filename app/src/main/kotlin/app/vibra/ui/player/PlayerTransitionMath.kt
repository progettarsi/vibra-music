/*
 * Vibra (2026) — pure motion & compositing math for Player open/close transitions.
 * Kept Android-free so every curve and geometry invariant is covered by deterministic JVM tests.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import app.vibra.ui.theme.WindowCornerPixels

/**
 * Pure layer-phase transform for Player foreground chrome during open/close (`progress: 0..1`).
 * Read exclusively inside `Modifier.graphicsLayer {}` (0 recompositions per frame at 120 Hz).
 */
internal data class PlayerChromePose(
    val alpha: Float,
    val translationYPx: Float,
    val scale: Float,
)

/**
 * Single source of truth for Player ↔ Miniplayer transition curves:
 * - Screen corner fallback & `ArtworkFlightScene` starting corner rounding (0 sharp 90° edges, 0 snap at p = 0.5)
 * - Continuous Oklab surface color blend & final handoff alpha (zero color snap at p = 0)
 * - Anti-collision vertical tracking & scaling for TopBar, LyricsPreview, Controls, and BottomRow
 */
internal object PlayerTransitionMath {
    /** Fallback physical screen corner radius (dp) on API < 31 or displays without reported corners. */
    const val FALLBACK_SCREEN_CORNER_DP: Float = 34f

    /** Safe normalized CornerRounding fallback for `ArtworkFlightScene` starting rectangle. */
    const val DEFAULT_FLIGHT_START_CORNER_ROUNDING: Float = 0.07f

    /** Normalized tail progress where `FlightClip` hands off from hardware `Outline.Rounded` into MD3 Cookie morph. */
    const val FLIGHT_POLYGON_MORPH_START: Float = 0.42f

    /** Deep squircle corner ratio bridging `Outline.Rounded` to `RoundedPolygon.rectangle` without curvature snap. */
    const val FLIGHT_SQUIRCLE_CORNER_RATIO: Float = 0.34f

    /**
     * Resolves effective display corner radii for the shrinking/expanding Player container.
     * Preserves real hardware display corners (`> 0f`) from `LocalWindowCorners`, substituting
     * [fallbackRadiusPx] on API < 31 or square/emulator displays so shrinking never starts at 90°.
     */
    fun resolvePlayerScreenCorners(
        raw: WindowCornerPixels,
        fallbackRadiusPx: Float,
    ): WindowCornerPixels {
        val fallback = fallbackRadiusPx.coerceAtLeast(0f)
        return WindowCornerPixels(
            topLeft = if (raw.topLeft > 0f) raw.topLeft else fallback,
            topRight = if (raw.topRight > 0f) raw.topRight else fallback,
            bottomRight = if (raw.bottomRight > 0f) raw.bottomRight else fallback,
            bottomLeft = if (raw.bottomLeft > 0f) raw.bottomLeft else fallback,
        )
    }

    /**
     * Computes all 4 corner radii of the closing/opening unified Player container at [progress]
     * (`1f` = full screen, `0f` = Miniplayer pill), clamped symmetrically to `min(w, h) / 2` so
     * top and bottom corners interpolate monotonically with zero sharp/square vertices.
     */
    fun containerCornerRadiiPx(
        screenCorners: WindowCornerPixels,
        pillCornerPx: Float,
        containerWidthPx: Float,
        containerHeightPx: Float,
        progress: Float,
    ): WindowCornerPixels {
        val p = progress.coerceIn(0f, 1f)
        val limit = (minOf(containerWidthPx, containerHeightPx).coerceAtLeast(0f) * 0.5f)
        val from = pillCornerPx.coerceAtLeast(0f)
        fun interp(target: Float): Float = (from + (target.coerceAtLeast(0f) - from) * p).coerceIn(0f, limit)
        return WindowCornerPixels(
            topLeft = interp(screenCorners.topLeft),
            topRight = interp(screenCorners.topRight),
            bottomRight = interp(screenCorners.bottomRight),
            bottomLeft = interp(screenCorners.bottomLeft),
        )
    }

    /**
     * MD3 Cookie polygon morph progression (`0f` during the rectangular early fold `tail <= 0.42`,
     * `0f -> 1f` smoothly as the shape settles into the compact square Cookie).
     */
    fun flightPolygonFraction(tail: Float): Float {
        val t = tail.coerceIn(0f, 1f)
        if (t <= FLIGHT_POLYGON_MORPH_START) return 0f
        return smootherstep(((t - FLIGHT_POLYGON_MORPH_START) / (1f - FLIGHT_POLYGON_MORPH_START)).coerceIn(0f, 1f))
    }

    /**
     * Rotation angle applied to `FlightClip`: strictly `0f` while the clip is still rectangular
     * (`tail <= 0.42`) so corners never swing outside the `[0..width]` artwork canvas and clip flat.
     */
    fun effectiveFlightAngle(
        rawAngle: Float,
        tail: Float,
    ): Float = rawAngle * flightPolygonFraction(tail)

    /**
     * Continuous `(rx, ry)` corner radii in source-space pixels for the `Outline.Rounded` phase of
     * `FlightClip` (`0 < tail <= FLIGHT_POLYGON_MORPH_START`), matching all 4 corners from the
     * closing container radius into the squircle (`FLIGHT_SQUIRCLE_CORNER_RATIO`) for a 0 px handoff.
     */
    fun flightRoundedCornerRadiiPx(
        tail: Float,
        boundsWidth: Float,
        boundsHeight: Float,
        startCornerPx: Float,
    ): Pair<Float, Float> {
        val safeW = boundsWidth.coerceAtLeast(1f)
        val safeH = boundsHeight.coerceAtLeast(1f)
        val minDim = minOf(safeW, safeH)
        val minTarget = minDim * FLIGHT_SQUIRCLE_CORNER_RATIO
        val base = startCornerPx.coerceIn(0f, minTarget)
        val foldT = smootherstep((tail.coerceIn(0f, 1f) / FLIGHT_POLYGON_MORPH_START).coerceIn(0f, 1f))
        val circular = base + (minTarget - base) * foldT
        val handoffT = smootherstep(((tail.coerceIn(0f, 1f) - 0.22f) / (FLIGHT_POLYGON_MORPH_START - 0.22f)).coerceIn(0f, 1f))
        val rx = (circular + (safeW * FLIGHT_SQUIRCLE_CORNER_RATIO - circular) * handoffT).coerceIn(0f, safeW * 0.49f)
        val ry = (circular + (safeH * FLIGHT_SQUIRCLE_CORNER_RATIO - circular) * handoffT).coerceIn(0f, safeH * 0.49f)
        return rx to ry
    }

    /**
     * Isotropic circular corner radii `(r, r)` in source-space pixels for Classic player flight
     * across `tail ∈ [0, 1]`. Keeps true circular arcs on every frame (no vertical ellipse stretch
     * while `bounds` is still portrait) and lands at `tail = 1f` on exact `CircleShape` (`minDim / 2`).
     */
    fun flightCircularCornerRadiiPx(
        tail: Float,
        boundsWidth: Float,
        boundsHeight: Float,
        startCornerPx: Float,
    ): Pair<Float, Float> {
        val minDim = minOf(boundsWidth.coerceAtLeast(1f), boundsHeight.coerceAtLeast(1f))
        val targetRadius = minDim * 0.5f
        val base = startCornerPx.coerceIn(0f, targetRadius)
        val t = smootherstep(tail.coerceIn(0f, 1f))
        val radius = (base + (targetRadius - base) * t).coerceIn(0f, targetRadius)
        return radius to radius
    }

    /**
     * Full-bleed closing backdrop opacity inside the unified `PlayerContainerShape` while
     * `ArtworkFlightScene` detaches leftward into the Miniplayer cookie (`p < 0.55f`), preventing
     * any right-side vertical cutoff band while smoothly dissolving into the Miniplayer surface.
     */
    fun closingFullBleedBackdropAlpha(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        if (p <= 0.08f) return 0f
        if (p >= 0.50f) return 1f
        return smootherstep(((p - 0.08f) / 0.42f).coerceIn(0f, 1f))
    }

    /**
     * Computes normalized `CornerRounding` for `ArtworkFlightScene`'s starting unit rectangle.
     * Divides by the **longer** container side at `p = 0.5` (`containerMaxSideAtHalfPx`) so when
     * `FlightClip` scales non-uniformly onto the portrait rect at `p = 0.5`, `ry ≈ R_container`
     * and `rx <= R_container` — zero inward corner snap at `p = 0.5` and zero 90° vertices on detach.
     */
    fun flightStartCornerRounding(
        pillCornerPx: Float,
        screenCorners: WindowCornerPixels,
        containerMaxSideAtHalfPx: Float,
    ): Float {
        if (!containerMaxSideAtHalfPx.isFinite() || containerMaxSideAtHalfPx <= 1f) {
            return DEFAULT_FLIGHT_START_CORNER_ROUNDING
        }
        val avgScreenCorner =
            (screenCorners.topLeft + screenCorners.topRight + screenCorners.bottomRight + screenCorners.bottomLeft) * 0.25f
        val containerCornerAtHalf = (pillCornerPx.coerceAtLeast(0f) + avgScreenCorner.coerceAtLeast(0f)) * 0.5f
        return (containerCornerAtHalf / containerMaxSideAtHalfPx).coerceIn(0.05f, 0.14f)
    }

    /** Continuous Oklab color blend weight: `0f` = Miniplayer surface, `1f` = Player base surface. */
    fun surfaceColorBlend(progress: Float): Float = smootherstep(progress.coerceIn(0f, 1f))

    /** Atmospheric radial wash opacity over the Player base color (`1f` open → `0f` by `p = 0.15`). */
    fun radialWashAlpha(progress: Float): Float = smootherstep(((progress - 0.15f) / 0.55f).coerceIn(0f, 1f))

    /**
     * Opacity of the Player container's opaque base fill. Stays `1f` down to `p = 0.10f` so the
     * Miniplayer underneath never ghosts through a tall container, then dissolves smoothly across
     * `0.10f → 0f` onto the real 32 dp blurred Miniplayer glass pill.
     */
    fun backdropFillAlpha(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        if (p >= 0.10f) return 1f
        return smootherstep((p / 0.10f).coerceIn(0f, 1f))
    }

    /**
     * Subtle `1.dp` glass perimeter rim drawn over the outer clipped Player container as it
     * approaches pill size (`p < 0.25f`), handing off seamlessly to the Miniplayer's own rim at `0f`.
     */
    fun closingBorderAlpha(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        if (p >= 0.25f) return 0f
        return (1f - smootherstep((p / 0.25f).coerceIn(0f, 1f))) * backdropFillAlpha(p)
    }

    /** Smooth fade for Queue / Lyrics overlays if the Player collapses directly while they are open. */
    fun overlaySubScreenAlpha(progress: Float): Float =
        smootherstep(((progress - 0.15f) / 0.25f).coerceIn(0f, 1f))

    /**
     * TopBar pose: tracks the shrinking container top while shedding status-bar padding as the
     * container detaches from the screen top, scaling softly (`1.0 → 0.90`) and fading across `[0.74, 1.0]`.
     */
    fun topBarPose(
        progress: Float,
        containerTopPx: Float,
        statusTopPx: Float,
    ): PlayerChromePose {
        val p = progress.coerceIn(0f, 1f)
        val alpha = smootherstep(((p - 0.74f) / 0.26f).coerceIn(0f, 1f))
        val insetLift = statusTopPx.coerceAtLeast(0f) * smootherstep(((1f - p) / 0.25f).coerceIn(0f, 1f))
        val translationY = containerTopPx - insetLift
        val scale = 0.90f + 0.10f * alpha
        return PlayerChromePose(alpha = alpha, translationYPx = translationY, scale = scale)
    }

    /**
     * BottomRow (`Shuffle · Up next · Repeat`) pose: tracks the shrinking container bottom (`1.0×`),
     * scales softly (`1.0 → 0.88`), and fades out across `[0.76, 1.0]` before container height collapses.
     */
    fun bottomRowPose(
        progress: Float,
        containerBottomPx: Float,
        viewportHeightPx: Float,
    ): PlayerChromePose {
        val p = progress.coerceIn(0f, 1f)
        val alpha = smootherstep(((p - 0.76f) / 0.24f).coerceIn(0f, 1f))
        val bottomDelta = containerBottomPx - viewportHeightPx
        val scale = 0.88f + 0.12f * alpha
        return PlayerChromePose(alpha = alpha, translationYPx = bottomDelta, scale = scale)
    }

    /**
     * SeekBar + Transport Deck pose: tracks the container bottom in the **same direction** as
     * [bottomRowPose] (`0.65×`), preventing any collision between controls and bottom row while
     * scaling (`1.0 → 0.92`) and fading across `[0.55, 0.96]`.
     */
    fun controlsPose(
        progress: Float,
        containerBottomPx: Float,
        viewportHeightPx: Float,
    ): PlayerChromePose {
        val p = progress.coerceIn(0f, 1f)
        val alpha = smootherstep(((p - 0.55f) / 0.41f).coerceIn(0f, 1f))
        val bottomDelta = containerBottomPx - viewportHeightPx
        val scale = 0.92f + 0.08f * alpha
        return PlayerChromePose(alpha = alpha, translationYPx = bottomDelta * 0.65f, scale = scale)
    }

    /**
     * Inline lyrics preview pose (portrait only): fades rapidly across `[0.80, 1.0]` with subtle
     * downward drift and scale so `TitleFlight` never collides with it while descending.
     */
    fun lyricsPreviewPose(
        progress: Float,
        driftPx: Float,
    ): PlayerChromePose {
        val p = progress.coerceIn(0f, 1f)
        val alpha = smootherstep(((p - 0.80f) / 0.20f).coerceIn(0f, 1f))
        val translationY = (1f - alpha) * driftPx
        val scale = 0.92f + 0.08f * alpha
        return PlayerChromePose(alpha = alpha, translationYPx = translationY, scale = scale)
    }

    /**
     * Opacity of the DSL skin's `CoverBlock` during open/close flight.
     * When [hasSlot] is true, stays hidden while `DslFlyingCover` flies in and swaps atomically
     * at `p >= 0.999f` on the exact same frame `dslFlyingCoverAlpha` drops to `0f` (zero double-cover,
     * zero alpha dip). When [hasSlot] is false, remains `1f` so skins without a cover fade cleanly.
     */
    fun dslCoverHandoffAlpha(
        progress: Float,
        hasSlot: Boolean,
    ): Float {
        if (!hasSlot) return 1f
        return if (progress >= 0.999f) 1f else 0f
    }

    /**
     * Opacity of `DslFlyingCover` during open/close flight (`0f` while parked in the MiniPlayer
     * or settled open on the DSL `CoverBlock`, and dimmed out when Queue/Lyrics overlay is active).
     */
    fun dslFlyingCoverAlpha(
        progress: Float,
        overlayMode: Float,
    ): Float {
        val p = progress.coerceIn(0f, 1f)
        if (p <= HandoffProgress || p >= 0.999f) return 0f
        return (1f - overlayMode.coerceIn(0f, 1f)).coerceIn(0f, 1f)
    }

    /**
     * Continuous hardware corner radius (px) for circular MiniPlayer → DSL `CoverBlock` flight.
     */
    fun dslFlightCornerRadiusPx(
        progress: Float,
        rectMinDimPx: Float,
        targetCornerPx: Float,
        targetIsCircle: Boolean,
    ): Float {
        val circleR = rectMinDimPx.coerceAtLeast(0f) * 0.5f
        val endR = if (targetIsCircle) circleR else targetCornerPx.coerceIn(0f, circleR)
        val p = progress.coerceIn(0f, 1f)
        return circleR + (endR - circleR) * p
    }
}
