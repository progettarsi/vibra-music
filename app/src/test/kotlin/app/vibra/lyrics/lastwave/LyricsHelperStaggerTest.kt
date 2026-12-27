/*
 * Vibra (2026) — Concurrency tests for LyricsHelper fallback stagger, early-wake, cancellation,
 * and provider order reconciliation for existing installs.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.lyrics.lastwave

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.constants.DefaultLyricsProviderOrder
import moe.rukamori.archivetune.constants.PreferredLyricsProvider
import moe.rukamori.archivetune.constants.deserializeLyricsProviderOrder
import moe.rukamori.archivetune.lyrics.LyricsHelper
import moe.rukamori.archivetune.lyrics.LyricsProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor

@OptIn(ExperimentalCoroutinesApi::class)
class LyricsHelperStaggerTest {
    private class FakeProvider(
        override val name: String,
        override val fallbackStaggerMs: Long = 0L,
    ) : LyricsProvider {
        override fun isEnabled(context: Context): Boolean = true

        override suspend fun getLyrics(
            id: String,
            title: String,
            artist: String,
            album: String?,
            duration: Int,
        ): Result<String> = Result.failure(UnsupportedOperationException("Use fetchOutcome in unit tests"))
    }

    private val wordSyncSample =
        """<tt xmlns="http://www.w3.org/ns/ttml"><body><div><p begin="1000ms" end="2000ms"><span begin="1000ms" end="2000ms">word</span></p></div></body></tt>"""
    private val lineSyncSample = "[00:01.00]line"

    private fun testQualityOf(lyrics: String): Int =
        when {
            lyrics.contains("<span") -> 2
            lyrics.startsWith("[") -> 1
            else -> 0
        }

    @Test
    fun primaryWordSyncCancelsLastWaveBeforeAnyHttpCall() = runTest {
        val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val lastWaveCalls = AtomicInteger(0)

        val p0 = FakeProvider("BetterLyrics")
        val p1 = FakeProvider("BetterLyricsPortato")
        val p2 = FakeProvider("YouLyPlus")
        val lastWave = FakeProvider("LastWave", fallbackStaggerMs = 750L)
        val lrcLib = FakeProvider("LrcLib")

        val fetched =
            LyricsHelper.fetchPriorityLyricsCore(
                providers = listOf(p0, p1, p2, lastWave, lrcLib),
                nowMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
                computeDispatcher = dispatcher,
                qualityOf = ::testQualityOf,
                fetchOutcome = { provider ->
                    when (provider) {
                        p0 -> {
                            delay(200L)
                            LyricsHelper.ProviderOutcome.Found(wordSyncSample)
                        }

                        p1, p2 -> {
                            delay(500L)
                            LyricsHelper.ProviderOutcome.Missing
                        }

                        lastWave -> {
                            lastWaveCalls.incrementAndGet()
                            delay(50L)
                            LyricsHelper.ProviderOutcome.Found(wordSyncSample)
                        }

                        else -> {
                            delay(120L)
                            LyricsHelper.ProviderOutcome.Found(lineSyncSample)
                        }
                    }
                },
            )

        assertEquals(wordSyncSample, fetched.lyrics)
        assertEquals(0, lastWaveCalls.get())
    }

    @Test
    fun thirdPrimaryWordSyncCancelsLastWaveImmediatelyEvenWhileHigherPrimariesPending() = runTest {
        val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val lastWaveCalls = AtomicInteger(0)

        val p0 = FakeProvider("BetterLyrics")
        val p1 = FakeProvider("BetterLyricsPortato")
        val p2 = FakeProvider("YouLyPlus")
        val lastWave = FakeProvider("LastWave", fallbackStaggerMs = 750L)

        val fetched =
            LyricsHelper.fetchPriorityLyricsCore(
                providers = listOf(p0, p1, p2, lastWave),
                nowMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
                computeDispatcher = dispatcher,
                qualityOf = ::testQualityOf,
                fetchOutcome = { provider ->
                    when (provider) {
                        p0, p1 -> {
                            delay(2_000L)
                            LyricsHelper.ProviderOutcome.Missing
                        }

                        p2 -> {
                            delay(250L)
                            LyricsHelper.ProviderOutcome.Found(wordSyncSample)
                        }

                        else -> {
                            lastWaveCalls.incrementAndGet()
                            LyricsHelper.ProviderOutcome.Found(wordSyncSample)
                        }
                    }
                },
            )

        assertEquals(wordSyncSample, fetched.lyrics)
        assertEquals(0, lastWaveCalls.get())
    }

    @Test
    fun fastPrimaryMissesTriggerImmediateEarlyWakeWithoutWaiting750ms() = runTest {
        val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val lastWaveStartTime = AtomicLong(-1L)

        val p0 = FakeProvider("BetterLyrics")
        val p1 = FakeProvider("BetterLyricsPortato")
        val p2 = FakeProvider("YouLyPlus")
        val lastWave = FakeProvider("LastWave", fallbackStaggerMs = 750L)
        val lrcLib = FakeProvider("LrcLib")

        val fetched =
            LyricsHelper.fetchPriorityLyricsCore(
                providers = listOf(p0, p1, p2, lastWave, lrcLib),
                nowMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
                computeDispatcher = dispatcher,
                qualityOf = ::testQualityOf,
                fetchOutcome = { provider ->
                    when (provider) {
                        p0 -> {
                            delay(80L)
                            LyricsHelper.ProviderOutcome.Missing
                        }

                        p1 -> {
                            delay(100L)
                            LyricsHelper.ProviderOutcome.Failed
                        }

                        p2 -> {
                            delay(120L)
                            LyricsHelper.ProviderOutcome.Missing
                        }

                        lastWave -> {
                            lastWaveStartTime.set(testScheduler.currentTime)
                            delay(100L)
                            LyricsHelper.ProviderOutcome.Found(wordSyncSample)
                        }

                        else -> {
                            delay(90L)
                            LyricsHelper.ProviderOutcome.Found(lineSyncSample)
                        }
                    }
                },
            )

        assertEquals(wordSyncSample, fetched.lyrics)
        assertEquals(120L, lastWaveStartTime.get())
        assertTrue("Expected completion well before 750ms stagger", testScheduler.currentTime < 750L)
    }

    @Test
    fun lastWaveAtIndexZeroStartsImmediatelyAtT0() = runTest {
        val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val lastWaveStartTime = AtomicLong(-1L)

        val lastWave = FakeProvider("LastWave", fallbackStaggerMs = 750L)
        val lrcLib = FakeProvider("LrcLib")

        val fetched =
            LyricsHelper.fetchPriorityLyricsCore(
                providers = listOf(lastWave, lrcLib),
                nowMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
                computeDispatcher = dispatcher,
                qualityOf = ::testQualityOf,
                fetchOutcome = { provider ->
                    when (provider) {
                        lastWave -> {
                            lastWaveStartTime.set(testScheduler.currentTime)
                            delay(90L)
                            LyricsHelper.ProviderOutcome.Found(wordSyncSample)
                        }

                        else -> {
                            delay(50L)
                            LyricsHelper.ProviderOutcome.Found(lineSyncSample)
                        }
                    }
                },
            )

        assertEquals(wordSyncSample, fetched.lyrics)
        assertEquals(0L, lastWaveStartTime.get())
    }

    @Test
    fun slowPrimariesAllowLastWaveToStartAt750msAndBeatLineSyncWithinGraceWindow() = runTest {
        val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        val lastWaveStartTime = AtomicLong(-1L)

        val p0 = FakeProvider("BetterLyrics")
        val p1 = FakeProvider("BetterLyricsPortato")
        val p2 = FakeProvider("YouLyPlus")
        val lastWave = FakeProvider("LastWave", fallbackStaggerMs = 750L)
        val lrcLib = FakeProvider("LrcLib")

        val fetched =
            LyricsHelper.fetchPriorityLyricsCore(
                providers = listOf(p0, p1, p2, lastWave, lrcLib),
                nowMs = { testScheduler.currentTime },
                ioDispatcher = dispatcher,
                computeDispatcher = dispatcher,
                qualityOf = ::testQualityOf,
                fetchOutcome = { provider ->
                    when (provider) {
                        p0, p1, p2 -> {
                            delay(3_000L)
                            LyricsHelper.ProviderOutcome.Missing
                        }

                        lastWave -> {
                            lastWaveStartTime.set(testScheduler.currentTime)
                            delay(200L)
                            LyricsHelper.ProviderOutcome.Found(wordSyncSample)
                        }

                        else -> {
                            delay(150L)
                            LyricsHelper.ProviderOutcome.Found(lineSyncSample)
                        }
                    }
                },
            )

        assertEquals(wordSyncSample, fetched.lyrics)
        assertEquals(750L, lastWaveStartTime.get())
    }

    @Test
    fun providerOrderReconciliationPlacesLastWaveCorrectlyForExistingAndDefaultUsers() {
        // Default order: 4th, right after YOULY_PLUS and before LRCLIB.
        assertEquals(3, DefaultLyricsProviderOrder.indexOf(PreferredLyricsProvider.LASTWAVE))
        assertEquals(PreferredLyricsProvider.LASTWAVE, deserializeLyricsProviderOrder(null)[3])

        // Existing install with full legacy saved order (without LASTWAVE): inserted right after YOULY_PLUS.
        val legacyFull =
            deserializeLyricsProviderOrder(
                "BETTER_LYRICS,BETTER_LYRICS_PORTATO,YOULY_PLUS,LRCLIB,KUGOU,MEGALOBIZ,SIMPMUSIC,UNISON",
            )
        assertEquals(3, legacyFull.indexOf(PreferredLyricsProvider.LASTWAVE))
        assertEquals(4, legacyFull.indexOf(PreferredLyricsProvider.LRCLIB))

        // Existing user who explicitly moved LRCLIB first: LRCLIB stays first, LASTWAVE follows primary word-sync.
        val customLrclibFirst = deserializeLyricsProviderOrder("LRCLIB,BETTER_LYRICS,KUGOU")
        assertEquals(PreferredLyricsProvider.LRCLIB, customLrclibFirst[0])
        assertEquals(PreferredLyricsProvider.BETTER_LYRICS, customLrclibFirst[1])
        assertEquals(PreferredLyricsProvider.LASTWAVE, customLrclibFirst[2])

        // User who explicitly placed LASTWAVE first keeps their choice.
        val explicitLastWaveFirst = deserializeLyricsProviderOrder("LASTWAVE,BETTER_LYRICS,LRCLIB")
        assertEquals(PreferredLyricsProvider.LASTWAVE, explicitLastWaveFirst[0])
    }
}
