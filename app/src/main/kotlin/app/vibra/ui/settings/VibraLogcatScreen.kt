/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraDropdownMenu
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.vibraOutlinedTextFieldColors
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import kotlinx.coroutines.flow.collectLatest
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.logcat.LogcatLevel
import moe.rukamori.archivetune.viewmodels.LogcatEffect
import moe.rukamori.archivetune.viewmodels.LogcatScreenState
import moe.rukamori.archivetune.viewmodels.LogcatUiEntry
import moe.rukamori.archivetune.viewmodels.LogcatViewModel

@Composable
fun VibraLogcatScreen(
    navController: NavController,
    viewModel: LogcatViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val colors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    val emptyCardFill = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
    val emptyCardStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)

    LaunchedEffect(viewModel, context, resources, snackbarHostState) {
        viewModel.effects.collectLatest { effect ->
            when (effect) {
                is LogcatEffect.Copy -> {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(null, effect.text))
                    snackbarHostState.showSnackbar(resources.getString(effect.confirmationResId))
                }

                is LogcatEffect.Share -> {
                    val shareIntent =
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, effect.text)
                        }
                    context.startActivity(
                        Intent.createChooser(
                            shareIntent,
                            resources.getString(R.string.share_logs),
                        ),
                    )
                }

                is LogcatEffect.Export -> {
                    val exportIntent =
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            clipData = ClipData.newRawUri("vibra-log.txt", effect.uri)
                            putExtra(Intent.EXTRA_STREAM, effect.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    context.startActivity(
                        Intent.createChooser(
                            exportIntent,
                            resources.getString(R.string.export),
                        ),
                    )
                }

                is LogcatEffect.Message -> {
                    snackbarHostState.showSnackbar(resources.getString(effect.messageResId))
                }
            }
        }
    }

    val model =
        when (val current = state) {
            is LogcatScreenState.Success -> current.model
            is LogcatScreenState.Empty -> current.model
            is LogcatScreenState.Error,
            LogcatScreenState.Loading,
            -> null
        }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress && model != null && !model.isAutoScrollPaused) {
            viewModel.pauseAutoScroll()
        }
    }

    LaunchedEffect(model?.entries?.size, model?.isAutoScrollPaused) {
        val entries = model?.entries ?: return@LaunchedEffect
        if (entries.isNotEmpty() && !model.isAutoScrollPaused) {
            // Index offset: 0 = header spacer, 1 = search+chips, 2+ = log entries
            listState.animateScrollToItem(entries.lastIndex + 2)
        }
    }

    VibraSettingsScaffold(
        title = stringResource(R.string.debug_logs),
        onBack = navController::navigateUp,
        listState = listState,
        trailingContent = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VibraGlassIconButton(
                    icon = if (model?.isPaused == true) VibraIcons.Play else VibraIcons.Pause,
                    contentDescription =
                        stringResource(
                            if (model?.isPaused == true) R.string.resume_logs else R.string.widget_pause,
                        ),
                    onClick = viewModel::togglePaused,
                    enabled = model != null,
                    size = VibraDimens.TopBarButtonHeight,
                    iconSize = 18.dp,
                    useRealBlur = true,
                )
                Box {
                    VibraGlassIconButton(
                        icon = VibraIcons.MenuDots,
                        contentDescription = stringResource(R.string.options_label),
                        onClick = { viewModel.setMenuExpanded(true) },
                        enabled = model != null,
                        size = VibraDimens.TopBarButtonHeight,
                        iconSize = 18.dp,
                        useRealBlur = true,
                    )
                    VibraDropdownMenu(
                        expanded = model?.isMenuExpanded == true,
                        onDismissRequest = { viewModel.setMenuExpanded(false) },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.share)) },
                            onClick = viewModel::share,
                            enabled = model?.entries?.isNotEmpty() == true,
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(VibraIcons.Share),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.export)) },
                            onClick = viewModel::export,
                            enabled = model != null && model.entries.isNotEmpty() && !model.isExporting,
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(VibraIcons.Download),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.clear)) },
                            onClick = viewModel::clear,
                            enabled = model?.hasLogs == true,
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(VibraIcons.Trash),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                        )
                    }
                }
            }
        },
        bottomOverlay = {
            AnimatedVisibility(
                visible = model?.isAutoScrollPaused == true && model.entries.isNotEmpty(),
                enter = scaleIn() + fadeIn(),
                exit = scaleOut() + fadeOut(),
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Bottom))
                        .padding(end = VibraDimens.Gutter, bottom = 16.dp),
            ) {
                VibraGlassIconButton(
                    icon = VibraIcons.ChevronDown,
                    contentDescription = stringResource(R.string.jump_to_latest_log),
                    onClick = viewModel::resumeAutoScroll,
                    size = 48.dp,
                    iconSize = 20.dp,
                    useRealBlur = false,
                )
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Bottom))
                        .padding(16.dp),
            )
        },
    ) {
        when (val current = state) {
            LogcatScreenState.Loading -> {
                item(key = "logcat_loading") {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        VibraLoadingIndicator(modifier = Modifier.size(32.dp))
                    }
                }
            }

            is LogcatScreenState.Error -> {
                item(key = "logcat_error") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        VibraSettingsInfoBanner(
                            text = stringResource(current.messageResId),
                            isError = true,
                        )
                        VibraSettingsActionButton(
                            text = stringResource(R.string.retry),
                            primary = true,
                            onClick = viewModel::retry,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            is LogcatScreenState.Empty,
            is LogcatScreenState.Success,
            -> {
                val activeModel =
                    when (current) {
                        is LogcatScreenState.Success -> current.model
                        is LogcatScreenState.Empty -> current.model
                        else -> return@VibraSettingsScaffold
                    }

                item(key = "logcat_controls", contentType = "controls") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = activeModel.query,
                            onValueChange = viewModel::updateQuery,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.search),
                                    style = VibraSettingsTokens.RowValueStyle,
                                    color = colors.secondary,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(VibraIcons.Search),
                                    contentDescription = null,
                                    tint = colors.muted,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            trailingIcon =
                                if (activeModel.query.isNotEmpty()) {
                                    {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .clickable { viewModel.updateQuery("") },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                painter = painterResource(VibraIcons.Close),
                                                contentDescription = stringResource(R.string.clear),
                                                tint = colors.muted,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                } else {
                                    null
                                },
                            colors = vibraOutlinedTextFieldColors(),
                            shape = VibraSettingsTokens.InnerButtonShape,
                        )

                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LogcatLevel.entries.forEach { level ->
                                VibraChip(
                                    label = "${level.label} · ${stringResource(level.labelResId)}",
                                    selected = level in activeModel.selectedLevels,
                                    onClick = { viewModel.toggleLevel(level) },
                                )
                            }
                        }
                    }
                }

                if (activeModel.entries.isEmpty()) {
                    item(key = "logcat_empty") {
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(VibraSettingsTokens.CardShape)
                                    .background(emptyCardFill, VibraSettingsTokens.CardShape)
                                    .then(
                                        if (emptyCardStroke.alpha > 0f) {
                                            Modifier.border(1.dp, emptyCardStroke, VibraSettingsTokens.CardShape)
                                        } else {
                                            Modifier
                                        },
                                    ).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.Search),
                                contentDescription = null,
                                tint = colors.muted,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = stringResource(R.string.no_logs),
                                style = VibraSettingsTokens.RowTitleStyle,
                                color = colors.accent,
                            )
                            Text(
                                text = stringResource(R.string.logs_empty_message),
                                style = VibraSettingsTokens.RowSubtitleStyle,
                                color = colors.muted,
                            )
                        }
                    }
                } else {
                    itemsIndexed(
                        items = activeModel.entries,
                        key = { _, entry -> entry.id },
                        contentType = { _, entry -> entry.level },
                    ) { _, entry ->
                        LogcatEntryRow(
                            entry = entry,
                            onCopy = viewModel::copy,
                            onToggleExpanded = viewModel::toggleExpanded,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun LogcatEntryRow(
    entry: LogcatUiEntry,
    onCopy: (String) -> Unit,
    onToggleExpanded: (String) -> Unit,
) {
    val colors = VibraTheme.colors
    val screenTint = LocalVibraContentSurfaceTint.current
    val cardFill = resolveContentGlassColor(colors.contentGlassFallback, screenTint)
    val cardStroke = resolveContentGlassStroke(colors.surfaceStroke, screenTint)
    val levelColor = entry.level.noirColor()
    val cardShape = VibraShapes.Medium

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(cardFill, cardShape)
                .then(
                    if (cardStroke.alpha > 0f) {
                        Modifier.border(1.dp, cardStroke, cardShape)
                    } else {
                        Modifier
                    },
                ).combinedClickable(
                    onClick = { onToggleExpanded(entry.id) },
                    onLongClick = { onCopy(entry.id) },
                    onLongClickLabel = stringResource(R.string.copy_log_entry),
                ).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(20.dp)
                        .clip(VibraShapes.ExtraSmall)
                        .background(levelColor.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = entry.level.label,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = levelColor,
                )
            }
            Text(
                text = entry.timestamp,
                style = VibraSettingsTokens.FooterNoteStyle.copy(fontFamily = FontFamily.Monospace),
                color = colors.secondary,
            )
            if (!entry.tag.isNullOrBlank()) {
                Text(
                    text = entry.tag,
                    style = VibraSettingsTokens.FooterNoteStyle,
                    color = levelColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = entry.message,
            style = VibraSettingsTokens.RowSubtitleStyle.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
            color = if (entry.level == LogcatLevel.ERROR) colors.danger else colors.accent.copy(alpha = 0.88f),
            maxLines = if (entry.isExpanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val LogcatLevel.labelResId: Int
    get() =
        when (this) {
            LogcatLevel.VERBOSE -> R.string.log_level_verbose
            LogcatLevel.DEBUG -> R.string.log_level_debug
            LogcatLevel.INFO -> R.string.log_level_info
            LogcatLevel.WARNING -> R.string.log_level_warning
            LogcatLevel.ERROR -> R.string.log_level_error
        }

@Composable
private fun LogcatLevel.noirColor(): Color {
    val colors = VibraTheme.colors
    return when (this) {
        LogcatLevel.VERBOSE -> colors.secondary
        LogcatLevel.DEBUG -> colors.muted
        LogcatLevel.INFO -> colors.accent
        LogcatLevel.WARNING -> colors.accent.copy(alpha = 0.90f)
        LogcatLevel.ERROR -> colors.danger
    }
}
