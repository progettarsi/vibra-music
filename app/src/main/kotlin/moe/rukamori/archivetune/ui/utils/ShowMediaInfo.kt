/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.utils

import app.vibra.ui.components.VibraLoadingIndicator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.vibra.mediainfo.TrackAudioAnalysis
import app.vibra.mediainfo.TrackDetailsMapper
import app.vibra.mediainfo.TrackEnergyLevel
import app.vibra.mediainfo.TrackPersonalStats
import app.vibra.mediainfo.TrackSourceInfo
import app.vibra.mediainfo.TrackSourceKind
import app.vibra.playback.PlaybackStatsFormatter
import app.vibra.playback.PlaybackStatsSnapshot
import app.vibra.ui.components.MenuCard
import app.vibra.ui.components.MenuTokens
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraDialogTokens
import app.vibra.ui.components.vibraDialogNaturalMaxHeight
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.interactiveSurface
import app.vibra.ui.player.LocalFileMatchDialog
import app.vibra.ui.player.rememberLocalMatchStatusSummary
import app.vibra.ui.theme.VibraDisplay
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.mediainfo.MediaInfoDetail
import moe.rukamori.archivetune.mediainfo.MediaInfoEvent
import moe.rukamori.archivetune.mediainfo.MediaInfoMetric
import moe.rukamori.archivetune.mediainfo.MediaInfoState
import moe.rukamori.archivetune.mediainfo.MediaInfoStatistics
import moe.rukamori.archivetune.mediainfo.MediaInfoUiModel
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.utils.isLocalMediaId
import moe.rukamori.archivetune.viewmodels.MediaInfoViewModel
import moe.rukamori.archivetune.viewmodels.mediaInfoOverview

@Composable
fun ShowMediaInfo(videoId: String) {
    val viewModel: MediaInfoViewModel = hiltViewModel()
    val context = LocalContext.current
    val playerConnection = LocalPlayerConnection.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentState = state
    val knownTrack = remember(videoId, playerConnection) {
        playerConnection?.mediaMetadata?.value?.takeIf { it.id == videoId }
    }

    LaunchedEffect(videoId, viewModel) {
        viewModel.open(videoId)
        try {
            awaitCancellation()
        } finally {
            viewModel.release(videoId)
        }
    }
    LaunchedEffect(viewModel, lifecycleOwner, context) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                when (event) {
                    is MediaInfoEvent.Copy -> copyToClipboard(context, event.value)
                }
            }
        }
    }
    key(videoId) {
        MediaInfoContent(
            videoId = videoId,
            state = if (currentState is MediaInfoState.Success && currentState.data.videoId != videoId) {
                MediaInfoState.Loading
            } else {
                currentState
            },
            knownTrack = knownTrack,
            onCopy = remember(viewModel) { viewModel::copy },
        )
    }
}

@Composable
private fun MediaInfoContent(
    videoId: String,
    state: MediaInfoState<MediaInfoUiModel>,
    knownTrack: MediaMetadata?,
    onCopy: (String) -> Unit,
) {
    val model = (state as? MediaInfoState.Success)?.data
    val title = stringResource(R.string.vibra_track_details)
    val haptics = rememberVibraHaptics()
    val copyValue: (String) -> Unit = { value ->
        onCopy(value)
        haptics.press()
    }
    val waiting = state is MediaInfoState.Loading ||
        (model?.metadata is MediaInfoState.Loading && model.statistics is MediaInfoState.Loading)
    val isLocal = model?.isLocal ?: videoId.isLocalMediaId()
    val sourceInfo = model?.extras?.source ?: TrackDetailsMapper.resolveSource(
        isLocal = isLocal,
        hasSpotifyLink = false,
        spotifyTrackId = null,
    )
    var showLocalMatchDialog by rememberSaveable(videoId) { mutableStateOf(false) }
    val resolvedTitle = model?.title?.takeUnless { it == videoId } ?: knownTrack?.title ?: videoId
    val resolvedArtistNames =
        remember(model?.subtitle, knownTrack?.artists) {
            knownTrack?.artists?.map { it.name }?.filter { it.isNotBlank() }
                ?: model?.subtitle?.split(',')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()
        }
    val resolvedArtwork = model?.artwork ?: knownTrack?.thumbnailUrl
    if (showLocalMatchDialog && !isLocal && videoId.isNotBlank()) {
        LocalFileMatchDialog(
            mediaId = videoId,
            trackTitle = resolvedTitle,
            trackArtists = resolvedArtistNames,
            thumbnailUrl = resolvedArtwork,
            onDismiss = { showLocalMatchDialog = false },
        )
    }
    // BottomSheetPage already provides MenuTokens.Gutter on each side.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = vibraDialogNaturalMaxHeight().coerceAtLeast(0.dp))
            .semantics { paneTitle = title }
            .verticalScroll(rememberScrollState())
            .padding(bottom = MenuTokens.Gutter),
        verticalArrangement = Arrangement.spacedBy(MenuTokens.CompactGap),
    ) {
        if (videoId.isNotBlank()) {
            TrackCard(
                title = resolvedTitle,
                artist = model?.subtitle ?: knownTrack?.artists?.joinToString { it.name },
                artwork = resolvedArtwork,
                overview = model?.overview?.takeIf { it.isNotEmpty() }
                    ?: mediaInfoOverview(knownTrack?.album?.title, knownTrack?.duration?.takeIf { it > 0 }),
                source = sourceInfo,
                onCopy = copyValue,
            )
        }
        when {
            waiting -> {
                if (!isLocal) NumbersCard(MediaInfoState.Loading, emptyList(), copyValue, skeleton = true)
                MenuCard { MediaInfoStatus(MediaInfoState.Loading) }
            }
            model == null -> MenuCard { MediaInfoStatus(state) }
            else -> {
                // Vibra: personal listening stats and AutoDJ/Algo audio analysis unified in Details.
                model.extras?.personalStats?.let { personal ->
                    PersonalStatsCard(personal, copyValue)
                }
                model.extras?.analysis?.let { analysis ->
                    AudioAnalysisCard(analysis, copyValue)
                }
                AudioCard(
                    state = model.technicalDetails,
                    source = sourceInfo,
                    videoId = videoId,
                    isLocal = isLocal,
                    onOpenLocalMatch = { showLocalMatchDialog = true },
                    onCopy = copyValue,
                )
                // Vibra: live Stats for nerds card (polls strictly while Details is open for the active track).
                StatsForNerdsCard(videoId = videoId, onCopy = copyValue)
                if (!isLocal) NumbersCard(model.statistics, model.metrics, copyValue)
                if (isLocal) LocalTrackNotice() else DescriptionCard(model.descriptionState)
                Text(
                    stringResource(R.string.vibra_media_info_copy_hint),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    fontSize = 12.sp,
                    color = VibraTheme.colors.secondary,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackCard(
    title: String,
    artist: String?,
    artwork: String?,
    overview: List<MediaInfoDetail>,
    source: TrackSourceInfo,
    onCopy: (String) -> Unit,
) {
    val inset = MenuTokens.CompactHeaderInset
    val colors = VibraTheme.colors
    val sourceLabel = trackSourceLabel(source)
    val sourceIcon = trackSourceIcon(source.kind)
    val sourceIconTint = if (source.kind == TrackSourceKind.SPOTIFY) colors.mixGreen else colors.accent
    MenuCard {
        Column(Modifier.padding(inset), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VibraArtwork(
                    url = artwork,
                    shape = VibraDialogTokens.BadgeShape,
                    modifier = Modifier.size(84.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        title,
                        fontFamily = VibraDisplay,
                        fontSize = 21.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.accent,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!artist.isNullOrBlank()) {
                        Text(
                            artist,
                            fontSize = 14.5.sp,
                            lineHeight = 19.sp,
                            color = colors.muted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                InfoPill(
                    text = sourceLabel,
                    color = colors.badgeFill,
                    textColor = colors.accent,
                    icon = sourceIcon,
                    iconTint = sourceIconTint,
                    strokeColor = colors.cardHairlineStroke,
                    copyLabel = stringResource(R.string.vibra_media_info_source),
                    copyValue = sourceLabel,
                    onCopy = onCopy,
                )
                overview.forEach { detail ->
                    val value = detail.value ?: return@forEach
                    val duration = detail.labelRes == R.string.vibra_menu_duration
                    InfoPill(
                        text = value,
                        color = colors.controlSurface,
                        textColor = colors.accent,
                        icon = if (duration) R.drawable.ic_solar_clock_circle else R.drawable.ic_solar_vinyl,
                        iconTint = colors.muted,
                        copyLabel = stringResource(detail.labelRes),
                        copyValue = value,
                        onCopy = onCopy,
                    )
                }
            }
        }
    }
}

@Composable
private fun trackSourceLabel(source: TrackSourceInfo): String =
    when (source.kind) {
        TrackSourceKind.LOCAL -> stringResource(R.string.vibra_media_info_source_local)
        TrackSourceKind.SPOTIFY -> stringResource(R.string.vibra_media_info_source_spotify)
        TrackSourceKind.YOUTUBE -> when {
            source.isPodcast -> stringResource(R.string.vibra_media_info_source_youtube_podcast)
            source.isMusicVideo -> stringResource(R.string.vibra_media_info_source_youtube_video)
            else -> stringResource(R.string.vibra_media_info_source_youtube)
        }
    }

private fun trackSourceIcon(kind: TrackSourceKind): Int =
    when (kind) {
        TrackSourceKind.LOCAL -> R.drawable.ic_solar_sd_card
        TrackSourceKind.SPOTIFY -> R.drawable.ic_spotify_mark
        TrackSourceKind.YOUTUBE -> R.drawable.ic_solar_music_note
    }

// Vibra: personal listening statistics card inside unified Track Details.
@Composable
private fun PersonalStatsCard(
    stats: TrackPersonalStats,
    onCopy: (String) -> Unit,
) {
    // Vibra: read locale from LocalResources instead of LocalContext.
    val resources = LocalResources.current
    val locale = remember(resources) { resources.configuration.locales[0] }
    val playsText = if (stats.playCount > 0) TrackDetailsMapper.formatPlayCount(stats.playCount, locale) else null
    val durationText = TrackDetailsMapper.formatListeningDuration(stats.totalPlayTimeMs)
    val lastPlayedText = stats.lastPlayedEpochMillis?.let { TrackDetailsMapper.formatLastPlayed(it, locale) }

    val gridItems = buildList {
        playsText?.let { add(R.string.vibra_media_info_plays to it) }
        durationText?.let { add(R.string.vibra_media_info_time_listened to it) }
    }
    if (gridItems.isEmpty() && lastPlayedText == null) return

    InfoCard(
        title = stringResource(R.string.vibra_media_info_listening),
        headerIcon = R.drawable.ic_solar_history,
    ) {
        if (gridItems.isNotEmpty()) {
            InfoGrid(gridItems) { (labelRes, value), modifier ->
                val label = stringResource(labelRes)
                Column(
                    modifier
                        .copyableInfoTile(label, value, onCopy)
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                ) {
                    Text(
                        value,
                        fontFamily = VibraDisplay,
                        fontSize = 23.sp,
                        lineHeight = 27.sp,
                        fontWeight = FontWeight.Bold,
                        color = VibraTheme.colors.accent,
                        style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    InfoLabel(label, 12.5.sp)
                }
            }
        }
        if (lastPlayedText != null) {
            val label = stringResource(R.string.vibra_media_info_last_played)
            Row(
                Modifier
                    .fillMaxWidth()
                    .copyableInfoTile(label, lastPlayedText, onCopy)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_solar_clock_circle),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = VibraTheme.colors.muted,
                )
                Column(Modifier.weight(1f)) {
                    InfoLabel(label, 12.sp)
                    Text(
                        lastPlayedText,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = VibraTheme.colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// Vibra: AutoDJ & personalization engine audio analysis card inside unified Track Details.
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioAnalysisCard(
    analysis: TrackAudioAnalysis,
    onCopy: (String) -> Unit,
) {
    val energyLabel = analysis.energyLevel?.let { level ->
        stringResource(
            when (level) {
                TrackEnergyLevel.LOW -> R.string.vibra_media_info_energy_low
                TrackEnergyLevel.MEDIUM -> R.string.vibra_media_info_energy_medium
                TrackEnergyLevel.HIGH -> R.string.vibra_media_info_energy_high
            },
        )
    }
    val tiles = buildList {
        analysis.bpm?.let { bpm ->
            add(Triple(R.string.vibra_media_info_bpm, "$bpm BPM", "$bpm"))
        }
        analysis.energyPercent?.let { pct ->
            val display = if (energyLabel != null) "$pct% · $energyLabel" else "$pct%"
            add(Triple(R.string.vibra_media_info_energy, display, "$pct%"))
        }
        analysis.keyDisplay?.let { keyText ->
            add(Triple(R.string.vibra_media_info_key, keyText, keyText))
        }
    }
    if (tiles.isEmpty() && analysis.tags.isEmpty()) return

    InfoCard(
        title = stringResource(R.string.vibra_media_info_analysis),
        headerIcon = R.drawable.ic_solar_tuning_2,
    ) {
        if (tiles.isNotEmpty()) {
            InfoGrid(tiles) { (labelRes, displayValue, copyText), modifier ->
                val label = stringResource(labelRes)
                Column(
                    modifier
                        .copyableInfoTile(label, copyText, onCopy)
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                ) {
                    Text(
                        displayValue,
                        fontFamily = VibraDisplay,
                        fontSize = 19.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.Bold,
                        color = VibraTheme.colors.accent,
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    InfoLabel(label, 12.5.sp)
                }
            }
        }
        if (analysis.tags.isNotEmpty()) {
            val tagsLabel = stringResource(R.string.vibra_media_info_tags)
            val colors = VibraTheme.colors
            Column(
                Modifier
                    .fillMaxWidth()
                    .infoTile()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                InfoLabel(tagsLabel, 12.sp)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    analysis.tags.forEach { tag ->
                        InfoPill(
                            text = tag,
                            color = colors.controlSurface,
                            textColor = colors.accent,
                            height = 30.dp,
                            copyLabel = tagsLabel,
                            copyValue = tag,
                            onCopy = onCopy,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    textColor: Color = VibraTheme.colors.accent,
    icon: Int? = null,
    iconTint: Color = VibraTheme.colors.muted,
    strokeColor: Color = Color.Transparent,
    height: Dp = 34.dp,
    copyLabel: String? = null,
    copyValue: String? = null,
    onCopy: ((String) -> Unit)? = null,
) {
    val surfaceMod =
        if (copyValue != null && onCopy != null) {
            Modifier
                .interactiveSurface(
                    shape = CircleShape,
                    containerColor = color,
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.copy),
                ) { onCopy(copyValue) }
                .then(
                    if (copyLabel != null) {
                        Modifier.clearAndSetSemantics { contentDescription = "$copyLabel: $copyValue" }
                    } else {
                        Modifier
                    },
                )
        } else {
            Modifier
                .clip(CircleShape)
                .background(color)
        }
    Row(
        modifier
            .then(surfaceMod)
            .then(if (strokeColor.alpha > 0f) Modifier.border(1.dp, strokeColor, CircleShape) else Modifier)
            .heightIn(min = height)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = iconTint,
            )
        }
        Text(text, color = textColor, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun NumbersCard(
    state: MediaInfoState<MediaInfoStatistics>,
    metrics: List<MediaInfoMetric>,
    onCopy: (String) -> Unit,
    skeleton: Boolean = false,
) {
    InfoCard(title = stringResource(R.string.vibra_media_info_numbers)) {
        when {
            skeleton -> InfoGrid(listOf(0, 1, 2, 3)) { _, modifier ->
                Column(
                    modifier.infoTile().padding(horizontal = 14.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SkeletonLine(64.dp, 26.dp)
                    SkeletonLine(88.dp, 13.dp)
                }
            }
            state is MediaInfoState.Success -> InfoGrid(metrics) { metric, modifier ->
                val label = stringResource(metric.labelRes)
                Column(
                    modifier
                        .copyableInfoTile(label, metric.value, onCopy)
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                ) {
                    Text(
                        metric.displayValue ?: "—",
                        fontFamily = VibraDisplay,
                        fontSize = 23.sp,
                        lineHeight = 27.sp,
                        fontWeight = FontWeight.Bold,
                        color = VibraTheme.colors.accent,
                        style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                    )
                    InfoLabel(label, 12.5.sp)
                }
            }
            else -> MediaInfoStatus(state)
        }
    }
}

@Composable
private fun SkeletonLine(width: Dp, height: Dp) {
    Box(Modifier.size(width, height).background(VibraTheme.colors.controlSurface, CircleShape))
}

@Composable
private fun AudioCard(
    state: MediaInfoState<List<MediaInfoDetail>>,
    source: TrackSourceInfo,
    videoId: String,
    isLocal: Boolean,
    onOpenLocalMatch: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val fields = (state as? MediaInfoState.Success)?.data.orEmpty().mapNotNull { detail ->
        detail.value?.let { detail.labelRes to it }
    }.toMap()
    val itag = fields[R.string.media_info_itag]
    val externalSource = fields[R.string.vibra_modules_audio_source]
    val badgeText = externalSource ?: itag?.let { "itag $it" }
    val badgeLabel = if (externalSource != null) {
        stringResource(R.string.vibra_modules_audio_source)
    } else {
        stringResource(R.string.media_info_itag)
    }
    InfoCard(
        title = stringResource(R.string.vibra_media_info_audio),
        headerIcon = R.drawable.ic_solar_soundwave,
        grouped = state !is MediaInfoState.Success || fields.size > 1 || source.spotifyTrackId != null || !isLocal,
        trailing = badgeText?.let { value ->
            {
                val colors = VibraTheme.colors
                InfoPill(
                    text = value,
                    color = colors.badgeFill,
                    textColor = colors.accent,
                    strokeColor = colors.cardHairlineStroke,
                    height = 24.dp,
                    copyLabel = badgeLabel,
                    copyValue = externalSource ?: itag,
                    onCopy = onCopy,
                )
            }
        },
    ) {
        if (state is MediaInfoState.Success) {
            AudioSummary(fields, onCopy)
            val grid = listOf(R.string.loudness, R.string.file_size, R.string.mime_type)
                .mapNotNull { label -> fields[label]?.let { label to it } }
            InfoGrid(grid) { (labelRes, value), modifier ->
                val label = stringResource(labelRes)
                Column(modifier.copyableInfoTile(label, value, onCopy).padding(12.dp)) {
                    InfoLabel(label, 12.5.sp)
                    Text(value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = VibraTheme.colors.accent)
                }
            }
            if (!isLocal && videoId.isNotBlank()) {
                val matchStatus = rememberLocalMatchStatusSummary(videoId)
                val colors = VibraTheme.colors
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickableInfoTile(onClick = onOpenLocalMatch)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painterResource(VibraIcons.Folder),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = colors.accent,
                    )
                    Column(Modifier.weight(1f)) {
                        InfoLabel(stringResource(R.string.vibra_local_match_title), 12.5.sp)
                        Text(
                            matchStatus,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        painterResource(VibraIcons.ChevronRight),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = colors.muted,
                    )
                }
            }
            source.spotifyTrackId?.let { spotifyId ->
                CopyableIdTile(
                    label = stringResource(R.string.vibra_media_info_spotify_id),
                    value = spotifyId,
                    onCopy = onCopy,
                )
            }
            fields[R.string.media_id]?.let {
                CopyableIdTile(
                    label = stringResource(R.string.media_id),
                    value = it,
                    onCopy = onCopy,
                )
            }
        } else {
            MediaInfoStatus(state)
        }
    }
}

@Composable
private fun StatsForNerdsCard(
    videoId: String,
    onCopy: (String) -> Unit,
) {
    val playerConnection = LocalPlayerConnection.current ?: return
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val activeMediaId by
        remember(playerConnection) {
            playerConnection.mediaMetadata.map { it?.id }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = playerConnection.mediaMetadata.value?.id)

    if (videoId.isBlank() || activeMediaId != videoId) return

    var snapshot by remember(videoId) { mutableStateOf<PlaybackStatsSnapshot?>(null) }
    var canvasDiag by remember(videoId) { mutableStateOf(app.vibra.canvas.CanvasDiagnosticsStore.snapshot(videoId)) }
    LaunchedEffect(videoId, playerConnection, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                snapshot = playerConnection.capturePlaybackStatsSnapshot(videoId)
                canvasDiag = app.vibra.canvas.CanvasDiagnosticsStore.snapshot(videoId)
                delay(1_000L)
            }
        }
    }
    val current = snapshot ?: return
    val offLabel = stringResource(R.string.vibra_stats_for_nerds_off)
    val cachedText =
        if (current.cachedBytes > 0L) {
            Formatter.formatShortFileSize(context, current.cachedBytes)
        } else {
            "0 B"
        }
    val bufferText = PlaybackStatsFormatter.formatBufferAhead(current.bufferAheadMs, current.bufferedPercentage)
    val decoderText = PlaybackStatsFormatter.formatDecoderSummary(current) ?: "—"
    val tempoPitchText = PlaybackStatsFormatter.formatSpeedPitch(current.speed, current.pitch)
    val normText =
        PlaybackStatsFormatter.formatNormalization(
            enabled = current.normalizationEnabled,
            factor = current.normalizationFactor,
            offLabel = offLabel,
        )
    val stateText = if (current.playWhenReady) "${current.playbackStateLabel} · Play" else "${current.playbackStateLabel} · Pause"
    val attemptText = "${current.attemptStageLabel} #${current.attemptCount}"
    val fullReport =
        remember(current, cachedText, offLabel) {
            PlaybackStatsFormatter.formatPlainTextReport(current, cachedText, offLabel)
        }
    val copyAllLabel = stringResource(R.string.vibra_stats_for_nerds_copy_all)

    InfoCard(
        title = stringResource(R.string.vibra_stats_for_nerds_title),
        headerIcon = VibraIcons.Tuning,
        trailing = {
            val colors = VibraTheme.colors
            InfoPill(
                text = copyAllLabel,
                color = colors.badgeFill,
                textColor = colors.accent,
                icon = VibraIcons.Copy,
                iconTint = colors.accent,
                strokeColor = colors.cardHairlineStroke,
                height = 26.dp,
                copyLabel = copyAllLabel,
                copyValue = fullReport,
                onCopy = onCopy,
            )
        },
    ) {
        val metrics =
            listOf(
                R.string.vibra_stats_for_nerds_source to current.sourceLabel,
                R.string.vibra_stats_for_nerds_route to current.deliveryRouteLabel,
                R.string.vibra_stats_for_nerds_buffer to bufferText,
                R.string.vibra_stats_for_nerds_state to stateText,
                R.string.vibra_stats_for_nerds_cache to cachedText,
                R.string.vibra_stats_for_nerds_session to "#${current.audioSessionId}",
                R.string.vibra_stats_for_nerds_tempo_pitch to tempoPitchText,
                R.string.vibra_stats_for_nerds_normalization to normText,
                R.string.vibra_stats_for_nerds_attempt to attemptText,
            )
        Column(
            Modifier
                .fillMaxWidth()
                .copyableInfoTile(stringResource(R.string.vibra_stats_for_nerds_decoder), decoderText, onCopy)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            InfoLabel(stringResource(R.string.vibra_stats_for_nerds_decoder), 12.sp)
            Text(
                decoderText,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = VibraTheme.colors.accent,
            )
        }
        InfoGrid(metrics) { (labelRes, value), modifier ->
            val label = stringResource(labelRes)
            Column(
                modifier
                    .copyableInfoTile(label, value, onCopy)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                InfoLabel(label, 12.sp)
                Text(
                    value,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = VibraTheme.colors.accent,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        current.matchedLocalTitle?.let { localTitle ->
            val modeTag = if (current.matchedLocalManual == true) "Manual" else "Auto"
            CopyableIdTile(
                label = "${stringResource(R.string.vibra_stats_for_nerds_local_match)} ($modeTag)",
                value = localTitle,
                onCopy = onCopy,
            )
        }
        CopyableIdTile(
            label = stringResource(R.string.vibra_stats_for_nerds_cache_key),
            value = current.cacheKey,
            onCopy = onCopy,
        )
        canvasDiag?.let { diag ->
            val canvasMetrics =
                listOf(
                    R.string.vibra_stats_canvas_provider to diag.providerLabel,
                    R.string.vibra_stats_canvas_asset to diag.assetTypeLabel,
                    R.string.vibra_stats_canvas_cache to diag.cacheLabel,
                    R.string.vibra_stats_canvas_latency to "${diag.resolutionTimeMs} ms",
                )
            InfoLabel(stringResource(R.string.vibra_stats_canvas_title), 12.sp)
            InfoGrid(canvasMetrics) { (labelRes, value), modifier ->
                val label = stringResource(labelRes)
                Column(
                    modifier
                        .copyableInfoTile(label, value, onCopy)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    InfoLabel(label, 12.sp)
                    Text(
                        value,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = VibraTheme.colors.accent,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val codecLine =
                if (diag.isMeteredCapped && diag.codecSummary != "—") {
                    "${diag.codecSummary} · Capped"
                } else {
                    diag.codecSummary
                }
            CopyableIdTile(
                label = stringResource(R.string.vibra_stats_canvas_codec),
                value = codecLine,
                onCopy = onCopy,
            )
        }
    }
}

@Composable
private fun AudioSummary(fields: Map<Int, String>, onCopy: (String) -> Unit) {
    val codec = fields[R.string.codecs]
    val bitrate = fields[R.string.bitrate]
    val sampleRate = fields[R.string.sample_rate]
    if (codec == null && bitrate == null && sampleRate == null) return

    Row(
        Modifier.fillMaxWidth().infoTile().padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (codec != null) {
            val label = stringResource(R.string.codecs)
            Column(
                Modifier.weight(1f)
                    .copySurface(VibraDialogTokens.RowShape, label, codec, onCopy)
                    .padding(6.dp),
            ) {
                InfoLabel(label, 12.5.sp)
                Text(
                    codec.uppercase(),
                    fontFamily = VibraDisplay,
                    fontSize = 28.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.Bold,
                    color = VibraTheme.colors.accent,
                )
            }
        }
        Column(
            modifier = if (codec == null) Modifier.fillMaxWidth() else Modifier,
            horizontalAlignment = Alignment.End,
        ) {
            if (bitrate != null) {
                Text(
                    bitrate,
                    modifier = Modifier
                        .copySurface(CircleShape, stringResource(R.string.bitrate), bitrate, onCopy)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    fontFamily = VibraDisplay,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = VibraTheme.colors.accent,
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                )
            }
            if (sampleRate != null) {
                Text(
                    sampleRate,
                    modifier = Modifier
                        .copySurface(CircleShape, stringResource(R.string.sample_rate), sampleRate, onCopy)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    fontSize = 13.5.sp,
                    color = VibraTheme.colors.muted,
                )
            }
        }
    }
}

@Composable
private fun CopyableIdTile(label: String, value: String, onCopy: (String) -> Unit) {
    val colors = VibraTheme.colors
    Row(
        Modifier.fillMaxWidth().copyableInfoTile(label, value, onCopy).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            InfoLabel(label, 12.5.sp)
            Text(value, fontFamily = FontFamily.Monospace, fontSize = 13.5.sp, color = colors.accent)
        }
        Box(
            Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(colors.badgeFill)
                .then(
                    if (colors.cardHairlineStroke.alpha > 0f) {
                        Modifier.border(1.dp, colors.cardHairlineStroke, CircleShape)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_solar_copy),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = colors.accent,
            )
        }
    }
}

@Composable
private fun DescriptionCard(state: MediaInfoState<String>) {
    InfoCard(
        title = stringResource(R.string.description),
        grouped = state !is MediaInfoState.Success,
    ) {
        if (state is MediaInfoState.Success) {
            val description = state.data
            var expanded by rememberSaveable(description) { mutableStateOf(false) }
            var hasMore by remember(description) { mutableStateOf(false) }
            val fade = !expanded && hasMore
            Column(Modifier.fillMaxWidth().infoTile().padding(14.dp)) {
                Box(Modifier.fillMaxWidth().animateContentSize(Liquid.container())) {
                    SelectionContainer {
                        Text(
                            description,
                            modifier = if (fade) Modifier.descriptionFade() else Modifier,
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp,
                            color = VibraTheme.colors.accent,
                            maxLines = if (expanded) Int.MAX_VALUE else 4,
                            onTextLayout = { if (!expanded) hasMore = it.hasVisualOverflow },
                        )
                    }
                }
                if (expanded || hasMore) {
                    Spacer(Modifier.height(10.dp))
                    val colors = VibraTheme.colors
                    Row(
                        modifier = Modifier
                            .interactiveSurface(CircleShape, colors.controlSurface, role = Role.Button) { expanded = !expanded }
                            .then(
                                if (colors.cardHairlineStroke.alpha > 0f) {
                                    Modifier.border(1.dp, colors.cardHairlineStroke, CircleShape)
                                } else {
                                    Modifier
                                },
                            )
                            .heightIn(min = 38.dp)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            stringResource(if (expanded) R.string.vibra_media_info_show_less else R.string.vibra_media_info_show_all),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.accent,
                        )
                        Icon(
                            painterResource(if (expanded) R.drawable.ic_solar_alt_arrow_up else R.drawable.ic_solar_alt_arrow_down),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = colors.accent,
                        )
                    }
                }
            }
        } else {
            MediaInfoStatus(state)
        }
    }
}

private fun Modifier.descriptionFade(): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
        val mask = Brush.verticalGradient(
            colors = listOf(Color.Black, Color.Transparent),
            startY = (size.height - 22.sp.toPx()).coerceAtLeast(0f),
            endY = size.height,
        )
        onDrawWithContent {
            drawContent()
            drawRect(mask, blendMode = BlendMode.DstIn)
        }
    }

@Composable
private fun LocalTrackNotice() {
    MenuCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.vibra_media_info_local_title),
                modifier = Modifier.semantics { heading() },
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            InfoLabel(stringResource(R.string.vibra_media_info_local_body), 14.sp)
        }
    }
}

@Composable
private fun InfoCard(
    title: String,
    grouped: Boolean = true,
    headerIcon: Int? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val heading = Modifier.semantics {
        heading()
        contentDescription = title
    }
    if (grouped) {
        val colors = VibraTheme.colors
        MenuCard(modifier = heading) {
            Column(
                Modifier.fillMaxWidth().padding(VibraDialogTokens.RowInset),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (headerIcon != null || trailing != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (headerIcon != null) {
                            Icon(
                                painterResource(headerIcon),
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = colors.muted,
                            )
                            Text(
                                title,
                                modifier = Modifier.weight(1f),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        trailing?.invoke()
                    }
                }
                content()
            }
        }
    } else {
        Column(heading.fillMaxWidth()) { content() }
    }
}

@Composable
private fun <T> InfoGrid(items: List<T>, tile: @Composable (T, Modifier) -> Unit) {
    items.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { item -> tile(item, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun InfoLabel(label: String, size: TextUnit) {
    Text(label, fontSize = size, lineHeight = (size.value + 4).sp, color = VibraTheme.colors.muted)
}

@Composable
private fun Modifier.infoTile(): Modifier {
    val colors = VibraTheme.colors
    val shape = VibraDialogTokens.RowShape
    return clip(shape)
        .background(colors.nestedSurface, shape)
        .then(
            if (colors.cardHairlineStroke.alpha > 0f) {
                Modifier.border(1.dp, colors.cardHairlineStroke, shape)
            } else {
                Modifier
            },
        )
}

@Composable
private fun Modifier.copyableInfoTile(label: String, value: String?, onCopy: (String) -> Unit): Modifier {
    if (value == null) return infoTile()
    val colors = VibraTheme.colors
    val shape = VibraDialogTokens.RowShape
    return interactiveSurface(
        shape = shape,
        containerColor = colors.nestedSurface,
        role = Role.Button,
        onClickLabel = stringResource(R.string.copy),
    ) { onCopy(value) }
        .then(
            if (colors.cardHairlineStroke.alpha > 0f) {
                Modifier.border(1.dp, colors.cardHairlineStroke, shape)
            } else {
                Modifier
            },
        )
        .clearAndSetSemantics { contentDescription = "$label: $value" }
}

@Composable
private fun Modifier.clickableInfoTile(onClick: () -> Unit): Modifier {
    val colors = VibraTheme.colors
    val shape = VibraDialogTokens.RowShape
    return interactiveSurface(
        shape = shape,
        containerColor = colors.nestedSurface,
        role = Role.Button,
        onClick = onClick,
    ).then(
        if (colors.cardHairlineStroke.alpha > 0f) {
            Modifier.border(1.dp, colors.cardHairlineStroke, shape)
        } else {
            Modifier
        },
    )
}

@Composable
private fun Modifier.copySurface(
    shape: androidx.compose.ui.graphics.Shape,
    label: String,
    value: String,
    onCopy: (String) -> Unit,
): Modifier =
    interactiveSurface(
        shape = shape,
        role = Role.Button,
        onClickLabel = stringResource(R.string.copy),
    ) { onCopy(value) }
        .clearAndSetSemantics { contentDescription = "$label: $value" }

@Composable
private fun MediaInfoStatus(state: MediaInfoState<*>) {
    val message = stringResource(
        when (state) {
            MediaInfoState.Loading -> R.string.please_wait
            is MediaInfoState.Error -> R.string.media_info_load_error
            MediaInfoState.Empty, is MediaInfoState.Success -> R.string.media_info_empty
        },
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MenuTokens.Gutter, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state is MediaInfoState.Loading) {
            VibraLoadingIndicator(modifier = Modifier.size(24.dp))
        }
        Text(message, style = MaterialTheme.typography.bodyMedium, color = VibraTheme.colors.muted)
    }
}

private fun copyToClipboard(
    context: Context,
    value: String,
) {
    val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboardManager.setPrimaryClip(ClipData.newPlainText("text", value))
    Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
}
