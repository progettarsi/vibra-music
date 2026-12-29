/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable as playbackClickable
import androidx.compose.foundation.combinedClickable as playbackCombinedClickable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.graphics.shapes.Morph
import app.vibra.ui.motion.LiquidMorphShape
import androidx.compose.foundation.background
import app.vibra.ui.motion.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import app.vibra.ui.motion.VibraButton as Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import app.vibra.ui.motion.VibraFilledIconButton as FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.LocalPlaybackSpin
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.independentTapFeedback
import app.vibra.ui.motion.rememberPlaybackSpin
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.motion.interactiveSurface
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.theme.VibraDimens
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R

/**
 * The cookie-shaped play/pause control (Figma "Shape Set — 12-sided cookie").
 *
 * Behaviour:
 *  - Paused: a still 12-sided cookie with a play glyph.
 *  - Playing: the cookie slowly turns like a record (shared [PlaybackSpin]); pausing
 *    freezes it where it is instead of snapping back.
 *  - Buffering: an indeterminate arc runs along the cookie's own outline
 *    ([shapeTracingLoader]) while the glyph stays visible.
 *  - Press: the surface squishes and the outline briefly morphs to a softer 9-sided
 *    cookie (M3 Expressive press shape-morph).
 *  - [artworkUrl]: the cookie is filled with the cover (mini-player), dimmed so the glyph
 *    stays legible. Only the silhouette spins; the cover itself stays upright.
 */
@Composable
fun VibraPlayButton(
    isPlaying: Boolean,
    isBuffering: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = VibraDimens.PlayerPlayButton,
    artworkUrl: String? = null,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    containerBrush: Brush? = null,
    containerBrushProvider: (() -> Brush?)? = null,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    morphToCircleWhenPaused: Boolean = false,
    spinActive: () -> Boolean = { true },
    circularStatic: Boolean = false,
    plainGlyphOnly: Boolean = false,
    iconSize: Dp = size * 0.40f,
    morphPlayPauseIcon: Boolean = true,
) {
    val isStaticShape = circularStatic || plainGlyphOnly
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val spin = if (isStaticShape) null else (LocalPlaybackSpin.current ?: rememberPlaybackSpin(isPlaying))
    val pressed by interactionSource.collectIsPressedAsState()
    // One fixed morph is traversed in both directions: reversing a press must not
    // re-normalise the polygon correspondence and change the apparent angular phase.
    val pressMorph = remember { Morph(MaterialShapes.Cookie12Sided, MaterialShapes.Cookie9Sided) }
    val playStateMorph = remember { Morph(MaterialShapes.Circle, MaterialShapes.Cookie12Sided) }
    // Keep as State<Float> without `by` delegation so press & play-state morph animations
    // execute purely in graphicsLayer/draw phases with zero recompositions per frame.
    // Freeze targets at 0f when isStaticShape so Classic/Plain modes launch zero unused morph animations.
    val pressProgressState =
        animateFloatAsState(
            targetValue = if (!isStaticShape && pressed) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Fast),
            label = "playPressShape",
        )
    val playShapeProgressState =
        animateFloatAsState(
            targetValue = if (!isStaticShape && isPlaying) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Default),
            label = "playCircleToCookie",
        )
    val reducedMotion = rememberReducedMotion()
    val currentReducedMotion by rememberUpdatedState(reducedMotion)
    val pressBounceScale = remember { Animatable(1f) }
    LaunchedEffect(interactionSource) {
        var bounceJob: Job? = null
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    bounceJob?.cancel()
                    bounceJob =
                        launch {
                            pressBounceScale.animateTo(
                                targetValue = VibraPressScale.Icon,
                                animationSpec = VibraMotion.playBouncePressSpec(currentReducedMotion),
                            )
                        }
                }

                is PressInteraction.Release -> {
                    bounceJob?.cancel()
                    bounceJob =
                        launch {
                            val reduced = currentReducedMotion
                            if (!reduced && pressBounceScale.value > VibraPressScale.Icon + 0.015f) {
                                pressBounceScale.animateTo(
                                    targetValue = VibraPressScale.Icon,
                                    animationSpec = VibraMotion.playBouncePressSpec(false),
                                )
                            }
                            pressBounceScale.animateTo(
                                targetValue = 1f,
                                animationSpec = VibraMotion.playBounceReleaseSpec(reduced),
                            )
                        }
                }

                is PressInteraction.Cancel -> {
                    bounceJob?.cancel()
                    bounceJob =
                        launch {
                            pressBounceScale.animateTo(
                                targetValue = 1f,
                                animationSpec = VibraMotion.playBounceReleaseSpec(currentReducedMotion),
                            )
                        }
                }
            }
        }
    }
    val activeMorph = if (morphToCircleWhenPaused) playStateMorph else pressMorph
    val activeProgressState = if (morphToCircleWhenPaused) playShapeProgressState else pressProgressState
    val startShape = remember(activeMorph) { LiquidMorphShape(activeMorph, 0f) }
    val endShape = remember(activeMorph) { LiquidMorphShape(activeMorph, 1f) }
    val loaderShape =
        remember(activeMorph, activeProgressState) {
            LiquidMorphShape(activeMorph, progressProvider = { activeProgressState.value })
        }
    val loader = rememberShapeTracingLoaderState(active = isBuffering)
    val onArtwork = artworkUrl != null
    val glyphColor = if (onArtwork) Color.White else contentColor
    val description = stringResource(if (isPlaying) R.string.pause else R.string.play)

    Box(
        modifier =
            modifier
                .size(size)
                .independentTapFeedback()
                .graphicsLayer {
                    val s = pressBounceScale.value
                    scaleX = s
                    scaleY = s
                    if (isStaticShape) {
                        rotationZ = 0f
                        shape = CircleShape
                    } else {
                        rotationZ = if (spinActive()) spin?.degrees ?: 0f else 0f
                        val p = activeProgressState.value
                        shape =
                            when {
                                p <= 0.001f -> startShape
                                p >= 0.999f -> endShape
                                else -> LiquidMorphShape(activeMorph, p)
                            }
                    }
                    clip = !plainGlyphOnly || onArtwork
                }.then(
                    if (!onArtwork && !plainGlyphOnly) {
                        Modifier.drawBehind {
                            val brush = containerBrushProvider?.invoke() ?: containerBrush
                            if (brush != null) {
                                drawRect(brush)
                            } else {
                                drawRect(containerColor)
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .shapeTracingLoader(
                    state = loader,
                    shape = if (isStaticShape) CircleShape else loaderShape,
                    color = if (onArtwork) Color.White else contentColor,
                    strokeWidth = if (size < 60.dp) 2.5.dp else 4.dp,
                ).playbackClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                ) {
                    haptics.confirm()
                    onClick()
                }.semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        // Counter-rotation: only the silhouette turns, the cover and glyph stay upright.
        Box(
            modifier =
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        rotationZ = if (!isStaticShape && spinActive()) -(spin?.degrees ?: 0f) else 0f
                    },
            contentAlignment = Alignment.Center,
        ) {
            if (onArtwork) {
                VibraArtwork(
                    url = artworkUrl,
                    shape = RectangleShape,
                    sizePx = SmallArtworkPx,
                    modifier = Modifier.requiredSize(size + 2.dp),
                )
                Box(
                    Modifier
                        .requiredSize(size + 2.dp)
                        .background(Color.Black.copy(alpha = 0.32f)),
                )
            }
            PlayPauseMorphIcon(
                isPlaying = isPlaying,
                tint = glyphColor,
                animateMorph = morphPlayPauseIcon,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/**
 * Round filled icon button in the primary colour (Figma "Icon button", 50 dp circles
 * next to the Play pill and the player's add button). Uses M3 Expressive press shapes,
 * so the circle subtly squares off while pressed.
 */
@Composable
fun VibraFilledIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = VibraDimens.ActionButton,
    iconSize: Dp = 22.dp,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    haptic: Boolean = true,
) {
    val haptics = rememberVibraHaptics()
    FilledIconButton(
        onClick = {
            if (haptic) haptics.press()
            onClick()
        },
        enabled = enabled,
        shapes = IconButtonDefaults.shapes(),
        colors =
            IconButtonDefaults.filledIconButtonColors(
                containerColor = containerColor,
                contentColor = contentColor,
            ),
        modifier = modifier.size(size),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            modifier = Modifier.size(iconSize),
        )
    }
}




/**
 * Large primary pill with a leading icon (Figma "Button — Play", 120 × 66). With an empty
 * [text] it renders icon-only (used when a row has no room for the label);
 * [contentDescription] then labels it for TalkBack.
 */
@Composable
fun VibraPrimaryButton(
    text: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = VibraDimens.PrimaryActionHeight,
    contentDescription: String? = null,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    loading: Boolean = false,
) {
    val haptics = rememberVibraHaptics()
    val colors = ButtonDefaults.buttonColors(containerColor = containerColor, contentColor = contentColor)
    // A small pill (a card's own Play) scales its label down instead of clipping it.
    val compact = height < CompactPrimaryHeight
    Button(
        onClick = {
            haptics.press()
            onClick()
        },
        enabled = enabled && !loading,
        shapes = ButtonDefaults.shapes(),
        // Loading is not "unavailable": the button keeps its colours and shows the wait instead.
        colors = if (loading) colors.copy(disabledContainerColor = containerColor, disabledContentColor = contentColor) else colors,
        contentPadding = PaddingValues(horizontal = if (text.isEmpty() || compact) 16.dp else 24.dp),
        modifier =
            modifier
                .heightIn(min = height)
                .then(
                    if (contentDescription != null) {
                        Modifier.semantics { this.contentDescription = contentDescription }
                    } else {
                        Modifier
                    },
                ),
    ) {
        if (loading) {
            VibraLoadingIndicator(color = contentColor, modifier = Modifier.size(24.dp))
        } else {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(if (compact) 20.dp else 24.dp),
            )
        }
        if (text.isNotEmpty()) {
            Spacer(Modifier.width(if (compact) 8.dp else 12.dp))
            // Sized here, inside the pill: a new label resizes the button without clipping its shape.
            Text(
                text = text,
                style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.animateContentSize(Liquid.spatial()),
            )
        }
    }
}

/**
 * Plain glyph button without container (player close / more / skip). Large touch target,
 * press squish and haptic tick.
 */
@Composable
fun VibraGlyphButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    iconSize: Dp = 28.dp,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    haptic: Boolean = true,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier =
            modifier
                .size(size)
                .interactiveSurface(
                    shape = CircleShape,
                    enabled = enabled,
                    interactionSource = interactionSource,
                ) {
                    if (haptic) haptics.press()
                    onClick()
                }.semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = if (enabled) tint else tint.copy(alpha = 0.38f),
            modifier = Modifier.size(iconSize),
        )
    }
}

private val CompactPrimaryHeight = 48.dp

private fun resolveGlassButtonFill(
    pressed: Boolean,
    surfaceTint: Color?,
): Color {
    val base = if (pressed) app.vibra.ui.theme.VibraNoir.TappedSurface else app.vibra.ui.theme.VibraNoir.Surface
    if (surfaceTint == null || surfaceTint == Color.Unspecified) return base
    val fraction = if (pressed) 0.30f else 0.22f
    val alpha = if (pressed) 0.56f else 0.42f
    return lerp(base.copy(alpha = 1f), surfaceTint.copy(alpha = 1f), fraction).copy(alpha = alpha)
}

/**
 * Noir glass pill button (56 dp standard, 48 dp topbar).
 * Uses Haze 2.0.1 glass surface for foreground chrome or lightweight translucent fill inside cards.
 */
@Composable
fun VibraGlassPillButton(
    text: String,
    @DrawableRes icon: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = VibraDimens.PillButtonHeight,
    iconSize: Dp = 20.dp,
    enabled: Boolean = true,
    interactive: Boolean = true,
    useRealBlur: Boolean = true,
    shadowElevation: VibraElevation = VibraElevation.None,
    contentColor: Color = app.vibra.ui.theme.VibraNoir.Accent,
    role: VibraGlassRole = VibraGlassRole.Chrome,
    surfaceTint: Color? = null,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val surfaceMod =
        if (role == VibraGlassRole.Content) {
            val vibraColors = app.vibra.ui.theme.VibraTheme.colors
            if (useRealBlur) {
                val contentTint = if (pressed) vibraColors.contentGlassTapped else Color.Unspecified
                Modifier.vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = contentTint,
                    role = VibraGlassRole.Content,
                )
            } else {
                val screenTint = app.vibra.ui.theme.LocalVibraContentSurfaceTint.current
                val baseFill = if (pressed) vibraColors.contentGlassTapped else vibraColors.contentGlassFallback
                val resolvedFill = app.vibra.ui.theme.resolveContentGlassColor(baseFill, screenTint)
                Modifier.vibraGlassCard(shape = CircleShape, fill = resolvedFill, enableSharedBlur = false)
            }
        } else {
            val fill = resolveGlassButtonFill(pressed = pressed, surfaceTint = surfaceTint)
            if (useRealBlur) {
                Modifier.vibraGlassSurface(shape = CircleShape, blurRadius = VibraBlurTokens.SurfaceBlur, tint = fill)
            } else {
                Modifier.vibraGlassCard(shape = CircleShape, fill = fill)
            }
        }

    androidx.compose.foundation.layout.Row(
        modifier =
            modifier
                .heightIn(min = height)
                .vibraPressScale(pressed, VibraPressScale.Card)
                .vibraOuterShadow(shadowElevation, CircleShape, isMorphing = false)
                .then(surfaceMod)
                .playbackClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled && interactive,
                    role = Role.Button,
                ) {
                    haptics.press()
                    onClick()
                }.padding(horizontal = if (text.isEmpty()) 16.dp else 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        val alpha = if (enabled) 1f else 0.4f
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = if (text.isEmpty()) "" else null,
                tint = contentColor.copy(alpha = alpha),
                modifier = Modifier.size(iconSize),
            )
            if (text.isNotEmpty()) Spacer(Modifier.width(8.dp))
        }
        if (text.isNotEmpty()) {
            Text(
                text = text,
                style = MaterialTheme.typography.titleSmall,
                color = contentColor.copy(alpha = alpha),
                maxLines = 1,
            )
        }
    }
}

/**
 * Collapsible Noir glass pill button (DESIGN.md §6):
 * Morphs seamlessly with zero recompositions from a full stadium pill (`[icon + text]`,
 * height [expandedHeight]) at `collapseProgress == 0f` into a circular icon-only button
 * (`compactSize × compactSize`) at `collapseProgress == 1f`.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VibraCollapsibleGlassPillButton(
    text: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    collapseProgress: () -> Float,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    expandedHeight: Dp = VibraDimens.TopBarButtonHeight,
    compactSize: Dp = VibraDimens.TopBarButtonHeight,
    iconSize: Dp = 20.dp,
    enabled: Boolean = true,
    useRealBlur: Boolean = true,
    shadowElevation: VibraElevation = VibraElevation.None,
    contentColor: Color = app.vibra.ui.theme.VibraNoir.Accent,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val fill = if (pressed) app.vibra.ui.theme.VibraNoir.TappedSurface else app.vibra.ui.theme.VibraNoir.Surface
    val surfaceMod =
        if (useRealBlur) {
            Modifier.vibraGlassSurface(shape = CircleShape, blurRadius = VibraBlurTokens.SurfaceBlur, tint = fill)
        } else {
            Modifier.vibraGlassCard(shape = CircleShape, fill = fill)
        }
    val contentAlpha = if (enabled) 1f else 0.4f
    val clickMod =
        if (onLongClick != null) {
            Modifier.playbackCombinedClickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    haptics.press()
                    onClick()
                },
                onLongClick = {
                    haptics.longPress()
                    onLongClick()
                },
            )
        } else {
            Modifier.playbackClickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
            ) {
                haptics.press()
                onClick()
            }
        }

    Layout(
        modifier =
            modifier
                .vibraPressScale(pressed, VibraPressScale.Card)
                .vibraOuterShadow(shadowElevation, CircleShape, isMorphing = false)
                .then(surfaceMod)
                .then(clickMod)
                .semantics { this.contentDescription = text },
        content = {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = contentColor.copy(alpha = contentAlpha),
                modifier = Modifier.layoutId("icon").size(iconSize),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.titleSmall,
                color = contentColor.copy(alpha = contentAlpha),
                maxLines = 1,
                modifier = Modifier.layoutId("label"),
            )
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val iconPlaceable = measurables.first { it.layoutId == "icon" }.measure(loose)
        val labelPlaceable = measurables.first { it.layoutId == "label" }.measure(loose)

        val t = collapseProgress().coerceIn(0f, 1f)
        val expandedH = expandedHeight.toPx()
        val compactH = compactSize.toPx()
        val padH = 20.dp.toPx()
        val gap = 8.dp.toPx()
        val expandedW = (padH * 2f + iconPlaceable.width + gap + labelPlaceable.width).coerceAtLeast(expandedH)
        val compactW = compactH

        val curW = (expandedW + (compactW - expandedW) * t).toInt().coerceAtLeast(compactW.toInt())
        val curH = (expandedH + (compactH - expandedH) * t).toInt().coerceAtLeast(compactH.toInt())

        val iconStartX = (expandedW - (iconPlaceable.width + gap + labelPlaceable.width)) * 0.5f
        val iconEndX = (compactW - iconPlaceable.width) * 0.5f
        val iconX = (iconStartX + (iconEndX - iconStartX) * t).toInt()
        val iconY = (curH - iconPlaceable.height) / 2

        val labelX = (iconX + iconPlaceable.width + gap).toInt()
        val labelY = (curH - labelPlaceable.height) / 2
        val labelAlpha = (1f - t * 2.5f).coerceIn(0f, 1f)

        layout(curW, curH) {
            iconPlaceable.placeRelative(iconX, iconY)
            if (labelAlpha > 0.01f) {
                labelPlaceable.placeRelativeWithLayer(labelX, labelY) {
                    alpha = labelAlpha
                }
            }
        }
    }
}

/** Circular Noir glass icon button (56 dp standard, 48 dp topbar). */
@Composable
fun VibraGlassIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = VibraDimens.PillButtonHeight,
    iconSize: Dp = 22.dp,
    enabled: Boolean = true,
    interactive: Boolean = true,
    useRealBlur: Boolean = true,
    shadowElevation: VibraElevation = VibraElevation.None,
    tint: Color = app.vibra.ui.theme.VibraNoir.Accent,
    role: VibraGlassRole = VibraGlassRole.Chrome,
    surfaceTint: Color? = null,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val surfaceMod =
        if (role == VibraGlassRole.Content) {
            val vibraColors = app.vibra.ui.theme.VibraTheme.colors
            if (useRealBlur) {
                val contentTint = if (pressed) vibraColors.contentGlassTapped else Color.Unspecified
                Modifier.vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = contentTint,
                    role = VibraGlassRole.Content,
                )
            } else {
                val screenTint = app.vibra.ui.theme.LocalVibraContentSurfaceTint.current
                val baseFill = if (pressed) vibraColors.contentGlassTapped else vibraColors.contentGlassFallback
                val resolvedFill = app.vibra.ui.theme.resolveContentGlassColor(baseFill, screenTint)
                Modifier.vibraGlassCard(shape = CircleShape, fill = resolvedFill, enableSharedBlur = false)
            }
        } else {
            val fill = resolveGlassButtonFill(pressed = pressed, surfaceTint = surfaceTint)
            if (useRealBlur) {
                Modifier.vibraGlassSurface(shape = CircleShape, blurRadius = VibraBlurTokens.SurfaceBlur, tint = fill)
            } else {
                Modifier.vibraGlassCard(shape = CircleShape, fill = fill)
            }
        }

    Box(
        modifier =
            modifier
                .size(size)
                .vibraPressScale(pressed, VibraPressScale.Icon)
                .vibraOuterShadow(shadowElevation, CircleShape, isMorphing = false)
                .then(surfaceMod)
                .playbackClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled && interactive,
                    role = Role.Button,
                ) {
                    haptics.press()
                    onClick()
                }.semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = tint.copy(alpha = if (enabled) 1f else 0.4f),
            modifier = Modifier.size(iconSize),
        )
    }
}

/** High-emphasis white pill CTA (#FFFFFF background, #14141A content: Save, Done, Create, Onboarding). */
@Composable
fun VibraPrimaryWhiteButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    height: Dp = VibraDimens.PillButtonHeight,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val bg =
        if (enabled) app.vibra.ui.theme.VibraNoir.Accent else app.vibra.ui.theme.VibraNoir.Accent.copy(alpha = 0.35f)

    androidx.compose.foundation.layout.Row(
        modifier =
            modifier
                .heightIn(min = height)
                .vibraPressScale(pressed, VibraPressScale.Card)
                .clip(CircleShape)
                .background(bg)
                .playbackClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled && !loading,
                    role = Role.Button,
                ) {
                    haptics.press()
                    onClick()
                }.padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        if (loading) {
            VibraLoadingIndicator(color = app.vibra.ui.theme.VibraNoir.OnAccent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = app.vibra.ui.theme.VibraNoir.OnAccent,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = app.vibra.ui.theme.VibraNoir.OnAccent,
            maxLines = 1,
        )
    }
}

/** Calibrated destructive pill button for confirmation dialogs. */
@Composable
fun VibraDangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = VibraDimens.PillButtonHeight,
    containerColor: Color = app.vibra.ui.theme.VibraNoir.Danger,
    contentColor: Color = Color(0xFF1A0909),
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    Box(
        modifier =
            modifier
                .heightIn(min = height)
                .vibraPressScale(pressed, VibraPressScale.Card)
                .clip(CircleShape)
                .background(containerColor)
                .playbackClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                ) {
                    haptics.press()
                    onClick()
                }.padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
        )
    }
}
