package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpectrumCoreTest {

    private fun sinePcm(freqHz: Float, sampleRateHz: Int = 44100, amp: Float = 0.8f): FloatArray =
        FloatArray(Spectrum.CAPTURE_SIZE) { i ->
            (amp * sin(2.0 * PI * freqHz * i / sampleRateHz)).toFloat()
        }

    @Test fun realFftDetectsExactSineBin() {
        val fft = RealFft(Spectrum.CAPTURE_SIZE)
        val out = FloatArray(Spectrum.FFT_BINS)
        val sr = 44100
        val targetBin = 24 // ~1033 Hz
        val freq = targetBin * sr.toFloat() / Spectrum.CAPTURE_SIZE
        fft.computeMagSq(sinePcm(freq, sr, 1.0f), out)

        var maxBin = 0
        var maxVal = -1f
        for (i in 1 until out.size) {
            if (out[i] > maxVal) {
                maxVal = out[i]
                maxBin = i
            }
        }
        assertEquals(targetBin, maxBin)
        assertTrue("Expected strong peak magnitude^2, got $maxVal", maxVal > 0.5f)
    }

    @Test fun pcm16MapsBassVocalAndTrebleToLeftCenterRight() {
        val engine = SpectrumEngine(SpectrumConfig(barCount = 48, heightPct = 100, smoothnessPct = 0))

        fun peakBarFor(freqHz: Float): Int {
            val e = SpectrumEngine(SpectrumConfig(barCount = 48, heightPct = 100, smoothnessPct = 0))
            val pcm = sinePcm(freqHz)
            repeat(20) {
                e.onPcm16(pcm, 44100)
                e.step(1f / 60f)
            }
            var best = 0
            for (i in 1 until e.activeBarCount) {
                if (e.bars[i] > e.bars[best]) best = i
            }
            return best
        }

        val bassBar = peakBarFor(110f)
        val vocalBar = peakBarFor(1200f)
        val trebleBar = peakBarFor(7500f)

        assertTrue("Bass ($bassBar) should be on the left", bassBar in 0..14)
        assertTrue("Vocals ($vocalBar) should be in the middle", vocalBar in 15..34)
        assertTrue("Treble ($trebleBar) should be on the right", trebleBar in 35..47)
        assertTrue("Engine should start idle before audio", engine.isIdle)
    }

    @Test fun visualizerFftFallbackDrivesBarsAndLeavesIdle() {
        val engine = SpectrumEngine(SpectrumConfig(barCount = 32, heightPct = 90))
        val fftBytes = ByteArray(Spectrum.CAPTURE_SIZE)
        // Put strong energy at bin 20 (~860 Hz)
        fftBytes[40] = 90
        fftBytes[41] = 60

        repeat(15) {
            engine.onVisualizerFft(fftBytes, fftBytes.size, 44100)
            engine.step(1f / 60f)
        }

        assertFalse("Should not be idle while receiving Visualizer FFT", engine.isIdle)
        val maxBar = (0 until engine.activeBarCount).maxOf { engine.bars[it] }
        assertTrue("Expected active bar height > 0.3, got $maxBar", maxBar > 0.3f)
    }

    @Test fun peakHoldStaysAboveFallingBarThenGlidesDown() {
        val engine = SpectrumEngine(SpectrumConfig(barCount = 32, smoothnessPct = 10, showPeaks = true))
        val pcm = sinePcm(1000f, amp = 0.9f)

        repeat(15) {
            engine.onPcm16(pcm, 44100)
            engine.step(1f / 60f)
        }
        val hotBar = (0 until engine.activeBarCount).maxByOrNull { engine.bars[it] } ?: 0
        val peakAtHit = engine.peaks[hotBar]
        assertTrue("Peak should track hit", peakAtHit > 0.4f)

        // Drop signal to silence for 100 ms: bar falls, peak holds near hit
        engine.onSilence()
        repeat(6) { engine.step(1f / 60f) }
        assertTrue(
            "Peak (${engine.peaks[hotBar]}) should remain above falling bar (${engine.bars[hotBar]})",
            engine.peaks[hotBar] > engine.bars[hotBar] + 0.05f,
        )

        // After 1.5 s of silence, peak glides down smoothly
        repeat(90) { engine.step(1f / 60f) }
        assertTrue("Peak should have fallen after hold expires", engine.peaks[hotBar] < peakAtHit * 0.6f)
    }

    @Test fun silenceTransitionsSmoothlyToSereneIdleWave() {
        val engine = SpectrumEngine(SpectrumConfig(idleStyle = IdleStyle.MODERN, barCount = 48))
        val pcm = sinePcm(440f, amp = 0.9f)
        repeat(15) {
            engine.onPcm16(pcm, 44100)
            engine.step(1f / 60f)
        }
        assertFalse(engine.isIdle)

        engine.onSilence()
        // Right after silence starts, it stays in live fade-out settle (not instant idle!)
        repeat(20) { engine.step(1f / 60f) }
        assertFalse("Should not jump straight to idle immediately after silence", engine.isIdle)

        // After settle (~1.35s) + bloom (~1.85s), transitions smoothly to idle
        repeat(240) { engine.step(1f / 60f) }
        assertTrue("Should return to idle after sustained silence", engine.isIdle)

        // Idle wave stays subtle and bounded
        val maxIdle = (0 until engine.activeBarCount).maxOf { engine.bars[it] }
        assertTrue("Idle wave should be visible (> 0.02), got $maxIdle", maxIdle > 0.02f)
        assertTrue("Idle wave should stay subtle (< 0.35), got $maxIdle", maxIdle < 0.35f)
        assertEquals(0f, engine.centers[engine.activeBarCount / 2], 1e-4f)
    }

    @Test fun legacyIdleWaitsCalmlyThenSlowlyTransitionsAndResetsOnVisibility() {
        val engine = SpectrumEngine(SpectrumConfig(idleStyle = IdleStyle.LEGACY, barCount = 48))
        // Starts cleanly in Modern idle (legacyIdleMix == 0)
        assertEquals(0f, engine.legacyIdleMix, 1e-4f)

        val pcm = sinePcm(440f, amp = 0.9f)
        repeat(30) {
            engine.onPcm16(pcm, 44100)
            engine.step(1f / 60f)
        }
        assertEquals(0f, engine.legacyIdleMix, 1e-4f)

        // Silence: holds in Modern calm idle for ~3.5 s before legacy squiggly starts
        engine.onSilence()
        repeat(180) { engine.step(1f / 60f) } // 3.0 s
        assertEquals("Legacy ribbon should still be waiting during 3.5 s delay", 0f, engine.legacyIdleMix, 1e-4f)
        val modernIdleMax = (0 until engine.activeBarCount).maxOf { engine.bars[it] }
        assertTrue("Modern calm idle should be active during legacy delay (got $modernIdleMax)", modernIdleMax > 0.02f)

        // At ~6.0 s (2.5 s into the slow 5.0 s morph), legacyIdleMix is halfway
        repeat(180) { engine.step(1f / 60f) }
        assertTrue("Legacy ribbon should be slowly morphing (got ${engine.legacyIdleMix})", engine.legacyIdleMix in 0.35f..0.65f)

        // After ~9.0 s total, legacyIdleMix reaches 1.0
        repeat(180) { engine.step(1f / 60f) }
        assertEquals(1f, engine.legacyIdleMix, 1e-4f)
        assertTrue("Legacy ribbon tick should advance (got ${engine.legacyRibbonTick})", engine.legacyRibbonTick > 120f)

        // Returning from another app resets back to Modern idle
        engine.resetToModernIdle()
        assertEquals(0f, engine.legacyIdleMix, 1e-4f)
        engine.step(1f / 60f)
        assertEquals(0f, engine.legacyIdleMix, 1e-4f)
    }

    @Test fun dspPerformanceStaysWellUnderOneMillisecondPerFrame() {
        val engine = SpectrumEngine(SpectrumConfig(barCount = 64, idleStyle = IdleStyle.LEGACY))
        val pcm = sinePcm(880f, amp = 0.7f)
        // Warm up JIT
        repeat(100) {
            engine.onPcm16(pcm, 44100)
            engine.step(1f / 60f)
        }
        val frames = 1000
        val startNs = System.nanoTime()
        repeat(frames) {
            engine.onPcm16(pcm, 44100)
            engine.step(1f / 60f)
        }
        val avgMs = (System.nanoTime() - startNs) / 1_000_000.0 / frames
        assertTrue("Expected CPU DSP < 1.0 ms/frame, got %.3f ms".format(avgMs), avgMs < 1.0)
    }

    @Test fun transformRotates360PerPageKeepingBarsInPlace() {
        // 5-page launcher (xOffsetStep = 0.25): each page swipe is a full 360° so bars stay left-to-right
        assertEquals(0f, Transform.rotationFor(0f, 0.25f, enabled = true), 1e-4f)
        assertEquals(360f, Transform.rotationFor(0.25f, 0.25f, enabled = true), 1e-4f)
        assertEquals(720f, Transform.rotationFor(0.50f, 0.25f, enabled = true), 1e-4f)
        // Fallback when xOffsetStep == 0: 4 full turns across 0..1
        assertEquals(1440f, Transform.rotationFor(1f, 0f, enabled = true), 1e-4f)
        // Disabled -> 0°
        assertEquals(0f, Transform.rotationFor(0.5f, 0.25f, enabled = false), 1e-4f)
        // Smooth pulse: 1x at 0°/360°, 2x at 180° mid-swipe
        assertEquals(1f, Transform.pulse(0f), 1e-4f)
        assertEquals(2f, Transform.pulse(180f), 1e-4f)
        assertEquals(1f, Transform.pulse(360f), 1e-4f)
        assertEquals(2f, Transform.pulse(540f), 1e-4f)
    }
}
