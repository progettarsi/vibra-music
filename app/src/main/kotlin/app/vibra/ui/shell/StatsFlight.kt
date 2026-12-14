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
import app.vibra.ui.profile.StatsTextPolicy
import app.vibra.ui.profile.VibraStatsAnalytics
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraDisplay
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.WindowCornerPixels
import kotlin.math.max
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
}

/**
 * 0-Lookahead, 100% `graphicsLayer` spatial morph controller connecting Profile's
 * `QuickStatisticsBento` with Your Stats v2's Hero `#1` + Listening/Streak KPI tiles.
 *
 * Driven directly by [PageFlight.statsMorphProgress] so forward spring open, Back button,
 * and Predictive Back finger-scrubbing share one single progress source of truth (0 blink,
 * 0 aspect-ratio stretching, 0 Lookahead overhead on other screens).
 */
@Stable
class StatsFlightController {
    // Plain fields: updated by onGloballyPositioned during Profile/Stats scroll with ZERO snapshot churn.
    internal var profileBounds: StatsCardBounds? = null
        private set
    internal var statsBounds: StatsCardBounds? = null
        private set
    internal var profileSeed by mutableStateOf<StatsOpeningSeed?>(null)
        private set
    internal var statsSnapshot by mutableStateOf<StatsOpeningSeed?>(null)
        private set
    internal var boundWindow: IntSize = IntSize.Zero
        private set
    internal var liveAccentColor: () -> Color = { Color(0xFF7D8FC7) }

    internal var progressProvider by mutableStateOf<(() -> Float?)?>(null)
    // Only incremented when bounds update while a transition is actually attached.
    internal var activeBoundsRevision by mutableStateOf(0)
        private set

    fun publishProfileBounds(
        bounds: StatsCardBounds,
        windowSize: IntSize,
    ) {
        if (!bounds.isValid()) return
        if (profileBounds != bounds) {
            profileBounds = bounds
            if (progressProvider != null) activeBoundsRevision++
        }
        if (windowSize.width > 0 && windowSize.height > 0) {
            boundWindow = windowSize
        }
    }

    fun clearProfileBounds() {
        profileBounds = null
    }

    fun prepareOpenFromProfile(
        seed: StatsOpeningSeed,
        bounds: StatsCardBounds?,
        windowSize: IntSize,
        statusBarTopPx: Float = 0f,
        densityPx: Float = 0f,
    ) {
        profileSeed = seed
        statsSnapshot = seed
        liveAccentColor = { seed.accentColor }
        if (bounds != null && bounds.isValid()) {
            profileBounds = bounds
            boundWindow = windowSize
        }
        // Pre-seed Frame 0 target bounds from Stats' deterministic layout geometry so the overlay
        // takes over on Frame 0 with zero blink; replaced seamlessly by measured bounds on Frame 1.
        statsBounds =
            if (windowSize.width > 0 && windowSize.height > 0 && densityPx > 0f) {
                estimatedStatsBounds(
                    windowSize = windowSize,
                    statusBarTopPx = statusBarTopPx,
                    densityPx = densityPx,
                )
            } else {
                null
            }
        activeBoundsRevision++
    }

    fun publishStatsTargets(
        bounds: StatsCardBounds,
        snapshot: StatsOpeningSeed,
        windowSize: IntSize,
        accentColor: () -> Color = { snapshot.accentColor },
    ) {
        if (!bounds.isValid()) return
        val changed = statsBounds != bounds
        statsBounds = bounds
        statsSnapshot = snapshot
        liveAccentColor = accentColor
        if (boundWindow == IntSize.Zero && windowSize.width > 0 && windowSize.height > 0) {
            boundWindow = windowSize
        }
        if (changed && progressProvider != null) {
            activeBoundsRevision++
        }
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
        }
    }

    /** True when Profile's bento is currently on screen and ready to launch a morph. */
    fun canMorphForward(windowSize: IntSize): Boolean {
        val pb = profileBounds ?: return false
        return pb.isValid() &&
            pb.heroCard.bottom > 0f &&
            pb.heroCard.top < windowSize.height &&
            (boundWindow == IntSize.Zero || boundWindow == windowSize)
    }

    /** True when both Profile's bento and Stats' hero+KPI are on screen in the same orientation. */
    fun canMorphReturn(windowSize: IntSize): Boolean {
        val pb = profileBounds ?: return false
        val sb = statsBounds ?: return false
        return pb.isValid() &&
            sb.isValid() &&
            pb.heroCard.bottom > 0f &&
            pb.heroCard.top < windowSize.height &&
            sb.heroCard.bottom > 0f &&
            sb.heroCard.top < windowSize.height &&
            boundWindow == windowSize
    }

    /**
     * Single source of truth for flight visibility across [StatsFlightOverlay], Profile cards,
     * and Stats cards: returns `0f..1f` while in flight, or `null` at rest.
     */
    fun currentMorphProgress(): Float? {
        val pb = profileBounds ?: return null
        val sb = statsBounds ?: return null
        if (!pb.isValid() || !sb.isValid()) return null
        return progressProvider?.invoke()?.coerceIn(0f, 1f)
    }

    /** Draw-phase helper: hides underlying real cards on the exact same frames the overlay draws. */
    fun isFlying(): Boolean = currentMorphProgress() != null

    companion object {
        internal fun estimatedStatsBounds(
            windowSize: IntSize,
            statusBarTopPx: Float,
            densityPx: Float,
        ): StatsCardBounds {
            val gutterPx = VibraDimens.Gutter.value * densityPx
            val cardW = (windowSize.width - gutterPx * 2f).coerceAtLeast(1f)
            // Mirrors VibraStatsScreen LazyColumn: topPadding + 74dp + title(~44dp) + 16dp + segmented(44dp) + 16dp
            val heroTop = statusBarTopPx + (74f + 44f + 16f + 44f + 16f) * densityPx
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
 * `Streak`) with true hardware rounded-rect clipping (`Outline.Rounded`), single unified glass
 * surface/border, and uniform-scale inner contents (zero avatar/text aspect distortion).
 */
@Composable
internal fun StatsFlightOverlay(
    controller: StatsFlightController,
    shellOffset: () -> Offset,
    modifier: Modifier = Modifier,
) {
    // Only mount overlay while a Stats page transition is actually attached (0 cost & 0 recompositions during scroll).
    if (controller.progressProvider == null) return
    val fromSeed = controller.profileSeed ?: return
    @Suppress("UNUSED_VARIABLE")
    val revision = controller.activeBoundsRevision
    val pb = controller.profileBounds ?: return
    val sb = controller.statsBounds ?: return
    val toSeed = controller.statsSnapshot ?: fromSeed
    if (!pb.isValid() || !sb.isValid()) return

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

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .zIndex(1.6f)
                .clearAndSetSemantics {},
    ) {
        // 1. Listening KPI morphing card (zIndex = 1f)
        val fromDuration = VibraStatsAnalytics.formatCompactDuration(fromSeed.listeningMinutes)
        val toDuration = VibraStatsAnalytics.formatCompactDuration(toSeed.listeningMinutes)
        MorphingCardContainer(
            from = pb.listeningCard,
            to = sb.listeningCard,
            progress = controller::currentMorphProgress,
            shellOffset = shellOffset,
            cornerRadiusPx = cornerRadiusPx,
            surfaceColor = colors.surface,
            strokeColor = colors.surfaceStroke,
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
            from = pb.streakCard,
            to = sb.streakCard,
            progress = controller::currentMorphProgress,
            shellOffset = shellOffset,
            cornerRadiusPx = cornerRadiusPx,
            surfaceColor = colors.surface,
            strokeColor = colors.surfaceStroke,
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

        // 3. Hero #1 Artist morphing card (zIndex = 2f — rides cleanly above KPI tiles)
        MorphingCardContainer(
            from = pb.heroCard,
            to = sb.heroCard,
            progress = controller::currentMorphProgress,
            shellOffset = shellOffset,
            cornerRadiusPx = cornerRadiusPx,
            surfaceColor = colors.surface,
            strokeColor = colors.surfaceStroke,
            zIndex = 2f,
            fromContent = {
                Box(Modifier.fillMaxSize()) {
                    OrganicAccentBackdrop(
                        accentColor = { colors.accent },
                        fillAlpha = 0.05f,
                        strokeAlpha = 0.09f,
                        modifier =
                            Modifier
                                .align(Alignment.CenterEnd)
                                .requiredSize(118.dp)
                                .graphicsLayer { translationX = 32.dp.toPx() },
                    )
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OrganicArtistAvatar(
                            artworkUrl = fromSeed.topArtistThumb,
                            size = 84.dp,
                            sizePx = SmallArtworkPx,
                            entityKey = fromSeed.topArtistId ?: fromSeed.topArtistName,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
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
                                    MaterialTheme.typography.headlineSmall.copy(
                                        fontFamily = VibraDisplay,
                                        fontSize = 21.sp,
                                        lineHeight = 24.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontStyle = FontStyle.Normal,
                                        platformStyle = FlightNoFontPadding,
                                    ),
                                color = colors.accent,
                                maxLines = 1,
                                softWrap = false,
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
                }
            },
            toContent = {
                Box(Modifier.fillMaxSize()) {
                    OrganicAccentBackdrop(
                        accentColor = { controller.liveAccentColor() },
                        fillAlpha = 0.22f,
                        strokeAlpha = 0.34f,
                        modifier =
                            Modifier
                                .align(Alignment.CenterEnd)
                                .requiredSize(144.dp)
                                .graphicsLayer { translationX = 28.dp.toPx() },
                    )
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        OrganicArtistAvatar(
                            artworkUrl = toSeed.topArtistThumb ?: fromSeed.topArtistThumb,
                            size = 84.dp,
                            sizePx = SmallArtworkPx,
                            entityKey = toSeed.topArtistId ?: toSeed.topArtistName,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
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
                                            .drawBehind { drawRect(controller.liveAccentColor()) },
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
                                    MaterialTheme.typography.headlineSmall.copy(
                                        fontFamily = VibraDisplay,
                                        fontSize = 23.sp,
                                        lineHeight = 26.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontStyle = FontStyle.Normal,
                                        platformStyle = FlightNoFontPadding,
                                    ),
                                color = colors.accent,
                                maxLines = 1,
                                softWrap = false,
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
            },
        )
    }
}

/**
 * Distortion-free hardware morph container:
 * - Sized to `max(from, to)` so neither start nor destination bounds are ever truncated.
 * - Clips to the live interpolated `(curW, curH)` using `RoundedRectClip` (`Outline.Rounded`).
 * - Draws a single unified glass surface + 1 dp stroke matching `Size(curW, curH)`.
 * - Crossfades `fromContent` and `toContent` at uniform aspect scale (`scaleX == scaleY`)
 *   centered inside `(curW, curH)` so circular avatars and display text never squash or stretch.
 */
@Composable
private fun MorphingCardContainer(
    from: Rect,
    to: Rect,
    progress: () -> Float?,
    shellOffset: () -> Offset,
    cornerRadiusPx: Float,
    surfaceColor: Color,
    strokeColor: Color,
    zIndex: Float,
    fromContent: @Composable () -> Unit,
    toContent: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val hostW = with(density) { max(from.width, to.width).toDp() }
    val hostH = with(density) { max(from.height, to.height).toDp() }
    val fromW = with(density) { from.width.toDp() }
    val fromH = with(density) { from.height.toDp() }
    val toW = with(density) { to.width.toDp() }
    val toH = with(density) { to.height.toDp() }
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
                    val offset = shellOffset()
                    val left = lerpFloat(from.left, to.left, t) - offset.x
                    val top = lerpFloat(from.top, to.top, t) - offset.y
                    val curW = lerpFloat(from.width, to.width, t).coerceAtLeast(1f)
                    val curH = lerpFloat(from.height, to.height, t).coerceAtLeast(1f)
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = left
                    translationY = top
                    shape = RoundedRectClip(Rect(0f, 0f, curW, curH), corners)
                    clip = true
                    alpha = 1f
                }
                .drawWithContent {
                    val t = progress() ?: return@drawWithContent
                    val curW = lerpFloat(from.width, to.width, t).coerceAtLeast(1f)
                    val curH = lerpFloat(from.height, to.height, t).coerceAtLeast(1f)
                    val rectSize = Size(curW, curH)
                    val r = cornerRadiusPx.coerceAtMost(minOf(curW, curH) * 0.5f)
                    val cr = CornerRadius(r, r)
                    drawRoundRect(
                        color = surfaceColor,
                        topLeft = Offset.Zero,
                        size = rectSize,
                        cornerRadius = cr,
                    )
                    drawContent()
                    val strokeW = 1.dp.toPx()
                    val inset = strokeW * 0.5f
                    drawRoundRect(
                        color = strokeColor,
                        topLeft = Offset(inset, inset),
                        size = Size((curW - strokeW).coerceAtLeast(0f), (curH - strokeW).coerceAtLeast(0f)),
                        cornerRadius = CornerRadius((r - inset).coerceAtLeast(0f), (r - inset).coerceAtLeast(0f)),
                        style = Stroke(width = strokeW),
                    )
                },
    ) {
        // Outgoing Profile card content (uniform scale, zero squash)
        Box(
            modifier =
                Modifier
                    .size(width = fromW, height = fromH)
                    .graphicsLayer {
                        val t = progress() ?: 0f
                        val curW = lerpFloat(from.width, to.width, t)
                        val curH = lerpFloat(from.height, to.height, t)
                        val fitScale = minOf(curW / from.width.coerceAtLeast(1f), curH / from.height.coerceAtLeast(1f))
                        val s = lerpFloat(1f, fitScale.coerceIn(0.86f, 1.08f), t)
                        transformOrigin = TransformOrigin.Center
                        scaleX = s
                        scaleY = s
                        translationX = (curW - from.width) * 0.5f
                        translationY = (curH - from.height) * 0.5f
                        alpha = (1f - t * 1.8f).coerceIn(0f, 1f)
                    },
        ) {
            fromContent()
        }

        // Incoming Stats card content (uniform scale, zero squash)
        Box(
            modifier =
                Modifier
                    .size(width = toW, height = toH)
                    .graphicsLayer {
                        val t = progress() ?: 1f
                        val curW = lerpFloat(from.width, to.width, t)
                        val curH = lerpFloat(from.height, to.height, t)
                        val fitScale = minOf(curW / to.width.coerceAtLeast(1f), curH / to.height.coerceAtLeast(1f))
                        val s = lerpFloat(fitScale.coerceIn(0.86f, 1.04f), 1f, t)
                        transformOrigin = TransformOrigin.Center
                        scaleX = s
                        scaleY = s
                        translationX = (curW - to.width) * 0.5f
                        translationY = (curH - to.height) * 0.5f
                        alpha = ((t - 0.22f) / 0.65f).coerceIn(0f, 1f)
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
