package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EffectMixerTest {

    private fun sources(vararg pairs: Pair<EffectMap.Source, Double>): DoubleArray {
        val arr = DoubleArray(EffectMap.Source.entries.size)
        for ((s, v) in pairs) arr[s.ordinal] = v
        return arr
    }

    @Test
    fun emptyMappingProducesExactIdentity() {
        val mixer = EffectMixer()
        val out = mixer.update(EffectMap.Mapping.EMPTY, sources(EffectMap.Source.KICK to 1.0), 0.02, false)
        assertFalse(out.active)
        assertEquals(1f, out.scale, 1e-6f)
        assertEquals(0f, out.rotRad, 1e-6f)
        assertEquals(0f, out.offX, 1e-6f)
        assertEquals(0f, out.offY, 1e-6f)
        assertEquals(0f, out.wide, 1e-6f)
        assertEquals(1f, out.brightMul, 1e-6f)
        assertEquals(1f, out.glowMul, 1e-6f)
        assertEquals(1.0, out.speedMul, 1e-6)
        assertEquals(1.0, out.sizeMul, 1e-6)
        assertEquals(1.0, out.amountMul, 1e-6)
        assertEquals(1.0, out.warpMul, 1e-6)

        val uv = DoubleArray(2)
        EffectMixer.transformUv(0.23, 0.77, out, uv)
        assertEquals(0.23, uv[0], 1e-6)
        assertEquals(0.77, uv[1], 1e-6)

        val rgb = DoubleArray(3)
        EffectMixer.applyColor(0.2, 0.5, 0.8, out, rgb)
        assertEquals(0.2, rgb[0], 1e-6)
        assertEquals(0.5, rgb[1], 1e-6)
        assertEquals(0.8, rgb[2], 1e-6)
    }

    @Test
    fun strengthStepsAndClampsApply() {
        val mixer = EffectMixer()
        // Strong (1.2) on several stacking effects hits the clamps cleanly
        val map = EffectMap.parse("kick=jump:3;bass=zoom:3;energy=brightness:3;mids=color_strength:3;highs=contrast:3;build_up=warp:3")
        val vals = sources(
            EffectMap.Source.KICK to 1.0,
            EffectMap.Source.BASS to 1.0,
            EffectMap.Source.ENERGY to 1.0,
            EffectMap.Source.MIDS to 1.0,
            EffectMap.Source.HIGHS to 1.0,
            EffectMap.Source.BUILD_UP to 1.0
        )
        val out = mixer.update(map, vals, 0.02, false)
        assertTrue(out.active)
        assertTrue("scale >= 0.85", out.scale >= EffectMixer.MIN_SCALE.toFloat() - 1e-6f)
        assertTrue("scale < 1.0", out.scale < 1f)
        assertEquals(EffectMixer.MAX_BRIGHT.toFloat(), out.brightMul, 1e-5f)
        assertEquals(EffectMixer.MAX_WARP_MUL, out.warpMul, 1e-6)

        // Subtle vs Medium scaling on ZOOM alone
        val zoomMap = EffectMap.parse("bass=zoom:1")
        val subtle = mixer.update(zoomMap, sources(EffectMap.Source.BASS to 1.0), 0.02, false).scale
        val medium = mixer.update(EffectMap.parse("bass=zoom:2"), sources(EffectMap.Source.BASS to 1.0), 0.02, false).scale
        assertEquals(1.0 - 0.08 * 0.35, subtle.toDouble(), 1e-5)
        assertEquals(1.0 - 0.08 * 0.70, medium.toDouble(), 1e-5)
    }

    @Test
    fun flashLimiterAllowsAtMostThreePerSecond() {
        val mixer = EffectMixer()
        val map = EffectMap.parse("hats=flash:3")
        var flashCount = 0
        var prevAdd = 0f
        // 1.0 second of 8 Hz hi-hat hits (every 0.125 s at 50 Hz = 50 steps)
        for (i in 0 until 50) {
            val hit = if (i % 6 == 0) 1.0 else 0.0
            val out = mixer.update(map, sources(EffectMap.Source.HATS to hit), 0.02, false)
            if (out.add[0] > 0.01f && prevAdd <= 0.01f) flashCount++
            prevAdd = out.add[0]
            assertTrue("flash <= 0.35", out.add[0] <= EffectMixer.MAX_FLASH_SUM.toFloat() + 1e-6f)
        }
        assertTrue("expected <= 3 flashes in 1 s, got $flashCount", flashCount <= 3)
        assertTrue("expected at least 2 flashes in 1 s, got $flashCount", flashCount >= 2)
    }

    @Test
    fun reduceMotionDisablesFlashShakeJumpAndTilt() {
        val mixer = EffectMixer()
        val map = EffectMap.parse("kick=jump:3;snare=flash:3;hats=shake:3;drop=tilt:3;bass=zoom:2;mids=glow:2")
        val vals = sources(
            EffectMap.Source.KICK to 1.0,
            EffectMap.Source.SNARE to 1.0,
            EffectMap.Source.HATS to 1.0,
            EffectMap.Source.DROP to 1.0,
            EffectMap.Source.BASS to 1.0,
            EffectMap.Source.MIDS to 1.0
        )
        val out = mixer.update(map, vals, 0.02, reduceMotion = true)
        assertTrue(out.active)
        assertEquals(0f, out.add[0], 1e-6f)   // Flash off
        assertEquals(0f, out.offX, 1e-6f)     // Shake off
        assertEquals(0f, out.offY, 1e-6f)     // Shake off
        assertEquals(0f, out.rotRad, 1e-6f)   // Tilt off
        // Zoom-only scale (Jump is off)
        assertEquals(1.0 - 0.08 * 0.70, out.scale.toDouble(), 1e-5)
        // Glow stays on
        assertEquals(1.0 + 1.0 * 0.70, out.glowMul.toDouble(), 1e-5)
    }

    @Test
    fun colorMatrixPreservesNeutralGreyForHueAndSaturation() {
        val mixer = EffectMixer()
        val map = EffectMap.parse("mids=color_shift:3;highs=color_strength:3")
        val out = mixer.update(map, sources(EffectMap.Source.MIDS to 0.8, EffectMap.Source.HIGHS to 0.8), 0.02, false)
        val rgb = DoubleArray(3)
        EffectMixer.applyColor(0.5, 0.5, 0.5, out, rgb)
        assertEquals(0.5, rgb[0], 1e-5)
        assertEquals(0.5, rgb[1], 1e-5)
        assertEquals(0.5, rgb[2], 1e-5)
    }

    @Test
    fun contrastPivotHoldsAtZeroPointThree() {
        val mixer = EffectMixer()
        val map = EffectMap.parse("energy=contrast:2")
        val out = mixer.update(map, sources(EffectMap.Source.ENERGY to 1.0), 0.02, false)
        val rgb = DoubleArray(3)
        EffectMixer.applyColor(0.3, 0.3, 0.3, out, rgb)
        assertEquals(0.3, rgb[0], 1e-5)
        assertEquals(0.3, rgb[1], 1e-5)
        assertEquals(0.3, rgb[2], 1e-5)

        // Brighter than pivot moves higher
        EffectMixer.applyColor(0.8, 0.8, 0.8, out, rgb)
        assertTrue(rgb[0] > 0.8)
    }

    @Test
    fun warmCoolIsNeutralAtHalf() {
        val mixer = EffectMixer()
        val map = EffectMap.parse("energy=warm_cool:3")
        val out = mixer.update(map, sources(EffectMap.Source.ENERGY to 0.5), 0.02, false)
        val rgb = DoubleArray(3)
        EffectMixer.applyColor(0.4, 0.5, 0.6, out, rgb)
        assertEquals(0.4, rgb[0], 1e-5)
        assertEquals(0.5, rgb[1], 1e-5)
        assertEquals(0.6, rgb[2], 1e-5)

        // At 1.0 -> warmer (R up, B down)
        val warm = mixer.update(map, sources(EffectMap.Source.ENERGY to 1.0), 0.02, false)
        EffectMixer.applyColor(0.5, 0.5, 0.5, warm, rgb)
        assertTrue(rgb[0] > rgb[2])
    }

    @Test
    fun tiltAndLeftRightAlternateSignPerHit() {
        val mixer = EffectMixer()
        val map = EffectMap.parse("kick=tilt:2;snare=left_right:2")
        val out1 = mixer.update(map, sources(EffectMap.Source.KICK to 1.0, EffectMap.Source.SNARE to 1.0), 0.02, false)
        val rot1 = out1.rotRad
        val off1 = out1.offX
        assertTrue(abs(rot1) > 0.01f)
        assertTrue(abs(off1) > 0.01f)

        // Return to 0 between hits
        mixer.update(map, sources(), 0.02, false)
        val out2 = mixer.update(map, sources(EffectMap.Source.KICK to 1.0, EffectMap.Source.SNARE to 1.0), 0.02, false)
        assertEquals(-rot1, out2.rotRad, 1e-5f)
        assertEquals(-off1, out2.offX, 1e-5f)
    }

    @Test
    fun swayAndDriftScaleWithTempo() {
        assertEquals(1.0, EffectMixer.tempoScaleFor(0.0), 1e-6)
        assertEquals(1.0, EffectMixer.tempoScaleFor(120.0), 1e-6)
        assertEquals(0.5, EffectMixer.tempoScaleFor(60.0), 1e-6)
        assertEquals(1.5, EffectMixer.tempoScaleFor(180.0), 1e-6)
        assertEquals(1.8, EffectMixer.tempoScaleFor(300.0), 1e-6)

        val map = EffectMap.parse("bass=sway:2")
        val slow = EffectMixer()
        val fast = EffectMixer()
        var slowRot = 0f
        var fastRot = 0f
        // Advance 0.3 s at 50 Hz -> at 60 BPM sway moves half as far along sin() as at 180 BPM
        for (i in 0 until 15) {
            slowRot = slow.update(map, sources(EffectMap.Source.BASS to 1.0), 0.02, false, bpm = 60.0).rotRad
            fastRot = fast.update(map, sources(EffectMap.Source.BASS to 1.0), 0.02, false, bpm = 180.0).rotRad
        }
        assertTrue("expected faster tempo to advance sway further ($fastRot vs $slowRot)", abs(fastRot) > abs(slowRot))
    }

    @Test
    fun phaseDEffectsRespectAssignmentAndReduceMotion() {
        val mixer = EffectMixer()
        val baseMap = EffectMap.parse("kick=jump:2;bass=zoom:2")
        val baseOut = mixer.update(baseMap, sources(EffectMap.Source.KICK to 1.0, EffectMap.Source.BASS to 1.0), 0.02, false)
        assertFalse("phaseDActive should stay false when only Phase B effects are assigned", baseOut.phaseDActive)

        val dMixer = EffectMixer()
        val dMap = EffectMap.parse("kick=ring:2;snare=scatter:2;hats=sparkle:2;bass=fog:2;mids=rays:2")
        val vals = sources(
            EffectMap.Source.KICK to 1.0,
            EffectMap.Source.SNARE to 1.0,
            EffectMap.Source.HATS to 0.8,
            EffectMap.Source.BASS to 0.7,
            EffectMap.Source.MIDS to 0.6
        )
        val out = dMixer.update(dMap, vals, 0.02, reduceMotion = false)
        assertTrue(out.phaseDActive)
        assertTrue(out.ringAlpha > 0f)
        assertTrue(out.scatter > 0f)
        assertTrue(out.sparkle > 0f)
        assertTrue(out.fog > 0f)
        assertTrue(out.rays > 0f)

        // reduceMotion disables Ring and Scatter, keeping Sparkle / Fog / Rays
        val reducedMixer = EffectMixer()
        val rOut = reducedMixer.update(dMap, vals, 0.02, reduceMotion = true)
        assertEquals(0f, rOut.ringAlpha, 1e-6f)
        assertEquals(0f, rOut.scatter, 1e-6f)
        assertTrue(rOut.sparkle > 0f)
        assertTrue(rOut.fog > 0f)
        assertTrue(rOut.rays > 0f)
    }
}
