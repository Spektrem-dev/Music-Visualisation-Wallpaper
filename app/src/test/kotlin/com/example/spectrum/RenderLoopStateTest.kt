package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderLoopStateTest {

    private fun advanceQuiet(
        state: RenderLoopState,
        seconds: Double,
        stepSec: Double = 0.1,
        pcmActive: Boolean = false,
        callbackRegistered: Boolean = true,
        isMusicActive: () -> Boolean = { false },
    ): RenderLoopState.StepResult {
        var nowNs = 1_000_000_000L
        var remaining = seconds
        var last = state.step(nowNs, 0.0, false, false, null, pcmActive, callbackRegistered, isMusicActive)
        while (remaining > 1e-6) {
            val dt = minOf(stepSec, remaining)
            nowNs += (dt * 1_000_000_000.0).toLong()
            last = state.step(nowNs, dt, false, false, null, pcmActive, callbackRegistered, isMusicActive)
            remaining -= dt
        }
        return last
    }

    @Test fun restsAfter30sReleasesCaptureAndKeepsDrawing() {
        val state = RenderLoopState(TuningStore.DEFAULTS)
        state.onShown()
        state.idle = true

        val active = advanceQuiet(state, 29.0)
        assertEquals(RestGovernor.Stage.ACTIVE, state.governor.stage)
        assertTrue(state.captureOn)
        assertFalse(active.releaseCapture)
        assertTrue(active.drawWanted)

        val resting = state.step(40_000_000_000L, 2.0, false, false, null, false, true) { false }
        assertEquals(RestGovernor.Stage.RESTING, state.governor.stage)
        assertTrue(resting.releaseCapture)
        assertFalse(state.captureOn)
        assertTrue(resting.drawWanted)
    }

    @Test fun sleepsAfter5MinStopsDrawing() {
        val state = RenderLoopState(TuningStore.DEFAULTS)
        state.onShown()
        state.idle = true

        val sleeping = advanceQuiet(state, 301.0)
        assertEquals(RestGovernor.Stage.SLEEPING, state.governor.stage)
        assertFalse(state.captureOn)
        assertFalse(sleeping.drawWanted)
    }

    @Test fun pokeWhileSleepingDrawsTemporarilyWithoutRestartingCapture() {
        val state = RenderLoopState(TuningStore.DEFAULTS)
        state.onShown()
        state.idle = true
        advanceQuiet(state, 305.0)
        assertEquals(RestGovernor.Stage.SLEEPING, state.governor.stage)
        assertFalse(state.captureOn)

        val poked = state.step(400_000_000_000L, 0.1, pokeRequested = true, musicWakeRequested = false, null, false, true) { false }
        assertTrue(poked.drawWanted)
        assertTrue(poked.resetIdlePacing)
        assertFalse(poked.startCapture)
        assertFalse(state.captureOn)

        val after = state.step(404_000_000_000L, 4.0, false, false, null, false, true) { false }
        assertFalse(after.drawWanted)
        assertFalse(state.captureOn)
    }

    @Test fun musicWakeRestartsCaptureFromResting() {
        val state = RenderLoopState(TuningStore.DEFAULTS)
        state.onShown()
        state.idle = true
        advanceQuiet(state, 35.0)
        assertEquals(RestGovernor.Stage.RESTING, state.governor.stage)
        assertFalse(state.captureOn)

        val woke = state.step(50_000_000_000L, 0.1, false, musicWakeRequested = true, null, false, true) { false }
        assertEquals(RestGovernor.Stage.ACTIVE, state.governor.stage)
        assertTrue(woke.startCapture)
        assertTrue(woke.drawWanted)
        assertTrue(woke.resetIdlePacing)
        assertTrue(state.captureOn)
    }

    @Test fun pcm16ActiveReleasesVisualizerAndRestartsOnFallback() {
        val state = RenderLoopState(TuningStore.DEFAULTS)
        state.onShown()
        assertTrue(state.visualizerActive)

        // Enabling 16-bit PCM releases Visualizer(0) while keeping captureOn = true
        val toPcm = state.step(1_000_000_000L, 0.016, false, false, null, pcmActive = true, callbackRegistered = true) { false }
        assertTrue(toPcm.releaseCapture)
        assertFalse(toPcm.startCapture)
        assertTrue(state.captureOn)
        assertFalse(state.visualizerActive)

        // Stopping 16-bit PCM seamlessly restarts Visualizer(0)
        val backToViz = state.step(2_000_000_000L, 0.016, false, false, null, pcmActive = false, callbackRegistered = true) { false }
        assertTrue(backToViz.startCapture)
        assertFalse(backToViz.releaseCapture)
        assertTrue(state.visualizerActive)
    }

    @Test fun configReloadUpdatesConfigAndPokesDisplay() {
        val state = RenderLoopState(TuningStore.DEFAULTS)
        state.onShown()

        val same = state.step(1_000_000_000L, 0.016, false, false, TuningStore.DEFAULTS, false, true) { false }
        assertFalse(same.configChanged)

        val tweaked = TuningStore.DEFAULTS.copy(
            style = SpectrumStyle.WAVEFORM,
            theme = SpectrumTheme.MINT,
            barCount = 64,
        )
        val updated = state.step(2_000_000_000L, 0.016, false, false, tweaked, false, true) { false }
        assertTrue(updated.configChanged)
        assertTrue(updated.resetIdlePacing)
        assertEquals(SpectrumStyle.WAVEFORM, state.config.style)
        assertEquals(SpectrumTheme.MINT, state.config.theme)
        assertEquals(64, state.config.barCount)
    }

    @Test fun hiddenAndShownResetCaptureAndWakeGovernor() {
        val state = RenderLoopState(TuningStore.DEFAULTS)
        state.onShown()
        state.idle = true
        advanceQuiet(state, 310.0)
        assertEquals(RestGovernor.Stage.SLEEPING, state.governor.stage)

        state.onHidden()
        assertFalse(state.captureOn)
        assertFalse(state.visualizerActive)

        state.onShown()
        assertTrue(state.captureOn)
        assertTrue(state.visualizerActive)
        assertEquals(RestGovernor.Stage.ACTIVE, state.governor.stage)
        assertEquals(0L, state.musicPollNs)
    }
}
