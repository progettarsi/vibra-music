/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import app.vibra.ui.components.VibraSkeletonBox
import app.vibra.ui.components.rememberSkeletonAlphaState
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.mood.MoodOrganicShape
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraEmotionalShapes
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.pages.MoodAndGenres
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.viewmodels.MoodAndGenresViewModel

@Composable
fun VibraMoodAndGenresScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    viewModel: MoodAndGenresViewModel = hiltViewModel(),
) {
    val moodAndGenres by viewModel.moodAndGenres.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val scrollToTop =
        backStackEntry
            ?.savedStateHandle
            ?.getStateFlow("scrollToTop", false)
            ?.collectAsStateWithLifecycle()

    LaunchedEffect(scrollToTop?.value) {
        if (scrollToTop?.value == true) {
            gridState.animateScrollToItem(0)
            backStackEntry?.savedStateHandle?.set("scrollToTop", false)
        }
    }

    VibraBrowseGridScaffold(
        title = stringResource(R.string.mood_and_genres),
        gridState = gridState,
        onBack = navController::navigateUp,
        onBackLongClick = navController::backToMain,
        isLoading = moodAndGenres == null,
        horizontalSpacing = 10.dp,
        verticalSpacing = 10.dp,
        modifier = modifier,
    ) {
        when (val items = moodAndGenres) {
            null -> {
                items(
                    count = 12,
                    key = { index -> "mood_genres_skeleton_$index" },
                    contentType = { "mood_skeleton" },
                ) {
                    MoodGenreCardSkeleton()
                }
            }

            else -> {
                if (items.isEmpty()) {
                    item(
                        key = "mood_genres_empty",
                        contentType = "empty_state",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        VibraBrowseStateCard(
                            title = stringResource(R.string.no_results_found),
                            body = stringResource(R.string.browse_empty_description),
                            iconRes = R.drawable.ic_solar_music_note,
                        )
                    }
                } else {
                    items(
                        items = items,
                        key = { item -> "${item.title}:${item.endpoint.browseId}:${item.endpoint.params}" },
                        contentType = { "mood_genre_card" },
                    ) { item ->
                        MoodGenreGlassCard(
                            item = item,
                            onClick = { navController.navigate(youtubeBrowseRoute(item)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Noir smoked-glass Mood & Genre card matching `VibraSearchLayer.MoodGlassCard` 1:1:
 * Hybrid 1B `RoundedCornerShape`, pure-GPU `MoodOrganicShape` anchored at bottom-left,
 * zero network calls during scroll.
 */
@Composable
private fun MoodGenreGlassCard(
    item: MoodAndGenres.Item,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val radii = LocalVibraRadii.current
    val screenTint = LocalVibraContentSurfaceTint.current
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val polygon = remember(item.title) { VibraEmotionalShapes.moodPolygon(item.title) }
    val tone =
        remember(item.title, item.stripeColor) {
            VibraEmotionalShapes.moodTone(item.title)
                ?: item.stripeColor.takeIf { it != 0L }?.let { VibraEmotionalShapes.moodTone(Color(it)) }
        }
    val baseColor = tone?.middle ?: NeutralMoodBase
    val highlightColor = tone?.bright ?: NeutralMoodHighlight

    val shape = radii.glassCardShape
    val fill =
        resolveContentGlassColor(
            if (pressed) colors.contentGlassTapped else colors.contentGlassFallback,
            screenTint,
        )
    val stroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)

    Box(
        modifier =
            modifier
                .height(90.dp)
                .vibraPressScale(pressed = pressed, scale = VibraPressScale.Card)
                .clip(shape)
                .background(fill, shape)
                .then(
                    if (stroke.alpha > 0f) {
                        Modifier.border(1.dp, stroke, shape)
                    } else {
                        Modifier
                    },
                ).clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                ),
    ) {
        MoodOrganicShape(
            polygon = polygon,
            baseColor = baseColor,
            highlightColor = highlightColor,
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = (-42).dp, y = 34.dp)
                    .wrapContentSize(align = Alignment.BottomStart, unbounded = true)
                    .size(124.dp),
        )

        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(start = 78.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = item.title,
                style =
                    MaterialTheme.typography.titleMedium.copy(
                        fontSize = 16.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.2).sp,
                    ),
                color = VibraNoir.Accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun MoodGenreCardSkeleton(modifier: Modifier = Modifier) {
    val alphaState = rememberSkeletonAlphaState()
    VibraSkeletonBox(
        alphaProvider = { alphaState.value * 0.44f },
        shape = LocalVibraRadii.current.glassCardShape,
        modifier = modifier.fillMaxWidth().height(90.dp),
    )
}

private val NeutralMoodBase = Color(0xFF4A4A56)
private val NeutralMoodHighlight = Color(0xFF8C8C9A)
