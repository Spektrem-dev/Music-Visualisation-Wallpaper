package com.example.spectrum

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure-Kotlin core of the Spektrem wallpaper (no Android dependencies, unit-testable).
 *
 * Everything here is a faithful port of the original vis3 "spectrum" visualization
 * (Visualization3RS.update() + waveform.bc), recovered by reverse engineering, with the
 * fixes listed in the README.
 */
object Spectrum {
    const val COLUMNS = 1024
    const val CAPTURE_SIZE = 512
    const val MAX_BINS = 512
    const val DECAY_PER_TICK = 800
    const val LEVEL_MAX = 32767
    const val HEIGHT_DIVISOR = 8
    const val UNIT_SCALE = 0.004165f
    const val FADE_OUT_FRAMES = 100
    const val FADE_IN_FRAMES = 15
    const val AUDIO_TICK_MS = 20f
    const val SILENCE_TIMEOUT_MS = 3000L
    /** The original counted fades per rendered frame (60 Hz devices). We simulate at a fixed 60 Hz. */
    const val SIM_STEP_MS = 1000f / 60f

    /** Set to true to reproduce the original 16-bit overflow quirk (classic analyzer only). */
    const val LEGACY_OVERFLOW = false

    // ---- Auto analyzer ("Spektrem Auto"): original spiky look, vocals in the middle ----
    const val AUTO_CAPTURE_SIZE = 1024
    /** 128 bars of exactly 8 columns each, the same bar width as the original. */
    const val BARS = 128
    const val COLUMNS_PER_BAR = COLUMNS / BARS
    const val F_LO = 45f
    const val F_BASS_HI = 250f
    const val F_VOCAL_HI = 4000f
    const val F_TREBLE_HI = 15000f
    /**
     * Frequency to bar position is log(f + WARP): almost linear below this, logarithmic above. Gives
     * about 16% of the bars to bass, 54% to vocals/mids (centred near 1.5 kHz), 30% to treble.
     */
    const val WARP_HZ = 150f
    const val TILT_PIVOT_HZ = 1000f
    /** Zone gains are flat inside a zone and ramp between these frequencies. */
    const val BASS_FLAT_END_HZ = 200f
    const val VOCAL_FLAT_START_HZ = 400f
    const val VOCAL_FLAT_END_HZ = 3000f
    const val TREBLE_FLAT_START_HZ = 6000f
    /** Neutral (100%) zone gains found with synthetic music-like input: vocals and treble lifted a little. */
    const val BASE_BASS_DB = 0f
    const val BASE_VOCAL_DB = 2f
    const val BASE_TREBLE_DB = 4f
    /** FFT bins with magnitude^2 below this are one-LSB noise of the 8-bit capture. */
    const val GATE_MAG2 = 3f
    /**
     * Automatic gain normalises to the loudest bars, whatever the volume. Near silence it must not blow
     * noise up: if even the loudest raw FFT bin is weaker than this (magnitude^2, about magnitude 5)
     * the whole display fades in proportion instead.
     */
    const val RAW_FLOOR = 25f
    const val REF_DECAY_PER_TICK = 0.99f
    /** Bars fall by this fraction of full height per 20 ms tick (original: about 100 units of ~400). */
    const val FALL_FRACTION = 0.25f
}

/** What the render thread needs from an analyzer. */
interface SpectrumSource {
    fun onFft(fft: ByteArray, size: Int, sampleRateHz: Int)
    fun writeColumns(top: FloatArray, bottom: FloatArray)
}

/** FFT bytes (Visualizer.getFft layout) to per-bin levels to column heights. */
class SpectrumAnalyzer(private val legacyOverflow: Boolean = Spectrum.LEGACY_OVERFLOW) : SpectrumSource {
    private val levels = IntArray(Spectrum.MAX_BINS)

    /** Number of source slots used when stretching bins across columns (original: len2). */
    var binCount = 0
        private set

    fun level(bin: Int): Int = levels[bin]

    override fun onFft(fft: ByteArray, size: Int, sampleRateHz: Int) = update(fft, size)
    override fun writeColumns(top: FloatArray, bottom: FloatArray) = fillColumns(top, bottom)

    /**
     * One audio tick. Bins 1..len2-2 are processed; byte 2i / 2i+1 are real / imaginary of bin i.
     * level = (i/16 + 1) * (re^2 + im^2), saturated (fixed) or wrapped to 16 bit (legacy),
     * then limited to fall at most DECAY_PER_TICK per tick.
     */
    fun update(fft: ByteArray, size: Int = fft.size) {
        val len = size / 2
        var len2 = len / 2
        if (len2 > levels.size) len2 = levels.size
        binCount = len2
        for (i in 1 until len2 - 1) {
            val re = fft[i * 2].toInt()
            val im = fft[i * 2 + 1].toInt()
            var v = ((i / 16) + 1) * (re * re + im * im)
            v = if (legacyOverflow) v.toShort().toInt() else min(v, Spectrum.LEVEL_MAX)
            val old = levels[i]
            if (v < old - Spectrum.DECAY_PER_TICK) {
                v = old - Spectrum.DECAY_PER_TICK
                if (legacyOverflow) v = v.toShort().toInt()
            }
            levels[i] = v
        }
    }

    /**
     * Stretch bins across [columns] columns (nearest neighbour, Bresenham style, as the original),
     * half-height = level / 8 (integer division) with a minimum of 1.
     */
    fun fillColumns(top: FloatArray, bottom: FloatArray, columns: Int = Spectrum.COLUMNS) {
        val len2 = binCount
        if (len2 <= 0) return
        var src = 0
        var cnt = 0
        for (c in 0 until columns) {
            var v = (levels[src] / Spectrum.HEIGHT_DIVISOR).toFloat()
            if (v < 1f && v > -1f) v = 1f
            top[c] = v
            bottom[c] = -v
            cnt += len2
            if (cnt > columns) {
                src++
                cnt -= columns
            }
        }
    }
}

/**
 * User-adjustable balance of the Auto analyzer. The three zone levels are percentages of the neutral
 * height of that zone (100 = unchanged, 25 = a quarter as tall, bars stay the same width), tilt is in
 * dB per octave around 1 kHz, heightUnits is the height of the tallest bar.
 */
data class AutoTuning(
    val bassPct: Float = 25f,
    val vocalPct: Float = 100f,
    val treblePct: Float = 100f,
    val tiltDbPerOctave: Float = 4.5f,
    val heightUnits: Float = 400f,
    /** 1.0 = heights proportional to power (the original). Lower = fuller, quieter bars show more. */
    val contrast: Float = 0.7f,
    /** The loudest `refRank` bars are allowed to reach full height; 1 = scale to the single loudest bar. */
    val refRank: Int = 4
) {
    /**
     * Displayed height = (power ratio)^contrast, so a *height* percentage p needs a power gain of
     * p^(1/contrast), i.e. 10*log10(p/100)/contrast dB. Bass 25% therefore really is 25% as tall.
     */
    private fun db(pct: Float) = (10.0 * Math.log10(Math.max(pct, 1f) / 100.0) / contrast).toFloat()
    val bassDb get() = Spectrum.BASE_BASS_DB + db(bassPct)
    val vocalDb get() = Spectrum.BASE_VOCAL_DB + db(vocalPct)
    val trebleDb get() = Spectrum.BASE_TREBLE_DB + db(treblePct)
}

/**
 * "Spektrem Auto": keeps the original look (128 equal-width spiky bars of 8 columns, instant rise,
 * quick fall, heights proportional to power) but chooses which frequency each bar shows: bass on the
 * left, vocals/mids across the middle, treble on the right. Levels are balanced with a 4.5 dB/octave
 * tilt plus per-zone gains (bass is muted by height only, never by width), and the height is
 * normalised automatically so it looks the same at any volume.
 *
 * Deliberately NOT done (it made v1.1 look like the waveform wallpaper): averaging inside a bar,
 * blending neighbouring bars, or compressing levels to dB.
 */
class AutoAnalyzer(initial: AutoTuning = AutoTuning()) : SpectrumSource {
    private val bars = Spectrum.BARS
    private var tuning = initial
    private val height = FloatArray(bars)
    private val weighted = FloatArray(bars)
    private val sorted = FloatArray(bars)
    private var topK = FloatArray(max(1, initial.refRank))
    private val lo = IntArray(bars)
    private val hi = IntArray(bars)
    private val frac = FloatArray(bars)
    private val interpolate = BooleanArray(bars)
    private val startHz = FloatArray(bars + 1)
    private val centreHz = FloatArray(bars)
    private val weight = FloatArray(bars)
    private var mag2 = FloatArray(0)
    private var maxBin = 0
    private var cfgSize = -1
    private var cfgRate = -1
    private var weightsDirty = true
    private var ref = 1f

    fun setTuning(t: AutoTuning) {
        if (t != tuning) { tuning = t; weightsDirty = true }
    }

    fun barHeight(b: Int): Float = height[b]
    /** Lower edge of bar b in Hz (valid after the first onFft call; b = BARS gives the top edge). */
    fun barStartHz(b: Int): Float = startHz[b]

    private fun log2(x: Float): Float = (Math.log(x.toDouble()) / Math.log(2.0)).toFloat()

    private fun configure(size: Int, rate: Int) {
        cfgSize = size
        cfgRate = rate
        val bins = size / 2
        mag2 = FloatArray(bins)
        val binHz = rate.toFloat() / size
        val fTop = min(Spectrum.F_TREBLE_HI, rate / 2f * 0.9f)
        val w = Spectrum.WARP_HZ
        val ratio = ((fTop + w) / (Spectrum.F_LO + w)).toDouble()
        for (b in 0..bars) {
            startHz[b] = ((Spectrum.F_LO + w) * Math.pow(ratio, b.toDouble() / bars)).toFloat() - w
        }
        var highestBin = 1
        for (b in 0 until bars) {
            val fa = startHz[b]
            val fb = startHz[b + 1]
            centreHz[b] = Math.sqrt((fa * fb).toDouble()).toFloat()
            val ka = fa / binHz
            val kb = fb / binHz
            val l = Math.ceil(ka.toDouble()).toInt()
            val h = Math.floor(kb.toDouble()).toInt()
            if (h < l) {
                // narrower than one FFT bin (bass): read between the two neighbouring bins, so every
                // bar still gets its own height and keeps the same width as all the others
                val kc = (ka + kb) / 2f
                val i = kc.toInt().coerceIn(1, bins - 2)
                interpolate[b] = true
                lo[b] = i
                hi[b] = i + 1
                frac[b] = (kc - i).coerceIn(0f, 1f)
                if (i + 1 > highestBin) highestBin = i + 1
            } else {
                interpolate[b] = false
                lo[b] = l.coerceIn(1, bins - 1)
                hi[b] = h.coerceIn(lo[b], bins - 1)
                if (hi[b] > highestBin) highestBin = hi[b]
            }
        }
        maxBin = highestBin
        weightsDirty = true
    }

    private fun recomputeWeights() {
        val t = tuning
        val x1 = log2(Spectrum.BASS_FLAT_END_HZ)
        val x2 = log2(Spectrum.VOCAL_FLAT_START_HZ)
        val x3 = log2(Spectrum.VOCAL_FLAT_END_HZ)
        val x4 = log2(Spectrum.TREBLE_FLAT_START_HZ)
        for (b in 0 until bars) {
            val x = log2(centreHz[b])
            // Zone gain: flat inside each zone (so "bass 25%" really is 25% for the whole bass area),
            // a short linear-in-log-frequency ramp between zones so there are no steps.
            val zone = when {
                x <= x1 -> t.bassDb
                x <= x2 -> t.bassDb + (t.vocalDb - t.bassDb) * (x - x1) / (x2 - x1)
                x <= x3 -> t.vocalDb
                x <= x4 -> t.vocalDb + (t.trebleDb - t.vocalDb) * (x - x3) / (x4 - x3)
                else -> t.trebleDb
            }
            val db = t.tiltDbPerOctave * log2(centreHz[b] / Spectrum.TILT_PIVOT_HZ) + zone
            weight[b] = Math.pow(10.0, db / 10.0).toFloat()
        }
        weightsDirty = false
    }

    override fun onFft(fft: ByteArray, size: Int, sampleRateHz: Int) {
        if (size < 8 || sampleRateHz <= 0) return
        if (size != cfgSize || sampleRateHz != cfgRate) configure(size, sampleRateHz)
        if (weightsDirty) recomputeWeights()
        // Only compute magnitudes up to the highest FFT bin actually used by any bar.
        val lastBin = maxBin
        for (k in 1..lastBin) {
            val re = fft[k * 2].toInt()
            val im = fft[k * 2 + 1].toInt()
            val m2 = (re * re + im * im).toFloat()
            mag2[k] = if (m2 < Spectrum.GATE_MAG2) 0f else m2
        }
        val rank = tuning.refRank.coerceIn(1, bars)
        val useTopK = rank in 2..16
        if (useTopK) {
            if (topK.size != rank) topK = FloatArray(rank)
            topK.fill(0f)
        }
        var peak = 0f
        var rawPeak = 0f
        for (b in 0 until bars) {
            val m: Float
            if (interpolate[b]) {
                val i0 = lo[b]
                val f = frac[b]
                m = mag2[i0] * (1f - f) + mag2[hi[b]] * f
            } else {
                var best = 0f
                val end = hi[b]
                for (i in lo[b]..end) if (mag2[i] > best) best = mag2[i]   // peak, not average: keeps the spikes
                m = best
            }
            if (m > rawPeak) rawPeak = m
            val p = m * weight[b]
            weighted[b] = p
            if (p > peak) peak = p
            if (useTopK && p > topK[rank - 1]) {
                var j = rank - 1
                while (j > 0 && p > topK[j - 1]) {
                    topK[j] = topK[j - 1]
                    j--
                }
                topK[j] = p
            }
        }
        val candidate = when {
            rank <= 1 -> peak
            useTopK -> topK[rank - 1]
            else -> {
                System.arraycopy(weighted, 0, sorted, 0, bars)
                java.util.Arrays.sort(sorted)
                sorted[(bars - rank).coerceIn(0, bars - 1)]
            }
        }
        ref = max(max(candidate, ref * Spectrum.REF_DECAY_PER_TICK), 1e-6f)
        val invRef = 1f / ref
        val quiet = min(1f, rawPeak / Spectrum.RAW_FLOOR)      // 1 = normal level, fades the display near silence
        val full = tuning.heightUnits
        val fullQuiet = full * quiet
        val fall = full * Spectrum.FALL_FRACTION
        val gamma = tuning.contrast
        val gammaD = gamma.toDouble()
        for (b in 0 until bars) {
            val r = min(weighted[b] * invRef, 1f)
            val shaped = when {
                r <= 0f -> 0f
                r >= 1f -> 1f
                gamma == 1f -> r
                gamma == 0.5f -> kotlin.math.sqrt(r)
                else -> Math.pow(r.toDouble(), gammaD).toFloat()
            }
            val target = shaped * fullQuiet
            height[b] = max(target, height[b] - fall)
        }
    }

    /** Every bar is exactly COLUMNS_PER_BAR columns wide. */
    override fun writeColumns(top: FloatArray, bottom: FloatArray) {
        val perBar = Spectrum.COLUMNS_PER_BAR
        var c = 0
        for (b in 0 until bars) {
            val h = max(1f, height[b])
            val nh = -h
            val end = c + perBar
            while (c < end) {
                top[c] = h
                bottom[c] = nh
                c++
            }
        }
    }
}

/**
 * Per-column top/bottom half-heights plus the state machine from waveform.bc:
 * live passthrough, fade-out on silence (x0.95 per frame, 100 frames, floor 2),
 * procedural idle ribbon, and a 15-frame crossfade back to live audio.
 */
class RibbonState {
    val top = FloatArray(Spectrum.COLUMNS)
    val bottom = FloatArray(Spectrum.COLUMNS)
    private val idleTop = FloatArray(Spectrum.COLUMNS)
    private val idleBottom = FloatArray(Spectrum.COLUMNS)
    private val amp = IntArray(4)
    private val pos = IntArray(4)
    private var fadeOut = 0
    private var fadeIn = 0
    private var lastWave = 0

    /** True while crossfading from the idle wave back to live audio (15 steps at 60 Hz). */
    val isFadingIn: Boolean get() = fadeIn > 0 && fadeOut == 0

    /** One simulation step (the original's root() frame). */
    fun step(idle: Boolean, waveCounter: Int) {
        if (idle) {
            if (fadeOut > 0) {
                for (i in 0 until Spectrum.COLUMNS) {
                    val v = max(abs(top[i]) * 0.95f, 2f)
                    top[i] = v
                    bottom[i] = -v
                }
                fadeOut--
                if (fadeOut == 0) amp.fill(0)
            } else {
                makeIdleWave(top, bottom)
            }
            fadeIn = Spectrum.FADE_IN_FRAMES
        } else if (fadeIn > 0 && fadeOut == 0) {
            makeIdleWave(idleTop, idleBottom)
            if (lastWave != waveCounter) {
                lastWave = waveCounter
                val n = fadeIn.toFloat()
                val m = (Spectrum.FADE_IN_FRAMES - fadeIn).toFloat()
                for (i in 0 until Spectrum.COLUMNS) {
                    val live = abs(top[i]) * m
                    top[i] = (idleTop[i] * n + live) / Spectrum.FADE_IN_FRAMES
                    bottom[i] = (idleBottom[i] * n - live) / Spectrum.FADE_IN_FRAMES
                }
            }
            fadeIn--
            if (fadeIn == 0) fadeOut = Spectrum.FADE_OUT_FRAMES
        } else {
            fadeOut = Spectrum.FADE_OUT_FRAMES
        }
    }

    /**
     * Advances [steps] 60 Hz simulation steps in one frame. While idle, skipped intermediate wave frames only
     * advance phase counters instead of computing throwaway sine waves; fade-out collapses into a single pass.
     */
    fun stepBatch(steps: Int, idle: Boolean, waveCounter: Int) {
        if (steps <= 0) return
        if (steps == 1 || !idle || (fadeIn > 0 && fadeOut == 0)) {
            repeat(steps) { step(idle, waveCounter) }
            return
        }
        if (fadeOut > 0) {
            val fadeSteps = min(steps, fadeOut)
            val factor = Math.pow(0.95, fadeSteps.toDouble()).toFloat()
            for (i in 0 until Spectrum.COLUMNS) {
                val v = max(abs(top[i]) * factor, 2f)
                top[i] = v
                bottom[i] = -v
            }
            fadeOut -= fadeSteps
            if (fadeOut == 0) amp.fill(0)
            val idleSteps = steps - fadeSteps
            if (idleSteps > 0) {
                if (idleSteps > 1) advanceWaveCounters(idleSteps - 1)
                makeIdleWave(top, bottom)
            }
        } else {
            advanceWaveCounters(steps - 1)
            makeIdleWave(top, bottom)
        }
        fadeIn = Spectrum.FADE_IN_FRAMES
    }

    private fun advanceWaveCounters(n: Int) {
        pos[0] += n; amp[0] += n
        pos[1] -= n; amp[1] += n
        pos[2] += n; amp[2] += n
        pos[3] += n; amp[3] += n
    }

    /**
     * Procedural idle ribbon using Double angle-addition recurrence: 4 sin + 4 cos per frame instead of
     * 4,096 sin calls, matching Float sin() within ~1e-5 across all 1,024 columns.
     */
    private fun makeIdleWave(t: FloatArray, b: FloatArray) {
        val a1 = 120.0 * sin(amp[0] * 0.007)
        val a2 = 80.0 * sin(amp[1] * 0.023)
        val a3 = 40.0 * sin(amp[2] * 0.011)
        val a4 = 20.0 * sin(amp[3] * 0.031)
        val p0 = pos[0] * W0; var s0 = sin(p0); var c0 = cos(p0)
        val p1 = pos[1] * W1; var s1 = sin(p1); var c1 = cos(p1)
        val p2 = pos[2] * W2; var s2 = sin(p2); var c2 = cos(p2)
        val p3 = pos[3] * W3; var s3 = sin(p3); var c3 = cos(p3)
        for (i in 0 until Spectrum.COLUMNS) {
            var thick = abs(a1 * s0 + a2 * s1).toFloat()
            if (thick < 2f) thick = 2f
            val center = (a3 * s2 + a4 * s3).toFloat()
            t[i] = center + thick
            b[i] = center - thick

            val ns0 = s0 * COS_W0 + c0 * SIN_W0; c0 = c0 * COS_W0 - s0 * SIN_W0; s0 = ns0
            val ns1 = s1 * COS_W1 + c1 * SIN_W1; c1 = c1 * COS_W1 - s1 * SIN_W1; s1 = ns1
            val ns2 = s2 * COS_W2 + c2 * SIN_W2; c2 = c2 * COS_W2 - s2 * SIN_W2; s2 = ns2
            val ns3 = s3 * COS_W3 + c3 * SIN_W3; c3 = c3 * COS_W3 - s3 * SIN_W3; s3 = ns3
        }
        pos[0]++; amp[0]++
        pos[1]--; amp[1]++
        pos[2]++; amp[2]++
        pos[3]++; amp[3]++
    }

    private companion object {
        const val W0 = 0.013; val COS_W0 = cos(W0); val SIN_W0 = sin(W0)
        const val W1 = 0.029; val COS_W1 = cos(W1); val SIN_W1 = sin(W1)
        const val W2 = 0.005; val COS_W2 = cos(W2); val SIN_W2 = sin(W2)
        const val W3 = 0.017; val COS_W3 = cos(W3); val SIN_W3 = sin(W3)
    }
}

object Transform {
    /** Launcher scroll offset (0..1) to ribbon rotation in degrees: four turns across the range. */
    fun yRotationFor(xOffset: Float): Float = 4f * xOffset * 360f

    /** Size pulse from the original script: 1x at 0/180 degrees, 3x at 90/270 degrees. */
    fun pulse(rotationDeg: Float): Float =
        abs(sin(Math.toRadians(rotationDeg.toDouble()).toFloat())) * 2f + 1f

    /**
     * Column-major 4x4 matrix mapping (columnX, halfHeight) to NDC.
     * The ribbon always spans the full surface width (fix: the original assumed ~1 column per
     * pixel and cropped the ribbon on modern densities); bar height keeps the original's
     * proportion (UNIT_SCALE of half the narrow screen axis per height unit).
     */
    fun buildMatrix(out: FloatArray, w: Int, h: Int, rotationDeg: Float) {
        val s = pulse(rotationDeg)
        val ax = w.toFloat() / Spectrum.COLUMNS * s
        val ay = Spectrum.UNIT_SCALE * (min(w, h) / 2f) * s
        val rad = Math.toRadians(rotationDeg.toDouble())
        val c = cos(rad).toFloat()
        val sn = sin(rad).toFloat()
        val hw = w / 2f
        val hh = h / 2f
        out.fill(0f)
        out[0] = ax * c / hw
        out[1] = ax * sn / hh
        out[4] = -ay * sn / hw
        out[5] = ay * c / hh
        out[10] = 1f
        out[15] = 1f
    }
}
