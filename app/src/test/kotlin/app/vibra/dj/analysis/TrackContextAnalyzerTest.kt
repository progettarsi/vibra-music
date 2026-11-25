/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class TrackContextAnalyzerTest {
    private val sampleRate = 44_100

    @Test
    fun fourOnTheFloorHouseTrack_detectsDownbeatViaSnareAndChordNovelty() {
        // Every beat has an IDENTICAL kick (classic four-on-the-floor House/Techno),
        // clap/snare hits on beats 2 & 4 (mod 4 == 1, 3), and a bright chord stab changes on Beat 1 (mod 4 == 0).
        val bpm = 124.0
        val offsetSec = 0.40
        val seconds = 32.0
        val n = (seconds * sampleRate).toInt()
        val left = FloatArray(n)
        val right = FloatArray(n)
        val rng = Random(42)
        val period = 60.0 / bpm

        var beat = 0
        while (true) {
            val t = offsetSec + beat * period
            if (t >= seconds) break
            // Equal kick on every beat 1, 2, 3, 4
            addHit(left, right, t, 0.14) { s ->
                val f0 = 52.0
                val f1 = 115.0
                val k = 30.0
                val phase = 2.0 * PI * (f0 * s + (f1 - f0) * (1.0 - exp(-k * s)) / k)
                val v = 0.85 * sin(phase) * exp(-s * 18.0)
                v to v
            }
            // Clap/snare strictly on beats 2 & 4 (mod 4 == 1, 3)
            if (beat % 4 == 1 || beat % 4 == 3) {
                addHit(left, right, t, 0.11) { s ->
                    val env = exp(-s * 28.0)
                    val noise = (rng.nextDouble() * 2 - 1) * 0.45 * env
                    val body = (sin(2.0 * PI * 900.0 * s) + 0.6 * sin(2.0 * PI * 1450.0 * s)) * 0.25 * env
                    (noise + body) to (noise - body * 0.5)
                }
            }
            // Harmonic chord stab on Beat 1 (mod 4 == 0) alternating bars (Am -> F)
            if (beat % 4 == 0) {
                val freqs = if ((beat / 4) % 2 == 0) doubleArrayOf(220.0, 261.63, 329.63, 440.0) else doubleArrayOf(174.61, 220.0, 261.63, 349.23)
                addHit(left, right, t, 0.35) { s ->
                    val env = (1.0 - exp(-s * 80.0)) * exp(-s * 5.0)
                    var sum = 0.0
                    for (f in freqs) sum += sin(2.0 * PI * f * s)
                    val v = 0.12 * sum * env
                    v to (v * 0.85)
                }
            }
            beat++
        }

        val analysis = TrackContextStreamAnalyzer.analyze(left, right, sampleRate, windowStartMs = 0L, isTail = false)
        assertNotNull(analysis)
        val grid = analysis!!.beatGrid!!
        assertTrue("Expected ~124 BPM, got ${grid.bpm}", abs(grid.bpm - bpm) < 0.6)
        assertTrue("Expected beat-matchable grid", grid.isBeatMatchable)
        assertTrue("Expected valid downbeat on four-on-the-floor track", grid.downbeat >= 0)
        val beatIdx = ((grid.beatsSec[grid.downbeat] - offsetSec) / period).roundToInt()
        assertEquals("Downbeat should land on Beat 1 (mod 4 == 0), got beat $beatIdx", 0, ((beatIdx % 4) + 4) % 4)
    }

    @Test
    fun slowTempo72Bpm_passesAdaptiveBeatMatchable() {
        // 18 seconds at 72 BPM -> ~20 beats (< legacy 24, >= adaptive 14 with high confidence & low jitter).
        val audio = DrumMachine(bpm = 72.0, offsetSec = 0.3, seconds = 18.0, seed = 9).render()
        val grid = BeatAnalyzer.analyze(audio, DrumMachine.RATE)
        assertNotNull(grid)
        assertTrue("Expected ~72 or ~144 BPM, got ${grid!!.bpm}", abs(grid.bpm - 72.0) < 0.5 || abs(grid.bpm - 144.0) < 1.0)
        assertTrue(
            "Expected adaptive matchable grid (beats=${grid.beatsSec.size}, conf=${grid.confidence}, jitter=${grid.gridJitterMs})",
            grid.isBeatMatchable,
        )
    }

    @Test
    fun hybridVad_separatesCenteredSyllabicVocalsFromInstrumentalOutro() {
        // 24 s stereo track:
        // 0..12 s: wide stereo synth pad + centered syllabic lead vocal (5 Hz amplitude-modulated harmonic formants).
        // 12..24 s: pure instrumental wide stereo pad + drums (no vocal).
        val seconds = 24.0
        val n = (seconds * sampleRate).toInt()
        val left = FloatArray(n)
        val right = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            // Wide stereo instrumental bed (different L/R frequencies -> strong Side energy)
            val padL = 0.14 * sin(2.0 * PI * 130.81 * t) + 0.10 * sin(2.0 * PI * 196.0 * t)
            val padR = 0.14 * sin(2.0 * PI * 130.81 * t + 1.4) + 0.10 * sin(2.0 * PI * 261.63 * t)
            var l = padL
            var r = padR

            if (t in 1.0..11.5) {
                // Centered lead vocal: harmonic pitch ~330 Hz + vocal formants (660, 990, 1320, 1980 Hz)
                // modulated at 4.8 Hz syllabic cadence, identical in L & R (pure Mid!).
                val syllable = 0.55 + 0.45 * sin(2.0 * PI * 4.8 * t)
                val vox =
                    syllable * (
                        0.28 * sin(2.0 * PI * 330.0 * t) +
                            0.24 * sin(2.0 * PI * 660.0 * t) +
                            0.20 * sin(2.0 * PI * 990.0 * t) +
                            0.14 * sin(2.0 * PI * 1320.0 * t) +
                            0.08 * sin(2.0 * PI * 1980.0 * t)
                        )
                l += vox
                r += vox
            }
            left[i] = l.toFloat()
            right[i] = r.toFloat()
        }

        val analysis = TrackContextStreamAnalyzer.analyze(left, right, sampleRate, windowStartMs = 100_000L, isTail = true)
        assertNotNull(analysis)
        val vocalRegionProb = analysis!!.meanVocalProb(102_000L, 110_000L)
        val instRegionProb = analysis.meanVocalProb(114_000L, 122_000L)
        assertTrue(
            "Expected vocal region ($vocalRegionProb) clearly higher than instrumental outro ($instRegionProb)",
            vocalRegionProb > instRegionProb + 0.25f && vocalRegionProb >= 0.55f,
        )
        assertNotNull("Expected lastVocalEndMs detected", analysis.lastVocalEndMs)
        assertTrue(
            "Expected lastVocalEndMs near 111.5 s, got ${analysis.lastVocalEndMs}",
            analysis.lastVocalEndMs!! in 110_000L..114_000L,
        )
        assertNotNull("Expected mixable instrumental outro start", analysis.outMixableStartMs)
    }

    @Test
    fun lyricsVocalPrior_parsesLrcEnhancedAndTtmlAndFiltersInstrumental() {
        val lrc =
            """
            [00:00.00] [Instrumental]
            [00:12.50] First line of the song
            [00:16.00] <00:16.00>Second <00:17.20>line <00:18.50>here
            [02:45.00] Final chorus line
            [02:50.00] ♪
            """.trimIndent()

        val prior = LyricsVocalPrior.parse(lrc, durationMs = 210_000L)
        assertTrue(prior.hasSyncedLyrics)
        assertEquals(12_500L, prior.firstVocalMs)
        assertTrue(prior.isVocalAt(13_000L))
        assertTrue(prior.isVocalAt(17_500L))
        assertFalse(prior.isVocalAt(5_000L))
        assertFalse(prior.isVocalAt(200_000L))
        assertTrue(prior.lastVocalEndMs!! in 168_000L..170_500L)

        val notFound = LyricsVocalPrior.parse("LYRICS_NOT_FOUND")
        assertFalse(notFound.hasSyncedLyrics)

        val ttml = """<tt><body><div><p begin="00:08.000" end="00:12.500">Hello world</p></div></body></tt>"""
        val ttmlPrior = LyricsVocalPrior.parse(ttml)
        assertTrue(ttmlPrior.hasSyncedLyrics)
        assertEquals(8_000L, ttmlPrior.firstVocalMs)
        assertEquals(12_500L, ttmlPrior.lastVocalEndMs)
    }

    @Test
    fun chromaKeyEstimator_identifiesRelativeKeysAndPenalizesClashes() {
        // Synthesize a clean C major triad progression (C4, E4, G4, B4, D5) -> Camelot 8B (19)
        val cMaj = renderChord(doubleArrayOf(261.63, 329.63, 392.00, 523.25), seconds = 8.0)
        // Synthesize A minor triad (A3, C4, E4, A4) -> Camelot 8A (7), relative minor of C major!
        val aMin = renderChord(doubleArrayOf(220.00, 261.63, 329.63, 440.00), seconds = 8.0)
        // Synthesize F# major triad (F#3, A#3, C#4, F#4) -> tritone clash with C major!
        val fSharpMaj = renderChord(doubleArrayOf(185.00, 233.08, 277.18, 369.99), seconds = 8.0)

        val aC = TrackContextStreamAnalyzer.analyze(cMaj, cMaj, sampleRate)!!
        val aAm = TrackContextStreamAnalyzer.analyze(aMin, aMin, sampleRate)!!
        val aFs = TrackContextStreamAnalyzer.analyze(fSharpMaj, fSharpMaj, sampleRate)!!

        val relCompat =
            ChromaKeyEstimator.harmonicCompatibility(
                aC.camelotKey, aC.keyConfidence, aC.chroma12,
                aAm.camelotKey, aAm.keyConfidence, aAm.chroma12,
            )
        val clashCompat =
            ChromaKeyEstimator.harmonicCompatibility(
                aC.camelotKey, aC.keyConfidence, aC.chroma12,
                aFs.camelotKey, aFs.keyConfidence, aFs.chroma12,
            )
        assertTrue(
            "Expected C major (${ChromaKeyEstimator.camelotLabel(aC.camelotKey)}) + A minor (${ChromaKeyEstimator.camelotLabel(aAm.camelotKey)}) compatibility ($relCompat) >> tritone clash ($clashCompat)",
            relCompat >= 0.75f && clashCompat <= 0.35f,
        )
    }

    @Test
    fun naturalFadeOutSlope_distinguishesFadeOutFromSteadyEnding() {
        val seconds = 20.0
        val n = (seconds * sampleRate).toInt()
        val fadeTrack = FloatArray(n)
        val steadyTrack = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            val tone = 0.5 * sin(2.0 * PI * 440.0 * t) + 0.25 * sin(2.0 * PI * 220.0 * t)
            steadyTrack[i] = tone.toFloat()
            // Fade out linearly in dB at -1.2 dB/s over the final 15 seconds (t = 5..20 s)
            val gainDb = if (t > 5.0) -1.2 * (t - 5.0) else 0.0
            val gainLin = Math.pow(10.0, gainDb / 20.0)
            fadeTrack[i] = (tone * gainLin).toFloat()
        }

        val fadeAnalysis = TrackContextStreamAnalyzer.analyze(fadeTrack, fadeTrack, sampleRate, isTail = true)!!
        val steadyAnalysis = TrackContextStreamAnalyzer.analyze(steadyTrack, steadyTrack, sampleRate, isTail = true)!!

        assertTrue(
            "Expected fade slope around -1.2 dB/s, got ${fadeAnalysis.naturalFadeSlopeDb}",
            fadeAnalysis.naturalFadeSlopeDb in -1.6f..-0.8f,
        )
        assertTrue(
            "Expected steady slope near 0 dB/s, got ${steadyAnalysis.naturalFadeSlopeDb}",
            abs(steadyAnalysis.naturalFadeSlopeDb) < 0.15f,
        )
    }

    @Test
    fun hybridVad_withSyncedLyrics_detectsUntranscribedAdLibsAndAppliesSkipRanges() {
        // 20 s stereo track with centered syllabic vocal continuing from 0..12 s,
        // even though LRC lyrics stop at 6.5 s (simulating untranscribed outro ad-libs!).
        val seconds = 20.0
        val n = (seconds * sampleRate).toInt()
        val left = FloatArray(n)
        val right = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            val padL = 0.10 * sin(2.0 * PI * 130.81 * t)
            val padR = 0.10 * sin(2.0 * PI * 196.00 * t)
            var l = padL
            var r = padR
            if (t in 1.0..12.0) {
                val syllable = 0.55 + 0.45 * sin(2.0 * PI * 4.6 * t)
                val vox =
                    syllable * (
                        0.32 * sin(2.0 * PI * 330.0 * t) +
                            0.26 * sin(2.0 * PI * 660.0 * t) +
                            0.22 * sin(2.0 * PI * 990.0 * t) +
                            0.16 * sin(2.0 * PI * 1320.0 * t)
                        )
                l += vox
                r += vox
            }
            left[i] = l.toFloat()
            right[i] = r.toFloat()
        }

        // Lyrics end at 6.5 s + SponsorBlock outro skip range at 16..20 s
        val prior =
            LyricsVocalPrior.parse(
                lyricsText = "[00:02.00] Last transcribed line",
                durationMs = 20_000L,
                skipRanges = listOf(16_000L..20_000L),
            )
        val tail = TrackContextStreamAnalyzer.analyze(left, right, sampleRate, windowStartMs = 0L, isTail = true, vocalPrior = prior)!!
        assertNotNull(tail.lastVocalEndMs)
        assertTrue(
            "Expected acoustic outro ad-libs to extend lastVocalEndMs past LRC (6.5s) to ~12s, got ${tail.lastVocalEndMs}",
            tail.lastVocalEndMs!! >= 10_500L,
        )
        assertEquals("Expected SponsorBlock outro skipRange to pull tailQuietStartMs to 16_000 ms", 16_000L, tail.tailQuietStartMs)

        // Head test with SponsorBlock intro skip range 0..3_500 ms
        val headPrior =
            LyricsVocalPrior.parse(
                lyricsText = "[00:08.00] First verse",
                durationMs = 20_000L,
                skipRanges = listOf(0L..3_500L),
            )
        val head = TrackContextStreamAnalyzer.analyze(left, right, sampleRate, windowStartMs = 0L, isTail = false, vocalPrior = headPrior)!!
        assertTrue(
            "Expected SponsorBlock intro skipRange to advance firstAudibleMs >= 3_500 ms, got ${head.firstAudibleMs}",
            head.firstAudibleMs >= 3_500L,
        )
    }

    @Test
    fun hpss_separatesPercussiveDrumsFromHarmonicPad() {
        val drums = DrumMachine(bpm = 122.0, offsetSec = 0.2, seconds = 12.0, seed = 5).render()
        val pad = renderChord(doubleArrayOf(220.0, 261.63, 329.63, 440.0), seconds = 12.0)

        val drumAnalysis = TrackContextStreamAnalyzer.analyze(drums, drums, sampleRate)!!
        val padAnalysis = TrackContextStreamAnalyzer.analyze(pad, pad, sampleRate)!!

        val drumPerc = meanCurve(drumAnalysis.percCurve)
        val padPerc = meanCurve(padAnalysis.percCurve)
        assertTrue(
            "Expected drums percussive ratio ($drumPerc) significantly higher than sustained pad ($padPerc)",
            drumPerc > padPerc + 0.20f,
        )
    }

    private fun renderChord(freqs: DoubleArray, seconds: Double): FloatArray {
        val n = (seconds * sampleRate).toInt()
        val out = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            var s = 0.0
            for (f in freqs) s += sin(2.0 * PI * f * t)
            out[i] = (0.18 * s).toFloat()
        }
        return out
    }

    private fun meanCurve(curve: ByteArray): Float {
        if (curve.isEmpty()) return 0f
        var sum = 0f
        for (b in curve) sum += (b.toInt() and 0xFF) / 255f
        return sum / curve.size
    }

    private inline fun addHit(
        left: FloatArray,
        right: FloatArray,
        tSec: Double,
        lengthSec: Double,
        gen: (Double) -> Pair<Double, Double>,
    ) {
        val start = (tSec * sampleRate).roundToInt()
        val count = (lengthSec * sampleRate).toInt()
        for (i in 0 until count) {
            val idx = start + i
            if (idx !in left.indices) break
            val (l, r) = gen(i.toDouble() / sampleRate)
            left[idx] += l.toFloat()
            right[idx] += r.toFloat()
        }
    }
}
