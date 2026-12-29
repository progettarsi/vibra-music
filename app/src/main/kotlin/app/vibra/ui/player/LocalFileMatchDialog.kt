/*
 * Vibra (2026) — per-track local audio file override picker dialog.
 * Allows selecting any scanned local file (with quality badges) or forcing YouTube streaming.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.playback.ActiveLocalPlaybackMatch
import app.vibra.playback.LocalAudioQualityRank
import app.vibra.playback.LocalLibraryPlaybackMatcher
import app.vibra.playback.LocalPlaybackMatchTracker
import app.vibra.playback.LocalPlaybackOverride
import app.vibra.playback.LocalPlaybackOverrideStore
import app.vibra.ui.components.LocalVibraToastHost
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraDialog
import app.vibra.ui.components.VibraDialogHeader
import app.vibra.ui.components.VibraDialogPillButton
import app.vibra.ui.components.VibraDialogSection
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.VibraFieldShape
import app.vibra.ui.components.vibraOutlinedTextFieldColors
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.interactiveSurface
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.Song

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LocalPlaybackOverrideEntryPoint {
    fun localPlaybackOverrideStore(): LocalPlaybackOverrideStore
    fun localPlaybackMatchTracker(): LocalPlaybackMatchTracker
}

internal fun localPlaybackOverrideEntryPoint(context: Context): LocalPlaybackOverrideEntryPoint =
    EntryPointAccessors.fromApplication(
        context.applicationContext,
        LocalPlaybackOverrideEntryPoint::class.java,
    )

@Composable
internal fun rememberLocalMatchStatusSummary(mediaId: String): String {
    val context = LocalContext.current
    val resources = LocalResources.current
    val database = LocalDatabase.current
    val entryPoint = remember(context) { localPlaybackOverrideEntryPoint(context) }
    val overrideStore = remember(entryPoint) { entryPoint.localPlaybackOverrideStore() }
    val matchTracker = remember(entryPoint) { entryPoint.localPlaybackMatchTracker() }
    LaunchedEffect(overrideStore) {
        withContext(Dispatchers.IO) { overrideStore.ensureLoaded() }
    }
    val overrides by overrideStore.overrides.collectAsStateWithLifecycle()
    val activeMatches by matchTracker.activeMatches.collectAsStateWithLifecycle()
    val currentOverride = overrides[mediaId]
    val activeMatch = activeMatches[mediaId]
    val manualSongId = (currentOverride as? LocalPlaybackOverride.UseLocal)?.localSongId
    val manualSong by
        remember(database, manualSongId) {
            if (manualSongId != null) database.song(manualSongId) else kotlinx.coroutines.flow.flowOf(null)
        }.collectAsStateWithLifecycle(initialValue = null)

    return formatLocalMatchStatus(
        override = currentOverride,
        manualSongTitle = manualSong?.title,
        activeMatch = activeMatch,
        resources = resources,
    )
}

private fun formatLocalMatchStatus(
    override: LocalPlaybackOverride?,
    manualSongTitle: String?,
    activeMatch: ActiveLocalPlaybackMatch?,
    resources: android.content.res.Resources,
): String =
    when (override) {
        is LocalPlaybackOverride.UseLocal ->
            resources.getString(
                R.string.vibra_local_match_status_manual,
                manualSongTitle ?: activeMatch?.localTitle ?: override.localSongId,
            )
        LocalPlaybackOverride.ForceRemote ->
            resources.getString(R.string.vibra_local_match_status_forced_remote)
        null ->
            if (activeMatch != null) {
                resources.getString(R.string.vibra_local_match_status_auto, activeMatch.localTitle)
            } else {
                resources.getString(R.string.vibra_local_match_status_default)
            }
    }

// Hybrid 1B: RoundedCornerShape only inside LazyColumn scrolling items.
private val PickerRowShape = RoundedCornerShape(12.dp)
private val PickerThumbShape = RoundedCornerShape(8.dp)

@Composable
fun LocalFileMatchDialog(
    mediaId: String,
    trackTitle: String,
    trackArtists: List<String>,
    thumbnailUrl: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val database = LocalDatabase.current
    val playerConnection = LocalPlayerConnection.current
    val toastHost = LocalVibraToastHost.current
    val haptics = rememberVibraHaptics()
    val scope = rememberCoroutineScope()
    val colors = VibraTheme.colors

    val entryPoint = remember(context) { localPlaybackOverrideEntryPoint(context) }
    val overrideStore = remember(entryPoint) { entryPoint.localPlaybackOverrideStore() }
    val matchTracker = remember(entryPoint) { entryPoint.localPlaybackMatchTracker() }
    LaunchedEffect(overrideStore) {
        withContext(Dispatchers.IO) { overrideStore.ensureLoaded() }
    }

    val overrides by overrideStore.overrides.collectAsStateWithLifecycle()
    val activeMatches by matchTracker.activeMatches.collectAsStateWithLifecycle()
    val localSongs by
        remember(database) { database.localSongs() }
            .collectAsStateWithLifecycle(initialValue = emptyList())

    val currentOverride = overrides[mediaId]
    val activeMatch = activeMatches[mediaId]
    val manualSongId = (currentOverride as? LocalPlaybackOverride.UseLocal)?.localSongId
    val manualSongTitle =
        remember(manualSongId, localSongs) {
            manualSongId?.let { id -> localSongs.firstOrNull { it.id == id }?.title }
        }
    val statusText =
        formatLocalMatchStatus(
            override = currentOverride,
            manualSongTitle = manualSongTitle,
            activeMatch = activeMatch,
            resources = resources,
        )

    var query by remember(mediaId) { mutableStateOf("") }
    var rankedCandidates by remember(mediaId) { mutableStateOf<List<Pair<Song, LocalAudioQualityRank>>>(emptyList()) }
    var isSaving by remember(mediaId) { mutableStateOf(false) }

    LaunchedEffect(query, localSongs, trackTitle, trackArtists) {
        rankedCandidates =
            withContext(Dispatchers.Default) {
                LocalLibraryPlaybackMatcher.rankLocalCandidatesForPicker(
                    query = query,
                    targetTitle = trackTitle,
                    targetArtists = trackArtists,
                    localSongs = localSongs,
                )
            }
    }

    fun applyOverride(action: suspend () -> Unit) {
        if (isSaving) return
        isSaving = true
        scope.launch {
            runCatching {
                action()
                playerConnection?.reprepareTrackIfCurrent(mediaId)
            }
            haptics.confirm()
            toastHost?.show(
                text = resources.getString(R.string.vibra_local_match_saved_toast),
                iconRes = VibraIcons.CheckCircle,
            )
            isSaving = false
            onDismiss()
        }
    }

    BackHandler(enabled = !isSaving, onBack = onDismiss)
    VibraDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        modifier = modifier,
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
                title = stringResource(R.string.vibra_local_match_title),
                subtitle = stringResource(R.string.vibra_local_match_desc),
                iconRes = VibraIcons.Folder,
            )

            VibraDialogSection(contentPadding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        VibraArtwork(
                            url = thumbnailUrl,
                            contentDescription = null,
                            shape = PickerThumbShape,
                            modifier = Modifier.size(44.dp),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = trackTitle,
                                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = colors.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        VibraDialogPillButton(
                            onClick = { applyOverride { overrideStore.clearOverride(mediaId) } },
                            enabled = !isSaving,
                            primary = currentOverride == null,
                            height = 40.dp,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = stringResource(R.string.vibra_local_match_auto),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        VibraDialogPillButton(
                            onClick = { applyOverride { overrideStore.setForceRemote(mediaId) } },
                            enabled = !isSaving,
                            primary = currentOverride is LocalPlaybackOverride.ForceRemote,
                            height = 40.dp,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = stringResource(R.string.vibra_local_match_force_remote),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            VibraDialogSection(
                modifier = Modifier.weight(1f, fill = false),
                contentPadding = PaddingValues(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(R.string.vibra_local_match_search_hint)) },
                        singleLine = true,
                        enabled = !isSaving,
                        shape = VibraFieldShape,
                        colors = vibraOutlinedTextFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (rankedCandidates.isEmpty()) {
                        Text(
                            text = stringResource(R.string.vibra_local_match_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.muted,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(
                                items = rankedCandidates,
                                key = { (song, _) -> song.id },
                            ) { (candidate, rank) ->
                                val isSelected = manualSongId == candidate.id
                                LocalCandidateRow(
                                    song = candidate,
                                    rank = rank,
                                    selected = isSelected,
                                    enabled = !isSaving,
                                    onClick = {
                                        applyOverride {
                                            overrideStore.setManualLocal(mediaId, candidate.id)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            VibraDialogPillButton(
                onClick = onDismiss,
                enabled = !isSaving,
                primary = false,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    }
}

@Composable
private fun LocalCandidateRow(
    song: Song,
    rank: LocalAudioQualityRank,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = VibraTheme.colors
    val artistLine =
        song.artists
            .joinToString(" · ") { it.name }
            .ifBlank { song.song.albumName.orEmpty() }
            .ifBlank { "—" }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .interactiveSurface(
                    shape = PickerRowShape,
                    containerColor = if (selected) colors.controlSurface else colors.nestedSurface,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .then(
                    if (selected) {
                        Modifier.border(1.dp, colors.accent.copy(alpha = 0.45f), PickerRowShape)
                    } else if (colors.cardHairlineStroke.alpha > 0f) {
                        Modifier.border(1.dp, colors.cardHairlineStroke, PickerRowShape)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        VibraArtwork(
            url = song.thumbnailUrl,
            contentDescription = null,
            shape = PickerThumbShape,
            modifier = Modifier.size(38.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = artistLine,
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier =
                Modifier
                    .clip(CircleShape)
                    .background(if (rank.isLossless) colors.badgeFill else colors.controlSurface)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text = rank.badgeLabel,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.accent,
                maxLines = 1,
            )
        }
        if (selected) {
            Icon(
                painter = painterResource(VibraIcons.CheckCircle),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
