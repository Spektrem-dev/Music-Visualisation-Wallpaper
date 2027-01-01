package com.example.spectrum

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.SystemClock
import com.example.spectrum.aurora.model.AURORA_FFT_SIZE

/**
 * Time-domain (waveform) capture of the output mix via Visualizer(0), 1024 samples when the device
 * allows it. Unsigned 8-bit samples, 128 = silence, exactly what Butterchurn reads from the web
 * AnalyserNode. Never throws: any failure means "no data" and creation is retried every 3 s.
 */
class WaveCapture(private val context: Context) {
    private var viz: Visualizer? = null
    private var raw = ByteArray(0)
    private var nextRetryMs = 0L

    @Volatile var samplingRateHz: Int = 44100
        private set
    @Volatile var status: String = "not started"
        private set

    /** Number of different waveforms delivered so far (a read that returns the same data again does not count). */
    @Volatile var updates: Long = 0
        private set

    /** True when the latest [poll] returned data that differs from the one before. */
    @Volatile var lastWasNew: Boolean = false
        private set
    private var prev = ByteArray(0)

    fun start() { nextRetryMs = 0L; tryCreate() }

    private fun tryCreate(): Boolean {
        release()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status = "RECORD_AUDIO permission not granted"
            return false
        }
        return try {
            val v = Visualizer(0)
            val range = Visualizer.getCaptureSizeRange()
            val size = AURORA_FFT_SIZE.coerceIn(range[0], range[1])
            v.setEnabled(false)
            v.setCaptureSize(size)
            // Keep SCALING_MODE_NORMALIZED (Android default): SCALING_MODE_AS_PLAYED attenuates the 8-bit
            // waveform by the device media volume, causing treble/clicks/quiet music to vanish below the
            // quantization floor at normal listening volumes (verified at 6/16 speaker volume on Nothing A142).
            v.setEnabled(true)
            raw = ByteArray(size)
            prev = ByteArray(size)
            val milliHz = v.getSamplingRate()
            samplingRateHz = if (milliHz > 0) milliHz / 1000 else 44100
            viz = v
            status = "capturing (waveform size $size, normalized)"
            true
        } catch (t: Throwable) {
            status = "Visualizer(0) failed: ${t.javaClass.simpleName}: ${t.message}"
            false
        }
    }

    /** Copies the latest waveform into [out] (missing samples = 128). Returns false when no capture. */
    fun poll(out: ByteArray): Boolean {
        val now = SystemClock.elapsedRealtime()
        val v = viz
        if (v == null) {
            if (now >= nextRetryMs) { nextRetryMs = now + 3000L; tryCreate() }
            return false
        }
        val result = try { v.getWaveForm(raw) } catch (e: Exception) { Visualizer.ERROR }
        if (result == Visualizer.ERROR_DEAD_OBJECT) { release(); return false }
        if (result != Visualizer.SUCCESS) return false
        var changed = false
        for (i in raw.indices) if (raw[i] != prev[i]) { changed = true; break }
        if (changed) { System.arraycopy(raw, 0, prev, 0, raw.size); updates++ }
        lastWasNew = changed
        java.util.Arrays.fill(out, 0x80.toByte())
        System.arraycopy(raw, 0, out, 0, minOf(raw.size, out.size))
        return true
    }

    fun release() {
        val v = viz ?: return
        viz = null
        try { v.setEnabled(false) } catch (ignored: Exception) {}
        try { v.release() } catch (ignored: Exception) {}
    }
}
