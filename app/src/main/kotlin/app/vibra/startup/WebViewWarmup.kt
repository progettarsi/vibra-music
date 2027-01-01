/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.startup

import android.content.Context
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.withTimeoutOrNull

/** Only speculative warmup waits here. A real login or playback request can use WebView immediately. */
internal suspend fun prepareWebViewRuntime(context: Context) {
    val ready = CompletableDeferred<Unit>()
    try {
        WebViewCompat.startUpWebView(
            context.applicationContext,
            WebViewStartUpConfig.Builder(Dispatchers.IO.asExecutor()).build(),
            object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                override fun onResult(result: WebViewStartUpResult) {
                    ready.complete(Unit)
                }

                override fun onError(error: WebViewStartupException) {
                    ready.complete(Unit)
                }
            },
        )
        withTimeoutOrNull(4_000L) { ready.await() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: RuntimeException) {
        // The installed provider can be missing or updating. Keep the existing on-demand path.
    }
}
