/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.settings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.vibra.ui.components.vibraDamageBoundary
import app.vibra.ui.haptics.rememberVibraHaptics
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import moe.rukamori.archivetune.R

private val AboutWaveFrameRes: List<Int> =
    listOf(
        R.drawable.vibra_about_wave_01_chrome,
        R.drawable.vibra_about_wave_02_lime,
        R.drawable.vibra_about_wave_03_thermal,
        R.drawable.vibra_about_wave_04_coral,
        R.drawable.vibra_about_wave_05_pink,
    )

private val WaveBoxWidth = 276.dp
private val WaveBoxHeight = 185.dp
private const val StylePeriodSec = 1.48f
private const val MorphFraction = 0.17f // ~250 ms silky energy-preserving cross-dissolve

/**
 * Constantly animating, pixel-exact multi-material Vibra wave hero for the About screen.
 *
 * - Decodes all 5 lossless RGBA WebP renders (`1264 × 848`) off-thread and pre-samples them
 *   1:1 to the display's exact physical pixel size with mipmaps enabled so fine film grain,
 *   soft optical blooms, and micro-LED dots render without downscale aliasing or moiré.
 * - Uses continuous 120 Hz frame-paced motion with a gentle breathing scale and an energy-preserving
 *   cross-dissolve (`alphaPrev = 1 - t²`, `alphaCurr = t`) so brightness never dips mid-morph.
 * - Hidden Easter egg: tapping the wave triggers an elastic spring bounce, haptic confirm, and
 *   jumps immediately to the next material.
 * - Respects [LocalAnimationsDisabled] (renders static Sharp Chrome with zero frame loop).
 */
@Composable
internal fun VibraShaderWaveHero(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptics = rememberVibraHaptics()
    val animationsDisabled =
        rememberReducedMotion() ||
            !app.vibra.ui.components.LocalChromeBlurEnabled.current ||
            app.vibra.ui.components.LocalSharedBlurFrozen.current ||
            !app.vibra.ui.motion.LocalAmbientMotion.current
    val tapBounceSpec = VibraMotion.press<Float>()
    val scope = rememberCoroutineScope()
    val waveCd = stringResource(R.string.app_name)

    val targetW = with(density) { WaveBoxWidth.roundToPx().coerceAtLeast(1) }
    val targetH = with(density) { WaveBoxHeight.roundToPx().coerceAtLeast(1) }

    // Pre-decode lossless WebPs and resample 1:1 to exact physical pixels off the main thread.
    var decodedFrames by remember(targetW, targetH) { mutableStateOf<List<ImageBitmap>?>(null) }
    LaunchedEffect(targetW, targetH) {
        val resources = context.resources
        decodedFrames =
            withContext(Dispatchers.Default) {
                val opts =
                    BitmapFactory.Options().apply {
                        inScaled = false
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                        inPremultiplied = true
                    }
                val resamplePaint =
                    AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG or AndroidPaint.DITHER_FLAG)
                val dstRect = Rect(0, 0, targetW, targetH)

                AboutWaveFrameRes.mapNotNull { resId ->
                    val raw = BitmapFactory.decodeResource(resources, resId, opts) ?: return@mapNotNull null
                    val finalBmp =
                        if (raw.width == targetW && raw.height == targetH) {
                            raw
                        } else {
                            val scaled = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            val c = AndroidCanvas(scaled)
                            c.drawBitmap(raw, null, dstRect, resamplePaint)
                            raw.recycle()
                            scaled
                        }
                    finalBmp.setHasMipMap(true)
                    finalBmp.asImageBitmap()
                }
            }
    }

    var timeSec by remember { mutableFloatStateOf(0f) }
    var styleOffset by remember { mutableIntStateOf(0) }
    val tapBounce = remember { Animatable(1f) }

    LaunchedEffect(animationsDisabled, decodedFrames) {
        if (animationsDisabled || decodedFrames == null) return@LaunchedEffect
        var startNanos = -1L
        while (true) {
            withFrameNanos { frameNanos ->
                if (startNanos < 0L) startNanos = frameNanos
                timeSec = ((frameNanos - startNanos) / 1_000_000_000.0).toFloat()
            }
        }
    }

    val count = decodedFrames?.size ?: AboutWaveFrameRes.size

    Box(
        modifier =
            modifier
                .size(width = WaveBoxWidth, height = WaveBoxHeight)
                .vibraDamageBoundary()
                .graphicsLayer {
                    val breathe = if (animationsDisabled) 1f else (1f + 0.014f * sin(timeSec * 1.65).toFloat())
                    val s = tapBounce.value * breathe
                    scaleX = s
                    scaleY = s
                }.semantics {
                    contentDescription = waveCd
                    role = Role.Button
                }.pointerInput(animationsDisabled, count) {
                    detectTapGestures(
                        onTap = {
                            if (count < 2) return@detectTapGestures
                            haptics.confirm()
                            styleOffset = (styleOffset + 1) % count
                            if (!animationsDisabled) {
                                scope.launch {
                                    tapBounce.snapTo(0.89f)
                                    tapBounce.animateTo(
                                        targetValue = 1f,
                                        animationSpec = tapBounceSpec,
                                    )
                                }
                            }
                        },
                    )
                },
        contentAlignment = Alignment.Center,
    ) {
        val frames = decodedFrames
        if (frames == null || frames.isEmpty()) {
            Image(
                painter = painterResource(R.drawable.vibra_about_wave_01_chrome),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
                if (dstSize.width <= 0 || dstSize.height <= 0) return@Canvas

                val n = frames.size
                val cyclePos = if (animationsDisabled) 0f else (timeSec / StylePeriodSec)
                val baseIndex = cyclePos.toInt()
                val localFrac = cyclePos - baseIndex
                val rawMix = ((localFrac - (1f - MorphFraction)) / MorphFraction).coerceIn(0f, 1f)
                val mixT = rawMix * rawMix * (3f - 2f * rawMix)
                val idxA = ((baseIndex + styleOffset) % n + n) % n
                val idxB = (idxA + 1) % n

                val frameA = frames[idxA]
                if (mixT <= 0.001f) {
                    drawImage(
                        image = frameA,
                        dstOffset = IntOffset.Zero,
                        dstSize = dstSize,
                        alpha = 1f,
                        filterQuality = FilterQuality.High,
                    )
                } else {
                    val frameB = frames[idxB]
                    // Energy-preserving dissolve: keeps full optical brightness across the midpoint
                    val alphaA = (1f - mixT * mixT).coerceIn(0f, 1f)
                    drawImage(
                        image = frameA,
                        dstOffset = IntOffset.Zero,
                        dstSize = dstSize,
                        alpha = alphaA,
                        filterQuality = FilterQuality.High,
                    )
                    drawImage(
                        image = frameB,
                        dstOffset = IntOffset.Zero,
                        dstSize = dstSize,
                        alpha = mixT,
                        filterQuality = FilterQuality.High,
                    )
                }
            }
        }
    }
}
