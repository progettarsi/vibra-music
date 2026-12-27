/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskClearQueueRestorePolicyTest {
    @Test
    fun preserveOnTaskClearWhenAnyQueueOrDiskSnapshotExists() {
        assertTrue(
            TaskClearQueueRestorePolicy.shouldPreserveOnTaskClear(
                alreadyPendingRestore = false,
                mediaItemCount = 3,
                isRestoreJobActive = false,
                isRestoringPersistentState = false,
                isHydratingRestoredQueue = false,
                hasPersistedQueueOnDisk = false,
            ),
        )
        assertTrue(
            TaskClearQueueRestorePolicy.shouldPreserveOnTaskClear(
                alreadyPendingRestore = false,
                mediaItemCount = 0,
                isRestoreJobActive = false,
                isRestoringPersistentState = false,
                isHydratingRestoredQueue = false,
                hasPersistedQueueOnDisk = true,
            ),
        )
        assertTrue(
            TaskClearQueueRestorePolicy.shouldPreserveOnTaskClear(
                alreadyPendingRestore = true,
                mediaItemCount = 0,
                isRestoreJobActive = false,
                isRestoringPersistentState = false,
                isHydratingRestoredQueue = false,
                hasPersistedQueueOnDisk = false,
            ),
        )
        assertFalse(
            TaskClearQueueRestorePolicy.shouldPreserveOnTaskClear(
                alreadyPendingRestore = false,
                mediaItemCount = 0,
                isRestoreJobActive = false,
                isRestoringPersistentState = false,
                isHydratingRestoredQueue = false,
                hasPersistedQueueOnDisk = false,
            ),
        )
    }

    @Test
    fun skipsCheckpointWhilePendingTaskClearRestore() {
        assertTrue(TaskClearQueueRestorePolicy.shouldSkipCheckpoint(true))
        assertFalse(TaskClearQueueRestorePolicy.shouldSkipCheckpoint(false))
    }

    @Test
    fun restoresOnlyOnEmptyAppClientBindWhenFlagIsSet() {
        assertTrue(
            TaskClearQueueRestorePolicy.shouldRestoreOnClientBind(
                shouldRestorePersistedQueueOnBind = true,
                mediaItemCount = 0,
                hasCurrentMediaItem = false,
                isAppClientBind = true,
            ),
        )
        assertFalse(
            TaskClearQueueRestorePolicy.shouldRestoreOnClientBind(
                shouldRestorePersistedQueueOnBind = true,
                mediaItemCount = 0,
                hasCurrentMediaItem = false,
                isAppClientBind = false,
            ),
        )
        assertFalse(
            TaskClearQueueRestorePolicy.shouldRestoreOnClientBind(
                shouldRestorePersistedQueueOnBind = true,
                mediaItemCount = 2,
                hasCurrentMediaItem = true,
                isAppClientBind = true,
            ),
        )
        assertFalse(
            TaskClearQueueRestorePolicy.shouldRestoreOnClientBind(
                shouldRestorePersistedQueueOnBind = false,
                mediaItemCount = 0,
                hasCurrentMediaItem = false,
                isAppClientBind = true,
            ),
        )
    }
}
