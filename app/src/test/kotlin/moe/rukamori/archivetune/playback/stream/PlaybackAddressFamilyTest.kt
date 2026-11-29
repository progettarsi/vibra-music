/*
 * Vibra (2026) — unit tests for MediaSessionNavigationPlayer and PlaybackAddressFamilyFallback.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.playback.stream

import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class PlaybackAddressFamilyTest {
    @Test
    fun googleVideoHostMatchesRootAndSubdomainsOnly() {
        assertTrue("googlevideo.com".isGoogleVideoHost())
        assertTrue("rr8---sn-example.googlevideo.com".isGoogleVideoHost())
        assertFalse("notgooglevideo.com".isGoogleVideoHost())
        assertFalse("www.youtube.com".isGoogleVideoHost())
    }

    @Test
    fun defaultDnsPassesThroughUntilIpv6FallbackTriggers() {
        val fallback = PlaybackAddressFamilyFallback()
        val ipv6 = InetAddress.getByName("2001:db8::1")
        val ipv4 = InetAddress.getByName("198.51.100.1")
        val delegate = Dns { listOf(ipv6, ipv4) }

        val result = fallback.dns("net-1", delegate).lookup("rr1.googlevideo.com")
        assertEquals(listOf(ipv6, ipv4), result)
    }
}
