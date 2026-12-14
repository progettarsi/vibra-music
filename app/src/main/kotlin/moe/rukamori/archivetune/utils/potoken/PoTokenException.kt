/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils.potoken

/**
 * Thrown when BotGuard PoToken generation fails in a recoverable way
 * (e.g. timeout, network error). Callers should fall back to unauthenticated playback.
 */
open class PoTokenException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Thrown when the WebView renderer process hosting BotGuard crashed or was killed by the OS
 * (typically after prolonged backgrounding).
 */
class BotGuardRenderProcessGoneException(
    val didCrash: Boolean,
    message: String = "WebView renderer process gone (didCrash=$didCrash)",
) : PoTokenException(message)

/**
 * Thrown immediately while BotGuard is in failure cooldown so subsequent skips/retries fall back
 * in 0 ms instead of stalling behind repeated WebView timeouts.
 */
class BotGuardCooldownException(
    val remainingCooldownMs: Long,
    message: String = "BotGuard is in failure cooldown (${remainingCooldownMs}ms remaining)",
) : PoTokenException(message)

/**
 * Thrown when the system WebView is fundamentally broken (e.g. throws JavaScript SyntaxErrors).
 * Once this is thrown the generator marks itself as permanently unavailable for the process lifetime.
 */
class BrokenWebViewException(
    message: String,
) : Exception(message)

/**
 * Classifies a JavaScript error string into the appropriate exception type.
 */
fun classifyJsError(error: String): Exception =
    if (error.contains("SyntaxError")) {
        BrokenWebViewException(error)
    } else {
        PoTokenException(error)
    }
