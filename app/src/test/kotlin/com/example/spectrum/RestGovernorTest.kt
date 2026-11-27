package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RestGovernorTest {

    private fun quiet(g: RestGovernor, seconds: Double) {
        var t = 0.0
        while (t < seconds) { g.update(0.1, false); t += 0.1 }
    }

    @Test fun startsActiveAtFullRate() {
        val g = RestGovernor()
        assertEquals(RestGovernor.Stage.ACTIVE, g.stage)
        assertTrue(g.captureWanted && g.drawWanted && !g.shouldAskIfMusicPlays)
        assertEquals(60, g.fpsLimit(60))
        assertEquals(0, g.fpsLimit(0))                                   // 0 = unlimited stays unlimited
    }

    @Test fun musicKeepsItActive() {
        val g = RestGovernor()
        repeat(2000) { g.update(0.1, true) }                             // 200 s of music
        assertEquals(RestGovernor.Stage.ACTIVE, g.stage)
        assertEquals(0.0, g.quietSec, 1e-9)
    }

    @Test fun restsAfterThirtySecondsOfQuiet() {
        val g = RestGovernor()
        quiet(g, 29.0)
        assertEquals(RestGovernor.Stage.ACTIVE, g.stage)
        quiet(g, 2.0)
        assertEquals(RestGovernor.Stage.RESTING, g.stage)
        assertTrue(!g.captureWanted && g.drawWanted && g.shouldAskIfMusicPlays)
        assertEquals(15, g.fpsLimit(60))
        assertEquals(15, g.fpsLimit(30))
        assertEquals(15, g.fpsLimit(0))                                  // unlimited becomes 15 while resting
        assertEquals(10, g.fpsLimit(10))                                 // never raises a lower rate
    }

    @Test fun sleepsAfterFiveMinutesOfQuiet() {
        val g = RestGovernor()
        quiet(g, 299.0)
        assertEquals(RestGovernor.Stage.RESTING, g.stage)
        quiet(g, 2.0)
        assertEquals(RestGovernor.Stage.SLEEPING, g.stage)
        assertTrue(!g.drawWanted && !g.captureWanted && g.shouldAskIfMusicPlays)
    }

    @Test fun musicOrWakeStartsAgain() {
        val g = RestGovernor()
        quiet(g, 400.0)
        assertEquals(RestGovernor.Stage.SLEEPING, g.stage)
        g.wake()
        assertEquals(RestGovernor.Stage.ACTIVE, g.stage)
        assertTrue(g.captureWanted && g.drawWanted)
        quiet(g, 400.0)
        g.update(0.1, true)
        assertEquals(RestGovernor.Stage.ACTIVE, g.stage)
    }

    @Test fun pokeDrawsForAFewSecondsWithoutListening() {
        val g = RestGovernor()
        quiet(g, 400.0)
        assertTrue(!g.drawWanted)
        g.poke()
        assertTrue(g.drawWanted)
        assertTrue(!g.captureWanted)
        assertEquals(30, g.fpsLimit(0))
        quiet(g, 2.0)
        assertTrue(g.drawWanted)
        quiet(g, 2.0)
        assertTrue(!g.drawWanted)                                        // asleep again after 3 s
        assertEquals(RestGovernor.Stage.SLEEPING, g.stage)
    }

    @Test fun badTimeStepsAreIgnored() {
        val g = RestGovernor()
        g.update(-1.0, false); g.update(Double.NaN, false); g.update(0.0, false)
        assertEquals(0.0, g.quietSec, 1e-9)
    }
}
