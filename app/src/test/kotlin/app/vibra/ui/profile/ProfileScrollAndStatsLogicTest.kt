/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.profile

import androidx.compose.ui.unit.IntSize
import app.vibra.ui.shell.StatsFlightController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileScrollAndStatsLogicTest {
    @Test
    fun libraryAnchorIndexReflectsQuickStatsPresence() {
        assertEquals(2, ProfileScrollLogic.computeLibraryAnchorIndex(pinnedTileCount = 0, hasQuickStats = true))
        assertEquals(2, ProfileScrollLogic.computeLibraryAnchorIndex(pinnedTileCount = 1, hasQuickStats = true))
        assertEquals(2, ProfileScrollLogic.computeLibraryAnchorIndex(pinnedTileCount = 3, hasQuickStats = true))
        assertEquals(2, ProfileScrollLogic.computeLibraryAnchorIndex(pinnedTileCount = -2, hasQuickStats = true))

        assertEquals(1, ProfileScrollLogic.computeLibraryAnchorIndex(pinnedTileCount = 0, hasQuickStats = false))
        assertEquals(1, ProfileScrollLogic.computeLibraryAnchorIndex(pinnedTileCount = 3, hasQuickStats = false))
    }

    @Test
    fun quickStatsVisibilityHidesOnlyWhenNoListeningDataExists() {
        assertFalse(
            ProfileScrollLogic.shouldShowQuickStats(
                hasListeningHistory = false,
                hasWeekTopArtist = false,
                weekMinutes = 0,
                streakDays = 0,
            ),
        )
        // Returning user after >7 days without listening keeps access to historical stats
        assertTrue(
            ProfileScrollLogic.shouldShowQuickStats(
                hasListeningHistory = true,
                hasWeekTopArtist = false,
                weekMinutes = 0,
                streakDays = 0,
            ),
        )
        assertTrue(
            ProfileScrollLogic.shouldShowQuickStats(
                hasListeningHistory = false,
                hasWeekTopArtist = true,
                weekMinutes = 0,
                streakDays = 0,
            ),
        )
        assertTrue(
            ProfileScrollLogic.shouldShowQuickStats(
                hasListeningHistory = false,
                hasWeekTopArtist = false,
                weekMinutes = 3,
                streakDays = 0,
            ),
        )
        assertTrue(
            ProfileScrollLogic.shouldShowQuickStats(
                hasListeningHistory = false,
                hasWeekTopArtist = false,
                weekMinutes = 0,
                streakDays = 1,
            ),
        )
    }

    @Test
    fun libraryChipsVisibilityEnforcesOneThirdUsableViewportThreshold() {
        // Usable viewport: compactHeader = 200, viewportEnd = 2400, bottomDock = 400 -> [200 .. 2000], height = 1800 (1/3 = 600)
        val viewportEnd = 2400
        val bottomDock = 400
        val compactHeader = 200
        val anchorIdx = 6

        // Just peeking above the dock (covered = 200 px = 11.1% < 33.3%) -> hidden
        assertFalse(
            ProfileScrollLogic.computeLibraryChipsVisible(
                viewportEndOffsetPx = viewportEnd,
                bottomPaddingPx = bottomDock,
                compactHeaderHeightPx = compactHeader,
                libraryAnchorTopPx = 1800,
                firstVisibleItemIndex = 1,
                libraryAnchorIndex = anchorIdx,
                hasLibraryContent = true,
                editing = false,
                pinnedEditMode = false,
            ),
        )

        // One pixel short of 1/3 (covered = 599 px -> 599 * 3 = 1797 < 1800) -> hidden
        assertFalse(
            ProfileScrollLogic.computeLibraryChipsVisible(
                viewportEndOffsetPx = viewportEnd,
                bottomPaddingPx = bottomDock,
                compactHeaderHeightPx = compactHeader,
                libraryAnchorTopPx = 1401,
                firstVisibleItemIndex = 2,
                libraryAnchorIndex = anchorIdx,
                hasLibraryContent = true,
                editing = false,
                pinnedEditMode = false,
            ),
        )

        // Exactly 1/3 of usable viewport (covered = 600 px -> 600 * 3 == 1800) -> visible
        assertTrue(
            ProfileScrollLogic.computeLibraryChipsVisible(
                viewportEndOffsetPx = viewportEnd,
                bottomPaddingPx = bottomDock,
                compactHeaderHeightPx = compactHeader,
                libraryAnchorTopPx = 1400,
                firstVisibleItemIndex = 2,
                libraryAnchorIndex = anchorIdx,
                hasLibraryContent = true,
                editing = false,
                pinnedEditMode = false,
            ),
        )

        // Anchor already scrolled above viewport -> visible
        assertTrue(
            ProfileScrollLogic.computeLibraryChipsVisible(
                viewportEndOffsetPx = viewportEnd,
                bottomPaddingPx = bottomDock,
                compactHeaderHeightPx = compactHeader,
                libraryAnchorTopPx = null,
                firstVisibleItemIndex = anchorIdx + 2,
                libraryAnchorIndex = anchorIdx,
                hasLibraryContent = true,
                editing = false,
                pinnedEditMode = false,
            ),
        )

        // Anchor still below viewport -> hidden
        assertFalse(
            ProfileScrollLogic.computeLibraryChipsVisible(
                viewportEndOffsetPx = viewportEnd,
                bottomPaddingPx = bottomDock,
                compactHeaderHeightPx = compactHeader,
                libraryAnchorTopPx = null,
                firstVisibleItemIndex = 0,
                libraryAnchorIndex = anchorIdx,
                hasLibraryContent = true,
                editing = false,
                pinnedEditMode = false,
            ),
        )
    }

    @Test
    fun libraryChipsVisibilityHandlesZeroViewportAndModalModesSafely() {
        assertFalse(
            ProfileScrollLogic.computeLibraryChipsVisible(
                viewportEndOffsetPx = 0,
                bottomPaddingPx = 0,
                compactHeaderHeightPx = 0,
                libraryAnchorTopPx = 0,
                firstVisibleItemIndex = 5,
                libraryAnchorIndex = 2,
                hasLibraryContent = true,
                editing = false,
                pinnedEditMode = false,
            ),
        )
        assertFalse(
            ProfileScrollLogic.computeLibraryChipsVisible(
                viewportEndOffsetPx = 2400,
                bottomPaddingPx = 300,
                compactHeaderHeightPx = 200,
                libraryAnchorTopPx = 500,
                firstVisibleItemIndex = 3,
                libraryAnchorIndex = 2,
                hasLibraryContent = true,
                editing = true,
                pinnedEditMode = false,
            ),
        )
        assertFalse(
            ProfileScrollLogic.computeLibraryChipsVisible(
                viewportEndOffsetPx = 2400,
                bottomPaddingPx = 300,
                compactHeaderHeightPx = 200,
                libraryAnchorTopPx = 500,
                firstVisibleItemIndex = 3,
                libraryAnchorIndex = 2,
                hasLibraryContent = true,
                editing = false,
                pinnedEditMode = true,
            ),
        )
        assertFalse(
            ProfileScrollLogic.computeLibraryChipsVisible(
                viewportEndOffsetPx = 2400,
                bottomPaddingPx = 300,
                compactHeaderHeightPx = 200,
                libraryAnchorTopPx = 500,
                firstVisibleItemIndex = 3,
                libraryAnchorIndex = 2,
                hasLibraryContent = false,
                editing = false,
                pinnedEditMode = false,
            ),
        )
    }

    @Test
    fun libraryHeaderSwapRequiresCollapsedHeaderAndThresholdReached() {
        val anchorIdx = 5
        val compactH = 220

        // Header not yet collapsed -> stays on Profile name
        assertFalse(
            ProfileScrollLogic.computeLibraryHeaderActive(
                headerCollapseProgress = 0.85f,
                libraryAnchorTopPx = 100,
                compactHeaderHeightPx = compactH,
                firstVisibleItemIndex = 4,
                libraryAnchorIndex = anchorIdx,
                hasLibraryContent = true,
                editing = false,
            ),
        )

        // Header collapsed, but Library anchor is still well below TopBar -> stays on Profile name
        assertFalse(
            ProfileScrollLogic.computeLibraryHeaderActive(
                headerCollapseProgress = 1f,
                libraryAnchorTopPx = 600,
                compactHeaderHeightPx = compactH,
                firstVisibleItemIndex = 2,
                libraryAnchorIndex = anchorIdx,
                hasLibraryContent = true,
                editing = false,
            ),
        )

        // Header collapsed and Library anchor reached TopBar trigger -> swaps to "Library"
        assertTrue(
            ProfileScrollLogic.computeLibraryHeaderActive(
                headerCollapseProgress = 1f,
                libraryAnchorTopPx = compactH,
                compactHeaderHeightPx = compactH,
                firstVisibleItemIndex = 4,
                libraryAnchorIndex = anchorIdx,
                hasLibraryContent = true,
                editing = false,
            ),
        )

        // Header collapsed and Library anchor already scrolled off top -> swaps to "Library"
        assertTrue(
            ProfileScrollLogic.computeLibraryHeaderActive(
                headerCollapseProgress = 1f,
                libraryAnchorTopPx = null,
                compactHeaderHeightPx = compactH,
                firstVisibleItemIndex = anchorIdx + 1,
                libraryAnchorIndex = anchorIdx,
                hasLibraryContent = true,
                editing = false,
            ),
        )

        // Editing mode disables Library swap
        assertFalse(
            ProfileScrollLogic.computeLibraryHeaderActive(
                headerCollapseProgress = 1f,
                libraryAnchorTopPx = 0,
                compactHeaderHeightPx = compactH,
                firstVisibleItemIndex = anchorIdx,
                libraryAnchorIndex = anchorIdx,
                hasLibraryContent = true,
                editing = true,
            ),
        )
    }

    @Test
    fun statsTextPolicyEliminatesDuplicateLabelsAcrossHeroStreakAndEmptyCard() {
        // Hero eyebrow never duplicates `#1` when already in `Il tuo #1` / `Your #1`
        assertEquals("Il tuo #1", StatsTextPolicy.heroEyebrow("#1", "Il tuo #1"))
        assertEquals("Your #1", StatsTextPolicy.heroEyebrow("#1", "Your #1"))
        assertEquals("#1 · Top Artist", StatsTextPolicy.heroEyebrow("#1", "Top Artist"))

        // Expanded Streak card never repeats "giorni" / "days" in both value and subtitle
        val (expandedVal, expandedSub) =
            StatsTextPolicy.streakCardPresentation(
                streakDays = 5,
                compact = false,
                daysPlural = "5 giorni",
                consecutiveDaysPlural = "giorni consecutivi",
            )
        assertEquals("5", expandedVal)
        assertEquals("giorni consecutivi", expandedSub)
        assertFalse(expandedVal.contains("giorni", ignoreCase = true))

        // Compact Streak card keeps the plural value with no duplicate subtitle
        val (compactVal, compactSub) =
            StatsTextPolicy.streakCardPresentation(
                streakDays = 5,
                compact = true,
                daysPlural = "5 giorni",
                consecutiveDaysPlural = "giorni consecutivi",
            )
        assertEquals("5 giorni", compactVal)
        assertNull(compactSub)

        // Empty card never repeats the exact screen heading
        assertEquals(
            "Nessun ascolto ancora",
            StatsTextPolicy.deduplicateHeaderAndBody(
                headerText = "Le tue statistiche",
                candidateBodyTitle = "Le tue statistiche",
                fallbackBodyTitle = "Nessun ascolto ancora",
            ),
        )
        assertEquals(
            "No listening yet",
            StatsTextPolicy.deduplicateHeaderAndBody(
                headerText = "Your stats",
                candidateBodyTitle = "No listening yet",
                fallbackBodyTitle = "Fallback",
            ),
        )
    }

    @Test
    fun estimatedStatsBoundsProvidesValidFrameZeroTargets() {
        val bounds =
            StatsFlightController.estimatedStatsBounds(
                windowSize = IntSize(1080, 2400),
                statusBarTopPx = 96f,
                densityPx = 3f,
            )
        assertTrue(bounds.isValid())
        assertTrue(bounds.listeningCard.top > bounds.heroCard.bottom)
        assertEquals(bounds.listeningCard.top, bounds.streakCard.top, 0.01f)
        assertTrue(bounds.streakCard.left > bounds.listeningCard.right)
    }

    @Test
    fun shouldShowLibraryFloatingChipsCoversAllViewportAndFilterCases() {
        val anchorIdx = 5
        val viewportHeight = 2400
        val bottomPadding = 400
        val topInset = 200
        // usable = [200..2000] = 1800 px -> 1/3 = 600 px -> threshold anchorTop = 1400 px

        // 1. Library below viewport -> false
        assertFalse(
            shouldShowLibraryFloatingChips(
                libraryAnchorIndex = anchorIdx,
                firstVisibleItemIndex = 0,
                libraryAnchorTopPx = null,
                viewportHeightPx = viewportHeight,
                bottomContentPaddingPx = bottomPadding,
                hasLibraryContent = true,
                isEditingProfile = false,
                isEditingPinned = false,
                topInsetPx = topInset,
            ),
        )

        // 2. Library visible at 20% (< 1/3) -> false (covered = 360 / 1800 = 20%)
        assertFalse(
            shouldShowLibraryFloatingChips(
                libraryAnchorIndex = anchorIdx,
                firstVisibleItemIndex = 2,
                libraryAnchorTopPx = 1640,
                viewportHeightPx = viewportHeight,
                bottomContentPaddingPx = bottomPadding,
                hasLibraryContent = true,
                isEditingProfile = false,
                isEditingPinned = false,
                topInsetPx = topInset,
            ),
        )

        // 3. Library visible at 35% (>= 1/3) -> true (covered = 630 / 1800 = 35%)
        assertTrue(
            shouldShowLibraryFloatingChips(
                libraryAnchorIndex = anchorIdx,
                firstVisibleItemIndex = 2,
                libraryAnchorTopPx = 1370,
                viewportHeightPx = viewportHeight,
                bottomContentPaddingPx = bottomPadding,
                hasLibraryContent = true,
                isEditingProfile = false,
                isEditingPinned = false,
                topInsetPx = topInset,
            ),
        )

        // 4. Deep scroll inside Library (header scrolled above viewport) -> true
        assertTrue(
            shouldShowLibraryFloatingChips(
                libraryAnchorIndex = anchorIdx,
                firstVisibleItemIndex = anchorIdx + 3,
                libraryAnchorTopPx = null,
                viewportHeightPx = viewportHeight,
                bottomContentPaddingPx = bottomPadding,
                hasLibraryContent = true,
                isEditingProfile = false,
                isEditingPinned = false,
                topInsetPx = topInset,
            ),
        )

        // 5. Contextual & geometry guards -> false
        assertFalse(
            shouldShowLibraryFloatingChips(
                libraryAnchorIndex = anchorIdx,
                firstVisibleItemIndex = anchorIdx + 2,
                libraryAnchorTopPx = null,
                viewportHeightPx = viewportHeight,
                bottomContentPaddingPx = bottomPadding,
                hasLibraryContent = true,
                isEditingProfile = true,
                isEditingPinned = false,
                topInsetPx = topInset,
            ),
        )
        assertFalse(
            shouldShowLibraryFloatingChips(
                libraryAnchorIndex = anchorIdx,
                firstVisibleItemIndex = anchorIdx + 2,
                libraryAnchorTopPx = null,
                viewportHeightPx = viewportHeight,
                bottomContentPaddingPx = bottomPadding,
                hasLibraryContent = true,
                isEditingProfile = false,
                isEditingPinned = true,
                topInsetPx = topInset,
            ),
        )
        assertFalse(
            shouldShowLibraryFloatingChips(
                libraryAnchorIndex = anchorIdx,
                firstVisibleItemIndex = anchorIdx + 2,
                libraryAnchorTopPx = null,
                viewportHeightPx = viewportHeight,
                bottomContentPaddingPx = bottomPadding,
                hasLibraryContent = false,
                isEditingProfile = false,
                isEditingPinned = false,
                topInsetPx = topInset,
            ),
        )
        assertFalse(
            shouldShowLibraryFloatingChips(
                libraryAnchorIndex = anchorIdx,
                firstVisibleItemIndex = anchorIdx + 2,
                libraryAnchorTopPx = null,
                viewportHeightPx = 0,
                bottomContentPaddingPx = bottomPadding,
                hasLibraryContent = true,
                isEditingProfile = false,
                isEditingPinned = false,
                topInsetPx = topInset,
            ),
        )
        assertFalse(
            shouldShowLibraryFloatingChips(
                libraryAnchorIndex = anchorIdx,
                firstVisibleItemIndex = anchorIdx + 2,
                libraryAnchorTopPx = null,
                viewportHeightPx = 300,
                bottomContentPaddingPx = 400,
                hasLibraryContent = true,
                isEditingProfile = false,
                isEditingPinned = false,
                topInsetPx = topInset,
            ),
        )

        // 6. Anti-trap: active category filter keeps chips visible even when short/empty filtered grid
        // pushes Library below 1/3 (as long as anchor is above visibleBottomPx = 2000)
        assertTrue(
            shouldShowLibraryFloatingChips(
                libraryAnchorIndex = anchorIdx,
                firstVisibleItemIndex = 2,
                libraryAnchorTopPx = 1850,
                viewportHeightPx = viewportHeight,
                bottomContentPaddingPx = bottomPadding,
                hasLibraryContent = true,
                isEditingProfile = false,
                isEditingPinned = false,
                topInsetPx = topInset,
                hasActiveCategoryFilter = true,
            ),
        )
        // Still hidden if Library anchor is completely below the Dock even with active filter
        assertFalse(
            shouldShowLibraryFloatingChips(
                libraryAnchorIndex = anchorIdx,
                firstVisibleItemIndex = 0,
                libraryAnchorTopPx = 2050,
                viewportHeightPx = viewportHeight,
                bottomContentPaddingPx = bottomPadding,
                hasLibraryContent = true,
                isEditingProfile = false,
                isEditingPinned = false,
                topInsetPx = topInset,
                hasActiveCategoryFilter = true,
            ),
        )
    }

    @Test
    fun inlineCreateButtonHandoffFadesOutAndDisablesInteractionDeterministically() {
        // Resting in Profile header mode (progress = 0f): fully visible, full scale, clickable
        assertEquals(1f, ProfileScrollLogic.inlineCreateButtonAlpha(0f), 0.001f)
        assertEquals(1f, ProfileScrollLogic.inlineCreateButtonScale(0f), 0.001f)
        assertTrue(ProfileScrollLogic.isInlineCreateInteractive(0f, enabled = true))
        assertFalse(ProfileScrollLogic.isInlineCreateInteractive(0f, enabled = false))

        // Mid-transition (~0.275f -> alpha ~0.5f): partially faded, still clickable
        val midAlpha = ProfileScrollLogic.inlineCreateButtonAlpha(0.275f)
        assertEquals(0.5f, midAlpha, 0.01f)
        assertTrue(ProfileScrollLogic.isInlineCreateInteractive(0.275f, enabled = true))

        // Below 0.15f alpha threshold (0.50f -> alpha ~0.09f): non-interactive
        assertTrue(ProfileScrollLogic.inlineCreateButtonAlpha(0.50f) < ProfileScrollLogic.InlineCreateInteractiveAlphaThreshold)
        assertFalse(ProfileScrollLogic.isInlineCreateInteractive(0.50f, enabled = true))

        // Fully morphed to TopBar Create (+) (>= 0.55f .. 1f): alpha = 0f, scale = 0.88f, non-interactive
        assertEquals(0f, ProfileScrollLogic.inlineCreateButtonAlpha(0.55f), 0.001f)
        assertEquals(0f, ProfileScrollLogic.inlineCreateButtonAlpha(1f), 0.001f)
        assertEquals(0.88f, ProfileScrollLogic.inlineCreateButtonScale(1f), 0.001f)
        assertFalse(ProfileScrollLogic.isInlineCreateInteractive(1f, enabled = true))

        // Specular return to 0f restores full visibility and clickability
        assertEquals(1f, ProfileScrollLogic.inlineCreateButtonAlpha(0f), 0.001f)
        assertTrue(ProfileScrollLogic.isInlineCreateInteractive(0f, enabled = true))
    }
}
