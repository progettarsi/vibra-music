/*
 * Vibra (2026) — unit tests for Classic Home (`HomeStyle.CLASSIC`) layout & hygiene logic.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.home

import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.VibraLikedSongsCoverUri
import app.vibra.ui.theme.VibraIcons
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicHomeLogicTest {
    private val labels =
        ClassicKindLabels(
            song = "Song",
            album = "Album",
            playlist = "Playlist",
            artist = "Artist",
            podcast = "Podcast",
        )

    private fun quickCandidate(
        id: String,
        title: String = "Item $id",
        canonicalKey: String? = "key_$id",
        isArtist: Boolean = false,
    ): ClassicQuickPickCandidate<String> =
        ClassicQuickPickCandidate(
            id = id,
            canonicalKey = canonicalKey,
            title = title,
            thumbnailUrl = "https://img.test/$id.jpg",
            isArtist = isArtist,
            payload = id,
        )

    @Test
    fun quickPicksHandlesEmptyPartialAndCapsAtSixItems() {
        // 0 items -> empty
        assertTrue(ClassicHomeLogic.composeQuickPicks(emptyList<ClassicQuickPickCandidate<String>>()).isEmpty())

        // 1 item -> collapses cleanly (below minItems = 2, no single-pill row or fake placeholder)
        assertTrue(ClassicHomeLogic.composeQuickPicks(listOf(quickCandidate("1"))).isEmpty())

        // 2 items -> 1 row of 2
        val two = ClassicHomeLogic.composeQuickPicks(listOf(quickCandidate("1"), quickCandidate("2")))
        assertEquals(listOf("1", "2"), two.map { it.id })
        assertEquals(1, ClassicHomeLogic.chunkQuickPicks(two).size)

        // 4 items -> 2 rows of 2
        val four = ClassicHomeLogic.composeQuickPicks((1..4).map { quickCandidate("$it") })
        assertEquals(4, four.size)
        assertEquals(listOf(2, 2), ClassicHomeLogic.chunkQuickPicks(four).map { it.size })

        // 9 items -> strictly capped at 6 (3 rows of 2), skipping artists, blanks, and duplicates
        val noisy =
            listOf(
                quickCandidate("art1", isArtist = true),
                quickCandidate("blank", title = "   "),
                quickCandidate("1", canonicalKey = "song:a"),
                quickCandidate("1_dup", canonicalKey = "song:a"),
                quickCandidate("2", canonicalKey = "song:b"),
                quickCandidate("3", canonicalKey = "album:c"),
                quickCandidate("4", canonicalKey = "playlist:d"),
                quickCandidate("5", canonicalKey = "song:e"),
                quickCandidate("6", canonicalKey = "album:f"),
                quickCandidate("7", canonicalKey = "song:g"),
                quickCandidate("8", canonicalKey = "song:h"),
            )
        val composed = ClassicHomeLogic.composeQuickPicks(noisy)
        assertEquals(6, composed.size)
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), composed.map { it.id })
        assertEquals(listOf(2, 2, 2), ClassicHomeLogic.chunkQuickPicks(composed).map { it.size })
    }

    @Test
    fun prioritizeDistinctFromQuickPicksPreventsCopyPasteRecentlyPlayed() {
        val quickKeys = setOf("a", "b", "c", "d")
        val richRecent = listOf("a", "b", "e", "f", "g", "h")
        // >= 3 distinct items remain -> omits overlapping items completely
        assertEquals(
            listOf("e", "f", "g", "h"),
            ClassicHomeLogic.prioritizeDistinctFromQuickPicks(richRecent, quickKeys, keyOf = { it }),
        )

        // Fewer than 3 distinct items -> surfaces distinct items first instead of dropping the carousel
        val shortRecent = listOf("a", "b", "x", "c")
        assertEquals(
            listOf("x", "a", "b", "c"),
            ClassicHomeLogic.prioritizeDistinctFromQuickPicks(shortRecent, quickKeys, keyOf = { it }),
        )
    }

    @Test
    fun carouselCardMetaAlwaysLabelsCircularArtistsAndMapsMicroIcons() {
        // Circular artist with null subtitle MUST still get non-empty name + localized "Artist" label
        val artist =
            ClassicHomeLogic.resolveCarouselCardMeta(
                title = "The Weeknd",
                subtitle = null,
                kind = MediaCardKind.Artist,
                circular = true,
                playable = false,
                artworkUrl = "https://img.test/artist.jpg",
                labels = labels,
            )
        assertTrue(artist.isCircularArtist)
        assertFalse(artist.isDirectPlayback)
        assertEquals("The Weeknd", artist.displayTitle)
        assertEquals("Artist", artist.displaySubtitle)
        assertEquals(MediaCardKind.Artist.badgeIconRes, artist.microIconRes)

        // Direct-playback Song -> MusicNote micro-icon
        val song =
            ClassicHomeLogic.resolveCarouselCardMeta(
                title = "Blinding Lights",
                subtitle = "The Weeknd",
                kind = MediaCardKind.Song,
                circular = false,
                playable = true,
                artworkUrl = "https://img.test/song.jpg",
                labels = labels,
            )
        assertFalse(song.isCircularArtist)
        assertTrue(song.isDirectPlayback)
        assertEquals("Blinding Lights", song.displayTitle)
        assertEquals("The Weeknd", song.displaySubtitle)
        assertEquals(VibraIcons.MusicNote, song.microIconRes)

        // Album -> Album micro-icon, detail navigation
        val album =
            ClassicHomeLogic.resolveCarouselCardMeta(
                title = "After Hours",
                subtitle = "The Weeknd · 2020",
                kind = MediaCardKind.Album,
                circular = false,
                playable = false,
                artworkUrl = "https://img.test/album.jpg",
                labels = labels,
            )
        assertFalse(album.isDirectPlayback)
        assertEquals(VibraIcons.Album, album.microIconRes)
        assertEquals("The Weeknd · 2020", album.displaySubtitle)

        // Playlist with blank subtitle -> Playlist icon + fallback "Playlist"
        val playlist =
            ClassicHomeLogic.resolveCarouselCardMeta(
                title = "Daily Mix 1",
                subtitle = "   ",
                kind = MediaCardKind.Playlist,
                circular = false,
                playable = false,
                artworkUrl = "https://img.test/mix.jpg",
                labels = labels,
            )
        assertFalse(playlist.isDirectPlayback)
        assertEquals(VibraIcons.Playlist, playlist.microIconRes)
        assertEquals("Playlist", playlist.displaySubtitle)

        // Liked Songs cover -> HeartFilled icon
        val liked =
            ClassicHomeLogic.resolveCarouselCardMeta(
                title = "Liked",
                subtitle = "120 songs",
                kind = MediaCardKind.Playlist,
                circular = false,
                playable = false,
                artworkUrl = VibraLikedSongsCoverUri,
                labels = labels,
            )
        assertEquals(VibraIcons.HeartFilled, liked.microIconRes)

        // Podcast -> Mic icon
        val podcast =
            ClassicHomeLogic.resolveCarouselCardMeta(
                title = "Deep Dive",
                subtitle = null,
                kind = MediaCardKind.Podcast,
                circular = false,
                playable = false,
                artworkUrl = "https://img.test/pod.jpg",
                labels = labels,
            )
        assertEquals(VibraIcons.Mic, podcast.microIconRes)
        assertEquals("Podcast", podcast.displaySubtitle)
    }

    @Test
    fun sectionNormalizationAndDeduplicationCollapsesMadeForDuplicates() {
        assertEquals("Made for you", ClassicHomeLogic.normalizeSectionTitle("Made For You"))
        assertEquals("Made for Augusto", ClassicHomeLogic.normalizeSectionTitle("Made   For   Augusto"))
        assertEquals("Creato per Augusto", ClassicHomeLogic.normalizeSectionTitle("Creato Per Augusto"))
        assertEquals("Recently played", ClassicHomeLogic.normalizeSectionTitle("Recently Played"))

        val rawSections =
            listOf(
                ClassicSectionModel(
                    key = "recent_1",
                    title = "Recently played",
                    items = listOf("r1", "r2"),
                ),
                ClassicSectionModel(
                    key = "made_1",
                    title = "Made for you",
                    items = listOf("m1", "m2"),
                ),
                ClassicSectionModel(
                    key = "made_2",
                    title = "Made For Augusto",
                    items = listOf("m2", "m3", "m4"),
                    browseId = "FEmusic_made_for",
                ),
                ClassicSectionModel(
                    key = "recent_dup",
                    title = "Recently Played",
                    items = listOf("r2", "r3"),
                ),
                ClassicSectionModel(
                    key = "new_rel",
                    title = "New releases",
                    items = listOf("n1", "n2"),
                ),
            )

        val deduped = ClassicHomeLogic.deduplicateSections(rawSections, itemKeyOf = { it })
        assertEquals(3, deduped.size)
        assertEquals(listOf("Recently played", "Made for you", "New releases"), deduped.map { it.title })
        assertEquals(listOf("r1", "r2", "r3"), deduped[0].items)
        assertEquals(listOf("m1", "m2", "m3", "m4"), deduped[1].items)
        assertEquals("FEmusic_made_for", deduped[1].browseId)
        assertEquals(listOf("n1", "n2"), deduped[2].items)
    }

    @Test
    fun carouselTitleSlotsAndRowHeightPreventVerticalJumpOnLongTitles() {
        assertTrue(ClassicHomeLogic.isCircularArtistCard(MediaCardKind.Artist, circular = true, playable = false))
        assertTrue(ClassicHomeLogic.isCircularArtistCard(MediaCardKind.Artist, circular = false, playable = false))
        assertFalse(ClassicHomeLogic.isCircularArtistCard(MediaCardKind.Artist, circular = false, playable = true))
        assertFalse(ClassicHomeLogic.isCircularArtistCard(MediaCardKind.Song, circular = false, playable = true))

        assertEquals(1, ClassicHomeLogic.carouselTitleSlotLines(allCircularArtists = true))
        assertEquals(2, ClassicHomeLogic.carouselTitleSlotLines(allCircularArtists = false))

        // At 1.0x font scale: cover 140 + gap 8 + 2*17 + gap 2 + max(14.5, 11.5) + slack 3 = 201.5 dp
        val twoLineHeight =
            ClassicHomeLogic.computeCarouselRowHeightDp(
                coverSizeDp = 140f,
                coverToTitleGapDp = 8f,
                titleLineHeightDp = 17f,
                titleSlotLines = 2,
                titleToSubtitleGapDp = 2f,
                subtitleLineHeightDp = 14.5f,
                microIconSizeDp = 11.5f,
                verticalSlackDp = 3f,
            )
        assertEquals(201.5f, twoLineHeight, 0.001f)

        // Artist-only carousel saves one full title line (17 dp) without dead whitespace
        val artistOnlyHeight =
            ClassicHomeLogic.computeCarouselRowHeightDp(
                coverSizeDp = 140f,
                coverToTitleGapDp = 8f,
                titleLineHeightDp = 17f,
                titleSlotLines = 1,
                titleToSubtitleGapDp = 2f,
                subtitleLineHeightDp = 14.5f,
                microIconSizeDp = 11.5f,
                verticalSlackDp = 3f,
            )
        assertEquals(184.5f, artistOnlyHeight, 0.001f)

        // Scaled font (1.5x) expands text budget proportionally while preserving cover + gaps
        val scaledHeight =
            ClassicHomeLogic.computeCarouselRowHeightDp(
                coverSizeDp = 140f,
                coverToTitleGapDp = 8f,
                titleLineHeightDp = 17f * 1.5f,
                titleSlotLines = 2,
                titleToSubtitleGapDp = 2f,
                subtitleLineHeightDp = 14.5f * 1.5f,
                microIconSizeDp = 11.5f,
                verticalSlackDp = 3f,
            )
        assertEquals(140f + 8f + 51f + 2f + 21.75f + 3f, scaledHeight, 0.001f)

        // Small font scale where subtitle text < micro-icon clamps subtitle row height to icon size
        val smallFontHeight =
            ClassicHomeLogic.computeCarouselRowHeightDp(
                coverSizeDp = 140f,
                coverToTitleGapDp = 8f,
                titleLineHeightDp = 11f,
                titleSlotLines = 0, // clamped to 1
                titleToSubtitleGapDp = 2f,
                subtitleLineHeightDp = 9f,
                microIconSizeDp = 11.5f,
                verticalSlackDp = 3f,
            )
        assertEquals(140f + 8f + 11f + 2f + 11.5f + 3f, smallFontHeight, 0.001f)
    }

    @Test
    fun staticGuardVerifiesClassicHomeUsesHardwareShapesCleanCoversAndBottomPadding() {
        val root =
            listOf(File("src/main/kotlin"), File("app/src/main/kotlin"))
                .firstOrNull { it.isDirectory }
                ?: error("Could not locate src/main/kotlin")

        val classicCode =
            File(root, "app/vibra/ui/home/VibraClassicHome.kt")
                .readLines()
                .filterNot {
                    val t = it.trimStart()
                    t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
                }.joinToString("\n")
        assertFalse(
            "VibraClassicHome must not overlay text via VibraAlbumCover",
            classicCode.contains("VibraAlbumCover("),
        )
        assertFalse(
            "VibraClassicHome must not use SmoothCornerShape or ContinuousRoundedCornerShape on scrolling pills/cards",
            classicCode.contains("SmoothCornerShape") || classicCode.contains("ContinuousRoundedCornerShape"),
        )
        assertTrue(
            "VibraClassicHome must use hardware-analytic VibraShapes.HomeSmallCard and bottomPadding + 32.dp",
            classicCode.contains("VibraShapes.HomeSmallCard") && classicCode.contains("bottom = bottomPadding + 32.dp"),
        )
        assertTrue(
            "VibraClassicHome carousels must lock LazyRow height via computeCarouselRowHeightDp to prevent section jumps on long titles",
            classicCode.contains("computeCarouselRowHeightDp(") && classicCode.contains(".height(carouselRowHeight)"),
        )
    }
}
