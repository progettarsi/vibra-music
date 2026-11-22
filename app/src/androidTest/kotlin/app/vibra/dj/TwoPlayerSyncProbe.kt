/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.dj

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Feasibility probe for beat-matched transitions: can two ExoPlayers (the way MusicService already crossfades)
 * be started on a chosen beat and kept there?
 *
 * Measures, from the players' own clocks (AudioTrack timestamps, the best a device exposes without a loopback):
 *  1. how long play() takes to really start audio, and how much that varies;
 *  2. the error when the second player is scheduled to land on a beat of the first;
 *  3. drift over 20 s at the same speed and with a 3 % Sonic time-stretch;
 *  4. whether small speed nudges pull a known offset back within a few ms.
 *
 * Writes a report to logcat (tag VibraDjProbe) and to files/dj-sync-probe.txt. It asserts nothing about the
 * numbers: it is a measurement, run by hand on an emulator or device.
 */
class TwoPlayerSyncProbe {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private val report = StringBuilder()
    private val raw = StringBuilder()

    @Before
    fun setUp() {
        thread = HandlerThread("dj-probe").apply { start() }
        handler = Handler(thread.looper)
    }

    @After
    fun tearDown() {
        thread.quitSafely()
        val text = report.toString()
        File(context.filesDir, "dj-sync-probe.txt").writeText(text)
        File(context.filesDir, "dj-sync-raw.csv").writeText(raw.toString())
        text.lines().forEach { Log.i(TAG, it) }
    }

    @Test
    fun probe() {
        val a = clickTrack("a-120", bpm = 120.0, seconds = 70.0)
        val b = clickTrack("b-120", bpm = 120.0, seconds = 70.0)
        val slow = clickTrack("b-116", bpm = 116.5, seconds = 70.0)
        log("device=${android.os.Build.MODEL} sdk=${android.os.Build.VERSION.SDK_INT}")

        // 1. Start latency, several cold starts.
        val latencies = (1..6).map { startLatency(a) }
        log("start latency ms: ${latencies.joinToString { "%.1f".format(it) }}  mean=%.1f sd=%.1f".format(latencies.average(), sd(latencies)))

        // 2 + 3 + 4. Scheduled start on a beat, then drift and correction, same tempo and stretched.
        scheduledPair(a, b, speedB = 1.0f, label = "same tempo", latencyMs = latencies.average())
        scheduledPair(a, slow, speedB = (120.0 / 116.5).toFloat(), label = "B stretched 116.5->120 (Sonic)", latencyMs = latencies.average())
    }

    /** Time from play() to the moment the clock line says audio started. */
    private fun startLatency(file: File): Double {
        val player = onPlayer { newPlayer(file) }
        waitUntil(5_000) { onPlayer { player.playbackState == Player.STATE_READY } }
        val calledAt = onPlayer {
            player.play()
            SystemClock.elapsedRealtimeNanos() / 1e6
        }
        val clock = clockOf(read(listOf(player), 2_500).map { it.first to it.second[0] })
        onPlayer { player.release() }
        // position = rate * t + intercept reaches 0 at the real start.
        return -clock.intercept / clock.slope - calledAt
    }

    private fun scheduledPair(fileA: File, fileB: File, speedB: Float, label: String, latencyMs: Double) {
        log("--- $label")
        val playerA = onPlayer { newPlayer(fileA) }
        val playerB = onPlayer { newPlayer(fileB).also { it.playbackParameters = PlaybackParameters(speedB, 1f) } }
        waitUntil(5_000) { onPlayer { playerA.playbackState == Player.STATE_READY && playerB.playbackState == Player.STATE_READY } }
        onPlayer { playerA.play() }
        Thread.sleep(1_500)

        // A's clock: position(t) = slope * t + intercept, t in elapsedRealtime ms.
        val clockA = clockOf(read(listOf(playerA), 2_500).map { it.first to it.second[0] })
        // Target: A's beat at 6.0 s (beat 12 of a 120 BPM click from 0) meets B's beat 0 (media time 0).
        val targetAtMs = (6_000.0 - clockA.intercept) / clockA.slope
        val callAt = targetAtMs - latencyMs
        check(callAt > SystemClock.elapsedRealtimeNanos() / 1e6 + 50) { "too late to schedule" }
        while (SystemClock.elapsedRealtimeNanos() / 1e6 < callAt - 3) Thread.sleep(1)
        while (SystemClock.elapsedRealtimeNanos() / 1e6 < callAt) Unit
        onPlayer { playerB.play() }
        Thread.sleep(800)

        // Offset of B's beats against A's, in ms of A time, from both clocks at the window's middle.
        fun offset(windowMs: Long, dump: Boolean = false): Double {
            val readings = read(listOf(playerA, playerB), windowMs)
            if (dump) readings.forEach { raw.append("%.1f,%.0f,%.0f\n".format(it.first, it.second[0], it.second[1])) }
            val a = clockOf(readings.map { it.first to it.second[0] })
            val b = clockOf(readings.map { it.first to it.second[1] })
            val t = (readings.first().first + readings.last().first) / 2
            return (b.slope * t + b.intercept) / speedB - (a.slope * t + a.intercept - 6_000.0)
        }

        val startError = offset(3_000)
        log("start-on-beat error: %.1f ms".format(startError))

        raw.append("# $label speedB=$speedB\n")
        val windows = (1..4).map { offset(5_000, dump = true) }
        log("over 20 s (5 s windows): ${windows.joinToString { "%.1f".format(it) }} ms -> drift %.1f ms/min".format(
            (windows.last() - windows.first()) / 15.0 * 60.0))

        // Correction by nudging B's speed (what a DJ does with the pitch fader), never by seeking. Two passes.
        var current = windows.last()
        for (pass in 1..2) {
            if (abs(current) <= 2.0) break
            val nudge = 0.01f
            val holdMs = abs(current) / nudge
            val direction = if (current > 0) -1 else 1 // B ahead → slow it down
            onPlayer { playerB.playbackParameters = PlaybackParameters(speedB * (1 + direction * nudge), 1f) }
            Thread.sleep(holdMs.toLong())
            onPlayer { playerB.playbackParameters = PlaybackParameters(speedB, 1f) }
            Thread.sleep(300)
            val after = offset(3_000)
            log("nudge pass $pass: %.1f ms, 1%% for %.0f ms -> %.1f ms".format(current, holdMs, after))
            current = after
        }

        onPlayer {
            playerA.release()
            playerB.release()
        }
    }

    /** Polls the players' positions every ~10 ms: (elapsedRealtime ms, positions). */
    private fun read(players: List<ExoPlayer>, durationMs: Long): List<Pair<Double, List<Double>>> {
        val out = ArrayList<Pair<Double, List<Double>>>()
        val end = SystemClock.elapsedRealtime() + durationMs
        while (SystemClock.elapsedRealtime() < end) {
            out += onPlayer { SystemClock.elapsedRealtimeNanos() / 1e6 to players.map { it.currentPosition.toDouble() } }
            Thread.sleep(10)
        }
        return out
    }

    /**
     * A player's clock from its position readings. Where the position moves in steps (the emulator's audio clock
     * ticks every ~250 ms), only the readings right after a step are fresh; a line through those is the clock.
     * Where it moves smoothly every reading is fresh, and this is plain regression.
     */
    private fun clockOf(readings: List<Pair<Double, Double>>): Fit {
        val fresh = ArrayList<Pair<Double, Double>>()
        for (i in 1 until readings.size) {
            if (readings[i].second != readings[i - 1].second) {
                fresh += (readings[i].first + readings[i - 1].first) / 2 to readings[i].second
            }
        }
        return fit(if (fresh.size >= 3) fresh else readings)
    }

    private fun newPlayer(file: File): ExoPlayer =
        ExoPlayer.Builder(context)
            .setLooper(thread.looper)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                false,
            )
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                prepare()
            }

    private class Fit(val slope: Double, val intercept: Double)

    private fun fit(points: List<Pair<Double, Double>>): Fit {
        val mx = points.sumOf { it.first } / points.size
        val my = points.sumOf { it.second } / points.size
        var cov = 0.0
        var vx = 0.0
        for ((x, y) in points) {
            cov += (x - mx) * (y - my)
            vx += (x - mx) * (x - mx)
        }
        val slope = if (vx == 0.0) 0.0 else cov / vx
        return Fit(slope, my - slope * mx)
    }

    private fun sd(values: List<Double>): Double {
        val mean = values.average()
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
    }

    private fun <T> onPlayer(block: () -> T): T {
        val latch = CountDownLatch(1)
        var result: Result<T>? = null
        handler.post {
            result = runCatching(block)
            latch.countDown()
        }
        check(latch.await(5, TimeUnit.SECONDS)) { "player thread stuck" }
        return result!!.getOrThrow()
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < end) { "timed out" }
            Thread.sleep(20)
        }
    }

    private fun log(line: String) {
        report.append(line).append('\n')
        Log.i(TAG, line)
    }

    /** 16-bit mono WAV of short clicks on every beat, first click at 0. */
    private fun clickTrack(name: String, bpm: Double, seconds: Double): File {
        val rate = 44_100
        val samples = ShortArray((seconds * rate).toInt())
        val period = 60.0 / bpm
        var beat = 0
        while (beat * period < seconds) {
            val start = (beat * period * rate).toInt()
            for (i in 0 until 2_000) {
                val index = start + i
                if (index >= samples.size) break
                val t = i.toDouble() / rate
                samples[index] = (12_000 * sin(2 * PI * 1_000 * t) * exp(-t * 60)).toInt().toShort()
            }
            beat++
        }
        val file = File(context.cacheDir, "$name.wav")
        val data = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { data.putShort(it) }
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + samples.size * 2); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2)
            putShort(2); putShort(16)
            put("data".toByteArray()); putInt(samples.size * 2)
        }
        FileOutputStream(file).use {
            it.write(header.array())
            it.write(data.array())
        }
        return file
    }

    private companion object {
        const val TAG = "VibraDjProbe"
    }
}
