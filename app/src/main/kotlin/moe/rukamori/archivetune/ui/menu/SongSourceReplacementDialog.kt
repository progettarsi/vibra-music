/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3Api::class)

package moe.rukamori.archivetune.ui.menu

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraDialog
import app.vibra.ui.components.VibraDialogHeader
import app.vibra.ui.components.VibraDialogPillButton
import app.vibra.ui.components.VibraDialogSection
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.VibraFieldShape
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.vibraOutlinedTextFieldColors
import app.vibra.ui.theme.VibraNoir
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.playlistimport.ImportReplacementSearcher
import moe.rukamori.archivetune.playlistimport.buildImportSongQuery

@Composable
fun SongSourceReplacementDialog(
    currentSong: Song,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Song) -> Unit,
) {
    val replacementSearcher = remember { ImportReplacementSearcher() }
    val database = LocalDatabase.current
    val localLibrary by
        database
            .importSongCandidates()
            .collectAsStateWithLifecycle(initialValue = emptyList())
    val coroutineScope = rememberCoroutineScope()
    val noResultsMessage = stringResource(R.string.import_no_search_results)

    var query by remember(currentSong.id) { mutableStateOf(buildImportSongQuery(currentSong)) }
    var candidates by remember(currentSong.id) { mutableStateOf(emptyList<Song>()) }
    var candidateSource by remember(currentSong.id) { mutableStateOf<ReplacementSource?>(null) }
    var searchingSource by remember(currentSong.id) { mutableStateOf<ReplacementSource?>(null) }
    var selectedSong by remember(currentSong.id) { mutableStateOf<Song?>(null) }
    var searchMessage by remember(currentSong.id) { mutableStateOf<String?>(null) }

    fun searchLocal() {
        val requestedQuery = query
        searchingSource = ReplacementSource.LOCAL
        candidateSource = ReplacementSource.LOCAL
        candidates = emptyList()
        selectedSong = null
        searchMessage = null
        coroutineScope.launch {
            val matches =
                withContext(Dispatchers.Default) {
                    replacementSearcher.searchLocal(
                        query = requestedQuery,
                        localLibrary = localLibrary.filter { candidate -> candidate.song.isLocal },
                    )
                }
            if (query == requestedQuery) {
                candidates = matches
                searchMessage = noResultsMessage.takeIf { matches.isEmpty() }
                searchingSource = null
            }
        }
    }

    fun searchYouTube() {
        val requestedQuery = query
        searchingSource = ReplacementSource.YOUTUBE
        candidateSource = ReplacementSource.YOUTUBE
        candidates = emptyList()
        selectedSong = null
        searchMessage = null
        coroutineScope.launch {
            val matches = replacementSearcher.searchYouTube(requestedQuery)
            if (query == requestedQuery) {
                candidates = matches
                searchMessage = noResultsMessage.takeIf { matches.isEmpty() }
                searchingSource = null
            }
        }
    }

    BackHandler(enabled = !isSaving, onBack = onDismiss)
    VibraDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        groupContent = false,
        contentPadding = PaddingValues(0.dp),
        openExpanded = true,
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnBackPress = !isSaving,
                dismissOnClickOutside = !isSaving,
            ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
        ) {
            VibraDialogHeader(
                title = stringResource(R.string.change_song_source),
                subtitle = stringResource(R.string.change_song_source_desc),
                iconRes = R.drawable.ic_solar_transfer_horizontal,
            )

            // Current source comparison card
            VibraDialogSection(contentPadding = PaddingValues(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val coverShape = app.vibra.ui.theme.VibraShapes.Small
                    VibraArtwork(
                        url = currentSong.song.thumbnailUrl,
                        contentDescription = null,
                        shape = coverShape,
                        modifier =
                            Modifier
                                .size(44.dp)
                                .border(1.dp, VibraNoir.SurfaceStroke, coverShape),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = currentSong.title,
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = VibraNoir.Accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = currentSong.artistText,
                            style = MaterialTheme.typography.bodySmall,
                            color = VibraNoir.Secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Search query & quick source actions
            VibraDialogSection(contentPadding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            candidates = emptyList()
                            selectedSong = null
                            searchMessage = null
                        },
                        label = { Text(stringResource(R.string.import_search_query)) },
                        singleLine = true,
                        enabled = searchingSource == null && !isSaving,
                        shape = VibraFieldShape,
                        colors = vibraOutlinedTextFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        VibraDialogPillButton(
                            onClick = ::searchLocal,
                            enabled = query.isNotBlank() && searchingSource == null && !isSaving,
                            primary = false,
                            height = 44.dp,
                            modifier = Modifier.weight(1f),
                        ) {
                            SearchButtonContent(
                                loading = searchingSource == ReplacementSource.LOCAL,
                                text = stringResource(R.string.import_search_local),
                            )
                        }
                        VibraDialogPillButton(
                            onClick = ::searchYouTube,
                            enabled = query.isNotBlank() && searchingSource == null && !isSaving,
                            primary = true,
                            height = 44.dp,
                            modifier = Modifier.weight(1f),
                        ) {
                            SearchButtonContent(
                                loading = searchingSource == ReplacementSource.YOUTUBE,
                                text = stringResource(R.string.import_search_youtube),
                            )
                        }
                    }
                }
            }

            if (searchMessage != null || candidates.isNotEmpty()) {
                VibraDialogSection(
                    modifier = Modifier.weight(1f, fill = false),
                    contentPadding = PaddingValues(vertical = 6.dp),
                ) {
                    searchMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = VibraNoir.Secondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                    if (candidates.isNotEmpty()) {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            items(
                                items = candidates,
                                key = { candidate -> candidate.id },
                            ) { candidate ->
                                ImportCandidateItem(
                                    song = candidate,
                                    showArtwork = candidateSource == ReplacementSource.YOUTUBE,
                                    selected = selectedSong?.id == candidate.id,
                                    onClick = {
                                        if (!isSaving) selectedSong = candidate
                                    },
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VibraDialogPillButton(
                    onClick = onDismiss,
                    enabled = !isSaving,
                    primary = false,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
                VibraDialogPillButton(
                    onClick = { selectedSong?.let(onConfirm) },
                    enabled =
                        selectedSong != null &&
                            selectedSong?.id != currentSong.id &&
                            !isSaving,
                    primary = true,
                    modifier = Modifier.weight(1.3f),
                ) {
                    if (isSaving) {
                        VibraLoadingIndicator(
                            modifier = Modifier.size(18.dp),
                            color = LocalContentColor.current,
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(stringResource(R.string.replace_song), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private enum class ReplacementSource {
    LOCAL,
    YOUTUBE,
}

private val Song.artistText: String
    get() = artists.joinToString(" · ") { it.name }.ifBlank { "—" }
