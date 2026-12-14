/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.hybrid

import app.vibra.metadata.db.EnrichmentAndHybridDao
import app.vibra.metadata.db.HybridAlbumEntity
import app.vibra.metadata.db.HybridTrackResolutionEntity
import app.vibra.metadata.db.MetadataEnrichmentEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.models.Album
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class HybridTrackPlaybackResolverTest {
    private class FakeSearcher(
        private val songsByQuery: (String) -> List<SongItem> = { emptyList() },
        private val videosByQuery: (String) -> List<SongItem> = { emptyList() },
    ) : HybridYouTubeSearcher {
        val songQueries = AtomicInteger(0)
        val videoQueries = AtomicInteger(0)
        val recordedSongQueries = mutableListOf<String>()
        val recordedVideoQueries = mutableListOf<String>()

        override suspend fun searchSongs(query: String): List<SongItem> {
            songQueries.incrementAndGet()
            synchronized(recordedSongQueries) { recordedSongQueries += query }
            return songsByQuery(query)
        }

        override suspend fun searchVideos(query: String): List<SongItem> {
            videoQueries.incrementAndGet()
            synchronized(recordedVideoQueries) { recordedVideoQueries += query }
            return videosByQuery(query)
        }
    }

    private class FakeVersionStore(initialVersion: Int) : HybridMatcherVersionStore {
        private val version = AtomicInteger(initialVersion)
        val setCalls = AtomicInteger(0)

        override fun getVersion(): Int = version.get()

        override fun setVersion(version: Int) {
            setCalls.incrementAndGet()
            this.version.set(version)
        }
    }

    private class FakeHybridDao : EnrichmentAndHybridDao {
        val resolutions = ConcurrentHashMap<String, HybridTrackResolutionEntity>()
        val clearCalls = AtomicInteger(0)

        override suspend fun getAllValidEnrichments(nowMs: Long): List<MetadataEnrichmentEntity> = emptyList()

        override suspend fun getEnrichment(entityKey: String): MetadataEnrichmentEntity? = null

        override suspend fun getEnrichmentByAlias(entityType: String, lookupAlias: String): MetadataEnrichmentEntity? = null

        override suspend fun upsertEnrichment(entity: MetadataEnrichmentEntity) = Unit

        override suspend fun upsertEnrichments(entities: List<MetadataEnrichmentEntity>) = Unit

        override suspend fun pruneExpiredEnrichments(nowMs: Long) = Unit

        override suspend fun getHybridAlbum(hybridAlbumId: String): HybridAlbumEntity? = null

        override suspend fun getHybridAlbumsForArtist(artistBrowseId: String, nowMs: Long): List<HybridAlbumEntity> = emptyList()

        override suspend fun upsertHybridAlbum(entity: HybridAlbumEntity) = Unit

        override suspend fun upsertHybridAlbums(entities: List<HybridAlbumEntity>) = Unit

        override suspend fun pruneExpiredHybridAlbums(nowMs: Long) = Unit

        override suspend fun getHybridTrackResolution(hybridTrackKey: String): HybridTrackResolutionEntity? =
            resolutions[hybridTrackKey]

        override suspend fun upsertHybridTrackResolution(entity: HybridTrackResolutionEntity) {
            resolutions[entity.hybridTrackKey] = entity
        }

        override suspend fun pruneExpiredHybridTrackResolutions(nowMs: Long) {
            resolutions.entries.removeIf { it.value.expiresAtMs <= nowMs }
        }

        override suspend fun clearAllHybridTrackResolutions() {
            clearCalls.incrementAndGet()
            resolutions.clear()
        }
    }

    private fun songItem(
        id: String,
        title: String,
        artist: String,
        durationSec: Int?,
        albumName: String? = null,
    ): SongItem =
        SongItem(
            id = id,
            title = title,
            artists = if (artist.isBlank()) emptyList() else listOf(Artist(artist, "UC1")),
            album = albumName?.let { Album(name = it, id = "MPREb_1") },
            duration = durationSec,
            thumbnail = "",
        )

    @Test
    fun `Hard Gate 1 rejects short or generic titles belonging to a different artist`() =
        runBlocking {
            val searcher =
                FakeSearcher(
                    songsByQuery = {
                        listOf(
                            songItem("wrong_intro", "Intro", "Random Artist", 120),
                            songItem("wrong_23", "23", "Completely Different", 180),
                            songItem("wrong_solo", "Solo", "Clean Bandit", 200),
                        )
                    },
                    videosByQuery = {
                        listOf(
                            songItem("wrong_vid", "Random Artist - Intro (Official Audio)", "Random Artist", 120),
                        )
                    },
                )
            val resolver = HybridTrackPlaybackResolver(dao = null, searcher = searcher)

            for ((title, dur) in listOf("Intro" to 120, "23" to 180, "Solo" to 200)) {
                val match =
                    resolver.resolve(
                        HybridTrackQuery(
                            hybridTrackKey = HybridIds.trackId(HybridProvider.SPOTIFY, "generic_$title"),
                            title = title,
                            artists = listOf("thasup"),
                            durationSec = dur,
                            albumTitle = "Casa Gospel",
                        ),
                    )
                assertNull("Expected fail-closed rejection for '$title' on wrong artist", match)
            }
        }

    @Test
    fun `Hard Gate 2 and 3 reject another track by the same artist with extra words or duration mismatch`() =
        runBlocking {
            val searcher =
                FakeSearcher(
                    songsByQuery = {
                        listOf(
                            // Same artist, contains short title word inside longer title -> MUST REJECT
                            songItem("same_art_longer", "Casa Mia", "thasup", 190),
                            // Same artist, exact title but wrong duration (> 10s off) -> MUST REJECT
                            songItem("same_art_bad_dur", "Casa", "thasup", 230),
                        )
                    },
                    videosByQuery = {
                        listOf(
                            songItem("same_art_vid_long", "thasup - Casa Mia (Official Audio)", "thasup", 190),
                            songItem("same_art_vid_dur", "thasup - Casa (Official Audio)", "thasup", 225),
                        )
                    },
                )
            val resolver = HybridTrackPlaybackResolver(dao = null, searcher = searcher)

            val match =
                resolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = HybridIds.trackId(HybridProvider.APPLE, "casa_1"),
                        title = "Casa",
                        artists = listOf("thasup"),
                        durationSec = 190,
                    ),
                )
            assertNull("Expected rejection for different track / >10s duration mismatch by same artist", match)
        }

    @Test
    fun `Hard Gate 2 rejects repeated-token mismatch like o()o vs o while accepting exact o()o`() =
        runBlocking {
            val searcher =
                FakeSearcher(
                    songsByQuery = {
                        listOf(
                            songItem("wrong_single_o", "o", "thasup", 150),
                        )
                    },
                )
            val resolver = HybridTrackPlaybackResolver(dao = null, searcher = searcher)

            val rejected =
                resolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = HybridIds.trackId(HybridProvider.SPOTIFY, "oo_miss"),
                        title = "o()o",
                        artists = listOf("thasup"),
                        durationSec = 150,
                    ),
                )
            assertNull("Repeated-token title 'o()o' must NOT match single-token 'o'", rejected)

            val exactSearcher =
                FakeSearcher(
                    songsByQuery = {
                        listOf(songItem("exact_oo", "o()o", "thasup", 151))
                    },
                )
            val exactResolver = HybridTrackPlaybackResolver(dao = null, searcher = exactSearcher)
            val accepted =
                exactResolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = HybridIds.trackId(HybridProvider.SPOTIFY, "oo_hit"),
                        title = "o()o",
                        artists = listOf("thasup"),
                        durationSec = 150,
                    ),
                )
            assertNotNull(accepted)
            assertEquals("exact_oo", accepted?.videoId)
        }

    @Test
    fun `Hard Gate 2 rejects unwanted variants by same artist and preserves legitimate word Alive`() =
        runBlocking {
            val variantSearcher =
                FakeSearcher(
                    songsByQuery = {
                        listOf(
                            songItem("v_remix", "one night (Remix)", "thasup", 190),
                            songItem("v_sped", "one night (Sped Up)", "thasup", 190),
                            songItem("v_live", "one night (Live at San Siro)", "thasup", 190),
                            songItem("v_inst", "one night (Instrumental)", "thasup", 190),
                            songItem("v_acou", "one night (Acoustic)", "thasup", 190),
                            songItem("v_cov", "one night (Cover)", "thasup", 190),
                        )
                    },
                    videosByQuery = {
                        listOf(
                            songItem("v_react", "thasup - one night Reaction", "thasup", 190),
                            songItem("v_slow", "thasup - one night Slowed + Reverb", "thasup", 190),
                        )
                    },
                )
            val resolver = HybridTrackPlaybackResolver(dao = null, searcher = variantSearcher)
            val rejected =
                resolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = HybridIds.trackId(HybridProvider.SPOTIFY, "variants_1"),
                        title = "one night",
                        artists = listOf("thasup"),
                        durationSec = 190,
                    ),
                )
            assertNull("All unrequested variants must be rejected", rejected)

            // Word-boundary check: "Alive" must NOT be blocked by the "live" variant marker!
            val aliveSearcher =
                FakeSearcher(
                    songsByQuery = {
                        listOf(songItem("yt_alive", "Alive", "Daft Punk", 210))
                    },
                )
            val aliveResolver = HybridTrackPlaybackResolver(dao = null, searcher = aliveSearcher)
            val aliveMatch =
                aliveResolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = HybridIds.trackId(HybridProvider.SPOTIFY, "alive_1"),
                        title = "Alive",
                        artists = listOf("Daft Punk"),
                        durationSec = 211,
                    ),
                )
            assertNotNull("'Alive' must not be falsely flagged as 'live'", aliveMatch)
            assertEquals("yt_alive", aliveMatch?.videoId)
        }

    @Test
    fun `accepts real collaborative album track via official video, Topic channel, or co-lead channel within 4s`() =
        runBlocking {
            val searcher =
                FakeSearcher(
                    songsByQuery = {
                        listOf(
                            songItem("vid_sped", "one night (sped up)", "thasup", 160),
                            songItem("vid_remix", "one night (Remix)", "thasup", 195),
                        )
                    },
                    videosByQuery = {
                        listOf(
                            songItem("vid_full_album", "Casa Gospel Full Album", "thasup", 2400),
                            songItem("vid_official", "thasup - one night (Official Audio)", "thasup - Topic", 193),
                        )
                    },
                )
            val resolver = HybridTrackPlaybackResolver(dao = null, searcher = searcher)
            val key = HybridIds.trackId(HybridProvider.APPLE, "casa_gospel_1")

            // Apple Music stores collaborative artist string as "thasup & Mara Sattei"
            val match =
                resolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = key,
                        title = "one night",
                        artists = listOf("thasup & Mara Sattei"),
                        durationSec = 190,
                        albumTitle = "Casa Gospel",
                    ),
                )

            assertNotNull(match)
            assertEquals("vid_official", match?.videoId)
            assertTrue(match?.isVideo == true)
            assertTrue((match?.score ?: 0.0) >= HybridTrackPlaybackResolver.VIDEO_MATCH_THRESHOLD)
            assertEquals("vid_official", resolver.peekResolvedVideoId(key))

            // Second call hits RAM cache -> zero additional network queries
            val songCallsAfterFirst = searcher.songQueries.get()
            val videoCallsAfterFirst = searcher.videoQueries.get()
            val cachedMatch =
                resolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = key,
                        title = "one night",
                        artists = listOf("thasup & Mara Sattei"),
                        durationSec = 190,
                        albumTitle = "Casa Gospel",
                    ),
                )
            assertEquals("vid_official", cachedMatch?.videoId)
            assertEquals(songCallsAfterFirst, searcher.songQueries.get())
            assertEquals(videoCallsAfterFirst, searcher.videoQueries.get())

            // Co-lead channel ("Mara Sattei - Topic") on collaborative album also accepted cleanly
            val coLeadSearcher =
                FakeSearcher(
                    videosByQuery = {
                        listOf(
                            songItem("vid_mara", "post scriptum (Casa Gospel) [Official Audio]", "Mara Sattei - Topic", 182),
                        )
                    },
                )
            val coLeadResolver = HybridTrackPlaybackResolver(dao = null, searcher = coLeadSearcher)
            val coLeadMatch =
                coLeadResolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = HybridIds.trackId(HybridProvider.APPLE, "casa_gospel_2"),
                        title = "post scriptum",
                        artists = listOf("thasup & Mara Sattei"),
                        durationSec = 180,
                        albumTitle = "Casa Gospel",
                    ),
                )
            assertNotNull(coLeadMatch)
            assertEquals("vid_mara", coLeadMatch?.videoId)
        }

    @Test
    fun `Pass 2 with album context resolves rare track when Pass 1 has no valid match`() =
        runBlocking {
            val searcher =
                FakeSearcher(
                    songsByQuery = { q ->
                        if (q.contains("Casa Gospel", ignoreCase = true)) {
                            listOf(
                                songItem(
                                    id = "yt_pass2_hit",
                                    title = "r()t()nda",
                                    artist = "thasup",
                                    durationSec = 176,
                                    albumName = "Casa Gospel",
                                ),
                            )
                        } else {
                            emptyList()
                        }
                    },
                )
            val resolver = HybridTrackPlaybackResolver(dao = null, searcher = searcher)
            val match =
                resolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = HybridIds.trackId(HybridProvider.SPOTIFY, "pass2_1"),
                        title = "r()t()nda",
                        artists = listOf("thasup", "Tiziano Ferro"),
                        durationSec = 175,
                        albumTitle = "Casa Gospel",
                    ),
                )
            assertNotNull(match)
            assertEquals("yt_pass2_hit", match?.videoId)
            assertFalse(match!!.isVideo)
            assertTrue(
                "Expected Pass 2 query to include album title",
                searcher.recordedSongQueries.any { it.contains("Casa Gospel", ignoreCase = true) },
            )
        }

    @Test
    fun `fail-closed returns null when no valid candidate exists and skips 6h negative cache on network error`() =
        runBlocking {
            val emptySearcher = FakeSearcher()
            val dao = FakeHybridDao()
            val resolver = HybridTrackPlaybackResolver(dao = dao, searcher = emptySearcher)
            val missKey = HybridIds.trackId(HybridProvider.SPOTIFY, "truly_missing")
            val miss =
                resolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = missKey,
                        title = "Nonexistent Track",
                        artists = listOf("thasup"),
                        durationSec = 180,
                    ),
                )
            assertNull(miss)
            assertNotNull("Genuine miss should be persisted with 6h TTL", dao.resolutions[missKey])

            // Network error should NOT poison negative cache!
            var shouldFail = true
            val flakySearcher =
                FakeSearcher(
                    songsByQuery = {
                        if (shouldFail) throw IOException("timeout")
                        listOf(songItem("yt_recovered", "Recovered Track", "thasup", 180))
                    },
                    videosByQuery = {
                        if (shouldFail) throw IOException("timeout")
                        emptyList()
                    },
                )
            val flakyDao = FakeHybridDao()
            val flakyResolver = HybridTrackPlaybackResolver(dao = flakyDao, searcher = flakySearcher)
            val flakyKey = HybridIds.trackId(HybridProvider.SPOTIFY, "flaky_track")

            val firstAttempt =
                flakyResolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = flakyKey,
                        title = "Recovered Track",
                        artists = listOf("thasup"),
                        durationSec = 180,
                    ),
                )
            assertNull(firstAttempt)
            assertNull("Transient network failure must NOT poison Room negative cache", flakyDao.resolutions[flakyKey])

            shouldFail = false
            val secondAttempt =
                flakyResolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = flakyKey,
                        title = "Recovered Track",
                        artists = listOf("thasup"),
                        durationSec = 180,
                    ),
                )
            assertNotNull(secondAttempt)
            assertEquals("yt_recovered", secondAttempt?.videoId)
        }

    @Test
    fun `bumping HYBRID_MATCHER_VERSION purges poisoned Room cache exactly once before reading`() =
        runBlocking {
            val dao = FakeHybridDao()
            val key = HybridIds.trackId(HybridProvider.APPLE, "poisoned_1")
            val now = 1_700_000_000_000L
            // Seed a poisoned v1 cache entry that points to a wrong random artist track (valid for 30 days)
            dao.resolutions[key] =
                HybridTrackResolutionEntity(
                    hybridTrackKey = key,
                    resolvedVideoId = "wrong_poisoned_vid",
                    resolvedIsVideo = false,
                    resolvedTitle = "Wrong Track",
                    resolvedDurationSec = 240,
                    matchScore = 0.46,
                    updatedAtMs = now - 1_000L,
                    expiresAtMs = now + 29L * 24L * 60L * 60L * 1_000L,
                )

            val versionStore = FakeVersionStore(initialVersion = 1)
            val searcher =
                FakeSearcher(
                    songsByQuery = {
                        listOf(songItem("clean_correct_vid", "gospel", "thasup", 185))
                    },
                )
            val resolver =
                HybridTrackPlaybackResolver(
                    dao = dao,
                    searcher = searcher,
                    versionStore = versionStore,
                    clock = { now },
                )

            val first =
                resolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = key,
                        title = "gospel",
                        artists = listOf("thasup"),
                        durationSec = 185,
                    ),
                )
            assertEquals("Poisoned cache must be purged and re-resolved", "clean_correct_vid", first?.videoId)
            assertEquals(1, dao.clearCalls.get())
            assertEquals(HybridTrackPlaybackResolver.HYBRID_MATCHER_VERSION, versionStore.getVersion())
            assertEquals(1, versionStore.setCalls.get())

            // Second resolution of another track must NOT purge again
            val key2 = HybridIds.trackId(HybridProvider.APPLE, "poisoned_2")
            resolver.resolve(
                HybridTrackQuery(
                    hybridTrackKey = key2,
                    title = "gospel",
                    artists = listOf("thasup"),
                    durationSec = 185,
                ),
            )
            assertEquals("Cache purge must run strictly once per version bump", 1, dao.clearCalls.get())
        }

    @Test
    fun `prefetchNext resolves strictly the single next hybrid track and ignores regular YTM tracks`() =
        runBlocking {
            val searcher =
                FakeSearcher(
                    songsByQuery = { q ->
                        if (q.contains("track2", ignoreCase = true)) {
                            listOf(songItem("yt_track_2", "track2", "thasup", 180))
                        } else {
                            emptyList()
                        }
                    },
                )
            val resolver = HybridTrackPlaybackResolver(dao = null, searcher = searcher)

            // Regular YTM track -> 0 calls
            resolver.prefetchNext(
                MediaMetadata(
                    id = "dQw4w9WgXcQ",
                    title = "Regular Track",
                    artists = listOf(MediaMetadata.Artist("UC1", "Artist")),
                    duration = 180,
                ),
            )
            delay(50)
            assertEquals(0, searcher.songQueries.get())

            // Next track is hybrid -> resolves strictly that one track
            val nextHybridId = HybridIds.trackId(HybridProvider.APPLE, "9992")
            resolver.prefetchNext(
                MediaMetadata(
                    id = nextHybridId,
                    title = "track2",
                    artists = listOf(MediaMetadata.Artist("UC1", "thasup")),
                    duration = 180,
                ),
            )
            delay(150)
            assertEquals("yt_track_2", resolver.peekResolvedVideoId(nextHybridId))
            assertEquals(1, searcher.songQueries.get())
            assertFalse(HybridIds.isHybridTrackId("yt_track_2"))
        }

    @Test
    fun `rejects non-hybrid IDs without issuing any search`() =
        runBlocking {
            val searcher = FakeSearcher()
            val resolver = HybridTrackPlaybackResolver(dao = null, searcher = searcher)
            val result =
                resolver.resolve(
                    HybridTrackQuery(
                        hybridTrackKey = "regular_yt_id",
                        title = "Song",
                        artists = listOf("Artist"),
                        durationSec = 200,
                    ),
                )
            assertNull(result)
            assertEquals(0, searcher.songQueries.get())
            assertEquals(0, searcher.videoQueries.get())
        }
}
