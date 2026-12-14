/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.util.lerp

/**
 * Spatial origin attached to a [VibraModalEntry] so [VibraModalHost] can morph the originating
 * button continuously into the floating [VibraDialogSheet] in its normal position and morph it
 * back into the button on dismissal.
 */
@Immutable
data class VibraModalMorphOrigin(
    val triggerId: Any,
    val liveBoundsProvider: () -> Rect?,
    val fallbackStartBounds: Rect = Rect.Zero,
    val triggerCornerRadiusDp: Dp? = null,
    val triggerIcon: @Composable () -> Unit = {},
)

/**
 * Holds live [LayoutCoordinates] for a modal morph trigger without triggering recompositions.
 * Reading [currentBoundsInRoot] on-demand automatically reflects ancestor `graphicsLayer`
 * translations (e.g. `ControlsSink` in Queue/Lyrics).
 */
@Stable
class VibraModalMorphBoundsHolder {
    internal var coordinates: LayoutCoordinates? = null

    fun currentBoundsInRoot(): Rect? = coordinates?.takeIf { it.isAttached }?.boundsInRoot()
}

/**
 * Handle returned by [rememberVibraModalMorphTrigger] to connect any compact button to a
 * morphing [VibraModalHost] dialog.
 *
 * **Modifier ordering contract:** attach [triggerModifier] **before** any press-scale
 * `graphicsLayer { scaleX = ... }` modifier on the trigger button so captured bounds reflect the
 * button's unscaled resting geometry.
 */
@Stable
class VibraModalMorphTriggerHandle(
    val triggerModifier: Modifier,
    private val originFactory: () -> VibraModalMorphOrigin,
) {
    /** Snapshots the current trigger bounds and returns a [VibraModalMorphOrigin] for `show(...)`. */
    fun captureOrigin(): VibraModalMorphOrigin = originFactory()
}

/**
 * Set to `true` by [VibraModalHost] while rendering a morph-origin modal so [VibraDialogSheet]
 * delegates its outer glass surface and Level3 shadow to the morphing container (preventing
 * double blur, double tint, double stroke, and double shadow while preserving 100% of the
 * dialog's design and concentric geometry).
 */
val LocalVibraModalMorphShellActive = staticCompositionLocalOf { false }

/**
 * Remembers a reusable [VibraModalMorphTriggerHandle] wired to [LocalVibraModalHost].
 *
 * - Captures live button coordinates via [Modifier.onPlaced] (0 recompositions).
 * - Hides the originating button via `graphicsLayer { alpha = 0f }` only while [VibraModalHost]
 *   owns an active or exiting morph layer for [triggerId], restoring it on the exact snapshot
 *   frame when the reverse morph finishes (0-frame flicker).
 */
@Composable
fun rememberVibraModalMorphTrigger(
    triggerId: Any,
    triggerCornerRadiusDp: Dp? = null,
    triggerIcon: @Composable () -> Unit,
): VibraModalMorphTriggerHandle {
    val modalHost = LocalVibraModalHost.current
    val boundsHolder = remember(triggerId) { VibraModalMorphBoundsHolder() }
    val latestIcon by rememberUpdatedState(triggerIcon)
    val stableIcon =
        remember(triggerId) {
            @Composable { latestIcon() }
        }

    val triggerModifier =
        remember(modalHost, triggerId, boundsHolder) {
            Modifier
                .onPlaced { coords -> boundsHolder.coordinates = coords }
                .graphicsLayer {
                    alpha = if (modalHost?.isMorphOriginHidden(triggerId) == true) 0f else 1f
                }
        }

    return remember(triggerId, boundsHolder, triggerCornerRadiusDp, stableIcon, triggerModifier) {
        VibraModalMorphTriggerHandle(
            triggerModifier = triggerModifier,
            originFactory = {
                VibraModalMorphOrigin(
                    triggerId = triggerId,
                    liveBoundsProvider = boundsHolder::currentBoundsInRoot,
                    fallbackStartBounds = boundsHolder.currentBoundsInRoot() ?: Rect.Zero,
                    triggerCornerRadiusDp = triggerCornerRadiusDp,
                    triggerIcon = stableIcon,
                )
            },
        )
    }
}

/** Returns true when [rect] has finite, strictly positive dimensions. */
internal fun isValidMorphRect(rect: Rect?): Boolean =
    rect != null &&
        rect.left.isFinite() &&
        rect.top.isFinite() &&
        rect.right.isFinite() &&
        rect.bottom.isFinite() &&
        rect.width >= 1f &&
        rect.height >= 1f

/** Returns true when [rect] intersects the visible host viewport (filters out parked/offscreen buttons). */
internal fun isRectWithinViewport(
    rect: Rect,
    viewportSize: Size,
): Boolean {
    if (!isValidMorphRect(rect)) return false
    if (!viewportSize.width.isFinite() || !viewportSize.height.isFinite()) return false
    if (viewportSize.width <= 0f || viewportSize.height <= 0f) return false
    return rect.right > 0f &&
        rect.left < viewportSize.width &&
        rect.bottom > 0f &&
        rect.top < viewportSize.height
}

/**
 * Resolves the best start rectangle in host-local coordinates for a morphing modal.
 * Prefers [liveLocal] when on-screen; falls back to [lastValidLocal], then [fallbackLocal], and
 * finally `null` if no valid on-screen origin exists (caller degrades cleanly to in-place fade).
 */
internal fun resolveMorphStartRect(
    liveLocal: Rect?,
    lastValidLocal: Rect?,
    fallbackLocal: Rect?,
    viewportSize: Size,
): Rect? =
    when {
        liveLocal != null && isRectWithinViewport(liveLocal, viewportSize) -> liveLocal
        lastValidLocal != null && isRectWithinViewport(lastValidLocal, viewportSize) -> lastValidLocal
        fallbackLocal != null && isRectWithinViewport(fallbackLocal, viewportSize) -> fallbackLocal
        else -> null
    }

/** Computes the minimal axis-aligned bounding rectangle enclosing both [start] and [target]. */
internal fun computeMorphUnionBounds(
    start: Rect,
    target: Rect,
): Rect {
    if (!isValidMorphRect(start)) return target
    if (!isValidMorphRect(target)) return start
    return Rect(
        left = minOf(start.left, target.left),
        top = minOf(start.top, target.top),
        right = maxOf(start.right, target.right),
        bottom = maxOf(start.bottom, target.bottom),
    )
}

/**
 * Pure layer-phase transform applied to a morphing modal's inner content so it expands out of
 * the trigger button (e.g. top-right `⋯` in the Player) and retracts symmetrically back into it
 * without ever reflowing text or appearing statically centered mid-morph.
 */
@Immutable
internal data class MorphContentTransform(
    val pivotX: Float,
    val pivotY: Float,
    val translationX: Float,
    val translationY: Float,
    val scale: Float,
    val alpha: Float,
)

/**
 * Computes the coordinated content transform inside [VibraMorphModalLayerBody] at [progress] (`0..1`).
 *
 * - At `progress = 0f`: content pivot is pinned to the trigger button's anchor inside [startRect],
 *   scaled down to match the trigger width ratio (never already centered on [targetRect]), `alpha = 0f`.
 * - Across `0.15f..0.85f`: content fades in cleanly while translating & scaling in lockstep with
 *   the morphing glass shell.
 * - At `progress = 1f`: `translationX = 0f`, `translationY = 0f`, `scale = 1f`, `alpha = 1f`
 *   (exact 1:1 match with [targetRect]).
 */
internal fun computeMorphContentTransform(
    startRect: Rect,
    targetRect: Rect,
    progress: Float,
): MorphContentTransform {
    val p = progress.coerceIn(0f, 1f)
    if (!isValidMorphRect(startRect) || !isValidMorphRect(targetRect)) {
        return MorphContentTransform(
            pivotX = 0.5f,
            pivotY = 0.5f,
            translationX = 0f,
            translationY = 0f,
            scale = 1f,
            alpha = p,
        )
    }

    val pivotX = ((startRect.center.x - targetRect.left) / targetRect.width).coerceIn(0f, 1f)
    val pivotY = ((startRect.center.y - targetRect.top) / targetRect.height).coerceIn(0f, 1f)

    val currentLeft = lerp(startRect.left, targetRect.left, p)
    val currentTop = lerp(startRect.top, targetRect.top, p)
    val currentRight = lerp(startRect.right, targetRect.right, p)
    val currentBottom = lerp(startRect.bottom, targetRect.bottom, p)
    val currentW = (currentRight - currentLeft).coerceAtLeast(0f)
    val currentH = (currentBottom - currentTop).coerceAtLeast(0f)

    val targetAnchorX = targetRect.left + pivotX * targetRect.width
    val targetAnchorY = targetRect.top + pivotY * targetRect.height
    val currentAnchorX = currentLeft + pivotX * currentW
    val currentAnchorY = currentTop + pivotY * currentH

    val startScale = (startRect.width / targetRect.width).coerceIn(0.28f, 0.72f)
    val scale = lerp(startScale, 1f, p)
    val alpha = ((p - 0.15f) / 0.70f).coerceIn(0f, 1f)

    return MorphContentTransform(
        pivotX = pivotX,
        pivotY = pivotY,
        translationX = currentAnchorX - targetAnchorX,
        translationY = currentAnchorY - targetAnchorY,
        scale = scale,
        alpha = alpha,
    )
}
