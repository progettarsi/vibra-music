/*
 * Vibra (2026) — deterministic regression tests for NetworkStateMonitor P0 hardening:
 * 1. Secondary network onLost during Wi-Fi <-> 5G handover never flips to Offline.
 * 2. Dead Wi-Fi without WAN (unvalidated, non-VPN) stays Offline (no Block 2 false-online).
 * 3. VPN without OS VALIDATED is treated as Online; Captive Portal is always Offline.
 * 4. App-level real traffic validation promotes Private DNS / Doze handle & survives recheck(),
 *    and is revoked on onLost().
 * 5. recheck() recovers from stale Offline and prunes dead handles cleanly.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkStateMonitorResilienceTest {
    private val validatedWifi =
        NetworkCapabilitiesSnapshot(
            hasInternet = true,
            isValidated = true,
            isNotSuspended = true,
            isCaptivePortal = false,
            isUnmetered = true,
            isVpn = false,
        )

    private val validated5g =
        NetworkCapabilitiesSnapshot(
            hasInternet = true,
            isValidated = true,
            isNotSuspended = true,
            isCaptivePortal = false,
            isUnmetered = false,
            isVpn = false,
        )

    private val unvalidatedWifi =
        NetworkCapabilitiesSnapshot(
            hasInternet = true,
            isValidated = false,
            isNotSuspended = true,
            isCaptivePortal = false,
            isUnmetered = true,
            isVpn = false,
        )

    private val vpnWithoutValidated =
        NetworkCapabilitiesSnapshot(
            hasInternet = true,
            isValidated = false,
            isNotSuspended = true,
            isCaptivePortal = false,
            isUnmetered = false,
            isVpn = true,
        )

    private val captivePortalWifi =
        NetworkCapabilitiesSnapshot(
            hasInternet = true,
            isValidated = false,
            isNotSuspended = true,
            isCaptivePortal = true,
            isUnmetered = true,
            isVpn = false,
        )

    @Test
    fun onLostOfSecondaryNetworkWhileAnotherActiveNetworkExistsNeverEmitsOffline() {
        val tracker = NetworkRegistryTracker<String>(handleOf = { it.hashCode().toLong() })

        // Both Wi-Fi and 5G become available during handover.
        val s1 = tracker.onNetworkUpdated("wifi", validatedWifi, activeNetwork = "wifi", activeSnapshot = validatedWifi)
        assertEquals(NetworkStatus.Online(isUnmetered = true), s1)

        val s2 = tracker.onNetworkUpdated("5g", validated5g, activeNetwork = "5g", activeSnapshot = validated5g)
        assertEquals(NetworkStatus.Online(isUnmetered = false), s2)

        // Old Wi-Fi drops while 5G is already active -> MUST remain Online (metered), never Offline.
        val afterWifiLost = tracker.onNetworkLost("wifi", activeNetwork = "5g", activeSnapshot = validated5g)
        assertTrue("Expected Online after secondary Wi-Fi loss, got $afterWifiLost", afterWifiLost.isOnline)
        assertEquals(NetworkStatus.Online(isUnmetered = false), afterWifiLost)
    }

    @Test
    fun deadWifiWithoutInternetStaysOfflineSoBlock2OfflineFallbacksWork() {
        val tracker = NetworkRegistryTracker<String>(handleOf = { it.hashCode().toLong() })

        val status = tracker.onNetworkUpdated("dead_wifi", unvalidatedWifi, activeNetwork = "dead_wifi", activeSnapshot = unvalidatedWifi)
        assertEquals(NetworkStatus.Offline, status)
        assertEquals(NetworkStatus.Offline, tracker.evaluateActiveSync("dead_wifi", unvalidatedWifi))
        // Still marks transport usable for explicit manual pull-to-refresh retry.
        assertTrue(unvalidatedWifi.isUsableTransport)
    }

    @Test
    fun vpnWithoutOsValidatedIsOnlineAndCaptivePortalIsAlwaysOffline() {
        val vpnTracker = NetworkRegistryTracker<String>(handleOf = { it.hashCode().toLong() })
        val vpnStatus = vpnTracker.onNetworkUpdated("vpn0", vpnWithoutValidated, activeNetwork = "vpn0", activeSnapshot = vpnWithoutValidated)
        assertTrue("Active VPN tunnel should be Online even without OS VALIDATED", vpnStatus.isOnline)

        val captiveTracker = NetworkRegistryTracker<String>(handleOf = { it.hashCode().toLong() })
        val captiveStatus = captiveTracker.onNetworkUpdated("hotel", captivePortalWifi, activeNetwork = "hotel", activeSnapshot = captivePortalWifi)
        assertEquals(NetworkStatus.Offline, captiveStatus)
        assertFalse("Captive portal must not bypass manual retry", captivePortalWifi.isUsableTransport)
    }

    @Test
    fun realTrafficValidationPromotesPrivateDnsHandleSurvivesRecheckAndRevokesOnLost() {
        val tracker = NetworkRegistryTracker<String>(handleOf = { it.hashCode().toLong() })

        // Private DNS / Doze wake: INTERNET + NOT_SUSPENDED, OS VALIDATED missing.
        val beforeTraffic =
            tracker.onNetworkUpdated("private_dns_wifi", unvalidatedWifi, activeNetwork = "private_dns_wifi", activeSnapshot = unvalidatedWifi)
        assertEquals(NetworkStatus.Offline, beforeTraffic)

        // Real HTTP response received -> handle promoted to app-validated Online!
        val afterTraffic = tracker.markRealTrafficSuccess(activeNetwork = "private_dns_wifi", activeSnapshot = unvalidatedWifi)
        assertEquals(NetworkStatus.Online(isUnmetered = true), afterTraffic)
        assertEquals(
            "Synchronous active check must reflect app-validated handle",
            NetworkStatus.Online(isUnmetered = true),
            tracker.evaluateActiveSync("private_dns_wifi", unvalidatedWifi),
        )

        // Foreground recheckNow() on healthy active handle MUST preserve app-validation.
        val afterRecheck =
            tracker.recheck(
                activeNetwork = "private_dns_wifi",
                activeSnapshot = unvalidatedWifi,
                inspectNetwork = { net -> if (net == "private_dns_wifi") unvalidatedWifi else null },
            )
        assertEquals(NetworkStatus.Online(isUnmetered = true), afterRecheck)

        // Losing the network revokes its app-validated handle and transitions to Offline.
        val afterLost = tracker.onNetworkLost("private_dns_wifi", activeNetwork = null, activeSnapshot = null)
        assertEquals(NetworkStatus.Offline, afterLost)
        assertFalse(tracker.isHandleAppValidated("private_dns_wifi".hashCode().toLong()))
    }

    @Test
    fun recheckRecoversFromStaleOfflineAndPrunesDeadNetworks() {
        val tracker = NetworkRegistryTracker<String>(handleOf = { it.hashCode().toLong() })

        // Simulate stale Offline state (callbacks missed during Doze).
        assertEquals(NetworkStatus.Offline, tracker.computeAggregateStatus(null, null))

        // Foreground recheck queries ConnectivityManager.activeNetwork -> sees live 5G immediately.
        val recovered =
            tracker.recheck(
                activeNetwork = "5g",
                activeSnapshot = validated5g,
                inspectNetwork = { net -> if (net == "5g") validated5g else null },
            )
        assertEquals(NetworkStatus.Online(isUnmetered = false), recovered)

        // Later airplane mode (activeNetwork == null) with missed onLost -> recheck prunes dead "5g".
        val airplane =
            tracker.recheck(
                activeNetwork = null,
                activeSnapshot = null,
                inspectNetwork = { null },
            )
        assertEquals(NetworkStatus.Offline, airplane)
    }
}
