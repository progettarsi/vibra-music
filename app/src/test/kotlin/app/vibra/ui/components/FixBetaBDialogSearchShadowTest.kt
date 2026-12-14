/*
 * Vibra (2026) — deterministic JVM unit tests for Fix Beta B
 * (VibraModalHost animated dismiss, More Options morph geometry, Refetch Lyrics cancellation,
 * PlayerMenu volume removal, Search blur/scrim tokens, and unbounded shadow clipping guards).
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.viewmodels.LyricsRefetchCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FixBetaBDialogSearchShadowTest {
    private fun mainKotlinRoot(): File {
        val candidates = listOf(File("src/main/kotlin"), File("app/src/main/kotlin"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main/kotlin from ${File(".").absolutePath}")
    }

    @Test
    fun `dismissByScrimTap starts animated exit instead of unmounting instantly and ignores duplicate taps`() {
        val state = VibraModalHostState()
        var dismissCalls = 0
        val entry =
            VibraModalEntry(
                id = "dialog_1",
                dismissOnOutsideTap = true,
                dismissOnBack = true,
                onDismiss = { dismissCalls++ },
                content = {},
            )

        state.show(entry)
        assertTrue(state.isVisible)
        assertTrue(state.isActiveOrAnimating)
        assertFalse(state.isExiting("dialog_1"))

        // First outside tap transitions entry into exitingEntries (preserving animated exit)
        assertTrue(state.dismissByScrimTap())
        assertEquals(1, dismissCalls)
        assertFalse(state.isVisible)
        assertTrue(state.isExiting("dialog_1"))
        assertTrue(state.isActiveOrAnimating)
        assertEquals(listOf("dialog_1"), state.exitingEntries.map { it.id })

        // Duplicate outside taps while exit animation is running are ignored
        assertFalse(state.dismissByScrimTap())
        assertFalse(state.dismissAnimated("dialog_1"))
        assertEquals(1, dismissCalls)
        assertTrue(state.isExiting("dialog_1"))

        // Completing the exit animation unmounts the layer cleanly
        state.completeExit("dialog_1")
        assertFalse(state.isExiting("dialog_1"))
        assertFalse(state.isActiveOrAnimating)
        assertTrue(state.exitingEntries.isEmpty())
    }

    @Test
    fun `dismissByScrimTap respects dismissOnOutsideTap false while Back and Swipe use same animated flow`() {
        val state = VibraModalHostState()
        var dismissCalls = 0
        val lockedOutside =
            VibraModalEntry(
                id = "locked_outside",
                dismissOnOutsideTap = false,
                dismissOnBack = true,
                swipeToDismiss = true,
                onDismiss = { dismissCalls++ },
                content = {},
            )

        state.show(lockedOutside)
        assertFalse(state.dismissByScrimTap())
        assertFalse(state.dismissBySwipe("locked_outside"))
        assertEquals(0, dismissCalls)
        assertTrue(state.isVisible)

        // Back press still triggers unified animated exit
        assertTrue(state.dismissByBack())
        assertEquals(1, dismissCalls)
        assertTrue(state.isExiting("locked_outside"))
        assertTrue(state.isActiveOrAnimating)
    }

    @Test
    fun `More Options morph anchors content to top-right trigger at progress 0 and matches target at progress 1`() {
        // Top-right `⋯` button and bottom-center More Options sheet in union coordinates.
        val triggerInUnion = Rect(left = 852f, top = 0f, right = 990f, bottom = 138f)
        val targetInUnion = Rect(left = 0f, top = 852f, right = 1008f, bottom = 2052f)

        val atStart = computeMorphContentTransform(triggerInUnion, targetInUnion, progress = 0f)
        // Content is NEVER already centered at progress 0: strongly translated toward top-right trigger,
        // scaled down from the trigger, and invisible before the 0.15..0.85 reveal window.
        assertTrue("Expected pivotX anchored near right edge (was ${atStart.pivotX})", atStart.pivotX > 0.85f)
        assertEquals("Expected pivotY anchored at top edge", 0f, atStart.pivotY, 0.001f)
        assertTrue("Expected large upward translation toward trigger (was ${atStart.translationY})", atStart.translationY < -700f)
        assertTrue("Expected trigger-anchored scale < 0.75 (was ${atStart.scale})", atStart.scale < 0.75f)
        assertEquals(0f, atStart.alpha, 0.0001f)

        // Mid-morph: content travels monotonically down-left, scales up, and fades cleanly in [0.15..0.85].
        val atQuarter = computeMorphContentTransform(triggerInUnion, targetInUnion, progress = 0.25f)
        val atHalf = computeMorphContentTransform(triggerInUnion, targetInUnion, progress = 0.50f)
        val atThreeQuarters = computeMorphContentTransform(triggerInUnion, targetInUnion, progress = 0.75f)
        assertTrue(atStart.translationY < atQuarter.translationY)
        assertTrue(atQuarter.translationY < atHalf.translationY)
        assertTrue(atHalf.translationY < atThreeQuarters.translationY)
        assertTrue(atStart.scale < atQuarter.scale && atQuarter.scale < atHalf.scale && atHalf.scale < atThreeQuarters.scale)
        assertTrue(atQuarter.alpha in 0.05f..0.25f)
        assertEquals(0.5f, atHalf.alpha, 0.01f)
        assertTrue(atThreeQuarters.alpha in 0.80f..0.95f)

        // At progress = 1f: exact 1:1 match with resting target geometry (zero offset, 1x scale, full alpha).
        val atEnd = computeMorphContentTransform(triggerInUnion, targetInUnion, progress = 1f)
        assertEquals(0f, atEnd.translationX, 0.0001f)
        assertEquals(0f, atEnd.translationY, 0.0001f)
        assertEquals(1f, atEnd.scale, 0.0001f)
        assertEquals(1f, atEnd.alpha, 0.0001f)
    }

    @Test
    fun `refetch lyrics dialog cancels cleanly mid-flight and ignores late results without side effects`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val coordinator = LyricsRefetchCoordinator(scope = scope, dispatcher = Dispatchers.Unconfined)
                val completionCount = intArrayOf(0)
                val collectorJob =
                    scope.launch(Dispatchers.Unconfined) {
                        coordinator.completionEvents.collect { completionCount[0]++ }
                    }
                val gate = CompletableDeferred<Unit>()
                var persistedLateResult = false

                assertTrue(
                    coordinator.start { isCurrent ->
                        gate.await()
                        if (isCurrent()) {
                            persistedLateResult = true
                        }
                    },
                )
                assertTrue(coordinator.isRefetching.value)
                assertTrue(coordinator.hasActiveJob)

                // User dismisses dialog via Back / outside tap / swipe-down while network call is pending:
                coordinator.cancel()
                assertFalse("UI must unlock immediately on dismiss", coordinator.isRefetching.value)
                assertFalse("In-flight refetch job must be cancelled immediately", coordinator.hasActiveJob)

                // Even if the gate resolves afterward, cancelled refetch must not persist or emit completion
                gate.complete(Unit)
                assertFalse(persistedLateResult)
                assertEquals("Cancelled refetch must never emit a stale completion event", 0, completionCount[0])

                // Reopening and starting a fresh refetch succeeds normally and emits completion once
                var persistedFresh = false
                assertTrue(
                    coordinator.start { isCurrent ->
                        if (isCurrent()) persistedFresh = true
                    },
                )
                assertTrue(persistedFresh)
                assertFalse(coordinator.isRefetching.value)
                assertEquals("Completed refetch should emit completion event once", 1, completionCount[0])
                collectorJob.cancel()
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `guardrail checks for Refetch Lyrics dismissible, PlayerMenu volume removal, Search blur, and shadow bounds`() {
        val root = mainKotlinRoot()

        // 1. LyricsMenu refetch dialog must wire viewModel.cancelRefetch() (never empty onDismiss = {})
        val lyricsMenuCode = File(root, "moe/rukamori/archivetune/ui/menu/LyricsMenu.kt").readText()
        assertFalse(
            "LyricsMenu must never render a non-dismissible DefaultDialog(onDismiss = {}) during refetch",
            lyricsMenuCode.contains("DefaultDialog(onDismiss = {})"),
        )
        assertTrue(
            "LyricsMenu refetch dialog must delegate onDismiss to viewModel.cancelRefetch()",
            lyricsMenuCode.contains("viewModel.cancelRefetch()"),
        )

        // 2. PlayerMenu (More Options) must have zero volume slider / AudioManager observer
        val playerMenuCode = File(root, "moe/rukamori/archivetune/ui/menu/PlayerMenu.kt").readText()
        assertFalse("PlayerMenu must not render PlayerVolumeControl", playerMenuCode.contains("PlayerVolumeControl"))
        assertFalse("PlayerMenu must not render PlayerVolumeCard", playerMenuCode.contains("PlayerVolumeCard"))
        assertFalse("PlayerMenu must not render VolumeSliderL", playerMenuCode.contains("VolumeSliderL"))
        assertFalse(
            "PlayerMenu must not attach DeviceMusicVolumeController",
            playerMenuCode.contains("rememberDeviceMusicVolumeController"),
        )

        // 3. Search blur token <= MaxStackedBlur and stronger than standard SurfaceBlur; darker scrim
        assertTrue(VibraBlurTokens.SearchSurfaceBlur > VibraBlurTokens.SurfaceBlur)
        assertTrue(VibraBlurTokens.SearchSurfaceBlur <= VibraBlurTokens.MaxStackedBlur)
        val searchLayerCode = File(root, "app/vibra/ui/search/VibraSearchLayer.kt").readText()
        assertTrue(
            "VibraSearchLayer must apply VibraBlurTokens.SearchSurfaceBlur to search surfaces",
            searchLayerCode.contains("VibraBlurTokens.SearchSurfaceBlur"),
        )
        val appShellCode = File(root, "app/vibra/ui/shell/VibraAppShell.kt").readText()
        assertFalse(
            "VibraAppShell Search scrim should be darkened beyond 0.72f",
            appShellCode.contains("Color.Black.copy(alpha = 0.72f)"),
        )

        // 4. Shadow bleed tokens cover Level2/Level3/Level4 shadows safely
        assertTrue(shadowBleedFor(VibraElevation.Level2) >= 48.dp)
        assertTrue(shadowBleedFor(VibraElevation.Level3) >= 44.dp)
        assertTrue(shadowBleedFor(VibraElevation.Level4) >= 60.dp)
        assertEquals(0.dp, shadowBleedFor(VibraElevation.None))
        assertEquals(0.dp, shadowBleedFor(VibraElevation.Level1))
    }
}
