package com.example

import com.example.recorder.resampleSpeech
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class SpeechResamplerTest {
    private fun pcm(rate: Int, frequency: Double) = ByteArray(rate * 2).also { bytes ->
        repeat(rate) { i ->
            val value = (sin(2 * PI * frequency * i / rate) * 20000).toInt()
            bytes[i * 2] = value.toByte(); bytes[i * 2 + 1] = (value shr 8).toByte()
        }
    }
    @Test fun rationalFilterPreservesSpeechAndRejectsAliasing() {
        for (rate in listOf(8000, 44100, 48000)) {
            val output = resampleSpeech(pcm(rate, 1000.0), rate)
            assertEquals(16000, output.size)
            val error = (100 until 15900).map { i -> abs(output[i] - sin(2 * PI * 1000 * i / 16000) * 20000 / 32768) }.average()
            assertTrue("Speech distortion at $rate: $error", error < .006)
        }
        val aliased = resampleSpeech(pcm(44100, 14000.0), 44100)
        assertTrue(aliased.sliceArray(100 until 15900).map { abs(it) }.average() < .01)
    }
    @Test fun emptyAndNativeRateAudioAreHandledWithoutInventingSamples() {
        assertEquals(0, resampleSpeech(byteArrayOf(), 44100).size)
        assertArrayEquals(floatArrayOf(-1f, 0f, 32767f / 32768f),
            resampleSpeech(byteArrayOf(0, -128, 0, 0, -1, 127), 16000), 0f)
    }
}
