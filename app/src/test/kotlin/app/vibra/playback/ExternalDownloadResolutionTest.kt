/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.playback

import app.vibra.modules.core.ExternalAudioStream
import app.vibra.modules.core.ExternalSourceRouter
import app.vibra.modules.core.ExternalStreamFormat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import moe.rukamori.archivetune.db.entities.FormatEntity
import moe.rukamori.archivetune.playback.DownloadContentChangedException
import moe.rukamori.archivetune.playback.runRecoveringDownload
import moe.rukamori.archivetune.playback.stream.ResolvedAudioStream
import moe.rukamori.archivetune.playback.stream.StreamSource
import org.junit.Assert.*
import org.junit.Test

class ExternalDownloadResolutionTest {
    private fun flacStream(
        sourceId: String = "tidal-mod",
        url: String = "https://cdn.example.test/track.flac",
        qualityLabel: String = "24-bit/96kHz FLAC",
        codec: String? = "FLAC",
        sampleRateHz: Int? = 96_000,
        bitDepth: Int? = 24,
        bitrateKbps: Int? = 2_800,
        headers: Map<String, String> = mapOf("Authorization" to "Bearer tok"),
    ) = ExternalAudioStream(
        url = url,
        format = ExternalStreamFormat.PROGRESSIVE,
        headers = headers,
        sourceId = sourceId,
        sourceLabel = "Tidal Module",
        qualityLabel = qualityLabel,
        codec = codec,
        sampleRateHz = sampleRateHz,
        bitDepth = bitDepth,
        bitrateKbps = bitrateKbps,
    )

    private fun youtubeStream(
        url: String = "https://rr1.googlevideo.com/videoplayback?id=1",
        source: StreamSource = StreamSource.YOUTUBEI,
        stage: PlaybackStage = PlaybackStage.DIRECT,
    ) = ResolvedAudioStream(
        url = url,
        requestHeaders = emptyMap(),
        formatId = 251,
        mimeType = "audio/webm",
        codecs = "opus",
        bitrate = 128_000,
        sampleRate = 48_000,
        contentLength = 3_500_000L,
        expiresAtMs = 999_999L,
        authFingerprint = "yt-account",
        source = source,
        recoveryStage = stage,
    )

    @Test fun prePopulatedPlanFromDownloaderFactoryStillRoutesToExternalModule() {
        // Regression guard for P1: DownloaderFactory always registers a DownloadRecoveryPlan
        // before resolveDownloadDataSpec runs, so external routing must NOT require plan == null.
        val plan = DownloadRecoveryPlan(signedIn = false, preferExternal = true, allowYouTubeFallback = true)
        assertTrue(shouldTryExternalDownload(hasActiveAudioSources = true, plan = plan))

        var externalCalls = 0
        var youtubeCalls = 0
        val resolved =
            resolveDownloadStreamWithPlan(
                plan = plan,
                hasActiveExternalSources = true,
                allowYouTubeFallback = true,
                routeExternal = { skipIds ->
                    externalCalls++
                    assertTrue(skipIds.isEmpty())
                    ExternalSourceRouter.Route.External(flacStream())
                },
                mapExternalStream = { it.toResolvedDownloadStream(title = "Track", durationSeconds = 210) },
                resolveYouTubeDirect = {
                    youtubeCalls++
                    youtubeStream()
                },
                resolveYouTubeFallback = { error("Must not reach fallback") },
            )

        assertEquals(1, externalCalls)
        assertEquals(0, youtubeCalls)
        assertEquals(StreamSource.EXTERNAL, resolved.source)
        assertEquals("https://cdn.example.test/track.flac", resolved.url)
        assertEquals(mapOf("Authorization" to "Bearer tok"), resolved.requestHeaders)
        assertEquals("audio/flac", resolved.mimeType)
        assertEquals("FLAC", resolved.codecs)
        assertEquals(2_800_000, resolved.bitrate)
        assertEquals(96_000, resolved.sampleRate)
        assertEquals("tidal-mod", plan.activeExternalSourceId)
    }

    @Test fun externalFailureRetriesNextExternalViaSkipIdsThenFallsBackToYouTubeDirectWithoutLoop() {
        val plan = DownloadRecoveryPlan(signedIn = false, preferExternal = true, allowYouTubeFallback = true)
        val seenSkipIds = mutableListOf<Set<String>>()
        val reportedFailures = mutableListOf<String>()
        val attemptedSources = mutableListOf<String>()
        var resets = 0

        runRecoveringDownload(
            attempt = {
                val resolved =
                    resolveDownloadStreamWithPlan(
                        plan = plan,
                        hasActiveExternalSources = true,
                        allowYouTubeFallback = true,
                        routeExternal = { skipIds ->
                            seenSkipIds += skipIds
                            when {
                                "mod-a" !in skipIds -> ExternalSourceRouter.Route.External(flacStream(sourceId = "mod-a", url = "https://a.test/1.flac"))
                                "mod-b" !in skipIds -> ExternalSourceRouter.Route.External(flacStream(sourceId = "mod-b", url = "https://b.test/2.flac"))
                                else -> ExternalSourceRouter.Route.YouTube
                            }
                        },
                        mapExternalStream = { it.toResolvedDownloadStream() },
                        resolveYouTubeDirect = {
                            attemptedSources += "youtube-direct"
                            youtubeStream()
                        },
                        resolveYouTubeFallback = { stage ->
                            attemptedSources += "youtube-${stage.name}"
                            youtubeStream(stage = stage)
                        },
                    )
                if (resolved.source == StreamSource.EXTERNAL) {
                    attemptedSources += resolved.authFingerprint
                    throw IOException("HTTP 503 from external CDN")
                }
            },
            reset = { resets++ },
            recover = {
                val result = plan.advanceWithFailure()
                result.failedExternalSourceId?.let(reportedFailures::add)
                result.advanced
            },
            isCancelled = { false },
        )

        assertEquals(listOf(emptySet(), setOf("mod-a"), setOf("mod-a", "mod-b")), seenSkipIds)
        assertEquals(listOf("mod-a", "mod-b"), reportedFailures)
        assertEquals(
            listOf("external:mod-a:24-bit/96kHz FLAC", "external:mod-b:24-bit/96kHz FLAC", "youtube-direct"),
            attemptedSources,
        )
        assertEquals(2, resets)
        assertFalse(plan.shouldTryExternal)
        assertEquals(PlaybackStage.DIRECT, plan.stage)
    }

    @Test fun routeYouTubeFallsBackToYouTubeDirectInSameAttemptWithZeroResets() {
        val plan = DownloadRecoveryPlan(signedIn = false, preferExternal = true, allowYouTubeFallback = true)
        var attempts = 0
        var resets = 0
        var resolvedSource: StreamSource? = null

        runRecoveringDownload(
            attempt = {
                attempts++
                val resolved =
                    resolveDownloadStreamWithPlan(
                        plan = plan,
                        hasActiveExternalSources = true,
                        allowYouTubeFallback = true,
                        routeExternal = { ExternalSourceRouter.Route.YouTube },
                        mapExternalStream = { it.toResolvedDownloadStream() },
                        resolveYouTubeDirect = { youtubeStream() },
                        resolveYouTubeFallback = { error("Must not skip DIRECT") },
                    )
                resolvedSource = resolved.source
            },
            reset = { resets++ },
            recover = { fail("Must not fail/recover on Route.YouTube"); false },
            isCancelled = { false },
        )

        assertEquals(1, attempts)
        assertEquals(0, resets)
        assertEquals(StreamSource.YOUTUBEI, resolvedSource)
        assertFalse(plan.shouldTryExternal)
        assertEquals(PlaybackStage.DIRECT, plan.stage)
    }

    @Test fun routeExhaustedWhenYouTubeDisabledThrowsAndNeverCallsYouTubeOrLoops() {
        val plan = DownloadRecoveryPlan(signedIn = false, preferExternal = true, allowYouTubeFallback = false)
        var youtubeCalls = 0
        var externalCalls = 0

        assertThrows(IOException::class.java) {
            runRecoveringDownload(
                attempt = {
                    val resolved =
                        resolveDownloadStreamWithPlan(
                            plan = plan,
                            hasActiveExternalSources = true,
                            allowYouTubeFallback = false,
                            routeExternal = { skipIds ->
                                externalCalls++
                                if ("mod-a" !in skipIds) {
                                    ExternalSourceRouter.Route.External(flacStream(sourceId = "mod-a"))
                                } else {
                                    ExternalSourceRouter.Route.Exhausted
                                }
                            },
                            mapExternalStream = { it.toResolvedDownloadStream() },
                            resolveYouTubeDirect = {
                                youtubeCalls++
                                youtubeStream()
                            },
                            resolveYouTubeFallback = {
                                youtubeCalls++
                                youtubeStream(stage = it)
                            },
                        )
                    if (resolved.source == StreamSource.EXTERNAL) {
                        throw IOException("HTTP 404")
                    }
                },
                reset = {},
                recover = { plan.advance() },
                isCancelled = { false },
            )
        }

        assertEquals(0, youtubeCalls)
        assertEquals(2, externalCalls)
        assertTrue(plan.exhausted)

        // Subsequent Media3 minRetryCount invocations must short-circuit before calling routeExternal again.
        assertThrows(IOException::class.java) {
            resolveDownloadStreamWithPlan(
                plan = plan,
                hasActiveExternalSources = true,
                allowYouTubeFallback = false,
                routeExternal = {
                    externalCalls++
                    ExternalSourceRouter.Route.External(flacStream())
                },
                mapExternalStream = { it.toResolvedDownloadStream() },
                resolveYouTubeDirect = { youtubeStream() },
                resolveYouTubeFallback = { youtubeStream(stage = it) },
            )
        }
        assertEquals(2, externalCalls)
    }

    @Test fun partialRepresentationMismatchRestartsExternalOnceWithoutAdvancingStageOrReportingFailure() {
        val plan = DownloadRecoveryPlan(signedIn = false, preferExternal = true, allowYouTubeFallback = true)
        var attempts = 0
        var resets = 0
        var cacheHasStaleYouTubeSpans = true
        var youtubeCalls = 0
        var reportedExternalFailures = 0

        runRecoveringDownload(
            attempt = {
                attempts++
                val resolved =
                    resolveDownloadStreamWithPlan(
                        plan = plan,
                        hasActiveExternalSources = true,
                        allowYouTubeFallback = true,
                        routeExternal = { ExternalSourceRouter.Route.External(flacStream()) },
                        mapExternalStream = { it.toResolvedDownloadStream() },
                        resolveYouTubeDirect = {
                            youtubeCalls++
                            youtubeStream()
                        },
                        resolveYouTubeFallback = { youtubeStream(stage = it) },
                    )
                val ytSig = downloadRepresentationSignature(youtubeStream())
                val extSig = downloadRepresentationSignature(resolved)
                if (cacheHasStaleYouTubeSpans && ytSig != extSig) {
                    throw DownloadContentChangedException()
                }
            },
            reset = {
                resets++
                cacheHasStaleYouTubeSpans = false
            },
            recover = {
                reportedExternalFailures++
                plan.advance()
            },
            isCancelled = { false },
        )

        assertEquals(2, attempts)
        assertEquals(1, resets)
        assertEquals(0, youtubeCalls)
        assertEquals(0, reportedExternalFailures)
        assertTrue(plan.shouldTryExternal)
    }

    @Test fun cancellationAndInterruptionPropagateWithoutFallingBackToYouTube() {
        val plan = DownloadRecoveryPlan(signedIn = false, preferExternal = true, allowYouTubeFallback = true)
        var youtubeCalls = 0

        assertThrows(CancellationException::class.java) {
            resolveDownloadStreamWithPlan(
                plan = plan,
                hasActiveExternalSources = true,
                allowYouTubeFallback = true,
                routeExternal = { throw CancellationException("cancelled") },
                mapExternalStream = { it.toResolvedDownloadStream() },
                resolveYouTubeDirect = {
                    youtubeCalls++
                    youtubeStream()
                },
                resolveYouTubeFallback = { youtubeStream(stage = it) },
            )
        }

        assertThrows(InterruptedException::class.java) {
            resolveDownloadStreamWithPlan(
                plan = plan,
                hasActiveExternalSources = true,
                allowYouTubeFallback = true,
                routeExternal = { throw InterruptedException("interrupted") },
                mapExternalStream = { it.toResolvedDownloadStream() },
                resolveYouTubeDirect = {
                    youtubeCalls++
                    youtubeStream()
                },
                resolveYouTubeFallback = { youtubeStream(stage = it) },
            )
        }

        assertEquals(0, youtubeCalls)
    }

    @Test fun formatEntityForExternalDownloadOverwritesStaleYouTubeFieldsAndRecognizesHiResLossless() {
        val staleYouTubeFormat =
            FormatEntity(
                id = "vid123",
                itag = 251,
                mimeType = "audio/webm",
                codecs = "opus",
                bitrate = 128_000,
                sampleRate = 48_000,
                contentLength = 3_500_000L,
                loudnessDb = -7.2,
                perceptualLoudnessDb = -6.8,
                playbackUrl = "https://youtube.com/ptracking",
            )
        val resolvedFlac =
            flacStream(
                codec = "FLAC",
                sampleRateHz = 96_000,
                bitDepth = 24,
                bitrateKbps = null, // unknown kbps must NOT inherit 128kbps from YouTube
            ).toResolvedDownloadStream()

        val formatEntity =
            resolveDownloadFormatEntity(
                mediaId = "vid123",
                resolved = resolvedFlac,
                existingFormat = staleYouTubeFormat,
                observedContentLength = 42_000_000L,
            )

        assertEquals(-1, formatEntity.itag)
        assertEquals("audio/flac", formatEntity.mimeType)
        assertEquals("FLAC", formatEntity.codecs)
        assertEquals(0, formatEntity.bitrate)
        assertEquals(96_000, formatEntity.sampleRate)
        assertEquals(42_000_000L, formatEntity.contentLength)
        assertEquals(-7.2, formatEntity.loudnessDb)
        assertEquals(-6.8, formatEntity.perceptualLoudnessDb)
        assertNull(formatEntity.playbackUrl)

        val qualityProfile = AudioQualityProfile.fromFormatEntity(formatEntity)
        assertTrue(qualityProfile.isLossless)
        assertTrue(qualityProfile.isHiRes)
        assertEquals(AudioQualityProfile.TIER_HI_RES_LOSSLESS, qualityProfile.tier)
    }

    @Test fun playbackCacheReusePolicySkipsYouTubeCacheWhenExternalModulesAreActiveOnline() {
        val externalPlan = DownloadRecoveryPlan(signedIn = false, preferExternal = true, allowYouTubeFallback = true)

        // Online + active external module + still in external phase -> must NOT reuse YouTube playerCache.
        assertFalse(canReusePlaybackCacheForDownload(hasActiveAudioSources = true, isOnline = true, plan = externalPlan))
        // Offline -> allow reusing already cached playback audio.
        assertTrue(canReusePlaybackCacheForDownload(hasActiveAudioSources = true, isOnline = false, plan = externalPlan))
        // No active external modules -> allow reusing playerCache.
        assertTrue(canReusePlaybackCacheForDownload(hasActiveAudioSources = false, isOnline = true, plan = DownloadRecoveryPlan(false)))

        // After external fallback reaches YouTube DIRECT -> allow reusing YouTube playerCache.
        externalPlan.markExternalUnavailable()
        assertTrue(canReusePlaybackCacheForDownload(hasActiveAudioSources = true, isOnline = true, plan = externalPlan))

        // After advancing past DIRECT (REFRESHED) -> never reuse playerCache.
        assertTrue(externalPlan.advance())
        assertFalse(canReusePlaybackCacheForDownload(hasActiveAudioSources = true, isOnline = true, plan = externalPlan))
    }

    @Test fun nullPlanStillPermitsExternalRoutingWhenAudioSourcesAreActive() {
        assertTrue(shouldTryExternalDownload(hasActiveAudioSources = true, plan = null))
        assertFalse(shouldTryExternalDownload(hasActiveAudioSources = false, plan = null))

        val resolved =
            resolveDownloadStreamWithPlan(
                plan = null,
                hasActiveExternalSources = true,
                allowYouTubeFallback = true,
                routeExternal = { ExternalSourceRouter.Route.External(flacStream(codec = null, url = "https://cdn.test/a.flac")) },
                mapExternalStream = { it.toResolvedDownloadStream() },
                resolveYouTubeDirect = { youtubeStream() },
                resolveYouTubeFallback = { youtubeStream(stage = it) },
            )
        assertEquals(StreamSource.EXTERNAL, resolved.source)
        assertEquals("audio/flac", resolved.mimeType)
        assertEquals("FLAC", resolved.codecs)
    }

    @Test fun downloadUtilGuardWiringKeepsExternalModulesReachableAndUnified() {
        val downloadUtilFile =
            listOf(
                File("src/main/kotlin/moe/rukamori/archivetune/playback/DownloadUtil.kt"),
                File("app/src/main/kotlin/moe/rukamori/archivetune/playback/DownloadUtil.kt"),
            ).firstOrNull(File::exists)
        assertNotNull("Expected DownloadUtil.kt to exist", downloadUtilFile)
        val source = checkNotNull(downloadUtilFile).readText()

        assertFalse(
            "Dead-code guard recoveryPlans[mediaId] == null must not reappear",
            source.contains("recoveryPlans[mediaId] == null"),
        )
        assertTrue(source.contains("preferExternal = externalSourceRouter.hasActiveAudioSources()"))
        assertTrue(source.contains("allowYouTubeFallback = externalSourceRouter.isYouTubeEnabled()"))
        assertTrue(source.contains("resolveDownloadStreamWithPlan("))
        assertTrue(source.contains("canReusePlaybackCacheForDownload("))
        assertTrue(source.contains("resolveDownloadFormatEntity("))
        assertTrue(source.contains("pendingMetadataWrites.remove(mediaId)"))
        assertTrue(source.contains("externalSourceRouter.reportExternalPlaybackFailure("))
    }
}
