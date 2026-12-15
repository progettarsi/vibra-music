/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.upcoming

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.vibra.canvas.UpcomingRelease
import app.vibra.canvas.UpcomingReleaseKind
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.MainActivity
import moe.rukamori.archivetune.R

/**
 * Pure date/delay computation for upcoming release reminders.
 * Fires at 09:00 local time on the release date (or the 1st of the announced month when only a
 * month is known).
 */
object UpcomingReleaseReminderTiming {
    private val ReminderTime: LocalTime = LocalTime.of(9, 0)

    fun targetDateFor(release: UpcomingRelease): LocalDate? =
        release.releaseDate ?: release.releaseYearMonth?.atDay(1)

    fun computeDelayMillis(
        targetDate: LocalDate,
        now: ZonedDateTime = ZonedDateTime.now(),
        zoneId: ZoneId = now.zone,
    ): Long {
        val triggerAt = targetDate.atTime(ReminderTime).atZone(zoneId)
        val delay = Duration.between(now, triggerAt).toMillis()
        return delay.coerceAtLeast(0L)
    }
}

@Serializable
data class SavedUpcomingReminder(
    val releaseId: String,
    val title: String,
    val artistName: String,
    val kind: String,
    val targetDateIso: String,
    val externalUrl: String? = null,
)

sealed interface ReminderToggleResult {
    data class Scheduled(val targetDate: LocalDate) : ReminderToggleResult
    data object Cancelled : ReminderToggleResult
    data object Unavailable : ReminderToggleResult
}

/**
 * SharedPreferences-backed store of active release reminders with a reactive [remindedIds] flow.
 * Automatically prunes reminders whose target date is strictly in the past.
 */
object UpcomingReleaseReminderStore {
    private const val PREFS_NAME = "vibra_upcoming_release_reminders"
    private const val KEY_ITEMS = "reminders_v1"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()

    @Volatile
    private var loaded = false

    private val entries = LinkedHashMap<String, SavedUpcomingReminder>()
    private val _remindedIds = MutableStateFlow<Set<String>>(emptySet())
    val remindedIds: StateFlow<Set<String>> = _remindedIds.asStateFlow()

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_ITEMS, null)
            val today = LocalDate.now()
            val parsed =
                raw?.let {
                    runCatching { json.decodeFromString<List<SavedUpcomingReminder>>(it) }.getOrNull()
                }.orEmpty()
            var pruned = false
            for (item in parsed) {
                val date = runCatching { LocalDate.parse(item.targetDateIso) }.getOrNull()
                if (date != null && !date.isBefore(today)) {
                    entries[item.releaseId] = item
                } else {
                    pruned = true
                }
            }
            loaded = true
            _remindedIds.value = entries.keys.toSet()
            if (pruned) {
                persistLocked(context)
            }
        }
    }

    fun isReminded(
        context: Context,
        releaseId: String,
    ): Boolean {
        ensureLoaded(context)
        return synchronized(lock) { releaseId in entries }
    }

    fun put(
        context: Context,
        reminder: SavedUpcomingReminder,
    ) {
        ensureLoaded(context)
        synchronized(lock) {
            entries[reminder.releaseId] = reminder
            _remindedIds.value = entries.keys.toSet()
            persistLocked(context)
        }
    }

    fun remove(
        context: Context,
        releaseId: String,
    ) {
        ensureLoaded(context)
        synchronized(lock) {
            if (entries.remove(releaseId) != null) {
                _remindedIds.value = entries.keys.toSet()
                persistLocked(context)
            }
        }
    }

    private fun persistLocked(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val encoded = runCatching { json.encodeToString(entries.values.toList()) }.getOrNull() ?: return
        prefs.edit().putString(KEY_ITEMS, encoded).apply()
    }
}

/**
 * Schedules and cancels local WorkManager notifications for announced upcoming releases.
 */
object UpcomingReleaseReminderManager {
    const val CHANNEL_ID = "vibra_upcoming_release_reminders"
    private const val WORK_PREFIX = "vibra_upcoming_reminder_"

    fun toggle(
        context: Context,
        release: UpcomingRelease,
    ): ReminderToggleResult {
        val appContext = context.applicationContext
        UpcomingReleaseReminderStore.ensureLoaded(appContext)
        return if (UpcomingReleaseReminderStore.isReminded(appContext, release.id)) {
            cancel(appContext, release.id)
            ReminderToggleResult.Cancelled
        } else {
            schedule(appContext, release)
        }
    }

    fun schedule(
        context: Context,
        release: UpcomingRelease,
    ): ReminderToggleResult {
        val appContext = context.applicationContext
        val targetDate = UpcomingReleaseReminderTiming.targetDateFor(release) ?: return ReminderToggleResult.Unavailable
        val delayMs = UpcomingReleaseReminderTiming.computeDelayMillis(targetDate)

        ensureNotificationChannel(appContext)

        val request =
            OneTimeWorkRequestBuilder<UpcomingReleaseReminderWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setInputData(
                    workDataOf(
                        UpcomingReleaseReminderWorker.KEY_RELEASE_ID to release.id,
                        UpcomingReleaseReminderWorker.KEY_TITLE to release.title,
                        UpcomingReleaseReminderWorker.KEY_ARTIST_NAME to release.artistName,
                        UpcomingReleaseReminderWorker.KEY_KIND to release.kind.name,
                        UpcomingReleaseReminderWorker.KEY_EXTERNAL_URL to release.externalUrl,
                    ),
                ).addTag(WORK_PREFIX)
                .build()

        WorkManager.getInstance(appContext).enqueueUniqueWork(
            workName(release.id),
            ExistingWorkPolicy.REPLACE,
            request,
        )

        UpcomingReleaseReminderStore.put(
            appContext,
            SavedUpcomingReminder(
                releaseId = release.id,
                title = release.title,
                artistName = release.artistName,
                kind = release.kind.name,
                targetDateIso = targetDate.toString(),
                externalUrl = release.externalUrl,
            ),
        )
        return ReminderToggleResult.Scheduled(targetDate)
    }

    fun cancel(
        context: Context,
        releaseId: String,
    ) {
        val appContext = context.applicationContext
        WorkManager.getInstance(appContext).cancelUniqueWork(workName(releaseId))
        UpcomingReleaseReminderStore.remove(appContext, releaseId)
    }

    fun hasNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    fun ensureNotificationChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.vibra_upcoming_reminder_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.vibra_upcoming_reminder_channel_desc)
                setShowBadge(true)
            }
        manager.createNotificationChannel(channel)
    }

    private fun workName(releaseId: String): String = "$WORK_PREFIX$releaseId"
}

class UpcomingReleaseReminderWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val releaseId = inputData.getString(KEY_RELEASE_ID) ?: return Result.success()
        val title = inputData.getString(KEY_TITLE)?.takeIf { it.isNotBlank() } ?: return Result.success()
        val artistName = inputData.getString(KEY_ARTIST_NAME).orEmpty()
        val kind =
            inputData.getString(KEY_KIND)
                ?.let { raw -> UpcomingReleaseKind.entries.firstOrNull { it.name == raw } }
                ?: UpcomingReleaseKind.ALBUM
        val externalUrl = inputData.getString(KEY_EXTERNAL_URL)?.takeIf { it.startsWith("https://") }

        UpcomingReleaseReminderStore.remove(applicationContext, releaseId)

        if (!UpcomingReleaseReminderManager.hasNotificationPermission(applicationContext)) {
            return Result.success()
        }

        UpcomingReleaseReminderManager.ensureNotificationChannel(applicationContext)

        val kindLabel =
            when (kind) {
                UpcomingReleaseKind.ALBUM -> applicationContext.getString(R.string.vibra_artist_upcoming_album)
                UpcomingReleaseKind.EP -> applicationContext.getString(R.string.ep)
                UpcomingReleaseKind.SINGLE -> applicationContext.getString(R.string.release_type_single)
            }
        val contentTitle = applicationContext.getString(R.string.vibra_upcoming_reminder_notif_title, title)
        val contentText =
            if (artistName.isNotBlank()) {
                applicationContext.getString(R.string.vibra_upcoming_reminder_notif_body, artistName, kindLabel)
            } else {
                kindLabel
            }

        val tapIntent =
            if (externalUrl != null) {
                Intent(Intent.ACTION_VIEW, Uri.parse(externalUrl))
            } else {
                Intent(applicationContext, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
            }
        val pendingIntent =
            PendingIntent.getActivity(
                applicationContext,
                releaseId.hashCode(),
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val notification =
            NotificationCompat.Builder(applicationContext, UpcomingReleaseReminderManager.CHANNEL_ID)
                .setSmallIcon(R.drawable.small_icon)
                .setContentTitle(contentTitle)
                .setContentText(contentText)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .build()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            runCatching {
                NotificationManagerCompat.from(applicationContext).notify(releaseId.hashCode(), notification)
            }
        }
        return Result.success()
    }

    companion object {
        const val KEY_RELEASE_ID = "release_id"
        const val KEY_TITLE = "title"
        const val KEY_ARTIST_NAME = "artist_name"
        const val KEY_KIND = "kind"
        const val KEY_EXTERNAL_URL = "external_url"
    }
}
