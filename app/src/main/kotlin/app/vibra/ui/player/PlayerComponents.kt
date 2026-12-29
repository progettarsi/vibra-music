/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.player

import androidx.annotation.DrawableRes
import moe.rukamori.archivetune.db.entities.needsRemoteFetch
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable as foundationClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.toPath
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import app.vibra.domain.playback.PlaybackFacade
import app.vibra.ui.components.ArtworkAccent
import app.vibra.ui.components.MarqueeScroll
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.SleepTimerPanelState
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.rememberRealBlurEnabled
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.detail.blurBleedFor
import app.vibra.ui.detail.cachedDetailBlurEffect
import app.vibra.ui.components.vibraDamageBoundary
import app.vibra.ui.detail.VibraAutoDjBlurCrossfade
import app.vibra.ui.detail.VibraRevealTokens
import app.vibra.ui.detail.vibraUnboundedBlurLayer
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.LocalPlaybackSpin
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.clickable
import app.vibra.ui.motion.compensateDurationMillis
import app.vibra.ui.motion.interactiveSurface
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import dagger.hilt.android.EntryPointAccessors
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.LyricsEntity
import moe.rukamori.archivetune.lyrics.LyricsEntry
import moe.rukamori.archivetune.lyrics.LyricsUtils
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.SleepTimer

/** Unified Noir frosted glass tokens for the Player, Queue, and Lyrics (aligned 1:1 to DESIGN.md §7). */
internal object PlayerGlassTokens {
    val Surface = VibraNoir.Surface // #171717 @ 60%
    val TappedSurface = VibraNoir.TappedSurface // #1F1F1F @ 60%
    val SurfaceStrong = VibraNoir.SurfaceFallback
    val CardSurface = VibraNoir.Surface // #171717 @ 60%
    val Stroke = VibraNoir.SurfaceStroke // #FFFFFF @ 10%
    val MutedInk = Color.White.copy(alpha = 0.68f)
    val SecondaryInk = Color.White.copy(alpha = 0.56f)
}

/**
 * Circular Noir glass button for the redesigned Player (TopBar, Transport, Bottom Row, Queue actions).
 * Keeps its unified 20 dp real Haze glass surface ([vibraGlassSurface]) in both inactive and active
 * states, transitioning only the icon tint smoothly to the cover's [accent] color when [active] is true.
 */
@Composable
internal fun PlayerCircleButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 54.dp,
    iconSize: Dp = 22.dp,
    accent: ArtworkAccent = LocalPlayerAccent.current,
    activeIconTint: Color? = null,
    inactiveContainer: Color = PlayerGlassTokens.Surface,
    useRealBlur: Boolean = true,
    role: VibraGlassRole = VibraGlassRole.Chrome,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = VibraMotion.press(),
        label = "playerCircleScale",
    )
    val contentColor by animateColorAsState(
        targetValue = if (active) (activeIconTint ?: accent.color) else Color.White,
        animationSpec = Liquid.effects(),
        label = "playerCircleInk",
    )
    val baseGlassMod =
        if (role == VibraGlassRole.Content) {
            val vibraColors = VibraTheme.colors
            val isDefaultInactive = inactiveContainer == PlayerGlassTokens.Surface
            if (useRealBlur) {
                val contentTint =
                    when {
                        pressed -> vibraColors.contentGlassTapped
                        isDefaultInactive -> Color.Unspecified
                        else -> inactiveContainer
                    }
                Modifier.vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = contentTint,
                    strokeColor = PlayerGlassTokens.Stroke,
                    role = VibraGlassRole.Content,
                )
            } else {
                val screenTint = LocalVibraContentSurfaceTint.current
                val baseFill =
                    when {
                        pressed -> vibraColors.contentGlassTapped
                        isDefaultInactive -> vibraColors.contentGlassFallback
                        else -> inactiveContainer
                    }
                val resolvedFill = resolveContentGlassColor(baseFill, screenTint)
                Modifier.vibraGlassCard(
                    shape = CircleShape,
                    fill = resolvedFill,
                    stroke = PlayerGlassTokens.Stroke,
                    enableSharedBlur = false,
                )
            }
        } else {
            val glassFill = if (pressed) PlayerGlassTokens.TappedSurface else inactiveContainer
            if (useRealBlur) {
                Modifier.vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = glassFill,
                    strokeColor = PlayerGlassTokens.Stroke,
                )
            } else {
                Modifier.vibraGlassCard(
                    shape = CircleShape,
                    fill = glassFill,
                    stroke = PlayerGlassTokens.Stroke,
                )
            }
        }
    Box(
        modifier =
            modifier
                .size(size)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                    alpha = if (enabled) 1f else 0.42f
                }.then(baseGlassMod)
                .foundationClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ).semantics {
                    this.contentDescription = contentDescription
                    if (active) selected = true
                },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(iconSize),
        )
    }
}

internal val PlayerTopBarHeight = 46.dp
internal val PlayerTopBarVerticalPadding = 10.dp
internal val PlayerTopBarTotalHeight = PlayerTopBarHeight + PlayerTopBarVerticalPadding * 2

/**
 * Pure, JVM-testable mutually-exclusive handoff between the Player's rising title block and the
 * TopBar's centered `[cover + track title]` during Lyrics open/close (`0f..1f`).
 *
 * Invariant: `flyingTitleAlpha(p) * topBarTitleAlpha(p) == 0f` for every `p in 0f..1f` so two
 * copies of the song title can NEVER appear simultaneously in the TopBar.
 */
internal object LyricsTitleTransitionMath {
    const val FLYING_TITLE_FADE_START: Float = 0.16f
    const val FLYING_TITLE_FADE_END: Float = 0.48f
    const val TOPBAR_TITLE_FADE_START: Float = 0.52f
    const val TOPBAR_TITLE_FADE_END: Float = 0.90f

    fun flyingTitleAlpha(lyricsProgress: Float): Float {
        val p = lyricsProgress.coerceIn(0f, 1f)
        if (p <= FLYING_TITLE_FADE_START) return 1f
        if (p >= FLYING_TITLE_FADE_END) return 0f
        val t = (p - FLYING_TITLE_FADE_START) / (FLYING_TITLE_FADE_END - FLYING_TITLE_FADE_START)
        return 1f - smootherstep(t)
    }

    fun topBarTitleAlpha(lyricsProgress: Float): Float {
        val p = lyricsProgress.coerceIn(0f, 1f)
        if (p <= TOPBAR_TITLE_FADE_START) return 0f
        if (p >= TOPBAR_TITLE_FADE_END) return 1f
        val t = (p - TOPBAR_TITLE_FADE_START) / (TOPBAR_TITLE_FADE_END - TOPBAR_TITLE_FADE_START)
        return smootherstep(t)
    }
}

/**
 * Single persistent 3-slot Noir glass TopBar shared across the Player, Queue, and Lyrics:
 * - Left: a 46 dp circle with a downward chevron on the main Player that smoothly expands
 *   horizontally into the `< Back` glass pill while rotating the chevron 90° when opening
 *   either Lyrics or Queue (and reverses continuously on close/drag).
 * - Center: contextual title (`Queue` or `[28 dp cover + track title]` for Lyrics), hidden on
 *   the main Player and optically centered inside the safe space between left and right slots.
 * - Right: stationary 46 dp `⋯` glass circle button that stays fixed in place while dispatching
 *   contextual options for the active screen (Player / Queue / Lyrics).
 */
@Composable
internal fun PlayerUnifiedTopBar(
    contentAlpha: () -> Float,
    lyricsProgress: () -> Float,
    queueProgress: () -> Float,
    lyricsVisible: Boolean,
    queueOpen: Boolean,
    trackTitle: String,
    trackArtworkUrl: String?,
    onLeftClick: () -> Unit,
    onMoreClick: () -> Unit,
    trackId: String? = null,
    titleScroll: MarqueeScroll? = null,
    moreButtonModifier: Modifier = Modifier,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val expandProgress = { maxOf(lyricsProgress(), queueProgress()).coerceIn(0f, 1f) }
    val showLyricsCenter by remember(lyricsVisible) {
        derivedStateOf { lyricsVisible || lyricsProgress() > 0.001f }
    }
    val showQueueCenter by remember(queueOpen) {
        derivedStateOf { queueOpen || queueProgress() > 0.001f }
    }
    val leftContentDescription =
        stringResource(if (lyricsVisible || queueOpen) R.string.vibra_back else R.string.vibra_close_player)
    val moreContentDescription =
        stringResource(if (lyricsVisible) R.string.more_options else R.string.vibra_more)

    Layout(
        modifier =
            modifier
                .fillMaxWidth()
                .stableStatusBarsPadding()
                .padding(horizontal = VibraDimens.Gutter, vertical = PlayerTopBarVerticalPadding)
                .height(PlayerTopBarHeight)
                .graphicsLayer { alpha = contentAlpha().coerceIn(0f, 1f) },
        content = {
            PlayerTopBarMorphButton(
                expandProgress = expandProgress,
                contentDescription = leftContentDescription,
                onClick = {
                    haptics.press()
                    onLeftClick()
                },
                modifier = Modifier.layoutId("left"),
            )

            Box(
                modifier = Modifier.layoutId("center"),
                contentAlignment = Alignment.Center,
            ) {
                if (showLyricsCenter) {
                    Row(
                        modifier =
                            Modifier.graphicsLayer {
                                val p = LyricsTitleTransitionMath.topBarTitleAlpha(lyricsProgress())
                                alpha = p
                                translationY = (1f - p) * 8.dp.toPx()
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (trackArtworkUrl != null) {
                            VibraArtwork(
                                url = trackArtworkUrl,
                                shape = app.vibra.ui.theme.adaptiveRoundedCornerShape(8.dp),
                                sizePx = SmallArtworkPx,
                                entityKey = trackId,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                        VibraMarquee(
                            text = trackTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            scroll = titleScroll,
                            follow = titleScroll != null,
                            driveWhenIdle = true,
                            paused = { lyricsProgress() < 0.05f },
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                }
                if (showQueueCenter) {
                    VibraMarquee(
                        text = stringResource(R.string.vibra_queue_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        paused = { queueProgress() < 0.05f },
                        modifier =
                            Modifier
                                .graphicsLayer {
                                    val p = smootherstep(((queueProgress() - 0.14f) / 0.58f).coerceIn(0f, 1f))
                                    alpha = p
                                    translationY = -(1f - p) * 10.dp.toPx()
                                }.semantics { heading() },
                    )
                }
            }

            PlayerCircleButton(
                icon = VibraIcons.MenuDots,
                contentDescription = moreContentDescription,
                onClick = {
                    haptics.press()
                    onMoreClick()
                },
                size = PlayerTopBarHeight,
                iconSize = 20.dp,
                modifier = Modifier.layoutId("right").then(moreButtonModifier),
            )
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val left = measurables.first { it.layoutId == "left" }.measure(loose)
        val right = measurables.first { it.layoutId == "right" }.measure(loose)
        val gapPx = 12.dp.roundToPx()
        val totalW = constraints.maxWidth
        val minCenterX = left.width + gapPx
        val maxCenterX = totalW - right.width - gapPx
        val maxCenterW = (maxCenterX - minCenterX).coerceAtLeast(0)
        val center = measurables.first { it.layoutId == "center" }.measure(loose.copy(maxWidth = maxCenterW))
        val barH = constraints.maxHeight
        layout(totalW, barH) {
            left.placeRelative(0, (barH - left.height) / 2)
            right.placeRelative(totalW - right.width, (barH - right.height) / 2)
            if (center.width > 0) {
                val idealX = (totalW - center.width) / 2
                val maxX = (maxCenterX - center.width).coerceAtLeast(minCenterX)
                center.placeRelative(idealX.coerceIn(minCenterX, maxX), (barH - center.height) / 2)
            }
        }
    }
}

/**
 * Morphing left TopBar button for the Player:
 * - `expandProgress == 0f`: 46 dp Noir glass circle with downward chevron (`⌄`)
 * - `expandProgress == 1f`: 46 dp Noir glass pill (`< Back`) with chevron rotated 90° clockwise
 * Driven purely in Layout + graphicsLayer phases (zero recompositions per frame).
 */
@Composable
private fun PlayerTopBarMorphButton(
    expandProgress: () -> Float,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = VibraMotion.press(),
        label = "playerTopBarMorphScale",
    )
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val targetRotation = if (isRtl) -90f else 90f

    Layout(
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }.vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = if (pressed) PlayerGlassTokens.TappedSurface else PlayerGlassTokens.Surface,
                    strokeColor = PlayerGlassTokens.Stroke,
                ).foundationClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ).semantics { this.contentDescription = contentDescription },
        content = {
            Icon(
                painter = painterResource(VibraIcons.ChevronDown),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.layoutId("icon").size(22.dp),
            )
            Text(
                text = stringResource(R.string.vibra_back),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier.layoutId("label"),
            )
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val iconPlaceable = measurables.first { it.layoutId == "icon" }.measure(loose)
        val labelPlaceable = measurables.first { it.layoutId == "label" }.measure(loose)

        val t = expandProgress().coerceIn(0f, 1f)
        val barH = PlayerTopBarHeight.roundToPx()
        val compactW = barH.toFloat()
        val startPad = 10.dp.toPx()
        val gap = 4.dp.toPx()
        val endPad = 16.dp.toPx()
        val expandedW = (startPad + iconPlaceable.width + gap + labelPlaceable.width + endPad).coerceAtLeast(compactW)
        val curW = lerp(compactW, expandedW, t).roundToInt().coerceAtLeast(barH)

        val iconCompactX = (compactW - iconPlaceable.width) * 0.5f
        val iconX = lerp(iconCompactX, startPad, t).roundToInt()
        val iconY = (barH - iconPlaceable.height) / 2
        val iconScale = lerp(1f, 18f / 22f, t)
        val iconRotation = targetRotation * t

        val labelX = (iconX + iconPlaceable.width + gap).roundToInt()
        val labelY = (barH - labelPlaceable.height) / 2
        val labelAlpha = smootherstep(((t - 0.25f) / 0.55f).coerceIn(0f, 1f))

        layout(curW, barH) {
            iconPlaceable.placeRelativeWithLayer(iconX, iconY) {
                rotationZ = iconRotation
                scaleX = iconScale
                scaleY = iconScale
            }
            if (labelAlpha > 0.005f) {
                labelPlaceable.placeRelativeWithLayer(labelX, labelY) {
                    alpha = labelAlpha
                }
            }
        }
    }
}

/**
 * Compact 3-slot Noir glass top bar shared by Lyrics and Queue sub-screens inside the Player:
 * - Left: `< Back` glass pill with unified 20 dp real background blur
 * - Center: optional 28 dp rounded cover + title (or centered "Queue" label)
 * - Right: `⋯` glass circle button with unified 20 dp real background blur
 */
@Composable
internal fun PlayerSubScreenTopBar(
    onBack: () -> Unit,
    title: String,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    artworkUrl: String? = null,
    titleScroll: MarqueeScroll? = null,
    moreContentDescription: String = stringResource(R.string.vibra_more),
) {
    val haptics = rememberVibraHaptics()
    val backInteraction = remember { MutableInteractionSource() }
    val backPressed by backInteraction.collectIsPressedAsState()
    val backScale by animateFloatAsState(
        targetValue = if (backPressed) 0.94f else 1f,
        animationSpec = VibraMotion.press(),
        label = "playerBackScale",
    )
    Layout(
        modifier =
            modifier
                .fillMaxWidth()
                .stableStatusBarsPadding()
                .padding(horizontal = VibraDimens.Gutter, vertical = 10.dp)
                .height(46.dp),
        content = {
            Row(
                modifier =
                    Modifier
                        .layoutId("left")
                        .height(46.dp)
                        .graphicsLayer {
                            scaleX = backScale
                            scaleY = backScale
                        }.vibraGlassSurface(
                            shape = CircleShape,
                            blurRadius = VibraBlurTokens.SurfaceBlur,
                            tint = if (backPressed) PlayerGlassTokens.TappedSurface else PlayerGlassTokens.Surface,
                            strokeColor = PlayerGlassTokens.Stroke,
                        ).foundationClickable(
                            interactionSource = backInteraction,
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                haptics.press()
                                onBack()
                            },
                        ).padding(start = 12.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(VibraIcons.Back),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.vibra_back),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                )
            }

            Row(
                modifier = Modifier.layoutId("center"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (artworkUrl != null) {
                    VibraArtwork(
                        url = artworkUrl,
                        shape = app.vibra.ui.theme.adaptiveRoundedCornerShape(8.dp),
                        sizePx = SmallArtworkPx,
                        modifier = Modifier.size(28.dp),
                    )
                }
                VibraMarquee(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    scroll = titleScroll,
                    follow = titleScroll != null,
                    driveWhenIdle = true,
                    modifier = Modifier.semantics { heading() },
                )
            }

            PlayerCircleButton(
                icon = VibraIcons.MenuDots,
                contentDescription = moreContentDescription,
                onClick = {
                    haptics.press()
                    onMoreClick()
                },
                size = 46.dp,
                iconSize = 20.dp,
                modifier = Modifier.layoutId("right"),
            )
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val left = measurables.first { it.layoutId == "left" }.measure(loose)
        val right = measurables.first { it.layoutId == "right" }.measure(loose)
        val gapPx = 12.dp.roundToPx()
        val totalW = constraints.maxWidth
        val minCenterX = left.width + gapPx
        val maxCenterX = totalW - right.width - gapPx
        val maxCenterW = (maxCenterX - minCenterX).coerceAtLeast(0)
        val center = measurables.first { it.layoutId == "center" }.measure(loose.copy(maxWidth = maxCenterW))
        val barH = constraints.maxHeight
        layout(totalW, barH) {
            left.placeRelative(0, (barH - left.height) / 2)
            right.placeRelative(totalW - right.width, (barH - right.height) / 2)
            if (center.width > 0) {
                val idealX = (totalW - center.width) / 2
                val maxX = (maxCenterX - center.width).coerceAtLeast(minCenterX)
                center.placeRelative(idealX.coerceIn(minCenterX, maxX), (barH - center.height) / 2)
            }
        }
    }
}

/**
 * Single-line live synced lyrics preview (or "Show lyrics" trigger for unsynced lyrics) sitting
 * directly under the artist name on the main Player. A compact three-dot indicator occupies the
 * slot while lyrics are being fetched; unavailable lyrics leave it at 0 dp. When lyrics arrive,
 * the slot reveals them with fade + blur + upward rise matching [app.vibra.ui.detail.VibraBlurReveal].
 */
@Composable
internal fun LiveLyricsPreviewRow(
    metadata: MediaMetadata,
    connection: PlaybackFacade,
    active: () -> Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    topSpacing: Dp = 6.dp,
) {
    val context = LocalContext.current
    val database = LocalDatabase.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestActive by rememberUpdatedState(active)
    val entryPoint =
        remember(context) {
            EntryPointAccessors.fromApplication(
                context.applicationContext,
                moe.rukamori.archivetune.di.LyricsHelperEntryPoint::class.java,
            )
        }
    val lyricsHelper = remember(entryPoint) { entryPoint.lyricsHelper() }
    val sponsorBlockController = remember(entryPoint) { entryPoint.sponsorBlockPlaybackController() }
    val activeSponsorBlock by sponsorBlockController.activeSegments.collectAsStateWithLifecycle()
    val sponsorBlockTimeline =
        remember(metadata.id, activeSponsorBlock) {
            if (activeSponsorBlock.mediaId == metadata.id && activeSponsorBlock.segments.isNotEmpty()) {
                app.vibra.lyrics.SponsorBlockLyricsTimeline.from(activeSponsorBlock.segments)
            } else {
                app.vibra.lyrics.SponsorBlockLyricsTimeline.Empty
            }
        }

    var parsedEntries by remember(metadata.id) { mutableStateOf<List<LyricsEntry>>(emptyList()) }
    var syncOffsetMs by remember(metadata.id) { mutableIntStateOf(0) }
    var hasUnsyncedLyrics by remember(metadata.id) { mutableStateOf(false) }
    var isLoadingLyrics by remember(metadata.id) { mutableStateOf(false) }
    var dbResolved by remember(metadata.id) { mutableStateOf(metadata.isPodcast) }
    var retriedInvalidCache by remember(metadata.id) { mutableStateOf(false) }

    LaunchedEffect(metadata.id) {
        if (metadata.isPodcast) {
            parsedEntries = emptyList()
            hasUnsyncedLyrics = false
            isLoadingLyrics = false
            dbResolved = true
            return@LaunchedEffect
        }
        val artistsStr = metadata.artists.joinToString { it.name }
        val albumTitle = metadata.album?.title
        database.lyrics(metadata.id).collectLatest { entity ->
            if (entity.needsRemoteFetch()) {
                parsedEntries = emptyList()
                hasUnsyncedLyrics = false
                // Lazily fetch lyrics in the background once the player is open.
                snapshotFlow { latestActive() }.first { it }
                isLoadingLyrics = true
                dbResolved = true
                try {
                    val fetched = withContext(Dispatchers.IO) { lyricsHelper.getFetchedLyrics(metadata) }
                    if (fetched.shouldPersist) {
                        withContext(Dispatchers.IO) {
                            database.query { saveFetchedLyrics(id = metadata.id, lyrics = fetched.lyrics) }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                } finally {
                    isLoadingLyrics = false
                }
                return@collectLatest
            }
            val raw = entity?.lyrics.orEmpty()
            syncOffsetMs = entity?.syncOffsetMs ?: 0
            if (raw.isBlank() || raw == LyricsEntity.LYRICS_NOT_FOUND) {
                parsedEntries = emptyList()
                hasUnsyncedLyrics = false
                isLoadingLyrics = false
                dbResolved = true
                return@collectLatest
            }
            val validForTrack =
                withContext(Dispatchers.Default) {
                    LyricsUtils.isValidLyricsForTrack(raw, metadata.title, artistsStr, albumTitle)
                }
            if (!validForTrack) {
                parsedEntries = emptyList()
                hasUnsyncedLyrics = false
                if (!retriedInvalidCache) {
                    retriedInvalidCache = true
                    snapshotFlow { latestActive() }.first { it }
                    isLoadingLyrics = true
                    dbResolved = true
                    try {
                        val fetched =
                            withContext(Dispatchers.IO) {
                                lyricsHelper.getFetchedLyrics(metadata, forceRefresh = true)
                            }
                        val toPersist =
                            if (fetched.shouldPersist) fetched.lyrics else LyricsEntity.LYRICS_NOT_FOUND
                        withContext(Dispatchers.IO) {
                            database.query { saveFetchedLyrics(id = metadata.id, lyrics = toPersist) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    } finally {
                        isLoadingLyrics = false
                    }
                } else {
                    dbResolved = true
                }
                return@collectLatest
            }
            val playerDurationMs =
                if (!connection.isDisposed) {
                    connection.player.duration.takeIf { it > 0L && it != androidx.media3.common.C.TIME_UNSET } ?: 0L
                } else {
                    0L
                }
            val songDurationMs = metadata.duration.takeIf { it > 0 }?.times(1000L) ?: playerDurationMs
            val trimmedRaw = raw.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            val (synced, hasPlain) =
                withContext(Dispatchers.Default) {
                    when {
                        LyricsUtils.isTtml(trimmedRaw) -> {
                            val vocal =
                                runCatching { LyricsUtils.parseTtml(trimmedRaw) }
                                    .getOrElse { emptyList() }
                                    .filter { it.text.isNotBlank() && !it.isInstrumental }
                            val entries =
                                LyricsUtils
                                    .insertInstrumentalBreaks(vocal, songDurationMs)
                                    .sortedBy { it.time }
                            entries to false
                        }

                        LyricsUtils.isLineSyncedLrc(trimmedRaw) || trimmedRaw.startsWith("[") -> {
                            val vocal =
                                runCatching { LyricsUtils.parseLyrics(trimmedRaw) }
                                    .getOrElse { emptyList() }
                                    .filter { it.text.isNotBlank() && !it.isInstrumental }
                            val entries =
                                LyricsUtils
                                    .insertInstrumentalBreaks(vocal, songDurationMs)
                                    .sortedBy { it.time }
                            entries to false
                        }

                        else -> {
                            val hasLine =
                                raw
                                    .lineSequence()
                                    .map { it.trim() }
                                    .any { line ->
                                        line.isNotBlank() &&
                                            !line.startsWith("<") &&
                                            !line.contains("xmlns=") &&
                                            !line.contains("http://") &&
                                            !line.contains("https://")
                                    }
                            emptyList<LyricsEntry>() to hasLine
                        }
                    }
                }
            parsedEntries = synced
            hasUnsyncedLyrics = synced.isEmpty() && hasPlain
            isLoadingLyrics = false
            dbResolved = true
        }
    }

    val isPlaying by connection.isPlaying.collectAsStateWithLifecycle()
    val lastVocalStartMs =
        remember(parsedEntries) {
            parsedEntries.lastOrNull { !it.isInstrumental && it.time >= 0L }?.time ?: 0L
        }
    // Retained across isPlaying / timeline updates for the same track so toggling play/pause
    // or reopening the player sheet never resets currentPreview to None and bounces the title.
    var currentPreview by remember(metadata.id) { mutableStateOf<LiveLyricsPreviewContent>(LiveLyricsPreviewContent.None) }
    LaunchedEffect(
        metadata.id,
        connection,
        parsedEntries,
        syncOffsetMs,
        sponsorBlockTimeline,
        lastVocalStartMs,
        lifecycleOwner,
        isPlaying,
    ) {
        if (parsedEntries.isEmpty()) {
            currentPreview = LiveLyricsPreviewContent.None
            return@LaunchedEffect
        }
        fun sampleNow() {
            if (!connection.isDisposed) {
                val playerDur = connection.player.duration.takeIf { it > 0L && it != androidx.media3.common.C.TIME_UNSET } ?: 0L
                val trackDur = metadata.duration.takeIf { it > 0 }?.times(1000L) ?: playerDur
                val effectiveTimeline =
                    if (sponsorBlockTimeline.shouldApplyToLyrics(trackDur, lastVocalStartMs)) {
                        sponsorBlockTimeline
                    } else {
                        app.vibra.lyrics.SponsorBlockLyricsTimeline.Empty
                    }
                val mappedPos = effectiveTimeline.toLyricsPositionMs(connection.player.currentPosition.coerceAtLeast(0L))
                val mappedDur = effectiveTimeline.toLyricsDurationMs(trackDur)
                val posMs = (mappedPos + syncOffsetMs + 250L).coerceAtLeast(0L)
                val next = liveLyricsPreviewContentAt(parsedEntries, posMs, songDurationMs = mappedDur)
                if (currentPreview != next) currentPreview = next
            }
        }
        // Seed immediately on parsedEntries arrival so reopening the player shows the row on Frame 0.
        sampleNow()
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { latestActive() }.collectLatest { visible ->
                if (!visible) return@collectLatest
                sampleNow()
                if (!isPlaying) {
                    if (connection.isDisposed) return@collectLatest
                    val player = connection.player
                    val seekNudge = Channel<Unit>(Channel.CONFLATED)
                    val listener =
                        object : Player.Listener {
                            override fun onEvents(
                                p: Player,
                                events: Player.Events,
                            ) {
                                if (events.containsAny(
                                        Player.EVENT_POSITION_DISCONTINUITY,
                                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                                    )
                                ) {
                                    seekNudge.trySend(Unit)
                                }
                            }
                        }
                    player.addListener(listener)
                    try {
                        for (unit in seekNudge) {
                            sampleNow()
                        }
                    } finally {
                        player.removeListener(listener)
                    }
                } else {
                    while (true) {
                        delay(200L)
                        sampleNow()
                    }
                }
            }
        }
    }

    var hadVisiblePreview by remember { mutableStateOf(false) }
    val (visible, effectiveLoading) =
        resolveLiveLyricsPreviewVisibility(
            hasSyncedEntries = parsedEntries.isNotEmpty(),
            currentPreview = currentPreview,
            hasUnsyncedLyrics = hasUnsyncedLyrics,
            isLoadingLyrics = isLoadingLyrics,
            dbResolved = dbResolved,
            wasVisible = hadVisiblePreview,
        )
    SideEffect {
        if (dbResolved) {
            hadVisiblePreview = visible
        }
    }
    val isInstrumental = parsedEntries.isNotEmpty() && currentPreview is LiveLyricsPreviewContent.Instrumental
    val syncedText = (currentPreview as? LiveLyricsPreviewContent.Line)?.text?.takeIf { it.isNotBlank() }
    val isSynced = parsedEntries.isNotEmpty() && (syncedText != null || isInstrumental)
    val unsyncedLabel = stringResource(R.string.vibra_show_lyrics)
    val displayLine = syncedText ?: unsyncedLabel

    LiveLyricsPreviewSlot(
        visible = visible,
        displayLine = displayLine,
        isSynced = isSynced,
        isInstrumental = isInstrumental,
        loading = effectiveLoading,
        onClick = onClick,
        topSpacing = topSpacing,
        modifier = modifier,
    )
}

internal fun resolveLiveLyricsPreviewVisibility(
    hasSyncedEntries: Boolean,
    currentPreview: LiveLyricsPreviewContent,
    hasUnsyncedLyrics: Boolean,
    isLoadingLyrics: Boolean,
    dbResolved: Boolean,
    wasVisible: Boolean,
): Pair<Boolean, Boolean> {
    val isInstrumental = hasSyncedEntries && currentPreview is LiveLyricsPreviewContent.Instrumental
    val hasSyncedLine = hasSyncedEntries && (currentPreview as? LiveLyricsPreviewContent.Line)?.text?.isNotBlank() == true
    val isSynced = hasSyncedEntries && (hasSyncedLine || isInstrumental)
    if (isSynced || hasUnsyncedLyrics) return true to false
    if (isLoadingLyrics) return true to true
    // Keep the slot open in loading mode during the 1-3 frames while Room resolves the new track
    // so track skips never briefly collapse the row and bounce the title down and back up.
    if (!dbResolved && wasVisible) return true to true
    return false to false
}

internal sealed interface LiveLyricsPreviewContent {
    data object None : LiveLyricsPreviewContent
    data object Instrumental : LiveLyricsPreviewContent
    data class Line(val text: String) : LiveLyricsPreviewContent
}

internal const val PREVIEW_INSTRUMENTAL_GAP_MS = 4_000L
private const val PREVIEW_DEFAULT_VOCAL_TAIL_MS = 3_500L

private fun previewVocalEndMs(entry: LyricsEntry): Long? =
    when {
        entry.durationMs > 0L -> entry.time + entry.durationMs
        !entry.words.isNullOrEmpty() ->
            (entry.words.maxOf { it.endTime } * 1000.0).toLong().coerceAtLeast(entry.time)
        else -> null
    }

internal fun liveLyricsPreviewContentAt(
    entries: List<LyricsEntry>,
    positionMs: Long,
    songDurationMs: Long = 0L,
): LiveLyricsPreviewContent {
    if (entries.isEmpty()) return LiveLyricsPreviewContent.None
    var lo = 0
    var hi = entries.lastIndex
    var match = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (entries[mid].time <= positionMs) {
            match = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    val current = if (match >= 0) entries[match] else null
    if (current == null) {
        return if (entries.any { !it.isInstrumental && it.text.isNotBlank() }) {
            LiveLyricsPreviewContent.Instrumental
        } else {
            LiveLyricsPreviewContent.None
        }
    }
    if (current.isInstrumental || current.text.isBlank()) {
        return LiveLyricsPreviewContent.Instrumental
    }
    val nextEntry = entries.getOrNull(match + 1)
    if (nextEntry != null) {
        val explicitEnd = previewVocalEndMs(current)
        if (explicitEnd != null &&
            nextEntry.time - explicitEnd >= PREVIEW_INSTRUMENTAL_GAP_MS &&
            positionMs >= explicitEnd
        ) {
            return LiveLyricsPreviewContent.Instrumental
        }
    } else if (songDurationMs > 0L) {
        val outroStart = previewVocalEndMs(current) ?: (current.time + PREVIEW_DEFAULT_VOCAL_TAIL_MS)
        if (songDurationMs - outroStart >= PREVIEW_INSTRUMENTAL_GAP_MS && positionMs >= outroStart) {
            return LiveLyricsPreviewContent.Instrumental
        }
    }
    return LiveLyricsPreviewContent.Line(current.text)
}

private fun previewSmootherstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}

/**
 * Animated slot for the inline lyrics preview row.
 * Expands height smoothly from `0` to its natural height (lifting title + artist above it)
 * while revealing the content with fade + blur + upward rise (matching `VibraBlurReveal`).
 */
@Composable
internal fun LiveLyricsPreviewSlot(
    visible: Boolean,
    displayLine: String,
    isSynced: Boolean,
    isInstrumental: Boolean = false,
    loading: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    topSpacing: Dp = 6.dp,
) {
    val haptics = rememberVibraHaptics()
    val animationsDisabled = rememberReducedMotion()
    val realBlur = rememberRealBlurEnabled()
    val density = LocalDensity.current
    val maxBlur = VibraRevealTokens.RevealBlur
    val maxBlurPx = with(density) { maxBlur.toPx() }
    val blurBleed = if (realBlur) blurBleedFor(maxBlur) else 0.dp
    val driftPx = with(density) { VibraRevealTokens.DefaultDrift.toPx() }

    val reveal = remember { Animatable(if (animationsDisabled && visible) 1f else 0f) }
    var lastLine by remember { mutableStateOf(displayLine) }
    var lastSynced by remember { mutableStateOf(isSynced) }
    var lastInstrumental by remember { mutableStateOf(isInstrumental) }
    if (visible && !loading) {
        lastLine = displayLine
        lastSynced = isSynced
        lastInstrumental = isInstrumental
    }

    val revealSpec = Liquid.lyricsTween<Float>(VibraRevealTokens.RevealDurationMs, FastOutSlowInEasing)
    val hideSpec = Liquid.lyricsTween<Float>(220, FastOutSlowInEasing)
    LaunchedEffect(visible, animationsDisabled, revealSpec, hideSpec) {
        if (animationsDisabled) {
            reveal.snapTo(if (visible) 1f else 0f)
        } else if (visible) {
            reveal.animateTo(1f, revealSpec)
        } else {
            reveal.animateTo(0f, hideSpec)
        }
    }

    val isRendered by remember { derivedStateOf { reveal.value > 0.001f } }
    if (!visible && !isRendered) return
    val isClickable by remember { derivedStateOf { reveal.value > 0.5f } }

    val shownLine = if (visible && !loading) displayLine else lastLine
    val shownSynced = if (visible && !loading) isSynced else lastSynced
    val shownInstrumental = if (visible && !loading) isInstrumental else lastInstrumental
    val ink = LocalPlayerPalette.current.onBackdrop
    val lineFadeSpec = Liquid.lyricsEffects<Float>(LiquidSpeed.Fast)
    val lineSlideSpec = Liquid.lyricsSpatial<androidx.compose.ui.unit.IntOffset>(LiquidSpeed.Fast)

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val t = previewSmootherstep(reveal.value)
                    val animatedHeight = (placeable.height * t).roundToInt().coerceAtLeast(0)
                    layout(placeable.width, animatedHeight) {
                        placeable.placeRelative(0, 0)
                    }
                }
                .vibraUnboundedBlurLayer(bleed = blurBleed) {
                    val t = previewSmootherstep(reveal.value)
                    alpha = t
                    translationY = driftPx * (1f - t)
                    val s = 0.98f + 0.02f * t
                    scaleX = s
                    scaleY = s
                    renderEffect = if (realBlur && t < 0.995f) cachedDetailBlurEffect((1f - t) * maxBlurPx) else null
                },
    ) {
        VibraAutoDjBlurCrossfade(
            targetState = loading,
            maxBlur = VibraRevealTokens.SubtleBlur,
            drift = VibraRevealTokens.SubtleDrift,
            durationMs = VibraRevealTokens.FastRevealDurationMs,
            modifier = Modifier.fillMaxWidth(),
        ) { isLoading ->
            if (isLoading) {
                LyricsLoadingDots(
                    color = ink.copy(alpha = 0.76f),
                    description = stringResource(R.string.vibra_lyrics_loading),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(top = topSpacing)
                            .padding(vertical = 6.dp),
                )
            } else {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(top = topSpacing)
                            .interactiveSurface(
                                shape = app.vibra.ui.theme.LocalVibraRadii.current.glassTileShape,
                                enabled = visible && isClickable,
                                role = Role.Button,
                                onClick = {
                                    haptics.press()
                                    onClick()
                                },
                            ).padding(vertical = 6.dp)
                            .defaultMinSize(minHeight = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.LyricsBubble),
                        contentDescription = null,
                        tint = ink.copy(alpha = if (shownSynced) 0.78f else 0.64f),
                        modifier = Modifier.size(16.dp),
                    )
                    AnimatedContent(
                        targetState = if (shownInstrumental) null else shownLine,
                        transitionSpec = {
                            (fadeIn(lineFadeSpec) + slideInVertically(lineSlideSpec) { it / 3 })
                                .togetherWith(
                                    fadeOut(lineFadeSpec) + slideOutVertically(lineSlideSpec) { -it / 3 },
                                ).using(SizeTransform(clip = false))
                        },
                        label = "liveLyricLine",
                        modifier = Modifier.weight(1f, fill = false),
                    ) { line ->
                        if (line == null) {
                            LyricsLoadingDots(
                                color = ink.copy(alpha = 0.82f),
                                description = stringResource(R.string.vibra_lyrics_instrumental),
                                isProgressIndicator = false,
                            )
                        } else {
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodyMedium,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = ink.copy(alpha = if (shownSynced) 0.88f else 0.74f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Icon(
                        painter = painterResource(VibraIcons.ChevronRight),
                        contentDescription = null,
                        tint = ink.copy(alpha = 0.64f),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricsLoadingDots(
    color: Color,
    description: String,
    modifier: Modifier = Modifier,
    isProgressIndicator: Boolean = true,
) {
    val animationsDisabled = rememberReducedMotion()
    val systemScale = Liquid.systemMotionDurationScale()
    val dotCycleMs = compensateDurationMillis(1_050, systemScale, animationsDisabled).coerceAtLeast(1_050)
    val phaseState =
        if (animationsDisabled) {
            null
        } else {
            val transition = rememberInfiniteTransition(label = "lyricsLoadingDots")
            transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(dotCycleMs, easing = LinearEasing), RepeatMode.Restart),
                label = "lyricsLoadingDotsPhase",
            )
        }
    // Box hosts any caller width modifier (e.g. fillMaxWidth while loading) while Canvas always
    // receives fixed 26x24 dp constraints so SpacerMeasurePolicy never collapses width to 0 px
    // inside vibraDamageBoundary() (clip = true).
    Box(
        modifier = modifier.height(24.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(
            modifier =
                Modifier
                    .size(width = 26.dp, height = 24.dp)
                    .vibraDamageBoundary()
                    .semantics {
                        contentDescription = description
                        if (isProgressIndicator) {
                            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                            liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
                        }
                    },
        ) {
            val dotRadius = 2.2.dp.toPx()
            val spacing = 5.dp.toPx()
            val step = dotRadius * 2f + spacing
            val cy = size.height / 2f
            val phase = phaseState?.value ?: 0f
            for (index in 0 until 3) {
                val pulse =
                    if (animationsDisabled) {
                        0.72f
                    } else {
                        (0.5 + 0.5 * sin((phase * 2.0 * PI) - index * 2.0 * PI / 3.0)).toFloat()
                    }
                drawCircle(
                    color = color.copy(alpha = color.alpha * (0.34f + 0.66f * pulse)),
                    radius = dotRadius,
                    center = androidx.compose.ui.geometry.Offset(dotRadius + index * step, cy),
                )
            }
        }
    }
}

/**
 * Center pill of the Player bottom row: next track's circular cover thumbnail + "Up next" eyebrow +
 * next track title + Solar queue icon. Opens the Queue overlay on tap.
 */
@Composable
internal fun UpNextGlassPill(
    nextTrack: MediaMetadata?,
    fallbackSource: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    useRealBlur: Boolean = true,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = VibraMotion.press(),
        label = "upNextScale",
    )
    val vibraColors = VibraTheme.colors
    val surfaceMod =
        if (useRealBlur) {
            Modifier.vibraGlassSurface(
                shape = CircleShape,
                blurRadius = VibraBlurTokens.SurfaceBlur,
                tint = if (pressed) vibraColors.contentGlassTapped else Color.Unspecified,
                strokeColor = PlayerGlassTokens.Stroke,
                role = VibraGlassRole.Content,
            )
        } else {
            val screenTint = LocalVibraContentSurfaceTint.current
            val baseFill = if (pressed) vibraColors.contentGlassTapped else vibraColors.contentGlassFallback
            Modifier.vibraGlassCard(
                shape = CircleShape,
                fill = resolveContentGlassColor(baseFill, screenTint),
                stroke = PlayerGlassTokens.Stroke,
                enableSharedBlur = false,
            )
        }
    Row(
        modifier =
            modifier
                .height(54.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.then(surfaceMod)
                .foundationClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                ).padding(start = 8.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (nextTrack != null) {
            VibraArtwork(
                url = nextTrack.thumbnailUrl,
                shape = CircleShape,
                sizePx = SmallArtworkPx,
                entityKey = nextTrack.id,
                modifier = Modifier.size(38.dp),
            )
            Spacer(Modifier.width(10.dp))
        } else {
            Spacer(Modifier.width(8.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.vibra_up_next),
                style = MaterialTheme.typography.labelSmall,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = PlayerGlassTokens.SecondaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = nextTrack?.title ?: fallbackSource,
                style = MaterialTheme.typography.titleSmall,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Icon(
            painter = painterResource(VibraIcons.Queue),
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.86f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Queue screen's Sleep Timer button:
 * - Inactive: 54 dp Noir glass circle with Solar Stopwatch icon
 * - Active: expands smoothly with [animateContentSize] on the same Noir glass pill while tinting
 *   the icon and remaining time (e.g. "27m" or "End of song") with the cover's [accent] color.
 */
@Composable
internal fun QueueSleepTimerButton(
    timer: SleepTimer,
    shown: () -> Boolean = { true },
    modifier: Modifier = Modifier,
) {
    val panel = LocalSleepTimerPanel.current ?: remember { SleepTimerPanelState() }
    val haptics = rememberVibraHaptics()
    val accent = LocalPlayerAccent.current
    val active = timer.isActive
    val endOfSong = stringResource(R.string.end_of_song)
    val resources = LocalResources.current
    val latestShown by rememberUpdatedState(shown)
    val lifecycleOwner = LocalLifecycleOwner.current
    val label by produceState(initialValue = "", lifecycleOwner, resources, timer.triggerTime, timer.pauseWhenSongEnd) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { latestShown() }.collectLatest { visible ->
                if (!visible) return@collectLatest
                while (true) {
                    value =
                        when {
                            timer.triggerTime > 0 -> {
                                val remainingMs = (timer.triggerTime - System.currentTimeMillis()).coerceAtLeast(0L)
                                val totalMin = ceil(remainingMs / 60_000.0).toInt().coerceAtLeast(1)
                                val hours = totalMin / 60
                                val mins = totalMin % 60
                                when {
                                    remainingMs < 60_000L -> "${(remainingMs / 1_000L).coerceAtLeast(1L)}s"
                                    hours > 0 && mins > 0 -> resources.getString(R.string.vibra_timer_hours_minutes_compact, hours, mins)
                                    else -> resources.getString(R.string.vibra_timer_minutes_compact, totalMin)
                                }
                            }
                            timer.pauseWhenSongEnd -> endOfSong
                            else -> ""
                        }
                    if (timer.triggerTime <= 0) break
                    delay(1_000L)
                }
            }
        }
    }
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = VibraMotion.press(),
        label = "queueSleepScale",
    )
    val content by animateColorAsState(
        targetValue = if (active) accent.color else Color.White,
        animationSpec = Liquid.effects(),
        label = "queueSleepInk",
    )
    val vibraColors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    SideEffect {
        panel.buttonColor = resolveContentGlassColor(vibraColors.contentGlassTint, screenTint)
        panel.buttonContentColor = content
    }
    val description = stringResource(if (active) R.string.vibra_sleep_timer_active else R.string.sleep_timer)
    Row(
        modifier =
            modifier
                .onPlaced { panel.button = it }
                .graphicsLayer {
                    alpha = if (panel.progress.value > 0f) 0f else 1f
                    scaleX = pressScale
                    scaleY = pressScale
                }.height(54.dp)
                .defaultMinSize(minWidth = 54.dp)
                .vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = if (pressed) vibraColors.contentGlassTapped else Color.Unspecified,
                    strokeColor = PlayerGlassTokens.Stroke,
                    role = VibraGlassRole.Content,
                ).foundationClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        if (timer.isActive) {
                            timer.clear()
                            panel.close()
                            haptics.toggle(on = false)
                        } else {
                            haptics.press()
                            panel.toggle()
                        }
                    },
                ).semantics {
                    contentDescription = description
                    if (active) selected = true
                }.animateContentSize(Liquid.spatial())
                .padding(horizontal = if (active && label.isNotEmpty()) 18.dp else 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(VibraIcons.Stopwatch),
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(22.dp),
        )
        if (active && label.isNotEmpty()) {
            Spacer(Modifier.width(7.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = content,
                maxLines = 1,
            )
        }
    }
}

/**
 * Signature Vibra "Now playing" indicator in the Queue card: a crisp outlined 12-sided Cookie
 * that rotates gently in sync with playback.
 */
@Composable
internal fun OutlinedCookieIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 26.dp,
    color: Color = Color.White,
) {
    val spin = LocalPlaybackSpin.current
    val polygon = MaterialShapes.Cookie12Sided
    val rawPath = remember(polygon) { polygon.toPath().asComposePath() }
    val bounds = remember(polygon) { polygon.calculateBounds() }
    val matrix = remember { Matrix() }
    val drawPath = remember { androidx.compose.ui.graphics.Path() }

    Canvas(
        modifier =
            modifier
                .size(size)
                .graphicsLayer { rotationZ = spin?.degrees ?: 0f },
    ) {
        val strokePx = 1.6.dp.toPx()
        val inset = strokePx
        val availW = (this.size.width - inset * 2f).coerceAtLeast(1f)
        val availH = (this.size.height - inset * 2f).coerceAtLeast(1f)
        val bw = (bounds[2] - bounds[0]).coerceAtLeast(1e-3f)
        val bh = (bounds[3] - bounds[1]).coerceAtLeast(1e-3f)
        drawPath.reset()
        drawPath.addPath(rawPath)
        matrix.reset()
        matrix.translate(inset, inset)
        matrix.scale(availW / bw, availH / bh)
        matrix.translate(-bounds[0], -bounds[1])
        drawPath.transform(matrix)
        drawPath(
            path = drawPath,
            color = color,
            style = Stroke(width = strokePx),
        )
    }
}
