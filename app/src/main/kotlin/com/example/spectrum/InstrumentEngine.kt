package com.example.spectrum

import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Phase A of the instrument effects (see the Aurora implementation spec): finds kicks, snares and hi-hats in the six
 * bands from [MilkAudio.bandSixDb], and makes four levels (bass, mids, highs, energy), a build-up and a drop.
 *
 * Analysis only: nothing here changes what Aurora draws. Every output is 0..1 (or a count), so the same numbers can be
 * shown in the sound check and written to the recording. Pure Kotlin, no Android classes.
 *
 * Call [update] once per analysed frame (the wallpaper while recording, the sound check while open). Times are counted
 * by the engine from the dt it is given, so it works at any frame rate.
 */
class InstrumentEngine {

    companion object {
        /** Hits only count while the band is louder than this (dB). */
        const val FLOOR_DB = -45.0

        /** Kick: a rise of this many dB in the lowest band (40-130 Hz)... */
        const val KICK_RISE_DB = 8.0
        /**
         * ...and that band must be within this many dB of the loudest band. Added in phase A (not in the spec's
         * thresholds): the unwindowed FFT leaks the loud parts of a mix into the lowest band (a steady mid tone or a
         * hi-hat puts about -40 dB there, with 12 dB swings from frame to frame). A real kick is the bass of the mix.
         */
        const val KICK_LOUDEST_MARGIN_DB = 10.0
        /** The lowest band must also jump this far above its 0.5 s average (rejects sustained organ/bass wobble). */
        const val KICK_ABOVE_AVG_DB = 4.0
        const val KICK_REFRACTORY_SEC = 0.12

        /**
         * Snare: a rise in the 4-8 kHz band and in the 1.2-4 kHz band at the same step...
         * ...and the 8-16 kHz band must rise too (added in phase A, not in the spec): a snare is bright, while the
         * periodic leakage of a steady tone lifts only the middle bands (it gave several false snares a second).
         */
        const val SNARE_RISE_HIGH_DB = 7.0
        const val SNARE_RISE_MID_DB = 5.0
        const val SNARE_RISE_TOP_DB = 3.0
        /** The 4-8 kHz band must also sit this far above its own average of the last half second. */
        const val SNARE_ABOVE_AVG_DB = 6.0
        private const val AVG_SEC = 0.5
        /**
         * Not in the spec: assumed, to be checked on real recordings.
         * KNOWN ISSUE (phase A, synthetic tests): the snare fires on kick onsets and on hi-hats when the mix is quiet
         * around them, because the unwindowed FFT leaks those onsets into the 4-8 kHz and 1.2-4 kHz bands. Kicks and
         * hi-hats are found reliably. A Hann window on the detector path would be the fix (see the phase A notes).
         */
        const val SNARE_REFRACTORY_SEC = 0.10

        /** Hi-hats and cymbals: a rise in the 8-16 kHz band while the 1.2-4 kHz band does not rise (so not a snare). */
        const val HATS_RISE_DB = 7.0
        const val HATS_REFRACTORY_SEC = 0.06

        const val DEFAULT_RELEASE_SEC = 0.18
        const val MIN_RELEASE_SEC = 0.08
        const val MAX_RELEASE_SEC = 0.4

        /** Build-up: energy must keep rising for [BUILD_START_SEC], and reaches full ramp [BUILD_FULL_SEC] later. */
        const val BUILD_START_SEC = 3.0
        const val BUILD_FULL_SEC = 8.0
        /** The smoothed energy (dB) must rise faster than this, in dB per second, to count as rising. */
        const val RISING_DB_PER_SEC = 1.0
        /** A slow orchestral build-up (e.g. "Mountains") counts as rising when the 2 s average sits this far above the 10 s average. */
        const val BUILD_TREND_DB = 2.5
        /** Upper-band spectral fullness trend (catches slow crescendos even under Android's normalized Visualizer). */
        const val UPPER_TREND_DB = 2.5
        const val UPPER_FLOOR_DB = -36.0
        const val UPPER_FAST_SEC = 2.5
        const val UPPER_SLOW_SEC = 15.0
        const val UPPER_WARMUP_SEC = 10.0
        const val ENERGY_SMOOTH_SEC = 0.5
        const val BUILD_FAST_SEC = 2.0
        const val BUILD_SLOW_SEC = 10.0
        const val BUILD_DECAY_SEC = 1.0

        /** Drop: an energy jump of this many dB within [DROP_WINDOW_SEC], after a build-up or after silence. */
        const val DROP_JUMP_DB = 6.0
        const val DROP_WINDOW_SEC = 1.0
        const val DROP_RELEASE_SEC = 1.5
        const val DROP_COOLDOWN_SEC = 8.0

        /** Indexes into the six bands (see [MilkAudio.bandSixDb]). */
        const val B_KICK = 0
        const val B_MID = 3
        const val B_SNARE_HIGH = 4
        const val B_HATS = 5

        private const val HISTORY = 256
        private const val MIN_SPAN_DB = 6.0

        /** Release time of the hit envelopes: a quarter of the beat when the tempo is known, otherwise 0.18 s. */
        fun releaseFor(bpm: Double): Double =
            if (bpm > 0.0) (60.0 / bpm / 4.0).coerceIn(MIN_RELEASE_SEC, MAX_RELEASE_SEC) else DEFAULT_RELEASE_SEC
    }

    /** Follows one level in dB and maps it to 0..1 between a slowly tracked floor and peak. */
    private class Level {
        var floor = -90.0
        var peak = -90.0
        var out = 0.0
        /** False until the first audible value after a reset or a silence: that value starts the floor and the peak. */
        var primed = false

        fun reset() { floor = -90.0; peak = -90.0; out = 0.0; primed = false }

        /** During silence the floor and peak are kept (not dragged to -90), the level just falls away. */
        fun hold(d: Double) {
            out += (0.0 - out) * (1.0 - exp(-d / 0.25))
            primed = false          // the next sound starts the floor and peak again
        }

        fun step(db: Double, d: Double): Double {
            if (db <= FLOOR_DB) {
                out += (0.0 - out) * (1.0 - exp(-d / 0.25))
                return out
            }
            if (!primed) { floor = db; peak = db; primed = true }
            // the floor drops quickly to quiet moments and climbs back slowly (so loud passages do not drag it up)
            val floorTau = if (db < floor) 0.5 else 8.0
            floor += (db - floor) * (1.0 - exp(-d / floorTau))
            // the peak jumps up quickly and falls back slowly
            val peakTau = if (db > peak) 0.05 else 6.0
            peak += (db - peak) * (1.0 - exp(-d / peakTau))
            val span = max(peak - floor, MIN_SPAN_DB)
            val target = ((db - floor) / span).coerceIn(0.0, 1.0)
            val tau = if (target > out) 0.05 else 0.25
            out += (target - out) * (1.0 - exp(-d / tau))
            return out
        }
    }

    // ---- outputs (0..1) ----

    /** Hit envelopes: jump to 1 on a hit, then fade. */
    var kick = 0.0; private set
    var snare = 0.0; private set
    var hats = 0.0; private set

    /** Levels: 0 = quiet for this song, 1 = its loudest. */
    val bass get() = levels[0].out
    val mids get() = levels[1].out
    val highs get() = levels[2].out
    val energy get() = levels[3].out

    /** Ramps 0..1 while the energy keeps climbing for a few seconds. */
    var buildUp = 0.0; private set

    /** One-shot 0..1 at a drop. */
    var drop = 0.0; private set

    /** Hits counted since [reset] (for the sound check text). */
    var kickHits = 0; private set
    var snareHits = 0; private set
    var hatHits = 0; private set
    var dropHits = 0; private set

    // ---- state ----

    private val levels = Array(4) { Level() }
    private val prevSix = DoubleArray(6) { -90.0 }
    private val rise = DoubleArray(6)
    private val avgSix = DoubleArray(6) { -90.0 }
    /** False after a reset until the first frame: that frame sets the previous and average values, so there is no start-up rise. */
    private var primed = false
    private var clock = 0.0
    private var lastKick = -1e9
    private var lastSnare = -1e9
    private var lastHat = -1e9
    private var lastDrop = -1e9
    private var lastBuild = -1e9
    private var lastSilence = -1e9
    private var silenceRunSec = 0.0
    private var lastLongSilence = -1e9
    private var riseSec = 0.0
    private var energySmoothDb = -90.0
    private var prevEnergySmoothDb = -90.0
    private var buildFastDb = -90.0
    private var buildSlowDb = -90.0
    private var upperFastDb = -90.0
    private var upperSlowDb = -90.0
    private var activeSec = 0.0
    private var buildPrimed = false
    private val histTime = DoubleArray(HISTORY)
    private val histDb = DoubleArray(HISTORY)
    private var histHead = 0
    private var histCount = 0

    fun reset() {
        for (l in levels) l.reset()
        prevSix.fill(-90.0)
        rise.fill(0.0)
        avgSix.fill(-90.0)
        primed = false
        clock = 0.0
        lastKick = -1e9; lastSnare = -1e9; lastHat = -1e9; lastDrop = -1e9
        lastBuild = -1e9; lastSilence = -1e9; silenceRunSec = 0.0; lastLongSilence = -1e9
        riseSec = 0.0; energySmoothDb = -90.0; prevEnergySmoothDb = -90.0
        buildFastDb = -90.0; buildSlowDb = -90.0
        upperFastDb = -90.0; upperSlowDb = -90.0; activeSec = 0.0; buildPrimed = false
        histHead = 0; histCount = 0
        kick = 0.0; snare = 0.0; hats = 0.0; buildUp = 0.0; drop = 0.0
        kickHits = 0; snareHits = 0; hatHits = 0; dropHits = 0
    }

    /**
     * [six]: the six bands in dB ([MilkAudio.bandSixDb]). [bandDb]: the three bands in dB ([MilkAudio.bandDb]), used
     * for the bass, mids and highs levels. [silent]: true while there is no sound. [dt]: seconds since the last call.
     * [bpm]: the tempo in use, 0 when unknown.
     */
    fun update(six: DoubleArray, bandDb: DoubleArray, silent: Boolean, dt: Double, bpm: Double) {
        val d = if (dt.isFinite()) dt.coerceIn(0.001, 0.2) else 0.02
        clock += d
        val tau = releaseFor(bpm)
        if (!primed) {
            System.arraycopy(six, 0, prevSix, 0, 6)
            System.arraycopy(six, 0, avgSix, 0, 6)
            primed = true
        }

        for (b in 0 until 6) rise[b] = six[b] - prevSix[b]
        val audible = !silent && six[B_KICK] > FLOOR_DB

        // ---- hits ----
        var loudest = six[0]
        for (b in 1 until 6) if (six[b] > loudest) loudest = six[b]
        val kickHit = audible && rise[B_KICK] >= KICK_RISE_DB && six[B_KICK] >= loudest - KICK_LOUDEST_MARGIN_DB &&
            six[B_KICK] - avgSix[B_KICK] >= KICK_ABOVE_AVG_DB &&
            clock - lastKick >= KICK_REFRACTORY_SEC
        if (kickHit) { lastKick = clock; kickHits++ }
        kick = if (kickHit) 1.0 else kick * exp(-d / tau)

        val snareHit = !silent && six[B_SNARE_HIGH] > FLOOR_DB && six[B_MID] > FLOOR_DB &&
            six[B_SNARE_HIGH] >= loudest - 18.0 && six[B_HATS] <= six[B_SNARE_HIGH] + 6.0 &&
            rise[B_SNARE_HIGH] >= SNARE_RISE_HIGH_DB && rise[B_MID] >= SNARE_RISE_MID_DB &&
            rise[B_HATS] >= SNARE_RISE_TOP_DB && six[B_SNARE_HIGH] - avgSix[B_SNARE_HIGH] >= SNARE_ABOVE_AVG_DB &&
            clock - lastSnare >= SNARE_REFRACTORY_SEC
        if (snareHit) { lastSnare = clock; snareHits++ }
        snare = if (snareHit) 1.0 else snare * exp(-d / tau)

        val hatHit = !silent && six[B_HATS] > FLOOR_DB && !snareHit &&
            rise[B_HATS] >= HATS_RISE_DB && (rise[B_MID] < SNARE_RISE_MID_DB || six[B_HATS] > six[B_SNARE_HIGH] + 6.0) &&
            clock - lastHat >= HATS_REFRACTORY_SEC
        if (hatHit) { lastHat = clock; hatHits++ }
        hats = if (hatHit) 1.0 else hats * exp(-d / tau)

        System.arraycopy(six, 0, prevSix, 0, 6)
        val avgRate = exp(-d / AVG_SEC)
        for (b in 0 until 6) avgSix[b] = avgSix[b] * avgRate + six[b] * (1.0 - avgRate)

        // ---- levels ----
        var energySum = 0.0
        var meanSixDb = 0.0
        for (b in 0 until 6) {
            energySum += 10.0.pow(six[b] / 10.0)
            meanSixDb += max(six[b], FLOOR_DB)
        }
        meanSixDb /= 6.0
        // silence is exactly -90 (six silent bands would otherwise sum to about -82 and read as sound)
        val energyDb = if (silent || energySum <= 0.0) -90.0 else max(10.0 * log10(energySum), -90.0)
        // Blend peak-driven energyDb (keeps single-instrument dynamics crisp) with 6-band mean fullness
        // (tracks orchestral growth even when Android's Visualizer normalizes peak volume).
        val fullnessDb = if (silent) -90.0 else 0.5 * energyDb + 0.5 * meanSixDb
        if (silent) {
            for (l in levels) l.hold(d)
        } else {
            levels[0].step(bandDb[0], d)
            levels[1].step(bandDb[1], d)
            levels[2].step(bandDb[2], d)
            levels[3].step(fullnessDb, d)
        }

        // ---- build-up: the smoothed loudness keeps climbing (fast slope OR slow 2 s vs 10 s orchestral trend) ----
        // (measured in dB, not on the 0..1 level: that one is normalised to its own peak, so it stays near 1 in a ramp)
        energySmoothDb += (energyDb - energySmoothDb) * (1.0 - exp(-d / ENERGY_SMOOTH_SEC))
        val slope = (energySmoothDb - prevEnergySmoothDb) / d
        prevEnergySmoothDb = energySmoothDb
        if (silent || energyDb <= FLOOR_DB) {
            if (silenceRunSec >= 1.0) { buildPrimed = false; activeSec = 0.0 }
            riseSec = max(0.0, riseSec - 2.0 * d)
        } else {
            activeSec += d
            val upperDb = 0.5 * (six[B_MID] + six[B_SNARE_HIGH])
            if (!buildPrimed) {
                buildFastDb = energyDb
                buildSlowDb = energyDb
                upperFastDb = upperDb
                upperSlowDb = upperDb
                buildPrimed = true
            } else {
                buildFastDb += (energyDb - buildFastDb) * (1.0 - exp(-d / BUILD_FAST_SEC))
                buildSlowDb += (energyDb - buildSlowDb) * (1.0 - exp(-d / BUILD_SLOW_SEC))
                upperFastDb += (upperDb - upperFastDb) * (1.0 - exp(-d / UPPER_FAST_SEC))
                upperSlowDb += (upperDb - upperSlowDb) * (1.0 - exp(-d / UPPER_SLOW_SEC))
            }
            val trendRising = buildFastDb - buildSlowDb >= BUILD_TREND_DB
            // Detects orchestral builds even when Visualizer normalizes peak volume (real "Mountains" climbs +22 dB here).
            val upperRising = activeSec >= UPPER_WARMUP_SEC && upperDb > UPPER_FLOOR_DB &&
                upperFastDb - upperSlowDb >= UPPER_TREND_DB
            // a climb out of silence is not a build-up: only rises above the floor count
            if (slope > RISING_DB_PER_SEC || trendRising || upperRising) riseSec += d
            else riseSec = max(0.0, riseSec - 1.5 * d)
        }
        val buildTarget = ((riseSec - BUILD_START_SEC) / (BUILD_FULL_SEC - BUILD_START_SEC)).coerceIn(0.0, 1.0)
        buildUp = if (buildTarget > buildUp) buildTarget else buildUp * exp(-d / BUILD_DECAY_SEC)
        if (buildUp > 0.2) lastBuild = clock
        if (silent) {
            lastSilence = clock
            silenceRunSec += d
            if (silenceRunSec >= 1.0) lastLongSilence = clock
        } else {
            silenceRunSec = 0.0
        }

        // ---- drop: a sudden energy jump right after a build-up or after a real silence (>= 1.0 s) ----
        histTime[histHead] = clock
        histDb[histHead] = energyDb
        histHead = (histHead + 1) % HISTORY
        if (histCount < HISTORY) histCount++
        var minDb = energyDb
        for (i in 0 until histCount) {
            val idx = (histHead - 1 - i + HISTORY) % HISTORY
            if (clock - histTime[idx] > DROP_WINDOW_SEC) break
            if (histDb[idx] < minDb) minDb = histDb[idx]
        }
        val jump = energyDb - minDb
        val afterBuild = clock - lastBuild <= DROP_WINDOW_SEC
        val afterSilence = clock - lastLongSilence <= DROP_WINDOW_SEC
        val dropHit = !silent && jump >= DROP_JUMP_DB && (afterBuild || afterSilence) &&
            clock - lastDrop >= DROP_COOLDOWN_SEC
        if (dropHit) { lastDrop = clock; dropHits++; drop = 1.0 }
        else drop *= exp(-d / DROP_RELEASE_SEC)
    }

    /**
     * Writes the values into a recording row ([ReactionRecorder] V_ indexes). [six] is [MilkAudio.bandSixDb].
     */
    fun fillRecord(v: FloatArray, six: DoubleArray) {
        for (b in 0 until 6) v[ReactionRecorder.V_BAND6 + b] = six[b].toFloat()
        v[ReactionRecorder.V_ENV_KICK] = kick.toFloat()
        v[ReactionRecorder.V_ENV_SNARE] = snare.toFloat()
        v[ReactionRecorder.V_ENV_HATS] = hats.toFloat()
        v[ReactionRecorder.V_LVL_BASS] = bass.toFloat()
        v[ReactionRecorder.V_LVL_MIDS] = mids.toFloat()
        v[ReactionRecorder.V_LVL_HIGHS] = highs.toFloat()
        v[ReactionRecorder.V_LVL_ENERGY] = energy.toFloat()
        v[ReactionRecorder.V_BUILD_UP] = buildUp.toFloat()
        v[ReactionRecorder.V_DROP] = drop.toFloat()
    }
}
