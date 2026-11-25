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
}
