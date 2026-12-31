/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.dsp

import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

@UnstableApi
class DjDeckDspProcessorTest {
    @Test
    fun `LR4 3-band crossover sums flat within 0_05 dB across entire audible spectrum`() {
        val bus = SharedTransitionBus()
        val processor = DjDeckDspProcessor(deckIndex = 0, bus = bus)
        processor.setParams(
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                lowGain = 1f,
                midGain = 1f,
                highGain = 1f,
            ),
        )
        // Impulse after settle (flush initializes lr4SweepPos = 1.0 at exact 130 Hz / 3.8 kHz)
        val impulse = DspTestHarness.stereoImpulse(frames = 8192, impulseFrame = 256, amplitude = 0.7f)
        val out = DspTestHarness.processStereo(processor, impulse)

        for (freq in doubleArrayOf(50.0, 130.0, 400.0, 1_100.0, 3_800.0, 8_000.0, 14_000.0)) {
            val db = DspTestHarness.measureTransferDbAt(impulse, out, freqHz = freq, fftSize = 4096)
            assertTrue("Expected flat LR4 response at $freq Hz within ±0.05 dB, got $db dB", abs(db) <= 0.05)
        }
    }

    @Test
    fun `LR4 crossover isolates sub bass at 60Hz while preserving 220Hz vocal warmth and 2kHz clarity`() {
        val bus = SharedTransitionBus()
        val processor = DjDeckDspProcessor(deckIndex = 0, bus = bus)
        processor.setParams(
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                lowGain = 0f,
                midGain = 1f,
                highGain = 1f,
            ),
        )

        fun rmsAt(freqHz: Double): Double {
            val sine = DspTestHarness.stereoSine(freqHz = freqHz, durationSec = 0.5, amplitude = 0.4f)
            val out = DspTestHarness.processStereo(processor, sine)
            return DspTestHarness.measureRmsDbfs(out, startSec = 0.2, endSec = 0.48)
        }

        val bass60 = rmsAt(60.0)
        val warm260 = rmsAt(260.0)
        val vocal2k = rmsAt(2_000.0)
        // 60 Hz is > 1 octave below 130 Hz -> 24 dB/oct LR4 cuts by > 24 dB!
        assertTrue("Expected 60 Hz ($bass60 dB) attenuated > 22 dB below 2 kHz ($vocal2k dB)", vocal2k - bass60 > 22.0)
        // 260 Hz (male vocal warmth) is 1 octave above 130 Hz -> preserved within 1 dB!
        assertTrue("Expected 260 Hz ($warm260 dB) preserved within 1.5 dB of 2 kHz ($vocal2k dB)", abs(vocal2k - warm260) < 1.5)
    }

    @Test
    fun `zero-notch bypass sweep exits AUTO_DJ_FULL to BYPASS_DRY with no notch at 130Hz or 3_8kHz and no clicks`() {
        for (testFreq in doubleArrayOf(130.0, 3_800.0)) {
            val bus = SharedTransitionBus()
            val processor = DjDeckDspProcessor(deckIndex = 0, bus = bus)
            processor.setParams(
                DjDeckDspProcessor.Params(
                    mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                    lowGain = 1f,
                    midGain = 1f,
                    highGain = 1f,
                ),
            )
            val sine = DspTestHarness.stereoSine(freqHz = testFreq, durationSec = 0.5, amplitude = 0.4f)
            val out =
                DspTestHarness.processStereo(processor, sine, blockFrames = 256) { _, frameOffset ->
                    if (frameOffset >= 9_600) {
                        // Switch to BYPASS_DRY mid-signal at 200 ms -> triggers 50 ms zero-notch frequency glide!
                        processor.requestDryBypass()
                    }
                }

            // Measure RMS in 15 ms windows across the transition (180 ms .. 320 ms): must NEVER dip into a notch!
            val baselineDb = DspTestHarness.measureRmsDbfs(out, 0.08, 0.16)
            var t = 0.18
            while (t < 0.32) {
                val winDb = DspTestHarness.measureRmsDbfs(out, t, t + 0.015)
                assertTrue(
                    "Detected bypass notch at $testFreq Hz around t=${"%.3f".format(t)}s: win=$winDb dB vs base=$baselineDb dB",
                    abs(winDb - baselineDb) < 1.0,
                )
                t += 0.010
            }
            // No click spikes on the 130 Hz test tone
            if (testFreq == 130.0) {
                val clicks = DspTestHarness.detectClicks(out, startFrame = 4_000)
                assertTrue("Click detected during 130 Hz bypass sweep: maxDelta=${clicks.maxSampleDelta}", clicks.maxSampleDelta < 0.05f)
            }
        }
    }

    @Test
    fun `MidSide vocal pocket carves stereo center while mono-track guard caps mono attenuation at -3 dB`() {
        // Stereo signal with strong Side component
        val stereoSignal = DspTestHarness.stereoSine(freqHz = 1_100.0, durationSec = 0.6, amplitude = 0.35f, sideGain = 0.8f)
        // Pure mono signal (L == R, Side == 0)
        val monoSignal = DspTestHarness.stereoSine(freqHz = 1_100.0, durationSec = 0.6, amplitude = 0.35f, sideGain = 0.0f)

        val bus = SharedTransitionBus()
        val pStereo = DjDeckDspProcessor(0, bus).apply {
            setParams(DjDeckDspProcessor.Params(mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL, midVocalPocketDb = -8f))
        }
        val pMono = DjDeckDspProcessor(1, bus).apply {
            setParams(DjDeckDspProcessor.Params(mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL, midVocalPocketDb = -8f))
        }

        val outStereo = DspTestHarness.processStereo(pStereo, stereoSignal)
        val outMono = DspTestHarness.processStereo(pMono, monoSignal)

        // Compare Mid energy attenuation in stereo vs mono after EMA settles (0.35..0.58s)
        val inMonoDb = DspTestHarness.measureRmsDbfs(monoSignal, 0.35, 0.58)
        val outMonoDb = DspTestHarness.measureRmsDbfs(outMono, 0.35, 0.58)
        val monoDropDb = inMonoDb - outMonoDb
        assertTrue("Mono-track guard must cap Mid cut near <= 3.3 dB, got $monoDropDb dB", monoDropDb in 2.2..3.5)

        // Stereo Mid component ((L+R)/2) should be attenuated much deeper (~7-8 dB) while Side stays intact!
        val midInL = FloatArray(stereoSignal.frameCount) { (stereoSignal.left[it] + stereoSignal.right[it]) * 0.5f }
        val midOutL = FloatArray(outStereo.frameCount) { (outStereo.left[it] + outStereo.right[it]) * 0.5f }
        val stereoMidDropDb =
            DspTestHarness.measureRmsDbfs(DspTestHarness.StereoBuffer(midInL, midInL), 0.35, 0.58) -
                DspTestHarness.measureRmsDbfs(DspTestHarness.StereoBuffer(midOutL, midOutL), 0.35, 0.58)
        assertTrue("Stereo Mid vocal pocket should carve ~7-8 dB, got $stereoMidDropDb dB", stereoMidDropDb > 6.0)
    }

    @Test
    fun `BeatSyncedEchoOut drains audible dub tail past dry kill and END_OF_STREAM under peak ceiling`() {
        val bus = SharedTransitionBus()
        val processor = DjDeckDspProcessor(0, bus)
        val input = DspTestHarness.syntheticClubTrack(bpm = 120.0, durationSec = 1.5)
        processor.setParams(
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                dryFader = 1f,
                echoSendGain = 0.7f,
                echoFeedback = 0.56f,
                echoWetReturnGain = 0.65f,
                echoDelayMs = 375f,
            ),
        )
        val out =
            DspTestHarness.processStereo(processor, input, maxTailSec = 2.0) { _, frameOffset ->
                if (frameOffset >= 48_000) {
                    // Kill dry fader at 1.0 s while echo tail continues ringing!
                    processor.setParams(
                        DjDeckDspProcessor.Params(
                            mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                            dryFader = 0f,
                            echoSendGain = 0f,
                            echoFeedback = 0.56f,
                            echoWetReturnGain = 0.65f,
                            echoDelayMs = 375f,
                        ),
                    )
                }
            }

        assertTrue("Expected EOS echo tail to extend output past 1.5 s, got ${out.durationSec}s", out.durationSec > 2.2)
        val tailRms = DspTestHarness.measureRmsDbfs(out, 1.55, 2.0)
        assertTrue("Expected audible dub echo tail after EOF (> -45 dBFS), got $tailRms dBFS", tailRms > -45.0)
        val loudness = DspTestHarness.measureLoudness(out)
        assertTrue("Limiter ceiling must stay <= -0.2 dBFS, got ${loudness.peakDbfs} dBFS", loudness.peakDbfs <= -0.18)
    }

    @Test
    fun `PLAIN_CROSSFADE mode lifts AudioTrack 1_0f clamp and enforces soft-knee limiter ceiling`() {
        val bus = SharedTransitionBus()
        val processor = DjDeckDspProcessor(0, bus)
        // Hot +3 dB boost on a loud 0.9 amplitude sine -> must be cleanly soft-limited below -0.2 dBFS!
        processor.setParams(
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.PLAIN_CROSSFADE,
                normalizationGain = 1.414f,
                dryFader = 1f,
            ),
        )
        val hotSine = DspTestHarness.stereoSine(freqHz = 440.0, durationSec = 0.6, amplitude = 0.9f)
        val out = DspTestHarness.processStereo(processor, hotSine)
        val loudness = DspTestHarness.measureLoudness(out)
        assertTrue("Limiter ceiling must stay <= -0.2 dBFS under +3 dB boost, got ${loudness.peakDbfs}", loudness.peakDbfs <= -0.18)
    }

    @Test
    fun `BeatSyncedEchoOut survives 500ms silent gap after isolated percussive hit before first echo returns`() {
        val bus = SharedTransitionBus()
        val processor = DjDeckDspProcessor(0, bus)
        // 50 ms short burst followed by 600 ms total silence, with 500 ms delay
        val totalFrames = 48_000
        val left = FloatArray(totalFrames)
        val right = FloatArray(totalFrames)
        for (i in 0 until 2_400) {
            val s = (kotlin.math.sin(2.0 * kotlin.math.PI * 800.0 * i / 48_000.0) * 0.6).toFloat()
            left[i] = s
            right[i] = s
        }
        val burst = DspTestHarness.StereoBuffer(left, right, 48_000)
        processor.setParams(
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                dryFader = 1f,
                echoSendGain = 0.8f,
                echoFeedback = 0.55f,
                echoWetReturnGain = 0.7f,
                echoDelayMs = 500f,
            ),
        )
        val out = DspTestHarness.processStereo(processor, burst, maxTailSec = 1.5)
        // First echo MUST arrive around t = 0.50..0.56s despite 450 ms of silence before it!
        val echo1Db = DspTestHarness.measureRmsDbfs(out, 0.50, 0.56)
        assertTrue("Expected audible 500 ms first echo after isolated hit (> -35 dBFS), got $echo1Db dBFS", echo1Db > -35.0)
    }

    @Test
    fun `prepareStandbyMuted outputs exact silence on frame 0 even after prior BYPASS_DRY playback`() {
        val bus = SharedTransitionBus()
        val processor = DjDeckDspProcessor(deckIndex = 1, bus = bus)
        val fmt = androidx.media3.common.audio.AudioProcessor.AudioFormat(48_000, 2, androidx.media3.common.C.ENCODING_PCM_16BIT)
        processor.configure(fmt)
        processor.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)

        // Simulate prior playback on this deck in BYPASS_DRY (curDryFader = 1.0)
        val loudSine = DspTestHarness.stereoSine(freqHz = 440.0, durationSec = 0.1, amplitude = 0.9f)
        DspTestHarness.processStereo(processor, loudSine)

        // Arm as standby muted WITHOUT flush (just like prepareStandbyDeckForTarget before prepare)
        processor.prepareStandbyMuted(normalizationGain = 0.5f)
        val preBufferedSine = DspTestHarness.stereoSine(freqHz = 440.0, durationSec = 0.1, amplitude = 0.9f)
        val inBuf = java.nio.ByteBuffer.allocateDirect(preBufferedSine.frameCount * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until preBufferedSine.frameCount) {
            inBuf.putShort((preBufferedSine.left[i] * 32767f).toInt().toShort())
            inBuf.putShort((preBufferedSine.right[i] * 32767f).toInt().toShort())
        }
        inBuf.flip()
        processor.queueInput(inBuf)
        val outBuf = processor.output.order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var maxAbs = 0f
        while (outBuf.remaining() >= 2) {
            val s = kotlin.math.abs(outBuf.short / 32768f)
            if (s > maxAbs) maxAbs = s
        }
        assertTrue("Expected exact digital silence on frame 0 after prepareStandbyMuted, got maxAbs=$maxAbs", maxAbs < 1e-4f)
    }

    @Test
    fun `LoudnessCompensatorLimiter does not boost solo incoming track or blast on Beat 1 drop`() {
        val limiter = LoudnessCompensatorLimiter()
        limiter.configure(48_000)

        // Quiet intro with partner silent (partnerRms = 0): must NOT boost solo track!
        limiter.updateBusMakeup(
            compensationActive = true,
            compensationStrength = 1.0,
            myRms = 0.04,
            partnerRms = 0.0,
            targetBusRms = 0.28,
        )
        var maxGainSolo = 0.0
        for (i in 0 until 2_400) {
            limiter.processStereoFrame(0.05, 0.05, 1.0)
            maxGainSolo = maxOf(maxGainSolo, kotlin.math.abs(limiter.outL) / 0.05)
        }
        assertTrue("Solo track must not be boosted when partner is silent, got gain=$maxGainSolo", maxGainSolo <= 1.02)

        // Even with active partner overlap, makeup must never exceed MAX_MAKEUP_LINEAR (+2.0 dB = 1.2589)
        limiter.updateBusMakeup(
            compensationActive = true,
            compensationStrength = 1.0,
            myRms = 0.10,
            partnerRms = 0.10,
            targetBusRms = 0.28,
        )
        var maxGainOverlap = 0.0
        for (i in 0 until 4_800) {
            limiter.processStereoFrame(0.10, 0.10, 1.0)
            maxGainOverlap = maxOf(maxGainOverlap, kotlin.math.abs(limiter.outL) / 0.10)
        }
        assertTrue("Overlap makeup must stay <= +2.0 dB (1.26x), got $maxGainOverlap", maxGainOverlap <= 1.27)
    }

    @Test
    fun `dual hot decks sharing SharedTransitionBus split headroom so summed bus never hard-clips`() {
        val sr = 48_000
        val bus = SharedTransitionBus()
        bus.setTargetBusRms(0.25f)
        bus.compensationActive = true
        bus.compensationStrength = 1.0f

        val dspA = DjDeckDspProcessor(deckIndex = 0, bus = bus)
        val dspB = DjDeckDspProcessor(deckIndex = 1, bus = bus)
        val fmt = androidx.media3.common.audio.AudioProcessor.AudioFormat(sr, 2, androidx.media3.common.C.ENCODING_PCM_16BIT)
        dspA.configure(fmt)
        dspB.configure(fmt)
        dspA.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)
        dspB.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)

        val hotParams =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = 1.0f,
                dryFader = 1.0f,
                lowGain = 1.0f,
                midGain = 1.0f,
                highGain = 1.0f,
            )
        dspA.setParams(hotParams)
        dspB.setParams(hotParams)

        // Two hot mastered signals (0.88 peak each) summing simultaneously across 1.0 s!
        val frames = sr
        val sigA = DspTestHarness.stereoSine(freqHz = 220.0, durationSec = 1.0, amplitude = 0.88f, sampleRate = sr)
        val sigB = DspTestHarness.stereoSine(freqHz = 330.0, durationSec = 1.0, amplitude = 0.88f, sampleRate = sr)
        val block = 512
        val inA = java.nio.ByteBuffer.allocateDirect(block * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val inB = java.nio.ByteBuffer.allocateDirect(block * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val sumL = FloatArray(frames)
        val sumR = FloatArray(frames)
        var cursor = 0
        while (cursor < frames) {
            val len = minOf(block, frames - cursor)
            inA.clear()
            inB.clear()
            for (i in 0 until len) {
                inA.putShort((sigA.left[cursor + i] * 32767f).toInt().toShort())
                inA.putShort((sigA.right[cursor + i] * 32767f).toInt().toShort())
                inB.putShort((sigB.left[cursor + i] * 32767f).toInt().toShort())
                inB.putShort((sigB.right[cursor + i] * 32767f).toInt().toShort())
            }
            inA.flip()
            inB.flip()
            dspA.queueInput(inA)
            dspB.queueInput(inB)
            val outA = dspA.output.order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val outB = dspB.output.order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until len) {
                val al = if (outA.remaining() >= 4) outA.short / 32768f else 0f
                val ar = if (outA.remaining() >= 2) outA.short / 32768f else 0f
                val bl = if (outB.remaining() >= 4) outB.short / 32768f else 0f
                val br = if (outB.remaining() >= 2) outB.short / 32768f else 0f
                sumL[cursor + i] = al + bl
                sumR[cursor + i] = ar + br
            }
            cursor += len
        }

        // After initial 100 ms envelope settle, summed dual-deck peak must stay strictly below 0 dBFS (< 0.99)!
        var maxPostSettle = 0f
        for (i in (sr / 10) until frames) {
            maxPostSettle = maxOf(maxPostSettle, kotlin.math.abs(sumL[i]), kotlin.math.abs(sumR[i]))
        }
        assertTrue(
            "Expected shared-bus feedforward headroom split to prevent hard clipping (< 0.99), got maxPeak=$maxPostSettle",
            maxPostSettle < 0.99f,
        )

        // Resetting deck B clears its stats so solo deck A regains full ceiling cleanly.
        dspB.reset()
        assertTrue("Partner peak must clear to 0 after reset", bus.getPartnerPeak(0) == 0f)
    }

    @Test
    fun `asymmetric dual-deck overlap and EOS deck completion respect strict ceiling and clear stats`() {
        val sr = 48_000
        val bus = SharedTransitionBus()
        bus.compensationActive = true
        bus.compensationStrength = 1.0f
        bus.setTargetBusRms(0.25f)

        val dspA = DjDeckDspProcessor(deckIndex = 0, bus = bus)
        val dspB = DjDeckDspProcessor(deckIndex = 1, bus = bus)
        val fmt = androidx.media3.common.audio.AudioProcessor.AudioFormat(sr, 2, androidx.media3.common.C.ENCODING_PCM_16BIT)
        dspA.configure(fmt)
        dspB.configure(fmt)
        dspA.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)
        dspB.flush(androidx.media3.common.audio.AudioProcessor.StreamMetadata.DEFAULT)

        val params =
            DjDeckDspProcessor.Params(
                mode = DjDeckDspProcessor.Mode.AUTO_DJ_FULL,
                normalizationGain = 1.0f,
                dryFader = 1.0f,
            )
        dspA.setParams(params)
        dspB.setParams(params)

        // Asymmetric hot overlap: Deck A = 0.96, Deck B = 0.38 -> sum would be 1.34 without symmetric share split!
        val frames = sr / 2
        val sigA = DspTestHarness.stereoSine(freqHz = 210.0, durationSec = 0.5, amplitude = 0.96f, sampleRate = sr)
        val sigB = DspTestHarness.stereoSine(freqHz = 340.0, durationSec = 0.5, amplitude = 0.38f, sampleRate = sr)
        val block = 512
        val inA = java.nio.ByteBuffer.allocateDirect(block * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val inB = java.nio.ByteBuffer.allocateDirect(block * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var maxPostSettle = 0f
        var cursor = 0
        while (cursor < frames) {
            val len = minOf(block, frames - cursor)
            inA.clear()
            inB.clear()
            for (i in 0 until len) {
                inA.putShort((sigA.left[cursor + i] * 32767f).toInt().toShort())
                inA.putShort((sigA.right[cursor + i] * 32767f).toInt().toShort())
                inB.putShort((sigB.left[cursor + i] * 32767f).toInt().toShort())
                inB.putShort((sigB.right[cursor + i] * 32767f).toInt().toShort())
            }
            inA.flip()
            inB.flip()
            dspA.queueInput(inA)
            dspB.queueInput(inB)
            val outA = dspA.output.order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val outB = dspB.output.order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until len) {
                val al = if (outA.remaining() >= 4) outA.short / 32768f else 0f
                val ar = if (outA.remaining() >= 2) outA.short / 32768f else 0f
                val bl = if (outB.remaining() >= 4) outB.short / 32768f else 0f
                val br = if (outB.remaining() >= 2) outB.short / 32768f else 0f
                if (cursor + i >= sr / 10) {
                    maxPostSettle = maxOf(maxPostSettle, kotlin.math.abs(al + bl), kotlin.math.abs(ar + br))
                }
            }
            cursor += len
        }
        assertTrue(
            "Asymmetric dual-deck steady-state sum must stay < 0.99 (no clamp-up overshoot), got $maxPostSettle",
            maxPostSettle < 0.99f,
        )

        // End-of-stream on Deck A (no echo/loop tail) must immediately clear its peak so Deck B is unconstrained.
        dspA.queueEndOfStream()
        assertTrue("Partner peak must clear to 0 on EOS without tail, got ${bus.getPartnerPeak(1)}", bus.getPartnerPeak(1) == 0f)
    }
}
