/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.dj.analysis

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Accuracy of [BeatAnalyzer] on a folder of real WAV files whose names carry their tempo ("… 128 BPM …").
 * Runs only when VIBRA_DJ_DATASET points at such a folder; writes `build/dj-dataset.csv` and
 * `build/dj-dataset.txt`. The audio never leaves the machine and is not part of the repository.
 *
 * Scores follow MIREX: "exact" = within 4 % of the label, "octave" = within 4 % of ×½, ×2, ×⅓ or ×3.
 * "dj" = within 0.5 % (or 0.5 % of an octave): what beat matching really needs.
 */
class BeatDatasetEvaluation {
    @Test
    fun evaluate() {
        val root = System.getenv("VIBRA_DJ_DATASET")?.let(::File)
        assumeTrue("VIBRA_DJ_DATASET not set", root != null && root.isDirectory)
        val skip = Regex("(?i)vocal|acapell|a cappella|snare roll|fx|riser|impact|one.?shot")
        val label = Regex("(?i)(\\d{2,3}(?:[.,]\\d+)?)\\s*bpm")
        val files = root!!.walkTopDown()
            .filter { it.isFile && it.extension.equals("wav", true) && !skip.containsMatchIn(it.path) }
            .mapNotNull { file -> label.find(file.name)?.groupValues?.get(1)?.replace(',', '.')?.toDouble()?.let { file to it } }
            .filter { it.second in 50.0..220.0 }
            .toList()

        val rows = ArrayList<Row>()
        for ((file, bpm) in files) {
            val audio = runCatching { readWavMono(file, maxSeconds = 60.0) }.getOrNull() ?: continue
            if (audio.samples.size < audio.rate * 3) continue
            val started = System.nanoTime()
            val grid = BeatAnalyzer.analyze(audio.samples, audio.rate)
            val elapsedMs = (System.nanoTime() - started) / 1e6
            rows += Row(file, category(file), bpm, grid, audio.samples.size.toDouble() / audio.rate, elapsedMs)
        }

        val csv = StringBuilder("category,label,found,ratio,exact,octave,dj,jitter_ms,confidence,seconds,analysis_ms,file\n")
        for (r in rows) {
            csv.append("${r.category},${r.label},${r.grid?.bpm?.let { "%.3f".format(it) } ?: ""},")
                .append("${r.grid?.let { "%.4f".format(it.bpm / r.label) } ?: ""},${r.exact},${r.octave},${r.dj},")
                .append("${r.grid?.gridJitterMs?.let { "%.1f".format(it) } ?: ""},${r.grid?.confidence?.let { "%.2f".format(it) } ?: ""},")
                .append("${"%.1f".format(r.seconds)},${"%.1f".format(r.elapsedMs)},\"${r.file.relativeTo(root).path}\"\n")
        }
        File("build/dj-dataset.csv").writeText(csv.toString())

        val summary = StringBuilder()
        fun line(name: String, group: List<Row>) {
            if (group.isEmpty()) return
            fun pct(n: Int) = "%5.1f%%".format(100.0 * n / group.size)
            val perMinute = group.sumOf { it.elapsedMs } / (group.sumOf { it.seconds } / 60.0)
            summary.append("%-14s n=%4d exact=%s octave=%s dj=%s  %.0f ms per audio minute\n".format(
                name, group.size, pct(group.count { it.exact }), pct(group.count { it.octave }),
                pct(group.count { it.dj }), perMinute))
        }
        line("ALL", rows)
        rows.groupBy { it.category }.toSortedMap().forEach { (name, group) -> line(name, group) }
        val confident = rows.filter { (it.grid?.confidence ?: 0.0) >= 0.3 }
        line("conf>=0.3", confident)
        File("build/dj-dataset.txt").writeText(summary.toString())
        println(summary)
    }

    private fun category(file: File): String {
        val path = file.path.lowercase()
        return when {
            "full drum" in path || "drum loop" in path -> "drum-loop"
            "top drum" in path || "top loop" in path -> "top-loop"
            "hihat" in path || "hi-hat" in path || "hat loop" in path -> "hihat-loop"
            "melody" in path || "piano" in path || "guitar" in path || "synth" in path || "chord" in path -> "melodic-loop"
            "loop" in path -> "other-loop"
            "drums" in path || "bass" in path || "others" in path || "other)" in path -> "stem"
            else -> "full-track"
        }
    }

    private class Row(val file: File, val category: String, val label: Double, val grid: BeatGrid?, val seconds: Double, val elapsedMs: Double) {
        private val ratio = grid?.let { it.bpm / label }
        val exact = ratio != null && abs(ratio - 1) <= 0.04
        val octave = ratio != null && OCTAVES.any { abs(ratio / it - 1) <= 0.04 }
        val dj = ratio != null && OCTAVES.any { abs(ratio / it - 1) <= 0.005 }
    }

    private class Wav(val samples: FloatArray, val rate: Int)

    /** Minimal RIFF reader: PCM 8/16/24/32-bit and 32-bit float, any channel count, mixed down to mono. */
    private fun readWavMono(file: File, maxSeconds: Double): Wav? {
        RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(12)
            raf.readFully(header)
            if (String(header, 0, 4) != "RIFF" || String(header, 8, 4) != "WAVE") return null
            var format = 0
            var channels = 0
            var rate = 0
            var bits = 0
            while (raf.filePointer + 8 <= raf.length()) {
                val chunk = ByteArray(8)
                raf.readFully(chunk)
                val id = String(chunk, 0, 4)
                val size = ByteBuffer.wrap(chunk, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
                if (id == "fmt ") {
                    val body = ByteArray(size.toInt())
                    raf.readFully(body)
                    val b = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
                    format = b.getShort(0).toInt() and 0xffff
                    channels = b.getShort(2).toInt()
                    rate = b.getInt(4)
                    bits = b.getShort(14).toInt()
                    if (format == 0xFFFE && body.size >= 26) format = b.getShort(24).toInt() and 0xffff
                } else if (id == "data") {
                    if (channels <= 0 || rate <= 0 || bits <= 0) return null
                    val frameBytes = channels * bits / 8
                    val frames = minOf(size / frameBytes, (maxSeconds * rate).toLong(), (raf.length() - raf.filePointer) / frameBytes).toInt()
                    val data = ByteArray(frames * frameBytes)
                    raf.readFully(data)
                    val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                    val out = FloatArray(frames)
                    for (f in 0 until frames) {
                        var sum = 0.0
                        for (c in 0 until channels) {
                            val at = f * frameBytes + c * bits / 8
                            sum += when {
                                format == 3 && bits == 32 -> buffer.getFloat(at).toDouble()
                                bits == 16 -> buffer.getShort(at) / 32768.0
                                bits == 24 -> ((data[at].toInt() and 0xff) or ((data[at + 1].toInt() and 0xff) shl 8) or (data[at + 2].toInt() shl 16)) / 8388608.0
                                bits == 32 -> buffer.getInt(at) / 2147483648.0
                                bits == 8 -> ((data[at].toInt() and 0xff) - 128) / 128.0
                                else -> return null
                            }
                        }
                        out[f] = (sum / channels).toFloat()
                    }
                    return Wav(out, rate)
                } else {
                    raf.seek(raf.filePointer + size + (size and 1))
                }
            }
        }
        return null
    }

    private companion object {
        val OCTAVES = doubleArrayOf(1.0, 0.5, 2.0, 1.0 / 3, 3.0)
    }
}
