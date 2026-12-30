/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import java.time.LocalDateTime
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraQuickPicksWidgetTest {
    // ── Adaptive Multi-Size Layout Resolution ────────────────────────────────

    @Test
    fun `2x2 bounds resolve to compact 2x2 speed dial without header or artist`() {
        val square = QuickPicksWidgetSpec.resolve(widthDp = 164, heightDp = 164)
        assertEquals(QuickPicksLayoutTier.COMPACT_2X2, square.tier)
        assertEquals(2, square.columns)
        assertEquals(2, square.rows)
        assertEquals(4, square.slotCount)
        assertFalse(square.showHeader)
        assertFalse(square.showArtist)
        assertEquals(24, square.outerRadiusDp)
        assertEquals(10, square.paddingDp)

        val smartLauncher2x2 = QuickPicksWidgetSpec.resolve(widthDp = 199, heightDp = 148)
        assertEquals(QuickPicksLayoutTier.COMPACT_2X2, smartLauncher2x2.tier)
    }

    @Test
    fun `tall narrow 2x3 bounds resolve to 2x3 six-tile grid with header`() {
        val compactTall = QuickPicksWidgetSpec.resolve(widthDp = 164, heightDp = 230)
        assertEquals(QuickPicksLayoutTier.GRID_2X3, compactTall.tier)
        assertEquals(6, compactTall.slotCount)
        assertTrue(compactTall.showHeader)
        assertFalse(compactTall.showArtist)

        val tallSpacious = QuickPicksWidgetSpec.resolve(widthDp = 180, heightDp = 290)
        assertEquals(QuickPicksLayoutTier.GRID_2X3, tallSpacious.tier)
        assertTrue(tallSpacious.showArtist)
    }

    @Test
    fun `3x2 and compact 4x2 bounds resolve to 3x1 row with header`() {
        val compact5x6 = QuickPicksWidgetSpec.resolve(widthDp = 270, heightDp = 130)
        assertEquals(QuickPicksLayoutTier.ROW_3X1, compact5x6.tier)
        assertEquals(3, compact5x6.slotCount)
        assertTrue(compact5x6.showHeader)
        assertFalse(compact5x6.showArtist)

        val standard3x2 = QuickPicksWidgetSpec.resolve(widthDp = 280, heightDp = 156)
        assertEquals(QuickPicksLayoutTier.ROW_3X1, standard3x2.tier)
        assertTrue(standard3x2.showArtist)
    }

    @Test
    fun `standard 4x2 and missing bounds resolve to 4x1 row with header and readable artist`() {
        val standard4x2 = QuickPicksWidgetSpec.resolve(widthDp = 340, heightDp = 164)
        assertEquals(QuickPicksLayoutTier.ROW_4X1, standard4x2.tier)
        assertEquals(4, standard4x2.slotCount)
        assertTrue(standard4x2.showHeader)
        assertTrue(standard4x2.showArtist)
        assertEquals(28, standard4x2.outerRadiusDp)

        val shortWide = QuickPicksWidgetSpec.resolve(widthDp = 330, heightDp = 132)
        assertEquals(QuickPicksLayoutTier.ROW_4X1, shortWide.tier)
        assertFalse(shortWide.showArtist)

        val fallback = QuickPicksWidgetSpec.resolve(widthDp = 0, heightDp = 0)
        assertEquals(QuickPicksLayoutTier.ROW_4X1, fallback.tier)
        assertEquals(340, fallback.widthDp)
        assertEquals(164, fallback.heightDp)
    }

    @Test
    fun `medium 4x3 bounds adapt between 3x2 and 4x2 grids based on width`() {
        val narrow4x3 = QuickPicksWidgetSpec.resolve(widthDp = 295, heightDp = 235)
        assertEquals(QuickPicksLayoutTier.GRID_3X2, narrow4x3.tier)
        assertEquals(6, narrow4x3.slotCount)
        assertTrue(narrow4x3.showHeader)
        assertTrue(narrow4x3.showArtist)

        val wide4x3 = QuickPicksWidgetSpec.resolve(widthDp = 340, heightDp = 240)
        assertEquals(QuickPicksLayoutTier.GRID_4X2, wide4x3.tier)
        assertEquals(8, wide4x3.slotCount)
        assertTrue(wide4x3.showHeader)
        assertTrue(wide4x3.showArtist)
    }

    @Test
    fun `4x4 and large bounds resolve to 3x3 nine-tile speed dial`() {
        val large4x4 = QuickPicksWidgetSpec.resolve(widthDp = 340, heightDp = 340)
        assertEquals(QuickPicksLayoutTier.GRID_3X3, large4x4.tier)
        assertEquals(9, large4x4.slotCount)
        assertTrue(large4x4.showHeader)
        assertTrue(large4x4.showArtist)
        assertEquals(28, large4x4.outerRadiusDp)
    }

    @Test
    fun `tile bitmap sizing stays strictly within Binder IPC byte budget across all tiers and variants`() {
        for (tier in QuickPicksLayoutTier.entries) {
            for (variants in listOf(1, 2)) {
                val sidePx = QuickPicksWidgetSpec.computeTileBitmapSizePx(tier.slotCount, variants)
                assertTrue("Tile side too small for $tier/$variants: $sidePx", sidePx >= 72)
                assertTrue("Tile side too large for $tier/$variants: $sidePx", sidePx <= 148)
                val totalBytes = sidePx * sidePx * 4 * tier.slotCount * variants
                assertTrue(
                    "ARGB_8888 payload exceeded safe IPC limit for $tier ($variants variants): $totalBytes bytes",
                    totalBytes <= 420_000,
                )
            }
        }
    }

    @Test
    fun `every layout tier maps active and hidden slots cleanly without overlap`() {
        for (tier in QuickPicksLayoutTier.entries) {
            val (active, gone) = VibraQuickPicksWidgetRenderer.slotMappingForTier(tier)
            assertEquals("Active count mismatch for $tier", tier.slotCount, active.size)
            assertTrue("Overlap between active and gone slots for $tier", active.intersect(gone.toSet()).isEmpty())
            assertTrue("Active slot out of bounds for $tier", active.all { it in 0..8 })
            assertTrue("Gone slot out of bounds for $tier", gone.all { it in 0..8 })
        }
    }

    // ── Quick Picks Selection, Deduplication & Diversity ─────────────────────

    @Test
    fun `pool filters podcasts, blocked artists, blanks, and deduplicates by id and normalized title-artist`() {
        val candidates =
            listOf(
                QuickPickCandidate(songId = "", title = "Empty Id", artist = "A"),
                QuickPickCandidate(songId = "s0", title = "   ", artist = "A"),
                QuickPickCandidate(songId = "pod1", title = "Daily News", artist = "Host", isPodcast = true),
                QuickPickCandidate(songId = "blk1", title = "Blocked Track", artist = "Bad", hasBlockedArtist = true),
                QuickPickCandidate(
                    songId = "s1",
                    title = "Midnight City",
                    artist = "M83",
                    artworkUrl = "https://cdn.example/1.jpg",
                ),
                // Exact duplicate songId
                QuickPickCandidate(
                    songId = "s1",
                    title = "Midnight City",
                    artist = "M83",
                    artworkUrl = "https://cdn.example/1_dup.jpg",
                ),
                // Different songId (e.g. YouTube video vs album track) with same normalized title & artist
                QuickPickCandidate(
                    songId = "s1_vid",
                    title = "Midnight City (Official Video)",
                    artist = "M83",
                    artworkUrl = "https://cdn.example/1_vid.jpg",
                ),
                QuickPickCandidate(
                    songId = "s2",
                    title = "Nightcall",
                    artist = "Kavinsky",
                    artworkUrl = "https://cdn.example/2.jpg",
                ),
            )

        val pool = VibraQuickPicksSelector.buildQuickPickPool(candidates)
        assertEquals(listOf("s1", "s2"), pool.map { it.songId })
    }

    @Test
    fun `pool caps repeated artists and spreads adjacent tracks from the same artist`() {
        val candidates =
            listOf(
                QuickPickCandidate(songId = "a1", title = "Song A1", artist = "Artist A", primaryArtistKey = "art_a"),
                QuickPickCandidate(songId = "a2", title = "Song A2", artist = "Artist A", primaryArtistKey = "art_a"),
                QuickPickCandidate(songId = "a3", title = "Song A3", artist = "Artist A", primaryArtistKey = "art_a"),
                QuickPickCandidate(songId = "b1", title = "Song B1", artist = "Artist B", primaryArtistKey = "art_b"),
                QuickPickCandidate(songId = "c1", title = "Song C1", artist = "Artist C", primaryArtistKey = "art_c"),
                QuickPickCandidate(songId = "d1", title = "Song D1", artist = "Artist D", primaryArtistKey = "art_d"),
            )

        val pool = VibraQuickPicksSelector.buildQuickPickPool(candidates, maxCount = 5, maxPerArtist = 2)
        assertEquals(5, pool.size)
        // Artist A should appear at most twice when enough other artists exist
        assertEquals(2, pool.count { it.artist == "Artist A" })
        // No two consecutive items should belong to Artist A
        for (i in 0 until pool.lastIndex) {
            assertFalse(
                "Found adjacent tracks by same artist at index $i: ${pool.map { it.songId }}",
                pool[i].artist == pool[i + 1].artist,
            )
        }
    }

    @Test
    fun `small library tops up from overflow instead of leaving widget slots empty`() {
        val candidates =
            listOf(
                QuickPickCandidate(songId = "a1", title = "One", artist = "Solo Artist"),
                QuickPickCandidate(songId = "a2", title = "Two", artist = "Solo Artist"),
                QuickPickCandidate(songId = "a3", title = "Three", artist = "Solo Artist"),
                QuickPickCandidate(songId = "a4", title = "Four", artist = "Solo Artist"),
            )

        val pool = VibraQuickPicksSelector.buildQuickPickPool(candidates, maxCount = 4, maxPerArtist = 2)
        assertEquals(4, pool.size)
        assertEquals(setOf("a1", "a2", "a3", "a4"), pool.map { it.songId }.toSet())
    }

    @Test
    fun `visible page rotation cycles cleanly across fresh slices without duplicates`() {
        val pool =
            (1..12).map { i ->
                QuickPickWidgetItem(songId = "song_$i", title = "Track $i", artist = "Artist $i")
            }

        val page0 = VibraQuickPicksSelector.selectVisiblePage(pool, slotCount = 4, rotationOffset = 0)
        val page1 = VibraQuickPicksSelector.selectVisiblePage(pool, slotCount = 4, rotationOffset = 1)
        val page2 = VibraQuickPicksSelector.selectVisiblePage(pool, slotCount = 4, rotationOffset = 2)
        val page3 = VibraQuickPicksSelector.selectVisiblePage(pool, slotCount = 4, rotationOffset = 3)

        assertEquals(listOf("song_1", "song_2", "song_3", "song_4"), page0.map { it.songId })
        assertEquals(listOf("song_5", "song_6", "song_7", "song_8"), page1.map { it.songId })
        assertEquals(listOf("song_9", "song_10", "song_11", "song_12"), page2.map { it.songId })
        assertEquals(page0.map { it.songId }, page3.map { it.songId })
        assertNotEquals(page0.map { it.songId }, page1.map { it.songId })

        // Handles pool smaller than requested slots gracefully
        val small = pool.take(3)
        val smallPage0 = VibraQuickPicksSelector.selectVisiblePage(small, slotCount = 6, rotationOffset = 0)
        val smallPage1 = VibraQuickPicksSelector.selectVisiblePage(small, slotCount = 6, rotationOffset = 1)
        assertEquals(3, smallPage0.size)
        assertEquals(listOf("song_2", "song_3", "song_1"), smallPage1.map { it.songId })
    }

    // ── Caching & Snapshot Serialization ─────────────────────────────────────

    @Test
    fun `pool preserves cached art path only when primary artwork url is unchanged`() {
        val previousCache =
            mapOf(
                "s1" to ("https://cdn.example/s1.jpg" to "/cache/art_v2_s1.jpg"),
                "s2" to ("https://cdn.example/s2_old.jpg" to "/cache/art_v2_s2_old.jpg"),
            )
        val candidates =
            listOf(
                QuickPickCandidate(songId = "s1", title = "Same Art", artist = "A", artworkUrl = "https://cdn.example/s1.jpg"),
                QuickPickCandidate(songId = "s2", title = "Upgraded Art", artist = "B", artworkUrl = "https://cdn.example/s2_hd.jpg"),
            )

        val pool =
            VibraQuickPicksSelector.buildQuickPickPool(
                candidates = candidates,
                previousCacheBySongId = previousCache,
            )

        assertEquals("/cache/art_v2_s1.jpg", pool.first { it.songId == "s1" }.artCachePath)
        assertNull(pool.first { it.songId == "s2" }.artCachePath)
    }

    @Test
    fun `tile art cache reuse helper requires matching key and valid decoded bitmap`() {
        assertTrue(VibraQuickPicksSelector.shouldReuseCachedTileArt("s1|urlA", "s1|urlA", hasValidCachedBitmap = true))
        assertFalse(VibraQuickPicksSelector.shouldReuseCachedTileArt("s1|urlA", "s1|urlA", hasValidCachedBitmap = false))
        assertFalse(VibraQuickPicksSelector.shouldReuseCachedTileArt("s1|urlA", "s1|urlB", hasValidCachedBitmap = true))
        assertFalse(VibraQuickPicksSelector.shouldReuseCachedTileArt(null, "s1|urlA", hasValidCachedBitmap = true))
    }

    @Test
    fun `snapshot serialization round-trips cleanly and falls back to Empty on corrupt payload`() {
        val original =
            QuickPicksWidgetSnapshot(
                items =
                    listOf(
                        QuickPickWidgetItem(
                            songId = "trk_1",
                            title = "Starboy",
                            artist = "The Weeknd",
                            artworkUrl = "https://cdn.example/starboy.jpg",
                            albumId = "alb_1",
                            albumTitle = "Starboy",
                            durationSec = 230,
                            isExplicit = true,
                            artCachePath = "/cache/art_v2_starboy.jpg",
                        ),
                    ),
                activeMediaId = "trk_1",
                rotationOffset = 2,
                updatedAtMs = 1_700_000_000_000L,
                accentColor = 0xFFE11D48.toInt(),
            )

        val encoded = VibraQuickPicksStore.encodeSnapshot(original)
        assertTrue(!encoded.isNullOrBlank())
        val decoded = VibraQuickPicksStore.decodeSnapshot(encoded)
        assertEquals(original, decoded)

        assertEquals(QuickPicksWidgetSnapshot.Empty, VibraQuickPicksStore.decodeSnapshot("{invalid_json"))
        assertEquals(QuickPicksWidgetSnapshot.Empty, VibraQuickPicksStore.decodeSnapshot(null))
    }

    // ── Multi-Variant IPC Budget & Multi-Size Visible Union ──────────────────

    @Test
    fun `4x4 and 5x4 multi-variant card surface and tile bitmaps respect maxSidePx and stay under 900KB IPC budget`() {
        val variantPairs =
            listOf(
                // 4x4 portrait + landscape
                listOf(340 to 340, 420 to 340),
                // 5x4 portrait + wide landscape
                listOf(420 to 420, 560 to 340),
            )

        for (variants in variantPairs) {
            val specs = variants.map { (w, h) -> QuickPicksWidgetSpec.resolve(w, h) }
            val maxSlots = specs.maxOf { it.slotCount }
            val tileMaxPx = QuickPicksWidgetSpec.computeTileBitmapSizePx(maxSlots, sizeVariantCount = variants.size)
            val cardMaxPx = QuickPicksWidgetSpec.computeCardSurfaceMaxPx(sizeVariantCount = variants.size)

            var totalPayloadBytes = 0L
            for (spec in specs) {
                val cardMetrics =
                    VibraWidgetRenderer.computeCardSurfaceBitmapMetrics(
                        widthDp = spec.widthDp,
                        heightDp = spec.heightDp,
                        maxSidePx = cardMaxPx,
                    )
                assertTrue(
                    "Card surface exceeded maxSidePx=$cardMaxPx for ${spec.widthDp}x${spec.heightDp}dp: " +
                        "${cardMetrics.widthPx}x${cardMetrics.heightPx}",
                    maxOf(cardMetrics.widthPx, cardMetrics.heightPx) <= cardMaxPx.toInt(),
                )
                assertTrue("Card strokePx too thin: ${cardMetrics.strokePx}", cardMetrics.strokePx >= 0.75f)
                assertTrue("Card strokePx too thick on downscale: ${cardMetrics.strokePx}", cardMetrics.strokePx <= 1f)

                val tileMetrics =
                    VibraQuickPicksWidgetRenderer.computeQuickPickTileBitmapMetrics(
                        tileWidthDp = spec.tileWidthDp,
                        tileHeightDp = spec.tileHeightDp,
                        maxSidePx = tileMaxPx,
                    )
                assertTrue(
                    "Tile bitmap exceeded maxSidePx=$tileMaxPx for ${spec.tileWidthDp}x${spec.tileHeightDp}dp: " +
                        "${tileMetrics.widthPx}x${tileMetrics.heightPx}",
                    maxOf(tileMetrics.widthPx, tileMetrics.heightPx) <= tileMaxPx,
                )
                assertTrue("Tile strokePx too thin: ${tileMetrics.strokePx}", tileMetrics.strokePx >= 0.75f)

                val cardBytes = cardMetrics.widthPx.toLong() * cardMetrics.heightPx.toLong() * 4L
                val tilesBytes = tileMetrics.widthPx.toLong() * tileMetrics.heightPx.toLong() * 4L * spec.slotCount
                totalPayloadBytes += cardBytes + tilesBytes
            }

            assertTrue(
                "Total ARGB_8888 payload for $variants exceeded 900KB safety ceiling: $totalPayloadBytes bytes",
                totalPayloadBytes < 900_000L,
            )
        }
    }

    @Test
    fun `multi-size visible item union covers both slotCount 4 and slotCount 9 across positive rotation offsets`() {
        val pool =
            (1..18).map { i ->
                QuickPickWidgetItem(songId = "song_$i", title = "Track $i", artist = "Artist $i")
            }

        for (rotationOffset in listOf(1, 2, 3)) {
            val page4 = VibraQuickPicksSelector.selectVisiblePage(pool, slotCount = 4, rotationOffset = rotationOffset)
            val page9 = VibraQuickPicksSelector.selectVisiblePage(pool, slotCount = 9, rotationOffset = rotationOffset)

            val union =
                VibraQuickPicksWidgetUpdater.collectVisibleItemsForSlotCounts(
                    pool = pool,
                    slotCounts = listOf(4, 9),
                    rotationOffset = rotationOffset,
                )

            val unionIds = union.map { it.songId }
            val expectedIds = (page4 + page9).map { it.songId }.toSet()

            assertEquals(
                "Union must have no duplicate songIds at rotationOffset=$rotationOffset",
                unionIds.toSet().size,
                unionIds.size,
            )
            assertEquals(
                "Union must cover every visible item for both 4-slot and 9-slot widgets at rotationOffset=$rotationOffset",
                expectedIds,
                unionIds.toSet(),
            )
        }
    }

    // ── Blocked Artists Filtering (Issue #32) ────────────────────────────────

    @Test
    fun `pool filters stale cached candidates by blockedArtistIds across primary and featured artists`() {
        val candidates =
            listOf(
                // Simulates cached externalHomeCandidates / previousSnapshot item captured BEFORE artist was blocked
                QuickPickCandidate(
                    songId = "s_primary_blocked",
                    title = "Primary Blocked",
                    artist = "Blocked Artist",
                    artistIds = setOf("UC_blocked"),
                    primaryArtistKey = "UC_blocked",
                    hasBlockedArtist = false,
                ),
                QuickPickCandidate(
                    songId = "s_featured_blocked",
                    title = "Featured Blocked",
                    artist = "Good Artist, Blocked Artist",
                    artistIds = setOf("UC_good", "UC_blocked"),
                    primaryArtistKey = "UC_good",
                    hasBlockedArtist = false,
                ),
                QuickPickCandidate(
                    songId = "s_allowed",
                    title = "Clean Track",
                    artist = "Good Artist",
                    artistIds = setOf("UC_good"),
                    primaryArtistKey = "UC_good",
                    hasBlockedArtist = false,
                ),
            )

        val pool =
            VibraQuickPicksSelector.buildQuickPickPool(
                candidates = candidates,
                blockedArtistIds = setOf("UC_blocked"),
            )

        assertEquals(listOf("s_allowed"), pool.map { it.songId })
        assertEquals(listOf("UC_good"), pool.first().artistIds)
    }

    @Test
    fun `pool filters legacy candidates without artistIds by normalized blockedArtistNames without false positives`() {
        val candidates =
            listOf(
                QuickPickCandidate(songId = "s_exact", title = "Track 1", artist = "Beyoncé"),
                QuickPickCandidate(songId = "s_collab", title = "Track 2", artist = "Daft Punk, Bad Bunny"),
                QuickPickCandidate(songId = "s_feat", title = "Track 3", artist = "Daft Punk feat. Bad Bunny"),
                QuickPickCandidate(songId = "s_duo", title = "Sound of Silence", artist = "Simon & Garfunkel"),
                QuickPickCandidate(songId = "s_ok", title = "Around the World", artist = "Daft Punk"),
            )

        val pool =
            VibraQuickPicksSelector.buildQuickPickPool(
                candidates = candidates,
                blockedArtistNames = setOf("Beyonce", "Bad Bunny", "Simon"),
            )

        assertEquals(listOf("s_duo", "s_ok"), pool.map { it.songId })
    }

    @Test
    fun `blocking every artist in candidates yields empty pool so widget clears stale tiles`() {
        val candidates =
            listOf(
                QuickPickCandidate(
                    songId = "s1",
                    title = "Track 1",
                    artist = "Blocked Artist",
                    artistIds = setOf("UC_blocked"),
                ),
            )

        val pool =
            VibraQuickPicksSelector.buildQuickPickPool(
                candidates = candidates,
                blockedArtistIds = setOf("UC_blocked"),
            )

        assertTrue(pool.isEmpty())
    }

    @Test
    fun `snapshot round-trips artistIds and remains backwards-compatible with legacy JSON missing artistIds`() {
        val withIds =
            QuickPicksWidgetSnapshot(
                items =
                    listOf(
                        QuickPickWidgetItem(
                            songId = "trk_1",
                            title = "Starboy",
                            artist = "The Weeknd, Daft Punk",
                            artistIds = listOf("UC_weeknd", "UC_daft"),
                        ),
                    ),
            )
        val decodedWithIds = VibraQuickPicksStore.decodeSnapshot(VibraQuickPicksStore.encodeSnapshot(withIds))
        assertEquals(listOf("UC_weeknd", "UC_daft"), decodedWithIds.items.first().artistIds)

        val legacyJson =
            """{"items":[{"songId":"legacy_1","title":"Legacy Track","artist":"Blocked Artist"}]}"""
        val decodedLegacy = VibraQuickPicksStore.decodeSnapshot(legacyJson)
        assertEquals(1, decodedLegacy.items.size)
        assertTrue(decodedLegacy.items.first().artistIds.isEmpty())
        assertTrue(
            VibraQuickPicksSelector.isWidgetItemBlocked(
                item = decodedLegacy.items.first(),
                blockedArtistIds = emptySet(),
                blockedArtistNames = setOf("Blocked Artist"),
            ),
        )
        assertTrue(
            VibraQuickPicksSelector.isWidgetItemBlocked(
                item = decodedWithIds.items.first(),
                blockedArtistIds = setOf("UC_daft"),
            ),
        )
        assertFalse(
            VibraQuickPicksSelector.isWidgetItemBlocked(
                item = decodedWithIds.items.first(),
                blockedArtistIds = setOf("UC_other"),
                blockedArtistNames = setOf("Someone Else"),
            ),
        )
    }

    @Test
    fun `repository candidate mappers populate artistIds and blocked flags for SongItem and local Song`() {
        val songItem =
            SongItem(
                id = "yt_1",
                title = "Collab",
                artists = listOf(Artist("Allowed", "UC_ok"), Artist("Blocked", "UC_blk")),
                thumbnail = "https://img.test/yt_1.jpg",
            )
        val fromRemote =
            VibraQuickPicksRepository.candidatesFromSongItems(
                items = listOf(songItem),
                blockedArtistIds = setOf("UC_blk"),
            )
        assertEquals(setOf("UC_ok", "UC_blk"), fromRemote.single().artistIds)
        assertTrue(fromRemote.single().hasBlockedArtist)

        val localSong =
            Song(
                song = SongEntity(id = "loc_1", title = "Local Collab", duration = 200),
                artists =
                    listOf(
                        ArtistEntity(id = "UC_ok", name = "Allowed"),
                        ArtistEntity(id = "UC_blk", name = "Blocked", blockedAt = LocalDateTime.of(2026, 1, 1, 0, 0)),
                    ),
            )
        val fromLocal = VibraQuickPicksRepository.candidatesFromSongs(listOf(localSong))
        assertEquals(setOf("UC_ok", "UC_blk"), fromLocal.single().artistIds)
        assertTrue(fromLocal.single().hasBlockedArtist)
    }
}
