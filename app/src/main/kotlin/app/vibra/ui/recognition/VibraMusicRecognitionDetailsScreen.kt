/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.recognition

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.navigation.NavHostController
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraFloatingTopBar
import app.vibra.ui.components.rememberPreBakedBlurredArtwork
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.detail.rememberMediaDetailPalette
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraTheme
import dev.chrisbanes.haze.hazeSource
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.musicrecognition.decodeRecognizedTrack
import moe.rukamori.archivetune.musicrecognition.openMusicRecognition
import moe.rukamori.archivetune.ui.screens.search.onlineSearchResultRoute
import moe.rukamori.archivetune.viewmodels.RecognizedTrackUiModel

@Composable
fun VibraMusicRecognitionDetailsScreen(
    navController: NavHostController,
    encodedTrack: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val track = remember(encodedTrack) { decodeRecognizedTrack(encodedTrack) }
    val uiModel =
        remember(track) {
            RecognizedTrackUiModel(
                title = track.title,
                artist = track.artist,
                album = track.album,
                artworkUrl = track.coverArtHqUrl ?: track.coverArtUrl,
                metadata = listOfNotNull(track.genre, track.releaseDate).filter(String::isNotBlank).joinToString(" • "),
                label = track.label?.takeIf(String::isNotBlank),
                lyricsPreview = track.lyrics.take(6).takeIf { it.isNotEmpty() }?.joinToString("\n"),
                shazamUrl = track.shazamUrl?.takeIf(String::isNotBlank),
                isrc = track.isrc?.takeIf(String::isNotBlank),
                searchQuery = track.searchQuery,
            )
        }

    val onNavigateBack =
        remember(navController) {
            {
                navController.navigateUp()
                Unit
            }
        }
    val onListenAgain =
        remember(navController) {
            {
                navController.openMusicRecognition()
            }
        }
    val onSearch =
        remember(navController, uiModel.searchQuery) {
            {
                navController.navigate(onlineSearchResultRoute(uiModel.searchQuery))
            }
        }
    val onOpenUri =
        remember(context) {
            { uri: String ->
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                }
            }
        }

    val backdropPalette =
        rememberMediaDetailPalette(
            artworkUrl = uiModel.artworkUrl,
            fallback = VibraTheme.colors.back,
            tintStrength = 0.46f,
        )
    val baseBack = backdropPalette.baseColor
    val blurredArtwork =
        rememberPreBakedBlurredArtwork(
            url = uiModel.artworkUrl,
            radius = 22,
            sizePx = 144,
        )

    val listState = rememberLazyListState()
    val headerState =
        rememberVibraCollapsibleHeaderState(
            listState = listState,
            morphDistance = 72.dp,
            enabled = true,
        )
    val hazeState = rememberScreenHazeSource()
    val topBlur =
        rememberVibraSharedBlurLayer(
            "RecognitionDetailsTop",
            region = VibraBlurRegion.TopStrip(200.dp),
            minCaptureIntervalMs = 32L,
        )
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    CompositionLocalProvider(
        LocalVibraHazeState provides hazeState,
        LocalVibraContentSurfaceTint provides backdropPalette.primaryGlow,
    ) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(baseBack)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val useWideLayout = maxWidth >= 600.dp

            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(topBlur)
                        .hazeSource(hazeState, zIndex = 1f),
            ) {
                if (blurredArtwork != null) {
                    Image(
                        bitmap = blurredArtwork,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(420.dp)
                                .graphicsLayer { alpha = 0.50f },
                    )
                    val gradient =
                        remember(baseBack) {
                            Brush.verticalGradient(
                                0.0f to baseBack.copy(alpha = 0.25f),
                                0.65f to baseBack.copy(alpha = 0.80f),
                                1.0f to baseBack,
                            )
                        }
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(420.dp)
                                .background(gradient),
                    )
                }

                LazyColumn(
                    state = listState,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .nestedScroll(headerState.nestedScrollConnection),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    contentPadding =
                        PaddingValues(
                            start = VibraDimens.Gutter,
                            end = VibraDimens.Gutter,
                            top = statusTop + 76.dp,
                            bottom = navBottom + 32.dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item(key = "recognition_result") {
                        VibraRecognitionResultContent(
                            track = uiModel,
                            useWideLayout = useWideLayout,
                            onListenAgain = onListenAgain,
                            onSearch = onSearch,
                            onOpenUri = onOpenUri,
                            modifier = Modifier.widthIn(max = if (useWideLayout) 840.dp else 560.dp),
                        )
                    }
                    item(key = "recognition_footer_spacer") {
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            CompositionLocalProvider(LocalVibraSharedBlur provides topBlur) {
                VibraFloatingTopBar(
                    onBack = onNavigateBack,
                    title = uiModel.title.ifBlank { stringResource(R.string.music_recognition) },
                    artworkUrl = uiModel.artworkUrl,
                    scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(2f),
                )
            }
        }
    }
}
