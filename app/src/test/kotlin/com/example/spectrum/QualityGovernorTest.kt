package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Test

class QualityGovernorTest {

    @Test
    fun holdsTargetQualityWhenFramesStayOnBudget() {
        val gov = QualityGovernor(initialQuality = 2)
        // 20 seconds of smooth 60 fps frames (16.7 ms)
        for (i in 0 until 1200) {
            val q = gov.update(enabled = true, desiredQuality = 2, targetFps = 60, frameMs = 16.7, dt = 1.0 / 60.0)
            assertEquals(2, q)
        }
    }

    @Test
    fun stepsDownUnderSustainedOverloadAndRecoversAfterCooldown() {
        val gov = QualityGovernor(initialQuality = 2)
        // Warmup 1.2 s with normal frames
        for (i in 0 until 72) {
            assertEquals(2, gov.update(true, 2, 60, 16.7, 1.0 / 60.0))
        }
        // Feed slow 26 ms frames (~38 fps) for 4 s -> should step 2 -> 1
        var q = 2
        for (i in 0 until 160) {
            q = gov.update(true, 2, 60, 26.0, 0.026)
        }
        assertEquals(1, q)

        // Continue slow frames for another 5 s -> should step 1 -> 0
        for (i in 0 until 200) {
            q = gov.update(true, 2, 60, 26.0, 0.026)
        }
        assertEquals(0, q)

        // Smooth 16.6 ms frames for 14 s -> recovers 0 -> 1 (one step at a time)
        for (i in 0 until 840) {
            q = gov.update(true, 2, 60, 16.6, 1.0 / 60.0)
        }
        assertEquals(1, q)

        // Another 14 s of smooth frames -> recovers 1 -> 2 (user ceiling)
        for (i in 0 until 840) {
            q = gov.update(true, 2, 60, 16.6, 1.0 / 60.0)
        }
        assertEquals(2, q)
    }

    @Test
    fun disabledImmediatelyRestoresDesiredQuality() {
        val gov = QualityGovernor(initialQuality = 2)
        for (i in 0 until 250) {
            gov.update(true, 2, 60, 28.0, 0.028)
        }
        assertEquals(1, gov.effectiveQuality)
        assertEquals(2, gov.update(enabled = false, desiredQuality = 2, targetFps = 60, frameMs = 28.0, dt = 0.028))
    }

    @Test
    fun ignoresHugePauseSpikesAndBriefGlitches() {
        val gov = QualityGovernor(initialQuality = 2)
        // Warmup
        for (i in 0 until 70) gov.update(true, 2, 60, 16.7, 1.0 / 60.0)
        // Huge 500 ms unlock stalls are ignored
        for (i in 0 until 10) {
            assertEquals(2, gov.update(true, 2, 60, 500.0, 0.1))
        }
        // Brief 1 s lag burst (< 3 s) does not step down
        for (i in 0 until 40) {
            assertEquals(2, gov.update(true, 2, 60, 25.0, 0.025))
        }
    }

    @Test
    fun scalesAt90FpsBudgetAndThermalThrottling() {
        val gov = QualityGovernor(initialQuality = 2)
        // Warmup at 90 fps (11.1 ms budget)
        for (i in 0 until 100) {
            assertEquals(2, gov.update(true, 2, 90, 11.1, 1.0 / 90.0))
        }
        // 16.7 ms frames at 90 fps (> 11.1 * 1.20 = 13.3 ms) for 4 s -> steps down to 1
        var q = 2
        for (i in 0 until 240) {
            q = gov.update(true, 2, 90, 16.7, 0.0167)
        }
        assertEquals(1, q)

        // Thermal throttling forces step down even when frame time is nominal
        for (i in 0 until 420) {
            q = gov.update(true, 2, 90, 11.1, 1.0 / 90.0, thermalThrottled = true)
        }
        assertEquals(0, q)
    }
}
