package com.example.spectrum.aurora

import com.example.spectrum.aurora.engine.AuroraEngine
import com.example.spectrum.aurora.engine.AuroraModulator
import com.example.spectrum.aurora.engine.Royal197Core
import com.example.spectrum.aurora.model.AURORA_FFT_SIZE
import com.example.spectrum.aurora.model.AURORA_WAVE_SAMPLES
import com.example.spectrum.aurora.model.AuroraConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

class Royal197CoreTest {

    @Test
    fun portraitFitRibbonsStayStrictlyInsidePhoneScreen() {
        val core = Royal197Core()
        val wave = FloatArray(AURORA_WAVE_SAMPLES) { i -> (60.0 * sin(2.0 * PI * i / 64.0)).toFloat() }
        val mods = AuroraModulator.OrganModifiers()

        // Step across 120 frames on a 20:9 portrait phone (aspectX = 0.45, aspectY = 1.0)
        var outerMaxExtent = 0f
        var middleMaxExtent = 0f
        var coreMaxExtent = 0f

        for (frame in 0 until 120) {
            core.computeRibbons(
                wave512 = wave,
                simTime = frame * (1.0 / 60.0),
                rawBass = 1.15,
                rawBassAtt = 1.10,
                crispnessCap = 1.30,
                baseSpeedGain = 1.0,
                globalSpanScale = 1.0,
                mods = mods,
                activeCheck = { true }
            )
            for (ribbon in core.ribbons) {
                val pos = ribbon.smoothPos
                for (v in 0 until Royal197Core.SMOOTH_POINTS) {
                    val x = pos[2 * v]
                    val y = pos[2 * v + 1]
                    assertTrue("Ribbon ${ribbon.organId} X clipped off portrait screen: $x", x in -1.0f..1.0f)
                    assertTrue("Ribbon ${ribbon.organId} Y clipped off portrait screen: $y", y in -1.0f..1.0f)
                    val ext = maxOf(abs(x), abs(y))
                    when (ribbon.index) {
                        0 -> outerMaxExtent = maxOf(outerMaxExtent, ext)
                        1 -> middleMaxExtent = maxOf(middleMaxExtent, ext)
                        2 -> coreMaxExtent = maxOf(coreMaxExtent, ext)
                    }
                }
            }
        }

        // Verify nested 80% / 48% / 20% portrait hierarchy
        assertTrue("OuterRibbon should sweep wide (<= 0.85, >= 0.45), got $outerMaxExtent", outerMaxExtent in 0.45f..0.85f)
        assertTrue("MiddleRibbon should stay inside OuterRibbon, got $middleMaxExtent", middleMaxExtent < outerMaxExtent && middleMaxExtent <= 0.52f)
        assertTrue("CoreRibbon should stay tightly centered, got $coreMaxExtent", coreMaxExtent < middleMaxExtent && coreMaxExtent <= 0.25f)
    }

    @Test
    fun antiSmearRibbonPhysicsPreventsDiamondFoldingUnderExtremeBass() {
        val core = Royal197Core()
        val loudWave = FloatArray(AURORA_WAVE_SAMPLES) { i -> if (i % 2 == 0) 127f else -127f }
        val mods = AuroraModulator.OrganModifiers()

        // Feed extreme 3.0x bass that used to cause > pi rad vertex jumps and smear into a fat blob
        core.computeRibbons(
            wave512 = loudWave,
            simTime = 4.2,
            rawBass = 3.0,
            rawBassAtt = 3.0,
            crispnessCap = 1.30,
            baseSpeedGain = 1.0,
            globalSpanScale = 1.0,
            mods = mods,
            activeCheck = { true }
        )

        assertTrue("Expected crispness cap flag on extreme bass", core.ribbons[0].snapshot.wasCrispnessCapped)
        assertTrue("Expected capped speed <= 1.05, got ${core.ribbons[0].snapshot.speed}", core.ribbons[0].snapshot.speed <= 1.05f)

        val outerPos = core.ribbons[0].smoothPos
        var maxSegmentStep = 0f
        for (v in 0 until Royal197Core.SMOOTH_POINTS - 1) {
            val dx = outerPos[2 * (v + 1)] - outerPos[2 * v]
            val dy = outerPos[2 * (v + 1) + 1] - outerPos[2 * v + 1]
            maxSegmentStep = maxOf(maxSegmentStep, hypot(dx, dy))
        }
        assertTrue("Adjacent ribbon vertices jumped too far ($maxSegmentStep), risking folding", maxSegmentStep < 0.25f)
    }

    @Test
    fun postSilenceWakeBurstProducesZeroFlashOrZoomExplosion() {
        val core = Royal197Core()

        // Immediate sudden burst right on wake from silence (justWoke = true, wakeEnvelope = 0.08)
        core.stepFrameEquations(
            realDt = 1.0 / 60.0,
            bass = 2.8,
            mid = 2.2,
            treb = 2.0,
            bassAtt = 2.4,
            wakeEnvelope = 0.08,
            veilSpinMul = 1.0,
            justWoke = true
        )
        assertTrue(
            "Expected wake burst to stay flash-free near 1.0x, got ${core.beatZoomQ3}",
            core.beatZoomQ3 in 0.95..1.15
        )

        // Settle baseline at normal groove (1.0, 1.0, 1.0) for 2 seconds with full wakeEnvelope = 1.0
        repeat(120) {
            core.stepFrameEquations(
                realDt = 1.0 / 60.0,
                bass = 1.0,
                mid = 1.0,
                treb = 1.0,
                bassAtt = 1.0,
                wakeEnvelope = 1.0,
                veilSpinMul = 1.0,
                justWoke = false
            )
        }

        // Now a genuine mid-song beat hit SHOULD deliver a punchy radial zoom pulse
        core.stepFrameEquations(
            realDt = 1.0 / 60.0,
            bass = 1.9,
            mid = 1.3,
            treb = 1.2,
            bassAtt = 1.5,
            wakeEnvelope = 1.0,
            veilSpinMul = 1.0,
            justWoke = false
        )
        assertTrue("Expected active-groove beat zoom > 1.4x, got ${core.beatZoomQ3}", core.beatZoomQ3 > 1.40)
        assertTrue("Expected beat zoom bounded <= 5.5x, got ${core.beatZoomQ3}", core.beatZoomQ3 <= 5.5)
    }

    @Test
    fun warpMeshIsFiniteAndCenteredInPortraitAspect() {
        val core = Royal197Core()
        core.computeWarpMesh(
            aspectX = 0.45,
            aspectY = 1.0,
            simTime = 10.0,
            beatPulseGain = 1.0,
            extraBeatZoom = 0.0,
            outwardFlow = 1.0,
            swirlMul = 1.0
        )
        assertFalse(core.warpMeshUvs.any { !it.isFinite() })

        // Center vertex should sit very close to (0.5, 0.5)
        val centerRow = Royal197Core.MESH_H / 2
        val centerCol = Royal197Core.MESH_W / 2
        val centerIdx = (centerRow * (Royal197Core.MESH_W + 1) + centerCol) * 2
        assertEquals(0.5f, core.warpMeshUvs[centerIdx], 0.01f)
        assertEquals(0.5f, core.warpMeshUvs[centerIdx + 1], 0.01f)
    }

    @Test
    fun idleModeShedsOuterAndCoreRibbonsAndDimsScene() {
        val engine = AuroraEngine()
        val config = AuroraConfig()
        val silence = FloatArray(AURORA_FFT_SIZE)
        val music = FloatArray(AURORA_FFT_SIZE) { i -> (0.55 * sin(2.0 * PI * 90.0 * i / 44100.0)).toFloat() }

        // Settle into deep idle for 6 seconds
        repeat(360) {
            engine.spectrum.updateFloats(silence, 44100, 60.0)
            engine.step(
                dt = 1.0 / 60.0,
                activeFps = 24,
                aspectX = 0.45,
                aspectY = 1.0,
                config = config,
                respectDirectorBus = false
            )
        }

        assertFalse("OuterRibbon should be shed in deep idle", engine.core.ribbons[0].shouldDraw)
        assertTrue("MiddleRibbon should remain as sole serene idle filament", engine.core.ribbons[1].shouldDraw)
        assertFalse("CoreRibbon should be shed in deep idle", engine.core.ribbons[2].shouldDraw)
        assertTrue("Idle brightness should stay dim (< 0.30), got ${engine.sceneBrightness}", engine.sceneBrightness < 0.30f)
        assertTrue("Idle mirror reflection should relax (< 0.35), got ${engine.kaleidoscopeMirror}", engine.kaleidoscopeMirror < 0.35f)

        // Resume active music and verify all 3 ribbons smoothly return
        repeat(60) {
            engine.spectrum.updateFloats(music, 44100, 60.0)
            engine.step(
                dt = 1.0 / 60.0,
                activeFps = 60,
                aspectX = 0.45,
                aspectY = 1.0,
                config = config,
                respectDirectorBus = false
            )
        }

        assertTrue("OuterRibbon should re-activate during music", engine.core.ribbons[0].shouldDraw)
        assertTrue("MiddleRibbon should stay active during music", engine.core.ribbons[1].shouldDraw)
        assertTrue("CoreRibbon should re-activate during music", engine.core.ribbons[2].shouldDraw)
    }
}
