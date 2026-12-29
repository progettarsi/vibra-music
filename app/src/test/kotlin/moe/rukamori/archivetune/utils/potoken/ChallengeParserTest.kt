/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils.potoken

import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChallengeParserTest {
    @Test
    fun parseIntegrityTokenReportsSizeAndTrustedThreshold() {
        val trustedBytes = ByteArray(TRUSTED_INTEGRITY_TOKEN_MAX_BYTES) { it.toByte() }
        val trustedBase64 = trustedBytes.toByteString().base64().replace('+', '-').replace('/', '_')
        val trusted = parseIntegrityToken("""["$trustedBase64",3600]""")

        assertEquals(65, trusted.sizeBytes)
        assertEquals(3600L, trusted.lifetimeSeconds)
        assertTrue(trusted.sizeBytes <= TRUSTED_INTEGRITY_TOKEN_MAX_BYTES)
        assertTrue(trusted.bytesLiteral.startsWith("new Uint8Array([0,1,2,"))

        val untrustedBytes = ByteArray(TRUSTED_INTEGRITY_TOKEN_MAX_BYTES + 1) { (it + 1).toByte() }
        val untrustedBase64 = untrustedBytes.toByteString().base64().replace('+', '-').replace('/', '_')
        val untrusted = parseIntegrityToken("""["$untrustedBase64",7200]""")

        assertEquals(66, untrusted.sizeBytes)
        assertEquals(7200L, untrusted.lifetimeSeconds)
        assertFalse(untrusted.sizeBytes <= TRUSTED_INTEGRITY_TOKEN_MAX_BYTES)
    }
}
