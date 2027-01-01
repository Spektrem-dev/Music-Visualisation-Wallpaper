package com.example.spectrum

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin DSP and animation core for the rebuilt minimalist Spektrem wallpaper
 * (zero Android dependencies, fully unit-testable).
 */
object Spectrum {
    const val MAX_BARS = 64
    const val CAPTURE_SIZE = 1024
    const val FFT_BINS = CAPTURE_SIZE / 2
    const val SILENCE_TIMEOUT_MS = 3000L

    // Frequency layout: warped-log mapping (45 Hz .. 12 kHz) so bass, vocals, and treble stay balanced.
    const val F_LO = 45f
    const val F_HI = 12000f
    const val WARP_HZ = 180f
    const val TILT_PIVOT_HZ = 1000f
    const val TILT_DB_PER_OCTAVE = 3.0f

    // Zone crossover frequencies (Hz) for Bass / Vocals / Treble sliders.
    const val BASS_END_HZ = 220f
    const val VOCAL_START_HZ = 380f
    const val VOCAL_END_HZ = 3000f
    const val TREBLE_START_HZ = 5500f

    // Noise gates and AGC floor for 8-bit Visualizer FFT and 16-bit float PCM FFT.
    const val GATE_MAG2_BYTE = 3.5f
    const val RAW_FLOOR_BYTE = 24f
    const val GATE_MAG2_PCM = 1.0e-6f
    const val RAW_FLOOR_PCM = 2.0e-5f
}

/**
 * Allocation-free radix-2 Cooley-Tukey real FFT with Hann windowing for 16-bit float PCM input.
 */
class RealFft(val size: Int = Spectrum.CAPTURE_SIZE) {
    init {
        require(size > 0 && (size and (size - 1)) == 0) { "FFT size must be power of two, got $size" }
    }

    private val bits = Integer.numberOfTrailingZeros(size)
    private val bitRev = IntArray(size) { i ->
        var x = i
        var r = 0
        repeat(bits) { r = (r shl 1) or (x and 1); x = x shr 1 }
        r
    }
    private val hann = FloatArray(size) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (size - 1)))).toFloat()
    }
    private val twCos = FloatArray(size / 2) { i -> cos(2.0 * PI * i / size).toFloat() }
    private val twSin = FloatArray(size / 2) { i -> (-sin(2.0 * PI * i / size)).toFloat() }
    private val re = FloatArray(size)
    private val im = FloatArray(size)

    /**
     * Computes power spectrum (magnitude^2) for bins `0 until size / 2` from mono float PCM in `-1..1`.
     * Normalized by `(size / 4)^2` so a full-scale sine wave peaks near `1.0`.
     */
    fun computeMagSq(pcm: FloatArray, outMagSq: FloatArray) {
        val n = size
        val limit = min(pcm.size, n)
        for (i in 0 until limit) {
            val rev = bitRev[i]
            re[rev] = pcm[i] * hann[i]
            im[rev] = 0f
        }
        for (i in limit until n) {
            val rev = bitRev[i]
            re[rev] = 0f
            im[rev] = 0f
        }

        var len = 2
        while (len <= n) {
            val half = len shr 1
            val step = n / len
            var i = 0
            while (i < n) {
                var tw = 0
                for (j in 0 until half) {
                    val uRe = re[i + j]
                    val uIm = im[i + j]
                    val k = i + j + half
                    val c = twCos[tw]
                    val s = twSin[tw]
                    val vRe = re[k] * c - im[k] * s
                    val vIm = re[k] * s + im[k] * c
                    re[i + j] = uRe + vRe
                    im[i + j] = uIm + vIm
                    re[k] = uRe - vRe
                    im[k] = uIm - vIm
                    tw += step
                }
                i += len
            }
            len = len shl 1
        }

        val norm = 1f / ((n * 0.25f) * (n * 0.25f))
        val bins = min(outMagSq.size, n / 2)
        for (b in 0 until bins) {
            outMagSq[b] = (re[b] * re[b] + im[b] * im[b]) * norm
        }
    }
}

/**
 * Core minimalist spectrum analyzer + physics + serene idle wave generator.
 *
 * Accepts either 16-bit float PCM (via [onPcm16]) or Android 8-bit `Visualizer.getFft()` bytes
 * (via [onVisualizerFft]), maps frequencies cleanly into [activeBarCount] bars, applies adaptive gain,
 * frame-rate-independent smoothing, peak-hold caps, and cross-fades smoothly into a calm idle horizon
 * wave during silence.
 */
class SpectrumEngine(initialConfig: SpectrumConfig = SpectrumConfig()) {

    var config: SpectrumConfig = initialConfig.normalized()
        private set

    val activeBarCount: Int get() = config.barCount

    /** Final rendered bar heights in `0f..1f` (entries `0 until activeBarCount`). */
    val bars = FloatArray(Spectrum.MAX_BARS)

    /** Final peak-hold cap positions in `0f..1f` (entries `0 until activeBarCount`). */
    val peaks = FloatArray(Spectrum.MAX_BARS)

    /** Vertical center offset in `-1f..1f` (0 for live & modern idle; squiggly offset for legacy idle). */
    val centers = FloatArray(Spectrum.MAX_BARS)

    /** Smoothed overall musical energy in `0f..1f`. */
    var energy: Float = 0f
        private set

    /** True when the engine is currently in silence / idle wave mode. */
    var isIdle: Boolean = true
        private set

    /** Smooth transition progress (`0f..1f`) from Modern idle into the Legacy squiggly ribbon. */
    val legacyIdleMix: Float
        get() = if (config.idleStyle == IdleStyle.LEGACY) legacyRamp.coerceIn(0f, 1f) else 0f

    /** Current 60 Hz phase tick for the analytical per-pixel Legacy squiggly ribbon shader. */
    val legacyRibbonTick: Float
        get() = legacyTick.toFloat()

    private val fft = RealFft(Spectrum.CAPTURE_SIZE)
    private val magSq = FloatArray(Spectrum.FFT_BINS)
    private val targetBars = FloatArray(Spectrum.MAX_BARS)
    private val liveBars = FloatArray(Spectrum.MAX_BARS)
    private val idleBars = FloatArray(Spectrum.MAX_BARS)
    private val livePeaks = FloatArray(Spectrum.MAX_BARS)
    private val peakHoldSec = FloatArray(Spectrum.MAX_BARS)
    private val tempSmooth = FloatArray(Spectrum.MAX_BARS)

    // Precomputed frequency-to-bar table (rebuilt only when barCount, fftSize, or sampleRate changes).
    private var tableBarCount = -1
    private var tableBins = -1
    private var tableRate = -1
    private val barLoBin = IntArray(Spectrum.MAX_BARS)
    private val barHiBin = IntArray(Spectrum.MAX_BARS)
    private val barCenterHz = FloatArray(Spectrum.MAX_BARS)
    private val barWeight = FloatArray(Spectrum.MAX_BARS)

    // Adaptive gain reference (tracks recent loudest bars smoothly so quiet and loud tracks both look great).
    private var agcRef = 0.25f
    /** Blend from live music (0) -> Modern calm idle (1). Always starts in Modern calm idle. */
    private var modernIdleRamp = 1f
    /** Blend from Modern calm idle (0) -> Legacy squiggly ribbon (1) after the 3.5 s delay. */
    private var legacyRamp = 0f
    private var quietSec = 0f
    private var idlePhase = 0.0
    private var legacyTick = 95.0
    private var hasSignal = false

    /**
     * Resets the wallpaper back to the beginning (Modern calm idle) whenever the user returns
     * to the home screen from another app or the app drawer.
     */
    fun resetToModernIdle() {
        hasSignal = false
        quietSec = 0f
        modernIdleRamp = 1f
        legacyRamp = 0f
        targetBars.fill(0f)
        liveBars.fill(0f)
        livePeaks.fill(0f)
        peakHoldSec.fill(0f)
        centers.fill(0f)
    }

    fun setConfig(newConfig: SpectrumConfig) {
        val c = newConfig.normalized()
        if (c == config) return
        val barsChanged = c.barCount != config.barCount
        config = c
        if (barsChanged) {
            tableBarCount = -1
            targetBars.fill(0f)
            liveBars.fill(0f)
            idleBars.fill(0f)
            centers.fill(0f)
            livePeaks.fill(0f)
            peakHoldSec.fill(0f)
        } else if (tableBarCount > 0) {
            rebuildWeights()
        }
    }

    /** Ingests 16-bit mono float PCM samples (`-1..1`) from [PlaybackCaptureHub]. */
    fun onPcm16(pcm: FloatArray, sampleRateHz: Int) {
        fft.computeMagSq(pcm, magSq)
        ingestMagSq(
            bins = Spectrum.FFT_BINS,
            sampleRateHz = sampleRateHz,
            gateMag2 = Spectrum.GATE_MAG2_PCM,
            rawFloor = Spectrum.RAW_FLOOR_PCM,
        )
    }

    /** Ingests 8-bit FFT bytes from Android `Visualizer.getFft()`. */
    fun onVisualizerFft(fftBytes: ByteArray, size: Int = fftBytes.size, sampleRateHz: Int = 44100) {
        val bins = min(size / 2, Spectrum.FFT_BINS)
        if (bins <= 2) {
            onSilence()
            return
        }
        magSq[0] = 0f
        for (i in 1 until bins) {
            val re = fftBytes[i * 2].toFloat()
            val im = fftBytes[i * 2 + 1].toFloat()
            magSq[i] = re * re + im * im
        }
        ingestMagSq(
            bins = bins,
            sampleRateHz = sampleRateHz,
            gateMag2 = Spectrum.GATE_MAG2_BYTE,
            rawFloor = Spectrum.RAW_FLOOR_BYTE,
        )
    }

    /** Marks current audio as silent so the visualizer glides smoothly into its idle horizon wave. */
    fun onSilence() {
        hasSignal = false
        targetBars.fill(0f)
    }

    private fun ingestMagSq(bins: Int, sampleRateHz: Int, gateMag2: Float, rawFloor: Float) {
        ensureTable(config.barCount, bins, sampleRateHz)
        val count = config.barCount

        var maxRaw = 0f
        for (i in 1 until bins) {
            val m = magSq[i]
            if (m > maxRaw) maxRaw = m
        }

        if (maxRaw < gateMag2) {
            onSilence()
            return
        }
        hasSignal = true

        // Raw-floor scaling prevents near-silence quantization noise from being blown up by AGC.
        val floorScale = min(1f, sqrt(maxRaw / rawFloor))
        var framePeak = 0f

        for (b in 0 until count) {
            val lo = barLoBin[b]
            val hi = barHiBin[b]
            var acc = 0f
            var peak = 0f
            var n = 0
            for (k in lo..hi) {
                val m = magSq[k]
                if (m >= gateMag2) {
                    val v = sqrt(m)
                    acc += v
                    if (v > peak) peak = v
                }
                n++
            }
            // Blend mean and peak (60/40) for crisp transients without jittery single-bin spikes.
            val mean = if (n > 0) acc / n else 0f
            val raw = (0.6f * peak + 0.4f * mean) * barWeight[b]
            tempSmooth[b] = raw
            if (raw > framePeak) framePeak = raw
        }

        // Smooth adaptive gain: fast rise on sudden loudness, gentle decay on quiet passages.
        if (framePeak > agcRef) {
            agcRef = agcRef * 0.65f + framePeak * 0.35f
        } else {
            agcRef = max(agcRef * 0.992f, 1e-4f)
        }

        val invRef = 1f / max(agcRef, 1e-4f)
        val heightScale = config.heightPct / 100f
        for (b in 0 until count) {
            // Soft perceptual compression (x^0.82) keeps bars readable and clean across dynamic ranges.
            val norm = (tempSmooth[b] * invRef).coerceIn(0f, 1.4f)
            val shaped = norm.pow(0.82f) * floorScale * heightScale
            targetBars[b] = shaped.coerceIn(0f, 1f)
        }
    }

    /**
     * Advances animation physics by [dtSec] seconds (clamped to `0.001..0.1` for stability).
     * Frame-rate independent across 30/60/90/120 Hz displays.
     */
    fun step(dtSec: Float) {
        val dt = dtSec.coerceIn(0.001f, 0.1f)
        val count = config.barCount

        // Attack is snappy (~18 ms); decay time scales cleanly with smoothnessPct (60 ms .. 320 ms).
        val attackAlpha = 1f - exp(-dt / 0.018f)
        val decayTau = 0.06f + (config.smoothnessPct / 100f) * 0.26f
        val decayAlpha = 1f - exp(-dt / decayTau)

        // Update live bars + peak-hold caps.
        var sumEnergy = 0f
        for (b in 0 until count) {
            val target = targetBars[b]
            val cur = liveBars[b]
            val next = if (target > cur) {
                cur + (target - cur) * attackAlpha
            } else {
                cur + (target - cur) * decayAlpha
            }
            liveBars[b] = if (next < 0.001f) 0f else next
            sumEnergy += liveBars[b]

            // Peak-hold: snaps up immediately, holds for 160 ms, then glides down smoothly.
            if (liveBars[b] >= livePeaks[b]) {
                livePeaks[b] = liveBars[b]
                peakHoldSec[b] = 0.16f
            } else if (peakHoldSec[b] > 0f) {
                peakHoldSec[b] -= dt
            } else {
                livePeaks[b] = max(liveBars[b], livePeaks[b] - dt * 0.72f)
            }
        }

        val liveEnergy = if (count > 0) (sumEnergy / count).coerceIn(0f, 1f) else 0f

        // Smooth, intentional idle transitions:
        // 1. When music stops (or on fresh visibility), settle into the Modern calm idle (~0.9 s).
        // 2. In Legacy mode, hold calmly in Modern idle for 3.5 s, then slowly and intentionally
        //    morph over 5.0 s into the smooth squiggly ribbon.
        if (hasSignal) {
            quietSec = 0f
            modernIdleRamp = max(0f, modernIdleRamp - dt / 0.30f)
            legacyRamp = max(0f, legacyRamp - dt / 0.45f)
        } else {
            quietSec += dt
            modernIdleRamp = min(1f, modernIdleRamp + dt / 0.90f)
            if (config.idleStyle == IdleStyle.LEGACY) {
                if (quietSec >= 3.5f) {
                    if (legacyRamp == 0f) {
                        legacyTick = 95.0
                    }
                    legacyRamp = min(1f, legacyRamp + dt / 5.0f)
                } else {
                    legacyRamp = max(0f, legacyRamp - dt / 0.45f)
                }
            } else {
                legacyRamp = max(0f, legacyRamp - dt / 0.70f)
            }
        }

        val idleWeight = smoothstep01(modernIdleRamp)
        val liveWeight = 1f - idleWeight
        isIdle = !hasSignal && modernIdleRamp >= 0.99f &&
            (config.idleStyle == IdleStyle.MODERN || legacyRamp >= 0.99f)

        // Advance both Modern calm idle motion and Legacy 60 Hz squiggly phase smoothly.
        idlePhase += dt * 1.15
        if (legacyRamp > 0f) {
            legacyTick += dt * 60.0
        }
        val idleAttack = 1f - exp(-dt / 0.08f)
        val idleDecay = 1f - exp(-dt / 0.26f)
        val swell = 0.72f + 0.28f * sin(idlePhase * 0.43).toFloat()

        val heightScale = config.heightPct / 100f
        val isWaveStyle = config.style == SpectrumStyle.WAVEFORM

        // Always compute Modern calm idle motion so both Modern mode and Legacy's pre-delay period
        // show smooth, organic movement instead of a flat straight line.
        for (b in 0 until count) {
            val u = if (count > 1) b.toFloat() / (count - 1) else 0.5f
            val env = 0.38f + 0.62f * sin(u * PI).toFloat().pow(0.6f)
            val lowLobe = max(0f, sin(u * 9.5 - idlePhase * 1.25 + 0.4).toFloat()).pow(1.4f)
            val midLobe = max(0f, sin(u * 21.0 + idlePhase * 1.75).toFloat()).pow(1.6f)
            val hiLobe = max(0f, sin(u * 38.0 - idlePhase * 2.35 + 1.7).toFloat()).pow(1.7f)
            val barRipple = 0.55f + 0.45f * sin(b * 2.37 + idlePhase * 1.05).toFloat()
            val idleTarget = (0.032f + (0.125f * lowLobe + 0.095f * midLobe + 0.07f * hiLobe * barRipple) * env * swell) * heightScale

            val curIdle = idleBars[b]
            val idleAlpha = if (idleTarget > curIdle) idleAttack else idleDecay
            val idleH = curIdle + (idleTarget - curIdle) * idleAlpha
            idleBars[b] = idleH
            centers[b] = 0f

            val blended = liveBars[b] * liveWeight + idleH * idleWeight
            tempSmooth[b] = blended.coerceIn(0f, 1f)

            val peakBlended = if (config.showPeaks && liveWeight > 0.05f) {
                (livePeaks[b] * liveWeight + idleH * idleWeight).coerceIn(0f, 1f)
            } else {
                tempSmooth[b]
            }
            peaks[b] = max(peakBlended, tempSmooth[b])
        }

        // Light spatial smoothing for Waveform mode so the curve looks silky and geometric.
        if (isWaveStyle && count >= 3) {
            bars[0] = tempSmooth[0] * 0.82f + tempSmooth[1] * 0.18f
            for (b in 1 until count - 1) {
                bars[b] = tempSmooth[b - 1] * 0.16f + tempSmooth[b] * 0.68f + tempSmooth[b + 1] * 0.16f
            }
            bars[count - 1] = tempSmooth[count - 2] * 0.18f + tempSmooth[count - 1] * 0.82f
        } else {
            System.arraycopy(tempSmooth, 0, bars, 0, count)
        }

        val targetEnergy = liveEnergy * liveWeight + 0.12f * idleWeight
        energy += (targetEnergy - energy) * (1f - exp(-dt / 0.12f))
    }

    private fun smoothstep01(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun ensureTable(count: Int, bins: Int, sampleRateHz: Int) {
        if (count == tableBarCount && bins == tableBins && sampleRateHz == tableRate) return
        tableBarCount = count
        tableBins = bins
        tableRate = sampleRateHz

        val nyquist = max(sampleRateHz * 0.5f, 8000f)
        val fHi = min(Spectrum.F_HI, nyquist * 0.92f)
        val warp = Spectrum.WARP_HZ
        val logLo = ln(Spectrum.F_LO + warp)
        val logHi = ln(fHi + warp)
        val binHz = nyquist / bins

        for (b in 0 until count) {
            val t0 = b.toFloat() / count
            val t1 = (b + 1).toFloat() / count
            val f0 = exp(logLo + (logHi - logLo) * t0) - warp
            val f1 = exp(logLo + (logHi - logLo) * t1) - warp
            val lo = (f0 / binHz).toInt().coerceIn(1, bins - 1)
            val hi = max(lo, (f1 / binHz).toInt().coerceIn(1, bins - 1))
            barLoBin[b] = lo
            barHiBin[b] = hi
            barCenterHz[b] = sqrt(max(1f, f0 * f1))
        }
        rebuildWeights()
    }

    private fun rebuildWeights() {
        val count = tableBarCount
        if (count <= 0) return
        val bassGain = config.bassPct / 100f
        val vocalGain = config.vocalPct / 100f
        val trebleGain = config.treblePct / 100f

        for (b in 0 until count) {
            val f = barCenterHz[b]
            // Pink-noise tilt compensation (+3 dB/octave around 1 kHz) so highs aren't drowned by bass.
            val octaves = ln(f / Spectrum.TILT_PIVOT_HZ) / ln(2f)
            val tilt = 10f.pow((octaves * Spectrum.TILT_DB_PER_OCTAVE) / 20f)

            val zone = when {
                f <= Spectrum.BASS_END_HZ -> bassGain
                f < Spectrum.VOCAL_START_HZ -> {
                    val t = (f - Spectrum.BASS_END_HZ) / (Spectrum.VOCAL_START_HZ - Spectrum.BASS_END_HZ)
                    bassGain + (vocalGain - bassGain) * t
                }
                f <= Spectrum.VOCAL_END_HZ -> vocalGain
                f < Spectrum.TREBLE_START_HZ -> {
                    val t = (f - Spectrum.VOCAL_END_HZ) / (Spectrum.TREBLE_START_HZ - Spectrum.VOCAL_END_HZ)
                    vocalGain + (trebleGain - vocalGain) * t
                }
                else -> trebleGain
            }
            barWeight[b] = tilt * zone
        }
    }
}

object Transform {
    /**
     * Launcher scroll offset (`0..1`) to rotation in degrees:
     * rotates a full 360° for every home-screen page swipe so every page lands with all bars
     * in the exact same left-to-right position (bass left, vocals center, treble right).
     */
    fun rotationFor(xOffset: Float, xOffsetStep: Float = 0f, enabled: Boolean = true): Float {
        if (!enabled) return 0f
        val x = xOffset.coerceIn(0f, 1f)
        return if (xOffsetStep > 0.001f) {
            (x / xOffsetStep) * 360f
        } else {
            4f * x * 360f
        }
    }

    /** Smooth zoom pulse during each 360° page swipe: 1x at 0°/360°, 2x at 180° mid-swipe. */
    fun pulse(rotationDeg: Float): Float =
        kotlin.math.abs(sin(Math.toRadians(rotationDeg.toDouble() * 0.5)).toFloat()) + 1f
}
