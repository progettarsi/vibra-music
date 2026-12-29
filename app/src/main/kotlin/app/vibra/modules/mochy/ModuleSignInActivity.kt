/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy

import app.vibra.ui.theme.VibraIcons
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import app.vibra.modules.core.SignInCapability
import app.vibra.modules.core.VibraModuleRegistry
import app.vibra.modules.security.ModuleUrlGuard
import dagger.hilt.android.AndroidEntryPoint
import moe.rukamori.archivetune.R
import timber.log.Timber
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Isolated WebView sign-in activity for Mochy code modules (e.g., Tidal, Apple Music).
 * Only forwards request headers on declared `sessionOrigins` and preserves shared host WebView cookies on exit.
 */
@AndroidEntryPoint
class ModuleSignInActivity : ComponentActivity() {

    @Inject
    lateinit var registry: VibraModuleRegistry

    private var webView: WebView? = null
    private val completed = AtomicBoolean(false)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val moduleId = intent.getStringExtra(EXTRA_MODULE_ID).orEmpty()
        val entry = registry.entry(moduleId)
        val signIn = (entry?.module as? SignInCapability)
        val spec = signIn?.signInSpec
        if (signIn == null || spec == null) {
            finish()
            return
        }

        val declaredOrigins = spec.origins.mapNotNull(::originOf).toSet()
        val sessionOrigins = spec.sessionOrigins.mapNotNull(::originOf).toSet()
        val startOrigin = originOf(spec.startUrl)
        val baseAllowedOrigins = declaredOrigins + sessionOrigins
        if (!ModuleUrlGuard.isSafeRemoteUrl(spec.startUrl) ||
            startOrigin == null ||
            (spec.origins.isNotEmpty() && startOrigin !in baseAllowedOrigins)
        ) {
            finish()
            return
        }
        val allowedOrigins =
            if (spec.origins.isEmpty() && sessionOrigins.isNotEmpty()) {
                baseAllowedOrigins + startOrigin
            } else {
                baseAllowedOrigins
            }

        setContent {
            MaterialTheme {
                SignInScaffold(
                    title = spec.title.ifBlank { entry.module.info.name },
                    subtitle = spec.subtitle,
                    onClose = { finish() },
                    content = { modifier ->
                        AndroidView(
                            modifier = modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    webView = this
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    if (spec.desktopSite) {
                                        settings.userAgentString = DESKTOP_UA
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): Boolean {
                                            val reqUrl = request?.url?.toString()
                                            val reqOrigin = reqUrl?.let(::originOf)
                                            return reqUrl == null ||
                                                !ModuleUrlGuard.isSafeRemoteUrl(reqUrl) ||
                                                reqOrigin == null ||
                                                (allowedOrigins.isNotEmpty() && reqOrigin !in allowedOrigins)
                                        }

                                        override fun shouldInterceptRequest(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): android.webkit.WebResourceResponse? {
                                            val url = request?.url?.toString() ?: return null
                                            val origin = originOf(url)
                                            if (!completed.get() && origin != null && origin in sessionOrigins) {
                                                val headers = request.requestHeaders.orEmpty()
                                                var captured = false
                                                headers.forEach { (k, v) ->
                                                    if (signIn.onSignInHeader(k, v, url)) captured = true
                                                }
                                                CookieManager.getInstance().getCookie(url)?.let { cookie ->
                                                    if (signIn.onSignInHeader("Cookie", cookie, url)) captured = true
                                                }
                                                if (captured && completed.compareAndSet(false, true)) {
                                                    runOnUiThread {
                                                        setResult(RESULT_OK)
                                                        finish()
                                                    }
                                                }
                                            }
                                            return null
                                        }

                                        override fun onRenderProcessGone(
                                            view: WebView,
                                            detail: RenderProcessGoneDetail,
                                        ): Boolean {
                                            Timber.w(
                                                "ModuleSignInActivity: WebView render process gone (didCrash=%s)",
                                                detail.didCrash(),
                                            )
                                            if (webView === view) {
                                                webView = null
                                            }
                                            runCatching { (view.parent as? ViewGroup)?.removeView(view) }
                                            runCatching { view.destroy() }
                                            if (!isFinishing && !isDestroyed) {
                                                setResult(RESULT_CANCELED)
                                                finish()
                                            }
                                            return true
                                        }
                                    }
                                    loadUrl(spec.startUrl)
                                }
                            },
                        )
                    },
                )
            }
        }
    }

    override fun onDestroy() {
        webView?.let { view ->
            runCatching { view.stopLoading() }
            runCatching { view.clearHistory() }
            runCatching { view.clearCache(true) }
            runCatching { (view.parent as? ViewGroup)?.removeView(view) }
            runCatching { view.destroy() }
        }
        webView = null
        registry.refreshAll()
        super.onDestroy()
    }

    private fun originOf(rawUrl: String): String? {
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val port = uri.port
        val normalizedPort = if ((scheme == "https" && port == 443) || (scheme == "http" && port == 80)) -1 else port
        return if (normalizedPort > 0) "$scheme://$host:$normalizedPort" else "$scheme://$host"
    }

    companion object {
        private const val EXTRA_MODULE_ID = "module_id"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun intent(context: Context, moduleId: String): Intent =
            Intent(context, ModuleSignInActivity::class.java).putExtra(EXTRA_MODULE_ID, moduleId)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SignInScaffold(
    title: String,
    subtitle: String,
    onClose: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle.isNotBlank()) {
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(painterResource(VibraIcons.Back), contentDescription = null)
                    }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            content(Modifier)
        }
    }
}
