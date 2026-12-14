/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

internal const val SPOTIFY_SYNC_WORK_IMMEDIATE = "vibra-spotify-sync-immediate"
internal const val SPOTIFY_SYNC_WORK_CONTINUATION = "vibra-spotify-sync-continuation"
internal const val SPOTIFY_SYNC_WORK_COOLDOWN = "vibra-spotify-sync-cooldown"
internal const val SPOTIFY_SYNC_WORK_PERIODIC = "vibra-spotify-sync-periodic"
private const val KEY_FORCE_FULL = "force_full"

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SpotifySyncWorkerEntryPoint {
    fun spotifySyncRepository(): SpotifySyncRepository
}

/**
 * WorkManager worker for background bilateral Spotify synchronization.
 * Uses [EntryPointAccessors] (matching [app.vibra.library.LibraryMutationWorker]) and relies on
 * [SpotifySyncEngine]'s 5-minute soft time budget + continuation scheduling so large libraries
 * never hit WorkManager's 10-minute OS termination limit.
 */
class SpotifySyncWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val repo =
            EntryPointAccessors
                .fromApplication(applicationContext, SpotifySyncWorkerEntryPoint::class.java)
                .spotifySyncRepository()
        val forceFull = inputData.getBoolean(KEY_FORCE_FULL, false)
        // Repository handles cooldown & continuation scheduling in one single place to avoid double enqueues.
        val status = repo.runSyncFromWorker(forceFull = forceFull)
        return if (status == SpotifySyncRepository.WorkerRunStatus.RETRY && runAttemptCount < 4) {
            Result.retry()
        } else {
            Result.success()
        }
    }
}

private fun connectedConstraints(requireBatteryNotLow: Boolean = false): Constraints =
    Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(requireBatteryNotLow)
        .build()

internal fun scheduleSpotifyImmediateSync(
    context: Context,
    forceFull: Boolean = false,
) {
    WorkManager.getInstance(context).enqueueUniqueWork(
        SPOTIFY_SYNC_WORK_IMMEDIATE,
        ExistingWorkPolicy.APPEND_OR_REPLACE,
        OneTimeWorkRequestBuilder<SpotifySyncWorker>()
            .setConstraints(connectedConstraints())
            .setInputData(workDataOf(KEY_FORCE_FULL to forceFull))
            .build(),
    )
}

internal fun scheduleSpotifyContinuation(context: Context) {
    WorkManager.getInstance(context).enqueueUniqueWork(
        SPOTIFY_SYNC_WORK_CONTINUATION,
        ExistingWorkPolicy.REPLACE,
        OneTimeWorkRequestBuilder<SpotifySyncWorker>()
            .setConstraints(connectedConstraints())
            .setInitialDelay(5, TimeUnit.SECONDS)
            .build(),
    )
}

internal fun scheduleSpotifyCooldownWakeup(
    context: Context,
    delayMs: Long,
) {
    WorkManager.getInstance(context).enqueueUniqueWork(
        SPOTIFY_SYNC_WORK_COOLDOWN,
        ExistingWorkPolicy.REPLACE,
        OneTimeWorkRequestBuilder<SpotifySyncWorker>()
            .setConstraints(connectedConstraints())
            .setInitialDelay(delayMs.coerceAtLeast(15_000L), TimeUnit.MILLISECONDS)
            .build(),
    )
}

internal fun scheduleSpotifyPeriodicSync(context: Context) {
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        SPOTIFY_SYNC_WORK_PERIODIC,
        ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<SpotifySyncWorker>(2, TimeUnit.HOURS)
            .setConstraints(connectedConstraints(requireBatteryNotLow = true))
            .build(),
    )
}

internal fun cancelAllSpotifyWork(context: Context) {
    val wm = WorkManager.getInstance(context)
    wm.cancelUniqueWork(SPOTIFY_SYNC_WORK_IMMEDIATE)
    wm.cancelUniqueWork(SPOTIFY_SYNC_WORK_CONTINUATION)
    wm.cancelUniqueWork(SPOTIFY_SYNC_WORK_COOLDOWN)
    wm.cancelUniqueWork(SPOTIFY_SYNC_WORK_PERIODIC)
}
