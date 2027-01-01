package com.example.spectrum.aurora.audio

import com.example.spectrum.aurora.model.AuroraDirectorBus
import com.example.spectrum.aurora.model.AuroraInstrumentId
import com.example.spectrum.aurora.model.ScenarioTag
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Dominance-gated musical instrument & scenario detector for Aurora.
 *
 * Eliminates cross-band false triggers via spectral balance vetoes:
 *  - Kick (40–130 Hz): must dominate upper bands and vocal low-mid rises.
 *  - Snare (1.2–4 kHz + 4–8 kHz + 8–16 kHz): requires broadband crack across all three upper bands,
 *    vetoing pure sub-bass kick thumps and narrowband 8–16 kHz hi-hat ticks.
 *  - Hi-Hat (8–16 kHz): requires air-band transient exceeding mid-body rise and free of low-kick dominance.
 *
 * Also classifies the live musical [ScenarioTag] and maintains [wakeEnvelope] (`0..1` over `0.65s`)
 * to prevent post-silence flashes and zoom explosions.
 */
class AuroraInstrumentDetector {

    companion object {
        const val FLOOR_DB = -45.0

        // Baseline thresholds at 100% sensitivity
        const val KICK_RISE_DB = 7.5
        const val KICK_ABOVE_AVG_DB = 4.0
        const val KICK_DOMINANCE_MARGIN_DB = 8.5
        const val KICK_REFRACTORY_SEC = 0.125

        const val SNARE_SNAP_RISE_DB = 6.5
        const val SNARE_BODY_RISE_DB = 4.6
        const val SNARE_AIR_RISE_DB = 2.6
        const val SNARE_ABOVE_AVG_DB = 5.2
        const val SNARE_REFRACTORY_SEC = 0.11

        const val HAT_AIR_RISE_DB = 6.4
        const val HAT_ABOVE_AVG_DB = 4.2
        const val HAT_REFRACTORY_SEC = 0.065

        const val DEFAULT_RELEASE_SEC = 0.18
        const val MIN_RELEASE_SEC = 0.08
        const val MAX_RELEASE_SEC = 0.38
        const val WAKE_RAMP_SEC = 0.65

        // Build-up & Drop
        const val BUILD_START_SEC = 3.0
        const val BUILD_FULL_SEC = 8.0
        const val RISING_DB_PER_SEC = 1.0
        const val BUILD_TREND_DB = 2.4
        const val UPPER_TREND_DB = 2.4
        const val UPPER_FLOOR_DB = -36.0
        const val DROP_JUMP_DB = 6.0
        const val DROP_WINDOW_SEC = 1.0
        const val DROP_RELEASE_SEC = 1.5
        const val DROP_COOLDOWN_SEC = 8.0

        private const val AVG_SEC = 0.5
        private const val HISTORY = 256
        private const val MIN_SPAN_DB = 6.0

        fun releaseForBpm(bpm: Double): Double =
            if (bpm > 0.0) (60.0 / bpm / 4.0).coerceIn(MIN_RELEASE_SEC, MAX_RELEASE_SEC) else DEFAULT_RELEASE_SEC

        /** Maps 50..150% sensitivity to threshold multiplier (`150% -> 0.72x` easier, `50% -> 1.60x` stricter). */
        fun thresholdScale(sensitivityPct: Int): Double =
            (100.0 / sensitivityPct.coerceIn(50, 150).toDouble()).pow(0.85).coerceIn(0.68, 1.75)
    }

    /** Normalized `0..1` current value for every [AuroraInstrumentId]. */
    val values = DoubleArray(AuroraInstrumentId.entries.size)

    val kick: Double get() = values[AuroraInstrumentId.KICK.ordinal]
    val snare: Double get() = values[AuroraInstrumentId.SNARE.ordinal]
    val hiHat: Double get() = values[AuroraInstrumentId.HI_HAT.ordinal]
    val drop: Double get() = values[AuroraInstrumentId.DROP.ordinal]
    val bass: Double get() = values[AuroraInstrumentId.BASS.ordinal]
    val mids: Double get() = values[AuroraInstrumentId.MIDS.ordinal]
    val highs: Double get() = values[AuroraInstrumentId.HIGHS.ordinal]
    val energy: Double get() = values[AuroraInstrumentId.ENERGY.ordinal]
    val buildUp: Double get() = values[AuroraInstrumentId.BUILD_UP.ordinal]

    var kickHits = 0; private set
    var snareHits = 0; private set
    var hatHits = 0; private set
    var dropHits = 0; private set

    var lastKickReason: String = "ready"; private set
    var lastSnareReason: String = "ready"; private set
    var lastHatReason: String = "ready"; private set

    var scenario: ScenarioTag = ScenarioTag.SILENCE_IDLE; private set
    var scenarioDurationSec: Double = 0.0; private set
    var wakeEnvelope: Double = 1.0; private set

    private val bandAvg = DoubleArray(6) { -90.0 }
    private var avgPrimed = false
    private var clock = 0.0
    private var lastKickSec = -10.0
    private var lastSnareSec = -10.0
    private var lastHatSec = -10.0
    private var lastDropSec = -20.0
    private var lastBuildSec = -20.0
    private var lastLongSilenceSec = -20.0
    private var silenceRunSec = 1.5
    private var soundRunSec = 0.0

    // Song-relative adaptive level trackers (Bass, Mids, Highs, Energy)
    private class AdaptiveLevel {
        var lowDb = -40.0
        var highDb = -18.0
        var value = 0.0
        var primed = false

        fun reset() {
            lowDb = -40.0; highDb = -18.0; value = 0.0; primed = false
        }

        fun hold(dt: Double) {
            value *= exp(-dt / 0.35)
        }

        fun step(db: Double, dt: Double): Double {
            val clamped = max(db, FLOOR_DB)
            if (!primed) {
                lowDb = clamped - 4.0
                highDb = clamped + 4.0
                primed = true
            } else {
                if (clamped < lowDb) lowDb += (clamped - lowDb) * (1.0 - exp(-dt / 1.2))
                else lowDb += (clamped - lowDb) * (1.0 - exp(-dt / 22.0))

                if (clamped > highDb) highDb += (clamped - highDb) * (1.0 - exp(-dt / 0.25))
                else highDb += (clamped - highDb) * (1.0 - exp(-dt / 18.0))
            }
            val span = max(highDb - lowDb, MIN_SPAN_DB)
            val target = ((clamped - lowDb) / span).coerceIn(0.0, 1.0)
            val tc = if (target > value) 0.05 else 0.18
            value += (target - value) * (1.0 - exp(-dt / tc))
            return value
        }
    }

    private val levelTrackers = Array(4) { AdaptiveLevel() }

    // Build-up & drop state
    private var energySmoothDb = -60.0
    private var prevEnergySmoothDb = -60.0
    private var buildPrimed = false
    private var activeSec = 0.0
    private var riseSec = 0.0
    private var buildFastDb = -60.0
    private var buildSlowDb = -60.0
    private var upperFastDb = -60.0
    private var upperSlowDb = -60.0

    private val histTime = DoubleArray(HISTORY)
    private val histDb = DoubleArray(HISTORY) { -90.0 }
    private var histHead = 0
    private var histCount = 0

    fun reset() {
        values.fill(0.0)
        kickHits = 0; snareHits = 0; hatHits = 0; dropHits = 0
        lastKickReason = "ready"; lastSnareReason = "ready"; lastHatReason = "ready"
        scenario = ScenarioTag.SILENCE_IDLE
        scenarioDurationSec = 0.0
        wakeEnvelope = 0.0
        bandAvg.fill(-90.0)
        avgPrimed = false
        clock = 0.0
        lastKickSec = -10.0; lastSnareSec = -10.0; lastHatSec = -10.0
        lastDropSec = -20.0; lastBuildSec = -20.0; lastLongSilenceSec = -20.0
        silenceRunSec = 1.5
        soundRunSec = 0.0
        for (l in levelTrackers) l.reset()
        energySmoothDb = -60.0; prevEnergySmoothDb = -60.0
        buildPrimed = false; activeSec = 0.0; riseSec = 0.0
        histHead = 0; histCount = 0
    }

    fun update(
        band6Db: DoubleArray,
        band6RiseDb: DoubleArray,
        band3Db: DoubleArray,
        silent: Boolean,
        dt: Double,
        bpm: Double,
        kickSensPct: Int = 100,
        snareSensPct: Int = 100,
        hatSensPct: Int = 100,
        consumeBusTriggers: Boolean = true
    ) {
        val d = dt.coerceIn(0.002, 0.1)
        clock += d
        val release = releaseForBpm(bpm)

        // Track silence vs wake ramp
        if (silent) {
            silenceRunSec += d
            soundRunSec = 0.0
            if (silenceRunSec >= 0.25) {
                wakeEnvelope = max(0.0, wakeEnvelope - d / 0.25)
            }
            if (silenceRunSec >= 1.0) {
                lastLongSilenceSec = clock
                avgPrimed = false
            }
        } else {
            if (silenceRunSec >= 0.25) {
                soundRunSec = 0.0
                wakeEnvelope = 0.08
            }
            silenceRunSec = 0.0
            soundRunSec += d
            wakeEnvelope = (wakeEnvelope + d / WAKE_RAMP_SEC).coerceAtMost(1.0)
        }

        // Sub-band local 0.5s baselines (measured PRIOR to blending current frame so transient jumps stand out)
        val subDb = band6Db[0]
        val lowDb = band6Db[1]
        val bodyDb = band6Db[2]
        val presDb = band6Db[3]
        val snapDb = band6Db[4]
        val airDb = band6Db[5]

        val subRise = band6RiseDb[0]
        val bodyRise = band6RiseDb[2]
        val presRise = band6RiseDb[3]
        val snapRise = band6RiseDb[4]
        val airRise = band6RiseDb[5]

        if (!silent && !avgPrimed) {
            for (b in 0 until 6) bandAvg[b] = max(band6Db[b], FLOOR_DB)
            avgPrimed = true
        }

        val subAboveAvg = max(subDb, FLOOR_DB) - bandAvg[0]
        val snapAboveAvg = max(snapDb, FLOOR_DB) - bandAvg[4]
        val airAboveAvg = max(airDb, FLOOR_DB) - bandAvg[5]

        if (!silent) {
            val alpha = 1.0 - exp(-d / AVG_SEC)
            for (b in 0 until 6) {
                bandAvg[b] += (max(band6Db[b], FLOOR_DB) - bandAvg[b]) * alpha
            }
        }

        val loudestBandDb = maxOf(subDb, lowDb, bodyDb, presDb, snapDb, airDb)

        // ---- 1. KICK DETECTOR (40-130 Hz with mid/air dominance vetoes) ----
        val kScale = thresholdScale(kickSensPct)
        var kickFired = false
        if (!silent && subDb > FLOOR_DB + 2.0 && subRise >= KICK_RISE_DB * kScale) {
            val aboveAvgOk = subAboveAvg >= KICK_ABOVE_AVG_DB * kScale
            val dominantOverMix = subDb >= loudestBandDb - KICK_DOMINANCE_MARGIN_DB
            val notVocalSwell = subRise >= bodyRise - 1.5
            val notPureHat = subRise >= airRise - 2.0
            val refractoryOk = clock - lastKickSec >= KICK_REFRACTORY_SEC

            if (aboveAvgOk && dominantOverMix && notVocalSwell && notPureHat && refractoryOk) {
                kickFired = true
                lastKickSec = clock
                kickHits++
                lastKickReason = "hit #$kickHits (+${subRise.toInt()}dB)"
            } else if (!dominantOverMix || !notVocalSwell) {
                lastKickReason = "vetoed (mid/upper louder)"
            } else if (!notPureHat) {
                lastKickReason = "vetoed (air transient)"
            } else if (!aboveAvgOk) {
                lastKickReason = "vetoed (sustained bass)"
            }
        }
        if (consumeBusTriggers && AuroraDirectorBus.consumeManualTrigger(AuroraInstrumentId.KICK)) {
            kickFired = true; kickHits++; lastKickReason = "manual trigger"
        }
        values[AuroraInstrumentId.KICK.ordinal] =
            if (kickFired) 1.0 else values[AuroraInstrumentId.KICK.ordinal] * exp(-d / release)

        // ---- 2. SNARE DETECTOR (1.2-4k + 4-8k + 8-16k broadband crack, vetoing kicks & pure hats) ----
        val sScale = thresholdScale(snareSensPct)
        var snareFired = false
        if (!silent && snapDb > FLOOR_DB + 1.0 && presDb > FLOOR_DB && snapRise >= SNARE_SNAP_RISE_DB * sScale) {
            val bodyCrackOk = presRise >= SNARE_BODY_RISE_DB * sScale
            val wireAirOk = airRise >= SNARE_AIR_RISE_DB * sScale
            val aboveAvgOk = snapAboveAvg >= SNARE_ABOVE_AVG_DB * sScale
            // Veto pure kick leakage unless snap band itself is strongly present (> -20 dB)
            val pureKickLeak = (subDb - snapDb > 13.0 && subRise > snapRise + 2.5 && snapDb < -20.0)
            // Veto narrowband hi-hat tick where 8-16kHz jumps far more than 1.2-4kHz snare body
            val narrowbandHat = (airRise - presRise > 6.0 && airDb > presDb + 2.0)
            val refractoryOk = clock - lastSnareSec >= SNARE_REFRACTORY_SEC

            if (bodyCrackOk && wireAirOk && aboveAvgOk && !pureKickLeak && !narrowbandHat && refractoryOk) {
                snareFired = true
                lastSnareSec = clock
                snareHits++
                lastSnareReason = "hit #$snareHits (+${snapRise.toInt()}dB)"
            } else if (pureKickLeak) {
                lastSnareReason = "vetoed (kick sub dominant)"
            } else if (narrowbandHat || !bodyCrackOk) {
                lastSnareReason = "vetoed (narrowband hat)"
            } else if (!wireAirOk) {
                lastSnareReason = "vetoed (no top wire)"
            }
        }
        if (consumeBusTriggers && AuroraDirectorBus.consumeManualTrigger(AuroraInstrumentId.SNARE)) {
            snareFired = true; snareHits++; lastSnareReason = "manual trigger"
        }
        values[AuroraInstrumentId.SNARE.ordinal] =
            if (snareFired) 1.0 else values[AuroraInstrumentId.SNARE.ordinal] * exp(-d / release)

        // ---- 3. HI-HAT DETECTOR (8-16 kHz crisp air dominance) ----
        val hScale = thresholdScale(hatSensPct)
        var hatFired = false
        if (!silent && airDb > FLOOR_DB && airRise >= HAT_AIR_RISE_DB * hScale) {
            val aboveAvgOk = airAboveAvg >= HAT_ABOVE_AVG_DB * hScale
            // Not a snare (snare body shouldn't jump stronger than air) and not pure kick leakage
            val airDominantOverBody = airRise >= presRise - 0.5 && !snareFired
            val notKickLeak = !(subRise > airRise + 3.5 && subDb > airDb + 14.0)
            val refractoryOk = clock - lastHatSec >= HAT_REFRACTORY_SEC

            if (aboveAvgOk && airDominantOverBody && notKickLeak && refractoryOk) {
                hatFired = true
                lastHatSec = clock
                hatHits++
                lastHatReason = "hit #$hatHits (+${airRise.toInt()}dB)"
            } else if (!notKickLeak) {
                lastHatReason = "vetoed (kick leakage)"
            } else if (!airDominantOverBody) {
                lastHatReason = "vetoed (snare/mid body)"
            }
        }
        if (consumeBusTriggers && AuroraDirectorBus.consumeManualTrigger(AuroraInstrumentId.HI_HAT)) {
            hatFired = true; hatHits++; lastHatReason = "manual trigger"
        }
        values[AuroraInstrumentId.HI_HAT.ordinal] =
            if (hatFired) 1.0 else values[AuroraInstrumentId.HI_HAT.ordinal] * exp(-d / (release * 0.85))

        // ---- 4. SONG-RELATIVE CONTINUOUS CURVES (Bass, Mids, Highs, Energy) ----
        var powerSum = 0.0
        var meanSixDb = 0.0
        for (b in 0 until 6) {
            if (band6Db[b] > -89.0) powerSum += 10.0.pow(band6Db[b] / 10.0)
            meanSixDb += max(band6Db[b], FLOOR_DB)
        }
        meanSixDb /= 6.0
        val energyDb = if (silent || powerSum <= 0.0) -90.0 else max(10.0 * log10(powerSum), -90.0)
        val fullnessDb = if (silent) -90.0 else 0.5 * energyDb + 0.5 * meanSixDb

        if (silent) {
            for (l in levelTrackers) l.hold(d)
        } else {
            levelTrackers[0].step(band3Db[0], d)
            levelTrackers[1].step(band3Db[1], d)
            levelTrackers[2].step(band3Db[2], d)
            levelTrackers[3].step(fullnessDb, d)
        }
        values[AuroraInstrumentId.BASS.ordinal] = levelTrackers[0].value
        values[AuroraInstrumentId.MIDS.ordinal] = levelTrackers[1].value
        values[AuroraInstrumentId.HIGHS.ordinal] = levelTrackers[2].value
        values[AuroraInstrumentId.ENERGY.ordinal] = levelTrackers[3].value

        // ---- 5. BUILD-UP (fast slope + slow 2s/10s energy + 2.5s/15s upper spectral fullness) ----
        energySmoothDb += (energyDb - energySmoothDb) * (1.0 - exp(-d / 0.5))
        val slope = (energySmoothDb - prevEnergySmoothDb) / d
        prevEnergySmoothDb = energySmoothDb

        if (silent || energyDb <= FLOOR_DB) {
            if (silenceRunSec >= 1.0) {
                buildPrimed = false
                activeSec = 0.0
            }
            riseSec = max(0.0, riseSec - 2.0 * d)
        } else {
            activeSec += d
            val upperDb = 0.5 * (presDb + snapDb)
            if (!buildPrimed) {
                buildFastDb = energyDb
                buildSlowDb = energyDb
                upperFastDb = upperDb
                upperSlowDb = upperDb
                buildPrimed = true
            } else {
                buildFastDb += (energyDb - buildFastDb) * (1.0 - exp(-d / 2.0))
                buildSlowDb += (energyDb - buildSlowDb) * (1.0 - exp(-d / 10.0))
                upperFastDb += (upperDb - upperFastDb) * (1.0 - exp(-d / 2.5))
                upperSlowDb += (upperDb - upperSlowDb) * (1.0 - exp(-d / 15.0))
            }
            val trendRising = buildFastDb - buildSlowDb >= BUILD_TREND_DB
            val upperRising = activeSec >= 10.0 && upperDb > UPPER_FLOOR_DB && (upperFastDb - upperSlowDb >= UPPER_TREND_DB)
            if (slope > RISING_DB_PER_SEC || trendRising || upperRising) {
                riseSec += d
            } else {
                riseSec = max(0.0, riseSec - 1.5 * d)
            }
        }
        val buildTarget = ((riseSec - BUILD_START_SEC) / (BUILD_FULL_SEC - BUILD_START_SEC)).coerceIn(0.0, 1.0)
        val curBuild = values[AuroraInstrumentId.BUILD_UP.ordinal]
        val nextBuild = if (buildTarget > curBuild) buildTarget else curBuild * exp(-d / 1.0)
        values[AuroraInstrumentId.BUILD_UP.ordinal] = nextBuild
        if (nextBuild > 0.20) lastBuildSec = clock

        // ---- 6. DROP DETECTOR ----
        histTime[histHead] = clock
        histDb[histHead] = energyDb
        histHead = (histHead + 1) % HISTORY
        if (histCount < HISTORY) histCount++
        var minRecentDb = energyDb
        for (i in 0 until histCount) {
            val idx = (histHead - 1 - i + HISTORY) % HISTORY
            if (clock - histTime[idx] > DROP_WINDOW_SEC) break
            if (histDb[idx] < minRecentDb) minRecentDb = histDb[idx]
        }
        val jumpDb = energyDb - minRecentDb
        val afterBuild = clock - lastBuildSec <= DROP_WINDOW_SEC
        val afterLongSilence = clock - lastLongSilenceSec <= DROP_WINDOW_SEC
        var dropFired = !silent &&
            jumpDb >= DROP_JUMP_DB &&
            (afterBuild || afterLongSilence) &&
            (clock - lastDropSec >= DROP_COOLDOWN_SEC)

        if (consumeBusTriggers && AuroraDirectorBus.consumeManualTrigger(AuroraInstrumentId.DROP)) {
            dropFired = true
        }
        if (dropFired) {
            lastDropSec = clock
            dropHits++
            values[AuroraInstrumentId.DROP.ordinal] = 1.0
        } else {
            values[AuroraInstrumentId.DROP.ordinal] *= exp(-d / DROP_RELEASE_SEC)
        }

        // ---- 7. SCENARIO CLASSIFIER ----
        val nextScenario = when {
            silent && silenceRunSec >= 0.35 -> ScenarioTag.SILENCE_IDLE
            !silent && wakeEnvelope < 0.96 && soundRunSec < WAKE_RAMP_SEC -> ScenarioTag.WAKE_FROM_SILENCE
            values[AuroraInstrumentId.DROP.ordinal] >= 0.35 -> ScenarioTag.CLIMAX_DROP
            nextBuild >= 0.25 -> ScenarioTag.BUILD_UP_RAMP
            energy >= 0.78 && bass >= 0.68 -> ScenarioTag.LOUD_SUSTAIN
            energy < 0.24 -> ScenarioTag.QUIET_PASSAGE
            else -> ScenarioTag.STEADY_GROOVE
        }
        if (nextScenario == scenario) {
            scenarioDurationSec += d
        } else {
            scenario = nextScenario
            scenarioDurationSec = d
        }
    }
}
