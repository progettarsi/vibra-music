/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.theme.VibraNoir

/**
 * Shared visual tokens for Vibra's bottom-anchored Noir glass dialogs & action sheets.
 *
 * Strictly obeys concentric corner geometry (`DESIGN.md` + `VibraRounding`):
 *   - Outer shell radius = `sectionRadius + ShellInset` (`22 + 16 = 38 dp` in Classic, scaled
 *     adaptively via [LocalVibraRadii]).
 *   - Inner sections & quick tiles sit `ShellInset` (`16 dp`) from the shell perimeter, so their
 *     radius is `concentric(shellRadius, ShellInset)` (`22 dp` = `VibraDimens.GlassRadius`).
 *   - Inner rows sit `6 dp` inside a section -> `concentric(sectionRadius, 6 dp)` (`16 dp`).
 *   - Footer pills are `46 dp` tall (`23 dp` radius) + `16 dp` inset ≈ `39 dp` matching the shell.
 */
object VibraDialogTokens {
    val ShellInset: Dp = 16.dp
    val ShellHorizontalPadding: Dp = ShellInset
    val ShellBottomPadding: Dp = ShellInset
    val SectionGap: Dp = 10.dp
    val RowInset: Dp = 6.dp
    val QuickTileMinHeight: Dp = 76.dp
    val RowMinHeight: Dp = 50.dp
    val FooterButtonHeight: Dp = 46.dp
    const val InitialHeightFraction: Float = 0.66f
    const val ExpandedHeightFraction: Float = 0.88f

    val SectionRadius: Dp
        @Composable get() = app.vibra.ui.theme.LocalVibraRadii.current.glassCard

    val ShellRadius: Dp
        @Composable get() = SectionRadius + ShellInset

    val QuickTileRadius: Dp
        @Composable get() = SectionRadius

    val RowRadius: Dp
        @Composable get() = concentric(SectionRadius, RowInset)

    val BadgeRadius: Dp
        @Composable get() = concentric(ShellRadius, ShellInset + 4.dp).coerceAtLeast(14.dp)

    val ShellShape: Shape
        @Composable get() {
            val r = ShellRadius
            return remember(r) { app.vibra.ui.theme.SmoothCornerShape(r) }
        }

    val SectionShape: Shape
        @Composable get() {
            val r = SectionRadius
            return remember(r) { app.vibra.ui.theme.SmoothCornerShape(r) }
        }

    val QuickTileShape: Shape
        @Composable get() {
            val r = QuickTileRadius
            return remember(r) { app.vibra.ui.theme.SmoothCornerShape(r) }
        }

    val RowShape: Shape
        @Composable get() {
            val r = RowRadius
            return remember(r) { app.vibra.ui.theme.SmoothCornerShape(r) }
        }

    val BadgeShape: Shape
        @Composable get() {
            val r = BadgeRadius
            return remember(r) { app.vibra.ui.theme.SmoothCornerShape(r) }
        }
}

/**
 * Unified outer popup shell for all Vibra dialogs and sheets.
 *
 * - Renders `VibraNoir.Surface` + stacked `vibraGlassSurface` (`14 + 20 = 34 dp` over scrim) +
 *   classic `1 dp` `VibraNoir.SurfaceStroke` + `Level3` outer shadow.
 * - Provides [ProvideVibraBlurStack] so nested [VibraDialogSection], [VibraDialogQuickActionTile],
 *   and secondary pill controls stack blur (`44 dp`) and dark opacity seamlessly in ONE GPU pass.
 * - Handles interactive downward drag-to-dismiss and upward drag/scroll expansion for tall popups
 *   (revealing hidden lower content and centering the expanded sheet in the viewport).
 */
@Composable
fun VibraDialogSheet(
    modifier: Modifier = Modifier,
    showDragHandle: Boolean = true,
    openExpanded: Boolean = false,
    contentPadding: PaddingValues =
        PaddingValues(
            start = VibraDialogTokens.ShellHorizontalPadding,
            end = VibraDialogTokens.ShellHorizontalPadding,
            top = 0.dp,
            bottom = VibraDialogTokens.ShellBottomPadding,
        ),
    content: @Composable ColumnScope.() -> Unit,
) {
    val controller = LocalVibraModalSheetController.current
    val density = LocalDensity.current
    val windowHeightPx = LocalWindowInfo.current.containerSize.height
    val windowHeightDp = with(density) { windowHeightPx.toDp() }
    val initialMaxHeight = (windowHeightDp * VibraDialogTokens.InitialHeightFraction).coerceAtLeast(320.dp)
    val expandedMaxHeight = (windowHeightDp * VibraDialogTokens.ExpandedHeightFraction).coerceAtLeast(initialMaxHeight)

    var contentHeightPx by remember { mutableIntStateOf(0) }
    val initialMaxHeightPx = with(density) { initialMaxHeight.toPx() }
    val isTall = contentHeightPx > 0 && contentHeightPx >= (initialMaxHeightPx - 12f)
    androidx.compose.runtime.SideEffect {
        if (controller != null) {
            if (controller.canExpand != isTall) {
                controller.canExpand = isTall
            }
            if (openExpanded && !controller.isExpanded) {
                controller.expand()
            }
        }
    }

    val targetMaxHeight =
        if (openExpanded || controller?.isExpanded == true) expandedMaxHeight else initialMaxHeight
    val expandSpec = VibraMotion.expand<Dp>()
    val heightAnim = remember { Animatable(targetMaxHeight, Dp.VectorConverter) }
    LaunchedEffect(targetMaxHeight) {
        if (heightAnim.targetValue != targetMaxHeight) {
            heightAnim.animateTo(targetMaxHeight, expandSpec)
        }
    }
    val animatedMaxHeight = heightAnim.value
    val isAnimatingHeight =
        heightAnim.isRunning || kotlin.math.abs(animatedMaxHeight.value - targetMaxHeight.value) > 0.5f

    // Nested scroll bridge: scrolling upward in a tall list expands/centers the sheet;
    // pulling down at the top of a list drags to dismiss cleanly.
    val nestedScrollConnection =
        remember(controller) {
            object : NestedScrollConnection {
                override fun onPreScroll(
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    val ctrl = controller ?: return Offset.Zero
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    if (available.y < 0f && ctrl.canExpand && !ctrl.isExpanded) {
                        ctrl.expand()
                        return Offset.Zero
                    }
                    if (available.y < 0f && ctrl.dragOffsetY.value > 0f) {
                        ctrl.onDragDelta(available.y)
                        return Offset(0f, available.y)
                    }
                    return Offset.Zero
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    val ctrl = controller ?: return Offset.Zero
                    if (source == NestedScrollSource.UserInput && available.y > 0f) {
                        ctrl.onDragDelta(available.y)
                        return Offset(0f, available.y)
                    }
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    val ctrl = controller ?: return Velocity.Zero
                    if (ctrl.dragOffsetY.value > 0f) {
                        ctrl.onDragEnd(available.y)
                        return available
                    }
                    return Velocity.Zero
                }
            }
        }

    val morphShellActive = LocalVibraModalMorphShellActive.current
    val shape = VibraDialogTokens.ShellShape
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(max = animatedMaxHeight)
                .then(
                    if (morphShellActive) {
                        Modifier
                    } else {
                        Modifier
                            .vibraOuterShadow(VibraElevation.Level3, shape, isMorphing = isAnimatingHeight)
                            .vibraGlassSurface(
                                shape = shape,
                                blurRadius = VibraBlurTokens.SurfaceBlur,
                            )
                    },
                )
                .nestedScroll(nestedScrollConnection)
                .onSizeChanged { contentHeightPx = it.height },
    ) {
        if (showDragHandle) {
            VibraDialogDragHandle(controller = controller)
        } else {
            Spacer(Modifier.height(VibraDialogTokens.ShellHorizontalPadding))
        }

        ProvideVibraBlurStack(
            addedBlur = VibraBlurTokens.SurfaceBlur,
            addedTint = VibraNoir.Surface,
        ) {
            val baseShapes = MaterialTheme.shapes
            val rowRadius = VibraDialogTokens.RowRadius
            val sectionRadius = VibraDialogTokens.SectionRadius
            val dialogShapes =
                remember(baseShapes, rowRadius, sectionRadius) {
                    val rowSmooth = app.vibra.ui.theme.SmoothCornerShape(rowRadius)
                    val sectionSmooth = app.vibra.ui.theme.SmoothCornerShape(sectionRadius)
                    baseShapes.copy(
                        extraSmall = rowSmooth,
                        small = rowSmooth,
                        medium = sectionSmooth,
                    )
                }
            MaterialTheme(shapes = dialogShapes) {
                CompositionLocalProvider(LocalContentColor provides VibraNoir.Accent) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(contentPadding),
                        content = content,
                    )
                }
            }
        }
    }
}

/**
 * Hardware-light fading scroll mask (`BlendMode.DstIn` on an offscreen layer) that dissolves
 * scrolled list edges smoothly into the live blurred glass behind them — zero hard clipping and
 * zero extra Haze blur passes.
 */
fun Modifier.vibraScrollEdgeFade(
    canScrollBackward: Boolean,
    canScrollForward: Boolean,
    fadeHeight: Dp = 32.dp,
): Modifier = composed {
    val topAlphaState =
        animateFloatAsState(
            targetValue = if (canScrollBackward) 1f else 0f,
            animationSpec = VibraMotion.screen(),
            label = "dialogScrollTopFade",
        )
    val bottomAlphaState =
        animateFloatAsState(
            targetValue = if (canScrollForward) 1f else 0f,
            animationSpec = VibraMotion.screen(),
            label = "dialogScrollBottomFade",
        )
    val hasFade by remember {
        derivedStateOf { topAlphaState.value > 0.01f || bottomAlphaState.value > 0.01f }
    }
    if (!hasFade) {
        this
    } else {
        this
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val fadePx = fadeHeight.toPx().coerceAtMost(size.height * 0.35f)
                val topBrush =
                    if (fadePx > 0f) {
                        Brush.verticalGradient(
                            colors = listOf(Color.Black, Color.Transparent),
                            startY = 0f,
                            endY = fadePx,
                        )
                    } else {
                        null
                    }
                val bottomStartY = size.height - fadePx
                val bottomBrush =
                    if (fadePx > 0f) {
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black),
                            startY = bottomStartY,
                            endY = size.height,
                        )
                    } else {
                        null
                    }
                val fadeSize = Size(size.width, fadePx)
                val bottomTopLeft = Offset(0f, bottomStartY)
                onDrawWithContent {
                    drawContent()
                    if (topBrush == null || bottomBrush == null) return@onDrawWithContent
                    val topAlpha = topAlphaState.value
                    if (topAlpha > 0.01f) {
                        drawRect(
                            brush = topBrush,
                            topLeft = Offset.Zero,
                            size = fadeSize,
                            alpha = topAlpha,
                            blendMode = BlendMode.DstOut,
                        )
                    }
                    val bottomAlpha = bottomAlphaState.value
                    if (bottomAlpha > 0.01f) {
                        drawRect(
                            brush = bottomBrush,
                            topLeft = bottomTopLeft,
                            size = fadeSize,
                            alpha = bottomAlpha,
                            blendMode = BlendMode.DstOut,
                        )
                    }
                }
            }
    }
}

@Composable
private fun VibraDialogDragHandle(controller: VibraModalSheetController?) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .pointerInput(controller) {
                    if (controller == null) return@pointerInput
                    val tracker = VelocityTracker()
                    detectVerticalDragGestures(
                        onDragStart = { tracker.resetTracking() },
                        onDragCancel = { controller.onDragEnd(0f) },
                        onDragEnd = {
                            val vy = tracker.calculateVelocity().y
                            controller.onDragEnd(vy)
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            controller.onDragDelta(dragAmount)
                        },
                    )
                }
                .padding(top = 7.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(width = 36.dp, height = 3.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.24f)),
        )
    }
}

/**
 * Inner grouped surface inside [VibraDialogSheet].
 * Automatically stacks blur (`34 + 20 -> 44 dp`) and dark opacity (`SrcOver`) over the dialog
 * shell in ONE GPU pass, bordered by the signature `1 dp` `VibraNoir.SurfaceStroke`.
 *
 * Set [useRealBlur] = `false` ONLY when placed inside a virtualized `LazyColumn` item to obey
 * `DESIGN.md §7` (never apply live blur per-row).
 */
@Composable
fun VibraDialogSection(
    modifier: Modifier = Modifier,
    shape: Shape = VibraDialogTokens.SectionShape,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    strokeColor: Color = VibraNoir.SurfaceStroke,
    useRealBlur: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val surfaceMod =
        if (useRealBlur) {
            Modifier.vibraGlassSurface(
                shape = shape,
                blurRadius = VibraBlurTokens.SurfaceBlur,
                tint = VibraNoir.Surface,
                strokeColor = strokeColor,
            )
        } else {
            Modifier.vibraGlassCard(
                shape = shape,
                fill = VibraNoir.Surface,
                stroke = strokeColor,
            )
        }
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .then(surfaceMod)
                .padding(contentPadding),
    ) {
        CompositionLocalProvider(LocalContentColor provides VibraNoir.Accent) {
            content()
        }
    }
}

/**
 * Standard header block for icon + title + optional subtitle + optional trailing slot (switch,
 * counter badge, duration). Keeps low visual weight and instant scannability.
 */
@Composable
fun VibraDialogHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes iconRes: Int? = null,
    iconContent: (@Composable () -> Unit)? = null,
    iconTint: Color = VibraNoir.Accent,
    iconContainerColor: Color = VibraNoir.BadgeFill,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (iconRes != null || iconContent != null) {
            val badgeShape = VibraDialogTokens.BadgeShape
            Box(
                modifier =
                    Modifier
                        .size(46.dp)
                        .clip(badgeShape)
                        .background(iconContainerColor)
                        .border(1.dp, VibraNoir.SurfaceStroke, badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides iconTint) {
                    if (iconContent != null) {
                        iconContent()
                    } else if (iconRes != null) {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 23.sp),
                fontWeight = FontWeight.SemiBold,
                color = VibraNoir.Accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = VibraNoir.Secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke()
    }
}

/**
 * Media header block for Song / Album / Artist / Playlist dialogs and menus:
 * artwork thumbnail + title + metadata subtitle + optional trailing action/duration.
 */
@Composable
fun VibraDialogMediaHeader(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    modifier: Modifier = Modifier,
    artworkSize: Dp = 56.dp,
    artworkShape: Shape = VibraDialogTokens.BadgeShape,
    onArtworkClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VibraArtwork(
            url = artworkUrl,
            contentDescription = null,
            shape = artworkShape,
            modifier =
                Modifier
                    .size(artworkSize)
                    .border(1.dp, VibraNoir.SurfaceStroke, artworkShape)
                    .then(
                        if (onArtworkClick != null) {
                            Modifier.clickable(role = Role.Button, onClick = onArtworkClick)
                        } else {
                            Modifier
                        },
                    ),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, lineHeight = 22.sp),
                fontWeight = FontWeight.SemiBold,
                color = VibraNoir.Accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = VibraNoir.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke()
    }
}

/**
 * Large, thumb-friendly quick-action tile placed right below the dialog's primary header.
 * Stacks blur (`44 dp`) and dark opacity over the shell so each tile reads as a distinct glass
 * key with crisp hierarchy, spring press bounce, and semantic haptic response.
 */
@Composable
fun VibraDialogQuickActionTile(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null,
    @DrawableRes iconRes: Int? = null,
    selected: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = VibraMotion.press(),
        label = "dialogQuickTileScale",
    )
    val contentColor by animateColorAsState(
        targetValue =
            when {
                !enabled -> VibraNoir.Secondary.copy(alpha = 0.45f)
                selected -> VibraNoir.OnAccent
                destructive -> VibraNoir.Danger
                else -> VibraNoir.Accent
            },
        animationSpec = VibraMotion.screen(),
        label = "dialogQuickTileContent",
    )

    val shape = VibraDialogTokens.QuickTileShape
    val surfaceMod =
        when {
            selected ->
                Modifier
                    .clip(shape)
                    .background(VibraNoir.Accent, shape)

            destructive ->
                Modifier
                    .vibraGlassSurface(
                        shape = shape,
                        blurRadius = VibraBlurTokens.SurfaceBlur,
                        tint = if (pressed) VibraNoir.DangerContainer.copy(alpha = 0.34f) else VibraNoir.DangerContainer,
                        strokeColor = VibraNoir.Danger.copy(alpha = 0.28f),
                    )

            else ->
                Modifier.vibraGlassSurface(
                    shape = shape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = if (pressed) VibraNoir.TappedSurface else VibraNoir.Surface,
                    strokeColor = VibraNoir.SurfaceStroke,
                )
        }

    Column(
        modifier =
            modifier
                .height(VibraDialogTokens.QuickTileMinHeight)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .then(surfaceMod)
                .semantics { this.semanticsSelected = selected }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = label,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                )
                .padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                when {
                    icon != null -> icon()
                    iconRes != null ->
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(22.dp),
                        )
                }
            }
            Text(
                text = label,
                style =
                    MaterialTheme.typography.labelMedium.copy(
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        letterSpacing = (-0.1).sp,
                    ),
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Clean option row meant to live inside a [VibraDialogSection].
 * Zero per-row Haze blur (inherits the parent section's stacked blur).
 */
@Composable
fun VibraDialogOptionRow(
    title: String,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes iconRes: Int? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val titleColor =
        when {
            !enabled -> VibraNoir.Secondary.copy(alpha = 0.5f)
            destructive -> VibraNoir.Danger
            else -> VibraNoir.Accent
        }
    val iconColor =
        when {
            !enabled -> VibraNoir.Secondary.copy(alpha = 0.45f)
            destructive -> VibraNoir.Danger
            else -> VibraNoir.Muted
        }
    val pressBg =
        when {
            !pressed -> Color.Transparent
            destructive -> VibraNoir.DangerContainer
            else -> Color.White.copy(alpha = 0.06f)
        }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = VibraDialogTokens.RowInset, vertical = 2.dp)
                .clip(VibraDialogTokens.RowShape)
                .background(pressBg)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            enabled = enabled,
                            role = Role.Button,
                            onClick = {
                                haptics.press()
                                onClick()
                            },
                        )
                    } else {
                        Modifier
                    },
                )
                .heightIn(min = VibraDialogTokens.RowMinHeight)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leading != null) {
            CompositionLocalProvider(LocalContentColor provides iconColor) {
                leading()
            }
        } else if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp),
                fontWeight = FontWeight.Medium,
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
                    color = VibraNoir.Secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke()
    }
}

/** Subtle inset hairline divider inside a [VibraDialogSection]. */
@Composable
fun VibraDialogDivider(
    modifier: Modifier = Modifier,
    startIndent: Dp = 16.dp,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = startIndent, end = 16.dp)
                .height(1.dp)
                .background(VibraNoir.HairlineDivider),
    )
}

/** Small pill badge / counter used in headers and navigation rows (e.g. "Artist", "Album", "3 lines"). */
@Composable
fun VibraDialogPillBadge(
    label: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val haptics = rememberVibraHaptics()
    val bg = if (emphasized) VibraNoir.Accent else Color.White.copy(alpha = 0.09f)
    val textColor = if (emphasized) VibraNoir.OnAccent else VibraNoir.Accent
    val stroke = if (emphasized) Color.Transparent else VibraNoir.SurfaceStroke
    Box(
        modifier =
            modifier
                .clip(CircleShape)
                .background(bg, CircleShape)
                .border(1.dp, stroke, CircleShape)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(role = Role.Button) {
                            haptics.press()
                            onClick()
                        }
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
        )
    }
}

/**
 * Unified pill button for dialog footers & actions:
 * - `primary = true, destructive = false`: crisp white Noir CTA (`#FFFFFF` / `#14141A`)
 * - `destructive = true`: calibrated danger pill (`VibraNoir.Danger` or `VibraNoir.DangerSoft`)
 * - `primary = false`: stacked glass pill (`vibraGlassSurface(CircleShape)` + `1 dp` stroke)
 */
@Composable
fun VibraDialogPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    destructive: Boolean = false,
    containerColorOverride: Color? = null,
    contentColorOverride: Color? = null,
    height: Dp = VibraDialogTokens.FooterButtonHeight,
    content: @Composable RowScope.() -> Unit,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = VibraMotion.press(),
        label = "dialogPillScale",
    )

    val resolvedContentColor =
        contentColorOverride
            ?: when {
                primary && destructive -> Color(0xFF1A0909)
                primary -> VibraNoir.OnAccent
                destructive -> VibraNoir.Danger
                else -> VibraNoir.Accent
            }

    val surfaceMod =
        when {
            containerColorOverride != null ->
                Modifier
                    .clip(CircleShape)
                    .background(
                        containerColorOverride.copy(alpha = if (enabled) containerColorOverride.alpha else 0.35f),
                        CircleShape,
                    )

            primary && destructive ->
                Modifier
                    .clip(CircleShape)
                    .background(
                        VibraNoir.Danger.copy(alpha = if (enabled) 1f else 0.35f),
                        CircleShape,
                    )

            primary ->
                Modifier
                    .clip(CircleShape)
                    .background(
                        VibraNoir.Accent.copy(alpha = if (enabled) 1f else 0.35f),
                        CircleShape,
                    )

            destructive ->
                Modifier.vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = if (pressed) VibraNoir.DangerContainer.copy(alpha = 0.35f) else VibraNoir.DangerContainer,
                    strokeColor = VibraNoir.Danger.copy(alpha = 0.28f),
                )

            else ->
                Modifier.vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = if (pressed) VibraNoir.TappedSurface else VibraNoir.Surface,
                    strokeColor = VibraNoir.SurfaceStroke,
                )
        }

    Row(
        modifier =
            modifier
                .heightIn(min = height)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .then(surfaceMod)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                )
                .padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val alpha = if (enabled) 1f else 0.5f
        CompositionLocalProvider(LocalContentColor provides resolvedContentColor.copy(alpha = alpha)) {
            ProvideTextStyle(
                MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = resolvedContentColor.copy(alpha = alpha),
                ),
            ) {
                content()
            }
        }
    }
}

/** Standard two-action or single-action footer row for dialogs. */
@Composable
fun VibraDialogFooter(
    primaryLabel: String,
    onPrimaryClick: () -> Unit,
    modifier: Modifier = Modifier,
    primaryEnabled: Boolean = true,
    primaryDestructive: Boolean = false,
    @DrawableRes primaryIconRes: Int? = null,
    secondaryLabel: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
    secondaryEnabled: Boolean = true,
    @DrawableRes secondaryIconRes: Int? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (secondaryLabel != null && onSecondaryClick != null) {
            VibraDialogPillButton(
                onClick = onSecondaryClick,
                enabled = secondaryEnabled,
                primary = false,
                modifier = Modifier.weight(1f),
            ) {
                if (secondaryIconRes != null) {
                    Icon(
                        painter = painterResource(secondaryIconRes),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = secondaryLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        VibraDialogPillButton(
            onClick = onPrimaryClick,
            enabled = primaryEnabled,
            primary = true,
            destructive = primaryDestructive,
            modifier = Modifier.weight(1f),
        ) {
            if (primaryIconRes != null) {
                Icon(
                    painter = painterResource(primaryIconRes),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = primaryLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
