/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.profile

/**
 * Pure scroll-choreography and text-deduplication rules for Profile, Integrated Library,
 * and Your Stats v2. Kept free of Android/Compose runtime dependencies for deterministic JVM tests.
 */
object ProfileScrollLogic {
    /** Header collapse progress at or above which the compact TopBar can swap to "Library". */
    const val HeaderCollapsedThreshold: Float = 0.98f

    /**
     * Returns `true` when the Profile Quick Statistics bento has real listening data to display.
     *
     * Uses all-time listening presence (`hasListeningHistory`) so users returning after a >7-day
     * break retain access to historical periods in Your Stats, while brand-new users with zero
     * listening events never see an empty placeholder card on Profile.
     */
    fun shouldShowQuickStats(
        hasListeningHistory: Boolean,
        hasWeekTopArtist: Boolean,
        weekMinutes: Int,
        streakDays: Int,
    ): Boolean = hasListeningHistory || hasWeekTopArtist || weekMinutes > 0 || streakDays > 0

    /**
     * Deterministic `LazyVerticalGrid` item index of `"profile_lib_hdr"`:
     * - index 0: `profile_header`
     * - index 1: `profile_quick_stats` (when [hasQuickStats] is `true`)
     * - index 1 or 2: `profile_lib_hdr` (Pinned tiles live inside Library immediately after the header)
     */
    @Suppress("UNUSED_PARAMETER")
    fun computeLibraryAnchorIndex(
        pinnedTileCount: Int = 0,
        hasQuickStats: Boolean = true,
    ): Int = if (hasQuickStats) 2 else 1

    /**
     * Returns `true` when the Profile TopBar is already collapsed and the Library section has
     * scrolled up to (or past) the compact TopBar trigger line.
     *
     * All pixel offsets are in `LazyVerticalGrid` content-area item-offset coordinates
     * (where `0` sits right below `beforeContentPadding` = `topPadding`).
     */
    fun computeLibraryHeaderActive(
        headerCollapseProgress: Float,
        libraryAnchorTopPx: Int?,
        compactHeaderHeightPx: Int,
        firstVisibleItemIndex: Int,
        libraryAnchorIndex: Int,
        hasLibraryContent: Boolean,
        editing: Boolean,
    ): Boolean {
        if (editing || !hasLibraryContent) return false
        if (!headerCollapseProgress.isFinite() || headerCollapseProgress < HeaderCollapsedThreshold) return false
        val triggerPx = compactHeaderHeightPx.coerceAtLeast(0)
        return if (libraryAnchorTopPx != null) {
            libraryAnchorTopPx <= triggerPx
        } else {
            firstVisibleItemIndex >= libraryAnchorIndex
        }
    }

    /**
     * Returns `true` when the Library section covers at least `1/3` of the usable visible viewport
     * between the compact TopBar (`compactHeaderHeightPx`) and the floating Dock (`viewportEndOffsetPx - bottomPaddingPx`).
     *
     * Delegates to the pure [shouldShowLibraryFloatingChips] rule.
     */
    fun computeLibraryChipsVisible(
        viewportEndOffsetPx: Int,
        bottomPaddingPx: Int,
        compactHeaderHeightPx: Int,
        libraryAnchorTopPx: Int?,
        firstVisibleItemIndex: Int,
        libraryAnchorIndex: Int,
        hasLibraryContent: Boolean,
        editing: Boolean,
        pinnedEditMode: Boolean,
        hasActiveCategoryFilter: Boolean = false,
    ): Boolean =
        shouldShowLibraryFloatingChips(
            libraryAnchorIndex = libraryAnchorIndex,
            firstVisibleItemIndex = firstVisibleItemIndex,
            libraryAnchorTopPx = libraryAnchorTopPx,
            viewportHeightPx = viewportEndOffsetPx,
            bottomContentPaddingPx = bottomPaddingPx,
            hasLibraryContent = hasLibraryContent,
            isEditingProfile = editing,
            isEditingPinned = pinnedEditMode,
            topInsetPx = compactHeaderHeightPx,
            hasActiveCategoryFilter = hasActiveCategoryFilter,
        )

    /** Progress point at which the inline Library Create (`+`) button finishes fading out as TopBar swaps in `+`. */
    const val InlineCreateFadeOutEnd: Float = 0.55f

    /** Minimum alpha required for the inline Library Create (`+`) button to remain clickable. */
    const val InlineCreateInteractiveAlphaThreshold: Float = 0.15f

    /** Opacity of the inline Library Create (`+`) button synchronized with TopBar `Edit -> Create` morph (`0f..1f`). */
    fun inlineCreateButtonAlpha(headerSwapProgress: Float): Float {
        val clamped = if (headerSwapProgress.isFinite()) headerSwapProgress.coerceIn(0f, 1f) else 0f
        return (1f - (clamped / InlineCreateFadeOutEnd)).coerceIn(0f, 1f)
    }

    /** Scale of the inline Library Create (`+`) button (`1f -> 0.88f`) synchronized with [inlineCreateButtonAlpha]. */
    fun inlineCreateButtonScale(headerSwapProgress: Float): Float {
        val alpha = inlineCreateButtonAlpha(headerSwapProgress)
        return 0.88f + 0.12f * alpha
    }

    /** Whether the inline Library Create (`+`) button should accept touches and expose clickable semantics. */
    fun isInlineCreateInteractive(
        headerSwapProgress: Float,
        enabled: Boolean,
    ): Boolean = enabled && inlineCreateButtonAlpha(headerSwapProgress) >= InlineCreateInteractiveAlphaThreshold
}

/**
 * Pure geometric & contextual visibility rule for the floating Library filter chips in Profile:
 * 1. Below viewport or visible `< 1/3` of the usable viewport height -> `false`.
 * 2. Library anchor visible covering `>= 1/3` of usable viewport height -> `true`.
 * 3. Deep scroll inside Library (`firstVisibleItemIndex > libraryAnchorIndex`, anchor scrolled above top) -> `true`.
 * 4. Anti-trap: when a specific category filter (`hasActiveCategoryFilter == true`) is active and Library
 *    is visible at all in the viewport, keep chips visible so empty/short filtered categories never trap the user.
 */
fun shouldShowLibraryFloatingChips(
    libraryAnchorIndex: Int,
    firstVisibleItemIndex: Int,
    libraryAnchorTopPx: Int?,
    viewportHeightPx: Int,
    bottomContentPaddingPx: Int,
    hasLibraryContent: Boolean,
    isEditingProfile: Boolean,
    isEditingPinned: Boolean,
    topInsetPx: Int = 0,
    hasActiveCategoryFilter: Boolean = false,
): Boolean {
    if (isEditingProfile || isEditingPinned || !hasLibraryContent || viewportHeightPx <= 0 || libraryAnchorIndex < 0) {
        return false
    }
    val visibleTopPx = topInsetPx.coerceAtLeast(0)
    val visibleBottomPx = (viewportHeightPx - bottomContentPaddingPx.coerceAtLeast(0)).coerceAtLeast(0)
    val usableViewportHeightPx = (visibleBottomPx - visibleTopPx).coerceAtLeast(0)
    if (usableViewportHeightPx <= 0) return false

    if (firstVisibleItemIndex > libraryAnchorIndex) return true

    if (hasActiveCategoryFilter) {
        return (libraryAnchorTopPx != null && libraryAnchorTopPx < visibleBottomPx) ||
            firstVisibleItemIndex >= libraryAnchorIndex
    }

    val coveredPx =
        when {
            libraryAnchorTopPx != null ->
                (visibleBottomPx - libraryAnchorTopPx).coerceIn(0, usableViewportHeightPx)
            firstVisibleItemIndex == libraryAnchorIndex -> usableViewportHeightPx
            else -> 0
        }
    return coveredPx.toLong() * 3L >= usableViewportHeightPx.toLong()
}

/**
 * Pure text-hygiene helpers preventing duplicate labels between card headers, KPI values,
 * and subtitles inside `VibraStatsScreen` and `StatsFlightOverlay`.
 */
object StatsTextPolicy {
    /**
     * Returns a clean single eyebrow label for the `#1` Hero card, removing redundant duplicate
     * `#1` prefixes when [badgeLabel] is already contained inside [titleLabel] (e.g. `#1` + `Your #1`).
     */
    fun heroEyebrow(
        badgeLabel: String,
        titleLabel: String,
    ): String {
        val cleanBadge = badgeLabel.trim()
        val cleanTitle = titleLabel.trim()
        if (cleanTitle.isEmpty()) return cleanBadge
        if (cleanBadge.isEmpty()) return cleanTitle
        return if (cleanTitle.contains(cleanBadge, ignoreCase = true)) {
            cleanTitle
        } else {
            "$cleanBadge · $cleanTitle"
        }
    }

    /**
     * Produces non-redundant `(value, subtitle)` pairs for the Streak KPI tile:
     * - Compact Profile card (no subtitle slot): `(daysPlural, null)` -> e.g. `"5 days"` / `"5 giorni"`.
     * - Expanded Stats card: `("$safeDays", consecutiveDaysPlural)` -> e.g. `"5"` + `"days in a row"`,
     *   never repeating `"days"`/`"giorni"` in both value and subtitle.
     */
    fun streakCardPresentation(
        streakDays: Int,
        compact: Boolean,
        daysPlural: String,
        consecutiveDaysPlural: String,
    ): Pair<String, String?> {
        val safeDays = streakDays.coerceAtLeast(0)
        return if (compact) {
            daysPlural.trim() to null
        } else {
            safeDays.toString() to consecutiveDaysPlural.trim().ifEmpty { null }
        }
    }

    /**
     * Prevents an empty-state or detail card from repeating the exact screen header text immediately
     * below the page title.
     */
    fun deduplicateHeaderAndBody(
        headerText: String,
        candidateBodyTitle: String,
        fallbackBodyTitle: String,
    ): String {
        val cleanHeader = headerText.trim()
        val cleanCandidate = candidateBodyTitle.trim()
        if (cleanCandidate.isEmpty() || cleanCandidate.equals(cleanHeader, ignoreCase = true)) {
            return fallbackBodyTitle.trim()
        }
        return cleanCandidate
    }
}

/**
 * Pure key derivation for period-scoped crossfades inside `VibraStatsScreen`.
 * Always encodes [StatsPeriod] explicitly so switching between periods with identical totals
 * (e.g. `Year -> AllTime`) deterministically updates labels and triggers a clean dissolve.
 */
object StatsPeriodContentPolicy {
    fun heroContentKey(
        period: StatsPeriod,
        isLoading: Boolean,
    ): String = "${period.name}_$isLoading"

    fun listeningTileContentKey(
        period: StatsPeriod,
        isLoading: Boolean,
    ): String = "${period.name}_$isLoading"

    fun rhythmContentKey(
        period: StatsPeriod,
        isLoading: Boolean,
    ): String = "${period.name}_$isLoading"
}

/**
 * Pure phased transition math for Edit Profile open (`0f -> 1f`) and close (`1f -> 0f`) inside
 * `VibraProfileScreen`, driven by a single `editProgress` spring (`VibraMotion.screen()`).
 *
 * Non-overlapping phase invariant (eliminates bottom clipping on close):
 * - Container height expands/collapses strictly over `0f .. ContainerExpandEnd` (`0.50f`).
 * - Edit panel content fades/de-blurs strictly over `EditContentFadeStart .. 1f` (`0.50f .. 1f`).
 * - Therefore, on EVERY frame where `editContentAlpha(p) > 0f`, `containerHeightFraction(p) == 1f`
 *   (the container holds 100% of the Edit panel's natural height so lower cards never slice or
 *   clip the bottom of the Edit panel), and on EVERY frame where the container is collapsing
 *   (`containerHeightFraction(p) < 1f`), `editContentAlpha(p) == 0f`.
 */
object ProfileEditTransitionMath {
    const val ContainerExpandEnd: Float = 0.50f
    const val EditContentFadeStart: Float = 0.50f
    const val ViewHeaderFadeEnd: Float = 0.44f
    const val MountedEpsilon: Float = 0.001f

    private fun smootherstep(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * t * (t * (t * 6f - 15f) + 10f)
    }

    private fun safeProgress(editProgress: Float): Float =
        if (editProgress.isFinite()) editProgress.coerceIn(0f, 1f) else 0f

    /** Normalized container height factor (`0f` = view-mode header spacer, `1f` = full Edit height). */
    fun containerHeightFraction(editProgress: Float): Float {
        val p = safeProgress(editProgress)
        if (p >= ContainerExpandEnd) return 1f
        return smootherstep(p / ContainerExpandEnd)
    }

    /** Opacity & reveal factor of the Edit Profile form (`0f` for all `p <= 0.50f`, `0f -> 1f` over `0.50f..1f`). */
    fun editContentAlpha(editProgress: Float): Float {
        val p = safeProgress(editProgress)
        if (p <= EditContentFadeStart) return 0f
        return smootherstep((p - EditContentFadeStart) / (1f - EditContentFadeStart))
    }

    /** Opacity of the view-mode `MorphingProfileHeader` (`1f -> 0f` over `0f..0.44f`, `0f` above). */
    fun viewHeaderAlpha(editProgress: Float): Float {
        val p = safeProgress(editProgress)
        if (p >= ViewHeaderFadeEnd) return 0f
        return 1f - smootherstep(p / ViewHeaderFadeEnd)
    }

    /** Background content dim alpha (`1f` in view mode -> `0.28f` when Edit is open), synchronized with container height. */
    fun backgroundDimAlpha(editProgress: Float): Float {
        val h = containerHeightFraction(editProgress)
        return 1f - (1f - 0.28f) * h
    }

    /** Whether the Edit Profile container must remain mounted in composition. */
    fun shouldKeepEditMounted(
        editing: Boolean,
        editProgress: Float,
    ): Boolean = editing || safeProgress(editProgress) > MountedEpsilon

    /** Whether the view-mode `MorphingProfileHeader` must remain mounted in composition. */
    fun shouldKeepViewHeaderMounted(
        editing: Boolean,
        editProgress: Float,
    ): Boolean = !editing || safeProgress(editProgress) < 1f - MountedEpsilon
}
