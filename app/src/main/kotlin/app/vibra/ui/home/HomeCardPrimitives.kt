/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable as foundationCombinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import app.vibra.ui.components.enrichmentLookupKeys
import app.vibra.ui.theme.VibraShapes
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.components.isLikedSongsArtworkUrl
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.expansionElement
import app.vibra.ui.motion.sharedTapBounce
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.utils.YtimgResizePolicy
import moe.rukamori.archivetune.utils.isLocalMediaId

internal val HomeCoverTileFallbackFill = Color(0xFF161619)

internal val HomeCoverBottomScrimBrush =
    Brush.verticalGradient(
        0.00f to Color.Transparent,
        0.42f to Color.Transparent,
        0.74f to Color(0x9E000000),
        1.00f to Color(0xEB000000),
    )

/**
 * Optional section title wrapper for Mobile Homepage blocks.
 * Renders clean [VibraSectionHeader] strictly when [showSectionTitles] is enabled and [header] is non-null.
 */
@Composable
internal fun HomeBlockSectionWrapper(
    header: HomeSectionHeaderMeta?,
    showSectionTitles: Boolean,
    onBrowse: (String) -> Unit,
    modifier: Modifier = Modifier,
    headerHorizontalPadding: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    if (!showSectionTitles || header == null || header.title.isBlank()) {
        Box(modifier = modifier.fillMaxWidth()) {
            content()
        }
        return
    }
    Column(modifier = modifier.fillMaxWidth()) {
        VibraSectionHeader(
            title = header.title,
            actionLabel = if (header.browseId != null) stringResource(R.string.see_all) else null,
            onActionClick = header.browseId?.let { id -> { onBrowse(id) } },
            modifier =
                Modifier
                    .padding(horizontal = headerHorizontalPadding)
                    .padding(bottom = 10.dp),
        )
        content()
    }
}

/**
 * Hardware-analytic (`RoundedCornerShape` / `CircleShape`, Hybrid 1B) cover tile shared across
 * Slot 0 Quick Access, 3-Column Grids, Bento 1+2, and Rhythmic Grids.
 *
 * - Zero `ContinuousRoundedCornerShape`, zero live per-card blur, zero `MoreVert`.
 * - Optional centered translucent white Play glyph for songs in Slot 0 (ref. *Titolo Canzone*).
 * - Optional internal bottom dark scrim + left-aligned title/subtitle (Bento 1+2 & Rhythmic).
 */
internal fun HomeItemTarget.songMediaIdOrNull(): String? =
    when (this) {
        is HomeItemTarget.YouTube -> (item as? moe.rukamori.archivetune.innertube.models.SongItem)?.id
        is HomeItemTarget.Local -> (item as? moe.rukamori.archivetune.db.entities.Song)?.id
        else -> null
    }

internal fun HomeItemTarget.isAvailableOffline(
    availability: app.vibra.network.OfflineAvailabilityState,
): Boolean {
    if (!availability.isOffline) return true
    return when (this) {
        is HomeItemTarget.LocalRoute -> true
        is HomeItemTarget.YouTube -> {
            val song = item as? moe.rukamori.archivetune.innertube.models.SongItem
            song != null && (song.id in availability.downloadedIds || song.id.isLocalMediaId())
        }
        is HomeItemTarget.Local ->
            when (val local = item) {
                is moe.rukamori.archivetune.db.entities.Song ->
                    local.song.isLocal || local.id in availability.downloadedIds
                else -> true
            }
        is HomeItemTarget.AlgoPick ->
            song.id in availability.downloadedIds || song.id.isLocalMediaId()
        is HomeItemTarget.Spotify -> false
        is HomeItemTarget.Browse ->
            playEndpoint?.videoId?.let { it in availability.downloadedIds } == true
    }
}

@Composable
internal fun HomeCoverTile(
    card: HomeCardModel,
    shape: Shape,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    aspectRatio: Float? = 1f,
    artworkSizePx: Int = 440,
    showCenterPlayOverlay: Boolean = false,
    showPodcastPill: Boolean =
        card.isPodcast || card.kind == MediaCardKind.Podcast || card.category == HomeItemCategory.PODCAST,
    showInternalCategoryIcon: Boolean = false,
    internalTitle: String? = null,
    internalSubtitle: String? = null,
    internalTitleSize: TextUnit = 16.sp,
    internalTitleWeight: FontWeight = FontWeight.Bold,
    internalPaddingHorizontal: Dp = 12.dp,
    internalPaddingVertical: Dp = 10.dp,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }

    val aspectMod = if (aspectRatio != null) Modifier.aspectRatio(aspectRatio) else Modifier
    val isPodcastCard =
        card.isPodcast || card.kind == MediaCardKind.Podcast || card.category == HomeItemCategory.PODCAST
    val offlineAvailability = app.vibra.network.LocalOfflineAvailability.current
    val offlineAlpha =
        if (card.target.isAvailableOffline(offlineAvailability)) {
            1f
        } else {
            app.vibra.network.OfflineTapGuard.UNAVAILABLE_OFFLINE_ALPHA
        }

    val isDirectPlaySong = card.target.songMediaIdOrNull() != null || card.target is HomeItemTarget.AlgoPick
    val clickMod =
        if (isDirectPlaySong) {
            Modifier
                .sharedTapBounce(true)
                .foundationCombinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    hapticFeedbackEnabled = false,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick = onLongClick,
                )
        } else {
            Modifier.combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                hapticFeedbackEnabled = false,
                role = Role.Button,
                expansionShape = shape,
                onClick = {
                    haptics.press()
                    onClick()
                },
                onLongClick = onLongClick,
            )
        }

    Box(
        modifier =
            modifier
                .then(aspectMod)
                .then(clickMod)
                .graphicsLayer {
                    alpha = offlineAlpha
                    clip = true
                    this.shape = shape
                }.background(HomeCoverTileFallbackFill, shape),
    ) {
        val (enrichKey, enrichAlias) = remember(card.id, card.target, card.title, card.subtitle) { card.enrichmentLookupKeys() }
        val resolvedArtworkUrl =
            app.vibra.ui.components.rememberEnrichedArtworkUrl(
                entityKey = enrichKey,
                fallbackUrl = card.artworkUrl,
                lookupAlias = enrichAlias,
            )
        VibraArtwork(
            url = resolvedArtworkUrl,
            shape = RectangleShape,
            contentDescription = card.title.takeIf { it.isNotBlank() },
            sizePx = artworkSizePx,
            fallbackIcon = card.kind.defaultFallbackIcon,
            participateInExpansionFlight = !isDirectPlaySong,
            ytimgResizePolicy =
                if (aspectRatio != null && aspectRatio != 1f) {
                    YtimgResizePolicy.PreserveOriginal
                } else {
                    YtimgResizePolicy.AllowAnyAspect
                },
            modifier = Modifier.fillMaxSize(),
        )

        if (showPodcastPill) {
            HomePodcastBadgePill(
                label = stringResource(R.string.vibra_search_kind_podcast),
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(7.dp),
            )
        }

        if (showCenterPlayOverlay) {
            Icon(
                painter = painterResource(VibraIcons.Play),
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.82f),
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .size(32.dp)
                        .clearAndSetSemantics {},
            )
        }

        if (!internalTitle.isNullOrBlank()) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(HomeCoverBottomScrimBrush)
                        .clearAndSetSemantics {},
            )
            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(
                            horizontal = internalPaddingHorizontal,
                            vertical = internalPaddingVertical,
                        ),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (isPodcastCard || (showInternalCategoryIcon && internalSubtitle.isNullOrBlank())) {
                        val iconRes =
                            when {
                                isPodcastCard -> VibraIcons.Mic
                                isLikedSongsArtworkUrl(card.artworkUrl) -> VibraIcons.HeartFilled
                                else -> card.kind.badgeIconRes
                            }
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            tint = VibraNoir.Accent.copy(alpha = 0.88f),
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    Text(
                        text = internalTitle,
                        style =
                            MaterialTheme.typography.titleMedium.copy(
                                fontSize = internalTitleSize,
                                fontWeight = internalTitleWeight,
                                lineHeight = (internalTitleSize.value + 3f).sp,
                            ),
                        color = VibraNoir.Accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.expansionElement(internalTitle, "title"),
                    )
                }
                if (!internalSubtitle.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (showInternalCategoryIcon && !isPodcastCard) {
                            val iconRes =
                                if (isLikedSongsArtworkUrl(card.artworkUrl)) VibraIcons.HeartFilled else card.kind.badgeIconRes
                            Icon(
                                painter = painterResource(iconRes),
                                contentDescription = null,
                                tint = VibraNoir.Muted,
                                modifier = Modifier.size(11.5.dp),
                            )
                        }
                        Text(
                            text = internalSubtitle,
                            style =
                                MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 12.5.sp,
                                    lineHeight = 15.5.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                            color = VibraNoir.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Discreet 0.75 dp hairline border over artwork (preserves edge definition on pure black OLED)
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

/**
 * Centered single-line external caption below a cover tile:
 * `[Category Icon] Title` (ref. Slot 0 *Titolo Canzone / Album / Playlist* & 3-col *Titolo Podcast*),
 * or plain centered text for circular Artists (ref. *Nome Artista*).
 */
@Composable
internal fun HomeExternalTitleRow(
    title: String,
    kind: MediaCardKind,
    artworkUrl: String?,
    showCategoryIcon: Boolean,
    modifier: Modifier = Modifier,
    textStyle: TextStyle =
        MaterialTheme.typography.labelMedium.copy(
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 15.sp,
        ),
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        if (showCategoryIcon) {
            val iconRes =
                if (isLikedSongsArtworkUrl(artworkUrl)) VibraIcons.HeartFilled else kind.badgeIconRes
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = VibraNoir.Accent.copy(alpha = 0.88f),
                modifier = Modifier.size(12.5.dp),
            )
        }
        Text(
            text = title,
            style = textStyle,
            color = VibraNoir.Accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** Small dark translucent `"Podcast"` pill anchored top-left over Podcast Wide Card artwork (ref. Gimme Five). */
@Composable
internal fun HomePodcastBadgePill(
    label: String,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    Box(
        modifier =
            modifier
                .clip(CircleShape)
                .background(Color(0xA6101014), CircleShape)
                .border(1.dp, colors.surfaceStroke, CircleShape)
                .padding(horizontal = 9.dp, vertical = 3.5.dp),
    ) {
        Text(
            text = label,
            style =
                MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 12.sp,
                ),
            color = VibraNoir.Accent.copy(alpha = 0.86f),
            maxLines = 1,
        )
    }
}

/** Converts explicit [HomeBlockSpacing] into vertical bottom padding (`12.dp`, `24.dp`, or `0.dp`). */
internal fun HomeBlockSpacing.toBottomPaddingDp(): Dp =
    when (this) {
        HomeBlockSpacing.INTRA_SECTION -> 12.dp
        HomeBlockSpacing.SECTION -> 24.dp
        HomeBlockSpacing.NONE -> 0.dp
    }

/** Shared Hybrid 1B hardware-analytic rounded tile shape helper (`Outline.Rounded` -> GPU `CircularRRectOp`). */
internal fun homeRoundedShape(radius: Dp): Shape = VibraShapes.adaptive(radius)
