/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Lock-free, zero-allocation real-time coordination bus shared between Deck A's and Deck B's
 * [DjDeckDspProcessor] instances.
 *
 * Updated every 64 audio frames (~1.33 ms at 48 kHz) via primitive atomics (`Float.toRawBits`),
 * enabling sample-synchronous cross-deck loudness compensation ("zero dip") and real-time
 * vocal sidechain pocket deepening without mutexes or heap allocations.
 */
class SharedTransitionBus {
    private val deckRmsBits = arrayOf(AtomicInteger(0), AtomicInteger(0))
    private val deckVocalRmsBits = arrayOf(AtomicInteger(0), AtomicInteger(0))
    private val deckPeakBits = arrayOf(AtomicInteger(0), AtomicInteger(0))
    private val deckFramesRendered = arrayOf(AtomicLong(0L), AtomicLong(0L))
    private val targetBusRmsBits = AtomicInteger(0)

    @Volatile
    var compensationActive: Boolean = false

    /** Smooth edge window (`sin(PI * progress)`): 0 at edges (`p=0`, `p=1`), 1 at midpoint (`p=0.5`). */
    @Volatile
    var compensationStrength: Float = 0f

    fun publishDeckStats(
        deckIndex: Int,
        rmsLinear: Float,
        vocalRmsLinear: Float,
        framesAdded: Long,
        preLimiterPeakLinear: Float = 0f,
    ) {
        val idx = deckIndex and 1
        deckRmsBits[idx].lazySet(rmsLinear.toRawBits())
        deckVocalRmsBits[idx].lazySet(vocalRmsLinear.toRawBits())
        deckPeakBits[idx].lazySet(preLimiterPeakLinear.coerceAtLeast(0f).toRawBits())
        deckFramesRendered[idx].lazySet(deckFramesRendered[idx].get() + framesAdded)
    }

    fun clearDeckStats(deckIndex: Int) {
        val idx = deckIndex and 1
        deckRmsBits[idx].set(0)
        deckVocalRmsBits[idx].set(0)
        deckPeakBits[idx].set(0)
    }

    fun setTargetBusRms(targetRmsLinear: Float) {
        targetBusRmsBits.lazySet(targetRmsLinear.coerceAtLeast(0f).toRawBits())
    }

    fun getTargetBusRms(): Float = Float.fromBits(targetBusRmsBits.get())

    fun getDeckRms(deckIndex: Int): Float = Float.fromBits(deckRmsBits[deckIndex and 1].get())

    fun getPartnerRms(myDeckIndex: Int): Float = Float.fromBits(deckRmsBits[(myDeckIndex + 1) and 1].get())

    fun getPartnerVocalRms(myDeckIndex: Int): Float = Float.fromBits(deckVocalRmsBits[(myDeckIndex + 1) and 1].get())

    fun getPartnerPeak(myDeckIndex: Int): Float = Float.fromBits(deckPeakBits[(myDeckIndex + 1) and 1].get())

    fun getDeckFramesRendered(deckIndex: Int): Long = deckFramesRendered[deckIndex and 1].get()

    fun reset() {
        compensationActive = false
        compensationStrength = 0f
        targetBusRmsBits.set(0)
        for (i in 0..1) {
            deckRmsBits[i].set(0)
            deckVocalRmsBits[i].set(0)
            deckPeakBits[i].set(0)
            deckFramesRendered[i].set(0L)
        }
    }
}
