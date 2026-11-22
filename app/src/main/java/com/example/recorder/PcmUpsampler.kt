package com.example.recorder

import java.io.ByteArrayOutputStream

/** Continuous linear interpolation for narrowband PCM used only by ASR. Stored media is unchanged. */
class PcmUpsampler(private val inputRate: Int, private val outputRate: Int = 16000) {
    init { require(inputRate > 0 && outputRate >= inputRate) }
    private var index = -1L
    private var next = 0L
    private var previous = 0
    private fun ByteArrayOutputStream.sample(value: Int) { write(value and 255); write((value shr 8) and 255) }
    fun convert(bytes: ByteArray, count: Int = bytes.size): ByteArray {
        require(count in 0..bytes.size && count % 2 == 0)
        val out = ByteArrayOutputStream()
        for (offset in 0 until count step 2) {
            val current = ((bytes[offset].toInt() and 255) or (bytes[offset + 1].toInt() shl 8)).toShort().toInt()
            index++
            if (index == 0L) previous = current
            while (next <= index * outputRate) {
                val fraction = ((next - (index - 1) * outputRate).toDouble() / outputRate).coerceIn(0.0, 1.0)
                out.sample((previous + (current - previous) * fraction).toInt())
                next += inputRate
            }
            previous = current
        }
        return out.toByteArray()
    }
    fun finish(): ByteArray {
        val out = ByteArrayOutputStream()
        while (index >= 0 && next < (index + 1) * outputRate) { out.sample(previous); next += inputRate }
        return out.toByteArray()
    }
}
