package com.example.spectrum

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Synthetic test sounds for the sound check (played in the app) and for the offline reaction sheet.
 * Pure Kotlin, no Android classes. Each test is a 4 second loop made of three building blocks:
 *  - bass: a kick drum, 2 per second (pitch falls from 90 to 50 Hz),
 *  - vocals: a voice-like swell once per second (500, 1000, 1500 and 2000 Hz together, a little vibrato),
 *  - treble: a hi-hat made of high-passed noise, 4 per second.
 */
object TestTones {
    const val RATE = 44100
    const val LOOP_SECONDS = 4

    enum class Test(val label: String, val expect: String) {
        BASS("Bass only", "Energy: only the Bass bar is high, the other two sit at the bottom. Reaction: every band is judged against its own average, so Mids and Treble may still flicker around 1.0x, but Bass jumps with every kick. The lines move faster (up to the limit) and the picture pulses with the kick."),
        VOCALS("Vocals only", "Energy: only the Mids bar is high. Reaction: the Mids level swells once a second, the beat pulse follows the swell, the lines hardly change."),
        TREBLE("Treble only", "Energy: only the Treble bar is high. Reaction: the Treble level flickers with every hi-hat and the beat pulse reacts a little. The lines hardly change."),
        BASS_VOCALS("Bass + Vocals", "Energy: Bass and Mids are high, Treble is at the bottom. Reaction: the lines speed up with the bass and the beat pulse is stronger than with either alone."),
        BASS_TREBLE("Bass + Treble", "Energy: Bass and Treble are high, Mids at the bottom. Reaction: fast, tight pulsing from kick and hi-hat."),
        VOCALS_TREBLE("Vocals + Treble", "Energy: Mids and Treble are high, Bass at the bottom. Reaction: the lines stay calm, the beat pulse follows the voice."),
        ALL("Bass + Vocals + Treble", "Energy: all three bars are high. This is the closest to a real song."),
        CLICK("Click (sync check)", "A short click twice a second. Use it with the Sync check above: the bar should flash at the very moment you hear the click. If the bar is early, add sync delay; if it is late, take some away."),
        LOUD("Quiet, then loud", "Two quiet seconds, then one very loud second, then quiet again. All levels jump up at the start of the loud part; the loud-music limit keeps the lines thin instead of smearing them."),
        SILENCE("Silence", "Nothing plays. The energy bars fall to the bottom and after about a second the wallpaper switches to its slow, dim idle look.")
    }

    /** One 4 second loop of [test] (or [seconds] long, repeating the same pattern) as 16-bit mono samples. */
    fun render(test: Test, seconds: Int = LOOP_SECONDS): ShortArray {
        val n = seconds * RATE
        val out = FloatArray(n)
        if (test == Test.CLICK) {
            for (i in 0 until n) {
                val u = (i.toDouble() / RATE) % 0.5
                if (u < 0.008) out[i] = (sin(2 * PI * 1000.0 * u) * 0.5 * (1 - cos(2 * PI * u / 0.008)) * 0.85).toFloat()
            }
        } else if (test != Test.SILENCE) {
            val useBass = test in setOf(Test.BASS, Test.BASS_VOCALS, Test.BASS_TREBLE, Test.ALL, Test.LOUD)
            val useVocals = test in setOf(Test.VOCALS, Test.BASS_VOCALS, Test.VOCALS_TREBLE, Test.ALL, Test.LOUD)
            val useTreble = test in setOf(Test.TREBLE, Test.BASS_TREBLE, Test.VOCALS_TREBLE, Test.ALL, Test.LOUD)
            val bass = if (useBass) bass(n) else null
            val vocals = if (useVocals) vocals(n) else null
            val treble = if (useTreble) treble(n) else null
            for (i in 0 until n) {
                var v = 0f
                if (bass != null) v += bass[i]
                if (vocals != null) v += vocals[i]
                if (treble != null) v += treble[i]
                val t = (i % (LOOP_SECONDS * RATE)).toDouble() / RATE
                val gain = if (test == Test.LOUD) (if (t in 2.0..3.0) 1.0f else 0.06f) else 1.0f
                out[i] = v * gain
            }
            var peak = 0f
            for (v in out) peak = max(peak, abs(v))
            val norm = if (peak > 0f) 0.85f / peak else 1f
            // keep the relative gain of the loud test: normalise by the loud part only
            val scale = if (test == Test.LOUD) 0.85f / max(peak, 1e-6f) else norm
            for (i in 0 until n) out[i] *= scale
        }
        return ShortArray(n) { (out[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
    }

    private fun bass(n: Int): FloatArray {
        val a = FloatArray(n)
        for (i in 0 until n) {
            val u = (i.toDouble() / RATE) % 0.5
            val phase = 2 * PI * (50.0 * u + 40.0 * 0.04 * (1 - exp(-u / 0.04)))
            val edge = minOf(1.0, u / 0.004, (0.5 - u) / 0.01)          // 4 ms attack, 10 ms release: no click
            a[i] = (sin(phase) * exp(-u / 0.12) * 0.9 * edge).toFloat()
        }
        return a
    }

    private fun vocals(n: Int): FloatArray {
        val a = FloatArray(n)
        val freqs = doubleArrayOf(500.0, 1000.0, 1500.0, 2000.0)
        val amps = doubleArrayOf(1.0, 0.6, 0.4, 0.3)
        for (i in 0 until n) {
            val u = (i.toDouble() / RATE) % 1.0
            if (u < 0.6) {
                val env = sin(PI * u / 0.6).let { it * it }
                val vib = 1 + 0.01 * sin(2 * PI * 5 * u)
                var s = 0.0
                for (k in freqs.indices) s += amps[k] * sin(2 * PI * freqs[k] * vib * u)
                a[i] = (s / 2.3 * env * 0.7).toFloat()
            }
        }
        return a
    }

    private fun treble(n: Int): FloatArray {
        val rnd = Random(42)
        val white = FloatArray(n) { rnd.nextFloat() * 2f - 1f }
        val hp = FloatArray(n)                       // two first differences = strong high-pass
        for (i in 2 until n) hp[i] = (white[i] - 2 * white[i - 1] + white[i - 2]) * 0.25f
        for (i in 0 until n) {
            val u = (i.toDouble() / RATE) % 0.25
            val edge = minOf(1.0, u / 0.002, (0.15 - u) / 0.01).coerceAtLeast(0.0)
            hp[i] *= (if (u < 0.15) exp(-u / 0.03) * 0.8 * edge else 0.0).toFloat()
        }
        return hp
    }

    /** A complete 16-bit mono WAV file. */
    fun wavBytes(samples: ShortArray, rate: Int = RATE): ByteArray {
        val dataLen = samples.size * 2
        val b = java.nio.ByteBuffer.allocate(44 + dataLen).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + dataLen).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(dataLen)
        for (s in samples) b.putShort(s)
        return b.array()
    }
}
