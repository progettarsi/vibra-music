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
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.MainActivity
import moe.rukamori.archivetune.playback.MusicService
import timber.log.Timber

class VibraWidget4x4Provider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val result = goAsync()
        val app = context.applicationContext
        widgetReceiverScope.launch {
            try {
                withTimeoutOrNull(RECEIVER_ASYNC_TIMEOUT_MS) {
                    VibraWidgetUpdater.refreshAllWidgets(app, intArrayOf(), intArrayOf(), appWidgetIds)
                    requestLiveSyncIfServiceRunning(app)
                }
            } finally {
                result.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        onUpdate(context, manager, intArrayOf(id))

    override fun onDisabled(context: Context) {
        QueueWidget.current = WidgetQueue()
        VibraWidgetUpdater.stopProgress()
    }
}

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
                val completed =
                    withTimeoutOrNull(RECEIVER_ASYNC_TIMEOUT_MS) {
                        VibraWidgetUpdater.refreshAllWidgets(
                            appContext,
                            specific4x2Ids = appWidgetIds,
                            specific2x2Ids = intArrayOf(),
                        )
                        requestLiveSyncIfServiceRunning(appContext)
                        true
                    }
                if (completed == null) {
                    Timber.tag("VibraWidget").w("4x2 onUpdate timed out after %dms", RECEIVER_ASYNC_TIMEOUT_MS)
                }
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
                val completed =
                    withTimeoutOrNull(RECEIVER_ASYNC_TIMEOUT_MS) {
                        VibraWidgetUpdater.refreshAllWidgets(
                            appContext,
                            specific4x2Ids = intArrayOf(appWidgetId),
                            specific2x2Ids = intArrayOf(),
                        )
                        true
                    }
                if (completed == null) {
                    Timber.tag("VibraWidget").w("4x2 onAppWidgetOptionsChanged timed out after %dms", RECEIVER_ASYNC_TIMEOUT_MS)
                }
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
                val completed =
                    withTimeoutOrNull(RECEIVER_ASYNC_TIMEOUT_MS) {
                        VibraWidgetUpdater.refreshAllWidgets(
                            appContext,
                            specific4x2Ids = intArrayOf(),
                            specific2x2Ids = appWidgetIds,
                        )
                        requestLiveSyncIfServiceRunning(appContext)
                        true
                    }
                if (completed == null) {
                    Timber.tag("VibraWidget").w("2x2 onUpdate timed out after %dms", RECEIVER_ASYNC_TIMEOUT_MS)
                }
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
                val completed =
                    withTimeoutOrNull(RECEIVER_ASYNC_TIMEOUT_MS) {
                        VibraWidgetUpdater.refreshAllWidgets(
                            appContext,
                            specific4x2Ids = intArrayOf(),
                            specific2x2Ids = intArrayOf(appWidgetId),
                        )
                        true
                    }
                if (completed == null) {
                    Timber.tag("VibraWidget").w("2x2 onAppWidgetOptionsChanged timed out after %dms", RECEIVER_ASYNC_TIMEOUT_MS)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/** Official VIBRA adaptive Quick Picks speed-dial home screen widget provider. */
class VibraQuickPicksWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        widgetReceiverScope.launch {
            try {
                val completed =
                    withTimeoutOrNull(RECEIVER_ASYNC_TIMEOUT_MS) {
                        VibraQuickPicksWidgetUpdater.refreshWidgets(
                            context = appContext,
                            specificIds = appWidgetIds,
                        )
                        true
                    }
                if (completed == null) {
                    Timber.tag("VibraWidget").w("QuickPicks onUpdate timed out after %dms", RECEIVER_ASYNC_TIMEOUT_MS)
                }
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
                val completed =
                    withTimeoutOrNull(RECEIVER_ASYNC_TIMEOUT_MS) {
                        VibraQuickPicksWidgetUpdater.refreshWidgets(
                            context = appContext,
                            specificIds = intArrayOf(appWidgetId),
                        )
                        true
                    }
                if (completed == null) {
                    Timber.tag("VibraWidget").w(
                        "QuickPicks onAppWidgetOptionsChanged timed out after %dms",
                        RECEIVER_ASYNC_TIMEOUT_MS,
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/**
 * Handles direct Play/Pause/Prev/Next and Quick Picks speed-dial taps from widgets without
 * opening the app UI. Uses `ContextCompat.startForegroundService` so playback controls remain
 * reliable on Android 12+, with a clean fallback to [MainActivity] when restricted.
 */
class VibraWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        val action = intent?.action ?: return
        if (action == QueueWidget.ACTION) {
            val result = goAsync()
            val app = context.applicationContext
            widgetReceiverScope.launch {
                try {
                    requestLiveSyncIfServiceRunning(app) { service ->
                        QueueWidget.select(service.player, intent.getIntExtra(QueueWidget.INDEX, -1), intent.getStringExtra(QueueWidget.ID))
                    }
                } finally {
                    result.finish()
                }
            }
            return
        }
        if (action == ACTION_QUICK_PICKS_REFRESH) {
            val pendingResult = goAsync()
            val appContext = context.applicationContext
            widgetReceiverScope.launch {
                try {
                    val completed =
                        withTimeoutOrNull(RECEIVER_ASYNC_TIMEOUT_MS) {
                            VibraQuickPicksWidgetUpdater.refreshWidgets(
                                context = appContext,
                                forceReloadPool = true,
                                rotate = true,
                            )
                            true
                        }
                    if (completed == null) {
                        Timber.tag("VibraWidget").w(
                            "QuickPicks ACTION_QUICK_PICKS_REFRESH timed out after %dms",
                            RECEIVER_ASYNC_TIMEOUT_MS,
                        )
                    }
                } finally {
                    pendingResult.finish()
                }
            }
            return
        }

        val serviceAction =
            when (action) {
                ACTION_PLAY_PAUSE -> SERVICE_ACTION_PLAY_PAUSE
                ACTION_SKIP_NEXT -> SERVICE_ACTION_SKIP_NEXT
                ACTION_SKIP_PREV -> SERVICE_ACTION_SKIP_PREV
                ACTION_QUICK_PICKS_PLAY -> SERVICE_ACTION_PLAY_QUICK_PICK
                ACTION_QUICK_PICKS_SHUFFLE -> SERVICE_ACTION_PLAY_QUICK_PICKS_SHUFFLE
                else -> return
            }

        val serviceIntent =
            Intent(serviceAction).setClass(context, MusicService::class.java).apply {
                if (action == ACTION_QUICK_PICKS_PLAY) {
                    copyWhitelistedQuickPickExtrasFrom(intent)
                }
            }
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
                        this.action = Intent.ACTION_MAIN
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        if (action == ACTION_QUICK_PICKS_PLAY || action == ACTION_QUICK_PICKS_SHUFFLE) {
                            putExtra(MainActivity.EXTRA_WIDGET_SERVICE_ACTION, serviceAction)
                            if (action == ACTION_QUICK_PICKS_PLAY) {
                                copyWhitelistedQuickPickExtrasFrom(intent)
                            }
                        }
                    },
                )
            }
        }
    }

    private fun Intent.copyWhitelistedQuickPickExtrasFrom(source: Intent) {
        source.getStringExtra(EXTRA_SONG_ID)?.let { putExtra(EXTRA_SONG_ID, it) }
        source.getStringExtra(EXTRA_SONG_TITLE)?.let { putExtra(EXTRA_SONG_TITLE, it) }
        source.getStringExtra(EXTRA_SONG_ARTIST)?.let { putExtra(EXTRA_SONG_ARTIST, it) }
        source.getStringExtra(EXTRA_SONG_ARTWORK_URL)?.let { putExtra(EXTRA_SONG_ARTWORK_URL, it) }
        source.getStringExtra(EXTRA_SONG_ALBUM_ID)?.let { putExtra(EXTRA_SONG_ALBUM_ID, it) }
        source.getStringExtra(EXTRA_SONG_ALBUM_TITLE)?.let { putExtra(EXTRA_SONG_ALBUM_TITLE, it) }
        if (source.hasExtra(EXTRA_SONG_DURATION_SEC)) {
            putExtra(EXTRA_SONG_DURATION_SEC, source.getIntExtra(EXTRA_SONG_DURATION_SEC, -1))
        }
        if (source.hasExtra(EXTRA_SONG_EXPLICIT)) {
            putExtra(EXTRA_SONG_EXPLICIT, source.getBooleanExtra(EXTRA_SONG_EXPLICIT, false))
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "app.vibra.widget.ACTION_PLAY_PAUSE"
        const val ACTION_SKIP_NEXT = "app.vibra.widget.ACTION_SKIP_NEXT"
        const val ACTION_SKIP_PREV = "app.vibra.widget.ACTION_SKIP_PREV"
        const val ACTION_QUICK_PICKS_PLAY = "app.vibra.widget.ACTION_QUICK_PICKS_PLAY"
        const val ACTION_QUICK_PICKS_SHUFFLE = "app.vibra.widget.ACTION_QUICK_PICKS_SHUFFLE"
        const val ACTION_QUICK_PICKS_REFRESH = "app.vibra.widget.ACTION_QUICK_PICKS_REFRESH"

        const val EXTRA_SONG_ID = "app.vibra.widget.extra.SONG_ID"
        const val EXTRA_SONG_TITLE = "app.vibra.widget.extra.SONG_TITLE"
        const val EXTRA_SONG_ARTIST = "app.vibra.widget.extra.SONG_ARTIST"
        const val EXTRA_SONG_ARTWORK_URL = "app.vibra.widget.extra.SONG_ARTWORK_URL"
        const val EXTRA_SONG_ALBUM_ID = "app.vibra.widget.extra.SONG_ALBUM_ID"
        const val EXTRA_SONG_ALBUM_TITLE = "app.vibra.widget.extra.SONG_ALBUM_TITLE"
        const val EXTRA_SONG_DURATION_SEC = "app.vibra.widget.extra.SONG_DURATION_SEC"
        const val EXTRA_SONG_EXPLICIT = "app.vibra.widget.extra.SONG_EXPLICIT"

        const val SERVICE_ACTION_PLAY_QUICK_PICK = "moe.rukamori.archivetune.WIDGET_PLAY_QUICK_PICK"
        const val SERVICE_ACTION_PLAY_QUICK_PICKS_SHUFFLE = "moe.rukamori.archivetune.WIDGET_PLAY_QUICK_PICKS_SHUFFLE"

        private const val SERVICE_ACTION_PLAY_PAUSE = "moe.rukamori.archivetune.WIDGET_PLAY_PAUSE"
        private const val SERVICE_ACTION_SKIP_NEXT = "moe.rukamori.archivetune.WIDGET_SKIP_NEXT"
        private const val SERVICE_ACTION_SKIP_PREV = "moe.rukamori.archivetune.WIDGET_SKIP_PREV"
    }
}

private const val RECEIVER_ASYNC_TIMEOUT_MS = 5_000L
private const val LIVE_SYNC_BIND_TIMEOUT_MS = 1_500L

private val widgetReceiverExceptionHandler =
    CoroutineExceptionHandler { _, throwable ->
        if (throwable !is CancellationException) {
            Timber.tag("VibraWidget").w(throwable, "Widget broadcast receiver task failed")
        }
    }

private val widgetReceiverScope =
    CoroutineScope(SupervisorJob() + Dispatchers.IO + widgetReceiverExceptionHandler)

/**
 * Peeks at an already-running [MusicService] (bind flags = 0, never cold-starts the service)
 * to sync live playback state into freshly added/updated widgets.
 */
private suspend fun requestLiveSyncIfServiceRunning(
    context: Context,
    beforeSync: (MusicService) -> Unit = {},
) {
    val serviceIntent = Intent(context, MusicService::class.java)
    requestLiveSyncWithService(
        isServiceActive = { VibraWidgetUpdater.isServiceActive },
        bind = { connection -> context.bindService(serviceIntent, connection, 0) },
        unbind = { connection -> context.unbindService(connection) },
        onConnected = { binder -> (binder as? MusicService.MusicBinder)?.service?.apply { beforeSync(this); updateWidget() } },
    )
}

internal suspend fun requestLiveSyncWithService(
    isServiceActive: () -> Boolean,
    bind: (ServiceConnection) -> Boolean,
    unbind: (ServiceConnection) -> Unit,
    onConnected: (IBinder?) -> Unit,
    timeoutMs: Long = LIVE_SYNC_BIND_TIMEOUT_MS,
) {
    if (!isServiceActive()) return
    val unbound = AtomicBoolean(false)
    val done = CompletableDeferred<Unit>()
    val connection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                binder: IBinder?,
            ) {
                if (!unbound.get()) {
                    runCatching { onConnected(binder) }
                }
                done.complete(Unit)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                done.complete(Unit)
            }

            override fun onBindingDied(name: ComponentName?) {
                done.complete(Unit)
            }

            override fun onNullBinding(name: ComponentName?) {
                done.complete(Unit)
            }
        }

    fun unbindOnce() {
        if (unbound.compareAndSet(false, true)) {
            runCatching { unbind(connection) }
        }
    }

    try {
        val bound =
            runCatching { bind(connection) }
                .onFailure { error ->
                    Timber.tag("VibraWidget").w(error, "bindService failed during widget live sync")
                }.getOrDefault(false)
        if (!bound) return
        withTimeoutOrNull(timeoutMs) {
            done.await()
        }
    } finally {
        unbindOnce()
    }
}
