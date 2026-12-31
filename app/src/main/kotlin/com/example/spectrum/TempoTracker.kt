package com.example.spectrum

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Finds the tempo (beats per minute) of the music that is playing, and turns it into a speed factor for the
 * Aurora look. Pure Kotlin, no Android classes.
 *
 * How it works:
 *  1. Every update the three band energies of [MilkAudio.bandDb] are compared with the previous update. Only the
 *     rises count (an "onset": a kick, a snare, a chord hit, a ticking tambour).
 *  2. Onsets are collected on a fixed 50 Hz grid (20 ms per step, whatever the frame rate is) into four rolling
 *     8-second windows: the combined weighted mix plus each band (bass, mids, treble) separately. Tracking each
 *     band independently lets a steady, quiet background pulse (like the 48 BPM / 1.25 s tick in Interstellar's
 *     "Mountains") lock cleanly even underneath huge non-periodic bass/organ swells.
 *  3. Twice a second each window is smoothed (±40 ms to tolerate capture frame jitter) and autocorrelated over
 *     45 to 180 BPM. The combined stream is preferred when confident; otherwise the clearest single band wins.
 *     If a candidate's direct lag (r1) is weak while its half-tempo lag (b/2) is strong, the true pulse b/2 wins.
 *  4. The estimate is only trusted after several readings in a row agree, follows slow drifts smoothly, and jumps
 *     to a new tempo only after several readings agree on it. When no clear beat exists, [bpm] drops back to 0.
 *
 * The result needs about 4 to 6 seconds of music to lock on; until then, and for music without a beat,
 * [speedFactor] gives 1.0 (the normal speed).
 */
class TempoTracker {
    companion object {
        /** Step of the onset grid in seconds (50 Hz). */
        const val HOP = 0.02
        /** Length of the analysis window in steps (8 seconds). */
        const val WINDOW = 400
        /** The window must hold this many steps (4 seconds) before the first estimate. */
        const val MIN_FILL = 200
        /** A new estimate every this many steps (0.5 s). */
        const val ESTIMATE_EVERY = 25
        /** Search starts at 45 BPM so slow ticks (e.g. Interstellar "Mountains" at 48 BPM = 1.25 s) lock directly. */
        const val MIN_BPM = 45
        const val MAX_BPM = 180
        /** Tempo that counts as "normal speed". */
        const val REFERENCE_BPM = 120.0
        /** The search prefers tempos near this one (in doubt between half and double speed, the one nearer wins). */
        private const val PRIOR_CENTER_BPM = 125.0
        private const val PRIOR_WIDTH_OCT = 0.7
        /** Weight of each band's energy rise (bass, mids, treble) for the combined stream. */
        private val BAND_WEIGHT = doubleArrayOf(1.0, 0.7, 0.3)
        /** Dead zone per band (dB): tighter for treble so quiet crisp ticks/tambours still register. */
        private val BAND_DEAD_ZONE_DB = doubleArrayOf(2.0, 1.5, 1.0)
        /** A single band can add at most this many dB per update, so a click cannot swamp the window. */
        private const val MAX_RISE_DB = 15.0
        /** Levels below this (dB) are the 8-bit noise floor of an empty band; rises are measured from this up. */
        private const val FLOOR_DB = -45.0
        /** Rises smaller than this (dB per update) are note wobble and noise in the combined stream. */
        private const val DEAD_ZONE_DB = 2.0
        /** Minimum onset strength (std dev) for the combined stream. */
        private const val MIN_STRENGTH = 0.8
        /** Minimum onset strength (std dev) for a single-band stream (catches quiet steady ticks/shakers). */
        private const val BAND_MIN_STRENGTH = 0.30
        /** Confidence needed before the combined stream is first accepted. */
        const val MIN_CONFIDENCE = 0.50
        /** Slightly stricter bar when locking from a single band alone (prevents false locks on random noise). */
        const val BAND_MIN_CONFIDENCE = 0.55
        /** Once locked, readings down to this confidence still count, so a quiet or sparse passage does not drop the tempo. */
        const val HOLD_CONFIDENCE = 0.40
        /** Readings in a row that must agree before the tempo is first accepted. */
        private const val LOCK_READINGS = 3
        /** Readings in a row that must agree on a different tempo before the tracker jumps to it (5 s). */
        private const val JUMP_READINGS = 10
        /** Once locked, readings within this many BPM stay rock-steady without jittering the displayed number. */
        private const val LOCK_DEADBAND_BPM = 1.5
        /** Seconds without a trustworthy estimate after which the tempo is dropped (silence resets immediately via reset()). */
        private const val LOSE_AFTER_SEC = 25.0
        /** Two tempos closer than this (in octaves, 0.06 = about 4 %) count as the same. */
        private const val SAME_OCT = 0.06

        /** Speed factor for a tempo: 1.0 at 120 BPM, slower below, faster above, limited to 0.6 .. 1.5. */
        fun factorFor(bpm: Double): Double =
            if (bpm <= 0.0) 1.0 else (bpm / REFERENCE_BPM).pow(0.7).coerceIn(0.6, 1.5)
    }

    /** Tempo in beats per minute, smoothed. 0 = not known (no music, no clear beat, or still listening). */
    @Volatile var bpm = 0.0
        private set

    /** How clearly the music repeats itself, 0..1 (0.5 and above is a clear beat). */
    @Volatile var confidence = 0.0
        private set

    /** The last raw reading of the autocorrelation (before smoothing and the lock rules), 0 = no reading or no clear beat. For the recording. */
    @Volatile var rawBpm = 0.0
        private set

    /** Onset strength of the latest [update] call (0 = nothing struck), for the recording. */
    @Volatile var lastOnset = 0.0
        private set

    /** Seconds of music analysed so far (up to the window length), for the sound check display. */
    val listenedSeconds get() = filled * HOP

    private val ring = DoubleArray(WINDOW)
    private val bandRings = Array(3) { DoubleArray(WINDOW) }
    private var head = 0          // next write position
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

    /** Forget everything (music stopped, or the wallpaper was hidden). */
    fun reset() {
        java.util.Arrays.fill(ring, 0.0)
        for (b in 0 until 3) java.util.Arrays.fill(bandRings[b], 0.0)
        head = 0; filled = 0; sinceEstimate = 0
        java.util.Arrays.fill(prevDb, -90.0)
        pendingOnset = 0.0
        java.util.Arrays.fill(pendingBand, 0.0)
        pendingTime = 0.0
        bpm = 0.0; confidence = 0.0; rawBpm = 0.0; lastOnset = 0.0
        agreeCount = 0; agreeBpm = 0.0; lastGoodSec = 0.0; clock = 0.0
    }

    /**
     * Feed one analysis result. [bandDb] is [MilkAudio.bandDb] (bass, mids, treble in dB), [dt] the seconds since
     * the previous call (any frame rate). Call it right after [MilkAudio.update]. Sound that was silent before
     * (-89 dB or lower) does not count as an onset, so music starting after silence is not a false beat.
     */
    fun update(bandDb: DoubleArray, dt: Double) {
        if (!(dt > 0.0) || dt > 0.5) { return }
        clock += dt
        var onset = 0.0
        var anySound = false
        for (b in 0 until 3) {
            val now = bandDb[b]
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
        if (!anySound && filled == 0) {
            java.util.Arrays.fill(pendingBand, 0.0)
            return          // nothing playing and nothing collected: stay empty
        }

        // spread the onsets of this call over the 20 ms grid (a 33 ms frame covers 1.65 steps, a 10 ms frame 0.5)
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

    private class Candidate(var bpm: Double = 0.0, var conf: Double = 0.0, var valid: Boolean = false)

    private val candAll = Candidate()
    private val candBands = Array(3) { Candidate() }

    private fun scoreStream(src: DoubleArray, minStrength: Double, out: Candidate) {
        out.bpm = 0.0; out.conf = 0.0; out.valid = false
        val n = filled
        for (i in 0 until n) lin[i] = src[(head - n + i + WINDOW) % WINDOW]

        // 5-tap blur (±40 ms) so hits jittered across 26 ms phone frames still line up on the 20 ms grid
        // without washing out fast 165-180 BPM beats (period 333-363 ms = 17-18 steps).
        for (i in 0 until n) {
            val l2 = lin[max(0, i - 2)]
            val l1 = lin[max(0, i - 1)]
            val c = lin[i]
            val r1 = lin[min(n - 1, i + 1)]
            val r2 = lin[min(n - 1, i + 2)]
            blur[i] = 0.1 * l2 + 0.2 * l1 + 0.4 * c + 0.2 * r1 + 0.1 * r2
        }

        var sum = 0.0
        for (i in 0 until n) sum += blur[i]
        val mean = sum / n
        var r0 = 0.0
        for (i in 0 until n) { blur[i] -= mean; r0 += blur[i] * blur[i] }
        r0 /= n
        if (sqrt(r0) < minStrength) return   // hardly any hits: pad, drone, noise

        val maxLag = min(WINDOW - 8, n - 8)
        for (l in 0..maxLag) {
            var acc = 0.0
            for (i in l until n) acc += blur[i] * blur[i - l]
            rho[l] = acc / (n - l) / r0
        }
        fun rhoAt(lag: Double): Double {
            if (lag >= maxLag) return 0.0
            val l0 = lag.toInt()
            val f = lag - l0
            return rho[l0] * (1.0 - f) + rho[l0 + 1] * f
        }

        var best = -1.0
        var bestBpm = 0
        var bestRho = 0.0
        for (b in MIN_BPM..MAX_BPM) {
            val lag = 60.0 / b / HOP
            val r1 = rhoAt(lag)
            val r2 = rhoAt(2.0 * lag)
            var s = r1 + 0.5 * r2                       // the beat and the bar-ish repeat both vouch for it
            val oct = ln(b / PRIOR_CENTER_BPM) / ln(2.0)
            val prior = exp(-0.5 * (oct / PRIOR_WIDTH_OCT) * (oct / PRIOR_WIDTH_OCT))
            s = if (s > 0.0) s * prior else s
            scoreBuf[b - MIN_BPM] = s
            if (s > best) { best = s; bestBpm = b; bestRho = r1 }
        }
        if (bestBpm == 0) return

        // sharpen: parabolic interpolation around the best 1-BPM step
        var est = bestBpm.toDouble()
        val i = bestBpm - MIN_BPM
        if (i in 1 until scoreBuf.size - 1) {
            val a = scoreBuf[i - 1]; val c = scoreBuf[i + 1]; val m = scoreBuf[i]
            val den = a - 2 * m + c
            if (den < -1e-9) est += (0.5 * (a - c) / den).coerceIn(-0.5, 0.5)
        }

        // Subharmonic disambiguation: if a double-time candidate won mainly via r2 (weak direct r1)
        // while half the tempo has a crisp direct pulse (e.g. 48 BPM ticking clock), report the true pulse.
        var conf = bestRho.coerceIn(0.0, 1.0)
        val half = est * 0.5
        if (conf < 0.35 && half >= MIN_BPM) {
            val rHalf = rhoAt(60.0 / half / HOP).coerceIn(0.0, 1.0)
            if (rHalf >= BAND_MIN_CONFIDENCE) {
                est = half
                conf = rHalf
            }
        }

        out.bpm = est
        out.conf = conf
        out.valid = true
    }

    private fun estimate() {
        scoreStream(ring, MIN_STRENGTH, candAll)
        for (b in 0 until 3) scoreStream(bandRings[b], BAND_MIN_STRENGTH, candBands[b])

        val locked = bpm > 0.0
        val needAll = if (locked) HOLD_CONFIDENCE else MIN_CONFIDENCE
        val needBand = if (locked) HOLD_CONFIDENCE else BAND_MIN_CONFIDENCE

        val chosen: Candidate? = if (candAll.valid && candAll.conf >= needAll) {
            candAll
        } else {
            // Single-band fallback: picks up a steady tick/tambour/hi-hat/kick buried under non-periodic swells.
            var bestBand: Candidate? = null
            for (b in 0 until 3) {
                val c = candBands[b]
                if (c.valid && c.conf >= needBand && (bestBand == null || c.conf > bestBand.conf)) {
                    bestBand = c
                }
            }
            bestBand
        }

        if (chosen != null) {
            rawBpm = chosen.bpm
            confidence = chosen.conf
            accept(chosen.bpm)
            return
        }

        // Diagnostics: keep the highest-confidence rejected estimate visible instead of blanking to 0.
        var diag: Candidate? = if (candAll.valid) candAll else null
        for (b in 0 until 3) {
            val c = candBands[b]
            if (c.valid && (diag == null || c.conf > diag.conf)) diag = c
        }
        if (diag != null) {
            rawBpm = diag.bpm
            confidence = diag.conf
            dropIfStale()
        } else {
            noEstimate()
        }
    }

    private fun noEstimate() {
        confidence = 0.0; rawBpm = 0.0
        dropIfStale()
    }

    /** Keeps the latest raw reading and confidence for diagnostics, but drops the locked tempo if stale. */
    private fun dropIfStale() {
        agreeCount = 0
        if (bpm > 0.0 && clock - lastGoodSec > LOSE_AFTER_SEC) bpm = 0.0
    }

    private fun octDiff(a: Double, b: Double) = abs(ln(a / b) / ln(2.0))

    private fun accept(est: Double) {
        lastGoodSec = clock
        if (bpm > 0.0 && octDiff(est, bpm) < SAME_OCT) {
            // Same tempo: hold rock-steady inside the deadband so small jitter does not wiggle the number.
            if (abs(est - bpm) >= LOCK_DEADBAND_BPM) {
                bpm += 0.08 * (est - bpm)
            }
            agreeCount = 0
            return
        }
        // A harmonic/subharmonic reading (e.g. 96 BPM while locked at 48 BPM in "Mountains") confirms the same pulse:
        // keep the locked tempo alive instead of flipping octaves mid-song.
        if (bpm > 0.0 && (octDiff(est, bpm * 2.0) < SAME_OCT || octDiff(est, bpm * 0.5) < SAME_OCT)) {
            agreeCount = 0
            return
        }
        // A genuinely different tempo (or none yet): require steady agreement before accepting or jumping.
        if (agreeCount > 0 && octDiff(est, agreeBpm) < SAME_OCT) {
            agreeCount++
            agreeBpm += 0.4 * (est - agreeBpm)
        } else {
            agreeCount = 1
            agreeBpm = est
        }
        val needed = if (bpm > 0.0) JUMP_READINGS else LOCK_READINGS
        if (agreeCount >= needed) {
            bpm = agreeBpm
            agreeCount = 0
        }
    }

    /** The speed factor for the music right now: 1.0 = normal speed (also while the tempo is unknown). Not smoothed, see [TempoSmoother]. */
    val speedFactor: Double get() = factorFor(bpm)
}

/** Eases the speed factor toward its target so that a new tempo never makes the picture jerk. */
class TempoSmoother {
    var value = 1.0
        private set

    /** [timeConstantSec] about 1.5: roughly 4 s to follow a change fully. */
    fun step(target: Double, dt: Double, timeConstantSec: Double = 1.5): Double {
        val k = 1.0 - exp(-max(0.0, dt) / timeConstantSec)
        value += (target - value) * k
        return value
    }

    fun reset() { value = 1.0 }
}
