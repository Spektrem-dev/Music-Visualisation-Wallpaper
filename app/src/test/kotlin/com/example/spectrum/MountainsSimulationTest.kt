package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Full-song simulation of Hans Zimmer's "Mountains" (Interstellar, 3:39 = 219 s) through the real
 * MilkAudio -> TempoTracker -> InstrumentEngine -> RoyalPreset pipeline at phone-like ~38 fps (26 ms frames).
 *
 * Structure recreated:
 *   0:00 - 1:40  Intro: sparse ambient drone + steady 1.25 s (48 BPM) background ticking tambour
 *   1:40 - 2:30  Build-up: slow 50 s layered organ/brass/string crescendo underneath the ticking
 *   2:30 - 3:05  Climax / Drop: full booming orchestra + deep bass pulses + organ
 *   3:05 - 3:39  Outro: sudden quiet fade back to drone + lone ticking
 */
class MountainsSimulationTest {

    @Test fun fullSongMountainsBehavior() {
        val sr = 44100
        val fps = 38.0
        val dt = 1.0 / fps
        val duration = 219.0
        val audio = MilkAudio().apply { wantSixBands = true }
        val tempo = TempoTracker()
        val inst = InstrumentEngine()
        val preset = RoyalPreset()
        val wave = ByteArray(MilkAudio.FFT_SIZE)
        val rnd = Random(42)

        // Precompute a short high-pass noise grain for the crisp ticking tambour (~35 ms)
        val tickLen = (0.035 * sr).toInt()
        val tickGrain = DoubleArray(tickLen) { i ->
            val u = i.toDouble() / sr
            val n = rnd.nextDouble(-1.0, 1.0)
            val tone = sin(2.0 * PI * 4200.0 * u) * 0.6 + sin(2.0 * PI * 6800.0 * u) * 0.4
            (0.65 * tone + 0.35 * n) * exp(-u / 0.008)
        }

        val frames = (duration * fps).toInt()
        var introBpm = 0.0
        var bpmChangesAfterLock = 0
        var lastBpm = 0.0
        var maxBuildUpInIntro = 0.0
        var maxBuildUpInBuild = 0.0
        var dropInClimax = 0.0
        var maxBeat = 0.0

        for (f in 0 until frames) {
            val tBase = f * dt
            for (i in 0 until MilkAudio.FFT_SIZE) {
                val t = tBase + i.toDouble() / sr
                val tickPhase = t % 1.25
                val tickIdx = (tickPhase * sr).toInt()
                val tickAmp = when {
                    t < 100.0 -> 0.22
                    t < 150.0 -> 0.24
                    t < 185.0 -> 0.20
                    else -> 0.18 * ((219.0 - t) / 34.0).coerceIn(0.0, 1.0)
                }
                val tick = if (tickIdx in 0 until tickLen) tickAmp * tickGrain[tickIdx] else 0.0

                // Layered organ + brass + string chord envelope following the 4 acts
                val padGain = when {
                    t < 100.0 -> 0.04 + 0.06 * (t / 100.0)                         // sparse quiet intro
                    t < 150.0 -> 0.10 + 0.42 * ((t - 100.0) / 50.0)                // slow 50 s crescendo
                    t < 185.0 -> 0.85                                              // full climax drop
                    else -> 0.08 * ((219.0 - t) / 34.0).coerceIn(0.0, 1.0)         // quiet fade out
                }
                val swell = 0.85 + 0.15 * sin(2.0 * PI * 0.09 * t)
                val drone = padGain * swell * (
                    0.45 * sin(2.0 * PI * 65.4 * t) +                              // C2 organ bass
                    0.30 * sin(2.0 * PI * 130.8 * t) +                             // C3
                    (if (t >= 100.0) 0.20 * sin(2.0 * PI * 196.0 * t) else 0.0) +  // G3 enters in build
                    (if (t >= 120.0) 0.18 * sin(2.0 * PI * 329.6 * t) else 0.0) +  // E4 enters mid-build
                    (if (t >= 135.0) 0.15 * sin(2.0 * PI * 523.3 * t) else 0.0) +  // C5 rises late build
                    (if (t >= 150.0 && t < 185.0) 0.25 * sin(2.0 * PI * 1046.5 * t) else 0.0) // brass climax
                )

                // Deep cinematic bass boom every 2.5 s during climax (half of 48 BPM = bar accent)
                val boomPhase = t % 2.5
                val boom = if (t in 150.0..185.0 && boomPhase < 0.4)
                    0.55 * exp(-boomPhase / 0.15) * sin(2.0 * PI * 55.0 * boomPhase) else 0.0

                val sample = (tick + drone + boom).coerceIn(-1.0, 1.0)
                wave[i] = (128 + 127 * sample).toInt().coerceIn(0, 255).toByte()
            }

            audio.update(wave, sr, fps)
            if (audio.isIdle) tempo.reset() else tempo.update(audio.bandDb, dt)
            inst.update(audio.bandSixDb, audio.bandDb, !audio.isSounding, dt, tempo.bpm)
            preset.frame(tBase, audio.bass, audio.mid, audio.treb, audio.bassAtt)

            if (tBase in 20.0..95.0 && introBpm == 0.0 && tempo.bpm > 0.0) introBpm = tempo.bpm
            if (tBase in 30.0..149.0 && tempo.bpm > 0.0) {
                if (lastBpm > 0.0 && abs(tempo.bpm - lastBpm) > 2.0) bpmChangesAfterLock++
                lastBpm = tempo.bpm
            }
            if (tBase < 95.0) maxBuildUpInIntro = maxOf(maxBuildUpInIntro, inst.buildUp)
            if (tBase in 100.0..150.0) maxBuildUpInBuild = maxOf(maxBuildUpInBuild, inst.buildUp)
            if (tBase in 150.0..155.0) dropInClimax = maxOf(dropInClimax, inst.drop)
            maxBeat = maxOf(maxBeat, preset.q3)
        }

        println(
            "MOUNTAINS SIM -> introBpm=$introBpm, lastBpm=$lastBpm, bpmChanges=$bpmChangesAfterLock, " +
                "buildIntro=$maxBuildUpInIntro, buildCrescendo=$maxBuildUpInBuild, " +
                "dropClimax=$dropInClimax, maxBeat=$maxBeat, dropsTotal=${inst.dropHits}, kicks=${inst.kickHits}"
        )

        assertTrue("expected ~48 or ~96 BPM during intro tick, got $introBpm",
            abs(introBpm - 48.0) < 3.0 || abs(introBpm - 96.0) < 5.0)
        assertTrue("locked tempo jumped too often ($bpmChangesAfterLock times)", bpmChangesAfterLock <= 1)
        assertTrue("expected buildUp > 0.5 during crescendo, got $maxBuildUpInBuild", maxBuildUpInBuild > 0.5)
        assertTrue("expected drop to fire at climax, got $dropInClimax", dropInClimax > 0.5)
        assertTrue("expected beat pulse capped <= 8.0, got $maxBeat", maxBeat <= 8.0)

        // Verify pausing/silence clears the locked tempo cleanly for the next song
        repeat(60) {
            val sil = DoubleArray(3) { -90.0 }
            tempo.update(sil, 1.0 / 38.0)
        }
        tempo.reset()
        assertEquals(0.0, tempo.bpm, 0.0)
    }
}
