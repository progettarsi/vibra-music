/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.compose.ui.geometry.Rect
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
        assertEquals(0f, start.deckA.rimHighlightAlpha, 1e-4f)
        assertEquals(0f, start.deckB.alpha, 1e-4f)

        val endPhase1 =
            AutoDjTransitionKinematics.sample(
                progress = AutoDjTransitionKinematics.PHASE1_END,
                durationMs = 6_500L,
            )
        assertEquals(1f, endPhase1.deckA.morphProgress, 1e-4f)
        assertEquals(0f, endPhase1.deckA.rimHighlightAlpha, 1e-4f)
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

        // Deck B centered, full-bleed, upright at exact 0 degrees with zero rim residue
        assertEquals(0f, end.deckB.translationXFraction, 1e-4f)
        assertEquals(0f, end.deckB.translationYFraction, 1e-4f)
        assertEquals(1f, end.deckB.scale, 1e-4f)
        assertEquals(0f, end.deckB.morphProgress, 1e-4f)
        assertEquals(0f, end.deckB.rotationDegrees, 1e-4f)
        assertEquals(0f, end.deckB.rimHighlightAlpha, 1e-4f)
        assertEquals(1f, end.deckB.alpha, 1e-4f)
        assertEquals(0f, end.backdropAlpha, 1e-4f)
        assertEquals(0f, end.metadataBlurFraction, 1e-4f)
    }

    @Test
    fun squircleFold_hasZeroSharpCornersAndSubPixelContinuousMorphHandoff() {
        assertEquals(0f, AutoDjTransitionKinematics.clipBoundsFraction(0f), 1e-4f)
        assertEquals(1f, AutoDjTransitionKinematics.clipBoundsFraction(1f), 1e-4f)
        assertEquals(0f, AutoDjTransitionKinematics.clipPolygonFraction(0f), 1e-4f)
        assertEquals(0f, AutoDjTransitionKinematics.clipPolygonFraction(AutoDjTransitionKinematics.POLYGON_MORPH_START), 1e-4f)
        assertEquals(1f, AutoDjTransitionKinematics.clipPolygonFraction(1f), 1e-4f)

        // AutoDJ surfaces remain strictly borderless throughout the transition (0 rim stroke).
        assertEquals(0f, AutoDjTransitionKinematics.computeRimHighlightAlpha(0f), 1e-4f)
        assertEquals(0f, AutoDjTransitionKinematics.computeRimHighlightAlpha(0.01f), 1e-4f)
        assertEquals(0f, AutoDjTransitionKinematics.computeRimHighlightAlpha(0.20f), 1e-4f)
        assertEquals(0f, AutoDjTransitionKinematics.computeRimHighlightAlpha(1f), 1e-4f)

        // Test across rounded modern phone (21:9), flat emulator (16:9, deviceCorner = 0), and foldable (1:1).
        val scenarios =
            listOf(
                Triple(1080f to 2520f, 114f, 84f),
                Triple(1080f to 1920f, 0f, 84f),
                Triple(1080f to 1080f, 48f, 84f),
            )
        for ((dims, deviceCornerPx, minDetachedPx) in scenarios) {
            val (w, h) = dims
            // Even on flat displays (deviceCornerPx == 0), corners are already smoothly rounded by m = 0.05.
            val detached =
                AutoDjTransitionKinematics.cornerRadiiPx(
                    morphProgress = 0.05f,
                    boundsWidth = w,
                    boundsHeight = h,
                    deviceCornerPx = deviceCornerPx,
                    minDetachedCornerPx = minDetachedPx,
                )
            assertTrue("Expected rounded corners once detached ($dims): rx=${detached.x}", detached.x >= minDetachedPx - 1f)
            assertTrue("Expected rounded corners once detached ($dims): ry=${detached.y}", detached.y >= minDetachedPx - 1f)

            // Exact sub-pixel handoff to RoundedUnitSquare at POLYGON_MORPH_START.
            val bFrac = AutoDjTransitionKinematics.clipBoundsFraction(AutoDjTransitionKinematics.POLYGON_MORPH_START)
            val handoffW = w
            val handoffH = h + (w - h) * bFrac
            val handoff =
                AutoDjTransitionKinematics.cornerRadiiPx(
                    morphProgress = AutoDjTransitionKinematics.POLYGON_MORPH_START,
                    boundsWidth = handoffW,
                    boundsHeight = handoffH,
                    deviceCornerPx = deviceCornerPx,
                    minDetachedCornerPx = minDetachedPx,
                )
            assertEquals(handoffW * AutoDjTransitionKinematics.SQUIRCLE_CORNER_RATIO, handoff.x, 1e-2f)
            assertEquals(handoffH * AutoDjTransitionKinematics.SQUIRCLE_CORNER_RATIO, handoff.y, 1e-2f)
        }

        // Cover edges stay fused at rest and become solid before bounds settle into coverSlot.
        assertEquals(0f, AutoDjTransitionKinematics.coverEdgeSolidFraction(0f), 1e-4f)
        assertEquals(0f, AutoDjTransitionKinematics.coverEdgeSolidFraction(0.40f), 1e-4f)
        assertEquals(1f, AutoDjTransitionKinematics.coverEdgeSolidFraction(0.74f), 1e-4f)
        assertEquals(1f, AutoDjTransitionKinematics.coverEdgeSolidFraction(1f), 1e-4f)

        // Phase 4 incoming expansion stays silky and continuous without velocity spikes.
        var prevClipBounds = 1f
        for (i in 1..60) {
            val p = AutoDjTransitionKinematics.PHASE4_START + (1f - AutoDjTransitionKinematics.PHASE4_START) * (i / 60f)
            val b = AutoDjTransitionKinematics.clipBoundsFraction(
                AutoDjTransitionKinematics.sample(progress = p, durationMs = 6_500L, floatAmpFraction = 0f).deckB.morphProgress,
            )
            assertTrue("Phase 4 clipBoundsFraction delta too large at p=$p: ${prevClipBounds - b}", (prevClipBounds - b) < 0.046f)
            prevClipBounds = b
        }
        assertEquals(0f, prevClipBounds, 1e-4f)

        // Monotonicity of bounds, polygon, and cover solid fractions.
        var prevBounds = -1f
        var prevPoly = -1f
        var prevSolid = -1f
        for (i in 0..40) {
            val m = i / 40f
            val b = AutoDjTransitionKinematics.clipBoundsFraction(m)
            val p = AutoDjTransitionKinematics.clipPolygonFraction(m)
            val s = AutoDjTransitionKinematics.coverEdgeSolidFraction(m)
            assertTrue("clipBoundsFraction must be monotonic", b >= prevBounds - 1e-6f)
            assertTrue("clipPolygonFraction must be monotonic", p >= prevPoly - 1e-6f)
            assertTrue("coverEdgeSolidFraction must be monotonic", s >= prevSolid - 1e-6f)
            prevBounds = b
            prevPoly = p
            prevSolid = s
        }
    }

    @Test
    fun titleLayers_glideHorizontallyWithTitleBeforeArtistStaggerAndNoMuddyOverlap() {
        for (durationMs in listOf(2_000L, 6_500L, 15_000L)) {
            val start = AutoDjTransitionKinematics.sample(progress = 0f, durationMs = durationMs)
            assertEquals(1f, start.outgoingTitle.title.alpha, 1e-4f)
            assertEquals(0f, start.outgoingTitle.title.translationXDp, 1e-4f)
            assertEquals(1f, start.outgoingTitle.artist.alpha, 1e-4f)
            assertEquals(0f, start.outgoingTitle.artist.translationXDp, 1e-4f)
            assertEquals(0f, start.incomingTitle.title.alpha, 1e-4f)
            assertEquals(0f, start.incomingTitle.artist.alpha, 1e-4f)

            var sawOutgoingTitleLeadArtist = false
            var sawIncomingTitleLeadArtist = false
            for (i in 0..200) {
                val p = i / 200f
                val f = AutoDjTransitionKinematics.sample(progress = p, durationMs = durationMs, floatAmpFraction = 0f)

                // Outgoing glides left (<= 0), incoming glides in from right (>= 0).
                assertTrue(f.outgoingTitle.title.translationXDp <= 1e-4f)
                assertTrue(f.incomingTitle.title.translationXDp >= -1e-4f)

                // Zero PowerPoint double-exposure: outgoing & incoming titles are never both > 0.55 alpha.
                assertTrue(
                    "Muddy title overlap at p=$p (duration=$durationMs): out=${f.outgoingTitle.title.alpha}, in=${f.incomingTitle.title.alpha}",
                    !(f.outgoingTitle.title.alpha > 0.55f && f.incomingTitle.title.alpha > 0.55f),
                )

                if (f.outgoingTitle.title.alpha in 0.1f..0.9f && f.outgoingTitle.title.alpha < f.outgoingTitle.artist.alpha) {
                    sawOutgoingTitleLeadArtist = true
                }
                if (f.incomingTitle.title.alpha in 0.1f..0.9f && f.incomingTitle.title.alpha > f.incomingTitle.artist.alpha) {
                    sawIncomingTitleLeadArtist = true
                }
            }
            assertTrue("Outgoing title should stagger ahead of artist (duration=$durationMs)", sawOutgoingTitleLeadArtist)
            assertTrue("Incoming title should stagger ahead of artist (duration=$durationMs)", sawIncomingTitleLeadArtist)

            // Fully settled before Phase 4 begins (p = 0.74).
            val settled = AutoDjTransitionKinematics.sample(progress = 0.74f, durationMs = durationMs)
            assertEquals(0f, settled.outgoingTitle.maxAlpha, 1e-4f)
            assertEquals(1f, settled.incomingTitle.title.alpha, 1e-4f)
            assertEquals(0f, settled.incomingTitle.title.translationXDp, 1e-4f)
            assertEquals(1f, settled.incomingTitle.title.scale, 1e-4f)
            assertEquals(1f, settled.incomingTitle.artist.alpha, 1e-4f)
            assertEquals(0f, settled.incomingTitle.artist.translationXDp, 1e-4f)
            assertEquals(1f, settled.incomingTitle.artist.scale, 1e-4f)
        }
    }

    @Test
    fun reverseContinuity_rewindFromMidMixReturnsSmoothlyToStart() {
        var prev = AutoDjTransitionKinematics.sample(progress = 0.60f, durationMs = 6_500L, floatAmpFraction = 0f)
        val steps = 160
        for (i in steps - 1 downTo 0) {
            val p = (i / steps.toFloat()) * 0.60f
            val cur = AutoDjTransitionKinematics.sample(progress = p, durationMs = 6_500L, floatAmpFraction = 0f)
            assertTrue("Deck A X delta too large at p=$p", abs(cur.deckA.translationXFraction - prev.deckA.translationXFraction) < 0.05f)
            assertTrue("Deck A scale delta too large at p=$p", abs(cur.deckA.scale - prev.deckA.scale) < 0.05f)
            assertTrue("Deck A morph delta too large at p=$p", abs(cur.deckA.morphProgress - prev.deckA.morphProgress) < 0.08f)
            assertTrue("Deck B alpha delta too large at p=$p", abs(cur.deckB.alpha - prev.deckB.alpha) < 0.08f)
            assertTrue("Outgoing title alpha delta too large at p=$p", abs(cur.outgoingTitle.title.alpha - prev.outgoingTitle.title.alpha) < 0.14f)
            assertTrue("Incoming title alpha delta too large at p=$p", abs(cur.incomingTitle.title.alpha - prev.incomingTitle.title.alpha) < 0.14f)
            prev = cur
        }
        assertEquals(0f, prev.deckA.translationXFraction, 1e-4f)
        assertEquals(1f, prev.deckA.scale, 1e-4f)
        assertEquals(0f, prev.deckA.morphProgress, 1e-4f)
        assertEquals(0f, prev.deckB.alpha, 1e-4f)
        assertEquals(1f, prev.outgoingTitle.title.alpha, 1e-4f)
        assertEquals(1f, prev.outgoingTitle.artist.alpha, 1e-4f)
    }

    @Test
    fun spinAcceleration_isC2ContinuousAcrossPhaseBoundaries() {
        val durationSec = 6.5f
        val omega = AutoDjTransitionKinematics.DEFAULT_SPIN_DEG_PER_SEC
        val eps = 1e-4f

        val beforeP1 =
            (AutoDjTransitionKinematics.computeSpinAngleA(AutoDjTransitionKinematics.PHASE1_END, durationSec, omega) -
                AutoDjTransitionKinematics.computeSpinAngleA(AutoDjTransitionKinematics.PHASE1_END - eps, durationSec, omega)) /
                (eps * durationSec)
        val afterP1 =
            (AutoDjTransitionKinematics.computeSpinAngleA(AutoDjTransitionKinematics.PHASE1_END + eps, durationSec, omega) -
                AutoDjTransitionKinematics.computeSpinAngleA(AutoDjTransitionKinematics.PHASE1_END, durationSec, omega)) /
                (eps * durationSec)
        assertEquals(omega, beforeP1, 0.05f)
        assertEquals(omega, afterP1, 0.05f)

        val afterP4 =
            (AutoDjTransitionKinematics.computeSpinAngleB(AutoDjTransitionKinematics.PHASE4_START + eps, durationSec, omega) -
                AutoDjTransitionKinematics.computeSpinAngleB(AutoDjTransitionKinematics.PHASE4_START, durationSec, omega)) /
                (eps * durationSec)
        val nearEnd =
            (AutoDjTransitionKinematics.computeSpinAngleB(1f, durationSec, omega) -
                AutoDjTransitionKinematics.computeSpinAngleB(1f - eps, durationSec, omega)) /
                (eps * durationSec)
        assertEquals(omega, afterP4, 0.05f)
        assertEquals(0f, nearEnd, 0.05f)
    }

    @Test
    fun progressClock_synthesizesSmooth120HzFramesAcrossJitteryServiceTicks() {
        val clock = AutoDjProgressClock()
        val durationMs = 6_500L
        val frameNs = 8_333_333L // 120 Hz
        var nowNs = 1_000_000_000L
        clock.reset(initialProgress = 0f, durationMs = durationMs, paused = false, nowNanos = nowNs)

        val jitterOffsetsMs = intArrayOf(32, 26, 44, 29, 38, 31, 49, 25, 34, 32)
        var serviceElapsedMs = 0L
        var nextServiceIndex = 0
        var nextServiceNs = nowNs + jitterOffsetsMs[0] * 1_000_000L

        var prev = clock.value
        val deltas = mutableListOf<Float>()
        repeat(40) {
            nowNs += frameNs
            while (nextServiceIndex < jitterOffsetsMs.size && nowNs >= nextServiceNs) {
                serviceElapsedMs += jitterOffsetsMs[nextServiceIndex]
                val serviceProgress = (serviceElapsedMs.toFloat() / durationMs).coerceIn(0f, 1f)
                clock.onServiceSample(
                    targetProgress = serviceProgress,
                    durationMs = durationMs,
                    paused = false,
                    nowNanos = nextServiceNs,
                )
                nextServiceIndex++
                if (nextServiceIndex < jitterOffsetsMs.size) {
                    nextServiceNs += jitterOffsetsMs[nextServiceIndex] * 1_000_000L
                }
            }
            clock.step(nowNs)
            val delta = clock.value - prev
            assertTrue("Progress must advance monotonically without stalls at 120 Hz: delta=$delta", delta > 0.0005f)
            deltas += delta
            prev = clock.value
        }

        val nominalStep = (frameNs / 1_000_000_000f) / (durationMs / 1_000f)
        assertTrue(
            "120 Hz frame step variance should stay tight around nominal ($nominalStep): max=${deltas.max()}",
            deltas.max() < nominalStep * 1.6f,
        )
    }

    @Test
    fun progressClock_handlesPauseResumeAndFastSmartCommitRamp() {
        val clock = AutoDjProgressClock()
        val durationMs = 6_500L
        val frameNs = 8_333_333L
        var nowNs = 2_000_000_000L
        clock.reset(initialProgress = 0.25f, durationMs = durationMs, paused = false, nowNanos = nowNs)

        repeat(5) {
            nowNs += frameNs
            clock.step(nowNs)
        }
        val pausedTarget = clock.value
        clock.onServiceSample(targetProgress = pausedTarget, durationMs = durationMs, paused = true, nowNanos = nowNs)
        repeat(20) {
            nowNs += frameNs
            clock.step(nowNs)
        }
        assertTrue("Clock should settle into idle-paused state", clock.isIdlePaused)
        assertEquals(pausedTarget, clock.value, 1e-3f)

        nowNs += 2_000_000_000L
        clock.onServiceSample(targetProgress = pausedTarget, durationMs = durationMs, paused = false, nowNanos = nowNs)
        nowNs += frameNs
        clock.step(nowNs)
        assertTrue("Resume must not jump after long pause", abs(clock.value - pausedTarget) < 0.01f)

        val startFast = clock.value
        for (i in 1..15) {
            nowNs += 16_000_000L
            val p = startFast + (1f - startFast) * (i / 15f)
            clock.onServiceSample(targetProgress = p, durationMs = durationMs, paused = false, nowNanos = nowNs)
            clock.step(nowNs)
        }
        assertTrue("Fast smart-commit ramp should be tracked promptly: value=${clock.value}", clock.value > 0.85f)
    }

    @Test
    fun squareDiscSlot_normalizesPortraitVideoAndLandscapeSlotsWithoutSongVideoJump() {
        val songSlot = Rect(left = 0f, top = 0f, right = 1080f, bottom = 1080f)
        val videoSlot = Rect(left = 0f, top = 0f, right = 1080f, bottom = 1512f)

        val songDisc = AutoDjTransitionKinematics.squareDiscSlot(songSlot)
        val videoDisc = AutoDjTransitionKinematics.squareDiscSlot(videoSlot)

        // Square portrait slot is unchanged.
        assertEquals(songSlot, songDisc)
        // Tall portrait video slot normalizes to the exact same top-aligned square (zero jump at p = 0.49).
        assertEquals(songDisc, videoDisc)
        assertEquals(1080f, videoDisc.width, 1e-4f)
        assertEquals(1080f, videoDisc.height, 1e-4f)
        assertEquals(0f, videoDisc.top, 1e-4f)

        // Portrait slot with top offset keeps top alignment identical across song and video.
        val insetSong = Rect(left = 0f, top = 96f, right = 1080f, bottom = 1176f)
        val insetVideo = Rect(left = 0f, top = 96f, right = 1080f, bottom = 1608f)
        assertEquals(
            AutoDjTransitionKinematics.squareDiscSlot(insetSong),
            AutoDjTransitionKinematics.squareDiscSlot(insetVideo),
        )

        // Wide / landscape slot centers horizontally with side == height.
        val wideSlot = Rect(left = 0f, top = 40f, right = 1600f, bottom = 800f)
        val wideDisc = AutoDjTransitionKinematics.squareDiscSlot(wideSlot)
        assertEquals(760f, wideDisc.width, 1e-4f)
        assertEquals(760f, wideDisc.height, 1e-4f)
        assertEquals(420f, wideDisc.left, 1e-4f)
        assertEquals(40f, wideDisc.top, 1e-4f)
        assertEquals(wideSlot.center.x, wideDisc.center.x, 1e-4f)
    }

    @Test
    fun discArtworkScale_matchesTallCoverAtRestAndSettlesToOneBeforeMidSpin() {
        val songSlot = Rect(left = 0f, top = 0f, right = 1080f, bottom = 1080f)
        val videoSlot = Rect(left = 0f, top = 0f, right = 1080f, bottom = 1512f)
        val discSlot = AutoDjTransitionKinematics.squareDiscSlot(videoSlot)

        // Square song slot always returns 1f.
        for (i in 0..20) {
            val m = i / 20f
            assertEquals(1f, AutoDjTransitionKinematics.discArtworkScale(songSlot, discSlot, m), 1e-5f)
        }

        // Tall video slot matches coverSlot.height / discSlot.height at m = 0 (FlyingCover parity).
        val expectedExpand = videoSlot.height / discSlot.height
        val atStart = AutoDjTransitionKinematics.discArtworkScale(videoSlot, discSlot, 0f)
        assertEquals(expectedExpand, atStart, 1e-4f)
        assertEquals(videoSlot.height, discSlot.height * atStart, 1e-3f)

        // Reaches 1f by BOUNDS_SETTLE_MORPH and stays 1f through m = 1f (zero mid-spin jump).
        assertEquals(
            1f,
            AutoDjTransitionKinematics.discArtworkScale(videoSlot, discSlot, AutoDjTransitionKinematics.BOUNDS_SETTLE_MORPH),
            1e-5f,
        )
        assertEquals(1f, AutoDjTransitionKinematics.discArtworkScale(videoSlot, discSlot, 1f), 1e-5f)
        assertEquals(
            AutoDjTransitionKinematics.discArtworkScale(songSlot, discSlot, 1f),
            AutoDjTransitionKinematics.discArtworkScale(videoSlot, discSlot, 1f),
            1e-5f,
        )

        // Monotonically non-increasing from expandRatio down to 1f.
        var prev = Float.POSITIVE_INFINITY
        for (i in 0..40) {
            val m = i / 40f
            val scale = AutoDjTransitionKinematics.discArtworkScale(videoSlot, discSlot, m)
            assertTrue("discArtworkScale must stay in [1, expandRatio]: $scale", scale in 1f..expectedExpand + 1e-4f)
            assertTrue("discArtworkScale must be monotonically non-increasing at m=$m", scale <= prev + 1e-6f)
            prev = scale
        }
    }

    @Test
    fun polygonFitTransform_handsOffExactAtZeroAndIsIsotropicCenteredAtOne() {
        // 1. Exact 0.00 px handoff to bounds at polyFraction = 0 even on slightly non-square bounds.
        val handoffBounds = Rect(left = 12f, top = 24f, right = 1092f, bottom = 1156f)
        val oddPolyLeft = 0.03f
        val oddPolyTop = 0.01f
        val oddPolyRight = 0.97f
        val oddPolyBottom = 0.91f
        val polyW = oddPolyRight - oddPolyLeft
        val polyH = oddPolyBottom - oddPolyTop

        val atZero =
            AutoDjTransitionKinematics.polygonFitTransform(
                bounds = handoffBounds,
                polyLeft = oddPolyLeft,
                polyTop = oddPolyTop,
                polyRight = oddPolyRight,
                polyBottom = oddPolyBottom,
                polyFraction = 0f,
            )
        assertEquals(handoffBounds.left, atZero.translateX, 1e-4f)
        assertEquals(handoffBounds.top, atZero.translateY, 1e-4f)
        assertEquals(handoffBounds.width, polyW * atZero.scaleX, 1e-3f)
        assertEquals(handoffBounds.height, polyH * atZero.scaleY, 1e-3f)

        // 2. Exact isotropic centered fit at polyFraction = 1 for non-square odd-sided polygon in square discSlot.
        val discBounds = Rect(left = 0f, top = 0f, right = 1080f, bottom = 1080f)
        val atOneOdd =
            AutoDjTransitionKinematics.polygonFitTransform(
                bounds = discBounds,
                polyLeft = oddPolyLeft,
                polyTop = oddPolyTop,
                polyRight = oddPolyRight,
                polyBottom = oddPolyBottom,
                polyFraction = 1f,
            )
        assertEquals(atOneOdd.scaleX, atOneOdd.scaleY, 1e-5f)
        val mappedW = polyW * atOneOdd.scaleX
        val mappedH = polyH * atOneOdd.scaleY
        assertEquals(discBounds.width, maxOf(mappedW, mappedH), 1e-3f)
        assertTrue("Fitted polygon must stay within disc bounds", mappedW <= discBounds.width + 1e-3f && mappedH <= discBounds.height + 1e-3f)
        assertEquals(discBounds.center.x, atOneOdd.translateX + mappedW * 0.5f, 1e-3f)
        assertEquals(discBounds.center.y, atOneOdd.translateY + mappedH * 0.5f, 1e-3f)

        // 3. Exact isotropic centered fit at polyFraction = 1 even when bounds itself is tall portrait.
        val tallBounds = Rect(left = 0f, top = 0f, right = 1080f, bottom = 1512f)
        val atOneTall =
            AutoDjTransitionKinematics.polygonFitTransform(
                bounds = tallBounds,
                polyLeft = 0f,
                polyTop = 0f,
                polyRight = 1f,
                polyBottom = 1f,
                polyFraction = 1f,
            )
        assertEquals(1080f, atOneTall.scaleX, 1e-4f)
        assertEquals(1080f, atOneTall.scaleY, 1e-4f)
        assertEquals(0f, atOneTall.translateX, 1e-4f)
        assertEquals((1512f - 1080f) * 0.5f, atOneTall.translateY, 1e-3f)

        // 4. Intermediate fractions stay centered in bounds and smoothly interpolate toward isotropic scale.
        for (i in 0..10) {
            val t = i / 10f
            val fit =
                AutoDjTransitionKinematics.polygonFitTransform(
                    bounds = tallBounds,
                    polyLeft = oddPolyLeft,
                    polyTop = oddPolyTop,
                    polyRight = oddPolyRight,
                    polyBottom = oddPolyBottom,
                    polyFraction = t,
                )
            val w = polyW * fit.scaleX
            val h = polyH * fit.scaleY
            assertEquals(tallBounds.center.x, fit.translateX + w * 0.5f, 1e-3f)
            assertEquals(tallBounds.center.y, fit.translateY + h * 0.5f, 1e-3f)
        }
    }
}
