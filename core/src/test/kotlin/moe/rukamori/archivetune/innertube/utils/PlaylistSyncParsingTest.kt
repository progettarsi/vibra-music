/*
 * Vibra (2026) — unit tests for YouTube Music playlist parsing, header deserialization, and continuation completion.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.innertube.utils

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.innertube.models.MusicEditablePlaylistDetailHeaderRenderer
import moe.rukamori.archivetune.innertube.models.MusicResponsiveHeaderRenderer
import moe.rukamori.archivetune.innertube.models.MusicResponsiveListItemRenderer
import moe.rukamori.archivetune.innertube.models.NavigationEndpoint
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.Run
import moe.rukamori.archivetune.innertube.models.Runs
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.Thumbnail
import moe.rukamori.archivetune.innertube.models.ThumbnailRenderer
import moe.rukamori.archivetune.innertube.models.Thumbnails
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.pages.PlaylistContinuationPage
import moe.rukamori.archivetune.innertube.pages.PlaylistPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistSyncParsingTest {
    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }

    @Test
    fun `fromMusicResponsiveListItemRenderer accepts playlist track without setVideoId or index`() {
        val renderer =
            sampleTrackRenderer(
                videoId = "abc12345678",
                playlistId = "PLuser123",
                setVideoId = null,
                index = null,
            )

        val song = PlaylistPage.fromMusicResponsiveListItemRenderer(renderer, playlistId = "PLuser123")

        assertNotNull(song)
        assertEquals("abc12345678", song?.id)
    }

    @Test
    fun `fromMusicResponsiveListItemRenderer rejects recommended track from a different playlist`() {
        val renderer =
            sampleTrackRenderer(
                videoId = "rec12345678",
                playlistId = "RDAMVMrec12345678",
                setVideoId = null,
                index = null,
            )

        val song = PlaylistPage.fromMusicResponsiveListItemRenderer(renderer, playlistId = "PLuser123")

        assertNull(song)
    }

    @Test
    fun `completePlaylistPage keeps fetched songs when section fallback continuation fails`() =
        runBlocking {
            val initialSong = sampleSong("track1")
            val page =
                PlaylistPage(
                    playlist = PlaylistItem(id = "PLuser123", title = "My Mix", author = null, songCountText = "1 song", thumbnail = null, playEndpoint = null, shuffleEndpoint = null, radioEndpoint = null),
                    songs = listOf(initialSong),
                    songsContinuation = null,
                    continuation = "section-suggestions-token",
                )

            val completed =
                completePlaylistPage(page) {
                    throw IllegalStateException("Suggestions continuation failed")
                }

            assertEquals(listOf("track1"), completed.songs.map { it.id })
        }

    @Test
    fun `completePlaylistPage stops cleanly when section fallback continuation returns zero songs`() =
        runBlocking {
            val initialSong = sampleSong("track1")
            val page =
                PlaylistPage(
                    playlist = PlaylistItem(id = "PLuser123", title = "My Mix", author = null, songCountText = "1 song", thumbnail = null, playEndpoint = null, shuffleEndpoint = null, radioEndpoint = null),
                    songs = listOf(initialSong),
                    songsContinuation = null,
                    continuation = "section-suggestions-token",
                )
            var calls = 0

            val completed =
                completePlaylistPage(page) {
                    calls += 1
                    PlaylistContinuationPage(songs = emptyList(), continuation = "next-suggestions-token")
                }

            assertEquals(1, calls)
            assertEquals(listOf("track1"), completed.songs.map { it.id })
        }

    @Test
    fun `completePlaylistPage fails instead of truncating after section fallback confirms real pagination`() =
        runBlocking {
            val page =
                PlaylistPage(
                    playlist = PlaylistItem(id = "PLuser123", title = "Long Mix", author = null, songCountText = "3 songs", thumbnail = null, playEndpoint = null, shuffleEndpoint = null, radioEndpoint = null),
                    songs = listOf(sampleSong("track1")),
                    songsContinuation = null,
                    continuation = "section-page-2",
                )

            val failure =
                runCatching {
                    completePlaylistPage(page) { token ->
                        when (token) {
                            "section-page-2" -> PlaylistContinuationPage(songs = listOf(sampleSong("track2")), continuation = "section-page-3")
                            "section-page-3" -> throw IllegalStateException("Transient network error on page 3")
                            else -> error("Unexpected token $token")
                        }
                    }
                }.exceptionOrNull()

            assertNotNull("Once page 2 yields tracks, page 3 errors must propagate rather than silently truncating", failure)
            assertEquals("Transient network error on page 3", failure?.message)
        }

    @Test
    fun `completePlaylistPage paginates songsContinuation normally`() =
        runBlocking {
            val page =
                PlaylistPage(
                    playlist = PlaylistItem(id = "PLuser123", title = "Long Mix", author = null, songCountText = "2 songs", thumbnail = null, playEndpoint = null, shuffleEndpoint = null, radioEndpoint = null),
                    songs = listOf(sampleSong("track1")),
                    songsContinuation = "songs-page-2",
                    continuation = null,
                )

            val completed =
                completePlaylistPage(page) { token ->
                    assertEquals("songs-page-2", token)
                    PlaylistContinuationPage(songs = listOf(sampleSong("track2")), continuation = null)
                }

            assertEquals(listOf("track1", "track2"), completed.songs.map { it.id })
        }

    @Test
    fun `editable and responsive playlist headers deserialize when optional fields are omitted`() {
        val editablePayload =
            """
            {
              "header": {
                "musicDetailHeaderRenderer": {
                  "title": { "runs": [{ "text": "Personal Playlist" }] }
                }
              }
            }
            """.trimIndent()
        val editable = json.decodeFromString<MusicEditablePlaylistDetailHeaderRenderer>(editablePayload)
        assertEquals("Personal Playlist", editable.header?.musicDetailHeaderRenderer?.title?.runs?.firstOrNull()?.text)
        assertNull(editable.editHeader)

        val responsivePayload =
            """
            {
              "title": { "runs": [{ "text": "Minimal Playlist" }] }
            }
            """.trimIndent()
        val responsive = json.decodeFromString<MusicResponsiveHeaderRenderer>(responsivePayload)
        assertEquals("Minimal Playlist", responsive.title.runs?.firstOrNull()?.text)
        assertNull(responsive.subtitle)

        val detailWithSubtitlePayload =
            """
            {
              "header": {
                "musicDetailHeaderRenderer": {
                  "title": { "runs": [{ "text": "Legacy Owned Playlist" }] },
                  "subtitle": {
                    "runs": [
                      { "text": "Playlist" },
                      { "text": " • " },
                      { "text": "Unlinked Creator" },
                      { "text": " • " },
                      { "text": "2026" }
                    ]
                  }
                }
              }
            }
            """.trimIndent()
        val detailParsed = json.decodeFromString<MusicEditablePlaylistDetailHeaderRenderer>(detailWithSubtitlePayload)
        val detailHeader = detailParsed.header?.musicDetailHeaderRenderer
        assertNotNull(detailHeader)
        assertEquals("Legacy Owned Playlist", detailHeader?.title?.runs?.firstOrNull()?.text)
        assertEquals(5, detailHeader?.subtitle?.runs?.size)
        assertNull(detailHeader?.menu)
    }

    private fun sampleTrackRenderer(
        videoId: String,
        playlistId: String?,
        setVideoId: String?,
        index: Int?,
    ): MusicResponsiveListItemRenderer =
        MusicResponsiveListItemRenderer(
            badges = null,
            fixedColumns = null,
            flexColumns =
                listOf(
                    MusicResponsiveListItemRenderer.FlexColumn(
                        MusicResponsiveListItemRenderer.FlexColumn.MusicResponsiveListItemFlexColumnRenderer(
                            text = Runs(runs = listOf(Run(text = "Track Title", navigationEndpoint = null))),
                        ),
                    ),
                ),
            thumbnail =
                ThumbnailRenderer(
                    musicThumbnailRenderer =
                        ThumbnailRenderer.MusicThumbnailRenderer(
                            thumbnail = Thumbnails(thumbnails = listOf(Thumbnail(url = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg", width = 480, height = 360))),
                            thumbnailCrop = null,
                            thumbnailScale = null,
                        ),
                ),
            menu = null,
            playlistItemData =
                MusicResponsiveListItemRenderer.PlaylistItemData(
                    playlistSetVideoId = setVideoId,
                    videoId = videoId,
                ),
            overlay =
                MusicResponsiveListItemRenderer.Overlay(
                    musicItemThumbnailOverlayRenderer =
                        MusicResponsiveListItemRenderer.Overlay.MusicItemThumbnailOverlayRenderer(
                            content =
                                MusicResponsiveListItemRenderer.Overlay.MusicItemThumbnailOverlayRenderer.Content(
                                    musicPlayButtonRenderer =
                                        MusicResponsiveListItemRenderer.Overlay.MusicItemThumbnailOverlayRenderer.Content.MusicPlayButtonRenderer(
                                            playNavigationEndpoint =
                                                NavigationEndpoint(
                                                    watchEndpoint =
                                                        WatchEndpoint(
                                                            videoId = videoId,
                                                            playlistId = playlistId,
                                                            playlistSetVideoId = setVideoId,
                                                            index = index,
                                                        ),
                                                ),
                                        ),
                                ),
                        ),
                ),
            navigationEndpoint = null,
        )

    private fun sampleSong(id: String): SongItem =
        SongItem(
            id = id,
            title = "Song $id",
            artists = emptyList(),
            thumbnail = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
        )
}
