/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable as foundationClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import app.vibra.ui.components.enrichmentLookupKeys
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import kotlin.math.roundToInt
import app.vibra.performance.ArtworkPalettes
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.applyStackBlur
import app.vibra.ui.components.compositeOverlayTint
import app.vibra.ui.components.isLikedSongsArtworkUrl
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.expansionElement
import app.vibra.ui.motion.independentTapFeedback
import app.vibra.ui.motion.vibraPressBackground
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.Album as LocalAlbum
import moe.rukamori.archivetune.db.entities.Playlist as LocalPlaylist
import moe.rukamori.archivetune.db.entities.Song as LocalSong
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.ui.utils.YtimgResizePolicy

private const val WIDE_BLEED_BITMAP_SIZE = 180
private const val WIDE_BLEED_BLUR_RADIUS = 14

private val WideBleedBitmapCache = LruCache<String, ImageBitmap>(24)

/** Releases pre-baked Wide Card Tipo B bitmaps under memory pressure. */
fun trimHomeWideBleedCache() {
    WideBleedBitmapCache.evictAll()
}

/**
 * Wide Card Tipo A (ref. *SANGHA* — Full-Bleed Dominant Cover):
 * - Full width, `22.dp` hardware-analytic [LocalVibraRadii.current.glassCardShape], `1.dp` hairline stroke.
 * - Full-bleed center-crop artwork + bottom-up dominant color gradient extracted from [ArtworkPalettes]
 *   (luminance-clamped for guaranteed white-text readability, cached in `drawWithCache`).
 * - Left-aligned bold title + muted metadata (`"MACE · Album · New release"`). Zero Play overlay.
 */
@Composable
internal fun HomeWideCoverCard(
    block: HomeBlock.WideCoverCard,
    showSectionTitles: Boolean,
    onItemClick: (HomeItemTarget) -> Unit,
    onItemLongClick: (HomeItemTarget) -> Unit,
    onBrowse: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = VibraTheme.colors
    val radii = LocalVibraRadii.current
    val shape = radii.glassCardShape
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val offlineAvailability = app.vibra.network.LocalOfflineAvailability.current
    val offlineAlpha =
        if (block.card.target.isAvailableOffline(offlineAvailability)) {
            1f
        } else {
            app.vibra.network.OfflineTapGuard.UNAVAILABLE_OFFLINE_ALPHA
        }

    val (enrichKey, enrichAlias) =
        remember(block.card.id, block.card.target, block.card.title, block.card.subtitle) {
            block.card.enrichmentLookupKeys()
        }
    val artworkUrl =
        app.vibra.ui.components.rememberEnrichedArtworkUrl(
            entityKey = enrichKey,
            fallbackUrl = block.card.artworkUrl,
            lookupAlias = enrichAlias,
        )
    val defaultTint = Color(0xFF1A1618)
    val likedTint = Color(0xFF5A0B3B)
    val peekedPalette =
        remember(artworkUrl) {
            artworkUrl
                ?.takeIf { it.isNotBlank() && !isLikedSongsArtworkUrl(it) }
                ?.let { ArtworkPalettes.peek(it) }
        }
    val hasCachedPalette =
        artworkUrl.isNullOrBlank() ||
            isLikedSongsArtworkUrl(artworkUrl) ||
            peekedPalette != null
    var targetTint by remember(artworkUrl) {
        mutableStateOf(
            when {
                isLikedSongsArtworkUrl(artworkUrl) -> likedTint
                else -> extractReadableDominantTint(peekedPalette) ?: defaultTint
            },
        )
    }
    if (!hasCachedPalette) {
        LaunchedEffect(artworkUrl) {
            val url = artworkUrl ?: return@LaunchedEffect
            val palette = ArtworkPalettes.load(context, url)
            extractReadableDominantTint(palette)?.let { targetTint = it }
        }
    }
    val gradientColorProvider: () -> Color =
        if (hasCachedPalette) {
            { targetTint }
        } else {
            val animated =
                animateColorAsState(
                    targetValue = targetTint,
                    animationSpec = Liquid.effects(LiquidSpeed.Default),
                    label = "wideCoverTint",
                )
            val provider: () -> Color = { animated.value }
            provider
        }

    HomeBlockSectionWrapper(
        header = block.sectionHeader,
        showSectionTitles = showSectionTitles,
        onBrowse = onBrowse,
        modifier = modifier,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(196.dp)
                    .combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        hapticFeedbackEnabled = false,
                        role = Role.Button,
                        expansionShape = shape,
                        onClick = {
                            haptics.press()
                            onItemClick(block.card.target)
                        },
                        onLongClick = {
                            onItemLongClick(block.card.target)
                        },
                    ).graphicsLayer {
                        alpha = offlineAlpha
                        clip = true
                        this.shape = shape
                    }.background(HomeCoverTileFallbackFill, shape),
        ) {
            VibraArtwork(
                url = artworkUrl,
                shape = RectangleShape,
                contentDescription = block.card.title,
                sizePx = 640,
                fallbackIcon = block.card.kind.defaultFallbackIcon,
                ytimgResizePolicy = YtimgResizePolicy.PreserveOriginal,
                modifier = Modifier.fillMaxSize(),
            )

            // Dominant bottom-up color gradient + contrast-safe dark floor, cached in drawWithCache.
            // Reads gradientColorState inside onDrawBehind so color transitions cause 0 recompositions.
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .clearAndSetSemantics {}
                        .drawWithCache {
                            val contrastSafety =
                                Brush.verticalGradient(
                                    0.00f to Color.Transparent,
                                    0.62f to Color.Transparent,
                                    1.00f to Color.Black.copy(alpha = 0.22f),
                                )
                            var cachedColor = Color.Unspecified
                            var cachedDominantBrush: Brush? = null
                            onDrawBehind {
                                val current = gradientColorProvider()
                                val dominantBrush =
                                    if (cachedDominantBrush != null && cachedColor == current) {
                                        cachedDominantBrush!!
                                    } else {
                                        cachedColor = current
                                        Brush.verticalGradient(
                                            0.00f to Color.Transparent,
                                            0.42f to Color.Transparent,
                                            0.72f to current.copy(alpha = 0.44f),
                                            0.90f to current.copy(alpha = 0.64f),
                                            1.00f to current.copy(alpha = 0.74f),
                                        ).also { cachedDominantBrush = it }
                                    }
                                drawRect(brush = dominantBrush)
                                drawRect(brush = contrastSafety)
                            }
                        },
            )

            val isPodcastCover =
                block.card.isPodcast ||
                    block.card.kind == app.vibra.ui.components.MediaCardKind.Podcast ||
                    block.card.category == HomeItemCategory.PODCAST
            if (isPodcastCover) {
                HomePodcastBadgePill(
                    label = stringResource(R.string.vibra_search_kind_podcast),
                    modifier =
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp),
                )
            }

            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 15.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = block.card.title,
                    style =
                        MaterialTheme.typography.headlineMedium.copy(
                            fontSize = 30.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 33.sp,
                            letterSpacing = (-0.6).sp,
                        ),
                    color = VibraNoir.Accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.expansionElement(block.card.title, "title"),
                )
                val meta =
                    block.metadataLine?.takeIf { it.isNotBlank() }
                        ?: listOfNotNull(
                            block.card.subtitle?.takeIf { it.isNotBlank() },
                            when (block.card.kind) {
                                app.vibra.ui.components.MediaCardKind.Album -> stringResource(R.string.vibra_detail_album)
                                app.vibra.ui.components.MediaCardKind.Playlist -> stringResource(R.string.vibra_detail_playlist)
                                app.vibra.ui.components.MediaCardKind.Podcast -> stringResource(R.string.vibra_search_kind_podcast)
                                else -> null
                            },
                        ).joinToString(" · ").takeIf { it.isNotBlank() }
                if (!meta.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        val iconRes =
                            when {
                                isPodcastCover -> VibraIcons.Mic
                                isLikedSongsArtworkUrl(artworkUrl) -> VibraIcons.HeartFilled
                                else -> block.card.kind.badgeIconRes
                            }
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            tint = VibraNoir.Accent.copy(alpha = 0.78f),
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = meta,
                            style =
                                MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 16.sp,
                                ),
                            color = VibraNoir.Accent.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (colors.cardHairlineStroke.alpha > 0f) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .border(0.75.dp, colors.cardHairlineStroke, shape)
                            .clearAndSetSemantics {},
                )
            }
        }
    }
}

/**
 * Wide Card Tipo B (ref. *Supermix*, *Your favourites*, *Gimme Five*):
 * - Full width, `22.dp` hardware-analytic [LocalVibraRadii.current.glassCardShape], dark glass surface
 *   + `1.dp` hairline stroke (`vibraGlassCard`, zero live per-card blur).
 * - **Zero AGSL**: In [VibraRenderMode.FULL], the left artwork is pre-baked off-thread
 *   (`Dispatchers.Default`, `180×180` StackBlur + horizontal right-edge alpha dissolve cached in
 *   [WideBleedBitmapCache]) for `0.00 ms` GPU blur during 120 Hz scroll.
 *   In [VibraRenderMode.LITE] (or before bake finishes), renders clean artwork + cached
 *   `Brush.horizontalGradient` in `drawWithCache` using `compositeOverlayTint` for zero seam.
 * - Podcast mode displays top-left `"Podcast"` pill badge + `[Mic] Title` + 2-line description/fallback.
 */
internal fun HomeItemTarget.isDirectlyPlayable(): Boolean =
    when (this) {
        is HomeItemTarget.Local -> item is LocalSong || item is LocalAlbum || item is LocalPlaylist
        is HomeItemTarget.LocalRoute -> route == "auto_playlist/liked"
        is HomeItemTarget.YouTube ->
            when (val yt = item) {
                is SongItem, is AlbumItem, is EpisodeItem -> true
                is PlaylistItem -> (yt.playEndpoint ?: yt.radioEndpoint ?: yt.shuffleEndpoint) != null
                else -> false
            }
        is HomeItemTarget.Spotify -> true
        is HomeItemTarget.AlgoPick -> true
        is HomeItemTarget.Browse -> playEndpoint != null
    }

@Composable
internal fun HomeWideBleedCard(
    block: HomeBlock.WideBleedCard,
    showSectionTitles: Boolean,
    onItemClick: (HomeItemTarget) -> Unit,
    onItemPlay: (HomeItemTarget) -> Unit,
    onItemLongClick: (HomeItemTarget) -> Unit,
    onBrowse: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = VibraTheme.colors
    val radii = LocalVibraRadii.current
    val shape = radii.glassCardShape
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val offlineAvailability = app.vibra.network.LocalOfflineAvailability.current
    val offlineAlpha =
        if (block.card.target.isAvailableOffline(offlineAvailability)) {
            1f
        } else {
            app.vibra.network.OfflineTapGuard.UNAVAILABLE_OFFLINE_ALPHA
        }

    val usePreBakedBlur =
        app.vibra.ui.components.rememberVibraRenderMode() == app.vibra.ui.components.VibraRenderMode.FULL
    val (enrichKey, enrichAlias) =
        remember(block.card.id, block.card.target, block.card.title, block.card.subtitle) {
            block.card.enrichmentLookupKeys()
        }
    val artworkUrl =
        app.vibra.ui.components.rememberEnrichedArtworkUrl(
            entityKey = enrichKey,
            fallbackUrl = block.card.artworkUrl,
            lookupAlias = enrichAlias,
        )
    var bakedBleed by remember(artworkUrl, usePreBakedBlur) {
        mutableStateOf(
            if (usePreBakedBlur && !artworkUrl.isNullOrBlank()) {
                WideBleedBitmapCache.get(artworkUrl)
            } else {
                null
            },
        )
    }

    if (usePreBakedBlur && !artworkUrl.isNullOrBlank() && bakedBleed == null) {
        LaunchedEffect(artworkUrl) {
            val existing = WideBleedBitmapCache.get(artworkUrl)
            if (existing != null) {
                bakedBleed = existing
                return@LaunchedEffect
            }
            val built = bakeWideBleedArtwork(context.applicationContext, artworkUrl)
            if (built != null) {
                WideBleedBitmapCache.put(artworkUrl, built)
                bakedBleed = built
            }
        }
    }

    val isPodcastCard =
        block.isPodcast ||
            block.card.isPodcast ||
            block.card.kind == app.vibra.ui.components.MediaCardKind.Podcast ||
            block.card.category == HomeItemCategory.PODCAST
    val cardFill = if (pressed) colors.contentGlassTapped else Color.Unspecified
    val cardHeight = if (isPodcastCard && !block.description.isNullOrBlank()) 114.dp else 106.dp
    val showKicker =
        !isPodcastCard &&
            !block.kicker.isNullOrBlank() &&
            !(showSectionTitles && block.sectionHeader != null && block.suppressKickerWhenSectionTitled)
    val canDirectPlay = !isPodcastCard && block.card.target.isDirectlyPlayable()
    val playContentDesc = stringResource(R.string.play)

    HomeBlockSectionWrapper(
        header = block.sectionHeader,
        showSectionTitles = showSectionTitles,
        onBrowse = onBrowse,
        modifier = modifier,
    ) {
        val trailingReserve = if (canDirectPlay) 58.dp else 44.dp
        Layout(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(cardHeight)
                    .combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        hapticFeedbackEnabled = false,
                        role = Role.Button,
                        expansionShape = shape,
                        onClick = {
                            haptics.press()
                            onItemClick(block.card.target)
                        },
                        onLongClick = {
                            onItemLongClick(block.card.target)
                        },
                    ).then(
                        if (offlineAlpha < 0.999f) {
                            Modifier.graphicsLayer { alpha = offlineAlpha }
                        } else {
                            Modifier
                        },
                    ).vibraGlassCard(
                        shape = shape,
                        fill = cardFill,
                        stroke = colors.cardHairlineStroke,
                        strokeWidth = 0.75.dp,
                        enableSharedBlur = true,
                    ),
            content = {
                // Left artwork dissolving cleanly rightward into the card surface
                Box {
                    val preBaked = bakedBleed
                    if (usePreBakedBlur && preBaked != null) {
                        Image(
                            bitmap = preBaked,
                            contentDescription = block.card.title,
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.CenterEnd,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        VibraArtwork(
                            url = artworkUrl,
                            shape = RectangleShape,
                            contentDescription = block.card.title,
                            sizePx = 320,
                            fallbackIcon = block.card.kind.defaultFallbackIcon,
                            participateInExpansionFlight = false,
                            modifier = Modifier.fillMaxSize(),
                        )
                        // Cached horizontal dissolve matching exact composited card tone (zero seam on LOW/loading)
                        val screenTint = LocalVibraContentSurfaceTint.current
                        val resolvedFallbackFill =
                            resolveContentGlassColor(
                                if (pressed) colors.contentGlassTapped else colors.contentGlassFallback,
                                screenTint,
                            )
                        val dissolveBase = compositeOverlayTint(Color.Black, resolvedFallbackFill)
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .clearAndSetSemantics {}
                                    .drawWithCache {
                                        val brush =
                                            Brush.horizontalGradient(
                                                0.00f to Color.Transparent,
                                                0.46f to Color.Transparent,
                                                0.72f to dissolveBase.copy(alpha = 0.78f),
                                                0.86f to dissolveBase,
                                                1.00f to dissolveBase,
                                            )
                                        onDrawBehind { drawRect(brush = brush) }
                                    },
                        )
                    }

                    if (isPodcastCard) {
                        HomePodcastBadgePill(
                            label = stringResource(R.string.vibra_search_kind_podcast),
                            modifier =
                                Modifier
                                    .align(Alignment.TopStart)
                                    .padding(10.dp),
                        )
                    }
                }

                // Center editorial copy cleanly separated from artwork bleed and right action
                Column(
                    modifier = Modifier.padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (isPodcastCard) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.Mic),
                                contentDescription = null,
                                tint = VibraNoir.Accent,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = block.card.title,
                                style =
                                    MaterialTheme.typography.titleMedium.copy(
                                        fontSize = 16.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = 20.sp,
                                    ),
                                color = VibraNoir.Accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.expansionElement(block.card.title, "title"),
                            )
                        }
                        if (!block.description.isNullOrBlank()) {
                            Text(
                                text = block.description,
                                style =
                                    MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Normal,
                                        lineHeight = 16.5.sp,
                                    ),
                                color = colors.muted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    } else {
                        if (showKicker) {
                            Text(
                                text = block.kicker.orEmpty(),
                                style =
                                    MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        lineHeight = 15.5.sp,
                                    ),
                                color = colors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(bottom = 2.dp),
                            )
                        }
                        Text(
                            text = block.card.title,
                            style =
                                MaterialTheme.typography.titleLarge.copy(
                                    fontSize = 17.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 21.5.sp,
                                ),
                            color = VibraNoir.Accent,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.expansionElement(block.card.title, "title"),
                        )
                        val extraMeta =
                            block.card.subtitle
                                ?.takeIf { sub ->
                                    sub.isNotBlank() &&
                                        !sub.equals(block.kicker, ignoreCase = true) &&
                                        !sub.equals(block.card.title, ignoreCase = true)
                                }
                        if (!extraMeta.isNullOrBlank()) {
                            Text(
                                text = extraMeta,
                                style =
                                    MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        lineHeight = 15.sp,
                                    ),
                                color = colors.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }

                // Right-side visual anchor: compact dark-glass Play button (when directly playable) or decorative chevron
                if (canDirectPlay) {
                    val playInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier =
                            Modifier
                                .padding(end = 6.dp)
                                .size(48.dp)
                                .independentTapFeedback()
                                .vibraPressScale(playInteraction, scale = VibraPressScale.Icon)
                                .foundationClickable(
                                    interactionSource = playInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    onClickLabel = playContentDesc,
                                    onClick = { onItemPlay(block.card.target) },
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(colors.badgeFill, CircleShape)
                                    .vibraPressBackground(playInteraction, colors.surfaceStroke, CircleShape)
                                    .border(0.75.dp, colors.surfaceStroke, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.Play),
                                contentDescription = playContentDesc,
                                tint = VibraNoir.Accent,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                } else {
                    Icon(
                        painter = painterResource(VibraIcons.ChevronRight),
                        contentDescription = null,
                        tint = colors.muted,
                        modifier =
                            Modifier
                                .padding(end = 14.dp)
                                .size(20.dp)
                                .clearAndSetSemantics {},
                    )
                }
            },
        ) { measurables, constraints ->
            val maxW = constraints.maxWidth
            val cardH = constraints.maxHeight
            // Keep bleedWidth >= cardHeight so 180x180 ContentScale.Crop never slices the horizontal fade.
            val maxBleedPx = 132.dp.roundToPx()
            val minBleedPx = cardH.coerceAtMost(maxBleedPx)
            val bleedW = (maxW * 0.34f).roundToInt().coerceIn(minBleedPx, maxBleedPx)
            // Alpha dissolve finishes strictly at 84% of bleedWidth, leaving a clean dark buffer before text.
            val textStartPx = (bleedW * 0.88f).roundToInt().coerceAtLeast(94.dp.roundToPx())
            val trailingReservePx = trailingReserve.roundToPx()
            val copyW = (maxW - textStartPx - trailingReservePx).coerceAtLeast(0)

            val bleedPlaceable = measurables[0].measure(Constraints.fixed(bleedW, cardH))
            val copyPlaceable =
                measurables[1].measure(
                    Constraints(minWidth = copyW, maxWidth = copyW, minHeight = 0, maxHeight = cardH),
                )
            val trailingPlaceable =
                measurables[2].measure(
                    Constraints(minWidth = 0, maxWidth = maxW, minHeight = 0, maxHeight = cardH),
                )

            layout(maxW, cardH) {
                bleedPlaceable.placeRelative(0, 0)
                copyPlaceable.placeRelative(textStartPx, (cardH - copyPlaceable.height) / 2)
                trailingPlaceable.placeRelative(maxW - trailingPlaceable.width, (cardH - trailingPlaceable.height) / 2)
            }
        }
    }
}

/**
 * Extracts a rich, dark dominant color from [palette] with luminance clamped to `<= 0.26`
 * so overlaid white title/metadata always passes contrast checks.
 */
private fun extractReadableDominantTint(palette: androidx.palette.graphics.Palette?): Color? {
    if (palette == null) return null
    val swatch =
        palette.darkVibrantSwatch
            ?: palette.vibrantSwatch
            ?: palette.dominantSwatch
            ?: palette.darkMutedSwatch
            ?: palette.mutedSwatch
            ?: return null
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(swatch.rgb, hsv)
    if (hsv[1] < 0.10f) {
        hsv[1] = 0.08f
        hsv[2] = hsv[2].coerceIn(0.10f, 0.20f)
    } else {
        hsv[1] = hsv[1].coerceIn(0.32f, 0.78f)
        hsv[2] = hsv[2].coerceIn(0.24f, 0.44f)
    }
    var argb = android.graphics.Color.HSVToColor(hsv)
    if (ColorUtils.calculateLuminance(argb) > 0.26) {
        hsv[2] = (hsv[2] * 0.68f).coerceAtLeast(0.14f)
        argb = android.graphics.Color.HSVToColor(hsv)
    }
    return Color(argb)
}

/**
 * Off-thread (`Dispatchers.Default`) pre-baking for Wide Card Tipo B:
 * - Decodes artwork at `180×180` (`allowHardware(false)`).
 * - Creates a StackBlur copy (`radius = 14 px`).
 * - Blends sharp left side (`x <= 0.46`) progressively into blurred right side (`0.46..0.82`)
 *   and bakes a smoothstep right-edge alpha fade (`0.54..1.00 -> 1f..0f`) straight into the ARGB
 *   channel so drawing on GPU costs 1 textured quad (`0.00 ms` blur, zero extra FBOs).
 */
private suspend fun bakeWideBleedArtwork(
    appContext: Context,
    url: String,
): ImageBitmap? =
    withContext(Dispatchers.IO) {
        try {
            val data: Any =
                if (isLikedSongsArtworkUrl(url)) {
                    R.drawable.vibra_liked_songs_cover
                } else {
                    url
                }
            val request =
                ImageRequest
                    .Builder(appContext)
                    .data(data)
                    .size(WIDE_BLEED_BITMAP_SIZE)
                    .allowHardware(false)
                    .build()
            val result = SingletonImageLoader.get(appContext).execute(request) as? SuccessResult ?: return@withContext null
            val decoded = result.image.toBitmap()
            withContext(Dispatchers.Default) {
                val side = WIDE_BLEED_BITMAP_SIZE
                val sharp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(sharp)
                val cropSide = minOf(decoded.width, decoded.height)
                val srcLeft = (decoded.width - cropSide) / 2
                val srcTop = (decoded.height - cropSide) / 2
                val srcRect = Rect(srcLeft, srcTop, srcLeft + cropSide, srcTop + cropSide)
                val dstRect = Rect(0, 0, side, side)
                canvas.drawBitmap(decoded, srcRect, dstRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

                val blurred = sharp.copy(Bitmap.Config.ARGB_8888, true)
                applyStackBlur(blurred, radius = WIDE_BLEED_BLUR_RADIUS)

                val sharpPx = IntArray(side * side)
                val blurPx = IntArray(side * side)
                val outPx = IntArray(side * side)
                sharp.getPixels(sharpPx, 0, side, 0, 0, side, side)
                blurred.getPixels(blurPx, 0, side, 0, 0, side, side)

                val invW = 1f / (side - 1).coerceAtLeast(1)
                for (x in 0 until side) {
                    val xf = x * invW
                    val blurMix = smoothstep(0.42f, 0.74f, xf)
                    val invMix = 1f - blurMix
                    val alphaFade = 1f - smoothstep(0.46f, 0.84f, xf)
                    val aByte = (alphaFade * 255f).toInt().coerceIn(0, 255)
                    for (y in 0 until side) {
                        val idx = y * side + x
                        val c1 = sharpPx[idx]
                        val c2 = blurPx[idx]
                        val r = (((c1 shr 16) and 0xFF) * invMix + ((c2 shr 16) and 0xFF) * blurMix).toInt()
                        val g = (((c1 shr 8) and 0xFF) * invMix + ((c2 shr 8) and 0xFF) * blurMix).toInt()
                        val b = ((c1 and 0xFF) * invMix + (c2 and 0xFF) * blurMix).toInt()
                        outPx[idx] = (aByte shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }

                sharp.recycle()
                blurred.recycle()
                val out =
                    Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).apply {
                        setPixels(outPx, 0, side, 0, 0, side, side)
                    }
                out.asImageBitmap()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
