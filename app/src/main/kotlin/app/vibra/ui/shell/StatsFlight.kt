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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.OrganicAccentBackdrop
import app.vibra.ui.components.OrganicArtistAvatar
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.compositeOverlayTint
import app.vibra.ui.profile.StatsTextPolicy
import app.vibra.ui.profile.VibraStatsAnalytics
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraDisplay
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.WindowCornerPixels
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import kotlin.math.abs
import kotlin.math.max
import moe.rukamori.archivetune.R

/**
 * Snapshot of the Profile quick-stats hero carried into Your Stats v2 so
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

/** Window-space bounds of the stats bento (`#1 Artist` hero + companion KPI tiles). */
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
            abs(heroCard.height - other.heroCard.height) <= tolerancePx
}

/**
 * Pure, symmetric C² choreography curves driving every layer of the Profile <-> Stats spatial
 * transition from a single normalized progress `t` (`0f` = Profile at rest, `1f` = Stats at rest).
 *
 * Protagonist + Staggered Bento Cascade design (DESIGN.md §6 — zero collision, zero chopped text):
 * - The `#1 Artist` Hero card is the sole spatial protagonist, smoothly expanding from Profile's
 *   left bento card (`60%`) to Stats' full-width Hero (`100%`) with a single solid avatar & title.
 * - Profile's compact right-side KPI tiles glide gently right & clear by `t = 0.32f` before the
 *   Hero widens across their column; Stats' 2-up KPI row enters only for `t >= 0.32f` right below
 *   the Hero — guaranteeing 0 pixels of overlap and 0 text-chopping on both Open and Close.
 * - Profile upper/lower clear by `t = 0.38f`; Stats chrome (`0.28..0.76`) and lower feed
 *   (`0.42..0.90`) cascade smoothly in after the protagonist settles.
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

    /** Profile compact right-side KPI tiles (`Listening` & `Streak`) alpha (`1 -> 0` over `0.00..0.32`). */
    fun profileKpiAlpha(exit: Float): Float = 1f - rangeSmooth(exit, 0f, 0.32f)

    /** Profile compact right-side KPI tiles gentle rightward exit travel (`0 -> 1` over `0.00..0.38`). */
    fun profileKpiOffsetFraction(exit: Float): Float = rangeSmooth(exit, 0f, 0.38f)

    /** Profile upper (avatar, username, blurred backdrop, TopBar) alpha (`1 -> 0` over `0.00..0.38`). */
    fun profileUpperAlpha(exit: Float): Float = 1f - rangeSmooth(exit, 0f, 0.38f)

    /** Profile upper upward travel fraction (`0 -> 1` over `0.00..0.48`). */
    fun profileUpperOffsetFraction(exit: Float): Float = rangeSmooth(exit, 0f, 0.48f)

    /** Profile lower (Library header, Pinned shelf, Playlists, Floating chips) alpha (`1 -> 0` over `0.00..0.38`). */
    fun profileLowerAlpha(exit: Float): Float = 1f - rangeSmooth(exit, 0f, 0.38f)

    /** Profile lower downward travel fraction (`0 -> 1` over `0.00..0.48`). */
    fun profileLowerOffsetFraction(exit: Float): Float = rangeSmooth(exit, 0f, 0.48f)

    /** Unified `PageFrame` solid backdrop alpha for Stats (`0 -> 1` over `0.08..0.46`). */
    fun statsBackdropAlpha(t: Float): Float = rangeSmooth(t, 0.08f, 0.46f)

    /** Stats translucent ambient bloom alpha (`0 -> 1` over `0.22..0.85`). */
    fun statsGlowAlpha(t: Float): Float = rangeSmooth(t, 0.22f, 0.85f)

    /** Stats upper chrome (TopBar, title, period segmented control) alpha (`0 -> 1` over `0.28..0.76`). */
    fun statsUpperAlpha(t: Float): Float = rangeSmooth(t, 0.28f, 0.76f)

    /** Stats upper chrome gentle downward entrance travel (`1` = offset above -> `0` = at rest). */
    fun statsUpperOffsetFraction(t: Float): Float = 1f - rangeSmooth(t, 0.20f, 0.84f)

    /** Stats 2-up KPI row (`I tuoi ascolti` & `Serie`) alpha (`0 -> 1` over `0.32..0.78`, strictly after Profile KPIs clear). */
    fun statsKpiAlpha(t: Float): Float = rangeSmooth(t, 0.32f, 0.78f)

    /** Stats 2-up KPI row upward entrance travel (`1` = offset below -> `0` = at rest). */
    fun statsKpiOffsetFraction(t: Float): Float = 1f - rangeSmooth(t, 0.26f, 0.84f)

    /** Stats lower feed (rhythm chart, top songs/artists/albums, empty state) alpha (`0 -> 1` over `0.42..0.90`). */
    fun statsLowerAlpha(t: Float): Float = rangeSmooth(t, 0.42f, 0.90f)

    /** Stats lower feed vertical entrance travel (`1` = offset below -> `0` = at rest). */
    fun statsLowerOffsetFraction(t: Float): Float = 1f - rangeSmooth(t, 0.34f, 0.94f)

    /** Cross-artist / placeholder outgoing Hero text alpha (only used when artist changed across periods). */
    fun fromCardContentAlpha(t: Float): Float = (1f - ((clamp01(t) - 0.06f) / 0.38f)).coerceIn(0f, 1f)

    /** Cross-artist / placeholder incoming Hero text alpha (only used when artist changed across periods). */
    fun toCardContentAlpha(t: Float): Float = ((clamp01(t) - 0.20f) / 0.38f).coerceIn(0f, 1f)

    /** Surface tint & stroke interpolation factor (`0` = Profile neutral glass, `1` = Stats tinted glass). */
    fun cardSurfaceFraction(t: Float): Float = smootherstep(t)

    /** Organic accent cookie bloom inside the Hero card (stays subtle while narrow, blooms as Hero widens). */
    fun heroAccentBloomAlpha(t: Float): Float = lerpFloat(0.24f, 1f, rangeSmooth(t, 0.30f, 0.90f))

    /** Horizontal shift of `Il tuo #1` opening space BEFORE the accent dot fades in (0 overlap). */
    fun heroEyebrowShift(t: Float): Float = rangeSmooth(t, 0.16f, 0.56f)

    /** Accent dot reveal next to `Il tuo #1` strictly after the eyebrow has cleared its slot (`0.38..0.78`). */
    fun heroDotAlpha(t: Float): Float = rangeSmooth(t, 0.38f, 0.78f)

    /** Exact Profile-width ellipsized artist name alpha (`1` at `t=0`, clears by `0.18` before full suffix enters). */
    fun heroCompactTitleAlpha(t: Float): Float = 1f - rangeSmooth(t, 0.06f, 0.18f)

    /** Full Stats-width artist name alpha (`0` at `t=0`, enters `0.16..0.28` — zero `...`/`nk` overlap). */
    fun heroFullTitleAlpha(t: Float): Float = rangeSmooth(t, 0.16f, 0.28f)

    /** Smooth C² Hero card geometry at `t` (zero linear kinks, zero overlap with retreating KPIs). */
    fun heroCardRect(
        from: Rect,
        to: Rect,
        t: Float,
    ): Rect {
        val ct = clamp01(t)
        // Slight delay on width expansion lets Profile's right-side KPIs glide cleanly out of the way.
        val left = lerpFloat(from.left, to.left, ct)
        val top = lerpFloat(from.top, to.top, ct)
        val right = lerpFloat(from.right, to.right, rangeSmooth(ct, 0.02f, 0.94f))
        val bottom = lerpFloat(from.bottom, to.bottom, ct)
        return Rect(left, top, right, bottom)
    }
}

private data class StatsLayoutSignature(
    val windowSize: IntSize,
    val statusBarTopPx: Float,
    val densityPx: Float,
    val fontScale: Float,
)

/**
 * 0-Lookahead, 100% `graphicsLayer` spatial morph controller connecting Profile's `#1 Artist`
 * card with Your Stats v2's Hero `#1` card while coordinating the surrounding staggered Bento
 * cascade across forward open, Back button, and Predictive Back finger-scrubbing.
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
    internal var morphEnabled: Boolean = true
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

    // Only bumped when Hero WIDTH or HEIGHT changes significantly while mounted.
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
            boundWindow = windowSize
        }
        if (!morphEnabled || !canMorphForward(windowSize)) {
            pendingInitialProgress = null
            isFlightMounted = false
            return
        }
        val signature =
            if (windowSize.width > 0 && windowSize.height > 0 && densityPx > 0f) {
                StatsLayoutSignature(windowSize, statusBarTopPx, densityPx, fontScale)
            } else {
                null
            }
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
        if (profileBounds != null && statsBounds != null) {
            pendingInitialProgress = 0f
            isFlightMounted = true
            activeSizeRevision++
        }
    }

    internal fun cancelFlight() {
        pendingInitialProgress = null
        isFlightMounted = false
    }

    internal fun onWindowSizeChanged(windowSize: IntSize) {
        if (windowSize.width <= 0 || windowSize.height <= 0) return
        if (boundWindow != IntSize.Zero && boundWindow != windowSize) {
            profileBounds = null
            statsBounds = null
            lastMeasuredStatsBounds = null
            lastMeasuredSignature = null
            boundWindow = windowSize
            cancelFlight()
        }
    }

    internal fun onForwardStarted(statsEntryId: String) {
        activeStatsEntryId = statsEntryId
        if (morphEnabled && profileBounds != null && statsBounds != null) {
            pendingInitialProgress = 0f
            isFlightMounted = true
        } else {
            cancelFlight()
        }
    }

    internal fun onReturnStarted(statsEntryId: String) {
        activeStatsEntryId = statsEntryId
        if (morphEnabled && profileBounds != null && statsBounds != null) {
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
        val pb = profileBounds ?: return false
        return pb.isValid() &&
            pb.heroCard.bottom > 0f &&
            pb.heroCard.top < windowSize.height &&
            (boundWindow == IntSize.Zero || boundWindow == windowSize)
    }

    /** True when both Profile's bento and Stats' hero+KPI are on screen in the same orientation. */
    fun canMorphReturn(windowSize: IntSize): Boolean {
        if (!morphEnabled) return false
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
     * Single source of truth for flight visibility across [StatsFlightOverlay], Profile Hero,
     * and Stats Hero: returns `0f..1f` while in flight, or `null` at rest.
     */
    fun currentMorphProgress(): Float? {
        if (!morphEnabled || !isFlightMounted) return null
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

    /** Draw-phase helper: hides underlying real Hero cards on the exact same frames the overlay draws. */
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
 * Ultra-light draw-only overlay flying the sole spatial protagonist (`#1 Artist` Hero card)
 * smoothly between Profile's `QuickStatisticsBento` and Your Stats v2's full-width Hero `#1`
 * while surrounding KPI tiles and sections cascade cleanly without ever colliding.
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
    val heroEyebrowLabel =
        StatsTextPolicy.heroEyebrow(
            badgeLabel = stringResource(R.string.vibra_stats_number_one),
            titleLabel = stringResource(R.string.vibra_profile_your_number_one),
        )

    // Exact opaque composited surface match at t=0 (Profile card) and t=1 (Stats accent-tinted card).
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

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .clearAndSetSemantics {},
    ) {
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
        )
    }
}

/**
 * Single-protagonist Hero `#1 Artist` morph card:
 * - Renders ONE solid `OrganicArtistAvatar(84.dp)` and (when artist matches) ONE single text
 *   column that smoothly scales and reveals the full artist name as the card widens — zero text
 *   doubling, zero ghosting, zero crossfade muddiness.
 * - Keeps the right-edge `OrganicAccentBackdrop` subtle while narrow and blooms cleanly once wide.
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
    val fromGapX = with(density) { 12.dp.toPx() }
    val toGapX = with(density) { 14.dp.toPx() }
    val dotSlotPx = with(density) { 14.dp.toPx() } // 8 dp dot + 6 dp gap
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
    val sameTextIdentity =
        !isFromPlaceholder &&
            !isToPlaceholder &&
            fromSeed.topArtistName == toSeed.topArtistName &&
            fromSeed.topArtistMinutes == toSeed.topArtistMinutes

    Box(
        modifier =
            Modifier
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
        // Unified organic accent backdrop: stays subtle while card is narrow, blooms cleanly when wide.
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
                        val s = lerpFloat(backdropFromScale, 1f, t)
                        transformOrigin = TransformOrigin.Center
                        scaleX = s
                        scaleY = s
                        translationX = cur.width - lerpFloat(backdropFromRightInsetPx, backdropToRightInsetPx, t)
                        translationY = (cur.height - backdropBaseSizePx) * 0.5f
                        alpha = StatsTransitionChoreography.heroAccentBloomAlpha(t)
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

        if (sameTextIdentity) {
            // Single shared text column: ZERO doubled/ghosted text, smoothly scales 21sp -> 23sp
            // and clips strictly inside the live inner right padding as the card widens to 100%.
            Box(
                modifier =
                    Modifier
                        .size(width = toW, height = toH)
                        .graphicsLayer {
                            val t = progress() ?: 1f
                            val dest = toRect()
                            val cur = StatsTransitionChoreography.heroCardRect(fromRect(), dest, t)
                            // Align left edge of text column to live (padX + avatar + gapX).
                            val targetTextLeft = toPadX + avatarSizePx + toGapX
                            val curTextLeft = lerpFloat(fromPadX + avatarSizePx + fromGapX, targetTextLeft, t)
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            translationX = curTextLeft - targetTextLeft
                            translationY = (cur.height - dest.height) * 0.5f
                        }
                        .drawWithContent {
                            val t = progress() ?: 1f
                            val cur = StatsTransitionChoreography.heroCardRect(fromRect(), toRect(), t)
                            val targetTextLeft = toPadX + avatarSizePx + toGapX
                            val curTextLeft = lerpFloat(fromPadX + avatarSizePx + fromGapX, targetTextLeft, t)
                            val shiftX = curTextLeft - targetTextLeft
                            val rightPad = lerpFloat(fromPadX, toPadX, t)
                            val clipRightLocal = (cur.width - rightPad - shiftX).coerceAtLeast(0f)
                            clipRect(left = 0f, top = 0f, right = clipRightLocal, bottom = size.height) {
                                this@drawWithContent.drawContent()
                            }
                        },
                contentAlignment = Alignment.CenterStart,
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(start = 16.dp + avatarSize + 14.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                ) {
                    Box(contentAlignment = Alignment.CenterStart) {
                        Box(
                            modifier =
                                Modifier
                                    .size(8.dp)
                                    .graphicsLayer {
                                        val dotA = StatsTransitionChoreography.heroDotAlpha(progress() ?: 1f)
                                        alpha = dotA
                                        val s = 0.5f + 0.5f * dotA
                                        scaleX = s
                                        scaleY = s
                                    }
                                    .clip(CircleShape)
                                    .drawBehind { drawRect(liveAccentColor()) },
                        )
                        Text(
                            text = heroEyebrowLabel,
                            style =
                                MaterialTheme.typography.labelMedium.copy(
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
                            modifier =
                                Modifier.graphicsLayer {
                                    val t = progress() ?: 1f
                                    val shift = StatsTransitionChoreography.heroEyebrowShift(t)
                                    translationX = dotSlotPx * shift
                                    translationY = -1.dp.toPx() * t
                                },
                        )
                    }
                    val fromTextMaxW = (fromW - 120.dp).coerceAtLeast(1.dp)
                    val artistBaseStyle =
                        MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = VibraDisplay,
                            fontSize = 21.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Bold,
                            fontStyle = FontStyle.Normal,
                            platformStyle = FlightNoFontPadding,
                        )
                    val textMeasurer = rememberTextMeasurer()
                    val ellipsisWidthPx =
                        remember(artistBaseStyle) {
                            textMeasurer.measure("\u2026", style = artistBaseStyle).size.width.toFloat()
                        }
                    var ellipsisSplitPx by remember(toSeed.topArtistName, fromTextMaxW) {
                        mutableFloatStateOf(Float.POSITIVE_INFINITY)
                    }
                    // Prefix-clipped solid artist name: the shared prefix ("Daft Pu") stays 100%
                    // opaque white on EVERY single frame (zero blink/dimming), while ONLY the
                    // ellipsized tail ("…") cleanly swaps with the revealed suffix ("nk").
                    Box(
                        modifier =
                            Modifier.graphicsLayer {
                                val t = progress() ?: 1f
                                val s = lerpFloat(1f, 23f / 21f, StatsTransitionChoreography.smootherstep(t))
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                scaleX = s
                                scaleY = s
                            },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        // Layer 1: Shared prefix (0..ellipsisSplitPx), ALWAYS alpha = 1f (never blinks!).
                        Text(
                            text = toSeed.topArtistName,
                            style = artistBaseStyle,
                            color = colors.accent,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier.drawWithContent {
                                    val split = ellipsisSplitPx
                                    if (split.isFinite()) {
                                        clipRect(left = 0f, top = 0f, right = split, bottom = size.height) {
                                            this@drawWithContent.drawContent()
                                        }
                                    } else {
                                        drawContent()
                                    }
                                },
                        )
                        // Layer 2: Revealed full-name suffix (x >= ellipsisSplitPx), fades 0 -> 1 as card widens.
                        Text(
                            text = toSeed.topArtistName,
                            style = artistBaseStyle,
                            color = colors.accent,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier
                                    .graphicsLayer {
                                        alpha = StatsTransitionChoreography.heroFullTitleAlpha(progress() ?: 1f)
                                    }
                                    .drawWithContent {
                                        val split = ellipsisSplitPx
                                        if (split.isFinite()) {
                                            clipRect(left = split, top = 0f, right = size.width, bottom = size.height) {
                                                this@drawWithContent.drawContent()
                                            }
                                        }
                                    },
                        )
                        // Layer 3: Compact Profile ellipsis tail (x >= ellipsisSplitPx), 1 at t=0, clears cleanly.
                        Text(
                            text = toSeed.topArtistName,
                            style = artistBaseStyle,
                            color = colors.accent,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { layout ->
                                if (layout.lineCount > 0 && layout.isLineEllipsized(0)) {
                                    ellipsisSplitPx =
                                        (layout.getLineRight(0) - ellipsisWidthPx).coerceAtLeast(0f)
                                } else {
                                    ellipsisSplitPx = Float.POSITIVE_INFINITY
                                }
                            },
                            modifier =
                                Modifier
                                    .widthIn(max = fromTextMaxW)
                                    .graphicsLayer {
                                        alpha = StatsTransitionChoreography.heroCompactTitleAlpha(progress() ?: 1f)
                                    }
                                    .drawWithContent {
                                        val split = ellipsisSplitPx
                                        if (split.isFinite()) {
                                            clipRect(left = split, top = 0f, right = size.width, bottom = size.height) {
                                                this@drawWithContent.drawContent()
                                            }
                                        }
                                    },
                        )
                    }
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
                            modifier =
                                Modifier.graphicsLayer {
                                    val t = progress() ?: 1f
                                    translationY = 1.dp.toPx() * t
                                },
                        )
                    }
                }
            }
        } else {
            // Cross-artist / placeholder fallback (when user switched period to a different #1 artist before closing)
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
}

private fun lerpFloat(
    start: Float,
    end: Float,
    fraction: Float,
): Float = start + (end - start) * fraction
