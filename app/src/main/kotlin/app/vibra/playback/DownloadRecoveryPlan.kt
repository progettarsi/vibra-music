/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.playback

/** Per-download state, never shared with the foreground player's attempt controller. */
internal class DownloadRecoveryPlan(
    signedIn: Boolean,
    preferExternal: Boolean = false,
    private val allowYouTubeFallback: Boolean = true,
    private val maxExternalFailures: Int = DEFAULT_MAX_EXTERNAL_FAILURES,
) {
    private val stages = listOf(PlaybackStage.DIRECT, PlaybackStage.REFRESHED) +
        (if (signedIn) listOf(PlaybackStage.ANONYMOUS) else emptyList()) +
        listOf(PlaybackStage.INVIDIOUS, PlaybackStage.PIPED)

    @Volatile private var index = 0
    @Volatile private var tryExternal = preferExternal
    @Volatile var exhausted = !preferExternal && !allowYouTubeFallback
        private set
    @Volatile var activeExternalSourceId: String? = null
        private set

    private val failedExternalSourceIds = LinkedHashSet<String>()
    private var externalFailures = 0

    val stage: PlaybackStage get() = stages[index]

    val shouldTryExternal: Boolean get() = !exhausted && tryExternal

    @Synchronized
    fun failedExternalIds(): Set<String> = failedExternalSourceIds.toSet()

    @Synchronized
    fun markExternalActive(sourceId: String) {
        if (!exhausted && tryExternal) {
            activeExternalSourceId = sourceId
        }
    }

    @Synchronized
    fun markExternalUnavailable() {
        activeExternalSourceId = null
        tryExternal = false
        if (!allowYouTubeFallback) {
            exhausted = true
        }
    }

    @Synchronized
    fun exhaust() {
        activeExternalSourceId = null
        tryExternal = false
        exhausted = true
    }

    @Synchronized
    fun advance(): Boolean = advanceWithFailure().advanced

    @Synchronized
    fun advanceWithFailure(): AdvanceResult {
        if (exhausted) return AdvanceResult(advanced = false, failedExternalSourceId = null)
        if (tryExternal) {
            val failedSource = activeExternalSourceId
            activeExternalSourceId = null
            if (failedSource != null) {
                failedExternalSourceIds += failedSource
                externalFailures++
                if (externalFailures < maxExternalFailures) {
                    return AdvanceResult(advanced = true, failedExternalSourceId = failedSource)
                }
            }
            tryExternal = false
            if (!allowYouTubeFallback) {
                exhausted = true
                return AdvanceResult(advanced = false, failedExternalSourceId = failedSource)
            }
            return AdvanceResult(advanced = true, failedExternalSourceId = failedSource)
        }
        if (!allowYouTubeFallback) {
            exhausted = true
            return AdvanceResult(advanced = false, failedExternalSourceId = null)
        }
        if (index == stages.lastIndex) {
            exhausted = true
            return AdvanceResult(advanced = false, failedExternalSourceId = null)
        }
        index++
        return AdvanceResult(advanced = true, failedExternalSourceId = null)
    }

    internal data class AdvanceResult(
        val advanced: Boolean,
        val failedExternalSourceId: String?,
    )

    companion object {
        internal const val DEFAULT_MAX_EXTERNAL_FAILURES = 3
    }
}
