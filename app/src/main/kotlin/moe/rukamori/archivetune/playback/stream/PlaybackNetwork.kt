/*
 * Vibra (2026) — current playback route and connection isolation across network changes.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package moe.rukamori.archivetune.playback.stream

import android.content.Context
import android.net.ConnectivityManager
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiNetworkConfiguration
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.net.Inet6Address
import java.net.Proxy
import java.security.MessageDigest

internal fun stableNetworkIdentity(
    networkHandle: Long?,
    interfaceName: String?,
    httpProxy: String?,
    dnsServers: List<String>,
): String {
    val normalizedDns = dnsServers.filter(String::isNotBlank).sorted().joinToString(",")
    val payload = "${networkHandle ?: -1L}|${interfaceName.orEmpty()}|${httpProxy.orEmpty()}|$normalizedDns"
    return MessageDigest.getInstance("SHA-256")
        .digest(payload.toByteArray())
        .take(16).joinToString("") { "%02x".format(it) }
}

internal fun playbackNetworkConfiguration(context: Context): YoutubeiNetworkConfiguration {
    val manager = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
    val network = manager.activeNetwork
    val linkProperties = network?.let { runCatching { manager.getLinkProperties(it) }.getOrNull() }
    val dnsServers = linkProperties?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty()
    val networkIdentity =
        stableNetworkIdentity(
            networkHandle = network?.networkHandle,
            interfaceName = linkProperties?.interfaceName,
            httpProxy = linkProperties?.httpProxy?.let { "${it.host}:${it.port}" },
            dnsServers = dnsServers,
        )
    val proxy = YouTube.streamProxy
    return YoutubeiNetworkConfiguration(
        proxy = proxy,
        proxyUsername = YouTube.proxyUsername,
        proxyPassword = YouTube.proxyPassword,
        dns = if (proxy == null) playbackAddressFamilyFallback.dns(networkIdentity, YouTube.dns) else YouTube.dns,
        // Only a digest is retained. Never log this configuration or its identity.
        networkIdentity = networkIdentity,
    )
}

internal class PlaybackHttpClient(
    private val context: Context,
    private val baseClient: OkHttpClient,
    private val connectionPool: () -> ConnectionPool = { ConnectionPool() },
) : Call.Factory {
    private var configuration: YoutubeiNetworkConfiguration? = null
    private val clientsByIpv6 = mutableMapOf<Boolean?, OkHttpClient>()

    @Synchronized
    fun evictAll() {
        clientsByIpv6.values.forEach { it.connectionPool.evictAll() }
        clientsByIpv6.clear()
        configuration = null
    }

    @Synchronized
    override fun newCall(request: Request): Call {
        val current = playbackNetworkConfiguration(context)
        val requestedIpv6 = request.url.queryParameter("ip")
            ?.takeIf { it.isNotBlank() && request.url.host.isGoogleVideoHost() && current.proxy == null }
            ?.contains(':')
        if (current != configuration) {
            clientsByIpv6.values.forEach { it.connectionPool.evictAll() }
            clientsByIpv6.clear()
            configuration = current
        }
        val activeClient = clientsByIpv6.getOrPut(requestedIpv6) {
            val username = current.proxyUsername
            val password = current.proxyPassword
            val dns = if (requestedIpv6 == null) current.dns else Dns { hostname ->
                val addresses = current.dns.lookup(hostname)
                if (hostname.isGoogleVideoHost()) {
                    addresses.filter { (it is Inet6Address) == requestedIpv6 }
                        .ifEmpty { addresses }
                } else {
                    addresses
                }
            }
            baseClient.newBuilder()
                .connectionPool(connectionPool())
                .proxy(current.proxy ?: Proxy.NO_PROXY)
                .dns(dns)
                .eventListener(
                    playbackAddressFamilyFallback.connectionListener(current.networkIdentity.orEmpty()) {
                        Timber.w("IPv6 connection to YouTube media failed; using IPv4 on this network")
                    },
                )
                .proxyAuthenticator { _, response ->
                    if (current.proxy == null || username.isNullOrBlank() || password.isNullOrBlank() ||
                        response.request.header("Proxy-Authorization") != null
                    ) {
                        null
                    } else {
                        response.request.newBuilder()
                            .header("Proxy-Authorization", Credentials.basic(username, password))
                            .build()
                    }
                }
                .build()
        }
        return activeClient.newCall(request)
    }
}
