/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.test.platform.app.InstrumentationRegistry
import app.vibra.dj.analysis.BeatGrid
import app.vibra.dj.analysis.TrackContextStreamAnalyzer
import app.vibra.dj.dsp.DjDeckDspProcessor
import app.vibra.dj.dsp.SharedTransitionBus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * On-emulator ART + Media3 benchmark for Smart Crossfade / Auto DJ P0 upgrades:
 * 1. End-to-end streaming PCM analysis (`TrackContextStreamAnalyzer`) + P0 planning + real dual-deck
 *    `DjDeckDspProcessor` rendering & loudness stability across 6 musical scenarios.
 * 2. 180-pair ART planning latency (p50/p95/p99/max) and quality matrix (60 pairs x 3 styles).
 * 3. Live dual-ExoPlayer + `DjDeckDspProcessor` AudioTrack transition playback on the emulator.
 *
 * Writes a report to logcat (`VibraDjBench`) and `files/dj-p0-benchmark.txt`.
 */
class DjTransitionEmulatorBenchmark {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var playerThread: HandlerThread
    private lateinit var playerHandler: Handler
    private val report = StringBuilder()

    @Before
    fun setUp() {
        playerThread = HandlerThread("dj-p0-bench").apply { start() }
        playerHandler = Handler(playerThread.looper)
    }

    @After
    fun tearDown() {
        playerThread.quitSafely()
        val text = report.toString()
        File(context.filesDir, "dj-p0-benchmark.txt").writeText(text)
        text.lines().forEach { if (it.isNotBlank()) Log.i(TAG, it) }
    }

    @Test
    fun runFullP0EmulatorBenchmark() {
        log("=== VIBRA Smart Crossfade P0 Emulator Benchmark ===")
        log("device=${Build.MODEL} abi=${Build.SUPPORTED_ABIS.firstOrNull()} sdk=${Build.VERSION.SDK_INT}")

        benchmarkEndToEndAudioAndDsp()
        benchmark180PairArtLatencyAndQuality()
        benchmarkLiveDualExoPlayerTransition()

        log("=== BENCHMARK COMPLETE ===")
    }

    // -------------------------------------------------------------------------
    // Part 1: End-to-End Streaming Analysis + P0 Planning + Dual-Deck DSP
    // -------------------------------------------------------------------------

    private fun benchmarkEndToEndAudioAndDsp() {
        log("")
        log("--- Part 1: End-to-End Streaming Analysis + P0 Plan + Dual-Deck DSP (48 kHz ART) ---")

        val sr = 48_000
        val winSec = 18.0
        val frames = (winSec * sr).toInt()

        data class SynthSpec(
            val label: String,
            val bpmOut: Double?,
            val bpmIn: Double?,
            val keyOutFreq: Double,
            val keyInFreq: Double,
            val fadeOutDbPerSec: Double,
            val percussive: Boolean,
            val rubato: Boolean,
            val style: AutoDjStyle,
        )

        val specs = listOf(
            SynthSpec("Club 124->126 (DYNAMIC)", 124.0, 126.0, 220.0, 329.63, 0.0, percussive = true, rubato = false, style = AutoDjStyle.DYNAMIC),
            SynthSpec("Pop Vocal+Pocket (DYNAMIC)", 120.0, 120.0, 261.63, 261.63, 0.0, percussive = true, rubato = false, style = AutoDjStyle.DYNAMIC),
            SynthSpec("Studio Fade Ballad (SMOOTH)", null, null, 220.0, 261.63, -1.25, percussive = false, rubato = false, style = AutoDjStyle.SMOOTH),
            SynthSpec("Ambient Pad (SMOOTH)", null, null, 220.0, 329.63, 0.0, percussive = false, rubato = false, style = AutoDjStyle.SMOOTH),
            SynthSpec("Live Rubato Clash (DYNAMIC)", 76.0, 114.0, 261.63, 369.99, 0.0, percussive = false, rubato = true, style = AutoDjStyle.DYNAMIC),
            SynthSpec("BPM+Key Clash 130->92 (IMPACT)", 130.0, 92.0, 261.63, 369.99, 0.0, percussive = true, rubato = false, style = AutoDjStyle.IMPACT),
        )

        // Warm up ART JIT on analyzer + DSP before timing Part 1.
        run {
            val (wL, wR) = synthesizeStereoTrack(sr, 4 * sr, bpm = 120.0, rootHz = 220.0, percussive = true, rubato = false, fadeOutDbPerSec = 0.0)
            val warmAn = TrackContextStreamAnalyzer(sr, 0L, isTail = false, expectedWindowMs = 4_000L).apply {
                feedStereo(wL, wR, 4 * sr)
            }.finish(true)
            val warmPlan = DjTransitionPlanner.plan(180_000L, 180_000L, 8_000L, warmAn, warmAn, AutoDjStyle.DYNAMIC)
            if (warmPlan != null) renderDualDeckDsp(warmPlan, wL, wR, wL, wR, 2 * sr, sr)
        }

        for (spec in specs) {
            val (outL, outR) = synthesizeStereoTrack(
                sr = sr,
                frames = frames,
                bpm = spec.bpmOut,
                rootHz = spec.keyOutFreq,
                percussive = spec.percussive,
                rubato = spec.rubato,
                fadeOutDbPerSec = spec.fadeOutDbPerSec,
                vocalUntilSec = if (spec.label.startsWith("Pop")) 7.0 else if (spec.percussive) 4.0 else 0.0,
            )
            val (inL, inR) = synthesizeStereoTrack(
                sr = sr,
                frames = frames,
                bpm = spec.bpmIn,
                rootHz = spec.keyInFreq,
                percussive = spec.percussive,
                rubato = spec.rubato,
                fadeOutDbPerSec = 0.0,
                vocalFromSec = if (spec.label.startsWith("Pop")) 10.0 else if (spec.percussive) 14.0 else 18.0,
            )

            val analyzeStartNs = System.nanoTime()
            val outAnalyzer = TrackContextStreamAnalyzer(sr, windowStartMs = 162_000L, isTail = true, expectedWindowMs = (winSec * 1000).toLong())
            outAnalyzer.feedStereo(outL, outR, frames)
            val outAnalysis = outAnalyzer.finish(isCompleteWindow = true)
            val inAnalyzer = TrackContextStreamAnalyzer(sr, windowStartMs = 0L, isTail = false, expectedWindowMs = (winSec * 1000).toLong())
            inAnalyzer.feedStereo(inL, inR, frames)
            val inAnalysis = inAnalyzer.finish(isCompleteWindow = true)
            val analyzeMs = (System.nanoTime() - analyzeStartNs) / 1e6

            assertNotNull("Out analysis must succeed for ${spec.label}", outAnalysis)
            assertNotNull("In analysis must succeed for ${spec.label}", inAnalysis)

            val planStartNs = System.nanoTime()
            val plan = DjTransitionPlanner.plan(
                outgoingDurationMs = 180_000L,
                incomingDurationMs = 190_000L,
                requestedDurationMs = 8_000L,
                outgoing = outAnalysis,
                incoming = inAnalysis,
                style = spec.style,
            )
            val planMs = (System.nanoTime() - planStartNs) / 1e6
            assertNotNull("Plan must succeed for ${spec.label}", plan)
            plan!!

            // Render 6.0 s through two real DjDeckDspProcessors + SharedTransitionBus on Android ART.
            val renderFrames = 6 * sr
            val dspResult = renderDualDeckDsp(plan, outL, outR, inL, inR, renderFrames, sr)
            val realtimeFactor = (6_000.0 / dspResult.elapsedMs.coerceAtLeast(0.1))

            log(
                String.format(
                    Locale.US,
                    "%-30s | analyze=%5.1fms plan=%4.2fms cands=%2d | %-22s tier=%-20s conf=%.2f sim=%.2f mix=%5dms overlap=%dms | dsp=%4.1fms (%.0fx RT) rmsDelta=%.1fdB",
                    spec.label,
                    analyzeMs,
                    planMs,
                    plan.candidatesEvaluated,
                    plan.archetype.name,
                    plan.reliabilityTier.name,
                    plan.confidenceScore,
                    plan.simulationScore,
                    plan.mixDurationMs,
                    plan.vocalOverlapMs,
                    dspResult.elapsedMs,
                    realtimeFactor,
                    dspResult.rmsSwingDb,
                ),
            )
            assertTrue("DSP throughput must exceed 6x realtime on debuggable emulator (got %.1fx)".format(realtimeFactor), realtimeFactor >= 6.0)
        }
    }

    // -------------------------------------------------------------------------
    // Part 2: 180-Pair ART Latency & Quality Matrix (60 pairs x 3 styles)
    // -------------------------------------------------------------------------

    private fun benchmark180PairArtLatencyAndQuality() {
        log("")
        log("--- Part 2: 180-Pair ART Latency & Quality Matrix (60 pairs x 3 styles) ---")

        data class PairCase(
            val kind: String,
            val outDurMs: Long,
            val inDurMs: Long?,
            val outAnalysis: TrackWindowAnalysis?,
            val inAnalysis: TrackWindowAnalysis?,
        )

        val bpms = doubleArrayOf(92.0, 106.0, 118.0, 122.0, 124.0, 126.0, 128.0, 138.0)
        val keys = intArrayOf(7, 8, 19, 13, 2, -1)
        val cases = ArrayList<PairCase>(70)

        for (i in 0 until 70) {
            val outBpm = bpms[i % bpms.size]
            val inBpm = bpms[(i * 3 + 1) % bpms.size]
            val outKey = keys[i % keys.size]
            val inKey = keys[(i * 2 + 1) % keys.size]
            val outDur = 180_000L + (i % 5) * 20_000L
            val inDur = if (i % 15 == 14) 14_000L else 190_000L + (i % 4) * 15_000L
            val curveStart = (outDur - 45_000L).coerceAtLeast(0L)

            val kind =
                when (i % 12) {
                    0 -> "ambient"
                    1 -> "fade_ballad"
                    2 -> "rubato_live"
                    3 -> "vocal_pocket"
                    4 -> "truncated"
                    5 -> "cold_fallback"
                    6 -> "bassless_intro"
                    7 -> "buildup_drop"
                    8, 9 -> "club_sync"
                    else -> "pop_vocal"
                }

            val outAnalysis =
                if (kind == "cold_fallback") {
                    null
                } else {
                    val outGrid =
                        when (kind) {
                            "ambient", "fade_ballad" -> null
                            "rubato_live" -> syntheticGrid(76.0, curveStart / 1000.0, 42, confidence = 0.20, jitterMs = 23.0)
                            "club_sync", "bassless_intro", "buildup_drop" -> syntheticGrid(124.0, curveStart / 1000.0, 96)
                            else -> syntheticGrid(outBpm, curveStart / 1000.0, 90)
                        }
                    val perc =
                        when (kind) {
                            "ambient" -> 0.16f
                            "rubato_live" -> 0.17f
                            "fade_ballad" -> 0.24f
                            else -> 0.64f
                        }
                    val vocalRanges =
                        when (kind) {
                            "vocal_pocket" -> listOf(
                                Triple(curveStart, outDur - 18_000L, 0.86f),
                                Triple(outDur - 6_500L, outDur - 5_000L, 0.56f),
                            )
                            "ambient", "club_sync", "bassless_intro", "buildup_drop" -> listOf(Triple(curveStart, curveStart + 10_000L, 0.82f))
                            else -> listOf(Triple(curveStart, outDur - (6_000L + (i % 4) * 3_500L), 0.84f))
                        }
                    val resolvedKey = if (kind in setOf("ambient", "club_sync", "bassless_intro", "buildup_drop")) 7 else outKey
                    val outEnergy =
                        if (kind == "buildup_drop") {
                            ByteArray(90) { b ->
                                val v = if (b < 40) 0.50f else (0.42f + 0.44f * ((b - 40) / 49f)).coerceIn(0f, 1f)
                                (v * 255f).toInt().toByte()
                            }
                        } else {
                            constantCurve(90, if (kind == "ambient") 0.50f else 0.78f)
                        }
                    val outBass =
                        when (kind) {
                            "ambient", "fade_ballad" -> constantCurve(90, 0.25f)
                            else -> constantCurve(90, 0.80f)
                        }
                    TrackWindowAnalysis(
                        beatGrid = outGrid,
                        lastVocalEndMs = vocalRanges.lastOrNull()?.second,
                        naturalFadeSlopeDb = if (kind == "fade_ballad") -1.15f else -0.15f,
                        camelotKey = resolvedKey,
                        keyConfidence = if (resolvedKey >= 0) 0.82f else 0f,
                        energyCurve = outEnergy,
                        vocalCurve = curveFromRanges(90, curveStart, ranges = vocalRanges),
                        percCurve = constantCurve(90, perc),
                        bassCurve = outBass,
                        curveStartMs = curveStart,
                        isCompleteWindow = kind != "truncated",
                    )
                }

            val inAnalysis =
                if (kind == "cold_fallback") {
                    null
                } else {
                    val inGrid =
                        when (kind) {
                            "ambient", "fade_ballad" -> null
                            "rubato_live" -> syntheticGrid(114.0, 0.0, 40, confidence = 0.21, jitterMs = 22.0)
                            "club_sync", "bassless_intro", "buildup_drop" -> syntheticGrid(126.0, 0.0, 90)
                            else -> syntheticGrid(inBpm, 0.0, 80)
                        }
                    val perc =
                        when (kind) {
                            "ambient" -> 0.16f
                            "rubato_live" -> 0.18f
                            "fade_ballad" -> 0.28f
                            else -> 0.64f
                        }
                    val inVocalStart =
                        when (kind) {
                            "ambient", "club_sync", "bassless_intro", "buildup_drop" -> 28_000L
                            else -> (4_500L + (i % 4) * 3_500L).coerceAtMost(inDur - 2_000L)
                        }
                    val resolvedKey = if (kind == "ambient") 19 else if (kind in setOf("club_sync", "bassless_intro", "buildup_drop")) 8 else inKey
                    val inBass =
                        when (kind) {
                            "bassless_intro" -> curveFromRanges(80, 0L, baseValue = 0.12f, ranges = listOf(Triple(14_000L, 40_000L, 0.84f)))
                            "buildup_drop" -> curveFromRanges(80, 0L, baseValue = 0.20f, ranges = listOf(Triple(10_000L, 40_000L, 0.88f)))
                            "ambient", "fade_ballad" -> constantCurve(80, 0.26f)
                            else -> constantCurve(80, 0.78f)
                        }
                    TrackWindowAnalysis(
                        beatGrid = inGrid,
                        firstAudibleMs = 0L,
                        inVocalEntryMs = inVocalStart,
                        inFullDropMs = if (kind in setOf("club_sync", "pop_vocal", "vocal_pocket", "buildup_drop") && inDur >= 60_000L) 10_000L else null,
                        camelotKey = resolvedKey,
                        keyConfidence = if (resolvedKey >= 0) 0.82f else 0f,
                        energyCurve = curveFromRanges(80, 0L, baseValue = if (kind == "ambient") 0.52f else 0.80f, ranges = listOf(Triple(0L, 10_000L, if (kind == "bassless_intro") 0.65f else 0.42f))),
                        vocalCurve = curveFromRanges(80, 0L, ranges = listOf(Triple(inVocalStart, 40_000L, 0.85f))),
                        percCurve = constantCurve(80, perc),
                        bassCurve = inBass,
                        curveStartMs = 0L,
                        isCompleteWindow = true,
                    )
                }

            cases.add(PairCase(kind, outDur, inDur, outAnalysis, inAnalysis))
        }

        // ART JIT warmup (30 transitions).
        for (w in 0 until 10) {
            val c = cases[w]
            for (s in AutoDjStyle.entries) {
                DjTransitionPlanner.plan(c.outDurMs, c.inDurMs, 8_000L, c.outAnalysis, c.inAnalysis, s)
            }
        }

        val latenciesMs = DoubleArray(cases.size * AutoDjStyle.entries.size)
        var idx = 0
        var totalCandidates = 0
        var richCount = 0
        var zeroOverlapRich = 0
        var pocketUsedCount = 0
        var rubatoTotal = 0
        var rubatoSafeDowngraded = 0
        var truncatedTotal = 0
        var truncatedSafeCapped = 0
        val tierCounts = IntArray(ReliabilityTier.entries.size)
        val bassModeCounts = IntArray(BassSwapMode.entries.size)
        var multiBarPhraseCount = 0
        val styleSimSum = DoubleArray(AutoDjStyle.entries.size)
        val styleMixSum = LongArray(AutoDjStyle.entries.size)
        val styleCounts = IntArray(AutoDjStyle.entries.size)

        for (c in cases) {
            for (style in AutoDjStyle.entries) {
                val t0 = System.nanoTime()
                val plan = DjTransitionPlanner.plan(c.outDurMs, c.inDurMs, 8_000L, c.outAnalysis, c.inAnalysis, style)!!
                val dtMs = (System.nanoTime() - t0) / 1e6
                latenciesMs[idx++] = dtMs

                totalCandidates += plan.candidatesEvaluated
                tierCounts[plan.reliabilityTier.ordinal]++
                plan.bassSwapProfile?.let { bassModeCounts[it.mode.ordinal]++ }
                if (plan.phraseLengthBars >= 8) multiBarPhraseCount++
                styleSimSum[style.ordinal] += plan.simulationScore.toDouble()
                styleMixSum[style.ordinal] += plan.mixDurationMs
                styleCounts[style.ordinal]++
                if (plan.vocalPocketUsed) pocketUsedCount++

                if (c.outAnalysis != null && c.inAnalysis != null) {
                    richCount++
                    if (plan.vocalOverlapMs == 0L) zeroOverlapRich++
                }
                if (c.kind == "rubato_live") {
                    rubatoTotal++
                    if (plan.reliabilityTier == ReliabilityTier.NATURAL_CLEAN_FADE &&
                        !plan.beatMatched && !plan.useEchoOut && !plan.useVinylBrake && !plan.useOutroLoop
                    ) {
                        rubatoSafeDowngraded++
                    }
                }
                if (c.kind == "truncated") {
                    truncatedTotal++
                    if (plan.mixDurationMs <= 12_000L && plan.archetype != TransitionArchetype.LONG_CLUB_BLEND) {
                        truncatedSafeCapped++
                    }
                }
            }
        }

        val sorted = latenciesMs.sortedArray()
        val p50 = sorted[(sorted.size * 50) / 100]
        val p95 = sorted[(sorted.size * 95) / 100]
        val p99 = sorted[(sorted.size * 99) / 100]
        val maxMs = sorted.last()
        val meanMs = latenciesMs.average()
        val meanCands = totalCandidates.toDouble() / latenciesMs.size
        val zeroOverlapPct = 100.0 * zeroOverlapRich / richCount.coerceAtLeast(1)

        log(
            String.format(
                Locale.US,
                "ART planning latency (N=%d): mean=%.2fms p50=%.2fms p95=%.2fms p99=%.2fms max=%.2fms | meanCands=%.1f",
                latenciesMs.size, meanMs, p50, p95, p99, maxMs, meanCands,
            ),
        )
        log(
            String.format(
                Locale.US,
                "Quality KPIs: zeroVocalOverlap=%.1f%% (%d/%d) | vocalPocketUsed=%d | rubatoSafe=%d/%d | truncatedSafe=%d/%d",
                zeroOverlapPct, zeroOverlapRich, richCount, pocketUsedCount,
                rubatoSafeDowngraded, rubatoTotal, truncatedSafeCapped, truncatedTotal,
            ),
        )
        log(
            "Reliability tiers: " + ReliabilityTier.entries.joinToString(" | ") { t ->
                "${t.name}=${tierCounts[t.ordinal]}"
            },
        )
        log(
            "P1 BassSwap modes: " + BassSwapMode.entries.joinToString(" | ") { m ->
                "${m.name}=${bassModeCounts[m.ordinal]}"
            } + " | multiBarPhrases(>=8)=${multiBarPhraseCount}",
        )
        for (style in AutoDjStyle.entries) {
            val n = styleCounts[style.ordinal].coerceAtLeast(1)
            log(
                String.format(
                    Locale.US,
                    "Style %-7s: meanSimScore=%.3f meanMixDuration=%dms",
                    style.name,
                    styleSimSum[style.ordinal] / n,
                    styleMixSum[style.ordinal] / n,
                ),
            )
        }

        assertTrue("ART p95 planning latency should be < 25 ms (got %.2f ms)".format(p95), p95 < 25.0)
        assertTrue("Zero vocal overlap rate should be >= 92%% (got %.1f%%)".format(zeroOverlapPct), zeroOverlapPct >= 92.0)
        assertEquals("100% of rubato/live pairs must downgrade safely", rubatoTotal, rubatoSafeDowngraded)
        assertEquals("100% of truncated windows must be capped safely", truncatedTotal, truncatedSafeCapped)
    }

    // -------------------------------------------------------------------------
    // Part 3: Live Dual-ExoPlayer + DjDeckDspProcessor AudioTrack Run
    // -------------------------------------------------------------------------

    @OptIn(UnstableApi::class)
    private fun benchmarkLiveDualExoPlayerTransition() {
        log("")
        log("--- Part 3: Live Dual-ExoPlayer + DjDeckDspProcessor AudioTrack Playback ---")

        val sr = 48_000
        val trackSec = 24.0
        val frames = (trackSec * sr).toInt()
        val (aL, aR) = synthesizeStereoTrack(sr, frames, bpm = 124.0, rootHz = 220.0, percussive = true, rubato = false, fadeOutDbPerSec = 0.0, vocalUntilSec = 8.0)
        val (bL, bR) = synthesizeStereoTrack(sr, frames, bpm = 126.0, rootHz = 329.63, percussive = true, rubato = false, fadeOutDbPerSec = 0.0, vocalFromSec = 16.0)

        val wavA = writeStereoWav("bench_out_124", aL, aR, sr)
        val wavB = writeStereoWav("bench_in_126", bL, bR, sr)

        val outAn = TrackContextStreamAnalyzer(sr, windowStartMs = 0L, isTail = true, expectedWindowMs = 24_000L).apply {
            feedStereo(aL, aR, frames)
        }.finish(true)!!
        val inAn = TrackContextStreamAnalyzer(sr, windowStartMs = 0L, isTail = false, expectedWindowMs = 24_000L).apply {
            feedStereo(bL, bR, frames)
        }.finish(true)!!

        val plan = DjTransitionPlanner.plan(
            outgoingDurationMs = 24_000L,
            incomingDurationMs = 24_000L,
            requestedDurationMs = 6_000L,
            outgoing = outAn,
            incoming = inAn,
            style = AutoDjStyle.DYNAMIC,
        )!!

        val bus = SharedTransitionBus()
        bus.compensationActive = true
        val dspA = DjDeckDspProcessor(deckIndex = 0, bus = bus)
        val dspB = DjDeckDspProcessor(deckIndex = 1, bus = bus)

        val playerA = onPlayer { buildExoPlayerWithDsp(wavA, dspA) }
        val playerB = onPlayer { buildExoPlayerWithDsp(wavB, dspB) }

        try {
            waitUntil(8_000L) {
                onPlayer { playerA.playbackState == Player.STATE_READY && playerB.playbackState == Player.STATE_READY }
            }

            val mixMs = plan.mixDurationMs.coerceIn(3_000L, 6_000L)
            val startPosA = (plan.outStartMs).coerceIn(0L, 14_000L)
            val startPosB = (plan.inStartMs).coerceIn(0L, 8_000L)
            onPlayer {
                playerA.seekTo(startPosA)
                playerB.seekTo(startPosB)
                playerA.playbackParameters = PlaybackParameters(plan.outgoingTargetSpeed, 1f)
                playerB.playbackParameters = PlaybackParameters(plan.initialIncomingSpeed, 1f)
                val (pa0, pb0) = DjTransitionPlanner.evaluateDspFrame(plan, 0f, 1f, 1f)
                dspA.setParams(pa0)
                dspB.setParams(pb0)
                playerA.play()
                playerB.play()
            }

            val tickTimesUs = ArrayList<Double>(350)
            val tStartMs = SystemClock.elapsedRealtime()
            var errors = 0
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - tStartMs
                if (elapsed >= mixMs) break
                val p = (elapsed.toFloat() / mixMs.toFloat()).coerceIn(0f, 1f)
                val tick0 = System.nanoTime()
                val (pa, pb) = DjTransitionPlanner.evaluateDspFrame(plan, p, 1f, 1f)
                val outSpd = DjTransitionPlanner.outgoingSpeedAtProgress(plan, p)
                val inSpd = DjTransitionPlanner.incomingSpeedAtProgress(plan, p)
                dspA.setParams(pa)
                dspB.setParams(pb)
                tickTimesUs.add((System.nanoTime() - tick0) / 1e3)
                if (tickTimesUs.size % 5 == 0) {
                    onPlayer {
                        if (playerA.playerError != null || playerB.playerError != null) errors++
                        if (abs(playerA.playbackParameters.speed - outSpd) > 0.002f) {
                            playerA.playbackParameters = PlaybackParameters(outSpd, 1f)
                        }
                        if (abs(playerB.playbackParameters.speed - inSpd) > 0.002f) {
                            playerB.playbackParameters = PlaybackParameters(inSpd, 1f)
                        }
                    }
                }
                Thread.sleep(20L)
            }

            val endPosA = onPlayer { playerA.currentPosition }
            val endPosB = onPlayer { playerB.currentPosition }
            val sortedTicks = tickTimesUs.sorted()
            val tickP50Us = sortedTicks[sortedTicks.size / 2]
            val tickP95Us = sortedTicks[(sortedTicks.size * 95) / 100]

            log(
                String.format(
                    Locale.US,
                    "Live Dual-ExoPlayer (%s, mix=%dms): ticks=%d tickP50=%.1fus tickP95=%.1fus | posA=%d->%dms posB=%d->%dms errors=%d",
                    plan.archetype.name,
                    mixMs,
                    tickTimesUs.size,
                    tickP50Us,
                    tickP95Us,
                    startPosA,
                    endPosA,
                    startPosB,
                    endPosB,
                    errors,
                ),
            )
            assertEquals("Zero ExoPlayer playback errors expected", 0, errors)
            assertTrue("Deck A must advance during live transition", endPosA > startPosA + 1_000L)
            assertTrue("Deck B must advance during live transition", endPosB > startPosB + 1_000L)
            assertTrue("50 Hz DSP frame evaluation p95 must be < 500 us (got %.1f us)".format(tickP95Us), tickP95Us < 500.0)
        } finally {
            onPlayer {
                playerA.release()
                playerB.release()
            }
            wavA.delete()
            wavB.delete()
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private data class DspRenderMetrics(
        val elapsedMs: Double,
        val rmsSwingDb: Double,
    )

    private fun renderDualDeckDsp(
        plan: DjTransitionPlan,
        lA: FloatArray,
        rA: FloatArray,
        lB: FloatArray,
        rB: FloatArray,
        frames: Int,
        sr: Int,
    ): DspRenderMetrics {
        val bus = SharedTransitionBus()
        val baseRms = computeRms(lA, rA, 0, min(sr, frames))
        bus.setTargetBusRms(baseRms.coerceAtLeast(0.05f))
        bus.compensationActive = true

        val dspA = DjDeckDspProcessor(0, bus)
        val dspB = DjDeckDspProcessor(1, bus)
        val fmt = AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_16BIT)
        dspA.configure(fmt)
        dspB.configure(fmt)
        dspA.flush(AudioProcessor.StreamMetadata.DEFAULT)
        dspB.flush(AudioProcessor.StreamMetadata.DEFAULT)

        val block = 1024
        val inBufA = ByteBuffer.allocateDirect(block * 4).order(ByteOrder.LITTLE_ENDIAN)
        val inBufB = ByteBuffer.allocateDirect(block * 4).order(ByteOrder.LITTLE_ENDIAN)
        val sumL = FloatArray(frames)
        val sumR = FloatArray(frames)

        val t0 = System.nanoTime()
        var cursor = 0
        while (cursor < frames) {
            val len = min(block, frames - cursor)
            val p = cursor.toFloat() / frames.toFloat()
            val s = sin(PI * (p / 0.9f).coerceIn(0f, 1f)).toFloat()
            bus.compensationStrength = s * s
            val (pa, pb) = DjTransitionPlanner.evaluateDspFrame(plan, p, 1f, 1f)
            dspA.setParams(pa)
            dspB.setParams(pb)
            inBufA.clear()
            inBufB.clear()
            for (i in 0 until len) {
                inBufA.putShort((lA[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                inBufA.putShort((rA[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                inBufB.putShort((lB[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                inBufB.putShort((rB[cursor + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
            inBufA.flip()
            inBufB.flip()
            dspA.queueInput(inBufA)
            dspB.queueInput(inBufB)
            val outA = dspA.output.order(ByteOrder.LITTLE_ENDIAN)
            val outB = dspB.output.order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until len) {
                val al = if (outA.remaining() >= 4) outA.short / 32768f else 0f
                val ar = if (outA.remaining() >= 2) outA.short / 32768f else 0f
                val bl = if (outB.remaining() >= 4) outB.short / 32768f else 0f
                val br = if (outB.remaining() >= 2) outB.short / 32768f else 0f
                sumL[cursor + i] = (al + bl).coerceIn(-1f, 1f)
                sumR[cursor + i] = (ar + br).coerceIn(-1f, 1f)
            }
            cursor += len
        }
        val elapsedMs = (System.nanoTime() - t0) / 1e6

        // Measure 500 ms windowed RMS swing across the middle 80% of the rendered mix.
        val win = sr / 2
        var minDb = Double.POSITIVE_INFINITY
        var maxDb = Double.NEGATIVE_INFINITY
        var pos = sr / 2
        while (pos + win <= frames - sr / 2) {
            val rms = computeRms(sumL, sumR, pos, win).toDouble().coerceAtLeast(1e-5)
            val db = 20.0 * log10(rms)
            if (db < minDb) minDb = db
            if (db > maxDb) maxDb = db
            pos += win
        }
        val swing = if (minDb.isFinite() && maxDb.isFinite()) maxDb - minDb else 0.0
        return DspRenderMetrics(elapsedMs = elapsedMs, rmsSwingDb = swing)
    }

    private fun computeRms(l: FloatArray, r: FloatArray, start: Int, len: Int): Float {
        if (len <= 0) return 0f
        var acc = 0.0
        for (i in start until min(l.size, start + len)) {
            acc += 0.5 * (l[i] * l[i] + r[i] * r[i])
        }
        return sqrt(acc / len).toFloat()
    }

    private fun synthesizeStereoTrack(
        sr: Int,
        frames: Int,
        bpm: Double?,
        rootHz: Double,
        percussive: Boolean,
        rubato: Boolean,
        fadeOutDbPerSec: Double,
        vocalUntilSec: Double = 0.0,
        vocalFromSec: Double = Double.MAX_VALUE,
    ): Pair<FloatArray, FloatArray> {
        val left = FloatArray(frames)
        val right = FloatArray(frames)
        val periodSec = bpm?.let { 60.0 / it } ?: 0.5
        val totalSec = frames.toDouble() / sr
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val fadeGain =
                if (fadeOutDbPerSec < 0.0 && t > totalSec - 15.0) {
                    10.0.pow((fadeOutDbPerSec * (t - (totalSec - 15.0))) / 20.0)
                } else {
                    1.0
                }
            // Wide stereo harmonic pad/chord (root + 5th + octave, slight L/R detune).
            val chordL = 0.16 * sin(2 * PI * rootHz * t) + 0.10 * sin(2 * PI * rootHz * 1.5 * t)
            val chordR = 0.16 * sin(2 * PI * (rootHz * 1.003) * t) + 0.10 * sin(2 * PI * (rootHz * 1.498) * t)

            // Percussive 4/4 kick + hi-hat transient (jittered when rubato=true).
            var kick = 0.0
            if (percussive || rubato) {
                val warpedT = if (rubato) t + 0.045 * sin(2 * PI * 0.37 * t) else t
                val beatPhase = ((warpedT % periodSec) + periodSec) % periodSec
                if (beatPhase < 0.09) {
                    val env = exp(-beatPhase * (if (percussive) 38.0 else 18.0))
                    val amp = if (percussive) 0.42 else 0.10
                    kick = amp * env * sin(2 * PI * (120.0 - 650.0 * beatPhase).coerceAtLeast(48.0) * beatPhase)
                }
            }

            // Centered syllabic vocal formant (5 Hz syllabic modulation in 650..1950 Hz).
            val hasVocal = t < vocalUntilSec || t >= vocalFromSec
            val vox =
                if (hasVocal) {
                    val syllabic = 0.5 + 0.5 * sin(2 * PI * 5.0 * t)
                    0.22 * syllabic * (sin(2 * PI * 680.0 * t) + 0.5 * sin(2 * PI * 1360.0 * t))
                } else {
                    0.0
                }

            left[f] = ((chordL + kick + vox) * fadeGain).toFloat().coerceIn(-0.98f, 0.98f)
            right[f] = ((chordR + kick + vox) * fadeGain).toFloat().coerceIn(-0.98f, 0.98f)
        }
        return left to right
    }

    @OptIn(UnstableApi::class)
    private fun buildExoPlayerWithDsp(file: File, dsp: DjDeckDspProcessor): ExoPlayer {
        val rf =
            object : DefaultRenderersFactory(context) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean,
                ): AudioSink =
                    DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(false)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .setAudioProcessors(arrayOf(dsp))
                        .build()
            }
        return ExoPlayer.Builder(context, rf)
            .setLooper(playerThread.looper)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                false,
            )
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                prepare()
            }
    }

    private fun writeStereoWav(name: String, l: FloatArray, r: FloatArray, sampleRate: Int): File {
        val file = File(context.cacheDir, "$name.wav")
        val dataBytes = l.size * 4
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(36 + dataBytes)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(2) // stereo
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 4)
        buf.putShort(4)
        buf.putShort(16)
        buf.put("data".toByteArray())
        buf.putInt(dataBytes)
        for (i in l.indices) {
            buf.putShort((l[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            buf.putShort((r[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        }
        FileOutputStream(file).use { it.write(buf.array()) }
        return file
    }

    private fun syntheticGrid(
        bpm: Double,
        startSec: Double,
        beatCount: Int = 60,
        downbeat: Int = 0,
        confidence: Double = 0.85,
        jitterMs: Double = 2.0,
    ): BeatGrid {
        val period = 60.0 / bpm
        val beats = DoubleArray(beatCount) { startSec + it * period }
        return BeatGrid(bpm, startSec, beats, jitterMs, confidence, downbeat)
    }

    private fun constantCurve(size: Int, value: Float): ByteArray =
        ByteArray(size) { (value.coerceIn(0f, 1f) * 255f).toInt().toByte() }

    private fun curveFromRanges(
        size: Int,
        curveStartMs: Long,
        stepMs: Long = 500L,
        baseValue: Float = 0.05f,
        ranges: List<Triple<Long, Long, Float>>,
    ): ByteArray =
        ByteArray(size) { idx ->
            val t = curveStartMs + idx * stepMs
            val v = ranges.lastOrNull { (start, end, _) -> t in start until end }?.third ?: baseValue
            (v.coerceIn(0f, 1f) * 255f).toInt().toByte()
        }

    private fun <T> onPlayer(block: () -> T): T {
        val latch = CountDownLatch(1)
        var result: Result<T>? = null
        playerHandler.post {
            result = runCatching(block)
            latch.countDown()
        }
        check(latch.await(8, TimeUnit.SECONDS)) { "player thread timed out" }
        return result!!.getOrThrow()
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < end) { "condition timed out" }
            Thread.sleep(25L)
        }
    }

    private fun log(line: String) {
        report.append(line).append('\n')
        Log.i(TAG, line)
    }

    private companion object {
        const val TAG = "VibraDjBench"
    }
}
