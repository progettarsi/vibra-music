/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package app.vibra.ui.recognition

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBottomSheet
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraGlyphButton
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsSwitchRow
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.viewmodels.MusicRecognitionSettingsUiState
import moe.rukamori.archivetune.viewmodels.RecognitionHistoryItemUiModel
import moe.rukamori.archivetune.viewmodels.RecognitionHistorySheetUiState
import moe.rukamori.archivetune.viewmodels.RecognizedTrackUiModel

@Composable
internal fun VibraRecognitionResultContent(
    track: RecognizedTrackUiModel,
    useWideLayout: Boolean,
    onListenAgain: () -> Unit,
    onSearch: () -> Unit,
    onOpenUri: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val cardShape = VibraShapes.Large
    val screenTint = LocalVibraContentSurfaceTint.current
    val cardBg = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(cardBg, cardShape)
                    .then(if (cardStroke.alpha > 0f) Modifier.border(1.dp, cardStroke, cardShape) else Modifier)
                    .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (useWideLayout) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    RecognitionIdentityBlock(
                        track = track,
                        artworkSize = 200.dp,
                        modifier = Modifier.weight(0.9f),
                    )
                    RecognitionSupportingBlock(
                        track = track,
                        onOpenUri = onOpenUri,
                        modifier = Modifier.weight(1.1f),
                    )
                }
            } else {
                RecognitionIdentityBlock(
                    track = track,
                    artworkSize = 196.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
                RecognitionSupportingBlock(
                    track = track,
                    onOpenUri = onOpenUri,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VibraGlassPillButton(
                text = stringResource(R.string.music_recognition_listen_again),
                icon = VibraIcons.Restart,
                onClick = onListenAgain,
                height = 52.dp,
                iconSize = 18.dp,
                useRealBlur = false,
                role = VibraGlassRole.Content,
                modifier = Modifier.weight(1f),
            )
            VibraPrimaryWhiteButton(
                text = stringResource(R.string.search),
                icon = VibraIcons.Search,
                onClick = onSearch,
                height = 52.dp,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun RecognitionIdentityBlock(
    track: RecognizedTrackUiModel,
    artworkSize: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val albumCoverRadius = LocalVibraRadii.current.albumCover
    val coverShape = remember(albumCoverRadius) { RoundedCornerShape(albumCoverRadius) }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        VibraArtwork(
            url = track.artworkUrl,
            shape = coverShape,
            sizePx = 512,
            fallbackIcon = VibraIcons.MusicNote,
            participateInExpansionFlight = false,
            modifier = Modifier.size(artworkSize),
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = colors.accent,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.titleMedium,
                color = colors.muted,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        val hasPills =
            !track.album.isNullOrBlank() || track.metadata.isNotBlank() || !track.isrc.isNullOrBlank()
        if (hasPills) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                track.album?.takeIf(String::isNotBlank)?.let {
                    RecognitionMetadataPill(iconRes = VibraIcons.Album, text = it)
                }
                track.metadata.takeIf(String::isNotBlank)?.let {
                    RecognitionMetadataPill(iconRes = VibraIcons.InfoCircle, text = it)
                }
                track.isrc?.takeIf(String::isNotBlank)?.let {
                    RecognitionMetadataPill(iconRes = VibraIcons.Link, text = it)
                }
            }
        }
    }
}

@Composable
private fun RecognitionSupportingBlock(
    track: RecognizedTrackUiModel,
    onOpenUri: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shazamUrl = track.shazamUrl
    val hasSupporting =
        !track.lyricsPreview.isNullOrBlank() || !track.label.isNullOrBlank() || shazamUrl != null
    if (!hasSupporting) return

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        track.lyricsPreview?.takeIf(String::isNotBlank)?.let { lyrics ->
            RecognitionInfoBlock(
                iconRes = VibraIcons.LyricsBubble,
                title = stringResource(R.string.music_recognition_lyrics_preview),
                body = lyrics,
            )
        }

        track.label?.takeIf(String::isNotBlank)?.let { label ->
            RecognitionInfoBlock(
                iconRes = VibraIcons.InfoCircle,
                title = label,
                body = null,
            )
        }

        if (shazamUrl != null) {
            VibraGlassPillButton(
                text = stringResource(R.string.music_recognition_open_shazam),
                icon = VibraIcons.Link,
                onClick = { onOpenUri(shazamUrl) },
                height = 48.dp,
                iconSize = 18.dp,
                useRealBlur = false,
                role = VibraGlassRole.Content,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun RecognitionMetadataPill(
    @DrawableRes iconRes: Int,
    text: String,
) {
    val colors = VibraTheme.colors
    Row(
        modifier =
            Modifier
                .clip(CircleShape)
                .background(colors.badgeFill)
                .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = colors.muted,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = text,
            style = VibraSettingsTokens.FooterNoteStyle,
            fontWeight = FontWeight.SemiBold,
            color = colors.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RecognitionInfoBlock(
    @DrawableRes iconRes: Int,
    title: String,
    body: String?,
) {
    val colors = VibraTheme.colors
    val shape = VibraShapes.Medium
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.nestedSurface, shape)
                .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = colors.muted,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = title,
                style = VibraSettingsTokens.SectionHeaderStyle,
                color = colors.accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        body?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                color = colors.muted,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun VibraRecognitionSettingsSheet(
    state: MusicRecognitionSettingsUiState,
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onBackgroundRecognitionEnabledChange: (Boolean) -> Unit,
) {
    val colors = VibraTheme.colors
    val description =
        stringResource(
            if (state.backgroundRecognitionAvailable) {
                R.string.music_recognition_background_description
            } else {
                R.string.music_recognition_background_foss_description
            },
        )

    VibraBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally)
                    .navigationBarsPadding()
                    .padding(horizontal = VibraDimens.Gutter)
                    .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.music_recognition_settings),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.accent,
                    modifier = Modifier.weight(1f),
                )
                VibraGlyphButton(
                    icon = VibraIcons.Close,
                    contentDescription = stringResource(R.string.close),
                    onClick = onDismiss,
                    size = 40.dp,
                    iconSize = 20.dp,
                    tint = colors.muted,
                )
            }

            VibraSettingsCard(hasLeadingIcons = true) {
                row {
                    VibraSettingsSwitchRow(
                        title = stringResource(R.string.music_recognition_background_title),
                        subtitle = description,
                        iconRes = VibraIcons.Mic,
                        checked = state.backgroundRecognitionEnabled,
                        onCheckedChange = onBackgroundRecognitionEnabledChange,
                        enabled = state.backgroundRecognitionAvailable,
                    )
                }
            }
        }
    }
}

@Composable
internal fun VibraRecognitionHistorySheet(
    state: RecognitionHistorySheetUiState,
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onOpenUri: (String) -> Unit,
) {
    val colors = VibraTheme.colors
    VibraBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .imePadding()
                    .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier =
                    Modifier
                        .widthIn(max = 840.dp)
                        .fillMaxSize()
                        .padding(horizontal = VibraDimens.Gutter),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.music_recognition_history),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    VibraGlyphButton(
                        icon = VibraIcons.Close,
                        contentDescription = stringResource(R.string.close),
                        onClick = onDismiss,
                        size = 40.dp,
                        iconSize = 20.dp,
                        tint = colors.muted,
                    )
                }

                // Noir pill search field
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(colors.nestedSurface, CircleShape)
                            .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(VibraIcons.Search),
                        contentDescription = null,
                        tint = colors.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (state.query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.music_recognition_history_search),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = state.query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.accent),
                            cursorBrush = SolidColor(colors.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (state.query.isNotEmpty()) {
                        VibraGlyphButton(
                            icon = VibraIcons.Close,
                            contentDescription = stringResource(R.string.clear),
                            onClick = { onQueryChange("") },
                            size = 32.dp,
                            iconSize = 16.dp,
                            tint = colors.muted,
                        )
                    }
                }

                when {
                    state.allItems.items.isEmpty() -> {
                        RecognitionHistoryEmptyBlock(
                            iconRes = VibraIcons.History,
                            title = stringResource(R.string.music_recognition_history_empty_title),
                            body = stringResource(R.string.music_recognition_history_empty_body),
                        )
                    }

                    state.filteredItems.items.isEmpty() -> {
                        RecognitionHistoryEmptyBlock(
                            iconRes = VibraIcons.Search,
                            title = stringResource(R.string.music_recognition_history_no_results_title),
                            body = stringResource(R.string.music_recognition_history_no_results_body),
                        )
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(
                                items = state.filteredItems.items,
                                key = RecognitionHistoryItemUiModel::stableKey,
                                contentType = { "recognition_history_item" },
                            ) { item ->
                                RecognitionHistoryRowCard(
                                    item = item,
                                    onSearch = onSearch,
                                    onOpenUri = onOpenUri,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecognitionHistoryRowCard(
    item: RecognitionHistoryItemUiModel,
    onSearch: (String) -> Unit,
    onOpenUri: (String) -> Unit,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val cardShape = VibraShapes.Large
    val screenTint = LocalVibraContentSurfaceTint.current
    val cardBg = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)
    val searchAction = remember(item.searchQuery, onSearch) { { onSearch(item.searchQuery) } }
    val shazamUrl = item.shazamUrl

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(cardBg, cardShape)
                .then(if (cardStroke.alpha > 0f) Modifier.border(1.dp, cardStroke, cardShape) else Modifier)
                .clickable(role = Role.Button) {
                    haptics.press()
                    searchAction()
                }.padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VibraArtwork(
            url = item.artworkUrl,
            shape = VibraShapes.Small,
            sizePx = SmallArtworkPx,
            fallbackIcon = VibraIcons.MusicNote,
            participateInExpansionFlight = false,
            modifier = Modifier.size(56.dp),
        )

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.music_recognition_history_recognized_at, item.recognizedAt),
                style = VibraSettingsTokens.FooterNoteStyle,
                color = colors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.title,
                style = VibraSettingsTokens.RowTitleStyle,
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text =
                    if (item.metadata.isNotBlank()) {
                        "${item.artist} · ${item.metadata}"
                    } else {
                        item.artist
                    },
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (shazamUrl != null) {
                VibraGlyphButton(
                    icon = VibraIcons.Link,
                    contentDescription = stringResource(R.string.music_recognition_open_shazam),
                    onClick = { onOpenUri(shazamUrl) },
                    size = 38.dp,
                    iconSize = 18.dp,
                    tint = colors.muted,
                )
            }
            VibraGlyphButton(
                icon = VibraIcons.Search,
                contentDescription = stringResource(R.string.search),
                onClick = searchAction,
                size = 38.dp,
                iconSize = 18.dp,
                tint = colors.accent,
            )
        }
    }
}

@Composable
private fun RecognitionHistoryEmptyBlock(
    @DrawableRes iconRes: Int,
    title: String,
    body: String,
) {
    val colors = VibraTheme.colors
    val cardShape = VibraShapes.Large
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(colors.nestedSurface, cardShape)
                .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier.size(56.dp).clip(CircleShape).background(colors.badgeFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = colors.accent,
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
            text = body,
            style = VibraSettingsTokens.RowSubtitleStyle,
            color = colors.muted,
            textAlign = TextAlign.Center,
        )
    }
}
