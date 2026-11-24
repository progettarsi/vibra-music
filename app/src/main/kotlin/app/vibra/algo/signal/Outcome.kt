/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo.signal

import app.vibra.algo.AlgoTuning

/** How a play ended, as the taste profile reads it. */
enum class Outcome(val code: Int) {
    COMPLETED(1),
    PARTIAL(2),
    SKIP(3),
    EARLY_SKIP(4),
    QUEUE_REMOVED(5),
    LIKED(6),
    UNLIKED(7),
    REPLAYED(8),
    ;

    val positive get() = this == COMPLETED || this == REPLAYED || this == LIKED
    val negative get() = this == SKIP || this == EARLY_SKIP || this == QUEUE_REMOVED || this == UNLIKED

    /** The track was actually played, through or not. */
    val endsPlay get() = this == COMPLETED || this == REPLAYED || this == PARTIAL || this == SKIP || this == EARLY_SKIP

    /** Played long enough to count as heard. */
    val heard get() = this == COMPLETED || this == REPLAYED || this == PARTIAL

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

/** Who put the track in front of the listener. */
enum class SignalSource(val code: Int) {
    OTHER(0),
    USER_PICK(1),
    RADIO_YT(2),
    ENGINE(3),
    FOR_YOU(4),
    LIST(5),
    ;

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code } ?: OTHER
    }
}

/** Why playback moved on from a track. */
enum class AdvanceCause { AUTO, CROSSFADE, USER_NEXT, USER_PREV, USER_JUMP, NEW_QUEUE, RECOVERY, REPEAT, UNKNOWN }

/** Marks carried by a queue entry (`MediaMetadata.algoOrigin`); 0 is "not placed by the engine". */
object AlgoOrigin {
    const val NONE = 0
    const val RADIO = 1
    const val ENGINE = 2
    const val FOR_YOU = 3
}

/**
 * Turns "how long it played and why it stopped" into an outcome. Returns null when nothing can be
 * said (an error recovery, an unknown jump): a wrong negative is worse than a missing signal.
 */
internal fun classifyOutcome(playedMs: Long, durationMs: Long, cause: AdvanceCause): Outcome? {
    val played = playedMs.coerceAtLeast(0)
    val known = durationMs > 0
    val fraction = if (known) played.toDouble() / durationMs else 0.0
    val listened =
        if (known) fraction >= AlgoTuning.LISTENED_FRACTION else played >= AlgoTuning.UNKNOWN_DURATION_LISTENED_MS
    return when (cause) {
        AdvanceCause.RECOVERY, AdvanceCause.UNKNOWN -> null
        AdvanceCause.AUTO, AdvanceCause.CROSSFADE, AdvanceCause.REPEAT -> {
            val enough =
                if (known) played >= minOf((durationMs * AlgoTuning.COMPLETE_FRACTION).toLong(), AlgoTuning.COMPLETE_MS)
                else played >= AlgoTuning.COMPLETE_MS
            if (enough) Outcome.COMPLETED else Outcome.PARTIAL
        }
        AdvanceCause.USER_NEXT ->
            when {
                listened -> Outcome.COMPLETED
                played < AlgoTuning.EARLY_SKIP_MS || (known && fraction < AlgoTuning.EARLY_SKIP_FRACTION) ->
                    Outcome.EARLY_SKIP
                else -> Outcome.SKIP
            }
        AdvanceCause.USER_PREV, AdvanceCause.USER_JUMP, AdvanceCause.NEW_QUEUE ->
            if (listened) Outcome.COMPLETED else Outcome.PARTIAL
    }
}

/**
 * What the player's own transition reason says when nobody announced an intent. A plain seek is
 * left unknown on purpose: it can be an error recovery as easily as a choice.
 */
internal fun fallbackCause(reason: Int): AdvanceCause =
    when (reason) {
        androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> AdvanceCause.AUTO
        androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> AdvanceCause.REPEAT
        androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> AdvanceCause.NEW_QUEUE
        else -> AdvanceCause.UNKNOWN
    }
