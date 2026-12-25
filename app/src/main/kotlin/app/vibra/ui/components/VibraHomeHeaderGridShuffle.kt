/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class HeaderShuffleAxis {
    COLUMNS,
    ROWS,
}

/**
 * Shared 3×3 cover grid metrics used by both static bitmap baking and live shuffle drawing so
 * rest frames and shuffle boundary frames align pixel-for-pixel.
 */
internal data class HeaderGridMetrics(
    val gridSize: Int,
    val padding: Int,
    val gap: Int,
    val cellSide: Int,
    val cornerRadius: Float,
    val originX: Float,
    val originY: Float,
    val pitch: Float,
)

internal fun computeHeaderGridMetrics(gridSize: Int): HeaderGridMetrics {
    val cols = HeaderGridShuffleSpec.GridDim
    val rows = HeaderGridShuffleSpec.GridDim
    val padding = (gridSize * 0.02f).roundToInt().coerceAtLeast(4)
    val gap = (gridSize * 0.036f).roundToInt().coerceAtLeast(8)
    val cellW = (gridSize - padding * 2 - gap * (cols - 1)) / cols
    val cellH = (gridSize - padding * 2 - gap * (rows - 1)) / rows
    val cellSide = maxOf(cellW, cellH)
    val corner = (cellSide * 0.16f).coerceAtLeast(8f)
    val totalW = cols * cellSide + (cols - 1) * gap
    val totalH = rows * cellSide + (rows - 1) * gap
    val originX = (gridSize - totalW) * 0.5f
    val originY = (gridSize - totalH) * 0.5f
    return HeaderGridMetrics(
        gridSize = gridSize,
        padding = padding,
        gap = gap,
        cellSide = cellSide,
        cornerRadius = corner,
        originX = originX,
        originY = originY,
        pitch = (cellSide + gap).toFloat(),
    )
}

/** Packed reference to a single tile inside a loaded grid generation (zero per-frame allocations). */
internal object HeaderTileRef {
    fun pack(generation: Int, slot: Int): Long =
        (generation.toLong() shl 32) or (slot.toLong() and 0xFFFF_FFFFL)

    fun generation(packed: Long): Int = (packed ushr 32).toInt()

    fun slot(packed: Long): Int = (packed and 0xFFFF_FFFFL).toInt()
}

/** Centralized timing & motion-blur tokens for the For You header grid refresh shuffle. */
internal object HeaderGridShuffleSpec {
    const val GridDim: Int = 3
    const val TileCount: Int = GridDim * GridDim

    /** Minimum full phases (1 COLUMNS + 1 ROWS) played per refresh so both axes always move. */
    const val MinPhasesPerRefresh: Int = 2

    /** Active shuffle phase duration (ms) for 3 staggered lanes sliding 1 cell each. */
    const val ActiveStepDurationMs: Float = 360f
    const val ActiveLaneStaggerMs: Float = 36f

    /** Settling landing phase duration (ms) with elongated gentle deceleration tail. */
    const val LandingStepDurationMs: Float = 420f
    const val LandingLaneStaggerMs: Float = 40f

    /** Grace window (ms) after refresh completes to let newly fetched covers finish decoding before landing. */
    const val PendingCoverGraceMs: Float = 340f

    /** Early-phase fraction within which an active step can smoothly promote into the final landing step. */
    const val EarlyLandingPromotionFraction: Float = 0.14f

    /** Once landing passes this fraction, lock its target generation so tiles never pop near rest. */
    const val LandingTargetLockFraction: Float = 0.55f

    /** Maximum directional motion-blur half-span relative to grid width (at peak lane speed). */
    const val MaxMotionBlurFraction: Float = 0.062f

    /** Clamps huge frame-time spikes (e.g., background pause) so lanes never teleport. */
    const val MaxFrameDeltaMs: Float = 48f

    /** Exponent warping the landing phase so speed peaks early (~36%) and eases smoothly to rest. */
    private const val LandingWarpPower: Float = 1.45f
    private const val LandingPeakSpeed: Float = 2.18f

    /**
     * C²-continuous active slide curve (`u(0)=0, u(1)=1, u'(0)=u'(1)=0, u''(0)=u''(1)=0`):
     * `u(t) = t - sin(2πt) / (2π)`.
     */
    fun activePosition(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return (x - sin(2.0 * PI * x).toFloat() / (2f * PI.toFloat())).coerceIn(0f, 1f)
    }

    /** Normalized instantaneous velocity (`0..1`) of [activePosition] driving directional motion blur. */
    fun activeBlurFraction(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        // Derivative of activePosition is (1 - cos(2πx)) in [0, 2]; normalize by 2.
        return (0.5f * (1f - cos(2.0 * PI * x).toFloat())).coerceIn(0f, 1f)
    }

    /**
     * Gentle landing slide curve with early acceleration and extended inertial deceleration tail.
     * Preserves zero velocity at both `t = 0` and `t = 1`.
     */
    fun landingPosition(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        val s = 1f - (1f - x).toDouble().pow(LandingWarpPower.toDouble()).toFloat()
        return activePosition(s)
    }

    /** Normalized instantaneous velocity (`0..1`) of [landingPosition] for settling motion blur. */
    fun landingBlurFraction(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        if (x <= 0f || x >= 1f) return 0f
        val oneMinusX = (1f - x).toDouble()
        val s = (1.0 - oneMinusX.pow(LandingWarpPower.toDouble())).toFloat()
        val dsDt = (LandingWarpPower * oneMinusX.pow((LandingWarpPower - 1f).toDouble())).toFloat()
        val duDs = 1f - cos(2.0 * PI * s).toFloat()
        return ((duDs * dsDt) / LandingPeakSpeed).coerceIn(0f, 1f)
    }

    /** Smooth cross-blend executed strictly under the directional motion-blur peak during landing. */
    fun landingTileBlend(t: Float): Float {
        val x = ((t - 0.16f) / 0.44f).coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }
}

/**
 * Reusable zero-allocation frame snapshot populated by [HeaderGridShuffleEngine].
 * Read strictly in draw phase (`drawBehind`).
 */
internal class HeaderGridShuffleFrame {
    var active: Boolean = false
    var isLanding: Boolean = false
    var axis: HeaderShuffleAxis = HeaderShuffleAxis.COLUMNS
    val laneDirections: IntArray = IntArray(HeaderGridShuffleSpec.GridDim) { 1 }
    val laneProgress: FloatArray = FloatArray(HeaderGridShuffleSpec.GridDim)
    val laneBlurFraction: FloatArray = FloatArray(HeaderGridShuffleSpec.GridDim)
    val laneLandingBlend: FloatArray = FloatArray(HeaderGridShuffleSpec.GridDim)
    val gridTiles: LongArray = LongArray(HeaderGridShuffleSpec.TileCount)
    val incomingTiles: LongArray = LongArray(HeaderGridShuffleSpec.GridDim)
    val landingTargetTiles: LongArray = LongArray(HeaderGridShuffleSpec.TileCount)
}

/**
 * Pure, deterministic state machine driving the For You 3×3 backdrop shuffle during pull-to-refresh.
 *
 * Guarantees:
 * - Zero jump on start (`laneProgress = 0`, `laneBlur = 0`, starts from current rest tiles).
 * - Alternating `COLUMNS` ↔ `ROWS` phases with opposite lane directions and organic stagger.
 * - At least [HeaderGridShuffleSpec.MinPhasesPerRefresh] phases (both columns and rows) per refresh.
 * - Seamless settling landing: the final phase decelerates to `offset = 0, blur = 0` with every
 *   cell equal to `targetGeneration` slot `0..8`, making handover to the cached rest node
 *   pixel-identical with zero snap.
 */
internal class HeaderGridShuffleEngine(
    initialGeneration: Int = 0,
) {
    private var targetGeneration: Int = initialGeneration
    private var landingTargetGeneration: Int = initialGeneration
    private var lastSettledGeneration: Int = initialGeneration
    private var refreshing: Boolean = false
    private var pendingCoverLoad: Boolean = false
    private var reducedMotion: Boolean = false

    private var active: Boolean = false
    private var isLandingStep: Boolean = false
    private var promotedLanding: Boolean = false
    private var completedSteps: Int = 0
    private var stepIndex: Int = 0
    private var stepElapsedMs: Float = 0f
    private var postRefreshWaitMs: Float = 0f
    private var incomingCursor: Int = 0
    private var axis: HeaderShuffleAxis = HeaderShuffleAxis.COLUMNS
    private val laneDirections = IntArray(HeaderGridShuffleSpec.GridDim)
    private val gridTiles = LongArray(HeaderGridShuffleSpec.TileCount) { slot ->
        HeaderTileRef.pack(initialGeneration, slot)
    }
    private val incomingTiles = LongArray(HeaderGridShuffleSpec.GridDim)

    val frame: HeaderGridShuffleFrame = HeaderGridShuffleFrame()

    init {
        syncFrame()
    }

    val isActive: Boolean
        get() = active

    /** Generation that the grid is currently displaying at rest (or landed onto). */
    val settledGeneration: Int
        get() = lastSettledGeneration

    fun setReducedMotion(enabled: Boolean) {
        reducedMotion = enabled
        if (enabled && active) {
            snapToRestTarget()
        }
    }

    fun onTargetGenerationChanged(generation: Int) {
        if (generation == targetGeneration) return
        targetGeneration = generation
        if (!active) {
            landingTargetGeneration = generation
            lastSettledGeneration = generation
            fillGridWithGeneration(generation)
            syncFrame()
        } else {
            val stepDur = currentStepDurationMs()
            val canUpdateLandingTarget =
                !isLandingStep || stepElapsedMs <= stepDur * HeaderGridShuffleSpec.LandingTargetLockFraction
            if (canUpdateLandingTarget) {
                landingTargetGeneration = generation
                fillLandingTargets(landingTargetGeneration)
            }
        }
    }

    fun onRefreshStateChanged(
        isRefreshing: Boolean,
        hasPendingCoverLoad: Boolean,
    ): Boolean {
        refreshing = isRefreshing
        pendingCoverLoad = hasPendingCoverLoad
        if (reducedMotion) {
            if (active) snapToRestTarget()
            return false
        }
        if (isRefreshing) {
            postRefreshWaitMs = 0f
            if (!active) {
                startShuffleSession()
            } else if (isLandingStep) {
                // User re-triggered refresh mid-landing: finish this step cleanly and keep shuffling.
                isLandingStep = false
                promotedLanding = false
            }
        } else if (active && !isLandingStep && !pendingCoverLoad) {
            maybePromoteActiveStepToLanding()
        }
        return active
    }

    /**
     * Advances the shuffle clock by [deltaMs] milliseconds and updates [frame] in place.
     * Returns `true` while the animation must keep ticking, `false` once completely at rest.
     */
    fun advance(deltaMs: Float): Boolean {
        if (!active) return false
        if (reducedMotion) {
            snapToRestTarget()
            return false
        }

        val dt = deltaMs.coerceIn(0f, HeaderGridShuffleSpec.MaxFrameDeltaMs)
        if (!refreshing) {
            postRefreshWaitMs += dt
            if (!isLandingStep && !pendingCoverLoad) {
                maybePromoteActiveStepToLanding()
            }
        } else {
            postRefreshWaitMs = 0f
        }

        stepElapsedMs += dt
        val stepDuration = currentStepDurationMs()

        if (stepElapsedMs >= stepDuration) {
            val overflow = (stepElapsedMs - stepDuration).coerceAtMost(HeaderGridShuffleSpec.MaxFrameDeltaMs)
            commitCurrentStep()
            completedSteps++

            if (isLandingStep && !refreshing) {
                // Exact pixel-identical landing completed: return to zero-cost cached rest state.
                active = false
                isLandingStep = false
                promotedLanding = false
                stepElapsedMs = 0f
                lastSettledGeneration = landingTargetGeneration
                fillGridWithGeneration(landingTargetGeneration)
                syncFrame()
                return false
            }

            // Decide whether the next phase should be active or the final settling landing phase.
            stepIndex++
            val readyToLand =
                !refreshing &&
                    completedSteps >= HeaderGridShuffleSpec.MinPhasesPerRefresh - 1 &&
                    (!pendingCoverLoad || postRefreshWaitMs >= HeaderGridShuffleSpec.PendingCoverGraceMs)
            beginStep(
                landing = readyToLand,
                initialElapsedMs = if (readyToLand) 0f else overflow * 0.25f,
            )
        }

        syncFrame()
        return active
    }

    private fun maybePromoteActiveStepToLanding() {
        // Only promote early enough that landingTileBlend is still 0.0 on all 3 lanes (zero visual jump)
        // and only after at least one full previous phase so both COLUMNS and ROWS always play.
        if (completedSteps < HeaderGridShuffleSpec.MinPhasesPerRefresh - 1) return
        val maxPromoteMs = HeaderGridShuffleSpec.ActiveStepDurationMs * HeaderGridShuffleSpec.EarlyLandingPromotionFraction
        if (stepElapsedMs <= maxPromoteMs) {
            isLandingStep = true
            promotedLanding = true
            landingTargetGeneration = targetGeneration
            fillLandingTargets(landingTargetGeneration)
        }
    }

    private fun startShuffleSession() {
        active = true
        completedSteps = 0
        stepIndex = 0
        postRefreshWaitMs = 0f
        landingTargetGeneration = targetGeneration
        fillGridWithGeneration(targetGeneration)
        beginStep(landing = false, initialElapsedMs = 0f)
        syncFrame()
    }

    private fun beginStep(
        landing: Boolean,
        initialElapsedMs: Float,
    ) {
        isLandingStep = landing
        promotedLanding = false
        stepElapsedMs = initialElapsedMs
        landingTargetGeneration = targetGeneration
        axis = if (stepIndex % 2 == 0) HeaderShuffleAxis.COLUMNS else HeaderShuffleAxis.ROWS
        val cycleParity = (stepIndex / 2) % 2
        if (cycleParity == 0) {
            laneDirections[0] = 1
            laneDirections[1] = -1
            laneDirections[2] = 1
        } else {
            laneDirections[0] = -1
            laneDirections[1] = 1
            laneDirections[2] = -1
        }
        fillLandingTargets(landingTargetGeneration)
        chooseIncomingTiles(landing)
    }

    private fun chooseIncomingTiles(landing: Boolean) {
        for (lane in 0 until HeaderGridShuffleSpec.GridDim) {
            val dir = laneDirections[lane]
            if (landing) {
                val entrySlot = entrySlotForLane(axis, lane, dir)
                incomingTiles[lane] = HeaderTileRef.pack(landingTargetGeneration, entrySlot)
            } else {
                // Avoid placing an identical cover directly adjacent to the edge tile it slides next to.
                val adjacentSlot = entrySlotForLane(axis, lane, dir)
                val adjacentTile = gridTiles[adjacentSlot]
                val oppositeSlot = exitSlotForLane(axis, lane, dir)
                val oppositeTile = gridTiles[oppositeSlot]
                var chosen = HeaderTileRef.pack(targetGeneration, incomingCursor % HeaderGridShuffleSpec.TileCount)
                for (attempt in 0 until HeaderGridShuffleSpec.TileCount) {
                    val candidateSlot = (incomingCursor + attempt) % HeaderGridShuffleSpec.TileCount
                    val candidate = HeaderTileRef.pack(targetGeneration, candidateSlot)
                    if (candidate != adjacentTile && candidate != oppositeTile) {
                        chosen = candidate
                        incomingCursor = (candidateSlot + 1) % HeaderGridShuffleSpec.TileCount
                        break
                    }
                }
                incomingTiles[lane] = chosen
            }
        }
    }

    private fun commitCurrentStep() {
        if (isLandingStep) {
            fillGridWithGeneration(landingTargetGeneration)
            return
        }
        for (lane in 0 until HeaderGridShuffleSpec.GridDim) {
            val dir = laneDirections[lane]
            val incoming = incomingTiles[lane]
            if (axis == HeaderShuffleAxis.COLUMNS) {
                if (dir > 0) {
                    gridTiles[2 * 3 + lane] = gridTiles[1 * 3 + lane]
                    gridTiles[1 * 3 + lane] = gridTiles[0 * 3 + lane]
                    gridTiles[0 * 3 + lane] = incoming
                } else {
                    gridTiles[0 * 3 + lane] = gridTiles[1 * 3 + lane]
                    gridTiles[1 * 3 + lane] = gridTiles[2 * 3 + lane]
                    gridTiles[2 * 3 + lane] = incoming
                }
            } else {
                val rowBase = lane * 3
                if (dir > 0) {
                    gridTiles[rowBase + 2] = gridTiles[rowBase + 1]
                    gridTiles[rowBase + 1] = gridTiles[rowBase + 0]
                    gridTiles[rowBase + 0] = incoming
                } else {
                    gridTiles[rowBase + 0] = gridTiles[rowBase + 1]
                    gridTiles[rowBase + 1] = gridTiles[rowBase + 2]
                    gridTiles[rowBase + 2] = incoming
                }
            }
        }
    }

    private fun snapToRestTarget() {
        active = false
        isLandingStep = false
        promotedLanding = false
        stepElapsedMs = 0f
        postRefreshWaitMs = 0f
        landingTargetGeneration = targetGeneration
        lastSettledGeneration = targetGeneration
        fillGridWithGeneration(targetGeneration)
        syncFrame()
    }

    private fun fillGridWithGeneration(generation: Int) {
        for (slot in 0 until HeaderGridShuffleSpec.TileCount) {
            gridTiles[slot] = HeaderTileRef.pack(generation, slot)
        }
    }

    private fun fillLandingTargets(generation: Int) {
        for (slot in 0 until HeaderGridShuffleSpec.TileCount) {
            frame.landingTargetTiles[slot] = HeaderTileRef.pack(generation, slot)
        }
    }

    private fun useLandingCurve(): Boolean = isLandingStep && !promotedLanding

    private fun currentStepDurationMs(): Float =
        if (useLandingCurve()) HeaderGridShuffleSpec.LandingStepDurationMs else HeaderGridShuffleSpec.ActiveStepDurationMs

    private fun currentLaneStaggerMs(): Float =
        if (useLandingCurve()) HeaderGridShuffleSpec.LandingLaneStaggerMs else HeaderGridShuffleSpec.ActiveLaneStaggerMs

    private fun syncFrame() {
        frame.active = active
        frame.isLanding = isLandingStep
        frame.axis = axis
        for (i in 0 until HeaderGridShuffleSpec.TileCount) {
            frame.gridTiles[i] = gridTiles[i]
        }
        fillLandingTargets(landingTargetGeneration)

        if (!active) {
            for (lane in 0 until HeaderGridShuffleSpec.GridDim) {
                frame.laneDirections[lane] = 1
                frame.laneProgress[lane] = 0f
                frame.laneBlurFraction[lane] = 0f
                frame.laneLandingBlend[lane] = 0f
                frame.incomingTiles[lane] = gridTiles[lane]
            }
            return
        }

        val stepDuration = currentStepDurationMs()
        val stagger = currentLaneStaggerMs()
        val laneDuration = (stepDuration - stagger * (HeaderGridShuffleSpec.GridDim - 1)).coerceAtLeast(1f)
        val landingCurve = useLandingCurve()
        for (lane in 0 until HeaderGridShuffleSpec.GridDim) {
            frame.laneDirections[lane] = laneDirections[lane]
            frame.incomingTiles[lane] = incomingTiles[lane]
            val rawT = ((stepElapsedMs - lane * stagger) / laneDuration).coerceIn(0f, 1f)
            if (landingCurve) {
                frame.laneProgress[lane] = HeaderGridShuffleSpec.landingPosition(rawT)
                frame.laneBlurFraction[lane] = HeaderGridShuffleSpec.landingBlurFraction(rawT)
            } else {
                frame.laneProgress[lane] = HeaderGridShuffleSpec.activePosition(rawT)
                frame.laneBlurFraction[lane] = HeaderGridShuffleSpec.activeBlurFraction(rawT)
            }
            frame.laneLandingBlend[lane] =
                if (isLandingStep) HeaderGridShuffleSpec.landingTileBlend(rawT) else 0f
        }
    }

    private fun entrySlotForLane(axis: HeaderShuffleAxis, lane: Int, dir: Int): Int =
        if (axis == HeaderShuffleAxis.COLUMNS) {
            if (dir > 0) 0 * 3 + lane else 2 * 3 + lane
        } else {
            val rowBase = lane * 3
            if (dir > 0) rowBase + 0 else rowBase + 2
        }

    private fun exitSlotForLane(axis: HeaderShuffleAxis, lane: Int, dir: Int): Int =
        if (axis == HeaderShuffleAxis.COLUMNS) {
            if (dir > 0) 2 * 3 + lane else 0 * 3 + lane
        } else {
            val rowBase = lane * 3
            if (dir > 0) rowBase + 2 else rowBase + 0
        }
}
