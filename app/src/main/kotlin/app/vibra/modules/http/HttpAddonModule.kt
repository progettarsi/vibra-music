/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.http

import android.content.Context
import app.vibra.modules.core.AudioSourceCapability
import app.vibra.modules.core.CatalogSearchCapability
import app.vibra.modules.core.DeviceDecoders
import app.vibra.modules.core.DiagnosticsCapability
import app.vibra.modules.core.ExternalCatalogTrack
import app.vibra.modules.core.ExternalModule
import app.vibra.modules.core.ExternalModuleInfo
import app.vibra.modules.core.ExternalResolveResult
import app.vibra.modules.core.ExternalTrackMetadata
import app.vibra.modules.core.ExternalTrackQuery
import app.vibra.modules.core.LyricsCapability
import app.vibra.modules.core.MetadataCapability
import app.vibra.modules.core.ModuleCapability
import app.vibra.modules.core.ModuleChoice
import app.vibra.modules.core.ModuleDiagnosticStep
import app.vibra.modules.core.ModuleEcosystem
import app.vibra.modules.core.ModuleField
import app.vibra.modules.core.ModuleHealth
import app.vibra.modules.core.ModuleOption
import app.vibra.modules.core.TrackMatcher
import app.vibra.modules.security.ModuleUrlGuard
import okhttp3.OkHttpClient
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/** Runtime adapter for BitChord HTTP Addons and Mochy Web Modules. */
class HttpAddonModule(
    private val context: Context,
    override val info: ExternalModuleInfo,
    private val manifest: HttpAddonManifest,
    override val capabilities: Set<ModuleCapability>,
    baseUrl: String,
    httpClient: OkHttpClient,
) : ExternalModule,
    AudioSourceCapability,
    CatalogSearchCapability,
    LyricsCapability,
    MetadataCapability,
    DiagnosticsCapability {

    private val client = HttpAddonClient(
        rawBaseUrl = baseUrl,
        moduleId = info.id,
        moduleName = info.name,
        baseHttpClient = httpClient,
        initialManifest = manifest,
    )

    private val siteName = runCatching { URI(client.baseUrl).host }.getOrNull().orEmpty()
    private val rowAtmosIds = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var fieldValues: Map<String, String> = emptyMap()

    @Volatile
    private var lastHealth: ModuleHealth = if (manifest.requiresBitChordAuth) {
        ModuleHealth.BitChordExclusiveAuth
    } else {
        ModuleHealth.Ok(siteName.ifBlank { null })
    }

    override val fields: List<ModuleField> = manifest.settings
        .filter { it.key.isNotBlank() && !it.key.equals(HttpAddonClient.QUALITY_KEY, true) && !it.key.equals(HttpAddonClient.ATMOS_KEY, true) }
        .map { it.toModuleField() }

    override val choices: List<ModuleChoice> = if (ModuleCapability.AUDIO_SOURCE !in capabilities) {
        emptyList()
    } else {
        val qualityOptions = manifest.setting(HttpAddonClient.QUALITY_KEY)?.options.orEmpty()
            .mapNotNull { elem ->
                val obj = elem as? kotlinx.serialization.json.JsonObject
                val value = obj?.get("value").asQueryValue() ?: elem.asQueryValue() ?: return@mapNotNull null
                val label = obj?.get("label").asQueryValue() ?: value
                val desc = obj?.get("description").asQueryValue().orEmpty()
                ModuleOption(value, label, desc)
            }
            .ifEmpty {
                listOf(
                    ModuleOption(HttpAddonClient.TIER_LOSSLESS, "Lossless", "CD quality FLAC"),
                    ModuleOption(HttpAddonClient.TIER_HIRES, "Hi-Res", "Up to 24-bit / 192 kHz"),
                    ModuleOption(HttpAddonClient.TIER_HIGH, "High", "320 kbps"),
                    ModuleOption(HttpAddonClient.TIER_LOW, "Low", "Data saver"),
                )
            }
        listOf(
            ModuleChoice("quality", "Quality", qualityOptions),
            ModuleChoice(
                "mix",
                "Mix",
                listOf(
                    ModuleOption("stereo", "Stereo", "Standard mix"),
                    ModuleOption("atmos", "Dolby Atmos", "Immersive when available"),
                ),
            ),
        )
    }

    override fun onFieldsChanged(values: Map<String, String>) {
        fieldValues = values
    }

    override fun health(): ModuleHealth = if (client.bitchordAuthRequired) {
        ModuleHealth.BitChordExclusiveAuth
    } else {
        lastHealth
    }

    override suspend fun verifyHealth(): ModuleHealth {
        if (manifest.requiresBitChordAuth || client.bitchordAuthRequired) {
            lastHealth = ModuleHealth.BitChordExclusiveAuth
            return lastHealth
        }
        val mRes = client.manifest()
        lastHealth = mRes.fold(
            onSuccess = { ModuleHealth.Ok(siteName.ifBlank { "Ready" }) },
            onFailure = { err ->
                when (err) {
                    is BitChordExclusiveAuthException -> ModuleHealth.BitChordExclusiveAuth
                    is HttpAddonNotFound -> {
                        client.probeSearch().fold(
                            onSuccess = { ModuleHealth.Ok(siteName.ifBlank { "Ready" }) },
                            onFailure = { ModuleHealth.Unreachable(it.message ?: "Unreachable") },
                        )
                    }
                    is HttpAddonUnavailable -> ModuleHealth.Unreachable(err.message ?: "Unreachable")
                    else -> ModuleHealth.Rejected(err.message ?: "Rejected")
                }
            },
        )
        return lastHealth
    }

    override suspend fun resolve(
        track: ExternalTrackQuery,
        picks: Map<String, String>,
        isMetered: Boolean,
    ): ExternalResolveResult = diagnose(track, picks, isMetered) {}

    override suspend fun resolveById(
        trackId: String,
        picks: Map<String, String>,
        directStreamUrl: String?,
        isMetered: Boolean,
        stereoOnly: Boolean,
    ): ExternalResolveResult {
        if (ModuleCapability.AUDIO_SOURCE !in capabilities) {
            return ExternalResolveResult.Unavailable("${info.name} has no audio source")
        }
        if (manifest.requiresBitChordAuth || client.bitchordAuthRequired) {
            return ExternalResolveResult.BitChordAuthRequired
        }
        if (manifest.requiresLosslessOutput && !DeviceDecoders.hasLosslessOutput(context)) {
            return ExternalResolveResult.Unavailable("No lossless audio output connected")
        }
        val tier = effectiveTier(picks, isMetered)
        val mergedFields = fieldValuesWithQuality(picks, isMetered)
        if (!directStreamUrl.isNullOrBlank() && ModuleUrlGuard.isSafeRemoteUrl(directStreamUrl)) {
            val stream = client.toExternalAudioStream(
                response = HttpStreamResponse(url = directStreamUrl),
                matchedTitle = "",
                matchedArtist = "",
                matchedDurationMs = null,
                confidence = 1f,
                allowsDownload = manifest.downloadsAllowed,
                requiresLosslessOutput = manifest.requiresLosslessOutput,
                rowIsAtmos = trackId in rowAtmosIds,
            )
            if (stream != null) return ExternalResolveResult.Found(stream)
        }
        return fetchStreamResult(
            trackId = trackId,
            tier = tier,
            stereoOnly = stereoOnly,
            mergedFields = mergedFields,
            matchedTitle = "",
            matchedArtist = "",
            matchedDurationMs = null,
            confidence = 1f,
        )
    }

    override suspend fun searchCatalog(
        query: String,
        picks: Map<String, String>,
        limit: Int,
    ): List<ExternalCatalogTrack> {
        if (ModuleCapability.AUDIO_SOURCE !in capabilities) return emptyList()
        if (manifest.requiresBitChordAuth || client.bitchordAuthRequired) return emptyList()
        val tier = effectiveTier(picks, isMetered = false)
        val preferAtmos = picks["mix"] == "atmos" && DeviceDecoders.supportsAtmos()
        val rows = client.search(
            query = query,
            tier = tier,
            fieldValues = fieldValuesWithQuality(picks, isMetered = false),
            preferAtmos = preferAtmos,
        ).getOrNull().orEmpty()
        return rows.take(limit).mapNotNull { row ->
            val id = row.resolvedId
            if (!row.isPlayable || id.isBlank() || row.title.isBlank()) return@mapNotNull null
            if (row.isDolbyAtmos) rowAtmosIds += id
            ExternalCatalogTrack(
                moduleId = info.id,
                moduleName = info.name,
                trackId = id,
                title = row.title,
                artist = row.resolvedArtist,
                album = row.resolvedAlbum,
                durationMs = row.durationMs,
                artworkUrl = row.artwork?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
                qualityLabel = row.audioQuality.ifBlank { row.format.uppercase() },
                isHiRes = row.isHiRes,
                isDolbyAtmos = row.isDolbyAtmos,
                directStreamUrl = row.streamURL?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
                isrc = row.isrc,
            )
        }
    }

    override suspend fun lyrics(track: ExternalTrackQuery): String? {
        if (ModuleCapability.LYRICS !in capabilities) return null
        return client.lyrics(track, fieldValues)
    }

    override suspend fun metadata(track: ExternalTrackQuery): ExternalTrackMetadata? {
        if (ModuleCapability.METADATA !in capabilities) return null
        return client.metadata(track, fieldValues)
    }

    override suspend fun diagnose(
        track: ExternalTrackQuery,
        picks: Map<String, String>,
        report: (ModuleDiagnosticStep) -> Unit,
    ): ExternalResolveResult = diagnose(track, picks, isMetered = false, report = report)

    private suspend fun diagnose(
        track: ExternalTrackQuery,
        picks: Map<String, String>,
        isMetered: Boolean,
        report: (ModuleDiagnosticStep) -> Unit,
    ): ExternalResolveResult {
        if (ModuleCapability.AUDIO_SOURCE !in capabilities) {
            return ExternalResolveResult.Unavailable("${info.name} does not play audio")
        }
        if (manifest.requiresBitChordAuth || client.bitchordAuthRequired) {
            report(ModuleDiagnosticStep("Auth", false, "Requires the official BitChord app"))
            return ExternalResolveResult.BitChordAuthRequired
        }
        if (manifest.requiresLosslessOutput && !DeviceDecoders.hasLosslessOutput(context)) {
            report(ModuleDiagnosticStep("Output", false, "Requires a wired/USB/HDMI lossless output"))
            return ExternalResolveResult.Unavailable("No lossless audio output connected")
        }

        val tier = effectiveTier(picks, isMetered)
        val preferAtmos = picks["mix"] == "atmos" && DeviceDecoders.supportsAtmos()
        val mergedFields = fieldValuesWithQuality(picks, isMetered)
        val query = "${track.artists.firstOrNull().orEmpty()} ${TrackMatcher.coreTitle(track.title)}".trim()
        report(ModuleDiagnosticStep("Search", null, "Searching ${info.name}…"))

        val searchResult = client.search(
            query = query,
            tier = tier,
            title = track.title,
            artist = track.artists.firstOrNull().orEmpty(),
            fieldValues = mergedFields,
            preferAtmos = preferAtmos,
        )
        val rows = searchResult.getOrElse { err ->
            return when (err) {
                is BitChordExclusiveAuthException -> {
                    lastHealth = ModuleHealth.BitChordExclusiveAuth
                    report(ModuleDiagnosticStep("Auth", false, "Requires the official BitChord app"))
                    ExternalResolveResult.BitChordAuthRequired
                }
                is HttpAddonNotFound -> {
                    report(ModuleDiagnosticStep("Search", false, "Not found on ${info.name}"))
                    ExternalResolveResult.NotFound("Not found on ${info.name}")
                }
                else -> {
                    val reason = err.message ?: "$siteName did not answer"
                    lastHealth = ModuleHealth.Unreachable(reason)
                    report(ModuleDiagnosticStep("Search", false, reason))
                    ExternalResolveResult.Unavailable(reason)
                }
            }
        }
        lastHealth = ModuleHealth.Ok(siteName.ifBlank { "Ready" })

        val rowById = rows.associateBy { it.resolvedId }
        val candidates = rows.mapNotNull { r ->
            val id = r.resolvedId
            if (!r.isPlayable || id.isBlank() || r.title.isBlank()) return@mapNotNull null
            if (r.isDolbyAtmos) rowAtmosIds += id
            TrackMatcher.Candidate(
                id = id,
                title = r.title,
                artist = r.resolvedArtist,
                album = r.resolvedAlbum,
                durationMs = r.durationMs,
                isrc = r.isrc,
                isDolbyAtmos = r.isDolbyAtmos,
                isHiRes = r.isHiRes,
            )
        }
        val best = TrackMatcher.ranked(track, candidates, preferAtmos = preferAtmos).firstOrNull()
        if (best == null) {
            report(ModuleDiagnosticStep("Search", false, "No matching track on ${info.name}"))
            return ExternalResolveResult.NotFound("No matching track on ${info.name}")
        }
        val row = rowById[best.candidate.id]
        report(ModuleDiagnosticStep("Search", true, "${best.candidate.title} · ${best.candidate.artist}"))

        row?.streamURL?.takeIf(ModuleUrlGuard::isSafeRemoteUrl)?.let { direct ->
            val directStream = client.toExternalAudioStream(
                response = HttpStreamResponse(url = direct, format = row.format, audioQuality = row.audioQuality),
                matchedTitle = best.candidate.title,
                matchedArtist = best.candidate.artist,
                matchedDurationMs = best.candidate.durationMs,
                confidence = best.score,
                allowsDownload = manifest.downloadsAllowed,
                requiresLosslessOutput = manifest.requiresLosslessOutput,
                rowIsAtmos = best.candidate.isDolbyAtmos,
            )
            if (directStream != null) {
                report(ModuleDiagnosticStep("Stream", true, directStream.qualityLabel))
                return ExternalResolveResult.Found(directStream)
            }
        }

        report(ModuleDiagnosticStep("Stream", null, "Requesting stream…"))
        val result = fetchStreamResult(
            trackId = best.candidate.id,
            tier = tier,
            stereoOnly = !preferAtmos && !best.candidate.isDolbyAtmos,
            mergedFields = mergedFields,
            matchedTitle = best.candidate.title,
            matchedArtist = best.candidate.artist,
            matchedDurationMs = best.candidate.durationMs,
            confidence = best.score,
        )
        when (result) {
            is ExternalResolveResult.Found -> report(ModuleDiagnosticStep("Stream", true, result.stream.qualityLabel))
            is ExternalResolveResult.NotFound -> report(ModuleDiagnosticStep("Stream", false, result.reason))
            is ExternalResolveResult.Unavailable -> report(ModuleDiagnosticStep("Stream", false, result.reason))
            ExternalResolveResult.BitChordAuthRequired -> report(ModuleDiagnosticStep("Auth", false, "Requires the official BitChord app"))
        }
        return result
    }

    private suspend fun fetchStreamResult(
        trackId: String,
        tier: String,
        stereoOnly: Boolean,
        mergedFields: Map<String, String>,
        matchedTitle: String,
        matchedArtist: String,
        matchedDurationMs: Long?,
        confidence: Float,
    ): ExternalResolveResult {
        val streamRes = client.stream(trackId, tier, stereoOnly = stereoOnly, fieldValues = mergedFields)
        val payload = streamRes.getOrElse { err ->
            return when (err) {
                is BitChordExclusiveAuthException -> ExternalResolveResult.BitChordAuthRequired
                is HttpAddonNotFound -> ExternalResolveResult.NotFound("Stream not found on ${info.name}")
                else -> ExternalResolveResult.Unavailable(err.message ?: "Stream unavailable")
            }
        }
        if (!payload.error.isNullOrBlank() && payload.resolvedUrl.isBlank()) {
            return ExternalResolveResult.Unavailable(payload.error)
        }
        val stream = client.toExternalAudioStream(
            response = payload,
            matchedTitle = matchedTitle,
            matchedArtist = matchedArtist,
            matchedDurationMs = matchedDurationMs,
            confidence = confidence,
            allowsDownload = manifest.downloadsAllowed,
            requiresLosslessOutput = manifest.requiresLosslessOutput,
            rowIsAtmos = trackId in rowAtmosIds,
        ) ?: return ExternalResolveResult.Unavailable("No playable unencrypted stream returned")

        if (tier == HttpAddonClient.TIER_HIRES && !DeviceDecoders.canPlay(stream)) {
            val fallbackPayload = client.stream(trackId, HttpAddonClient.TIER_LOSSLESS, stereoOnly = stereoOnly, fieldValues = mergedFields).getOrNull()
            val fallbackStream = fallbackPayload?.let {
                client.toExternalAudioStream(
                    response = it,
                    matchedTitle = matchedTitle,
                    matchedArtist = matchedArtist,
                    matchedDurationMs = matchedDurationMs,
                    confidence = confidence,
                    allowsDownload = manifest.downloadsAllowed,
                    requiresLosslessOutput = manifest.requiresLosslessOutput,
                    rowIsAtmos = trackId in rowAtmosIds,
                )
            }
            if (fallbackStream != null && DeviceDecoders.canPlay(fallbackStream)) {
                return ExternalResolveResult.Found(fallbackStream)
            }
        }
        return ExternalResolveResult.Found(stream)
    }

    private fun effectiveTier(picks: Map<String, String>, isMetered: Boolean): String {
        if (isMetered) return HttpAddonClient.TIER_HIGH
        return picks["quality"]?.takeIf { it.isNotBlank() }
            ?: manifest.setting(HttpAddonClient.QUALITY_KEY)?.defaultValue
            ?: manifest.setting(HttpAddonClient.QUALITY_KEY)?.optionValues?.firstOrNull()
            ?: HttpAddonClient.TIER_LOSSLESS
    }

    private fun fieldValuesWithQuality(picks: Map<String, String>, isMetered: Boolean): Map<String, String> {
        if (isMetered) return fieldValues - HttpAddonClient.QUALITY_KEY
        val pickedQuality = picks["quality"]?.takeIf { it.isNotBlank() } ?: return fieldValues
        return fieldValues + (HttpAddonClient.QUALITY_KEY to pickedQuality)
    }
}
