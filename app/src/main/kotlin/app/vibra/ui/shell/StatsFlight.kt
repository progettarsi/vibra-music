/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.vibra.ui.components.OrganicAccentBackdrop
import app.vibra.ui.components.OrganicArtistAvatar
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.StatsKpiTile
import app.vibra.ui.components.compositeOverlayTint
import app.vibra.ui.profile.StatsTextPolicy
import app.vibra.ui.profile.VibraStatsAnalytics
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraDisplay
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.WindowCornerPixels
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import moe.rukamori.archivetune.R

/**
 * Snapshot of the 3 quick-stats tiles carried from Profile into Your Stats v2 so
 * Frame 0 is immediately populated with real data (zero skeleton flash during morph).
 */
@Immutable
data class StatsOpeningSeed(
    val topArtistId: String?,
    val topArtistName: String,
    val topArtistThumb: String?,
    val topArtistMinutes: Int,
    val listeningMinutes: Int,
    val streakDays: Int,
    val periodLabel: String = "",
    val accentColor: Color = Color(0xFF7D8FC7),
)

/** Window-space bounds of the 3 morphing stats cards (`#1 Artist`, `Listening`, `Streak`). */
@Immutable
data class StatsCardBounds(
    val heroCard: Rect,
    val listeningCard: Rect,
    val streakCard: Rect,
) {
    fun isValid(): Boolean =
        heroCard.width > 0f && heroCard.height > 0f &&
            listeningCard.width > 0f && listeningCard.height > 0f &&
            streakCard.width > 0f && streakCard.height > 0f

    internal fun sizesCloseTo(
        other: StatsCardBounds,
        tolerancePx: Float = 2f,
    ): Boolean =
        abs(heroCard.width - other.heroCard.width) <= tolerancePx &&
            abs(heroCard.height - other.heroCard.height) <= tolerancePx &&
            abs(listeningCard.width - other.listeningCard.width) <= tolerancePx &&
            abs(listeningCard.height - other.listeningCard.height) <= tolerancePx &&
            abs(streakCard.width - other.streakCard.width) <= tolerancePx &&
            abs(streakCard.height - other.streakCard.height) <= tolerancePx
}

/**
 * Pure, symmetric C² choreography curves driving every layer of the Profile <-> Stats spatial
 * transition from a single normalized progress `t` (`0f` = Profile at rest, `1f` = Stats at rest).
 *
 * Non-overlapping hand-off design:
 * - Departing Profile chrome & library clear cleanly by `t = 0.44f`.
 * - Incoming Stats chrome (`t = 0.30..0.78`) and lower feed (`t = 0.38..0.88`) settle cleanly
 *   after Profile clears, eliminating text-on-text collisions during both open and close.
 * - All curves use C² `smootherstep` so velocity and acceleration start and finish smoothly at 120 Hz.
 */
internal object StatsTransitionChoreography {
    private fun clamp01(x: Float): Float = if (x.isFinite()) x.coerceIn(0f, 1f) else 0f

    internal fun smootherstep(x: Float): Float {
        val t = clamp01(x)
        return t * t * t * (t * (t * 6f - 15f) + 10f)
    }

    private fun rangeSmooth(
        t: Float,
        start: Float,
        end: Float,
    ): Float = smootherstep((clamp01(t) - start) / (end - start))

    /** Profile upper (avatar, username, blurred backdrop, TopBar) alpha as Profile exits (`exit`: 0 -> 1). */
    fun profileUpperAlpha(exit: Float): Float = 1f - rangeSmooth(exit, 0f, 0.44f)

    /** Profile upper upward travel fraction (`0 -> 1`). */
    fun profileUpperOffsetFraction(exit: Float): Float = rangeSmooth(exit, 0f, 0.56f)

    /** Profile lower (Library header, Pinned shelf, Playlists, Floating chips) alpha as Profile exits (`exit`: 0 -> 1). */
    fun profileLowerAlpha(exit: Float): Float = 1f - rangeSmooth(exit, 0f, 0.44f)

    /** Profile lower downward travel fraction (`0 -> 1`). */
    fun profileLowerOffsetFraction(exit: Float): Float = rangeSmooth(exit, 0f, 0.56f)

    /** Unified `PageFrame` solid backdrop alpha for Stats (`t`: 0 -> 1). */
    fun statsBackdropAlpha(t: Float): Float = rangeSmooth(t, 0.06f, 0.50f)

    /** Stats translucent ambient bloom alpha (`t`: 0 -> 1). */
    fun statsGlowAlpha(t: Float): Float = rangeSmooth(t, 0.18f, 0.82f)

    /** Stats upper chrome (TopBar, title, period segmented control) alpha (`t`: 0 -> 1). */
    fun statsUpperAlpha(t: Float): Float = rangeSmooth(t, 0.30f, 0.78f)

    /** Stats upper chrome vertical entrance travel (`1` = offset above -> `0` = at rest). */
    fun statsUpperOffsetFraction(t: Float): Float = 1f - rangeSmooth(t, 0.18f, 0.86f)

    /** Stats lower feed (rhythm chart, top songs/artists/albums, empty state) alpha (`t`: 0 -> 1). */
    fun statsLowerAlpha(t: Float): Float = rangeSmooth(t, 0.38f, 0.88f)

    /** Stats lower feed vertical entrance travel (`1` = offset below -> `0` = at rest). */
    fun statsLowerOffsetFraction(t: Float): Float = 1f - rangeSmooth(t, 0.24f, 0.94f)

    /** Outgoing Profile card inner text/KPI alpha (`1 -> 0` over `0.06..0.44`, crisp minimal overlap). */
    fun fromCardContentAlpha(t: Float): Float =
        (1f - ((clamp01(t) - 0.06f) / 0.38f)).coerceIn(0f, 1f)

    /** Incoming Stats card inner text/KPI alpha (`0 -> 1` over `0.20..0.58`, crisp minimal overlap). */
    fun toCardContentAlpha(t: Float): Float =
        ((clamp01(t) - 0.20f) / 0.38f).coerceIn(0f, 1f)

    /** Surface tint & stroke interpolation factor (`0` = Profile neutral glass, `1` = Stats tinted glass). */
    fun cardSurfaceFraction(t: Float): Float = smootherstep(t)

    /**
     * Coordinated Hero card geometry at `t`: vertical bounds ease out slightly faster so the Hero
     * clears space below as it unfurls horizontally to full width (symmetric on Close).
     */
    fun heroCardRect(
        from: Rect,
        to: Rect,
        t: Float,
    ): Rect {
        val ct = clamp01(t)
        val xT = smootherstep(ct)
        val yT = 1f - (1f - ct).pow(1.45f)
        return Rect(
            left = lerpFloat(from.left, to.left, xT),
            top = lerpFloat(from.top, to.top, yT),
            right = lerpFloat(from.right, to.right, xT),
            bottom = lerpFloat(from.bottom, to.bottom, yT),
        )
    }

    /**
     * Coordinated KPI card (`Listening` / `Streak`) geometry at `t`: vertical drop leads slightly
     * ahead of horizontal sweep so the KPI tiles fan smoothly below the Hero card instead of
     * cutting diagonally through its center (symmetric on Close).
     */
    fun kpiCardRect(
        from: Rect,
        to: Rect,
        t: Float,
    ): Rect {
        val ct = clamp01(t)
        val xT = smootherstep(ct)
        val yT = 1f - (1f - ct).pow(1.75f)
        return Rect(
            left = lerpFloat(from.left, to.left, xT),
            top = lerpFloat(from.top, to.top, yT),
            right = lerpFloat(from.right, to.right, xT),
            bottom = lerpFloat(from.bottom, to.bottom, yT),
        )
    }
}

private data class StatsLayoutSignature(
    val windowSize: IntSize,
    val statusBarTopPx: Float,
    val densityPx: Float,
    val fontScale: Float,
)

/**
 * 0-Lookahead, 100% `graphicsLayer` spatial morph controller connecting Profile's
 * `QuickStatisticsBento` with Your Stats v2's Hero `#1` + Listening/Streak KPI tiles.
 *
 * Driven directly by [PageFlight.statsMorphProgress] so forward spring open, Back button,
 * and Predictive Back finger-scrubbing share one single progress source of truth (0 blink,
 * 0 aspect-ratio stretching, 0 Lookahead overhead on other screens, 0 mid-flight recomposition).
 */
@Stable
class StatsFlightController {
    // Plain fields: updated by onGloballyPositioned during Profile/Stats scroll with ZERO snapshot churn.
    internal var profileBounds: StatsCardBounds? = null
        private set
    internal var statsBounds: StatsCardBounds? = null
        private set
    private var profileOwnerEntryId: String? = null
    internal var activeStatsEntryId: String? = null
        private set
    private var lastMeasuredStatsBounds: StatsCardBounds? = null
    private var lastMeasuredSignature: StatsLayoutSignature? = null

    internal var profileSeed by mutableStateOf<StatsOpeningSeed?>(null)
        private set
    internal var statsSnapshot by mutableStateOf<StatsOpeningSeed?>(null)
        private set
    internal var boundWindow: IntSize = IntSize.Zero
        private set
    internal var liveAccentColor: () -> Color = { Color(0xFF7D8FC7) }

    internal var progressProvider by mutableStateOf<(() -> Float?)?>(null)
        private set

    /**
     * Discrete mount state flipped synchronously on transition start/settle (0 recompositions
     * during scroll or flight) so [StatsFlightOverlay] is already mounted on Frame 0 of BOTH
     * forward open and return close/predictive-back (zero 1-frame blank hole).
     */
    internal var isFlightMounted by mutableStateOf(false)
        private set

    private var pendingInitialProgress: Float? = null

    /** Disabled when reduced motion or shell animations are turned off (no `PageMotion` in NavHost). */
    internal var morphEnabled: Boolean = true

    // Only bumped when card WIDTH or HEIGHT changes significantly while mounted (0 recompositions
    // for minor Frame 1 top-offset refinements, which are read directly in draw/layer phase).
    internal var activeSizeRevision by mutableIntStateOf(0)
        private set

    fun publishProfileBounds(
        bounds: StatsCardBounds,
        windowSize: IntSize,
        ownerEntryId: String? = null,
    ) {
        if (!bounds.isValid()) return
        val prev = profileBounds
        profileBounds = bounds
        if (ownerEntryId != null) {
            profileOwnerEntryId = ownerEntryId
        }
        if (windowSize.width > 0 && windowSize.height > 0) {
            boundWindow = windowSize
        }
        if (isFlightMounted && (prev == null || !prev.sizesCloseTo(bounds))) {
            activeSizeRevision++
        }
    }

    /**
     * Clears Profile bounds ONLY when Profile is at rest (e.g. `QuickStatisticsBento` scrolled
     * off-screen while browsing Profile). Never wipes bounds when Profile disposes after
     * navigating into Stats, so closing Stats always has valid return coordinates.
     */
    fun clearProfileBoundsIfIdle(ownerEntryId: String? = null) {
        if (isFlightMounted || activeStatsEntryId != null) return
        if (ownerEntryId != null && profileOwnerEntryId != null && ownerEntryId != profileOwnerEntryId) return
        profileBounds = null
    }

    fun clearProfileBounds() {
        profileBounds = null
        profileOwnerEntryId = null
    }

    fun prepareOpenFromProfile(
        seed: StatsOpeningSeed,
        bounds: StatsCardBounds?,
        windowSize: IntSize,
        statusBarTopPx: Float = 0f,
        densityPx: Float = 0f,
        fontScale: Float = 1f,
        ownerEntryId: String? = null,
    ) {
        profileSeed = seed
        statsSnapshot = seed
        liveAccentColor = { seed.accentColor }
        if (ownerEntryId != null) {
            profileOwnerEntryId = ownerEntryId
        }
        if (bounds != null && bounds.isValid()) {
            profileBounds = bounds
            if (windowSize.width > 0 && windowSize.height > 0) {
                boundWindow = windowSize
            }
        } else if (windowSize.width > 0 && windowSize.height > 0 && boundWindow != IntSize.Zero && boundWindow != windowSize) {
            profileBounds = null
        }
        val signature =
            if (windowSize.width > 0 && windowSize.height > 0 && densityPx > 0f) {
                StatsLayoutSignature(windowSize, statusBarTopPx, densityPx, fontScale)
            } else {
                null
            }
        // Reuse exact previously measured bounds for the same viewport/fontScale so repeat opens
        // are sub-pixel exact on Frame 0; otherwise compute deterministic layout geometry.
        statsBounds =
            when {
                signature != null && signature == lastMeasuredSignature && lastMeasuredStatsBounds != null ->
                    lastMeasuredStatsBounds
                signature != null ->
                    estimatedStatsBounds(
                        windowSize = windowSize,
                        statusBarTopPx = statusBarTopPx,
                        densityPx = densityPx,
                        fontScale = fontScale,
                    )
                else -> null
            }
        if (canMorphForward(windowSize) && statsBounds?.isValid() == true) {
            pendingInitialProgress = 0f
            isFlightMounted = true
            activeSizeRevision++
        } else {
            cancelFlight()
        }
    }

    /**
     * Aborts any pending or active morph overlay synchronously (restoring `alpha = 1f` on the real
     * Profile/Stats cards), while preserving [profileSeed] so Frame 0 of `VibraStatsScreen` still
     * renders without a skeleton flash on fallback transitions.
     */
    internal fun cancelFlight() {
        pendingInitialProgress = null
        isFlightMounted = false
    }

    /** Invalidates stale bounds and aborts any active flight when the window size changes (rotation/split-screen). */
    internal fun onWindowSizeChanged(newWindow: IntSize) {
        if (newWindow.width <= 0 || newWindow.height <= 0) return
        if (boundWindow != IntSize.Zero && boundWindow != newWindow) {
            cancelFlight()
            profileBounds = null
            statsBounds = null
            boundWindow = IntSize.Zero
        }
    }

    internal fun onForwardStarted(statsEntryId: String) {
        activeStatsEntryId = statsEntryId
        if (morphEnabled && profileBounds?.isValid() == true && statsBounds?.isValid() == true) {
            pendingInitialProgress = 0f
            isFlightMounted = true
        } else {
            cancelFlight()
        }
    }

    internal fun onReturnStarted(statsEntryId: String) {
        activeStatsEntryId = statsEntryId
        if (morphEnabled && profileBounds?.isValid() == true && statsBounds?.isValid() == true) {
            pendingInitialProgress = 1f
            isFlightMounted = true
        } else {
            cancelFlight()
        }
    }

    internal fun onTransitionSettled(entryId: String) {
        if (entryId == activeStatsEntryId || entryId == profileOwnerEntryId) {
            pendingInitialProgress = null
            if (progressProvider?.invoke() == null) {
                isFlightMounted = false
            }
        } else if (activeStatsEntryId == null && progressProvider == null && isFlightMounted) {
            cancelFlight()
        }
    }

    internal fun onEntryDestroyed(entryId: String) {
        if (entryId == activeStatsEntryId) {
            activeStatsEntryId = null
            statsBounds = null
            pendingInitialProgress = null
            isFlightMounted = false
        }
        if (entryId == profileOwnerEntryId) {
            profileOwnerEntryId = null
            profileBounds = null
        }
    }

    fun publishStatsTargets(
        bounds: StatsCardBounds,
        snapshot: StatsOpeningSeed,
        windowSize: IntSize,
        accentColor: () -> Color = { snapshot.accentColor },
        statusBarTopPx: Float = 0f,
        densityPx: Float = 0f,
        fontScale: Float = 1f,
        isAtTopOfList: Boolean = true,
    ) {
        if (!bounds.isValid()) return
        val prev = statsBounds
        statsBounds = bounds
        statsSnapshot = snapshot
        liveAccentColor = accentColor
        if (isAtTopOfList && windowSize.width > 0 && windowSize.height > 0 && densityPx > 0f) {
            lastMeasuredStatsBounds = bounds
            lastMeasuredSignature = StatsLayoutSignature(windowSize, statusBarTopPx, densityPx, fontScale)
        }
        if (boundWindow == IntSize.Zero && windowSize.width > 0 && windowSize.height > 0) {
            boundWindow = windowSize
        }
        if (isFlightMounted && (prev == null || !prev.sizesCloseTo(bounds))) {
            activeSizeRevision++
        }
    }

    fun clearStatsTargetsIfIdle(statsEntryId: String? = null) {
        if (isFlightMounted) return
        if (statsEntryId != null && activeStatsEntryId != null && statsEntryId != activeStatsEntryId) return
        statsBounds = null
    }

    fun clearStatsTargets() {
        statsBounds = null
    }

    fun attachProgress(provider: () -> Float?) {
        progressProvider = provider
    }

    fun detachProgress(provider: () -> Float?) {
        if (progressProvider === provider) {
            progressProvider = null
            pendingInitialProgress = null
            isFlightMounted = false
        }
    }

    /** True when Profile's bento is currently on screen and ready to launch a morph. */
    fun canMorphForward(windowSize: IntSize): Boolean {
        if (!morphEnabled) return false
        if (windowSize.width <= 0 || windowSize.height <= 0) return false
        val pb = profileBounds ?: return false
        return pb.isValid() &&
            pb.heroCard.bottom > 0f &&
            pb.heroCard.top < windowSize.height &&
            (boundWindow == IntSize.Zero || boundWindow == windowSize)
    }

    /** True when both Profile's bento and Stats' hero+KPI are on screen in the same orientation. */
    fun canMorphReturn(windowSize: IntSize): Boolean {
        if (!morphEnabled) return false
        if (windowSize.width <= 0 || windowSize.height <= 0) return false
        val pb = profileBounds ?: return false
        val sb = statsBounds ?: return false
        return pb.isValid() &&
            sb.isValid() &&
            pb.heroCard.bottom > 0f &&
            pb.heroCard.top < windowSize.height &&
            sb.heroCard.bottom > 0f &&
            sb.heroCard.top < windowSize.height &&
            (boundWindow == IntSize.Zero || boundWindow == windowSize)
    }

    /**
     * Single source of truth for flight visibility across [StatsFlightOverlay], Profile cards,
     * and Stats cards: returns `0f..1f` while in flight, or `null` at rest.
     */
    fun currentMorphProgress(): Float? {
        if (!isFlightMounted || !morphEnabled || profileSeed == null) return null
        val pb = profileBounds ?: return null
        val sb = statsBounds ?: return null
        if (!pb.isValid() || !sb.isValid()) return null
        val live = progressProvider?.invoke()
        if (live != null) {
            pendingInitialProgress = null
            return live.coerceIn(0f, 1f)
        }
        return pendingInitialProgress?.coerceIn(0f, 1f)
    }

    /** Draw-phase helper: hides underlying real cards on the exact same frames the overlay draws. */
    fun isFlying(): Boolean = currentMorphProgress() != null

    companion object {
        internal fun estimatedStatsBounds(
            windowSize: IntSize,
            statusBarTopPx: Float,
            densityPx: Float,
            fontScale: Float = 1f,
        ): StatsCardBounds {
            val safeFontScale = if (fontScale.isFinite()) fontScale.coerceIn(0.8f, 1.6f) else 1f
            val gutterPx = VibraDimens.Gutter.value * densityPx
            val cardW = (windowSize.width - gutterPx * 2f).coerceAtLeast(1f)
            // Mirrors VibraStatsScreen LazyColumn:
            // topPadding + 74dp + displaySmall(lineHeight 42sp * fontScale) + 16dp + segmented(44dp) + 16dp
            val titleHeightDp = 42f * safeFontScale
            val heroTop = statusBarTopPx + (74f + titleHeightDp + 16f + 44f + 16f) * densityPx
            val heroH = 126f * densityPx
            val gapPx = 10f * densityPx
            val kpiTop = heroTop + heroH + gapPx
            val kpiH = 112f * densityPx
            val halfW = ((cardW - gapPx) * 0.5f).coerceAtLeast(1f)
            return StatsCardBounds(
                heroCard = Rect(gutterPx, heroTop, gutterPx + cardW, heroTop + heroH),
                listeningCard = Rect(gutterPx, kpiTop, gutterPx + halfW, kpiTop + kpiH),
                streakCard = Rect(gutterPx + halfW + gapPx, kpiTop, gutterPx + cardW, kpiTop + kpiH),
            )
        }
    }
}

val LocalStatsFlight = staticCompositionLocalOf<StatsFlightController?> { null }

private val FlightNoFontPadding = PlatformTextStyle(includeFontPadding = false)

/**
 * Full-screen draw-only overlay interpolating the 3 Stats cards (`#1 Artist`, `Listening`,
 * `Streak`) with true hardware rounded-rect clipping (`Outline.Rounded`), unified surface/stroke
 * color interpolation from Profile neutral glass -> Stats accent-tinted glass, solid gliding `#1`
 * avatar (zero double-vision), and uniform-scale inner contents (zero aspect distortion).
 */
@Composable
internal fun StatsFlightOverlay(
    controller: StatsFlightController,
    shellOffset: () -> Offset,
    modifier: Modifier = Modifier,
) {
    // Only mount overlay while a Stats morph transition is actually active (0 idle cost & 0 scroll recompositions).
    if (!controller.isFlightMounted) return
    val fromSeed = controller.profileSeed ?: return
    @Suppress("UNUSED_VARIABLE")
    val sizeRevision = controller.activeSizeRevision
    val initialPb = controller.profileBounds ?: return
    val initialSb = controller.statsBounds ?: return
    val toSeed = controller.statsSnapshot ?: fromSeed
    if (!initialPb.isValid() || !initialSb.isValid()) return

    val density = LocalDensity.current
    val cornerRadiusPx = with(density) { LocalVibraRadii.current.glassCard.toPx() }
    val colors = VibraTheme.colors
    val listeningLabel = stringResource(R.string.vibra_listening_summary)
    val streakLabel = stringResource(R.string.vibra_profile_streak)
    val thisWeekLabel = stringResource(R.string.vibra_period_week)
    val heroEyebrowLabel =
        StatsTextPolicy.heroEyebrow(
            badgeLabel = stringResource(R.string.vibra_stats_number_one),
            titleLabel = stringResource(R.string.vibra_profile_your_number_one),
        )

    // Exact opaque composited surface match at t=0 (Profile card over dark canvas) and t=1
    // (Stats accent-tinted glass over backColor) so Hero never bleeds KPI text through mid-flight.
    val fromSurfaceColor = compositeOverlayTint(colors.back, colors.surface)
    val fromStrokeColor = colors.surfaceStroke
    val toSurfaceColorProvider: () -> Color = {
        compositeOverlayTint(
            colors.back,
            resolveContentGlassColor(colors.contentGlassFallback, controller.liveAccentColor()),
        )
    }
    val toStrokeColorProvider: () -> Color = {
        resolveContentGlassStroke(colors.surfaceStroke, controller.liveAccentColor())
    }

    val fromHeroRect: () -> Rect = { controller.profileBounds?.heroCard ?: initialPb.heroCard }
    val toHeroRect: () -> Rect = { controller.statsBounds?.heroCard ?: initialSb.heroCard }
    val fromListeningRect: () -> Rect = { controller.profileBounds?.listeningCard ?: initialPb.listeningCard }
    val toListeningRect: () -> Rect = { controller.statsBounds?.listeningCard ?: initialSb.listeningCard }
    val fromStreakRect: () -> Rect = { controller.profileBounds?.streakCard ?: initialPb.streakCard }
    val toStreakRect: () -> Rect = { controller.statsBounds?.streakCard ?: initialSb.streakCard }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .clearAndSetSemantics {},
    ) {
        // 1. Listening KPI morphing card (zIndex = 1f)
        val fromDuration = VibraStatsAnalytics.formatCompactDuration(fromSeed.listeningMinutes)
        val toDuration = VibraStatsAnalytics.formatCompactDuration(toSeed.listeningMinutes)
        MorphingCardContainer(
            initialFrom = initialPb.listeningCard,
            initialTo = initialSb.listeningCard,
            fromRect = fromListeningRect,
            toRect = toListeningRect,
            progress = controller::currentMorphProgress,
            shellOffset = shellOffset,
            cornerRadiusPx = cornerRadiusPx,
            fromSurfaceColor = fromSurfaceColor,
            toSurfaceColor = toSurfaceColorProvider,
            fromStrokeColor = fromStrokeColor,
            toStrokeColor = toStrokeColorProvider,
            zIndex = 1f,
            fromContent = {
                StatsKpiTile(
                    label = listeningLabel,
                    value = fromDuration,
                    subtitle = thisWeekLabel,
                    compact = true,
                    showContainer = false,
                    modifier = Modifier.fillMaxSize(),
                )
            },
            toContent = {
                StatsKpiTile(
                    label = listeningLabel,
                    value = toDuration,
                    subtitle = toSeed.periodLabel.ifBlank { thisWeekLabel },
                    compact = false,
                    showContainer = false,
                    modifier = Modifier.fillMaxSize(),
                )
            },
        )

        // 2. Streak KPI morphing card (zIndex = 1f)
        val fromDaysPlural = pluralStringResource(R.plurals.vibra_stats_days_count, fromSeed.streakDays, fromSeed.streakDays)
        val toConsecutiveLabel = pluralStringResource(R.plurals.vibra_stats_consecutive_days, toSeed.streakDays)
        val (fromStreakVal, fromStreakSub) =
            StatsTextPolicy.streakCardPresentation(
                streakDays = fromSeed.streakDays,
                compact = true,
                daysPlural = fromDaysPlural,
                consecutiveDaysPlural = toConsecutiveLabel,
            )
        val (toStreakVal, toStreakSub) =
            StatsTextPolicy.streakCardPresentation(
                streakDays = toSeed.streakDays,
                compact = false,
                daysPlural = fromDaysPlural,
                consecutiveDaysPlural = toConsecutiveLabel,
            )
        MorphingCardContainer(
            initialFrom = initialPb.streakCard,
            initialTo = initialSb.streakCard,
            fromRect = fromStreakRect,
            toRect = toStreakRect,
            progress = controller::currentMorphProgress,
            shellOffset = shellOffset,
            cornerRadiusPx = cornerRadiusPx,
            fromSurfaceColor = fromSurfaceColor,
            toSurfaceColor = toSurfaceColorProvider,
            fromStrokeColor = fromStrokeColor,
            toStrokeColor = toStrokeColorProvider,
            zIndex = 1f,
            fromContent = {
                StatsKpiTile(
                    label = streakLabel,
                    value = fromStreakVal,
                    subtitle = fromStreakSub,
                    leadingIcon = VibraIcons.Fire,
                    iconTint = if (fromSeed.streakDays > 0) colors.accent else colors.secondary,
                    compact = true,
                    showContainer = false,
                    modifier = Modifier.fillMaxSize(),
                )
            },
            toContent = {
                StatsKpiTile(
                    label = streakLabel,
                    value = toStreakVal,
                    subtitle = toStreakSub,
                    leadingIcon = VibraIcons.Fire,
                    iconTint = if (toSeed.streakDays > 0) controller.liveAccentColor() else colors.secondary,
                    compact = false,
                    showContainer = false,
                    modifier = Modifier.fillMaxSize(),
                )
            },
        )

        // 3. Hero #1 Artist morphing card (zIndex = 2f — rides cleanly above KPI tiles with solid shared avatar)
        MorphingHeroArtistCard(
            initialFrom = initialPb.heroCard,
            initialTo = initialSb.heroCard,
            fromRect = fromHeroRect,
            toRect = toHeroRect,
            fromSeed = fromSeed,
            toSeed = toSeed,
            heroEyebrowLabel = heroEyebrowLabel,
            progress = controller::currentMorphProgress,
            shellOffset = shellOffset,
            cornerRadiusPx = cornerRadiusPx,
            fromSurfaceColor = fromSurfaceColor,
            toSurfaceColor = toSurfaceColorProvider,
            fromStrokeColor = fromStrokeColor,
            toStrokeColor = toStrokeColorProvider,
            liveAccentColor = { controller.liveAccentColor() },
            zIndex = 2f,
        )
    }
}

/**
 * Dedicated Hero `#1 Artist` morph card:
 * - Single morphing `OrganicAccentBackdrop` (no double-shape ghosting).
 * - Single 100% solid gliding `OrganicArtistAvatar(84.dp)` when Profile & Stats share the same
 *   `#1` artist (or clean co-located crossfade if user switched period before closing Stats).
 * - Exact placeholder & artist typography matching `QuickStatisticsBento` and `StatsHeroAndKpiSection`.
 */
@Composable
private fun MorphingHeroArtistCard(
    initialFrom: Rect,
    initialTo: Rect,
    fromRect: () -> Rect,
    toRect: () -> Rect,
    fromSeed: StatsOpeningSeed,
    toSeed: StatsOpeningSeed,
    heroEyebrowLabel: String,
    progress: () -> Float?,
    shellOffset: () -> Offset,
    cornerRadiusPx: Float,
    fromSurfaceColor: Color,
    toSurfaceColor: () -> Color,
    fromStrokeColor: Color,
    toStrokeColor: () -> Color,
    liveAccentColor: () -> Color,
    zIndex: Float,
) {
    val density = LocalDensity.current
    val colors = VibraTheme.colors
    val hostW = with(density) { max(initialFrom.width, initialTo.width).toDp() }
    val hostH = with(density) { max(initialFrom.height, initialTo.height).toDp() }
    val fromW = with(density) { initialFrom.width.toDp() }
    val fromH = with(density) { initialFrom.height.toDp() }
    val toW = with(density) { initialTo.width.toDp() }
    val toH = with(density) { initialTo.height.toDp() }
    val corners = WindowCornerPixels.uniform(cornerRadiusPx)

    val avatarSize = 84.dp
    val avatarSizePx = with(density) { avatarSize.toPx() }
    val fromPadX = with(density) { 12.dp.toPx() }
    val toPadX = with(density) { 16.dp.toPx() }
    val backdropFromScale = 118f / 144f
    val backdropFromRightInsetPx = with(density) { (144.dp * 0.5f + 118.dp * 0.5f - 32.dp).toPx() }
    val backdropToRightInsetPx = with(density) { (144.dp - 28.dp).toPx() }
    val backdropBaseSizePx = with(density) { 144.dp.toPx() }

    val resolvedToThumb = toSeed.topArtistThumb ?: fromSeed.topArtistThumb
    val sameAvatar =
        fromSeed.topArtistId == toSeed.topArtistId &&
            fromSeed.topArtistThumb == resolvedToThumb
    val isFromPlaceholder = fromSeed.topArtistId == null && fromSeed.topArtistMinutes <= 0
    val isToPlaceholder = toSeed.topArtistId == null && toSeed.topArtistMinutes <= 0

    Box(
        modifier =
            Modifier
                .zIndex(zIndex)
                .size(width = hostW, height = hostH)
                .graphicsLayer {
                    val t = progress() ?: run {
                        alpha = 0f
                        return@graphicsLayer
                    }
                    val cur = StatsTransitionChoreography.heroCardRect(fromRect(), toRect(), t)
                    val offset = shellOffset()
                    val curW = cur.width.coerceAtLeast(1f)
                    val curH = cur.height.coerceAtLeast(1f)
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = cur.left - offset.x
                    translationY = cur.top - offset.y
                    shape = RoundedRectClip(Rect(0f, 0f, curW, curH), corners)
                    clip = true
                    alpha = 1f
                }
                .drawWithContent {
                    val t = progress() ?: return@drawWithContent
                    val cur = StatsTransitionChoreography.heroCardRect(fromRect(), toRect(), t)
                    val curW = cur.width.coerceAtLeast(1f)
                    val curH = cur.height.coerceAtLeast(1f)
                    val rectSize = Size(curW, curH)
                    val r = cornerRadiusPx.coerceAtMost(minOf(curW, curH) * 0.5f)
                    val cr = CornerRadius(r, r)
                    val surfaceT = StatsTransitionChoreography.cardSurfaceFraction(t)
                    val fillColor = lerp(fromSurfaceColor, toSurfaceColor(), surfaceT)
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset.Zero,
                        size = rectSize,
                        cornerRadius = cr,
                    )
                    drawContent()
                    val strokeColor = lerp(fromStrokeColor, toStrokeColor(), surfaceT)
                    if (strokeColor.alpha > 0.001f) {
                        val strokeW = 1.dp.toPx()
                        val inset = strokeW * 0.5f
                        drawRoundRect(
                            color = strokeColor,
                            topLeft = Offset(inset, inset),
                            size = Size((curW - strokeW).coerceAtLeast(0f), (curH - strokeW).coerceAtLeast(0f)),
                            cornerRadius = CornerRadius((r - inset).coerceAtLeast(0f), (r - inset).coerceAtLeast(0f)),
                            style = Stroke(width = strokeW),
                        )
                    }
                },
    ) {
        // Single unified organic accent backdrop smoothly morphing size, position, color & alpha.
        OrganicAccentBackdrop(
            accentColor = {
                val t = progress() ?: 1f
                lerp(colors.accent, liveAccentColor(), StatsTransitionChoreography.cardSurfaceFraction(t))
            },
            fillAlpha = 0.22f,
            strokeAlpha = 0.34f,
            modifier =
                Modifier
                    .requiredSize(144.dp)
                    .graphicsLayer {
                        val t = progress() ?: return@graphicsLayer
                        val cur = StatsTransitionChoreography.heroCardRect(fromRect(), toRect(), t)
                        val curW = cur.width
                        val curH = cur.height
                        val surfaceT = StatsTransitionChoreography.cardSurfaceFraction(t)
                        val s = lerpFloat(backdropFromScale, 1f, t)
                        transformOrigin = TransformOrigin.Center
                        scaleX = s
                        scaleY = s
                        // Sub-pixel match to Profile (118 dp CenterEnd + 32 dp) -> Stats (144 dp CenterEnd + 28 dp).
                        translationX = curW - lerpFloat(backdropFromRightInsetPx, backdropToRightInsetPx, t)
                        translationY = (curH - backdropBaseSizePx) * 0.5f
                        alpha = lerpFloat(0.24f, 1f, surfaceT)
                    },
        )

        // Solid gliding #1 OrganicArtistAvatar (exact 84 dp on both Profile & Stats -> zero ghosting!).
        Box(
            modifier =
                Modifier
                    .size(avatarSize)
                    .graphicsLayer {
                        val t = progress() ?: return@graphicsLayer
                        val cur = StatsTransitionChoreography.heroCardRect(fromRect(), toRect(), t)
                        translationX = lerpFloat(fromPadX, toPadX, t)
                        translationY = (cur.height - avatarSizePx) * 0.5f
                    },
        ) {
            if (sameAvatar) {
                OrganicArtistAvatar(
                    artworkUrl = resolvedToThumb,
                    size = avatarSize,
                    sizePx = SmallArtworkPx,
                    entityKey = toSeed.topArtistId ?: toSeed.topArtistName,
                )
            } else {
                Box(
                    modifier =
                        Modifier.graphicsLayer {
                            val t = progress() ?: 0f
                            alpha = StatsTransitionChoreography.fromCardContentAlpha(t)
                        },
                ) {
                    OrganicArtistAvatar(
                        artworkUrl = fromSeed.topArtistThumb,
                        size = avatarSize,
                        sizePx = SmallArtworkPx,
                        entityKey = fromSeed.topArtistId ?: fromSeed.topArtistName,
                    )
                }
                Box(
                    modifier =
                        Modifier.graphicsLayer {
                            val t = progress() ?: 1f
                            alpha = StatsTransitionChoreography.toCardContentAlpha(t)
                        },
                ) {
                    OrganicArtistAvatar(
                        artworkUrl = resolvedToThumb,
                        size = avatarSize,
                        sizePx = SmallArtworkPx,
                        entityKey = toSeed.topArtistId ?: toSeed.topArtistName,
                    )
                }
            }
        }

        // Outgoing Profile hero text column (avatar slot left open for the shared solid avatar)
        Box(
            modifier =
                Modifier
                    .size(width = fromW, height = fromH)
                    .graphicsLayer {
                        val t = progress() ?: 0f
                        val f = fromRect()
                        val cur = StatsTransitionChoreography.heroCardRect(f, toRect(), t)
                        val a = StatsTransitionChoreography.fromCardContentAlpha(t)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        val s = lerpFloat(1f, 0.96f, 1f - a)
                        scaleX = s
                        scaleY = s
                        translationX = lerpFloat(0f, 4.dp.toPx(), t)
                        translationY = (cur.height - f.height) * 0.5f
                        alpha = a
                    },
            contentAlignment = Alignment.CenterStart,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(start = 12.dp + avatarSize + 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                Text(
                    text = heroEyebrowLabel,
                    style =
                        MaterialTheme.typography.labelLarge.copy(
                            fontSize = 13.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium,
                            fontStyle = FontStyle.Normal,
                            platformStyle = FlightNoFontPadding,
                        ),
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = fromSeed.topArtistName,
                    style =
                        if (isFromPlaceholder) {
                            MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                                fontStyle = FontStyle.Normal,
                                platformStyle = FlightNoFontPadding,
                            )
                        } else {
                            MaterialTheme.typography.headlineSmall.copy(
                                fontFamily = VibraDisplay,
                                fontSize = 21.sp,
                                lineHeight = 24.sp,
                                fontWeight = FontWeight.Bold,
                                fontStyle = FontStyle.Normal,
                                platformStyle = FlightNoFontPadding,
                            )
                        },
                    color = if (isFromPlaceholder) colors.secondary else colors.accent,
                    maxLines = if (isFromPlaceholder) 3 else 1,
                    softWrap = isFromPlaceholder,
                    overflow = TextOverflow.Ellipsis,
                )
                if (fromSeed.topArtistMinutes > 0) {
                    Text(
                        text = VibraStatsAnalytics.formatCompactDuration(fromSeed.topArtistMinutes),
                        style =
                            MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                fontStyle = FontStyle.Normal,
                                fontFeatureSettings = "tnum",
                                platformStyle = FlightNoFontPadding,
                            ),
                        color = colors.secondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Incoming Stats hero text column (avatar slot left open for the shared solid avatar)
        Box(
            modifier =
                Modifier
                    .size(width = toW, height = toH)
                    .graphicsLayer {
                        val t = progress() ?: 1f
                        val dest = toRect()
                        val cur = StatsTransitionChoreography.heroCardRect(fromRect(), dest, t)
                        val a = StatsTransitionChoreography.toCardContentAlpha(t)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        val s = lerpFloat(0.96f, 1f, a)
                        scaleX = s
                        scaleY = s
                        translationX = lerpFloat(-4.dp.toPx(), 0f, t)
                        translationY = (cur.height - dest.height) * 0.5f
                        alpha = a
                    },
            contentAlignment = Alignment.CenterStart,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(start = 16.dp + avatarSize + 14.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .drawBehind { drawRect(liveAccentColor()) },
                    )
                    Text(
                        text = heroEyebrowLabel,
                        style =
                            MaterialTheme.typography.labelMedium.copy(
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontStyle = FontStyle.Normal,
                                platformStyle = FlightNoFontPadding,
                            ),
                        color = colors.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = toSeed.topArtistName,
                    style =
                        if (isToPlaceholder) {
                            MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 16.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.Medium,
                                fontStyle = FontStyle.Normal,
                                platformStyle = FlightNoFontPadding,
                            )
                        } else {
                            MaterialTheme.typography.headlineSmall.copy(
                                fontFamily = VibraDisplay,
                                fontSize = 23.sp,
                                lineHeight = 26.sp,
                                fontWeight = FontWeight.Bold,
                                fontStyle = FontStyle.Normal,
                                platformStyle = FlightNoFontPadding,
                            )
                        },
                    color = if (isToPlaceholder) colors.secondary else colors.accent,
                    maxLines = if (isToPlaceholder) 2 else 1,
                    softWrap = isToPlaceholder,
                    overflow = TextOverflow.Ellipsis,
                )
                if (toSeed.topArtistMinutes > 0) {
                    Text(
                        text = VibraStatsAnalytics.formatCompactDuration(toSeed.topArtistMinutes),
                        style =
                            MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                fontStyle = FontStyle.Normal,
                                fontFeatureSettings = "tnum",
                                platformStyle = FlightNoFontPadding,
                            ),
                        color = colors.secondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Distortion-free hardware morph container for KPI tiles:
 * - Reads live `fromRect` / `toRect` strictly inside `graphicsLayer` and `drawWithContent`
 *   (zero mid-flight recomposition when measured bounds refine by a few pixels on Frame 1).
 * - Clips to the live interpolated `(curW, curH)` using `RoundedRectClip` (`Outline.Rounded`).
 * - Interpolates surface fill & stroke smoothly from Profile's neutral glass -> Stats' tinted glass.
 * - Crossfades `fromContent` and `toContent` cleanly with non-muddy phased alpha and uniform scale.
 */
@Composable
private fun MorphingCardContainer(
    initialFrom: Rect,
    initialTo: Rect,
    fromRect: () -> Rect,
    toRect: () -> Rect,
    progress: () -> Float?,
    shellOffset: () -> Offset,
    cornerRadiusPx: Float,
    fromSurfaceColor: Color,
    toSurfaceColor: () -> Color,
    fromStrokeColor: Color,
    toStrokeColor: () -> Color,
    zIndex: Float,
    fromContent: @Composable () -> Unit,
    toContent: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val hostW = with(density) { max(initialFrom.width, initialTo.width).toDp() }
    val hostH = with(density) { max(initialFrom.height, initialTo.height).toDp() }
    val fromW = with(density) { initialFrom.width.toDp() }
    val fromH = with(density) { initialFrom.height.toDp() }
    val toW = with(density) { initialTo.width.toDp() }
    val toH = with(density) { initialTo.height.toDp() }
    val corners = WindowCornerPixels.uniform(cornerRadiusPx)

    Box(
        modifier =
            Modifier
                .zIndex(zIndex)
                .size(width = hostW, height = hostH)
                .graphicsLayer {
                    val t = progress() ?: run {
                        alpha = 0f
                        return@graphicsLayer
                    }
                    val cur = StatsTransitionChoreography.kpiCardRect(fromRect(), toRect(), t)
                    val offset = shellOffset()
                    val curW = cur.width.coerceAtLeast(1f)
                    val curH = cur.height.coerceAtLeast(1f)
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = cur.left - offset.x
                    translationY = cur.top - offset.y
                    shape = RoundedRectClip(Rect(0f, 0f, curW, curH), corners)
                    clip = true
                    alpha = 1f
                }
                .drawWithContent {
                    val t = progress() ?: return@drawWithContent
                    val cur = StatsTransitionChoreography.kpiCardRect(fromRect(), toRect(), t)
                    val curW = cur.width.coerceAtLeast(1f)
                    val curH = cur.height.coerceAtLeast(1f)
                    val rectSize = Size(curW, curH)
                    val r = cornerRadiusPx.coerceAtMost(minOf(curW, curH) * 0.5f)
                    val cr = CornerRadius(r, r)
                    val surfaceT = StatsTransitionChoreography.cardSurfaceFraction(t)
                    val fillColor = lerp(fromSurfaceColor, toSurfaceColor(), surfaceT)
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset.Zero,
                        size = rectSize,
                        cornerRadius = cr,
                    )
                    drawContent()
                    val strokeColor = lerp(fromStrokeColor, toStrokeColor(), surfaceT)
                    if (strokeColor.alpha > 0.001f) {
                        val strokeW = 1.dp.toPx()
                        val inset = strokeW * 0.5f
                        drawRoundRect(
                            color = strokeColor,
                            topLeft = Offset(inset, inset),
                            size = Size((curW - strokeW).coerceAtLeast(0f), (curH - strokeW).coerceAtLeast(0f)),
                            cornerRadius = CornerRadius((r - inset).coerceAtLeast(0f), (r - inset).coerceAtLeast(0f)),
                            style = Stroke(width = strokeW),
                        )
                    }
                },
    ) {
        // Outgoing Profile card content (uniform scale, crisp non-muddy fade out)
        Box(
            modifier =
                Modifier
                    .size(width = fromW, height = fromH)
                    .graphicsLayer {
                        val t = progress() ?: 0f
                        val f = fromRect()
                        val cur = StatsTransitionChoreography.kpiCardRect(f, toRect(), t)
                        val a = StatsTransitionChoreography.fromCardContentAlpha(t)
                        val s = lerpFloat(1f, 0.94f, 1f - a)
                        transformOrigin = TransformOrigin.Center
                        scaleX = s
                        scaleY = s
                        translationX = (cur.width - f.width) * 0.5f
                        translationY = (cur.height - f.height) * 0.5f
                        alpha = a
                    },
        ) {
            fromContent()
        }

        // Incoming Stats card content (uniform scale, crisp non-muddy fade in)
        Box(
            modifier =
                Modifier
                    .size(width = toW, height = toH)
                    .graphicsLayer {
                        val t = progress() ?: 1f
                        val dest = toRect()
                        val cur = StatsTransitionChoreography.kpiCardRect(fromRect(), dest, t)
                        val a = StatsTransitionChoreography.toCardContentAlpha(t)
                        val s = lerpFloat(0.94f, 1f, a)
                        transformOrigin = TransformOrigin.Center
                        scaleX = s
                        scaleY = s
                        translationX = (cur.width - dest.width) * 0.5f
                        translationY = (cur.height - dest.height) * 0.5f
                        alpha = a
                    },
        ) {
            toContent()
        }
    }
}

private fun lerpFloat(
    start: Float,
    end: Float,
    fraction: Float,
): Float = start + (end - start) * fraction
