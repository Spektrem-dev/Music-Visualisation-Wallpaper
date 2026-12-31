package com.example.spectrum

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * "$$$ Royal - Mashup (197)" (MilkDrop preset, from butterchurn-presets) translated by hand from its
 * converted JSON: the per-frame equations, the per-pixel warp equations, the three custom waves and
 * the one custom shape. All maths in Double like the JavaScript original.
 */
class RoyalPreset {

    // ---- MilkDrop expression helpers (same semantics as butterchurn's eel functions) ----
    private fun below(a: Double, b: Double) = if (a < b) 1.0 else 0.0
    private fun above(a: Double, b: Double) = if (a > b) 1.0 else 0.0
    private fun equal(a: Double, b: Double) = if (abs(a - b) < 1e-5) 1.0 else 0.0
    private fun bnot(a: Double) = if (abs(a) < 1e-5) 1.0 else 0.0
    private fun div(a: Double, b: Double) = if (b == 0.0) 0.0 else a / b
    private fun mod(a: Double, b: Double) = if (floor(b) == 0.0) 0.0 else floor(a) % floor(b)
    private fun pw(a: Double, b: Double): Double { val r = a.pow(b); return if (r.isFinite()) r else 0.0 }

    // ---- base values (preset defaults filled in) ----
    private val zoomexp = 1.0
    private val warp = 0.00052
    private val warpAnimSpeed = 1.0
    private val warpScale = 1.0
    private val cx = 0.5
    private val cy = 0.5

    // ---- persistent per-frame variables ----
    var q1 = 0.0; private set
    var q2 = 0.0; private set
    var q3 = 0.0; private set
    private var basstime = 0.0
    private var stickybit = 0.0
    private var volavg = 0.0
    private var volavg2 = 0.0
    private var sample1 = 0.0
    private var sample2 = 0.0
    private var bit2 = 0.0
    private var difftime = 0.0
    private var diff = 0.0
    private var edge = 0.0
    private var vol = 0.0
    private var basssum = 0.0

    // ---- tuning (100% / 1.0 = the original preset exactly) ----
    /** Zoom pulse on loudness jumps: zoom = 1 + .05 * rad * (1 + punch * (q3 - 1)) * flow. */
    var punch = 1.0
    /** Overall scale of the outward zoom flow (lowered while idle so the picture drifts slowly). */
    var flow = 1.0
    /** Speed of the three wandering lines: speed = .8 * bass_att * waveSpeed. */
    var waveSpeed = 1.0

    // ---- Phase B instrument multipliers (1.0 = exact original preset) ----
    /** Multiplier for the feedback warp displacement in [warpMesh]. */
    var warpMul = 1.0
    /** Multiplier for how far the three custom waves wander from screen centre. */
    var waveSizeMul = 1.0
    /** Multiplier for the audio wobble amplitude of the three custom waves. */
    var waveAmountMul = 1.0

    /**
     * Loud-music limiter for the three wandering lines (1.3 by default, 0 = off = exactly the original preset).
     * In the original the line speed grows with the smoothed bass without any limit, and when the music is loud
     * the lines scribble so fast that they melt into one fat smear. Bass and smoothed bass above 1 are soft-limited
     * so they never exceed this value, which keeps the lines as thin and readable as in quiet music.
     */
    var loudCap = 1.3

    /** The smoothed bass as the lines see it (after the loud-music limiter). */
    fun limitedLevel(v: Double): Double = limited(v)

    private fun limited(v: Double): Double =
        if (loudCap <= 1.0 || v <= 1.0) v else 1.0 + (loudCap - 1.0) * kotlin.math.tanh((v - 1.0) / (loudCap - 1.0))

    /** mv_a of the original: motion vectors flash on big loudness jumps (not drawn by this port). */
    var mvA = 0.0; private set

    fun frame(time: Double, bass: Double, mid: Double, treb: Double, bassAtt: Double) {
        basstime += 0.03 * bass
        q1 = 4 * basstime
        if (abs(below(basstime, 1e3)) > 0.00001) basstime = 1e3
        basstime += 0.03 * bassAtt
        vol = pw(bass + mid + treb, 2.0)
        basssum = vol
        stickybit = mod(time, 2.0)
        volavg += vol * equal(stickybit, 1.0)
        sample1 += equal(stickybit, 1.0)
        volavg2 += vol * equal(stickybit, 0.0)
        sample2 += equal(stickybit, 0.0)
        edge = bnot(equal(bit2, stickybit))
        volavg -= volavg * edge * stickybit
        volavg2 -= volavg2 * edge * equal(stickybit, 0.0)
        sample1 -= sample1 * edge * stickybit
        sample2 -= sample2 * edge * equal(stickybit, 0.0)
        diff = if (abs(equal(stickybit, 1.0)) > 0.00001) div(basssum, div(volavg2, sample2)) else 0.0
        diff = if (abs(equal(stickybit, 0.0)) > 0.00001) div(basssum, div(volavg, sample1)) else diff
        // Guard against extreme spikes (100x-350x) when dividing by a near-zero average right after silence.
        if (loudCap > 1.0) diff = diff.coerceIn(0.0, 8.0)
        q3 = diff
        bit2 = mod(time, 2.0)
        difftime += 0.03 * diff
        q2 = difftime
        if (abs(above(difftime, 2e3)) > 0.00001) difftime = 0.0
        mvA = above(diff, 10.0)
    }

    /**
     * Per-pixel equations: fills [out] with the warped texture coordinate (u, v) for every vertex of
     * the (meshW+1) x (meshH+1) grid, row 0 = top of the screen. [ax]/[ay] are Butterchurn's
     * aspectx / aspecty.
     */
    fun warpMesh(out: FloatArray, meshW: Int, meshH: Int, ax: Double, ay: Double, time: Double) {
        val n = time * warpAnimSpeed
        val l = 1 / warpScale
        val m = 11.68 + 4 * cos(1.413 * n + 10)
        val u = 8.77 + 3 * cos(1.113 * n + 7)
        val g = 10.54 + 3 * cos(1.233 * n + 3)
        val a = 11.49 + 4 * cos(0.933 * n + 5)
        var k = 0
        for (t in 0..meshH) {
            val r = t.toDouble() / meshH * 2 - 1
            for (e in 0..meshW) {
                val p = e.toDouble() / meshW * 2 - 1
                val rad = sqrt(p * p * ax * ax + r * r * ay * ay)
                // pixel eq: zoom = 1 + .05*q3*rad, rot = 0 (punch = 1 and flow = 1 give exactly that)
                // with the limiter on, a pulse is capped at 8x (after near-silence the preset can reach 600x and flash the picture)
                val q = if (loudCap > 1.0) minOf(q3, 8.0) else q3
                val zoom = 1 + 0.05 * (1 + punch * (q - 1)) * rad * flow
                val v = 1 / pw(zoom, pw(zoomexp, 2 * rad - 1))
                var i = 0.5 * p * ax * v + 0.5
                var x = 0.5 * -r * ay * v + 0.5
                i = (i - cx) / 1.0 + cx
                x = (x - cy) / 1.0 + cy
                if (warp != 0.0) {
                    val wAmt = 0.0035 * warp * warpMul
                    i += wAmt * sin(0.333 * n + l * (p * m - r * a))
                    x += wAmt * cos(0.375 * n - l * (p * g + r * u))
                    i += wAmt * cos(0.753 * n - l * (p * u - r * g))
                    x += wAmt * sin(0.825 * n + l * (p * m + r * a))
                }
                // rot = 0 -> rotation is the identity; dx = dy = 0
                i = (i - 0.5) / ax + 0.5
                x = (x - 0.5) / ay + 0.5
                out[k++] = i.toFloat()
                out[k++] = x.toFloat()
            }
        }
    }

    // ---- custom shape 1 (textured black square that darkens the frame) ----
    /** Rotation of the shape: ang = .2 * q1 */
    fun shapeAngle() = 0.2 * q1

    // ---- the three custom waves ----
    class Wave(val index: Int) {
        var xs = 0.0
        var ys = 0.0
    }

    val waves = arrayOf(Wave(0), Wave(1), Wave(2))

    /**
     * Runs the point equations of wave [w] for its 512 points. Writes clip-space positions to [pos]
     * (x, y per point) and colors to [col] (r, g, b, a per point); returns the point count.
     */
    fun wavePoints(
        w: Wave, audio: MilkAudio, time: Double, bassAtt: Double, bass: Double,
        invAx: Double, invAy: Double, pos: FloatArray, col: FloatArray
    ): Int {
        val samples = 512
        val bassAtt = limited(bassAtt)
        val bass = limited(bass)
        val scale = 0.004 * waveAmountMul   // .004 * scaling(1) * wave_scale(1)
        val yMul = if (w.index == 0) 0.12 else 0.14
        val rF = doubleArrayOf(1.22, 1.322, 1.622)[w.index]
        val gF = doubleArrayOf(1.307, 1.5407, 1.2407)[w.index]
        val bF = doubleArrayOf(1.959, 1.759, 1.359)[w.index]
        for (c in 0 until samples) {
            val value2 = audio.timeR[c] * scale
            val sample = c.toDouble() / (samples - 1)
            val speed = 0.8 * bassAtt * waveSpeed
            val v = 1e6 * sample + value2 * bass * 0.1
            w.xs += sin(v) * speed * atan(1.51 * v)
            w.ys += sin(v) * speed * atan(10 * v)
            var x = 0.5 + 0.5 * sin(0.1 * w.xs) * cos(0.2 * time + w.xs)
            var y = 0.5 + 0.5 * sin(yMul * w.ys) * cos(0.1 * time + w.xs)
            x = 0.8 * x + 0.1
            y = 0.8 * y + 0.1
            if (w.index == 1) { x = 0.6 * x + 0.2; y = 0.6 * y + 0.2 }
            if (w.index == 2) { x = 0.25 * x + 0.375; y = 0.25 * y + 0.375 }
            if (waveSizeMul != 1.0) {
                x = 0.5 + (x - 0.5) * waveSizeMul
                y = 0.5 + (y - 0.5) * waveSizeMul
            }
            val r = 0.5 * sin(rF * time) + 0.6
            val g = 0.4 + 0.4 * sin(gF * time + 2 * y)
            val b = 0.4 + 0.4 * sin(bF * time + 2 * x)
            if (abs(above(w.xs, 1e3)) > 0.00001) w.xs = 0.0
            if (abs(above(w.ys, 1e3)) > 0.00001) w.ys = 0.0
            pos[2 * c] = ((2 * x - 1) * invAx).toFloat()
            pos[2 * c + 1] = ((-2 * y + 1) * invAy).toFloat()
            col[4 * c] = r.toFloat(); col[4 * c + 1] = g.toFloat(); col[4 * c + 2] = b.toFloat(); col[4 * c + 3] = 1f
        }
        return samples
    }

    companion object {
        /** MilkDrop's SmoothWave: inserts one cubic-interpolated point between neighbours (2n-1 points). */
        fun smooth(pos: FloatArray, col: FloatArray, n: Int, outPos: FloatArray, outCol: FloatArray): Int {
            var o = 0
            var prev = 0
            var next = 1
            for (m in 0 until n - 1) {
                val a = next
                next = minOf(n - 1, m + 2)
                outPos[2 * o] = pos[2 * m]; outPos[2 * o + 1] = pos[2 * m + 1]
                for (c in 0 until 2) {
                    outPos[2 * (o + 1) + c] =
                        0.5f * (-0.15f * pos[2 * prev + c] + 1.15f * pos[2 * m + c] + 1.15f * pos[2 * a + c] - 0.15f * pos[2 * next + c])
                }
                for (k in 0 until 4) {
                    outCol[4 * o + k] = col[4 * m + k]
                    outCol[4 * (o + 1) + k] = col[4 * m + k]
                }
                prev = m
                o += 2
            }
            outPos[2 * o] = pos[2 * (n - 1)]; outPos[2 * o + 1] = pos[2 * (n - 1) + 1]
            for (k in 0 until 4) outCol[4 * o + k] = col[4 * (n - 1) + k]
            return 2 * n - 1
        }
    }
}
