/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo

import app.vibra.algo.db.AlgoHomeImpression
import app.vibra.algo.home.HomeImpressionLedger
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ExploreState
import app.vibra.algo.profile.Play
import app.vibra.algo.profile.PlayLog
import app.vibra.algo.profile.ProfileView
import app.vibra.algo.profile.dynamicDiscoveryShare
import app.vibra.algo.score.Candidate
import app.vibra.algo.score.ScoreContext
import app.vibra.algo.score.score
import app.vibra.algo.session.SessionState
import app.vibra.home.HomeFeedBlender
import app.vibra.home.HomeFeedFreshnessContext
import app.vibra.home.HomeShelf
import app.vibra.home.HomeShelfItem
import app.vibra.home.HomeShelfSource
import app.vibra.ui.home.HomeItemTarget
import java.util.Random
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.spotify.models.SpotifySimpleArtist
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlgoDynamicFeaturesTest {
    private val now = 10_000L * AlgoTuning.DAY_MS

    private fun song(id: String, artist: String = "a1") =
        MediaMetadata(
            id = id,
            title = id,
            artists = listOf(MediaMetadata.Artist(artist, artist)),
            duration = 210,
        )

    private class MomentumProfile(
        private val songs: Map<String, Double> = emptyMap(),
        private val artists: Map<String, Double> = emptyMap(),
        private val plays: PlayLog = PlayLog(),
    ) : ProfileView {
        override fun affinity(kind: AffinityKind, ref: String, bucket: Int, now: Long): Double =
            when (kind) {
                AffinityKind.SONG -> songs[ref] ?: 0.0
                AffinityKind.ARTIST -> artists[ref] ?: 0.0
                AffinityKind.TAG -> 0.0
            }

        override fun known(songId: String): Boolean = songId in songs
        override fun fatigue(songId: String, now: Long): Double = plays.fatigue(songId, now)
        override fun rest(songId: String, now: Long): Double = plays.rest(songId, now)
        override fun artistFatigue(artistIds: List<String>, now: Long): Double = plays.artistFatigue(artistIds, now)
        override fun fresh(songId: String, now: Long): Boolean = plays.fresh(songId, now)
        override fun songMomentum(songId: String, now: Long): Double = plays.songMomentum(songId, now)
        override fun artistMomentum(artistIds: List<String>, now: Long): Double = plays.artistMomentum(artistIds, now)
        override fun voluntaryLoopRelief(songId: String, now: Long): Double = plays.voluntaryLoopRelief(songId, now)
    }

    @Test
    fun shortTermMomentumLiftsCurrentObsessionAboveSaturatedOlderFavourite() {
        val log = PlayLog()
        // "lucky_boy" played voluntarily 8 times across the last 3 days (last play 4h ago -> out of hard rest).
        for (i in 0 until 8) {
            log.add(
                Play(
                    songId = "lucky_boy",
                    artistIds = listOf("a_lucky"),
                    at = now - (4L + i * 7L) * 60 * AlgoTuning.MINUTE_MS,
                    heard = true,
                    voluntary = true,
                ),
            )
        }

        val profile =
            MomentumProfile(
                songs = mapOf("lucky_boy" to 0.96, "old_fav" to 0.96),
                artists = mapOf("a_lucky" to 0.80, "a_old" to 0.80),
                plays = log,
            )
        val ctx = ScoreContext(bucket = 2, now = now, repeatAppetite = 0.3, mode = AlgoMode.DYNAMIC)
        val luckyScore = score(Candidate(song("lucky_boy", "a_lucky"), rankPrior = 0.5), profile, SessionState(), ctx)
        val oldScore = score(Candidate(song("old_fav", "a_old"), rankPrior = 0.5), profile, SessionState(), ctx)

        assertTrue("Current-week obsession must have strong momentum", log.songMomentum("lucky_boy", now) > 0.7)
        assertTrue("Voluntary loop should receive fatigue relief", log.voluntaryLoopRelief("lucky_boy", now) > 0.7)
        assertTrue(
            "Obsession track (${luckyScore.score}) should beat equally-saturated older favourite (${oldScore.score})",
            luckyScore.score > oldScore.score,
        )
    }

    @Test
    fun singlePlayDoesNotTriggerMomentumOrLoopReliefAndHardRestIsRespected() {
        val log = PlayLog()
        log.add(Play("once", listOf("a1"), now - 2 * 60 * AlgoTuning.MINUTE_MS, heard = true, voluntary = true))
        assertEquals(0.0, log.songMomentum("once", now), 1e-9)
        assertEquals(0.0, log.voluntaryLoopRelief("once", now), 1e-9)

        // Even with 5 voluntary loops (chronological order), playing 5 minutes ago must still hit hard rest (1.0).
        val looped = PlayLog()
        for (i in 4 downTo 0) {
            looped.add(Play("hot", listOf("a1"), now - (5L + i * 60L) * AlgoTuning.MINUTE_MS, heard = true, voluntary = true))
        }
        assertEquals(1.0, looped.rest("hot", now), 1e-9)
        assertTrue(looped.voluntaryLoopRelief("hot", now) >= 0.5)
    }

    @Test
    fun playlistRepeatsAlsoUnlockLoopRelief() {
        val log = PlayLog()
        // 3 non-voluntary heard plays (e.g., from a personal playlist) within 2 days.
        log.add(Play("pl_song", listOf("a1"), now - 24 * 60 * AlgoTuning.MINUTE_MS, heard = true, voluntary = false))
        log.add(Play("pl_song", listOf("a1"), now - 12 * 60 * AlgoTuning.MINUTE_MS, heard = true, voluntary = false))
        log.add(Play("pl_song", listOf("a1"), now - 3 * 60 * AlgoTuning.MINUTE_MS, heard = true, voluntary = false))

        assertTrue(
            "3+ playlist plays in the last week should activate voluntaryLoopRelief",
            log.voluntaryLoopRelief("pl_song", now) > 0.0,
        )
    }

    @Test
    fun algoModesScaleExplorationMonotonicallyAndDefaultToDynamic() {
        assertEquals(AlgoMode.DYNAMIC, AlgoMode.fromPreference(null))
        assertEquals(AlgoMode.DYNAMIC, AlgoMode.fromPreference("unknown"))
        assertEquals(AlgoMode.FAMILIAR, AlgoMode.fromPreference("familiar"))
        assertEquals(AlgoMode.DISCOVERY, AlgoMode.fromPreference("DISCOVERY"))

        val base = ExploreState(2.0, 5.0)
        val familiar =
            (1..300).map { dynamicDiscoveryShare(base, SessionState(), 0.4, Random(it.toLong()), AlgoMode.FAMILIAR) }.average()
        val dynamic =
            (1..300).map { dynamicDiscoveryShare(base, SessionState(), 0.4, Random(it.toLong()), AlgoMode.DYNAMIC) }.average()
        val discovery =
            (1..300).map { dynamicDiscoveryShare(base, SessionState(), 0.4, Random(it.toLong()), AlgoMode.DISCOVERY) }.average()

        assertTrue("DYNAMIC ($dynamic) must explore more than FAMILIAR ($familiar)", dynamic > familiar + 0.03)
        assertTrue("DISCOVERY ($discovery) must explore more than DYNAMIC ($dynamic)", discovery > dynamic + 0.05)
    }

    @Test
    fun shorterHalfLivesAreConfigured() {
        assertEquals(21 * AlgoTuning.DAY_MS, AlgoTuning.SONG_HALF_LIFE_MS)
        assertEquals(45 * AlgoTuning.DAY_MS, AlgoTuning.ARTIST_HALF_LIFE_MS)
        assertEquals(30 * AlgoTuning.DAY_MS, AlgoTuning.TAG_HALF_LIFE_MS)
    }

    @Test
    fun homeFeedBlenderCoolsDownIgnoredAlbumsAndDemotesIgnoredShelfAtColdStart() {
        val ignoredAlbum =
            HomeShelfItem.YouTube(
                AlbumItem(
                    browseId = "MPREb_ignored",
                    playlistId = "OLAK_ignored",
                    title = "Ignored Album (Deluxe Edition)",
                    artists = listOf(Artist("Artist A", "UC_A")),
                    year = 2024,
                    thumbnail = "",
                ),
            )
        val freshAlbum =
            HomeShelfItem.YouTube(
                AlbumItem(
                    browseId = "MPREb_fresh",
                    playlistId = "OLAK_fresh",
                    title = "Fresh Album",
                    artists = listOf(Artist("Artist A", "UC_A")),
                    year = 2025,
                    thumbnail = "",
                ),
            )
        val secondFreshAlbum =
            HomeShelfItem.YouTube(
                AlbumItem(
                    browseId = "MPREb_fresh2",
                    playlistId = "OLAK_fresh2",
                    title = "Another Fresh Album",
                    artists = listOf(Artist("Artist A", "UC_A")),
                    year = 2025,
                    thumbnail = "",
                ),
            )
        val thirdFreshAlbum =
            HomeShelfItem.YouTube(
                AlbumItem(
                    browseId = "MPREb_fresh3",
                    playlistId = "OLAK_fresh3",
                    title = "Third Fresh Album",
                    artists = listOf(Artist("Artist A", "UC_A")),
                    year = 2025,
                    thumbnail = "",
                ),
            )

        val ignoredKey = HomeFeedBlender.canonicalIdentityKey(ignoredAlbum)
        assertNotNull(ignoredKey)

        // Verify Spotify target and YouTube target produce the exact same canonical key.
        val spMirror =
            HomeItemTarget.Spotify(
                SpotifyHomeFeedItem.Album(
                    uri = "spotify:album:1",
                    id = "1",
                    name = "Ignored Album [Deluxe Edition]",
                    albumType = "album",
                    artists = listOf(SpotifySimpleArtist("sp_a", "Artist A")),
                    imageUrl = null,
                ),
            )
        assertEquals(ignoredKey, HomeFeedBlender.canonicalIdentityKey(spMirror))

        val shelfIgnored =
            HomeShelf(
                key = "shelf_ignored",
                title = "Albums for you",
                source = HomeShelfSource.YOUTUBE,
                items = listOf(ignoredAlbum, freshAlbum, secondFreshAlbum),
                originalIndex = 0,
            )
        val shelfFresh =
            HomeShelf(
                key = "shelf_fresh",
                title = "More albums",
                source = HomeShelfSource.YOUTUBE,
                items = listOf(thirdFreshAlbum, freshAlbum),
                originalIndex = 1,
            )

        val profile = MomentumProfile(artists = mapOf("UC_A" to 0.7))
        // Cold start: shownShelvesAtMs empty, refreshSeed = 0 -> isActive == false, hasIgnoredFeedback == true.
        val coldFreshness =
            HomeFeedFreshnessContext(
                ignoredItemCounts = mapOf(ignoredKey!! to 3),
                ignorePenaltyStep = 0.20,
                ignoreCooldownThreshold = 3,
            )
        assertFalse(coldFreshness.isActive)
        assertTrue(coldFreshness.hasIgnoredFeedback)

        val blended =
            HomeFeedBlender.blendHomeShelves(
                youtubeShelves = listOf(shelfIgnored, shelfFresh),
                spotifyShelves = emptyList(),
                profile = profile,
                bucket = 2,
                now = now,
                freshness = coldFreshness,
            )
        val allReturnedKeys = blended.flatMap { it.items }.mapNotNull(HomeFeedBlender::canonicalIdentityKey)
        assertFalse("Cooled-down ignored album should be removed from shelf", ignoredKey in allReturnedKeys)

        // With personalization OFF (profile = null, freshness = NONE), native order & items stay untouched.
        val classic =
            HomeFeedBlender.blendHomeShelves(
                youtubeShelves = listOf(shelfIgnored, shelfFresh),
                spotifyShelves = emptyList(),
                profile = null,
                bucket = 2,
                now = now,
                freshness = HomeFeedFreshnessContext.NONE,
            )
        assertEquals("shelf_ignored", classic.first().key)
        assertEquals(ignoredKey, HomeFeedBlender.canonicalIdentityKey(classic.first().items.first()))
    }

    @Test
    fun coldStartImpressionBeforeRoomHydrationAccumulatesIgnoredCountAndCapsAtMax() {
        val ledger = HomeImpressionLedger()
        val keyIgnored = "album:artist_a|ignored_album"
        val keyCapped = "album:artist_a|capped_album"

        // Cold-start impressions arrive BEFORE Room hydration finishes.
        assertTrue(ledger.recordVisible(listOf(keyIgnored, keyCapped), sessionId = "s1", nowMs = now))
        assertEquals(1, ledger.currentImpression(keyIgnored)?.ignoredCount)
        assertEquals(1, ledger.currentImpression(keyCapped)?.ignoredCount)

        // Room finishes loading historical rows from earlier sessions.
        val persistedRows =
            listOf(
                AlgoHomeImpression(
                    canonicalKey = keyIgnored,
                    ignoredCount = 3,
                    lastShownAt = now - AlgoTuning.DAY_MS,
                    lastClickedAt = null,
                ),
                AlgoHomeImpression(
                    canonicalKey = keyCapped,
                    ignoredCount = HomeImpressionLedger.DEFAULT_MAX_IGNORED_COUNT,
                    lastShownAt = now - AlgoTuning.DAY_MS,
                    lastClickedAt = null,
                ),
            )
        assertTrue(ledger.hydrateFromDatabase(persistedRows))

        val mergedIgnored = ledger.currentImpression(keyIgnored)
        assertNotNull(mergedIgnored)
        assertEquals(4, mergedIgnored!!.ignoredCount)
        assertEquals(now, mergedIgnored.lastShownAt)

        val mergedCapped = ledger.currentImpression(keyCapped)
        assertNotNull(mergedCapped)
        assertEquals(HomeImpressionLedger.DEFAULT_MAX_IGNORED_COUNT, mergedCapped!!.ignoredCount)

        val dirtyBatch = ledger.drainDirtyBatch().associateBy { it.canonicalKey }
        assertEquals(4, dirtyBatch[keyIgnored]?.ignoredCount)
        assertEquals(HomeImpressionLedger.DEFAULT_MAX_IGNORED_COUNT, dirtyBatch[keyCapped]?.ignoredCount)
    }

    @Test
    fun coldStartImpressionRespectsRecentClickGraceWindowFromRoom() {
        val ledger = HomeImpressionLedger()
        val recentKey = "album:artist_a|recently_clicked"
        val expiredKey = "album:artist_a|old_click"
        val recentClickAt = now - (HomeImpressionLedger.DEFAULT_RECENT_CLICK_GRACE_MS / 2L)
        val oldClickAt = now - (HomeImpressionLedger.DEFAULT_RECENT_CLICK_GRACE_MS + AlgoTuning.MINUTE_MS)

        // Cold-start impressions arrive before Room hydration.
        ledger.recordVisible(listOf(recentKey, expiredKey), sessionId = "s1", nowMs = now)

        ledger.hydrateFromDatabase(
            listOf(
                AlgoHomeImpression(
                    canonicalKey = recentKey,
                    ignoredCount = 0,
                    lastShownAt = recentClickAt,
                    lastClickedAt = recentClickAt,
                ),
                AlgoHomeImpression(
                    canonicalKey = expiredKey,
                    ignoredCount = 2,
                    lastShownAt = oldClickAt,
                    lastClickedAt = oldClickAt,
                ),
            ),
        )

        val recentMerged = ledger.currentImpression(recentKey)
        assertNotNull(recentMerged)
        assertEquals("Recent click within grace window must keep ignoredCount at 0", 0, recentMerged!!.ignoredCount)
        assertEquals(recentClickAt, recentMerged.lastClickedAt)
        assertEquals(now, recentMerged.lastShownAt)

        val expiredMerged = ledger.currentImpression(expiredKey)
        assertNotNull(expiredMerged)
        assertEquals("Click past grace window must accumulate persisted + pre-load impressions", 3, expiredMerged!!.ignoredCount)
        assertEquals(oldClickAt, expiredMerged.lastClickedAt)
    }

    @Test
    fun coldStartClickBeforeRoomHydrationResetsPersistedIgnoredCount() {
        val ledger = HomeImpressionLedger()
        val clickedKey = "album:artist_a|clicked_at_cold_start"

        // Impression then explicit click before Room responds.
        ledger.recordVisible(listOf(clickedKey), sessionId = "s1", nowMs = now - 5_000L)
        ledger.recordClick(clickedKey, nowMs = now)

        ledger.hydrateFromDatabase(
            listOf(
                AlgoHomeImpression(
                    canonicalKey = clickedKey,
                    ignoredCount = 4,
                    lastShownAt = now - AlgoTuning.DAY_MS,
                    lastClickedAt = null,
                ),
            ),
        )

        val merged = ledger.currentImpression(clickedKey)
        assertNotNull(merged)
        assertEquals("Pre-load user click must reset persisted ignore counter", 0, merged!!.ignoredCount)
        assertEquals(now, merged.lastClickedAt)
        assertEquals(now, merged.lastShownAt)
    }

    @Test
    fun clearBeforeHydrationDiscardsStaleRoomRows() {
        val ledger = HomeImpressionLedger()
        val key = "album:artist_a|wiped"
        ledger.recordVisible(listOf(key), sessionId = "s1", nowMs = now)

        // Engine reset clears memory before an in-flight Room query returns.
        ledger.clear()
        assertTrue(ledger.isLoaded)
        assertFalse(
            ledger.hydrateFromDatabase(
                listOf(
                    AlgoHomeImpression(
                        canonicalKey = key,
                        ignoredCount = 5,
                        lastShownAt = now - AlgoTuning.DAY_MS,
                        lastClickedAt = null,
                    ),
                ),
            ),
        )
        assertTrue(ledger.snapshotIgnoredCounts(nowMs = now, cooldownMs = AlgoTuning.HOME_IMPRESSION_COOLDOWN_MS).isEmpty())
        assertTrue(ledger.drainDirtyBatch().isEmpty())
    }
}
