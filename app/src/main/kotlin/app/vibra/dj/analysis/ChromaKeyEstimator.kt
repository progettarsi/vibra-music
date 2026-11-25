/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.analysis

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin 12-pitch-class harmonic chroma accumulator & Krumhansl-Schmuckler key classifier.
 *
 * Encodes musical keys onto the **Camelot Wheel** (`0..23`):
 * - `0..11`  -> `1A..12A` (minor keys: `0=1A=Abm/G#m`, ..., `7=8A=Am`, ..., `11=12A=Dbm/C#m`)
 * - `12..23` -> `1B..12B` (major keys: `12=1B=B`, ..., `19=8B=C`, ..., `23=12B=E`)
 * - `-1`     -> unknown / unpitched / percussive-only
 */
class ChromaKeyEstimator(
    private val sampleRate: Double,
    private val fftSize: Int,
) {
    private val binPitchClass: IntArray
    private val minBin: Int
    private val maxBin: Int
    private val chroma = DoubleArray(12)
    private var totalWeight = 0.0

    init {
        val bins = fftSize / 2
        minBin = max(1, (65.0 * fftSize / sampleRate).toInt())
        maxBin = min(bins - 1, (2_000.0 * fftSize / sampleRate).toInt())
        binPitchClass = IntArray(bins) { k ->
            if (k < minBin || k > maxBin) {
                -1
            } else {
                val freq = k * sampleRate / fftSize
                val midi = 69.0 + 12.0 * ln(freq / 440.0) / LN2
                ((midi.roundToInt() % 12) + 12) % 12 // 0 = C, 1 = C#, ..., 9 = A, 11 = B
            }
        }
    }

    /**
     * Accumulates one FFT frame's harmonic energy into the 12-bin pitch-class profile.
     * [magnitudes] holds linear magnitudes for bins `0 until fftSize / 2`;
     * [harmonicWeights] (optional, same length, `0..1`) downweights percussive drum transients.
     */
    fun accumulate(
        magnitudes: FloatArray,
        harmonicWeights: FloatArray? = null,
        frameWeight: Double = 1.0,
    ) {
        if (frameWeight <= 0.0) return
        for (k in minBin..maxBin) {
            val pc = binPitchClass[k]
            if (pc < 0) continue
            val mag = magnitudes[k].toDouble()
            if (mag <= 1e-7) continue
            val hw = harmonicWeights?.get(k)?.toDouble() ?: 1.0
            val energy = mag * mag * hw * frameWeight
            chroma[pc] += energy
            totalWeight += energy
        }
    }

    data class KeyEstimate(
        val camelotKey: Int,
        val confidence: Float,
        val chroma12: ByteArray,
    )

    fun estimate(): KeyEstimate {
        if (totalWeight <= 1e-12) {
            return KeyEstimate(camelotKey = -1, confidence = 0f, chroma12 = ByteArray(12))
        }
        var normSq = 0.0
        for (i in 0 until 12) normSq += chroma[i] * chroma[i]
        val norm = sqrt(normSq)
        if (norm <= 1e-12) {
            return KeyEstimate(camelotKey = -1, confidence = 0f, chroma12 = ByteArray(12))
        }
        val normalized = DoubleArray(12) { chroma[it] / norm }
        val maxVal = normalized.maxOrNull()?.coerceAtLeast(1e-9) ?: 1.0
        val quantized = ByteArray(12) { ((normalized[it] / maxVal) * 255.0).roundToInt().coerceIn(0, 255).toByte() }

        var bestScore = Double.NEGATIVE_INFINITY
        var secondScore = Double.NEGATIVE_INFINITY
        var bestKey = -1

        // Pitch-class tonic 0..11 (C..B) for Major and Minor templates.
        for (tonic in 0 until 12) {
            val majCorr = pearsonCorrelation(normalized, MAJOR_PROFILE, tonic)
            if (majCorr > bestScore) {
                secondScore = bestScore
                bestScore = majCorr
                bestKey = MAJOR_PC_TO_CAMELOT[tonic]
            } else if (majCorr > secondScore) {
                secondScore = majCorr
            }

            val minCorr = pearsonCorrelation(normalized, MINOR_PROFILE, tonic)
            if (minCorr > bestScore) {
                secondScore = bestScore
                bestScore = minCorr
                bestKey = MINOR_PC_TO_CAMELOT[tonic]
            } else if (minCorr > secondScore) {
                secondScore = minCorr
            }
        }

        val margin = (bestScore - secondScore).coerceAtLeast(0.0)
        val confidence =
            if (bestScore <= 0.15) {
                0f
            } else {
                ((bestScore * 0.65) + (margin * 2.2)).toFloat().coerceIn(0f, 1f)
            }

        return KeyEstimate(
            camelotKey = if (confidence >= 0.15f) bestKey else -1,
            confidence = confidence,
            chroma12 = quantized,
        )
    }

    companion object {
        private val LN2 = ln(2.0)

        // Krumhansl-Schmuckler tonal hierarchy templates (indexed from tonic = 0).
        private val MAJOR_PROFILE = doubleArrayOf(
            6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88,
        )
        private val MINOR_PROFILE = doubleArrayOf(
            6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17,
        )

        // Pitch class (0=C, 1=C#, 2=D, 3=Eb, 4=E, 5=F, 6=F#, 7=G, 8=Ab, 9=A, 10=Bb, 11=B) -> Camelot 12..23 (1B..12B)
        // 1B=B(11), 2B=F#(6), 3B=Db(1), 4B=Ab(8), 5B=Eb(3), 6B=Bb(10), 7B=F(5), 8B=C(0), 9B=G(7), 10B=D(2), 11B=A(9), 12B=E(4)
        private val MAJOR_PC_TO_CAMELOT = intArrayOf(
            19, // C  -> 8B (12 + 7)
            14, // C# -> 3B (12 + 2)
            21, // D  -> 10B (12 + 9)
            16, // Eb -> 5B (12 + 4)
            23, // E  -> 12B (12 + 11)
            18, // F  -> 7B (12 + 6)
            13, // F# -> 2B (12 + 1)
            20, // G  -> 9B (12 + 8)
            15, // Ab -> 4B (12 + 3)
            22, // A  -> 11B (12 + 10)
            17, // Bb -> 6B (12 + 5)
            12, // B  -> 1B (12 + 0)
        )

        // Pitch class (0=Cm..11=Bm) -> Camelot 0..11 (1A..12A)
        // 1A=Abm(8), 2A=Ebm(3), 3A=Bbm(10), 4A=Fm(5), 5A=Cm(0), 6A=Gm(7), 7A=Dm(2), 8A=Am(9), 9A=Em(4), 10A=Bm(11), 11A=F#m(6), 12A=C#m(1)
        private val MINOR_PC_TO_CAMELOT = intArrayOf(
            4,  // Cm  -> 5A
            11, // C#m -> 12A
            6,  // Dm  -> 7A
            1,  // Ebm -> 2A
            8,  // Em  -> 9A
            3,  // Fm  -> 4A
            10, // F#m -> 11A
            5,  // Gm  -> 6A
            0,  // Abm -> 1A
            7,  // Am  -> 8A
            2,  // Bbm -> 3A
            9,  // Bm  -> 10A
        )

        private fun pearsonCorrelation(chroma: DoubleArray, template: DoubleArray, tonic: Int): Double {
            var meanX = 0.0
            var meanY = 0.0
            for (i in 0 until 12) {
                meanX += chroma[(tonic + i) % 12]
                meanY += template[i]
            }
            meanX /= 12.0
            meanY /= 12.0
            var num = 0.0
            var denX = 0.0
            var denY = 0.0
            for (i in 0 until 12) {
                val dx = chroma[(tonic + i) % 12] - meanX
                val dy = template[i] - meanY
                num += dx * dy
                denX += dx * dx
                denY += dy * dy
            }
            val den = sqrt(denX * denY)
            return if (den <= 1e-12) 0.0 else num / den
        }

        /**
         * Returns harmonic compatibility in `[0f, 1f]` between outgoing track A and incoming track B,
         * blending discrete Camelot Wheel rules with continuous 12-bin chroma cosine similarity.
         */
        fun harmonicCompatibility(
            keyA: Int,
            confA: Float,
            chromaA: ByteArray,
            keyB: Int,
            confB: Float,
            chromaB: ByteArray,
        ): Float {
            val chromaSim = chromaCosineSimilarity(chromaA, chromaB)
            val validKeys = keyA in 0..23 && keyB in 0..23 && confA >= 0.35f && confB >= 0.35f
            if (!validKeys) {
                return if (chromaSim >= 0f) chromaSim else 0.65f
            }
            val numA = keyA % 12
            val numB = keyB % 12
            val isMajorA = keyA >= 12
            val isMajorB = keyB >= 12
            val circularDist = min((numA - numB + 12) % 12, (numB - numA + 12) % 12)
            val forwardStep = (numB - numA + 12) % 12

            val camelotScore =
                when {
                    keyA == keyB -> 1.00f
                    isMajorA == isMajorB && circularDist == 1 -> 0.90f // ±1 adjacent on Camelot wheel
                    isMajorA != isMajorB && circularDist == 0 -> 0.88f // relative major/minor (e.g. 8A <-> 8B)
                    isMajorA != isMajorB && circularDist == 1 -> 0.72f // diagonal neighbor
                    isMajorA == isMajorB && circularDist == 2 -> 0.58f // whole-tone / energy shift
                    isMajorA == isMajorB && forwardStep == 7 -> 0.55f // +1 semitone energy boost (+7 on wheel)
                    else -> 0.18f // dissonant harmonic clash
                }

            return if (chromaSim >= 0f) {
                (0.78f * camelotScore + 0.22f * chromaSim).coerceIn(0f, 1f)
            } else {
                camelotScore
            }
        }

        fun chromaCosineSimilarity(chromaA: ByteArray, chromaB: ByteArray): Float {
            if (chromaA.size < 12 || chromaB.size < 12) return -1f
            var dot = 0.0
            var normA = 0.0
            var normB = 0.0
            for (i in 0 until 12) {
                val a = (chromaA[i].toInt() and 0xFF).toDouble()
                val b = (chromaB[i].toInt() and 0xFF).toDouble()
                dot += a * b
                normA += a * a
                normB += b * b
            }
            val den = sqrt(normA * normB)
            return if (den <= 1e-9) -1f else (dot / den).toFloat().coerceIn(0f, 1f)
        }

        fun camelotLabel(camelotKey: Int): String {
            if (camelotKey !in 0..23) return "-"
            val num = (camelotKey % 12) + 1
            val letter = if (camelotKey < 12) "A" else "B"
            return "$num$letter"
        }
    }
}
