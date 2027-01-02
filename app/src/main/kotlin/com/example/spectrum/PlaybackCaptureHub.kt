package com.example.spectrum

import kotlin.math.abs

/**
 * Process-local ring buffer populated by the optional [PlaybackCaptureService] (16-bit PCM downmixed to mono
 * floats in `-1.0..1.0`). When inactive, callers fall back seamlessly to the default 8-bit `Visualizer(0)`.
 */
object PlaybackCaptureHub {
    private const val RING_SIZE = 8192
    private val ring = FloatArray(RING_SIZE)
    private val lock = Any()
    private var writePos = 0
    private var filled = 0
    private var prevSample = 0f

    @Volatile var active: Boolean = false
        private set

    @Volatile var sampleRateHz: Int = 44100
        private set

    @Volatile var status: String = "off (using 8-bit Visualizer)"
        private set

    @Volatile var updates: Long = 0L
        private set

    @Volatile var lastWasNew: Boolean = false
        private set

    private var lastReadSeq = 0L

    @Volatile var stateListener: (() -> Unit)? = null

    fun markStarted(rateHz: Int, label: String = "capturing 16-bit PCM ($rateHz Hz)") {
        synchronized(lock) {
            ring.fill(0f)
            writePos = 0
            filled = 0
            prevSample = 0f
            lastReadSeq = 0L
            updates = 0L
            sampleRateHz = rateHz
            active = true
            status = label
        }
        stateListener?.invoke()
    }

    fun markStopped(reason: String = "off (using 8-bit Visualizer)") {
        synchronized(lock) {
            active = false
            lastWasNew = false
            status = reason
        }
        stateListener?.invoke()
    }

    /** Appends [count] stereo-interleaved 16-bit PCM samples as mono floats in `-1.0..1.0`. */
    fun pushStereoPcm16(pcm: ShortArray, count: Int) = synchronized(lock) {
        if (!active || count <= 1) return@synchronized
        var changed = false
        var i = 0
        while (i + 1 < count) {
            val mono = ((pcm[i].toInt() + pcm[i + 1].toInt()) * 0.5f) / 32768f
            ring[writePos] = mono
            writePos = (writePos + 1) and (RING_SIZE - 1)
            if (filled < RING_SIZE) filled++
            if (!changed && abs(mono - prevSample) > 0.0005f) {
                changed = true
                prevSample = mono
            }
            i += 2
        }
        if (changed) updates++
    }

    /** Reads the latest [out.size] mono floats (oldest -> newest). Returns false when capture is inactive. */
    fun readLatestFloat(out: FloatArray): Boolean = synchronized(lock) {
        if (!active || filled == 0) {
            lastWasNew = false
            return@synchronized false
        }
        val n = out.size
        val avail = minOf(n, filled)
        val pad = n - avail
        for (i in 0 until pad) out[i] = 0f
        var idx = (writePos - avail + RING_SIZE) and (RING_SIZE - 1)
        for (i in pad until n) {
            out[i] = ring[idx]
            idx = (idx + 1) and (RING_SIZE - 1)
        }
        val seq = updates
        lastWasNew = seq != lastReadSeq
        lastReadSeq = seq
        true
    }
}
