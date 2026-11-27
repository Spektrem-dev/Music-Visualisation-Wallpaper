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
 *     rises count (an "onset": a kick, a snare, a chord hit). Bass counts most, then mids, treble least.
 *  2. The onsets are collected on a fixed 50 Hz grid (20 ms per step, whatever the frame rate is) into a rolling
 *     window of the last 8 seconds.
 *  3. Twice a second the window is autocorrelated: a song at 120 BPM repeats its onsets every 0.5 s, so the
 *     window matches itself best when shifted by 0.5 s. Only 60 to 180 BPM is searched (above about 170 it may read half the true tempo), with a mild preference
 *     for the middle of that range, so 70 BPM is not mistaken for 140 (or the reverse) unless the music insists.
 *  4. The estimate is only trusted after it has stayed about the same for a few readings, follows slow drifts
 *     smoothly, and jumps to a new tempo only after several readings in a row agree on it. When the music has no
 *     clear beat the tempo is dropped and [bpm] reads 0 (unknown).
 *
 * The result needs about 4 to 6 seconds of music to lock on; until then, and for music without a beat,
 * [speedFor] gives 1.0 (the normal speed).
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
        const val MIN_BPM = 60
        const val MAX_BPM = 180
        /** Tempo that counts as "normal speed". */
        const val REFERENCE_BPM = 120.0
        /** The search prefers tempos near this one (in doubt between half and double speed, the one nearer wins). */
        private const val PRIOR_CENTER_BPM = 125.0
        private const val PRIOR_WIDTH_OCT = 0.7
        /** Weight of each band's energy rise (bass, mids, treble). */
        private val BAND_WEIGHT = doubleArrayOf(1.0, 0.7, 0.3)
        /** A single band can add at most this many dB per update, so a click cannot swamp the window. */
        private const val MAX_RISE_DB = 15.0
        /** Levels below this (dB) are the 8-bit noise floor of an empty band; rises are measured from this up. */
        private const val FLOOR_DB = -45.0
        /** Rises smaller than this (dB per update) are note wobble and noise, not hits, and are ignored. */
        private const val DEAD_ZONE_DB = 2.0
        /** The window's onset strength (standard deviation) must reach this, or there is nothing to find a beat in. */
        private const val MIN_STRENGTH = 0.8
        /** Confidence needed before a tempo is first accepted (beat songs measure 0.65 and up, a beatless pad 0.48 at most). */
        const val MIN_CONFIDENCE = 0.50
        /** Once locked, readings down to this confidence still count, so a quiet or sparse passage does not drop the tempo. */
        const val HOLD_CONFIDENCE = 0.40
        /** Readings in a row that must agree before the tempo is first accepted. */
        private const val LOCK_READINGS = 3
        /** Readings in a row that must agree on a different tempo before the tracker jumps to it (3 s). */
        private const val JUMP_READINGS = 6
        /** Seconds without a trustworthy estimate after which the tempo is dropped. */
        private const val LOSE_AFTER_SEC = 6.0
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
    private var head = 0          // next write position
    private var filled = 0
    private val prevDb = DoubleArray(3) { -90.0 }
    private var pendingOnset = 0.0
    private var pendingTime = 0.0
    private var sinceEstimate = 0

    private val lin = DoubleArray(WINDOW)
    private val rho = DoubleArray(2 * (WINDOW / 2) + 2)
    private val scoreBuf = DoubleArray(MAX_BPM - MIN_BPM + 1)

    private var agreeCount = 0
    private var agreeBpm = 0.0
    private var lastGoodSec = 0.0
    private var clock = 0.0

    /** Forget everything (music stopped, or the wallpaper was hidden). */
    fun reset() {
        java.util.Arrays.fill(ring, 0.0)
        head = 0; filled = 0; sinceEstimate = 0
        java.util.Arrays.fill(prevDb, -90.0)
        pendingOnset = 0.0; pendingTime = 0.0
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
            if (prevDb[b] > -89.0) {
                val rise = max(now, FLOOR_DB) - max(prevDb[b], FLOOR_DB) - DEAD_ZONE_DB
                if (rise > 0.0) onset += BAND_WEIGHT[b] * min(rise, MAX_RISE_DB)
            }
            prevDb[b] = now
        }
        lastOnset = onset
        if (!anySound && filled == 0) return          // nothing playing and nothing collected: stay empty

        // spread the onsets of this call over the 20 ms grid (a 33 ms frame covers 1.65 steps, a 10 ms frame 0.5)
        pendingOnset += onset
        pendingTime += dt
        while (pendingTime >= HOP) {
            val share = HOP / pendingTime
            val v = pendingOnset * share
            pendingOnset -= v
            pendingTime -= HOP
            push(v)
        }
    }

    private fun push(v: Double) {
        ring[head] = v
        head = (head + 1) % WINDOW
        if (filled < WINDOW) filled++
        if (++sinceEstimate >= ESTIMATE_EVERY && filled >= MIN_FILL) {
            sinceEstimate = 0
            estimate()
        }
    }

    private fun estimate() {
        val n = filled
        // oldest first, zero mean
        var sum = 0.0
        for (i in 0 until n) {
            val x = ring[(head - n + i + WINDOW) % WINDOW]
            lin[i] = x; sum += x
        }
        // blur by one step each side so a hit that lands on either side of a 20 ms step still lines up
        var carry = lin[0]
        for (i in 1 until n - 1) { val cur = lin[i]; lin[i] = 0.25 * carry + 0.5 * cur + 0.25 * lin[i + 1]; carry = cur }
        sum = 0.0
        for (i in 0 until n) sum += lin[i]
        val mean = sum / n
        var r0 = 0.0
        for (i in 0 until n) { lin[i] -= mean; r0 += lin[i] * lin[i] }
        r0 /= n
        if (sqrt(r0) < MIN_STRENGTH) { noEstimate(); return }   // hardly any hits: pad, drone, noise

        val maxLag = min(2 * (WINDOW / 2), n - 8)
        // normalised autocorrelation at integer lags
        for (l in 0..maxLag) {
            var acc = 0.0
            for (i in l until n) acc += lin[i] * lin[i - l]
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
        if (bestBpm == 0) { noEstimate(); return }
        // sharpen: parabolic interpolation around the best 1-BPM step
        var est = bestBpm.toDouble()
        val i = bestBpm - MIN_BPM
        if (i in 1 until scoreBuf.size - 1) {
            val a = scoreBuf[i - 1]; val c = scoreBuf[i + 1]; val m = scoreBuf[i]
            val den = a - 2 * m + c
            if (den < -1e-9) est += (0.5 * (a - c) / den).coerceIn(-0.5, 0.5)
        }
        confidence = bestRho.coerceIn(0.0, 1.0)
        rawBpm = est
        val needConfidence = if (bpm > 0.0) HOLD_CONFIDENCE else MIN_CONFIDENCE
        if (confidence < needConfidence) { noEstimate(); return }
        accept(est)
    }

    private fun noEstimate() {
        confidence = 0.0; rawBpm = 0.0
        agreeCount = 0
        if (bpm > 0.0 && clock - lastGoodSec > LOSE_AFTER_SEC) bpm = 0.0
    }

    private fun octDiff(a: Double, b: Double) = abs(ln(a / b) / ln(2.0))

    private fun accept(est: Double) {
        lastGoodSec = clock
        if (bpm > 0.0 && octDiff(est, bpm) < SAME_OCT) {
            // same tempo as now: follow slow drifts smoothly
            bpm += 0.3 * (est - bpm)
            agreeCount = 0
            return
        }
        // a different tempo (or none yet): it has to repeat before it is believed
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
