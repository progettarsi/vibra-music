/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.MainActivity
import moe.rukamori.archivetune.playback.MusicService
import timber.log.Timber

/** Official VIBRA 4x2 home screen widget provider (rectangular 2:1, configurable surface). */
class VibraWidget4x2Provider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        widgetReceiverScope.launch {
            try {
                VibraWidgetUpdater.refreshAllWidgets(appContext, specific4x2Ids = appWidgetIds, specific2x2Ids = intArrayOf())
                requestLiveSyncIfServiceRunning(appContext)
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        widgetReceiverScope.launch {
            try {
                VibraWidgetUpdater.refreshAllWidgets(
                    appContext,
                    specific4x2Ids = intArrayOf(appWidgetId),
                    specific2x2Ids = intArrayOf(),
                )
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/** Official VIBRA 2x2 home screen widget provider (full-bleed square cover + exponential scrim). */
class VibraWidget2x2Provider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        widgetReceiverScope.launch {
            try {
                VibraWidgetUpdater.refreshAllWidgets(appContext, specific4x2Ids = intArrayOf(), specific2x2Ids = appWidgetIds)
                requestLiveSyncIfServiceRunning(appContext)
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        widgetReceiverScope.launch {
            try {
                VibraWidgetUpdater.refreshAllWidgets(
                    appContext,
                    specific4x2Ids = intArrayOf(),
                    specific2x2Ids = intArrayOf(appWidgetId),
                )
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/**
 * Handles direct Play/Pause/Prev/Next taps from widgets without opening the app UI.
 * Uses `ContextCompat.startForegroundService` so playback controls remain reliable on Android 12+.
 */
class VibraWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        val serviceAction =
            when (intent?.action) {
                ACTION_PLAY_PAUSE -> SERVICE_ACTION_PLAY_PAUSE
                ACTION_SKIP_NEXT -> SERVICE_ACTION_SKIP_NEXT
                ACTION_SKIP_PREV -> SERVICE_ACTION_SKIP_PREV
                else -> return
            }

        val serviceIntent = Intent(serviceAction).setClass(context, MusicService::class.java)
        val started =
            runCatching {
                ContextCompat.startForegroundService(context, serviceIntent)
                true
            }.onFailure { error ->
                Timber.tag("VibraWidget").w(error, "startForegroundService failed for %s", serviceAction)
            }.getOrDefault(false)

        if (!started) {
            runCatching {
                context.startActivity(
                    Intent(context, MainActivity::class.java).apply {
                        action = Intent.ACTION_MAIN
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    },
                )
            }
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "app.vibra.widget.ACTION_PLAY_PAUSE"
        const val ACTION_SKIP_NEXT = "app.vibra.widget.ACTION_SKIP_NEXT"
        const val ACTION_SKIP_PREV = "app.vibra.widget.ACTION_SKIP_PREV"

        private const val SERVICE_ACTION_PLAY_PAUSE = "moe.rukamori.archivetune.WIDGET_PLAY_PAUSE"
        private const val SERVICE_ACTION_SKIP_NEXT = "moe.rukamori.archivetune.WIDGET_SKIP_NEXT"
        private const val SERVICE_ACTION_SKIP_PREV = "moe.rukamori.archivetune.WIDGET_SKIP_PREV"
    }
}

private val widgetReceiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Peeks at an already-running [MusicService] (bind flags = 0, never cold-starts the service)
 * to sync live playback state into freshly added/updated widgets.
 */
private fun requestLiveSyncIfServiceRunning(context: Context) {
    val serviceIntent = Intent(context, MusicService::class.java)
    val connection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                binder: IBinder?,
            ) {
                (binder as? MusicService.MusicBinder)?.service?.updateWidget()
                runCatching { context.unbindService(this) }
            }

            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }
    runCatching {
        context.bindService(serviceIntent, connection, 0)
    }
}
