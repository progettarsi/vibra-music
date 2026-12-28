/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.builtin

import app.vibra.modules.core.AudioSourceCapability
import app.vibra.modules.core.CatalogSearchCapability
import app.vibra.modules.core.DiagnosticsCapability
import app.vibra.modules.core.ExternalCatalogTrack
import app.vibra.modules.core.ExternalModule
import app.vibra.modules.core.ExternalModuleInfo
import app.vibra.modules.core.ExternalResolveResult
import app.vibra.modules.core.ExternalTrackQuery
import app.vibra.modules.core.FieldKind
import app.vibra.modules.core.ModuleCapability
import app.vibra.modules.core.ModuleChoice
import app.vibra.modules.core.ModuleDiagnosticStep
import app.vibra.modules.core.ModuleEcosystem
import app.vibra.modules.core.ModuleField
import app.vibra.modules.core.ModuleHealth
import app.vibra.modules.core.ModuleOption
import app.vibra.modules.core.TrackMatcher
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Built-in JioSaavn audio source and catalog search module.
 * Preinstalled in vibra and disabled by default so there is zero runtime overhead unless enabled.
 */
class JioSaavnModule(
    baseHttpClient: OkHttpClient,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ExternalModule, AudioSourceCapability, CatalogSearchCapability, DiagnosticsCapability {

    private val client = JioSaavnClient(baseHttpClient, MODULE_ID)

    private data class CachedTrack(
        val track: JioSaavnTrack,
        val cachedAtMs: Long,
    )

    private val endpointGeneration = AtomicLong(0L)
    private val trackCacheLock = Any()
    private val trackCache = object : LinkedHashMap<String, CachedTrack>(MAX_TRACK_CACHE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedTrack>?): Boolean =
            size > MAX_TRACK_CACHE
    }

    override val info: ExternalModuleInfo = ExternalModuleInfo(
        id = MODULE_ID,
        name = "JioSaavn",
        version = "1.0",
        description = "Stream and search music from JioSaavn (up to 320 kbps AAC).",
        ecosystem = ModuleEcosystem.BUILT_IN,
        author = "vibra",
        sourceUrl = "https://www.jiosaavn.com",
    )

    override val capabilities: Set<ModuleCapability> = setOf(ModuleCapability.AUDIO_SOURCE)

    override val choices: List<ModuleChoice> = listOf(
        ModuleChoice(
            id = CHOICE_QUALITY,
            label = "Quality",
            options = listOf(
                ModuleOption("HIGH", "High", "320 kbps AAC"),
                ModuleOption("MEDIUM", "Balanced", "160 kbps AAC"),
                ModuleOption("LOW", "Data saver", "96 kbps AAC"),
            ),
        ),
    )

    override val fields: List<ModuleField> = listOf(
        ModuleField(
            id = FIELD_API_BASE_URL,
            label = "Custom API endpoint",
            kind = FieldKind.TEXT,
            default = "",
            hint = JioSaavnClient.DEFAULT_ENDPOINT,
            description = "Optional custom JioSaavn api.php HTTPS endpoint. Leave blank to use the default.",
        ),
    )

    override fun onFieldsChanged(values: Map<String, String>) {
        val raw = values[FIELD_API_BASE_URL].orEmpty()
        if (client.updateCustomEndpoint(raw)) {
            endpointGeneration.incrementAndGet()
            clearTrackCache()
        }
    }

    /**
     * Reflects persistent local configuration health only.
     * Transient network/HTTP errors during playback return [ExternalResolveResult.Unavailable]
     * without latching `Unreachable`, allowing `ExternalPluginCircuitBreaker` to manage cooldown and recovery.
     */
    override fun health(): ModuleHealth = when (val cfg = client.currentEndpoint()) {
        is JioSaavnClient.EndpointConfig.Valid -> ModuleHealth.Ok(cfg.url.host)
        is JioSaavnClient.EndpointConfig.Invalid -> ModuleHealth.Rejected(cfg.reason)
    }

    override suspend fun verifyHealth(): ModuleHealth {
        val cfg = client.currentEndpoint()
        if (cfg is JioSaavnClient.EndpointConfig.Invalid) {
            return ModuleHealth.Rejected(cfg.reason)
        }
        val valid = cfg as JioSaavnClient.EndpointConfig.Valid
        return client.searchSongs("Blinding Lights", limit = 1).fold(
            onSuccess = { ModuleHealth.Ok(valid.url.host) },
            onFailure = { ModuleHealth.Unreachable(it.message ?: "Could not reach JioSaavn") },
        )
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
        // Explicitly ignore `directStreamUrl`: pinned external items may carry placeholder URIs
        // (e.g. `https://vibra.local/...`) and must always resolve fresh with active quality/metered choices.
        val cfg = client.currentEndpoint()
        if (cfg is JioSaavnClient.EndpointConfig.Invalid) {
            return ExternalResolveResult.Unavailable(cfg.reason)
        }
        val id = trackId.trim()
        if (id.isEmpty()) return ExternalResolveResult.NotFound("Missing JioSaavn track ID")

        val gen = endpointGeneration.get()
        val cached = getCachedTrack(id)
        val track = if (cached != null && !cached.encryptedMediaUrl.isNullOrBlank()) {
            cached
        } else {
            val fetched = client.getSongById(id).getOrElse { err ->
                return ExternalResolveResult.Unavailable(err.message ?: "JioSaavn request failed")
            } ?: return ExternalResolveResult.NotFound("Track not found on JioSaavn")
            cacheTrack(fetched, gen)
            fetched
        }

        val quality = effectiveQuality(picks, isMetered)
        val stream = client.buildStream(
            track = track,
            quality = quality,
            matchedTitle = track.title,
            matchedArtist = track.artist,
            matchedDurationMs = track.durationMs,
            confidence = 1f,
        ) ?: return ExternalResolveResult.NotFound("No playable stream URL returned")

        return ExternalResolveResult.Found(stream)
    }

    override suspend fun searchCatalog(
        query: String,
        picks: Map<String, String>,
        limit: Int,
    ): List<ExternalCatalogTrack> {
        if (limit <= 0) return emptyList()
        if (client.currentEndpoint() is JioSaavnClient.EndpointConfig.Invalid) return emptyList()
        val gen = endpointGeneration.get()
        val rows = client.searchSongs(query, limit.coerceIn(1, 30)).getOrNull().orEmpty()
        rows.forEach { cacheTrack(it, gen) }
        return rows.take(limit).map { row ->
            ExternalCatalogTrack(
                moduleId = MODULE_ID,
                moduleName = info.name,
                trackId = row.id,
                title = row.title,
                artist = row.artist,
                album = row.album,
                durationMs = row.durationMs,
                artworkUrl = row.artworkUrl,
                qualityLabel = if (row.has320Kbps) "320 kbps AAC" else "160 kbps AAC",
                isHiRes = false,
                isDolbyAtmos = false,
                directStreamUrl = null,
                isrc = null,
            )
        }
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
        val cfg = client.currentEndpoint()
        if (cfg is JioSaavnClient.EndpointConfig.Invalid) {
            report(ModuleDiagnosticStep("Endpoint", false, cfg.reason))
            return ExternalResolveResult.Unavailable(cfg.reason)
        }

        val cleanedTitle = JioSaavnCrypto.stripSoundtrackSuffix(track.title).ifBlank { track.title.trim() }
        val cleanedQuery = track.copy(title = cleanedTitle)
        val nonLatin = JioSaavnCrypto.hasNonLatinLetters(cleanedTitle)
        val searchTitle = if (nonLatin) {
            cleanedTitle
        } else {
            TrackMatcher.coreTitle(cleanedTitle).ifBlank { cleanedTitle }
        }
        val queryString = "${track.artists.firstOrNull().orEmpty().trim()} $searchTitle".trim()
        if (queryString.isEmpty()) {
            report(ModuleDiagnosticStep("Search", false, "Empty track query"))
            return ExternalResolveResult.NotFound("Empty track query")
        }

        val gen = endpointGeneration.get()
        report(ModuleDiagnosticStep("Search", null, "Searching JioSaavn…"))
        val rows = client.searchSongs(queryString, limit = 15).getOrElse { err ->
            val msg = err.message ?: "JioSaavn request failed"
            report(ModuleDiagnosticStep("Search", false, msg))
            return ExternalResolveResult.Unavailable(msg)
        }
        rows.forEach { cacheTrack(it, gen) }

        val matched = matchTrack(cleanedQuery, rows, useUnicodeMatcher = nonLatin || TrackMatcher.coreTitle(cleanedTitle).isEmpty())
        if (matched == null) {
            report(ModuleDiagnosticStep("Search", false, "No matching track"))
            return ExternalResolveResult.NotFound("No matching track")
        }
        val (topTrack, confidence) = matched
        report(ModuleDiagnosticStep("Search", true, "${topTrack.title} · ${topTrack.artist}"))

        report(ModuleDiagnosticStep("Stream", null, "Resolving audio stream…"))
        val playableTrack = if (!topTrack.encryptedMediaUrl.isNullOrBlank()) {
            topTrack
        } else {
            client.getSongById(topTrack.id).getOrElse { err ->
                val msg = err.message ?: "Could not fetch track details"
                report(ModuleDiagnosticStep("Stream", false, msg))
                return ExternalResolveResult.Unavailable(msg)
            }?.also { cacheTrack(it, gen) } ?: run {
                report(ModuleDiagnosticStep("Stream", false, "Track details unavailable"))
                return ExternalResolveResult.NotFound("Track details unavailable")
            }
        }

        val quality = effectiveQuality(picks, isMetered)
        val stream = client.buildStream(
            track = playableTrack,
            quality = quality,
            matchedTitle = playableTrack.title,
            matchedArtist = playableTrack.artist,
            matchedDurationMs = playableTrack.durationMs,
            confidence = confidence,
        ) ?: run {
            report(ModuleDiagnosticStep("Stream", false, "No playable stream URL"))
            return ExternalResolveResult.NotFound("No playable stream URL")
        }

        report(ModuleDiagnosticStep("Stream", true, stream.qualityLabel))
        return ExternalResolveResult.Found(stream)
    }

    override fun close() {
        clearTrackCache()
        client.close()
    }

    private fun effectiveQuality(picks: Map<String, String>, isMetered: Boolean): JioSaavnQuality {
        val picked = when (picks[CHOICE_QUALITY]?.uppercase(Locale.ROOT)) {
            "LOW" -> JioSaavnQuality.LOW
            "MEDIUM" -> JioSaavnQuality.MEDIUM
            else -> JioSaavnQuality.HIGH
        }
        return if (isMetered && picked == JioSaavnQuality.HIGH) {
            JioSaavnQuality.MEDIUM
        } else {
            picked
        }
    }

    private fun matchTrack(
        cleanedQuery: ExternalTrackQuery,
        rows: List<JioSaavnTrack>,
        useUnicodeMatcher: Boolean,
    ): Pair<JioSaavnTrack, Float>? {
        if (rows.isEmpty()) return null
        if (!useUnicodeMatcher) {
            val byId = rows.associateBy { it.id }
            val candidates = rows.map { row ->
                TrackMatcher.Candidate(
                    id = row.id,
                    title = JioSaavnCrypto.stripSoundtrackSuffix(row.title).ifBlank { row.title },
                    artist = row.artist,
                    album = row.album,
                    durationMs = row.durationMs,
                )
            }
            val top = TrackMatcher.ranked(cleanedQuery, candidates, preferAtmos = false).firstOrNull()
                ?: return null
            val row = byId[top.candidate.id] ?: return null
            return row to top.score
        }

        return matchTrackUnicode(cleanedQuery, rows)
    }

    /**
     * Deterministic Unicode-aware matcher for non-Latin (e.g. Hindi/Tamil/Punjabi) and mixed
     * non-Latin + ASCII digit titles where ASCII-only [TrackMatcher] strips alphabetic tokens.
     */
    private fun matchTrackUnicode(
        cleanedQuery: ExternalTrackQuery,
        rows: List<JioSaavnTrack>,
    ): Pair<JioSaavnTrack, Float>? {
        val qTokens = JioSaavnCrypto.unicodeTokens(cleanedQuery.title).toSet()
        if (qTokens.isEmpty()) return null
        val qArtistTokens = cleanedQuery.artists
            .map { JioSaavnCrypto.unicodeTokens(it).toSet() }
            .filter { it.isNotEmpty() }

        var best: Pair<JioSaavnTrack, Float>? = null
        for (row in rows) {
            val cleanCandidateTitle = JioSaavnCrypto.stripSoundtrackSuffix(row.title).ifBlank { row.title }
            val cTokens = JioSaavnCrypto.unicodeTokens(cleanCandidateTitle).toSet()
            if (cTokens.isEmpty()) continue

            val titleScore = unicodeJaccard(qTokens, cTokens)
            if (titleScore < 0.45f) continue

            val cArtistTokens = JioSaavnCrypto.unicodeTokens(row.artist).toSet()
            val artistScore = if (qArtistTokens.isEmpty() || cArtistTokens.isEmpty()) {
                0.5f
            } else {
                qArtistTokens.maxOf { qa -> unicodeArtistOverlap(qa, cArtistTokens) }
            }
            if (artistScore < 0.30f) continue

            val durationScore = durationSimilarity(cleanedQuery.durationMs, row.durationMs)
            if (durationScore == 0f) continue

            val versionPenalty = versionMismatchPenalty(cleanedQuery.title, cleanCandidateTitle)
            val total = (titleScore * 0.50f + artistScore * 0.35f + durationScore * 0.15f - versionPenalty)
                .coerceIn(0f, 1f)
            if (total >= UNICODE_MIN_SCORE && (best == null || total > best.second)) {
                best = row to total
            }
        }
        return best
    }

    private fun unicodeJaccard(a: Set<String>, b: Set<String>): Float {
        if (a == b) return 1.0f
        if (a.isEmpty() || b.isEmpty()) return 0f
        val intersection = a.intersect(b).size.toFloat()
        val union = a.union(b).size.toFloat()
        return intersection / union
    }

    private fun unicodeArtistOverlap(a: Set<String>, b: Set<String>): Float {
        if (a == b) return 1.0f
        if (a.isEmpty() || b.isEmpty()) return 0f
        val intersection = a.intersect(b).size.toFloat()
        val union = a.union(b).size.toFloat()
        val jaccard = intersection / union
        val containment = intersection / minOf(a.size, b.size).toFloat()
        return maxOf(jaccard, containment * 0.85f)
    }

    private fun durationSimilarity(expectedMs: Long?, actualMs: Long?): Float {
        if (expectedMs == null || expectedMs <= 0L || actualMs == null || actualMs <= 0L) return 0.7f
        val deltaSec = abs(expectedMs - actualMs) / 1000.0
        return when {
            deltaSec <= 3.0 -> 1.0f
            deltaSec <= 8.0 -> 0.85f
            deltaSec <= 15.0 -> 0.55f
            deltaSec <= 30.0 -> 0.25f
            else -> 0.0f
        }
    }

    private fun versionMismatchPenalty(queryTitle: String, candidateTitle: String): Float {
        for (regex in VERSION_MARKER_REGEXES) {
            if (regex.containsMatchIn(queryTitle) != regex.containsMatchIn(candidateTitle)) return 0.30f
        }
        return 0f
    }

    private fun cacheTrack(track: JioSaavnTrack, expectedGen: Long) {
        synchronized(trackCacheLock) {
            if (endpointGeneration.get() != expectedGen) return
            trackCache[track.id] = CachedTrack(track, nowMs())
        }
    }

    private fun getCachedTrack(id: String): JioSaavnTrack? {
        synchronized(trackCacheLock) {
            val entry = trackCache[id] ?: return null
            if (nowMs() - entry.cachedAtMs > TRACK_CACHE_TTL_MS) {
                trackCache.remove(id)
                return null
            }
            return entry.track
        }
    }

    private fun clearTrackCache() {
        synchronized(trackCacheLock) {
            trackCache.clear()
        }
    }

    companion object {
        const val MODULE_ID = "builtin.jiosaavn"
        const val CHOICE_QUALITY = "quality"
        const val FIELD_API_BASE_URL = "api_base_url"
        private const val MAX_TRACK_CACHE = 256
        private const val TRACK_CACHE_TTL_MS = 15 * 60 * 1000L
        private const val UNICODE_MIN_SCORE = 0.58f
        private val VERSION_MARKER_REGEXES = listOf(
            "live",
            "acoustic",
            "instrumental",
            "karaoke",
            "sped up",
            "slowed",
            "remix",
            "cover",
            "tribute",
        ).map { Regex("\\b${Regex.escape(it)}\\b", RegexOption.IGNORE_CASE) }
    }
}
