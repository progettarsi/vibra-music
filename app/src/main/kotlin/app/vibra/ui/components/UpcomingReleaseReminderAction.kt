/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.vibra.canvas.UpcomingRelease
import app.vibra.upcoming.ReminderToggleResult
import app.vibra.upcoming.UpcomingReleaseReminderManager
import app.vibra.upcoming.UpcomingReleaseReminderStore
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import moe.rukamori.archivetune.R

@Stable
class UpcomingReleaseReminderController(
    val remindedIds: Set<String>,
    private val onToggle: (UpcomingRelease) -> Unit,
) {
    fun isReminded(releaseId: String): Boolean = releaseId in remindedIds

    fun toggle(release: UpcomingRelease) = onToggle(release)
}

/**
 * Remembers a lifecycle-aware controller for toggling local release-day reminders on
 * [UpcomingRelease] cards, handling Android 13+ notification permission requests and feedback.
 */
@Composable
fun rememberUpcomingReleaseReminderController(): UpcomingReleaseReminderController {
    val context = LocalContext.current
    val resources = LocalResources.current
    val toastHost = LocalVibraToastHost.current
    val locale = remember { Locale.getDefault() }

    LaunchedEffect(context) {
        UpcomingReleaseReminderStore.ensureLoaded(context)
    }

    val remindedIds by UpcomingReleaseReminderStore.remindedIds.collectAsStateWithLifecycle()
    var pendingRelease by remember { mutableStateOf<UpcomingRelease?>(null) }

    fun showToast(message: String) {
        if (toastHost != null) {
            toastHost.show(text = message)
        } else {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    fun applyToggle(release: UpcomingRelease) {
        when (val result = UpcomingReleaseReminderManager.toggle(context, release)) {
            is ReminderToggleResult.Scheduled -> {
                val formatted =
                    result.targetDate.format(
                        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale),
                    )
                showToast(resources.getString(R.string.vibra_upcoming_reminder_scheduled, formatted))
            }

            ReminderToggleResult.Cancelled -> {
                showToast(resources.getString(R.string.vibra_upcoming_reminder_removed))
            }

            ReminderToggleResult.Unavailable -> Unit
        }
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val target = pendingRelease
            pendingRelease = null
            if (granted && target != null) {
                applyToggle(target)
            } else if (!granted) {
                showToast(resources.getString(R.string.vibra_upcoming_reminder_permission_needed))
            }
        }

    return remember(remindedIds) {
        UpcomingReleaseReminderController(
            remindedIds = remindedIds,
            onToggle = { release ->
                val currentlyReminded = release.id in remindedIds
                if (currentlyReminded || UpcomingReleaseReminderManager.hasNotificationPermission(context)) {
                    applyToggle(release)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pendingRelease = release
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    applyToggle(release)
                }
            },
        )
    }
}
