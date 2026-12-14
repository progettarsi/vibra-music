/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.podcast

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

private val Context.podcastProgressDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "vibra_podcast_progress",
)

private val PodcastProgressJsonKey = stringPreferencesKey("episode_progress_v1")

/** Persisted playback progress snapshot for a single podcast episode. */
@Immutable
data class PodcastEpisodeProgress(
    val episodeId: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long,
    val completed: Boolean,
) {
    /** Progress ratio in `0f..1f` for episode progress indicators. */
    val fraction: Float
        get() =
            when {
                completed -> 1f
                durationMs > 0L -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            }

    /** Position to resume from (`0L` if completed or below the minimum resume threshold). */
    val resumablePositionMs: Long
        get() =
            if (completed || positionMs < PodcastProgressPolicy.MIN_SAVE_POSITION_MS) {
                0L
            } else {
                positionMs
            }

    val isInProgress: Boolean
        get() = !completed && resumablePositionMs > 0L
}

/**
 * Pure, JVM-testable rules for podcast resume persistence & automatic completion:
 * - Saves progress once the user has listened past [MIN_SAVE_POSITION_MS] (5 s).
 * - Marks an episode completed once it reaches `>= 95%` OR is within the final 15 s
 *   (for episodes `>= 60 s`), resetting resume position to `0:00` for future replays.
 * - Caps stored history to [MAX_STORED_ENTRIES] most recently updated episodes.
 */
object PodcastProgressPolicy {
    const val MIN_SAVE_POSITION_MS: Long = 5_000L
    const val COMPLETION_FRACTION: Float = 0.95f
    const val COMPLETION_TAIL_MS: Long = 15_000L
    const val MIN_DURATION_FOR_TAIL_COMPLETION_MS: Long = 60_000L
    const val SAVE_INTERVAL_MS: Long = 12_000L
    const val MAX_STORED_ENTRIES: Int = 300

    fun isCompleted(
        positionMs: Long,
        durationMs: Long,
    ): Boolean {
        if (durationMs <= 0L) return false
        val clampedPos = positionMs.coerceAtLeast(0L)
        if (clampedPos.toDouble() / durationMs.toDouble() >= COMPLETION_FRACTION.toDouble()) {
            return true
        }
        if (durationMs >= MIN_DURATION_FOR_TAIL_COMPLETION_MS && durationMs - clampedPos <= COMPLETION_TAIL_MS) {
            return true
        }
        return false
    }

    /**
     * Computes the next persisted entry for [episodeId], or `null` if the position is too early
     * to record (and no prior record should be overwritten by a premature 0s read).
     */
    fun evaluate(
        episodeId: String,
        positionMs: Long,
        durationMs: Long,
        nowMs: Long,
        existing: PodcastEpisodeProgress? = null,
    ): PodcastEpisodeProgress? {
        if (episodeId.isBlank()) return null
        val safeDuration = durationMs.coerceAtLeast(existing?.durationMs ?: 0L)
        val safePosition =
            if (safeDuration > 0L) {
                positionMs.coerceIn(0L, safeDuration)
            } else {
                positionMs.coerceAtLeast(0L)
            }
        if (isCompleted(safePosition, safeDuration)) {
            return PodcastEpisodeProgress(
                episodeId = episodeId,
                positionMs = 0L,
                durationMs = safeDuration,
                updatedAtMs = nowMs,
                completed = true,
            )
        }
        if (safePosition < MIN_SAVE_POSITION_MS) {
            return existing
        }
        return PodcastEpisodeProgress(
            episodeId = episodeId,
            positionMs = safePosition,
            durationMs = safeDuration,
            updatedAtMs = nowMs,
            completed = false,
        )
    }

    fun prune(map: Map<String, PodcastEpisodeProgress>): Map<String, PodcastEpisodeProgress> {
        if (map.size <= MAX_STORED_ENTRIES) return map
        return map.values
            .sortedByDescending { it.updatedAtMs }
            .take(MAX_STORED_ENTRIES)
            .associateBy { it.episodeId }
    }

    fun formatResumeTime(positionMs: Long): String {
        val totalSeconds = (positionMs.coerceAtLeast(0L) / 1_000L)
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }
}

/** Storage abstraction so [PodcastProgressStore] can be tested deterministically on the JVM. */
interface PodcastProgressPersistence {
    suspend fun load(): Map<String, PodcastEpisodeProgress>

    suspend fun save(entries: Map<String, PodcastEpisodeProgress>)
}

internal class DataStorePodcastProgressPersistence(
    private val context: Context,
) : PodcastProgressPersistence {
    override suspend fun load(): Map<String, PodcastEpisodeProgress> {
        val raw = context.podcastProgressDataStore.data.first()[PodcastProgressJsonKey].orEmpty()
        if (raw.isBlank()) return emptyMap()
        return runCatching { decodeProgressJson(raw) }.getOrDefault(emptyMap())
    }

    override suspend fun save(entries: Map<String, PodcastEpisodeProgress>) {
        val encoded = encodeProgressJson(entries)
        context.podcastProgressDataStore.edit { prefs ->
            prefs[PodcastProgressJsonKey] = encoded
        }
    }
}

internal fun encodeProgressJson(entries: Map<String, PodcastEpisodeProgress>): String {
    val array = JSONArray()
    entries.values.forEach { entry ->
        array.put(
            JSONObject().apply {
                put("id", entry.episodeId)
                put("pos", entry.positionMs)
                put("dur", entry.durationMs)
                put("at", entry.updatedAtMs)
                put("done", entry.completed)
            },
        )
    }
    return array.toString()
}

internal fun decodeProgressJson(raw: String): Map<String, PodcastEpisodeProgress> {
    if (raw.isBlank()) return emptyMap()
    val array = JSONArray(raw)
    val out = LinkedHashMap<String, PodcastEpisodeProgress>(array.length())
    for (i in 0 until array.length()) {
        val obj = array.optJSONObject(i) ?: continue
        val id = obj.optString("id").trim()
        if (id.isEmpty()) continue
        out[id] =
            PodcastEpisodeProgress(
                episodeId = id,
                positionMs = obj.optLong("pos", 0L).coerceAtLeast(0L),
                durationMs = obj.optLong("dur", 0L).coerceAtLeast(0L),
                updatedAtMs = obj.optLong("at", 0L).coerceAtLeast(0L),
                completed = obj.optBoolean("done", false),
            )
    }
    return out
}

/**
 * Process-wide singleton managing podcast episode resume positions backed by a dedicated
 * DataStore (`vibra_podcast_progress`), avoiding any Room v47 schema migration.
 */
@Singleton
class PodcastProgressStore internal constructor(
    private val persistence: PodcastProgressPersistence,
    private val ioScope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        persistence = DataStorePodcastProgressPersistence(context.applicationContext),
        ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private val writeMutex = Mutex()
    private val persistTrigger = Channel<Unit>(Channel.CONFLATED)
    private val _progressByEpisode = MutableStateFlow<Map<String, PodcastEpisodeProgress>>(emptyMap())
    val progressByEpisode: StateFlow<Map<String, PodcastEpisodeProgress>> = _progressByEpisode.asStateFlow()

    @Volatile
    private var loadedFromDisk = false

    init {
        ioScope.launch {
            ensureLoaded()
        }
        ioScope.launch {
            for (ignored in persistTrigger) {
                flush()
            }
        }
    }

    suspend fun ensureLoaded() {
        if (loadedFromDisk) return
        writeMutex.withLock {
            ensureLoadedLocked()
        }
    }

    private suspend fun ensureLoadedLocked() {
        if (loadedFromDisk) return
        val disk =
            try {
                persistence.load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                emptyMap()
            }
        _progressByEpisode.update { current ->
            if (current.isEmpty()) {
                PodcastProgressPolicy.prune(disk)
            } else {
                // In-memory writes made before initial disk read win on timestamp.
                val merged = HashMap(disk)
                current.forEach { (id, mem) ->
                    val existing = merged[id]
                    if (existing == null || mem.updatedAtMs >= existing.updatedAtMs) {
                        merged[id] = mem
                    }
                }
                PodcastProgressPolicy.prune(merged)
            }
        }
        loadedFromDisk = true
    }

    fun observeEpisode(episodeId: String): Flow<PodcastEpisodeProgress?> =
        progressByEpisode.map { it[episodeId] }.distinctUntilChanged()

    fun getProgress(episodeId: String): PodcastEpisodeProgress? =
        _progressByEpisode.value[episodeId]

    fun getResumablePositionMs(episodeId: String): Long =
        _progressByEpisode.value[episodeId]?.resumablePositionMs ?: 0L

    suspend fun getResumablePositionMsSuspend(episodeId: String): Long {
        ensureLoaded()
        return getResumablePositionMs(episodeId)
    }

    fun recordProgress(
        episodeId: String,
        positionMs: Long,
        durationMs: Long,
        nowMs: Long = clock(),
    ): PodcastEpisodeProgress? {
        var result: PodcastEpisodeProgress? = null
        var changed = false
        _progressByEpisode.update { current ->
            val existing = current[episodeId]
            val next =
                PodcastProgressPolicy.evaluate(
                    episodeId = episodeId,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    nowMs = nowMs,
                    existing = existing,
                )
            result = next
            if (next == null || next == existing) {
                current
            } else {
                changed = true
                PodcastProgressPolicy.prune(current + (episodeId to next))
            }
        }
        if (changed) schedulePersist()
        return result
    }

    fun markCompleted(
        episodeId: String,
        durationMs: Long,
        nowMs: Long = clock(),
    ): PodcastEpisodeProgress? {
        if (episodeId.isBlank()) return null
        val entry =
            PodcastEpisodeProgress(
                episodeId = episodeId,
                positionMs = 0L,
                durationMs = durationMs.coerceAtLeast(_progressByEpisode.value[episodeId]?.durationMs ?: 0L),
                updatedAtMs = nowMs,
                completed = true,
            )
        _progressByEpisode.update { current ->
            PodcastProgressPolicy.prune(current + (episodeId to entry))
        }
        schedulePersist()
        return entry
    }

    fun clearProgress(episodeId: String) {
        if (episodeId !in _progressByEpisode.value) return
        _progressByEpisode.update { current -> current - episodeId }
        schedulePersist()
    }

    suspend fun flush() {
        writeMutex.withLock {
            ensureLoadedLocked()
            try {
                persistence.save(_progressByEpisode.value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Best-effort persistence; next update or explicit flush will retry.
            }
        }
    }

    private fun schedulePersist() {
        persistTrigger.trySend(Unit)
    }
}
