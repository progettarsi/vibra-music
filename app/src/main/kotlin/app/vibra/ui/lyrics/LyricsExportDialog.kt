/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package app.vibra.ui.lyrics

import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable as foundationClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.vibra.ui.components.ArtworkAccent
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraBottomSheet
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraDialogPillButton
import app.vibra.ui.components.VibraDialogSection
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.selectable
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R

@Composable
internal fun LyricsSelectionBar(
    selectedCount: Int,
    maxCount: Int = MaxExportVerses,
    onCancel: () -> Unit,
    onCopyText: () -> Unit,
    onPreview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val shareInteraction = remember { MutableInteractionSource() }
    val sharePressed by shareInteraction.collectIsPressedAsState()
    val shareScaleState = animateFloatAsState(
        targetValue = if (sharePressed) 0.94f else 1f,
        animationSpec = VibraMotion.press(),
        label = "lyricsShareScale",
    )
    val copyInteraction = remember { MutableInteractionSource() }
    val copyPressed by copyInteraction.collectIsPressedAsState()
    val copyScaleState = animateFloatAsState(
        targetValue = if (copyPressed) 0.92f else 1f,
        animationSpec = VibraMotion.press(),
        label = "lyricsCopyScale",
    )
    val cancelInteraction = remember { MutableInteractionSource() }
    val cancelPressed by cancelInteraction.collectIsPressedAsState()
    val cancelScaleState = animateFloatAsState(
        targetValue = if (cancelPressed) 0.92f else 1f,
        animationSpec = VibraMotion.press(),
        label = "lyricsCancelScale",
    )
    val shareBaseLabel = stringResource(R.string.vibra_lyrics_share)
    val shareLabel =
        if (selectedCount > 0) {
            stringResource(R.string.vibra_lyrics_selected_count, shareBaseLabel, selectedCount, maxCount)
        } else {
            shareBaseLabel
        }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier =
                Modifier
                    .heightIn(min = 54.dp)
                    .graphicsLayer {
                        val s = shareScaleState.value
                        scaleX = s
                        scaleY = s
                    }.vibraGlassSurface(
                        shape = CircleShape,
                        blurRadius = VibraBlurTokens.SurfaceBlur,
                        tint = if (sharePressed) colors.contentGlassTapped else Color.Unspecified,
                        strokeColor = colors.surfaceStroke,
                        role = VibraGlassRole.Content,
                    ).foundationClickable(
                        interactionSource = shareInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = {
                            haptics.press()
                            onPreview()
                        },
                    ).padding(horizontal = 22.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(VibraIcons.Share),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                shareLabel,
                color = colors.accent,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier =
                Modifier
                    .size(54.dp)
                    .graphicsLayer {
                        val s = copyScaleState.value
                        scaleX = s
                        scaleY = s
                    }.vibraGlassSurface(
                        shape = CircleShape,
                        blurRadius = VibraBlurTokens.SurfaceBlur,
                        tint = if (copyPressed) colors.contentGlassTapped else Color.Unspecified,
                        strokeColor = colors.surfaceStroke,
                        role = VibraGlassRole.Content,
                    ).foundationClickable(
                        interactionSource = copyInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = {
                            haptics.press()
                            onCopyText()
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(VibraIcons.Copy),
                contentDescription = stringResource(R.string.vibra_lyrics_copy_text),
                tint = colors.accent,
                modifier = Modifier.size(20.dp),
            )
        }
        Box(
            modifier =
                Modifier
                    .size(54.dp)
                    .graphicsLayer {
                        val s = cancelScaleState.value
                        scaleX = s
                        scaleY = s
                    }.vibraGlassSurface(
                        shape = CircleShape,
                        blurRadius = VibraBlurTokens.SurfaceBlur,
                        tint = if (cancelPressed) colors.contentGlassTapped else Color.Unspecified,
                        strokeColor = colors.surfaceStroke,
                        role = VibraGlassRole.Content,
                    ).foundationClickable(
                        interactionSource = cancelInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = {
                            haptics.press()
                            onCancel()
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(VibraIcons.CloseCircleBold),
                contentDescription = stringResource(R.string.cancel),
                tint = colors.accent,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

private sealed interface CardPreview {
    data object Loading : CardPreview
    data object TooLong : CardPreview
    data object Failed : CardPreview
    data class Ready(val bitmap: Bitmap) : CardPreview
}

@Composable
internal fun LyricsExportDialog(
    content: LyricsCardContent,
    accent: ArtworkAccent,
    defaultIncludeTranslation: Boolean = false,
    onDismiss: () -> Unit,
    saveLegacy: suspend (Bitmap, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vibraColors = VibraTheme.colors
    // The card takes the cover's colour, like the player; the sheet itself stays in the theme.
    val primary = accent.color
    val onPrimary = accent.on
    val rawCoverArgb = content.rawCoverColor ?: primary.toArgb()
    var format by rememberSaveable { mutableStateOf(LyricsCardFormat.Square) }
    var style by rememberSaveable { mutableStateOf(LyricsCardStyle.Cover) }
    var includeTranslation by rememberSaveable(content) { mutableStateOf(defaultIncludeTranslation) }
    val effectiveIncludeTranslation = includeTranslation && content.hasTranslations
    val renderOptions =
        LyricsCardRenderOptions(
            format = format,
            style = style,
            includeTranslation = effectiveIncludeTranslation,
        )
    var cover by remember(content) { mutableStateOf<Bitmap?>(null) }
    var coverReady by remember(content) { mutableStateOf(false) }
    var preview by remember(content, renderOptions, primary, onPrimary) {
        mutableStateOf<CardPreview>(CardPreview.Loading)
    }
    var lastReady by remember(content, format, primary, onPrimary) {
        mutableStateOf<Pair<LyricsCardFormat, Bitmap>?>(null)
    }
    var busy by remember { mutableStateOf(false) }
    var status by remember(content, renderOptions) { mutableStateOf<Int?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(content, attempt) {
        if (cover == null && content.coverUrl != null) {
            coverReady = false
            cover = try {
                loadLyricsCardCover(context, content.coverUrl)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                null
            }
        }
        coverReady = true
    }
    LaunchedEffect(content, renderOptions, coverReady, cover, primary, onPrimary, attempt) {
        if (coverReady) {
            preview = CardPreview.Loading
            preview = try {
                renderLyricsCard(context, content, renderOptions, cover, primary, onPrimary)
                    ?.let {
                        lastReady = format to it
                        CardPreview.Ready(it)
                    } ?: CardPreview.TooLong
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                CardPreview.Failed
            }
        }
    }

    fun export(share: Boolean) {
        val bitmap = (preview as? CardPreview.Ready)?.bitmap ?: return
        if (busy) return
        busy = true
        status = null
        scope.launch {
            try {
                if (share) {
                    val file =
                        writeLyricsCardToCache(
                            context = context,
                            bitmap = bitmap,
                            title = content.title,
                            artist = content.subtitle,
                        )
                    shareLyricsCard(context, file)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    saveLyricsCardToGallery(
                        context = context,
                        bitmap = bitmap,
                        title = content.title,
                        artist = content.subtitle,
                    )
                    status = R.string.vibra_lyrics_saved
                } else {
                    saveLegacy(
                        bitmap,
                        lyricsCardFileName(title = content.title, artist = content.subtitle),
                    )
                    status = R.string.vibra_lyrics_document_saved
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                status = if (share) R.string.vibra_lyrics_share_failed else R.string.vibra_lyrics_save_failed
            } finally {
                busy = false
            }
        }
    }

    val card = preview
    val formatControls: @Composable () -> Unit = {
        VibraDialogSection(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LyricsFormatSelector(format, enabled = !busy, onSelect = { format = it })
                LyricsStyleSelector(
                    style = style,
                    rawCoverArgb = primary.toArgb(),
                    enabled = !busy,
                    onSelect = { style = it },
                )
                if (content.hasTranslations) {
                    LyricsTranslationToggle(
                        checked = includeTranslation,
                        enabled = !busy,
                        onCheckedChange = { includeTranslation = it },
                    )
                }
            }
        }
    }
    val artwork: @Composable (Modifier) -> Unit = { modifier ->
        BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
            // Reserve 16 dp shadow bleed inside the preview slot so the animated 14 dp card shadow
            // never touches or clips against container edges when toggling Square <-> Portrait.
            val safeW = (maxWidth - 32.dp).coerceAtLeast(120.dp)
            val safeH = (maxHeight - 32.dp).coerceAtLeast(120.dp)
            val targetWidth = minOf(safeW, safeH * format.aspectRatio, 300.dp)
            val width by animateDpAsState(targetWidth, Liquid.spatial(), label = "lyrics card width")
            val height by animateDpAsState(targetWidth / format.aspectRatio, Liquid.spatial(), label = "lyrics card height")
            val previewShape = LocalVibraRadii.current.fieldShape
            val sameFormatBitmap =
                when (card) {
                    is CardPreview.Ready -> card.bitmap
                    CardPreview.Loading -> lastReady?.takeIf { it.first == format }?.second
                    else -> null
                }
            val sameFormatImage = remember(sameFormatBitmap) { sameFormatBitmap?.asImageBitmap() }
            val previewAlphaState = animateFloatAsState(
                targetValue = if (card is CardPreview.Ready) 1f else 0.72f,
                animationSpec = Liquid.effects(),
                label = "lyrics card alpha",
            )
            when {
                sameFormatImage != null -> Image(
                    bitmap = sameFormatImage,
                    contentDescription = stringResource(
                        R.string.vibra_lyrics_card_preview,
                        content.verses.joinToString("\n") { it.text },
                    ),
                    contentScale = ContentScale.Fit,
                    modifier =
                        Modifier
                            .size(width, height)
                            .shadow(14.dp, previewShape, clip = false)
                            .clip(previewShape)
                            .graphicsLayer { alpha = previewAlphaState.value },
                )
                card == CardPreview.Loading -> Box(
                    modifier =
                        Modifier
                            .size(width, height)
                            .clip(previewShape)
                            .background(vibraColors.nestedSurface),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        color = vibraColors.accent,
                        strokeWidth = 2.5.dp,
                    )
                }
                card == CardPreview.TooLong -> Text(
                    stringResource(
                        if (format == LyricsCardFormat.Square) R.string.vibra_lyrics_card_too_long
                        else R.string.vibra_lyrics_portrait_too_long,
                    ),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
                card == CardPreview.Failed -> Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.vibra_lyrics_card_failed), textAlign = TextAlign.Center)
                    VibraDialogButton(
                        onClick = {
                            if (cover == null && content.coverUrl != null) {
                                coverReady = false
                            }
                            attempt++
                        },
                    ) {
                        Text(stringResource(R.string.vibra_lyrics_retry))
                    }
                }
            }
        }
    }
    val actions: @Composable () -> Unit = {
        Row(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val enabled = !busy && card is CardPreview.Ready
            VibraDialogPillButton(
                onClick = {
                    copyLyricsTextToClipboard(
                        context,
                        content.asPlainText(effectiveIncludeTranslation),
                    )
                    status = R.string.vibra_lyrics_copied
                },
                enabled = !busy,
                primary = false,
                height = 50.dp,
            ) {
                Icon(
                    painterResource(VibraIcons.Copy),
                    contentDescription = stringResource(R.string.vibra_lyrics_copy_text),
                    modifier = Modifier.size(18.dp),
                )
            }
            LyricsExportAction(
                label = stringResource(R.string.vibra_lyrics_save),
                icon = VibraIcons.Download,
                onClick = { export(share = false) },
                modifier = Modifier.weight(1f),
                enabled = enabled,
                primary = false,
            )
            LyricsExportAction(
                label = stringResource(R.string.vibra_lyrics_share),
                icon = VibraIcons.Share,
                onClick = { export(share = true) },
                modifier = Modifier.weight(1.25f),
                enabled = enabled,
                primary = true,
            )
        }
        val message = if (busy) R.string.vibra_lyrics_export_working else status
        if (message != null) {
            Text(
                stringResource(message),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = vibraColors.muted,
                textAlign = TextAlign.Center,
            )
        }
    }
    val density = LocalDensity.current
    val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val availableHeight = (windowHeight - 132.dp).coerceAtLeast(136.dp)
    VibraBottomSheet(
        openExpanded = true,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = { if (!busy) onDismiss() },
        sheetGesturesEnabled = !busy,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = !busy,
            shouldDismissOnClickOutside = !busy,
        ),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = if (windowHeight >= 550.dp) 28.dp else 12.dp)
                .heightIn(max = availableHeight),
        ) {
            val showTitle = maxHeight >= 280.dp
            if (maxWidth >= 460.dp || (maxWidth >= 420.dp && maxHeight < 340.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    artwork(Modifier.weight(1f).heightIn(max = 352.dp).fillMaxHeight())
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.share_lyrics), style = MaterialTheme.typography.headlineSmall)
                        formatControls()
                        actions()
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showTitle) {
                        Text(stringResource(R.string.share_lyrics), style = MaterialTheme.typography.headlineSmall)
                    }
                    formatControls()
                    artwork(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 352.dp).fillMaxHeight())
                    actions()
                }
            }
        }
    }
}

@Composable
private fun LyricsFormatSelector(
    format: LyricsCardFormat,
    enabled: Boolean,
    onSelect: (LyricsCardFormat) -> Unit,
) {
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    BoxWithConstraints(
        Modifier.widthIn(max = 284.dp).fillMaxWidth()
            .background(colors.controlSurface, CircleShape)
            .padding(3.dp).selectableGroup(),
    ) {
        val segmentWidth = maxWidth / 2
        val offsetState = animateDpAsState(
            if (format == LyricsCardFormat.Square) 0.dp else segmentWidth,
            Liquid.spatial(),
            label = "lyrics format indicator",
        )
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier.offset { IntOffset(offsetState.value.roundToPx(), 0) }.width(segmentWidth).fillMaxHeight()
                    .background(colors.accent, CircleShape),
            )
        }
        Row {
            for (option in LyricsCardFormat.entries) {
                val selected = format == option
                val story = option == LyricsCardFormat.Story
                val ink by animateColorAsState(
                    if (selected) colors.onAccent else colors.muted,
                    Liquid.effects(),
                    label = "lyrics format label",
                )
                Row(
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) {
                            if (!selected) {
                                haptics.toggle(true)
                                onSelect(option)
                            }
                        }.padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(if (story) 10.dp else 14.dp, 14.dp)
                        .border(1.5.dp, ink, RoundedCornerShape(2.dp)))
                    Text(
                        stringResource(if (story) R.string.vibra_lyrics_story_format else R.string.vibra_lyrics_square_format),
                        color = ink,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricsStyleSelector(
    style: LyricsCardStyle,
    rawCoverArgb: Int,
    enabled: Boolean,
    onSelect: (LyricsCardStyle) -> Unit,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val coverPalette = remember(rawCoverArgb) { resolveCoverCardPalette(rawCoverArgb) }
    val coverSwatchBrush = remember(coverPalette) {
        Brush.verticalGradient(
            listOf(Color(coverPalette.topArgb), Color(coverPalette.bottomArgb)),
        )
    }
    val atmosphereSwatchBrush = remember(rawCoverArgb) {
        Brush.linearGradient(listOf(Color(rawCoverArgb), Color(0xFF141418)))
    }
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (option in LyricsCardStyle.entries) {
            val selected = style == option
            val labelRes =
                when (option) {
                    LyricsCardStyle.Cover -> R.string.vibra_lyrics_style_cover
                    LyricsCardStyle.Atmosphere -> R.string.vibra_lyrics_style_atmosphere
                    LyricsCardStyle.Dark -> R.string.vibra_lyrics_style_dark
                    LyricsCardStyle.Light -> R.string.vibra_lyrics_style_light
                }
            val bgColor by animateColorAsState(
                if (selected) colors.accent else colors.controlSurface,
                Liquid.effects(),
                label = "lyrics style bg",
            )
            val ink by animateColorAsState(
                if (selected) colors.onAccent else colors.muted,
                Liquid.effects(),
                label = "lyrics style label",
            )
            Row(
                modifier =
                    Modifier
                        .heightIn(min = 36.dp)
                        .clip(CircleShape)
                        .background(bgColor, CircleShape)
                        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) {
                            if (!selected) {
                                haptics.toggle(true)
                                onSelect(option)
                            }
                        }.padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val swatchModifier =
                    Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .border(1.dp, ink.copy(alpha = 0.35f), CircleShape)
                when (option) {
                    LyricsCardStyle.Cover -> Box(swatchModifier.background(coverSwatchBrush))
                    LyricsCardStyle.Atmosphere -> Box(swatchModifier.background(atmosphereSwatchBrush))
                    LyricsCardStyle.Dark -> Box(swatchModifier.background(Color(0xFF121215)))
                    LyricsCardStyle.Light -> Box(swatchModifier.background(Color(0xFFF5F3EF)))
                }
                Text(
                    text = stringResource(labelRes),
                    color = ink,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun LyricsTranslationToggle(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val bgColor by animateColorAsState(
        targetValue = if (checked) colors.accent else colors.controlSurface,
        animationSpec = Liquid.effects(),
        label = "lyrics translation bg",
    )
    val ink by animateColorAsState(
        targetValue = if (checked) colors.onAccent else colors.muted,
        animationSpec = Liquid.effects(),
        label = "lyrics translation ink",
    )
    Row(
        modifier =
            Modifier
                .heightIn(min = 36.dp)
                .clip(CircleShape)
                .background(bgColor, CircleShape)
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = { next ->
                        haptics.toggle(next)
                        onCheckedChange(next)
                    },
                ).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(if (checked) VibraIcons.Check else VibraIcons.Global),
            contentDescription = null,
            tint = ink,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.vibra_lyrics_include_translation),
            color = ink,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LyricsExportAction(
    label: String,
    icon: Int,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    primary: Boolean,
) {
    VibraDialogPillButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        primary = primary,
        height = 50.dp,
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(18.dp))
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Kept at screen level so a pending document picker survives the preview and screen layout. */
@Composable
internal fun rememberLegacyLyricsCardSaver(): suspend (Bitmap, String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingFile by rememberSaveable { mutableStateOf<String?>(null) }
    val activeDeferred = remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val fileName = pendingFile ?: return@rememberLauncherForActivityResult
        val deferred = activeDeferred.value
        scope.launch {
            try {
                copyLyricsCardToDocument(context, fileName, uri)
                val saved = uri != null
                val deliveredToCaller = deferred?.complete(saved) == true
                if (saved && !deliveredToCaller) {
                    Toast.makeText(context, R.string.vibra_lyrics_document_saved, Toast.LENGTH_SHORT).show()
                }
            } catch (exception: CancellationException) {
                deferred?.cancel(exception)
                throw exception
            } catch (exception: Exception) {
                val deliveredToCaller = deferred?.completeExceptionally(exception) == true
                if (!deliveredToCaller) {
                    Toast.makeText(context, R.string.vibra_lyrics_save_failed, Toast.LENGTH_SHORT).show()
                }
            } finally {
                pendingFile = null
                if (activeDeferred.value === deferred) {
                    activeDeferred.value = null
                }
            }
        }
    }
    return saver@{ bitmap, suggestedName ->
        if (pendingFile != null || activeDeferred.value != null) {
            throw CancellationException("Export already pending")
        }
        val file = writeLyricsCardToCache(context, bitmap)
        val deferred = CompletableDeferred<Boolean>()
        pendingFile = file.name
        activeDeferred.value = deferred
        try {
            launcher.launch(suggestedName)
        } catch (exception: Exception) {
            pendingFile = null
            if (activeDeferred.value === deferred) {
                activeDeferred.value = null
            }
            deferred.cancel()
            copyLyricsCardToDocument(context, file.name, null)
            throw exception
        }
        val saved =
            try {
                deferred.await()
            } catch (exception: CancellationException) {
                deferred.cancel(exception)
                throw exception
            }
        if (!saved) {
            throw CancellationException("Document save cancelled")
        }
    }
}
