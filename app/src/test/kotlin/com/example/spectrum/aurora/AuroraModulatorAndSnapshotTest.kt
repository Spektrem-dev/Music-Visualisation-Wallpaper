package com.example.spectrum.aurora

import com.example.spectrum.aurora.audio.AuroraInstrumentDetector
import com.example.spectrum.aurora.engine.AuroraModulator
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.aurora.model.AuroraDirectorBus
import com.example.spectrum.aurora.model.AuroraInstrumentId
import com.example.spectrum.aurora.model.AuroraOrganId
import com.example.spectrum.aurora.model.AuroraPatch
import com.example.spectrum.aurora.model.AuroraTargetId
import com.example.spectrum.aurora.model.AuroraTelemetry
import com.example.spectrum.aurora.model.AuroraTraceRecorder
import com.example.spectrum.aurora.model.ModulationStrength
import com.example.spectrum.aurora.model.ScenarioSnapshotFormatter
import com.example.spectrum.aurora.model.ScenarioTag
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuroraModulatorAndSnapshotTest {

    @After
    fun tearDown() {
        AuroraDirectorBus.resetAll()
        AuroraTraceRecorder.stop()
    }

    @Test
    fun patchRoundTripHitFilteringAndTargetOwnership() {
        val raw = "kick=beat_zoom:2;bass=outer_span:3;mids=beat_zoom:2;energy=core_burst:2"
        val parsed = AuroraPatch.parse(raw)

        // mids=beat_zoom rejected (already owned by kick), energy=core_burst rejected (hitOnly target on curve source)
        assertEquals(2, parsed.routes.size)
        assertEquals(AuroraTargetId.BEAT_ZOOM, parsed.routeFor(AuroraInstrumentId.KICK)?.target)
        assertEquals(AuroraTargetId.OUTER_RIBBON_SPAN, parsed.routeFor(AuroraInstrumentId.BASS)?.target)
        assertNull(parsed.routeFor(AuroraInstrumentId.MIDS))
        assertNull(parsed.routeFor(AuroraInstrumentId.ENERGY))
        assertEquals("kick=beat_zoom:2;bass=outer_span:3", parsed.encode())

        // All built-in starter patches parse cleanly without dropping routes
        for (starter in AuroraPatch.STARTERS) {
            val p = AuroraPatch.parse(starter.encoded)
            assertEquals(starter.encoded, p.encode())
        }
    }

    @Test
    fun directorBusSoloAndEnableMasksIsolateOrgansCleanly() {
        AuroraDirectorBus.resetAll()
        assertTrue(AuroraDirectorBus.isOrganActive(AuroraOrganId.OUTER_RIBBON))
        assertTrue(AuroraDirectorBus.isOrganActive(AuroraOrganId.MIDDLE_RIBBON))

        // Soloing CoreRibbon isolates CoreRibbon (+ WarpField canvas) while hiding Outer & Middle ribbons
        AuroraDirectorBus.toggleSolo(AuroraOrganId.CORE_RIBBON)
        assertTrue(AuroraDirectorBus.isOrganActive(AuroraOrganId.CORE_RIBBON))
        assertFalse(AuroraDirectorBus.isOrganActive(AuroraOrganId.OUTER_RIBBON))
        assertFalse(AuroraDirectorBus.isOrganActive(AuroraOrganId.MIDDLE_RIBBON))

        // Toggling solo again exits solo mode
        AuroraDirectorBus.toggleSolo(AuroraOrganId.CORE_RIBBON)
        assertNull(AuroraDirectorBus.soloOrgan)
        assertTrue(AuroraDirectorBus.isOrganActive(AuroraOrganId.OUTER_RIBBON))
    }

    @Test
    fun modulatorClampsBrightnessAntiFlashAndRecordsAttributions() {
        val detector = AuroraInstrumentDetector()
        AuroraDirectorBus.fireManualTrigger(AuroraInstrumentId.KICK)
        detector.update(
            band6Db = doubleArrayOf(-12.0, -18.0, -22.0, -24.0, -28.0, -32.0),
            band6RiseDb = doubleArrayOf(12.0, 4.0, 2.0, 1.0, 1.0, 1.0),
            band3Db = doubleArrayOf(-11.0, -20.0, -30.0),
            silent = false,
            dt = 0.016,
            bpm = 128.0,
            consumeBusTriggers = true
        )

        val patch = AuroraPatch.parse("kick=beat_zoom:3;energy=scene_brightness:3;bass=halo_glow:2")
        val modulator = AuroraModulator()
        val out = modulator.evaluate(patch, detector, isSounding = true, reduceMotion = false)

        assertTrue("Expected positive Beat Zoom boost", out.beatZoomAdd > 0.1)
        assertTrue("Brightness lift must stay strictly anti-flash capped <= 1.28f", out.sceneBrightnessMul <= 1.28f)
        assertTrue("Expected human-readable attribution entry", out.attributions.any { it.contains("Kick→Beat Zoom") })

        // With Reduce Motion enabled, Beat Zoom impulse is suppressed
        val reduced = modulator.evaluate(patch, detector, isSounding = true, reduceMotion = true)
        assertEquals(0.0, reduced.beatZoomAdd, 1e-6)
    }

    @Test
    fun aiScenarioSnapshotAndCsvTraceContainCanonicalOrgansAndNotes() {
        val config = AuroraConfig()
        val telemetry = AuroraTelemetry(
            sourceLabel = "16-bit PCM",
            isSounding = true,
            scenario = ScenarioTag.BUILD_UP_RAMP,
            scenarioDurationSec = 4.5f,
            wakeEnvelope = 1.0f,
            bpm = 124f,
            tempoConfidence = 0.84f,
            tempoScale = 1.02f,
            kickHits = 18,
            lastKickReason = "hit #18 (+10dB)",
            attributions = listOf("Build-Up→Trail Length (-0.06 decay)")
        )

        val snapshot = ScenarioSnapshotFormatter.formatForAi(
            telemetry = telemetry,
            config = config,
            userNote = "Expand Middle Ribbon more during orchestral climb"
        )

        assertTrue(snapshot.contains("[Aurora Scenario Snapshot · Prysm]"))
        assertTrue(snapshot.contains("Expand Middle Ribbon more during orchestral climb"))
        assertTrue(snapshot.contains("BUILD_UP_RAMP"))
        assertTrue(snapshot.contains("Outer Ribbon"))
        assertTrue(snapshot.contains("Middle Ribbon"))
        assertTrue(snapshot.contains("Core Ribbon"))
        assertTrue(snapshot.contains("WarpField"))
        assertTrue(snapshot.contains("BloomHalo"))
        assertTrue(snapshot.contains("Kaleidoscope"))
        assertTrue(snapshot.contains("Build-Up→Trail Length"))

        // Verify 50 Hz CSV trace recorder captures rows only when sounding
        AuroraTraceRecorder.start(0L)
        AuroraTraceRecorder.offer(25_000_000L, telemetry)
        AuroraTraceRecorder.offer(50_000_000L, telemetry.copy(isSounding = false))
        AuroraTraceRecorder.offer(75_000_000L, telemetry)
        AuroraTraceRecorder.stop()

        assertEquals(2, AuroraTraceRecorder.rows)
        val csv = AuroraTraceRecorder.buildCsv(config, "Test trace")
        assertTrue(csv.contains("build_up_ramp"))
        assertTrue(csv.contains("beat_zoom_q3,outer_speed,halo_glow,frame_ms"))
    }
}
