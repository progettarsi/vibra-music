/*
 * Vibra (2026) — selective Media3 load error policy that absorbs transient transport drops
 * transparently while failing fast on stream/auth rejections so fallback recovery stays instant.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.Loader
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiException
import moe.rukamori.archivetune.utils.YTPlayerUtils
import moe.rukamori.archivetune.utils.potoken.BrokenWebViewException
import moe.rukamori.archivetune.utils.potoken.PoTokenException
import java.io.FileNotFoundException
import java.util.Collections
import java.util.IdentityHashMap

@UnstableApi
internal class PlaybackLoadErrorPolicy(
    private val maxTransientRetries: Int = MAX_TRANSIENT_RETRIES,
) : DefaultLoadErrorHandlingPolicy(maxTransientRetries) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        retryDelayMsFor(loadErrorInfo.exception, loadErrorInfo.errorCount, maxTransientRetries)

    override fun getMinimumLoadableRetryCount(dataType: Int): Int = maxTransientRetries

    companion object {
        const val MAX_TRANSIENT_RETRIES = 3
        private val RETRYABLE_HTTP_CODES = setOf(408, 429, 500, 502, 503, 504)
        private val RETRY_DELAYS_MS = longArrayOf(250L, 750L, 1_500L)

        internal fun retryDelayMsFor(
            exception: Throwable,
            errorCount: Int,
            maxRetries: Int = MAX_TRANSIENT_RETRIES,
        ): Long {
            if (errorCount < 1 || errorCount > maxRetries) return C.TIME_UNSET
            if (!isTransientRetryable(exception)) return C.TIME_UNSET
            val index = (errorCount - 1).coerceIn(0, RETRY_DELAYS_MS.lastIndex)
            return RETRY_DELAYS_MS[index]
        }

        internal fun isTransientRetryable(exception: Throwable): Boolean {
            val queue = ArrayDeque<Throwable>()
            val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
            queue.addLast(exception)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (!visited.add(current)) continue
                when (current) {
                    is ParserException,
                    is FileNotFoundException,
                    is HttpDataSource.CleartextNotPermittedException,
                    is Loader.UnexpectedLoaderException,
                    is Cache.CacheException,
                    is YoutubeiException,
                    is PlaybackSourcesExhausted,
                    is PlaybackStageTimeoutException,
                    is PublicStreamFailure,
                    is NativeStreamRejectedException,
                    is PoTokenException,
                    is BrokenWebViewException,
                    is YTPlayerUtils.LoginRequiredForPlaybackException,
                    is YTPlayerUtils.InvalidPlaybackLoginContextException,
                    is YTPlayerUtils.BotDetectionPlaybackException,
                    is YTPlayerUtils.BadStreamPlayerResponseException,
                    -> return false

                    is HttpDataSource.InvalidResponseCodeException -> {
                        if (current.responseCode !in RETRYABLE_HTTP_CODES) return false
                    }
                }
                current.cause?.let(queue::addLast)
                current.suppressed.forEach(queue::addLast)
            }
            return true
        }
    }
}
