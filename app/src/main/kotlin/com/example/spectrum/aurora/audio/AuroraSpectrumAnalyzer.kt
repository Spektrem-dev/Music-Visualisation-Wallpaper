package com.example.spectrum.aurora.audio

import com.example.spectrum.aurora.model.AURORA_FFT_SIZE
import com.example.spectrum.aurora.model.AURORA_WAVE_SAMPLES
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Dual-path FFT spectrum analyzer for Aurora:
 *  1. Unwindowed Butterchurn 2.6.7 1024-pt path -> [bass], [mid], [treb], [bassAtt], [midAtt], [trebAtt],
 *     and [wave512] (`-128..127`), upgraded with post-quiet baseline seeding so waking from short pauses
 *     never produces violent `imm / longAvg` spikes.
 *  2. Hann-windowed 1024-pt path -> sidelobe-free [band3Db], [band6Db], and positive [band6RiseDb]
 *     for reliable Kick / Snare / Hi-Hat / Build-Up / Tempo detection.
 */
class AuroraSpectrumAnalyzer {

    companion object {
        const val FFT_SIZE = AURORA_FFT_SIZE
        const val BINS = AURORA_WAVE_SAMPLES
        const val SILENCE_PEAK_BYTE = 2
        const val SILENCE_PEAK_FLOAT = 0.004f
        const val SILENCE_IDLE_SEC = 1.0
        const val QUIET_RESEED_SEC = 0.25
        const val MAX_BAND_RATIO = 3.2
        const val NOISE_FLOOR_DB = -46.0

        private val SIX_EDGES_HZ = doubleArrayOf(40.0, 130.0, 320.0, 1200.0, 4000.0, 8000.0, 16000.0)
    }

    /** When false, skips the second Hann-windowed 6-band FFT to save CPU when instruments aren't active. */
    var computeSixBands: Boolean = true

    /** First 512 signed waveform samples (`-128..127`), consumed by Royal 197's three custom ribbons. */
    val wave512 = FloatArray(BINS)

    val bass: Double get() = value[0]
    val mid: Double get() = value[1]
    val treb: Double get() = value[2]
    val bassAtt: Double get() = att[0]
    val midAtt: Double get() = att[1]
    val trebAtt: Double get() = att[2]

    /** Absolute RMS energy in dB for Bass (20–320 Hz), Mids (320–2800 Hz), and Treble (2.8–11 kHz). */
    val band3Db = DoubleArray(3) { -90.0 }

    /**
     * Six Hann-windowed sub-bands in dB:
     * 0: 40–130 Hz (Sub/Kick), 1: 130–320 Hz (Low), 2: 320–1200 Hz (Body/Vocal low),
     * 3: 1.2–4 kHz (Presence/Snare body), 4: 4–8 kHz (Snap), 5: 8–16 kHz (Air/Hi-Hat).
     */
    val band6Db = DoubleArray(6) { -90.0 }

    /** Frame-to-frame positive dB rise above [NOISE_FLOOR_DB] for each of the 6 sub-bands. */
    val band6RiseDb = DoubleArray(6)

    private val prevBand6Db = DoubleArray(6) { -90.0 }
    private val value = DoubleArray(3) { 1.0 }
    private val att = DoubleArray(3) { 1.0 }
    private val avg = DoubleArray(3)
    private val longAvg = DoubleArray(3)
    private val imm = DoubleArray(3)

    private val re = DoubleArray(FFT_SIZE)
    private val im = DoubleArray(FFT_SIZE)
    private val wRe = DoubleArray(FFT_SIZE)
    private val wIm = DoubleArray(FFT_SIZE)
    private val hann = DoubleArray(FFT_SIZE) { 0.5 * (1.0 - cos(2.0 * PI * it / (FFT_SIZE - 1))) }
    private val freq = DoubleArray(BINS)
    private val equalize = DoubleArray(BINS) { -0.02 * ln((BINS - it) / BINS.toDouble()) }
    private val bitRev = IntArray(FFT_SIZE)
    private val twCos = DoubleArray(FFT_SIZE / 2) { cos(2.0 * PI * it / FFT_SIZE) }
    private val twSin = DoubleArray(FFT_SIZE / 2) { -sin(2.0 * PI * it / FFT_SIZE) }
    private val sixEdges = IntArray(7)

    private var frameCount = 0
    private var silentSec = 0.0
    private var lastQuietStretchSec = 1.0
    private var idleMode = false

    /** True while active non-silent sound is present. */
    val isSounding: Boolean get() = !idleMode && silentSec < 0.10

    /** True after [SILENCE_IDLE_SEC] of continuous silence. */
    val isIdle: Boolean get() = idleMode

    /** Continuous duration of current silence in seconds (`0.0` while sound plays). */
    val silentSeconds: Double get() = silentSec

    /** True on the exact frame audio resumes after a quiet gap >= [QUIET_RESEED_SEC]. */
    var justWokeFromQuiet: Boolean = false
        private set

    init {
        for (i in 0 until FFT_SIZE) {
            var x = i
            var r = 0
            repeat(10) {
                r = (r shl 1) or (x and 1)
                x = x shr 1
            }
            bitRev[i] = r
        }
    }

    fun reset() {
        frameCount = 0
        silentSec = 0.0
        lastQuietStretchSec = 1.0
        idleMode = false
        justWokeFromQuiet = false
        wave512.fill(0f)
        band3Db.fill(-90.0)
        band6Db.fill(-90.0)
        band6RiseDb.fill(0.0)
        prevBand6Db.fill(-90.0)
        avg.fill(0.0)
        longAvg.fill(0.0)
        setNeutral()
    }

    /** Updates from unsigned 8-bit `Visualizer` waveform bytes (`128` = silence). */
    fun updateBytes(wave: ByteArray?, sampleRateHz: Int, fps: Double) {
        var peak = 0
        for (i in 0 until FFT_SIZE) {
            val s = if (wave != null && i < wave.size) (wave[i].toInt() and 0xFF) - 128 else 0
            val rev = bitRev[i]
            val sd = s.toDouble()
            re[rev] = sd
            wRe[rev] = sd * hann[i]
            if (i < BINS) wave512[i] = s.toFloat()
            val a = abs(s)
            if (a > peak) peak = a
        }
        analyze(sampleRateHz, fps, silent = peak <= SILENCE_PEAK_BYTE)
    }

    /** Updates from normalized `-1.0..1.0` float PCM samples (16-bit capture or Scenario Director sim). */
    fun updateFloats(samples: FloatArray?, sampleRateHz: Int, fps: Double) {
        var peak = 0f
        for (i in 0 until FFT_SIZE) {
            val f = if (samples != null && i < samples.size) samples[i].coerceIn(-1f, 1f) else 0f
            val s = f * 127.0
            val rev = bitRev[i]
            re[rev] = s
            wRe[rev] = s * hann[i]
            if (i < BINS) wave512[i] = s.toFloat()
            val a = abs(f)
            if (a > peak) peak = a
        }
        analyze(sampleRateHz, fps, silent = peak <= SILENCE_PEAK_FLOAT)
    }

    private fun analyze(sampleRateHz: Int, fps: Double, silent: Boolean) {
        frameCount++
        val safeFps = if (fps.isFinite()) fps.coerceIn(15.0, 144.0) else 60.0
        val dt = 1.0 / safeFps
        justWokeFromQuiet = false

        if (silent) {
            silentSec += dt
            lastQuietStretchSec = silentSec
            band6RiseDb.fill(0.0)
            if (idleMode) {
                setNeutral()
                band3Db.fill(-90.0)
                band6Db.fill(-90.0)
                prevBand6Db.fill(-90.0)
                return
            }
        } else {
            if (silentSec >= QUIET_RESEED_SEC || idleMode) {
                justWokeFromQuiet = true
            }
            silentSec = 0.0
        }

        im.fill(0.0)
        wIm.fill(0.0)
        fft(re, im)
        fft(wRe, wIm)

        for (i in 0 until BINS) {
            freq[i] = equalize[i] * sqrt(re[i] * re[i] + im[i] * im[i])
        }

        val binHz = sampleRateHz.toDouble().coerceAtLeast(8000.0) / FFT_SIZE
        fun idx(hz: Double) = ((hz / binHz).roundToInt() - 1).coerceIn(0, BINS - 1)
        val starts = intArrayOf(idx(20.0), idx(320.0), idx(2800.0))
        val stops = intArrayOf(starts[1].coerceAtLeast(starts[0] + 1), starts[2].coerceAtLeast(starts[1] + 1), idx(11025.0).coerceAtLeast(starts[2] + 1))

        for (r in 0 until 3) {
            var sumSq = 0.0
            for (a in starts[r] until stops[r]) sumSq += wRe[a] * wRe[a] + wIm[a] * wIm[a]
            band3Db[r] = if (silent) -90.0 else (20.0 * log10(sqrt(sumSq) * 4.0 / (FFT_SIZE * 127.0) + 1e-5)).coerceAtLeast(-90.0)
        }

        if (computeSixBands) {
            for ((k, hz) in SIX_EDGES_HZ.withIndex()) sixEdges[k] = idx(hz)
            for (r in 0 until 6) {
                val from = sixEdges[r]
                val to = sixEdges[r + 1].coerceAtLeast(from + 1)
                var sumSq = 0.0
                for (a in from until to) sumSq += wRe[a] * wRe[a] + wIm[a] * wIm[a]
                val db = if (silent) -90.0 else (20.0 * log10(sqrt(sumSq) * 4.0 / (FFT_SIZE * 127.0) + 1e-5)).coerceAtLeast(-90.0)
                band6Db[r] = db
                val prevClamped = max(prevBand6Db[r], NOISE_FLOOR_DB)
                val nowClamped = max(db, NOISE_FLOOR_DB)
                band6RiseDb[r] = if (silent || prevBand6Db[r] <= -89.0) 0.0 else max(0.0, nowClamped - prevClamped)
                prevBand6Db[r] = db
            }
        } else {
            band6RiseDb.fill(0.0)
        }

        for (r in 0 until 3) {
            var sum = 0.0
            for (a in starts[r] until stops[r]) sum += freq[a]
            imm[r] = sum
        }

        if (justWokeFromQuiet && !silent) {
            // Re-seed moving baselines on wake from any >= 0.25s pause so the first beats start at ~1.0x instead of exploding
            idleMode = false
            for (h in 0 until 3) {
                val seed = max(imm[h], 0.05)
                avg[h] = seed
                longAvg[h] = seed
            }
            frameCount = 0
            lastQuietStretchSec = 0.0
        } else if (silent && silentSec >= SILENCE_IDLE_SEC) {
            idleMode = true
            avg.fill(0.0)
            longAvg.fill(0.0)
            setNeutral()
            band3Db.fill(-90.0)
            band6Db.fill(-90.0)
            prevBand6Db.fill(-90.0)
            return
        }

        for (h in 0 until 3) {
            val fastBase = if (imm[h] > avg[h]) 0.2 else 0.5
            val fastRate = fastBase.pow(30.0 / safeFps)
            avg[h] = avg[h] * fastRate + imm[h] * (1.0 - fastRate)

            val slowBase = if (frameCount < 50) 0.90 else 0.992
            val slowRate = slowBase.pow(30.0 / safeFps)
            longAvg[h] = longAvg[h] * slowRate + imm[h] * (1.0 - slowRate)

            val denom = max(longAvg[h], 0.02)
            if (longAvg[h] < 0.001) {
                value[h] = 1.0
                att[h] = 1.0
            } else {
                value[h] = (imm[h] / denom).coerceIn(0.0, MAX_BAND_RATIO)
                att[h] = (avg[h] / denom).coerceIn(0.0, MAX_BAND_RATIO)
            }
        }
    }

    private fun fft(ar: DoubleArray, ai: DoubleArray) {
        var len = 2
        while (len <= FFT_SIZE) {
            val half = len shr 1
            val step = FFT_SIZE / len
            var i = 0
            while (i < FFT_SIZE) {
                for (j in 0 until half) {
                    val wr = twCos[j * step]
                    val wi = twSin[j * step]
                    val a = i + j
                    val b = a + half
                    val tr = wr * ar[b] - wi * ai[b]
                    val ti = wr * ai[b] + wi * ar[b]
                    ar[b] = ar[a] - tr
                    ai[b] = ai[a] - ti
                    ar[a] += tr
                    ai[a] += ti
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun setNeutral() {
        for (h in 0 until 3) {
            value[h] = 1.0
            att[h] = 1.0
        }
    }
}
