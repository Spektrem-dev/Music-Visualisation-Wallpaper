package com.example.spectrum.aurora.audio

import android.content.Context
import com.example.spectrum.PlaybackCaptureHub
import com.example.spectrum.WaveCapture
import com.example.spectrum.WaveDelay
import com.example.spectrum.aurora.model.AURORA_FFT_SIZE
import com.example.spectrum.aurora.model.SyntheticScenario
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Unified audio frame provider shared identically by the live wallpaper (`AuroraRenderThread`)
 * and the in-app embedded preview (`AuroraLivePreviewView`).
 *
 * Automatically chooses between:
 *  1. Built-in [SyntheticScenario] simulation (when active in Scenario Director)
 *  2. 16-bit float PCM from [PlaybackCaptureHub] (when enabled)
 *  3. 8-bit `Visualizer(0)` via [WaveCapture] + [WaveDelay] Bluetooth latency sync
 */
class AuroraAudioSource(context: Context) {

    private val waveCapture = WaveCapture(context.applicationContext)
    private val delayRing = WaveDelay()
    private val rawBytes = ByteArray(AURORA_FFT_SIZE) { 0x80.toByte() }
    private val delayedBytes = ByteArray(AURORA_FFT_SIZE) { 0x80.toByte() }
    private val floatBuffer = FloatArray(AURORA_FFT_SIZE)
    private val synthRng = Random(197)

    var captureStarted: Boolean = false
        private set

    var sourceLabel: String = "8-bit Visualizer"
        private set

    val visualizerStatus: String
        get() = waveCapture.status

    private var synthClockSec: Double = 0.0
    private var lastScenario: SyntheticScenario = SyntheticScenario.LIVE_AUDIO

    fun start() {
        if (!captureStarted) {
            waveCapture.start()
            captureStarted = true
            delayRing.clear()
        }
    }

    fun stop() {
        if (captureStarted) {
            waveCapture.release()
            captureStarted = false
            delayRing.clear()
        }
    }

    /**
     * Polls one audio frame and feeds [analyzer] directly so zero buffers are copied or allocated.
     */
    fun pollInto(
        analyzer: AuroraSpectrumAnalyzer,
        nowNs: Long,
        dt: Double,
        fps: Double,
        syncDelayMs: Int,
        scenario: SyntheticScenario = SyntheticScenario.LIVE_AUDIO
    ) {
        if (scenario != lastScenario) {
            lastScenario = scenario
            synthClockSec = 0.0
        }

        // 1. Synthetic Scenario Simulator (for Scenario Director testing)
        if (scenario != SyntheticScenario.LIVE_AUDIO) {
            val sr = 44100
            AuroraScenarioSynthesizer.fillWindow(scenario, synthClockSec, sr, synthRng, floatBuffer)
            synthClockSec += dt.coerceIn(0.004, 0.1)
            sourceLabel = "Scenario Sim (${scenario.label})"
            analyzer.updateFloats(floatBuffer, sr, fps)
            return
        }

        // 2. High-precision 16-bit PCM capture
        if (PlaybackCaptureHub.active && PlaybackCaptureHub.readLatestFloat(floatBuffer)) {
            delayRing.clear()
            sourceLabel = "16-bit PCM"
            analyzer.updateFloats(floatBuffer, PlaybackCaptureHub.sampleRateHz, fps)
            return
        }

        // 3. Default 8-bit Visualizer(0) + optional Bluetooth sync delay
        sourceLabel = "8-bit Visualizer"
        if (captureStarted) {
            if (!waveCapture.poll(rawBytes)) {
                rawBytes.fill(0x80.toByte())
            }
        } else {
            rawBytes.fill(0x80.toByte())
        }

        val feedBytes = if (captureStarted && syncDelayMs > 0) {
            delayRing.push(nowNs, rawBytes)
            if (delayRing.get(nowNs - syncDelayMs * 1_000_000L, delayedBytes)) delayedBytes else rawBytes
        } else {
            delayRing.clear()
            rawBytes
        }
        analyzer.updateBytes(feedBytes, waveCapture.samplingRateHz, fps)
    }
}

/**
 * Pure-Kotlin deterministic audio synthesizer for Scenario Director testing and unit tests.
 */
object AuroraScenarioSynthesizer {

    fun fillWindow(
        scenario: SyntheticScenario,
        tBaseSec: Double,
        sampleRateHz: Int,
        rng: Random,
        out: FloatArray
    ) {
        for (i in out.indices) {
            val t = tBaseSec + i.toDouble() / sampleRateHz
            out[i] = sampleAt(scenario, t, rng).coerceIn(-1.0, 1.0).toFloat()
        }
    }

    private fun sampleAt(scenario: SyntheticScenario, t: Double, rng: Random): Double = when (scenario) {
        SyntheticScenario.LIVE_AUDIO -> 0.0

        SyntheticScenario.WAKE_BURST -> {
            // Repeats a 4.0s cycle: 1.4s dead silence -> sudden 125 BPM punchy groove
            val cycle = t % 4.0
            if (cycle < 1.4) {
                0.0
            } else {
                val beat = (cycle - 1.4) % 0.48
                val kick = if (beat < 0.22) 0.85 * exp(-beat / 0.055) * sin(2.0 * PI * 54.0 * beat) else 0.0
                val chord = 0.22 * sin(2.0 * PI * 220.0 * t) + 0.16 * sin(2.0 * PI * 440.0 * t)
                kick + chord
            }
        }

        SyntheticScenario.QUIET_TICK -> {
            // Sparse quiet drone + crisp 48 BPM (1.25s) high-frequency tambour tick
            val tickPhase = t % 1.25
            val tick = if (tickPhase < 0.025) {
                0.24 * exp(-tickPhase / 0.007) * (
                    0.6 * sin(2.0 * PI * 5200.0 * t) +
                        0.4 * sin(2.0 * PI * 9400.0 * t)
                    )
            } else 0.0
            val drone = 0.06 * sin(2.0 * PI * 110.0 * t) + 0.04 * sin(2.0 * PI * 164.8 * t)
            tick + drone
        }

        SyntheticScenario.SLOW_BUILD -> {
            // 12s rising crescendo loop climbing +18 dB across bass, mids, and upper harmonics
            val cycle = t % 12.0
            val ramp = 0.08 + 0.78 * (cycle / 12.0)
            val pulse = 0.88 + 0.12 * sin(2.0 * PI * 2.0 * t)
            ramp * pulse * (
                0.42 * sin(2.0 * PI * 65.4 * t) +
                    0.30 * sin(2.0 * PI * 196.0 * t) +
                    0.22 * sin(2.0 * PI * 523.25 * t) +
                    (if (cycle > 4.0) 0.24 * sin(2.0 * PI * 1568.0 * t) else 0.0) +
                    (if (cycle > 7.5) 0.20 * sin(2.0 * PI * 4698.0 * t) else 0.0)
                )
        }

        SyntheticScenario.HARD_DROP -> {
            // 126 BPM (0.476s beat): Kick on beats 1 & 3, Snare on beats 2 & 4, Hi-hat on 8ths + warm bassline
            val bar = t % (0.47619 * 2.0)
            val beat = t % 0.47619
            val eighth = t % 0.238095
            val isKickBeat = bar < 0.47619
            val kick = if (isKickBeat && beat < 0.24) {
                0.88 * exp(-beat / 0.055) * sin(2.0 * PI * 52.0 * beat)
            } else 0.0
            val snare = if (!isKickBeat && beat < 0.075) {
                val env = exp(-beat / 0.025)
                env * (0.42 * rng.nextDouble(-1.0, 1.0) + 0.28 * sin(2.0 * PI * 1850.0 * t) + 0.22 * sin(2.0 * PI * 5600.0 * t))
            } else 0.0
            val hat = if (eighth > 0.119 && eighth < 0.142) {
                0.28 * exp(-(eighth - 0.119) / 0.006) * sin(2.0 * PI * 10800.0 * t)
            } else 0.0
            val subBass = 0.24 * sin(2.0 * PI * 82.4 * t) + 0.14 * sin(2.0 * PI * 329.6 * t)
            kick + snare + hat + subBass
        }

        SyntheticScenario.LOUD_WALL -> {
            // Heavy sustained chorus / drop wall-of-sound to exercise ribbon anti-smear crispness ceiling
            val beat = t % 0.44
            val punch = if (beat < 0.18) 0.55 * exp(-beat / 0.06) * sin(2.0 * PI * 50.0 * beat) else 0.0
            val wall = 0.50 * sin(2.0 * PI * 61.7 * t) +
                0.35 * sin(2.0 * PI * 123.5 * t) +
                0.28 * sin(2.0 * PI * 493.9 * t) +
                0.22 * sin(2.0 * PI * 1975.5 * t) +
                0.15 * sin(2.0 * PI * 6200.0 * t)
            punch + wall
        }
    }
}
