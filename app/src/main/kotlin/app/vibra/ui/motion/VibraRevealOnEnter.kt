/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalAnimationsDisabled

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
 * - Lean `ModifierNodeElement` (zero `composed {}` slot allocations): already-revealed and
 *   reduced-motion items short-circuit directly to `placeable.place(0, 0)` with zero `Animatable`,
 *   zero coroutine launch, and zero graphics layer.
 * - Waits for actual viewport placement (`onPlaced`) before launching the reveal, so items
 *   pre-composed off-screen by `LazyLayoutPrefetchState` animate smoothly the exact frame
 *   they scroll into view (even when already loaded in memory).
 * - Never leaves any item stuck invisible (`alpha = 0f`): `reducedMotion` snaps immediately to
 *   `1f`, and fast-fling mid-flight disposals mark already-entered items as revealed in `finally`.
 * - Runs strictly in the draw/layer phase via `placeWithLayer` (0 recompositions, 0 relayouts).
 */
fun Modifier.vibraRevealOnEnter(
    itemKey: Any,
    session: VibraRevealSession,
    drift: Dp = VibraMotion.RevealOnEnterDrift,
    minScale: Float = VibraMotion.RevealOnEnterMinScale,
    durationMs: Int = VibraMotion.RevealOnEnterDurationMs,
    delayMs: Int = 0,
): Modifier =
    this then
        VibraRevealOnEnterElement(
            itemKey = itemKey,
            session = session,
            drift = drift,
            minScale = minScale,
            durationMs = durationMs,
            delayMs = delayMs,
        )

private data class VibraRevealOnEnterElement(
    val itemKey: Any,
    val session: VibraRevealSession,
    val drift: Dp,
    val minScale: Float,
    val durationMs: Int,
    val delayMs: Int,
) : ModifierNodeElement<VibraRevealOnEnterNode>() {
    override fun create(): VibraRevealOnEnterNode =
        VibraRevealOnEnterNode(
            itemKey = itemKey,
            session = session,
            drift = drift,
            minScale = minScale,
            durationMs = durationMs,
            delayMs = delayMs,
        )

    override fun update(node: VibraRevealOnEnterNode) {
        node.update(
            itemKey = itemKey,
            session = session,
            drift = drift,
            minScale = minScale,
            durationMs = durationMs,
            delayMs = delayMs,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "vibraRevealOnEnter"
        properties["itemKey"] = itemKey
        properties["drift"] = drift
        properties["minScale"] = minScale
        properties["durationMs"] = durationMs
        properties["delayMs"] = delayMs
    }
}

private class VibraRevealOnEnterNode(
    private var itemKey: Any,
    private var session: VibraRevealSession,
    private var drift: Dp,
    private var minScale: Float,
    private var durationMs: Int,
    private var delayMs: Int,
) : Modifier.Node(),
    CompositionLocalConsumerModifierNode,
    LayoutAwareModifierNode,
    LayoutModifierNode {
    override val shouldAutoInvalidate: Boolean = false

    private var settled: Boolean = false
    private var placedForCurrentKey: Boolean = false
    private var animatable: Animatable<Float, AnimationVector1D>? = null
    private var revealJob: Job? = null
    private var lastPlacedCoordinates: LayoutCoordinates? = null

    private fun isReducedMotion(): Boolean =
        currentValueOf(LocalReducedMotion) || currentValueOf(LocalAnimationsDisabled)

    private fun shouldStartSettled(): Boolean =
        VibraRevealMath.initialProgress(
            alreadyRevealed = session.isRevealed(itemKey),
            reducedMotion = isReducedMotion(),
        ) >= 1f

    private fun ensureAnimatable(): Animatable<Float, AnimationVector1D> =
        animatable ?: Animatable(0f).also { animatable = it }

    override fun onAttach() {
        if (shouldStartSettled()) {
            if (!session.isRevealed(itemKey)) {
                session.markRevealed(itemKey)
            }
            settled = true
            placedForCurrentKey = false
            animatable = null
        } else {
            settled = false
            placedForCurrentKey = false
            animatable = null
        }
    }

    override fun onReset() {
        revealJob?.cancel()
        revealJob = null
        animatable = null
        lastPlacedCoordinates = null
        placedForCurrentKey = false
        settled = false
    }

    override fun onDetach() {
        if (placedForCurrentKey && !settled) {
            session.markRevealed(itemKey)
        }
        revealJob?.cancel()
        revealJob = null
        animatable = null
        lastPlacedCoordinates = null
        placedForCurrentKey = false
    }

    fun update(
        itemKey: Any,
        session: VibraRevealSession,
        drift: Dp,
        minScale: Float,
        durationMs: Int,
        delayMs: Int,
    ) {
        val identityChanged = this.itemKey != itemKey || this.session !== session
        val visualParamsChanged = this.drift != drift || this.minScale != minScale
        if (identityChanged) {
            if (placedForCurrentKey && !settled) {
                this.session.markRevealed(this.itemKey)
            }
            revealJob?.cancel()
            revealJob = null
        }
        this.itemKey = itemKey
        this.session = session
        this.drift = drift
        this.minScale = minScale
        this.durationMs = durationMs
        this.delayMs = delayMs

        if (!isAttached) {
            if (identityChanged) {
                settled = false
                placedForCurrentKey = false
                animatable = null
                lastPlacedCoordinates = null
            }
            return
        }

        if (identityChanged) {
            if (shouldStartSettled()) {
                if (!session.isRevealed(itemKey)) {
                    session.markRevealed(itemKey)
                }
                settled = true
                placedForCurrentKey = false
                animatable = null
                invalidatePlacement()
            } else {
                settled = false
                placedForCurrentKey = false
                animatable = Animatable(0f)
                invalidatePlacement()
                if (lastPlacedCoordinates?.isAttached == true) {
                    startRevealIfNeeded()
                }
            }
        } else if (!settled) {
            if (shouldStartSettled()) {
                if (!session.isRevealed(itemKey)) {
                    session.markRevealed(itemKey)
                }
                revealJob?.cancel()
                revealJob = null
                settled = true
                animatable = null
                invalidatePlacement()
            } else if (visualParamsChanged) {
                invalidatePlacement()
            }
        }
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        lastPlacedCoordinates = coordinates
        startRevealIfNeeded()
    }

    private fun startRevealIfNeeded() {
        if (!isAttached || settled || placedForCurrentKey) return
        if (shouldStartSettled()) {
            if (!session.isRevealed(itemKey)) {
                session.markRevealed(itemKey)
            }
            settled = true
            animatable = null
            invalidatePlacement()
            return
        }
        placedForCurrentKey = true
        val anim = ensureAnimatable()
        val targetKey = itemKey
        val targetSession = session
        val targetDurationMs = durationMs
        val targetDelayMs = delayMs
        revealJob?.cancel()
        revealJob =
            coroutineScope.launch {
                try {
                    if (targetDelayMs > 0 && anim.value < 0.01f) {
                        delay(targetDelayMs.toLong())
                    }
                    anim.animateTo(
                        targetValue = 1f,
                        animationSpec =
                            VibraMotion.revealOnEnterSpec(
                                reducedMotion = false,
                                durationMs = targetDurationMs,
                            ),
                    )
                } finally {
                    // Only mark revealed because this coroutine launches after viewport placement (or progress > 0f).
                    if (placedForCurrentKey || anim.value > 0f) {
                        targetSession.markRevealed(targetKey)
                    }
                    if (isAttached && itemKey == targetKey && session === targetSession && anim.value >= 0.999f) {
                        settled = true
                        animatable = null
                        invalidatePlacement()
                    }
                }
            }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        if (isLookingAhead) {
            return layout(placeable.width, placeable.height) {
                placeable.place(0, 0)
            }
        }
        return layout(placeable.width, placeable.height) {
            if (settled) {
                placeable.place(0, 0)
            } else {
                val anim = ensureAnimatable()
                placeable.placeWithLayer(0, 0) {
                    val raw = anim.value
                    if (raw >= 0.999f) {
                        alpha = 1f
                        translationY = 0f
                        scaleX = 1f
                        scaleY = 1f
                    } else {
                        val frame =
                            VibraRevealMath.evaluate(
                                rawProgress = raw,
                                driftPx = drift.toPx(),
                                minScale = minScale,
                            )
                        transformOrigin = TransformOrigin.Center
                        alpha = frame.alpha
                        translationY = frame.translationY
                        scaleX = frame.scale
                        scaleY = frame.scale
                    }
                }
            }
        }
    }
}
