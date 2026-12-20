/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Pins the incoming cover URL spun by Deck B across AutoDJ teardown so a late cover upgrade
 * (e.g. `SongCovers` or `MetadataEnrichmentRegistry` completing after Deck B started spinning)
 * never flashes the still cover before the incoming video or Canvas becomes opaque.
 */
@Stable
internal class AutoDjCoverPinState {
    var pinnedMediaId by mutableStateOf<String?>(null)
        private set
    var pinnedUrl by mutableStateOf<String?>(null)
        private set

    fun pin(
        mediaId: String,
        url: String,
    ) {
        if (mediaId.isBlank() || url.isBlank()) return
        if (pinnedMediaId == mediaId && pinnedUrl == url) return
        pinnedMediaId = mediaId
        pinnedUrl = url
    }

    fun clear() {
        if (pinnedMediaId == null && pinnedUrl == null) return
        pinnedMediaId = null
        pinnedUrl = null
    }

    fun resolve(
        currentMediaId: String,
        resolvedUrl: String?,
        activeTransitionMediaId: String? = null,
        activeTransitionUrl: String? = null,
    ): String? {
        if (activeTransitionMediaId == currentMediaId && !activeTransitionUrl.isNullOrBlank()) {
            return activeTransitionUrl
        }
        if (pinnedMediaId == currentMediaId && !pinnedUrl.isNullOrBlank()) {
            return pinnedUrl
        }
        return resolvedUrl
    }

    fun shouldClearOnTrackChange(
        currentMediaId: String,
        transitionVisible: Boolean,
    ): Boolean = !transitionVisible && pinnedMediaId != null && pinnedMediaId != currentMediaId

    fun hasPendingUpgrade(
        currentMediaId: String,
        resolvedUrl: String?,
    ): Boolean =
        pinnedMediaId == currentMediaId &&
            !pinnedUrl.isNullOrBlank() &&
            !resolvedUrl.isNullOrBlank() &&
            pinnedUrl != resolvedUrl
}
