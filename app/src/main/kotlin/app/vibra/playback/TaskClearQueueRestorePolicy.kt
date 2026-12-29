/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.playback

internal object TaskClearQueueRestorePolicy {
    fun shouldPreserveOnTaskClear(
        alreadyPendingRestore: Boolean,
        mediaItemCount: Int,
        isRestoreJobActive: Boolean,
        isRestoringPersistentState: Boolean,
        isHydratingRestoredQueue: Boolean,
        hasPersistedQueueOnDisk: Boolean,
    ): Boolean =
        alreadyPendingRestore ||
            mediaItemCount > 0 ||
            isRestoreJobActive ||
            isRestoringPersistentState ||
            isHydratingRestoredQueue ||
            hasPersistedQueueOnDisk

    fun shouldSkipCheckpoint(shouldRestorePersistedQueueOnBind: Boolean): Boolean =
        shouldRestorePersistedQueueOnBind

    fun shouldRestoreOnClientBind(
        shouldRestorePersistedQueueOnBind: Boolean,
        mediaItemCount: Int,
        hasCurrentMediaItem: Boolean,
        isAppClientBind: Boolean,
    ): Boolean {
        if (mediaItemCount > 0 && hasCurrentMediaItem) return false
        return shouldRestorePersistedQueueOnBind && isAppClientBind
    }
}
