package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

private const val SR = 44100
private const val FPS = 60.0

/**
 * Runs a synthetic song through the same analysis the wallpaper uses: one 1024-sample 8-bit waveform window per frame at
 * 60 fps, through MilkAudio (six bands on), then the engine if one is given. [sample] gives the song at time t (-1..1).
 */
private fun runSong(
    seconds: Double,
    engine: InstrumentEngine?,
    bpm: Double,
    sample: (Double) -> Double,
    onFrame: (t: Double) -> Unit = {}
): MilkAudio {
    val audio = MilkAudio().apply { wantSixBands = true }
    val wave = ByteArray(MilkAudio.FFT_SIZE)
    val x = DoubleArray((seconds * SR).toInt() + MilkAudio.FFT_SIZE) { sample(it.toDouble() / SR) }
    val frames = (seconds * FPS).toInt()
    for (f in 0 until frames) {
        val start = (f * SR / FPS).toInt()
        for (i in 0 until MilkAudio.FFT_SIZE) {
            wave[i] = (128 + 127 * x[start + i]).toInt().coerceIn(0, 255).toByte()
        }
        audio.update(wave, SR, FPS)
        engine?.update(audio.bandSixDb, audio.bandDb, !audio.isSounding, 1.0 / FPS, bpm)
        onFrame(f / FPS)
    }
    return audio
}

/** Counts how many [events] (times, seconds) fall within [before, after] of each target time. */
private fun matched(targets: List<Double>, events: List<Double>, before: Double, after: Double): Int =
    targets.count { t -> events.any { e -> e >= t - before && e <= t + after } }

class InstrumentEngineTest {

    // ---- detection on synthetic songs (through the real FFT path) ----

    /** Kick every 0.5 s (120 BPM): a 50 Hz burst with a 50 ms decay, plus a quiet chord under it. */
    private fun kickMix(t: Double): Double {
        val phase = t % 0.5
        val kick = if (phase < 0.3) 0.9 * exp(-phase / 0.05) * sin(2 * PI * 50 * phase) else 0.0
        return kick + 0.04 * sin(2 * PI * 220 * t) + 0.04 * sin(2 * PI * 330 * t)
    }

    @Test fun kickIsFoundInSimpleMix() {
        val engine = InstrumentEngine()
        val hits = ArrayList<Double>()
        var seen = 0
        runSong(20.0, engine, 120.0, ::kickMix) { t ->
            while (seen < engine.kickHits) { hits.add(t); seen++ }
        }
        val beats = (1 until 39).map { it * 0.5 }        // beats 0.5 s .. 19.0 s (the first one is the start)
        val found = matched(beats, hits, before = 0.03, after = 0.2)
        val falseHits = hits.count { h -> beats.none { b -> h >= b - 0.03 && h <= b + 0.2 } }
        assertTrue("kick found $found of ${beats.size}", found >= 0.9 * beats.size)
        assertTrue("false kick hits: $falseHits", falseHits <= 3)
    }

    /** Hi-hat: a 10 kHz burst every 0.25 s, 20 ms long with a smooth (sin squared) edge. */
    private fun hatMix(t: Double): Double {
        val phase = t % 0.25
        return if (phase < 0.02) 0.4 * sin(PI * phase / 0.02).let { it * it } * sin(2 * PI * 10000 * t) else 0.0
    }

    @Test fun hatsAreFoundFromTheTopBand() {
        val engine = InstrumentEngine()
        val hits = ArrayList<Double>()
        var seen = 0
        runSong(20.0, engine, 0.0, ::hatMix) { t ->
            while (seen < engine.hatHits) { hits.add(t); seen++ }
        }
        val bursts = (1 until 79).map { it * 0.25 }
        val found = matched(bursts, hits, before = 0.03, after = 0.2)
        assertTrue("hats found $found of ${bursts.size}", found >= 0.85 * bursts.size)
        assertEquals(0, engine.kickHits)
    }

    /** Snare: a 60 ms noise burst on the off-beat of every 0.5 s. */
    @Test fun snareIsFoundFromANoiseBurst() {
        val rnd = Random(7)
        val noise = DoubleArray((20.0 * SR).toInt() + SR) { rnd.nextDouble(-1.0, 1.0) }
        val engine = InstrumentEngine()
        val hits = ArrayList<Double>()
        var seen = 0
        runSong(20.0, engine, 120.0, { t ->
            val phase = (t - 0.25) % 0.5
            if (phase in 0.0..0.06) 0.35 * noise[(t * SR).toInt()] * sin(PI * phase / 0.06) else 0.0
        }) { t ->
            while (seen < engine.snareHits) { hits.add(t); seen++ }
        }
        val bursts = (1 until 39).map { 0.25 + it * 0.5 }
        val found = matched(bursts, hits, before = 0.03, after = 0.2)
        assertTrue("snares found $found of ${bursts.size}", found >= 0.8 * bursts.size)
    }

    @Test fun steadyToneGivesNoHitsAfterTheStart() {
        val engine = InstrumentEngine()
        var kicksAt1s = -1
        var snaresAt1s = -1
        var hatsAt1s = -1
        runSong(10.0, engine, 0.0, { t -> 0.3 * sin(2 * PI * 440 * t) }) { t ->
            if (t >= 1.0 && kicksAt1s < 0) { kicksAt1s = engine.kickHits; snaresAt1s = engine.snareHits; hatsAt1s = engine.hatHits }
        }
        assertEquals(kicksAt1s, engine.kickHits)
        assertEquals(snaresAt1s, engine.snareHits)
        assertEquals(hatsAt1s, engine.hatHits)
    }

    @Test fun silenceGivesNoHitsAndNoLevels() {
        val engine = InstrumentEngine()
        runSong(6.0, engine, 0.0, { 0.0 })
        assertEquals(0, engine.kickHits + engine.snareHits + engine.hatHits + engine.dropHits)
        assertEquals(0.0, engine.bass, 0.01)
        assertEquals(0.0, engine.energy, 0.01)
        assertEquals(0.0, engine.buildUp, 0.01)
    }

    // ---- engine logic with hand-made band values ----

    /** Six bands in dB with the lowest band set to [db0] and everything else quiet. */
    private fun six(db0: Double, db3: Double = -90.0, db4: Double = -90.0, db5: Double = -90.0) =
        doubleArrayOf(db0, -90.0, -90.0, db3, db4, db5)

    private val threeBands = doubleArrayOf(-30.0, -30.0, -30.0)

    @Test fun hitsNeedTheFloor() {
        val engine = InstrumentEngine()
        // rises of 30 dB, but only up to -60 dB: below the -45 dB floor, so nothing may count
        for (i in 0 until 120) {
            val db = if (i % 2 == 0) -90.0 else -60.0
            engine.update(six(db), threeBands, false, 1.0 / 60, 120.0)
        }
        assertEquals(0, engine.kickHits)
    }

    @Test fun kickRefractoryLimitsHitsPerSecond() {
        val engine = InstrumentEngine()
        // the lowest band jumps up 20 dB on every second frame (30 times a second): at most one hit per 120 ms
        for (i in 0 until 60) {
            val db = if (i % 2 == 0) -40.0 else -60.0
            engine.update(six(db), threeBands, false, 1.0 / 60, 120.0)
        }
        assertTrue("kick hits in one second: ${engine.kickHits}", engine.kickHits in 6..9)
    }

    @Test fun hitEnvelopeFadesAfterTheRelease() {
        val engine = InstrumentEngine()
        engine.update(six(-60.0), threeBands, false, 1.0 / 60, 120.0)
        engine.update(six(-20.0), threeBands, false, 1.0 / 60, 120.0)   // a hit: the envelope jumps to 1
        assertEquals(1.0, engine.kick, 0.001)
        // release at 120 BPM is a quarter of the beat (0.125 s); after one release the envelope is about 1/e
        for (i in 0 until 8) engine.update(six(-20.0), threeBands, false, 1.0 / 60, 120.0)   // ~0.133 s, with no new hit
        assertTrue("envelope ${engine.kick}", engine.kick in 0.25..0.5)
    }

    @Test fun releaseFollowsTheTempo() {
        assertEquals(0.125, InstrumentEngine.releaseFor(120.0), 0.0001)
        assertEquals(0.25, InstrumentEngine.releaseFor(60.0), 0.0001)
        assertEquals(0.08, InstrumentEngine.releaseFor(200.0), 0.0001)   // fast songs: clamped at the minimum
        assertEquals(0.18, InstrumentEngine.releaseFor(0.0), 0.0001)     // tempo unknown
    }

    // ---- levels, build-up and drop ----

    /** Pattern of tone bursts over a background hum, scaled by [gain] (so a quiet and a loud copy of one song). */
    private fun pattern(gain: Double): (Double) -> Double = { t ->
        val phase = t % 0.5
        val burst = if (phase < 0.2) exp(-phase / 0.06) * sin(2 * PI * 1000 * t) else 0.0
        gain * (0.5 * burst + 0.1 * sin(2 * PI * 220 * t))
    }

    @Test fun levelsNormaliseQuietAndLoudSongsAlike() {
        fun meanLevel(gain: Double): Double {
            val engine = InstrumentEngine()
            var sum = 0.0
            var n = 0
            runSong(20.0, engine, 120.0, pattern(gain)) { t ->
                if (t >= 15.0) { sum += engine.energy; n++ }
            }
            return sum / n
        }
        // Not below about gain 0.2: the 8-bit capture's quantisation noise then squashes the dynamic range and the
        // levels read lower (measured: 0.10 at gain 0.05, 0.38 at 0.2, 0.39 at 0.7). A known limit of the capture.
        val quiet = meanLevel(0.25)
        val loud = meanLevel(0.7)
        assertTrue("loud level $loud", loud > 0.3)
        assertTrue("quiet $quiet vs loud $loud", kotlin.math.abs(quiet - loud) < 0.1)
    }

    @Test fun levelsAreNotPinnedHighWhenASongStartsOrRestarts() {
        val engine = InstrumentEngine()
        val loud = DoubleArray(6) { -30.0 }
        val three = doubleArrayOf(-25.0, -25.0, -25.0)
        val quiet = DoubleArray(6) { -90.0 }
        val quiet3 = doubleArrayOf(-90.0, -90.0, -90.0)
        repeat(60 * 3) { engine.update(loud, three, false, 1.0 / 60, 0.0) }
        assertTrue("steady song 3 s in: energy ${engine.energy}", engine.energy < 0.5)
        repeat(60 * 5) { engine.update(quiet, quiet3, true, 1.0 / 60, 0.0) }
        assertTrue("after silence: ${engine.energy}", engine.energy < 0.05)
        repeat(60 * 3) { engine.update(loud, three, false, 1.0 / 60, 0.0) }
        assertTrue("same song again, 3 s in: energy ${engine.energy}", engine.energy < 0.5)
    }

    @Test fun levelsStillFollowLoudAndQuietPassages() {
        val engine = InstrumentEngine()
        val loud = DoubleArray(6) { -20.0 }; val loud3 = doubleArrayOf(-15.0, -15.0, -15.0)
        val soft = DoubleArray(6) { -40.0 }; val soft3 = doubleArrayOf(-35.0, -35.0, -35.0)
        repeat(60 * 2) { engine.update(soft, soft3, false, 1.0 / 60, 0.0) }
        repeat(60 * 2) { engine.update(loud, loud3, false, 1.0 / 60, 0.0) }
        val high = engine.energy
        repeat(60 * 2) { engine.update(soft, soft3, false, 1.0 / 60, 0.0) }
        val low = engine.energy
        assertTrue("loud passage $high", high > 0.8)
        assertTrue("soft passage $low", low < 0.3)
    }

    @Test fun buildUpRampsWhenTheSoundKeepsClimbing() {
        val engine = InstrumentEngine()
        var atTwelve = 0.0
        // loudness climbs a steady 2.7 dB a second, from -50 dB to -10 dB over 15 s (a build)
        runSong(15.0, engine, 0.0, { t ->
            val db = -50.0 + 40.0 * t / 15.0
            10.0.pow(db / 20.0) * sin(2 * PI * 440 * t)
        }) { t -> if (t >= 12.0 && atTwelve == 0.0) atTwelve = engine.buildUp }
        assertTrue("build-up after 12 s of rising sound: $atTwelve", atTwelve > 0.5)
    }

    @Test fun steadySoundGivesNoBuildUp() {
        val engine = InstrumentEngine()
        runSong(15.0, engine, 0.0, { t -> 0.3 * sin(2 * PI * 440 * t) })
        assertTrue("build-up of a steady tone: ${engine.buildUp}", engine.buildUp < 0.05)
    }

    @Test fun dropFiresWhenMusicStartsAfterSilenceAndHasACooldown() {
        val engine = InstrumentEngine()
        var dropAtStart = 0.0
        var dropsAt8s = -1
        runSong(8.0, engine, 0.0, { t ->
            when {
                t < 2.0 -> 0.0                            // silence
                t < 4.0 -> 0.5 * sin(2 * PI * 440 * t)    // music starts: a drop
                t < 6.0 -> 0.0                            // silence again
                else -> 0.5 * sin(2 * PI * 440 * t)       // music again, inside the 8 s cooldown: no second drop
            }
        }) { t ->
            if (t >= 2.0 && t < 2.3) dropAtStart = maxOf(dropAtStart, engine.drop)
            if (t >= 7.9 && dropsAt8s < 0) dropsAt8s = engine.dropHits
        }
        assertTrue("drop when music starts: $dropAtStart", dropAtStart > 0.5)
        assertEquals(1, dropsAt8s)
    }

    @Test fun steadyMusicGivesNoDrop() {
        val engine = InstrumentEngine()
        runSong(10.0, engine, 0.0, { t -> 0.5 * sin(2 * PI * 440 * t) })
        // the very first onset from silence may count once; a steady tone must not produce more
        assertTrue("drops in a steady tone: ${engine.dropHits}", engine.dropHits <= 1)
    }

    // ---- six bands and the recording ----

    @Test fun sixBandsAreOnlyComputedWhenAsked() {
        val tone = { t: Double -> 0.5 * sin(2 * PI * 1000 * t) }
        val off = MilkAudio()                                  // wantSixBands is false by default
        val on = MilkAudio().apply { wantSixBands = true }
        val wave = ByteArray(MilkAudio.FFT_SIZE)
        for (i in 0 until MilkAudio.FFT_SIZE) wave[i] = (128 + 127 * tone(i.toDouble() / SR)).toInt().toByte()
        repeat(5) { off.update(wave, SR, FPS); on.update(wave, SR, FPS) }
        assertTrue("off: all six bands silent", off.bandSixDb.all { it == -90.0 })
        // 1 kHz sits in the 320-1200 Hz band (index 2): far louder than the 40-130 Hz band (index 0)
        assertTrue("on: 320-1200 Hz is loud: ${on.bandSixDb[2]}", on.bandSixDb[2] > -30.0)
        assertTrue("on: 40-130 Hz is quiet: ${on.bandSixDb[0]}", on.bandSixDb[0] < on.bandSixDb[2] - 20.0)
    }

    @Test fun recordingRowMatchesTheHeader() {
        ReactionRecorder.start(0L)
        val engine = InstrumentEngine()
        val six = DoubleArray(6) { -30.0 - it }
        engine.update(six, threeBands, false, 1.0 / 60, 120.0)
        val v = FloatArray(ReactionRecorder.VALUES)
        engine.fillRecord(v, six)
        ReactionRecorder.offer(ReactionRecorder.SOURCE_SOUND_CHECK, 1_000_000_000L, true, v)
        ReactionRecorder.stop()
        val lines = ReactionRecorder.csv(emptyList()).lines().filter { it.isNotEmpty() && !it.startsWith("#") }
        val header = lines[0].split(",")
        val row = lines[1].split(",")
        assertEquals(header.size, row.size)
        assertEquals(34, header.size)
        assertTrue(header.contains("env_kick") && header.contains("build_up") && header.contains("drop"))
        assertEquals(-30.0, row[header.indexOf("hz40_130")].toDouble(), 0.05)
        assertEquals(-35.0, row[header.indexOf("hz8000_16000")].toDouble(), 0.05)
    }
}
