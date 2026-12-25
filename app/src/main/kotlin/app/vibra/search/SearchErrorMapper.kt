/*
 * Vibra (2026) — maps InnerTube search exceptions to localized user-facing messages and structured diagnostics.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import androidx.annotation.StringRes
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.InnerTubeErrorCategory
import moe.rukamori.archivetune.innertube.classifyInnerTubeError

@StringRes
fun searchErrorMessageRes(error: Throwable?): Int {
    if (error == null) return R.string.error_no_internet
    return when (error.classifyInnerTubeError().category) {
        InnerTubeErrorCategory.OFFLINE -> R.string.error_no_internet
        InnerTubeErrorCategory.RATE_LIMITED_429 -> R.string.vibra_search_error_rate_limited
        InnerTubeErrorCategory.FORBIDDEN_403 -> R.string.vibra_search_error_blocked
        InnerTubeErrorCategory.PARSING -> R.string.vibra_search_error_parsing
        InnerTubeErrorCategory.HTTP_OTHER,
        InnerTubeErrorCategory.UNKNOWN,
        -> R.string.error_unknown
    }
}
