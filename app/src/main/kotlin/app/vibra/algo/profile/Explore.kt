/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.profile

import app.vibra.algo.AlgoMode
import app.vibra.algo.AlgoTuning
import app.vibra.algo.session.SessionState
import app.vibra.algo.signal.Outcome
import java.util.Random
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Evidence for and against new music, as the two counts of a Beta distribution. Drawing from it
 * (Thompson sampling) gives a share of discoveries that follows what the listener accepted, and
 * still tries again now and then when the evidence is thin.
 */
data class ExploreState(val alpha: Double, val beta: Double) {
    val mean get() = if (alpha + beta <= 0.0) 0.0 else alpha / (alpha + beta)

    operator fun plus(other: ExploreState) = ExploreState(alpha + other.alpha, beta + other.beta)

    companion object {
        val EMPTY = ExploreState(0.0, 0.0)
    }
}

/**
 * Someone who replays a few songs starts near [AlgoTuning.EXPLORE_MIN]; someone with broad taste
 * starts high. Above 30 plays a Heaps-law sublinear denominator (`30 * (plays/30)^0.75`) keeps
 * large histories from artificially collapsing into a timid prior.
 */
internal fun explorePrior(distinctSongs: Int, plays: Int): ExploreState {
    val variety =
        if (plays <= 0) 0.5
        else {
            val expected = if (plays <= 30) plays.toDouble() else 30.0 * (plays / 30.0).pow(0.75)
            (distinctSongs.toDouble() / expected).coerceIn(0.0, 1.0)
        }
    val share = (AlgoTuning.EXPLORE_MAX * variety).coerceIn(AlgoTuning.EXPLORE_MIN, AlgoTuning.EXPLORE_MAX)
    return ExploreState(
        AlgoTuning.EXPLORE_PRIOR_STRENGTH * share,
        AlgoTuning.EXPLORE_PRIOR_STRENGTH * (1 - share),
    )
}

/**
 * Dynamic discovery share for a queue draw: starts from Thompson sampling on the listener's
 * long-term [state], then adapts live to the current [session] and [repeatAppetite]:
 * - Accepted discoveries in this session create momentum (dare more).
 * - Skipping familiar tracks signals boredom with the usual rotation (dare more).
 * - Low repeat appetite in this moment gently raises exploration.
 * - An anti-starvation floor keeps a quiet probe alive unless in cooldown or actively skipping
 *   discoveries, so a historically timid profile can still discover a change of mood.
 */
internal fun dynamicDiscoveryShare(
    state: ExploreState,
    session: SessionState,
    repeatAppetite: Double,
    random: Random,
    mode: AlgoMode = AlgoMode.DYNAMIC,
): Double {
    if (session.discoveryCooldown > 0) return 0.0
    val preset = mode.profile()
    val sampled = sampleBeta(state.alpha, state.beta, random).coerceAtMost(preset.exploreCap)
    val momentum = (session.discoveryAccepted * AlgoTuning.EXPLORE_ACCEPT_BOOST).coerceAtMost(AlgoTuning.EXPLORE_ACCEPT_BOOST_CAP)
    val boredom = (session.familiarSkips * AlgoTuning.EXPLORE_BOREDOM_BOOST).coerceAtMost(AlgoTuning.EXPLORE_BOREDOM_BOOST_CAP)
    val repeatShift = (0.5 - repeatAppetite.coerceIn(0.0, 1.0)) * AlgoTuning.EXPLORE_REPEAT_INFLUENCE
    val modeShift = if (session.discoverySkips == 0) preset.exploreBias else preset.exploreBias.coerceAtMost(0.0)
    val adjusted = (sampled + momentum + boredom + repeatShift + modeShift).coerceIn(0.0, preset.exploreSessionCap)
    return if (session.discoverySkips == 0) maxOf(adjusted, preset.exploreFloor) else adjusted
}

/** What a discovery's outcome adds; anything else leaves the counts alone. */
internal fun exploreEvidence(outcome: Outcome): ExploreState =
    when (outcome) {
        Outcome.COMPLETED, Outcome.REPLAYED -> ExploreState(1.0, 0.0)
        Outcome.LIKED -> ExploreState(2.0, 0.0)
        Outcome.SKIP, Outcome.QUEUE_REMOVED -> ExploreState(0.0, 1.0)
        Outcome.EARLY_SKIP -> ExploreState(0.0, 1.5)
        else -> ExploreState.EMPTY
    }

/** Older evidence fades a little at every update, so a change of habits shows within weeks. */
internal fun updateExplore(
    state: ExploreState,
    evidence: ExploreState,
    weight: Double = 1.0,
    forget: Double = AlgoTuning.EXPLORE_FORGET,
): ExploreState =
    if (evidence == ExploreState.EMPTY) state
    else ExploreState(
        state.alpha * forget + evidence.alpha * weight,
        state.beta * forget + evidence.beta * weight,
    )

/** How many of [count] slots go to discoveries for this draw. */
internal fun discoverySlots(state: ExploreState, count: Int, random: Random): Int {
    if (count <= 0) return 0
    val share = sampleBeta(state.alpha, state.beta, random).coerceAtMost(AlgoTuning.EXPLORE_CAP)
    return (share * count).roundToInt().coerceIn(0, count)
}

internal fun sampleBeta(alpha: Double, beta: Double, random: Random): Double {
    val a = alpha.coerceAtLeast(1e-3)
    val b = beta.coerceAtLeast(1e-3)
    val x = sampleGamma(a, random)
    val y = sampleGamma(b, random)
    return if (x + y <= 0.0) a / (a + b) else x / (x + y)
}

/** Marsaglia–Tsang; shapes below one are lifted and scaled back. */
private fun sampleGamma(shape: Double, random: Random): Double {
    if (shape < 1.0) {
        val u = random.nextDouble().coerceAtLeast(1e-12)
        return sampleGamma(shape + 1.0, random) * u.pow(1.0 / shape)
    }
    val d = shape - 1.0 / 3.0
    val c = 1.0 / sqrt(9.0 * d)
    while (true) {
        var x: Double
        var v: Double
        do {
            x = random.nextGaussian()
            v = 1.0 + c * x
        } while (v <= 0.0)
        v = v * v * v
        val u = random.nextDouble().coerceAtLeast(1e-12)
        if (u < 1.0 - 0.0331 * x * x * x * x) return d * v
        if (ln(u) < 0.5 * x * x + d * (1.0 - v + ln(v))) return d * v
    }
}
