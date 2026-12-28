/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraHomeHeaderGridShuffleTest {
    @Test
    fun restStateStartsAlignedWithZeroProgressAndZeroBlur() {
        val engine = HeaderGridShuffleEngine(initialGeneration = 3)
        assertFalse(engine.isActive)
        assertFalse(engine.frame.active)
        assertEquals(3, engine.settledGeneration)
        for (lane in 0 until HeaderGridShuffleSpec.GridDim) {
            assertEquals(0f, engine.frame.laneProgress[lane], 0.0001f)
            assertEquals(0f, engine.frame.laneBlurFraction[lane], 0.0001f)
            assertEquals(0f, engine.frame.laneLandingBlend[lane], 0.0001f)
        }
        for (slot in 0 until HeaderGridShuffleSpec.TileCount) {
            assertEquals(HeaderTileRef.pack(3, slot), engine.frame.gridTiles[slot])
        }
    }

    @Test
    fun motionCurvesAreSmoothWithZeroVelocityAtEndpoints() {
        assertEquals(0f, HeaderGridShuffleSpec.activePosition(0f), 0.0001f)
        assertEquals(0.5f, HeaderGridShuffleSpec.activePosition(0.5f), 0.0001f)
        assertEquals(1f, HeaderGridShuffleSpec.activePosition(1f), 0.0001f)
        assertEquals(0f, HeaderGridShuffleSpec.activeBlurFraction(0f), 0.0001f)
        assertEquals(1f, HeaderGridShuffleSpec.activeBlurFraction(0.5f), 0.0001f)
        assertEquals(0f, HeaderGridShuffleSpec.activeBlurFraction(1f), 0.0001f)

        assertEquals(0f, HeaderGridShuffleSpec.landingPosition(0f), 0.0001f)
        assertEquals(1f, HeaderGridShuffleSpec.landingPosition(1f), 0.0001f)
        assertEquals(0f, HeaderGridShuffleSpec.landingBlurFraction(0f), 0.0001f)
        assertEquals(0f, HeaderGridShuffleSpec.landingBlurFraction(1f), 0.0001f)
        assertTrue(HeaderGridShuffleSpec.landingBlurFraction(0.36f) > 0.7f)

        // Monotonicity check across 100 samples
        var prevActive = 0f
        var prevLanding = 0f
        for (i in 1..100) {
            val t = i / 100f
            val a = HeaderGridShuffleSpec.activePosition(t)
            val l = HeaderGridShuffleSpec.landingPosition(t)
            assertTrue("Active curve must be non-decreasing at t=$t", a >= prevActive - 0.0001f)
            assertTrue("Landing curve must be non-decreasing at t=$t", l >= prevLanding - 0.0001f)
            prevActive = a
            prevLanding = l
        }
    }

    @Test
    fun shortRefreshAlwaysRunsBothColumnsAndRowsBeforeZeroSnapLanding() {
        val engine = HeaderGridShuffleEngine(initialGeneration = 1)
        assertTrue(engine.onRefreshStateChanged(isRefreshing = true, hasPendingCoverLoad = false))
        assertEquals(HeaderShuffleAxis.COLUMNS, engine.frame.axis)
        // First frame must start cleanly at 0 progress and 0 blur (zero start snap).
        assertEquals(0f, engine.frame.laneProgress[0], 0.0001f)
        assertEquals(0f, engine.frame.laneBlurFraction[0], 0.0001f)

        // Refresh finishes very quickly (after 80 ms), while still in phase 0 (COLUMNS).
        val seenAxes = mutableSetOf<HeaderShuffleAxis>()
        var peakBlur = 0f
        var elapsed = 0f
        var frames = 0
        while (engine.isActive && frames < 400) {
            seenAxes += engine.frame.axis
            for (lane in 0 until HeaderGridShuffleSpec.GridDim) {
                if (engine.frame.laneBlurFraction[lane] > peakBlur) {
                    peakBlur = engine.frame.laneBlurFraction[lane]
                }
            }
            if (elapsed >= 80f && elapsed < 96f) {
                engine.onRefreshStateChanged(isRefreshing = false, hasPendingCoverLoad = false)
            }
            engine.advance(16f)
            elapsed += 16f
            frames++
        }

        assertFalse("Shuffle must settle back to rest after refresh completes", engine.isActive)
        assertTrue("Both COLUMNS and ROWS must animate during a refresh", HeaderShuffleAxis.COLUMNS in seenAxes && HeaderShuffleAxis.ROWS in seenAxes)
        assertTrue("Directional motion blur must reach a visible peak during shuffle", peakBlur > 0.85f)
        assertEquals(1, engine.settledGeneration)
        for (slot in 0 until HeaderGridShuffleSpec.TileCount) {
            assertEquals(HeaderTileRef.pack(1, slot), engine.frame.gridTiles[slot])
        }
        for (lane in 0 until HeaderGridShuffleSpec.GridDim) {
            assertEquals(0f, engine.frame.laneProgress[lane], 0.0001f)
            assertEquals(0f, engine.frame.laneBlurFraction[lane], 0.0001f)
        }
    }

    @Test
    fun freshCoversArrivingDuringRefreshLandPixelIdenticallyOnNewGeneration() {
        val engine = HeaderGridShuffleEngine(initialGeneration = 1)
        engine.onRefreshStateChanged(isRefreshing = true, hasPendingCoverLoad = true)

        // Run ~500 ms (into phase 2 ROWS) while refreshing.
        repeat(32) { engine.advance(16f) }
        assertTrue(engine.isActive)
        assertEquals(HeaderShuffleAxis.ROWS, engine.frame.axis)

        // New covers finish downloading (generation 2) and refresh ends.
        engine.onTargetGenerationChanged(2)
        engine.onRefreshStateChanged(isRefreshing = false, hasPendingCoverLoad = false)

        var sawLandingBlend = false
        var steps = 0
        while (engine.isActive && steps < 250) {
            if (engine.frame.isLanding && engine.frame.laneLandingBlend[0] > 0.5f) {
                sawLandingBlend = true
            }
            engine.advance(16f)
            steps++
        }

        assertFalse(engine.isActive)
        assertTrue("Landing phase should smoothly blend tiles onto new generation", sawLandingBlend)
        assertEquals(2, engine.settledGeneration)
        for (slot in 0 until HeaderGridShuffleSpec.TileCount) {
            assertEquals(HeaderTileRef.pack(2, slot), engine.frame.gridTiles[slot])
        }
    }

    @Test
    fun oppositeLaneDirectionsAndStaggerProduceDistinctLaneMotion() {
        val engine = HeaderGridShuffleEngine(initialGeneration = 0)
        engine.onRefreshStateChanged(isRefreshing = true, hasPendingCoverLoad = false)

        // Advance into the first third of the COLUMNS phase so stagger differentiates lanes.
        repeat(7) { engine.advance(16f) } // 112 ms
        assertEquals(1, engine.frame.laneDirections[0])
        assertEquals(-1, engine.frame.laneDirections[1])
        assertEquals(1, engine.frame.laneDirections[2])
        assertTrue(
            "Staggered lanes must trail one another organically",
            engine.frame.laneProgress[0] > engine.frame.laneProgress[1] &&
                engine.frame.laneProgress[1] > engine.frame.laneProgress[2],
        )
    }

    @Test
    fun pendingCoverLoadKeepsMovingUntilDecodeCompletes() {
        val engine = HeaderGridShuffleEngine(initialGeneration = 1)
        engine.onRefreshStateChanged(isRefreshing = true, hasPendingCoverLoad = true)

        // Finish phase 0 (COLUMNS) while still refreshing, enter phase 1 (ROWS).
        repeat(24) { engine.advance(16f) }
        assertEquals(HeaderShuffleAxis.ROWS, engine.frame.axis)

        // Refresh ends, but new cover bitmaps are still decoding for another 3.2 seconds.
        engine.onRefreshStateChanged(isRefreshing = false, hasPendingCoverLoad = true)
        repeat(200) { engine.advance(16f) }
        assertTrue(engine.isActive)

        // Covers arrive -> generation 2, pending load clears.
        engine.onTargetGenerationChanged(2)
        engine.onRefreshStateChanged(isRefreshing = false, hasPendingCoverLoad = false)

        var safety = 0
        while (engine.isActive && safety < 250) {
            engine.advance(16f)
            safety++
        }

        assertFalse(engine.isActive)
        assertEquals(2, engine.settledGeneration)
        for (slot in 0 until HeaderGridShuffleSpec.TileCount) {
            assertEquals(HeaderTileRef.pack(2, slot), engine.frame.gridTiles[slot])
        }
    }

    @Test
    fun retriggeringRefreshMidLandingContinuesSmoothlyWithoutResetting() {
        val engine = HeaderGridShuffleEngine(initialGeneration = 1)
        engine.onRefreshStateChanged(isRefreshing = true, hasPendingCoverLoad = false)
        repeat(25) { engine.advance(16f) }
        engine.onRefreshStateChanged(isRefreshing = false, hasPendingCoverLoad = false)

        // Advance until landing step begins.
        var safety = 0
        while (engine.isActive && !engine.frame.isLanding && safety < 100) {
            engine.advance(16f)
            safety++
        }
        assertTrue("Expected to enter landing step", engine.frame.isLanding)
        engine.advance(64f)
        val progressBeforeRetrigger = engine.frame.laneProgress[0]

        // Retrigger refresh mid-landing: must remain active and continue without jumping backward.
        assertTrue(engine.onRefreshStateChanged(isRefreshing = true, hasPendingCoverLoad = false))
        engine.advance(16f)
        assertTrue(engine.isActive)
        assertTrue(engine.frame.laneProgress[0] >= progressBeforeRetrigger - 0.05f)
    }

    @Test
    fun rapidGenerationsEnterMovingLanesAndRestartTheQuietWindow() {
        val engine = HeaderGridShuffleEngine(1)
        engine.onRefreshStateChanged(true, false)
        engine.onRefreshStateChanged(false, false)
        for (generation in 2..6) {
            repeat(20) { engine.advance(16f) }
            assertTrue(engine.isActive)
            assertFalse(engine.frame.isLanding)
            engine.onTargetGenerationChanged(generation)
        }
        repeat(15) { engine.advance(16f) }
        assertTrue(engine.frame.incomingTiles.all { HeaderTileRef.generation(it) == 6 })
        repeat(100) { engine.advance(16f) }
        assertFalse(engine.isActive)
        assertEquals(6, engine.settledGeneration)
    }

    @Test
    fun lateDecodeDuringDecelerationContinuesWithoutShowingAnObsoleteRestFrame() {
        val engine = HeaderGridShuffleEngine(1)
        engine.onRefreshStateChanged(true, false)
        engine.onRefreshStateChanged(false, false)
        repeat(42) { engine.advance(16f) }
        assertTrue(engine.frame.isLanding)
        engine.onRefreshStateChanged(false, true)
        repeat(35) { assertTrue(engine.advance(16f)) }
        engine.onTargetGenerationChanged(2)
        engine.onRefreshStateChanged(false, false)
        repeat(20) { assertTrue(engine.advance(16f)) }
        engine.onTargetGenerationChanged(3)
        repeat(100) { engine.advance(16f) }
        assertFalse(engine.isActive)
        engine.frame.gridTiles.forEachIndexed { index, tile ->
            assertEquals(HeaderTileRef.pack(3, index), tile)
        }
    }

    @Test
    fun reducedMotionDisablesShuffleAndSnapsCleanlyToTarget() {
        val engine = HeaderGridShuffleEngine(initialGeneration = 1)
        engine.setReducedMotion(true)
        assertFalse(engine.onRefreshStateChanged(isRefreshing = true, hasPendingCoverLoad = false))
        assertFalse(engine.isActive)
        engine.onTargetGenerationChanged(2)
        assertEquals(2, engine.settledGeneration)
        for (slot in 0 until HeaderGridShuffleSpec.TileCount) {
            assertEquals(HeaderTileRef.pack(2, slot), engine.frame.gridTiles[slot])
        }
    }

    @Test
    fun headerGridMetricsProduceConsistentSymmetricLayout() {
        val m480 = computeHeaderGridMetrics(480)
        val m240 = computeHeaderGridMetrics(240)
        assertTrue(m480.cellSide > 0 && m480.pitch == (m480.cellSide + m480.gap).toFloat())
        assertTrue(m240.cellSide > 0 && m240.pitch == (m240.cellSide + m240.gap).toFloat())
        val rightEdge = m480.originX + 2 * m480.pitch + m480.cellSide
        assertEquals(m480.originX, m480.gridSize - rightEdge, 0.5f)
    }
}
