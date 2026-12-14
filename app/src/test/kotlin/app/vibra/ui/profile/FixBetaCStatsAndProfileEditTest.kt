/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.profile

import androidx.lifecycle.SavedStateHandle
import app.vibra.domain.library.LibraryFacade
import app.vibra.metadata.EnrichedMetadata
import app.vibra.metadata.EnrichmentEntityType
import app.vibra.metadata.EnrichmentSource
import app.vibra.metadata.MetadataEnrichmentProvider
import app.vibra.metadata.MetadataEnrichmentRegistry
import app.vibra.metadata.MetadataNormalization
import app.vibra.ui.library.VibraStatsViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.AlbumWithSongs
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.db.entities.SongEntity
import moe.rukamori.archivetune.db.entities.SongWithStats
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FixBetaCStatsAndProfileEditTest {
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        testScope.cancel()
    }

    @Test
    fun rapidPeriodSwitchAndOutOfOrderPortraitResolutionNeverSwapsArtistImages() =
        runBlocking {
            val maceId = "artist_mace"
            val thasupId = "artist_thasup"
            val maceFallbackUrl = "https://ytm.example/mace_thumb.jpg"
            val thasupFallbackUrl = "https://ytm.example/thasup_thumb.jpg"
            val maceHdUrl = "https://apple.example/mace_hd_portrait.jpg"
            val thasupHdUrl = "https://apple.example/thasup_hd_portrait.jpg"

            val mace =
                Artist(
                    artist = ArtistEntity(id = maceId, name = "MACE", thumbnailUrl = maceFallbackUrl),
                    songCount = 12,
                    timeListened = 120 * 60_000,
                )
            val thasup =
                Artist(
                    artist = ArtistEntity(id = thasupId, name = "thasup", thumbnailUrl = thasupFallbackUrl),
                    songCount = 28,
                    timeListened = 480 * 60_000,
                )
            val maceSong = Song(song = SongEntity(id = "s_mace", title = "OBE", thumbnailUrl = maceFallbackUrl), artists = listOf(mace.artist))
            val thasupSong = Song(song = SongEntity(id = "s_thasup", title = "c@ra++ere s?ec!ale", thumbnailUrl = thasupFallbackUrl), artists = listOf(thasup.artist))

            val library =
                PeriodAwareFakeLibraryFacade(
                    weekArtists = listOf(mace),
                    monthArtists = listOf(thasup),
                    yearArtists = listOf(thasup),
                    allTimeArtists = listOf(thasup),
                    weekSongs = listOf(maceSong),
                    monthSongs = listOf(thasupSong),
                    yearSongs = listOf(thasupSong),
                    allTimeSongs = listOf(thasupSong),
                )

            val maceDeferred = CompletableDeferred<String?>()
            val thasupDeferred = CompletableDeferred<String?>()

            val vm =
                VibraStatsViewModel(
                    library = library,
                    savedState = SavedStateHandle(),
                    scope = testScope,
                    metadataEnrichmentRegistry = null,
                    artistPortraitResolver = { artist, _, _ ->
                        when (artist.id) {
                            maceId -> maceDeferred.await()
                            thasupId -> thasupDeferred.await()
                            else -> null
                        }
                    },
                )

            val collectJob = testScope.launch { vm.uiState.collect {} }

            // 1. Starts on Week (MACE) with MACE's fallback thumbnail while HD resolves.
            assertEquals(StatsPeriod.Week, vm.uiState.value.period)
            assertEquals(maceId, vm.uiState.value.topArtist?.artistId)
            assertEquals("MACE", vm.uiState.value.topArtist?.name)
            assertEquals(maceFallbackUrl, vm.uiState.value.topArtist?.imageUrl)

            // 2. Switch to Month (thasup) BEFORE MACE's async HD portrait arrives.
            vm.select(StatsPeriod.Month)
            assertEquals(StatsPeriod.Month, vm.uiState.value.period)
            assertEquals(thasupId, vm.uiState.value.topArtist?.artistId)
            assertEquals("thasup", vm.uiState.value.topArtist?.name)
            assertEquals(thasupFallbackUrl, vm.uiState.value.topArtist?.imageUrl)
            assertNotEquals(maceFallbackUrl, vm.uiState.value.topArtist?.imageUrl)

            // 3. Out-of-order completion: MACE's HD portrait resolves while user is on Month (thasup).
            //    Month MUST NOT display MACE's HD portrait!
            maceDeferred.complete(maceHdUrl)
            assertEquals(StatsPeriod.Month, vm.uiState.value.period)
            assertEquals(thasupId, vm.uiState.value.topArtist?.artistId)
            assertEquals(thasupFallbackUrl, vm.uiState.value.topArtist?.imageUrl)
            assertNotEquals(maceHdUrl, vm.uiState.value.topArtist?.imageUrl)

            // 4. Switch back to Week (MACE): MACE's HD portrait is already scoped to maceId and shown immediately.
            vm.select(StatsPeriod.Week)
            assertEquals(StatsPeriod.Week, vm.uiState.value.period)
            assertEquals(maceId, vm.uiState.value.topArtist?.artistId)
            assertEquals(maceHdUrl, vm.uiState.value.topArtist?.imageUrl)

            // 5. Out-of-order completion: thasup's HD portrait resolves while user is on Week (MACE).
            //    Week MUST stay on MACE's HD portrait!
            thasupDeferred.complete(thasupHdUrl)
            assertEquals(StatsPeriod.Week, vm.uiState.value.period)
            assertEquals(maceId, vm.uiState.value.topArtist?.artistId)
            assertEquals(maceHdUrl, vm.uiState.value.topArtist?.imageUrl)
            assertNotEquals(thasupHdUrl, vm.uiState.value.topArtist?.imageUrl)

            // 6. Switch again to Month (thasup): immediately shows thasup's HD portrait, never MACE's.
            vm.select(StatsPeriod.Month)
            assertEquals(StatsPeriod.Month, vm.uiState.value.period)
            assertEquals(thasupId, vm.uiState.value.topArtist?.artistId)
            assertEquals(thasupHdUrl, vm.uiState.value.topArtist?.imageUrl)

            collectJob.cancel()
        }

    @Test
    fun registryEnrichmentUpdateForOtherArtistNeverBleedsIntoActivePeriod() =
        runBlocking {
            val maceId = "artist_mace_reg"
            val thasupId = "artist_thasup_reg"
            val maceThumb = "https://ytm.example/mace.jpg"
            val thasupThumb = "https://ytm.example/thasup.jpg"
            val maceRegistryHd = "https://apple.example/mace_reg_hd.jpg"

            val registry =
                MetadataEnrichmentRegistry(
                    dao = null,
                    provider = NoOpEnrichmentProvider,
                    ioDispatcher = Dispatchers.Unconfined,
                    batchFlushWindowMs = 0L,
                    preloadOnInit = false,
                )

            val mace = Artist(ArtistEntity(id = maceId, name = "MACE", thumbnailUrl = maceThumb), 5, 60 * 60_000)
            val thasup = Artist(ArtistEntity(id = thasupId, name = "thasup", thumbnailUrl = thasupThumb), 9, 180 * 60_000)

            val library =
                PeriodAwareFakeLibraryFacade(
                    weekArtists = listOf(mace),
                    monthArtists = listOf(thasup),
                    yearArtists = listOf(thasup),
                    allTimeArtists = listOf(thasup),
                )

            val vm =
                VibraStatsViewModel(
                    library = library,
                    savedState = SavedStateHandle(),
                    scope = testScope,
                    metadataEnrichmentRegistry = registry,
                    artistPortraitResolver = { _, _, _ -> null },
                )

            val collectJob = testScope.launch { vm.uiState.collect {} }

            vm.select(StatsPeriod.Month)
            assertEquals(thasupId, vm.uiState.value.topArtist?.artistId)
            assertEquals(thasupThumb, vm.uiState.value.topArtist?.imageUrl)

            // Registry receives an Apple HD portrait for MACE while Month (thasup) is active.
            registry.record(
                EnrichedMetadata(
                    entityKey = MetadataNormalization.artistEntityKey(maceId),
                    entityType = EnrichmentEntityType.ARTIST,
                    lookupAlias = MetadataNormalization.artistLookupAlias("MACE"),
                    source = EnrichmentSource.APPLE_MUSIC,
                    imageUrl = maceRegistryHd,
                ),
                immediateFlush = true,
            )

            // Active Month snapshot must remain bound to thasup.
            assertEquals(thasupId, vm.uiState.value.topArtist?.artistId)
            assertEquals(thasupThumb, vm.uiState.value.topArtist?.imageUrl)

            // Switching to Week immediately picks up MACE's enriched registry portrait.
            vm.select(StatsPeriod.Week)
            assertEquals(maceId, vm.uiState.value.topArtist?.artistId)
            assertEquals(maceRegistryHd, vm.uiState.value.topArtist?.imageUrl)

            collectJob.cancel()
        }

    @Test
    fun yearToAllTimeWithIdenticalTotalsUpdatesPeriodLabelAndContentKeys() =
        runBlocking {
            val sharedArtist =
                Artist(
                    artist = ArtistEntity(id = "artist_same", name = "thasup", thumbnailUrl = "https://example/thasup.jpg"),
                    songCount = 40,
                    timeListened = 600 * 60_000,
                )
            val sharedSong =
                Song(
                    song = SongEntity(id = "song_same", title = "blun7 a swishland", thumbnailUrl = "https://example/s.jpg"),
                    artists = listOf(sharedArtist.artist),
                )
            val sharedEvents =
                listOf(
                    ListeningEventPoint(songId = "song_same", timestampUtcMillis = 1_700_000_000_000L, playTimeMs = 600 * 60_000L),
                )

            val library =
                PeriodAwareFakeLibraryFacade(
                    weekArtists = listOf(sharedArtist),
                    monthArtists = listOf(sharedArtist),
                    yearArtists = listOf(sharedArtist),
                    allTimeArtists = listOf(sharedArtist),
                    weekSongs = listOf(sharedSong),
                    monthSongs = listOf(sharedSong),
                    yearSongs = listOf(sharedSong),
                    allTimeSongs = listOf(sharedSong),
                    yearEvents = sharedEvents,
                    allTimeEvents = sharedEvents,
                )

            val vm =
                VibraStatsViewModel(
                    library = library,
                    savedState = SavedStateHandle(),
                    scope = testScope,
                    metadataEnrichmentRegistry = null,
                    artistPortraitResolver = { _, _, _ -> null },
                )

            val collectJob = testScope.launch { vm.uiState.collect {} }

            vm.select(StatsPeriod.Year)
            val yearState = vm.uiState.value
            assertEquals(StatsPeriod.Year, yearState.period)
            assertEquals(600, yearState.totalMinutes)
            assertNotNull(yearState.topArtist)

            // Switch to AllTime with 100% identical artist, songs, and total minutes.
            vm.select(StatsPeriod.AllTime)
            val allTimeState = vm.uiState.value
            assertEquals(StatsPeriod.AllTime, allTimeState.period)
            assertEquals(yearState.totalMinutes, allTimeState.totalMinutes)
            assertEquals(yearState.topArtist, allTimeState.topArtist)

            // String resource ID and every crossfade contentKey MUST differ between Year and AllTime.
            assertNotEquals(yearState.period.label, allTimeState.period.label)
            assertNotEquals(
                StatsPeriodContentPolicy.heroContentKey(yearState.period, yearState.isLoading),
                StatsPeriodContentPolicy.heroContentKey(allTimeState.period, allTimeState.isLoading),
            )
            assertNotEquals(
                StatsPeriodContentPolicy.listeningTileContentKey(yearState.period, yearState.isLoading),
                StatsPeriodContentPolicy.listeningTileContentKey(allTimeState.period, allTimeState.isLoading),
            )
            assertNotEquals(
                StatsPeriodContentPolicy.rhythmContentKey(yearState.period, yearState.isLoading),
                StatsPeriodContentPolicy.rhythmContentKey(allTimeState.period, allTimeState.isLoading),
            )

            collectJob.cancel()
        }

    @Test
    fun editProfileClosingCompletesContentFadeOutBeforeContainerBeginsCollapsing() {
        val steps = 1_000
        var prevHeight = 1f
        var prevEditAlpha = 1f

        // Sweep closing trajectory: 1f -> 0f
        for (i in steps downTo 0) {
            val p = i.toFloat() / steps.toFloat()
            val heightFraction = ProfileEditTransitionMath.containerHeightFraction(p)
            val editAlpha = ProfileEditTransitionMath.editContentAlpha(p)
            val viewHeaderAlpha = ProfileEditTransitionMath.viewHeaderAlpha(p)
            val dimAlpha = ProfileEditTransitionMath.backgroundDimAlpha(p)

            // Non-overlapping phase invariant (zero premature bottom clipping):
            // Whenever Edit content is still visible (alpha > 0), container MUST remain at 100% height.
            if (editAlpha > 0f) {
                assertEquals(
                    "Container began collapsing prematurely at editProgress=$p while editAlpha=$editAlpha",
                    1f,
                    heightFraction,
                    1e-6f,
                )
                assertEquals(
                    "Background cards began brightening before Edit finished fading out at editProgress=$p",
                    0.28f,
                    dimAlpha,
                    1e-6f,
                )
            }

            // Whenever container is collapsing (heightFraction < 1), Edit content MUST already be at alpha == 0.
            if (heightFraction < 1f) {
                assertEquals(
                    "Edit content remained visible during container collapse at editProgress=$p",
                    0f,
                    editAlpha,
                    1e-6f,
                )
            }

            // View-mode header and Edit content must never visually overlap.
            if (editAlpha > 0f) {
                assertEquals(0f, viewHeaderAlpha, 1e-6f)
            }

            // Monotonic decrease along 1f -> 0f
            assertTrue("heightFraction must be monotonic on close at p=$p", heightFraction <= prevHeight + 1e-6f)
            assertTrue("editAlpha must be monotonic on close at p=$p", editAlpha <= prevEditAlpha + 1e-6f)
            prevHeight = heightFraction
            prevEditAlpha = editAlpha
        }

        // Exact boundary checks
        assertEquals(1f, ProfileEditTransitionMath.containerHeightFraction(1f), 1e-6f)
        assertEquals(1f, ProfileEditTransitionMath.editContentAlpha(1f), 1e-6f)
        assertEquals(0f, ProfileEditTransitionMath.viewHeaderAlpha(1f), 1e-6f)

        assertEquals(1f, ProfileEditTransitionMath.containerHeightFraction(ProfileEditTransitionMath.EditContentFadeStart), 1e-6f)
        assertEquals(0f, ProfileEditTransitionMath.editContentAlpha(ProfileEditTransitionMath.EditContentFadeStart), 1e-6f)

        assertEquals(0f, ProfileEditTransitionMath.containerHeightFraction(0f), 1e-6f)
        assertEquals(0f, ProfileEditTransitionMath.editContentAlpha(0f), 1e-6f)
        assertEquals(1f, ProfileEditTransitionMath.viewHeaderAlpha(0f), 1e-6f)
        assertEquals(1f, ProfileEditTransitionMath.backgroundDimAlpha(0f), 1e-6f)

        // Mount lifecycle guards
        assertTrue(ProfileEditTransitionMath.shouldKeepEditMounted(editing = true, editProgress = 0f))
        assertTrue(ProfileEditTransitionMath.shouldKeepEditMounted(editing = false, editProgress = 0.25f))
        assertFalse(ProfileEditTransitionMath.shouldKeepEditMounted(editing = false, editProgress = 0f))

        assertTrue(ProfileEditTransitionMath.shouldKeepViewHeaderMounted(editing = false, editProgress = 0.8f))
        assertTrue(ProfileEditTransitionMath.shouldKeepViewHeaderMounted(editing = true, editProgress = 0.5f))
        assertFalse(ProfileEditTransitionMath.shouldKeepViewHeaderMounted(editing = true, editProgress = 1f))
    }

    private object NoOpEnrichmentProvider : MetadataEnrichmentProvider {
        override suspend fun fetchArtist(
            browseId: String,
            artistName: String,
            catalogueTitles: Collection<String>,
        ): EnrichedMetadata? = null

        override suspend fun fetchAlbum(
            albumId: String,
            albumTitle: String,
            artistName: String,
            includeMotion: Boolean,
        ): EnrichedMetadata? = null
    }

    /**
     * Classifies Room query `fromTimeStamp` into `Week / Month / Year / AllTime` buckets so tests
     * can supply distinct per-period artists, songs, and events cleanly.
     */
    private class PeriodAwareFakeLibraryFacade(
        private val weekArtists: List<Artist> = emptyList(),
        private val monthArtists: List<Artist> = emptyList(),
        private val yearArtists: List<Artist> = emptyList(),
        private val allTimeArtists: List<Artist> = emptyList(),
        private val weekSongs: List<Song> = emptyList(),
        private val monthSongs: List<Song> = emptyList(),
        private val yearSongs: List<Song> = emptyList(),
        private val allTimeSongs: List<Song> = emptyList(),
        private val weekEvents: List<ListeningEventPoint> = emptyList(),
        private val monthEvents: List<ListeningEventPoint> = emptyList(),
        private val yearEvents: List<ListeningEventPoint> = emptyList(),
        private val allTimeEvents: List<ListeningEventPoint> = emptyList(),
    ) : LibraryFacade {
        private fun classifyPeriod(fromTimeStamp: Long): StatsPeriod {
            if (fromTimeStamp <= 0L) return StatsPeriod.AllTime
            val now = System.currentTimeMillis()
            val ageDays = ((now - fromTimeStamp) / 86_400_000L).coerceAtLeast(0L)
            return when {
                ageDays <= 14L -> StatsPeriod.Week
                ageDays <= 60L -> StatsPeriod.Month
                else -> StatsPeriod.Year
            }
        }

        override fun playlistsByUpdatedDateAsc(): Flow<List<Playlist>> = MutableStateFlow(emptyList())
        override fun likedSongsPreview(): Flow<List<Song>> = MutableStateFlow(emptyList())
        override fun likedSongsCount(): Flow<Int> = MutableStateFlow(0)

        override fun mostPlayedSongs(fromTimeStamp: Long, limit: Int): Flow<List<Song>> =
            MutableStateFlow(
                when (classifyPeriod(fromTimeStamp)) {
                    StatsPeriod.Week -> weekSongs
                    StatsPeriod.Month -> monthSongs
                    StatsPeriod.Year -> yearSongs
                    StatsPeriod.AllTime -> allTimeSongs
                },
            )

        override fun mostPlayedSongsStats(fromTimeStamp: Long, limit: Int): Flow<List<SongWithStats>> =
            MutableStateFlow(emptyList())

        override fun mostPlayedArtists(fromTimeStamp: Long, limit: Int): Flow<List<Artist>> =
            MutableStateFlow(
                when (classifyPeriod(fromTimeStamp)) {
                    StatsPeriod.Week -> weekArtists
                    StatsPeriod.Month -> monthArtists
                    StatsPeriod.Year -> yearArtists
                    StatsPeriod.AllTime -> allTimeArtists
                },
            )

        override fun mostPlayedAlbums(fromTimeStamp: Long, limit: Int): Flow<List<Album>> =
            MutableStateFlow(emptyList())

        override fun albumsPreview(): Flow<List<Album>> = MutableStateFlow(emptyList())
        override fun artistsPreview(): Flow<List<Artist>> = MutableStateFlow(emptyList())
        override fun distinctListeningEpochDays(): Flow<List<Long>> = MutableStateFlow(emptyList())

        override fun listeningEventsSince(fromTimeStamp: Long): Flow<List<ListeningEventPoint>> =
            MutableStateFlow(
                when (classifyPeriod(fromTimeStamp)) {
                    StatsPeriod.Week -> weekEvents
                    StatsPeriod.Month -> monthEvents
                    StatsPeriod.Year -> yearEvents
                    StatsPeriod.AllTime -> allTimeEvents
                },
            )

        override fun songFirstSeenMap(): Flow<Map<String, Long>> = MutableStateFlow(emptyMap())
        override suspend fun getAlbumWithSongs(albumId: String): AlbumWithSongs? = null
        override suspend fun getPlaylistSongs(playlistId: String): List<Song> = emptyList()
        override suspend fun getBlockedArtistIds(): Set<String> = emptySet()
        override suspend fun getDownloadedSongs(): List<Song> = emptyList()
        override suspend fun ensureSongInserted(metadata: MediaMetadata) = Unit
        override fun recordSearchQuery(query: String) = Unit
    }
}
