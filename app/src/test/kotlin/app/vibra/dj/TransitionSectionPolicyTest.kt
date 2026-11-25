/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.algo.steer.AlgoManaged
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.playback.queues.EmptyQueue
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitionSectionPolicyTest {
    private class FakeAlgoQueue : Queue, AlgoManaged {
        override val preloadItem = null
        override suspend fun getInitialStatus() = Queue.Status(null, emptyList(), 0)
        override fun hasNextPage() = false
        override suspend fun nextPage() = emptyList<androidx.media3.common.MediaItem>()
    }

    private class FakeCustomAlbumQueue : Queue {
        override val preloadItem = null
        override suspend fun getInitialStatus() = Queue.Status(null, emptyList(), 0)
        override fun hasNextPage() = false
        override suspend fun nextPage() = emptyList<androidx.media3.common.MediaItem>()
    }

    private class FakeCustomRadioQueue : Queue {
        override val preloadItem = null
        override suspend fun getInitialStatus() = Queue.Status(null, emptyList(), 0)
        override fun hasNextPage() = false
        override suspend fun nextPage() = emptyList<androidx.media3.common.MediaItem>()
    }

    @Test
    fun `default enabled sections exclude albums and include playlists, radio, queue`() {
        assertFalse(TransitionSection.ALBUMS in TransitionSectionPolicy.DEFAULT_ENABLED_SECTIONS)
        assertTrue(TransitionSection.PLAYLISTS in TransitionSectionPolicy.DEFAULT_ENABLED_SECTIONS)
        assertTrue(TransitionSection.RADIO_AND_FOR_YOU in TransitionSectionPolicy.DEFAULT_ENABLED_SECTIONS)
        assertTrue(TransitionSection.QUEUE_AND_SINGLES in TransitionSectionPolicy.DEFAULT_ENABLED_SECTIONS)
    }

    @Test
    fun `preference key round-trip handles null, empty, and unknown keys`() {
        assertEquals(
            TransitionSectionPolicy.DEFAULT_ENABLED_SECTIONS,
            TransitionSectionPolicy.fromPreferenceKeys(null),
        )
        assertTrue(TransitionSectionPolicy.fromPreferenceKeys(emptySet()).isEmpty())
        val subset = setOf(TransitionSection.ALBUMS, TransitionSection.RADIO_AND_FOR_YOU)
        val keys = TransitionSectionPolicy.toPreferenceKeys(subset)
        assertEquals(subset, TransitionSectionPolicy.fromPreferenceKeys(keys + "unknown_section"))
    }

    @Test
    fun `classifies YouTubeQueue by playlistId and automix flag`() {
        val radioQueue = YouTubeQueue(WatchEndpoint(videoId = "v1", playlistId = "RDAMVMv1"))
        assertEquals(
            TransitionSection.RADIO_AND_FOR_YOU,
            TransitionSectionPolicy.classifyQueue(radioQueue, isSameAlbumConsecutive = false),
        )

        val automixQueue =
            YouTubeQueue(
                endpoint = WatchEndpoint(videoId = "v1", playlistId = "PL123"),
                followAutomixPreview = true,
            )
        assertEquals(
            TransitionSection.RADIO_AND_FOR_YOU,
            TransitionSectionPolicy.classifyQueue(automixQueue, isSameAlbumConsecutive = false),
        )

        val albumQueue = YouTubeQueue(WatchEndpoint(videoId = "v1", playlistId = "OLAK5uy_abc"))
        assertEquals(
            TransitionSection.ALBUMS,
            TransitionSectionPolicy.classifyQueue(albumQueue, isSameAlbumConsecutive = false),
        )

        val playlistQueue = YouTubeQueue(WatchEndpoint(videoId = "v1", playlistId = "PLxyz"))
        assertEquals(
            TransitionSection.PLAYLISTS,
            TransitionSectionPolicy.classifyQueue(playlistQueue, isSameAlbumConsecutive = false),
        )
    }

    @Test
    fun `classifies ListQueue, EmptyQueue, AlgoManaged, and fallback queues`() {
        assertEquals(
            TransitionSection.RADIO_AND_FOR_YOU,
            TransitionSectionPolicy.classifyQueue(FakeAlgoQueue(), isSameAlbumConsecutive = false),
        )
        assertEquals(
            TransitionSection.ALBUMS,
            TransitionSectionPolicy.classifyQueue(ListQueue(title = "My Playlist", items = emptyList()), isSameAlbumConsecutive = true),
        )
        assertEquals(
            TransitionSection.PLAYLISTS,
            TransitionSectionPolicy.classifyQueue(ListQueue(title = "My Playlist", items = emptyList()), isSameAlbumConsecutive = false),
        )
        assertEquals(
            TransitionSection.QUEUE_AND_SINGLES,
            TransitionSectionPolicy.classifyQueue(ListQueue(title = null, items = emptyList()), isSameAlbumConsecutive = false),
        )
        assertEquals(
            TransitionSection.ALBUMS,
            TransitionSectionPolicy.classifyQueue(EmptyQueue, isSameAlbumConsecutive = true),
        )
        assertEquals(
            TransitionSection.QUEUE_AND_SINGLES,
            TransitionSectionPolicy.classifyQueue(EmptyQueue, isSameAlbumConsecutive = false),
        )
        assertEquals(
            TransitionSection.ALBUMS,
            TransitionSectionPolicy.classifyQueue(FakeCustomAlbumQueue(), isSameAlbumConsecutive = false),
        )
        assertEquals(
            TransitionSection.RADIO_AND_FOR_YOU,
            TransitionSectionPolicy.classifyQueue(FakeCustomRadioQueue(), isSameAlbumConsecutive = false),
        )
    }

    @Test
    fun `isTransitionAllowed enforces section toggles, gapless album guard, and repeatCurrent`() {
        val defaults = TransitionSectionPolicy.DEFAULT_ENABLED_SECTIONS

        // Album disabled by default.
        assertFalse(
            TransitionSectionPolicy.isTransitionAllowed(
                section = TransitionSection.ALBUMS,
                enabledSections = defaults,
                repeatCurrent = false,
                isSameAlbumConsecutive = true,
                gaplessAlbumGuard = true,
            ),
        )

        // Playlist allowed unless consecutive tracks from same album trigger gapless guard while ALBUMS is off.
        assertTrue(
            TransitionSectionPolicy.isTransitionAllowed(
                section = TransitionSection.PLAYLISTS,
                enabledSections = defaults,
                repeatCurrent = false,
                isSameAlbumConsecutive = false,
                gaplessAlbumGuard = true,
            ),
        )
        assertFalse(
            TransitionSectionPolicy.isTransitionAllowed(
                section = TransitionSection.PLAYLISTS,
                enabledSections = defaults,
                repeatCurrent = false,
                isSameAlbumConsecutive = true,
                gaplessAlbumGuard = true,
            ),
        )

        // Explicitly enabling ALBUMS overrides the gapless guard.
        val allEnabled = TransitionSection.entries.toSet()
        assertTrue(
            TransitionSectionPolicy.isTransitionAllowed(
                section = TransitionSection.PLAYLISTS,
                enabledSections = allEnabled,
                repeatCurrent = false,
                isSameAlbumConsecutive = true,
                gaplessAlbumGuard = true,
            ),
        )

        // Repeat-one is allowed whenever at least one section is enabled, blocked when all are off.
        assertTrue(
            TransitionSectionPolicy.isTransitionAllowed(
                section = TransitionSection.ALBUMS,
                enabledSections = defaults,
                repeatCurrent = true,
                isSameAlbumConsecutive = true,
                gaplessAlbumGuard = true,
            ),
        )
        assertFalse(
            TransitionSectionPolicy.isTransitionAllowed(
                section = TransitionSection.PLAYLISTS,
                enabledSections = emptySet(),
                repeatCurrent = true,
                isSameAlbumConsecutive = false,
                gaplessAlbumGuard = false,
            ),
        )
    }
}
