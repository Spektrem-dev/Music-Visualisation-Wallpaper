package com.example.spectrum.shizuku

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Pcm16PipeDecoderTest {

    @Test
    fun decodesAlignedStereoFrames() {
        val decoder = Pcm16PipeDecoder()
        // Frame 0: L = 1000 (0x03E8), R = -1000 (0xFC18)
        // Frame 1: L = 32767 (0x7FFF), R = -32768 (0x8000)
        val bytes = byteArrayOf(
            0xE8.toByte(), 0x03, 0x18, 0xFC.toByte(),
            0xFF.toByte(), 0x7F, 0x00, 0x80.toByte(),
        )
        val out = ShortArray(8)
        val count = decoder.decode(bytes, bytes.size, out)
        assertEquals(4, count)
        assertArrayEquals(shortArrayOf(1000, -1000, 32767, -32768), out.copyOf(count))
    }

    @Test
    fun preservesAlignmentAcrossOddChunkSplits() {
        val decoder = Pcm16PipeDecoder()
        val full = byteArrayOf(
            0x01, 0x02, 0x03, 0x04, // L=0x0201 (513), R=0x0403 (1027)
            0xFF.toByte(), 0xFF.toByte(), 0x00, 0x01, // L=-1, R=256
        )
        val collected = mutableListOf<Short>()
        val out = ShortArray(16)
        val chunks = listOf(1, 2, 2, 3) // sums to 8 bytes with odd splits
        var pos = 0
        for (size in chunks) {
            val slice = full.copyOfRange(pos, pos + size)
            pos += size
            val n = decoder.decode(slice, slice.size, out)
            for (i in 0 until n) collected.add(out[i])
        }
        assertEquals(listOf<Short>(513, 1027, -1, 256), collected)
    }

    @Test
    fun resetDropsPartialCarryBytes() {
        val decoder = Pcm16PipeDecoder()
        val out = ShortArray(8)
        assertEquals(0, decoder.decode(byteArrayOf(0xAA.toByte()), 1, out))
        decoder.reset()
        val aligned = byteArrayOf(0x10, 0x00, 0x20, 0x00)
        assertEquals(2, decoder.decode(aligned, aligned.size, out))
        assertArrayEquals(shortArrayOf(0x0010, 0x0020), out.copyOf(2))
    }
}
