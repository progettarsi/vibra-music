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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import kotlinx.coroutines.Dispatchers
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

@Composable
fun PlaylistSuggestionsSection(
    modifier: Modifier = Modifier,
    viewModel: LocalPlaylistViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val recommendedTitle = stringResource(R.string.vibra_detail_recommended)
    val database = LocalDatabase.current
    val coroutineScope = rememberCoroutineScope()
    val playerConnection = LocalPlayerConnection.current
    val isPlaying by playerConnection?.isPlaying?.collectAsState() ?: remember { mutableStateOf(false) }
    val mediaMetadata by playerConnection?.mediaMetadata?.collectAsState() ?: remember { mutableStateOf(null) }

    val playlistSuggestions by viewModel.playlistSuggestions.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoadingSuggestions.collectAsStateWithLifecycle()

    var showDuplicateDialog by remember { mutableStateOf(false) }
    var songToCheck by remember { mutableStateOf<SongItem?>(null) }

    val currentSuggestions = playlistSuggestions
    if (currentSuggestions == null && !isLoading) return

    if (showDuplicateDialog && songToCheck != null) {
        val song = songToCheck!!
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
                        coroutineScope.launch {
                            val browseId = viewModel.playlist.value?.playlist?.browseId
                            viewModel.addSongToPlaylist(song, browseId)
                            val playlistName = viewModel.playlist.value?.playlist?.name
                            val message =
                                if (playlistName != null) {
                                    context.getString(R.string.added_to_playlist, playlistName)
                                } else {
                                    context.getString(R.string.add_to_playlist)
                                }
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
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
            if (songItems.isNotEmpty()) {
                VibraTracklistGlassCard {
                    songItems.forEachIndexed { index, songItem ->
                        val durationText = VibraMediaDetailFormat.formatTrackDuration(songItem.duration)
                        VibraDetailTrackRowContent(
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
                                VibraGlyphButton(
                                    icon = VibraIcons.AddCircle,
                                    contentDescription = stringResource(R.string.add_to_playlist),
                                    size = 34.dp,
                                    iconSize = 20.dp,
                                    tint = VibraNoir.Accent,
                                    onClick = {
                                        songToCheck = songItem
                                        coroutineScope.launch {
                                            val isDuplicate =
                                                withContext(Dispatchers.IO) {
                                                    database
                                                        .playlistDuplicates(viewModel.playlistId, listOf(songItem.id))
                                                        .isNotEmpty()
                                                }
                                            if (isDuplicate) {
                                                showDuplicateDialog = true
                                            } else {
                                                val browseId = viewModel.playlist.value?.playlist?.browseId
                                                val success = viewModel.addSongToPlaylist(song = songItem, browseId = browseId)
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
                                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                )
                            },
                            onClick = {
                                if (playerConnection == null) return@VibraDetailTrackRowContent
                                if (songItem.id == mediaMetadata?.id) {
                                    playerConnection.player.togglePlayPause()
                                } else {
                                    playerConnection.playQueue(
                                        ListQueue(
                                            title = recommendedTitle,
                                            items = songItems.lazyMediaItems { metadataOf(it) },
                                            startIndex = index,
                                        ),
                                    )
                                }
                            },
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}
