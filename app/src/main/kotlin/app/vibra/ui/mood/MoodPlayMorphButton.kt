/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.mood

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.graphics.shapes.Morph
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.rememberShapeTracingLoaderState
import app.vibra.ui.components.shapeTracingLoader
import app.vibra.ui.components.vibraDamageBoundary
import app.vibra.ui.components.vibraGlassSurface
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.LiquidMorphShape
import app.vibra.ui.motion.LiquidSpeed
import app.vibra.ui.motion.LocalPlaybackSpin
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberPlaybackSpin
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import moe.rukamori.archivetune.R

/**
 * Hero / TopBar Mood Play button modeled on Home's *For You* button (`64.dp` -> `48.dp`),
 * morphing continuously from a circular frosted glass button into a spinning 12-sided
 * organic cookie tinted with the Mood's luminous palette whenever this Mood's queue is playing.
 *
 * Performance:
 * - Zero recompositions per frame during morph or vinyl spin (all reads in `graphicsLayer`/`drawWithCache`).
 * - Disables `vibraGlassSurface` blur once opaque (`morph >= 0.98f`) for 0 GPU blur cost while spinning.
 * - Isolates 120 Hz spin invalidations with [vibraDamageBoundary].
 */
@Composable
fun MoodPlayMorphButton(
    isMoodPlaying: Boolean,
    isLoading: Boolean,
    baseColor: Color,
    highlightColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    iconSize: Dp = 26.dp,
) {
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val spin = LocalPlaybackSpin.current ?: rememberPlaybackSpin(isMoodPlaying)

    val cookieMorph = remember { Morph(MaterialShapes.Circle, MaterialShapes.Cookie12Sided) }
    val morphProgressState =
        animateFloatAsState(
            targetValue = if (isMoodPlaying) 1f else 0f,
            animationSpec = Liquid.spatial(LiquidSpeed.Default),
            label = "moodPlayCookieMorph",
        )
    val pressScaleState =
        animateFloatAsState(
            targetValue = if (pressed) 0.92f else 1f,
            animationSpec = VibraMotion.press(),
            label = "moodPlayPressScale",
        )
    val glassBlurEnabled by remember(morphProgressState) {
        derivedStateOf { morphProgressState.value < 0.98f }
    }
    val loaderShape =
        remember(cookieMorph, morphProgressState) {
            LiquidMorphShape(cookieMorph, progressProvider = { morphProgressState.value })
        }
    val loaderState = rememberShapeTracingLoaderState(active = isLoading)

    val activeGlyphColor =
        remember(baseColor) {
            val bgArgb = baseColor.toArgb()
            val whiteContrast = ColorUtils.calculateContrast(0xFFFFFFFF.toInt(), bgArgb)
            val darkContrast = ColorUtils.calculateContrast(0xFF14141A.toInt(), bgArgb)
            if (whiteContrast >= 3.2 || whiteContrast >= darkContrast) Color.White else Color(0xFF14141A)
        }
    val glyphColor = if (isMoodPlaying) activeGlyphColor else VibraNoir.Accent
    val fillTint = if (pressed) VibraNoir.TappedSurface else VibraNoir.Surface
    val contentDesc = stringResource(if (isMoodPlaying) R.string.pause else R.string.play)

    Box(
        modifier =
            modifier
                .size(size)
                .vibraDamageBoundary()
                .graphicsLayer {
                    val s = pressScaleState.value
                    val m = morphProgressState.value
                    scaleX = s
                    scaleY = s
                    rotationZ = if (m > 0.01f) spin.degrees else 0f
                    shape = if (m <= 0.002f) CircleShape else LiquidMorphShape(cookieMorph, m)
                    clip = true
                }.vibraGlassSurface(
                    shape = CircleShape,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = fillTint,
                    strokeColor = VibraNoir.SurfaceStroke,
                    enabled = glassBlurEnabled,
                ).drawWithCache {
                    val cookieBrush =
                        Brush.linearGradient(
                            0.00f to highlightColor,
                            0.42f to baseColor,
                            1.00f to baseColor,
                            start = Offset(size.toPx(), 0f),
                            end = Offset(0f, size.toPx()),
                        )
                    onDrawBehind {
                        val m = morphProgressState.value.coerceIn(0f, 1f)
                        if (m > 0.005f) {
                            drawRect(brush = cookieBrush, alpha = m)
                        }
                    }
                }.shapeTracingLoader(
                    state = loaderState,
                    shape = loaderShape,
                    color = glyphColor,
                    strokeWidth = 3.dp,
                ).clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                ) {
                    haptics.toggle(on = !isMoodPlaying)
                    onClick()
                }.semantics { contentDescription = contentDesc },
        contentAlignment = Alignment.Center,
    ) {
        // Counter-rotate so the Play/Pause icon stays upright while the cookie silhouette spins.
        Box(
            modifier =
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        rotationZ = if (morphProgressState.value > 0.01f) -spin.degrees else 0f
                    },
            contentAlignment = Alignment.Center,
        ) {
            val glyphEnter = Liquid.spatial<Float>(LiquidSpeed.Fast)
            val glyphExit = Liquid.effects<Float>(LiquidSpeed.Fast)
            AnimatedContent(
                targetState = isMoodPlaying,
                transitionSpec = {
                    (scaleIn(glyphEnter, initialScale = 0.45f) togetherWith scaleOut(glyphExit, targetScale = 0.45f))
                        .using(SizeTransform(clip = false))
                },
                label = "moodPlayGlyph",
            ) { playing ->
                Icon(
                    painter = painterResource(if (playing) VibraIcons.Pause else VibraIcons.Play),
                    contentDescription = null,
                    tint = glyphColor,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
    }
}
