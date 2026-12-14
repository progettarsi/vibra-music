/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Simple NetworkConnectivityObserver based on OuterTune's implementation.
 * Uses multicast [StateFlow] / [SharedFlow] so multiple collectors never steal events from each other.
 */
class NetworkConnectivityObserver(
    context: Context,
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _networkStatus = MutableStateFlow(isCurrentlyConnected())
    val networkStatus: StateFlow<Boolean> = _networkStatus.asStateFlow()

    /** Emits the active network handle whenever the underlying route changes (e.g. Wi-Fi <-> 4G/5G). */
    private val _networkChanges =
        MutableSharedFlow<Long>(
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val networkChanges: SharedFlow<Long> = _networkChanges.asSharedFlow()

    @Volatile
    private var lastObservedNetworkHandle: Long? = null

    @Volatile
    private var registered: Boolean = false

    private fun emitNetworkChangeIfNeeded(network: Network? = connectivityManager.activeNetwork) {
        val handle = network?.networkHandle ?: return
        val previous = lastObservedNetworkHandle
        lastObservedNetworkHandle = handle
        if (previous != null && previous != handle) {
            _networkChanges.tryEmit(handle)
        }
    }

    private val networkCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                emitNetworkChangeIfNeeded(network)
                _networkStatus.value = true
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) {
                if (networkCapabilities.isConnectedForPlayback()) {
                    emitNetworkChangeIfNeeded(network)
                    _networkStatus.value = true
                }
            }

            override fun onLost(network: Network) {
                val connected = isCurrentlyConnected()
                if (connected) {
                    emitNetworkChangeIfNeeded(connectivityManager.activeNetwork)
                }
                _networkStatus.value = connected
            }
        }

    init {
        lastObservedNetworkHandle = runCatching { connectivityManager.activeNetwork?.networkHandle }.getOrNull()
        val request =
            NetworkRequest
                .Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()

        try {
            connectivityManager.registerNetworkCallback(request, networkCallback)
            registered = true
        } catch (e: Exception) {
            // Fallback: assume connected if registration fails
            _networkStatus.value = true
        }

        // Sync initial state
        _networkStatus.value = isCurrentlyConnected()
    }

    fun recheckNow(): Boolean {
        val connected = isCurrentlyConnected()
        if (connected) {
            emitNetworkChangeIfNeeded(connectivityManager.activeNetwork)
        }
        _networkStatus.value = connected
        return connected
    }

    fun unregister() {
        if (!registered) return
        registered = false
        runCatching {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        }
    }

    /**
     * Check current connectivity state synchronously (supports VPN tunnels that omit VALIDATED).
     */
    fun isCurrentlyConnected(): Boolean =
        try {
            val activeNetwork = connectivityManager.activeNetwork
            val networkCapabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
            networkCapabilities?.isConnectedForPlayback() == true
        } catch (e: Exception) {
            false
        }

    private fun NetworkCapabilities.isConnectedForPlayback(): Boolean {
        val hasInternet = hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (!hasInternet) return false
        val isNotSuspended =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
            } else {
                true
            }
        if (!isNotSuspended) return false
        val isCaptivePortal =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
            } else {
                false
            }
        if (isCaptivePortal) return false
        val isValidated =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } else {
                true
            }
        val isVpn =
            hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                !hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        return isValidated || isVpn
    }

    /** Returns true only when active internet connectivity is validated AND unmetered (e.g. Wi-Fi). */
    fun isCurrentlyUnmetered(): Boolean =
        try {
            val activeNetwork = connectivityManager.activeNetwork ?: return false
            val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
            val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val isValidated =
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                } else {
                    true
                }
            val isNotMetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            hasInternet && isValidated && isNotMetered
        } catch (e: Exception) {
            false
        }
}
