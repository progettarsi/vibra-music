/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils.potoken

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.MainThread
import androidx.collection.ArrayMap
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiNetworkConfiguration
import moe.rukamori.archivetune.playback.stream.PlaybackHttpClient
import moe.rukamori.archivetune.playback.stream.playbackNetworkConfiguration
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/**
 * Generates cryptographically valid PoTokens by running YouTube's BotGuard
 * challenge inside a headless [WebView].
 *
 * Hardened against post-background WebView renderer freezes/deaths:
 * - Bounded timeouts (18s cold start / 5s warm / 10s per JS & HTTP step).
 * - Automatic [WebViewClient.onRenderProcessGone] recovery (returns `true`, tears down dirty
 *   WebView safely, and triggers failure cooldown so callers fall back immediately).
 * - Failure cooldown (15s) prevents cascading stalls across consecutive track skips.
 * - Guaranteed mutex & engine cleanup in `finally` / `NonCancellable` on timeout or cancellation.
 */
object BotGuardTokenGenerator {
    private const val TAG = "BotGuardTokenGen"
    private const val CHALLENGE_PAGE_URL = "https://www.youtube.com/?hl=en"
    private const val GENERATE_IT_URL = "https://www.youtube.com/api/jnn/v1/GenerateIT"
    private const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
    private const val FALLBACK_CHROME_MAJOR_VERSION = 131
    private const val JS_BRIDGE = "BotGuardBridge"

    /** Strict timeout for first call (cold start: WebView boot + BotGuard bootstrap). */
    internal const val COLD_START_TIMEOUT_MS = BotGuardMintCoordinator.DEFAULT_COLD_START_TIMEOUT_MS

    /** Strict timeout for subsequent calls (warm: just mint a token). */
    internal const val WARM_TIMEOUT_MS = BotGuardMintCoordinator.DEFAULT_WARM_TIMEOUT_MS

    /** Maximum time to wait for a single HTTP/JS bootstrap step inside the WebView. */
    private const val STEP_TIMEOUT_MS = 10_000L

    /** Cooldown applied after BotGuard timeout / renderProcessGone to prevent repeated stalls. */
    internal const val FAILURE_COOLDOWN_MS = BotGuardMintCoordinator.DEFAULT_FAILURE_COOLDOWN_MS

    private const val MAX_TRUSTED_ENGINE_ATTEMPTS = 6
    // Vibra: strictly below BotGuardMintCoordinator.DEFAULT_COLD_START_TIMEOUT_MS (18s) so best candidate returns before outer timeout
    private const val TRUSTED_ENGINE_SEARCH_BUDGET_MS = 13_000L
    private const val UNTRUSTED_SEARCH_COOLDOWN_MS = 120_000L

    private val clientUserAgent: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val chromeMajorVersion =
            WebView
                .getCurrentWebViewPackage()
                ?.versionName
                ?.substringBefore('.')
                ?.toIntOrNull()
                ?: FALLBACK_CHROME_MAJOR_VERSION
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/${chromeMajorVersion}.0.0.0 Safari/537.36"
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var playbackHttpClient: PlaybackHttpClient? = null

    @Volatile
    private lateinit var botGuardHttp: BotGuardHttp

    @Volatile
    private var coordinator: BotGuardMintCoordinator<YoutubeiNetworkConfiguration>? = null

    @Volatile
    private var untrustedSearchFailedAt: Long? = null

    // ── public API ───────────────────────────────────────────────────

    /** Call once from `Application.onCreate()`. */
    fun initialize(context: Context) {
        val appCtx = context.applicationContext
        appContext = appCtx
        val httpClient =
            PlaybackHttpClient(
                appCtx,
                OkHttpClient
                    .Builder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .writeTimeout(8, TimeUnit.SECONDS)
                    .callTimeout(12, TimeUnit.SECONDS)
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .build(),
            )
        playbackHttpClient = httpClient
        botGuardHttp = BotGuardHttp(httpClient, { clientUserAgent })
        coordinator =
            BotGuardMintCoordinator(
                coldStartTimeoutMs = COLD_START_TIMEOUT_MS,
                warmTimeoutMs = WARM_TIMEOUT_MS,
                lockWaitTimeoutMs = BotGuardMintCoordinator.DEFAULT_LOCK_WAIT_TIMEOUT_MS,
                failureCooldownMs = FAILURE_COOLDOWN_MS,
                nowMs = SystemClock::elapsedRealtime,
                currentSessionContext = {
                    BotGuardSessionContext(
                        network = playbackNetworkConfiguration(appCtx),
                        cookie = YouTube.currentPlaybackAuthState().cookie,
                    )
                },
                createEngine = { createTrustedEngine(appCtx) },
                logWarn = { message -> Timber.tag(TAG).w(message) },
                logDebug = { message -> Timber.tag(TAG).d(message) },
            )
        Timber.tag(TAG).d("Initialized")
    }

    /** True while BotGuard is temporarily bypassed after a recent timeout or renderer death. */
    fun isInFailureCooldown(): Boolean = coordinator?.isInCooldown() == true

    /**
     * Mint a PoToken pair for the given [videoId] and [sessionId].
     *
     * Returns `null` immediately when uninitialized, broken, in cooldown, or on timeout/error.
     */
    suspend fun mintToken(
        videoId: String,
        sessionId: String,
    ): PoTokenResult? {
        val activeCoordinator =
            coordinator ?: run {
                Timber.tag(TAG).w("initialize() not called")
                return null
            }
        return activeCoordinator.mintOptional(
            videoId = videoId,
            sessionId = sessionId,
        )
    }

    suspend fun mintRequiredToken(
        videoId: String,
        sessionId: String,
    ): PoTokenResult {
        val activeCoordinator = coordinator ?: throw PoTokenException("Token generator is not initialized")
        return activeCoordinator.mintRequired(
            videoId = videoId,
            sessionId = sessionId,
        )
    }

    suspend fun mintToken(
        videoId: String,
        sessionId: String,
        maximumWaitMillis: Long,
    ): PoTokenResult? {
        if (maximumWaitMillis <= 0L) return null
        val activeCoordinator =
            coordinator ?: run {
                Timber.tag(TAG).w("initialize() not called")
                return null
            }
        return activeCoordinator.mintOptional(
            videoId = videoId,
            sessionId = sessionId,
            maximumWaitMillis = maximumWaitMillis,
        )
    }

    /**
     * Release the WebView to free memory (~50 MB) and prevent frozen background renderer hangs.
     */
    suspend fun onAppBackgrounded() {
        coordinator?.onAppBackgrounded()
    }

    /**
     * Called when the process returns to foreground after a prolonged background stay:
     * evicts stale BotGuard OkHttp sockets and resets any potentially frozen WebView engine.
     */
    suspend fun onForegroundResume(elapsedBackgroundMs: Long) {
        Timber.tag(TAG).w(
            "Foreground resume after %dms — evicting BotGuard HTTP connections and resetting stale engine",
            elapsedBackgroundMs,
        )
        runCatching { playbackHttpClient?.evictAll() }
        coordinator?.onAppBackgrounded()
    }

    /**
     * Vibra: drops the cached player token for [videoId] so the next mint is fresh.
     */
    suspend fun invalidateVideo(videoId: String) {
        coordinator?.invalidateVideo(videoId)
    }

    /**
     * Pre-warms the headless WebView + BotGuard minter in the background so the first
     * playback only needs to mint session/video tokens (~15 ms).
     */
    suspend fun preWarm(): Boolean {
        val activeCoordinator = coordinator ?: return false
        return activeCoordinator.preWarmEngine()
    }

    /**
     * Clears cached session/video tokens on login/account switch while keeping the
     * login-independent WebView + BotGuard minter warm.
     */
    suspend fun onAuthStateChanged() {
        coordinator?.invalidateTokensForAuthChange()
    }

    /**
     * Invalidate all cached tokens and clear failure cooldown (e.g. account/network change).
     */
    suspend fun invalidateAll() {
        runCatching { playbackHttpClient?.evictAll() }
        coordinator?.invalidateAll()
    }

    suspend fun discardMinter(generation: Long) {
        coordinator?.discardMinter(generation)
    }

    private suspend fun createSingleEngine(ctx: Context): BotGuardEngine =
        BotGuardEngine.create(ctx) { deadEngine, didCrash ->
            coordinator?.let { activeCoordinator ->
                MainScope().launch(Dispatchers.IO) {
                    activeCoordinator.onRenderProcessGone(deadEngine, didCrash)
                }
            }
        }

    private suspend fun createTrustedEngine(ctx: Context): BotGuardEngine {
        val searchStartedAt = SystemClock.elapsedRealtime()
        val maxAttempts = if (isUntrustedSearchCoolingDown(searchStartedAt)) 1 else MAX_TRUSTED_ENGINE_ATTEMPTS
        val held = ArrayList<BotGuardEngine>(2)
        var handedOver = false
        try {
            var trusted: BotGuardEngine? = null
            var created = 0
            for (attempt in 1..maxAttempts) {
                val candidate = createSearchCandidate(ctx, attempt, searchStartedAt) ?: break
                created = attempt
                held += candidate
                Timber.tag(TAG).d(
                    "Token generator candidate %d/%d has a %d byte integrity token (trusted=%s)",
                    attempt,
                    maxAttempts,
                    candidate.integritySizeBytes,
                    candidate.isTrusted,
                )
                if (candidate.isTrusted) {
                    trusted = candidate
                    break
                }
                retainSmallestIntegrityToken(held)
            }
            val chosen = trusted ?: held.first()
            if (trusted != null) {
                untrustedSearchFailedAt = null
            } else {
                if (maxAttempts > 1) untrustedSearchFailedAt = SystemClock.elapsedRealtime()
                Timber.tag(TAG).w(
                    "No trusted token generator among %d candidates; using the smallest integrity token (%d bytes)",
                    created,
                    chosen.integritySizeBytes,
                )
            }
            closeEngines(held.filter { it !== chosen })
            handedOver = true
            return chosen
        } finally {
            if (!handedOver) closeEngines(held)
        }
    }

    private suspend fun createSearchCandidate(
        ctx: Context,
        attempt: Int,
        searchStartedAt: Long,
    ): BotGuardEngine? {
        if (attempt == 1) return createSingleEngine(ctx)
        val remainingMillis = TRUSTED_ENGINE_SEARCH_BUDGET_MS - (SystemClock.elapsedRealtime() - searchStartedAt)
        if (remainingMillis <= 0L) return null
        return try {
            withTimeoutOrNull(remainingMillis) { createSingleEngine(ctx) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            Timber.tag(TAG).w(failure, "Token generator candidate %d failed", attempt)
            null
        }
    }

    private suspend fun retainSmallestIntegrityToken(held: MutableList<BotGuardEngine>) {
        val smallest = held.minByOrNull(BotGuardEngine::integritySizeBytes) ?: return
        closeEngines(held.filter { it !== smallest })
        held.retainAll { it === smallest }
    }

    private suspend fun closeEngines(engines: List<BotGuardEngine>) {
        if (engines.isEmpty()) return
        withContext(NonCancellable + Dispatchers.Main) {
            engines.forEach { it.close() }
        }
    }

    private fun isUntrustedSearchCoolingDown(now: Long): Boolean {
        val failedAt = untrustedSearchFailedAt ?: return false
        return now - failedAt < UNTRUSTED_SEARCH_COOLDOWN_MS
    }

    // ── WebView wrapper ──────────────────────────────────────────────

    private class BotGuardEngine private constructor(
        private val webView: WebView,
        private val readySignal: CancellableContinuation<BotGuardEngine>,
    ) : BotGuardEngineHandle {
        private val scope = MainScope()
        private val closed = AtomicBoolean(false)
        private val terminalErrorSignaled = AtomicBoolean(false)
        private val readyCompleted = AtomicBoolean(false)
        private val pendingMints =
            Collections.synchronizedMap(
                ArrayMap<String, CancellableContinuation<String>>(),
            )
        private var expiry: Instant? = null

        @Volatile
        var integritySizeBytes: Int = Int.MAX_VALUE
            private set

        val isTrusted: Boolean get() = integritySizeBytes <= TRUSTED_INTEGRITY_TOKEN_MAX_BYTES

        override val isExpired: Boolean
            get() {
                if (closed.get()) return true
                val exp = expiry ?: return false
                return !Instant.now().isBefore(exp)
            }

        fun startBootstrap() {
            scope.launch(exceptionHandler) {
                val html =
                    withContext(Dispatchers.IO) {
                        webView.context.assets
                            .open("po_token.html")
                            .bufferedReader()
                            .use { it.readText() }
                    }
                if (closed.get()) return@launch
                val patched = html.replaceFirst("</script>", "\n$JS_BRIDGE.onPageLoaded()</script>")
                webView.loadDataWithBaseURL(
                    "https://www.youtube.com",
                    patched,
                    "text/html",
                    "utf-8",
                    null,
                )
            }
        }

        @JavascriptInterface
        fun onPageLoaded() {
            dispatchBridgeCallback {
                Timber.tag(TAG).d("Page loaded — requesting page-bound attestation challenge")
                requestBotGuard(CHALLENGE_PAGE_URL) { body ->
                    val page = withContext(Dispatchers.Default) { parsePageChallenge(body) }
                    val interpreterUrl =
                        page.challenge
                            .getJSONObject("interpreterUrl")
                            .getString("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue")
                            .let { if (it.startsWith("//")) "https:$it" else it }
                    requestBotGuard(interpreterUrl) { interpreter ->
                        if (interpreter.isBlank()) throw PoTokenException("Empty BotGuard interpreter")
                        page.challenge.put(
                            "interpreterJavascript",
                            JSONObject().put("privateDoNotAccessOrElseSafeScriptWrappedValue", interpreter),
                        )
                        if (closed.get()) return@requestBotGuard
                        webView.evaluateJavascript(
                            """
                            try {
                                globalThis.yt = { config_: ${page.configuration} };
                                var data = ${page.challenge};
                                runBotGuard(data).then(function(r) {
                                    this.webPoSignalOutput = r.webPoSignalOutput;
                                    $JS_BRIDGE.onBotGuardReady(r.botguardResponse);
                                }, function(e) {
                                    $JS_BRIDGE.onFatalError(e + "\n" + (e && e.stack ? e.stack : ''));
                                });
                            } catch(e) { $JS_BRIDGE.onFatalError(e + "\n" + (e && e.stack ? e.stack : '')); }
                            """.trimIndent(),
                            null,
                        )
                    }
                }
            }
        }

        @JavascriptInterface
        fun onBotGuardReady(botguardResponse: String) {
            dispatchBridgeCallback {
                Timber.tag(TAG).d("BotGuard executed — requesting integrity token from GenerateIT")
                requestBotGuard(GENERATE_IT_URL, JSONArray().put(REQUEST_KEY).put(botguardResponse).toString()) { body ->
                    try {
                        val integrity = parseIntegrityToken(body)
                        expiry = Instant.now().plusSeconds(integrity.lifetimeSeconds).minus(10, ChronoUnit.MINUTES)
                        integritySizeBytes = integrity.sizeBytes

                        if (closed.get()) return@requestBotGuard
                        webView.evaluateJavascript(
                            """
                            try {
                                this.integrityToken = ${integrity.bytesLiteral};
                                createPoTokenMinter(webPoSignalOutput, integrityToken).then(function() {
                                    $JS_BRIDGE.onMinterReady();
                                }).catch(function(e) {
                                    $JS_BRIDGE.onFatalError(e + "\n" + (e && e.stack ? e.stack : ''));
                                });
                            } catch(e) { $JS_BRIDGE.onFatalError(e + "\n" + (e && e.stack ? e.stack : '')); }
                            """.trimIndent(),
                            null,
                        )
                    } catch (e: Exception) {
                        Timber.tag(TAG).e(e, "parseIntegrityToken failed")
                        signalError(PoTokenException("GenerateIT parse failed: ${e.message}"))
                    }
                }
            }
        }

        @JavascriptInterface
        fun onMinterReady() {
            dispatchBridgeCallback {
                Timber.tag(TAG).d("Minter ready")
                resumeReady(this@BotGuardEngine)
            }
        }

        @JavascriptInterface
        fun onFatalError(error: String) {
            dispatchBridgeCallback {
                Timber.tag(TAG).w("Fatal JS error: %s", error.take(160))
                signalError(classifyJsError(error))
            }
        }

        override suspend fun mint(identifier: String): String =
            withTimeout(STEP_TIMEOUT_MS) {
                withContext(Dispatchers.Main) {
                    if (closed.get()) throw PoTokenException("BotGuard engine closed")
                    suspendCancellableCoroutine { cont ->
                        pendingMints[identifier] = cont
                        cont.invokeOnCancellation {
                            synchronized(pendingMints) {
                                if (pendingMints[identifier] === cont) {
                                    pendingMints.remove(identifier)
                                }
                            }
                        }
                        val u8Arg = stringToJsUint8Array(identifier)
                        val quotedIdentifier = JSONObject.quote(identifier)
                        webView.evaluateJavascript(
                            """
                            try {
                                obtainPoToken($u8Arg).then(function(u8) {
                                    $JS_BRIDGE.onMintOk($quotedIdentifier, u8.join(","));
                                }).catch(function(e) {
                                    $JS_BRIDGE.onMintErr($quotedIdentifier, e + "\n" + (e && e.stack ? e.stack : ''));
                                });
                            } catch(e) { $JS_BRIDGE.onMintErr($quotedIdentifier, e + "\n" + (e && e.stack ? e.stack : '')); }
                            """.trimIndent(),
                            null,
                        )
                    }
                }
            }

        @JavascriptInterface
        fun onMintOk(
            identifier: String,
            csvBytes: String,
        ) {
            dispatchBridgeCallback {
                val base64 = commaSeparatedBytesToBase64(csvBytes)
                Timber.tag(TAG).d("Minted playback token (%d chars)", base64.length)
                pendingMints
                    .remove(identifier)
                    ?.let { continuation ->
                        if (continuation.isActive) continuation.resume(base64)
                    }
            }
        }

        @JavascriptInterface
        fun onMintErr(
            identifier: String,
            error: String,
        ) {
            dispatchBridgeCallback {
                Timber.tag(TAG).w("Mint failed (idLen=%d): %s", identifier.length, error.take(160))
                pendingMints
                    .remove(identifier)
                    ?.let { continuation ->
                        if (continuation.isActive) continuation.resumeWithException(classifyJsError(error))
                    }
            }
        }

        private val exceptionHandler = CoroutineExceptionHandler { _, t -> signalError(t) }

        private fun dispatchBridgeCallback(action: () -> Unit) {
            scope.launch(exceptionHandler) {
                if (!closed.get()) {
                    action()
                }
            }
        }

        @MainThread
        fun signalError(error: Throwable) {
            if (!terminalErrorSignaled.compareAndSet(false, true)) return
            closeOnMainThread(error)
            resumeReadyWithException(error)
        }

        private fun resumeReady(engine: BotGuardEngine) {
            if (!readyCompleted.compareAndSet(false, true)) return
            if (readySignal.isActive) readySignal.resume(engine)
        }

        private fun resumeReadyWithException(error: Throwable) {
            if (!readyCompleted.compareAndSet(false, true)) return
            if (readySignal.isActive) readySignal.resumeWithException(error)
        }

        private fun requestBotGuard(
            url: String,
            jsonBody: String? = null,
            onSuccess: suspend (String) -> Unit,
        ) {
            scope.launch(exceptionHandler) {
                val response =
                    try {
                        withTimeout(STEP_TIMEOUT_MS) {
                            botGuardHttp.fetch(url, jsonBody)
                        }
                    } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                        throw SocketTimeoutException("BotGuard HTTP step timed out after ${STEP_TIMEOUT_MS}ms")
                    }
                if (!closed.get()) {
                    onSuccess(response)
                }
            }
        }

        override suspend fun close() {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                closeOnMainThread(PoTokenException("BotGuard engine closed"))
            }
        }

        @MainThread
        fun closeOnMainThread(reason: Throwable = PoTokenException("BotGuard engine closed")) {
            if (!closed.compareAndSet(false, true)) return
            scope.cancel()
            val continuations =
                synchronized(pendingMints) {
                    pendingMints.values.toList().also {
                        pendingMints.clear()
                    }
                }
            continuations.forEach { continuation ->
                if (continuation.isActive) {
                    continuation.resumeWithException(reason)
                }
            }
            // Safe teardown: after onRenderProcessGone some WebView methods may throw if called directly.
            runCatching { webView.stopLoading() }
            runCatching { webView.removeJavascriptInterface(JS_BRIDGE) }
            runCatching { webView.clearHistory() }
            runCatching { webView.clearCache(true) }
            runCatching { webView.loadUrl("about:blank") }
            runCatching { webView.onPause() }
            runCatching { webView.removeAllViews() }
            runCatching { webView.destroy() }
        }

        companion object {
            suspend fun create(
                context: Context,
                onRenderProcessGoneCallback: (BotGuardEngine, Boolean) -> Unit,
            ): BotGuardEngine =
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine { cont ->
                        lateinit var engine: BotGuardEngine
                        val wv =
                            WebView(context).apply {
                                settings.javaScriptEnabled = true
                                settings.userAgentString = clientUserAgent
                                applyDesktopClientHints(settings)
                                settings.blockNetworkLoads = true
                                webChromeClient =
                                    object : WebChromeClient() {
                                        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                                            if (!engine.closed.get() && m.message().contains("Uncaught")) {
                                                val err = "\"${m.message()}\", ${m.sourceId()} (${m.lineNumber()})"
                                                engine.signalError(BrokenWebViewException(err))
                                            }
                                            return super.onConsoleMessage(m)
                                        }
                                    }
                                webViewClient =
                                    object : WebViewClient() {
                                        override fun onRenderProcessGone(
                                            view: WebView,
                                            detail: RenderProcessGoneDetail,
                                        ): Boolean {
                                            val crashed = detail.didCrash()
                                            Timber.tag(TAG).w("renderProcessGone (didCrash=%s) — destroying WebView", crashed)
                                            engine.signalError(BotGuardRenderProcessGoneException(crashed))
                                            onRenderProcessGoneCallback(engine, crashed)
                                            return true
                                        }
                                    }
                            }
                        engine = BotGuardEngine(wv, cont)
                        cont.invokeOnCancellation {
                            // Use mainHandler (not wv.post) so teardown always runs even on detached/dead WebViews.
                            mainHandler.post { engine.closeOnMainThread() }
                        }
                        wv.addJavascriptInterface(engine, JS_BRIDGE)
                        engine.startBootstrap()
                    }
                }

            private fun applyDesktopClientHints(settings: WebSettings) {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                    try {
                        val metadata =
                            UserAgentMetadata
                                .Builder(WebSettingsCompat.getUserAgentMetadata(settings))
                                .setMobile(false)
                                .setPlatform("Linux")
                                .setPlatformVersion("")
                                .setModel("")
                                .apply {
                                    if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA_FORM_FACTORS)) {
                                        setFormFactors(listOf(UserAgentMetadata.FORM_FACTOR_DESKTOP))
                                    }
                                }.build()
                        WebSettingsCompat.setUserAgentMetadata(settings, metadata)
                    } catch (failure: Exception) {
                        Timber.tag(TAG).w(failure, "Unable to align user-agent client hints with the desktop user agent")
                    }
                }
            }
        }
    }
}
