/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.spotify

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

data class RefreshedSpotifyCookies(
    val spDc: String,
    val spKey: String,
)

/**
 * Bulletproof silent Spotify session refresher.
 *
 * When a stored `sp_dc` cookie is rejected (HTTP 401 / anonymous token), tries two non-intrusive
 * recovery steps before ever surfacing a "Session expired" prompt to the user:
 *
 * 1. **Instant CookieManager check (0 ms):** reads persisted WebView cookies for Spotify domains.
 *    If a fresher `sp_dc` already exists (e.g. rotated by a previous page load), returns it at once.
 * 2. **Silent headless WebView refresh (≤ 9 s):** loads `https://open.spotify.com/` off-screen
 *    reusing the persistent `accounts.spotify.com` session cookies. When Spotify silently re-mints
 *    `sp_dc`, captures it immediately, flushes `CookieManager`, and destroys the WebView.
 *
 * Protected by a single-flight [Mutex] and a cooldown window so repeated 401s never spawn loops.
 */
@Singleton
class SpotifySilentSessionRefresher
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val refreshMutex = Mutex()

        @Volatile
        private var lastAttemptAtMs: Long = 0L

        suspend fun tryRefresh(
            rejectedSpDc: String,
            force: Boolean = false,
        ): RefreshedSpotifyCookies? =
            refreshMutex.withLock {
                val now = System.currentTimeMillis()
                if (!force && now - lastAttemptAtMs < MIN_ATTEMPT_INTERVAL_MS) {
                    return@withLock null
                }
                lastAttemptAtMs = now

                // Step 1: check if CookieManager already holds a rotated sp_dc.
                val existing =
                    runCatching { readPersistedSpotifyCookies(null) }.getOrNull()
                if (existing != null && existing.spDc.isNotBlank() && existing.spDc != rejectedSpDc) {
                    Timber.i("SpotifySilentSessionRefresher: recovered rotated sp_dc from CookieManager")
                    return@withLock existing
                }

                // Step 2: silent off-screen WebView load to let accounts.spotify.com renew sp_dc.
                val refreshed =
                    try {
                        refreshViaHiddenWebView(rejectedSpDc)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Timber.w("SpotifySilentSessionRefresher: headless refresh failed (%s)", e.javaClass.simpleName)
                        null
                    }

                if (refreshed != null) {
                    Timber.i("SpotifySilentSessionRefresher: silently renewed sp_dc via WebView")
                }
                refreshed
            }

        @SuppressLint("SetJavaScriptEnabled")
        private suspend fun refreshViaHiddenWebView(rejectedSpDc: String): RefreshedSpotifyCookies? =
            withContext(Dispatchers.Main.immediate) {
                val result = CompletableDeferred<RefreshedSpotifyCookies?>()
                var webView: WebView? = null
                try {
                    val cookieManager = CookieManager.getInstance()
                    cookieManager.setAcceptCookie(true)

                    val view =
                        WebView(context).apply {
                            cookieManager.setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.cacheMode = WebSettings.LOAD_DEFAULT
                            settings.loadsImagesAutomatically = false
                            settings.blockNetworkImage = true
                            settings.mediaPlaybackRequiresUserGesture = true
                            settings.userAgentString = DESKTOP_WEB_USER_AGENT

                            fun inspectCookies(url: String?, allowSameOnOpenHome: Boolean): Boolean {
                                if (result.isCompleted) return true
                                val found = readPersistedSpotifyCookies(url) ?: return false
                                val isFresh = found.spDc != rejectedSpDc
                                // If Spotify landed on open.spotify.com with a valid sp_dc that
                                // differs from the rejected one, complete immediately.
                                if (isFresh) {
                                    result.complete(found)
                                    return true
                                }
                                // If we navigated all the way back to open.spotify.com and Spotify
                                // kept the exact same sp_dc (e.g. session was temporarily rate-limited
                                // or clock-skewed), let caller verify it once more if allowed.
                                if (allowSameOnOpenHome && url?.startsWith("https://open.spotify.com") == true) {
                                    result.complete(found)
                                    return true
                                }
                                return false
                            }

                            webViewClient =
                                object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView,
                                        request: WebResourceRequest,
                                    ): Boolean {
                                        val url = request.url?.toString()
                                        inspectCookies(url, allowSameOnOpenHome = false)
                                        // Stay inside Spotify origins only.
                                        val host = request.url?.host?.lowercase().orEmpty()
                                        return host != "spotify.com" && !host.endsWith(".spotify.com")
                                    }

                                    override fun onPageStarted(
                                        view: WebView,
                                        url: String?,
                                        favicon: android.graphics.Bitmap?,
                                    ) {
                                        inspectCookies(url, allowSameOnOpenHome = false)
                                    }

                                    override fun onPageFinished(
                                        view: WebView,
                                        url: String?,
                                    ) {
                                        if (inspectCookies(url, allowSameOnOpenHome = false)) return
                                        // If Spotify stopped on an interactive login/challenge page
                                        // with no fresh sp_dc, fail fast instead of waiting out the timer.
                                        val lower = url?.lowercase().orEmpty()
                                        if (lower.contains("accounts.spotify.com") &&
                                            (lower.contains("/login") || lower.contains("/challenge") || lower.contains("captcha"))
                                        ) {
                                            if (!result.isCompleted) result.complete(null)
                                        }
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView,
                                        detail: RenderProcessGoneDetail,
                                    ): Boolean {
                                        Timber.w(
                                            "SpotifySilentSessionRefresher: WebView render process gone (didCrash=%s)",
                                            detail.didCrash(),
                                        )
                                        if (webView === view) {
                                            webView = null
                                        }
                                        runCatching { (view.parent as? ViewGroup)?.removeView(view) }
                                        runCatching { view.destroy() }
                                        if (!result.isCompleted) {
                                            result.complete(null)
                                        }
                                        return true
                                    }
                                }
                        }
                    webView = view
                    // Load open.spotify.com first; if its SSO session is still active, Spotify
                    // refreshes sp_dc automatically without touching the interactive login form.
                    view.loadUrl(SILENT_REFRESH_URL)

                    withTimeoutOrNull(WEBVIEW_TIMEOUT_MS) {
                        result.await()
                    } ?: run {
                        // One final cookie check on timeout in case the cookie arrived just before cutoff.
                        readPersistedSpotifyCookies(SILENT_REFRESH_URL)
                            ?.takeIf { it.spDc.isNotBlank() && it.spDc != rejectedSpDc }
                    }
                } finally {
                    runCatching {
                        webView?.apply {
                            stopLoading()
                            webViewClient = WebViewClient()
                            loadUrl("about:blank")
                            clearHistory()
                            removeAllViews()
                            destroy()
                        }
                    }
                    webView = null
                }
            }

        private fun readPersistedSpotifyCookies(currentUrl: String?): RefreshedSpotifyCookies? {
            val cookieManager = CookieManager.getInstance()
            val urls =
                linkedSetOf(
                    "https://open.spotify.com",
                    "https://accounts.spotify.com",
                    "https://spotify.com",
                )
            currentUrl?.let { raw ->
                val uri = runCatching { Uri.parse(raw) }.getOrNull()
                val host = uri?.host?.lowercase()
                if (host != null && (host == "spotify.com" || host.endsWith(".spotify.com"))) {
                    urls += "https://$host"
                }
            }
            val cookies = linkedMapOf<String, String>()
            cookieManager.flush()
            urls.forEach { url ->
                cookieManager
                    .getCookie(url)
                    ?.split(";")
                    ?.map(String::trim)
                    ?.filter(String::isNotBlank)
                    ?.forEach { part ->
                        val sep = part.indexOf('=')
                        if (sep <= 0) return@forEach
                        val k = part.substring(0, sep).trim()
                        val v = part.substring(sep + 1).trim()
                        if (k.isNotBlank()) cookies[k] = v
                    }
            }
            val spDc = cookies["sp_dc"].orEmpty()
            if (spDc.isBlank()) return null
            return RefreshedSpotifyCookies(spDc = spDc, spKey = cookies["sp_key"].orEmpty())
        }

        companion object {
            private const val SILENT_REFRESH_URL = "https://open.spotify.com/"
            private const val WEBVIEW_TIMEOUT_MS = 9_000L
            private const val MIN_ATTEMPT_INTERVAL_MS = 60_000L
            private const val DESKTOP_WEB_USER_AGENT =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36"
        }
    }
