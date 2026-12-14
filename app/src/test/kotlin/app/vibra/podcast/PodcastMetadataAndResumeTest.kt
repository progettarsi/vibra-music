/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.podcast

import com.google.common.collect.ImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.EpisodeItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.resolvedArtistLine
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.podcast.PodcastEpisodeProgress
import moe.rukamori.archivetune.podcast.PodcastEpisodeUiModel
import moe.rukamori.archivetune.podcast.PodcastProgressPersistence
import moe.rukamori.archivetune.podcast.PodcastProgressPolicy
import moe.rukamori.archivetune.podcast.PodcastProgressStore
import moe.rukamori.archivetune.podcast.PodcastUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PodcastMetadataAndResumeTest {
    private class InMemoryPodcastPersistence : PodcastProgressPersistence {
        var snapshot: Map<String, PodcastEpisodeProgress> = emptyMap()

        override suspend fun load(): Map<String, PodcastEpisodeProgress> = snapshot

        override suspend fun save(entries: Map<String, PodcastEpisodeProgress>) {
            snapshot = HashMap(entries)
        }
    }

    @Test
    fun `episode without artist always resolves to podcast show name and never Unknown artist`() {
        val episodeNoArtist =
            EpisodeItem(
                id = "ep-001",
                browseId = "MPEDep-001",
                title = "Deep Dive into Audio DSP",
                podcast = null,
                description = "A conversation on audio engineering.",
                dateText = "May 12",
                durationText = "48:20",
                duration = 2900,
                thumbnail = "https://example.com/thumb.jpg",
                endpoint = WatchEndpoint(videoId = "ep-001"),
            )

        val meta =
            episodeNoArtist.toMediaMetadata(
                fallbackPodcastTitle = "The Engineering Show",
                fallbackPodcastId = "MPSPP12345",
            )

        assertTrue(meta.isPodcast)
        assertEquals(1, meta.artists.size)
        assertEquals("The Engineering Show", meta.artists.single().name)
        assertEquals("MPSPP12345", meta.artists.single().id)
        assertEquals("The Engineering Show", meta.resolvedArtistLine())
        assertNotEquals("Unknown artist", meta.resolvedArtistLine())
    }

    @Test
    fun `episode with linked podcast show preserves show name and Room Song fallback restores show name`() {
        val episodeWithShow =
            EpisodeItem(
                id = "ep-002",
                browseId = null,
                title = "Episode 42",
                podcast = Artist(name = "Huberman Lab", id = "MPSPP999"),
                description = null,
                dateText = null,
                durationText = "1:15:00",
                duration = 4500,
                thumbnail = "https://example.com/hl.jpg",
                endpoint = WatchEndpoint(videoId = "ep-002"),
            )
        val fromItem = episodeWithShow.toMediaMetadata()
        assertEquals("Huberman Lab", fromItem.artists.single().name)
        assertEquals("Huberman Lab", fromItem.album?.title)

        // Simulate a Room Song entity for a podcast episode whose SongArtistMap was empty
        val roomSong =
            Song(
                song =
                    SongEntity(
                        id = "ep-002",
                        title = "Episode 42",
                        duration = 4500,
                        albumId = "MPSPP999",
                        albumName = "Huberman Lab",
                        isPodcast = true,
                    ),
                artists = emptyList(),
                album = null,
            )
        val fromRoom = roomSong.toMediaMetadata()
        assertEquals("Huberman Lab", fromRoom.artists.single().name)
        assertEquals("Huberman Lab", fromRoom.resolvedArtistLine())
    }

    @Test
    fun `saves resume position at 21_30 persists across reload and resets to 0_00 past 95 percent`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val persistence = InMemoryPodcastPersistence()
        val store = PodcastProgressStore(persistence = persistence, ioScope = TestScope(dispatcher))
        advanceUntilIdle()

        val durationMs = 60L * 60L * 1_000L // 60:00
        val pausedAt2130Ms = (21L * 60L + 30L) * 1_000L // 21:30 = 1_290_000 ms

        val saved =
            store.recordProgress(
                episodeId = "ep-resume",
                positionMs = pausedAt2130Ms,
                durationMs = durationMs,
                nowMs = 1_000L,
            )
        advanceUntilIdle()

        assertEquals(pausedAt2130Ms, saved?.positionMs)
        assertFalse(saved?.completed == true)
        assertEquals("21:30", PodcastProgressPolicy.formatResumeTime(pausedAt2130Ms))

        // Early < 5s glitch read must NOT clobber the 21:30 position
        store.recordProgress(
            episodeId = "ep-resume",
            positionMs = 1_000L,
            durationMs = durationMs,
            nowMs = 2_000L,
        )
        assertEquals(pausedAt2130Ms, store.getResumablePositionMs("ep-resume"))

        // Reload in a brand-new store instance (simulating app restart)
        val reloaded = PodcastProgressStore(persistence = persistence, ioScope = TestScope(dispatcher))
        assertEquals(pausedAt2130Ms, reloaded.getResumablePositionMsSuspend("ep-resume"))

        // Reaching >= 95% marks episode completed and resets resume position to 0:00
        val nearEndMs = (durationMs * 0.96).toLong()
        val finished =
            reloaded.recordProgress(
                episodeId = "ep-resume",
                positionMs = nearEndMs,
                durationMs = durationMs,
                nowMs = 3_000L,
            )
        advanceUntilIdle()

        assertTrue(finished?.completed == true)
        assertEquals(0L, reloaded.getResumablePositionMs("ep-resume"))
    }

    @Test
    fun `podcast ui state selects most recently interrupted episode as Resume target`() {
        fun ep(
            id: String,
            savedMs: Long,
            durationMs: Long,
            completed: Boolean,
            updatedAtMs: Long,
        ) = PodcastEpisodeUiModel(
            id = id,
            title = "Title $id",
            podcastTitle = "Show",
            description = null,
            dateText = null,
            durationText = "60:00",
            thumbnailUrl = "https://example.com/$id.jpg",
            playbackMetadata =
                MediaMetadata(
                    id = id,
                    title = "Title $id",
                    artists = listOf(MediaMetadata.Artist("MPSPP1", "Show")),
                    duration = (durationMs / 1000L).toInt(),
                    isPodcast = true,
                ),
            isInLibrary = false,
            isLibraryPending = false,
            savedPositionMs = savedMs,
            durationMs = durationMs,
            isCompleted = completed,
            progressUpdatedAtMs = updatedAtMs,
        )

        val epCompleted = ep("ep1", 0L, 3_600_000L, completed = true, updatedAtMs = 5_000L)
        val epOlder = ep("ep2", 600_000L, 3_600_000L, completed = false, updatedAtMs = 2_000L)
        val epLatest = ep("ep3", 1_290_000L, 3_600_000L, completed = false, updatedAtMs = 4_000L)

        val uiState =
            PodcastUiState(
                browseId = "MPSPP1",
                title = "Show",
                author = "Host",
                description = null,
                thumbnailUrl = null,
                episodes = ImmutableList.of(epCompleted, epOlder, epLatest),
                isSaved = false,
                isSavePending = false,
                isLoadingMore = false,
                canLoadMore = false,
            )

        assertEquals("ep3", uiState.resumeTarget?.id)
        assertEquals("21:30", uiState.resumeTarget?.formattedResumeTime)
        assertEquals(0L, epCompleted.resumablePositionMs)
    }
}
