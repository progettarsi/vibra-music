/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

/**
 * Pure frame values computed for [Modifier.vibraRevealOnEnter].
 */
data class VibraRevealFrame(
    val alpha: Float,
    val translationY: Float,
    val scale: Float,
)

/**
 * Pure JVM-testable reveal kinematics shared across Artist and Home (`VIBRA` & `CLASSIC`).
 *
 * Uses the same organic `smootherstep` envelope as Artist's reveal (`alpha 0 -> 1`, upward drift
 * `driftPx -> 0`, subtle micro-scale `0.975 -> 1.0`), strictly inside `graphicsLayer` with
 * ZERO `RenderEffect`, ZERO `.blur()`, and ZERO offscreen FBOs for stable 120 Hz frame pacing.
 */
object VibraRevealMath {
    fun smootherstep(raw: Float): Float {
        val t = raw.coerceIn(0f, 1f)
        return t * t * t * (t * (t * 6f - 15f) + 10f)
    }

    /**
     * Initial reveal progress on item mount:
     * - `1f` immediately when [reducedMotion] is active or [alreadyRevealed] is `true` in the
     *   current feed session (zero flicker on scroll-back or reduced motion).
     * - `0f` when entering for the first time with motion enabled.
     */
    fun initialProgress(
        alreadyRevealed: Boolean,
        reducedMotion: Boolean,
    ): Float = if (alreadyRevealed || reducedMotion) 1f else 0f

    /** Evaluates layer-phase transform values for a normalized progress `rawProgress in [0f, 1f]`. */
    fun evaluate(
        rawProgress: Float,
        driftPx: Float,
        minScale: Float = VibraMotion.RevealOnEnterMinScale,
    ): VibraRevealFrame {
        val clamped = rawProgress.coerceIn(0f, 1f)
        if (clamped >= 0.999f) {
            return VibraRevealFrame(alpha = 1f, translationY = 0f, scale = 1f)
        }
        val t = smootherstep(clamped)
        return VibraRevealFrame(
            alpha = t,
            translationY = driftPx * (1f - t),
            scale = minScale + (1f - minScale) * t,
        )
    }
}

/**
 * Session-scoped tracker of already-revealed item keys inside a `LazyColumn` / `LazyGrid`.
 *
 * - Each `itemKey` animates **once per viewport entry** within the session.
 * - Scrolling back up/down over already-seen blocks renders immediately at `alpha = 1f`
 *   (zero flicker or re-animation spam).
 * - Resetting `sessionKey` (e.g. pull-to-refresh producing a new feed session, Artist switch,
 *   or Classic Home filter chip switch) starts a clean session.
 */
@Stable
class VibraRevealSession(
    private val maxEntries: Int = 256,
) {
    private val revealed = LinkedHashSet<Any>()

    fun isRevealed(itemKey: Any): Boolean = itemKey in revealed

    fun markRevealed(itemKey: Any) {
        if (revealed.size >= maxEntries && itemKey !in revealed) {
            val iterator = revealed.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        revealed.add(itemKey)
    }

    fun reset() {
        revealed.clear()
    }
}

/** Remembers a [VibraRevealSession] scoped to [sessionKey]. */
@Composable
fun rememberVibraRevealSession(sessionKey: Any? = Unit): VibraRevealSession =
    remember(sessionKey) { VibraRevealSession() }

/**
 * Unified 120 Hz viewport-entry reveal modifier shared by Artist and Home (`VIBRA` & `CLASSIC`):
 * - **Zero blur / zero `RenderEffect` / zero AGSL / zero offscreen FBOs**.
 * - Waits for actual viewport placement (`onPlaced`) before launching the reveal, so items
 *   pre-composed off-screen by `LazyLayoutPrefetchState` animate smoothly the exact frame
 *   they scroll into view (even when already loaded in memory).
 * - Never leaves any item stuck invisible (`alpha = 0f`): `reducedMotion` snaps immediately to
 *   `1f`, and fast-fling mid-flight disposals mark already-entered items as revealed in `finally`.
 * - Runs strictly in the draw/layer phase via `graphicsLayer` (0 recompositions, 0 relayouts).
 */
fun Modifier.vibraRevealOnEnter(
    itemKey: Any,
    session: VibraRevealSession,
    drift: Dp = VibraMotion.RevealOnEnterDrift,
    minScale: Float = VibraMotion.RevealOnEnterMinScale,
    durationMs: Int = VibraMotion.RevealOnEnterDurationMs,
    delayMs: Int = 0,
): Modifier =
    composed {
        val reducedMotion = rememberReducedMotion()
        val density = LocalDensity.current
        val driftPx = with(density) { drift.toPx() }
        val initial =
            remember(itemKey, session, reducedMotion) {
                VibraRevealMath.initialProgress(
                    alreadyRevealed = session.isRevealed(itemKey),
                    reducedMotion = reducedMotion,
                )
            }
        val progress = remember(itemKey, session) { Animatable(initial) }
        val placedSignal = remember(itemKey, session) { CompletableDeferred<Unit>() }

        LaunchedEffect(itemKey, session, reducedMotion) {
            if (reducedMotion || session.isRevealed(itemKey)) {
                progress.snapTo(1f)
                session.markRevealed(itemKey)
                return@LaunchedEffect
            }
            try {
                placedSignal.await()
                if (delayMs > 0 && progress.value < 0.01f) {
                    delay(delayMs.toLong())
                }
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = VibraMotion.revealOnEnterSpec(reducedMotion = false, durationMs = durationMs),
                )
            } finally {
                // Only mark revealed if the item actually entered the viewport (not cancelled during off-screen prefetch).
                if (placedSignal.isCompleted || progress.value > 0f) {
                    session.markRevealed(itemKey)
                }
            }
        }

        this
            .onPlaced { placedSignal.complete(Unit) }
            .graphicsLayer {
                val raw = progress.value
                if (raw >= 0.999f) {
                    alpha = 1f
                    translationY = 0f
                    scaleX = 1f
                    scaleY = 1f
                    return@graphicsLayer
                }
                val frame =
                    VibraRevealMath.evaluate(
                        rawProgress = raw,
                        driftPx = driftPx,
                        minScale = minScale,
                    )
                transformOrigin = TransformOrigin(0.5f, 0.5f)
                alpha = frame.alpha
                translationY = frame.translationY
                scaleX = frame.scale
                scaleY = frame.scale
            }
    }
