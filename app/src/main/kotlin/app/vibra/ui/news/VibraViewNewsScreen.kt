/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.news

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraFloatingTopBar
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraDisplay
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import dev.chrisbanes.haze.hazeSource
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.ui.component.MarkdownText
import moe.rukamori.archivetune.viewmodels.ViewNewsUiState
import moe.rukamori.archivetune.viewmodels.ViewNewsViewModel

@Composable
fun VibraViewNewsScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    viewModel: ViewNewsViewModel = hiltViewModel(),
) {
    val contentState by viewModel.contentState.collectAsStateWithLifecycle()
    val newsItem = viewModel.newsItem
    val colors = VibraTheme.colors
    val listState = rememberLazyListState()
    val headerState =
        rememberVibraCollapsibleHeaderState(
            listState = listState,
            morphDistance = 72.dp,
            enabled = true,
        )
    val hazeState = rememberScreenHazeSource()
    val topBlur = rememberVibraSharedBlurLayer("ViewNewsTop", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset =
        LocalPlayerAwareWindowInsets.current
            .only(WindowInsetsSides.Bottom)
            .asPaddingValues()
            .calculateBottomPadding()

    var fullImageUrl by remember { mutableStateOf<String?>(null) }

    CompositionLocalProvider(LocalVibraHazeState provides hazeState) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(colors.back)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val horizontalPadding =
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
                    scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.align(Alignment.TopCenter),
                )

                LazyColumn(
                    state = listState,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .nestedScroll(headerState.nestedScrollConnection),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding =
                        PaddingValues(
                            start = horizontalPadding,
                            end = horizontalPadding,
                            top = statusTop + 76.dp,
                            bottom = bottomInset + 36.dp,
                        ),
                ) {
                    if (newsItem != null) {
                        item(key = "article_header", contentType = "article_header") {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                NewsNoirMetaRow(item = newsItem)
                                Text(
                                    text = newsItem.title,
                                    style =
                                        MaterialTheme.typography.headlineMedium.copy(
                                            fontFamily = VibraDisplay,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 30.sp,
                                            lineHeight = 36.sp,
                                        ),
                                    color = colors.accent,
                                    modifier = Modifier.semantics { heading() },
                                )
                            }
                        }

                        if (newsItem.imageUrls.isNotEmpty()) {
                            item(key = "article_gallery", contentType = "article_gallery") {
                                NewsNoirImageGallery(
                                    imageUrls = newsItem.imageUrls,
                                    title = newsItem.title,
                                    onImageClick = { fullImageUrl = it },
                                    modifier = Modifier.fillMaxWidth().height(260.dp),
                                )
                            }
                        }
                    }

                    when (val state = contentState) {
                        is ViewNewsUiState.Loading -> {
                            item(key = "article_loading", contentType = "article_state") {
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

                        is ViewNewsUiState.Error -> {
                            item(key = "article_error", contentType = "article_state") {
                                NewsNoirStateCard(
                                    icon = VibraIcons.InfoCircle,
                                    title = stringResource(R.string.news_error_title),
                                    description = stringResource(R.string.news_error_desc),
                                    supporting = state.message.takeIf(String::isNotBlank),
                                    isError = true,
                                    actionLabel = stringResource(R.string.news_retry),
                                    onAction = viewModel::loadContent,
                                )
                            }
                        }

                        is ViewNewsUiState.Success -> {
                            item(key = "article_markdown", contentType = "article_markdown") {
                                val cardShape = VibraShapes.Large
                                val cardBg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)
                                val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, Color.Unspecified)

                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(cardShape)
                                            .background(cardBg, cardShape)
                                            .then(
                                                if (cardStroke.alpha > 0f) {
                                                    Modifier.border(1.dp, cardStroke, cardShape)
                                                } else {
                                                    Modifier
                                                },
                                            ).padding(20.dp),
                                ) {
                                    MarkdownText(
                                        markdown = state.content,
                                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                                        color = colors.accent.copy(alpha = 0.88f),
                                        font = R.font.vibra_google_sans_flex,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    item(key = "article_end_spacer") {
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            CompositionLocalProvider(LocalVibraSharedBlur provides topBlur) {
                VibraFloatingTopBar(
                    onBack = { navController.navigateUp() },
                    title = newsItem?.title.orEmpty().ifBlank { stringResource(R.string.news) },
                    scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(2f),
                )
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
