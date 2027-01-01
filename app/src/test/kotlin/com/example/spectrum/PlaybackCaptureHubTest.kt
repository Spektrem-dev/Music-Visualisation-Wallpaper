package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackCaptureHubTest {

    @Test
    fun inactiveByDefaultAndReturnsFalse() {
        PlaybackCaptureHub.markStopped()
        assertFalse(PlaybackCaptureHub.active)
        val out = FloatArray(1024)
        assertFalse(PlaybackCaptureHub.readLatestFloat(out))
    }

    @Test
    fun downmixesStereoPcm16ToMonoFloatRing() {
        PlaybackCaptureHub.markStarted(48000)
        try {
            assertTrue(PlaybackCaptureHub.active)
            assertEquals(48000, PlaybackCaptureHub.sampleRateHz)
            // Push 4 stereo frames: (L=+16384, R=-16384 -> 0), (L=+16384, R=+16384 -> +0.5), (-16384,-16384 -> -0.5), (0,0 -> 0)
            val pcm = shortArrayOf(16384, -16384, 16384, 16384, -16384, -16384, 0, 0)
            PlaybackCaptureHub.pushStereoPcm16(pcm, pcm.size)
            val out = FloatArray(4)
            assertTrue(PlaybackCaptureHub.readLatestFloat(out))
            assertTrue(PlaybackCaptureHub.lastWasNew)
            assertEquals(0.0f, out[0], 1e-4f)
            assertEquals(0.5f, out[1], 1e-4f)
            assertEquals(-0.5f, out[2], 1e-4f)
            assertEquals(0.0f, out[3], 1e-4f)

            // Re-reading without new data marks lastWasNew false
            assertTrue(PlaybackCaptureHub.readLatestFloat(out))
            assertFalse(PlaybackCaptureHub.lastWasNew)
        } finally {
            PlaybackCaptureHub.markStopped()
        }
    }
}
