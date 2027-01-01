package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class SpectrumCoreTest {

    /** Straight transcription of the original Visualization3RS.update() maths (16-bit short semantics). */
    private class Original {
        val analyzer = ShortArray(512)
        fun update(data: IntArray, outTop: FloatArray, outBottom: FloatArray) {
            val len = data.size / 2
            var len2 = len / 2
            if (len2 > analyzer.size) len2 = analyzer.size
            for (i in 1 until len2 - 1) {
                val v1 = data[i * 2]
                val v2 = data[i * 2 + 1]
                var newval = (((i / 16) + 1) * (v1 * v1 + v2 * v2)).toShort()
                val old = analyzer[i]
                if (newval < old - 800) newval = (old - 800).toShort()
                analyzer[i] = newval
            }
            val width = 1024
            var src = 0
            var cnt = 0
            for (c in 0 until width) {
                var v = (analyzer[src] / 8).toFloat()
                if (v < 1f && v > -1f) v = 1f
                outTop[c] = v
                outBottom[c] = -v
                cnt += len2
                if (cnt > width) { src++; cnt -= width }
            }
        }
    }

    private fun bytes(block: (ByteArray) -> Unit): ByteArray = ByteArray(512).also(block)

    @Test fun matchesOriginalWhenNothingOverflows() {
        val rnd = Random(42)
        val fixed = SpectrumAnalyzer(legacyOverflow = false)
        val orig = Original()
        val t1 = FloatArray(1024); val b1 = FloatArray(1024)
        val t2 = FloatArray(1024); val b2 = FloatArray(1024)
        repeat(200) {
            // |byte| <= 40 -> mag2 <= 3200 -> x8 = 25600 < 32767: no overflow possible
            val fft = bytes { arr -> for (i in arr.indices) arr[i] = rnd.nextInt(-40, 41).toByte() }
            fixed.update(fft); fixed.fillColumns(t1, b1)
            orig.update(IntArray(512) { fft[it].toInt() }, t2, b2)
            for (c in 0 until 1024) {
                assertEquals(t2[c], t1[c], 0f)
                assertEquals(b2[c], b1[c], 0f)
            }
        }
    }

    @Test fun legacyModeMatchesOriginalEvenWhenOverflowing() {
        val rnd = Random(7)
        val legacy = SpectrumAnalyzer(legacyOverflow = true)
        val orig = Original()
        val t1 = FloatArray(1024); val b1 = FloatArray(1024)
        val t2 = FloatArray(1024); val b2 = FloatArray(1024)
        repeat(300) {
            val fft = bytes { arr -> for (i in arr.indices) arr[i] = rnd.nextInt(-128, 128).toByte() }
            legacy.update(fft); legacy.fillColumns(t1, b1)
            orig.update(IntArray(512) { fft[it].toInt() }, t2, b2)
            for (c in 0 until 1024) assertEquals(t2[c], t1[c], 0f)
        }
    }

    @Test fun clampKeepsLoudTrebleAtFullHeightWhereOriginalGlitches() {
        val fft = bytes { it[240] = (-90).toByte(); it[241] = (-90).toByte() } // bin 120, weight 8
        val fixed = SpectrumAnalyzer(false); val legacy = SpectrumAnalyzer(true)
        val tf = FloatArray(1024); val bf = FloatArray(1024)
        val tl = FloatArray(1024); val bl = FloatArray(1024)
        fixed.update(fft); fixed.fillColumns(tf, bf)
        legacy.update(fft); legacy.fillColumns(tl, bl)
        assertEquals(4095f, tf.max(), 0f)          // 32767 / 8
        assertTrue(tl.max() < 4095f)               // original wraps and shows the wrong height
    }

    @Test fun fallsAtMost800PerTick() {
        val loud = bytes { it[10] = (-100).toByte(); it[11] = (-100).toByte() } // bin 5, weight 1, mag2 20000
        val quiet = ByteArray(512)
        val a = SpectrumAnalyzer(false)
        val t = FloatArray(1024); val b = FloatArray(1024)
        a.update(loud); a.fillColumns(t, b)
        assertEquals(2500f, t.max(), 0f)
        a.update(quiet); a.fillColumns(t, b)
        assertEquals(2400f, t.max(), 0f)           // 20000 - 800 = 19200 -> /8
    }

    @Test fun silenceGivesMinimumHalfHeightOfOne() {
        val a = SpectrumAnalyzer(false)
        val t = FloatArray(1024); val b = FloatArray(1024)
        a.update(ByteArray(512)); a.fillColumns(t, b)
        for (c in 0 until 1024) { assertEquals(1f, t[c], 0f); assertEquals(-1f, b[c], 0f) }
    }

    @Test fun silenceFadeOutShrinksBy95PercentPerStep() {
        val r = RibbonState()
        r.top.fill(1000f); r.bottom.fill(-1000f)
        r.step(idle = true, waveCounter = 0)       // first idle frame: fade-out not armed yet -> idle wave
        // arm fade-out like the original does during live playback
        val r2 = RibbonState()
        r2.top.fill(1000f); r2.bottom.fill(-1000f)
        r2.step(idle = false, waveCounter = 1)     // live frame arms fadeOut = 100
        r2.step(idle = true, waveCounter = 1)
        assertEquals(950f, r2.top[0], 0.01f)
        assertEquals(-950f, r2.bottom[0], 0.01f)
        repeat(99) { r2.step(idle = true, waveCounter = 1) }
        assertTrue(r2.top[0] >= 2f)
    }

    @Test fun idleWaveKeepsMinimumThickness() {
        val r = RibbonState()
        repeat(500) { r.step(idle = true, waveCounter = 0) }
        for (c in 0 until 1024) assertTrue(r.top[c] - r.bottom[c] >= 4f - 1e-3f)
    }

    @Test fun crossfadeStartsAtIdleAndEndsAtLive() {
        val r = RibbonState()
        repeat(10) { r.step(idle = true, waveCounter = 0) }          // idle
        val idleSnapshot = r.top[100]
        r.top.fill(500f); r.bottom.fill(-500f)                        // fresh live data
        r.step(idle = false, waveCounter = 1)
        assertTrue(abs(r.top[100] - 500f) > 100f)                     // still mostly idle
        repeat(14) { r.top.fill(500f); r.bottom.fill(-500f); r.step(idle = false, waveCounter = it + 2) }
        r.top.fill(500f); r.bottom.fill(-500f)
        r.step(idle = false, waveCounter = 99)
        assertEquals(500f, r.top[100], 0.01f)
        assertTrue(idleSnapshot != 500f)
    }

    @Test fun stepBatchMatchesSingleStepsForIdleAndFadeOut() {
        val single = RibbonState()
        val batched = RibbonState()
        // Pure idle wave (multi-step skips intermediate sine waves)
        repeat(20) { single.step(idle = true, waveCounter = 0) }
        repeat(5) { batched.stepBatch(4, idle = true, waveCounter = 0) }
        for (c in 0 until Spectrum.COLUMNS) {
            assertEquals(single.top[c], batched.top[c], 1e-4f)
            assertEquals(single.bottom[c], batched.bottom[c], 1e-4f)
        }
        // Fade-out spanning past zero into idle wave
        single.top.fill(1000f); single.bottom.fill(-1000f)
        batched.top.fill(1000f); batched.bottom.fill(-1000f)
        single.step(idle = false, waveCounter = 1)
        batched.stepBatch(1, idle = false, waveCounter = 1)
        repeat(108) { single.step(idle = true, waveCounter = 1) }
        repeat(27) { batched.stepBatch(4, idle = true, waveCounter = 1) }
        for (c in 0 until Spectrum.COLUMNS) {
            assertEquals(single.top[c], batched.top[c], 1e-3f)
            assertEquals(single.bottom[c], batched.bottom[c], 1e-3f)
        }
    }

    @Test fun idleWaveRecurrenceMatchesDirectSin() {
        val r = RibbonState()
        val frame = 200
        repeat(frame + 1) { r.step(idle = true, waveCounter = 0) }
        val a1 = 120.0 * kotlin.math.sin(frame * 0.007)
        val a2 = 80.0 * kotlin.math.sin(frame * 0.023)
        val a3 = 40.0 * kotlin.math.sin(frame * 0.011)
        val a4 = 20.0 * kotlin.math.sin(frame * 0.031)
        for (i in 0 until Spectrum.COLUMNS) {
            var thick = abs(a1 * kotlin.math.sin((frame + i) * 0.013) + a2 * kotlin.math.sin((-frame + i) * 0.029)).toFloat()
            if (thick < 2f) thick = 2f
            val center = (a3 * kotlin.math.sin((frame + i) * 0.005) + a4 * kotlin.math.sin((frame + i) * 0.017)).toFloat()
            assertEquals(center + thick, r.top[i], 1e-3f)
            assertEquals(center - thick, r.bottom[i], 1e-3f)
        }
    }

    @Test fun autoTopKMatchesRefRankFourAndFallbackSort() {
        val fft = fftOf { musicLike(it) }
        val a4 = run(fft, AutoAnalyzer(AutoTuning(refRank = 4)))
        val a1 = run(fft, AutoAnalyzer(AutoTuning(refRank = 1)))
        val a20 = run(fft, AutoAnalyzer(AutoTuning(refRank = 20)))
        var fullCount1 = 0; var fullCount4 = 0; var fullCount20 = 0
        for (b in 0 until bars) {
            if (a1.barHeight(b) >= 399f) fullCount1++
            if (a4.barHeight(b) >= 399f) fullCount4++
            if (a20.barHeight(b) >= 399f) fullCount20++
        }
        assertTrue(fullCount4 >= fullCount1)
        assertTrue(fullCount20 >= fullCount4)
    }

    @Test fun transformMatchesOriginalScripts() {
        assertEquals(1440f, Transform.yRotationFor(1f), 0f)
        assertEquals(1f, Transform.pulse(0f), 1e-5f)
        assertEquals(3f, Transform.pulse(90f), 1e-5f)
        assertEquals(1f, Transform.pulse(180f), 1e-4f)
    }

    @Test fun ribbonSpansFullScreenWidthAtRotationZero() {
        val m = FloatArray(16)
        Transform.buildMatrix(m, 1080, 2400, 0f)
        val xRight = (Spectrum.COLUMNS - 1) / 2f                      // outermost column centre
        assertEquals(0.999f, m[0] * xRight, 0.002f)
        // 4095 units tall (max level) must exceed half the screen: bars can reach the edges when loud
        assertTrue(m[5] * 4095f > 1f)
    }

    // ---- Auto analyzer -----------------------------------------------------------------------

    private val size = 1024
    private val rate = 44100
    private val bars = Spectrum.BARS

    /** Build Visualizer-style FFT bytes (bin k = bytes 2k, 2k+1) from a magnitude-by-frequency function. */
    private fun fftOf(mag: (Float) -> Float): ByteArray {
        val fft = ByteArray(size)
        for (k in 1 until size / 2) {
            val f = k * rate.toFloat() / size
            fft[2 * k] = Math.round(mag(f)).coerceIn(-127, 127).toByte()
        }
        return fft
    }

    /** Typical music: flat below 150 Hz, then falling 6 dB per octave. */
    private fun musicLike(f: Float, peak: Float = 110f) = if (f < 150f) peak else peak * 150f / f

    private fun run(fft: ByteArray, a: AutoAnalyzer = AutoAnalyzer(), ticks: Int = 80): AutoAnalyzer {
        repeat(ticks) { a.onFft(fft, size, rate) }
        return a
    }

    /** First bar whose lower edge is at or above [hz]. */
    private fun barAt(a: AutoAnalyzer, hz: Float): Int { for (b in 0..bars) if (a.barStartHz(b) >= hz) return b; return bars }

    private fun mean(a: AutoAnalyzer, from: Int, to: Int): Float { var s = 0f; for (b in from until to) s += a.barHeight(b); return s / (to - from) }
    private fun peakOf(a: AutoAnalyzer, from: Int, to: Int): Float { var m = 0f; for (b in from until to) if (a.barHeight(b) > m) m = a.barHeight(b); return m }

    @Test fun autoEveryBarIsExactlyTheSameWidth() {
        val a = run(fftOf { musicLike(it) })
        val t = FloatArray(1024); val bt = FloatArray(1024)
        a.writeColumns(t, bt)
        for (bar in 0 until bars) {
            val first = t[bar * Spectrum.COLUMNS_PER_BAR]
            for (c in 0 until Spectrum.COLUMNS_PER_BAR) assertEquals(first, t[bar * Spectrum.COLUMNS_PER_BAR + c], 0f)
        }
        assertTrue(1024 == bars * Spectrum.COLUMNS_PER_BAR)
        // and neighbouring bars are not all identical: every bar has its own height
        var distinct = 0
        for (bar in 1 until bars) if (a.barHeight(bar) != a.barHeight(bar - 1)) distinct++
        println("   bars that differ from their left neighbour: $distinct of ${bars - 1}")
        assertTrue(distinct > 100)
    }

    @Test fun autoLayoutIsBassLeftVocalsMiddleTrebleRight() {
        val a = run(ByteArray(size), ticks = 1)
        val b250 = barAt(a, 250f); val b4k = barAt(a, 4000f); val b1k = barAt(a, 1000f)
        println("   bar0=%.0f Hz, 250 Hz at bar $b250, 1 kHz at bar $b1k, 4 kHz at bar $b4k, top=%.0f Hz".format(a.barStartHz(0), a.barStartHz(bars)))
        assertEquals(45f, a.barStartHz(0), 0.5f)
        for (b in 1..bars) assertTrue(a.barStartHz(b) > a.barStartHz(b - 1))
        assertTrue(a.barStartHz(bars) > 13000f)
        val vocalShare = (b4k - b250) / bars.toFloat()
        assertTrue(vocalShare > 0.45f && vocalShare < 0.65f)             // vocals/mids about half the bars
        assertTrue(b1k > bars * 0.3f && b1k < bars * 0.6f)               // 1 kHz in the middle area
    }

    @Test fun autoTonesLandInTheirZoneAndLoudestIsFullHeight() {
        val ref = run(ByteArray(size), ticks = 1)
        val b250 = barAt(ref, 250f); val b4k = barAt(ref, 4000f)
        for ((hz, from, to) in listOf(Triple(100f, 0, b250), Triple(1000f, b250, b4k), Triple(8000f, b4k, bars))) {
            val a = run(fftOf { f -> if (Math.abs(f - hz) < 45f) 100f else 0f })
            var best = 0; for (b in 0 until bars) if (a.barHeight(b) > a.barHeight(best)) best = b
            println("   tone $hz Hz -> bar $best height %.0f".format(a.barHeight(best)))
            assertTrue(best in from until to)
            // vocals and treble tones reach full height; the bass tone is muted to 25% by default but still clearly visible
            if (hz > 200f) assertEquals(400f, a.barHeight(best), 1f) else assertTrue(a.barHeight(best) > 50f)
        }
    }

    @Test fun autoKeepsSpikyBarsInsteadOfASmoothEnvelope() {
        val a = run(fftOf { f -> if (f < 250f || f > 4000f) 0f else if ((f / 43.07f).toInt() % 2 == 0) 90f else 15f })
        val from = barAt(a, 500f); val to = barAt(a, 3000f)
        var maxH = 0f; var minH = 1e9f
        for (b in from until to) { maxH = Math.max(maxH, a.barHeight(b)); minH = Math.min(minH, a.barHeight(b)) }
        println("   vocal bars with alternating bins: min %.1f max %.1f".format(minH, maxH))
        assertTrue(maxH / minH > 5f)
    }

    @Test fun autoMutesBassByHeightButVocalsAreMostActive() {
        val a = run(fftOf { musicLike(it) })
        val b250 = barAt(a, 250f); val b4k = barAt(a, 4000f)
        val bassM = mean(a, 0, b250); val vocM = mean(a, b250, b4k); val treM = mean(a, b4k, bars)
        println("   mean  bass=%.0f vocals=%.0f treble=%.0f   peak bass=%.0f vocals=%.0f treble=%.0f".format(
            bassM, vocM, treM, peakOf(a, 0, b250), peakOf(a, b250, b4k), peakOf(a, b4k, bars)))
        assertTrue(vocM > bassM * 1.5f && vocM > treM * 1.2f)            // vocals clearly the most active
        assertTrue(bassM > vocM * 0.15f && treM > vocM * 0.3f)           // bass is muted, not dead
    }

    @Test fun autoIsVolumeIndependent() {
        val loud = run(fftOf { musicLike(it, 120f) }, ticks = 200)
        val quiet = run(fftOf { musicLike(it, 60f) }, ticks = 200)
        val b250 = barAt(loud, 250f); val b4k = barAt(loud, 4000f)
        val l = peakOf(loud, b250, b4k); val q = peakOf(quiet, b250, b4k)
        println("   vocal peak loud=%.0f half-volume=%.0f".format(l, q))
        assertTrue(q > l * 0.85f)
    }

    @Test fun autoSilenceIsFlatAndFinite() {
        val a = run(ByteArray(size), ticks = 5)
        val t = FloatArray(1024); val b = FloatArray(1024)
        a.writeColumns(t, b)
        for (v in t) assertEquals(1f, v, 0f)
    }

    @Test fun autoFallsAQuarterOfFullHeightPerTick() {
        val a = run(fftOf { f -> if (Math.abs(f - 1000f) < 45f) 100f else 0f }, ticks = 3)
        var best = 0; for (b in 0 until bars) if (a.barHeight(b) > a.barHeight(best)) best = b
        val before = a.barHeight(best)
        a.onFft(ByteArray(size), size, rate)
        assertEquals(before - 100f, a.barHeight(best), 0.01f)
    }

    @Test fun autoBassPercentIsTheBassHeightPercent() {
        val flatSpectrum = fftOf { f -> if (f < 250f) 120f else if (f in 700f..1500f) 40f else 0f }   // strong bass, but the vocal band (many bars) is the loudest
        val full = run(flatSpectrum, AutoAnalyzer(AutoTuning(bassPct = 100f)))
        val quarter = run(flatSpectrum, AutoAnalyzer(AutoTuning(bassPct = 25f)))
        val b250 = barAt(full, 200f)
        var ratioSum = 0f; var n = 0
        for (b in 0 until b250) if (full.barHeight(b) > 20f && full.barHeight(b) < 390f) { ratioSum += quarter.barHeight(b) / full.barHeight(b); n++ }
        println("   bass at 25%% vs 100%%: height ratio %.2f over $n bars".format(ratioSum / n))
        assertTrue(n > 3)
        assertEquals(0.25f, ratioSum / n, 0.015f)
    }

    @Test fun autoSlidersChangeTheBalance() {
        val music = fftOf { musicLike(it) }
        val flat = run(music, AutoAnalyzer(AutoTuning(100f, 100f, 100f)))
        val bassUp = run(music, AutoAnalyzer(AutoTuning(400f, 100f, 100f)))
        val b250 = barAt(flat, 250f); val b4k = barAt(flat, 4000f)
        val r1 = mean(flat, 0, b250) / mean(flat, b250, b4k)
        val r2 = mean(bassUp, 0, b250) / mean(bassUp, b250, b4k)
        println("   bass/vocal mean ratio: neutral=%.2f bass x4=%.2f".format(r1, r2))
        assertTrue(r2 > r1)
    }
}
