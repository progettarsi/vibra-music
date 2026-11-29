/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.detail

import android.graphics.RenderEffect as FrameworkRenderEffect
import android.graphics.Shader as FrameworkShader
import android.os.Build
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.LocalAnimationsDisabled

private val DetailBlurEffectCache = LruCache<Int, RenderEffect>(40)

/**
 * Quantized (0.5 px) LRU-cached Compose [RenderEffect] blur mirroring `VibraPlayer`'s
 * `timerBlurEffect`. Zero allocations per frame on API 31+, safe no-op on API < 31.
 */
fun cachedDetailBlurEffect(radiusPx: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !radiusPx.isFinite() || radiusPx <= 0.5f) {
        return null
    }
    val key = (radiusPx * 2f).roundToInt().coerceAtLeast(1)
    DetailBlurEffectCache.get(key)?.let { return it }
    val quantized = key / 2f
    return FrameworkRenderEffect
        .createBlurEffect(quantized, quantized, FrameworkShader.TileMode.CLAMP)
        .asComposeRenderEffect()
        .also { DetailBlurEffectCache.put(key, it) }
}

private fun smootherstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}

/**
 * Dual-layer blur + scale (`0.965 ↔ 1.0`) + vertical drift (`±10 dp`) cross-dissolve modeled
 * directly after `AutoDjTransitionKinematics.outgoingTitle` / `incomingTitle` in the player.
 *
 * Hides async metadata / text / signature / artwork swaps cleanly with zero layout jump.
 */
@Composable
fun <T> VibraAutoDjBlurCrossfade(
    targetState: T,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.CenterStart,
    maxBlur: Dp = 10.dp,
    drift: Dp = 10.dp,
    durationMs: Int = 460,
    content: @Composable (T) -> Unit,
) {
    val animationsDisabled = LocalAnimationsDisabled.current
    val density = LocalDensity.current
    val maxBlurPx = with(density) { maxBlur.toPx() }
    val driftPx = with(density) { drift.toPx() }

    var current by remember { mutableStateOf(targetState) }
    var outgoing by remember { mutableStateOf<T?>(null) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(targetState, animationsDisabled) {
        if (targetState == current) return@LaunchedEffect
        if (animationsDisabled) {
            outgoing = null
            current = targetState
            progress.snapTo(1f)
        } else {
            // If interrupted before the previous incoming state became clearly visible,
            // keep the earlier outgoing layer instead of flashing the half-visible state to 100%.
            if (outgoing == null || progress.value >= 0.45f) {
                outgoing = current
            }
            current = targetState
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = durationMs, easing = FastOutSlowInEasing))
            outgoing = null
        }
    }

    Box(modifier = modifier, contentAlignment = contentAlignment) {
        val prev = outgoing
        if (prev != null && progress.value < 0.999f) {
            key("outgoing_$prev") {
                Box(
                    modifier =
                        Modifier.graphicsLayer {
                            val p = progress.value
                            val outT = smootherstep((p / 0.56f).coerceIn(0f, 1f))
                            transformOrigin = TransformOrigin(0.5f, 0.5f)
                            alpha = (1f - outT).coerceIn(0f, 1f)
                            translationY = -driftPx * outT
                            val s = 1f - 0.035f * outT
                            scaleX = s
                            scaleY = s
                            renderEffect = cachedDetailBlurEffect(outT * maxBlurPx)
                        },
                ) {
                    content(prev)
                }
            }
        }
        key("current_$current") {
            Box(
                modifier =
                    Modifier.graphicsLayer {
                        val p = progress.value
                        val inT =
                            if (prev == null) {
                                1f
                            } else {
                                smootherstep(((p - 0.24f) / 0.76f).coerceIn(0f, 1f))
                            }
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                        alpha = inT.coerceIn(0f, 1f)
                        translationY = driftPx * (1f - inT)
                        val s = 0.965f + 0.035f * inT
                        scaleX = s
                        scaleY = s
                        renderEffect = cachedDetailBlurEffect((1f - inT) * maxBlurPx)
                    },
            ) {
                content(current)
            }
        }
    }
}

/**
 * Smooth blur + fade + subtle rise entrance for asynchronously loaded sections & cards,
 * completely masking loading swaps without harsh pops.
 */
@Composable
fun VibraBlurReveal(
    visible: Boolean = true,
    delayMs: Int = 0,
    maxBlur: Dp = 8.dp,
    drift: Dp = 10.dp,
    durationMs: Int = 380,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val animationsDisabled = LocalAnimationsDisabled.current
    val density = LocalDensity.current
    val maxBlurPx = with(density) { maxBlur.toPx() }
    val driftPx = with(density) { drift.toPx() }
    val reveal = remember { Animatable(if (animationsDisabled || !visible) if (visible) 1f else 0f else 0f) }

    LaunchedEffect(visible, animationsDisabled) {
        if (animationsDisabled) {
            reveal.snapTo(if (visible) 1f else 0f)
        } else if (visible) {
            if (delayMs > 0 && reveal.value < 0.01f) delay(delayMs.toLong())
            reveal.animateTo(1f, tween(durationMillis = durationMs, easing = FastOutSlowInEasing))
        } else {
            reveal.animateTo(0f, tween(durationMillis = 200, easing = FastOutSlowInEasing))
        }
    }

    Box(
        modifier =
            modifier.graphicsLayer {
                val t = smootherstep(reveal.value)
                alpha = t
                translationY = driftPx * (1f - t)
                val s = 0.98f + 0.02f * t
                scaleX = s
                scaleY = s
                renderEffect = if (t < 0.995f) cachedDetailBlurEffect((1f - t) * maxBlurPx) else null
            },
    ) {
        content()
    }
}
