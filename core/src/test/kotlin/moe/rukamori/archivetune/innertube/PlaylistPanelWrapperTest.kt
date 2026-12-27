/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.innertube

import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.innertube.models.PlaylistPanelRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class PlaylistPanelWrapperTest {
    private val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

    @Test
    fun primaryVideoRendererUnwrapsPlaylistPanelVideoWrapperRenderer() {
        val raw =
            """
            {
              "playlistPanelVideoWrapperRenderer": {
                "primaryRenderer": {
                  "playlistPanelVideoRenderer": {
                    "title": { "runs": [{ "text": "Track Video" }] },
                    "videoId": "vid123",
                    "selected": true,
                    "navigationEndpoint": {
                      "watchEndpoint": {
                        "videoId": "vid123"
                      }
                    },
                    "thumbnail": {
                      "thumbnails": [{ "url": "https://example.com/v.jpg", "width": 120, "height": 120 }]
                    }
                  }
                },
                "counterpart": [
                  {
                    "counterpartRenderer": {
                      "playlistPanelVideoRenderer": {
                        "title": { "runs": [{ "text": "Track Audio" }] },
                        "videoId": "atv456",
                        "selected": false,
                        "navigationEndpoint": {
                          "watchEndpoint": {
                            "videoId": "atv456",
                            "watchEndpointMusicSupportedConfigs": {
                              "watchEndpointMusicConfig": {
                                "musicVideoType": "MUSIC_VIDEO_TYPE_ATV"
                              }
                            }
                          }
                        },
                        "thumbnail": {
                          "thumbnails": [{ "url": "https://example.com/a.jpg", "width": 120, "height": 120 }]
                        }
                      }
                    }
                  }
                ]
              }
            }
            """.trimIndent()

        val content = json.decodeFromString<PlaylistPanelRenderer.Content>(raw)
        val primary = content.primaryVideoRenderer
        assertNotNull(primary)
        assertEquals("vid123", primary?.videoId)
        assertEquals(true, primary?.selected)

        val counterpart =
            content.playlistPanelVideoWrapperRenderer
                ?.counterpart
                ?.firstOrNull()
                ?.counterpartRenderer
                ?.playlistPanelVideoRenderer
        assertNotNull(counterpart)
        assertEquals("atv456", counterpart?.videoId)
    }
}
