/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.security

import app.vibra.modules.core.ExternalAudioStream
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** HTTP/URL sandbox shared by HTTP addons, QuickJS fetch, and Mochy HostBridge. */
object ModuleUrlGuard {

    private const val TAG = "ModuleUrlGuard"
    private const val MAX_REDIRECTS = 5
    private const val MAX_DEFAULT_BYTES = 10 * 1024 * 1024
    private const val RATE_WINDOW_MS = 60_000L
    private const val MAX_REQUESTS_PER_WINDOW = 120
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    private val FORBIDDEN_HEADERS = setOf("host", "content-length", "transfer-encoding", "connection", "upgrade")

    private val rateWindows = ConcurrentHashMap<String, ArrayDeque<Long>>()

    data class SandboxedHttpResponse(
        val code: Int,
        val headers: Map<String, String>,
        val body: ByteArray,
    ) {
        val isSuccessful: Boolean get() = code in 200..299
        val text: String get() = body.decodeToString()
    }

    /** Validates scheme and rejects obvious local/private/CGNAT/loopback literal hosts. */
    fun isSafeRemoteUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.any { it == '\r' || it == '\n' || it == '\u0000' }) return false
        val parsed = trimmed.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "https" && parsed.scheme != "http") return false
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        val host = parsed.host.lowercase(Locale.ROOT)
        if (host.isBlank() || host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
            return false
        }
        return !isLiteralPrivateOrLocalIp(host)
    }

    /** Masks path/query/userinfo so private addon tokens (e.g. /u/<token>) are never logged. */
    fun redactUrl(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return "***"
        return "${parsed.scheme}://${parsed.host}/***"
    }

    /** Builds an OkHttpClient with DNS SSRF filtering, manual redirects, and no shared cookies. */
    fun buildSandboxedClient(base: OkHttpClient): OkHttpClient =
        base.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .dns(SandboxedDns)
            .build()

    fun sanitizeHeaders(headers: Map<String, String>): Map<String, String> =
        buildMap {
            for ((rawKey, rawValue) in headers) {
                val key = rawKey.trim()
                if (key.isEmpty() || key.lowercase(Locale.ROOT) in FORBIDDEN_HEADERS) continue
                if (key.any { it == '\r' || it == '\n' || it == '\u0000' }) continue
                if (rawValue.any { it == '\r' || it == '\n' || it == '\u0000' }) continue
                put(key, rawValue)
            }
        }

    fun sanitizeStream(stream: ExternalAudioStream): ExternalAudioStream? {
        if (!isSafeRemoteUrl(stream.url)) {
            Timber.tag(TAG).w("Rejected unsafe stream url from %s", stream.sourceId)
            return null
        }
        if (SecretGuard.containsSecret(stream.url)) {
            Timber.tag(TAG).w("Blocked secret leak in stream url from %s", stream.sourceId)
            return null
        }
        return stream.copy(headers = sanitizeHeaders(stream.headers))
    }

    fun executeSandboxed(
        client: OkHttpClient,
        moduleId: String,
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        contentType: String? = null,
        maxBytes: Int = MAX_DEFAULT_BYTES,
        truncateAtMax: Boolean = false,
    ): SandboxedHttpResponse {
        if (!allowRate(moduleId)) {
            throw IOException("Rate limit exceeded for module $moduleId")
        }
        if (!isSafeRemoteUrl(url) || SecretGuard.containsSecret(url)) {
            throw IOException("Blocked unsafe URL for module $moduleId")
        }

        var currentUrl = url.trim()
        var currentMethod = method.uppercase(Locale.ROOT).ifBlank { "GET" }
        var currentBody = body
        var currentHeaders = sanitizeHeaders(headers)

        for (hop in 0..MAX_REDIRECTS) {
            val parsed: HttpUrl = currentUrl.toHttpUrlOrNull()
                ?: throw IOException("Invalid URL")
            if (!isSafeRemoteUrl(parsed.toString())) {
                throw IOException("Blocked unsafe redirect target")
            }

            val builder = Request.Builder().url(parsed)
            currentHeaders.forEach { (k, v) -> builder.header(k, v) }
            val bodiless = currentMethod == "GET" || currentMethod == "HEAD"
            val reqBody = if (bodiless) {
                null
            } else {
                (currentBody ?: ByteArray(0)).toRequestBody(contentType?.toMediaTypeOrNull())
            }
            builder.method(currentMethod, reqBody)

            val response = client.newCall(builder.build()).execute()
            response.use { res ->
                if (res.code in REDIRECT_CODES) {
                    val location = res.header("Location")
                        ?: return SandboxedHttpResponse(res.code, headerMap(res), ByteArray(0))
                    val next = parsed.resolve(location)
                        ?: throw IOException("Invalid redirect location")
                    if (!isSafeRemoteUrl(next.toString()) || SecretGuard.containsSecret(next.toString())) {
                        throw IOException("Blocked unsafe redirect target")
                    }
                    if (hop == MAX_REDIRECTS) throw IOException("Too many redirects")
                    if (!next.host.equals(parsed.host, ignoreCase = true)) {
                        currentHeaders = currentHeaders.filterKeys {
                            !it.equals("authorization", ignoreCase = true) &&
                                !it.equals("cookie", ignoreCase = true)
                        }
                    }
                    if (res.code == 303 || ((res.code == 301 || res.code == 302) && currentMethod == "POST")) {
                        currentMethod = "GET"
                        currentBody = null
                    }
                    currentUrl = next.toString()
                    return@use
                }
                val data = readCapped(res.body.byteStream(), maxBytes, truncateAtMax)
                return SandboxedHttpResponse(res.code, headerMap(res), data)
            }
        }
        throw IOException("Too many redirects")
    }

    fun probePrefixBytes(
        client: OkHttpClient,
        moduleId: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        prefixBytes: Int = 64,
    ): SandboxedHttpResponse = executeSandboxed(
        client = client,
        moduleId = moduleId,
        url = url,
        headers = headers,
        maxBytes = prefixBytes,
        truncateAtMax = true,
    )

    fun fetchCappedText(
        client: OkHttpClient,
        moduleId: String,
        url: String,
        maxBytes: Int = 256 * 1024,
        accept: String = "application/json",
    ): String {
        val response = executeSandboxed(
            client = client,
            moduleId = moduleId,
            url = url,
            headers = mapOf("Accept" to accept),
            maxBytes = maxBytes,
        )
        if (!response.isSuccessful) {
            throw IOException("HTTP ${response.code}")
        }
        return response.text
    }

    internal fun readCapped(input: InputStream, maxBytes: Int, truncateAtMax: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < maxBytes) {
            val want = minOf(buf.size, maxBytes - total)
            val n = input.read(buf, 0, want)
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        if (!truncateAtMax && total >= maxBytes && input.read() >= 0) {
            throw IOException("Response exceeded $maxBytes bytes")
        }
        return out.toByteArray()
    }

    private fun headerMap(res: Response): Map<String, String> =
        res.headers.associate { (name, value) -> name.lowercase(Locale.ROOT) to value }

    private fun allowRate(moduleId: String): Boolean {
        val now = System.currentTimeMillis()
        val queue = rateWindows.computeIfAbsent(moduleId) { ArrayDeque() }
        synchronized(queue) {
            while (queue.isNotEmpty()) {
                val oldest = queue.firstOrNull() ?: break
                if (now - oldest <= RATE_WINDOW_MS) break
                queue.removeFirst()
            }
            if (queue.size >= MAX_REQUESTS_PER_WINDOW) return false
            queue.addLast(now)
            return true
        }
    }

    private object SandboxedDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = Dns.SYSTEM.lookup(hostname)
            val publicOnly = addresses.filter(::isPublicAddress)
            if (publicOnly.isEmpty()) {
                throw UnknownHostException("Blocked non-public host: $hostname")
            }
            return publicOnly
        }
    }

    internal fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return false
        }
        val bytes = address.address
        if (address is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0 || b0 == 10 || b0 == 127) return false
            if (b0 == 100 && b1 in 64..127) return false // CGNAT 100.64.0.0/10
            if (b0 == 169 && b1 == 254) return false // Link-local
            if (b0 == 172 && b1 in 16..31) return false
            if (b0 == 192 && b1 == 168) return false
            if (b0 >= 224) return false
            return true
        }
        if (bytes.size == 16) {
            val first = bytes[0].toInt() and 0xFF
            val second = bytes[1].toInt() and 0xFF
            // Unique local fc00::/7 or link-local fe80::/10
            if ((first and 0xFE) == 0xFC) return false
            if (first == 0xFE && (second and 0xC0) == 0x80) return false
        }
        return true
    }

    private fun isLiteralPrivateOrLocalIp(rawHost: String): Boolean {
        val host = rawHost.removeSurrounding("[", "]")
        val looksLikeIp = host.all { it.isDigit() || it == '.' } || host.contains(':')
        if (!looksLikeIp) return false
        return runCatching { !isPublicAddress(InetAddress.getByName(host)) }.getOrDefault(true)
    }
}
