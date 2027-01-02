package com.example.spectrum.shizuku

/**
 * Stateful frame-aligned little-endian stereo 16-bit PCM decoder for byte streams read from a
 * [android.os.ParcelFileDescriptor] pipe.
 *
 * Pipes can split reads at arbitrary byte boundaries (including odd offsets). This decoder keeps
 * up to 3 trailing bytes between calls so stereo L/R sample alignment is never corrupted.
 */
class Pcm16PipeDecoder {
    private val carry = ByteArray(4)
    private var carryLen = 0

    /**
     * Decodes [length] bytes from [input] into [outShorts], returning the number of complete
     * interleaved stereo [Short] samples written (always even, representing L/R pairs).
     */
    fun decode(input: ByteArray, length: Int, outShorts: ShortArray): Int {
        if (length <= 0) return 0
        var srcIdx = 0
        var shortIdx = 0
        val maxShorts = outShorts.size and 1.inv() // always keep stereo L/R pairs

        // Finish any partial 4-byte stereo frame left over from the previous read
        if (carryLen > 0) {
            val need = 4 - carryLen
            val take = minOf(need, length)
            System.arraycopy(input, 0, carry, carryLen, take)
            carryLen += take
            srcIdx += take
            if (carryLen == 4 && shortIdx + 1 < maxShorts) {
                outShorts[shortIdx++] = leShort(carry[0], carry[1])
                outShorts[shortIdx++] = leShort(carry[2], carry[3])
                carryLen = 0
            } else if (carryLen < 4) {
                return 0
            }
        }

        // Decode all complete 4-byte stereo frames directly
        while (srcIdx + 3 < length && shortIdx + 1 < maxShorts) {
            outShorts[shortIdx++] = leShort(input[srcIdx], input[srcIdx + 1])
            outShorts[shortIdx++] = leShort(input[srcIdx + 2], input[srcIdx + 3])
            srcIdx += 4
        }

        // Stash 1..3 leftover bytes for the next chunk
        val rem = length - srcIdx
        if (rem in 1..3) {
            System.arraycopy(input, srcIdx, carry, 0, rem)
            carryLen = rem
        }
        return shortIdx
    }

    fun reset() {
        carryLen = 0
    }

    private fun leShort(lo: Byte, hi: Byte): Short =
        (((hi.toInt() and 0xFF) shl 8) or (lo.toInt() and 0xFF)).toShort()
}
