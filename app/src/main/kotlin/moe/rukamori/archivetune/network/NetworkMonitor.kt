/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.network

import app.vibra.network.NetworkStateMonitor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

internal interface NetworkEvents<T> {
    fun onCapabilitiesChanged(
        network: T,
        isValidatedInternet: Boolean,
    )

    fun onLost(network: T)
}

internal class ValidatedNetworkRegistry<T>(
    initialValidatedNetworks: Set<T> = emptySet(),
) {
    private val validatedNetworks = initialValidatedNetworks.toMutableSet()

    @Synchronized
    fun isOnline(): Boolean = validatedNetworks.isNotEmpty()

    @Synchronized
    fun onCapabilitiesChanged(
        network: T,
        isValidatedInternet: Boolean,
    ): Boolean {
        if (isValidatedInternet) {
            validatedNetworks += network
        } else {
            validatedNetworks -= network
        }
        return validatedNetworks.isNotEmpty()
    }

    @Synchronized
    fun onLost(network: T): Boolean {
        validatedNetworks -= network
        return validatedNetworks.isNotEmpty()
    }
}

internal fun <T> validatedNetworkStatusFlow(
    initialValidatedNetworks: Set<T> = emptySet(),
    register: (NetworkEvents<T>) -> AutoCloseable,
): Flow<Boolean> =
    callbackFlow {
        val registry = ValidatedNetworkRegistry(initialValidatedNetworks)
        trySend(registry.isOnline())

        val handle =
            register(
                object : NetworkEvents<T> {
                    override fun onCapabilitiesChanged(
                        network: T,
                        isValidatedInternet: Boolean,
                    ) {
                        trySend(registry.onCapabilitiesChanged(network, isValidatedInternet))
                    }

                    override fun onLost(network: T) {
                        trySend(registry.onLost(network))
                    }
                },
            )

        awaitClose {
            handle.close()
        }
    }.distinctUntilChanged()

/** Read the active networks at collection time, including short-lived first() consumers. */
internal fun <T> currentValidatedNetworkStatusFlow(
    current: () -> Set<T>,
    register: (NetworkEvents<T>) -> AutoCloseable,
): Flow<Boolean> = flow { emitAll(validatedNetworkStatusFlow(current(), register)) }

/**
 * Unified facade delegating to the single Application-scoped [NetworkStateMonitor] so all
 * repositories, banners, and download workers share one consistent source of truth without
 * registering duplicate [android.net.ConnectivityManager.NetworkCallback]s or double-debouncing.
 */
@Singleton
class NetworkMonitor
    @Inject
    constructor(
        private val networkStateMonitor: NetworkStateMonitor,
    ) {
        /**
         * Emits the synchronous active connectivity state immediately at collection start (so
         * short-lived `.first()` consumers always read live truth) and then tracks un-debounced
         * transitions (preserving [ObserveNetworkBannerStateUseCase]'s own 750ms offline debounce).
         */
        val isOnline: Flow<Boolean> =
            flow {
                emit(networkStateMonitor.isCurrentlyOnline())
                emitAll(networkStateMonitor.instantIsOnline)
            }.distinctUntilChanged()

        fun isCurrentlyOnline(): Boolean = networkStateMonitor.isCurrentlyOnline()

        fun recheckNow(reason: String = "manual"): Boolean = networkStateMonitor.recheckNow(reason).isOnline
    }
