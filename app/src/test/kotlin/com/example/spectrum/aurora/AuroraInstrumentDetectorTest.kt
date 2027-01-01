package com.example.spectrum.aurora

import com.example.spectrum.TestTones
import com.example.spectrum.aurora.audio.AuroraInstrumentDetector
import com.example.spectrum.aurora.audio.AuroraSpectrumAnalyzer
import com.example.spectrum.aurora.engine.AuroraEngine
import com.example.spectrum.aurora.model.AURORA_FFT_SIZE
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.aurora.model.ScenarioTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class AuroraInstrumentDetectorTest {

    private val sr = 44100
    private val fps = 60.0

    private fun runSyntheticMix(
        seconds: Double,
        detector: AuroraInstrumentDetector,
        bpm: Double = 120.0,
        sampleFn: (Double) -> Double,
        onFrame: (Double) -> Unit = {}
    ) {
        val analyzer = AuroraSpectrumAnalyzer()
        val totalSamples = (seconds * sr).toInt() + AURORA_FFT_SIZE
        val pcm = FloatArray(totalSamples) { idx -> sampleFn(idx.toDouble() / sr).coerceIn(-1.0, 1.0).toFloat() }
        val window = FloatArray(AURORA_FFT_SIZE)
        val frames = (seconds * fps).toInt()
        for (f in 0 until frames) {
            val start = (f * sr / fps).toInt()
            System.arraycopy(pcm, start, window, 0, AURORA_FFT_SIZE)
            analyzer.updateFloats(window, sr, fps)
            detector.update(
                band6Db = analyzer.band6Db,
                band6RiseDb = analyzer.band6RiseDb,
                band3Db = analyzer.band3Db,
                silent = !analyzer.isSounding,
                dt = 1.0 / fps,
                bpm = bpm,
                consumeBusTriggers = false
            )
            onFrame(f / fps)
        }
    }

    @Test
    fun kickIsDetectedWithZeroFalseSnareOrHatCrossTriggers() {
        val detector = AuroraInstrumentDetector()
        val kickTimes = ArrayList<Double>()
        var seen = 0

        runSyntheticMix(
            seconds = 18.0,
            detector = detector,
            bpm = 120.0,
            sampleFn = { t ->
                val phase = t % 0.5
                val kick = if (phase < 0.28) 0.90 * exp(-phase / 0.05) * sin(2.0 * PI * 52.0 * phase) else 0.0
                kick + 0.04 * sin(2.0 * PI * 220.0 * t) + 0.04 * sin(2.0 * PI * 330.0 * t)
            },
            onFrame = { t ->
                while (seen < detector.kickHits) {
                    kickTimes.add(t)
                    seen++
                }
            }
        )

        val expectedBeats = (1 until 35).map { it * 0.5 }
        val matched = expectedBeats.count { b -> kickTimes.any { it in (b - 0.04)..(b + 0.20) } }
        assertTrue("Expected >= 90% kicks found, got $matched/${expectedBeats.size}", matched >= (expectedBeats.size * 0.9).toInt())
        assertEquals("Pure kick mix must NOT cross-trigger Snare", 0, detector.snareHits)
        assertEquals("Pure kick mix must NOT cross-trigger Hi-Hat", 0, detector.hatHits)
    }

    @Test
    fun hiHatIsDetectedWithZeroFalseSnareOrKickCrossTriggers() {
        val detector = AuroraInstrumentDetector()
        runSyntheticMix(
            seconds = 16.0,
            detector = detector,
            bpm = 120.0,
            sampleFn = { t ->
                val phase = t % 0.25
                if (phase < 0.022) {
                    val env = sin(PI * phase / 0.022)
                    0.42 * env * env * sin(2.0 * PI * 10400.0 * t)
                } else 0.0
            }
        )

        assertTrue("Expected crisp hi-hat detection (>= 50 of 63), got ${detector.hatHits}", detector.hatHits >= 50)
        assertEquals("Narrowband hi-hat must NOT false-trigger Kick", 0, detector.kickHits)
        assertEquals("Narrowband hi-hat must NOT false-trigger Snare", 0, detector.snareHits)
    }

    @Test
    fun broadbandSnareIsDetectedCleanlyWithoutFalseKicks() {
        val rng = Random(19)
        val noise = DoubleArray((18.0 * sr).toInt() + sr) { rng.nextDouble(-1.0, 1.0) }
        val detector = AuroraInstrumentDetector()

        runSyntheticMix(
            seconds = 18.0,
            detector = detector,
            bpm = 120.0,
            sampleFn = { t ->
                val phase = (t + 0.25) % 0.5
                if (phase < 0.06) {
                    0.38 * noise[(t * sr).toInt()] * sin(PI * phase / 0.06)
                } else 0.0
            }
        )

        assertTrue("Expected broadband snare hits >= 26, got ${detector.snareHits}", detector.snareHits >= 26)
        assertEquals("Snare noise burst must NOT false-trigger Kick", 0, detector.kickHits)
    }

    @Test
    fun vocalSwellProducesZeroFalseKickTriggers() {
        val detector = AuroraInstrumentDetector()
        val vocalPcm = TestTones.render(TestTones.Test.VOCALS, seconds = 12)
        val analyzer = AuroraSpectrumAnalyzer()
        val window = FloatArray(AURORA_FFT_SIZE)
        val frames = (11.5 * fps).toInt()
        for (f in 0 until frames) {
            val start = (f * TestTones.RATE / fps).toInt()
            for (i in 0 until AURORA_FFT_SIZE) {
                window[i] = vocalPcm[start + i] / 32768f
            }
            analyzer.updateFloats(window, TestTones.RATE, fps)
            detector.update(
                band6Db = analyzer.band6Db,
                band6RiseDb = analyzer.band6RiseDb,
                band3Db = analyzer.band3Db,
                silent = !analyzer.isSounding,
                dt = 1.0 / fps,
                bpm = 120.0,
                consumeBusTriggers = false
            )
        }
        assertEquals("Vocal harmonic swells must NOT trigger Kick", 0, detector.kickHits)
        assertEquals("Vocal harmonic swells must NOT trigger Snare", 0, detector.snareHits)
    }

    @Test
    fun fullMountainsCrescendoDropAndScenarioLifecycle() {
        val simFps = 38.0
        val dt = 1.0 / simFps
        val duration = 219.0
        val engine = AuroraEngine()
        val config = AuroraConfig()
        val wave = ByteArray(AURORA_FFT_SIZE)
        val rng = Random(42)

        val tickLen = (0.035 * sr).toInt()
        val tickGrain = DoubleArray(tickLen) { i ->
            val u = i.toDouble() / sr
            val n = rng.nextDouble(-1.0, 1.0)
            val tone = sin(2.0 * PI * 4200.0 * u) * 0.6 + sin(2.0 * PI * 6800.0 * u) * 0.4
            (0.65 * tone + 0.35 * n) * exp(-u / 0.008)
        }

        val frames = (duration * simFps).toInt()
        var lockedIntroBpm = 0.0
        var sawBuildScenario = false
        var sawDropScenario = false
        var maxBuildInCrescendo = 0.0
        var maxDropAtClimax = 0.0
        var maxBeatZoom = 0.0

        for (f in 0 until frames) {
            val tBase = f * dt
            for (i in 0 until AURORA_FFT_SIZE) {
                val t = tBase + i.toDouble() / sr
                val tickPhase = t % 1.25
                val tickIdx = (tickPhase * sr).toInt()
                val tickAmp = when {
                    t < 100.0 -> 0.22
                    t < 150.0 -> 0.24
                    t < 185.0 -> 0.20
                    else -> 0.18 * ((219.0 - t) / 34.0).coerceIn(0.0, 1.0)
                }
                val tick = if (tickIdx in 0 until tickLen) tickAmp * tickGrain[tickIdx] else 0.0

                val padGain = when {
                    t < 100.0 -> 0.04 + 0.06 * (t / 100.0)
                    t < 150.0 -> 0.10 + 0.42 * ((t - 100.0) / 50.0)
                    t < 185.0 -> 0.85
                    else -> 0.08 * ((219.0 - t) / 34.0).coerceIn(0.0, 1.0)
                }
                val swell = 0.85 + 0.15 * sin(2.0 * PI * 0.09 * t)
                val drone = padGain * swell * (
                    0.45 * sin(2.0 * PI * 65.4 * t) +
                        0.30 * sin(2.0 * PI * 130.8 * t) +
                        (if (t >= 100.0) 0.20 * sin(2.0 * PI * 196.0 * t) else 0.0) +
                        (if (t >= 120.0) 0.18 * sin(2.0 * PI * 329.6 * t) else 0.0) +
                        (if (t >= 135.0) 0.15 * sin(2.0 * PI * 523.3 * t) else 0.0) +
                        (if (t >= 150.0 && t < 185.0) 0.25 * sin(2.0 * PI * 1046.5 * t) else 0.0)
                    )

                val boomPhase = t % 2.5
                val boom = if (t in 150.0..185.0 && boomPhase < 0.4) {
                    0.55 * exp(-boomPhase / 0.15) * sin(2.0 * PI * 55.0 * boomPhase)
                } else 0.0

                val s = (tick + drone + boom).coerceIn(-1.0, 1.0)
                wave[i] = (128 + 127 * s).toInt().coerceIn(0, 255).toByte()
            }

            engine.spectrum.updateBytes(wave, sr, simFps)
            engine.step(
                dt = dt,
                activeFps = 38,
                aspectX = 0.45,
                aspectY = 1.0,
                config = config,
                respectDirectorBus = false
            )

            if (tBase in 20.0..95.0 && lockedIntroBpm == 0.0 && engine.tempo.bpm > 0.0) {
                lockedIntroBpm = engine.tempo.bpm
            }
            if (tBase in 100.0..150.0) {
                maxBuildInCrescendo = maxOf(maxBuildInCrescendo, engine.instruments.buildUp)
                if (engine.instruments.scenario == ScenarioTag.BUILD_UP_RAMP) sawBuildScenario = true
            }
            if (tBase in 150.0..156.0) {
                maxDropAtClimax = maxOf(maxDropAtClimax, engine.instruments.drop)
                if (engine.instruments.scenario == ScenarioTag.CLIMAX_DROP) sawDropScenario = true
            }
            maxBeatZoom = maxOf(maxBeatZoom, engine.core.beatZoomQ3)
        }

        assertTrue(
            "Expected ~48 or ~96 BPM lock during intro ticking, got $lockedIntroBpm",
            abs(lockedIntroBpm - 48.0) < 3.5 || abs(lockedIntroBpm - 96.0) < 5.0
        )
        assertTrue("Expected Build-Up > 0.5 during crescendo, got $maxBuildInCrescendo", maxBuildInCrescendo > 0.5)
        assertTrue("Expected BUILD_UP_RAMP scenario tag", sawBuildScenario)
        assertTrue("Expected Drop > 0.5 at climax, got $maxDropAtClimax", maxDropAtClimax > 0.5)
        assertTrue("Expected CLIMAX_DROP scenario tag", sawDropScenario)
        assertTrue("Expected beatZoomQ3 bounded <= 5.5, got $maxBeatZoom", maxBeatZoom <= 5.5)
    }
}
