package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveDelayTest {

    private fun wave(v: Int, size: Int = 8) = ByteArray(size) { v.toByte() }
    private val ms = 1_000_000L

    @Test fun emptyHasNothing() {
        val d = WaveDelay(8, 8)
        assertTrue(!d.get(0L, ByteArray(8)))
    }

    @Test fun noDelayGivesTheNewest() {
        val d = WaveDelay(8, 8)
        for (i in 1..5) d.push(i * 17 * ms, wave(i))
        val out = ByteArray(8)
        assertTrue(d.get(5 * 17 * ms, out))
        assertEquals(5, out[0].toInt())
    }

    @Test fun delayGivesTheNewestThatIsOldEnough() {
        val d = WaveDelay(16, 8)
        for (i in 0 until 10) d.push(i * 20 * ms, wave(i))               // frames at 0, 20, 40 ... 180 ms
        val out = ByteArray(8)
        d.get(180 * ms - 100 * ms, out)                                  // 100 ms behind the newest (180 ms) = 80 ms
        assertEquals(4, out[0].toInt())                                  // the frame at 80 ms
        d.get(180 * ms - 110 * ms, out)                                  // 70 ms: between frames, take the one before
        assertEquals(3, out[0].toInt())
    }

    @Test fun nothingOldEnoughGivesTheOldest() {
        val d = WaveDelay(8, 8)
        for (i in 0 until 3) d.push(1000 * ms + i * 20 * ms, wave(i + 1))
        val out = ByteArray(8)
        d.get(0L, out)
        assertEquals(1, out[0].toInt())
    }

    @Test fun wrapsAroundWithoutLosingOrder() {
        val d = WaveDelay(8, 8)
        for (i in 0 until 100) d.push(i * 10 * ms, wave(i % 100))
        val out = ByteArray(8)
        d.get(99 * 10 * ms - 50 * ms, out)                               // 50 ms before the newest = frame 94
        assertEquals(94, out[0].toInt())
        d.get(0L, out)                                                   // older than anything kept: the oldest kept (frame 92)
        assertEquals(92, out[0].toInt())
    }

    @Test fun shortWavesArePaddedWithSilence() {
        val d = WaveDelay(4, 8)
        d.push(0L, ByteArray(3) { 5 })
        val out = ByteArray(8)
        d.get(0L, out)
        assertEquals(5, out[2].toInt())
        assertEquals(0x80.toByte(), out[5])
    }

    @Test fun clearForgetsEverything() {
        val d = WaveDelay(4, 8)
        d.push(0L, wave(1))
        d.clear()
        assertTrue(!d.get(0L, ByteArray(8)))
    }
}
