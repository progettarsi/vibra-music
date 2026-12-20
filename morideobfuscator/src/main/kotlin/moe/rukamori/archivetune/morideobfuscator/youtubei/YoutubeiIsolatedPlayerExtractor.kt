/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */
package moe.rukamori.archivetune.morideobfuscator.youtubei

import android.content.Context
import android.os.Process
import android.os.SystemClock
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.evaluate
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Extracts and caches YouTube player decipher data for a specific [playerId] inside a
 * disposable QuickJS runtime running on its own dedicated thread — never touching the
 * single-thread `ArchiveTune-Youtubei-Primary` executor or runtime.
 */
internal class YoutubeiIsolatedPlayerExtractor(
    context: Context,
    private val httpClient: YoutubeiHttpClient,
    private val diskCache: YoutubeiDiskCache,
    private val diagnostics: (String) -> Unit,
) {
    private val applicationContext = context.applicationContext
    private val secureRandom = SecureRandom()

    suspend fun extractAndCache(
        playerId: String,
        prioritySignal: ExtractionPrioritySignal,
    ) {
        val executor =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(
                    null,
                    runnable,
                    "ArchiveTune-Youtubei-PlayerRefresh",
                    WORKER_STACK_SIZE_BYTES,
                ).apply { isDaemon = true }
            }
        val dispatcher = executor.asCoroutineDispatcher()
        val startedAt = SystemClock.elapsedRealtime()
        diagnostics("Isolated player refresh started playerId=$playerId")
        try {
            withContext(dispatcher) {
                prioritySignal.attachCurrentThread(Process.myTid())
                var runtime: QuickJs? = null
                try {
                    runtime = QuickJs.create(dispatcher)
                    runtime.memoryLimit = JAVASCRIPT_MEMORY_LIMIT_BYTES
                    runtime.maxStackSize = JAVASCRIPT_STACK_LIMIT_BYTES
                    bindBridges(runtime)
                    evaluateAsset(runtime, RUNTIME_POLYFILLS_ASSET)
                    evaluateAsset(runtime, BUNDLE_ASSET)
                    val version = runtime.evaluate<String>("globalThis.ArchiveTuneYoutubei.version;")
                    check(version == YOUTUBEI_VERSION) {
                        "Unexpected youtubei bundle version $version (expected $YOUTUBEI_VERSION)"
                    }
                    val response =
                        runtime.evaluate<String>(
                            "await globalThis.ArchiveTuneYoutubei.extractAndCachePlayer(${JSONObject.quote(playerId)});",
                            "archivetune-extract-player.js",
                        )
                    parseExtractionResponse(response, playerId)
                    diagnostics(
                        "Isolated player refresh complete playerId=$playerId " +
                            "elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
                    )
                } finally {
                    runCatching { runtime?.close() }
                    prioritySignal.detachCurrentThread()
                }
            }
        } catch (throwable: Throwable) {
            diagnostics(
                "Isolated player refresh failed playerId=$playerId " +
                    "type=${throwable.javaClass.simpleName} elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
            )
            throw throwable
        } finally {
            runCatching { dispatcher.close() }
        }
    }

    private fun bindBridges(runtime: QuickJs) {
        runtime.asyncFunction<String, String>("__archiveTuneHttp") { request ->
            httpClient.execute(request, authentication = null)
        }
        runtime.asyncFunction<String, String>("__archiveTunePlayerSource") { request ->
            httpClient.executePlayerScript(request)
        }
        runtime.asyncFunction<String, String?>("__archiveTuneCacheRead") { key ->
            diskCache.read(key)
        }
        runtime.asyncFunction<String, Unit>("__archiveTuneCacheWrite") { request ->
            diskCache.write(request)
        }
        runtime.asyncFunction<String, Unit>("__archiveTuneCacheRemove") { key ->
            diskCache.remove(key)
        }
        runtime.asyncFunction<String, String>("__archiveTuneSha1") { value ->
            MessageDigest
                .getInstance("SHA-1")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
        }
        runtime.function("__archiveTuneUuid") { UUID.randomUUID().toString() }
        runtime.function("__archiveTuneRandom") { arguments ->
            val size = (arguments.firstOrNull() as? Number)?.toInt()?.coerceIn(0, MAX_RANDOM_BYTES) ?: 0
            ByteArray(size)
                .also(secureRandom::nextBytes)
                .let { Base64.getEncoder().encodeToString(it) }
        }
    }

    private suspend fun evaluateAsset(
        runtime: QuickJs,
        assetName: String,
    ) {
        val source =
            applicationContext.assets
                .open(assetName)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        runtime.evaluate<Unit>(source, assetName)
    }

    private fun parseExtractionResponse(
        response: String,
        playerId: String,
    ) {
        val parsed =
            runCatching { JSONObject(response) }.getOrElse { cause ->
                throw YoutubeiException(
                    kind = YoutubeiFailureKind.INVALID_RESPONSE,
                    message = "Isolated player refresh returned malformed JSON for $playerId",
                    cause = cause,
                )
            }
        if (parsed.optBoolean("ok")) return
        val error = parsed.optJSONObject("error")
        val kind =
            runCatching {
                YoutubeiFailureKind.valueOf(error?.optString("kind").orEmpty())
            }.getOrDefault(YoutubeiFailureKind.DECIPHER)
        throw YoutubeiException(
            kind = kind,
            message = error?.optString("message")?.takeIf(String::isNotBlank)
                ?: "Isolated player refresh failed for $playerId",
            httpStatus = error?.optInt("httpStatus")?.takeIf { it > 0 },
        )
    }

    private companion object {
        const val YOUTUBEI_VERSION = "18.0.0"
        const val BUNDLE_ASSET = "youtubei/youtubei.bundle.js"
        const val RUNTIME_POLYFILLS_ASSET = "youtubei/runtime-polyfills.js"
        const val JAVASCRIPT_MEMORY_LIMIT_BYTES = 256L * 1024L * 1024L
        const val JAVASCRIPT_STACK_LIMIT_BYTES = 2L * 1024L * 1024L
        const val WORKER_STACK_SIZE_BYTES = 4L * JAVASCRIPT_STACK_LIMIT_BYTES
        const val MAX_RANDOM_BYTES = 4096
    }
}
