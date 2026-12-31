package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class TempoTrackerTest {

    /**
     * Feeds [seconds] of a synthetic band-energy track at [fps] frames per second: a kick every beat (bass jumps
     * 30 dB then decays over ~150 ms), a snare on every second beat (mids), 8th-note hats (treble), a little
     * timing jitter and level noise. Mids and treble sit at the noise floor between hits.
     */
    private fun play(tracker: TempoTracker, bpm: Double, seconds: Double, fps: Int = 60, startAt: Double = 0.0, seed: Int = 1) {
        val rnd = Random(seed)
        val beat = 60.0 / bpm
        val dt = 1.0 / fps
        val db = DoubleArray(3)
        var t = 0.0
        while (t < seconds) {
            val tt = startAt + t
            val sinceBeat = (tt % beat) + (rnd.nextDouble() - 0.5) * 0.004
            val beatNo = (tt / beat).toLong()
            val bass = -45.0 + 33.0 * kotlin.math.exp(-sinceBeat.coerceAtLeast(0.0) / 0.06)
            val snare = if (beatNo % 2L == 1L) -45.0 + 22.0 * kotlin.math.exp(-sinceBeat.coerceAtLeast(0.0) / 0.05) else -60.0
            val sinceHat = (tt % (beat / 2))
            val hat = -60.0 + 25.0 * kotlin.math.exp(-sinceHat / 0.02)
            db[0] = bass + rnd.nextDouble() * 1.5
            db[1] = snare + rnd.nextDouble() * 1.5
            db[2] = hat + rnd.nextDouble() * 1.5
            tracker.update(db, dt)
            t += dt
        }
    }

    @Test fun findsCommonTempos() {
        for (bpm in listOf(75.0, 90.0, 100.0, 120.0, 128.0, 140.0, 150.0, 165.0)) {
            val tr = TempoTracker()
            play(tr, bpm, 20.0)
            assertTrue("bpm=$bpm got ${tr.bpm}", abs(tr.bpm - bpm) / bpm < 0.04)
        }
    }

    @Test fun sameResultAtDifferentFrameRates() {
        for (fps in listOf(30, 60, 90, 120)) {
            val tr = TempoTracker()
            play(tr, 110.0, 20.0, fps)
            assertTrue("fps=$fps got ${tr.bpm}", abs(tr.bpm - 110.0) < 4.0)
        }
    }

    @Test fun needsSomeSecondsBeforeItLocks() {
        val tr = TempoTracker()
        play(tr, 120.0, 3.0)
        assertEquals(0.0, tr.bpm, 0.0)
        play(tr, 120.0, 10.0, startAt = 3.0)
        assertTrue(tr.bpm > 0.0)
    }

    @Test fun silenceGivesNoTempo() {
        val tr = TempoTracker()
        val quiet = doubleArrayOf(-90.0, -90.0, -90.0)
        repeat(60 * 15) { tr.update(quiet, 1.0 / 60) }
        assertEquals(0.0, tr.bpm, 0.0)
        assertEquals(0.0, tr.listenedSeconds, 0.0)
    }

    @Test fun noiseWithoutBeatGivesNoTempo() {
        val tr = TempoTracker()
        val rnd = Random(5)
        val db = DoubleArray(3)
        repeat(60 * 30) {
            db[0] = -30.0 + rnd.nextDouble() * 6; db[1] = -30.0 + rnd.nextDouble() * 6; db[2] = -40.0 + rnd.nextDouble() * 6
            tr.update(db, 1.0 / 60)
        }
        assertEquals(0.0, tr.bpm, 0.0)
    }

    @Test fun steadyToneWithoutHitsGivesNoTempo() {
        val tr = TempoTracker()
        val rnd = Random(9)
        val db = DoubleArray(3)
        repeat(60 * 30) {
            db[0] = -50.0; db[1] = -24.0 + rnd.nextDouble() * 0.6; db[2] = -55.0
            tr.update(db, 1.0 / 60)
        }
        assertEquals(0.0, tr.bpm, 0.0)
    }

    @Test fun followsATempoChangeAfterAFewSeconds() {
        val tr = TempoTracker()
        play(tr, 90.0, 20.0)
        assertTrue(abs(tr.bpm - 90.0) < 4.0)
        play(tr, 140.0, 20.0, startAt = 20.0)
        assertTrue("got ${tr.bpm}", abs(tr.bpm - 140.0) < 6.0)
    }

    @Test fun musicAfterSilenceIsNotAFalseBeat() {
        val tr = TempoTracker()
        val quiet = doubleArrayOf(-90.0, -90.0, -90.0)
        repeat(60 * 3) { tr.update(quiet, 1.0 / 60) }
        tr.update(doubleArrayOf(-12.0, -20.0, -30.0), 1.0 / 60)       // loud start: a 78 dB "rise" that must not count
        play(tr, 120.0, 0.5, startAt = 0.0)
        assertEquals(0.0, tr.bpm, 0.0)
    }

    @Test fun resetForgetsTheTempo() {
        val tr = TempoTracker()
        play(tr, 120.0, 15.0)
        assertTrue(tr.bpm > 0.0)
        tr.reset()
        assertEquals(0.0, tr.bpm, 0.0)
        assertEquals(0.0, tr.confidence, 0.0)
    }

    @Test fun speedFactorMapping() {
        assertEquals(1.0, TempoTracker.factorFor(0.0), 1e-9)            // unknown = normal
        assertEquals(1.0, TempoTracker.factorFor(120.0), 1e-9)
        assertTrue(TempoTracker.factorFor(80.0) < 1.0)
        assertTrue(TempoTracker.factorFor(160.0) > 1.0)
        assertTrue(TempoTracker.factorFor(60.0) >= 0.6 && TempoTracker.factorFor(300.0) <= 1.5)
    }

    @Test fun speedFactorIsAutomatic() {
        val tr = TempoTracker()
        assertEquals(1.0, tr.speedFactor, 1e-9)                          // unknown tempo = normal speed
        play(tr, 150.0, 20.0)
        assertTrue(tr.speedFactor > 1.1)                                  // fast song = faster
        val slow = TempoTracker()
        play(slow, 80.0, 20.0)
        assertTrue(slow.speedFactor < 0.9)                                // slow song = slower
    }

    @Test fun exposesOnsetAndRawReadingForTheRecording() {
        val tr = TempoTracker()
        play(tr, 120.0, 12.0)
        assertTrue(abs(tr.rawBpm - 120.0) < 5.0)
        assertTrue(tr.confidence > 0.5)
        tr.update(doubleArrayOf(-50.0, -50.0, -50.0), 0.02)
        tr.update(doubleArrayOf(-10.0, -50.0, -50.0), 0.02)              // a hit
        assertTrue(tr.lastOnset > 10.0)
        tr.update(doubleArrayOf(-10.0, -50.0, -50.0), 0.02)              // nothing new
        assertEquals(0.0, tr.lastOnset, 1e-9)
    }

    @Test fun smootherEasesInsteadOfJumping() {
        val s = TempoSmoother()
        val first = s.step(1.5, 1.0 / 60)
        assertTrue(first > 1.0 && first < 1.05)                          // one frame moves only a little
        repeat(60 * 10) { s.step(1.5, 1.0 / 60) }
        assertEquals(1.5, s.value, 0.01)                                 // but it gets there
        s.reset()
        assertEquals(1.0, s.value, 0.0)
    }

    /**
     * Simulates Interstellar "Mountains": a quiet crisp background tick/tambour every 1.25 s (48 BPM)
     * in the treble band underneath huge slow non-periodic organ/string swells in bass and mids.
     */
    @Test fun mountainsBackgroundTickUnderLoudSwells() {
        val tr = TempoTracker()
        val rnd = Random(19)
        val dt = 1.0 / 38.0                                              // phone-like ~26 ms tick
        val db = DoubleArray(3)
        var t = 0.0
        while (t < 20.0) {
            val swell = 0.5 + 0.5 * kotlin.math.sin(0.37 * t + 0.4 * kotlin.math.sin(0.19 * t))
            val sinceTick = t % 1.25
            val tick = 10.0 * kotlin.math.exp(-sinceTick / 0.03)
            db[0] = -40.0 + 32.0 * swell + rnd.nextDouble() * 0.8        // huge organ bass swell
            db[1] = -38.0 + 28.0 * swell + rnd.nextDouble() * 0.8        // huge string/brass mid swell
            db[2] = -42.0 + tick + rnd.nextDouble() * 0.5                // quiet background tick/tambour
            tr.update(db, dt)
            t += dt
        }
        assertTrue("expected ~48 BPM tick, got bpm=${tr.bpm} raw=${tr.rawBpm} conf=${tr.confidence}",
            abs(tr.bpm - 48.0) < 3.0 || abs(tr.bpm - 96.0) < 5.0)
    }

    /** Simulates a quiet background tambour/tick at 96 BPM in treble under huge bass/mid swells. */
    @Test fun mountains96BpmTambourUnderSwells() {
        val tr = TempoTracker()
        val rnd = Random(23)
        val dt = 1.0 / 38.0
        val db = DoubleArray(3)
        var t = 0.0
        val period = 60.0 / 96.0
        while (t < 20.0) {
            val swell = 0.5 + 0.5 * kotlin.math.sin(0.29 * t)
            val tick = 9.0 * kotlin.math.exp(-(t % period) / 0.03)
            db[0] = -35.0 + 30.0 * swell + rnd.nextDouble() * 0.8
            db[1] = -35.0 + 26.0 * swell + rnd.nextDouble() * 0.8
            db[2] = -40.0 + tick + rnd.nextDouble() * 0.5
            tr.update(db, dt)
            t += dt
        }
        assertTrue("expected ~96 BPM, got bpm=${tr.bpm} raw=${tr.rawBpm} conf=${tr.confidence}",
            abs(tr.bpm - 96.0) < 4.0)
    }

    /** Simulates a solo treble hi-hat pattern (4 hits/sec = 120 BPM 8ths) with nothing in bass/mids. */
    @Test fun trebleOnlyHiHatsFindTempo() {
        val tr = TempoTracker()
        val dt = 1.0 / 38.0
        val db = DoubleArray(3)
        var t = 0.0
        while (t < 15.0) {
            val hat = 22.0 * kotlin.math.exp(-(t % 0.25) / 0.02)
            db[0] = -70.0
            db[1] = -60.0
            db[2] = -42.0 + hat
            tr.update(db, dt)
            t += dt
        }
        assertTrue("expected ~120 BPM (8ths), got bpm=${tr.bpm} raw=${tr.rawBpm} conf=${tr.confidence}",
            abs(tr.bpm - 120.0) < 5.0)
    }

    /** Simulates a 120 BPM kick track with phone-like jittered ~26 ms frames. */
    @Test fun finds120BpmWithJittered26msFrames() {
        val tr = TempoTracker()
        val rnd = Random(31)
        val db = DoubleArray(3)
        var t = 0.0
        while (t < 12.0) {
            val dt = 0.021 + rnd.nextDouble() * 0.012                    // 21..33 ms jitter (~38 fps)
            val kick = 30.0 * kotlin.math.exp(-(t % 0.5) / 0.06)
            db[0] = -40.0 + kick
            db[1] = -48.0 + 0.2 * kick
            db[2] = -55.0
            tr.update(db, dt)
            t += dt
        }
        assertTrue("expected ~120 BPM, got bpm=${tr.bpm} raw=${tr.rawBpm} conf=${tr.confidence}",
            abs(tr.bpm - 120.0) < 4.0)
    }
}
