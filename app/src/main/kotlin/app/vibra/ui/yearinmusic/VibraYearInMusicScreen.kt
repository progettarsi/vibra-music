/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.yearinmusic

import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraLogoMark
import app.vibra.ui.components.rememberPreBakedBlurredArtwork
import app.vibra.ui.detail.rememberMediaDetailPalette
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.settings.VibraSettingsOption
import app.vibra.ui.settings.VibraSettingsSingleChoiceDialog
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraDisplay
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import java.text.NumberFormat
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongWithStats
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.ArtistMenu
import moe.rukamori.archivetune.ui.menu.SongMenu
import moe.rukamori.archivetune.utils.ComposeToImage
import moe.rukamori.archivetune.utils.joinByBullet
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.viewmodels.YearInMusicUiState
import moe.rukamori.archivetune.viewmodels.YearInMusicViewModel

/** Plain non-snapshot bounds holder so HorizontalPager scroll triggers zero recompositions. */
private class CardBoundsHolder {
    var rect: Rect? = null
}

@Composable
fun VibraYearInMusicScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    initialYear: Int? = null,
    viewModel: YearInMusicViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(initialYear) {
        if (initialYear != null) {
            viewModel.selectYear(initialYear)
        }
    }

    YearInMusicStoryHost(
        navController = navController,
        uiState = uiState,
        onSelectYear = viewModel::selectYear,
        modifier = modifier,
    )
}

@Composable
private fun YearInMusicStoryHost(
    navController: NavController,
    uiState: YearInMusicUiState,
    onSelectYear: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val view = LocalView.current
    val menuState = LocalMenuState.current
    val haptic = rememberVibraHaptics()
    val coroutineScope = rememberCoroutineScope()
    val colors = VibraTheme.colors
    val content = uiState as YearInMusicUiState.Content

    var isGeneratingImage by remember { mutableStateOf(false) }
    var isShareCaptureMode by remember { mutableStateOf(false) }
    var showYearPicker by remember { mutableStateOf(false) }
    val boundsHolder = remember { CardBoundsHolder() }

    val cards = rememberYearInMusicCards(content)
    val pagerState = rememberPagerState(pageCount = { cards.size })
    val currentPage by remember(cards, pagerState) {
        derivedStateOf { pagerState.currentPage.coerceIn(0, cards.lastIndex.coerceAtLeast(0)) }
    }
    val canShare by remember(content, isShareCaptureMode, cards, currentPage) {
        derivedStateOf { content.hasData && !isShareCaptureMode && cards.getOrNull(currentPage) != null }
    }

    val heroArtworkUrl =
        remember(content.topSongsStats, content.topArtists, content.topAlbums) {
            content.topSongsStats.firstOrNull()?.thumbnailUrl
                ?: content.topArtists.firstOrNull()?.thumbnailUrl
                ?: content.topAlbums.firstOrNull()?.thumbnailUrl
        }
    val backdropPalette =
        rememberMediaDetailPalette(
            artworkUrl = heroArtworkUrl,
            fallback = colors.back,
            tintStrength = 0.44f,
        )
    val baseBack = backdropPalette.baseColor

    LaunchedEffect(content.selectedYear) {
        pagerState.scrollToPage(0)
    }

    LaunchedEffect(cards) {
        if (pagerState.currentPage > cards.lastIndex) {
            pagerState.scrollToPage(cards.lastIndex.coerceAtLeast(0))
        }
    }

    if (showYearPicker && content.availableYears.size > 1) {
        val options =
            remember(content.availableYears) {
                content.availableYears.map { year -> VibraSettingsOption(year, year.toString()) }
            }
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.year_in_music_recap),
            options = options,
            selected = content.selectedYear,
            onSelect = onSelectYear,
            onDismiss = { showYearPicker = false },
        )
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(baseBack),
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 0,
            key = { index -> cards.getOrNull(index)?.id ?: "stale_year_in_music_page_$index" },
            userScrollEnabled = !isShareCaptureMode,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val card = cards.getOrNull(page)
            if (card == null) {
                Box(Modifier.fillMaxSize())
                return@HorizontalPager
            }
            val canAdvance = !isShareCaptureMode && page == pagerState.currentPage && page < cards.lastIndex
            NoirRecapSlide(
                card = card,
                baseBack = baseBack,
                accentGlow = backdropPalette.primaryGlow,
                applySafeInsets = !isShareCaptureMode,
                canAdvance = canAdvance,
                onAdvance = {
                    if (canAdvance) {
                        coroutineScope.launch { pagerState.animateScrollToPage(page + 1) }
                    }
                },
                onTopSongLongClick = { song ->
                    haptic.longPress()
                    menuState.show {
                        SongMenu(
                            originalSong = song,
                            navController = navController,
                            onDismiss = menuState::dismiss,
                        )
                    }
                },
                onTopArtistLongClick = { artist ->
                    haptic.longPress()
                    menuState.show {
                        ArtistMenu(
                            originalArtist = artist,
                            coroutineScope = coroutineScope,
                            onDismiss = menuState::dismiss,
                        )
                    }
                },
                modifier =
                    Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coords ->
                            if (page == pagerState.currentPage) {
                                boundsHolder.rect = coords.boundsInRoot()
                            }
                        },
            )
        }

        // Top story chrome (hidden cleanly during share bitmap capture)
        if (!isShareCaptureMode) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = VibraDimens.Gutter, vertical = 12.dp)
                        .zIndex(2f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (cards.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        repeat(cards.size) { index ->
                            val filled = index <= currentPage
                            Box(
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .height(3.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (filled) colors.accent else colors.accent.copy(alpha = 0.24f),
                                        ),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    VibraGlassIconButton(
                        icon = VibraIcons.Back,
                        contentDescription = stringResource(R.string.vibra_back),
                        onClick = { navController.navigateUp() },
                        size = 44.dp,
                        iconSize = 18.dp,
                        useRealBlur = false,
                        role = VibraGlassRole.Content,
                    )

                    if (content.availableYears.size > 1) {
                        VibraGlassPillButton(
                            text = content.selectedYear.toString(),
                            icon = VibraIcons.Calendar,
                            onClick = { showYearPicker = true },
                            height = 40.dp,
                            iconSize = 16.dp,
                            useRealBlur = false,
                            role = VibraGlassRole.Content,
                        )
                    }
                }
            }
        }

        // Bottom thumb-zone Share action (DESIGN.md §4, hidden during share capture)
        if (canShare) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 20.dp)
                        .zIndex(2f),
            ) {
                NoirSharePillButton(
                    isGenerating = isGeneratingImage,
                    onClick = {
                        if (isGeneratingImage) return@NoirSharePillButton
                        isGeneratingImage = true
                        coroutineScope.launch {
                            var raw: Bitmap? = null
                            var cardBitmap: Bitmap? = null
                            var fitted: Bitmap? = null
                            try {
                                runCatching {
                                    isShareCaptureMode = true
                                    awaitNextPreDraw(view)
                                    awaitNextPreDraw(view)

                                    val bgArgb = baseBack.toArgb()
                                    val bounds = boundsHolder.rect
                                    val rawBitmap = ComposeToImage.captureViewBitmap(view = view, backgroundColor = bgArgb)
                                    raw = rawBitmap
                                    val fittedBitmap =
                                        withContext(Dispatchers.Default) {
                                            val cropped =
                                                if (bounds != null && bounds.width > 0f && bounds.height > 0f) {
                                                    ComposeToImage.cropBitmap(
                                                        source = rawBitmap,
                                                        left = bounds.left.toInt().coerceAtLeast(0),
                                                        top = bounds.top.toInt().coerceAtLeast(0),
                                                        width = bounds.width.toInt().coerceAtLeast(1),
                                                        height = bounds.height.toInt().coerceAtLeast(1),
                                                    )
                                                } else {
                                                    rawBitmap
                                                }
                                            cardBitmap = cropped
                                            ComposeToImage
                                                .fitBitmap(
                                                    source = cropped,
                                                    targetWidth = 1080,
                                                    targetHeight = 1920,
                                                    backgroundColor = bgArgb,
                                                ).also { fitted = it }
                                        }
                                    val uri =
                                        withContext(Dispatchers.IO) {
                                            ComposeToImage.saveBitmapAsFile(
                                                context = context,
                                                bitmap = fittedBitmap,
                                                fileName = "Vibra_YearInMusic_${content.selectedYear}_${currentPage + 1}",
                                            )
                                        }
                                    val shareIntent =
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "image/png"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                    context.startActivity(
                                        Intent.createChooser(
                                            shareIntent,
                                            resources.getString(R.string.share_summary),
                                        ),
                                    )
                                }.onFailure { throwable ->
                                    if (throwable is CancellationException) throw throwable
                                    Toast.makeText(
                                        context,
                                        resources.getString(R.string.vibra_lyrics_share_failed),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            } finally {
                                fitted?.let { if (!it.isRecycled) it.recycle() }
                                cardBitmap?.let { if (it !== fitted && !it.isRecycled) it.recycle() }
                                raw?.let { if (it !== cardBitmap && it !== fitted && !it.isRecycled) it.recycle() }
                                isShareCaptureMode = false
                                isGeneratingImage = false
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun NoirSharePillButton(
    isGenerating: Boolean,
    onClick: () -> Unit,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    Row(
        modifier =
            Modifier
                .clip(CircleShape)
                .background(colors.accent)
                .clickable(enabled = !isGenerating, role = Role.Button) {
                    haptics.press()
                    onClick()
                }.padding(horizontal = 22.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isGenerating) {
            VibraLoadingIndicator(
                modifier = Modifier.size(18.dp),
                color = VibraNoir.OnAccent,
            )
        } else {
            Icon(
                painter = painterResource(VibraIcons.Share),
                contentDescription = null,
                tint = VibraNoir.OnAccent,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = stringResource(R.string.year_in_music_current_card),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = VibraNoir.OnAccent,
            maxLines = 1,
        )
    }
}

@Composable
private fun NoirRecapSlide(
    card: YearInMusicRecapCard,
    baseBack: Color,
    accentGlow: Color,
    applySafeInsets: Boolean,
    canAdvance: Boolean,
    onAdvance: () -> Unit,
    onTopSongLongClick: (Song) -> Unit,
    onTopArtistLongClick: (Artist) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .background(baseBack)
                .clickable(enabled = canAdvance, onClick = onAdvance),
    ) {
        // Cached ambient cover-tinted Noir glow (zero per-frame allocations)
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .clearAndSetSemantics {}
                    .drawWithCache {
                        val radius = size.maxDimension * 0.68f
                        val center = Offset(size.width * 0.5f, size.height * 0.24f)
                        val brush =
                            if (radius > 0f) {
                                Brush.radialGradient(
                                    0.00f to accentGlow.copy(alpha = 0.28f),
                                    0.55f to accentGlow.copy(alpha = 0.08f),
                                    1.00f to Color.Transparent,
                                    center = center,
                                    radius = radius,
                                )
                            } else {
                                null
                            }
                        onDrawBehind {
                            if (brush != null) drawCircle(brush = brush, radius = radius, center = center)
                        }
                    },
        )

        when (card) {
            is YearInMusicRecapCard.Empty -> EmptySlide(card, applySafeInsets)
            is YearInMusicRecapCard.Intro -> IntroSlide(card, applySafeInsets)
            is YearInMusicRecapCard.Totals -> TotalsSlide(card, applySafeInsets)
            is YearInMusicRecapCard.TopSong ->
                TopSongSlide(
                    card = card,
                    baseBack = baseBack,
                    applySafeInsets = applySafeInsets,
                    onClick = onAdvance,
                    onLongClick = { card.originalSong?.let(onTopSongLongClick) },
                )
            is YearInMusicRecapCard.RankedArtists ->
                RankedArtistsSlide(card, applySafeInsets, onAdvance, onTopArtistLongClick)
            is YearInMusicRecapCard.RankedAlbums -> RankedAlbumsSlide(card, applySafeInsets)
            is YearInMusicRecapCard.Summary -> SummarySlide(card, applySafeInsets)
        }
    }
}

@Composable
private fun EmptySlide(
    card: YearInMusicRecapCard.Empty,
    applySafeInsets: Boolean,
) {
    val colors = VibraTheme.colors
    NoirSlideScaffold(
        badge = stringResource(R.string.year_in_music_recap),
        footer = joinByBullet(stringResource(R.string.app_name), card.year.toString()),
        applySafeInsets = applySafeInsets,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier.size(72.dp).clip(CircleShape).background(colors.badgeFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(VibraIcons.Chart),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(34.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.year_in_music_empty_title),
            style = MaterialTheme.typography.headlineLarge.copy(fontFamily = VibraDisplay, fontWeight = FontWeight.Bold),
            color = colors.accent,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.year_in_music_empty_subtitle, card.year),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.muted,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun IntroSlide(
    card: YearInMusicRecapCard.Intro,
    applySafeInsets: Boolean,
) {
    val colors = VibraTheme.colors
    NoirSlideScaffold(
        badge = stringResource(R.string.year_in_music_recap),
        footer = stringResource(R.string.year_in_music_swipe_begin),
        applySafeInsets = applySafeInsets,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            VibraBrandRow()
            Spacer(Modifier.height(16.dp))
            Text(
                text = card.year.toString(),
                style =
                    MaterialTheme.typography.displayLarge.copy(
                        fontFamily = VibraDisplay,
                        fontWeight = FontWeight.Bold,
                        fontSize = 84.sp,
                        lineHeight = 86.sp,
                        letterSpacing = (-1.6).sp,
                    ),
                color = colors.accent,
            )
            Text(
                text = stringResource(R.string.year_in_music_recap_word),
                style =
                    MaterialTheme.typography.displaySmall.copy(
                        fontFamily = VibraDisplay,
                        fontWeight = FontWeight.Bold,
                        fontSize = 44.sp,
                        lineHeight = 50.sp,
                        letterSpacing = (-0.5).sp,
                    ),
                color = colors.muted,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.year_in_music_intro_hero),
                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = VibraDisplay, fontWeight = FontWeight.Bold),
                color = colors.accent,
            )
            Text(
                text = stringResource(R.string.year_in_music_intro_details),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.muted,
            )
        }
    }
}

@Composable
private fun TotalsSlide(
    card: YearInMusicRecapCard.Totals,
    applySafeInsets: Boolean,
) {
    val colors = VibraTheme.colors
    NoirSlideScaffold(
        badge = stringResource(R.string.total_listening_time),
        footer = stringResource(R.string.year_in_music_totals_title),
        applySafeInsets = applySafeInsets,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.year_in_music_totals_title),
                style = MaterialTheme.typography.headlineMedium.copy(fontFamily = VibraDisplay, fontWeight = FontWeight.Bold),
                color = colors.muted,
            )
            Text(
                text = makeTimeString(card.totalListeningTime),
                style =
                    MaterialTheme.typography.displayLarge.copy(
                        fontFamily = VibraDisplay,
                        fontWeight = FontWeight.Bold,
                        fontSize = 56.sp,
                        lineHeight = 62.sp,
                        letterSpacing = (-0.8).sp,
                    ),
                color = colors.accent,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NoirStatCardRow(
                icon = VibraIcons.Play,
                label = stringResource(R.string.year_in_music_plays_label),
                value = NumberFormat.getIntegerInstance().format(card.totalSongsPlayed),
            )
            card.topSong?.let {
                NoirStatCardRow(
                    icon = VibraIcons.MusicNote,
                    label = stringResource(R.string.year_in_music_top_track),
                    value = it.title,
                )
            }
            card.topArtist?.let {
                NoirStatCardRow(
                    icon = VibraIcons.User,
                    label = stringResource(R.string.top_artists),
                    value = it.artist.name,
                )
            }
        }
    }
}

@Composable
private fun TopSongSlide(
    card: YearInMusicRecapCard.TopSong,
    baseBack: Color,
    applySafeInsets: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = VibraTheme.colors
    val albumCoverRadius = LocalVibraRadii.current.albumCover
    val coverShape = remember(albumCoverRadius) { RoundedCornerShape(albumCoverRadius) }
    val imageModel = rememberShareSafeImageRequest(card.song.thumbnailUrl)
    val blurredBackdrop =
        rememberPreBakedBlurredArtwork(
            url = card.song.thumbnailUrl,
            radius = 18,
            sizePx = 144,
        )

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        if (blurredBackdrop != null) {
            Image(
                bitmap = blurredBackdrop,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            val scrim =
                remember(baseBack) {
                    Brush.verticalGradient(
                        0.0f to baseBack.copy(alpha = 0.32f),
                        0.60f to baseBack.copy(alpha = 0.78f),
                        1.0f to baseBack.copy(alpha = 0.96f),
                    )
                }
            Box(Modifier.fillMaxSize().background(scrim))
        }

        NoirSlideScaffold(
            badge = "#1 ${stringResource(R.string.year_in_music_top_track)}",
            footer = stringResource(R.string.year_in_music_top_pick),
            applySafeInsets = applySafeInsets,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                AsyncImage(
                    model = imageModel,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .size(220.dp)
                            .clip(coverShape)
                            .background(colors.nestedSurface),
                )
                Text(
                    text = card.song.title,
                    style =
                        MaterialTheme.typography.headlineLarge.copy(
                            fontFamily = VibraDisplay,
                            fontWeight = FontWeight.Bold,
                            fontSize = 34.sp,
                            lineHeight = 40.sp,
                        ),
                    color = colors.accent,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NoirMetricPill(
                    icon = VibraIcons.Play,
                    text = pluralStringResource(R.plurals.n_time, card.song.songCountListened, card.song.songCountListened),
                )
                NoirMetricPill(
                    icon = VibraIcons.Stopwatch,
                    text = makeTimeString(card.song.timeListened),
                )
            }
        }
    }
}

@Composable
private fun RankedArtistsSlide(
    card: YearInMusicRecapCard.RankedArtists,
    applySafeInsets: Boolean,
    onAdvance: () -> Unit,
    onArtistLongClick: (Artist) -> Unit,
) {
    val colors = VibraTheme.colors
    NoirSlideScaffold(
        badge = stringResource(R.string.top_artists),
        footer = stringResource(R.string.year_in_music_ranked_artists),
        applySafeInsets = applySafeInsets,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.year_in_music_ranked_artists),
                style = MaterialTheme.typography.headlineLarge.copy(fontFamily = VibraDisplay, fontWeight = FontWeight.Bold),
                color = colors.accent,
            )
            card.artists.firstOrNull()?.artist?.name?.let { topName ->
                Text(
                    text = topName,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            card.artists.forEachIndexed { index, artist ->
                val imageModel = rememberShareSafeImageRequest(artist.artist.thumbnailUrl)
                NoirRankedRow(
                    rank = index + 1,
                    title = artist.artist.name,
                    subtitle = makeTimeString(artist.timeListened?.toLong()),
                    trailing = pluralStringResource(R.plurals.n_time, artist.songCount, artist.songCount),
                    imageModel = imageModel,
                    circular = true,
                    modifier =
                        Modifier.combinedClickable(
                            onClick = onAdvance,
                            onLongClick = { onArtistLongClick(artist) },
                        ),
                )
            }
        }
    }
}

@Composable
private fun RankedAlbumsSlide(
    card: YearInMusicRecapCard.RankedAlbums,
    applySafeInsets: Boolean,
) {
    val colors = VibraTheme.colors
    NoirSlideScaffold(
        badge = stringResource(R.string.albums),
        footer = stringResource(R.string.year_in_music_ranked_albums),
        applySafeInsets = applySafeInsets,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.year_in_music_ranked_albums),
                style = MaterialTheme.typography.headlineLarge.copy(fontFamily = VibraDisplay, fontWeight = FontWeight.Bold),
                color = colors.accent,
            )
            card.albums.firstOrNull()?.album?.title?.let { topTitle ->
                Text(
                    text = topTitle,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            card.albums.forEachIndexed { index, album ->
                val imageModel = rememberShareSafeImageRequest(album.thumbnailUrl)
                val artistNames = remember(album.artists) { album.artists.take(2).joinToString(", ") { it.name } }
                NoirRankedRow(
                    rank = index + 1,
                    title = album.album.title,
                    subtitle = artistNames.ifBlank { makeTimeString(album.timeListened) },
                    trailing = makeTimeString(album.timeListened),
                    imageModel = imageModel,
                    circular = false,
                )
            }
        }
    }
}

@Composable
private fun SummarySlide(
    card: YearInMusicRecapCard.Summary,
    applySafeInsets: Boolean,
) {
    val colors = VibraTheme.colors
    val cardShape = VibraShapes.Large
    val cardBg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, Color.Unspecified)

    NoirSlideScaffold(
        badge = "${card.year} ${stringResource(R.string.year_in_music_recap_word)}",
        footer = stringResource(R.string.year_in_music_musical_passport),
        applySafeInsets = applySafeInsets,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SummaryRankColumn(
                title = stringResource(R.string.top_artists),
                imageData = card.topArtists.firstOrNull()?.thumbnailUrl,
                names = card.topArtists.map { it.artist.name },
                circularImage = true,
                modifier = Modifier.weight(1f),
            )
            SummaryRankColumn(
                title = stringResource(R.string.top_songs),
                imageData = card.topSongs.firstOrNull()?.thumbnailUrl,
                names = card.topSongs.map { it.title },
                circularImage = false,
                modifier = Modifier.weight(1f),
            )
        }

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(cardBg, cardShape)
                    .then(if (cardStroke.alpha > 0f) Modifier.border(1.dp, cardStroke, cardShape) else Modifier)
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.year_in_music_minutes_label).uppercase(),
                style = VibraSettingsTokens.FooterNoteStyle,
                color = colors.secondary,
            )
            Text(
                text = formatListeningMinutes(card.totalListeningTime),
                style =
                    MaterialTheme.typography.displaySmall.copy(
                        fontFamily = VibraDisplay,
                        fontWeight = FontWeight.Bold,
                        fontSize = 44.sp,
                        lineHeight = 48.sp,
                        letterSpacing = (-0.5).sp,
                    ),
                color = colors.accent,
            )
            Text(
                text = stringResource(R.string.year_in_music_minutes_unit).uppercase(),
                style = VibraSettingsTokens.SectionHeaderStyle,
                color = colors.muted,
            )
        }

        VibraBrandRow()
    }
}

@Composable
private fun SummaryRankColumn(
    title: String,
    imageData: Any?,
    names: List<String>,
    circularImage: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val imageModel = rememberShareSafeImageRequest(imageData)
    val imageShape = if (circularImage) CircleShape else VibraShapes.Medium
    val cardShape = VibraShapes.Large
    val cardBg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)

    Column(
        modifier =
            modifier
                .clip(cardShape)
                .background(cardBg, cardShape)
                .padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AsyncImage(
            model = imageModel,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier =
                Modifier
                    .size(84.dp)
                    .clip(imageShape)
                    .background(colors.nestedSurface),
        )
        Text(
            text = title,
            style = VibraSettingsTokens.SectionHeaderStyle,
            color = colors.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            names.take(5).forEachIndexed { index, name ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${index + 1}",
                        style = VibraSettingsTokens.FooterNoteStyle,
                        fontWeight = FontWeight.Bold,
                        color = colors.secondary,
                    )
                    Text(
                        text = name,
                        style = VibraSettingsTokens.FooterNoteStyle,
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun NoirSlideScaffold(
    badge: String,
    footer: String,
    applySafeInsets: Boolean,
    verticalArrangement: Arrangement.Vertical,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = VibraTheme.colors
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .then(if (applySafeInsets) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
                .padding(
                    start = 24.dp,
                    end = 24.dp,
                    top = if (applySafeInsets) 76.dp else 32.dp,
                    bottom = if (applySafeInsets) 84.dp else 32.dp,
                ),
        verticalArrangement = verticalArrangement,
        horizontalAlignment =
            if (verticalArrangement == Arrangement.Center) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Box(
            modifier =
                Modifier
                    .clip(CircleShape)
                    .background(colors.badgeFill)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(
                text = badge,
                style = VibraSettingsTokens.FooterNoteStyle,
                fontWeight = FontWeight.SemiBold,
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        content()
        Text(
            text = footer,
            style = VibraSettingsTokens.FooterNoteStyle,
            color = colors.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NoirStatCardRow(
    @DrawableRes icon: Int,
    label: String,
    value: String,
) {
    val colors = VibraTheme.colors
    val shape = VibraShapes.Large
    val bg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)
    val stroke = resolveContentGlassStroke(colors.surfaceStroke, Color.Unspecified)

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(bg, shape)
                .then(if (stroke.alpha > 0f) Modifier.border(1.dp, stroke, shape) else Modifier)
                .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(42.dp).clip(CircleShape).background(colors.badgeFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                style = VibraSettingsTokens.FooterNoteStyle,
                color = colors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = VibraSettingsTokens.RowTitleStyle,
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NoirRankedRow(
    rank: Int,
    title: String,
    subtitle: String,
    trailing: String,
    imageModel: Any?,
    circular: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val rowShape = VibraShapes.Large
    val bg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)
    val stroke = resolveContentGlassStroke(colors.surfaceStroke, Color.Unspecified)
    val imgShape = if (circular) CircleShape else VibraShapes.Small

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(rowShape)
                .background(bg, rowShape)
                .then(if (stroke.alpha > 0f) Modifier.border(1.dp, stroke, rowShape) else Modifier)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier.size(30.dp).clip(CircleShape).background(colors.badgeFill),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = rank.toString(),
                style = VibraSettingsTokens.FooterNoteStyle,
                fontWeight = FontWeight.Bold,
                color = colors.accent,
            )
        }
        AsyncImage(
            model = imageModel,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(44.dp).clip(imgShape).background(colors.nestedSurface),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = VibraSettingsTokens.RowTitleStyle,
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = VibraSettingsTokens.FooterNoteStyle,
                color = colors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = trailing,
            style = VibraSettingsTokens.FooterNoteStyle,
            fontWeight = FontWeight.SemiBold,
            color = colors.muted,
            maxLines = 1,
        )
    }
}

@Composable
private fun NoirMetricPill(
    @DrawableRes icon: Int,
    text: String,
) {
    val colors = VibraTheme.colors
    Row(
        modifier =
            Modifier
                .clip(CircleShape)
                .background(colors.badgeFill)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            style = VibraSettingsTokens.FooterNoteStyle,
            fontWeight = FontWeight.SemiBold,
            color = colors.accent,
            maxLines = 1,
        )
    }
}

@Composable
private fun VibraBrandRow(modifier: Modifier = Modifier) {
    val colors = VibraTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VibraLogoMark(
            state = null,
            color = colors.accent,
            width = 26.dp,
            height = 16.dp,
        )
        Text(
            text = stringResource(R.string.app_name),
            style = VibraSettingsTokens.SectionHeaderStyle,
            color = colors.accent,
        )
    }
}

private fun formatListeningMinutes(duration: Long): String {
    val minutes = (duration / 60_000L).coerceAtLeast(if (duration > 0L) 1L else 0L)
    return NumberFormat.getIntegerInstance().format(minutes)
}

@Composable
private fun rememberShareSafeImageRequest(data: Any?): Any? {
    val context = LocalContext.current
    return remember(data, context) {
        data?.let {
            ImageRequest
                .Builder(context)
                .data(it)
                .allowHardware(false)
                .build()
        }
    }
}

private suspend fun awaitNextPreDraw(view: View) {
    suspendCancellableCoroutine { cont ->
        val vto = view.viewTreeObserver
        val listener =
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    val activeVto = if (vto.isAlive) vto else view.viewTreeObserver
                    if (activeVto.isAlive) activeVto.removeOnPreDrawListener(this)
                    if (cont.isActive) cont.resume(Unit)
                    return true
                }
            }
        vto.addOnPreDrawListener(listener)
        cont.invokeOnCancellation {
            val activeVto = if (vto.isAlive) vto else view.viewTreeObserver
            if (activeVto.isAlive) activeVto.removeOnPreDrawListener(listener)
        }
        view.invalidate()
    }
}

@Composable
private fun rememberYearInMusicCards(content: YearInMusicUiState.Content): List<YearInMusicRecapCard> {
    val introLabel = stringResource(R.string.year_in_music_recap)
    val totalsLabel = stringResource(R.string.total_listening_time)
    val topTrackLabel = stringResource(R.string.year_in_music_top_track)
    val artistsLabel = stringResource(R.string.year_in_music_ranked_artists)
    val albumsLabel = stringResource(R.string.year_in_music_ranked_albums)
    val summaryLabel = stringResource(R.string.share_summary)
    val emptyLabel = stringResource(R.string.no_listening_data)

    return remember(
        content.selectedYear,
        content.totalListeningTime,
        content.totalSongsPlayed,
        content.topSongsStats,
        content.topSongs,
        content.topArtists,
        content.topAlbums,
        introLabel,
        totalsLabel,
        topTrackLabel,
        artistsLabel,
        albumsLabel,
        summaryLabel,
        emptyLabel,
    ) {
        if (!content.hasData) {
            listOf(YearInMusicRecapCard.Empty(content.selectedYear, emptyLabel))
        } else {
            buildList {
                add(
                    YearInMusicRecapCard.Intro(
                        year = content.selectedYear,
                        totalListeningTime = content.totalListeningTime,
                        totalSongsPlayed = content.totalSongsPlayed,
                        label = introLabel,
                    ),
                )
                add(
                    YearInMusicRecapCard.Totals(
                        totalListeningTime = content.totalListeningTime,
                        totalSongsPlayed = content.totalSongsPlayed,
                        topSong = content.topSongsStats.firstOrNull(),
                        topArtist = content.topArtists.firstOrNull(),
                        label = totalsLabel,
                    ),
                )
                content.topSongsStats.firstOrNull()?.let { topSong ->
                    add(
                        YearInMusicRecapCard.TopSong(
                            song = topSong,
                            originalSong = content.topSongs.firstOrNull { it.id == topSong.id } ?: content.topSongs.firstOrNull(),
                            label = topTrackLabel,
                        ),
                    )
                }
                if (content.topArtists.isNotEmpty()) {
                    add(YearInMusicRecapCard.RankedArtists(artists = content.topArtists, label = artistsLabel))
                }
                if (content.topAlbums.isNotEmpty()) {
                    add(YearInMusicRecapCard.RankedAlbums(albums = content.topAlbums, label = albumsLabel))
                }
                add(
                    YearInMusicRecapCard.Summary(
                        year = content.selectedYear,
                        totalListeningTime = content.totalListeningTime,
                        totalSongsPlayed = content.totalSongsPlayed,
                        topSongs = content.topSongsStats,
                        topArtists = content.topArtists,
                        topAlbums = content.topAlbums,
                        label = summaryLabel,
                    ),
                )
            }
        }
    }
}

@Immutable
private sealed interface YearInMusicRecapCard {
    val id: String
    val label: String

    data class Empty(
        val year: Int,
        override val label: String,
    ) : YearInMusicRecapCard {
        override val id: String = "empty_$year"
    }

    data class Intro(
        val year: Int,
        val totalListeningTime: Long,
        val totalSongsPlayed: Long,
        override val label: String,
    ) : YearInMusicRecapCard {
        override val id: String = "intro_$year"
    }

    data class Totals(
        val totalListeningTime: Long,
        val totalSongsPlayed: Long,
        val topSong: SongWithStats?,
        val topArtist: Artist?,
        override val label: String,
    ) : YearInMusicRecapCard {
        override val id: String = "totals"
    }

    data class TopSong(
        val song: SongWithStats,
        val originalSong: Song?,
        override val label: String,
    ) : YearInMusicRecapCard {
        override val id: String = "top_song_${song.id}"
    }

    data class RankedArtists(
        val artists: List<Artist>,
        override val label: String,
    ) : YearInMusicRecapCard {
        override val id: String = "artists_${artists.joinToString("_") { it.id }}"
    }

    data class RankedAlbums(
        val albums: List<Album>,
        override val label: String,
    ) : YearInMusicRecapCard {
        override val id: String = "albums_${albums.joinToString("_") { it.id }}"
    }

    data class Summary(
        val year: Int,
        val totalListeningTime: Long,
        val totalSongsPlayed: Long,
        val topSongs: List<SongWithStats>,
        val topArtists: List<Artist>,
        val topAlbums: List<Album>,
        override val label: String,
    ) : YearInMusicRecapCard {
        override val id: String = "summary_$year"
    }
}
