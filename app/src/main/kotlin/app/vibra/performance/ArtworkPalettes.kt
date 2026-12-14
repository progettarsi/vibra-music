/* Vibra (2026) — GPL-3.0. Derived from ArchiveTune © Rukamori. */
package app.vibra.performance

import android.content.Context
import android.net.Uri
import androidx.palette.graphics.Palette
import app.vibra.ui.components.SmallArtworkPx
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import java.io.File
import kotlinx.coroutines.*
import moe.rukamori.archivetune.ui.theme.PlayerColorExtractor
import moe.rukamori.archivetune.ui.utils.resize

/** Stores swatches, never bitmaps, fallbacks, theme colours, or Activity contexts. */
object ArtworkPalettes {
    private const val MAX_PALETTE_ENTRIES = 128
    private const val MAX_DERIVED_ENTRIES = 160
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cache = SharedResultCache<String, Palette>(MAX_PALETTE_ENTRIES, 2, scope)
    private val derivedLock = Any()
    private val derivedCache =
        object : LinkedHashMap<String, Any>(MAX_DERIVED_ENTRIES + 2, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?): Boolean =
                size > MAX_DERIVED_ENTRIES
        }

    fun normalizeUrlForCache(url: String): String = url.resize(SmallArtworkPx, SmallArtworkPx)

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> peekDerived(key: String): T? =
        synchronized(derivedLock) {
            derivedCache[key] as? T
        }

    fun putDerived(key: String, value: Any) {
        synchronized(derivedLock) {
            derivedCache[key] = value
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> getOrPutDerived(key: String, compute: () -> T): T {
        synchronized(derivedLock) {
            (derivedCache[key] as? T)?.let { return it }
        }
        val computed = compute()
        synchronized(derivedLock) {
            derivedCache[key] = computed
        }
        return computed
    }

    private fun cacheKey(fetchUrl: String, revision: String): String =
        "$fetchUrl|$revision|${PlayerColorExtractor.Config.IMAGE_SIZE}|${PlayerColorExtractor.Config.MAX_COLOR_COUNT}|${PlayerColorExtractor.Config.BITMAP_AREA}"

    /** Synchronous in-memory cache lookup for remote artwork URLs (zero frame-1 background flash). */
    fun peek(url: String): Palette? {
        val scheme = Uri.parse(url).scheme
        if (scheme == "file" || scheme == "content") return null
        val fetchUrl = url.resize(SmallArtworkPx, SmallArtworkPx)
        return cache.peek(cacheKey(fetchUrl, ""))
    }

    suspend fun load(context: Context, url: String): Palette? {
        val application = context.applicationContext
        val uri = Uri.parse(url)
        val revision =
            when (uri.scheme) {
                "file" ->
                    withContext(Dispatchers.IO) {
                        File(uri.path.orEmpty()).let { "${it.lastModified()}:${it.length()}" }
                    }
                "content" ->
                    withContext(Dispatchers.IO) {
                        runCatching {
                                application.contentResolver
                                    .openAssetFileDescriptor(uri, "r")
                                    ?.use { descriptor ->
                                        val stat =
                                            android.system.Os.fstat(descriptor.fileDescriptor)
                                        "${stat.st_mtime}:${stat.st_size}:${descriptor.length}"
                                    }
                                    .orEmpty()
                            }
                            .getOrDefault("")
                    }
                else -> ""
            }
        val fetchUrl = url.resize(SmallArtworkPx, SmallArtworkPx)
        val key = cacheKey(fetchUrl, revision)
        return cache.get(key) {
            try {
                // Share Coil's default disk cache key (fetchUrl) with VibraArtwork(SmallArtworkPx)
                // so palette extraction reuses the already-downloaded small cover instead of
                // triggering a duplicate network fetch; keep a distinct memoryCacheKey because
                // Palette requires a software bitmap (allowHardware = false).
                val request =
                    ImageRequest.Builder(application)
                        .data(fetchUrl)
                        .size(
                            PlayerColorExtractor.Config.IMAGE_SIZE,
                            PlayerColorExtractor.Config.IMAGE_SIZE,
                        )
                        .memoryCacheKey(key)
                        .allowHardware(false)
                        .build()
                val bitmap =
                    application.imageLoader.execute(request).image?.toBitmap() ?: return@get null
                currentCoroutineContext().ensureActive()
                Palette.from(bitmap)
                    .maximumColorCount(PlayerColorExtractor.Config.MAX_COLOR_COUNT)
                    .resizeBitmapArea(PlayerColorExtractor.Config.BITMAP_AREA)
                    .generate()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }

    fun trim() {
        cache.clear()
        synchronized(derivedLock) {
            derivedCache.clear()
        }
    }
}
