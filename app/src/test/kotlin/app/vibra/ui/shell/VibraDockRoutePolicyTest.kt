/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraDockRoutePolicyTest {
    @Test
    fun playlistDetailRoutesKeepFullDock() {
        assertFalse(isLibrarySubScreenRoute("online_playlist/{playlistId}"))
        assertFalse(isLibrarySubScreenRoute("spotify_playlist/{playlistId}"))
        assertFalse(isLibrarySubScreenRoute("local_playlist/{playlistId}"))
        assertFalse(isLibrarySubScreenRoute("cache_playlist/{playlist}"))
        assertFalse(isLibrarySubScreenRoute("top_playlist/{top}"))
        assertFalse(isLibrarySubScreenRoute("spotify_liked_songs"))
        assertFalse(isLibrarySubScreenRoute("auto_playlist/{playlist}?tab={tab}", playlistArg = "liked"))
        assertFalse(isLibrarySubScreenRoute("auto_playlist/{playlist}?tab={tab}", playlistArg = null))
    }

    @Test
    fun libraryUtilitySubScreensUseCompactDock() {
        assertTrue(isLibrarySubScreenRoute("history"))
        assertTrue(isLibrarySubScreenRoute("local_songs"))
        assertTrue(isLibrarySubScreenRoute("account"))
        assertTrue(isLibrarySubScreenRoute(VibraRoutes.Stats))
        assertTrue(isLibrarySubScreenRoute("auto_playlist/{playlist}?tab={tab}", playlistArg = "downloaded"))
    }
}
