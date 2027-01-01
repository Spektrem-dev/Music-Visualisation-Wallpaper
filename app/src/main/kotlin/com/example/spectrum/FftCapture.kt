package com.example.spectrum

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.SystemClock

/**
 * Wrapper around android.media.audiofx.Visualizer on the global output mix (session 0),
 * like the original AudioCapture, but it never throws: every failure becomes "no data"
 * (the wallpaper then shows its idle ribbon) and creation is retried every few seconds.
 */
class FftCapture(
    private val context: Context,
    private val desiredSize: Int = Spectrum.CAPTURE_SIZE
) {
    private var viz: Visualizer? = null
    private var raw = ByteArray(desiredSize)
    private var lastValidMs = 0L
    private var hasSeenSignal = false
    private var nextRetryMs = 0L

    /** Sampling rate of the captured mix in Hz (44100 until known). */
    @Volatile var samplingRateHz: Int = 44100
        private set

    /** Human readable state, shown by the setup screen. */
    @Volatile var status: String = "not started"
        private set

    fun start() {
        nextRetryMs = 0L
        tryCreate()
    }

    private fun tryCreate(): Boolean {
        release()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status = "RECORD_AUDIO permission not granted"
            return false
        }
        return try {
            val v = Visualizer(0)
            val range = Visualizer.getCaptureSizeRange()
            val size = desiredSize.coerceIn(range[0], range[1])
            v.setEnabled(false)
            v.setCaptureSize(size)
            v.setEnabled(true)
            raw = ByteArray(size)
            val milliHz = v.getSamplingRate()
            samplingRateHz = if (milliHz > 0) milliHz / 1000 else 44100
            viz = v
            hasSeenSignal = false
            lastValidMs = 0L
            status = "capturing (FFT size $size)"
            true
        } catch (t: Throwable) {
            status = "Visualizer(0) failed: ${t.javaClass.simpleName}: ${t.message}"
            false
        }
    }

    /**
     * Latest FFT bytes, or null when there is no usable audio (error, or silence for longer than
     * [Spectrum.SILENCE_TIMEOUT_MS]). The returned array is reused, consume it immediately.
     */
    fun poll(): ByteArray? {
        val now = SystemClock.elapsedRealtime()
        val v = viz
        if (v == null) {
            if (now >= nextRetryMs) {
                nextRetryMs = now + 3000L
                tryCreate()
            }
            return null
        }
        val result = try {
            v.getFft(raw)
        } catch (e: Exception) {
            Visualizer.ERROR
        }
        if (result == Visualizer.ERROR_DEAD_OBJECT) {
            release()
            return null
        }
        if (result != Visualizer.SUCCESS) return null
        var allZero = true
        for (b in raw) {
            if (b.toInt() != 0) { allZero = false; break }
        }
        if (allZero) {
            return if (hasSeenSignal && now - lastValidMs <= Spectrum.SILENCE_TIMEOUT_MS) raw else null
        }
        hasSeenSignal = true
        lastValidMs = now
        return raw
    }

    fun release() {
        val v = viz ?: return
        viz = null
        hasSeenSignal = false
        try { v.setEnabled(false) } catch (ignored: Exception) {}
        try { v.release() } catch (ignored: Exception) {}
    }
}
