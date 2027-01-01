package com.example.spectrum

import com.example.spectrum.aurora.model.AURORA_FFT_SIZE

/**
 * Holds back the captured waveform by a set time so the picture lands with the sound you hear. The capture taps the
 * sound before it leaves the phone: the speaker or earbuds play it a little later (wireless earbuds 100 to 300 ms),
 * so without a delay the picture is early. Pure Kotlin, no Android classes.
 *
 * Every frame [push] the newest waveform with its time; [get] returns the newest waveform that is at least the
 * delay old (or the oldest one stored if nothing is that old yet, for example right after a start).
 */
class WaveDelay(private val capacity: Int = 96, private val size: Int = AURORA_FFT_SIZE) {
    private val data = Array(capacity) { ByteArray(size) }
    private val times = LongArray(capacity)
    private var head = 0
    private var count = 0

    fun clear() { head = 0; count = 0 }

    fun push(nowNs: Long, wave: ByteArray) {
        System.arraycopy(wave, 0, data[head], 0, minOf(size, wave.size))
        if (wave.size < size) java.util.Arrays.fill(data[head], wave.size, size, 0x80.toByte())
        times[head] = nowNs
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    /** Copies the wave for time [targetNs] into [out]; false when nothing is stored. */
    fun get(targetNs: Long, out: ByteArray): Boolean {
        if (count == 0) return false
        var pick = (head - count + capacity) % capacity            // the oldest, used if nothing is old enough
        for (k in 1..count) {
            val idx = (head - k + capacity) % capacity
            if (times[idx] <= targetNs) { pick = idx; break }
        }
        System.arraycopy(data[pick], 0, out, 0, minOf(size, out.size))
        return true
    }
}
