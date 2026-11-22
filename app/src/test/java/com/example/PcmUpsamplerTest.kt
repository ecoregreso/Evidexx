package com.example

import com.example.recorder.PcmUpsampler
import org.junit.Assert.*
import org.junit.Test

class PcmUpsamplerTest {
    private fun pcm(vararg values: Int) = values.flatMap { listOf(it.toByte(), (it shr 8).toByte()) }.toByteArray()
    @Test fun narrowbandSamplesInterpolateAndPreserveDuration() {
        val up = PcmUpsampler(8000)
        assertArrayEquals(pcm(0, 500, 1000, 1000), up.convert(pcm(0, 1000)) + up.finish())
    }
    @Test fun decoderBufferBoundariesDoNotAlterAudioOrTiming() {
        val all = PcmUpsampler(8000)
        val split = PcmUpsampler(8000)
        val expected = all.convert(pcm(-1000, 1000, -500, 500)) + all.finish()
        assertArrayEquals(expected, split.convert(pcm(-1000)) + split.convert(pcm(1000, -500)) + split.convert(pcm(500)) + split.finish())
    }
    @Test fun fractionalRateKeepsOneSecondAtExactlySixteenThousandSamples() {
        val up = PcmUpsampler(11025)
        assertEquals(32000, (up.convert(ByteArray(22050)) + up.finish()).size)
    }
}
