/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicReference

/**
 * Bounded, cancellable pre-warmer for the head of the upcoming Auto DJ track using Media3's
 * [CacheWriter] (`~950 KB` on Wi-Fi / unmetered, `~220 KB` on metered cellular).
 *
 * **Mandatory invariant:** [cancelAndJoinActive] MUST be awaited before `deckB.prepare()` /
 * `armStandbyDeck()` is called so [CacheWriter] and `deckB` never contend on the same
 * `SimpleCache` key.
 */
@UnstableApi
class CachePreWarmer(
    private val scope: CoroutineScope,
    private val downloadCache: Cache,
    private val playerCache: Cache,
    private val createCacheWriteDataSource: () -> CacheDataSource,
    private val isLowDataMode: () -> Boolean,
    private val isMeteredNetwork: () -> Boolean,
) {
    private val activeJob = AtomicReference<Job?>(null)
    private val activeWriter = AtomicReference<CacheWriter?>(null)
    private val activeMediaId = AtomicReference<String?>(null)

    /**
     * Starts pre-warming up to `~950 KB` (unmetered) or `~220 KB` (metered) of [mediaId]
     * into [playerCache]. Skips local files, low-data mode, or tracks already sufficiently cached.
     */
    fun preWarmHead(
        mediaId: String,
        uri: Uri?,
    ) {
        if (mediaId.isBlank() || uri == null) return
        if (uri.scheme == "file" || uri.scheme == "content") return
        if (isLowDataMode()) return
        if (activeMediaId.get() == mediaId && activeJob.get()?.isActive == true) return

        val targetBytes = if (isMeteredNetwork()) METERED_PREWARM_BYTES else UNMETERED_PREWARM_BYTES
        if (hasCachedHead(mediaId, targetBytes)) return

        cancelActiveAsync()
        activeMediaId.set(mediaId)
        val job =
            scope.launch(Dispatchers.IO) {
                val dataSpec =
                    DataSpec.Builder()
                        .setUri(uri)
                        .setKey(mediaId)
                        .setPosition(0L)
                        .setLength(targetBytes)
                        .build()
                val writer =
                    CacheWriter(
                        createCacheWriteDataSource(),
                        dataSpec,
                        ByteArray(BUFFER_BYTES),
                        null,
                    )
                activeWriter.set(writer)
                try {
                    writer.cache()
                } catch (e: CancellationException) {
                    writer.cancel()
                    throw e
                } catch (t: Throwable) {
                    Timber.tag(TAG).d(t, "Auto DJ head pre-warm skipped for mediaId=%s", mediaId)
                } finally {
                    activeWriter.compareAndSet(writer, null)
                }
            }
        activeJob.set(job)
    }

    /**
     * Cancels any running [CacheWriter] and suspends until its coroutine has completely exited
     * and released all `SimpleCache` locks. MUST be awaited before `deckB.prepare()`.
     */
    suspend fun cancelAndJoinActive() {
        activeWriter.getAndSet(null)?.cancel()
        val job = activeJob.getAndSet(null)
        activeMediaId.set(null)
        if (job != null && job.isActive) {
            runCatching { job.cancelAndJoin() }
        }
    }

    /** Non-suspending best-effort cancel for teardown paths. */
    fun cancelActiveAsync() {
        activeWriter.getAndSet(null)?.cancel()
        activeJob.getAndSet(null)?.cancel()
        activeMediaId.set(null)
    }

    fun hasCachedHead(mediaId: String, minBytes: Long = METERED_PREWARM_BYTES): Boolean {
        val inDownload = runCatching { downloadCache.getCachedBytes(mediaId, 0L, minBytes) >= minBytes }.getOrDefault(false)
        if (inDownload) return true
        return runCatching { playerCache.getCachedBytes(mediaId, 0L, minBytes) >= minBytes }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "CachePreWarmer"
        const val UNMETERED_PREWARM_BYTES = 950L * 1024L // ~50 s @ 160 kbps Opus
        const val METERED_PREWARM_BYTES = 220L * 1024L // ~12 s @ 160 kbps Opus
        private const val BUFFER_BYTES = 32 * 1024
    }
}
