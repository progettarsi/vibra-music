/*
 * Vibra (2026) — unit tests for PlayerSkipParallaxMath and neighbour artwork resolution.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.media3.common.C
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSkipParallaxMathTest {
    private val width = 1080f

    @Test
    fun `forward outgoing drifts left with subtle overlap and light dim`() {
        val start = PlayerSkipParallaxMath.outgoingPose(progress = 0f, direction = 1, viewportWidthPx = width)
        val mid = PlayerSkipParallaxMath.outgoingPose(progress = 0.5f, direction = 1, viewportWidthPx = width)
        val end = PlayerSkipParallaxMath.outgoingPose(progress = 1f, direction = 1, viewportWidthPx = width)

        assertEquals(0f, start.translationX, 1e-4f)
        assertEquals(0f, start.dimAlpha, 1e-4f)

        assertEquals(-width * PlayerSkipParallaxMath.OUTGOING_PARALLAX_FRACTION * 0.5f, mid.translationX, 1e-2f)
        assertTrue(mid.dimAlpha in 0.05f..0.12f)

        assertEquals(-width * PlayerSkipParallaxMath.OUTGOING_PARALLAX_FRACTION, end.translationX, 1e-2f)
        assertEquals(PlayerSkipParallaxMath.OUTGOING_MAX_DIM, end.dimAlpha, 1e-4f)
        assertTrue(
            "Overlap should remain subtle (<= 35% of viewport)",
            1f - PlayerSkipParallaxMath.OUTGOING_PARALLAX_FRACTION <= 0.35f,
        )
    }

    @Test
    fun `backward skip is exact horizontal mirror of forward skip`() {
        for (step in 0..20) {
            val p = step / 20f
            val outFwd = PlayerSkipParallaxMath.outgoingPose(p, direction = 1, viewportWidthPx = width)
            val outBack = PlayerSkipParallaxMath.outgoingPose(p, direction = -1, viewportWidthPx = width)
            assertEquals(-outFwd.translationX, outBack.translationX, 1e-3f)
            assertEquals(outFwd.dimAlpha, outBack.dimAlpha, 1e-4f)

            val inFwd = PlayerSkipParallaxMath.incomingPose(p, direction = 1, viewportWidthPx = width)
            val inBack = PlayerSkipParallaxMath.incomingPose(p, direction = -1, viewportWidthPx = width)
            assertEquals(-inFwd.containerTranslationX, inBack.containerTranslationX, 1e-3f)
            assertEquals(inFwd.contentScale, inBack.contentScale, 1e-4f)
        }
    }

    @Test
    fun `incoming starts offscreen with subtle zoom and lands flush at scale 1`() {
        val start = PlayerSkipParallaxMath.incomingPose(progress = 0f, direction = 1, viewportWidthPx = width)
        val end = PlayerSkipParallaxMath.incomingPose(progress = 1f, direction = 1, viewportWidthPx = width)

        assertEquals(width, start.containerTranslationX, 1e-3f)
        assertEquals(PlayerSkipParallaxMath.INCOMING_START_SCALE, start.contentScale, 1e-4f)

        assertEquals(0f, end.containerTranslationX, 1e-3f)
        assertEquals(1f, end.contentScale, 1e-4f)
    }

    @Test
    fun `no gap appears between outgoing and incoming pages at any progress`() {
        for (step in 0..100) {
            val p = step / 100f
            val pose = PlayerSkipParallaxMath.incomingPose(progress = p, direction = 1, viewportWidthPx = width)
            val out = PlayerSkipParallaxMath.outgoingPose(progress = p, direction = 1, viewportWidthPx = width)
            val outgoingRightEdge = width + out.translationX
            val incomingLeftEdge = pose.containerTranslationX
            assertTrue(
                "At p=$p, outgoingRightEdge=$outgoingRightEdge < incomingLeftEdge=$incomingLeftEdge",
                outgoingRightEdge >= incomingLeftEdge - 1e-3f,
            )
            assertTrue("Incoming scale must stay >= 1f", pose.contentScale >= 1f)
        }
    }

    @Test
    fun `reduced motion falls back to flat 1-to-1 slide without zoom or dim`() {
        val out = PlayerSkipParallaxMath.outgoingPose(progress = 0.5f, direction = 1, viewportWidthPx = width, reducedMotion = true)
        val inc = PlayerSkipParallaxMath.incomingPose(progress = 0.5f, direction = 1, viewportWidthPx = width, reducedMotion = true)

        assertEquals(-width * 0.5f, out.translationX, 1e-3f)
        assertEquals(0f, out.dimAlpha, 1e-4f)
        assertEquals(width * 0.5f, inc.containerTranslationX, 1e-3f)
        assertEquals(1f, inc.contentScale, 1e-4f)
    }

    @Test
    fun `swipeProgressAndDirection maps negative offset to forward and clamps progress`() {
        assertEquals(0f to 0, PlayerSkipParallaxMath.swipeProgressAndDirection(0f, width))
        val (pFwd, dirFwd) = PlayerSkipParallaxMath.swipeProgressAndDirection(-540f, width)
        assertEquals(0.5f, pFwd, 1e-4f)
        assertEquals(1, dirFwd)

        val (pBack, dirBack) = PlayerSkipParallaxMath.swipeProgressAndDirection(270f, width)
        assertEquals(0.25f, pBack, 1e-4f)
        assertEquals(-1, dirBack)

        val (pClamped, _) = PlayerSkipParallaxMath.swipeProgressAndDirection(-2000f, width)
        assertEquals(1f, pClamped, 1e-4f)
    }

    @Test
    fun `resolveNeighbourIndices advances neighbours during optimistic forward skip instead of repeating current track`() {
        // Queue: [A (0), B (1), C (2)], ExoPlayer still on A (0) during micro-fade while optimistic skip moved UI to B.
        val (prevIdx, nextIdx) =
            resolveNeighbourIndices(
                currentMediaId = "A",
                previousIndex = C.INDEX_UNSET,
                previousMediaId = null,
                nextIndex = 1,
                nextMediaId = "B",
                activeMediaId = "B",
                previousOf = { idx -> if (idx > 0) idx - 1 else C.INDEX_UNSET },
                nextOf = { idx -> if (idx < 2) idx + 1 else C.INDEX_UNSET },
            )
        assertEquals(0, prevIdx)
        assertEquals(2, nextIdx)
    }

    @Test
    fun `resolveNeighbourIndices shifts neighbours during optimistic backward skip`() {
        // Queue: [A (0), B (1), C (2)], ExoPlayer still on B (1) during micro-fade while optimistic skip moved UI to A.
        val (prevIdx, nextIdx) =
            resolveNeighbourIndices(
                currentMediaId = "B",
                previousIndex = 0,
                previousMediaId = "A",
                nextIndex = 2,
                nextMediaId = "C",
                activeMediaId = "A",
                previousOf = { idx -> if (idx > 0) idx - 1 else C.INDEX_UNSET },
                nextOf = { idx -> if (idx < 2) idx + 1 else C.INDEX_UNSET },
            )
        assertEquals(C.INDEX_UNSET, prevIdx)
        assertEquals(1, nextIdx)
    }

    @Test
    fun `navigationRepeatMode maps REPEAT_MODE_ONE to REPEAT_MODE_OFF so neighbours never self-loop`() {
        assertEquals(Player.REPEAT_MODE_OFF, navigationRepeatMode(Player.REPEAT_MODE_ONE))
        assertEquals(Player.REPEAT_MODE_OFF, navigationRepeatMode(Player.REPEAT_MODE_OFF))
        assertEquals(Player.REPEAT_MODE_ALL, navigationRepeatMode(Player.REPEAT_MODE_ALL))
    }

    @Test
    fun `registry resolves built-in transitions by id and falls back to Default`() {
        assertEquals("elastic_seam_wipe", PlayerSkipTransitions.byId("elastic_seam_wipe").id)
        assertEquals("parallax", PlayerSkipTransitions.byId("parallax").id)
        assertEquals("flat_slide", PlayerSkipTransitions.byId("flat_slide").id)
        assertEquals(PlayerSkipTransitions.Default.id, PlayerSkipTransitions.byId("unknown_id").id)
        assertEquals(PlayerSkipTransitions.Default.id, PlayerSkipTransitions.byId(null).id)
    }

    @Test
    fun `stacked overlapping skips are C0 continuous when a new skip starts mid-flight`() {
        val transition = PlayerSkipTransitions.Parallax
        val twoLayers =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 0.4f),
            )
        val threeLayersAtPush =
            twoLayers + SkipStackLayerSnapshot(id = 3L, direction = 1, progress = 0f)

        // Pushing C at progress = 0f must not cause any jump on A (index 0) or B (index 1).
        val poseABefore = SkipTransitionStackMath.evaluateLayerPose(0, twoLayers, transition, width)
        val poseAAfter = SkipTransitionStackMath.evaluateLayerPose(0, threeLayersAtPush, transition, width)
        assertEquals(poseABefore, poseAAfter)

        val poseBBefore = SkipTransitionStackMath.evaluateLayerPose(1, twoLayers, transition, width)
        val poseBAfter = SkipTransitionStackMath.evaluateLayerPose(1, threeLayersAtPush, transition, width)
        assertEquals(poseBBefore, poseBAfter)

        val poseCAtPush = SkipTransitionStackMath.evaluateLayerPose(2, threeLayersAtPush, transition, width)
        assertEquals(width, poseCAtPush.containerTranslationX, 1e-3f)
        assertEquals(PlayerSkipParallaxMath.INCOMING_START_SCALE, poseCAtPush.contentScaleX, 1e-4f)
    }

    @Test
    fun `stacked overlapping skips compose incoming entrance and outgoing recession smoothly`() {
        val transition = PlayerSkipTransitions.Parallax
        val layers =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 0.7f),
                SkipStackLayerSnapshot(id = 3L, direction = 1, progress = 0.3f),
            )
        val poseB = SkipTransitionStackMath.evaluateLayerPose(1, layers, transition, width)
        val poseC = SkipTransitionStackMath.evaluateLayerPose(2, layers, transition, width)

        val expectedB =
            transition.incomingPose(0.7f, 1, width).composeWithOutgoing(transition.outgoingPose(0.3f, 1, width))
        assertEquals(expectedB, poseB)
        assertTrue("Middle layer B must dim under C", poseB.dimAlpha > 0f)
        assertEquals(0f, poseC.dimAlpha, 1e-4f)

        // No gap between B's right edge and C's left edge.
        val bRightEdge = width + poseB.containerTranslationX
        val cLeftEdge = poseC.containerTranslationX
        assertTrue("bRightEdge=$bRightEdge must cover cLeftEdge=$cLeftEdge", bRightEdge >= cLeftEdge - 1e-3f)
    }

    @Test
    fun `reversing direction mid-flight stacks cleanly with zero jump at push`() {
        val transition = PlayerSkipTransitions.Parallax
        val forward =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 0.45f),
            )
        val reversedAtPush =
            forward + SkipStackLayerSnapshot(id = 3L, direction = -1, progress = 0f)

        assertEquals(
            SkipTransitionStackMath.evaluateLayerPose(1, forward, transition, width),
            SkipTransitionStackMath.evaluateLayerPose(1, reversedAtPush, transition, width),
        )
        val incomingBack = SkipTransitionStackMath.evaluateLayerPose(2, reversedAtPush, transition, width)
        assertEquals(-width, incomingBack.containerTranslationX, 1e-3f)
    }

    @Test
    fun `findPruneFloorIndex prunes all layers below highest settled occluding layer`() {
        val inFlight =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 0.6f),
                SkipStackLayerSnapshot(id = 3L, direction = 1, progress = 0.2f),
            )
        assertEquals(0, SkipTransitionStackMath.findPruneFloorIndex(inFlight))

        val middleSettled =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 1f),
                SkipStackLayerSnapshot(id = 3L, direction = 1, progress = 0.4f),
            )
        assertEquals(1, SkipTransitionStackMath.findPruneFloorIndex(middleSettled))

        val topSettled =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 0.8f),
                SkipStackLayerSnapshot(id = 3L, direction = 1, progress = 0.9995f),
            )
        assertEquals(2, SkipTransitionStackMath.findPruneFloorIndex(topSettled))

        // Non-occluding custom transitions must not prune lower layers early.
        assertEquals(0, SkipTransitionStackMath.findPruneFloorIndex(topSettled, incomingOccludesBelowAtRest = false))
    }

    @Test
    fun `custom modular PlayerSkipTransition plugs into stack math without modifying engine`() {
        val customScaleFade =
            object : PlayerSkipTransition {
                override val id: String = "custom_scale_fade"
                override val incomingOccludesBelowAtRest: Boolean = true

                override fun outgoingPose(
                    progress: Float,
                    direction: Int,
                    viewportWidthPx: Float,
                    reducedMotion: Boolean,
                    density: Float,
                    touchYFraction: Float,
                    bulgeNorm: Float,
                ): SkipPagePose {
                    val p = progress.coerceIn(0f, 1f)
                    val s = 1f - 0.1f * p
                    return SkipPagePose(contentScaleX = s, contentScaleY = s, alpha = 1f - p)
                }

                override fun incomingPose(
                    progress: Float,
                    direction: Int,
                    viewportWidthPx: Float,
                    reducedMotion: Boolean,
                    density: Float,
                    touchYFraction: Float,
                    bulgeNorm: Float,
                ): SkipPagePose {
                    val p = progress.coerceIn(0f, 1f)
                    return SkipPagePose(
                        containerTranslationX = (if (direction > 0) 1f else -1f) * viewportWidthPx * (1f - p),
                        alpha = p,
                    )
                }
            }

        val layers =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 0.5f),
            )
        val outPose = SkipTransitionStackMath.evaluateLayerPose(0, layers, customScaleFade, width)
        val inPose = SkipTransitionStackMath.evaluateLayerPose(1, layers, customScaleFade, width)
        assertEquals(0.95f, outPose.contentScaleX, 1e-4f)
        assertEquals(0.5f, outPose.alpha, 1e-4f)
        assertEquals(width * 0.5f, inPose.containerTranslationX, 1e-3f)
        assertEquals(0.5f, inPose.alpha, 1e-4f)
    }

    @Test
    fun `trimming oldest base layer preserves incomingPose for in-flight layer shifted to index 0`() {
        val transition = PlayerSkipTransitions.Parallax
        val beforeTrim =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 0.45f),
                SkipStackLayerSnapshot(id = 3L, direction = 1, progress = 0.25f),
            )
        val afterTrim = beforeTrim.drop(1)

        // Layer id=2 shifted from index 1 to index 0 must keep its exact pose without teleporting.
        val poseBefore = SkipTransitionStackMath.evaluateLayerPose(1, beforeTrim, transition, width)
        val poseAfter = SkipTransitionStackMath.evaluateLayerPose(0, afterTrim, transition, width)
        assertEquals(poseBefore, poseAfter)
    }

    @Test
    fun `resolveActiveWindowIndex walks multi-step ahead during rapid overlapping skips`() {
        val queue = listOf("A", "B", "C", "D", "E")
        val resolvedIdx =
            resolveActiveWindowIndex(
                currentIndex = 0,
                activeMediaId = "C",
                maxSteps = 4,
                mediaIdAt = { idx -> queue.getOrNull(idx) },
                previousOf = { idx -> if (idx > 0) idx - 1 else C.INDEX_UNSET },
                nextOf = { idx -> if (idx < queue.lastIndex) idx + 1 else C.INDEX_UNSET },
            )
        assertEquals(2, resolvedIdx)
    }

    @Test
    fun `ElasticSeamWipe bypasses shader and blur at rest and peaks smoothly at midpoint`() {
        val transition = PlayerSkipTransitions.ElasticSeamWipe
        val density = 3f

        val outStart = transition.outgoingPose(0f, 1, width, density = density, bulgeNorm = -0.8f)
        assertEquals(SkipPagePose.Identity, outStart)
        assertNull(outStart.seamEffect)

        val inStart = transition.incomingPose(0f, 1, width, density = density, bulgeNorm = -0.8f)
        assertEquals(0f, inStart.alpha, 1e-4f)
        assertNull(inStart.seamEffect)

        val inEnd = transition.incomingPose(1f, 1, width, density = density, bulgeNorm = -0.8f)
        assertEquals(SkipPagePose.Identity, inEnd)
        assertNull(inEnd.seamEffect)
        assertEquals(0f, inEnd.contentBlurRadiusPx, 1e-4f)

        val outMid =
            transition.outgoingPose(
                progress = 0.5f,
                direction = 1,
                viewportWidthPx = width,
                density = density,
                touchYFraction = 0.35f,
                bulgeNorm = -0.5f,
            )
        val inMid =
            transition.incomingPose(
                progress = 0.5f,
                direction = 1,
                viewportWidthPx = width,
                density = density,
                touchYFraction = 0.35f,
                bulgeNorm = -0.5f,
            )

        assertEquals(0f, outMid.containerTranslationX, 1e-4f)
        assertEquals(0f, inMid.containerTranslationX, 1e-4f)
        assertEquals(-ElasticSeamTokens.PARALLAX_SHIFT_DP * density * 0.5f, outMid.contentTranslationX, 1e-2f)
        assertEquals(ElasticSeamTokens.PARALLAX_SHIFT_DP * density * 0.5f, inMid.contentTranslationX, 1e-2f)
        assertEquals(1f + ElasticSeamTokens.MAX_OVERSCAN_DELTA, outMid.contentScaleX, 1e-4f)
        assertEquals(1f + ElasticSeamTokens.MAX_OVERSCAN_DELTA, inMid.contentScaleX, 1e-4f)
        // Motion blur is fused into the single AGSL pass (zero separate inner blur FBO).
        assertEquals(0f, outMid.contentBlurRadiusPx, 1e-4f)
        assertEquals(0f, inMid.contentBlurRadiusPx, 1e-4f)
        assertFalse(transition.usesDimScrim)
        assertTrue(PlayerSkipTransitions.Parallax.usesDimScrim)

        val outSeam = outMid.seamEffect
        val inSeam = inMid.seamEffect
        assertNotNull(outSeam)
        assertNotNull(inSeam)
        assertFalse(outSeam!!.applyMask)
        assertTrue(inSeam!!.applyMask)
        assertEquals(ElasticSeamTokens.GLOBAL_BLUR_DP * density, outSeam.motionBlurRadiusPx, 1e-2f)
        assertEquals(ElasticSeamTokens.GLOBAL_BLUR_DP * density, inSeam.motionBlurRadiusPx, 1e-2f)
        assertEquals(1, inSeam.direction)
        assertEquals(0.35f, inSeam.touchYFraction, 1e-4f)
        assertTrue("Negative bulgeNorm must bow seam leftward (bulgePx < 0)", inSeam.bulgePx < 0f)
    }

    @Test
    fun `ElasticSeamWipe backward skip mirrors parallax direction and seam direction`() {
        val transition = PlayerSkipTransitions.ElasticSeamWipe
        val density = 2.5f
        val fwd = transition.incomingPose(0.4f, 1, width, density = density, bulgeNorm = -0.6f)
        val bwd = transition.incomingPose(0.4f, -1, width, density = density, bulgeNorm = 0.6f)

        assertEquals(-fwd.contentTranslationX, bwd.contentTranslationX, 1e-3f)
        assertEquals(fwd.contentScaleX, bwd.contentScaleX, 1e-4f)
        val fwdSeam = requireNotNull(fwd.seamEffect)
        val bwdSeam = requireNotNull(bwd.seamEffect)
        assertEquals(1, fwdSeam.direction)
        assertEquals(-1, bwdSeam.direction)
        assertEquals(-fwdSeam.bulgePx, bwdSeam.bulgePx, 1e-3f)
    }

    @Test
    fun `resolveForRuntime degrades ElasticSeamWipe cleanly across API levels render modes and reducedMotion`() {
        assertEquals(
            PlayerSkipTransitions.ElasticSeamWipe,
            PlayerSkipTransitions.resolveForRuntime(
                preferred = PlayerSkipTransitions.ElasticSeamWipe,
                sdkInt = 33,
                isFullRenderMode = true,
                reducedMotion = false,
            ),
        )
        assertEquals(
            PlayerSkipTransitions.Parallax,
            PlayerSkipTransitions.resolveForRuntime(
                preferred = PlayerSkipTransitions.ElasticSeamWipe,
                sdkInt = 32,
                isFullRenderMode = true,
                reducedMotion = false,
            ),
        )
        assertEquals(
            PlayerSkipTransitions.Parallax,
            PlayerSkipTransitions.resolveForRuntime(
                preferred = PlayerSkipTransitions.ElasticSeamWipe,
                sdkInt = 34,
                isFullRenderMode = false,
                reducedMotion = false,
            ),
        )
        assertEquals(
            PlayerSkipTransitions.FlatSlide,
            PlayerSkipTransitions.resolveForRuntime(
                preferred = PlayerSkipTransitions.ElasticSeamWipe,
                sdkInt = 30,
                isFullRenderMode = true,
                reducedMotion = false,
            ),
        )
        assertEquals(
            PlayerSkipTransitions.FlatSlide,
            PlayerSkipTransitions.resolveForRuntime(
                preferred = PlayerSkipTransitions.ElasticSeamWipe,
                sdkInt = 35,
                isFullRenderMode = true,
                reducedMotion = true,
            ),
        )
        assertEquals(
            PlayerSkipTransitions.Parallax,
            PlayerSkipTransitions.resolveForRuntime(
                preferred = PlayerSkipTransitions.Parallax,
                sdkInt = 35,
                isFullRenderMode = true,
                reducedMotion = false,
            ),
        )
    }

    @Test
    fun `rubberBandBulgeNorm is symmetric bounded and preserves drag sign`() {
        assertEquals(0f, SkipTransitionStackMath.rubberBandBulgeNorm(0f, 300f), 1e-5f)
        val left = SkipTransitionStackMath.rubberBandBulgeNorm(-300f, 300f)
        val right = SkipTransitionStackMath.rubberBandBulgeNorm(300f, 300f)
        assertEquals(-left, right, 1e-5f)
        assertTrue(left in -1f..-0.7f)
        assertTrue(SkipTransitionStackMath.rubberBandBulgeNorm(-50_000f, 300f) in -1f..-0.99f)
    }

    @Test
    fun `stacked overlapping ElasticSeamWipe preserves C0 continuity and incoming mask on middle layer`() {
        val transition = PlayerSkipTransitions.ElasticSeamWipe
        val density = 3f
        val twoLayers =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 0.55f, touchYFraction = 0.4f, bulgeNorm = -0.3f),
            )
        val threeLayersAtPush =
            twoLayers + SkipStackLayerSnapshot(id = 3L, direction = 1, progress = 0f, touchYFraction = 0.6f, bulgeNorm = -0.8f)

        assertEquals(
            SkipTransitionStackMath.evaluateLayerPose(1, twoLayers, transition, width, density = density),
            SkipTransitionStackMath.evaluateLayerPose(1, threeLayersAtPush, transition, width, density = density),
        )
        // Buried base layer (index 0 of 3) drops fused motion blur to bound GPU fillrate while
        // preserving its exact seam geometry.
        val poseAAtPush = SkipTransitionStackMath.evaluateLayerPose(0, threeLayersAtPush, transition, width, density = density)
        val poseABefore = SkipTransitionStackMath.evaluateLayerPose(0, twoLayers, transition, width, density = density)
        val seamAAtPush = requireNotNull(poseAAtPush.seamEffect)
        val seamABefore = requireNotNull(poseABefore.seamEffect)
        assertEquals(seamABefore.progress, seamAAtPush.progress, 1e-4f)
        assertEquals(0f, seamAAtPush.motionBlurRadiusPx, 1e-4f)
        assertFalse("Opaque culling must stay off unless caller confirms upper layer is opaque", seamAAtPush.cullOccludedOutgoing)

        // Crossing B.progress 0.998f -> 0.999f while C is mid-wipe must preserve C's fused motion
        // blur on B without a C0 pop.
        val bBeforeSettle =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 0.998f),
                SkipStackLayerSnapshot(id = 3L, direction = 1, progress = 0.5f),
            )
        val bAfterSettle =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 0.9995f),
                SkipStackLayerSnapshot(id = 3L, direction = 1, progress = 0.5f),
            )
        val blurBefore =
            requireNotNull(
                SkipTransitionStackMath.evaluateLayerPose(1, bBeforeSettle, transition, width, density = density).seamEffect,
            ).motionBlurRadiusPx
        val blurAfter =
            requireNotNull(
                SkipTransitionStackMath.evaluateLayerPose(1, bAfterSettle, transition, width, density = density).seamEffect,
            ).motionBlurRadiusPx
        assertEquals(ElasticSeamTokens.GLOBAL_BLUR_DP * density, blurBefore, 1e-2f)
        assertEquals(blurBefore, blurAfter, 1e-2f)

        // Opaque upper layer enables outgoing culling; non-opaque upper layer keeps culling off.
        val culledOut =
            SkipTransitionStackMath.evaluateLayerPoseIndexed(
                layerIndex = 0,
                layerCount = 2,
                progressAt = { if (it == 0) 1f else 0.5f },
                directionAt = { if (it == 0) 0 else 1 },
                isOpaqueAt = { it == 1 },
                transition = transition,
                viewportWidthPx = width,
                density = density,
            )
        assertTrue(requireNotNull(culledOut.seamEffect).cullOccludedOutgoing)

        val midOverlap =
            listOf(
                SkipStackLayerSnapshot(id = 1L, direction = 0, progress = 1f),
                SkipStackLayerSnapshot(id = 2L, direction = 1, progress = 0.65f, touchYFraction = 0.4f, bulgeNorm = -0.2f),
                SkipStackLayerSnapshot(id = 3L, direction = 1, progress = 0.25f, touchYFraction = 0.6f, bulgeNorm = -0.7f),
            )
        val poseA = SkipTransitionStackMath.evaluateLayerPose(0, midOverlap, transition, width, density = density)
        val poseB = SkipTransitionStackMath.evaluateLayerPose(1, midOverlap, transition, width, density = density)
        val poseC = SkipTransitionStackMath.evaluateLayerPose(2, midOverlap, transition, width, density = density)

        val seamA = requireNotNull(poseA.seamEffect)
        val seamB = requireNotNull(poseB.seamEffect)
        val seamC = requireNotNull(poseC.seamEffect)
        assertFalse("Base layer A must remain unmasked", seamA.applyMask)
        assertEquals("Buried layer A must disable fused motion blur", 0f, seamA.motionBlurRadiusPx, 1e-4f)
        assertTrue("Middle layer B must keep its incoming mask while receding under C", seamB.applyMask)
        assertTrue("Top two layers keep fused motion blur", seamB.motionBlurRadiusPx > 0f)
        assertEquals(0.65f, seamB.progress, 1e-4f)
        assertTrue("Top layer C must be masked at its own seam progress", seamC.applyMask)
        assertTrue("Top layer C keeps fused motion blur", seamC.motionBlurRadiusPx > 0f)
        assertEquals(0.25f, seamC.progress, 1e-4f)
    }

    @Test
    fun `shouldCommitSwipe rejects reverse cancel flick and commits aligned fling`() {
        val flingThreshold = 1200f
        // Partial left drag (-200 px) flicked right (+2000 px/s) to cancel -> must NOT commit.
        assertFalse(
            SkipTransitionStackMath.shouldCommitSwipe(
                offsetPx = -200f,
                velocityPxPerSec = 2000f,
                viewportWidthPx = width,
                crossedThreshold = false,
                allowed = true,
                flingVelocityThreshold = flingThreshold,
            ),
        )
        // Partial left drag (-200 px) flicked left (-2000 px/s) -> must commit.
        assertTrue(
            SkipTransitionStackMath.shouldCommitSwipe(
                offsetPx = -200f,
                velocityPxPerSec = -2000f,
                viewportWidthPx = width,
                crossedThreshold = false,
                allowed = true,
                flingVelocityThreshold = flingThreshold,
            ),
        )
        // Crossed threshold (-400 px) but forcefully flicked right (+1500 px/s) to abort -> cancel.
        assertFalse(
            SkipTransitionStackMath.shouldCommitSwipe(
                offsetPx = -400f,
                velocityPxPerSec = 1500f,
                viewportWidthPx = width,
                crossedThreshold = true,
                allowed = true,
                flingVelocityThreshold = flingThreshold,
            ),
        )
    }

    @Test
    fun `clampSettleWithoutZeroCross prevents cancelled swipe from flipping to opposite neighbour`() {
        assertEquals(-12f, SkipTransitionStackMath.clampSettleWithoutZeroCross(-1f, -12f), 1e-5f)
        assertEquals(0f, SkipTransitionStackMath.clampSettleWithoutZeroCross(-1f, 4.5f), 1e-5f)
        assertEquals(12f, SkipTransitionStackMath.clampSettleWithoutZeroCross(1f, 12f), 1e-5f)
        assertEquals(0f, SkipTransitionStackMath.clampSettleWithoutZeroCross(1f, -4.5f), 1e-5f)
        assertEquals(0f, SkipTransitionStackMath.clampSettleWithoutZeroCross(0f, 5f), 1e-5f)
    }

    @Test
    fun `PlayerSkipAnimationMode parses stored transition ids enum names and defaults to ElasticSeam`() {
        assertEquals(PlayerSkipAnimationMode.ELASTIC_SEAM, PlayerSkipAnimationMode.fromStoredValue("elastic_seam_wipe"))
        assertEquals(PlayerSkipAnimationMode.PARALLAX, PlayerSkipAnimationMode.fromStoredValue("parallax"))
        assertEquals(PlayerSkipAnimationMode.PARALLAX, PlayerSkipAnimationMode.fromStoredValue("PARALLAX"))
        assertEquals(PlayerSkipAnimationMode.ELASTIC_SEAM, PlayerSkipAnimationMode.fromStoredValue("unknown"))
        assertEquals(PlayerSkipAnimationMode.ELASTIC_SEAM, PlayerSkipAnimationMode.fromStoredValue(null))
    }
}
