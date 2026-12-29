/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.quickjs

import app.vibra.modules.core.AudioSourceCapability
import app.vibra.modules.core.CatalogSearchCapability
import app.vibra.modules.core.DeviceDecoders
import app.vibra.modules.core.DiagnosticsCapability
import app.vibra.modules.core.ExternalAudioStream
import app.vibra.modules.core.ExternalCatalogTrack
import app.vibra.modules.core.ExternalModule
import app.vibra.modules.core.ExternalModuleInfo
import app.vibra.modules.core.ExternalResolveResult
import app.vibra.modules.core.ExternalStreamFormat
import app.vibra.modules.core.ExternalTrackQuery
import app.vibra.modules.core.ModuleCapability
import app.vibra.modules.core.ModuleChoice
import app.vibra.modules.core.ModuleDiagnosticStep
import app.vibra.modules.core.ModuleEcosystem
import app.vibra.modules.core.ModuleHealth
import app.vibra.modules.core.ModuleOption
import app.vibra.modules.core.SharedCalls
import app.vibra.modules.core.TrackMatcher
import app.vibra.modules.security.ModuleUrlGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runtime adapter for BitChord QuickJS module indexes (`category:*` -> `SpineModule`).
 * Fans out across all modules in the index in parallel with round-robin interleaving.
 */
class QuickJsModuleAdapter(
    override val info: ExternalModuleInfo,
    private val indexUrl: String,
    httpClient: OkHttpClient,
    private val quickJsPool: QuickJsPool,
) : ExternalModule, AudioSourceCapability, CatalogSearchCapability, DiagnosticsCapability {

    private val sandboxClient = ModuleUrlGuard.buildSandboxedClient(httpClient)
    private val json = Json { isLenient = true; ignoreUnknownKeys = true; explicitNulls = false }
    private val calls = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private data class CachedIndex(val modules: List<SpineModule>, val fetchedAtMs: Long)
    private data class LoadedJs(val module: SpineModule, val jsCode: String, val baseUrl: String)

    private val indexLock = Mutex()
    private var cachedIndex: CachedIndex? = null
    private val closed = AtomicBoolean(false)
    private val loadedModules = ConcurrentHashMap<String, LoadedJs>()
    private val loads = SharedCalls<LoadedJs>(ttlMs = 0L, scope = calls)
    private val searches = SharedCalls<SpineSearchResponse>(SEARCH_TTL_MS, calls)
    private val streams = SharedCalls<SpineStreamResponse>(STREAM_TTL_MS, calls)

    @Volatile
    private var lastHealth: ModuleHealth = ModuleHealth.Ok()

    override val capabilities: Set<ModuleCapability> = setOf(ModuleCapability.AUDIO_SOURCE)

    override val choices: List<ModuleChoice> = listOf(
        ModuleChoice(
            "quality",
            "Quality",
            listOf(
                ModuleOption("LOSSLESS", "Lossless", "FLAC / best available"),
                ModuleOption("HIGH", "High", "320 kbps"),
                ModuleOption("LOW", "Low", "Data saver"),
            ),
        ),
    )

    override fun health(): ModuleHealth = lastHealth

    override suspend fun verifyHealth(): ModuleHealth = withContext(Dispatchers.IO) {
        val result = fetchIndex(force = true)
        lastHealth = result.fold(
            onSuccess = { modules ->
                if (modules.isEmpty()) ModuleHealth.Rejected("Index listed no modules")
                else ModuleHealth.Ok("${modules.size} module${if (modules.size == 1) "" else "s"}")
            },
            onFailure = { ModuleHealth.Unreachable(it.message ?: "Could not reach index") },
        )
        lastHealth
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
        val sep = trackId.indexOf("::")
        if (sep <= 0) return ExternalResolveResult.NotFound("Invalid Spine track id")
        val modId = trackId.substring(0, sep)
        val upstreamId = trackId.substring(sep + 2)
        val modules = fetchIndex().getOrElse {
            return ExternalResolveResult.Unavailable(it.message ?: "Index unavailable")
        }
        val spine = modules.firstOrNull { it.id == modId }
            ?: return ExternalResolveResult.NotFound("Module $modId not in index")
        val loaded = loadSpineModule(spine).getOrElse {
            return ExternalResolveResult.Unavailable(it.message ?: "Module load failed")
        }
        val tier = effectiveTier(picks, isMetered)
        val streamResp = fetchStream(loaded, upstreamId, tier).getOrElse {
            return ExternalResolveResult.Unavailable(it.message ?: "Stream error")
        }
        val stream = toExternalStream(loaded.module, streamResp, "", "", null, 1f)
            ?: return streamResp.error?.takeIf { it.isNotBlank() }?.let { ExternalResolveResult.Unavailable(it) }
            ?: ExternalResolveResult.NotFound("No stream URL returned")
        return ExternalResolveResult.Found(stream)
    }

    override suspend fun searchCatalog(
        query: String,
        picks: Map<String, String>,
        limit: Int,
    ): List<ExternalCatalogTrack> {
        val modules = fetchIndex().getOrNull().orEmpty()
        if (modules.isEmpty()) return emptyList()
        val tier = effectiveTier(picks, isMetered = false)
        val perModule = fanOutSearch(modules, query, tier, limit = 15)
        val interleaved = interleaveRoundRobin(perModule, limit)
        return interleaved.mapNotNull { (spine, row) ->
            if (row.id.isBlank() || row.title.isBlank()) return@mapNotNull null
            ExternalCatalogTrack(
                moduleId = info.id,
                moduleName = spine.name.ifBlank { info.name },
                trackId = "${spine.id}::${row.id}",
                title = row.title,
                artist = row.artist,
                album = row.album.ifBlank { null },
                durationMs = row.duration.takeIf { it > 0 }?.times(1000L),
                artworkUrl = row.albumCover?.takeIf(ModuleUrlGuard::isSafeRemoteUrl),
                qualityLabel = row.audioQuality.ifBlank { row.format.uppercase() },
                isHiRes = spine.tags.any { it.contains("HI-RES", true) },
                isDolbyAtmos = spine.isDolbyAtmos,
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
        report(ModuleDiagnosticStep("Index", null, "Loading module index…"))
        val modules = fetchIndex().getOrElse { err ->
            val msg = err.message ?: "Could not reach index"
            lastHealth = ModuleHealth.Unreachable(msg)
            report(ModuleDiagnosticStep("Index", false, msg))
            return ExternalResolveResult.Unavailable(msg)
        }
        if (modules.isEmpty()) {
            report(ModuleDiagnosticStep("Index", false, "Index has no modules"))
            return ExternalResolveResult.Unavailable("Index has no modules")
        }
        report(ModuleDiagnosticStep("Index", true, "${modules.size} modules"))

        val tier = effectiveTier(picks, isMetered)
        val query = "${track.artists.firstOrNull().orEmpty()} ${TrackMatcher.coreTitle(track.title)}".trim()
        report(ModuleDiagnosticStep("Search", null, "Searching ${modules.size} modules…"))
        val perModule = fanOutSearch(modules, query, tier, limit = 15)
        val interleaved = interleaveRoundRobin(perModule, maxResults = 30)
        val candidates = interleaved.map { (spine, row) ->
            TrackMatcher.Candidate(
                id = "${spine.id}::${row.id}",
                title = row.title,
                artist = row.artist,
                album = row.album.ifBlank { null },
                durationMs = row.duration.takeIf { it > 0 }?.times(1000L),
                isDolbyAtmos = spine.isDolbyAtmos,
            )
        }
        val ranked = TrackMatcher.ranked(track, candidates, preferAtmos = DeviceDecoders.supportsAtmos())
        if (ranked.isEmpty()) {
            report(ModuleDiagnosticStep("Search", false, "No matching track"))
            return ExternalResolveResult.NotFound("No matching track")
        }
        val top = ranked.first()
        report(ModuleDiagnosticStep("Search", true, "${top.candidate.title} · ${top.candidate.artist}"))

        val modId = top.candidate.id.substringBefore("::")
        val upstreamId = top.candidate.id.substringAfter("::")
        val spine = modules.firstOrNull { it.id == modId }
            ?: return ExternalResolveResult.NotFound("Module missing")
        val loaded = loadSpineModule(spine).getOrElse {
            report(ModuleDiagnosticStep("Stream", false, it.message ?: "Load failed"))
            return ExternalResolveResult.Unavailable(it.message ?: "Load failed")
        }
        report(ModuleDiagnosticStep("Stream", null, "Resolving stream in ${spine.name}…"))
        val streamResp = fetchStream(loaded, upstreamId, tier).getOrElse {
            report(ModuleDiagnosticStep("Stream", false, it.message ?: "Stream error"))
            return ExternalResolveResult.Unavailable(it.message ?: "Stream error")
        }
        val stream = toExternalStream(
            spine = spine,
            resp = streamResp,
            matchedTitle = top.candidate.title,
            matchedArtist = top.candidate.artist,
            matchedDurationMs = top.candidate.durationMs,
            confidence = top.score,
        ) ?: run {
            val msg = streamResp.error?.takeIf { it.isNotBlank() } ?: "No playable stream URL"
            report(ModuleDiagnosticStep("Stream", false, msg))
            return if (streamResp.error.isNullOrBlank()) {
                ExternalResolveResult.NotFound(msg)
            } else {
                ExternalResolveResult.Unavailable(msg)
            }
        }
        report(ModuleDiagnosticStep("Stream", true, stream.qualityLabel))
        lastHealth = ModuleHealth.Ok("${modules.size} modules")
        return ExternalResolveResult.Found(stream)
    }

    override fun close() {
        closed.set(true)
        calls.cancel()
        quickJsPool.unloadByPrefix("${info.id}:")
        loadedModules.clear()
        loads.clear()
        searches.clear()
        streams.clear()
    }

    private suspend fun fetchIndex(force: Boolean = false): Result<List<SpineModule>> = withContext(Dispatchers.IO) {
        indexLock.withLock {
            val cached = cachedIndex
            if (!force && cached != null && System.currentTimeMillis() - cached.fetchedAtMs < INDEX_TTL_MS) {
                return@withContext Result.success(cached.modules)
            }
            try {
                val body = ModuleUrlGuard.fetchCappedText(sandboxClient, info.id, indexUrl, maxBytes = 512 * 1024)
                val modules = SpineIndexParser.parseModules(body)
                cachedIndex = CachedIndex(modules, System.currentTimeMillis())
                Result.success(modules)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
    }

    private suspend fun loadSpineModule(spine: SpineModule): Result<LoadedJs> =
        loads.get(spine.id) {
            if (closed.get()) throw CancellationException("QuickJS module adapter closed")
            val namespaced = namespacedId(spine.id)
            val cached = loadedModules[spine.id]
            if (cached != null) {
                if (quickJsPool.isLoaded(namespaced)) return@get cached
                val revived = quickJsPool.loadModule(namespaced, cached.jsCode, cached.baseUrl)
                if (revived.isSuccess) {
                    if (closed.get()) {
                        quickJsPool.unload(namespaced)
                        throw CancellationException("QuickJS module adapter closed")
                    }
                    return@get cached
                }
                loadedModules.remove(spine.id)
            }
            val downloadUrl = if (spine.download.startsWith("http", true)) {
                spine.download
            } else {
                "${indexUrl.substringBeforeLast('/')}/${spine.download.trimStart('/')}"
            }
            val jsCode = ModuleUrlGuard.fetchCappedText(
                client = sandboxClient,
                moduleId = info.id,
                url = downloadUrl,
                maxBytes = 2 * 1024 * 1024,
                accept = "application/javascript, text/javascript, */*",
            )
            if (closed.get()) throw CancellationException("QuickJS module adapter closed")
            val baseUrl = downloadUrl.substringBeforeLast('/')
            quickJsPool.loadModule(namespaced, jsCode, baseUrl).getOrThrow()
            if (closed.get()) {
                quickJsPool.unload(namespaced)
                throw CancellationException("QuickJS module adapter closed")
            }
            val loaded = LoadedJs(spine, jsCode, baseUrl)
            loadedModules[spine.id] = loaded
            if (closed.get()) {
                loadedModules.remove(spine.id, loaded)
                quickJsPool.unload(namespaced)
                throw CancellationException("QuickJS module adapter closed")
            }
            loaded
        }

    private suspend fun fanOutSearch(
        modules: List<SpineModule>,
        query: String,
        tier: String,
        limit: Int,
    ): List<Pair<SpineModule, List<SpineSearchResult>>> = coroutineScope {
        val firstUseful = CompletableDeferred<Unit>()
        val results = ConcurrentHashMap<String, List<SpineSearchResult>>()
        val jobs = modules.map { spine ->
            launch(Dispatchers.IO) {
                val loaded = loadSpineModule(spine).getOrNull() ?: return@launch
                val contextJson = contextArg(mapOf("quality" to tier))
                val resp = searches.get(keyOf(spine.id, query, limit.toString(), contextJson)) {
                    val raw = quickJsPool.callExport(
                        moduleId = namespacedId(spine.id),
                        functionName = "searchTracks",
                        args = listOf(JsonPrimitive(query).toString(), limit.toString(), contextJson),
                    ).getOrThrow()
                    json.decodeFromString(SpineSearchResponse.serializer(), raw)
                }.getOrNull() ?: return@launch
                if (resp.tracks.isNotEmpty()) {
                    results[spine.id] = resp.tracks
                    firstUseful.complete(Unit)
                }
            }
        }
        withTimeoutOrNull(FANOUT_TIMEOUT_MS) {
            firstUseful.await()
            withTimeoutOrNull(GRACE_AFTER_FIRST_MS) {
                jobs.forEach { it.join() }
            }
        }
        jobs.forEach { it.cancel() }
        modules.mapNotNull { m -> results[m.id]?.let { m to it } }
    }

    private suspend fun fetchStream(loaded: LoadedJs, upstreamId: String, tier: String): Result<SpineStreamResponse> {
        val contextJson = contextArg(mapOf("quality" to tier))
        return streams.get(keyOf(loaded.module.id, upstreamId, tier, contextJson)) {
            val raw = quickJsPool.callExport(
                moduleId = namespacedId(loaded.module.id),
                functionName = "getTrackStreamUrl",
                args = listOf(
                    JsonPrimitive(upstreamId).toString(),
                    JsonPrimitive(tier).toString(),
                    contextJson,
                ),
            ).getOrThrow()
            json.decodeFromString(SpineStreamResponse.serializer(), raw)
        }
    }

    private fun toExternalStream(
        spine: SpineModule,
        resp: SpineStreamResponse,
        matchedTitle: String,
        matchedArtist: String,
        matchedDurationMs: Long?,
        confidence: Float,
    ): ExternalAudioStream? {
        val rawUrl = streamRespUrl(resp)
        val url = rawUrl?.trim()?.takeIf { it.isNotEmpty() && ModuleUrlGuard.isSafeRemoteUrl(it) }
            ?: return null
        val cleanUrl = url.substringBefore('?')
        val format = when {
            cleanUrl.endsWith(".m3u8", true) -> ExternalStreamFormat.HLS
            cleanUrl.endsWith(".mpd", true) -> ExternalStreamFormat.DASH
            else -> ExternalStreamFormat.PROGRESSIVE
        }
        val track = resp.track
        val mime = track?.mimeType.orEmpty().lowercase()
        val codec = when {
            "flac" in mime || cleanUrl.endsWith(".flac", true) -> "FLAC"
            "mp4" in mime || "aac" in mime || cleanUrl.endsWith(".m4a", true) -> "AAC"
            "opus" in mime -> "Opus"
            "mpeg" in mime || cleanUrl.endsWith(".mp3", true) -> "MP3"
            else -> null
        }
        val rate = track?.sampleRate?.takeIf { it > 0 }?.let { if (it < 1000) (it * 1000).toInt() else it.toInt() }
        val isAtmos = spine.isDolbyAtmos || track?.audioModes.orEmpty().any { "ATMOS" in it.uppercase() }
        return ExternalAudioStream(
            url = url,
            format = format,
            sourceId = info.id,
            sourceLabel = spine.name.ifBlank { info.name },
            qualityLabel = track?.audioQuality?.ifBlank { null } ?: codec ?: "Stream",
            codec = codec,
            sampleRateHz = rate,
            bitDepth = track?.bitDepth,
            bitrateKbps = track?.bitrate,
            isDolbyAtmos = isAtmos,
            allowsDownload = true,
            requiresLosslessOutput = false,
            matchedTitle = matchedTitle,
            matchedArtist = matchedArtist,
            matchedDurationMs = matchedDurationMs,
            confidence = confidence,
        )
    }

    private fun interleaveRoundRobin(
        perModule: List<Pair<SpineModule, List<SpineSearchResult>>>,
        maxResults: Int,
    ): List<Pair<SpineModule, SpineSearchResult>> {
        val out = ArrayList<Pair<SpineModule, SpineSearchResult>>()
        val maxLen = perModule.maxOfOrNull { it.second.size } ?: 0
        for (i in 0 until maxLen) {
            for ((spine, list) in perModule) {
                if (i < list.size) {
                    out += spine to list[i]
                    if (out.size >= maxResults) return out
                }
            }
        }
        return out
    }

    private fun contextArg(settings: Map<String, String>): String =
        buildJsonObject {
            putJsonObject("settings") {
                settings.forEach { (k, v) -> putJsonObject(k) { put("value", v) } }
            }
        }.toString()

    private fun effectiveTier(picks: Map<String, String>, isMetered: Boolean): String {
        if (isMetered) return "HIGH"
        return picks["quality"]?.takeIf { it.isNotBlank() } ?: "LOSSLESS"
    }

    private fun streamRespUrl(resp: SpineStreamResponse): String? =
        resp.streamUrl?.takeIf { it.isNotBlank() } ?: resp.fallbackUrl

    private fun namespacedId(spineId: String): String = "${info.id}:$spineId"
    private fun keyOf(vararg parts: String) = parts.joinToString("|") { "${it.length}:$it" }

    companion object {
        private const val INDEX_TTL_MS = 10 * 60 * 1000L
        private const val SEARCH_TTL_MS = 10 * 60 * 1000L
        private const val STREAM_TTL_MS = 5 * 60 * 1000L
        private const val FANOUT_TIMEOUT_MS = 7_500L
        private const val GRACE_AFTER_FIRST_MS = 1_500L
    }
}
