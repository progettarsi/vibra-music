/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dedicated atomic disk store (`filesDir/dj_preferences_v1.dat`) for [DjListeningPreferenceModel].
 *
 * Keeps all Auto DJ preference telemetry completely off the `settings` DataStore and off the Main
 * Thread: reads are served lock-free from a `@Volatile` immutable snapshot, while writes are
 * debounced and flushed atomically on `Dispatchers.IO`.
 */
class DjPreferenceStore(
    private val file: File,
    private val ioScope: CoroutineScope,
) {
    constructor(context: Context, ioScope: CoroutineScope) : this(
        file = File(context.applicationContext.filesDir, FILE_NAME),
        ioScope = ioScope,
    )

    private val lock = Any()
    private val writeLock = Any()
    private val model = DjListeningPreferenceModel()
    private val loaded = AtomicBoolean(false)

    @Volatile
    private var cachedSnapshot: DjListeningPreferenceModel.Snapshot = DjListeningPreferenceModel.Snapshot.EMPTY

    @Volatile
    private var dirty = false
    private var pendingSaveJob: Job? = null

    /** Warm-loads persisted preferences once off the Main Thread. Safe to call repeatedly. */
    suspend fun ensureLoaded() {
        if (loaded.get()) return
        val raw =
            withContext(Dispatchers.IO) {
                runCatching { if (file.isFile) file.readText(StandardCharsets.UTF_8) else null }.getOrNull()
            }
        val restored = DjListeningPreferenceModel.deserialize(raw)
        synchronized(lock) {
            if (!loaded.compareAndSet(false, true)) return
            // If observations arrived before disk load finished, keep them rather than clobbering.
            if (model.snapshot().global.observations == 0 && restored.global.observations > 0) {
                model.loadSnapshot(restored)
                cachedSnapshot = model.snapshot()
            }
        }
    }

    /** Lock-free read (`< 1 us`) safe from any thread. */
    fun biasFor(bucket: DjAcousticBucket): DjPreferenceBias =
        DjListeningPreferenceModel.biasFromSnapshot(cachedSnapshot, bucket)

    /** Records an observed transition outcome and schedules a debounced atomic background flush. */
    fun record(
        observation: DjTransitionObservation,
        outcome: DjTransitionOutcome,
    ) {
        synchronized(lock) {
            val next = model.record(observation, outcome)
            cachedSnapshot = next
            dirty = true
        }
        scheduleDebouncedSave()
    }

    fun reset() {
        synchronized(lock) {
            model.reset()
            cachedSnapshot = model.snapshot()
            dirty = true
        }
        scheduleDebouncedSave()
    }

    /** Schedules an immediate non-blocking flush of any pending dirty state on an independent IO job. */
    fun flushOnShutdown() {
        synchronized(lock) {
            if (!dirty) return
            pendingSaveJob?.cancel()
            pendingSaveJob = null
        }
        CoroutineScope(Dispatchers.IO).launch {
            writeCurrentSnapshot()
        }
    }

    private fun scheduleDebouncedSave() {
        synchronized(lock) {
            pendingSaveJob?.cancel()
            pendingSaveJob =
                ioScope.launch(Dispatchers.IO) {
                    delay(SAVE_DEBOUNCE_MS)
                    writeCurrentSnapshot()
                }
        }
    }

    private fun writeCurrentSnapshot() {
        synchronized(writeLock) {
            val snap =
                synchronized(lock) {
                    if (!dirty) return
                    dirty = false
                    cachedSnapshot
                }
            val payload = DjListeningPreferenceModel.serialize(snap)
            runCatching {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(payload, StandardCharsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(payload, StandardCharsets.UTF_8)
                    tmp.delete()
                }
            }.onFailure {
                synchronized(lock) { dirty = true }
            }
        }
    }

    companion object {
        private const val FILE_NAME = "dj_preferences_v1.dat"
        private const val SAVE_DEBOUNCE_MS = 2_000L
    }
}
