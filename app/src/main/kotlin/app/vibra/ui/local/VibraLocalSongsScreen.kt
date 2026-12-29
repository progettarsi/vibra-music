/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(
    ExperimentalFoundationApi::class,
    ExperimentalLayoutApi::class,
    ExperimentalMaterial3Api::class,
)

package app.vibra.ui.local

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.playback.lazyMediaItems
import app.vibra.playback.metadataOf
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.ReferenceSlider
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraBottomSheet
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraGlyphButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberScreenHazeSource
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.detail.DetailTrackLeading
import app.vibra.ui.detail.VibraDetailTrackRowContent
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.settings.VibraSettingsCard
import app.vibra.ui.settings.VibraSettingsOption
import app.vibra.ui.settings.VibraSettingsRow
import app.vibra.ui.settings.VibraSettingsSectionHeader
import app.vibra.ui.settings.VibraSettingsSingleChoiceDialog
import app.vibra.ui.settings.VibraSettingsTokens
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import dev.chrisbanes.haze.hazeSource
import java.text.Collator
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.roundToInt
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.CONTENT_TYPE_HEADER
import moe.rukamori.archivetune.constants.CONTENT_TYPE_SONG
import moe.rukamori.archivetune.constants.LocalSongsExcludedFoldersKey
import moe.rukamori.archivetune.constants.LocalSongsIncludedFoldersKey
import moe.rukamori.archivetune.constants.LocalSongsMinDurationSecondsKey
import moe.rukamori.archivetune.constants.LocalSongsSortDescendingKey
import moe.rukamori.archivetune.constants.LocalSongsSortTypeKey
import moe.rukamori.archivetune.extensions.togglePlayPause
import moe.rukamori.archivetune.localmedia.LocalSongScanConfig
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.SongMenu
import moe.rukamori.archivetune.utils.makeTimeString
import moe.rukamori.archivetune.utils.rememberPreference
import moe.rukamori.archivetune.viewmodels.LocalSongsScanState
import moe.rukamori.archivetune.viewmodels.LocalSongsViewModel

private val LocalCompactHeaderHeight = 70.dp
private val LocalExpandedHeroHeight = 134.dp
private val LocalHeroMorphDistance = LocalExpandedHeroHeight - LocalCompactHeaderHeight

private enum class LocalSongSortType {
    MODIFIED,
    NAME,
    ARTIST,
    ALBUM,
}

@Composable
fun VibraLocalSongsScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
    viewModel: LocalSongsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    val haptic = rememberVibraHaptics()
    val menuState = LocalMenuState.current
    val playerConnection = LocalPlayerConnection.current ?: return

    val isPlaying by playerConnection.isPlaying.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()
    val songs by viewModel.songs.collectAsStateWithLifecycle()
    val scanState by viewModel.scanState.collectAsStateWithLifecycle()

    val listState = rememberLazyListState()
    val scanSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val focusRequester = remember { FocusRequester() }

    var showScanSheet by rememberSaveable { mutableStateOf(false) }
    var showSortDialog by rememberSaveable { mutableStateOf(false) }
    var isSearchActive by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    val (sortDescending, onSortDescendingChange) = rememberPreference(LocalSongsSortDescendingKey, true)
    val (sortTypeName, onSortTypeNameChange) = rememberPreference(LocalSongsSortTypeKey, LocalSongSortType.MODIFIED.name)
    val (minimumDurationSeconds, onMinimumDurationSecondsChange) = rememberPreference(LocalSongsMinDurationSecondsKey, 0)
    val (includedFolders, onIncludedFoldersChange) = rememberPreference(LocalSongsIncludedFoldersKey, emptySet<String>())
    val (excludedFolders, onExcludedFoldersChange) = rememberPreference(LocalSongsExcludedFoldersKey, emptySet<String>())

    val sortType =
        remember(sortTypeName) {
            runCatching { LocalSongSortType.valueOf(sortTypeName) }.getOrDefault(LocalSongSortType.MODIFIED)
        }
    val scanConfig =
        remember(minimumDurationSeconds, includedFolders, excludedFolders) {
            LocalSongScanConfig(
                minimumDurationSeconds = minimumDurationSeconds,
                includedFolders = includedFolders,
                excludedFolders = excludedFolders,
            )
        }

    val storagePermission =
        remember {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
        }
    var hasStoragePermission by remember(storagePermission) {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, storagePermission) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var hasRequestedStoragePermission by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, context, storagePermission) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    val granted =
                        ContextCompat.checkSelfPermission(context, storagePermission) ==
                            PackageManager.PERMISSION_GRANTED
                    hasStoragePermission = granted
                    if (granted) hasRequestedStoragePermission = false
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(viewModel, hasStoragePermission) {
        if (hasStoragePermission) {
            viewModel.scanDevice(scanConfig)
        }
    }

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) focusRequester.requestFocus()
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            hasStoragePermission = granted
            hasRequestedStoragePermission = !granted
        }

    val includedFolderPickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val normalizedFolder = uri?.toFolderEntry() ?: return@rememberLauncherForActivityResult
            onIncludedFoldersChange(LocalSongScanConfig.deduplicateFolderEntries(includedFolders + normalizedFolder))
            onExcludedFoldersChange(
                excludedFolders
                    .filterNot {
                        LocalSongScanConfig.normalizeFolderEntry(it).equals(normalizedFolder, ignoreCase = true)
                    }.toSet(),
            )
        }

    val excludedFolderPickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val normalizedFolder = uri?.toFolderEntry() ?: return@rememberLauncherForActivityResult
            onExcludedFoldersChange(LocalSongScanConfig.deduplicateFolderEntries(excludedFolders + normalizedFolder))
            onIncludedFoldersChange(
                includedFolders
                    .filterNot {
                        LocalSongScanConfig.normalizeFolderEntry(it).equals(normalizedFolder, ignoreCase = true)
                    }.toSet(),
            )
        }

    val collator =
        remember {
            Collator.getInstance(Locale.getDefault()).apply { strength = Collator.PRIMARY }
        }

    val visibleSongs by remember(songs, query, sortType, sortDescending, collator) {
        derivedStateOf {
            val normalizedQuery = query.trim()
            val filtered =
                if (normalizedQuery.isBlank()) {
                    songs
                } else {
                    songs.filter { song ->
                        song.song.title.contains(normalizedQuery, ignoreCase = true) ||
                            song.song.albumName.orEmpty().contains(normalizedQuery, ignoreCase = true) ||
                            song.artists.any { artist -> artist.name.contains(normalizedQuery, ignoreCase = true) }
                    }
                }
            val sorted =
                when (sortType) {
                    LocalSongSortType.MODIFIED -> filtered.sortedBy { it.song.dateModified ?: LocalDateTime.MIN }
                    LocalSongSortType.NAME -> filtered.sortedWith(compareBy(collator) { it.song.title })
                    LocalSongSortType.ARTIST ->
                        filtered.sortedWith(
                            compareBy(collator) { s -> s.artists.joinToString(separator = "") { it.name } },
                        )
                    LocalSongSortType.ALBUM ->
                        filtered.sortedWith(compareBy(collator) { it.song.albumName.orEmpty() })
                }
            if (sortDescending) sorted.asReversed() else sorted
        }
    }

    val queueItems = remember(visibleSongs) { visibleSongs.lazyMediaItems { metadataOf(it) } }
    val showSearchBar = isSearchActive || query.isNotBlank()
    val closeSearch = {
        query = ""
        isSearchActive = false
        focusManager.clearFocus()
    }

    BackHandler(enabled = showSearchBar, onBack = closeSearch)

    if (showScanSheet) {
        LocalSongsScanBottomSheet(
            hasStoragePermission = hasStoragePermission,
            scanState = scanState,
            minimumDurationSeconds = minimumDurationSeconds,
            onMinimumDurationSecondsChange = onMinimumDurationSecondsChange,
            includedFolders = includedFolders,
            onIncludedFoldersChange = onIncludedFoldersChange,
            onAddIncludedFolder = { includedFolderPickerLauncher.launch(null) },
            excludedFolders = excludedFolders,
            onExcludedFoldersChange = onExcludedFoldersChange,
            onAddExcludedFolder = { excludedFolderPickerLauncher.launch(null) },
            sheetState = scanSheetState,
            onDismiss = { showScanSheet = false },
            onPrimaryAction = {
                if (hasStoragePermission) {
                    viewModel.scanDevice(scanConfig)
                } else {
                    val activity = context.findActivity()
                    val permanentlyDenied =
                        hasRequestedStoragePermission &&
                            activity != null &&
                            !ActivityCompat.shouldShowRequestPermissionRationale(activity, storagePermission)
                    if (permanentlyDenied) {
                        openAppSettings(context)
                    } else {
                        permissionLauncher.launch(storagePermission)
                    }
                }
            },
        )
    }

    if (showSortDialog) {
        val sortOptions =
            listOf(
                VibraSettingsOption(LocalSongSortType.MODIFIED, stringResource(R.string.sort_by_last_updated)),
                VibraSettingsOption(LocalSongSortType.NAME, stringResource(R.string.sort_by_name)),
                VibraSettingsOption(LocalSongSortType.ARTIST, stringResource(R.string.sort_by_artist)),
                VibraSettingsOption(LocalSongSortType.ALBUM, stringResource(R.string.sort_by_album)),
            )
        VibraSettingsSingleChoiceDialog(
            title = stringResource(R.string.vibra_detail_sort),
            options = sortOptions,
            selected = sortType,
            onSelect = { onSortTypeNameChange(it.name) },
            onDismiss = { showSortDialog = false },
        )
    }

    val colors = VibraTheme.colors
    val hazeState = rememberScreenHazeSource()
    val topBlur = rememberVibraSharedBlurLayer("LocalSongsTop", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset =
        LocalPlayerAwareWindowInsets.current
            .union(WindowInsets.ime)
            .only(WindowInsetsSides.Bottom)
            .asPaddingValues()
            .calculateBottomPadding()

    val headerState =
        rememberVibraCollapsibleHeaderState(
            listState = listState,
            morphDistance = LocalHeroMorphDistance,
            enabled = !showSearchBar,
        )
    val scrollProgress =
        remember(headerState, showSearchBar) {
            { if (!showSearchBar) headerState.progress.coerceIn(0f, 1f) else 1f }
        }

    val queueTitle =
        if (query.isBlank()) {
            resources.getString(R.string.vibra_device_music)
        } else {
            resources.getString(R.string.queue_searched_songs)
        }

    CompositionLocalProvider(LocalVibraHazeState provides hazeState) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(colors.back)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val viewportWidth = maxWidth

            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(topBlur)
                        .hazeSource(hazeState, zIndex = 1f),
            ) {
                LocalTopAmbientGlow(
                    statusTop = statusTop,
                    scrollProgress = scrollProgress,
                    modifier = Modifier.align(Alignment.TopCenter),
                )

                LazyColumn(
                    state = listState,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .nestedScroll(headerState.nestedScrollConnection),
                    contentPadding =
                        PaddingValues(
                            start = VibraDimens.Gutter,
                            end = VibraDimens.Gutter,
                            top = statusTop,
                            bottom = bottomInset + 28.dp,
                        ),
                ) {
                    item(key = "local_header_spacer", contentType = CONTENT_TYPE_HEADER) {
                        if (!showSearchBar) {
                            Spacer(
                                Modifier
                                    .fillMaxWidth()
                                    .vibraCollapsibleHeaderSpacer(
                                        state = headerState,
                                        compactHeight = LocalCompactHeaderHeight,
                                        morphDistance = LocalHeroMorphDistance,
                                    ),
                            )
                        } else {
                            Spacer(Modifier.fillMaxWidth().height(LocalCompactHeaderHeight + 8.dp))
                        }
                    }

                    if (!showSearchBar) {
                        item(key = "local_hero_actions", contentType = CONTENT_TYPE_HEADER) {
                            LocalHeroActionBand(
                                songCount = visibleSongs.size,
                                isScanning = scanState.isScanning,
                                hasPermission = hasStoragePermission,
                                onPlayAll = {
                                    if (queueItems.isNotEmpty()) {
                                        playerConnection.playQueue(
                                            ListQueue(title = queueTitle, items = queueItems, startIndex = 0),
                                        )
                                    }
                                },
                                onShuffle = {
                                    if (queueItems.isNotEmpty()) {
                                        playerConnection.playQueue(
                                            ListQueue(title = queueTitle, items = queueItems.shuffled()),
                                        )
                                    }
                                },
                                onScanSettings = { showScanSheet = true },
                                modifier = Modifier.padding(bottom = 14.dp),
                            )
                        }
                    }

                    item(key = "local_sort_bar", contentType = CONTENT_TYPE_HEADER) {
                        LocalSortBar(
                            sortType = sortType,
                            sortDescending = sortDescending,
                            visibleSongCount = visibleSongs.size,
                            onSortClick = { showSortDialog = true },
                            onToggleDirection = { onSortDescendingChange(!sortDescending) },
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                    }

                    if (visibleSongs.isEmpty()) {
                        item(key = "local_empty", contentType = CONTENT_TYPE_HEADER) {
                            LocalSongsEmptyCard(
                                query = query,
                                hasPermission = hasStoragePermission,
                                onOpenScanner = { showScanSheet = true },
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = visibleSongs,
                            key = { _, item -> item.id },
                            contentType = { _, _ -> CONTENT_TYPE_SONG },
                        ) { index, song ->
                            val isActive = song.id == mediaMetadata?.id
                            val subtitle =
                                remember(song.artists, song.song.albumName) {
                                    val artistText = song.artists.joinToString(", ") { it.name }
                                    when {
                                        artistText.isNotBlank() && !song.song.albumName.isNullOrBlank() ->
                                            "$artistText · ${song.song.albumName}"
                                        artistText.isNotBlank() -> artistText
                                        else -> song.song.albumName.orEmpty()
                                    }
                                }
                            val durationText =
                                remember(song.song.duration) {
                                    song.song.duration.takeIf { it > 0 }?.let { makeTimeString(it * 1_000L) }
                                }

                            VibraDetailTrackRowContent(
                                title = song.song.title,
                                subtitle = subtitle,
                                leading =
                                    DetailTrackLeading.Thumbnail(
                                        artworkUrl = song.song.thumbnailUrl,
                                        fallbackIcon = VibraIcons.MusicNote,
                                    ),
                                songId = song.id,
                                durationText = durationText,
                                isExplicit = song.song.explicit,
                                isLiked = song.song.liked,
                                isActive = isActive,
                                isPlaying = isPlaying,
                                horizontalPadding = 6.dp,
                                onClick = {
                                    if (song.id == mediaMetadata?.id) {
                                        playerConnection.player.togglePlayPause()
                                    } else {
                                        playerConnection.playQueue(
                                            ListQueue(
                                                title = queueTitle,
                                                items = queueItems,
                                                startIndex = index,
                                            ),
                                        )
                                    }
                                },
                                onLongClick = {
                                    haptic.longPress()
                                    menuState.show {
                                        SongMenu(
                                            originalSong = song,
                                            navController = navController,
                                            onDismiss = menuState::dismiss,
                                        )
                                    }
                                },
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
                                        icon = VibraIcons.MenuDotsVertical,
                                        contentDescription = stringResource(R.string.vibra_more),
                                        onClick = {
                                            menuState.show {
                                                SongMenu(
                                                    originalSong = song,
                                                    navController = navController,
                                                    onDismiss = menuState::dismiss,
                                                )
                                            }
                                        },
                                        size = 36.dp,
                                        iconSize = 18.dp,
                                        tint = VibraNoir.Secondary,
                                    )
                                },
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp)
                                        .animateItem(
                                            fadeInSpec = VibraMotion.listFadeIn(),
                                            fadeOutSpec = VibraMotion.listFadeOut(),
                                            placementSpec = VibraMotion.listPlacement(),
                                        ),
                            )
                        }
                    }
                }
            }

            CompositionLocalProvider(LocalVibraSharedBlur provides topBlur) {
                LocalTopBarOverlay(
                    viewportWidth = viewportWidth,
                    statusTop = statusTop,
                    title = stringResource(R.string.vibra_device_music),
                    showSearchBar = showSearchBar,
                    query = query,
                    onQueryChange = { query = it },
                    onClearSearch = { query = "" },
                    onCloseSearch = closeSearch,
                    onSearchSubmit = { focusManager.clearFocus() },
                    focusRequester = focusRequester,
                    scrollProgress = scrollProgress,
                    onBack = { navController.navigateUp() },
                    onOpenSearch = { isSearchActive = true },
                    onExpandToHero = { headerState.expandToHero() },
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(2f),
                )
            }
        }
    }
}

@Composable
private fun LocalHeroActionBand(
    songCount: Int,
    isScanning: Boolean,
    hasPermission: Boolean,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onScanSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusNote =
        when {
            isScanning -> stringResource(R.string.scanning_device)
            !hasPermission -> null
            else -> pluralStringResource(R.plurals.n_song, songCount, songCount)
        }
    val showActionRow = songCount > 0 || hasPermission
    if (statusNote == null && !showActionRow) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (statusNote != null) {
            Text(
                text = statusNote,
                style = VibraSettingsTokens.RowSubtitleStyle,
                color = VibraTheme.colors.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (showActionRow) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (songCount > 0) {
                    VibraGlassPillButton(
                        text = stringResource(R.string.play),
                        icon = VibraIcons.Play,
                        onClick = onPlayAll,
                        height = 48.dp,
                        iconSize = 18.dp,
                        useRealBlur = false,
                        role = VibraGlassRole.Content,
                    )
                    VibraGlassIconButton(
                        icon = VibraIcons.Shuffle,
                        contentDescription = stringResource(R.string.shuffle),
                        onClick = onShuffle,
                        size = 48.dp,
                        iconSize = 20.dp,
                        useRealBlur = false,
                        role = VibraGlassRole.Content,
                    )
                    Spacer(Modifier.weight(1f))
                }
                VibraGlassPillButton(
                    text = stringResource(R.string.vibra_local_scan_short),
                    icon = if (isScanning) VibraIcons.Refresh else VibraIcons.Tuning,
                    onClick = onScanSettings,
                    height = 48.dp,
                    iconSize = 18.dp,
                    useRealBlur = false,
                    role = VibraGlassRole.Content,
                )
            }
        }
    }
}

@Composable
private fun LocalSortBar(
    sortType: LocalSongSortType,
    sortDescending: Boolean,
    visibleSongCount: Int,
    onSortClick: () -> Unit,
    onToggleDirection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sortLabel =
        stringResource(
            when (sortType) {
                LocalSongSortType.MODIFIED -> R.string.sort_by_last_updated
                LocalSongSortType.NAME -> R.string.sort_by_name
                LocalSongSortType.ARTIST -> R.string.sort_by_artist
                LocalSongSortType.ALBUM -> R.string.sort_by_album
            },
        )
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VibraGlassPillButton(
            text = sortLabel,
            icon = VibraIcons.Tuning,
            onClick = onSortClick,
            height = 38.dp,
            iconSize = 16.dp,
            useRealBlur = false,
            role = VibraGlassRole.Content,
        )
        VibraGlassIconButton(
            icon = if (sortDescending) VibraIcons.ArrowDown else VibraIcons.ArrowUp,
            contentDescription =
                stringResource(
                    if (sortDescending) R.string.sort_order_descending else R.string.sort_order_ascending,
                ),
            onClick = onToggleDirection,
            size = 38.dp,
            iconSize = 16.dp,
            useRealBlur = false,
            role = VibraGlassRole.Content,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = pluralStringResource(R.plurals.n_song, visibleSongCount, visibleSongCount),
            style = VibraSettingsTokens.FooterNoteStyle,
            color = VibraTheme.colors.secondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun LocalSongsEmptyCard(
    query: String,
    hasPermission: Boolean,
    onOpenScanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val cardShape = VibraShapes.Large
    val cardBg = resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, Color.Unspecified)

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .clip(cardShape)
                .background(cardBg, cardShape)
                .then(if (cardStroke.alpha > 0f) Modifier.border(1.dp, cardStroke, cardShape) else Modifier)
                .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(colors.badgeFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(if (query.isBlank()) VibraIcons.MusicNote else VibraIcons.Search),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(26.dp),
            )
        }
        Text(
            text =
                stringResource(
                    if (query.isBlank()) R.string.local_songs_empty_title else R.string.local_songs_no_matches_title,
                ),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = colors.accent,
            textAlign = TextAlign.Center,
        )
        Text(
            text =
                stringResource(
                    when {
                        query.isNotBlank() -> R.string.local_songs_no_matches_desc
                        !hasPermission -> R.string.vibra_local_empty_permission_desc
                        else -> R.string.vibra_local_empty_scan_desc
                    },
                ),
            style = VibraSettingsTokens.RowSubtitleStyle,
            color = colors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 360.dp),
        )
        if (query.isBlank()) {
            Spacer(Modifier.height(4.dp))
            VibraPrimaryWhiteButton(
                text = stringResource(if (hasPermission) R.string.scan_device else R.string.allow),
                icon = if (hasPermission) VibraIcons.Refresh else VibraIcons.ShieldOutline,
                onClick = onOpenScanner,
                height = 46.dp,
            )
        }
    }
}

@Composable
private fun LocalSongsScanBottomSheet(
    hasStoragePermission: Boolean,
    scanState: LocalSongsScanState,
    minimumDurationSeconds: Int,
    onMinimumDurationSecondsChange: (Int) -> Unit,
    includedFolders: Set<String>,
    onIncludedFoldersChange: (Set<String>) -> Unit,
    onAddIncludedFolder: () -> Unit,
    excludedFolders: Set<String>,
    onExcludedFoldersChange: (Set<String>) -> Unit,
    onAddExcludedFolder: () -> Unit,
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onPrimaryAction: () -> Unit,
) {
    val colors = VibraTheme.colors
    val lastSummary = scanState.lastSummary
    val hasError = scanState.errorMessageRes != null
    val sanitizedIncluded =
        remember(includedFolders) {
            LocalSongScanConfig
                .deduplicateFolderEntries(includedFolders)
                .toList()
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
        }
    val sanitizedExcluded =
        remember(excludedFolders) {
            LocalSongScanConfig
                .deduplicateFolderEntries(excludedFolders)
                .toList()
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
        }
    val durationLabel =
        if (minimumDurationSeconds <= 0) {
            stringResource(R.string.dark_theme_off)
        } else {
            pluralStringResource(R.plurals.seconds, minimumDurationSeconds, minimumDurationSeconds)
        }
    val statusText =
        when {
            scanState.isScanning -> stringResource(R.string.scanning_device)
            hasError -> stringResource(scanState.errorMessageRes ?: R.string.local_songs_scan_failed)
            !hasStoragePermission -> stringResource(R.string.local_songs_permission_body)
            lastSummary?.metadataLookupFailed == true ->
                stringResource(R.string.local_songs_metadata_unavailable, lastSummary.scannedSongs)
            lastSummary != null ->
                stringResource(R.string.local_songs_scan_summary, lastSummary.scannedSongs, lastSummary.removedSongs)
            else -> stringResource(R.string.local_songs_ready_desc)
        }

    VibraBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = VibraDimens.Gutter)
                    .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.local_songs_scan_title),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.accent,
                    )
                    Text(
                        text = stringResource(R.string.local_songs_scan_subtitle),
                        style = VibraSettingsTokens.RowSubtitleStyle,
                        color = colors.muted,
                    )
                }
                VibraGlyphButton(
                    icon = VibraIcons.Close,
                    contentDescription = stringResource(R.string.close),
                    onClick = onDismiss,
                    size = 40.dp,
                    iconSize = 20.dp,
                    tint = colors.muted,
                )
            }

            AnimatedVisibility(
                visible = scanState.isScanning,
                enter = expandVertically(Liquid.spatial()) + fadeIn(Liquid.effects()),
                exit = shrinkVertically(Liquid.spatial()) + fadeOut(Liquid.effects()),
            ) {
                val bannerShape = VibraShapes.Large
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(bannerShape)
                            .background(colors.badgeFill, bannerShape)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    VibraLoadingIndicator(modifier = Modifier.size(20.dp), color = colors.accent)
                    Text(
                        text = stringResource(R.string.scanning_device),
                        style = VibraSettingsTokens.RowTitleStyle,
                        color = colors.accent,
                    )
                }
            }

            VibraSettingsCard(
                hasLeadingIcons = true,
                modifier = Modifier.alpha(if (scanState.isScanning) 0.6f else 1f),
            ) {
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.permission_storage_title),
                        subtitle = stringResource(R.string.permission_storage_desc),
                        iconRes = VibraIcons.Storage,
                        showChevron = false,
                        trailing = {
                            Box(
                                modifier =
                                    Modifier
                                        .clip(CircleShape)
                                        .background(
                                            if (hasStoragePermission) colors.badgeFill else VibraNoir.DangerContainer,
                                        ).padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text =
                                        stringResource(
                                            if (hasStoragePermission) {
                                                R.string.permission_status_allowed
                                            } else {
                                                R.string.not_allowed
                                            },
                                        ),
                                    style = VibraSettingsTokens.FooterNoteStyle,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (hasStoragePermission) colors.accent else VibraNoir.Danger,
                                )
                            }
                        },
                    )
                }
                row {
                    VibraSettingsRow(
                        title = stringResource(R.string.local_songs_latest_scan),
                        subtitle = statusText,
                        iconRes = if (hasError) VibraIcons.DangerTriangle else VibraIcons.InfoCircle,
                        titleColor = if (hasError) VibraNoir.Danger else colors.accent,
                        showChevron = false,
                    )
                }
            }

            VibraSettingsSectionHeader(
                title = stringResource(R.string.local_songs_scan_filters_title),
                topPadding = 4.dp,
            )

            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .alpha(if (scanState.isScanning) 0.6f else 1f)
                        .clip(VibraShapes.Large)
                        .background(resolveContentGlassColor(colors.contentGlassFallback, Color.Unspecified), VibraShapes.Large)
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.local_songs_scan_filters_note),
                    style = VibraSettingsTokens.FooterNoteStyle,
                    color = colors.muted,
                )

                // Minimum duration slider
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.local_songs_scan_duration_title),
                            style = VibraSettingsTokens.RowTitleStyle,
                            color = colors.accent,
                        )
                        Text(
                            text = durationLabel,
                            style = VibraSettingsTokens.RowValueStyle,
                            color = colors.muted,
                        )
                    }
                    Text(
                        text = stringResource(R.string.local_songs_scan_duration_desc),
                        style = VibraSettingsTokens.RowSubtitleStyle,
                        color = colors.secondary,
                    )
                    ReferenceSlider(
                        value = minimumDurationSeconds.toFloat(),
                        onValueChange = { onMinimumDurationSecondsChange(it.roundToInt()) },
                        valueRange = 0f..180f,
                        steps = 11,
                        enabled = !scanState.isScanning,
                        label = stringResource(R.string.local_songs_scan_duration_title),
                        valueLabel = durationLabel,
                    )
                }

                // Included folders
                LocalFolderFilterBlock(
                    title = stringResource(R.string.local_songs_scan_included_folders_title),
                    description = stringResource(R.string.local_songs_scan_included_folders_desc),
                    emptyText = stringResource(R.string.local_songs_scan_included_folders_empty),
                    addLabel = stringResource(R.string.local_songs_scan_included_folders_add),
                    folders = sanitizedIncluded,
                    enabled = !scanState.isScanning,
                    onAdd = onAddIncludedFolder,
                    onRemove = { folderPath ->
                        onIncludedFoldersChange(
                            includedFolders
                                .filterNot {
                                    LocalSongScanConfig
                                        .normalizeFolderEntry(it)
                                        .equals(folderPath, ignoreCase = true)
                                }.toSet(),
                        )
                    },
                )

                // Excluded folders
                LocalFolderFilterBlock(
                    title = stringResource(R.string.local_songs_scan_folders_title),
                    description = stringResource(R.string.local_songs_scan_folders_desc),
                    emptyText = stringResource(R.string.local_songs_scan_folders_empty),
                    addLabel = stringResource(R.string.local_songs_scan_folders_add),
                    folders = sanitizedExcluded,
                    enabled = !scanState.isScanning,
                    onAdd = onAddExcludedFolder,
                    onRemove = { folderPath ->
                        onExcludedFoldersChange(
                            excludedFolders
                                .filterNot {
                                    LocalSongScanConfig
                                        .normalizeFolderEntry(it)
                                        .equals(folderPath, ignoreCase = true)
                                }.toSet(),
                        )
                    },
                )
            }

            VibraPrimaryWhiteButton(
                text =
                    stringResource(
                        when {
                            scanState.isScanning -> R.string.scanning_device
                            hasStoragePermission -> R.string.scan_device
                            else -> R.string.allow
                        },
                    ),
                icon = if (hasStoragePermission) VibraIcons.Refresh else VibraIcons.ShieldOutline,
                onClick = onPrimaryAction,
                enabled = !scanState.isScanning,
                loading = scanState.isScanning,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun LocalFolderFilterBlock(
    title: String,
    description: String,
    emptyText: String,
    addLabel: String,
    folders: List<String>,
    enabled: Boolean,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
) {
    val colors = VibraTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = VibraSettingsTokens.RowTitleStyle,
            color = colors.accent,
        )
        Text(
            text = description,
            style = VibraSettingsTokens.RowSubtitleStyle,
            color = colors.secondary,
        )
        VibraGlassPillButton(
            text = addLabel,
            icon = VibraIcons.AddFolder,
            onClick = onAdd,
            enabled = enabled,
            height = 42.dp,
            iconSize = 18.dp,
            useRealBlur = false,
            role = VibraGlassRole.Content,
        )
        if (folders.isEmpty()) {
            Text(
                text = emptyText,
                style = VibraSettingsTokens.FooterNoteStyle,
                color = colors.secondary,
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                folders.forEach { folder ->
                    Row(
                        modifier =
                            Modifier
                                .clip(CircleShape)
                                .background(colors.badgeFill)
                                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            painter = painterResource(VibraIcons.Folder),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = folder,
                            style = VibraSettingsTokens.FooterNoteStyle,
                            color = colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            modifier =
                                Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = enabled, role = Role.Button) { onRemove(folder) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.Close),
                                contentDescription = stringResource(R.string.close),
                                tint = colors.muted,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalTopAmbientGlow(
    statusTop: Dp,
    scrollProgress: () -> Float,
    modifier: Modifier = Modifier,
) {
    val glowColor = VibraTheme.colors.accent
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(statusTop + 260.dp)
                .clearAndSetSemantics {}
                .graphicsLayer {
                    val p = scrollProgress().coerceIn(0f, 1f)
                    alpha = 1f - p * 0.55f
                    translationY = -p * 24.dp.toPx()
                }.drawWithCache {
                    val radius = size.width * 0.82f
                    val center = Offset(size.width * 0.5f, statusTop.toPx() - size.width * 0.14f)
                    val brush =
                        if (radius > 0f) {
                            Brush.radialGradient(
                                0.00f to glowColor.copy(alpha = 0.10f),
                                0.40f to glowColor.copy(alpha = 0.045f),
                                0.75f to glowColor.copy(alpha = 0.014f),
                                1.00f to Color.Transparent,
                                center = center,
                                radius = radius,
                            )
                        } else {
                            null
                        }
                    onDrawBehind {
                        if (brush != null) drawCircle(brush = brush, radius = radius, center = center)
                    }
                },
    )
}

@Composable
private fun LocalTopBarOverlay(
    viewportWidth: Dp,
    statusTop: Dp,
    title: String,
    showSearchBar: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSearchSubmit: () -> Unit,
    focusRequester: FocusRequester,
    scrollProgress: () -> Float,
    onBack: () -> Unit,
    onOpenSearch: () -> Unit,
    onExpandToHero: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)
    Box(modifier = modifier.fillMaxWidth()) {
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = statusTop + VibraBlurTokens.TopEdgeFadeReach,
            visibilityAlpha = scrollProgress,
        )

        if (showSearchBar) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(
                                start = VibraDimens.Gutter,
                                end = VibraDimens.Gutter,
                                top = statusTop + 10.dp,
                                bottom = 10.dp,
                            ).height(VibraDimens.TopBarButtonHeight),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VibraGlassIconButton(
                        icon = VibraIcons.Back,
                        contentDescription = stringResource(R.string.vibra_back),
                        onClick = onCloseSearch,
                        size = VibraDimens.TopBarButtonHeight,
                        iconSize = 20.dp,
                        useRealBlur = true,
                    )
                    Row(
                        modifier =
                            Modifier
                                .weight(1f)
                                .height(VibraDimens.TopBarButtonHeight)
                                .vibraGlassSurface(shape = CircleShape, blurRadius = VibraBlurTokens.SurfaceBlur)
                                .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            painter = painterResource(VibraIcons.Search),
                            contentDescription = null,
                            tint = VibraNoir.Secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.search_library),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = VibraNoir.Secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = onQueryChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = VibraNoir.Accent),
                                cursorBrush = SolidColor(VibraNoir.Accent),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { onSearchSubmit() }),
                                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                            )
                        }
                        if (query.isNotEmpty()) {
                            VibraGlyphButton(
                                icon = VibraIcons.Close,
                                contentDescription = stringResource(R.string.vibra_clear_search),
                                onClick = onClearSearch,
                                size = 32.dp,
                                iconSize = 16.dp,
                                tint = VibraNoir.Muted,
                            )
                        }
                    }
                }
            }
        } else {
            val density = LocalDensity.current
            val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
            val viewportWidthPx = with(density) { viewportWidth.toPx() }
            val statusTopPx = with(density) { statusTop.toPx() }
            val railTopPx = statusTopPx + with(density) { 10.dp.toPx() }
            val railCenterY = railTopPx + with(density) { (VibraDimens.TopBarButtonHeight * 0.5f).toPx() }
            val compactBtnPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }
            val minSlotGapPx = with(density) { 12.dp.toPx() }

            var titleWidthPx by remember { mutableIntStateOf(0) }
            var titleHeightPx by remember { mutableIntStateOf(0) }
            val leftBoundX = gutterPx + compactBtnPx + minSlotGapPx
            val rightBoundX = viewportWidthPx - gutterPx - compactBtnPx - minSlotGapPx
            val availableCenterW = (rightBoundX - leftBoundX).coerceAtLeast(64f)
            val topBarInteractive by remember(scrollProgress) { derivedStateOf { scrollProgress() > 0.5f } }

            Box(
                modifier =
                    Modifier.offset {
                        IntOffset(gutterPx.roundToInt(), railTopPx.roundToInt())
                    },
            ) {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                    VibraCollapsibleGlassPillButton(
                        text = stringResource(R.string.vibra_back),
                        icon = VibraIcons.Back,
                        onClick = onBack,
                        collapseProgress = scrollProgress,
                        expandedHeight = VibraDimens.TopBarButtonHeight,
                        compactSize = VibraDimens.TopBarButtonHeight,
                        iconSize = 18.dp,
                        useRealBlur = true,
                    )
                }
            }

            Box(
                modifier =
                    Modifier.offset {
                        IntOffset((viewportWidthPx - gutterPx - compactBtnPx).roundToInt(), railTopPx.roundToInt())
                    },
            ) {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur) {
                    VibraGlassIconButton(
                        icon = VibraIcons.Search,
                        contentDescription = stringResource(R.string.search),
                        onClick = onOpenSearch,
                        size = VibraDimens.TopBarButtonHeight,
                        iconSize = 20.dp,
                        useRealBlur = true,
                    )
                }
            }

            val targetScale = 16f / 36f
            val maxUnscaledTitleW =
                minOf(
                    (viewportWidth - VibraDimens.Gutter * 2).coerceAtLeast(160.dp),
                    with(density) { (availableCenterW / targetScale).toDp() }.coerceAtLeast(120.dp),
                )
            val scaledTitleW = (titleWidthPx * targetScale).coerceAtMost(availableCenterW)
            val maxTitleX = (rightBoundX - scaledTitleW).coerceAtLeast(leftBoundX)
            val titleEndX = ((viewportWidthPx - scaledTitleW) * 0.5f).coerceIn(leftBoundX, maxTitleX)
            val titleStartY = statusTopPx + with(density) { 72.dp.toPx() }
            val titleEndY = railCenterY - titleHeightPx * 0.5f

            Box(
                modifier =
                    Modifier
                        .widthIn(max = maxUnscaledTitleW)
                        .onSizeChanged {
                            titleWidthPx = it.width
                            titleHeightPx = it.height
                        }.graphicsLayer {
                            val t = scrollProgress()
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            translationX = gutterPx + (titleEndX - gutterPx) * t
                            translationY = titleStartY + (titleEndY - titleStartY) * t
                            val s = 1f + (targetScale - 1f) * t
                            scaleX = s
                            scaleY = s
                        }.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = topBarInteractive,
                            onClick = onExpandToHero,
                        ),
            ) {
                VibraMarquee(
                    text = title,
                    style = VibraSettingsTokens.HeroTitleStyle,
                    color = VibraNoir.Accent,
                    paused = { scrollProgress() in 0.05f..0.95f },
                    modifier = Modifier.semantics { heading() },
                )
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

private fun openAppSettings(context: Context) {
    runCatching {
        val intent =
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

private fun Uri.toFolderEntry(): String? {
    if (!DocumentsContract.isTreeUri(this)) return null
    val treeDocumentId = runCatching { DocumentsContract.getTreeDocumentId(this) }.getOrNull().orEmpty()
    val relativeFolder = treeDocumentId.substringAfter(':', missingDelimiterValue = treeDocumentId)
    return LocalSongScanConfig.normalizeFolderEntry(relativeFolder).takeIf(String::isNotEmpty)
}
