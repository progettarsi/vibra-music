/*
 * Vibra (2026) — Batch 4 unit tests for SQL LIKE escaping, Search URL parser, DockState Saver, and shared playlist merge.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.vibra.ui.dock.DockMode
import app.vibra.ui.dock.SearchPhase
import app.vibra.ui.dock.VibraDockState
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchBatch4Test {
    private val saverScope = SaverScope { true }

    // ── S-20b: SQL LIKE wildcard escaping ─────────────────────────────────────────

    @Test
    fun `escapeSqlLikeQuery escapes percent, underscore, and backslash in order`() {
        assertEquals("", escapeSqlLikeQuery(""))
        assertEquals("daft punk", escapeSqlLikeQuery("daft punk"))
        assertEquals("""100\%""", escapeSqlLikeQuery("100%"))
        assertEquals("""track\_01""", escapeSqlLikeQuery("track_01"))
        assertEquals("""a\\b""", escapeSqlLikeQuery("""a\b"""))
        assertEquals("""\\\%\_""", escapeSqlLikeQuery("""\%_"""))
    }

    // ── S-20c: YouTube / YouTube Music URL parser ─────────────────────────────────

    @Test
    fun `parseSearchUrl resolves YouTube and YouTube Music watch, shorts, and youtu be links`() {
        assertEquals(
            SearchUrlTarget.Video(videoId = "dQw4w9WgXcQ", playlistId = null),
            parseSearchUrl("https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=abc123"),
        )
        assertEquals(
            SearchUrlTarget.Video(videoId = "dQw4w9WgXcQ", playlistId = "PL12345"),
            parseSearchUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=VLPL12345&index=2"),
        )
        assertEquals(
            SearchUrlTarget.Video(videoId = "dQw4w9WgXcQ", playlistId = null),
            parseSearchUrl("https://youtu.be/dQw4w9WgXcQ?si=sharetoken"),
        )
        assertEquals(
            SearchUrlTarget.Video(videoId = "dQw4w9WgXcQ", playlistId = "RDAMVM123"),
            parseSearchUrl("youtu.be/dQw4w9WgXcQ?list=RDAMVM123"),
        )
        assertEquals(
            SearchUrlTarget.Video(videoId = "abcDEF12345", playlistId = null),
            parseSearchUrl("https://m.youtube.com/shorts/abcDEF12345?feature=share"),
        )
    }

    @Test
    fun `parseSearchUrl resolves playlist, browse, and channel links`() {
        assertEquals(
            SearchUrlTarget.Playlist(playlistId = "OLAK5uy_k123456"),
            parseSearchUrl("https://music.youtube.com/playlist?list=OLAK5uy_k123456&si=xyz"),
        )
        assertEquals(
            SearchUrlTarget.Playlist(playlistId = "PLabcdef123"),
            parseSearchUrl("https://youtube.com/playlist?list=VLPLabcdef123"),
        )
        assertEquals(
            SearchUrlTarget.Browse(browseId = "MPREb_123456789"),
            parseSearchUrl("https://music.youtube.com/browse/MPREb_123456789"),
        )
        assertEquals(
            SearchUrlTarget.Channel(channelId = "UC_x5XG1OV2P6uZZ5FSM9Ttw"),
            parseSearchUrl("https://music.youtube.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw"),
        )
    }

    @Test
    fun `parseSearchUrl ignores regular text queries, partial http strings, and unsupported hosts`() {
        assertNull(parseSearchUrl(""))
        assertNull(parseSearchUrl("youtube"))
        assertNull(parseSearchUrl("youtube.com"))
        assertNull(parseSearchUrl("http"))
        assertNull(parseSearchUrl("https://"))
        assertNull(parseSearchUrl("best music.youtube.com songs"))
        assertNull(parseSearchUrl("https://music.youtube.com/watch?v=dQw4w9WgXcQ extra words"))
        assertNull(parseSearchUrl("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT"))
        assertNull(parseSearchUrl("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertNull(parseSearchUrl("https://www.youtube.com/results?search_query=bresh"))
    }

    // ── S-17: VibraDockState Saver round-trip ─────────────────────────────────────

    @Test
    fun `VibraDockState Saver round-trips Idle, Typing with selection, and Results states`() {
        val idle = VibraDockState()
        val savedIdle = with(VibraDockState.Saver) { saverScope.save(idle) }
        val restoredIdle = requireNotNull(VibraDockState.Saver.restore(requireNotNull(savedIdle)))
        assertEquals(DockMode.Browse, restoredIdle.mode)
        assertEquals(SearchPhase.Idle, restoredIdle.searchPhase)
        assertEquals("", restoredIdle.query.text)
        assertEquals("", restoredIdle.submittedQuery)

        val typing =
            VibraDockState().apply {
                openSearch()
                onQueryChanged(TextFieldValue("led zeppelin", TextRange(4, 12)))
            }
        val savedTyping = with(VibraDockState.Saver) { saverScope.save(typing) }
        val restoredTyping = requireNotNull(VibraDockState.Saver.restore(requireNotNull(savedTyping)))
        assertEquals(DockMode.Search, restoredTyping.mode)
        assertEquals(SearchPhase.Typing, restoredTyping.searchPhase)
        assertEquals("led zeppelin", restoredTyping.query.text)
        assertEquals(TextRange(4, 12), restoredTyping.query.selection)
        assertEquals("", restoredTyping.submittedQuery)

        val results =
            VibraDockState().apply {
                openSearch()
                submitSearch("  pink   floyd ")
            }
        val savedResults = with(VibraDockState.Saver) { saverScope.save(results) }
        val restoredResults = requireNotNull(VibraDockState.Saver.restore(requireNotNull(savedResults)))
        assertEquals(DockMode.Search, restoredResults.mode)
        assertEquals(SearchPhase.Results, restoredResults.searchPhase)
        assertEquals("pink floyd", restoredResults.query.text)
        assertEquals("pink floyd", restoredResults.submittedQuery)
    }

    @Test
    fun `VibraDockState Saver clamps out-of-bounds selection safely on restore`() {
        val malformed = listOf(DockMode.Search.name, "hi", -5, 999, "", SearchPhase.Typing.name)
        val restored = requireNotNull(VibraDockState.Saver.restore(malformed))
        assertEquals("hi", restored.query.text)
        assertEquals(TextRange(0, 2), restored.query.selection)
    }

    // ── S-21: Shared combined playlists helper ────────────────────────────────────

    @Test
    fun `mergeCombinedPlaylists prioritizes featured playlists and deduplicates by id`() {
        fun pl(id: String) =
            PlaylistItem(
                id = id,
                title = "PL $id",
                author = null,
                songCountText = null,
                thumbnail = "",
                playEndpoint = null,
                shuffleEndpoint = null,
                radioEndpoint = null,
            )

        val merged =
            mergeCombinedPlaylists(
                featured = listOf(pl("feat_1"), pl("shared")),
                community = listOf(pl("shared"), pl("comm_1")),
            )

        assertEquals(listOf("feat_1", "shared", "comm_1"), merged.map { it.id })
    }
}
