/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.ui.motion

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A light bounce when an element is pressed. Song rows and tiles use it, so starting a song gets
 * a small physical answer wherever it is.
 *
 * - A quick tap squishes and springs back in one kick.
 * - Holding the finger down keeps the element squished (also through a long press, which opens
 *   the element's menu as usual); it springs back only when the finger lifts.
 * - If the finger starts to scroll or swipe, the element lets go at once.
 * The squish waits for the system tap timeout before showing, so a finger that is only starting a
 * scroll never dents the rows it lands on.
 *
 * It only observes the pointer (initial pass, nothing consumed), so the element's own
 * click/long-click, ripple, swipe and drag handling run unchanged. The innermost bouncing element
 * under the finger owns the press, so nested surfaces never bounce together. A part of the
 * element that has its own action (a ⋮ button, a checkbox) is marked with [noTapBounce] and
 * doesn't bounce it.
 *
 * The scale applies to what follows it in the modifier chain: it must come before the clip and
 * background of the surface, or the surface stays still while its ripple and content shrink.
 */
class TapBounce internal constructor(
    internal val nudge: LiquidNudge = LiquidNudge(),
) {
    internal var skippedPointer: PointerId? = null

    /** The pointer this bounce already follows: a second input on the same bounce stays out. */
    internal var claimedPointer: PointerId? = null
}

private val tapOwners = mutableMapOf<PointerId, Any>()

@Composable
fun rememberTapBounce(): TapBounce = remember { TapBounce() }

/** Scales the element down by [squash] at the peak of a tap and springs it back. */
fun Modifier.tapBounce(
    bounce: TapBounce,
    squash: Float = TapSquash,
): Modifier = tapBounceLayer(bounce, squash).tapBounceInput(bounce)

/** Only the scale of [bounce]; its presses come from a [tapBounceInput] further in. */
fun Modifier.tapBounceLayer(
    bounce: TapBounce?,
    squash: Float = TapSquash,
): Modifier =
    if (bounce != null) {
        this.then(TapBounceLayerElement(bounce.nudge, squash))
    } else {
        this
    }

/** Only the press tracking of [bounce], for a layer placed further out ([tapBounceLayer]). */
fun Modifier.tapBounceInput(
    bounce: TapBounce,
    enabled: Boolean = true,
): Modifier = this.then(TapBounceInputElement(bounce, enabled))

/** Taps that start on this part of a [tapBounce] element leave the element still. */
fun Modifier.noTapBounce(bounce: TapBounce): Modifier =
    this.then(NoTapBounceElement(bounce))

/**
 * True where the shared bounce is switched off (a preview, a control that animates on its own).
 * Children inherit it unchanged: a surface never sets it for its own content.
 */
val LocalHasTapBounce = compositionLocalOf { false }

/**
 * The bounce of the surface whose own modifier chain is being built. A shared click modifier in
 * that chain feeds this bounce instead of scaling only what comes after it, so background, mask
 * and ripple move as one. The content of the surface sees the outer value again.
 */
private val LocalTapBounceHost = compositionLocalOf<TapBounce?> { null }

/**
 * A surface that draws clip and background before a caller-supplied click modifier (song rows,
 * engine list rows). [layout] gets the surface's bounce — null when bounce is off — to put first in
 * its chain with [tapBounceLayer]; it wraps its children in [TapBounceHostContent], so a menu
 * button or a checkbox inside keeps its own bounce.
 */
@Composable
fun TapBounceHost(layout: @Composable (bounce: TapBounce?) -> Unit) {
    val bounce = if (LocalHasTapBounce.current) null else rememberTapBounce()
    CompositionLocalProvider(LocalTapBounceHost provides bounce) { layout(bounce) }
}

/** The children of a [TapBounceHost] surface: their click modifiers bounce on their own. */
@Composable
fun TapBounceHostContent(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTapBounceHost provides null, content = content)
}

/** The bounce of a shared click modifier: the host's when inside one, its own otherwise. */
internal fun Modifier.sharedTapBounce(enabled: Boolean): Modifier =
    if (!enabled) this else this.then(SharedTapBounceElement(enabled))

/** How a press of the [tapBounce] element ended (or that it is still going on). */
internal enum class PressOutcome { Lifted, Moved, Held }

/**
 * Waits until the finger of [down] lifts ([PressOutcome.Lifted]) or travels past [slop], i.e. a
 * scroll or swipe took over ([PressOutcome.Moved]). A cancelled pointer counts as moved.
 */
internal suspend fun AwaitPointerEventScope.awaitPressEnd(
    down: PointerInputChange,
    slop: Float,
): PressOutcome {
    while (true) {
        val change =
            awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                ?: return PressOutcome.Moved
        if (change.changedToUpIgnoreConsumed()) return PressOutcome.Lifted
        if ((change.position - down.position).getDistance() > slop) return PressOutcome.Moved
    }
}

internal const val TapSquash = 0.04f

/** Android's tap timeout (ViewConfiguration.getTapTimeout): below it a press is still a "tap". */
internal const val TapTimeoutMillis = 100L

/** A control with its own animation claims the pointer so its enclosing card stays still. */
fun Modifier.independentTapFeedback(): Modifier = this.then(IndependentTapFeedbackElement)

private class TapBounceLayerElement(
    private val nudge: LiquidNudge,
    private val squash: Float,
) : ModifierNodeElement<TapBounceLayerNode>() {
    override fun create(): TapBounceLayerNode = TapBounceLayerNode(nudge, squash)

    override fun update(node: TapBounceLayerNode) {
        node.nudge = nudge
        node.squash = squash
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "tapBounceLayer"
        properties["squash"] = squash
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TapBounceLayerElement) return false
        return nudge === other.nudge && squash == other.squash
    }

    override fun hashCode(): Int = 31 * System.identityHashCode(nudge) + squash.hashCode()
}

private class TapBounceLayerNode(
    var nudge: LiquidNudge,
    var squash: Float,
) : LayoutModifierNode, Modifier.Node() {
    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            if (!nudge.isLayerActive) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    val s = 1f - squash * nudge.currentValue
                    scaleX = s
                    scaleY = s
                }
            }
        }
    }
}

private class TapBounceInputElement(
    private val bounce: TapBounce,
    private val enabled: Boolean,
) : ModifierNodeElement<TapBounceInputNode>() {
    override fun create(): TapBounceInputNode = TapBounceInputNode(bounce, enabled)

    override fun update(node: TapBounceInputNode) {
        if (node.bounce !== bounce) {
            node.cancelTracking()
            node.bounce = bounce
        }
        if (node.enabled != enabled) {
            node.enabled = enabled
            if (!enabled) node.cancelTracking()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "tapBounceInput"
        properties["enabled"] = enabled
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TapBounceInputElement) return false
        return bounce === other.bounce && enabled == other.enabled
    }

    override fun hashCode(): Int = 31 * System.identityHashCode(bounce) + enabled.hashCode()
}

private abstract class BaseTapBouncePointerNode :
    PointerInputModifierNode,
    CompositionLocalConsumerModifierNode,
    Modifier.Node() {
    private var trackedPointerId: PointerId? = null
    private var trackedBounce: TapBounce? = null
    private var downPosition: Offset = Offset.Zero
    private var holdJob: Job? = null
    private var isHoldingPressed = false

    protected fun bindNudge(bounce: TapBounce) {
        val scheme = currentValueOf(LocalVibraMotionScheme)
        val reduced = currentValueOf(LocalReducedMotion)
        val out: FiniteAnimationSpec<Float> = if (reduced) snap() else scheme.spatial(LiquidSpeed.Fast)
        val back: FiniteAnimationSpec<Float> = if (reduced) snap() else scheme.spatial(LiquidSpeed.Default)
        bounce.nudge.bind(coroutineScope, out, back)
    }

    protected fun handlePointerEvent(
        bounce: TapBounce?,
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
    ) {
        if (pass != PointerEventPass.Initial) return
        if (bounce == null) {
            if (trackedPointerId != null) cancelTracking()
            return
        }

        val currentId = trackedPointerId
        if (currentId == null) {
            val down = pointerEvent.changes.firstOrNull { it.changedToDownIgnoreConsumed() } ?: return
            if (bounce.claimedPointer == down.id) return
            trackedPointerId = down.id
            trackedBounce = bounce
            downPosition = down.position
            bounce.claimedPointer = down.id
            tapOwners[down.id] = bounce
            bounce.skippedPointer = null
            isHoldingPressed = false
            holdJob?.cancel()
            val pointerId = down.id
            holdJob =
                coroutineScope.launch {
                    delay(TapTimeoutMillis)
                    if (isAttached &&
                        trackedPointerId == pointerId &&
                        trackedBounce === bounce &&
                        tapOwners[pointerId] === bounce &&
                        bounce.skippedPointer != pointerId
                    ) {
                        bindNudge(bounce)
                        isHoldingPressed = true
                        bounce.nudge.press()
                    }
                }
            return
        }

        val activeBounce = trackedBounce ?: bounce
        val change = pointerEvent.changes.firstOrNull { it.id == currentId }
        if (change == null) {
            cancelTracking()
            return
        }
        if (change.changedToUpIgnoreConsumed()) {
            val wasHolding = isHoldingPressed
            val isOwner = tapOwners[currentId] === activeBounce && activeBounce.skippedPointer != currentId
            holdJob?.cancel()
            holdJob = null
            isHoldingPressed = false
            if (tapOwners[currentId] === activeBounce) tapOwners.remove(currentId)
            if (activeBounce.claimedPointer == currentId) activeBounce.claimedPointer = null
            trackedPointerId = null
            trackedBounce = null
            if (isOwner) {
                bindNudge(activeBounce)
                if (wasHolding) {
                    activeBounce.nudge.release()
                } else {
                    activeBounce.nudge.kick()
                }
            }
            return
        }
        val slop = currentValueOf(LocalViewConfiguration).touchSlop
        if (!change.pressed || (change.position - downPosition).getDistance() > slop) {
            cancelTracking()
        }
    }

    fun cancelTracking() {
        val id = trackedPointerId
        val activeBounce = trackedBounce
        holdJob?.cancel()
        holdJob = null
        if (isHoldingPressed && activeBounce != null) {
            isHoldingPressed = false
            if (isAttached) bindNudge(activeBounce)
            activeBounce.nudge.release()
        } else {
            isHoldingPressed = false
        }
        if (id != null && activeBounce != null) {
            if (tapOwners[id] === activeBounce) tapOwners.remove(id)
            if (activeBounce.claimedPointer == id) activeBounce.claimedPointer = null
        }
        trackedPointerId = null
        trackedBounce = null
    }

    protected open fun boundBounceForDetach(): TapBounce? = trackedBounce

    override fun onCancelPointerInput() {
        cancelTracking()
    }

    override fun onDetach() {
        val bounceToReset = boundBounceForDetach()
        cancelTracking()
        bounceToReset?.nudge?.resetIfBoundTo(coroutineScope)
    }
}

private class TapBounceInputNode(
    var bounce: TapBounce,
    var enabled: Boolean,
) : BaseTapBouncePointerNode() {
    override fun boundBounceForDetach(): TapBounce = bounce

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        handlePointerEvent(if (enabled) bounce else null, pointerEvent, pass)
    }
}

private class NoTapBounceElement(
    private val bounce: TapBounce,
) : ModifierNodeElement<NoTapBounceNode>() {
    override fun create(): NoTapBounceNode = NoTapBounceNode(bounce)

    override fun update(node: NoTapBounceNode) {
        node.bounce = bounce
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "noTapBounce"
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NoTapBounceElement) return false
        return bounce === other.bounce
    }

    override fun hashCode(): Int = System.identityHashCode(bounce)
}

private class NoTapBounceNode(
    var bounce: TapBounce,
) : PointerInputModifierNode, Modifier.Node() {
    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        if (pass != PointerEventPass.Initial) return
        val down = pointerEvent.changes.firstOrNull { it.changedToDownIgnoreConsumed() } ?: return
        bounce.skippedPointer = down.id
    }

    override fun onCancelPointerInput() = Unit
}

private class SharedTapBounceElement(
    private val enabled: Boolean,
) : ModifierNodeElement<SharedTapBounceNode>() {
    override fun create(): SharedTapBounceNode = SharedTapBounceNode(enabled)

    override fun update(node: SharedTapBounceNode) {
        if (node.enabled != enabled) {
            node.enabled = enabled
            if (!enabled) node.cancelTracking()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "sharedTapBounce"
        properties["enabled"] = enabled
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SharedTapBounceElement) return false
        return enabled == other.enabled
    }

    override fun hashCode(): Int = enabled.hashCode()
}

private class SharedTapBounceNode(
    var enabled: Boolean,
) : BaseTapBouncePointerNode(), LayoutModifierNode {
    private var ownBounce: TapBounce? = null
    private var lastBoundBounce: TapBounce? = null

    private fun resolveTargetBounce(): Pair<TapBounce?, Boolean> {
        if (!enabled) return null to false
        val host = currentValueOf(LocalTapBounceHost)
        if (host != null) {
            lastBoundBounce = host
            return host to false
        }
        if (currentValueOf(LocalHasTapBounce)) return null to false
        val local = ownBounce ?: TapBounce().also { ownBounce = it }
        lastBoundBounce = local
        return local to true
    }

    override fun boundBounceForDetach(): TapBounce? = lastBoundBounce ?: ownBounce

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        val (bounce, _) = resolveTargetBounce()
        handlePointerEvent(bounce, pointerEvent, pass)
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val (bounce, scalesOwn) = resolveTargetBounce()
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            if (!scalesOwn || bounce == null || !bounce.nudge.isLayerActive) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    val s = 1f - TapSquash * bounce.nudge.currentValue
                    scaleX = s
                    scaleY = s
                }
            }
        }
    }
}

private data object IndependentTapFeedbackElement : ModifierNodeElement<IndependentTapFeedbackNode>() {
    override fun create(): IndependentTapFeedbackNode = IndependentTapFeedbackNode()

    override fun update(node: IndependentTapFeedbackNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "independentTapFeedback"
    }
}

private class IndependentTapFeedbackNode : PointerInputModifierNode, Modifier.Node() {
    private val owner = Any()
    private val activePointers = HashSet<PointerId>()

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        if (pass != PointerEventPass.Initial) return
        for (change in pointerEvent.changes) {
            if (change.changedToDownIgnoreConsumed()) {
                tapOwners[change.id] = owner
                activePointers.add(change.id)
            } else if (change.id in activePointers && (!change.pressed || change.changedToUpIgnoreConsumed())) {
                if (tapOwners[change.id] === owner) tapOwners.remove(change.id)
                activePointers.remove(change.id)
            }
        }
    }

    private fun clearAll() {
        for (id in activePointers) {
            if (tapOwners[id] === owner) tapOwners.remove(id)
        }
        activePointers.clear()
    }

    override fun onCancelPointerInput() = clearAll()

    override fun onDetach() = clearAll()
}
