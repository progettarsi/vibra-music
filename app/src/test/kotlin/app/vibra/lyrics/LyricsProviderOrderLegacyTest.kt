/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.lyrics

import moe.rukamori.archivetune.constants.DefaultLyricsProviderOrder
import moe.rukamori.archivetune.constants.PreferredLyricsProvider
import moe.rukamori.archivetune.constants.deserializeLyricsProviderOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsProviderOrderLegacyTest {
    @Test
    fun legacyPaxsenixEntriesAreSafelyIgnoredAndLrclibPreservedFirst() {
        val result =
            deserializeLyricsProviderOrder(
                "PAXSENIX_APPLE_MUSIC,PAXSENIX_SPOTIFY,PAXSENIX_MUSIXMATCH,LRCLIB",
            )

        assertEquals(PreferredLyricsProvider.LRCLIB, result.first())
        assertEquals(DefaultLyricsProviderOrder.toSet(), result.toSet())
        assertEquals(DefaultLyricsProviderOrder.size, result.size)
    }
}
