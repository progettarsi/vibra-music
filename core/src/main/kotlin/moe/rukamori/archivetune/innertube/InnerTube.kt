/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.innertube

import io.ktor.client.*
import io.ktor.client.call.body
import io.ktor.client.engine.ClientEngineClosedException
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.compression.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.innertube.models.Context
import moe.rukamori.archivetune.innertube.models.MediaInfo
import moe.rukamori.archivetune.innertube.models.ReturnYouTubeDislikeResponse
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import moe.rukamori.archivetune.innertube.models.YouTubeLocale
import moe.rukamori.archivetune.innertube.models.body.*
import moe.rukamori.archivetune.innertube.models.response.NextResponse
import moe.rukamori.archivetune.innertube.utils.sha1
import moe.rukamori.archivetune.innertube.utils.youtubeLoginCookieValue
import okhttp3.ConnectionPool
import okhttp3.Dns
import java.io.IOException
import java.net.Proxy
import java.util.*
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Provide access to InnerTube endpoints.
 * For making HTTP requests, not parsing response.
 */
@OptIn(ExperimentalEncodingApi::class)
class InnerTube {
    private data class ClientHolder(
        val client: HttpClient,
        val pool: ConnectionPool,
    )

    private val libraryAuth = ThreadLocal<PlaybackAuthState?>()
    private val clientLock = Any()
    @Volatile
    private var defaultHolder: ClientHolder = createClientHolder(retryConnections = true)
    @Volatile
    private var libraryHolder: ClientHolder? = null

    private val consecutiveTransportErrors = AtomicInteger(0)
    private val lastAutoEvictAtMs = AtomicLong(0L)

    /**
     * Tracks a freshly healed visitorData bound to the cookie snapshot active when healing ran,
     * so concurrent DataStore emissions from App / HomeViewModel cannot overwrite it with a stale value,
     * while logout or account switches immediately discard it.
     */
    @Volatile
    private var pendingHealedVisitorData: Pair<String?, String>? = null

    @Volatile
    var healthLogger: ((category: String, message: String) -> Unit)? = null

    @Volatile
    var onRealTrafficSuccess: (() -> Unit)? = null

    @Volatile
    internal var onEvictExtraPools: ((reason: String) -> Unit)? = null

    private val httpClient: HttpClient
        get() = if (hasLibraryAuth()) {
            libraryHolder?.client ?: synchronized(clientLock) {
                libraryHolder?.client ?: createClientHolder(retryConnections = false)
                    .also { libraryHolder = it }
                    .client
            }
        } else {
            defaultHolder.client
        }

    internal fun hasLibraryAuth(): Boolean = libraryAuth.get() != null

    internal suspend fun <T> withLibraryAuth(auth: PlaybackAuthState, block: suspend () -> T): T =
        withContext(libraryAuth.asContextElement(auth)) { block() }

    private fun recreateClients() {
        val oldDefault: ClientHolder
        val oldLibrary: ClientHolder?
        synchronized(clientLock) {
            oldDefault = defaultHolder
            oldLibrary = libraryHolder
            defaultHolder = createClientHolder(retryConnections = true)
            libraryHolder = null
        }
        runCatching { oldDefault.pool.evictAll() }
        runCatching { oldDefault.client.close() }
        oldLibrary?.let { holder ->
            runCatching { holder.pool.evictAll() }
            runCatching { holder.client.close() }
        }
        healthLogger?.invoke("INNERTUBE", "recreateClients completed atomically")
    }

    fun evictConnections(reason: String) {
        runCatching { defaultHolder.pool.evictAll() }
        runCatching { libraryHolder?.pool?.evictAll() }
        runCatching { onEvictExtraPools?.invoke(reason) }
        healthLogger?.invoke("INNERTUBE", "evictConnections reason=$reason")
    }

    private fun evictLibraryConnections(reason: String) {
        runCatching { libraryHolder?.pool?.evictAll() }
        healthLogger?.invoke("INNERTUBE", "evictLibraryConnections reason=$reason")
    }

    private companion object {
        const val HTTP_HEADER_ACCEPT_LANGUAGE = "Accept-Language"
        const val HTTP_HEADER_CACHE_CONTROL = "Cache-Control"
        const val PLAYBACK_TELEMETRY_VER = "2"
        const val PLAYBACK_TELEMETRY_ACCEPT_LANGUAGE = "en-US,en;q=0.9"
        const val PLAYBACK_TELEMETRY_CACHE_CONTROL = "no-cache"
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val SOCKET_TIMEOUT_MS = 15_000L
        const val REQUEST_TIMEOUT_MS = 15_000L
        const val CALL_TIMEOUT_SECONDS = 20L
        const val AUTO_EVICT_ERROR_THRESHOLD = 2
        const val AUTO_EVICT_COOLDOWN_MS = 5_000L
        // Vibra: bounded retry budget for HTTP 429 responses (separate from transport error eviction).
        const val RATE_LIMIT_INITIAL_DELAY_MS = 1_000L
        const val RATE_LIMIT_MAX_ATTEMPTS = 3
        val SEARCH_AUTH_FALLBACK_STATUSES = setOf(400, 401, 403, 429)
    }

    var locale =
        YouTubeLocale(
            gl = Locale.getDefault().country,
            hl = Locale.getDefault().toLanguageTag(),
        )
    private val queueLocale = YouTubeLocale(gl = "US", hl = "en")

    @Volatile
    private var authState: PlaybackAuthState = PlaybackAuthState.EMPTY

    var visitorData: String?
        get() = currentAuthState().visitorData
        set(value) {
            authState = authState.copy(visitorData = value).normalized()
        }
    var dataSyncId: String?
        get() = currentAuthState().dataSyncId
        set(value) {
            authState = authState.copy(dataSyncId = value).normalized()
        }
    var poToken: String?
        get() = authState.poToken
        set(value) {
            authState = authState.copy(poToken = value).normalized()
        }
    var cookie: String?
        get() = authState.cookie
        set(value) {
            authState = authState.copy(cookie = value).normalized()
        }

    var proxy: Proxy? = null
        set(value) {
            if (field == value) return
            field = value
            recreateClients()
        }

    var proxyUsername: String? = null
        set(value) {
            if (field == value) return
            field = value
            recreateClients()
        }

    var proxyPassword: String? = null
        set(value) {
            if (field == value) return
            field = value
            recreateClients()
        }

    var dns: Dns = Dns.SYSTEM
        set(value) {
            if (field == value) return
            field = value
            recreateClients()
        }

    var useLoginForBrowse: Boolean = false

    fun currentAuthState(): PlaybackAuthState = libraryAuth.get() ?: authState

    fun applyAuthState(value: PlaybackAuthState): PlaybackAuthState {
        val normalized = value.normalized()
        val pending = pendingHealedVisitorData
        val resolved =
            when {
                pending == null -> normalized
                normalized.cookie != pending.first -> {
                    // Logout or account switch: immediately discard previous account's healed visitorData.
                    pendingHealedVisitorData = null
                    normalized
                }
                normalized.visitorData == pending.second -> {
                    // DataStore caught up with the healed visitorData.
                    pendingHealedVisitorData = null
                    normalized
                }
                else -> normalized.copy(visitorData = pending.second)
            }
        authState = resolved
        return resolved
    }

    internal fun applyHealedVisitorData(newVisitorData: String): Pair<String?, PlaybackAuthState>? {
        val current = authState
        val cookieSnapshot = current.cookie
        val normalized = current.copy(visitorData = newVisitorData).normalized()
        val healed = normalized.visitorData ?: return null
        pendingHealedVisitorData = cookieSnapshot to healed
        authState = normalized
        return cookieSnapshot to normalized
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun createClientHolder(retryConnections: Boolean = true): ClientHolder {
        // Allocate ConnectionPool OUTSIDE Ktor OkHttp engine config {} so every cached OkHttpClient
        // instance shares this exact pool reference and evictConnections() actually evicts it.
        val pool = ConnectionPool(5, 2, TimeUnit.MINUTES)
        val client =
            HttpClient(OkHttp) {
                expectSuccess = true
                if (!retryConnections) followRedirects = false

                install(ContentNegotiation) {
                    json(
                        Json {
                            ignoreUnknownKeys = true
                            explicitNulls = false
                            encodeDefaults = true
                        },
                    )
                }

                install(ContentEncoding) {
                    gzip(0.9F)
                    deflate(0.8F)
                }

                install(HttpTimeout) {
                    requestTimeoutMillis = REQUEST_TIMEOUT_MS
                    connectTimeoutMillis = CONNECT_TIMEOUT_MS
                    socketTimeoutMillis = SOCKET_TIMEOUT_MS
                }

                engine {
                    config {
                        connectionPool(pool)
                        connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        readTimeout(SOCKET_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        writeTimeout(SOCKET_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        retryOnConnectionFailure(retryConnections)
                        if (!retryConnections) {
                            followRedirects(false)
                            followSslRedirects(false)
                        }
                        addInterceptor(NetworkGatekeeper)
                        addInterceptor { chain ->
                            val response = chain.proceed(chain.request())
                            onRealTrafficSuccess?.invoke()
                            response
                        }
                        dns(this@InnerTube.dns)
                        if (this@InnerTube.proxy == null) {
                            proxy(Proxy.NO_PROXY)
                        } else if (this@InnerTube.proxy != null && !proxyUsername.isNullOrBlank() && !proxyPassword.isNullOrBlank()) {
                            proxyAuthenticator { _, response ->
                                if (response.request.header("Proxy-Authorization") != null) {
                                    null
                                } else {
                                    val credential = okhttp3.Credentials.basic(proxyUsername!!, proxyPassword!!)
                                    response.request
                                        .newBuilder()
                                        .header("Proxy-Authorization", credential)
                                        .build()
                                }
                            }
                        }
                    }
                    if (this@InnerTube.proxy != null) {
                        proxy = this@InnerTube.proxy
                    }
                }

                defaultRequest {
                    url(YouTubeClient.API_URL_YOUTUBE_MUSIC)
                }
            }
        return ClientHolder(client = client, pool = pool)
    }

    private fun HttpRequestBuilder.ytClient(
        client: YouTubeClient,
        setLogin: Boolean = false,
        authState: PlaybackAuthState = currentAuthState(),
        includeVisitorData: Boolean = true,
    ) {
        val requestOrigin = client.requestOrigin()
        val requestReferer = client.requestReferer()
        contentType(ContentType.Application.Json)
        headers {
            append("X-Goog-Api-Format-Version", "1")
            append("X-YouTube-Client-Name", client.clientId)
            append("X-YouTube-Client-Version", client.clientVersion)
            append("X-Origin", requestOrigin)
            append("Referer", requestReferer)
            if (includeVisitorData) {
                authState.visitorData?.let { append("X-Goog-Visitor-Id", it) }
            }
            if (setLogin && client.supportsCookieAuthentication) {
                authState.cookie?.let { cookie ->
                    append("cookie", cookie)
                    val loginCookieValue = youtubeLoginCookieValue(cookie) ?: return@let
                    val currentTime = System.currentTimeMillis() / 1000
                    val sapisidHash = sha1("$currentTime $loginCookieValue $requestOrigin")
                    append("Authorization", "SAPISIDHASH ${currentTime}_$sapisidHash")
                    append("X-Goog-AuthUser", authState.authUser)
                    authState.dataSyncId.delegatedSessionIdOrNull()?.let { append("X-Goog-PageId", it) }
                }
            }
        }
        userAgent(client.userAgent)
        parameter("prettyPrint", false)
    }

    private fun HttpRequestBuilder.ytPlaybackTrackingClient(
        client: YouTubeClient,
        authState: PlaybackAuthState = currentAuthState(),
    ) {
        val requestOrigin = client.requestOrigin()
        contentType(ContentType.Application.Json)
        headers {
            append(HttpHeaders.Accept, ContentType.Application.Json.toString())
            append(HTTP_HEADER_ACCEPT_LANGUAGE, PLAYBACK_TELEMETRY_ACCEPT_LANGUAGE)
            append(HTTP_HEADER_CACHE_CONTROL, PLAYBACK_TELEMETRY_CACHE_CONTROL)
            append("X-Goog-Api-Format-Version", "1")
            append("X-YouTube-Client-Name", client.clientId)
            append("X-YouTube-Client-Version", client.clientVersion)
            append("X-Origin", requestOrigin)
            append("Referer", client.requestReferer())
            authState.visitorData?.let { append("X-Goog-Visitor-Id", it) }
            if (client.supportsCookieAuthentication) {
                authState.cookie?.let { cookie ->
                    append("cookie", cookie)
                    val loginCookieValue = youtubeLoginCookieValue(cookie) ?: return@let
                    val currentTime = System.currentTimeMillis() / 1000
                    val sapisidHash = sha1("$currentTime $loginCookieValue $requestOrigin")
                    append("Authorization", "SAPISIDHASH ${currentTime}_$sapisidHash")
                    append("X-Goog-AuthUser", authState.authUser)
                    authState.dataSyncId.delegatedSessionIdOrNull()?.let { append("X-Goog-PageId", it) }
                }
            }
        }
        userAgent(client.userAgent)
    }

    private suspend fun <T> withRetry(
        maxAttempts: Int = 3,
        initialDelay: Long = 500L,
        factor: Double = 2.0,
        block: suspend () -> T,
    ): T =
        executeWithRetry(
            maxAttempts = maxAttempts,
            initialDelay = initialDelay,
            factor = factor,
            block = block,
        )

    // Vibra: internal testable retry loop supporting both transient transport errors and HTTP 429 Retry-After backoff.
    internal suspend fun <T> executeWithRetry(
        maxAttempts: Int = 3,
        initialDelay: Long = 500L,
        factor: Double = 2.0,
        rateLimitMaxAttempts: Int = RATE_LIMIT_MAX_ATTEMPTS,
        rateLimitInitialDelay: Long = RATE_LIMIT_INITIAL_DELAY_MS,
        clockMs: () -> Long = System::currentTimeMillis,
        delayFn: suspend (Long) -> Unit = ::delay,
        block: suspend () -> T,
    ): T {
        if (hasLibraryAuth()) {
            // Preserve zero automatic retries on non-idempotent library mutations; only evict stale sockets on I/O failure.
            return try {
                val result = block()
                consecutiveTransportErrors.set(0)
                result
            } catch (e: Throwable) {
                if (e !is CancellationException && e.isTransientNetworkFailure()) {
                    evictLibraryConnections("library_io_error")
                }
                throw e
            }
        }
        var currentDelay = initialDelay
        var currentRateLimitDelay = rateLimitInitialDelay
        var transportAttempt = 0
        var rateLimitAttempt = 0
        while (true) {
            try {
                val result = block()
                consecutiveTransportErrors.set(0)
                return result
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                val classified = e.classifyInnerTubeError(clockMs = clockMs)
                if (classified.category == InnerTubeErrorCategory.RATE_LIMITED_429) {
                    rateLimitAttempt++
                    if (rateLimitAttempt >= rateLimitMaxAttempts) throw e
                    val waitMs =
                        (classified.retryAfterMs ?: currentRateLimitDelay)
                            .coerceIn(0L, MAX_RETRY_AFTER_DELAY_MS)
                    healthLogger?.invoke(
                        "INNERTUBE",
                        "HTTP 429 rate-limited; retry $rateLimitAttempt/${rateLimitMaxAttempts - 1} in ${waitMs}ms (retryAfter=${classified.retryAfterMs?.let { "${it}ms" } ?: "none"})",
                    )
                    delayFn(waitMs)
                    currentRateLimitDelay = (currentRateLimitDelay * factor).toLong().coerceAtMost(MAX_RETRY_AFTER_DELAY_MS)
                    continue
                }
                if (!e.isTransientNetworkFailure()) throw e
                val errorCount = consecutiveTransportErrors.incrementAndGet()
                if (errorCount >= AUTO_EVICT_ERROR_THRESHOLD) {
                    val now = clockMs()
                    val previousEvict = lastAutoEvictAtMs.get()
                    if (now - previousEvict >= AUTO_EVICT_COOLDOWN_MS && lastAutoEvictAtMs.compareAndSet(previousEvict, now)) {
                        evictConnections("consecutive_transport_errors_$errorCount")
                    }
                }
                transportAttempt++
                if (transportAttempt >= maxAttempts) throw e
                delayFn(currentDelay)
                currentDelay = (currentDelay * factor).toLong()
            }
        }
    }

    private fun String?.delegatedSessionIdOrNull(): String? {
        val value = this?.trim()?.takeIf(String::isNotBlank) ?: return null
        val separatorIndex = value.indexOf("||")
        if (separatorIndex <= 0 || separatorIndex + 2 >= value.length) return null
        return value.substring(0, separatorIndex).trim().takeIf(String::isNotBlank)
    }

    private fun Throwable.isTransientNetworkFailure(): Boolean {
        var current: Throwable? = this
        while (current != null) {
            if (current is IOException || current is HttpRequestTimeoutException || current is ClientEngineClosedException) return true
            if (current.message?.contains("Request timeout has expired", ignoreCase = true) == true) return true
            current = current.cause
        }
        return false
    }

    internal fun HttpRequestBuilder.configureAnonymousSearchRequest(
        client: YouTubeClient,
        query: String? = null,
        params: String? = null,
        continuation: String? = null,
    ) {
        // YouTube's /youtubei/v1/search records any authenticated query in the user's Google/YouTube
        // Search History (app & web). Keep primary InnerTube search requests strictly anonymous
        // (no cookies, SAPISIDHASH, dataSyncId, or signed-in visitorData) so normal searches
        // never pollute YouTube recent searches unless anonymous search is rejected (403/429).
        ytClient(
            client = client,
            setLogin = false,
            includeVisitorData = false,
        )
        setBody(
            SearchBody(
                context =
                    client.toContext(
                        locale,
                        null,
                        null,
                    ),
                query = query,
                params = params,
            ),
        )
        parameter("continuation", continuation)
        parameter("ctoken", continuation)
    }

    // Vibra: authenticated fallback request builder used only when anonymous search is blocked/throttled.
    internal fun HttpRequestBuilder.configureAuthenticatedSearchRequest(
        client: YouTubeClient,
        query: String? = null,
        params: String? = null,
        continuation: String? = null,
        authState: PlaybackAuthState = currentAuthState(),
        includeDataSyncId: Boolean = true,
    ) {
        val effectiveAuth = if (includeDataSyncId) authState else authState.copy(dataSyncId = null)
        ytClient(
            client = client,
            setLogin = true,
            authState = effectiveAuth,
            includeVisitorData = true,
        )
        setBody(
            SearchBody(
                context =
                    client.toContext(
                        locale,
                        effectiveAuth.visitorData,
                        if (includeDataSyncId) effectiveAuth.dataSyncId else null,
                    ),
                query = query,
                params = params,
            ),
        )
        parameter("continuation", continuation)
        parameter("ctoken", continuation)
    }

    // Vibra: keep search typeahead/suggestions strictly anonymous at all times.
    internal fun HttpRequestBuilder.configureAnonymousSearchSuggestionsRequest(
        client: YouTubeClient,
        input: String,
    ) {
        ytClient(
            client = client,
            setLogin = false,
            includeVisitorData = false,
        )
        setBody(
            GetSearchSuggestionsBody(
                context = client.toContext(locale, null, null),
                input = input,
            ),
        )
    }

    // Vibra: runs strictly anonymous search first; falls back to authenticated context only on eligible HTTP rejections.
    internal suspend fun <T> executeSearchWithAuthFallback(
        useAccountContext: Boolean,
        client: YouTubeClient,
        authState: PlaybackAuthState = currentAuthState(),
        runAnonymous: suspend () -> T,
        runAuthenticated: suspend (PlaybackAuthState) -> T,
    ): T {
        return try {
            runAnonymous()
        } catch (e: CancellationException) {
            throw e
        } catch (anonymousError: Throwable) {
            val classified = anonymousError.classifyInnerTubeError()
            val canFallback =
                useAccountContext &&
                    client.supportsCookieAuthentication &&
                    authState.hasLoginCookie &&
                    classified.httpStatus in SEARCH_AUTH_FALLBACK_STATUSES
            if (!canFallback) {
                throw anonymousError
            }
            healthLogger?.invoke(
                "SEARCH",
                "anonymous search rejected (${classified.category}, status=${classified.httpStatus}); trying authenticated fallback",
            )
            try {
                runAuthenticated(authState)
            } catch (e: CancellationException) {
                throw e
            } catch (authError: Throwable) {
                val authClassified = authError.classifyInnerTubeError()
                val shouldRetryWithoutDataSyncId =
                    (authClassified.httpStatus == 401 || authClassified.httpStatus == 403) &&
                        !authState.dataSyncId.isNullOrBlank()
                if (!shouldRetryWithoutDataSyncId) {
                    throw authError
                }
                healthLogger?.invoke(
                    "SEARCH",
                    "authenticated search fallback rejected (status=${authClassified.httpStatus}); retrying locally without dataSyncId",
                )
                runAuthenticated(authState.copy(dataSyncId = null))
            }
        }
    }

    suspend fun search(
        client: YouTubeClient,
        query: String? = null,
        params: String? = null,
        continuation: String? = null,
        useAccountContext: Boolean = false,
    ) = executeSearchWithAuthFallback(
        useAccountContext = useAccountContext,
        client = client,
        authState = currentAuthState(),
        runAnonymous = {
            withRetry {
                httpClient.post("search") {
                    configureAnonymousSearchRequest(
                        client = client,
                        query = query,
                        params = params,
                        continuation = continuation,
                    )
                }
            }
        },
        runAuthenticated = { auth ->
            withRetry {
                httpClient.post("search") {
                    configureAuthenticatedSearchRequest(
                        client = client,
                        query = query,
                        params = params,
                        continuation = continuation,
                        authState = auth,
                        includeDataSyncId = !auth.dataSyncId.isNullOrBlank(),
                    )
                }
            }
        },
    )

    suspend fun player(
        client: YouTubeClient,
        videoId: String,
        playlistId: String?,
        signatureTimestamp: Int?,
        poToken: String? = null,
        setLogin: Boolean = true,
        authState: PlaybackAuthState = currentAuthState(),
    ) = withRetry {
        val includeDataSyncId = setLogin && client.supportsCookieAuthentication && authState.hasPlaybackLoginContext
        try {
            executePlayerRequest(
                client = client,
                videoId = videoId,
                playlistId = playlistId,
                signatureTimestamp = signatureTimestamp,
                poToken = poToken,
                setLogin = setLogin,
                authState = authState,
                includeDataSyncId = includeDataSyncId,
            )
        } catch (failure: Throwable) {
            if (!shouldRetryPlayerRequestWithoutDataSyncId(failure, includeDataSyncId)) throw failure
            executePlayerRequest(
                client = client,
                videoId = videoId,
                playlistId = playlistId,
                signatureTimestamp = signatureTimestamp,
                poToken = poToken,
                setLogin = setLogin,
                authState = authState,
                includeDataSyncId = false,
            )
        }
    }

    private suspend fun executePlayerRequest(
        client: YouTubeClient,
        videoId: String,
        playlistId: String?,
        signatureTimestamp: Int?,
        poToken: String?,
        setLogin: Boolean,
        authState: PlaybackAuthState,
        includeDataSyncId: Boolean,
    ) = httpClient.post(client.requestApiUrl("player")) {
        ytClient(client = client, setLogin = setLogin, authState = authState)
        setBody(
            PlayerBody(
                context =
                    client
                        .toContext(
                            locale = locale,
                            visitorData = authState.visitorData,
                            dataSyncId = if (includeDataSyncId) authState.dataSyncId else null,
                        ).let {
                            if (client.isEmbedded) {
                                it.copy(
                                    thirdParty =
                                        Context.ThirdParty(
                                            embedUrl = "https://www.reddit.com/",
                                        ),
                                )
                            } else {
                                it
                            }
                        },
                videoId = videoId,
                playlistId = playlistId,
                playbackContext =
                    if (client.useSignatureTimestamp) {
                        PlayerBody.PlaybackContext(
                            PlayerBody.PlaybackContext.ContentPlaybackContext(
                                signatureTimestamp,
                            ),
                        )
                    } else {
                        null
                    },
                serviceIntegrityDimensions =
                    poToken?.let {
                        PlayerBody.ServiceIntegrityDimensions(poToken = it)
                    },
            ),
        )
    }

    private fun shouldRetryPlayerRequestWithoutDataSyncId(
        failure: Throwable,
        includeDataSyncId: Boolean,
    ): Boolean {
        if (!includeDataSyncId) return false
        val clientError = failure as? ClientRequestException ?: return false
        if (clientError.response.status != HttpStatusCode.BadRequest) return false
        val message = clientError.message.orEmpty()
        if (!message.contains("/youtubei/v1/player", ignoreCase = true)) return false
        if (message.contains("Origin doesn't match Host", ignoreCase = true)) return false
        return message.contains("INVALID_ARGUMENT", ignoreCase = true) ||
            message.contains("invalid argument", ignoreCase = true)
    }

    suspend fun registerPlayback(
        url: String,
        cpn: String,
        playlistId: String?,
        client: YouTubeClient = YouTubeClient.WEB_REMIX,
        authState: PlaybackAuthState = currentAuthState(),
    ) = withRetry {
        httpClient.get(url) {
            ytPlaybackTrackingClient(client, authState = authState)
            parameter("ver", PLAYBACK_TELEMETRY_VER)
            parameter("c", client.clientName)
            parameter("cpn", cpn)
            parameter("prettyPrint", false)

            if (playlistId != null) {
                parameter("list", playlistId)
                parameter("referrer", "https://music.youtube.com/playlist?list=$playlistId")
            }
        }
    }

    suspend fun browse(
        client: YouTubeClient,
        browseId: String? = null,
        params: String? = null,
        continuation: String? = null,
        setLogin: Boolean = false,
        useAccountContext: Boolean = true,
        authState: PlaybackAuthState = currentAuthState(),
    ) = withRetry {
        httpClient.post("browse") {
            val shouldUseLogin = useAccountContext && (setLogin || useLoginForBrowse)
            ytClient(
                client = client,
                setLogin = shouldUseLogin,
                authState = authState,
                includeVisitorData = useAccountContext,
            )
            setBody(
                BrowseBody(
                    context =
                        client.toContext(
                            locale,
                            if (useAccountContext) authState.visitorData else null,
                            if (shouldUseLogin) authState.dataSyncId else null,
                        ),
                    browseId = browseId,
                    params = params,
                    continuation = continuation,
                ),
            )
        }
    }

    suspend fun timedLyrics(
        browseId: String,
        params: String? = null,
    ) = run {
        val client = YouTubeClient.ANDROID_MUSIC
        httpClient.post(client.requestApiUrl("browse")) {
            ytClient(client, setLogin = false, includeVisitorData = false)
            setBody(
                BrowseBody(
                    context = client.toContext(locale, null, null),
                    browseId = browseId,
                    params = params,
                    continuation = null,
                ),
            )
        }
    }

    suspend fun next(
        client: YouTubeClient,
        videoId: String?,
        playlistId: String?,
        playlistSetVideoId: String?,
        index: Int?,
        params: String?,
        continuation: String? = null,
    ) = withRetry {
        httpClient.post("next") {
            ytClient(client, setLogin = true)
            setBody(
                NextBody(
                    context = client.toContext(queueLocale, visitorData, dataSyncId),
                    videoId = videoId,
                    playlistId = playlistId,
                    playlistSetVideoId = playlistSetVideoId,
                    index = index,
                    params = params,
                    continuation = continuation,
                ),
            )
        }
    }

    suspend fun getSearchSuggestions(
        client: YouTubeClient,
        input: String,
    ) = withRetry {
        httpClient.post("music/get_search_suggestions") {
            configureAnonymousSearchSuggestionsRequest(client = client, input = input)
        }
    }

    suspend fun getQueue(
        client: YouTubeClient,
        videoIds: List<String>?,
        playlistId: String?,
    ) = withRetry {
        httpClient.post("music/get_queue") {
            ytClient(client)
            setBody(
                GetQueueBody(
                    context = client.toContext(locale, visitorData, null),
                    videoIds = videoIds,
                    playlistId = playlistId,
                ),
            )
        }
    }

    suspend fun getTranscript(
        client: YouTubeClient,
        videoId: String,
        authState: PlaybackAuthState = currentAuthState(),
        poToken: String? = null,
    ) = withRetry {
        httpClient.post("https://music.youtube.com/youtubei/v1/get_transcript") {
            parameter("key", "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX3")
            poToken?.let {
                parameter("pot", it)
                parameter("potc", "1")
                parameter("c", client.clientId)
            }
            ytClient(
                client = client,
                setLogin = authState.hasPlaybackLoginContext,
                authState = authState,
            )
            setBody(
                GetTranscriptBody(
                    context =
                        client.toContext(
                            locale = locale,
                            visitorData = authState.visitorData,
                            dataSyncId = if (authState.hasPlaybackLoginContext) authState.dataSyncId else null,
                        ),
                    params =
                        Base64.Default.encode(
                            "\n${11.toChar()}$videoId".encodeToByteArray(),
                        ),
                ),
            )
        }
    }

    suspend fun getSwJsData() = withRetry { httpClient.get("https://music.youtube.com/sw.js_data") }

    suspend fun getSignedInMusicPage(authState: PlaybackAuthState = currentAuthState()) =
        withRetry {
            httpClient.get(YouTubeClient.REFERER_YOUTUBE_MUSIC) {
                headers {
                    authState.cookie?.let { append("cookie", it) }
                }
                userAgent(YouTubeClient.USER_AGENT_WEB_REMIX)
            }
        }

    suspend fun accountMenu(client: YouTubeClient) =
        withRetry {
            httpClient.post("account/account_menu") {
                ytClient(client, setLogin = true)
                setBody(AccountMenuBody(client.toContext(locale, visitorData, dataSyncId)))
            }
        }

    suspend fun accountChannels(client: YouTubeClient) =
        withRetry {
            httpClient.post(client.requestApiUrl("account/accounts_list")) {
                ytClient(client, setLogin = true)
                setBody(AccountsListBody(client.toContext(locale, visitorData, dataSyncId)))
            }
        }

    suspend fun likeVideo(
        client: YouTubeClient,
        videoId: String,
        authState: PlaybackAuthState = currentAuthState(),
    ) = withRetry {
        httpClient.post("like/like") {
            ytClient(client, setLogin = true, authState = authState)
            setBody(
                LikeBody(
                    context = client.toContext(locale, authState.visitorData, authState.dataSyncId),
                    target = LikeBody.Target.VideoTarget(videoId),
                ),
            )
        }
    }

    suspend fun unlikeVideo(
        client: YouTubeClient,
        videoId: String,
        authState: PlaybackAuthState = currentAuthState(),
    ) = withRetry {
        httpClient.post("like/removelike") {
            ytClient(client, setLogin = true, authState = authState)
            setBody(
                LikeBody(
                    context = client.toContext(locale, authState.visitorData, authState.dataSyncId),
                    target = LikeBody.Target.VideoTarget(videoId),
                ),
            )
        }
    }

    suspend fun subscribeChannel(
        client: YouTubeClient,
        channelId: String,
        authState: PlaybackAuthState = currentAuthState(),
    ) = withRetry {
        httpClient.post("subscription/subscribe") {
            ytClient(client, setLogin = true, authState = authState)
            setBody(
                SubscribeBody(
                    context = client.toContext(locale, authState.visitorData, authState.dataSyncId),
                    channelIds = listOf(channelId),
                ),
            )
        }
    }

    suspend fun unsubscribeChannel(
        client: YouTubeClient,
        channelId: String,
        authState: PlaybackAuthState = currentAuthState(),
    ) = withRetry {
        httpClient.post("subscription/unsubscribe") {
            ytClient(client, setLogin = true, authState = authState)
            setBody(
                SubscribeBody(
                    context = client.toContext(locale, authState.visitorData, authState.dataSyncId),
                    channelIds = listOf(channelId),
                ),
            )
        }
    }

    suspend fun likePlaylist(
        client: YouTubeClient,
        playlistId: String,
        authState: PlaybackAuthState = currentAuthState(),
    ) = withRetry {
        httpClient.post("like/like") {
            ytClient(client, setLogin = true, authState = authState)
            setBody(
                LikeBody(
                    context = client.toContext(locale, authState.visitorData, authState.dataSyncId),
                    target = LikeBody.Target.PlaylistTarget(playlistId),
                ),
            )
        }
    }

    suspend fun unlikePlaylist(
        client: YouTubeClient,
        playlistId: String,
        authState: PlaybackAuthState = currentAuthState(),
    ) = withRetry {
        httpClient.post("like/removelike") {
            ytClient(client, setLogin = true, authState = authState)
            setBody(
                LikeBody(
                    context = client.toContext(locale, authState.visitorData, authState.dataSyncId),
                    target = LikeBody.Target.PlaylistTarget(playlistId),
                ),
            )
        }
    }

    suspend fun addToPlaylist(
        client: YouTubeClient,
        playlistId: String,
        videoId: String,
    ) = withRetry {
        httpClient.post("browse/edit_playlist") {
            ytClient(client, setLogin = true)
            setBody(
                EditPlaylistBody(
                    context = client.toContext(locale, visitorData, dataSyncId),
                    playlistId = playlistId.removePrefix("VL"),
                    actions =
                        listOf(
                            Action.AddVideoAction(addedVideoId = videoId),
                        ),
                ),
            )
        }
    }

    suspend fun addSongsToPlaylist(
        client: YouTubeClient,
        playlistId: String,
        videoIds: List<String>,
    ) = withRetry {
        httpClient.post("browse/edit_playlist") {
            ytClient(client, setLogin = true)
            setBody(
                EditPlaylistBody(
                    context = client.toContext(locale, visitorData, dataSyncId),
                    playlistId = playlistId.removePrefix("VL"),
                    actions =
                        videoIds.map { videoId ->
                            Action.AddVideoAction(addedVideoId = videoId)
                        },
                ),
            )
        }
    }

    suspend fun addPlaylistToPlaylist(
        client: YouTubeClient,
        playlistId: String,
        addPlaylistId: String,
    ) = withRetry {
        httpClient.post("browse/edit_playlist") {
            ytClient(client, setLogin = true)
            setBody(
                EditPlaylistBody(
                    context = client.toContext(locale, visitorData, dataSyncId),
                    playlistId = playlistId.removePrefix("VL"),
                    actions =
                        listOf(
                            Action.AddPlaylistAction(addedFullListId = addPlaylistId),
                        ),
                ),
            )
        }
    }

    suspend fun removeFromPlaylist(
        client: YouTubeClient,
        playlistId: String,
        videoId: String,
        setVideoId: String,
    ) = withRetry {
        httpClient.post("browse/edit_playlist") {
            ytClient(client, setLogin = true)
            setBody(
                EditPlaylistBody(
                    context = client.toContext(locale, visitorData, dataSyncId),
                    playlistId = playlistId.removePrefix("VL"),
                    actions =
                        listOf(
                            Action.RemoveVideoAction(
                                removedVideoId = videoId,
                                setVideoId = setVideoId,
                            ),
                        ),
                ),
            )
        }
    }

    suspend fun moveSongPlaylist(
        client: YouTubeClient,
        playlistId: String,
        setVideoId: String,
        successorSetVideoId: String?,
    ) = withRetry {
        httpClient.post("browse/edit_playlist") {
            ytClient(client, setLogin = true)
            setBody(
                EditPlaylistBody(
                    context = client.toContext(locale, visitorData, dataSyncId),
                    playlistId = playlistId,
                    actions =
                        listOf(
                            Action.MoveVideoAction(
                                movedSetVideoIdSuccessor = successorSetVideoId,
                                setVideoId = setVideoId,
                            ),
                        ),
                ),
            )
        }
    }

    suspend fun createPlaylist(
        client: YouTubeClient,
        title: String,
        videoIds: List<String> = emptyList(),
    ) = withRetry {
        httpClient.post("playlist/create") {
            ytClient(client, true)
            setBody(
                CreatePlaylistBody(
                    context = client.toContext(locale, visitorData, dataSyncId),
                    title = title,
                    videoIds = videoIds,
                ),
            )
        }
    }

    suspend fun renamePlaylist(
        client: YouTubeClient,
        playlistId: String,
        name: String,
    ) = withRetry {
        httpClient.post("browse/edit_playlist") {
            ytClient(client, setLogin = true)
            setBody(
                EditPlaylistBody(
                    context = client.toContext(locale, visitorData, dataSyncId),
                    playlistId = playlistId,
                    actions =
                        listOf(
                            Action.RenamePlaylistAction(
                                playlistName = name,
                            ),
                        ),
                ),
            )
        }
    }

    suspend fun startPlaylistCoverUpload(
        client: YouTubeClient,
        contentLength: Int,
    ) = withRetry {
        httpClient.post("https://music.youtube.com/playlist_image_upload/playlist_custom_thumbnail") {
            ytClient(client, setLogin = true)
            headers {
                append("X-Goog-Upload-Command", "start")
                append("X-Goog-Upload-Protocol", "resumable")
                append("X-Goog-Upload-Header-Content-Length", contentLength.toString())
            }
        }
    }

    suspend fun uploadPlaylistCover(
        client: YouTubeClient,
        uploadId: String,
        image: ByteArray,
    ) = withRetry {
        httpClient.post("https://music.youtube.com/playlist_image_upload/playlist_custom_thumbnail") {
            ytClient(client, setLogin = true)
            parameter("upload_id", uploadId)
            parameter("upload_protocol", "resumable")
            headers {
                append("X-Goog-Upload-Command", "upload, finalize")
                append("X-Goog-Upload-Offset", "0")
            }
            contentType(ContentType.Application.OctetStream)
            setBody(image)
        }
    }

    suspend fun setPlaylistCustomCover(
        client: YouTubeClient,
        playlistId: String,
        encryptedBlobId: String,
    ) = withRetry {
        httpClient.post("browse/edit_playlist") {
            ytClient(client, setLogin = true)
            setBody(
                EditPlaylistBody(
                    context = client.toContext(locale, visitorData, dataSyncId),
                    playlistId = playlistId,
                    actions =
                        listOf(
                            Action.SetCustomThumbnailAction(
                                addedCustomThumbnail =
                                    Action.SetCustomThumbnailAction.AddedCustomThumbnail(
                                        playlistScottyEncryptedBlobId = encryptedBlobId,
                                    ),
                            ),
                        ),
                ),
            )
        }
    }

    suspend fun removePlaylistCustomCover(
        client: YouTubeClient,
        playlistId: String,
    ) = withRetry {
        httpClient.post("browse/edit_playlist") {
            ytClient(client, setLogin = true)
            setBody(
                EditPlaylistBody(
                    context = client.toContext(locale, visitorData, dataSyncId),
                    playlistId = playlistId,
                    actions = listOf(Action.RemoveCustomThumbnailAction()),
                ),
            )
        }
    }

    suspend fun deletePlaylist(
        client: YouTubeClient,
        playlistId: String,
    ) = withRetry {
        httpClient.post("playlist/delete") {
            println("deleting $playlistId")
            ytClient(client, setLogin = true)
            setBody(
                PlaylistDeleteBody(
                    context = client.toContext(locale, visitorData, dataSyncId),
                    playlistId = playlistId,
                ),
            )
        }
    }

    suspend fun getMediaStatistics(videoId: String): ReturnYouTubeDislikeResponse =
        httpClient.get("https://returnyoutubedislikeapi.com/Votes") {
            parameter("videoId", videoId)
            contentType(ContentType.Application.Json)
        }.body()

    suspend fun getMediaInfo(videoId: String): Result<MediaInfo> =
        try {
            val metadata = getMediaMetadata(videoId)
            val statistics = getMediaStatistics(videoId)
            Result.success(
                metadata.copy(
                    viewCount = statistics.viewCount,
                    like = statistics.likes,
                    dislike = statistics.dislikes,
                ),
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Result.failure(exception)
        }

    suspend fun getMediaMetadata(videoId: String): MediaInfo {
        val client = YouTubeClient.WEB
        val authState = currentAuthState()
        val response = httpClient.post(client.requestApiUrl("next")) {
            ytClient(client, setLogin = true, authState = authState)
            setBody(
                NextBody(
                    context = client.toContext(locale, authState.visitorData, authState.dataSyncId),
                    videoId = videoId,
                    playlistId = null,
                    playlistSetVideoId = null,
                    index = null,
                    params = null,
                    continuation = null,
                ),
            )
        }.body<NextResponse>()

        val baseForInfo =
            response.contents.twoColumnWatchNextResults
                ?.results
                ?.results
                ?.content
                ?.find {
                    it?.videoSecondaryInfoRenderer != null
                }?.videoSecondaryInfoRenderer

        val baseForTitle =
            response.contents.twoColumnWatchNextResults
                ?.results
                ?.results
                ?.content
                ?.find {
                    it?.videoPrimaryInfoRenderer != null
                }?.videoPrimaryInfoRenderer

        return MediaInfo(
            videoId = videoId,
            title =
                baseForTitle
                    ?.title
                    ?.runs
                    ?.firstOrNull()
                    ?.text,
            author =
                baseForInfo
                    ?.owner
                    ?.videoOwnerRenderer
                    ?.title
                    ?.runs
                    ?.firstOrNull()
                    ?.text,
            authorId =
                baseForInfo
                    ?.owner
                    ?.videoOwnerRenderer
                    ?.navigationEndpoint
                    ?.browseEndpoint
                    ?.browseId,
            authorThumbnail =
                baseForInfo
                    ?.owner
                    ?.videoOwnerRenderer
                    ?.thumbnail
                    ?.thumbnails
                    ?.find {
                        it.height == 48
                    }?.url
                    ?.replace("s48", "s960"),
            description = baseForInfo?.attributedDescription?.content,
            subscribers =
                baseForInfo
                    ?.owner
                    ?.videoOwnerRenderer
                    ?.subscriberCountText
                    ?.simpleText
                    ?.split(" ")
                    ?.firstOrNull(),
            uploadDate = baseForTitle?.dateText?.simpleText,
        )
    }
}
