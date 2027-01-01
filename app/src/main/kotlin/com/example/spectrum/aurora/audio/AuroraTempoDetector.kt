package com.example.spectrum.aurora.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Multi-band 50 Hz onset autocorrelation BPM tracker (`45..180 BPM`) + smooth speed-scale governor.
 * Pure Kotlin, zero Android dependencies.
 */
class AuroraTempoDetector {

    companion object {
        const val HOP = 0.02
        const val WINDOW = 400
        const val MIN_FILL = 200
        const val ESTIMATE_EVERY = 25
        const val MIN_BPM = 45
        const val MAX_BPM = 180
        const val REFERENCE_BPM = 120.0

        private const val PRIOR_CENTER_BPM = 125.0
        private const val PRIOR_WIDTH_OCT = 0.7
        private val BAND_WEIGHT = doubleArrayOf(1.0, 0.7, 0.3)
        private val BAND_DEAD_ZONE_DB = doubleArrayOf(2.0, 1.5, 1.0)
        private const val MAX_RISE_DB = 15.0
        private const val FLOOR_DB = -45.0
        private const val DEAD_ZONE_DB = 2.0
        private const val MIN_STRENGTH = 0.8
        private const val BAND_MIN_STRENGTH = 0.30
        const val MIN_CONFIDENCE = 0.50
        const val BAND_MIN_CONFIDENCE = 0.55
        const val HOLD_CONFIDENCE = 0.40
        private const val LOCK_READINGS = 3
        private const val JUMP_READINGS = 10
        private const val LOCK_DEADBAND_BPM = 1.5
        private const val LOSE_AFTER_SEC = 25.0
        private const val SAME_OCT = 0.06

        fun scaleForBpm(bpm: Double): Double =
            if (bpm <= 0.0) 1.0 else (bpm / REFERENCE_BPM).pow(0.7).coerceIn(0.6, 1.5)
    }

    @Volatile var bpm: Double = 0.0
        private set
    @Volatile var confidence: Double = 0.0
        private set
    @Volatile var rawBpm: Double = 0.0
        private set
    @Volatile var lastOnset: Double = 0.0
        private set

    val targetSpeedScale: Double get() = scaleForBpm(bpm)

    private var smoothedScale = 1.0

    private val ring = DoubleArray(WINDOW)
    private val bandRings = Array(3) { DoubleArray(WINDOW) }
    private var head = 0
    private var filled = 0
    private val prevDb = DoubleArray(3) { -90.0 }
    private var pendingOnset = 0.0
    private val pendingBand = DoubleArray(3)
    private var pendingTime = 0.0
    private var sinceEstimate = 0

    private val lin = DoubleArray(WINDOW)
    private val blur = DoubleArray(WINDOW)
    private val rho = DoubleArray(2 * (WINDOW / 2) + 2)
    private val scoreBuf = DoubleArray(MAX_BPM - MIN_BPM + 1)

    private var agreeCount = 0
    private var agreeBpm = 0.0
    private var lastGoodSec = 0.0
    private var clock = 0.0

    private class Candidate(var bpm: Double = 0.0, var conf: Double = 0.0, var valid: Boolean = false)
    private val candAll = Candidate()
    private val candBands = Array(3) { Candidate() }

    fun reset() {
        ring.fill(0.0)
        for (b in 0 until 3) bandRings[b].fill(0.0)
        head = 0
        filled = 0
        sinceEstimate = 0
        prevDb.fill(-90.0)
        pendingOnset = 0.0
        pendingBand.fill(0.0)
        pendingTime = 0.0
        bpm = 0.0
        confidence = 0.0
        rawBpm = 0.0
        lastOnset = 0.0
        smoothedScale = 1.0
        agreeCount = 0
        agreeBpm = 0.0
        lastGoodSec = 0.0
        clock = 0.0
    }

    /** Advances onset buffers and returns the smoothed tempo speed multiplier (`0.6..1.5`). */
    fun update(band3Db: DoubleArray, dt: Double, isIdle: Boolean): Double {
        if (isIdle) {
            if (filled > 0 || bpm > 0.0) reset()
            return 1.0
        }
        if (!(dt > 0.0) || dt > 0.5) return smoothedScale
        clock += dt
        var onset = 0.0
        var anySound = false
        for (b in 0 until 3) {
            val now = band3Db[b]
            if (now > -89.0) anySound = true
            var bandOnset = 0.0
            if (prevDb[b] > -89.0) {
                val baseRise = max(now, FLOOR_DB) - max(prevDb[b], FLOOR_DB)
                val combRise = baseRise - DEAD_ZONE_DB
                if (combRise > 0.0) onset += BAND_WEIGHT[b] * min(combRise, MAX_RISE_DB)
                val sepRise = baseRise - BAND_DEAD_ZONE_DB[b]
                if (sepRise > 0.0) bandOnset = min(sepRise, MAX_RISE_DB)
            }
            pendingBand[b] += bandOnset
            prevDb[b] = now
        }
        lastOnset = onset
        if (anySound || filled > 0) {
            pendingOnset += onset
            pendingTime += dt
            while (pendingTime >= HOP) {
                val share = HOP / pendingTime
                val v = pendingOnset * share
                pendingOnset -= v
                val b0 = pendingBand[0] * share; pendingBand[0] -= b0
                val b1 = pendingBand[1] * share; pendingBand[1] -= b1
                val b2 = pendingBand[2] * share; pendingBand[2] -= b2
                pendingTime -= HOP
                push(v, b0, b1, b2)
            }
        }
        // Smooth speed factor with 1.2s time constant so tempo lock never jerks ribbon motion
        val target = targetSpeedScale
        smoothedScale += (target - smoothedScale) * (1.0 - exp(-dt / 1.2))
        return smoothedScale
    }

    private fun push(v: Double, b0: Double, b1: Double, b2: Double) {
        ring[head] = v
        bandRings[0][head] = b0
        bandRings[1][head] = b1
        bandRings[2][head] = b2
        head = (head + 1) % WINDOW
        if (filled < WINDOW) filled++
        if (++sinceEstimate >= ESTIMATE_EVERY && filled >= MIN_FILL) {
            sinceEstimate = 0
            estimate()
        }
    }

    private fun estimate() {
        scoreStream(ring, MIN_STRENGTH, candAll)
        for (b in 0 until 3) scoreStream(bandRings[b], BAND_MIN_STRENGTH, candBands[b])

        val holdBar = if (bpm > 0.0) HOLD_CONFIDENCE else MIN_CONFIDENCE
        val bandBar = if (bpm > 0.0) HOLD_CONFIDENCE + 0.05 else BAND_MIN_CONFIDENCE

        var best: Candidate? = null
        if (candAll.valid && candAll.conf >= holdBar) {
            best = candAll
        } else {
            for (b in 0 until 3) {
                val c = candBands[b]
                if (c.valid && c.conf >= bandBar && (best == null || c.conf > best.conf)) best = c
            }
        }

        if (best == null) {
            rawBpm = 0.0
            confidence = candAll.conf
            if (bpm > 0.0 && clock - lastGoodSec > LOSE_AFTER_SEC) {
                bpm = 0.0
                agreeCount = 0
            }
            return
        }

        rawBpm = best.bpm
        confidence = best.conf
        lastGoodSec = clock

        if (bpm <= 0.0) {
            if (sameTempo(best.bpm, agreeBpm)) {
                agreeCount++
                agreeBpm = 0.5 * (agreeBpm + best.bpm)
                if (agreeCount >= LOCK_READINGS) {
                    bpm = agreeBpm
                    agreeCount = 0
                }
            } else {
                agreeBpm = best.bpm
                agreeCount = 1
            }
        } else if (sameTempo(best.bpm, bpm)) {
            agreeCount = 0
            if (abs(best.bpm - bpm) > LOCK_DEADBAND_BPM) {
                bpm = 0.75 * bpm + 0.25 * best.bpm
            }
        } else {
            if (sameTempo(best.bpm, agreeBpm)) {
                agreeCount++
                agreeBpm = 0.5 * (agreeBpm + best.bpm)
                if (agreeCount >= JUMP_READINGS) {
                    bpm = agreeBpm
                    agreeCount = 0
                }
            } else {
                agreeBpm = best.bpm
                agreeCount = 1
            }
        }
    }

    private fun sameTempo(a: Double, b: Double): Boolean {
        if (a <= 0.0 || b <= 0.0) return false
        return abs(ln(a / b) / ln(2.0)) <= SAME_OCT
    }

    private fun scoreStream(src: DoubleArray, minStrength: Double, out: Candidate) {
        out.valid = false
        out.bpm = 0.0
        out.conf = 0.0
        val n = filled
        val start = if (filled < WINDOW) 0 else head
        for (i in 0 until n) lin[i] = src[(start + i) % WINDOW]

        for (i in 0 until n) {
            var s = 0.0
            var wSum = 0.0
            for (d in -2..2) {
                val j = i + d
                if (j in 0 until n) {
                    val w = when (abs(d)) { 0 -> 1.0; 1 -> 0.65; else -> 0.25 }
                    s += lin[j] * w
                    wSum += w
                }
            }
            blur[i] = s / wSum
        }

        var mean = 0.0
        for (i in 0 until n) mean += blur[i]
        mean /= n
        var varSum = 0.0
        for (i in 0 until n) {
            val d = blur[i] - mean
            varSum += d * d
        }
        val std = sqrt(varSum / n)
        if (std < minStrength) return

        val maxLag = min(n / 2, (60.0 / MIN_BPM / HOP * 2.0).roundToInt() + 2).coerceAtMost(rho.size - 1)
        for (lag in 1..maxLag) {
            var num = 0.0
            var d1 = 0.0
            var d2 = 0.0
            val count = n - lag
            if (count < 40) {
                rho[lag] = 0.0
                continue
            }
            for (i in 0 until count) {
                val a = blur[i] - mean
                val b = blur[i + lag] - mean
                num += a * b
                d1 += a * a
                d2 += b * b
            }
            val den = sqrt(d1 * d2)
            rho[lag] = if (den > 1e-6) (num / den).coerceIn(-1.0, 1.0) else 0.0
        }

        fun corrAt(lagSec: Double): Double {
            val lf = lagSec / HOP
            val l0 = lf.toInt()
            if (l0 < 1 || l0 + 1 > maxLag) return 0.0
            val frac = lf - l0
            return rho[l0] * (1.0 - frac) + rho[l0 + 1] * frac
        }

        var bestBpm = 0
        var bestScore = -1.0
        for (b in MIN_BPM..MAX_BPM) {
            val period = 60.0 / b
            val r1 = max(0.0, corrAt(period))
            val r2 = max(0.0, corrAt(period * 2.0))
            val comb = 0.68 * r1 + 0.32 * r2
            val oct = ln(b / PRIOR_CENTER_BPM) / ln(2.0)
            val prior = exp(-0.5 * (oct / PRIOR_WIDTH_OCT) * (oct / PRIOR_WIDTH_OCT))
            val sc = comb * (0.82 + 0.18 * prior)
            scoreBuf[b - MIN_BPM] = sc
            if (sc > bestScore) {
                bestScore = sc
                bestBpm = b
            }
        }
        if (bestBpm == 0 || bestScore <= 0.0) return

        // Half-tempo disambiguation: if direct pulse r1 is weak while b/2 has strong direct pulse, pick b/2
        if (bestBpm >= MIN_BPM * 2) {
            val half = bestBpm / 2
            val r1Fast = max(0.0, corrAt(60.0 / bestBpm))
            val r1Half = max(0.0, corrAt(60.0 / half))
            if (r1Half > r1Fast * 1.25 && r1Half >= 0.35) {
                bestBpm = half
            }
        }

        val r1Best = max(0.0, corrAt(60.0 / bestBpm))
        val r2Best = max(0.0, corrAt(120.0 / bestBpm))
        val rawConf = (0.72 * r1Best + 0.28 * r2Best) * 1.35
        out.bpm = bestBpm.toDouble()
        out.conf = rawConf.coerceIn(0.0, 1.0)
        out.valid = true
    }
}
