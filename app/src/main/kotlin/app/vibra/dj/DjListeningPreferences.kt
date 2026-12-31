/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import androidx.compose.runtime.Immutable
import kotlin.math.abs

/**
 * Coarse acoustic genre bucket derived purely from already-computed audio analysis curves
 * (zero network/metadata dependency) so local listening habits adapt per musical context.
 */
enum class DjAcousticBucket(val key: String) {
    CLUB_ELECTRONIC("club"),
    POP_URBAN("pop_urban"),
    CHILL_ACOUSTIC("chill_acoustic");

    companion object {
        fun fromKey(raw: String?): DjAcousticBucket? =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) }

        fun classify(
            bpm: Double?,
            combinedPerc: Float,
            combinedBass: Float,
        ): DjAcousticBucket {
            if (combinedPerc < 0.22f && combinedBass < 0.34f) return CHILL_ACOUSTIC
            val validBpm = bpm?.takeIf { it.isFinite() && it in 40.0..240.0 }
            if (validBpm != null && validBpm in 114.0..142.0 && combinedPerc >= 0.28f) {
                return CLUB_ELECTRONIC
            }
            return POP_URBAN
        }
    }
}

/** Observed user response to an executed Auto DJ transition. */
enum class DjTransitionOutcome {
    /** Transition finished and the user listened past the initial settling window without skipping/rewinding. */
    COMPLETED,

    /** User skipped or seeked away while the transition was actively mixing. */
    SKIPPED_DURING_MIX,

    /** User skipped to another track within seconds of transition completion (mild hint). */
    SKIPPED_RIGHT_AFTER,

    /** User rewound back to `< 2.5 s` shortly after entering a track whose intro was skipped. */
    INTRO_REWIND,
}

/** Snapshot of an executed transition's characteristics for local preference learning. */
data class DjTransitionObservation(
    val bucket: DjAcousticBucket,
    val mixDurationMs: Long,
    val introSkippedMs: Long,
    val maxSpeedShiftPct: Float,
    val usedClubFx: Boolean,
    val dropAlignedCue: Boolean,
)

/**
 * Conservative, bounded bias snapshot applied by [DjTransitionPlanner] and
 * [TransitionCandidateSimulator] so Auto DJ adapts gently to local listening habits without
 * ever overriding explicit [AutoDjStyle] choices or core safety guarantees.
 */
@Immutable
data class DjPreferenceBias(
    /** `-0.25..+1.0`: positive = listener prefers preserving full intros (rewinds skipped intros). */
    val introProtectionBias: Float = 0f,
    /** `-1.0..+1.0`: negative = prefers tighter mixes, positive = prefers longer blends. */
    val durationBias: Float = 0f,
    /** `-1.0..+1.0`: negative = sensitive to BPM speed-shifts, positive = tolerates wider tempo pulls. */
    val speedToleranceBias: Float = 0f,
    /** `-1.0..+1.0`: negative = prefers transparent EQ blends, positive = enjoys creative FX. */
    val fxAffinityBias: Float = 0f,
    /** `0..1`: ramps smoothly from 0 below 5 observations to 1 at 25+ observations. */
    val maturity: Float = 0f,
) {
    val isNeutral: Boolean
        get() = maturity <= 1e-4f || (
            abs(introProtectionBias) <= 1e-3f &&
                abs(durationBias) <= 1e-3f &&
                abs(speedToleranceBias) <= 1e-3f &&
                abs(fxAffinityBias) <= 1e-3f
            )

    companion object {
        val NEUTRAL = DjPreferenceBias()
    }
}

/**
 * P3 Local Auto DJ Preference Learner.
 *
 * Pure-Kotlin EMA model (zero ML weights, zero network, zero `settings` DataStore writes) that
 * treats user actions (completed mixes, mid-mix aborts, intro rewinds) as soft statistical hints
 * with passive decay toward neutral, strict minimum-sample warmup, and conservative clamps.
 */
class DjListeningPreferenceModel(initial: Snapshot = Snapshot.EMPTY) {
    data class BucketStats(
        val observations: Int = 0,
        val introProtection: Float = 0f,
        val durationPref: Float = 0f,
        val speedTolerance: Float = 0f,
        val fxAffinity: Float = 0f,
    )

    data class Snapshot(
        val version: Int = FORMAT_VERSION,
        val global: BucketStats = BucketStats(),
        val perBucket: Map<DjAcousticBucket, BucketStats> = emptyMap(),
    ) {
        companion object {
            val EMPTY = Snapshot()
        }
    }

    private var global: BucketStats = sanitize(initial.global)
    private val perBucket: MutableMap<DjAcousticBucket, BucketStats> =
        HashMap<DjAcousticBucket, BucketStats>().apply {
            for ((k, v) in initial.perBucket) put(k, sanitize(v))
        }

    fun snapshot(): Snapshot = Snapshot(FORMAT_VERSION, global, HashMap(perBucket))

    fun reset() {
        global = BucketStats()
        perBucket.clear()
    }

    internal fun loadSnapshot(snapshot: Snapshot) {
        global = sanitize(snapshot.global)
        perBucket.clear()
        for ((k, v) in snapshot.perBucket) {
            perBucket[k] = sanitize(v)
        }
    }

    fun record(
        observation: DjTransitionObservation,
        outcome: DjTransitionOutcome,
    ): Snapshot {
        global = updateStats(global, observation, outcome)
        val cur = perBucket[observation.bucket] ?: BucketStats()
        perBucket[observation.bucket] = updateStats(cur, observation, outcome)
        return snapshot()
    }

    fun biasFor(bucket: DjAcousticBucket): DjPreferenceBias = biasFromSnapshot(snapshot(), bucket)

    companion object {
        const val FORMAT_VERSION = 1

        /** Minimum observations before any learned bias begins taking effect. */
        const val MIN_OBSERVATIONS = 5
        private const val GLOBAL_FULL_MATURITY_OBS = 24
        private const val BUCKET_FULL_MATURITY_OBS = 18
        private const val PASSIVE_DECAY = 0.985f

        fun biasFromSnapshot(
            snapshot: Snapshot,
            bucket: DjAcousticBucket,
        ): DjPreferenceBias {
            val g = snapshot.global
            val gMat = maturityOf(g.observations, GLOBAL_FULL_MATURITY_OBS)
            if (gMat <= 0f) return DjPreferenceBias.NEUTRAL

            val b = snapshot.perBucket[bucket]
            val bMat = if (b != null) maturityOf(b.observations, BUCKET_FULL_MATURITY_OBS) else 0f
            if (b == null || bMat <= 0f) {
                return DjPreferenceBias(
                    introProtectionBias = g.introProtection.coerceIn(-0.25f, 1f),
                    durationBias = g.durationPref.coerceIn(-1f, 1f),
                    speedToleranceBias = g.speedTolerance.coerceIn(-1f, 1f),
                    fxAffinityBias = g.fxAffinity.coerceIn(-1f, 1f),
                    maturity = gMat,
                )
            }

            // Blend per-bucket (up to 65%) with global prior (35%) as bucket matures.
            val bw = 0.65f * bMat
            val gw = 1f - bw
            val combinedMat = maxOf(gMat, bMat)
            return DjPreferenceBias(
                introProtectionBias = (bw * b.introProtection + gw * g.introProtection).coerceIn(-0.25f, 1f),
                durationBias = (bw * b.durationPref + gw * g.durationPref).coerceIn(-1f, 1f),
                speedToleranceBias = (bw * b.speedTolerance + gw * g.speedTolerance).coerceIn(-1f, 1f),
                fxAffinityBias = (bw * b.fxAffinity + gw * g.fxAffinity).coerceIn(-1f, 1f),
                maturity = combinedMat,
            )
        }

        private fun maturityOf(observations: Int, fullAt: Int): Float {
            if (observations < MIN_OBSERVATIONS) return 0f
            val span = (fullAt - (MIN_OBSERVATIONS - 1)).coerceAtLeast(1)
            return ((observations - (MIN_OBSERVATIONS - 1)).toFloat() / span.toFloat()).coerceIn(0f, 1f)
        }

        private fun updateStats(
            current: BucketStats,
            obs: DjTransitionObservation,
            outcome: DjTransitionOutcome,
        ): BucketStats {
            // Passive decay toward neutral prevents old listening phases from locking preferences forever.
            var intro = current.introProtection * PASSIVE_DECAY
            var dur = current.durationPref * PASSIVE_DECAY
            var spd = current.speedTolerance * PASSIVE_DECAY
            var fx = current.fxAffinity * PASSIVE_DECAY

            when (outcome) {
                DjTransitionOutcome.COMPLETED -> {
                    if (obs.introSkippedMs >= 4_000L) intro -= 0.04f
                    if (obs.mixDurationMs >= 14_000L) {
                        dur += 0.06f
                    } else if (obs.mixDurationMs <= 7_000L) {
                        dur -= 0.05f
                    }
                    if (obs.maxSpeedShiftPct >= 0.035f) spd += 0.07f
                    if (obs.usedClubFx) fx += 0.06f
                }

                DjTransitionOutcome.INTRO_REWIND -> {
                    if (obs.introSkippedMs >= 3_000L) {
                        intro += 0.26f
                    }
                }

                DjTransitionOutcome.SKIPPED_DURING_MIX -> {
                    if (obs.mixDurationMs >= 12_000L) dur -= 0.14f
                    if (obs.maxSpeedShiftPct >= 0.03f) spd -= 0.16f
                    if (obs.usedClubFx) fx -= 0.14f
                    if (obs.introSkippedMs >= 4_000L || obs.dropAlignedCue) intro += 0.08f
                }

                DjTransitionOutcome.SKIPPED_RIGHT_AFTER -> {
                    // Mild hint only: skipping right after handover often reflects song taste, not mix quality.
                    if (obs.mixDurationMs >= 14_000L) dur -= 0.05f
                    if (obs.maxSpeedShiftPct >= 0.035f) spd -= 0.06f
                    if (obs.usedClubFx) fx -= 0.05f
                }
            }

            return sanitize(
                BucketStats(
                    observations = (current.observations + 1).coerceAtMost(100_000),
                    introProtection = intro,
                    durationPref = dur,
                    speedTolerance = spd,
                    fxAffinity = fx,
                ),
            )
        }

        private fun sanitize(s: BucketStats): BucketStats =
            BucketStats(
                observations = s.observations.coerceIn(0, 100_000),
                introProtection = s.introProtection.takeIf { it.isFinite() }?.coerceIn(-0.25f, 1f) ?: 0f,
                durationPref = s.durationPref.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f,
                speedTolerance = s.speedTolerance.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f,
                fxAffinity = s.fxAffinity.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f,
            )

        /** Compact, dependency-free, versioned text format (~200 bytes) for atomic disk persistence. */
        fun serialize(snapshot: Snapshot): String =
            buildString {
                append("v=").append(FORMAT_VERSION).append('\n')
                appendRow("global", snapshot.global)
                for (bucket in DjAcousticBucket.entries) {
                    val stats = snapshot.perBucket[bucket] ?: continue
                    if (stats.observations > 0) {
                        appendRow(bucket.key, stats)
                    }
                }
            }

        fun deserialize(raw: String?): Snapshot {
            if (raw.isNullOrBlank()) return Snapshot.EMPTY
            var version = 0
            var global = BucketStats()
            val buckets = HashMap<DjAcousticBucket, BucketStats>()
            for (line in raw.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed.startsWith("v=")) {
                    version = trimmed.substring(2).toIntOrNull() ?: 0
                    continue
                }
                val parts = trimmed.split(',')
                if (parts.size < 6) continue
                val key = parts[0]
                val obs = parts[1].toIntOrNull() ?: continue
                val intro = parts[2].toFloatOrNull() ?: continue
                val dur = parts[3].toFloatOrNull() ?: continue
                val spd = parts[4].toFloatOrNull() ?: continue
                val fx = parts[5].toFloatOrNull() ?: continue
                val stats = sanitize(BucketStats(obs, intro, dur, spd, fx))
                if (key == "global") {
                    global = stats
                } else {
                    val bucket = DjAcousticBucket.fromKey(key) ?: continue
                    buckets[bucket] = stats
                }
            }
            if (version != FORMAT_VERSION) return Snapshot.EMPTY
            return Snapshot(FORMAT_VERSION, global, buckets)
        }

        private fun StringBuilder.appendRow(key: String, s: BucketStats) {
            append(key).append(',')
                .append(s.observations).append(',')
                .append(s.introProtection).append(',')
                .append(s.durationPref).append(',')
                .append(s.speedTolerance).append(',')
                .append(s.fxAffinity).append('\n')
        }
    }
}
