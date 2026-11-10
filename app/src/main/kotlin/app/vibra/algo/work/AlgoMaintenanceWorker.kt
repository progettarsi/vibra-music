/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.vibra.algo.AlgoEngine
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

/**
 * The slow chores, once a day while the phone has power and a connection: forget old signals,
 * trim the reserve of candidates, and collect a few more tags. Nothing here is needed for the
 * engine to react; reacting happens as the music plays.
 */
class AlgoMaintenanceWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val engine = EntryPointAccessors.fromApplication(applicationContext, AlgoEntryPoint::class.java).algoEngine()
        if (engine.active) engine.maintain()
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "vibra-algo-maintenance"

        fun schedule(context: Context) {
            val constraints =
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build()
            val request =
                PeriodicWorkRequestBuilder<AlgoMaintenanceWorker>(24, TimeUnit.HOURS, 4, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AlgoEntryPoint {
    fun algoEngine(): AlgoEngine
}
