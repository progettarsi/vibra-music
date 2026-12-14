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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vibra.ui.components.rememberRealBlurEnabled
import app.vibra.ui.motion.rememberReducedMotion
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Centralized reveal tokens mirroring the Artist screen's fluid fade + blur aesthetic
 * (DESIGN.md §5 & §7). All blur-dissolve transitions across Vibra share these defaults.
 */
object VibraRevealTokens {
    val CrossfadeBlur: Dp = 10.dp
    val RevealBlur: Dp = 8.dp
    val SubtleBlur: Dp = 6.dp
    val DefaultDrift: Dp = 10.dp
    val SubtleDrift: Dp = 6.dp
    const val CrossfadeDurationMs: Int = 460
    const val FastCrossfadeDurationMs: Int = 340
    const val RevealDurationMs: Int = 380
    const val FastRevealDurationMs: Int = 280
}

private val DetailDecalBlurCache = LruCache<Int, RenderEffect>(40)
private val DetailClampBlurCache = LruCache<Int, RenderEffect>(40)

/**
 * Quantized (2 px bucket) LRU-cached Compose [RenderEffect] blur using **`TileMode.DECAL`**
 * for floating UI elements (text, titles, logos, cards, reveal transitions) whose blur must
 * feather smoothly into transparency without rectangular cutoff barriers.
 * Zero allocations per frame on API 31+, safe no-op (`null`) on API < 31 or `radiusPx <= 0.5f`.
 */
fun cachedDetailBlurEffect(radiusPx: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !radiusPx.isFinite() || radiusPx <= 0.5f) {
        return null
    }
    // Quantize to 2 px buckets (visually indistinguishable during 280–460 ms reveals, 4x fewer Skia FBOs).
    val key = (radiusPx / 2f).roundToInt().coerceAtLeast(1)
    DetailDecalBlurCache.get(key)?.let { return it }
    val quantized = key * 2f
    return FrameworkRenderEffect
        .createBlurEffect(quantized, quantized, FrameworkShader.TileMode.DECAL)
        .asComposeRenderEffect()
        .also { DetailDecalBlurCache.put(key, it) }
}

/**
 * Quantized (2 px bucket) LRU-cached Compose [RenderEffect] blur using **`TileMode.CLAMP`**
 * strictly for full-bleed edge-to-edge backdrops, hero portraits, album covers, and videos
 * so physical screen/media borders never bleed transparent.
 */
fun cachedClampedBlurEffect(radiusPx: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !radiusPx.isFinite() || radiusPx <= 0.5f) {
        return null
    }
    val key = (radiusPx / 2f).roundToInt().coerceAtLeast(1)
    DetailClampBlurCache.get(key)?.let { return it }
    val quantized = key * 2f
    return FrameworkRenderEffect
        .createBlurEffect(quantized, quantized, FrameworkShader.TileMode.CLAMP)
        .asComposeRenderEffect()
        .also { DetailClampBlurCache.put(key, it) }
}

/** Recommended transparent RenderNode bleed margin (`2.5 * maxBlur`, capped at `28 dp`) so Gaussian tails reach 0% alpha before HWUI's layer rect. */
fun blurBleedFor(maxBlur: Dp): Dp = (maxBlur * 2.5f).coerceIn(0.dp, 28.dp)

/**
 * Zero-layout-shift unbounded blur layer for floating elements & reveals.
 *
 * On Android 12–16 HWUI, `RenderNode.setRenderEffect(...)` allocates its backing FBO at the
 * `RenderNode`'s layout bounds `(W, H)`, causing even `TileMode.DECAL` blurs to drop abruptly
 * from ~50% to 0% at tight element edges. This modifier expands the `graphicsLayer` `RenderNode`
 * by [bleed] of pure transparent margin on all 4 sides with `clip = false`, while reporting the
 * exact original `(W, H)` and `(0, 0)` window coordinates to parent & child (zero layout jump,
 * zero touch-target shift, zero offscreen FBO cost when `renderEffect == null` at rest).
 */
fun Modifier.vibraUnboundedBlurLayer(
    bleed: Dp,
    block: GraphicsLayerScope.() -> Unit,
): Modifier =
    this
        .layout { measurable, constraints ->
            val b = bleed.roundToPx().coerceAtLeast(0)
            if (b == 0) {
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            } else {
                val pad = b * 2
                val maxW =
                    if (constraints.hasBoundedWidth) {
                        (constraints.maxWidth.toLong() + pad.toLong())
                            .coerceAtMost((Constraints.Infinity - 1).toLong())
                            .toInt()
                    } else {
                        Constraints.Infinity
                    }
                val minW = (constraints.minWidth + pad).coerceAtMost(maxW)
                val maxH =
                    if (constraints.hasBoundedHeight) {
                        (constraints.maxHeight.toLong() + pad.toLong())
                            .coerceAtMost((Constraints.Infinity - 1).toLong())
                            .toInt()
                    } else {
                        Constraints.Infinity
                    }
                val minH = (constraints.minHeight + pad).coerceAtMost(maxH)
                val placeable = measurable.measure(Constraints(minW, maxW, minH, maxH))
                val reportedW =
                    (placeable.width - pad)
                        .coerceIn(
                            constraints.minWidth,
                            if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE,
                        )
                val reportedH =
                    (placeable.height - pad)
                        .coerceIn(
                            constraints.minHeight,
                            if (constraints.hasBoundedHeight) constraints.maxHeight else Int.MAX_VALUE,
                        )
                layout(reportedW, reportedH) {
                    placeable.place(-b, -b)
                }
            }
        }.graphicsLayer {
            clip = false
            block()
        }.layout { measurable, constraints ->
            val b = bleed.roundToPx().coerceAtLeast(0)
            if (b == 0) {
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            } else {
                val pad = b * 2
                val maxW =
                    if (constraints.hasBoundedWidth) {
                        (constraints.maxWidth - pad).coerceAtLeast(0)
                    } else {
                        Constraints.Infinity
                    }
                val minW = (constraints.minWidth - pad).coerceAtLeast(0).coerceAtMost(maxW)
                val maxH =
                    if (constraints.hasBoundedHeight) {
                        (constraints.maxHeight - pad).coerceAtLeast(0)
                    } else {
                        Constraints.Infinity
                    }
                val minH = (constraints.minHeight - pad).coerceAtLeast(0).coerceAtMost(maxH)
                val placeable = measurable.measure(Constraints(minW, maxW, minH, maxH))
                layout(placeable.width + pad, placeable.height + pad) {
                    placeable.place(b, b)
                }
            }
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
    maxBlur: Dp = VibraRevealTokens.CrossfadeBlur,
    drift: Dp = VibraRevealTokens.DefaultDrift,
    durationMs: Int = VibraRevealTokens.CrossfadeDurationMs,
    contentKey: (T) -> Any? = { it },
    content: @Composable (T) -> Unit,
) {
    val reducedMotion = rememberReducedMotion()
    val realBlur = rememberRealBlurEnabled()
    val density = LocalDensity.current
    val maxBlurPx = with(density) { maxBlur.toPx() }
    val driftPx = with(density) { drift.toPx() }

    var current by remember { mutableStateOf(targetState) }
    var outgoing by remember { mutableStateOf<T?>(null) }
    val progress = remember { Animatable(1f) }
    val targetKey = contentKey(targetState)
    val currentKey = contentKey(current)
    // Reflect same-key state updates immediately on frame 0 (e.g. async artwork enrichment or live
    // Room updates within the active period) without interrupting an in-progress crossfade.
    val displayedCurrent = if (targetKey == currentKey) targetState else current

    SideEffect {
        if (targetKey == contentKey(current) && current != targetState) {
            current = targetState
        }
    }

    LaunchedEffect(targetKey, reducedMotion) {
        if (targetKey == contentKey(current)) {
            current = targetState
            return@LaunchedEffect
        }
        if (reducedMotion) {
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

    val blurBleed = if (realBlur) blurBleedFor(maxBlur) else 0.dp

    Box(modifier = modifier, contentAlignment = contentAlignment) {
        val prev = outgoing
        if (prev != null) {
            key("outgoing_${contentKey(prev)}") {
                Box(
                    modifier =
                        Modifier.vibraUnboundedBlurLayer(bleed = blurBleed) {
                            val p = progress.value
                            val outT = smootherstep((p / 0.56f).coerceIn(0f, 1f))
                            transformOrigin = TransformOrigin(0.5f, 0.5f)
                            alpha = (1f - outT).coerceIn(0f, 1f)
                            translationY = -driftPx * outT
                            val s = 1f - 0.035f * outT
                            scaleX = s
                            scaleY = s
                            renderEffect =
                                if (realBlur && outT > 0.005f) {
                                    cachedDetailBlurEffect(outT * maxBlurPx)
                                } else {
                                    null
                                }
                        },
                ) {
                    content(prev)
                }
            }
        }
        key("current_${contentKey(displayedCurrent)}") {
            Box(
                modifier =
                    Modifier.vibraUnboundedBlurLayer(bleed = blurBleed) {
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
                        renderEffect =
                            if (realBlur && inT < 0.995f) {
                                cachedDetailBlurEffect((1f - inT) * maxBlurPx)
                            } else {
                                null
                            }
                    },
            ) {
                content(displayedCurrent)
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
    maxBlur: Dp = VibraRevealTokens.RevealBlur,
    drift: Dp = VibraRevealTokens.DefaultDrift,
    durationMs: Int = VibraRevealTokens.RevealDurationMs,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reducedMotion = rememberReducedMotion()
    val realBlur = rememberRealBlurEnabled()
    val density = LocalDensity.current
    val maxBlurPx = with(density) { maxBlur.toPx() }
    val driftPx = with(density) { drift.toPx() }
    val blurBleed = if (realBlur) blurBleedFor(maxBlur) else 0.dp
    val reveal = remember { Animatable(if (reducedMotion || !visible) if (visible) 1f else 0f else 0f) }

    LaunchedEffect(visible, reducedMotion) {
        if (reducedMotion) {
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
            modifier.vibraUnboundedBlurLayer(bleed = blurBleed) {
                val t = smootherstep(reveal.value)
                alpha = t
                translationY = driftPx * (1f - t)
                val s = 0.98f + 0.02f * t
                scaleX = s
                scaleY = s
                renderEffect = if (realBlur && t < 0.995f) cachedDetailBlurEffect((1f - t) * maxBlurPx) else null
            },
    ) {
        content()
    }
}

/**
 * Lightweight blur + fade + rise reveal applied directly to a container (e.g. a virtualized
 * `LazyColumn`) whenever [triggerKey] changes after initial composition.
 *
 * Unlike [VibraBlurReveal], this starts at `1f` on the first frame so already-cached screens
 * and shared-element flights render immediately at full clarity without blinking.
 * Zero GPU blur cost at rest (`renderEffect = null` when settled).
 */
/**
 * Pure transition policy for [vibraBlurRevealOnChange]:
 * - Never animates when the key has not changed (preserves 0 ms cache-hit renders).
 * - Never animates across `null <-> nonNull` initial mount transitions (prevents frame-1 flash
 *   when an initial tab/filter key resolves on first composition).
 * - For `Boolean` loading flags (`isLoading`), animates only when leaving loading (`true -> false`),
 *   suppressing reverse `false -> true` transitions.
 * - For all other non-null key changes (`String`, `Int`, enum, etc.), animates smoothly.
 */
internal fun shouldAnimateBlurRevealTransition(
    previousKey: Any?,
    newKey: Any?,
): Boolean {
    if (previousKey == newKey) return false
    if (previousKey == null || newKey == null) return false
    if (previousKey is Boolean && newKey is Boolean) {
        return previousKey && !newKey
    }
    return true
}

fun Modifier.vibraBlurRevealOnChange(
    triggerKey: Any?,
    maxBlur: Dp = VibraRevealTokens.RevealBlur,
    drift: Dp = VibraRevealTokens.DefaultDrift,
    durationMs: Int = VibraRevealTokens.RevealDurationMs,
    shouldAnimateTransition: (old: Any?, new: Any?) -> Boolean = ::shouldAnimateBlurRevealTransition,
): Modifier =
    composed {
        val reducedMotion = rememberReducedMotion()
        val realBlur = rememberRealBlurEnabled()
        val density = LocalDensity.current
        val maxBlurPx = with(density) { maxBlur.toPx() }
        val driftPx = with(density) { drift.toPx() }
        val reveal = remember { Animatable(1f) }
        var lastKey by remember { mutableStateOf(triggerKey) }

        LaunchedEffect(triggerKey, reducedMotion) {
            if (triggerKey == lastKey) return@LaunchedEffect
            val previousKey = lastKey
            lastKey = triggerKey
            // Anti-flicker: when settling from a loading state to content, never blank the screen
            // to alpha = 0f (which caused a visible double-flash on cached/Room screens). Start from
            // a soft partial opacity so content dissolves smoothly without a dark empty frame.
            val shouldAnimate = shouldAnimateTransition(previousKey, triggerKey)
            if (reducedMotion || !shouldAnimate) {
                reveal.snapTo(1f)
            } else {
                reveal.snapTo(0.35f)
                reveal.animateTo(1f, tween(durationMillis = durationMs, easing = FastOutSlowInEasing))
            }
        }

        this.graphicsLayer {
            clip = false
            val raw = reveal.value
            if (raw >= 0.999f) {
                renderEffect = null
                return@graphicsLayer
            }
            val t = smootherstep(raw)
            alpha = t
            translationY = driftPx * (1f - t)
            val s = 0.985f + 0.015f * t
            scaleX = s
            scaleY = s
            renderEffect = if (realBlur && t < 0.995f) cachedDetailBlurEffect((1f - t) * maxBlurPx) else null
        }
    }
