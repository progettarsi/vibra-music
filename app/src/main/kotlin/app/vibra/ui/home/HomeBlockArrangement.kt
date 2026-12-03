/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

/**
 * Pure post-ranking arrangement pass for the vertical Vibra Home feed.
 *
 * Preserves algorithmic score order as closely as possible while preventing visual fatigue:
 * 1. Applies a universal cooldown ([minFamilyGap]) so blocks of the same [visualFamilyOf]
 *    do not repeat back-to-back or at short vertical distance when another visual family is
 *    available within [lookahead].
 * 2. Avoids more than [maxConsecutiveDenseGrids] dense cover-grid blocks in a row when a
 *    lighter or functional block (spotlight, similar anchor, artist orbit, songs,
 *    featured songs, duo split, mix grid) is available within [lookahead].
 */
internal fun <T> arrangeHomeModules(
    ordered: List<T>,
    visualFamilyOf: (T) -> Int,
    isDenseGrid: (T) -> Boolean,
    lookahead: Int = 8,
    maxConsecutiveDenseGrids: Int = 2,
    minFamilyGap: Int = 2,
): List<T> {
    if (ordered.size <= 1) return ordered
    val effectiveGap = minFamilyGap.coerceAtLeast(1)
    val result = ordered.toMutableList()
    var consecutiveDense = if (isDenseGrid(result[0])) 1 else 0

    for (i in 1 until result.size) {
        val prevFamily = visualFamilyOf(result[i - 1])
        val recentStart = (i - effectiveGap).coerceAtLeast(0)
        val recentFamilies = HashSet<Int>(effectiveGap)
        for (k in recentStart until i) {
            recentFamilies.add(visualFamilyOf(result[k]))
        }

        val current = result[i]
        val currentFamily = visualFamilyOf(current)
        val violatesImmediate = currentFamily == prevFamily
        val violatesCooldown = currentFamily in recentFamilies
        val tooManyDense = isDenseGrid(current) && consecutiveDense >= maxConsecutiveDenseGrids

        if (violatesCooldown || tooManyDense) {
            val end = minOf(result.size, i + 1 + lookahead)
            val range = (i + 1) until end

            // 1. Best swap: respects full cooldown AND dense-grid cap.
            val idealSwap =
                range.firstOrNull { j ->
                    val candidate = result[j]
                    visualFamilyOf(candidate) !in recentFamilies &&
                        (!tooManyDense || !isDenseGrid(candidate))
                }
            // 2. Graceful fallback when pool variety is tight: avoid immediate adjacency + dense cap.
            val nonAdjacentAndLight =
                if (idealSwap == null && (violatesImmediate || tooManyDense)) {
                    range.firstOrNull { j ->
                        val candidate = result[j]
                        visualFamilyOf(candidate) != prevFamily &&
                            (!tooManyDense || !isDenseGrid(candidate))
                    }
                } else {
                    null
                }
            // 3. Relax dense cap if needed to respect full cooldown.
            val cooldownOnly =
                if (idealSwap == null && nonAdjacentAndLight == null && violatesCooldown) {
                    range.firstOrNull { j ->
                        visualFamilyOf(result[j]) !in recentFamilies
                    }
                } else {
                    null
                }
            // 4. Final fallback: at least break back-to-back identical blocks.
            val nonAdjacentOnly =
                if (idealSwap == null && nonAdjacentAndLight == null && cooldownOnly == null && violatesImmediate) {
                    range.firstOrNull { j ->
                        visualFamilyOf(result[j]) != prevFamily
                    }
                } else {
                    null
                }

            val swapIdx = idealSwap ?: nonAdjacentAndLight ?: cooldownOnly ?: nonAdjacentOnly
            if (swapIdx != null) {
                val tmp = result[i]
                result[i] = result[swapIdx]
                result[swapIdx] = tmp
            }
        }

        consecutiveDense = if (isDenseGrid(result[i])) consecutiveDense + 1 else 0
    }

    return result
}
