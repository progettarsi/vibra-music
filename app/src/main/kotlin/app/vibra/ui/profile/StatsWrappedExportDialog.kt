/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package app.vibra.ui.profile

import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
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
import androidx.compose.ui.unit.dp
import app.vibra.ui.components.VibraBottomSheet
import app.vibra.ui.components.VibraDialogButton
import app.vibra.ui.components.VibraDialogPillButton
import app.vibra.ui.components.VibraDialogSection
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.selectable
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R

private sealed interface WrappedPreviewState {
    data object Loading : WrappedPreviewState
    data object Failed : WrappedPreviewState
    data class Ready(val bitmap: Bitmap) : WrappedPreviewState
}

@Composable
internal fun StatsWrappedExportDialog(
    initialContent: StatsWrappedContent,
    resolvePortraitUrl: suspend () -> String?,
    resolveTopGenre: suspend (Locale) -> String?,
    onDismiss: () -> Unit,
    saveLegacy: suspend (Bitmap) -> Unit,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val haptics = rememberVibraHaptics()

    var brand by rememberSaveable { mutableStateOf(StatsWrappedBrand.Vibra) }
    var palette by rememberSaveable { mutableStateOf(StatsWrappedPalette.Coral) }

    var resolvedContent by remember(initialContent) { mutableStateOf(initialContent) }
    var portrait by remember(initialContent) { mutableStateOf<Bitmap?>(null) }
    var portraitReady by remember(initialContent) { mutableStateOf(false) }

    var preview by remember(initialContent, brand, palette) {
        mutableStateOf<WrappedPreviewState>(WrappedPreviewState.Loading)
    }
    var lastReady by remember(initialContent) { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember(initialContent, brand, palette) { mutableStateOf<Int?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    // Resolve top artist portrait (Apple Music -> Spotify -> YT Music) and top genre in parallel.
    LaunchedEffect(initialContent) {
        val locale = configuration.locales.get(0) ?: Locale.getDefault()
        val portraitJob =
            async {
                val url =
                    try {
                        resolvePortraitUrl()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        initialContent.artistPortraitUrl
                    } ?: initialContent.artistPortraitUrl
                try {
                    loadWrappedArtistPortrait(context, url)
                        ?: initialContent.artistPortraitUrl?.takeIf { it != url }?.let { loadWrappedArtistPortrait(context, it) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            }
        val genreJob =
            async {
                try {
                    resolveTopGenre(locale)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            }

        val fetchedGenre = genreJob.await()
        if (!fetchedGenre.isNullOrBlank() && fetchedGenre != resolvedContent.topGenre) {
            resolvedContent = resolvedContent.copy(topGenre = fetchedGenre)
        }
        portrait = portraitJob.await()
        portraitReady = true
    }

    LaunchedEffect(resolvedContent, portraitReady, portrait, brand, palette, attempt) {
        if (portraitReady) {
            preview = WrappedPreviewState.Loading
            preview =
                try {
                    val bmp = renderStatsWrappedCard(context, resolvedContent, portrait, brand, palette)
                    lastReady = bmp
                    WrappedPreviewState.Ready(bmp)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    WrappedPreviewState.Failed
                }
        }
    }

    fun export(share: Boolean) {
        val bitmap = (preview as? WrappedPreviewState.Ready)?.bitmap ?: return
        if (busy) return
        busy = true
        status = null
        scope.launch {
            try {
                if (share) {
                    shareStatsWrappedCard(context, writeStatsWrappedCardToCache(context, bitmap))
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    saveStatsWrappedCardToGallery(context, bitmap)
                    status = R.string.vibra_lyrics_saved
                } else {
                    saveLegacy(bitmap)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = if (share) R.string.vibra_lyrics_share_failed else R.string.vibra_lyrics_save_failed
            } finally {
                busy = false
            }
        }
    }

    val cardState = preview
    val controls: @Composable () -> Unit = {
        VibraDialogSection(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WrappedBrandSelector(
                    brand = brand,
                    enabled = !busy,
                    onSelect = { brand = it },
                )
                WrappedPaletteSelector(
                    palette = palette,
                    enabled = !busy,
                    onSelect = { palette = it },
                )
            }
        }
    }

    val artwork: @Composable (Modifier) -> Unit = { modifier ->
        BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
            val safeW = (maxWidth - 32.dp).coerceAtLeast(120.dp)
            val safeH = (maxHeight - 32.dp).coerceAtLeast(120.dp)
            val targetWidth = minOf(safeW, safeH * WrappedCardAspectRatio, 260.dp)
            val width by animateDpAsState(targetWidth, Liquid.spatial(), label = "wrapped card width")
            val height by animateDpAsState(targetWidth / WrappedCardAspectRatio, Liquid.spatial(), label = "wrapped card height")
            val previewShape = LocalVibraRadii.current.fieldShape
            val bitmap =
                when (cardState) {
                    is WrappedPreviewState.Ready -> cardState.bitmap
                    WrappedPreviewState.Loading -> lastReady
                    WrappedPreviewState.Failed -> null
                }
            when {
                bitmap != null ->
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.vibra_wrapped_preview_cd),
                        contentScale = ContentScale.Fit,
                        modifier =
                            Modifier
                                .size(width, height)
                                .shadow(14.dp, previewShape, clip = false)
                                .clip(previewShape),
                    )
                cardState == WrappedPreviewState.Loading ->
                    CircularProgressIndicator(Modifier.size(28.dp))
                cardState == WrappedPreviewState.Failed ->
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(stringResource(R.string.vibra_lyrics_card_failed), textAlign = TextAlign.Center)
                        VibraDialogButton(onClick = { attempt++ }) {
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
        ) {
            val enabled = !busy && cardState is WrappedPreviewState.Ready
            VibraDialogPillButton(
                onClick = {
                    haptics.press()
                    export(share = false)
                },
                modifier = Modifier.weight(1f),
                enabled = enabled,
                primary = false,
                height = 50.dp,
            ) {
                Icon(painterResource(VibraIcons.Download), contentDescription = null, Modifier.size(18.dp))
                Text(
                    stringResource(R.string.vibra_lyrics_save),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            VibraDialogPillButton(
                onClick = {
                    haptics.press()
                    export(share = true)
                },
                modifier = Modifier.weight(1.3f),
                enabled = enabled,
                primary = true,
                height = 50.dp,
            ) {
                Icon(painterResource(VibraIcons.Share), contentDescription = null, Modifier.size(18.dp))
                Text(
                    stringResource(R.string.vibra_lyrics_share),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        val message = if (busy) R.string.vibra_lyrics_export_working else status
        if (message != null) {
            Text(
                stringResource(message),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
        }
    }

    val density = LocalDensity.current
    val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val availableHeight = (windowHeight - 120.dp).coerceAtLeast(160.dp)
    VibraBottomSheet(
        openExpanded = true,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = { if (!busy) onDismiss() },
        sheetGesturesEnabled = !busy,
        properties =
            ModalBottomSheetProperties(
                shouldDismissOnBackPress = !busy,
                shouldDismissOnClickOutside = !busy,
            ),
        containerColor = colors.surfaceContainer,
        sheetShape = VibraShapes.SheetTop,
        handleWidth = 36.dp,
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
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
                    artwork(Modifier.weight(1f).heightIn(max = 380.dp).fillMaxHeight())
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(stringResource(R.string.vibra_wrapped_sheet_title), style = MaterialTheme.typography.headlineSmall)
                        controls()
                        actions()
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (showTitle) {
                        Text(stringResource(R.string.vibra_wrapped_sheet_title), style = MaterialTheme.typography.headlineSmall)
                    }
                    controls()
                    artwork(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 380.dp).fillMaxHeight())
                    actions()
                }
            }
        }
    }
}

@Composable
private fun WrappedBrandSelector(
    brand: StatsWrappedBrand,
    enabled: Boolean,
    onSelect: (StatsWrappedBrand) -> Unit,
) {
    val haptics = rememberVibraHaptics()
    BoxWithConstraints(
        Modifier
            .widthIn(max = 284.dp)
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.06f), CircleShape)
            .border(1.dp, VibraNoir.SurfaceStroke, CircleShape)
            .padding(3.dp)
            .selectableGroup(),
    ) {
        val segmentWidth = maxWidth / 2
        val offset by animateDpAsState(
            if (brand == StatsWrappedBrand.Vibra) 0.dp else segmentWidth,
            Liquid.spatial(),
            label = "wrapped brand indicator",
        )
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier
                    .offset(x = offset)
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .background(VibraNoir.Accent, CircleShape),
            )
        }
        Row {
            for (option in StatsWrappedBrand.entries) {
                val selected = brand == option
                val isSpotify = option == StatsWrappedBrand.Spotify
                val ink by animateColorAsState(
                    if (selected) VibraNoir.OnAccent else VibraNoir.Muted,
                    Liquid.effects(),
                    label = "wrapped brand label",
                )
                Row(
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = 42.dp)
                            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) {
                                if (!selected) {
                                    haptics.toggle(true)
                                    onSelect(option)
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isSpotify) {
                        Box(
                            modifier = Modifier.size(16.dp).clip(CircleShape).background(ink),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_spotify_mark),
                                contentDescription = null,
                                tint = if (selected) VibraNoir.Accent else VibraNoir.Back,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        Icon(
                            painter = painterResource(VibraIcons.VibraLogo),
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(width = 18.dp, height = 13.dp),
                        )
                    }
                    Text(
                        text = stringResource(if (isSpotify) R.string.vibra_wrapped_brand_spotify else R.string.vibra_wrapped_brand_vibra),
                        color = ink,
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun WrappedPaletteSelector(
    palette: StatsWrappedPalette,
    enabled: Boolean,
    onSelect: (StatsWrappedPalette) -> Unit,
) {
    val haptics = rememberVibraHaptics()
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (option in StatsWrappedPalette.entries) {
            val selected = palette == option
            val bgColor by animateColorAsState(
                if (selected) VibraNoir.Accent else Color.White.copy(alpha = 0.06f),
                Liquid.effects(),
                label = "wrapped palette bg",
            )
            val ink by animateColorAsState(
                if (selected) VibraNoir.OnAccent else VibraNoir.Muted,
                Liquid.effects(),
                label = "wrapped palette label",
            )
            Row(
                modifier =
                    Modifier
                        .heightIn(min = 36.dp)
                        .clip(CircleShape)
                        .background(bgColor, CircleShape)
                        .border(1.dp, if (selected) Color.Transparent else VibraNoir.SurfaceStroke, CircleShape)
                        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) {
                            if (!selected) {
                                haptics.toggle(true)
                                onSelect(option)
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(option.swatchPrimary, option.swatchSecondary)))
                            .border(1.dp, ink.copy(alpha = 0.35f), CircleShape),
                )
                Text(
                    text = stringResource(option.labelRes),
                    color = ink,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Kept at screen level so a pending document picker survives sheet/layout changes on API < 29. */
@Composable
internal fun rememberLegacyStatsWrappedSaver(): suspend (Bitmap) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingFile by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
            val fileName = pendingFile ?: return@rememberLauncherForActivityResult
            scope.launch {
                try {
                    copyStatsWrappedCardToDocument(context, fileName, uri)
                    if (uri != null) Toast.makeText(context, R.string.vibra_lyrics_document_saved, Toast.LENGTH_SHORT).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Toast.makeText(context, R.string.vibra_lyrics_save_failed, Toast.LENGTH_SHORT).show()
                } finally {
                    pendingFile = null
                }
            }
        }
    return { bitmap ->
        check(pendingFile == null)
        val file = writeStatsWrappedCardToCache(context, bitmap)
        pendingFile = file.name
        try {
            launcher.launch(statsWrappedCardFileName())
        } catch (exception: Exception) {
            pendingFile = null
            copyStatsWrappedCardToDocument(context, file.name, null)
            throw exception
        }
    }
}
