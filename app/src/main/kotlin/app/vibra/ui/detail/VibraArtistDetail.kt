/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.detail

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.vibra.canvas.AppleArtistArt
import app.vibra.canvas.TitleLogo
import app.vibra.canvas.UpcomingRelease
import app.vibra.canvas.UpcomingReleaseKind
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraAlbumCover
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraBlurredHeader
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraCollapsibleHeaderState
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraSkeletonBox
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberRealBlurEnabled
import app.vibra.ui.components.rememberSkeletonAlphaState
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraElasticOverscrollState
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraElasticOverscrollPointerWatcher
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.VibraHeroZoom
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.expansionElement
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import coil3.compose.AsyncImage
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.utils.YtimgResizePolicy

/** Backdrop base color propagated so Artist frosted glass surfaces blend into the portrait tint. */
internal val LocalArtistBackdropColor = compositionLocalOf { VibraNoir.Back }

/**
 * Unified Noir glass card surface with live 20 dp Haze background blur (`HazePerformanceMode.Performance`)
 * sampling the portrait backdrop (Layer 0) and behind-content hero controls (Layer 0.5).
 */
fun Modifier.artistGlassSurface(
    shape: Shape,
    @Suppress("UNUSED_PARAMETER") blurRadius: Dp = VibraBlurTokens.SurfaceBlur,
    tint: Color = Color.Unspecified,
    fallbackTint: Color = Color.Unspecified,
    enabled: Boolean = true,
    role: VibraGlassRole = VibraGlassRole.Content,
): Modifier =
    this.vibraGlassSurface(
        shape = shape,
        blurRadius = VibraBlurTokens.SurfaceBlur,
        tint = tint,
        fallbackTint = fallbackTint,
        enabled = enabled,
        role = role,
    )

/** Compact, reference-faithful 19 sp Bold section header for the Artist screen. */
@Composable
fun ArtistSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style =
                MaterialTheme.typography.titleLarge.copy(
                    fontSize = 19.sp,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.2).sp,
                ),
            color = VibraNoir.Accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).semantics { heading() },
        )
        if (actionLabel != null && onActionClick != null) {
            Text(
                text = actionLabel,
                style =
                    MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                color = VibraNoir.Muted,
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onActionClick)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/** Data displayed inside the featured "Latest release" frosted Noir glass card. */
@Immutable
data class ArtistLatestReleaseCardModel(
    val id: String,
    val title: String,
    val artistName: String,
    val thumbnailUrl: String?,
    val year: Int?,
    val subtitleSuffix: String? = null,
)

/** Row entry inside the fixed 4-track frosted glass Popular card. */
@Immutable
data class ArtistPopularTrackEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val durationText: String?,
    val isExplicit: Boolean,
    val isActive: Boolean,
    val isPlaying: Boolean,
    val onClick: () -> Unit,
    val onLongClick: () -> Unit,
)

/** Tile displayed inside the 1+2+link Discography bento grid. */
@Immutable
data class ArtistDiscographyTile(
    val id: String,
    val title: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)? = null,
)

/**
 * Dense, fluid Noir Moderno scaffold for the Artist screen:
 * - Always opens directly in expanded Hero state (`0f`) — never flashes scrolled on cold open.
 * - Portrait-tinted Noir backdrop + subtle pre-blurred portrait atmosphere extending behind
 *   the upper feed so every glass card (`Latest release`, `Popular`, `More albums →`, `About`)
 *   refracts real 20 px Haze background blur (`vibraGlassSurface`).
 * - Auto DJ-style blur-dissolve transitions (`VibraAutoDjBlurCrossfade`) for text, signature,
 *   portrait upgrades (`YouTube -> Apple`), and portrait-to-video handoff (`ArtistHeroVideoSurface`).
 */
@Composable
fun VibraArtistDetailScaffold(
    artistName: String,
    monthlyListenersText: String?,
    fallbackThumbnailUrl: String?,
    appleArt: AppleArtistArt?,
    artistLogo: TitleLogo?,
    listState: LazyListState,
    isFollowing: Boolean,
    canFollow: Boolean,
    onBack: () -> Unit,
    onBackLongClick: (() -> Unit)?,
    onMoreClick: (() -> Unit)?,
    onPlay: (() -> Unit)?,
    onShuffle: (() -> Unit)?,
    onToggleFollow: (() -> Unit)?,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    snackbarHost: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val openingPreview = LocalPageFlight.current?.openingMediaPreview()
    val effectiveHeroUrl = appleArt?.heroUrl ?: fallbackThumbnailUrl ?: openingPreview?.thumbnailUrl
    val backdropPalette =
        rememberMediaDetailPalette(
            artworkUrl = effectiveHeroUrl,
            fallback = VibraTheme.colors.back,
            tintStrength = 0.44f,
        )
    val tintedBackColor = backdropPalette.baseColor
    val compactHeight = 70.dp

    val scrollFeedHaze = app.vibra.ui.components.rememberScreenHazeSource()
    val backdropBlur = rememberVibraSharedBlurLayer("ArtistBackdrop")
    val screenChromeBlur = rememberVibraSharedBlurLayer("ArtistChrome", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .background(tintedBackColor),
    ) {
        val viewportWidth = maxWidth
        // Dense Figma-exact Hero rhythm (~304–336 dp) so Latest release + Popular are immediately visible
        val baseHeroHeight = (maxHeight * 0.375f).coerceIn(302.dp, 338.dp)
        val morphDistance = (baseHeroHeight - compactHeight).coerceAtLeast(160.dp)
        // With an artist logo, the hero caption stack (logo, caption, actions) sits slightly lower so the
        // logo lands mid-way through the portrait fade. The portrait itself and the feed gap are unchanged.
        val animationsDisabledForLogo = rememberReducedMotion()
        val logoHeroDropState =
            animateFloatAsState(
                targetValue = if (artistLogo?.bitmap != null) 26f else 0f,
                animationSpec = tween(durationMillis = if (animationsDisabledForLogo) 0 else VibraRevealTokens.CrossfadeDurationMs, easing = FastOutSlowInEasing),
                label = "artistLogoHeroDrop",
            )
        val logoHeroDropDp: () -> Float = { logoHeroDropState.value }
        val headerState =
            rememberVibraCollapsibleHeaderState(
                listState = listState,
                morphDistance = morphDistance,
                enabled = true,
            )
        val reducedMotion = rememberReducedMotion()
        val elasticOverscroll =
            rememberVibraElasticOverscrollState(
                listState = listState,
                isHeroExpanded = { headerState.progress <= 0.001f },
                enabled = true,
                reducedMotion = reducedMotion,
            )
        val heroPullProgress: () -> Float =
            remember(elasticOverscroll) {
                { elasticOverscroll.pull }
            }

        val heroAboveFeed by remember(headerState) {
            derivedStateOf { headerState.progress < 0.015f }
        }
        val showBehindHero by remember(headerState) {
            derivedStateOf { headerState.progress < 0.42f }
        }

        CompositionLocalProvider(
            LocalArtistBackdropColor provides tintedBackColor,
            LocalVibraHazeState provides scrollFeedHaze,
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraCollapsibleHeaderPointerWatcher(headerState)
                        .vibraElasticOverscrollPointerWatcher(elasticOverscroll),
            ) {
                // Layer 0 + 0.5 + 1 recorded ONCE into screenChromeBlur for Layer 2 TopBar
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .vibraSharedBlurSource(screenChromeBlur),
                ) {
                // Layer 0 (zIndex = 0f): Luminous full-viewport portrait atmosphere + crisp/video hero
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(0f)
                            .vibraSharedBlurSource(
                                layer = backdropBlur,
                                frozen = { headerState.progress >= 0.999f && !isRefreshing && heroPullProgress() <= 0.001f },
                            ),
                ) {
                    ArtistHeroBackdrop(
                        portraitUrl = effectiveHeroUrl,
                        fallbackPortraitUrl = fallbackThumbnailUrl,
                        videoUrl = appleArt?.videoUrl,
                        heroPhotoHeight = baseHeroHeight + topPadding - 18.dp,
                        tintedBackColor = tintedBackColor,
                        scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                        pullProgress = heroPullProgress,
                        isLoading = isLoading,
                    )
                }

                // Layer 0.5: Hero caption & Play/Shuffle/Follow action row sampling shared backdropBlur
                if (showBehindHero) {
                    CompositionLocalProvider(
                        LocalVibraSharedBlur provides backdropBlur,
                        LocalVibraContentSurfaceTint provides backdropPalette.primaryGlow,
                    ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .zIndex(if (heroAboveFeed) 1.5f else 0f),
                    ) {
                        ArtistBehindHeroContent(
                            topPadding = topPadding,
                            baseHeroHeight = baseHeroHeight,
                            logoHeroDropDp = logoHeroDropDp,
                            artistName = artistName,
                            monthlyListenersText = monthlyListenersText,
                            hasLogo = artistLogo?.bitmap != null,
                            headerState = headerState,
                            isLoading = isLoading,
                            isFollowing = isFollowing,
                            canFollow = canFollow,
                            onPlay = onPlay,
                            onShuffle = onShuffle,
                            onToggleFollow = onToggleFollow,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                    }
                }

                // Layer 1 (zIndex = 1f): Scrolling Artist feed sampling shared backdropBlur
                val feedList: @Composable (Modifier) -> Unit = { travelMod ->
                    LazyColumn(
                        state = listState,
                        contentPadding =
                            PaddingValues(
                                start = VibraDimens.Gutter,
                                end = VibraDimens.Gutter,
                                top = topPadding,
                                bottom = bottomPadding + 24.dp,
                            ),
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .then(travelMod)
                                .nestedScroll(headerState.nestedScrollConnection),
                    ) {
                        item(key = "artist_header_spacer") {
                            Spacer(
                                Modifier
                                    .fillMaxWidth()
                                    .layout { measurable, constraints ->
                                        val totalMorphPx = morphDistance.toPx() + logoHeroDropDp().dp.toPx()
                                        val h =
                                            (compactHeight.toPx() + (1f - headerState.progress) * totalMorphPx)
                                                .roundToInt()
                                                .coerceAtLeast(0)
                                        val placeable = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                                        layout(placeable.width, h) { placeable.place(0, 0) }
                                    },
                            )
                        }
                        content()
                    }
                }

                CompositionLocalProvider(
                    LocalVibraSharedBlur provides backdropBlur,
                    LocalVibraContentSurfaceTint provides backdropPalette.primaryGlow,
                ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(1f),
                ) {
                    // Pull-to-refresh is exclusive to Home; artist detail uses elastic overscroll only.
                    val elasticTravel =
                        Modifier
                            .nestedScroll(elasticOverscroll.nestedScrollConnection)
                            .graphicsLayer {
                                val pull = elasticOverscroll.pull
                                if (pull > 0f) {
                                    translationY = pull * VibraHeroZoom.ElasticOverscrollTravel.toPx()
                                }
                            }
                    feedList(elasticTravel)
                }
                }
                }

                // Layer 2 (zIndex = 2f): Choreographed Morphing Artist TopBar (samples screenChromeBlur)
                CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .zIndex(2f),
                ) {
                    MorphingArtistHeader(
                        viewportWidth = viewportWidth,
                        topPadding = topPadding,
                        baseHeroHeight = baseHeroHeight,
                        logoHeroDropDp = logoHeroDropDp,
                        tintedBackColor = tintedBackColor,
                        artistName = artistName,
                        avatarUrl = effectiveHeroUrl,
                        artistLogo = artistLogo,
                        headerState = headerState,
                        isLoading = isLoading,
                        onBack = onBack,
                        onBackLongClick = onBackLongClick,
                        onExpandToHero = { headerState.expandToHero() },
                        onMoreClick = onMoreClick,
                    )
                }
                }

                snackbarHost?.let { host ->
                    Box(modifier = Modifier.align(Alignment.BottomCenter).zIndex(3f)) {
                        host()
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistHeroBackdrop(
    portraitUrl: String?,
    fallbackPortraitUrl: String?,
    videoUrl: String?,
    heroPhotoHeight: Dp,
    tintedBackColor: Color,
    scrollProgress: () -> Float,
    pullProgress: () -> Float = { 0f },
    isLoading: Boolean,
    modifier: Modifier = Modifier,
) {
    val flight = LocalPageFlight.current
    val openingPreview = flight?.openingMediaPreview()
    // Always retain the last loaded painter across URL upgrades (even when opened without an
    // openingPreview, e.g. from Search/Player/Album) so portrait swaps never flash a placeholder.
    val retainedArtwork = remember { mutableStateOf(openingPreview?.painter) }
    val artworkSizePx = ArtistHeroPx
    val realBlur = rememberRealBlurEnabled()
    val animationsDisabled = rememberReducedMotion()
    val reducedMotion = animationsDisabled
    val density = LocalDensity.current
    val swapBlurPx = with(density) { 12.dp.toPx() }
    val enterBlurPx = with(density) { 8.dp.toPx() }

    var videoRendered by remember(videoUrl) { mutableStateOf(false) }
    val softenFoot = !videoRendered && realBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val resolvedPortrait = portraitUrl ?: fallbackPortraitUrl ?: openingPreview?.thumbnailUrl

    // Smooth blur + dissolve on initial async portrait load (when opened without shared preview)
    val initialReveal =
        remember(openingPreview != null) {
            Animatable(if (openingPreview != null || animationsDisabled) 1f else 0f)
        }
    LaunchedEffect(resolvedPortrait != null, animationsDisabled) {
        if (resolvedPortrait != null && initialReveal.value < 1f) {
            if (animationsDisabled) {
                initialReveal.snapTo(1f)
            } else {
                initialReveal.animateTo(1f, tween(durationMillis = VibraRevealTokens.RevealDurationMs, easing = FastOutSlowInEasing))
            }
        }
    }

    // Smooth blur + dissolve crossfade when portrait upgrades (e.g. YouTube photo -> Apple Music HD portrait).
    // Hold the previous portrait steady until the upgraded image actually finishes decoding so the
    // transition never dissolves out into an empty/fallback frame while the HD portrait downloads.
    var currentPortrait by remember { mutableStateOf(resolvedPortrait) }
    var previousPortrait by remember { mutableStateOf<String?>(null) }
    var loadedPortraitUrl by remember { mutableStateOf<String?>(null) }
    var pendingSwapUrl by remember { mutableStateOf<String?>(null) }
    val portraitSwap = remember { Animatable(1f) }
    LaunchedEffect(resolvedPortrait, animationsDisabled) {
        if (resolvedPortrait == currentPortrait) return@LaunchedEffect
        if (animationsDisabled || currentPortrait.isNullOrBlank()) {
            previousPortrait = null
            pendingSwapUrl = null
            currentPortrait = resolvedPortrait
            portraitSwap.snapTo(1f)
        } else {
            if (previousPortrait == null) {
                previousPortrait = currentPortrait
            }
            currentPortrait = resolvedPortrait
            pendingSwapUrl = resolvedPortrait
            portraitSwap.snapTo(0f)
        }
    }
    LaunchedEffect(pendingSwapUrl, loadedPortraitUrl, animationsDisabled) {
        val target = pendingSwapUrl ?: return@LaunchedEffect
        if (loadedPortraitUrl != target) return@LaunchedEffect
        if (animationsDisabled) {
            portraitSwap.snapTo(1f)
        } else {
            portraitSwap.animateTo(1f, tween(durationMillis = VibraRevealTokens.CrossfadeDurationMs, easing = FastOutSlowInEasing))
        }
        previousPortrait = null
        pendingSwapUrl = null
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .clipToBounds()
                .clearAndSetSemantics {}
                .background(tintedBackColor),
    ) {
        // Full-viewport pre-blurred luminous portrait atmosphere behind the entire feed so
        // translucent frosted glass cards visibly catch portrait light & color at 0 GPU blur cost!
        if (!resolvedPortrait.isNullOrBlank()) {
            val portraitImageUrls = remember(resolvedPortrait) { listOf(resolvedPortrait) }
            val fallbackGradientColors = remember(tintedBackColor) { listOf(tintedBackColor, tintedBackColor) }
            val veilBrush =
                remember(tintedBackColor) {
                    Brush.verticalGradient(
                        0.00f to tintedBackColor.copy(alpha = 0.10f),
                        0.34f to tintedBackColor.copy(alpha = 0.44f),
                        0.68f to tintedBackColor.copy(alpha = 0.62f),
                        1.00f to tintedBackColor.copy(alpha = 0.82f),
                    )
                }
            VibraBlurredHeader(
                imageUrls = portraitImageUrls,
                height = heroPhotoHeight + 480.dp,
                backColor = tintedBackColor,
                tintAlpha = 0.16f,
                blurRadius = 32,
                fallbackGradientColors = fallbackGradientColors,
                modifier =
                    Modifier.graphicsLayer {
                        val p = scrollProgress().coerceIn(0f, 1f)
                        val pull = pullProgress().coerceIn(0f, VibraHeroZoom.MaxPull)
                        val s =
                            VibraHeroZoom.scale(
                                pull = pull,
                                scrollProgress = p,
                                reducedMotion = reducedMotion,
                                pullStrength = VibraHeroZoom.PullZoomAtThreshold * VibraHeroZoom.AtmosphereZoomRatio,
                                scrollStrength = VibraHeroZoom.ScrollZoom * VibraHeroZoom.AtmosphereZoomRatio,
                            )
                        transformOrigin = VibraHeroZoom.Origin
                        scaleX = s
                        scaleY = s
                        translationY = -p * 42.dp.toPx()
                        alpha = (0.72f - p * 0.22f).coerceIn(0.40f, 0.72f) * initialReveal.value
                    },
            )
            // Controlled luminosity veil: keeps rich portrait glow visible behind upper/middle glass cards
            // while preserving deep Noir readability and bottom harmony.
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(veilBrush),
            )
        }

        // Crisp full-bleed hero portrait + animated HLS video seamlessly dissolving into the atmosphere
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(heroPhotoHeight + 18.dp)
                    .graphicsLayer {
                        val p = scrollProgress().coerceIn(0f, 1f)
                        val pull = pullProgress().coerceIn(0f, VibraHeroZoom.MaxPull)
                        val s = VibraHeroZoom.scale(pull = pull, scrollProgress = p, reducedMotion = reducedMotion)
                        val a = ((1f - p / 0.96f).coerceIn(0f, 1f)) * initialReveal.value
                        compositingStrategy = if (a > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                        transformOrigin = VibraHeroZoom.Origin
                        scaleX = s
                        scaleY = s
                        translationY = -p * 56.dp.toPx()
                        alpha = a
                    }.drawWithCache {
                        val legibilityScrim =
                            Brush.verticalGradient(
                                0.00f to Color.Black.copy(alpha = 0.34f),
                                0.14f to Color.Black.copy(alpha = 0.14f),
                                0.28f to Color.Transparent,
                                0.52f to Color.Transparent,
                                0.74f to tintedBackColor.copy(alpha = 0.48f),
                                0.90f to tintedBackColor.copy(alpha = 0.80f),
                                1.00f to tintedBackColor.copy(alpha = 0.92f),
                            )
                        val dissolveMask =
                            Brush.verticalGradient(
                                0.00f to Color.White,
                                0.70f to Color.White,
                                0.86f to Color.White.copy(alpha = 0.38f),
                                0.96f to Color.White.copy(alpha = 0.06f),
                                1.00f to Color.Transparent,
                            )
                        onDrawWithContent {
                            if (scrollProgress() >= 0.96f) return@onDrawWithContent
                            drawContent()
                            drawRect(legibilityScrim)
                            drawRect(
                                brush = dissolveMask,
                                blendMode = BlendMode.DstIn,
                            )
                        }
                    },
        ) {
            // Outgoing portrait dissolving out with soft blur during YouTube -> Apple upgrade
            val prevUrl = previousPortrait
            if (!prevUrl.isNullOrBlank()) {
                key("prev_portrait_$prevUrl") {
                    VibraArtwork(
                        url = prevUrl,
                        shape = RectangleShape,
                        fallbackIcon = VibraIcons.User,
                        sizePx = artworkSizePx,
                        ytimgResizePolicy = YtimgResizePolicy.PreserveOriginal,
                        participateInExpansionFlight = false,
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val t = portraitSwap.value
                                    alpha = (1f - t).coerceIn(0f, 1f)
                                    renderEffect = if (realBlur) cachedClampedBlurEffect(t * swapBlurPx) else null
                                },
                    )
                }
            }

            // Active static portrait dissolving cleanly from soft blur -> sharp
            VibraArtwork(
                url = currentPortrait,
                shape = RectangleShape,
                fallbackIcon = VibraIcons.User,
                sizePx = artworkSizePx,
                placeholderUrl = openingPreview?.thumbnailUrl,
                placeholderSizePx = openingPreview?.sizePx,
                ytimgResizePolicy = YtimgResizePolicy.PreserveOriginal,
                participateInExpansionFlight = false,
                retainedPainter = retainedArtwork,
                onLoaded = { loadedPortraitUrl = currentPortrait },
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val swapT = portraitSwap.value
                            val enterT = initialReveal.value
                            if (prevUrl != null && swapT < 0.995f) {
                                alpha = swapT
                                val s = 1.02f - 0.02f * swapT
                                scaleX = s
                                scaleY = s
                                renderEffect = if (realBlur) cachedClampedBlurEffect((1f - swapT) * swapBlurPx) else null
                            } else if (enterT < 0.995f) {
                                val s = 1.025f - 0.025f * enterT
                                scaleX = s
                                scaleY = s
                                renderEffect = if (realBlur) cachedClampedBlurEffect((1f - enterT) * enterBlurPx) else null
                            } else {
                                renderEffect = null
                            }
                        },
            )

            // Animated looping portrait video overlaid silently with blur-dissolve on first frame
            val videoActive = remember(scrollProgress) { derivedStateOf { scrollProgress() < 0.65f } }
            ArtistHeroVideoSurface(
                videoUrl = videoUrl,
                isActive = { videoActive.value },
                onRenderedChanged = { videoRendered = it },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun ArtistBehindHeroContent(
    topPadding: Dp,
    baseHeroHeight: Dp,
    logoHeroDropDp: () -> Float,
    artistName: String,
    monthlyListenersText: String?,
    hasLogo: Boolean,
    headerState: VibraCollapsibleHeaderState,
    isLoading: Boolean,
    isFollowing: Boolean,
    canFollow: Boolean,
    onPlay: (() -> Unit)?,
    onShuffle: (() -> Unit)?,
    onToggleFollow: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val statusTopPx = with(density) { topPadding.toPx() }
    val actionButtonHeight = 44.dp
    val actionsStartY = statusTopPx + with(density) { (baseHeroHeight - 54.dp).toPx() }
    val actionsEndY = actionsStartY - with(density) { 26.dp.toPx() }
    val subtitleStartY = actionsStartY - with(density) { 23.dp.toPx() }
    val subtitleEndY = subtitleStartY - with(density) { 18.dp.toPx() }

    val scrollProgress: () -> Float = { headerState.progress.coerceIn(0f, 1f) }
    val heroInteractive by remember(headerState, isLoading) {
        derivedStateOf { !isLoading && headerState.progress < 0.08f }
    }
    val behindHeroBlurEnabled by remember(headerState) {
        derivedStateOf { headerState.progress < 0.40f }
    }
    val artistKindLabel = stringResource(R.string.vibra_search_kind_artist)
    val heroCaptionWithLogo =
        when {
            artistName.isNotBlank() && !monthlyListenersText.isNullOrBlank() -> "$artistName · $monthlyListenersText"
            artistName.isNotBlank() -> "$artistName · $artistKindLabel"
            else -> artistKindLabel
        }
    val heroCaptionWithoutLogo =
        if (!monthlyListenersText.isNullOrBlank()) {
            "$artistKindLabel · $monthlyListenersText"
        } else {
            artistKindLabel
        }

    Box(modifier = modifier.fillMaxWidth()) {
        // Hero Caption with Auto DJ blur-dissolve (passes behind scrolling cards, 100% graphicsLayer)
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = VibraDimens.Gutter)
                    .graphicsLayer {
                        val dropPx = logoHeroDropDp().dp.toPx()
                        val t = scrollProgress()
                        translationY = lerpFloat(subtitleStartY + dropPx, subtitleEndY + dropPx, t)
                        alpha = (1f - t * 2.6f).coerceIn(0f, 1f)
                    },
        ) {
            val captionKey =
                when {
                    isLoading && monthlyListenersText.isNullOrBlank() && !hasLogo -> HeroCaptionState.Loading
                    hasLogo -> HeroCaptionState.Centered(heroCaptionWithLogo)
                    else -> HeroCaptionState.Left(heroCaptionWithoutLogo)
                }
            VibraAutoDjBlurCrossfade(
                targetState = captionKey,
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterStart,
                maxBlur = VibraRevealTokens.RevealBlur,
                drift = VibraRevealTokens.SubtleDrift,
                durationMs = VibraRevealTokens.RevealDurationMs,
            ) { state ->
                when (state) {
                    HeroCaptionState.Loading -> {
                        val skeletonAlpha = rememberSkeletonAlphaState()
                        VibraSkeletonBox(
                            alphaProvider = { skeletonAlpha.value * 0.45f },
                            shape = CircleShape,
                            modifier = Modifier.width(136.dp).height(13.dp),
                        )
                    }

                    is HeroCaptionState.Centered -> {
                        Text(
                            text = state.text,
                            style =
                                MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 12.5.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                            color = VibraNoir.Accent.copy(alpha = 0.78f),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    is HeroCaptionState.Left -> {
                        Text(
                            text = state.text,
                            style =
                                MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 12.5.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                            color = VibraNoir.Accent.copy(alpha = 0.80f),
                            textAlign = TextAlign.Start,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // Hero Action Row: sleek 44 dp glass pills `[▶ Play] [🔀]` left, `[👤+ Follow / ✓ Following]` right
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = VibraDimens.Gutter)
                    .offset {
                        val dropPx = logoHeroDropDp().dp.toPx()
                        val t = scrollProgress()
                        IntOffset(0, lerpFloat(actionsStartY + dropPx, actionsEndY + dropPx, t).roundToInt())
                    }.graphicsLayer {
                        val t = scrollProgress()
                        alpha = (1f - t * 2.6f).coerceIn(0f, 1f)
                    },
        ) {
            VibraAutoDjBlurCrossfade(
                targetState = isLoading,
                modifier = Modifier.fillMaxWidth(),
                maxBlur = VibraRevealTokens.RevealBlur,
                drift = VibraRevealTokens.SubtleDrift,
                durationMs = VibraRevealTokens.RevealDurationMs,
            ) { loading ->
                if (loading) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(VibraDimens.PlayShuffleGap),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .width(92.dp)
                                    .height(actionButtonHeight)
                                    .artistGlassSurface(
                                        shape = CircleShape,
                                        blurRadius = 20.dp,
                                        enabled = behindHeroBlurEnabled,
                                        role = VibraGlassRole.Content,
                                    ),
                        )
                        Box(
                            modifier =
                                Modifier
                                    .size(actionButtonHeight)
                                    .artistGlassSurface(
                                        shape = CircleShape,
                                        blurRadius = 20.dp,
                                        enabled = behindHeroBlurEnabled,
                                        role = VibraGlassRole.Content,
                                    ),
                        )
                        Spacer(Modifier.weight(1f))
                        Box(
                            modifier =
                                Modifier
                                    .width(102.dp)
                                    .height(actionButtonHeight)
                                    .artistGlassSurface(
                                        shape = CircleShape,
                                        blurRadius = 20.dp,
                                        enabled = behindHeroBlurEnabled,
                                        role = VibraGlassRole.Content,
                                    ),
                        )
                    }
                } else if (onPlay != null || onShuffle != null || (canFollow && onToggleFollow != null)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(VibraDimens.PlayShuffleGap),
                    ) {
                        if (onPlay != null) {
                            VibraGlassPillButton(
                                text = stringResource(R.string.play),
                                icon = VibraIcons.Play,
                                height = actionButtonHeight,
                                iconSize = 16.dp,
                                useRealBlur = behindHeroBlurEnabled,
                                interactive = heroInteractive,
                                role = VibraGlassRole.Content,
                                onClick = onPlay,
                            )
                        }
                        if (onShuffle != null) {
                            VibraGlassIconButton(
                                icon = VibraIcons.Shuffle,
                                contentDescription = stringResource(R.string.shuffle),
                                size = actionButtonHeight,
                                iconSize = 17.dp,
                                useRealBlur = behindHeroBlurEnabled,
                                interactive = heroInteractive,
                                role = VibraGlassRole.Content,
                                onClick = onShuffle,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        if (canFollow && onToggleFollow != null) {
                            VibraGlassPillButton(
                                text =
                                    stringResource(
                                        if (isFollowing) R.string.vibra_artist_following else R.string.vibra_artist_follow,
                                    ),
                                icon = if (isFollowing) VibraIcons.Check else VibraIcons.UserPlus,
                                height = actionButtonHeight,
                                iconSize = 16.dp,
                                useRealBlur = behindHeroBlurEnabled,
                                interactive = heroInteractive,
                                role = VibraGlassRole.Content,
                                onClick = onToggleFollow,
                                modifier = Modifier.animateContentSize(Liquid.spatial()),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MorphingArtistHeader(
    viewportWidth: Dp,
    topPadding: Dp,
    baseHeroHeight: Dp,
    logoHeroDropDp: () -> Float,
    tintedBackColor: Color,
    artistName: String,
    avatarUrl: String?,
    artistLogo: TitleLogo?,
    headerState: VibraCollapsibleHeaderState,
    isLoading: Boolean,
    onBack: () -> Unit,
    onBackLongClick: (() -> Unit)?,
    onExpandToHero: () -> Unit,
    onMoreClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val animationsDisabled = rememberReducedMotion()
    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val viewportWidthPx = with(density) { viewportWidth.toPx() }
    val statusTopPx = with(density) { topPadding.toPx() }
    val titleBlurPx = with(density) { 10.dp.toPx() }

    // 48 dp TopBar rail midline (statusTop + 10 dp + 24 dp = statusTop + 34 dp)
    val railTopPx = statusTopPx + with(density) { 10.dp.toPx() }
    val railCenterY = railTopPx + with(density) { (VibraDimens.TopBarButtonHeight * 0.5f).toPx() }

    val compactBtnPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }
    val minSlotGapPx = with(density) { 12.dp.toPx() }
    val avatarSize = 28.dp
    val avatarSizePx = with(density) { avatarSize.toPx() }
    val avatarGapPx = with(density) { 8.dp.toPx() }

    val actionsStartY = statusTopPx + with(density) { (baseHeroHeight - 54.dp).toPx() }
    val subtitleStartY = actionsStartY - with(density) { 23.dp.toPx() }

    // Auto DJ-style blur-dissolve between Text Hero (0f) <-> Artist Logo Hero (1f) with ZERO snap!
    val logoBitmap = artistLogo?.bitmap
    val hasLogo = artistLogo != null && logoBitmap != null
    val logoRevealState =
        animateFloatAsState(
            targetValue = if (hasLogo) 1f else 0f,
            animationSpec = tween(durationMillis = if (animationsDisabled) 0 else VibraRevealTokens.CrossfadeDurationMs, easing = FastOutSlowInEasing),
            label = "artistLogoBlend",
        )
    val showLogoLayer by remember(logoRevealState) {
        derivedStateOf { logoRevealState.value > 0.005f }
    }
    val showTextTitleLayer by remember(logoRevealState) {
        derivedStateOf { logoRevealState.value < 0.995f }
    }

    var heroTitleWidthPx by remember { mutableIntStateOf(0) }
    var compactTitleWidthPx by remember { mutableIntStateOf(0) }

    val hasRightButton = onMoreClick != null
    val leftBoundX = gutterPx + compactBtnPx + minSlotGapPx
    val rightBoundX = viewportWidthPx - gutterPx - (if (hasRightButton) compactBtnPx + minSlotGapPx else 0f)
    val availableCenterW = (rightBoundX - leftBoundX).coerceAtLeast(64f)
    val maxTitleW = (availableCenterW - avatarSizePx - avatarGapPx).coerceAtLeast(48f)

    // Uniform compact scale: 26 sp Bold in hero -> 15 sp in TopBar rail.
    // Longer artist names fit cleanly; excessively long ones scroll smoothly via VibraMarquee.
    val targetTitleScale = 15f / 26f
    val maxUnscaledTitleW =
        minOf(
            (viewportWidth - VibraDimens.Gutter * 2).coerceAtLeast(160.dp),
            with(density) { (maxTitleW / targetTitleScale).toDp() }.coerceAtLeast(120.dp),
        )
    val collapsedTitleW =
        if (hasLogo) {
            compactTitleWidthPx.toFloat().coerceAtMost(maxTitleW)
        } else {
            (heroTitleWidthPx * targetTitleScale).coerceAtMost(maxTitleW)
        }
    val collapsedGroupW = avatarSizePx + avatarGapPx + collapsedTitleW
    val maxGroupX = (rightBoundX - collapsedGroupW).coerceAtLeast(leftBoundX)
    val avatarEndX = ((viewportWidthPx - collapsedGroupW) * 0.5f).coerceIn(leftBoundX, maxGroupX)
    val avatarEndY = railCenterY - avatarSizePx * 0.5f

    // Without signature: LEFT-ALIGNED at gutterPx, sitting tightly 2 dp above caption
    val heroTitleStartX = gutterPx
    val heroTitleAnchorBottomY = subtitleStartY - with(density) { 2.dp.toPx() }

    // ALWAYS follows headerState.progress directly (0f on initial open — NEVER jumps from 1f!)
    val scrollProgress: () -> Float = { headerState.progress.coerceIn(0f, 1f) }
    val topBarInteractive by remember(headerState) {
        derivedStateOf { headerState.progress > 0.5f }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)
        // Masked hardware 15 dp top edge blur & portrait-tinted Noir dissolve (appears smoothly on scroll)
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach,
            backColor = tintedBackColor,
            visibilityAlpha = scrollProgress,
        )

        // Slot 1 (Left): `< Back` glass pill collapsing smoothly into a 48 dp `[<]` circle
        Box(
            modifier =
                Modifier.offset {
                    IntOffset(gutterPx.roundToInt(), railTopPx.roundToInt())
                },
        ) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur, backgroundColor = tintedBackColor) {
                VibraCollapsibleGlassPillButton(
                    text = stringResource(R.string.vibra_back),
                    icon = VibraIcons.Back,
                    onClick = onBack,
                    onLongClick = onBackLongClick,
                    collapseProgress = scrollProgress,
                    expandedHeight = VibraDimens.TopBarButtonHeight,
                    compactSize = VibraDimens.TopBarButtonHeight,
                    iconSize = 18.dp,
                    useRealBlur = true,
                )
            }
        }

        // Slot 3 (Right): `⋯` 48 dp glass circle ALWAYS anchored on the TopBar rail (zero pop-in asymmetry)
        if (onMoreClick != null) {
            val moreAlphaState =
                animateFloatAsState(
                    targetValue = if (isLoading) 0.55f else 1f,
                    animationSpec = VibraMotion.fadeDefault(),
                    label = "artistMoreAlpha",
                )
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset {
                            IntOffset((-gutterPx).roundToInt(), railTopPx.roundToInt())
                        }.graphicsLayer {
                            alpha = moreAlphaState.value
                        },
            ) {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur, backgroundColor = tintedBackColor) {
                    VibraGlassIconButton(
                        icon = VibraIcons.MenuDots,
                        contentDescription = stringResource(R.string.vibra_more),
                        onClick = onMoreClick,
                        enabled = !isLoading,
                        size = VibraDimens.TopBarButtonHeight,
                        iconSize = 20.dp,
                        useRealBlur = true,
                    )
                }
            }
        }

        // Slot 2a (Center Mini-Avatar): 28 dp circular artist avatar arriving beside title on scroll
        if (artistName.isNotEmpty()) {
            Box(
                modifier =
                    Modifier
                        .size(avatarSize)
                        .graphicsLayer {
                            val t = scrollProgress()
                            val reveal = ((t - 0.34f) / 0.66f).coerceIn(0f, 1f)
                            translationX = avatarEndX
                            translationY = avatarEndY + (1f - reveal) * 10.dp.toPx()
                            val s = lerpFloat(1.14f, 1f, reveal)
                            scaleX = s
                            scaleY = s
                            alpha = if (collapsedTitleW > 0f) reveal else 0f
                        }.clip(CircleShape)
                        .border(0.75.dp, VibraNoir.SurfaceStroke, CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = topBarInteractive,
                            onClick = onExpandToHero,
                        ),
            ) {
                VibraArtwork(
                    url = avatarUrl,
                    shape = CircleShape,
                    sizePx = SmallArtworkPx,
                    fallbackIcon = VibraIcons.User,
                    participateInExpansionFlight = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        val realBlur = rememberRealBlurEnabled()
        val titleBlurBleed = if (realBlur) blurBleedFor(10.dp) else 0.dp

        // Hero Artist Logo — centered above caption, enters with Auto DJ blur-dissolve
        if (logoBitmap != null && showLogoLayer) {
            val aspect = artistLogo.aspect.coerceIn(0.45f, 6f)
            val maxLogoHeightPx = with(density) { 76.dp.toPx() }
            val maxLogoWidthPx = (viewportWidthPx * 0.74f).coerceAtMost(with(density) { 276.dp.toPx() })
            val logoH = minOf(maxLogoWidthPx / aspect, maxLogoHeightPx).roundToInt().coerceAtLeast(1)
            val logoW = (logoH * aspect).roundToInt().coerceAtLeast(1)
            val logoStartX = (viewportWidthPx - logoW) * 0.5f
            val logoStartY = subtitleStartY - with(density) { 6.dp.toPx() } - logoH

            Image(
                bitmap = logoBitmap,
                contentDescription = artistName,
                contentScale = ContentScale.Fit,
                modifier =
                    Modifier
                        .layout { measurable, _ ->
                            val placeable = measurable.measure(Constraints.fixed(logoW, logoH))
                            layout(logoW, logoH) { placeable.place(0, 0) }
                        }.vibraUnboundedBlurLayer(bleed = titleBlurBleed) {
                            val t = scrollProgress()
                            val scrollFade = (1f - t * 3.4f).coerceIn(0f, 1f)
                            val enter = logoRevealState.value
                            val dropPx = logoHeroDropDp().dp.toPx()
                            transformOrigin = TransformOrigin(0.5f, 0.5f)
                            translationX = logoStartX
                            translationY = logoStartY + dropPx + (1f - enter) * 10.dp.toPx() - t * 24.dp.toPx()
                            val s = lerpFloat(0.955f, 1f, enter) * lerpFloat(1f, 0.85f, t)
                            scaleX = s
                            scaleY = s
                            alpha = enter * scrollFade
                            renderEffect =
                                if (realBlur && enter < 0.995f) cachedDetailBlurEffect((1f - enter) * titleBlurPx) else null
                        },
            )
        }

        // Slot 2b (Title):
        //  • Auto DJ blur-dissolve between skeleton pill (when no preview name yet) and 26 sp Bold title
        //  • Morphs smoothly into TopBar rail on scroll, and blur-dissolves out if artist logo arrives!
        if (showTextTitleLayer) {
            Box(
                modifier =
                    Modifier
                        .widthIn(max = maxUnscaledTitleW)
                        .onSizeChanged {
                            if (heroTitleWidthPx != it.width) heroTitleWidthPx = it.width
                        }.graphicsLayer {
                            clip = false
                            val t = scrollProgress()
                            val outFactor = logoRevealState.value * (1f - t)
                            val dropPx = logoHeroDropDp().dp.toPx()
                            val measuredW = size.width
                            val measuredH = size.height
                            val liveScaledW = (measuredW * targetTitleScale).coerceAtMost(maxTitleW)
                            val liveGroupW = avatarSizePx + avatarGapPx + liveScaledW
                            val liveMaxGroupX = (rightBoundX - liveGroupW).coerceAtLeast(leftBoundX)
                            val liveAvatarEndX = ((viewportWidthPx - liveGroupW) * 0.5f).coerceIn(leftBoundX, liveMaxGroupX)
                            val liveTitleEndX = liveAvatarEndX + avatarSizePx + avatarGapPx
                            val liveStartY = heroTitleAnchorBottomY + dropPx - measuredH
                            val liveEndY = railCenterY - measuredH * 0.5f
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            translationX = lerpFloat(heroTitleStartX, liveTitleEndX, t)
                            translationY = lerpFloat(liveStartY, liveEndY, t) - outFactor * 10.dp.toPx()
                            val s = lerpFloat(1f, targetTitleScale, t) * (1f - 0.035f * outFactor)
                            scaleX = s
                            scaleY = s
                            alpha = (1f - outFactor).coerceIn(0f, 1f)
                        }.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = topBarInteractive && artistName.isNotEmpty(),
                            onClick = onExpandToHero,
                        ),
            ) {
                Box(
                    modifier =
                        Modifier.vibraUnboundedBlurLayer(bleed = titleBlurBleed) {
                            val outFactor = logoRevealState.value * (1f - scrollProgress())
                            renderEffect =
                                if (realBlur && outFactor > 0.005f) cachedDetailBlurEffect(outFactor * titleBlurPx) else null
                        },
                ) {
                VibraAutoDjBlurCrossfade(
                    targetState = artistName.ifBlank { null },
                    contentAlignment = Alignment.CenterStart,
                    maxBlur = VibraRevealTokens.RevealBlur,
                    drift = VibraRevealTokens.SubtleDrift,
                    durationMs = VibraRevealTokens.RevealDurationMs,
                ) { resolvedTitle ->
                    if (resolvedTitle == null) {
                        val skeletonAlpha = rememberSkeletonAlphaState()
                        VibraSkeletonBox(
                            alphaProvider = { skeletonAlpha.value * 0.55f },
                            shape = CircleShape,
                            modifier = Modifier.width(172.dp).height(26.dp),
                        )
                    } else {
                        VibraMarquee(
                            text = resolvedTitle,
                            style =
                                MaterialTheme.typography.headlineMedium.copy(
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 30.sp,
                                    letterSpacing = (-0.3).sp,
                                ),
                            color = VibraNoir.Accent,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                }
                }
            }
        }

        // Compact TopBar title layer when artist logo owns the hero (glides cleanly into rail on scroll)
        if (artistName.isNotEmpty() && showLogoLayer) {
            VibraMarquee(
                text = artistName,
                paused = { scrollProgress() < 0.34f },
                style =
                    MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                color = VibraNoir.Accent,
                modifier =
                    Modifier
                        .widthIn(max = with(density) { maxTitleW.toDp() })
                        .onSizeChanged {
                            if (compactTitleWidthPx != it.width) compactTitleWidthPx = it.width
                        }.graphicsLayer {
                            val t = scrollProgress()
                            val reveal = ((t - 0.34f) / 0.66f).coerceIn(0f, 1f)
                            val liveTitleW = size.width.coerceAtMost(maxTitleW)
                            val liveGroupW = avatarSizePx + avatarGapPx + liveTitleW
                            val liveMaxGroupX = (rightBoundX - liveGroupW).coerceAtLeast(leftBoundX)
                            val liveAvatarEndX = ((viewportWidthPx - liveGroupW) * 0.5f).coerceIn(leftBoundX, liveMaxGroupX)
                            translationX = liveAvatarEndX + avatarSizePx + avatarGapPx
                            translationY = (railCenterY - size.height * 0.5f) + (1f - reveal) * 10.dp.toPx()
                            alpha = reveal * logoRevealState.value
                        }.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = topBarInteractive,
                            onClick = onExpandToHero,
                        ).semantics { heading() },
            )
        }
    }
}

@Immutable
private sealed interface HeroCaptionState {
    data object Loading : HeroCaptionState

    data class Centered(val text: String) : HeroCaptionState

    data class Left(val text: String) : HeroCaptionState
}

/**
 * Unified release spotlight slot on the Artist screen.
 *
 * When both [latestRelease] and [upcomingRelease] are available, places them side-by-side inside a
 * horizontal pager (`beyondViewportPageCount = 0`) so the feed keeps its compact height. Swiping
 * between them cross-dissolves the section header (`Latest release` <-> `Upcoming`) with the same
 * Auto DJ blur-dissolve transition used by the hero monthly listeners caption.
 */
@Composable
fun ArtistReleaseSpotlightSection(
    latestRelease: ArtistLatestReleaseCardModel?,
    upcomingRelease: UpcomingRelease?,
    onLatestClick: (ArtistLatestReleaseCardModel) -> Unit,
    onLatestLongClick: ((ArtistLatestReleaseCardModel) -> Unit)?,
    onUpcomingClick: ((UpcomingRelease) -> Unit)?,
    isUpcomingReminded: Boolean = false,
    onUpcomingRemindClick: ((UpcomingRelease) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (latestRelease == null && upcomingRelease == null) return

    val latestTitle = stringResource(R.string.vibra_artist_latest_release)
    val upcomingTitle = stringResource(R.string.vibra_artist_upcoming_release)

    Column(modifier = modifier.fillMaxWidth()) {
        if (latestRelease != null && upcomingRelease != null) {
            val pagerState = rememberPagerState(pageCount = { 2 })
            val scope = rememberCoroutineScope()
            val haptics = rememberVibraHaptics()
            val activeHeaderTitle = if (pagerState.currentPage == 0) latestTitle else upcomingTitle

            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                VibraAutoDjBlurCrossfade(
                    targetState = activeHeaderTitle,
                    modifier = Modifier.weight(1f, fill = false),
                    contentAlignment = Alignment.CenterStart,
                    maxBlur = 7.dp,
                    drift = 6.dp,
                    durationMs = 420,
                ) { title ->
                    Text(
                        text = title,
                        style =
                            MaterialTheme.typography.titleLarge.copy(
                                fontSize = 19.sp,
                                lineHeight = 23.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.2).sp,
                            ),
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                }

                val pageScrollSpec = Liquid.spatial<Float>()
                Row(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = {
                                    haptics.tick()
                                    val nextPage = if (pagerState.currentPage == 0) 1 else 0
                                    scope.launch {
                                        pagerState.animateScrollToPage(
                                            page = nextPage,
                                            animationSpec = pageScrollSpec,
                                        )
                                    }
                                },
                            ).padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtistReleaseSpotlightDots(pagerState = pagerState)
                }
            }

            HorizontalPager(
                state = pagerState,
                pageSpacing = 12.dp,
                beyondViewportPageCount = 0,
                modifier = Modifier.fillMaxWidth(),
            ) { page ->
                if (page == 0) {
                    ArtistLatestReleaseCard(
                        release = latestRelease,
                        onClick = { onLatestClick(latestRelease) },
                        onLongClick = onLatestLongClick?.let { long -> { long(latestRelease) } },
                    )
                } else {
                    ArtistUpcomingReleaseCard(
                        release = upcomingRelease,
                        isReminded = isUpcomingReminded,
                        onRemindClick = onUpcomingRemindClick?.let { remind -> { remind(upcomingRelease) } },
                        onClick = onUpcomingClick?.let { click -> { click(upcomingRelease) } },
                    )
                }
            }
        } else if (latestRelease != null) {
            ArtistSectionHeader(
                title = latestTitle,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            ArtistLatestReleaseCard(
                release = latestRelease,
                onClick = { onLatestClick(latestRelease) },
                onLongClick = onLatestLongClick?.let { long -> { long(latestRelease) } },
            )
        } else if (upcomingRelease != null) {
            ArtistSectionHeader(
                title = upcomingTitle,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            ArtistUpcomingReleaseCard(
                release = upcomingRelease,
                isReminded = isUpcomingReminded,
                onRemindClick = onUpcomingRemindClick?.let { remind -> { remind(upcomingRelease) } },
                onClick = onUpcomingClick?.let { click -> { click(upcomingRelease) } },
            )
        }
    }
}

@Composable
private fun ArtistReleaseSpotlightDots(pagerState: androidx.compose.foundation.pager.PagerState) {
    repeat(2) { index ->
        val selected = pagerState.currentPage == index
        val dotWidth by animateDpAsState(
            targetValue = if (selected) 16.dp else 5.dp,
            animationSpec = Liquid.spatial(),
            label = "releaseSpotlightDotWidth_$index",
        )
        val dotColor by animateColorAsState(
            targetValue = if (selected) VibraNoir.Accent else VibraNoir.Accent.copy(alpha = 0.28f),
            animationSpec = Liquid.effects(),
            label = "releaseSpotlightDotColor_$index",
        )
        Box(
            modifier =
                Modifier
                    .width(dotWidth)
                    .height(5.dp)
                    .clip(CircleShape)
                    .background(dotColor),
        )
    }
}

/**
 * "Upcoming" countdown card (`96 dp` cover, unified Noir glass surface) displaying an artist's
 * announced future album, EP or single with a live day countdown pill.
 */
@Composable
fun ArtistUpcomingReleaseCard(
    release: UpcomingRelease,
    modifier: Modifier = Modifier,
    isReminded: Boolean = false,
    onRemindClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    val cardShape = radii.glassCardShape
    val coverShape = remember(cardShape) { app.vibra.ui.theme.insetRoundedShape(cardShape, 8.dp) }
    val colors = VibraTheme.colors
    val fill = if (pressed && onClick != null) colors.contentGlassTapped else colors.contentGlassTint

    val today = remember { LocalDate.now() }
    val daysRemaining = remember(release.releaseDate, today) { release.daysUntil(today) }
    val locale = remember { Locale.getDefault() }

    val countdownLabel =
        when {
            daysRemaining != null && daysRemaining <= 1L ->
                stringResource(R.string.vibra_artist_upcoming_tomorrow)

            daysRemaining != null ->
                pluralStringResource(
                    R.plurals.vibra_artist_upcoming_days,
                    daysRemaining.toInt(),
                    daysRemaining.toInt(),
                )

            release.releaseYearMonth != null ->
                remember(release.releaseYearMonth, locale) {
                    release.releaseYearMonth
                        .format(DateTimeFormatter.ofPattern("MMMM yyyy", locale))
                        .replaceFirstChar { it.titlecase(locale) }
                }

            else -> stringResource(R.string.vibra_artist_upcoming_release)
        }

    val kindLabel =
        when (release.kind) {
            UpcomingReleaseKind.ALBUM -> stringResource(R.string.vibra_artist_upcoming_album)
            UpcomingReleaseKind.EP -> stringResource(R.string.ep)
            UpcomingReleaseKind.SINGLE -> stringResource(R.string.release_type_single)
        }
    val trackCountLabel =
        release.trackCount?.takeIf { it > 0 }?.let { count ->
            pluralStringResource(R.plurals.vibra_artist_upcoming_tracks, count, count)
        }
    val subtitleLine =
        remember(kindLabel, trackCountLabel) {
            listOfNotNull(kindLabel, trackCountLabel).joinToString(" · ")
        }
    val formattedDate =
        remember(release.releaseDate, locale) {
            release.releaseDate?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                haptics.press()
                                onClick()
                            },
                        )
                    } else {
                        Modifier
                    },
                ).vibraPressScale(pressed && onClick != null, VibraPressScale.Card)
                .artistGlassSurface(shape = cardShape, blurRadius = VibraBlurTokens.SurfaceBlur, tint = fill)
                .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(96.dp)
                    .clip(coverShape)
                    .border(0.75.dp, VibraNoir.SurfaceStroke, coverShape),
        ) {
            VibraArtwork(
                url = release.artworkUrl,
                shape = coverShape,
                sizePx = 420,
                fallbackIcon = VibraIcons.Album,
                ytimgResizePolicy = YtimgResizePolicy.PreserveOriginal,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Column(
            modifier = Modifier.weight(1f).padding(end = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .border(0.75.dp, VibraNoir.SurfaceStroke, CircleShape)
                        .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                Text(
                    text = countdownLabel.uppercase(locale),
                    style =
                        MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.6.sp,
                        ),
                    color = VibraNoir.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Text(
                text = release.title,
                style =
                    MaterialTheme.typography.titleLarge.copy(
                        fontSize = 19.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.2).sp,
                    ),
                color = VibraNoir.Accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            Text(
                text = subtitleLine,
                style =
                    MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                color = VibraNoir.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (!formattedDate.isNullOrBlank() || onRemindClick != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!formattedDate.isNullOrBlank()) {
                        Text(
                            text = formattedDate,
                            style =
                                MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                            color = VibraNoir.Secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }

                    if (onRemindClick != null) {
                        val pillFill by animateColorAsState(
                            targetValue = if (isReminded) VibraNoir.Accent else Color.White.copy(alpha = 0.12f),
                            animationSpec = Liquid.effects(),
                            label = "upcomingRemindFill",
                        )
                        val pillContent by animateColorAsState(
                            targetValue = if (isReminded) VibraNoir.Back else VibraNoir.Accent,
                            animationSpec = Liquid.effects(),
                            label = "upcomingRemindContent",
                        )
                        Row(
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .background(pillFill)
                                    .border(
                                        width = 0.75.dp,
                                        color = if (isReminded) Color.Transparent else VibraNoir.SurfaceStroke,
                                        shape = CircleShape,
                                    ).clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        role = Role.Button,
                                        onClick = {
                                            haptics.tick()
                                            onRemindClick()
                                        },
                                    ).padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                painter = painterResource(if (isReminded) VibraIcons.Check else VibraIcons.Bell),
                                contentDescription = null,
                                tint = pillContent,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text =
                                    stringResource(
                                        if (isReminded) {
                                            R.string.vibra_upcoming_reminded
                                        } else {
                                            R.string.vibra_upcoming_remind_me
                                        },
                                    ),
                                style =
                                    MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.sp,
                                        lineHeight = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                color = pillContent,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Dense, real-glass ("Superfici/Vetro" 24 dp blur + 42% translucent charcoal + specular rim)
 * "Latest release" card (`96 dp` cover, `112 dp` total height).
 */
@Composable
fun ArtistLatestReleaseCard(
    release: ArtistLatestReleaseCardModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    val cardShape = radii.glassCardShape
    val coverShape = remember(cardShape) { app.vibra.ui.theme.insetRoundedShape(cardShape, 8.dp) }
    val colors = VibraTheme.colors
    val fill = if (pressed) colors.contentGlassTapped else colors.contentGlassTint
    val metaLine =
        remember(release.year, release.subtitleSuffix) {
            listOfNotNull(
                release.subtitleSuffix?.takeIf { it.isNotBlank() },
                release.year?.toString(),
            ).joinToString(" · ")
        }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    expansionShape = cardShape,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick =
                        onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ).artistGlassSurface(shape = cardShape, blurRadius = 24.dp, tint = fill)
                .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(96.dp)
                    .clip(coverShape)
                    .border(0.75.dp, VibraNoir.SurfaceStroke, coverShape),
        ) {
            VibraArtwork(
                url = release.thumbnailUrl,
                shape = coverShape,
                sizePx = 420,
                fallbackIcon = VibraIcons.Album,
                ytimgResizePolicy = YtimgResizePolicy.PreserveOriginal,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Column(
            modifier = Modifier.weight(1f).padding(end = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = release.title,
                style =
                    MaterialTheme.typography.titleLarge.copy(
                        fontSize = 19.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.2).sp,
                    ),
                color = VibraNoir.Accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.expansionElement(release.title, "title"),
            )
            if (metaLine.isNotBlank()) {
                Text(
                    text = metaLine,
                    style =
                        MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    color = VibraNoir.Secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Single frosted Noir glass card (real 24 dp Haze blur on ONE outer surface, zero per-row blur!)
 * holding the fixed 4-track "Popular" list (`52 dp` dense rows) — matches Figma & reference 1:1.
 */
@Composable
fun ArtistPopularGlassCard(
    tracks: List<ArtistPopularTrackEntry>,
    modifier: Modifier = Modifier,
) {
    if (tracks.isEmpty()) return
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    val cardShape = radii.glassCardShape
    val rowShape = radii.glassRowShape
    val thumbShape = radii.glassThumbShape
    val haptics = rememberVibraHaptics()

    val tappedFill = VibraTheme.colors.contentGlassTapped

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .artistGlassSurface(shape = cardShape, blurRadius = 24.dp)
                .padding(5.dp),
    ) {
        tracks.forEach { track ->
            val interactionSource = remember(track.id) { MutableInteractionSource() }
            val pressed by interactionSource.collectIsPressedAsState()
            val innerBg by animateColorAsState(
                targetValue =
                    when {
                        pressed -> tappedFill
                        track.isActive -> Color.White.copy(alpha = 0.08f)
                        else -> Color.Transparent
                    },
                animationSpec = Liquid.effects(),
                label = "popularRowBg",
            )

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(rowShape)
                        .background(innerBg)
                        .combinedClickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                haptics.press()
                                track.onClick()
                            },
                            onLongClick = {
                                haptics.longPress()
                                track.onLongClick()
                            },
                        ).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(38.dp)
                            .clip(thumbShape)
                            .border(0.75.dp, VibraNoir.SurfaceStroke, thumbShape),
                    contentAlignment = Alignment.Center,
                ) {
                    VibraArtwork(
                        url = track.thumbnailUrl,
                        shape = thumbShape,
                        sizePx = SmallArtworkPx,
                        fallbackIcon = VibraIcons.MusicNote,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (track.isActive) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.48f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(if (track.isPlaying) VibraIcons.Pause else VibraIcons.Play),
                                contentDescription = null,
                                tint = VibraNoir.Accent,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = track.title,
                        style =
                            MaterialTheme.typography.titleMedium.copy(
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    app.vibra.ui.components.VibraTrackSubtitleRow(
                        subtitle = track.subtitle,
                        songId = track.id,
                        isExplicit = track.isExplicit,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 14.sp),
                        color = VibraNoir.Secondary,
                        badgeSize = 11.dp,
                        explicitBadgeSize = 12.dp,
                        badgeSpacing = 3.5.dp,
                        badgeToSubtitleSpacing = 7.dp,
                    )
                }

                if (!track.durationText.isNullOrBlank()) {
                    Text(
                        text = track.durationText,
                        style =
                            MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.sp,
                                lineHeight = 15.sp,
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                        color = VibraNoir.Accent.copy(alpha = 0.84f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * Adaptive Discography Bento grid with zero empty holes for any album count:
 * - `1` item: single large 1:1 cover
 * - `2` items: 2 equal 1:1 covers side-by-side
 * - `3` items: exact `1 + (1+1)` Bento (`left = 2s + gap` 1:1 square, right column = two stacked `s × s` 1:1 squares)
 * - `4` items: balanced `2×2` grid of 4 equal 1:1 covers
 * - `5+` items: `1 + (2×2)` Bento (1 large 1:1 left + 4 compact 1:1 covers on right).
 */
@Composable
fun ArtistDiscographyBento(
    tiles: List<ArtistDiscographyTile>,
    modifier: Modifier = Modifier,
) {
    if (tiles.isEmpty()) return

    val gap = 10.dp
    val primary = tiles[0]

    when (tiles.size) {
        1 -> {
            Row(
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                ArtistDiscographyPrimaryCover(
                    tile = primary,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.weight(1f))
            }
            return
        }

        2 -> {
            Row(
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                ArtistDiscographyPrimaryCover(tile = primary, modifier = Modifier.weight(1f))
                ArtistDiscographyPrimaryCover(tile = tiles[1], modifier = Modifier.weight(1f))
            }
            return
        }

        3 -> {
            // Exact 1 + (1+1) Bento: 3*small + 2*gap = maxWidth, left = 2*small + gap -> ALL 3 tiles are exact 1:1 squares!
            BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
                val smallSize = ((maxWidth - gap * 2) / 3f).coerceAtLeast(64.dp)
                val leftSize = smallSize * 2 + gap
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArtistDiscographyPrimaryCover(
                        tile = primary,
                        modifier = Modifier.size(leftSize),
                    )
                    Column(
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        VibraAlbumCover(
                            title = tiles[1].title,
                            subtitle = null,
                            artworkUrl = tiles[1].artworkUrl,
                            onClick = tiles[1].onClick,
                            onLongClick = tiles[1].onLongClick,
                            kind = MediaCardKind.Album,
                            compact = true,
                            cornerRadius = 20.dp,
                            modifier = Modifier.size(smallSize),
                        )
                        VibraAlbumCover(
                            title = tiles[2].title,
                            subtitle = null,
                            artworkUrl = tiles[2].artworkUrl,
                            onClick = tiles[2].onClick,
                            onLongClick = tiles[2].onLongClick,
                            kind = MediaCardKind.Album,
                            compact = true,
                            cornerRadius = 20.dp,
                            modifier = Modifier.size(smallSize),
                        )
                    }
                }
            }
            return
        }

        4 -> {
            Column(
                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    ArtistDiscographyPrimaryCover(tile = tiles[0], modifier = Modifier.weight(1f))
                    ArtistDiscographyPrimaryCover(tile = tiles[1], modifier = Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    ArtistDiscographyPrimaryCover(tile = tiles[2], modifier = Modifier.weight(1f))
                    ArtistDiscographyPrimaryCover(tile = tiles[3], modifier = Modifier.weight(1f))
                }
            }
            return
        }
    }

    val cell1 = tiles[1]
    val cell2 = tiles[2]
    val cell3 = tiles[3]
    val cell4 = tiles[4]

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtistDiscographyPrimaryCover(
            tile = primary,
            modifier = Modifier.weight(1f),
        )

        Column(
            modifier = Modifier.weight(1f).aspectRatio(1f),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                VibraAlbumCover(
                    title = cell1.title,
                    subtitle = null,
                    artworkUrl = cell1.artworkUrl,
                    onClick = cell1.onClick,
                    onLongClick = cell1.onLongClick,
                    kind = MediaCardKind.Album,
                    compact = true,
                    cornerRadius = 20.dp,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                VibraAlbumCover(
                    title = cell2.title,
                    subtitle = null,
                    artworkUrl = cell2.artworkUrl,
                    onClick = cell2.onClick,
                    onLongClick = cell2.onLongClick,
                    kind = MediaCardKind.Album,
                    compact = true,
                    cornerRadius = 20.dp,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                VibraAlbumCover(
                    title = cell3.title,
                    subtitle = null,
                    artworkUrl = cell3.artworkUrl,
                    onClick = cell3.onClick,
                    onLongClick = cell3.onLongClick,
                    kind = MediaCardKind.Album,
                    compact = true,
                    cornerRadius = 20.dp,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                VibraAlbumCover(
                    title = cell4.title,
                    subtitle = null,
                    artworkUrl = cell4.artworkUrl,
                    onClick = cell4.onClick,
                    onLongClick = cell4.onLongClick,
                    kind = MediaCardKind.Album,
                    compact = true,
                    cornerRadius = 20.dp,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun ArtistDiscographyPrimaryCover(
    tile: ArtistDiscographyTile,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val shape = app.vibra.ui.theme.LocalVibraRadii.current.glassCardShape

    Box(
        modifier =
            modifier
                .aspectRatio(1f)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    expansionShape = shape,
                    onClick = {
                        haptics.press()
                        tile.onClick()
                    },
                    onLongClick =
                        tile.onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ).clip(shape)
                .background(Color(0xFF202024), shape),
    ) {
        VibraArtwork(
            url = tile.artworkUrl,
            shape = RectangleShape,
            sizePx = 540,
            fallbackIcon = VibraIcons.Album,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.50f to Color.Transparent,
                            0.82f to Color(0x99000000),
                            1.0f to Color(0xDE000000),
                        ),
                    ),
        )
        Text(
            text = tile.title,
            style =
                MaterialTheme.typography.titleMedium.copy(
                    fontSize = 15.5.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
            color = VibraNoir.Accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
        )
        Box(modifier = Modifier.fillMaxSize().border(1.dp, VibraNoir.SurfaceStroke, shape))
    }
}

/**
 * Coherent, frosted-glass Noir feed skeleton matching the exact dense `Latest release` (`112 dp`)
 * + `Popular` (`218 dp`) geometry so the Auto DJ blur cross-dissolve swaps with zero layout shift.
 */
@Composable
fun VibraArtistFeedSkeleton(modifier: Modifier = Modifier) {
    val alphaState = rememberSkeletonAlphaState()
    val softAlphaProvider: () -> Float = { alphaState.value * 0.44f }
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    val cardShape = radii.glassCardShape
    val coverShape = remember(cardShape) { app.vibra.ui.theme.insetRoundedShape(cardShape, 8.dp) }
    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        // Latest release skeleton (matches 19 sp header + 8 dp gap + 112 dp frosted card)
        VibraSkeletonBox(softAlphaProvider, Modifier.width(122.dp).height(18.dp), CircleShape)
        Spacer(Modifier.height(10.dp))
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .artistGlassSurface(shape = cardShape, blurRadius = 24.dp)
                    .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            VibraSkeletonBox(softAlphaProvider, Modifier.size(96.dp), coverShape)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                VibraSkeletonBox(softAlphaProvider, Modifier.fillMaxWidth(0.76f).height(19.dp), CircleShape)
                VibraSkeletonBox(softAlphaProvider, Modifier.width(68.dp).height(11.dp), CircleShape)
            }
        }

        // Popular skeleton (matches 14 dp top gap + 19 sp header + 8 dp gap + 4x52 dp frosted card)
        Spacer(Modifier.height(16.dp))
        VibraSkeletonBox(softAlphaProvider, Modifier.width(84.dp).height(18.dp), CircleShape)
        Spacer(Modifier.height(10.dp))
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .artistGlassSurface(shape = cardShape, blurRadius = 24.dp)
                    .padding(5.dp),
        ) {
            repeat(4) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VibraSkeletonBox(softAlphaProvider, Modifier.size(38.dp), radii.glassThumbShape)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        VibraSkeletonBox(softAlphaProvider, Modifier.fillMaxWidth(0.56f).height(13.dp), CircleShape)
                        VibraSkeletonBox(softAlphaProvider, Modifier.fillMaxWidth(0.30f).height(10.dp), CircleShape)
                    }
                    VibraSkeletonBox(softAlphaProvider, Modifier.width(26.dp).height(11.dp), CircleShape)
                }
            }
        }
    }
}

private val SoftFootMask =
    Brush.verticalGradient(
        0.52f to Color.Transparent,
        0.84f to Color.Black,
    )

private const val ArtistHeroPx = 1200

private fun lerpFloat(
    start: Float,
    stop: Float,
    fraction: Float,
): Float = start + (stop - start) * fraction
