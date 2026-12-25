/*
 * Vibra (2026) — architectural Guard Tests for issue #10:
 * pre-delivery >1 MiB stream probing (including cached GVS minter and untracked/preload paths),
 * cancellable OkHttp probe execution, 10-minute client exclusion + cache invalidation, and
 * lock-free strictly anonymous foreground hedge.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.playback

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStreamProbeGuardTest {
    private fun locate(relativePath: String): File =
        listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
        ).firstOrNull { it.isFile } ?: error("Could not locate $relativePath")

    @Test
    fun `PlaybackFallbackResolver probeNative checks preDeliveryProbed instead of gvsPoTokenMinterGeneration and is cancellable`() {
        val source = locate("app/vibra/playback/PlaybackFallbackResolver.kt").readText()
        val probeStart = source.indexOf("private suspend fun probeNative(")
        assertTrue("probeNative() not found", probeStart >= 0)
        val probeSection = source.substring(probeStart)

        assertFalse(
            "probeNative() must NEVER skip probing solely because gvsPoTokenMinterGeneration != null",
            probeSection.contains("if (stream.gvsPoTokenMinterGeneration != null) return"),
        )
        assertTrue(
            "probeNative() must skip only when stream.preDeliveryProbed is true",
            probeSection.contains("if (stream.preDeliveryProbed) return"),
        )
        assertTrue(
            "probeNative() must delegate range logic to StreamProbePolicy.probe",
            probeSection.contains("StreamProbePolicy.probe("),
        )
        assertTrue(
            "Range probe execution must cancel the OkHttp Call on coroutine cancellation",
            probeSection.contains("continuation.invokeOnCancellation { call.cancel() }"),
        )
        assertFalse(
            "Range probe execution must not use uninterruptible blocking .execute()",
            probeSection.contains(".execute().use"),
        )
    }

    @Test
    fun `PlaybackFallbackResolver probes both tracked and untracked preload paths and records rejected native clients`() {
        val source = locate("app/vibra/playback/PlaybackFallbackResolver.kt").readText()

        val untrackedStart = source.indexOf("private suspend fun resolveWithAnonymousFallback(")
        val untrackedEnd = source.indexOf("private suspend fun resolvePrimaryNativeWithProbe(", startIndex = untrackedStart)
        assertTrue("resolveWithAnonymousFallback() bounds not found", untrackedStart >= 0 && untrackedEnd > untrackedStart)
        val untrackedBlock = source.substring(untrackedStart, untrackedEnd)
        assertTrue(
            "Untracked/preload path must probe native streams via resolvePrimaryNativeWithProbe",
            untrackedBlock.contains("resolvePrimaryNativeWithProbe("),
        )

        val handleRejectedStart = source.indexOf("private fun handleRejectedNativeStream(")
        val handleRejectedEnd = source.indexOf("private fun isRetryableClientProbeRejection(", startIndex = handleRejectedStart)
        assertTrue("handleRejectedNativeStream() bounds not found", handleRejectedStart >= 0 && handleRejectedEnd > handleRejectedStart)
        val handleRejectedBlock = source.substring(handleRejectedStart, handleRejectedEnd)
        assertTrue(
            "Rejected native stream handler must report rejected GVS PO tokens on 403",
            handleRejectedBlock.contains("native.reportRejectedGvsPoToken("),
        )
        assertTrue(
            "Rejected native stream handler must exclude the rejected client via YTPlayerUtils.markStreamClientFailed",
            handleRejectedBlock.contains("YTPlayerUtils.markStreamClientFailed("),
        )
        assertTrue(
            "Rejected native stream handler must invalidate cached stream URLs",
            handleRejectedBlock.contains("YTPlayerUtils.invalidateCachedStreamUrls("),
        )
        assertTrue(
            "Rejected native stream handler must use explicit c= client extraction",
            handleRejectedBlock.contains("StreamProbePolicy.extractExplicitClientKey("),
        )
    }

    @Test
    fun `YTPlayerUtils anonymous hedge helper is strictly anonymous and lock-free from BotGuard`() {
        val source = locate("moe/rukamori/archivetune/utils/YTPlayerUtils.kt").readText()
        val hedgeStart = source.indexOf("internal suspend fun resolveAnonymousDirectPlaybackData(")
        val hedgeEnd = source.indexOf("suspend fun playerResponseForPlayback(", startIndex = hedgeStart)
        assertTrue("resolveAnonymousDirectPlaybackData() bounds not found", hedgeStart >= 0 && hedgeEnd > hedgeStart)
        val hedgeBlock = source.substring(hedgeStart, hedgeEnd)

        assertTrue(
            "Anonymous hedge must use PlaybackAuthState.EMPTY",
            hedgeBlock.contains("PlaybackAuthState.EMPTY"),
        )
        assertTrue(
            "Anonymous hedge must pass setLogin = false",
            hedgeBlock.contains("setLogin = false"),
        )
        assertFalse(
            "Anonymous hedge must NEVER call mintWebPlaybackPoTokens (would block on BotGuard mutex)",
            hedgeBlock.contains("mintWebPlaybackPoTokens"),
        )
        assertFalse(
            "Anonymous hedge must NEVER touch BotGuardTokenGenerator",
            hedgeBlock.contains("BotGuardTokenGenerator"),
        )
        assertFalse(
            "Anonymous hedge must NEVER read or mutate global YouTube.currentPlaybackAuthState()",
            hedgeBlock.contains("currentPlaybackAuthState"),
        )
    }

    @Test
    fun `GvsPoTokenVerifier aligns unchecked prefix to true 1 MiB and marks probedBeyondPrefix only after 2xx probe`() {
        val source = locate("moe/rukamori/archivetune/playback/stream/GvsPoTokenVerifier.kt").readText()
        assertTrue(
            "GvsPoTokenVerifier must use 1_048_576L (1 MiB) as unchecked prefix threshold",
            source.contains("const val UNCHECKED_PREFIX_BYTES = 1_048_576L"),
        )
        assertTrue(
            "VerifiedGvsStream must only set probedBeyondPrefix = true after an HTTP 2xx probe",
            source.contains("return stream.copy(probedBeyondPrefix = true)"),
        )
    }
}
