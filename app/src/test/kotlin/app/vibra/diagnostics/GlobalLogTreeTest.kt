/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.diagnostics

import android.util.Log
import moe.rukamori.archivetune.utils.GlobalLog
import moe.rukamori.archivetune.utils.GlobalLogTree
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GlobalLogTreeTest {
    @Before
    fun setUp() {
        GlobalLog.clear()
    }

    @After
    fun tearDown() {
        GlobalLog.clear()
    }

    @Test
    fun releaseTreeDropsVerboseAndDebugLogs() {
        val tree = GlobalLogTree(allowVerboseAndDebug = false)

        tree.v("verbose message with sp_dc=verbose_secret_123")
        tree.d("debug message with SAPISID=debug_secret_456")

        assertTrue("Release GlobalLogTree must drop VERBOSE and DEBUG entries", GlobalLog.logs.value.isEmpty())
    }

    @Test
    fun releaseTreeRedactsSecretsOnInfoWarnAndError() {
        val tree = GlobalLogTree(allowVerboseAndDebug = false)

        tree.i("Spotify header Cookie: sp_dc=AQB_secret_spdc_999; sp_key=secret_spkey_888; extra=extra_cookie_777")
        tree.w("YouTube auth SAPISID=secret_sapisid_111 __Secure-3PAPISID=secret_3papisid_222 SAPISIDHASH 1700000000_secret_hash_333")
        tree.e(
            IllegalStateException("Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.secret_jwt_payload_444"),
            "Request failed with Bearer secret_bearer_555",
        )

        val entries = GlobalLog.logs.value
        assertEquals(3, entries.size)
        assertEquals(listOf(Log.INFO, Log.WARN, Log.ERROR), entries.map { it.level })

        val infoMessage = entries[0].message
        assertFalse(infoMessage.contains("AQB_secret_spdc_999"))
        assertFalse(infoMessage.contains("secret_spkey_888"))
        assertFalse(infoMessage.contains("extra_cookie_777"))
        assertTrue(infoMessage.contains("sp_dc=***"))
        assertTrue(infoMessage.contains("sp_key=***"))

        val warnMessage = entries[1].message
        assertFalse(warnMessage.contains("secret_sapisid_111"))
        assertFalse(warnMessage.contains("secret_3papisid_222"))
        assertFalse(warnMessage.contains("1700000000_secret_hash_333"))
        assertTrue(warnMessage.contains("SAPISID=***"))
        assertTrue(warnMessage.contains("__Secure-3PAPISID=***"))
        assertTrue(warnMessage.contains("SAPISIDHASH ***"))

        val errorMessage = entries[2].message
        assertFalse(errorMessage.contains("secret_jwt_payload_444"))
        assertFalse(errorMessage.contains("secret_bearer_555"))
        assertTrue(errorMessage.contains("Bearer ***"))
    }

    @Test
    fun debugTreeRetainsVerboseAndDebugWhileStillRedactingSecrets() {
        val tree = GlobalLogTree(allowVerboseAndDebug = true)

        tree.v("verbose sp_dc=secret_v_token")
        tree.d("debug SAPISID=secret_d_token")

        val entries = GlobalLog.logs.value
        assertEquals(2, entries.size)
        assertEquals(listOf(Log.VERBOSE, Log.DEBUG), entries.map { it.level })
        assertFalse(entries[0].message.contains("secret_v_token"))
        assertTrue(entries[0].message.contains("sp_dc=***"))
        assertFalse(entries[1].message.contains("secret_d_token"))
        assertTrue(entries[1].message.contains("SAPISID=***"))
    }

    @Test
    fun globalLogFormatFormatsTimestampAndLevelCleanly() {
        GlobalLog.append(Log.INFO, "TestTag", "Ready")
        val entry = GlobalLog.logs.value.single()
        val formatted = GlobalLog.format(entry)

        assertTrue(
            "Expected [HH:mm:ss.SSS] I/TestTag: Ready, got: $formatted",
            Regex("""^\[\d{2}:\d{2}:\d{2}\.\d{3}] I/TestTag: Ready$""").matches(formatted),
        )
    }
}
