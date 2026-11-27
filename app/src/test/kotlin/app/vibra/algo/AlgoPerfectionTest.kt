/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo

import app.vibra.algo.features.LocalAudioFeatures
import app.vibra.algo.features.LyricContextAnalyzer
import app.vibra.algo.features.SongFeatures
import app.vibra.algo.profile.AffinityKind
import app.vibra.algo.profile.ExploreState
import app.vibra.algo.profile.LibraryFacts
import app.vibra.algo.profile.ProfileView
import app.vibra.algo.profile.dynamicDiscoveryShare
import app.vibra.algo.profile.explorePrior
import app.vibra.algo.profile.libraryPrior
import app.vibra.algo.score.Candidate
import app.vibra.algo.score.Novelty
import app.vibra.algo.score.ScoreContext
import app.vibra.algo.score.curate
import app.vibra.algo.score.score
import app.vibra.algo.score.scoreAll
import app.vibra.algo.session.SessionEvent
import app.vibra.algo.session.SessionState
import app.vibra.algo.session.featureVector
import app.vibra.algo.session.reduce
import app.vibra.algo.signal.Outcome
import app.vibra.algo.signal.SignalSource
import app.vibra.dj.db.DjTrackProfileEntity
import java.util.Random
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests covering Blocks 2, 3, and 4 of the personalization engine:
 * - Blocco 2: Heaps-law prior, dynamic boldness (session momentum & boredom), bridge discoveries,
 *   and discovery injection on familiar-heavy pages.
 * - Blocco 3: On-device psychoacoustic energy, octave-aware BPM continuity & session EMA, and
 *   per-moment audio target scoring.
 * - Blocco 4: Multilingual (IT/EN/ES/FR) lyrical context & mood extraction, LRC/TTML stripping,
 *   lightweight title cues, and circadian moment alignment ("notte -> di notte").
 */
class AlgoPerfectionTest {
    private class StubProfile(
        val songs: Map<String, Double> = emptyMap(),
        val artists: Map<String, Double> = emptyMap(),
        val tags: Map<String, Double> = emptyMap(),
    ) : ProfileView {
        override fun affinity(kind: AffinityKind, ref: String, bucket: Int, now: Long) =
            when (kind) {
                AffinityKind.SONG -> songs[ref]
                AffinityKind.ARTIST -> artists[ref]
                AffinityKind.TAG -> tags[ref]
            } ?: 0.0

        override fun known(songId: String) = (songs[songId] ?: 0.0) > 0.0

        override fun fatigue(songId: String, now: Long) = 0.0
    }

    private fun song(id: String, artist: String = "artist-$id", title: String = "Song $id") =
        MediaMetadata(id, title, listOf(MediaMetadata.Artist(artist, artist)), 200)

    // ── Blocco 2: Dynamic Boldness & Confidence ──────────────────────────────────────────

    @Test
    fun heapsLawExplorePriorDoesNotStarveLargeVariedHistories() {
        // 180 distinct songs in 600 plays is a healthy, varied listener (not a repeater).
        val largeVaried = explorePrior(distinctSongs = 180, plays = 600)
        assertTrue("Large varied history should start bold (> 0.22), got ${largeVaried.mean}", largeVaried.mean > 0.22)
        // True repeater still starts at EXPLORE_MIN.
        val repeater = explorePrior(distinctSongs = 4, plays = 400)
        assertEquals(AlgoTuning.EXPLORE_MIN, repeater.mean, 1e-9)
    }

    @Test
    fun dynamicDiscoveryShareRisesOnDiscoveryMomentumAndFamiliarBoredom() {
        val baseExplore = ExploreState(1.2, 4.8) // ~20% long-term mean
        val calm =
            (1..400).map { dynamicDiscoveryShare(baseExplore, SessionState(), repeatAppetite = 0.5, Random(it.toLong())) }.average()
        val momentum =
            (1..400).map {
                dynamicDiscoveryShare(baseExplore, SessionState(discoveryAccepted = 2), repeatAppetite = 0.5, Random(it.toLong()))
            }.average()
        val bored =
            (1..400).map {
                dynamicDiscoveryShare(baseExplore, SessionState(familiarSkips = 3), repeatAppetite = 0.3, Random(it.toLong()))
            }.average()
        val cooled = dynamicDiscoveryShare(baseExplore, SessionState(discoveryCooldown = 2), repeatAppetite = 0.0, Random(1))

        assertTrue("Accepted discoveries should boost share ($momentum > $calm)", momentum > calm + 0.10)
        assertTrue("Skipping familiar songs should boost share ($bored > $calm)", bored > calm + 0.12)
        assertEquals(0.0, cooled, 1e-9)
    }

    @Test
    fun antiStarvationFloorKeepsProbingUnlessSkippingDiscoveries() {
        val timid = ExploreState(0.05, 50.0)
        val probe = dynamicDiscoveryShare(timid, SessionState(discoverySkips = 0), repeatAppetite = 0.5, Random(42))
        assertTrue("Timid profile should keep anti-starvation probe floor", probe >= AlgoTuning.EXPLORE_FLOOR)

        val skippingDiscovery = dynamicDiscoveryShare(timid, SessionState(discoverySkips = 1), repeatAppetite = 0.5, Random(42))
        assertTrue("Actively skipping a discovery removes the probe floor", skippingDiscovery < AlgoTuning.EXPLORE_FLOOR)
    }

    @Test
    fun sessionTracksDiscoveryMomentumAndFamiliarSkips() {
        var session = SessionState()
        // Skipping familiar radio tracks raises familiarSkips (boredom).
        session = reduce(
            session,
            SessionEvent("k1", listOf("a1"), featureVector(listOf("a1"), emptyMap()), null, Outcome.SKIP, SignalSource.RADIO_YT, discovery = false, at = 1_000L),
        )
        session = reduce(
            session,
            SessionEvent("k2", listOf("a2"), featureVector(listOf("a2"), emptyMap()), null, Outcome.EARLY_SKIP, SignalSource.FOR_YOU, discovery = false, at = 2_000L),
        )
        assertEquals(2, session.familiarSkips)
        assertEquals(0, session.discoveryAccepted)

        // Accepting a discovery builds discoveryAccepted momentum.
        session = reduce(
            session,
            SessionEvent("n1", listOf("a3"), featureVector(listOf("a3"), emptyMap()), 0.7f, Outcome.COMPLETED, SignalSource.ENGINE, discovery = true, at = 3_000L, bpm = 124f),
        )
        assertEquals(1, session.discoveryAccepted)
        assertEquals(124f, session.bpm!!, 1e-4f)
    }

    @Test
    fun bridgeDiscoveriesByKnownArtistsGetModestLiftOverUnknownDiscoveries() {
        val profile = StubProfile(artists = mapOf("loved-artist" to 0.85))
        val deepCut = Candidate(song("deep", artist = "loved-artist"), rankPrior = 0.5)
        val unknown = Candidate(song("unk", artist = "stranger"), rankPrior = 0.5)
        val ctx = ScoreContext(bucket = 2, now = 0L)

        val scoredDeep = score(deepCut, profile, SessionState(), ctx)
        val scoredUnk = score(unknown, profile, SessionState(), ctx)
        assertEquals(Novelty.KNOWN_ARTIST, scoredDeep.novelty)
        assertEquals(Novelty.NEW, scoredUnk.novelty)
        assertTrue(scoredDeep.score > scoredUnk.score + AlgoTuning.W_ARTIST * 0.85)
    }

    @Test
    fun curationInjectsStrongExtraDiscoveriesOnFamiliarHeavyPage() {
        // Page is 100% familiar favorites with high scores -> median is inflated.
        val pageSongs = List(12) { song("fav$it") }
        val extraFavourites = List(4) { song("xfav$it") }
        val extraDiscoveries = List(4) { song("xnew$it") }
        val profile =
            StubProfile(
                songs = (pageSongs + extraFavourites).associate { it.id to 0.85 },
            )
        val ctx = ScoreContext(bucket = 2, now = 0L)
        val page = scoreAll(pageSongs, emptyMap(), profile, SessionState(), ctx)
        val extras =
            scoreAll(extraFavourites, emptyMap(), profile, SessionState(), ctx, extra = true) +
                scoreAll(extraDiscoveries, emptyMap(), profile, SessionState(), ctx, extra = true) { i, _ -> 0.85 - i * 0.05 }

        val curated = curate(page, extras, discoveryShare = 0.30, confidence = 0.9, SessionState())
        val injectedDiscoveries = curated.filter { it.candidate.extra && it.discovery }
        assertTrue("Strong extra discoveries should be injected when page lacks discoveries", injectedDiscoveries.isNotEmpty())
    }

    @Test
    fun libraryAloneCapsConfidenceBelowFullListeningConfidence() {
        // Verify constant contract: large library caps below 1.0 so day-1 imports don't lock exploration.
        val bigLib = libraryPrior(LibraryFacts(liked = (1..200).map { "s$it" }.toSet()))
        assertEquals(200, bigLib.songs.size)
        val libConf = (bigLib.songs.size / AlgoTuning.CONFIDENT_LIBRARY_SONGS).coerceIn(0.0, AlgoTuning.LIBRARY_CONFIDENCE_CAP)
        assertEquals(AlgoTuning.LIBRARY_CONFIDENCE_CAP, libConf, 1e-9)
        assertTrue(libConf < 0.5)
    }

    // ── Blocco 3: Local BPM & Psychoacoustic Energy ──────────────────────────────────────

    @Test
    fun psychoacousticEnergySeparatesCalmBalladFromLoudnessLeveledBanger() {
        // Both tracks normalized to similar loudness (-14 LUFS), but percussiveness & tempo differ sharply.
        val calmPerc = ByteArray(20) { (0.14f * 255).toInt().toByte() }
        val calmRms = ByteArray(20) { (0.48f * 255).toInt().toByte() }
        val calm = LocalAudioFeatures.computeAudioEnergy(bpm = 72f, percCurve = calmPerc, energyCurve = calmRms, lufs = -14.5f)!!

        val bangerPerc = ByteArray(20) { (0.68f * 255).toInt().toByte() }
        val bangerRms = ByteArray(20) { (0.78f * 255).toInt().toByte() }
        val banger = LocalAudioFeatures.computeAudioEnergy(bpm = 136f, percCurve = bangerPerc, energyCurve = bangerRms, lufs = -13.5f)!!

        assertTrue("Calm ballad ($calm) should be clearly lower energy than energetic track ($banger)", banger - calm > 0.45f)
        assertTrue(calm < 0.35f)
        assertTrue(banger > 0.72f)
    }

    @Test
    fun octaveBpmMatchingAlignsHalfAndDoubleTimeAndPenalizesLargeJolts() {
        assertEquals(1.0, LocalAudioFeatures.octaveBpmMatch(120f, 122f), 1e-6)
        assertEquals(1.0, LocalAudioFeatures.octaveBpmMatch(64f, 128f), 1e-6)
        assertEquals(1.0, LocalAudioFeatures.octaveBpmMatch(180f, 90f), 1e-6)
        assertTrue("Moderate non-octave tempo should score negative", LocalAudioFeatures.octaveBpmMatch(132f, 100f) < -0.3)
        assertTrue("Worst-case half-octave tempo clash should score near -0.65", LocalAudioFeatures.octaveBpmMatch(142f, 100f) < -0.55)
        assertEquals(0.0, LocalAudioFeatures.octaveBpmMatch(0f, 120f), 1e-9)
    }

    @Test
    fun sessionBpmBlendingFoldsOctavesSmoothly() {
        val blended = LocalAudioFeatures.blendBpm(currentBpm = 120f, incomingBpm = 62f, alpha = 0.3f)
        // 62 BPM folds to 124 BPM -> 120 + (124 - 120) * 0.3 = 121.2 BPM (never plunges toward 102 BPM!).
        assertEquals(121.2f, blended, 0.05f)
    }

    @Test
    fun djTrackProfileExtractsRealBpmAndEnergyEstimate() {
        val entity =
            DjTrackProfileEntity(
                mediaId = "track1",
                schemaVersion = 1,
                analyzedAt = 1_000L,
                durationMs = 210_000L,
                bpm = 128.0,
                tailBpm = 128.0,
                headBpm = 128.0,
                tailBeatCount = 48,
                headBeatCount = 48,
                beatConfidence = 0.85f,
                gridJitterMs = 4.0f,
                tailFirstBeatSec = 0.5,
                headFirstBeatSec = 0.5,
                tailDownbeatMod4 = 0,
                headDownbeatMod4 = 0,
                firstAudibleMs = 0L,
                inVocalEntryMs = null,
                inFullDropMs = null,
                lastVocalEndMs = null,
                outMixableStartMs = null,
                tailQuietStartMs = null,
                naturalFadeSlopeDb = 0f,
                headLufs = -9.0f,
                tailLufs = -10.0f,
                camelotKey = 4,
                keyConfidence = 0.8f,
                tailCurveStartMs = 150_000L,
                headCurveStartMs = 0L,
                tailChroma12 = ByteArray(12),
                headChroma12 = ByteArray(12),
                tailEnergyCurve = ByteArray(16) { 200.toByte() },
                tailVocalCurve = ByteArray(16),
                tailPercCurve = ByteArray(16) { 170.toByte() },
                headEnergyCurve = ByteArray(16) { 210.toByte() },
                headVocalCurve = ByteArray(16),
                headPercCurve = ByteArray(16) { 180.toByte() },
            )
        val est = LocalAudioFeatures.fromDjProfile(entity)
        assertEquals(128f, est.bpm!!, 1e-4f)
        assertNotNull(est.energy)
        assertTrue(est.energy!! > 0.70f)
        assertEquals(-9.5f, est.loudnessDb!!, 1e-4f)
    }

    @Test
    fun scorerUsesMomentTargetEnergyAndBpmEvenBeforeSessionStarts() {
        val calmNightTrack =
            Candidate(
                song("calm"),
                rankPrior = 0.5,
                features = SongFeatures(energy = 0.22f, bpm = 82f),
            )
        val clubTrack =
            Candidate(
                song("club"),
                rankPrior = 0.5,
                features = SongFeatures(energy = 0.90f, bpm = 132f),
            )
        val nightContext = ScoreContext(bucket = 4, now = 0L, targetEnergy = 0.25f, targetBpm = 80f)
        val scoredCalm = score(calmNightTrack, StubProfile(), SessionState(), nightContext)
        val scoredClub = score(clubTrack, StubProfile(), SessionState(), nightContext)
        assertTrue(
            "Calm 82 BPM track (${scoredCalm.score}) should outscore club 132 BPM track (${scoredClub.score}) on calm night target",
            scoredCalm.score > scoredClub.score + 0.15,
        )
    }

    // ── Blocco 4: Lyrical Context & Mood ("notte -> di notte") ───────────────────────────

    @Test
    fun italianNocturnalLyricsStripLrcAndMatchNightMoment() {
        val lrc =
            """
            [ti:Mezzanotte]
            [ar:Test]
            [00:10.50] Sotto la luna piena cammino nella notte
            [00:15.20] È già mezzanotte e non riesco a dormire
            [00:21.00] L'insonnia nel buio, le stelle sopra il tetto
            [00:28.40] Stanotte il silenzio mi tiene sveglio nel letto
            [00:35.00] Di notte i sogni corrono lontano
            """.trimIndent()

        val tags = LyricContextAnalyzer.analyzeLyrics(lrc)
        assertTrue("Expected ctx:night tag, got $tags", LyricContextAnalyzer.CTX_NIGHT in tags)
        assertTrue("Expected strong ctx:night weight", tags.getValue(LyricContextAnalyzer.CTX_NIGHT) >= 0.65f)

        val nightAlignment = LyricContextAnalyzer.lyricContextMatch(tags, bucket = 4) // weekday night
        val morningAlignment = LyricContextAnalyzer.lyricContextMatch(tags, bucket = 1) // weekday morning
        assertTrue("Nocturnal lyrics must boost at night ($nightAlignment)", nightAlignment > 0.65)
        assertTrue("Nocturnal lyrics must dip in the morning ($morningAlignment)", morningAlignment < -0.35)
    }

    @Test
    fun englishMorningAndWeekendLyricsMatchTheirRespectiveMoments() {
        val morningTtml =
            """
            <p begin="00:01.00" end="00:05.00">Good morning sunshine, wake up to a brand new day</p>
            <p begin="00:06.00" end="00:11.00">Sunrise pouring coffee, bright sunlight on my face</p>
            <p begin="00:12.00" end="00:17.00">Early morning smile, feeling happy and alive</p>
            """.trimIndent()
        val morningTags = LyricContextAnalyzer.analyzeLyrics(morningTtml)
        assertTrue("Expected ctx:morning in $morningTags", LyricContextAnalyzer.CTX_MORNING in morningTags)
        assertTrue(LyricContextAnalyzer.lyricContextMatch(morningTags, bucket = 1) > 0.5)
        assertTrue(LyricContextAnalyzer.lyricContextMatch(morningTags, bucket = 4) < -0.3)

        val partyLyrics =
            """
            Friday night on the dancefloor, hands up with the crowd
            Saturday party in the club, turn it up loud
            DJ drop the bass, dancing all night long, champagne and shots
            """.trimIndent()
        val partyTags = LyricContextAnalyzer.analyzeLyrics(partyLyrics)
        assertTrue("Expected ctx:weekend in $partyTags", LyricContextAnalyzer.CTX_WEEKEND in partyTags)
        assertTrue("Expected party mood in $partyTags", "party" in partyTags)
        assertTrue(
            "Weekend night (${LyricContextAnalyzer.lyricContextMatch(partyTags, 8)}) should beat weekday morning",
            LyricContextAnalyzer.lyricContextMatch(partyTags, 8) > LyricContextAnalyzer.lyricContextMatch(partyTags, 1) + 0.6,
        )
    }

    @Test
    fun incidentalSingleWordOrMissingLyricsDoNotFalseTrigger() {
        assertTrue(LyricContextAnalyzer.analyzeLyrics("LYRICS_NOT_FOUND").isEmpty())
        assertTrue(LyricContextAnalyzer.analyzeLyrics("[00:01.00] [Instrumental]").isEmpty())
        // One stray mention of "night" in an otherwise unrelated song should not tag it as nocturnal.
        val stray =
            """
            Walking through the market buying apples and bread with friends
            Talking about books and movies and the weather on Tuesday
            We had a nice dinner and saw one night train pass by the bridge
            Then we talked about music and guitars and painting the walls
            """.trimIndent()
        assertFalse(LyricContextAnalyzer.CTX_NIGHT in LyricContextAnalyzer.analyzeLyrics(stray))
    }

    @Test
    fun titleCuesProvideGentleContextWhenLyricsAreNotCachedYet() {
        val nightTitle = LyricContextAnalyzer.analyzeTitle("Mezzanotte a Milano")
        assertTrue(LyricContextAnalyzer.CTX_NIGHT in nightTitle)
        assertTrue("Title cue weight must stay gentle (<= 0.42)", nightTitle.getValue(LyricContextAnalyzer.CTX_NIGHT) <= 0.42f)

        val neutralTitle = LyricContextAnalyzer.analyzeTitle("Track 07")
        assertTrue(neutralTitle.isEmpty())
    }

    @Test
    fun scorerElevatesNocturnalSongAtNightOverMorningSong() {
        val nightTags = LyricContextAnalyzer.analyzeTitle("Midnight Insomnia")
        val morningTags = LyricContextAnalyzer.analyzeTitle("Good Morning Sunrise")
        val nightCand = Candidate(song("night"), rankPrior = 0.5, features = SongFeatures(tags = nightTags))
        val morningCand = Candidate(song("morning"), rankPrior = 0.5, features = SongFeatures(tags = morningTags))

        val atNight = ScoreContext(bucket = 4, now = 0L)
        val atMorning = ScoreContext(bucket = 1, now = 0L)

        assertTrue(
            score(nightCand, StubProfile(), SessionState(), atNight).score >
                score(morningCand, StubProfile(), SessionState(), atNight).score,
        )
        assertTrue(
            score(morningCand, StubProfile(), SessionState(), atMorning).score >
                score(nightCand, StubProfile(), SessionState(), atMorning).score,
        )
    }

    @Test
    fun bpmNormalizationRoundTripsCleanly() {
        for (bpm in listOf(60f, 92f, 128f, 174f)) {
            val back = LocalAudioFeatures.denormalizeBpm(LocalAudioFeatures.normalizeBpm(bpm))
            assertEquals(bpm, back, 0.01f)
        }
        assertNull(LocalAudioFeatures.computeAudioEnergy(null, ByteArray(0), ByteArray(0), -14f))
    }
}
