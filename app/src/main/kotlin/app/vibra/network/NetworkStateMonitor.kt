/*
 * Vibra (2026) — centralized Application-level network monitor with asymmetric debounce,
 * unmetered (Wi-Fi) detection, O(1) offline download availability state, and offline tap guard.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import app.vibra.diagnostics.VibraHealthLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import timber.log.Timber

/** Unified reactive network status shared across UI, Home SWR, and playback hardening. */
@Immutable
sealed interface NetworkStatus {
    @Immutable
    data class Online(val isUnmetered: Boolean) : NetworkStatus

    @Immutable
    data object Offline : NetworkStatus

    val isOnline: Boolean get() = this is Online
    val isOffline: Boolean get() = this is Offline
    val isUnmeteredOnline: Boolean get() = (this as? Online)?.isUnmetered == true
}

/**
 * Applies asymmetric debouncing to raw [NetworkStatus] emissions:
 * - `Online -> Offline`: debounced by [offlineDebounceMs] (default 1800ms) so transient
 *   Wi-Fi <-> 4G/5G handovers never flash offline banners or disrupt UI flows.
 * - `Offline -> Online`: emitted immediately (or after [onlineStabilizeMs] <= 150ms).
 * - `Online(unmetered) <-> Online(metered)`: emitted immediately without passing through Offline.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun Flow<NetworkStatus>.debounceAsymmetric(
    offlineDebounceMs: Long = NetworkStateMonitor.OFFLINE_DEBOUNCE_MS,
    onlineStabilizeMs: Long = NetworkStateMonitor.ONLINE_STABILIZE_MS,
): Flow<NetworkStatus> {
    var hasEmitted = false
    var lastEmitted: NetworkStatus? = null
    return distinctUntilChanged()
        .transformLatest { raw ->
            if (!hasEmitted) {
                hasEmitted = true
                lastEmitted = raw
                emit(raw)
                return@transformLatest
            }
            when (raw) {
                is NetworkStatus.Offline -> {
                    if (lastEmitted is NetworkStatus.Online && offlineDebounceMs > 0L) {
                        delay(offlineDebounceMs)
                    }
                    lastEmitted = raw
                    emit(raw)
                }

                is NetworkStatus.Online -> {
                    if (lastEmitted is NetworkStatus.Offline && onlineStabilizeMs > 0L) {
                        delay(onlineStabilizeMs)
                    }
                    lastEmitted = raw
                    emit(raw)
                }
            }
        }
        .distinctUntilChanged()
}

/** Pure JVM-testable representation of Android [NetworkCapabilities]. */
internal data class NetworkCapabilitiesSnapshot(
    val hasInternet: Boolean,
    val isValidated: Boolean,
    val isNotSuspended: Boolean,
    val isCaptivePortal: Boolean,
    val isUnmetered: Boolean,
    val isVpn: Boolean,
) {
    /** True when the transport can be attempted for an explicit user manual retry (even if OS validation is lagging). */
    val isUsableTransport: Boolean
        get() = hasInternet && isNotSuspended && !isCaptivePortal

    /**
     * Hybrid validation policy:
     * - Captive portals, suspended networks, and networks lacking INTERNET are always Offline.
     * - Validated networks and active VPN tunnels are immediately Online.
     * - Unvalidated non-VPN networks (dead Wi-Fi without WAN vs Private DNS / Doze wake) stay
     *   Offline until [isAppValidated] confirms real HTTP traffic succeeded on this exact handle.
     */
    fun toOnlineStatusOrNull(isAppValidated: Boolean): NetworkStatus.Online? {
        if (!isUsableTransport) return null
        val usable = isValidated || isVpn || isAppValidated
        if (!usable) return null
        return NetworkStatus.Online(isUnmetered = isUnmetered)
    }
}

/**
 * Thread-safe, pure JVM-testable tracker of active networks and app-level HTTP validations.
 * Always recomputes ground truth from the current active network + remaining tracked networks so
 * losing a secondary network during Wi-Fi <-> 5G / VPN handover NEVER flips the app to Offline.
 */
internal class NetworkRegistryTracker<T : Any>(
    private val handleOf: (T) -> Long,
) {
    private val knownNetworks = ConcurrentHashMap<T, NetworkCapabilitiesSnapshot>()
    private val appValidatedHandles = ConcurrentHashMap.newKeySet<Long>()

    fun onNetworkUpdated(
        network: T,
        snapshot: NetworkCapabilitiesSnapshot?,
        activeNetwork: T?,
        activeSnapshot: NetworkCapabilitiesSnapshot?,
    ): NetworkStatus {
        if (snapshot == null || !snapshot.isUsableTransport) {
            knownNetworks.remove(network)
            appValidatedHandles.remove(handleOf(network))
        } else {
            knownNetworks[network] = snapshot
        }
        return computeAggregateStatus(activeNetwork, activeSnapshot)
    }

    fun onNetworkLost(
        network: T,
        activeNetwork: T?,
        activeSnapshot: NetworkCapabilitiesSnapshot?,
    ): NetworkStatus {
        knownNetworks.remove(network)
        appValidatedHandles.remove(handleOf(network))
        return computeAggregateStatus(activeNetwork, activeSnapshot)
    }

    fun markRealTrafficSuccess(
        activeNetwork: T?,
        activeSnapshot: NetworkCapabilitiesSnapshot?,
    ): NetworkStatus {
        if (activeNetwork != null && activeSnapshot?.isUsableTransport == true) {
            appValidatedHandles += handleOf(activeNetwork)
            knownNetworks[activeNetwork] = activeSnapshot
        }
        return computeAggregateStatus(activeNetwork, activeSnapshot)
    }

    fun recheck(
        activeNetwork: T?,
        activeSnapshot: NetworkCapabilitiesSnapshot?,
        inspectNetwork: (T) -> NetworkCapabilitiesSnapshot?,
    ): NetworkStatus {
        val activeHandle = activeNetwork?.let(handleOf)
        for (tracked in knownNetworks.keys.toList()) {
            val fresh = inspectNetwork(tracked)
            if (fresh == null || !fresh.isUsableTransport) {
                knownNetworks.remove(tracked)
                val trackedHandle = handleOf(tracked)
                if (trackedHandle != activeHandle) {
                    appValidatedHandles.remove(trackedHandle)
                }
            } else {
                knownNetworks[tracked] = fresh
            }
        }
        if (activeNetwork != null) {
            if (activeSnapshot != null && activeSnapshot.isUsableTransport) {
                knownNetworks[activeNetwork] = activeSnapshot
            } else {
                knownNetworks.remove(activeNetwork)
                appValidatedHandles.remove(handleOf(activeNetwork))
            }
        }
        val liveHandles = knownNetworks.keys.mapTo(HashSet(), handleOf)
        if (activeHandle != null && activeSnapshot?.isUsableTransport == true) {
            liveHandles += activeHandle
        }
        appValidatedHandles.removeIf { handle -> handle !in liveHandles }
        return computeAggregateStatus(activeNetwork, activeSnapshot)
    }

    fun evaluateActiveSync(
        activeNetwork: T?,
        activeSnapshot: NetworkCapabilitiesSnapshot?,
    ): NetworkStatus {
        if (activeNetwork == null || activeSnapshot == null) return NetworkStatus.Offline
        val isAppValidated = appValidatedHandles.contains(handleOf(activeNetwork))
        return activeSnapshot.toOnlineStatusOrNull(isAppValidated) ?: NetworkStatus.Offline
    }

    fun computeAggregateStatus(
        activeNetwork: T?,
        activeSnapshot: NetworkCapabilitiesSnapshot?,
    ): NetworkStatus {
        if (activeNetwork != null && activeSnapshot != null) {
            val activeOnline =
                activeSnapshot.toOnlineStatusOrNull(
                    isAppValidated = appValidatedHandles.contains(handleOf(activeNetwork)),
                )
            if (activeOnline != null) return activeOnline
        }
        var anyOnline = false
        var anyUnmetered = false
        for ((network, snapshot) in knownNetworks) {
            val online =
                snapshot.toOnlineStatusOrNull(
                    isAppValidated = appValidatedHandles.contains(handleOf(network)),
                )
            if (online != null) {
                anyOnline = true
                if (online.isUnmetered) anyUnmetered = true
            }
        }
        return if (anyOnline) NetworkStatus.Online(isUnmetered = anyUnmetered) else NetworkStatus.Offline
    }

    fun isHandleAppValidated(handle: Long): Boolean = appValidatedHandles.contains(handle)
}

/**
 * Single Application-scoped network monitor backed by coordinated [ConnectivityManager.NetworkCallback]s
 * (all-networks including VPN + default-network route watcher).
 * Initializes synchronously from the current active network so Frame 0 never flashes a false Offline state.
 */
@Singleton
class NetworkStateMonitor
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) {
        private val connectivityManager: ConnectivityManager? =
            runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()

        private val scope =
            CoroutineScope(
                SupervisorJob() + Dispatchers.Default + VibraHealthLogger.exceptionHandler("NetworkStateMonitor"),
            )
        private val tracker = NetworkRegistryTracker<Network>(handleOf = Network::getNetworkHandle)
        private val lastObservedRouteHandle = AtomicReference<Long?>(null)

        private val _rawStatus = MutableStateFlow(readCurrentStatusSync())

        /** Instant (un-debounced) reactive online flag for synchronous/short-lived consumers and banner use cases. */
        val instantIsOnline: Flow<Boolean> = _rawStatus.map { it.isOnline }.distinctUntilChanged()

        /** Asymmetrically debounced reactive network status (1800ms Online->Offline, immediate Offline->Online). */
        val status: StateFlow<NetworkStatus> =
            _rawStatus
                .debounceAsymmetric(
                    offlineDebounceMs = OFFLINE_DEBOUNCE_MS,
                    onlineStabilizeMs = ONLINE_STABILIZE_MS,
                )
                .stateIn(
                    scope = scope,
                    started = SharingStarted.Eagerly,
                    initialValue = _rawStatus.value,
                )

        val isOnline: Flow<Boolean> = status.map { it.isOnline }.distinctUntilChanged()

        private val _networkRouteChanges =
            MutableSharedFlow<Long>(
                extraBufferCapacity = 1,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )

        /** Emits the active network handle whenever the underlying IP route changes (Wi-Fi <-> 5G / VPN) or recovers from Offline. */
        val networkRouteChanges: SharedFlow<Long> = _networkRouteChanges.asSharedFlow()

        private val _foregroundResumes =
            MutableSharedFlow<Long>(
                extraBufferCapacity = 1,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )

        /** Emits the background duration (ms) when the app returns to foreground after standby/background. */
        val foregroundResumes: SharedFlow<Long> = _foregroundResumes.asSharedFlow()

        private val allNetworksCallback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    runCatching {
                        val caps = connectivityManager?.getNetworkCapabilities(network)?.toSnapshot()
                        updateTrackedNetwork(network, caps, reason = "onAvailable")
                    }
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    runCatching {
                        updateTrackedNetwork(network, networkCapabilities.toSnapshot(), reason = "onCapabilitiesChanged")
                    }
                }

                override fun onLost(network: Network) {
                    runCatching {
                        val (active, activeSnapshot) = readActiveNetworkPair()
                        val next = tracker.onNetworkLost(network, active, activeSnapshot)
                        publishStatus(next, active, reason = "onLost")
                    }
                }

                override fun onUnavailable() {
                    runCatching {
                        val (active, activeSnapshot) = readActiveNetworkPair()
                        val next = tracker.computeAggregateStatus(active, activeSnapshot)
                        publishStatus(next, active, reason = "onUnavailable")
                    }
                }
            }

        private val defaultNetworkCallback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    runCatching {
                        val caps = connectivityManager?.getNetworkCapabilities(network)?.toSnapshot()
                        val next = tracker.onNetworkUpdated(network, caps, activeNetwork = network, activeSnapshot = caps)
                        publishStatus(next, network, reason = "defaultOnAvailable")
                    }
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    runCatching {
                        val snapshot = networkCapabilities.toSnapshot()
                        val next = tracker.onNetworkUpdated(network, snapshot, activeNetwork = network, activeSnapshot = snapshot)
                        publishStatus(next, network, reason = "defaultOnCapabilitiesChanged")
                    }
                }

                override fun onLost(network: Network) {
                    // Never remove from tracker here (allNetworksCallback owns tracked removals) to avoid double-onLost races.
                    recheckNow("defaultOnLost")
                }
            }

        init {
            val (active, _) = readActiveNetworkPair()
            lastObservedRouteHandle.set(active?.networkHandle)
            registerSafely()
        }

        fun currentSnapshot(): NetworkStatus = status.value

        fun isCurrentlyOnline(): Boolean = readCurrentStatusSync().isOnline

        fun isCurrentlyUnmetered(): Boolean = readCurrentStatusSync().isUnmeteredOnline

        /**
         * Returns true when either [isCurrentlyOnline] is true OR the active network has usable
         * INTERNET transport (non-captive, non-suspended) whose OS validation probe may be lagging
         * (e.g. Private DNS / Doze wake). Used strictly for explicit user pull-to-refresh bypass.
         */
        fun hasUsableTransportForManualRetry(): Boolean {
            if (isCurrentlyOnline()) return true
            val (_, activeSnapshot) = readActiveNetworkPair()
            return activeSnapshot?.isUsableTransport == true
        }

        /**
         * Re-queries [ConnectivityManager.activeNetwork] and prunes only dead tracked entries,
         * recovering immediately from any dropped callbacks across Doze / App Standby.
         */
        fun recheckNow(reason: String = "manual"): NetworkStatus {
            val (active, activeSnapshot) = readActiveNetworkPair()
            val next =
                tracker.recheck(
                    activeNetwork = active,
                    activeSnapshot = activeSnapshot,
                    inspectNetwork = { net ->
                        runCatching { connectivityManager?.getNetworkCapabilities(net)?.toSnapshot() }.getOrNull()
                    },
                )
            publishStatus(next, active, reason = "recheck:$reason")
            return next
        }

        /**
         * Called by InnerTube / Spotify HTTP clients upon receiving any real HTTP response over
         * the wire, promoting the current [Network.getNetworkHandle] so Private DNS / Doze networks
         * that omit `NET_CAPABILITY_VALIDATED` immediately self-heal to Online.
         */
        fun reportRealTrafficSuccess() {
            val (active, activeSnapshot) = readActiveNetworkPair()
            if (active == null || activeSnapshot == null) return
            if (activeSnapshot.isValidated || activeSnapshot.isVpn) return
            if (tracker.isHandleAppValidated(active.networkHandle)) return
            val next = tracker.markRealTrafficSuccess(active, activeSnapshot)
            publishStatus(next, active, reason = "real_traffic_validated")
        }

        /** Called by [moe.rukamori.archivetune.App] when returning to foreground after background/standby. */
        fun notifyForegroundResume(backgroundDurationMs: Long) {
            VibraHealthLogger.info("NETWORK", "foreground resume after ${backgroundDurationMs}ms")
            _foregroundResumes.tryEmit(backgroundDurationMs)
        }

        private fun registerSafely() {
            val cm = connectivityManager ?: return
            // Explicitly remove NET_CAPABILITY_NOT_VPN (added by default by NetworkRequest.Builder)
            // and omit NET_CAPABILITY_NOT_RESTRICTED so active VPN tunnels are always observed.
            val request =
                NetworkRequest
                    .Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build()
            try {
                cm.registerNetworkCallback(request, allNetworksCallback)
            } catch (e: SecurityException) {
                Timber.tag(TAG).w(e, "NetworkCallback registration denied; falling back to sync probe")
                recheckNow("register_denied")
            } catch (e: RuntimeException) {
                Timber.tag(TAG).w(e, "NetworkCallback registration failed; falling back to sync probe")
                recheckNow("register_failed")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    cm.registerDefaultNetworkCallback(defaultNetworkCallback)
                }.onFailure { e ->
                    VibraHealthLogger.warn("NETWORK", "registerDefaultNetworkCallback failed: ${e.javaClass.simpleName}", e)
                }
            }
        }

        private fun updateTrackedNetwork(
            network: Network,
            snapshot: NetworkCapabilitiesSnapshot?,
            reason: String,
        ) {
            val (active, activeSnapshot) = readActiveNetworkPair()
            val next = tracker.onNetworkUpdated(network, snapshot, active, activeSnapshot)
            publishStatus(next, active, reason = reason)
        }

        private fun publishStatus(
            next: NetworkStatus,
            activeNetwork: Network?,
            reason: String,
        ) {
            val previous = _rawStatus.value
            _rawStatus.value = next
            val activeHandle = activeNetwork?.networkHandle
            val previousHandle = lastObservedRouteHandle.getAndSet(activeHandle)
            val recoveredFromOffline = previous.isOffline && next.isOnline
            val routeSwitched = next.isOnline && activeHandle != null && previousHandle != null && previousHandle != activeHandle
            if (previous != next || routeSwitched) {
                VibraHealthLogger.info(
                    "NETWORK",
                    "$previous -> $next (reason=$reason, activeHandle=${activeHandle ?: "none"}, routeSwitched=$routeSwitched)",
                )
            }
            if ((recoveredFromOffline || routeSwitched) && activeHandle != null) {
                _networkRouteChanges.tryEmit(activeHandle)
            }
        }

        private fun readCurrentStatusSync(): NetworkStatus {
            val (active, activeSnapshot) = readActiveNetworkPair()
            return tracker.evaluateActiveSync(active, activeSnapshot)
        }

        private fun readActiveNetworkPair(): Pair<Network?, NetworkCapabilitiesSnapshot?> {
            val cm = connectivityManager ?: return null to null
            return runCatching {
                val active = cm.activeNetwork ?: return null to null
                val snapshot = cm.getNetworkCapabilities(active)?.toSnapshot()
                active to snapshot
            }.getOrElse { null to null }
        }

        private fun NetworkCapabilities.toSnapshot(): NetworkCapabilitiesSnapshot {
            val hasInternet = hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val isValidated =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                } else {
                    true
                }
            val isNotSuspended =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
                } else {
                    true
                }
            val isCaptivePortal =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
                } else {
                    false
                }
            val isUnmetered = hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val isVpn =
                hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                    !hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            return NetworkCapabilitiesSnapshot(
                hasInternet = hasInternet,
                isValidated = isValidated,
                isNotSuspended = isNotSuspended,
                isCaptivePortal = isCaptivePortal,
                isUnmetered = isUnmetered,
                isVpn = isVpn,
            )
        }

        companion object {
            private const val TAG = "NetworkStateMonitor"
            const val OFFLINE_DEBOUNCE_MS: Long = 1_800L
            const val ONLINE_STABILIZE_MS: Long = 0L
        }
    }

/**
 * Compose-immutable offline availability snapshot for O(1) download lookups across Home & lists
 * without triggering full-list recompositions or DB queries during scroll.
 */
@Immutable
data class OfflineAvailabilityState(
    val isOffline: Boolean = false,
    val downloadedIds: Set<String> = emptySet(),
) {
    val hasDownloads: Boolean get() = downloadedIds.isNotEmpty()
    val downloadCount: Int get() = downloadedIds.size

    fun isMediaAvailableOffline(
        mediaId: String?,
        isLocalMedia: Boolean = false,
    ): Boolean {
        if (!isOffline) return true
        if (isLocalMedia) return true
        return mediaId != null && mediaId in downloadedIds
    }

    companion object {
        val Online = OfflineAvailabilityState(isOffline = false, downloadedIds = emptySet())
    }
}

/** CompositionLocal providing [OfflineAvailabilityState] from the root shell to all surfaces. */
val LocalOfflineAvailability = compositionLocalOf { OfflineAvailabilityState.Online }

/** Deterministic offline tap decision preventing unplayable remote items from breaking active local playback. */
enum class OfflineTapDecision {
    ALLOW,
    BLOCK_UNAVAILABLE_OFFLINE,
}

object OfflineTapGuard {
    /** Opacity applied to non-downloaded items while offline so playable tracks stand out immediately. */
    const val UNAVAILABLE_OFFLINE_ALPHA: Float = 0.45f

    fun evaluate(
        isOffline: Boolean,
        mediaId: String?,
        isLocalMedia: Boolean,
        downloadedIds: Set<String>,
    ): OfflineTapDecision {
        if (!isOffline) return OfflineTapDecision.ALLOW
        if (isLocalMedia) return OfflineTapDecision.ALLOW
        if (mediaId != null && mediaId in downloadedIds) return OfflineTapDecision.ALLOW
        return OfflineTapDecision.BLOCK_UNAVAILABLE_OFFLINE
    }
}
