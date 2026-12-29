/*
 * Vibra (2026) — Sandboxed 120 Hz custom player menu overlay for Mochy DSL skins (`player.menu` & `menuStyle`).
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player.mochy

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.modules.mochy.skin.MochyButtonKind
import app.vibra.modules.mochy.skin.MochyConditionContext
import app.vibra.modules.mochy.skin.MochyConditionEvaluator
import app.vibra.modules.mochy.skin.MochyMenuStyle
import app.vibra.modules.mochy.skin.MochySkinBundleStore
import app.vibra.modules.mochy.skin.MochySkinDslParser
import app.vibra.modules.mochy.skin.MochySkinPlayer
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraIcons
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import java.io.File

private data class ResolvedMenuEntry(
    val label: String,
    @DrawableRes val iconRes: Int,
    val iconAssetPath: String? = null,
    val active: Boolean = false,
    val accent: Color? = null,
    val keepsOpen: Boolean = false,
    val onClick: () -> Unit,
)

private val TOGGLE_MENU_BUTTONS =
    setOf(
        MochyButtonKind.Like,
        MochyButtonKind.Shuffle,
        MochyButtonKind.Repeat,
        MochyButtonKind.PlayPause,
        MochyButtonKind.Library,
        MochyButtonKind.Download,
        MochyButtonKind.Pin,
        MochyButtonKind.FloatingLyrics,
    )

/**
 * Renders a Mochy DSL skin's declared `player.menu` + `menuStyle` (`pill`, `card`, `grid`, `stack`)
 * directly over the player OUTSIDE `ScaledContent(factor)`, with 120 Hz layer-only reveal,
 * multi-color gradient fills (`menuStyle.fill: ["#...", "#..."]`), Solar Icons, customisable
 * settings access, and guaranteed fallback to Vibra's native `PlayerMenu`.
 */
@Composable
internal fun MochyPlayerMenuOverlay(
    open: Boolean,
    player: MochySkinPlayer,
    hasSkinSettings: Boolean,
    bundleDirPath: String?,
    accentColor: Color,
    conditionCtx: MochyConditionContext,
    settings: Map<String, String>,
    snapshot: MochyRuntimeSnapshot,
    actions: MochySkinActions,
    onOpenNativeMenu: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()
    val haptics = rememberVibraHaptics()
    val style = player.menuStyle ?: MochyMenuStyle()
    val tones = remember(accentColor) { computeMochyStyleTones(accentColor) }
    val reveal = remember { Animatable(0f) }
    val revealSpec = Liquid.spatial<Float>(LiquidSpeed.Fast)

    LaunchedEffect(open, reducedMotion) {
        val target = if (open) 1f else 0f
        if (reducedMotion) {
            reveal.snapTo(target)
        } else {
            reveal.animateTo(target, revealSpec)
        }
    }

    val visible by remember(reveal) { derivedStateOf { open || reveal.value > 0.001f } }
    if (!visible) return

    val currentOnDismiss by rememberUpdatedState(onDismiss)

    BackHandler(enabled = open) {
        currentOnDismiss()
    }

    val defaultSurfaceFill =
        if (style.layout == "card" || style.layout == "grid") {
            Color(0xE618181C)
        } else {
            Color(0xD91E1E24)
        }
    val fillColors =
        remember(style.fillTokens, style.fillColorsArgb, style.fillArgb, accentColor, tones, settings, defaultSurfaceFill) {
            when {
                style.fillTokens.isNotEmpty() ->
                    style.fillTokens.mapNotNull { tok ->
                        resolveMochyColorWithTones(tok, null, accentColor, tones, settings)
                    }.ifEmpty { listOf(defaultSurfaceFill) }
                style.fillColorsArgb.isNotEmpty() -> style.fillColorsArgb.map(::Color)
                style.fillArgb != null -> listOf(Color(style.fillArgb))
                else -> listOf(defaultSurfaceFill)
            }
        }
    val activeFillColor =
        resolveMochyColorWithTones(style.activeFillToken, style.activeFillArgb, accentColor, tones, settings)
            ?: Color.White.copy(alpha = 0.32f)
    val inkColor =
        resolveMochyColorWithTones(style.inkToken, style.inkArgb, accentColor, tones, settings)
            ?: tones.ink
    val labelColor =
        resolveMochyColorWithTones(style.labelColorToken, style.labelColorArgb, accentColor, tones, settings)
            ?: inkColor
    val labelFillColor =
        resolveMochyColorWithTones(style.labelFillToken, style.labelFillArgb, accentColor, tones, settings)
    val strokeDp = (style.stroke ?: if (style.layout == "pill" || style.layout == "card" || style.layout == "grid") 1f else 0f).dp
    val strokeColor =
        resolveMochyColorWithTones(style.strokeColorToken, style.strokeColorArgb, accentColor, tones, settings)
            ?: Color.White.copy(alpha = 0.18f)
    val itemSizeDp = (style.itemSize ?: 42f).dp
    val gapDp = style.gap.dp

    val settingsFallbackTitle = stringResource(R.string.vibra_player_skin_menu_settings)
    val moreOptionsLabel = stringResource(R.string.vibra_player_skin_menu_more_options)
    val lyricsLabel = stringResource(R.string.vibra_lyrics)
    val queueLabel = stringResource(R.string.vibra_menu_queue)
    val shuffleLabel = stringResource(R.string.vibra_menu_shuffle)
    val repeatLabel =
        stringResource(
            when {
                snapshot.isRepeatOne -> R.string.vibra_repeat_one
                snapshot.isRepeatAll -> R.string.vibra_repeat_all
                else -> R.string.vibra_repeat_off
            },
        )

    val entries =
        remember(
            player.menu,
            player.customise,
            hasSkinSettings,
            accentColor,
            tones,
            conditionCtx,
            settings,
            snapshot.isShuffle,
            snapshot.isRepeatAll,
            snapshot.isRepeatOne,
            snapshot.isLiked,
            snapshot.inLibrary,
            snapshot.isDownloaded,
            style.showDefaults,
            actions,
            onOpenNativeMenu,
            settingsFallbackTitle,
            moreOptionsLabel,
            lyricsLabel,
            queueLabel,
            shuffleLabel,
            repeatLabel,
        ) {
            buildMenuEntries(
                player = player,
                hasSkinSettings = hasSkinSettings,
                accentColor = accentColor,
                tones = tones,
                conditionCtx = conditionCtx,
                settings = settings,
                snapshot = snapshot,
                showDefaults = style.showDefaults,
                actions = actions,
                haptics = haptics,
                onOpenNativeMenu = onOpenNativeMenu,
                onDismiss = onDismiss,
                settingsFallbackTitle = settingsFallbackTitle,
                moreOptionsLabel = moreOptionsLabel,
                lyricsLabel = lyricsLabel,
                queueLabel = queueLabel,
                shuffleLabel = shuffleLabel,
                repeatLabel = repeatLabel,
            )
        }

    val atStart = player.menuButtonSpec.side == "start"
    val buttonSizeDp = (player.menuButtonSpec.size ?: 36f).dp
    val edgeDp = 20.dp
    val anchorAlign =
        when {
            atStart && style.atBottom -> Alignment.BottomStart
            atStart -> Alignment.TopStart
            style.atBottom -> Alignment.BottomEnd
            else -> Alignment.TopEnd
        }
    val overlayPaneTitle = player.name.ifBlank { settingsFallbackTitle }

    Box(modifier = modifier.fillMaxSize().semantics { paneTitle = overlayPaneTitle }) {
        // Scrim: tap outside to dismiss + consume vertical drags so the underlying player sheet never moves.
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(Color.Black.copy(alpha = style.dim * reveal.value.coerceIn(0f, 1f)))
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { currentOnDismiss() }
                    }
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { change, _ -> change.consume() }
                    },
        )

        val anchorModifier =
            Modifier
                .align(anchorAlign)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(
                    start = if (atStart) 19.dp else 16.dp,
                    end = if (atStart) 16.dp else 19.dp,
                    top = if (style.atBottom) 16.dp else edgeDp + buttonSizeDp + gapDp,
                    bottom = if (style.atBottom) edgeDp + buttonSizeDp + gapDp else 16.dp,
                )

        when (style.layout) {
            "pill" ->
                MenuPillLayout(
                    entries = entries,
                    bundleDirPath = bundleDirPath,
                    reveal = reveal,
                    fillColors = fillColors,
                    activeFillColor = activeFillColor,
                    inkColor = inkColor,
                    labelColor = labelColor,
                    strokeDp = strokeDp,
                    strokeColor = strokeColor,
                    cornerDp = (style.corner ?: 50f).dp,
                    itemSizeDp = itemSizeDp,
                    gapDp = gapDp,
                    atBottom = style.atBottom,
                    atStart = atStart,
                    modifier = anchorModifier,
                )
            "card" ->
                MenuCardLayout(
                    entries = entries,
                    bundleDirPath = bundleDirPath,
                    reveal = reveal,
                    fillColors = fillColors,
                    activeFillColor = activeFillColor,
                    inkColor = inkColor,
                    labelColor = labelColor,
                    strokeDp = strokeDp,
                    strokeColor = strokeColor,
                    cornerDp = (style.corner ?: 22f).dp,
                    atBottom = style.atBottom,
                    atStart = atStart,
                    modifier = anchorModifier,
                )
            "grid" ->
                MenuGridLayout(
                    entries = entries,
                    bundleDirPath = bundleDirPath,
                    reveal = reveal,
                    fillColors = fillColors,
                    activeFillColor = activeFillColor,
                    inkColor = inkColor,
                    labelColor = labelColor,
                    strokeDp = strokeDp,
                    strokeColor = strokeColor,
                    cornerDp = (style.corner ?: 22f).dp,
                    columns = style.columns,
                    atBottom = style.atBottom,
                    atStart = atStart,
                    modifier = anchorModifier,
                )
            else ->
                MenuStackLayout(
                    entries = entries,
                    bundleDirPath = bundleDirPath,
                    reveal = reveal,
                    fillColors = fillColors,
                    activeFillColor = activeFillColor,
                    inkColor = inkColor,
                    labelColor = labelColor,
                    labelFillColor = labelFillColor,
                    strokeDp = strokeDp,
                    strokeColor = strokeColor,
                    cornerDp = style.corner?.dp,
                    itemSizeDp = itemSizeDp,
                    gapDp = gapDp,
                    atBottom = style.atBottom,
                    atStart = atStart,
                    modifier = anchorModifier,
                )
        }
    }
}

/**
 * 1:1 Mochy-Music standalone menu chevron trigger (`StyleKit.kt:625-680`, `SkinBubbleMenu.kt:169-185`).
 * Rendered OUTSIDE `ScaledContent(factor)` and above [MochyPlayerMenuOverlay]'s scrim so tapping
 * toggles the menu cleanly and rotates the chevron 180° in draw/layer phase at 120 Hz.
 */
@Composable
internal fun MochyMenuChevronButton(
    open: Boolean,
    player: MochySkinPlayer,
    bundleDirPath: String?,
    accentColor: Color,
    settings: Map<String, String>,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spec = player.menuButtonSpec
    if (spec.side == "hidden") return
    val style = player.menuStyle ?: MochyMenuStyle()
    val reducedMotion = rememberReducedMotion()
    val haptics = rememberVibraHaptics()
    val tones = remember(accentColor) { computeMochyStyleTones(accentColor) }
    val atStart = spec.side == "start"
    val atBottom = style.atBottom
    val sizeDp = (spec.size ?: 36f).dp
    val shape = remember(spec.corner) { spec.corner?.let { RoundedCornerShape(it.dp) } ?: CircleShape }
    val fillColor =
        resolveMochyColorWithTones(spec.fillToken, spec.fillArgb, accentColor, tones, settings)
            ?: tones.chip
    val inkColor =
        resolveMochyColorWithTones(spec.colorToken, spec.colorArgb, accentColor, tones, settings)
            ?: tones.ink
    val strokeDp = (spec.stroke ?: 0f).dp
    val strokeColor =
        resolveMochyColorWithTones(spec.strokeColorToken, spec.strokeColorArgb, accentColor, tones, settings)
            ?: Color.White.copy(alpha = 0.22f)

    val turn = remember { Animatable(if (open) 1f else 0f) }
    val turnSpec = Liquid.spatial<Float>(LiquidSpeed.Fast)
    LaunchedEffect(open, reducedMotion) {
        val target = if (open) 1f else 0f
        if (reducedMotion) turn.snapTo(target) else turn.animateTo(target, turnSpec)
    }

    val candidatePath =
        when {
            open && !spec.imageOpenPath.isNullOrBlank() -> spec.imageOpenPath
            !spec.imagePath.isNullOrBlank() -> spec.imagePath
            !style.triggerIconPath.isNullOrBlank() -> style.triggerIconPath
            else -> null
        }
    val hasExplicitMenuButtonImg = !spec.imagePath.isNullOrBlank() || !spec.imageOpenPath.isNullOrBlank()
    val shouldTurn = if (hasExplicitMenuButtonImg) spec.turns else (candidatePath == null)

    var resolvedFile by remember(bundleDirPath, candidatePath) { mutableStateOf<File?>(null) }
    LaunchedEffect(bundleDirPath, candidatePath) {
        resolvedFile =
            if (!bundleDirPath.isNullOrBlank() && !candidatePath.isNullOrBlank()) {
                withContext(Dispatchers.IO) {
                    MochySkinBundleStore.resolveAssetFile(File(bundleDirPath), candidatePath)
                }
            } else {
                null
            }
    }
    val file = resolvedFile
    val explicitImgTint =
        remember(spec.colorToken, spec.colorArgb, accentColor, tones, settings) {
            if (spec.colorToken != null || spec.colorArgb != null) {
                resolveMochyColorWithTones(spec.colorToken, spec.colorArgb, accentColor, tones, settings)
                    ?.let { ColorFilter.tint(it) }
            } else {
                null
            }
        }

    val anchorAlign =
        when {
            atStart && atBottom -> Alignment.BottomStart
            atStart -> Alignment.TopStart
            atBottom -> Alignment.BottomEnd
            else -> Alignment.TopEnd
        }

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier =
                Modifier
                    .align(anchorAlign)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(
                        start = if (atStart) 22.dp else 0.dp,
                        end = if (atStart) 0.dp else 22.dp,
                        top = if (atBottom) 0.dp else 20.dp,
                        bottom = if (atBottom) 20.dp else 0.dp,
                    )
                    .size(sizeDp)
                    .graphicsLayer {
                        if (shouldTurn) {
                            rotationZ = (if (!atBottom && file == null) 180f else 0f) + turn.value * 180f
                        }
                    }
                    .clip(shape)
                    .then(if (fillColor.alpha > 0.004f) Modifier.background(fillColor, shape) else Modifier)
                    .then(if (strokeDp.value > 0.1f) Modifier.border(strokeDp, strokeColor, shape) else Modifier)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = {
                            haptics.press()
                            onToggle(!open)
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            if (file != null) {
                val context = LocalContext.current
                AsyncImage(
                    model = remember(file) { ImageRequest.Builder(context).data(file).size(192, 192).build() },
                    contentDescription = stringResource(R.string.vibra_player_skin_menu_more_options),
                    contentScale = ContentScale.Fit,
                    colorFilter = explicitImgTint,
                    modifier = Modifier.size(sizeDp * spec.imageScale),
                )
            } else {
                Icon(
                    painter = painterResource(VibraIcons.ChevronUp),
                    contentDescription = stringResource(R.string.vibra_player_skin_menu_more_options),
                    tint = inkColor,
                    modifier = Modifier.size(sizeDp * 0.5f),
                )
            }
        }
    }
}

private fun buildMenuEntries(
    player: MochySkinPlayer,
    hasSkinSettings: Boolean,
    accentColor: Color,
    tones: MochyStyleTones,
    conditionCtx: MochyConditionContext,
    settings: Map<String, String>,
    snapshot: MochyRuntimeSnapshot,
    showDefaults: Boolean,
    actions: MochySkinActions,
    haptics: app.vibra.ui.haptics.VibraHaptics,
    onOpenNativeMenu: () -> Unit,
    onDismiss: () -> Unit,
    settingsFallbackTitle: String,
    moreOptionsLabel: String,
    lyricsLabel: String,
    queueLabel: String,
    shuffleLabel: String,
    repeatLabel: String,
): List<ResolvedMenuEntry> {
    val out = ArrayList<ResolvedMenuEntry>(player.menu.size + 6)
    val visibleCustom = player.menu.filter { MochyConditionEvaluator.evaluate(it.whenExpr, conditionCtx) }
    val hasCustomiseItem =
        visibleCustom.any { item ->
            val kind = MochySkinDslParser.resolveButtonKind(item.action ?: item.sheet)
            kind == MochyButtonKind.Customise || kind == MochyButtonKind.EditPlayer || !item.page.isNullOrBlank()
        }

    if ((player.customise != null || hasSkinSettings) && !hasCustomiseItem) {
        val customTitle =
            player.customise?.title?.takeIf { it.isNotBlank() }
                ?: settingsFallbackTitle
        out +=
            ResolvedMenuEntry(
                label = customTitle,
                iconRes = VibraIcons.Tuning,
                onClick = {
                    onDismiss()
                    haptics.press()
                    actions.onCustomise()
                },
            )
    }

    for (item in visibleCustom) {
        val active =
            isMochyTargetActive(
                action = item.action,
                sheet = item.sheet,
                toggleSetting = item.toggleSetting,
                setFieldKey = item.setFieldKey,
                setFieldValue = item.setFieldValue,
                snapshot = snapshot,
                settings = settings,
            )
        val btnKind = MochySkinDslParser.resolveButtonKind(item.action)
        val keepsOpen =
            btnKind in TOGGLE_MENU_BUTTONS ||
                !item.toggleSetting.isNullOrBlank() ||
                !item.setFieldKey.isNullOrBlank()
        val iconRes =
            solarIconForTarget(
                action = item.action,
                sheet = item.sheet,
                page = item.page,
                openSheet = item.openSheet,
                toggleSetting = item.toggleSetting,
                setFieldKey = item.setFieldKey,
                active = active,
                isRepeatOne = snapshot.isRepeatOne,
            )
        val resolvedItemAccent =
            resolveMochyColorWithTones(item.accentToken, item.accentArgb, accentColor, tones, settings)
        out +=
            ResolvedMenuEntry(
                label = item.title,
                iconRes = iconRes,
                iconAssetPath = item.iconPath,
                active = active,
                accent = resolvedItemAccent,
                keepsOpen = keepsOpen,
                onClick = {
                    if (!keepsOpen) onDismiss()
                    dispatchMochyInteraction(
                        action = item.action,
                        sheet = item.sheet,
                        page = item.page,
                        openSheet = item.openSheet,
                        toggleSetting = item.toggleSetting,
                        setFieldKey = item.setFieldKey,
                        setFieldValue = item.setFieldValue,
                        actions = actions,
                        haptics = haptics,
                    )
                },
            )
    }

    if (showDefaults) {
        out +=
            ResolvedMenuEntry(
                label = lyricsLabel,
                iconRes = VibraIcons.LyricsBubble,
                onClick = {
                    onDismiss()
                    haptics.press()
                    actions.onLyrics()
                },
            )
        out +=
            ResolvedMenuEntry(
                label = queueLabel,
                iconRes = VibraIcons.Queue,
                onClick = {
                    onDismiss()
                    haptics.press()
                    actions.onQueue()
                },
            )
        out +=
            ResolvedMenuEntry(
                label = shuffleLabel,
                iconRes = VibraIcons.Shuffle,
                active = snapshot.isShuffle,
                keepsOpen = true,
                onClick = {
                    haptics.tick()
                    actions.onShuffle()
                },
            )
        out +=
            ResolvedMenuEntry(
                label = repeatLabel,
                iconRes = if (snapshot.isRepeatOne) VibraIcons.RepeatOne else VibraIcons.Repeat,
                active = snapshot.isRepeatAll || snapshot.isRepeatOne,
                keepsOpen = true,
                onClick = {
                    haptics.tick()
                    actions.onRepeat()
                },
            )
    }

    // Always keep Vibra's native PlayerMenu reachable so no skin can trap the user.
    out +=
        ResolvedMenuEntry(
            label = moreOptionsLabel,
            iconRes = VibraIcons.MenuDots,
            onClick = {
                onDismiss()
                haptics.press()
                onOpenNativeMenu()
            },
        )
    return out
}

@Composable
private fun MenuPillLayout(
    entries: List<ResolvedMenuEntry>,
    bundleDirPath: String?,
    reveal: Animatable<Float, *>,
    fillColors: List<Color>,
    activeFillColor: Color,
    inkColor: Color,
    labelColor: Color,
    strokeDp: Dp,
    strokeColor: Color,
    cornerDp: Dp,
    itemSizeDp: Dp,
    gapDp: Dp,
    atBottom: Boolean,
    atStart: Boolean,
    modifier: Modifier,
) {
    val shape = remember(cornerDp) { RoundedCornerShape(cornerDp) }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState(), reverseScrolling = atBottom),
        horizontalAlignment = if (atStart) Alignment.Start else Alignment.End,
        verticalArrangement = Arrangement.spacedBy(gapDp),
    ) {
        entries.forEachIndexed { index, entry ->
            val order = if (atBottom) entries.lastIndex - index else index
            val surfaceColors = if (entry.active) listOf(entry.accent ?: activeFillColor) else fillColors
            MenuItemSurface(
                shape = shape,
                fillColors = surfaceColors,
                strokeDp = strokeDp,
                strokeColor = strokeColor,
                onClick = entry.onClick,
                modifier =
                    Modifier
                        .heightIn(min = itemSizeDp)
                        .graphicsLayer {
                            val stagger = (order * 0.06f).coerceAtMost(0.45f)
                            val p = ((reveal.value - stagger) / (1f - stagger)).coerceIn(0f, 1.15f)
                            alpha = p.coerceIn(0f, 1f)
                            translationY = (1f - p) * 18.dp.toPx() * if (atBottom) 1f else -1f
                            val s = 0.84f + 0.16f * p
                            scaleX = s
                            scaleY = s
                            transformOrigin = TransformOrigin(if (atStart) 0f else 1f, 0.5f)
                        },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    if (atStart) {
                        MenuEntryGlyph(
                            entry = entry,
                            bundleDirPath = bundleDirPath,
                            tint = entry.accent?.takeIf { !entry.active } ?: inkColor,
                            size = 18.dp,
                        )
                    }
                    Text(
                        text = entry.label,
                        color = labelColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!atStart) {
                        MenuEntryGlyph(
                            entry = entry,
                            bundleDirPath = bundleDirPath,
                            tint = entry.accent?.takeIf { !entry.active } ?: inkColor,
                            size = 18.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuStackLayout(
    entries: List<ResolvedMenuEntry>,
    bundleDirPath: String?,
    reveal: Animatable<Float, *>,
    fillColors: List<Color>,
    activeFillColor: Color,
    inkColor: Color,
    labelColor: Color,
    labelFillColor: Color?,
    strokeDp: Dp,
    strokeColor: Color,
    cornerDp: Dp?,
    itemSizeDp: Dp,
    gapDp: Dp,
    atBottom: Boolean,
    atStart: Boolean,
    modifier: Modifier,
) {
    val bubbleShape: Shape = remember(cornerDp) { cornerDp?.let { RoundedCornerShape(it) } ?: CircleShape }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState(), reverseScrolling = atBottom),
        horizontalAlignment = if (atStart) Alignment.Start else Alignment.End,
        verticalArrangement = Arrangement.spacedBy(gapDp),
    ) {
        entries.forEachIndexed { index, entry ->
            val order = if (atBottom) entries.lastIndex - index else index
            val surfaceColors = if (entry.active) listOf(entry.accent ?: activeFillColor) else fillColors
            val labelMod =
                if (labelFillColor != null && labelFillColor.alpha > 0.004f) {
                    Modifier
                        .clip(CircleShape)
                        .background(labelFillColor, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                } else {
                    Modifier
                }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier =
                    Modifier.graphicsLayer {
                        val stagger = (order * 0.06f).coerceAtMost(0.45f)
                        val p = ((reveal.value - stagger) / (1f - stagger)).coerceIn(0f, 1.15f)
                        alpha = p.coerceIn(0f, 1f)
                        translationY = (1f - p) * 20.dp.toPx() * if (atBottom) 1f else -1f
                        val s = 0.80f + 0.20f * p
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(if (atStart) 0f else 1f, 0.5f)
                    },
            ) {
                if (!atStart) {
                    Text(
                        text = entry.label,
                        color = labelColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = labelMod,
                    )
                }
                MenuItemSurface(
                    shape = bubbleShape,
                    fillColors = surfaceColors,
                    strokeDp = strokeDp,
                    strokeColor = strokeColor,
                    onClick = entry.onClick,
                    modifier = Modifier.size(itemSizeDp),
                ) {
                    MenuEntryGlyph(
                        entry = entry,
                        bundleDirPath = bundleDirPath,
                        tint = entry.accent?.takeIf { !entry.active } ?: inkColor,
                        size = itemSizeDp * 0.48f,
                    )
                }
                if (atStart) {
                    Text(
                        text = entry.label,
                        color = labelColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = labelMod,
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuCardLayout(
    entries: List<ResolvedMenuEntry>,
    bundleDirPath: String?,
    reveal: Animatable<Float, *>,
    fillColors: List<Color>,
    activeFillColor: Color,
    inkColor: Color,
    labelColor: Color,
    strokeDp: Dp,
    strokeColor: Color,
    cornerDp: Dp,
    atBottom: Boolean,
    atStart: Boolean,
    modifier: Modifier,
) {
    val shape = remember(cornerDp) { RoundedCornerShape(cornerDp) }
    val rowShape = remember { RoundedCornerShape(14.dp) }
    MenuItemSurface(
        shape = shape,
        fillColors = fillColors,
        strokeDp = strokeDp,
        strokeColor = strokeColor,
        onClick = null,
        modifier =
            modifier
                .widthIn(min = 210.dp, max = 276.dp)
                .graphicsLayer {
                    val p = reveal.value.coerceIn(0f, 1.12f)
                    alpha = p.coerceIn(0f, 1f)
                    val s = 0.85f + 0.15f * p
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(if (atStart) 0f else 1f, if (atBottom) 1f else 0f)
                },
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (entry in entries) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(if (entry.active) (entry.accent ?: activeFillColor).copy(alpha = 0.28f) else Color.Transparent)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = entry.onClick,
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    MenuEntryGlyph(
                        entry = entry,
                        bundleDirPath = bundleDirPath,
                        tint = entry.accent ?: inkColor,
                        size = 20.dp,
                    )
                    Text(
                        text = entry.label,
                        color = labelColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuGridLayout(
    entries: List<ResolvedMenuEntry>,
    bundleDirPath: String?,
    reveal: Animatable<Float, *>,
    fillColors: List<Color>,
    activeFillColor: Color,
    inkColor: Color,
    labelColor: Color,
    strokeDp: Dp,
    strokeColor: Color,
    cornerDp: Dp,
    columns: Int,
    atBottom: Boolean,
    atStart: Boolean,
    modifier: Modifier,
) {
    val shape = remember(cornerDp) { RoundedCornerShape(cornerDp) }
    val tileShape = remember { RoundedCornerShape(16.dp) }
    val cols = columns.coerceIn(2, 3)
    MenuItemSurface(
        shape = shape,
        fillColors = fillColors,
        strokeDp = strokeDp,
        strokeColor = strokeColor,
        onClick = null,
        modifier =
            modifier
                .widthIn(min = 220.dp, max = 300.dp)
                .graphicsLayer {
                    val p = reveal.value.coerceIn(0f, 1.12f)
                    alpha = p.coerceIn(0f, 1f)
                    val s = 0.85f + 0.15f * p
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(if (atStart) 0f else 1f, if (atBottom) 1f else 0f)
                },
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (row in entries.chunked(cols)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (entry in row) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .clip(tileShape)
                                    .background(if (entry.active) (entry.accent ?: activeFillColor).copy(alpha = 0.34f) else Color.White.copy(alpha = 0.08f))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = entry.onClick,
                                    )
                                    .padding(horizontal = 8.dp, vertical = 12.dp),
                        ) {
                            MenuEntryGlyph(
                                entry = entry,
                                bundleDirPath = bundleDirPath,
                                tint = entry.accent ?: inkColor,
                                size = 22.dp,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = entry.label,
                                color = labelColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun MenuItemSurface(
    shape: Shape,
    fillColors: List<Color>,
    strokeDp: Dp,
    strokeColor: Color,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val brush =
        remember(fillColors) {
            if (fillColors.size >= 2) {
                Brush.horizontalGradient(fillColors)
            } else {
                SolidColor(fillColors.firstOrNull() ?: Color(0xE618181C))
            }
        }
    Box(
        modifier =
            modifier
                .clip(shape)
                .background(brush, shape)
                .then(if (strokeDp.value > 0.1f) Modifier.border(strokeDp, strokeColor, shape) else Modifier)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = onClick,
                        )
                    } else {
                        Modifier
                    },
                ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun MenuEntryGlyph(
    entry: ResolvedMenuEntry,
    bundleDirPath: String?,
    tint: Color,
    size: Dp,
) {
    val assetRel = entry.iconAssetPath
    if (assetRel != null && !bundleDirPath.isNullOrBlank()) {
        var resolvedFile by remember(bundleDirPath, assetRel) { mutableStateOf<File?>(null) }
        LaunchedEffect(bundleDirPath, assetRel) {
            resolvedFile =
                withContext(Dispatchers.IO) {
                    MochySkinBundleStore.resolveAssetFile(File(bundleDirPath), assetRel)
                }
        }
        val file = resolvedFile
        if (file != null) {
            val context = LocalContext.current
            AsyncImage(
                model = remember(file) { ImageRequest.Builder(context).data(file).build() },
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(size),
            )
            return
        }
    }
    Icon(
        painter = painterResource(entry.iconRes),
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(size),
    )
}
