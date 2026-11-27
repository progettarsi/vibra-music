/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDjTransitionKinematicsTest {
    @Test
    fun phase1_deckAStartsFullBleedAndMorphsWithEaseInSpin() {
        val start = AutoDjTransitionKinematics.sample(progress = 0f, durationMs = 6_500L)
        assertEquals(0f, start.deckA.translationXFraction, 1e-4f)
        assertEquals(0f, start.deckA.translationYFraction, 1e-4f)
        assertEquals(1f, start.deckA.scale, 1e-4f)
        assertEquals(0f, start.deckA.rotationDegrees, 1e-4f)
        assertEquals(0f, start.deckA.morphProgress, 1e-4f)
        assertEquals(0f, start.deckB.alpha, 1e-4f)

        val endPhase1 =
            AutoDjTransitionKinematics.sample(
                progress = AutoDjTransitionKinematics.PHASE1_END,
                durationMs = 6_500L,
            )
        assertEquals(1f, endPhase1.deckA.morphProgress, 1e-4f)
        assertTrue("Deck A should drift left", endPhase1.deckA.translationXFraction < -0.2f)
        assertTrue("Deck A should spin forward", endPhase1.deckA.rotationDegrees > 0f)
    }

    @Test
    fun phase2And3_deckBEntersOnceDeckAShrinksAndMatchesAngularVelocity() {
        val beforeEntry =
            AutoDjTransitionKinematics.sample(
                progress = AutoDjTransitionKinematics.PHASE2_START - 0.01f,
                durationMs = 6_500L,
            )
        assertEquals(0f, beforeEntry.deckB.alpha, 1e-4f)

        // Check angular velocity synchronization during steady cruising mix (Phase 3).
        val durationSec = 6.5f
        val omega = AutoDjTransitionKinematics.DEFAULT_SPIN_DEG_PER_SEC
        val pA = 0.50f
        val pB = 0.60f
        val dt = (pB - pA) * durationSec

        val velA =
            (AutoDjTransitionKinematics.computeSpinAngleA(pB, durationSec, omega) -
                AutoDjTransitionKinematics.computeSpinAngleA(pA, durationSec, omega)) / dt
        val velB =
            (AutoDjTransitionKinematics.computeSpinAngleB(pB, durationSec, omega) -
                AutoDjTransitionKinematics.computeSpinAngleB(pA, durationSec, omega)) / dt

        assertEquals(omega, velA, 1e-3f)
        assertEquals(omega, velB, 1e-3f)
        assertEquals(velA, velB, 1e-3f)
    }

    @Test
    fun phase3_bothDiscsFloatSubtlyWhileCruising() {
        val f1 = AutoDjTransitionKinematics.sample(progress = 0.48f, durationMs = 6_500L, floatAmpFraction = 0.02f)
        val f2 = AutoDjTransitionKinematics.sample(progress = 0.62f, durationMs = 6_500L, floatAmpFraction = 0.02f)

        val driftAX = abs(f2.deckA.translationXFraction - f1.deckA.translationXFraction)
        val driftBX = abs(f2.deckB.translationXFraction - f1.deckB.translationXFraction)
        assertTrue("Deck A should float subtly during mix", driftAX in 0.0005f..0.06f)
        assertTrue("Deck B should float subtly during mix", driftBX in 0.0005f..0.06f)
        assertTrue("Metadata should blur mid-transition", f1.metadataBlurFraction > 0.7f)
    }

    @Test
    fun phase4_deckAExitsLeftAndDeckBExpandsCenteredUprightAtZeroDegrees() {
        val end = AutoDjTransitionKinematics.sample(progress = 1f, durationMs = 6_500L)

        // Deck A exited completely to the left
        assertTrue("Deck A should exit past left edge", end.deckA.translationXFraction <= -1.0f)
        assertEquals(0f, end.deckA.alpha, 1e-4f)

        // Deck B centered, full-bleed, upright at exact 0 degrees
        assertEquals(0f, end.deckB.translationXFraction, 1e-4f)
        assertEquals(0f, end.deckB.translationYFraction, 1e-4f)
        assertEquals(1f, end.deckB.scale, 1e-4f)
        assertEquals(0f, end.deckB.morphProgress, 1e-4f)
        assertEquals(0f, end.deckB.rotationDegrees, 1e-4f)
        assertEquals(1f, end.deckB.alpha, 1e-4f)
        assertEquals(0f, end.backdropAlpha, 1e-4f)
        assertEquals(0f, end.metadataBlurFraction, 1e-4f)
    }

    @Test
    fun edgeFeatherAndClipProgression_areSmoothAndZeroAtRest() {
        assertEquals(0f, AutoDjTransitionKinematics.computeEdgeFeather(0f), 1e-4f)
        assertEquals(0f, AutoDjTransitionKinematics.computeEdgeFeather(1f), 1e-4f)
        assertEquals(0f, AutoDjTransitionKinematics.clipBoundsFraction(0f), 1e-4f)
        assertEquals(1f, AutoDjTransitionKinematics.clipBoundsFraction(1f), 1e-4f)
        assertEquals(0f, AutoDjTransitionKinematics.clipPolygonFraction(0f), 1e-4f)
        assertEquals(1f, AutoDjTransitionKinematics.clipPolygonFraction(1f), 1e-4f)

        val start = AutoDjTransitionKinematics.sample(progress = 0f, durationMs = 6_500L)
        assertEquals(0f, start.deckA.edgeFeather, 1e-4f)

        val cruising = AutoDjTransitionKinematics.sample(progress = 0.50f, durationMs = 6_500L)
        assertEquals(0f, cruising.deckA.edgeFeather, 1e-4f)
        assertEquals(0f, cruising.deckB.edgeFeather, 1e-4f)

        val midZoomOut = AutoDjTransitionKinematics.sample(progress = 0.10f, durationMs = 6_500L)
        assertTrue("Edge feather should peak during Phase 1 zoom-out", midZoomOut.deckA.edgeFeather > 0.5f)

        val midZoomIn = AutoDjTransitionKinematics.sample(progress = 0.89f, durationMs = 6_500L)
        assertTrue("Edge feather should peak during Phase 4 zoom-in", midZoomIn.deckB.edgeFeather > 0.5f)

        // No premature edge erasure near rest or on MD3 disc
        assertEquals(0f, AutoDjTransitionKinematics.computeEdgeFeather(0.03f), 1e-4f)
        assertEquals(0f, AutoDjTransitionKinematics.computeEdgeFeather(0.78f), 1e-4f)

        // Cover edges & bottomScrim stay 100% fused into baked backdrop while bounds extend past coverSlot
        assertEquals(0f, AutoDjTransitionKinematics.coverEdgeSolidFraction(0f), 1e-4f)
        assertEquals(0f, AutoDjTransitionKinematics.coverEdgeSolidFraction(0.76f), 1e-4f)
        var prevSolid = 0f
        for (i in 0..20) {
            val m = 0.76f + (0.20f * i / 20f)
            val s = AutoDjTransitionKinematics.coverEdgeSolidFraction(m)
            assertTrue("coverEdgeSolidFraction should be monotonic", s >= prevSolid - 1e-6f)
            prevSolid = s
        }
        assertEquals(1f, AutoDjTransitionKinematics.coverEdgeSolidFraction(0.96f), 1e-4f)
        assertEquals(1f, AutoDjTransitionKinematics.coverEdgeSolidFraction(1f), 1e-4f)

        // Phase 4 incoming expansion should be silky and continuous without double-easing velocity spikes
        var prevClipBounds = 1f
        for (i in 1..60) {
            val p = AutoDjTransitionKinematics.PHASE4_START + (1f - AutoDjTransitionKinematics.PHASE4_START) * (i / 60f)
            val b = AutoDjTransitionKinematics.clipBoundsFraction(
                AutoDjTransitionKinematics.sample(progress = p, durationMs = 6_500L, floatAmpFraction = 0f).deckB.morphProgress,
            )
            assertTrue("Phase 4 clipBoundsFraction delta too large at p=$p: ${prevClipBounds - b}", (prevClipBounds - b) < 0.045f)
            prevClipBounds = b
        }
        assertEquals(0f, prevClipBounds, 1e-4f)

        var prevBounds = -1f
        var prevPoly = -1f
        for (i in 0..20) {
            val m = i / 20f
            val b = AutoDjTransitionKinematics.clipBoundsFraction(m)
            val p = AutoDjTransitionKinematics.clipPolygonFraction(m)
            assertTrue("clipBoundsFraction should be monotonic", b >= prevBounds - 1e-6f)
            assertTrue("clipPolygonFraction should be monotonic", p >= prevPoly - 1e-6f)
            prevBounds = b
            prevPoly = p
        }
    }

    @Test
    fun titleLayers_crossDissolveSmoothlyWithoutAbruptCut() {
        val start = AutoDjTransitionKinematics.sample(progress = 0f, durationMs = 6_500L)
        assertEquals(1f, start.outgoingTitle.alpha, 1e-4f)
        assertEquals(0f, start.outgoingTitle.translationYDp, 1e-4f)
        assertEquals(1f, start.outgoingTitle.scale, 1e-4f)
        assertEquals(0f, start.outgoingTitle.blurFraction, 1e-4f)
        assertEquals(0f, start.incomingTitle.alpha, 1e-4f)

        val midOverlap = AutoDjTransitionKinematics.sample(progress = 0.49f, durationMs = 6_500L)
        assertTrue("Outgoing title should still be fading out", midOverlap.outgoingTitle.alpha in 0.04f..0.95f)
        assertTrue("Incoming title should already be fading in", midOverlap.incomingTitle.alpha in 0.04f..0.95f)

        val settled = AutoDjTransitionKinematics.sample(progress = 0.82f, durationMs = 6_500L)
        assertEquals(0f, settled.outgoingTitle.alpha, 1e-4f)
        assertEquals(1f, settled.incomingTitle.alpha, 1e-4f)
        assertEquals(0f, settled.incomingTitle.translationYDp, 1e-4f)
        assertEquals(1f, settled.incomingTitle.scale, 1e-4f)
        assertEquals(0f, settled.incomingTitle.blurFraction, 1e-4f)

        val end = AutoDjTransitionKinematics.sample(progress = 1f, durationMs = 6_500L)
        assertEquals(1f, end.incomingTitle.alpha, 1e-4f)
    }

    @Test
    fun reverseContinuity_rewindFromMidMixReturnsSmoothlyToStart() {
        var prev = AutoDjTransitionKinematics.sample(progress = 0.60f, durationMs = 6_500L, floatAmpFraction = 0f)
        val steps = 120
        for (i in steps - 1 downTo 0) {
            val p = (i / steps.toFloat()) * 0.60f
            val cur = AutoDjTransitionKinematics.sample(progress = p, durationMs = 6_500L, floatAmpFraction = 0f)
            assertTrue("Deck A X delta too large at p=$p", abs(cur.deckA.translationXFraction - prev.deckA.translationXFraction) < 0.05f)
            assertTrue("Deck A scale delta too large at p=$p", abs(cur.deckA.scale - prev.deckA.scale) < 0.05f)
            assertTrue("Deck A morph delta too large at p=$p", abs(cur.deckA.morphProgress - prev.deckA.morphProgress) < 0.08f)
            assertTrue("Deck B alpha delta too large at p=$p", abs(cur.deckB.alpha - prev.deckB.alpha) < 0.08f)
            assertTrue("Outgoing title alpha delta too large at p=$p", abs(cur.outgoingTitle.alpha - prev.outgoingTitle.alpha) < 0.08f)
            prev = cur
        }
        assertEquals(0f, prev.deckA.translationXFraction, 1e-4f)
        assertEquals(1f, prev.deckA.scale, 1e-4f)
        assertEquals(0f, prev.deckA.morphProgress, 1e-4f)
        assertEquals(0f, prev.deckB.alpha, 1e-4f)
        assertEquals(1f, prev.outgoingTitle.alpha, 1e-4f)
    }
}
