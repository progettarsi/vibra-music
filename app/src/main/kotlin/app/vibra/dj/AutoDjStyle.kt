/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

/**
 * User-selectable mixing personality for Smart Crossfade (Auto DJ).
 *
 * Controls how aggressively [DjTransitionPlanner] chooses exit points, aligns incoming drops,
 * engages resonant sweeps / echo-freeze / outro looping / vinyl brake, and balances flow vs impact.
 */
enum class AutoDjStyle(val key: String) {
    /** Smooth, transparent blends preserving full intros/outros with gentle EQ and zero cuts. */
    SMOOTH("smooth"),

    /** Balanced club phrasing (4/8-bar), punchy bass swaps, audible sweeps & drop alignment. */
    DYNAMIC("dynamic"),

    /** High-energy party sets: early structural exits, dead-intro skips, drop-swaps & vinyl brake. */
    IMPACT("impact");

    companion object {
        val DEFAULT: AutoDjStyle = DYNAMIC

        fun fromPreferenceKey(raw: String?): AutoDjStyle =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: DEFAULT
    }
}
