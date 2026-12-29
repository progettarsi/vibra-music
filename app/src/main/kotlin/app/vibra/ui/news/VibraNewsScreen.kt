/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.news

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraGlyphButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraWindowDialog
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.chrisbanes.haze.hazeSource
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.models.NewsItem
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.viewmodels.NewsUiState
import moe.rukamori.archivetune.viewmodels.NewsViewModel

private val NewsCompactHeaderHeight = 70.dp
private val NewsExpandedHeroHeight = 134.dp
private val NewsHeroMorphDistance = NewsExpandedHeroHeight - NewsCompactHeaderHeight

@Composable
fun VibraNewsScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    viewModel: NewsViewModel = hiltViewModel(),
) {
    val focusManager = LocalFocusManager.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()

    LaunchedEffect(uiState) {
        if (uiState is NewsUiState.Success) {
            viewModel.markAllRead()
        }
    }

    var isSearchActive by rememberSaveable { mutableStateOf(false) }
    val showSearchBar = isSearchActive || searchQuery.isNotBlank()
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) focusRequester.requestFocus()
    }

    val closeSearch = {
        viewModel.searchQuery.value = ""
        isSearchActive = false
        focusManager.clearFocus()
    }
    BackHandler(enabled = showSearchBar, onBack = closeSearch)

    val colors = VibraTheme.colors
    val hazeState = rememberScreenHazeSource()
    val topBlur = rememberVibraSharedBlurLayer("NewsTop", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset =
        LocalPlayerAwareWindowInsets.current
            .union(WindowInsets.ime)
            .only(WindowInsetsSides.Bottom)
            .asPaddingValues()
            .calculateBottomPadding()

    val headerState =
        rememberVibraCollapsibleHeaderState(
            listState = listState,
            morphDistance = NewsHeroMorphDistance,
            enabled = !showSearchBar,
        )
    val scrollProgress =
        remember(headerState, showSearchBar) {
            { if (!showSearchBar) headerState.progress.coerceIn(0f, 1f) else 1f }
        }

    CompositionLocalProvider(LocalVibraHazeState provides hazeState) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(colors.back)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val viewportWidth = maxWidth
            val contentHorizontalPadding =
                if (maxWidth > 840.dp) (maxWidth - 760.dp) / 2 else VibraDimens.Gutter

            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(topBlur)
                        .hazeSource(hazeState, zIndex = 1f),
            ) {
                NewsTopAmbientGlow(
                    statusTop = statusTop,
                    scrollProgress = scrollProgress,
                    modifier = Modifier.align(Alignment.TopCenter),
                )

                LazyColumn(
                    state = listState,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .nestedScroll(headerState.nestedScrollConnection),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding =
                        PaddingValues(
                            start = contentHorizontalPadding,
                            end = contentHorizontalPadding,
                            top = statusTop,
                            bottom = bottomInset + 28.dp,
                        ),
                ) {
                    item(key = "news_header_spacer", contentType = "news_spacer") {
                        if (!showSearchBar) {
                            Spacer(
                                Modifier
                                    .fillMaxWidth()
                                    .vibraCollapsibleHeaderSpacer(
                                        state = headerState,
                                        compactHeight = NewsCompactHeaderHeight,
                                        morphDistance = NewsHeroMorphDistance,
                                    ),
                            )
                        } else {
                            Spacer(Modifier.fillMaxWidth().height(NewsCompactHeaderHeight + 8.dp))
                        }
                    }

                    if (!showSearchBar) {
                        item(key = "news_hero_actions", contentType = "news_controls") {
                            val articleCount = (uiState as? NewsUiState.Success)?.items?.size ?: 0
                            NewsHeroControls(
                                articleCount = articleCount,
                                isSuccess = uiState is NewsUiState.Success,
                                onSearch = { isSearchActive = true },
                                onRefresh = viewModel::fetchNews,
                            )
                        }
                    }

                    when (val state = uiState) {
                        is NewsUiState.Loading -> {
                            item(key = "news_loading", contentType = "news_state") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    VibraLoadingIndicator(contained = true)
                                    Text(
                                        text = stringResource(R.string.news_loading),
                                        style = VibraSettingsTokens.RowSubtitleStyle,
                                        color = colors.muted,
                                    )
                                }
                            }
                        }

                        is NewsUiState.Error -> {
                            item(key = "news_error", contentType = "news_state") {
                                NewsNoirStateCard(
                                    icon = VibraIcons.InfoCircle,
                                    title = stringResource(R.string.news_error_title),
                                    description = stringResource(R.string.news_error_desc),
                                    supporting = state.message.takeIf(String::isNotBlank),
                                    isError = true,
                                    actionLabel = stringResource(R.string.news_retry),
                                    onAction = viewModel::fetchNews,
                                )
                            }
                        }

                        is NewsUiState.Empty -> {
                            item(key = "news_empty", contentType = "news_state") {
                                NewsNoirStateCard(
                                    icon = if (searchQuery.isNotBlank()) VibraIcons.Search else VibraIcons.DocumentText,
                                    title =
                                        stringResource(
                                            if (searchQuery.isNotBlank()) R.string.news_no_results_title else R.string.news_empty_title,
                                        ),
                                    description =
                                        stringResource(
                                            if (searchQuery.isNotBlank()) R.string.news_no_results_desc else R.string.news_empty_desc,
                                        ),
                                )
                            }
                        }

                        is NewsUiState.Success -> {
                            itemsIndexed(
                                items = state.items,
                                key = { _, item -> item.stableKey },
                                contentType = { _, item ->
                                    when {
                                        item.imageUrls.size > 1 -> "news_image_carousel"
                                        item.imageUrls.isNotEmpty() -> "news_image"
                                        else -> "news_text"
                                    }
                                },
                            ) { _, item ->
                                NewsNoirArticleCard(
                                    item = item,
                                    onOpenArticle = {
                                        if (item.id.isNotEmpty()) {
                                            navController.navigate("view_news/${Uri.encode(item.id)}")
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }

            CompositionLocalProvider(LocalVibraSharedBlur provides topBlur) {
                NewsTopBarOverlay(
                    viewportWidth = viewportWidth,
                    statusTop = statusTop,
                    title = stringResource(R.string.news),
                    showSearchBar = showSearchBar,
                    query = searchQuery,
                    onQueryChange = { viewModel.searchQuery.value = it },
                    onClearSearch = { viewModel.searchQuery.value = "" },
                    onCloseSearch = closeSearch,
                    onSearchSubmit = {
                        isSearchActive = false
                        focusManager.clearFocus()
                    },
                    focusRequester = focusRequester,
                    scrollProgress = scrollProgress,
                    onBack = { navController.navigateUp() },
                    onBackLongClick = { navController.backToMain() },
                    onExpandToHero = { headerState.expandToHero() },
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(2f),
                )
            }
        }
    }
}

@Composable
private fun NewsHeroControls(
    articleCount: Int,
    isSuccess: Boolean,
    onSearch: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text =
                if (isSuccess) {
                    pluralStringResource(R.plurals.news_article_count, articleCount, articleCount)
                } else {
                    stringResource(R.string.news_tooltip_title)
                },
            style = VibraSettingsTokens.RowSubtitleStyle,
            color = VibraTheme.colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VibraGlassPillButton(
                text = stringResource(R.string.search),
                icon = VibraIcons.Search,
                onClick = onSearch,
                height = 44.dp,
                iconSize = 18.dp,
                useRealBlur = false,
                role = VibraGlassRole.Content,
            )
            VibraGlassPillButton(
                text = stringResource(R.string.refresh),
                icon = VibraIcons.Refresh,
                onClick = onRefresh,
                height = 44.dp,
                iconSize = 18.dp,
                useRealBlur = false,
                role = VibraGlassRole.Content,
            )
        }
    }
}

@Composable
private fun NewsNoirArticleCard(
    item: NewsItem,
    onOpenArticle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val hasImages = item.imageUrls.isNotEmpty()
    val hasId = item.id.isNotEmpty()
    var fullImageUrl by remember { mutableStateOf<String?>(null) }

    val cardShape = VibraShapes.Large
    val cardBg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, Color.Unspecified)

    Column(
        modifier =
            modifier
                .clip(cardShape)
                .background(cardBg, cardShape)
                .then(if (cardStroke.alpha > 0f) Modifier.border(1.dp, cardStroke, cardShape) else Modifier)
                .clickable(enabled = hasId, role = Role.Button) {
                    haptics.press()
                    onOpenArticle()
                },
    ) {
        if (hasImages) {
            NewsNoirImageGallery(
                imageUrls = item.imageUrls,
                title = item.title,
                onImageClick = { fullImageUrl = it },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(10.dp)
                        .height(if (item.imageUrls.size > 1) 232.dp else 208.dp),
            )
        }

        Column(
            modifier =
                Modifier.padding(
                    start = 18.dp,
                    end = 18.dp,
                    top = if (hasImages) 6.dp else 18.dp,
                    bottom = 18.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NewsNoirMetaRow(item = item)

            Text(
                text = item.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.accent,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            if (item.description.isNotBlank()) {
                Text(
                    text = item.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.muted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (hasId) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    VibraGlassPillButton(
                        text = stringResource(R.string.more),
                        icon = VibraIcons.ChevronRight,
                        onClick = onOpenArticle,
                        height = 40.dp,
                        iconSize = 16.dp,
                        useRealBlur = false,
                        role = VibraGlassRole.Content,
                    )
                }
            }
        }
    }

    fullImageUrl?.let { url ->
        NewsFullImageViewerDialog(
            imageUrl = url,
            onDismiss = { fullImageUrl = null },
        )
    }
}

@Composable
internal fun NewsNoirMetaRow(
    item: NewsItem,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val formattedDate =
        remember(item.timestamp) {
            if (item.timestamp == 0L) {
                ""
            } else {
                DateTimeFormatter.ofPattern("d MMM yyyy").format(
                    LocalDateTime.ofInstant(Instant.ofEpochSecond(item.timestamp), ZoneId.systemDefault()),
                )
            }
        }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.important) {
            Box(
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .background(colors.accent)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = stringResource(R.string.news_important_badge),
                    style = VibraSettingsTokens.FooterNoteStyle,
                    fontWeight = FontWeight.Bold,
                    color = VibraNoir.OnAccent,
                )
            }
        }
        Text(
            text = stringResource(R.string.news_author_on_date, item.author, formattedDate),
            style = VibraSettingsTokens.FooterNoteStyle,
            color = colors.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun NewsNoirImageGallery(
    imageUrls: List<String>,
    title: String?,
    onImageClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = VibraShapes.Medium
    val colors = VibraTheme.colors

    if (imageUrls.size == 1) {
        NewsImageTile(
            imageUrl = imageUrls.first(),
            contentDescription = title,
            modifier =
                modifier
                    .clip(shape)
                    .clickable(role = Role.Image) { onImageClick(imageUrls.first()) },
        )
        return
    }

    val pagerState = rememberPagerState(pageCount = { imageUrls.size })
    Box(modifier = modifier) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 0,
            pageSpacing = 8.dp,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val url = imageUrls[page]
            NewsImageTile(
                imageUrl = url,
                contentDescription = title,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .clip(shape)
                        .clickable(role = Role.Image) { onImageClick(url) },
            )
        }

        Row(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.56f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(imageUrls.size) { index ->
                val selected = index == pagerState.currentPage
                val dotWidth by animateDpAsState(
                    targetValue = if (selected) 16.dp else 6.dp,
                    animationSpec = Liquid.spatial(LiquidSpeed.Fast),
                    label = "newsPagerDot",
                )
                Box(
                    modifier =
                        Modifier
                            .width(dotWidth)
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(if (selected) colors.accent else colors.accent.copy(alpha = 0.35f)),
                )
            }
        }
    }
}

@Composable
private fun NewsImageTile(
    imageUrl: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val model =
        remember(context, imageUrl) {
            ImageRequest
                .Builder(context)
                .data(imageUrl)
                .crossfade(true)
                .build()
        }
    AsyncImage(
        model = model,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier.background(VibraTheme.colors.nestedSurface),
    )
}

@Composable
internal fun NewsFullImageViewerDialog(
    imageUrl: String,
    onDismiss: () -> Unit,
) {
    VibraWindowDialog(
        onDismissRequest = onDismiss,
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnBackPress = true,
                dismissOnClickOutside = true,
                decorFitsSystemWindows = false,
            ),
    ) {
        val context = LocalContext.current
        val model =
            remember(context, imageUrl) {
                ImageRequest
                    .Builder(context)
                    .data(imageUrl)
                    .crossfade(true)
                    .build()
            }
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.94f))
                    .clickable(onClick = onDismiss),
        ) {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().align(Alignment.Center),
            )
            VibraGlassIconButton(
                icon = VibraIcons.Close,
                contentDescription = stringResource(R.string.close),
                onClick = onDismiss,
                size = 48.dp,
                iconSize = 20.dp,
                useRealBlur = false,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(VibraDimens.Gutter),
            )
        }
    }
}

@Composable
internal fun NewsNoirStateCard(
    icon: Int,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    isError: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = VibraTheme.colors
    val cardShape = VibraShapes.Large
    val cardBg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, Color.Unspecified)

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .clip(cardShape)
                .background(cardBg, cardShape)
                .then(if (cardStroke.alpha > 0f) Modifier.border(1.dp, cardStroke, cardShape) else Modifier)
                .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(if (isError) VibraNoir.DangerContainer else colors.badgeFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = if (isError) VibraNoir.Danger else colors.accent,
                modifier = Modifier.size(26.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = colors.accent,
            textAlign = TextAlign.Center,
        )
        Text(
            text = description,
            style = VibraSettingsTokens.RowSubtitleStyle,
            color = colors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 380.dp),
        )
        if (!supporting.isNullOrBlank()) {
            Text(
                text = supporting,
                style = VibraSettingsTokens.FooterNoteStyle,
                color = if (isError) VibraNoir.DangerSoft else colors.secondary,
                textAlign = TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(4.dp))
            VibraPrimaryWhiteButton(
                text = actionLabel,
                onClick = onAction,
                height = 46.dp,
            )
        }
    }
}

@Composable
internal fun NewsTopAmbientGlow(
    statusTop: Dp,
    scrollProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val glowColor = VibraTheme.colors.accent
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(statusTop + 260.dp)
                .clearAndSetSemantics {}
                .graphicsLayer {
                    val p = scrollProgress().coerceIn(0f, 1f)
                    alpha = 1f - p * 0.55f
                    translationY = -p * 24.dp.toPx()
                }.drawWithCache {
                    val radius = size.width * 0.82f
                    val center = Offset(size.width * 0.5f, statusTop.toPx() - size.width * 0.14f)
                    val brush =
                        if (radius > 0f) {
                            Brush.radialGradient(
                                0.00f to glowColor.copy(alpha = 0.10f),
                                0.40f to glowColor.copy(alpha = 0.045f),
                                0.75f to glowColor.copy(alpha = 0.014f),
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
}

@Composable
private fun NewsTopBarOverlay(
    viewportWidth: Dp,
    statusTop: Dp,
    title: String,
    showSearchBar: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSearchSubmit: () -> Unit,
    focusRequester: FocusRequester,
    scrollProgress: () -> Float,
    onBack: () -> Unit,
    onBackLongClick: () -> Unit,
    onExpandToHero: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)
    Box(modifier = modifier.fillMaxWidth()) {
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = statusTop + VibraBlurTokens.TopEdgeFadeReach,
            visibilityAlpha = scrollProgress,
        )

        if (showSearchBar) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(
                                start = VibraDimens.Gutter,
                                end = VibraDimens.Gutter,
                                top = statusTop + 10.dp,
                                bottom = 10.dp,
                            ).height(VibraDimens.TopBarButtonHeight),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VibraGlassIconButton(
                        icon = VibraIcons.Back,
                        contentDescription = stringResource(R.string.vibra_back),
                        onClick = onCloseSearch,
                        size = VibraDimens.TopBarButtonHeight,
                        iconSize = 20.dp,
                        useRealBlur = true,
                    )
                    Row(
                        modifier =
                            Modifier
                                .weight(1f)
                                .height(VibraDimens.TopBarButtonHeight)
                                .vibraGlassSurface(shape = CircleShape, blurRadius = VibraBlurTokens.SurfaceBlur)
                                .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            painter = painterResource(VibraIcons.Search),
                            contentDescription = null,
                            tint = VibraNoir.Secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.news_search_placeholder),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = VibraNoir.Secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = onQueryChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = VibraNoir.Accent),
                                cursorBrush = SolidColor(VibraNoir.Accent),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { onSearchSubmit() }),
                                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                            )
                        }
                        if (query.isNotEmpty()) {
                            VibraGlyphButton(
                                icon = VibraIcons.Close,
                                contentDescription = stringResource(R.string.vibra_clear_search),
                                onClick = onClearSearch,
                                size = 32.dp,
                                iconSize = 16.dp,
                                tint = VibraNoir.Muted,
                            )
                        }
                    }
                }
            }
        } else {
            val density = LocalDensity.current
            val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
            val viewportWidthPx = with(density) { viewportWidth.toPx() }
            val statusTopPx = with(density) { statusTop.toPx() }
            val railTopPx = statusTopPx + with(density) { 10.dp.toPx() }
            val railCenterY = railTopPx + with(density) { (VibraDimens.TopBarButtonHeight * 0.5f).toPx() }
            val compactBtnPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }
            val minSlotGapPx = with(density) { 12.dp.toPx() }

            var titleWidthPx by remember { mutableIntStateOf(0) }
            var titleHeightPx by remember { mutableIntStateOf(0) }
            val leftBoundX = gutterPx + compactBtnPx + minSlotGapPx
            val rightBoundX = viewportWidthPx - gutterPx
            val availableCenterW = (rightBoundX - leftBoundX).coerceAtLeast(64f)
            val topBarInteractive by remember(scrollProgress) { derivedStateOf { scrollProgress() > 0.5f } }

            Box(
                modifier =
                    Modifier.offset {
                        IntOffset(gutterPx.roundToInt(), railTopPx.roundToInt())
                    },
            ) {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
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

            val targetScale = 16f / 36f
            val maxUnscaledTitleW =
                minOf(
                    (viewportWidth - VibraDimens.Gutter * 2).coerceAtLeast(160.dp),
                    with(density) { (availableCenterW / targetScale).toDp() }.coerceAtLeast(120.dp),
                )
            val scaledTitleW = (titleWidthPx * targetScale).coerceAtMost(availableCenterW)
            val maxTitleX = (rightBoundX - scaledTitleW).coerceAtLeast(leftBoundX)
            val titleEndX = ((viewportWidthPx - scaledTitleW) * 0.5f).coerceIn(leftBoundX, maxTitleX)
            val titleStartY = statusTopPx + with(density) { 72.dp.toPx() }
            val titleEndY = railCenterY - titleHeightPx * 0.5f

            Box(
                modifier =
                    Modifier
                        .widthIn(max = maxUnscaledTitleW)
                        .onSizeChanged {
                            titleWidthPx = it.width
                            titleHeightPx = it.height
                        }.graphicsLayer {
                            val t = scrollProgress()
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            translationX = gutterPx + (titleEndX - gutterPx) * t
                            translationY = titleStartY + (titleEndY - titleStartY) * t
                            val s = 1f + (targetScale - 1f) * t
                            scaleX = s
                            scaleY = s
                        }.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = topBarInteractive,
                            onClick = onExpandToHero,
                        ),
            ) {
                VibraMarquee(
                    text = title,
                    style = VibraSettingsTokens.HeroTitleStyle,
                    color = VibraNoir.Accent,
                    paused = { scrollProgress() in 0.05f..0.95f },
                    modifier = Modifier.semantics { heading() },
                )
            }
        }
    }
}
