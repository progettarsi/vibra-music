/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Vibra: Noir Moderno "Recommended" section below the playlist tracklist card (matches
 * the scrolled Playlist reference 1:1 with grouped frosted glass card & 1-tap add).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.screens.playlist

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraGlyphButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.VibraDetailTrackRowContent
import app.vibra.ui.detail.VibraMediaDetailFormat
import app.vibra.ui.detail.VibraTracklistGlassCard
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.ui.component.DefaultDialog
import moe.rukamori.archivetune.viewmodels.LocalPlaylistViewModel

private const val SUGGESTION_CONFIRM_HOLD_MS = 320L
private const val SUGGESTION_EXIT_DURATION_MS = 280L

internal enum class SuggestionAddPhase {
    Pending,
    Confirmed,
    Exiting,
}

internal data class RetainedSuggestionAdd(
    val song: SongItem,
    val anchorIndex: Int,
    val phase: SuggestionAddPhase,
)

internal fun mergeDisplayedSuggestions(
    liveSongs: List<SongItem>,
    retained: Map<String, RetainedSuggestionAdd>,
): List<SongItem> {
    if (retained.isEmpty()) return liveSongs
    val liveIds = liveSongs.mapTo(HashSet(liveSongs.size)) { it.id }
    val missing =
        retained.values
            .filter { it.song.id !in liveIds }
            .sortedBy { it.anchorIndex }
    if (missing.isEmpty()) return liveSongs
    val merged = ArrayList<SongItem>(liveSongs.size + missing.size)
    merged.addAll(liveSongs)
    missing.forEach { entry ->
        val targetIndex = entry.anchorIndex.coerceIn(0, merged.size)
        merged.add(targetIndex, entry.song)
    }
    return merged
}

@Composable
fun PlaylistSuggestionsSection(
    modifier: Modifier = Modifier,
    viewModel: LocalPlaylistViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val recommendedTitle = stringResource(R.string.vibra_detail_recommended)
    val database = LocalDatabase.current
    val coroutineScope = rememberCoroutineScope()
    val haptics = rememberVibraHaptics()
    val reducedMotion = rememberReducedMotion()
    val playerConnection = LocalPlayerConnection.current
    val isPlaying by playerConnection?.isPlaying?.collectAsState() ?: remember { mutableStateOf(false) }
    val mediaMetadata by playerConnection?.mediaMetadata?.collectAsState() ?: remember { mutableStateOf(null) }

    val playlistSuggestions by viewModel.playlistSuggestions.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoadingSuggestions.collectAsStateWithLifecycle()

    var showDuplicateDialog by remember { mutableStateOf(false) }
    var songToCheck by remember { mutableStateOf<Pair<SongItem, Int>?>(null) }
    var checkingSongIds by remember { mutableStateOf(emptySet<String>()) }
    var retainedAdds by remember { mutableStateOf<Map<String, RetainedSuggestionAdd>>(emptyMap()) }
    var suggestionsGeneration by remember { mutableIntStateOf(0) }

    val currentSuggestions = playlistSuggestions
    LaunchedEffect(currentSuggestions?.query, currentSuggestions?.currentQueryIndex) {
        suggestionsGeneration++
        retainedAdds = emptyMap()
    }

    fun performAdd(
        song: SongItem,
        anchorIndex: Int,
        allowDuplicates: Boolean,
    ) {
        if (song.id in retainedAdds) return
        val generation = suggestionsGeneration
        retainedAdds = retainedAdds + (song.id to RetainedSuggestionAdd(song, anchorIndex, SuggestionAddPhase.Pending))
        coroutineScope.launch {
            try {
                val browseId = viewModel.playlist.value?.playlist?.browseId
                val success =
                    viewModel.addSongToPlaylist(
                        song = song,
                        browseId = browseId,
                        allowDuplicates = allowDuplicates,
                    )
                val playlistName = viewModel.playlist.value?.playlist?.name
                val message =
                    if (success) {
                        if (playlistName != null) {
                            context.getString(R.string.added_to_playlist, playlistName)
                        } else {
                            context.getString(R.string.add_to_playlist)
                        }
                    } else {
                        context.getString(R.string.error_unknown)
                    }
                if (success) {
                    haptics.confirm()
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    if (!reducedMotion && suggestionsGeneration == generation) {
                        retainedAdds =
                            retainedAdds + (song.id to RetainedSuggestionAdd(song, anchorIndex, SuggestionAddPhase.Confirmed))
                        delay(SUGGESTION_CONFIRM_HOLD_MS)
                        if (suggestionsGeneration == generation) {
                            retainedAdds =
                                retainedAdds + (song.id to RetainedSuggestionAdd(song, anchorIndex, SuggestionAddPhase.Exiting))
                            delay(SUGGESTION_EXIT_DURATION_MS)
                        }
                    }
                } else {
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            } finally {
                retainedAdds = retainedAdds - song.id
            }
        }
    }

    if (currentSuggestions == null && !isLoading) return

    val pendingDuplicate = songToCheck
    if (showDuplicateDialog && pendingDuplicate != null) {
        val (song, anchorIndex) = pendingDuplicate
        DefaultDialog(
            title = { Text(stringResource(R.string.duplicates)) },
            buttons = {
                VibraDialogButton(
                    onClick = {
                        showDuplicateDialog = false
                        songToCheck = null
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                VibraDialogButton(
                    primary = true,
                    onClick = {
                        performAdd(song = song, anchorIndex = anchorIndex, allowDuplicates = true)
                        showDuplicateDialog = false
                        songToCheck = null
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(R.string.add_anyway))
                }
            },
            onDismiss = {
                showDuplicateDialog = false
                songToCheck = null
            },
        ) {
            Text(text = stringResource(R.string.duplicates_description_single))
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            VibraSectionHeader(
                title = stringResource(R.string.vibra_detail_recommended),
                modifier = Modifier.weight(1f),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (currentSuggestions != null && currentSuggestions.totalQueries > 1) {
                    VibraGlyphButton(
                        icon = VibraIcons.Back,
                        contentDescription = stringResource(R.string.widget_previous),
                        onClick = remember(viewModel) { { viewModel.changeSuggestionPage(-1) } },
                        size = 36.dp,
                        iconSize = 18.dp,
                        tint = VibraNoir.Muted,
                        enabled = !isLoading && currentSuggestions.currentQueryIndex > 0,
                    )
                    VibraGlyphButton(
                        icon = VibraIcons.ChevronRight,
                        contentDescription = stringResource(R.string.next),
                        onClick = remember(viewModel) { { viewModel.changeSuggestionPage(1) } },
                        size = 36.dp,
                        iconSize = 18.dp,
                        tint = VibraNoir.Muted,
                        enabled = !isLoading && currentSuggestions.currentQueryIndex < currentSuggestions.totalQueries - 1,
                    )
                }
                if (isLoading) {
                    Box(modifier = Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                        VibraLoadingIndicator(modifier = Modifier.size(18.dp), color = VibraNoir.Accent)
                    }
                } else {
                    VibraGlyphButton(
                        icon = VibraIcons.Restart,
                        contentDescription = stringResource(R.string.refresh_suggestions),
                        onClick = { viewModel.resetAndLoadPlaylistSuggestions() },
                        size = 36.dp,
                        iconSize = 17.dp,
                        tint = VibraNoir.Muted,
                    )
                }
            }
        }

        currentSuggestions?.let { suggestions ->
            val songItems = remember(suggestions.items) { suggestions.items.filterIsInstance<SongItem>() }
            val displayedSongs =
                remember(songItems, retainedAdds) {
                    mergeDisplayedSuggestions(songItems, retainedAdds)
                }
            if (displayedSongs.isNotEmpty()) {
                VibraTracklistGlassCard {
                    displayedSongs.forEachIndexed { displayIndex, songItem ->
                        key(songItem.id) {
                            val addPhase = retainedAdds[songItem.id]?.phase
                            val isConfirmedOrExiting =
                                addPhase == SuggestionAddPhase.Confirmed || addPhase == SuggestionAddPhase.Exiting
                            val isBusy = songItem.id in checkingSongIds || addPhase != null
                            val durationText = VibraMediaDetailFormat.formatTrackDuration(songItem.duration)

                            val highlightAlphaState =
                                animateFloatAsState(
                                    targetValue = if (addPhase == SuggestionAddPhase.Confirmed) 0.14f else 0f,
                                    animationSpec = VibraMotion.fadeFast(),
                                    label = "suggestionRowHighlight",
                                )

                            AnimatedVisibility(
                                visible = addPhase != SuggestionAddPhase.Exiting,
                                enter = EnterTransition.None,
                                exit =
                                    fadeOut(animationSpec = VibraMotion.fadeFast()) +
                                        slideOutVertically(
                                            animationSpec = VibraMotion.fadeDefault(),
                                            targetOffsetY = { -(it / 3) },
                                        ) +
                                        shrinkVertically(
                                            animationSpec = VibraMotion.expand(),
                                            shrinkTowards = Alignment.Top,
                                        ),
                                label = "suggestionRowExit",
                            ) {
                                VibraDetailTrackRowContent(
                                    modifier =
                                        Modifier.drawBehind {
                                            val alpha = highlightAlphaState.value
                                            if (alpha > 0.001f) {
                                                val radius = 14.dp.toPx()
                                                drawRoundRect(
                                                    color = VibraNoir.Accent.copy(alpha = alpha),
                                                    cornerRadius = CornerRadius(radius, radius),
                                                )
                                            }
                                        },
                                    title = songItem.title,
                                    subtitle = songItem.artists.joinToString { it.name },
                                    leading = DetailTrackLeading.Thumbnail(songItem.thumbnail),
                                    songId = songItem.id,
                                    durationText = durationText,
                                    isExplicit = songItem.explicit,
                                    isActive = songItem.id == mediaMetadata?.id,
                                    isPlaying = isPlaying,
                                    trailingContent = {
                                        if (!durationText.isNullOrBlank()) {
                                            Text(
                                                text = durationText,
                                                style =
                                                    MaterialTheme.typography.bodySmall.copy(
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        fontFeatureSettings = "tnum",
                                                    ),
                                                color = VibraNoir.Secondary,
                                                maxLines = 1,
                                            )
                                        }
                                        SuggestionAddActionButton(
                                            confirmed = isConfirmedOrExiting,
                                            enabled = !isBusy,
                                            onClick = {
                                                if (isBusy) return@SuggestionAddActionButton
                                                checkingSongIds = checkingSongIds + songItem.id
                                                coroutineScope.launch {
                                                    var shouldAdd = false
                                                    try {
                                                        val isDuplicate =
                                                            withContext(Dispatchers.IO) {
                                                                database
                                                                    .playlistDuplicates(viewModel.playlistId, listOf(songItem.id))
                                                                    .isNotEmpty()
                                                            }
                                                        if (isDuplicate) {
                                                            songToCheck = songItem to displayIndex
                                                            showDuplicateDialog = true
                                                        } else {
                                                            shouldAdd = true
                                                        }
                                                    } finally {
                                                        checkingSongIds = checkingSongIds - songItem.id
                                                    }
                                                    if (shouldAdd) {
                                                        performAdd(
                                                            song = songItem,
                                                            anchorIndex = displayIndex,
                                                            allowDuplicates = false,
                                                        )
                                                    }
                                                }
                                            },
                                        )
                                    },
                                    onClick = {
                                        if (isConfirmedOrExiting || playerConnection == null) {
                                            return@VibraDetailTrackRowContent
                                        }
                                        if (songItem.id == mediaMetadata?.id) {
                                            playerConnection.player.togglePlayPause()
                                        } else {
                                            val startIndex = songItems.indexOfFirst { it.id == songItem.id }.coerceAtLeast(0)
                                            playerConnection.playQueue(
                                                ListQueue(
                                                    title = recommendedTitle,
                                                    items = songItems.lazyMediaItems { metadataOf(it) },
                                                    startIndex = startIndex,
                                                ),
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun SuggestionAddActionButton(
    confirmed: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val reducedMotion = rememberReducedMotion()
    val haloScaleState =
        animateFloatAsState(
            targetValue = if (confirmed) 1.35f else 0.7f,
            animationSpec = VibraMotion.expand(),
            label = "suggestionHaloScale",
        )
    val haloAlphaState =
        animateFloatAsState(
            targetValue = if (confirmed) 0f else 0.24f,
            animationSpec = VibraMotion.fadeDefault(),
            label = "suggestionHaloAlpha",
        )
    val addContentDescription = stringResource(R.string.add_to_playlist)

    Box(
        modifier = Modifier.size(34.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (confirmed) {
            Box(
                modifier =
                    Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            val scale = haloScaleState.value
                            scaleX = scale
                            scaleY = scale
                            alpha = haloAlphaState.value
                        }
                        .drawBehind {
                            drawCircle(color = VibraNoir.Accent)
                        },
            )
        }
        AnimatedContent(
            targetState = confirmed,
            transitionSpec = {
                if (targetState) {
                    (
                        scaleIn(
                            initialScale = 0.55f,
                            animationSpec = VibraMotion.landSpec(reducedMotion),
                        ) + fadeIn(animationSpec = VibraMotion.fadeFastSpec(reducedMotion))
                    ) togetherWith (
                        scaleOut(
                            targetScale = 0.65f,
                            animationSpec = VibraMotion.fadeFastSpec(reducedMotion),
                        ) + fadeOut(animationSpec = VibraMotion.fadeFastSpec(reducedMotion))
                    )
                } else {
                    fadeIn(animationSpec = VibraMotion.fadeFastSpec(reducedMotion)) togetherWith
                        fadeOut(animationSpec = VibraMotion.fadeFastSpec(reducedMotion))
                }
            },
            contentAlignment = Alignment.Center,
            label = "suggestionAddIconMorph",
        ) { isConfirmed ->
            if (isConfirmed) {
                Box(
                    modifier = Modifier.size(34.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.CheckCircle),
                        contentDescription = addContentDescription,
                        tint = VibraNoir.Accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else {
                VibraGlyphButton(
                    icon = VibraIcons.AddCircle,
                    contentDescription = addContentDescription,
                    size = 34.dp,
                    iconSize = 20.dp,
                    tint = VibraNoir.Accent,
                    enabled = enabled,
                    onClick = onClick,
                )
            }
        }
    }
}
