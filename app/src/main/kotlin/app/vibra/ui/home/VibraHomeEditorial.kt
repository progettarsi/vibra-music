/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalFoundationApi::class)

package app.vibra.ui.home

import app.vibra.ui.theme.VibraIcons
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import app.vibra.ui.theme.VibraShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.compositeOverlayTint
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.combinedClickable
import app.vibra.ui.motion.expansionElement
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraEditorialCompact
import app.vibra.ui.theme.VibraEditorialWide
import app.vibra.ui.theme.VibraTheme
import app.vibra.ui.theme.resolveContentGlassColor
import app.vibra.ui.theme.resolveContentGlassStroke
import app.vibra.ui.components.rememberArtworkGradient
import moe.rukamori.archivetune.R

/**
 * Pure-GPU native Compose 1.13 Level-1 content shadow (DESIGN.md §7: y 4 · blur 12 · 33%)
 * reserved strictly for OPAQUE artwork tiles so it never bleeds through semi-transparent glass.
 */
fun Modifier.vibraCardDropShadow(
    shape: Shape,
    radius: Dp = 12.dp,
    offsetY: Dp = 4.dp,
    alpha: Float = 0.33f,
): Modifier =
    this.dropShadow(
        shape = shape,
        shadow =
            Shadow(
                radius = radius,
                spread = 0.dp,
                color = Color.Black.copy(alpha = alpha),
                offset = DpOffset(0.dp, offsetY),
            ),
    )

/**
 * Resolves a rich, dark tinted surface color from [artworkUrl] using the cached artwork palette,
 * or returns `null` for bright, washed-out, or near-greyscale covers so callers fall back directly
 * to VIBRA's unified Noir glass tokens ([VibraTheme.colors.surface], honoring Pure Black).
 */
@Composable
fun rememberEditorialCardTint(artworkUrl: String?): Color? {
    val sentinel = Color.Transparent
    val extracted = rememberArtworkGradient(thumbnailUrl = artworkUrl, fallbackColor = sentinel)
    return remember(extracted) {
        val raw = extracted.firstOrNull() ?: return@remember null
        if (raw == sentinel || raw.alpha < 0.5f) return@remember null
        val argb = raw.toArgb()
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(argb, hsv)
        val luminance = ColorUtils.calculateLuminance(argb)
        // Bright, washed-out, or greyscale covers use VIBRA's base Noir glass surface.
        if (hsv[1] < 0.16f || (luminance > 0.56 && hsv[1] < 0.35f)) {
            null
        } else {
            hsv[1] = hsv[1].coerceIn(0.36f, 0.64f)
            hsv[2] = hsv[2].coerceIn(0.22f, 0.34f)
            Color(android.graphics.Color.HSVToColor(hsv))
        }
    }
}

/**
 * Editorial Home section wrapper:
 * Renders a full-width edge-to-edge heavy ultra-wide italic Google Sans Flex backdrop title
 * behind the foreground content, which slightly overlaps the lower feet of the letters for
 * depth and vertical compactness (100% 120 Hz friendly).
 */
@Composable
fun HomeEditorialSection(
    title: String?,
    modifier: Modifier = Modifier,
    onTitleClick: (() -> Unit)? = null,
    overlapFraction: Float = 0.40f,
    content: @Composable () -> Unit,
) {
    val resolvedTitle = title?.trim()?.takeIf { it.isNotBlank() }
    if (resolvedTitle == null) {
        Box(modifier = modifier.fillMaxWidth()) {
            content()
        }
        return
    }

    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            HomeEditorialBackdropTitle(
                text = resolvedTitle,
                onClick = onTitleClick,
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        },
    ) { measurables, constraints ->
        val titlePlaceable = measurables[0].measure(constraints.copy(minHeight = 0))
        val contentPlaceable = measurables[1].measure(constraints.copy(minHeight = 0))
        val overlapPx = (titlePlaceable.height * overlapFraction.coerceIn(0f, 0.50f)).toInt()
        val contentY = (titlePlaceable.height - overlapPx).coerceAtLeast(0)
        val totalHeight = contentY + contentPlaceable.height

        layout(constraints.maxWidth, totalHeight) {
            titlePlaceable.placeRelative(x = 0, y = 0, zIndex = 0f)
            contentPlaceable.placeRelative(x = 0, y = contentY, zIndex = 1f)
        }
    }
}

/**
 * Edge-to-edge heavy ultra-wide italic display title in Google Sans Flex
 * (`wght = 900`, `wdth = 151/118`, `slnt = -10`, `VibraTheme.colors.secondary` 50% opacity),
 * matching Figma "Artist's Card" (Node 59651:8653).
 */
@Composable
fun HomeEditorialBackdropTitle(
    text: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    horizontalInset: Dp = 10.dp,
) {
    val uppercase = remember(text) { text.uppercase() }
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                        ) {
                            haptics.press()
                            onClick()
                        }
                    } else {
                        Modifier
                    },
                ).padding(horizontal = horizontalInset)
                .semantics { heading() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        val availableWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val fontFamily = if (uppercase.length <= 8) VibraEditorialWide else VibraEditorialCompact

        val fit =
            remember(uppercase, availableWidthPx, fontFamily, density.fontScale) {
                val referenceSp = 56f
                val baseStyle =
                    TextStyle(
                        fontFamily = fontFamily,
                        fontWeight = FontWeight.Black,
                        fontStyle = FontStyle.Italic,
                        fontSize = referenceSp.sp,
                        lineHeight = (referenceSp * 0.90f).sp,
                        letterSpacing = 0.2.sp,
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        lineHeightStyle =
                            LineHeightStyle(
                                alignment = LineHeightStyle.Alignment.Bottom,
                                trim = LineHeightStyle.Trim.Both,
                            ),
                    )
                val measuredWidth =
                    textMeasurer
                        .measure(
                            text = uppercase,
                            style = baseStyle,
                            maxLines = 1,
                            softWrap = false,
                        ).size.width
                        .coerceAtLeast(1)
                val targetWidthPx = availableWidthPx * 0.96f
                val rawSp = referenceSp * (targetWidthPx / measuredWidth)
                resolveHomeBackdropTitleFit(
                    rawSingleLineSp = rawSp,
                    baseStyle = baseStyle,
                    fitsInTwoLines = { sp ->
                        val candidate = baseStyle.copy(fontSize = sp.sp, lineHeight = (sp * 0.88f).sp)
                        val layout =
                            textMeasurer.measure(
                                text = uppercase,
                                style = candidate,
                                overflow = TextOverflow.Clip,
                                softWrap = true,
                                maxLines = 2,
                                constraints = Constraints(maxWidth = targetWidthPx.toInt().coerceAtLeast(1)),
                            )
                        !layout.didOverflowWidth && !layout.didOverflowHeight
                    },
                )
            }

        // Long names never get clipped on the right: below the single-line floor the title wraps on
        // two lines (still sized to fit), and only a name too long even for that ellipsizes.
        Text(
            text = uppercase,
            style = fit.style,
            color = colors.secondary,
            maxLines = fit.maxLines,
            softWrap = fit.maxLines > 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Result of [resolveHomeBackdropTitleFit]: the style to draw and how many lines it may use. */
internal data class HomeBackdropTitleFit(
    val style: TextStyle,
    val maxLines: Int,
)

internal const val HomeBackdropTitleMinSingleLineSp = 32f
internal const val HomeBackdropTitleMaxSp = 88f
private const val HomeBackdropTitleMinWrappedSp = 18f

/**
 * Picks how the editorial backdrop title is drawn:
 *  - the name fits one line at [HomeBackdropTitleMinSingleLineSp] or more: single line at that size
 *    (capped to [HomeBackdropTitleMaxSp]);
 *  - otherwise the old code clamped to the 32 sp floor and clipped the tail of the name, so a long
 *    artist / playlist name was cut off. Now it wraps on two lines at the largest size that fits
 *    ([fitsInTwoLines]); a name too long even for two lines at the minimum size ellipsizes.
 */
internal fun resolveHomeBackdropTitleFit(
    rawSingleLineSp: Float,
    baseStyle: TextStyle,
    fitsInTwoLines: (Float) -> Boolean,
): HomeBackdropTitleFit {
    fun styled(sp: Float) = baseStyle.copy(fontSize = sp.sp, lineHeight = (sp * 0.88f).sp)
    if (rawSingleLineSp >= HomeBackdropTitleMinSingleLineSp) {
        return HomeBackdropTitleFit(styled(rawSingleLineSp.coerceAtMost(HomeBackdropTitleMaxSp)), maxLines = 1)
    }
    var sp = HomeBackdropTitleMinSingleLineSp
    while (sp >= HomeBackdropTitleMinWrappedSp) {
        if (fitsInTwoLines(sp)) return HomeBackdropTitleFit(styled(sp), maxLines = 2)
        sp -= 1f
    }
    return HomeBackdropTitleFit(styled(HomeBackdropTitleMinWrappedSp), maxLines = 2)
}

/**
 * Horizontal VIBRA Glass Fade Card:
 * Built directly on VIBRA's unified [vibraGlassSurface] (`SurfaceBlur = 20 dp`, [VibraTheme.colors],
 * [LocalVibraRadii], and top-layer `1 dp` [VibraTheme.colors.surfaceStroke] hairline border).
 * Full-bleed left artwork stays completely intact inside its safe zone (`0%..54%`), dissolves
 * seamlessly along its right edge into the extracted dark cover tint (or VIBRA's base Noir glass
 * surface for bright/pale covers), and lets the frosted glass blur breathe on the text side.
 */
@Composable
fun HomeHorizontalFadeCard(
    title: String,
    subtitle: String?,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    onLongClick: (() -> Unit)? = null,
    height: Dp = 74.dp,
    cornerRadius: Dp = LocalVibraRadii.current.glassCard,
    titleSize: TextUnit = 16.sp,
    titleWeight: FontWeight = FontWeight.SemiBold,
    titleMaxLines: Int = 1,
    /**
     * How strongly the extracted dark cover tint infuses VIBRA's base Noir glass surface:
     * - `0.18f` (default for songs): ultra-subtle smoked-glass whisper (~+8..10 RGB shift) so
     *   track lists stay calm & Noir while the artwork dissolve feels warm and physical.
     * - `1.0f` (large Mix / Playlist hero cards): rich, immersive cover-tinted glass.
     */
    tintStrength: Float = 0.18f,
    @DrawableRes fallbackIcon: Int = VibraIcons.MusicNote,
    trailing: (@Composable () -> Unit)? = null,
    bottomAction: (@Composable () -> Unit)? = null,
) {
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = VibraMotion.press(),
        label = "horizontalFadeCardScale",
    )
    val shape = remember(cornerRadius) { VibraShapes.adaptive(cornerRadius) }
    val clampedStrength = tintStrength.coerceIn(0f, 1f)
    val extractedTint = rememberEditorialCardTint(artworkUrl)
    val screenTint = LocalVibraContentSurfaceTint.current
    val baseGlassSurface = if (pressed) colors.contentGlassTapped else colors.contentGlassTint
    val isFullTint = extractedTint != null && clampedStrength >= 0.99f
    val targetGlassTint =
        remember(extractedTint, baseGlassSurface, clampedStrength, isFullTint, pressed) {
            when {
                extractedTint == null || clampedStrength <= 0.001f -> baseGlassSurface
                isFullTint -> extractedTint.copy(alpha = if (pressed) 0.62f else 0.54f)
                else ->
                    lerp(
                        baseGlassSurface.copy(alpha = 1f),
                        extractedTint.copy(alpha = 1f),
                        clampedStrength,
                    ).copy(alpha = baseGlassSurface.alpha)
            }
        }
    val animatedGlassTint by animateColorAsState(
        targetValue = targetGlassTint,
        animationSpec = Liquid.effects(LiquidSpeed.Fast),
        label = "horizontalFadeGlassTint",
    )
    val targetFadeBridge =
        remember(extractedTint, colors.back, targetGlassTint, isFullTint, screenTint) {
            if (isFullTint && extractedTint != null) {
                extractedTint
            } else {
                val harmonizedTint = resolveContentGlassColor(targetGlassTint, screenTint)
                compositeOverlayTint(colors.back, harmonizedTint).copy(alpha = 1f)
            }
        }
    val animatedFadeBridge by animateColorAsState(
        targetValue = targetFadeBridge,
        animationSpec = Liquid.effects(LiquidSpeed.Fast),
        label = "horizontalFadeBridge",
    )
    // The card is a fixed-height glass pill: at a large system font the text column (eyebrow, up to
    // two title lines, subtitle, action) outgrows it and the lower lines vanish. Grow the pill with
    // the user's font scale (never below the designed height at 1x).
    val fontScale = LocalDensity.current.fontScale
    val resolvedHeight = remember(height, fontScale) { height * fontScale.coerceIn(1f, 1.6f) }
    // Artwork width follows the designed height, so a larger font only makes the pill taller and
    // never steals horizontal room from the text.
    val artWidth = remember(height) { (height.value * 1.18f).dp }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(resolvedHeight)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.vibraGlassSurface(
                    shape = shape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = animatedGlassTint,
                    // Stroke is drawn on top of artwork + fade so the 1 dp VIBRA rim stays crisp.
                    strokeColor = Color.Transparent,
                    role = VibraGlassRole.Content,
                ).combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    expansionShape = shape,
                    bounce = false,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick =
                        onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ),
    ) {
        // Left full-bleed artwork preserved completely intact in its safe zone.
        Box(
            modifier =
                Modifier
                    .align(Alignment.CenterStart)
                    .width(artWidth)
                    .fillMaxHeight(),
        ) {
            VibraArtwork(
                url = artworkUrl,
                shape = RectangleShape,
                contentDescription = title.takeIf { it.isNotBlank() },
                sizePx = if (height >= 100.dp) 480 else SmallArtworkPx,
                fallbackIcon = fallbackIcon,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Single-pass GPU horizontal dissolve across the full card:
        // - 0..54% of artwork: 0% veil (full cover preserved intact)
        // - 54%..100% of artwork: smooth ramp to solid bridge (0 visible seam at art edge)
        // - art right edge..card right edge: opens gently back into translucent frosted VIBRA glass
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val artRatio = (artWidth.toPx() / size.width.coerceAtLeast(1f)).coerceIn(0.18f, 0.58f)
                        val safeStart = (artRatio * 0.54f).coerceIn(0.08f, artRatio - 0.04f)
                        val midRamp = (artRatio * 0.86f).coerceIn(safeStart + 0.02f, artRatio - 0.01f)
                        val glassRelease = (artRatio + (1f - artRatio) * 0.34f).coerceIn(artRatio + 0.02f, 0.98f)
                        val tailAlpha = if (isFullTint) 0.56f else 0.18f
                        val brush =
                            Brush.horizontalGradient(
                                0.0f to Color.Transparent,
                                safeStart to Color.Transparent,
                                midRamp to animatedFadeBridge.copy(alpha = 0.90f),
                                artRatio to animatedFadeBridge,
                                glassRelease to animatedFadeBridge.copy(alpha = tailAlpha),
                                1.0f to animatedFadeBridge.copy(alpha = tailAlpha * 0.72f),
                            )
                        onDrawBehind {
                            drawRect(brush = brush)
                        }
                    },
        )

        // Right text & actions resting cleanly on the frosted glass surface.
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(
                        start = artWidth - 4.dp,
                        end = 14.dp,
                        top = 10.dp,
                        bottom = 10.dp,
                    ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                if (!eyebrow.isNullOrBlank()) {
                    Text(
                        text = eyebrow.uppercase(),
                        style =
                            MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.9.sp,
                                lineHeight = 12.sp,
                            ),
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = title,
                    style =
                        MaterialTheme.typography.titleMedium.copy(
                            fontSize = titleSize,
                            fontWeight = titleWeight,
                            lineHeight = (titleSize.value + 3f).sp,
                        ),
                    color = colors.accent,
                    maxLines = titleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.expansionElement(title, "title"),
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style =
                            MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.5.sp,
                                lineHeight = 15.5.sp,
                            ),
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (bottomAction != null) {
                    Spacer(Modifier.height(7.dp))
                    bottomAction()
                }
            }
            if (trailing != null) {
                trailing()
            }
        }

        // Crisp 1 dp harmonized VIBRA hairline border over artwork + glass (matches VibraAlbumCover).
        val borderColor = resolveContentGlassStroke(colors.surfaceStroke, screenTint)
        if (borderColor.alpha > 0f) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .border(1.dp, borderColor, shape),
            )
        }
    }
}

/**
 * Full-bleed VIBRA cover tile following `VibraAlbumCover` tokens:
 * Hybrid 1B hardware [RoundedCornerShape] derived from [LocalVibraRadii], Level-1 content shadow
 * (DESIGN.md §7), bottom scrim for legibility, and top-layer `1 dp` [VibraTheme.colors.surfaceStroke].
 */
@Composable
fun HomeEditorialCoverTile(
    title: String,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    artworkDescription: String? = null,
    onLongClick: (() -> Unit)? = null,
    kind: MediaCardKind = MediaCardKind.Album,
    cornerRadius: Dp = LocalVibraRadii.current.glassCard,
    titleSize: TextUnit = 16.sp,
    titleWeight: FontWeight = FontWeight.SemiBold,
    centeredTitle: Boolean = false,
    uppercaseTitle: Boolean = false,
    @DrawableRes fallbackIcon: Int = kind.defaultFallbackIcon,
    aspectRatio: Float? = 1f,
) {
    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.965f else 1f,
        animationSpec = VibraMotion.press(),
        label = "editorialCoverScale",
    )
    val isArtist = kind == MediaCardKind.Artist && aspectRatio == 1f
    val shape = remember(isArtist, cornerRadius) { if (isArtist) CircleShape else VibraShapes.adaptive(cornerRadius) }
    val displayTitle = remember(title, uppercaseTitle) { if (uppercaseTitle) title.uppercase() else title }

    Box(
        modifier =
            modifier
                .then(if (aspectRatio != null) Modifier.aspectRatio(aspectRatio) else Modifier)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.vibraCardDropShadow(shape = shape, radius = 14.dp, offsetY = 5.dp, alpha = 0.42f)
                .clip(shape)
                .background(colors.surfaceFallback, shape)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    expansionShape = shape,
                    bounce = false,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                    onLongClick =
                        onLongClick?.let { long ->
                            {
                                haptics.longPress()
                                long()
                            }
                        },
                ),
    ) {
        VibraArtwork(
            url = artworkUrl,
            shape = RectangleShape,
            contentDescription = (artworkDescription ?: title).takeIf { it.isNotBlank() },
            sizePx = if (aspectRatio == null) 640 else 480,
            fallbackIcon = fallbackIcon,
            modifier = Modifier.fillMaxSize(),
        )

        if (displayTitle.isNotBlank()) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(EditorialBottomScrim),
            )
            Column(
                modifier =
                    Modifier
                        .align(if (centeredTitle || isArtist) Alignment.BottomCenter else Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(
                            horizontal = if (centeredTitle || isArtist) 16.dp else 14.dp,
                            vertical = if (centeredTitle) 14.dp else 12.dp,
                        ),
                horizontalAlignment = if (centeredTitle || isArtist) Alignment.CenterHorizontally else Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = displayTitle,
                    style =
                        MaterialTheme.typography.titleLarge.copy(
                            fontSize = titleSize,
                            fontWeight = titleWeight,
                            lineHeight = (titleSize.value + 3f).sp,
                            letterSpacing = if (uppercaseTitle) 0.6.sp else (-0.2).sp,
                        ),
                    color = colors.accent,
                    maxLines = if (centeredTitle) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (centeredTitle || isArtist) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.expansionElement(title, "title"),
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (centeredTitle || isArtist) TextAlign.Center else TextAlign.Start,
                    )
                }
            }
        }

        // Crisp 1 dp 10% white perimeter stroke on top of artwork + scrim (matches VibraAlbumCover).
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .border(1.dp, colors.surfaceStroke, shape),
        )
    }
}

/**
 * 100% vertical (ZERO horizontal scroll) sub-section placed beneath an Artist's Big 3 when
 * recommending related artists or songs not directly by the main artist, clearly separated
 * by an explicit `"Because you listen to {Artist}"` label.
 *
 * Every suggested artist card uses VIBRA's signature frosted glass surface ([vibraGlassSurface]:
 * `20 dp` shared background blur + `VibraTheme.colors.surface` + `1 dp` `surfaceStroke` border).
 */
@Composable
fun HomeVerticalBecauseSection(
    label: String,
    relatedArtists: List<HomeArtistEntry>,
    relatedMedia: List<HomeMediaCard>,
    modifier: Modifier = Modifier,
) {
    val visibleArtists = remember(relatedArtists) { relatedArtists.take(4) }
    val visibleMedia = remember(relatedMedia) { relatedMedia.take(2) }
    if (visibleArtists.isEmpty() && visibleMedia.isEmpty()) return

    val haptics = rememberVibraHaptics()
    val colors = VibraTheme.colors
    val radii = LocalVibraRadii.current
    val artistGlassShape = radii.glassRowShape

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Text(
            text = label,
            style =
                MaterialTheme.typography.labelMedium.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.1.sp,
                ),
            color = colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )

        // Related songs / albums rendered as VIBRA Horizontal Glass Fade Cards (vertical stack).
        visibleMedia.forEach { card ->
            HomeHorizontalFadeCard(
                title = card.title,
                subtitle = card.subtitle,
                artworkUrl = card.artworkUrl,
                onClick = card.onClick,
                onLongClick = card.onLongClick,
                height = 68.dp,
                cornerRadius = radii.glassRow,
                titleSize = 14.5.sp,
                fallbackIcon = card.fallbackIcon,
            )
        }

        // Related artists in a fixed 2x2 vertical grid using genuine VIBRA frosted glass + 1 dp border.
        if (visibleArtists.isNotEmpty()) {
            val rows = remember(visibleArtists) { visibleArtists.chunked(2) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowItems.forEach { artist ->
                            val interactionSource = remember { MutableInteractionSource() }
                            val pressed by interactionSource.collectIsPressedAsState()
                            val scale by animateFloatAsState(
                                targetValue = if (pressed) 0.965f else 1f,
                                animationSpec = VibraMotion.press(),
                                label = "becauseArtistScale_${artist.id}",
                            )
                            val fill = if (pressed) colors.contentGlassTapped else Color.Unspecified
                            Row(
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = 54.dp)
                                        .graphicsLayer {
                                            scaleX = scale
                                            scaleY = scale
                                        }.vibraGlassSurface(
                                            shape = artistGlassShape,
                                            blurRadius = VibraBlurTokens.SurfaceBlur,
                                            tint = fill,
                                            role = VibraGlassRole.Content,
                                        ).combinedClickable(
                                            interactionSource = interactionSource,
                                            indication = null,
                                            role = Role.Button,
                                            expansionShape = artistGlassShape,
                                            bounce = false,
                                            onClick = {
                                                haptics.press()
                                                artist.onOpen()
                                            },
                                            onLongClick = {
                                                haptics.longPress()
                                                (artist.onLongClick ?: artist.onRadio)()
                                            },
                                        ).padding(start = 8.dp, end = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                VibraArtwork(
                                    url = artist.artworkUrl,
                                    shape = CircleShape,
                                    sizePx = SmallArtworkPx,
                                    fallbackIcon = VibraIcons.User,
                                    modifier =
                                        Modifier
                                            .size(36.dp)
                                            .border(0.75.dp, colors.surfaceStroke, CircleShape),
                                )
                                Text(
                                    text = artist.name,
                                    style =
                                        MaterialTheme.typography.titleSmall.copy(
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            lineHeight = 16.sp,
                                        ),
                                    color = colors.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        if (rowItems.size < 2) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

private val EditorialBottomScrim =
    Brush.verticalGradient(
        0.0f to Color.Transparent,
        0.48f to Color.Transparent,
        0.82f to Color(0x8C000000),
        1.0f to Color(0xD9000000),
    )
