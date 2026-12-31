package com.example.spectrum

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * MilkDrop / Butterchurn style audio analysis: a 1024-sample waveform goes through an FFT and the
 * result is reduced to bass / mid / treb (about 1.0 = average loudness) plus their smoothed *_att
 * versions. Same maths as butterchurn 2.6.7, so presets react the way they do in the browser.
 */
class MilkAudio {
    companion object {
        const val FFT_SIZE = 1024
        const val BINS = 512
        /** Waveform samples within +-this of 128 count as silence. */
        const val SILENCE_PEAK = 2
        /** Float PCM silence threshold (~-48 dB) for optional 16-bit AudioPlaybackCapture. */
        const val SILENCE_PEAK_FLOAT = 0.004f
        /** After this many seconds of silence the preset switches to its neutral idle animation. */
        const val SILENCE_IDLE_SEC = 1.0
        /** Edges in Hz of the six instrument bands (see [bandSixDb]). */
        private val SIX_EDGES_HZ = doubleArrayOf(40.0, 130.0, 320.0, 1200.0, 4000.0, 8000.0, 16000.0)
    }

    /** Signed samples (-128..127) of the first 512 waveform points, used by custom waves. */
    val timeL = FloatArray(BINS)
    val timeR = FloatArray(BINS)

    val bass get() = value[0]
    val mid get() = value[1]
    val treb get() = value[2]
    val bassAtt get() = att[0]
    val midAtt get() = att[1]
    val trebAtt get() = att[2]

    private val value = DoubleArray(3) { 1.0 }
    private val att = DoubleArray(3) { 1.0 }
    private val avg = DoubleArray(3)
    private val longAvg = DoubleArray(3)
    private val imm = DoubleArray(3)

    private val re = DoubleArray(FFT_SIZE)
    private val im = DoubleArray(FFT_SIZE)
    // Separate Hann-windowed buffers for bandDb / bandSixDb / detectors so FFT sidelobes do not leak across bands,
    // while leaving Butterchurn's unwindowed freq[] / bass / mid / treb untouched.
    private val wRe = DoubleArray(FFT_SIZE)
    private val wIm = DoubleArray(FFT_SIZE)
    private val hann = DoubleArray(FFT_SIZE) { 0.5 * (1.0 - cos(2.0 * PI * it / (FFT_SIZE - 1))) }
    private val freq = DoubleArray(BINS)
    private val equalize = DoubleArray(BINS) { -0.02 * ln((BINS - it) / BINS.toDouble()) }
    private val bitRev = IntArray(FFT_SIZE)
    private val twCos = DoubleArray(FFT_SIZE / 2) { cos(2.0 * PI * it / FFT_SIZE) }
    private val twSin = DoubleArray(FFT_SIZE / 2) { -sin(2.0 * PI * it / FFT_SIZE) }
    private val sixEdges = IntArray(7)
    private var frame = 0
    private var silentSec = 0.0
    private var idleMode = false

    /** True while sound is actually playing (silent for less than 0.1 s). Used by the recording, which must not keep silence. */
    val isSounding get() = !idleMode && silentSec < 0.1

    /** True while the music has been silent long enough that the neutral idle values are used. */
    val isIdle get() = idleMode

    /**
     * Absolute energy of the three bands in dB (0 dB = a full-scale sine, about -90 = nothing). Unlike [bass],
     * [mid] and [treb], which are judged against each band's own recent average, this shows where the sound is.
     */
    val bandDb = DoubleArray(3) { -90.0 }

    /**
     * Six wider bands in dB, same FFT, same scale as [bandDb]: 40-130, 130-320, 320-1200 Hz, 1.2-4 kHz, 4-8 kHz and
     * 8-16 kHz. Only computed while [wantSixBands] is set, so the wallpaper pays nothing for them unless it is recording
     * or the sound check is open. Used by [InstrumentEngine].
     */
    val bandSixDb = DoubleArray(6) { -90.0 }

    /** Turn on to compute [bandSixDb] on every [update]. Off by default. */
    var wantSixBands = false

    /** How long the waveform has been (almost) silent, in seconds. 0 while sound is playing. */
    val silentSeconds get() = silentSec

    init {
        val bits = 10
        for (i in 0 until FFT_SIZE) {
            var x = i
            var r = 0
            for (b in 0 until bits) { r = (r shl 1) or (x and 1); x = x shr 1 }
            bitRev[i] = r
        }
    }

    /**
     * [wave] holds unsigned 8-bit samples (128 = silence) like AnalyserNode.getByteTimeDomainData.
     * Pass null (or all 128) for silence.
     */
    fun update(wave: ByteArray?, sampleRateHz: Int, fps: Double) {
        var peak = 0
        for (i in 0 until FFT_SIZE) {
            val s = if (wave != null && i < wave.size) (wave[i].toInt() and 0xFF) - 128 else 0
            val rev = bitRev[i]
            re[rev] = s.toDouble()
            wRe[rev] = s * hann[i]
            if (i < BINS) { timeL[i] = s.toFloat(); timeR[i] = s.toFloat() }
            val a = if (s < 0) -s else s
            if (a > peak) peak = a
        }
        analyze(sampleRateHz, fps, silent = peak <= SILENCE_PEAK)
    }

    /**
     * Full-precision variant for optional 16-bit [AudioPlaybackCapture] PCM (`-1.0..1.0`).
     * Scales samples by 127.0 so `0 dB` and `timeL`/`timeR` match the existing Butterchurn / dB scale.
     */
    fun updateFloat(samples: FloatArray?, sampleRateHz: Int, fps: Double) {
        var peak = 0f
        for (i in 0 until FFT_SIZE) {
            val f = if (samples != null && i < samples.size) samples[i].coerceIn(-1f, 1f) else 0f
            val s = f * 127.0
            val rev = bitRev[i]
            re[rev] = s
            wRe[rev] = s * hann[i]
            if (i < BINS) { timeL[i] = s.toFloat(); timeR[i] = s.toFloat() }
            val a = if (f < 0f) -f else f
            if (a > peak) peak = a
        }
        analyze(sampleRateHz, fps, silent = peak <= SILENCE_PEAK_FLOAT)
    }

    private fun analyze(sampleRateHz: Int, fps: Double, silent: Boolean) {
        frame++
        silentSec = if (silent) silentSec + 1.0 / fps.coerceIn(15.0, 144.0) else 0.0
        if (idleMode && silent) {                                                                 // still silent: nothing to analyse
            setNeutral(); java.util.Arrays.fill(bandDb, -90.0); java.util.Arrays.fill(bandSixDb, -90.0); return
        }
        java.util.Arrays.fill(im, 0.0)
        java.util.Arrays.fill(wIm, 0.0)

        fft(re, im)
        fft(wRe, wIm)
        for (i in 0 until BINS) freq[i] = equalize[i] * sqrt(re[i] * re[i] + im[i] * im[i])

        val binHz = sampleRateHz.toDouble().coerceAtLeast(8000.0) / FFT_SIZE
        fun idx(hz: Double) = ((hz / binHz).roundToInt() - 1).coerceIn(0, BINS - 1)
        val starts = intArrayOf(idx(20.0), idx(320.0), idx(2800.0))
        val stops = intArrayOf(starts[1], starts[2], idx(11025.0))

        // Multiply by 4.0 (instead of 2.0) to compensate for the Hann window's 0.5 coherent gain so full scale = 0 dB.
        for (r in 0 until 3) {
            var sumSq = 0.0
            for (a in starts[r] until stops[r]) sumSq += wRe[a] * wRe[a] + wIm[a] * wIm[a]
            bandDb[r] = (20.0 * Math.log10(Math.sqrt(sumSq) * 4.0 / (FFT_SIZE * 127.0) + 1e-5)).coerceAtLeast(-90.0)
        }
        if (wantSixBands) {
            val edges = sixEdges
            for ((k, hz) in SIX_EDGES_HZ.withIndex()) edges[k] = idx(hz)
            for (r in 0 until 6) {
                var sumSq = 0.0
                for (a in edges[r] until edges[r + 1]) sumSq += wRe[a] * wRe[a] + wIm[a] * wIm[a]
                bandSixDb[r] = (20.0 * Math.log10(Math.sqrt(sumSq) * 4.0 / (FFT_SIZE * 127.0) + 1e-5)).coerceAtLeast(-90.0)
            }
        }
        val f = if (fps.isFinite()) fps.coerceIn(15.0, 144.0) else 15.0
        for (r in 0 until 3) {
            var sum = 0.0
            for (a in starts[r] until stops[r]) sum += freq[a]
            imm[r] = sum
        }
        if (idleMode) {
            // sound is back: start the averages at the current level so the first frames are neutral, not a spike
            idleMode = false
            for (h in 0 until 3) { avg[h] = imm[h]; longAvg[h] = imm[h] }
            frame = 0
        } else if (silentSec >= SILENCE_IDLE_SEC) {
            // long silence: stop following the (zero) music, run the preset at neutral "average" loudness
            idleMode = true
            for (h in 0 until 3) { avg[h] = 0.0; longAvg[h] = 0.0 }
            setNeutral()
            return
        }
        for (h in 0 until 3) {
            var rate = if (imm[h] > avg[h]) 0.2 else 0.5
            rate = rate.pow(30.0 / f)
            avg[h] = avg[h] * rate + imm[h] * (1 - rate)
            rate = if (frame < 50) 0.9 else 0.992
            rate = rate.pow(30.0 / f)
            longAvg[h] = longAvg[h] * rate + imm[h] * (1 - rate)
            if (longAvg[h] < 0.001) {
                value[h] = 1.0; att[h] = 1.0
            } else {
                value[h] = imm[h] / longAvg[h]
                att[h] = avg[h] / longAvg[h]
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
                    ar[b] = ar[a] - tr; ai[b] = ai[a] - ti
                    ar[a] += tr; ai[a] += ti
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun setNeutral() {
        for (h in 0 until 3) { value[h] = 1.0; att[h] = 1.0 }
    }
}
