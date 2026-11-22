package com.example.recorder

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder

/** Streams the actual recorded audio, never opens a second microphone. */
class RecordedAudioDecoder {
    fun decode(file: File, format: (Int) -> Unit, pcm: (ByteArray, Int) -> Unit) {
        if (file.extension.equals("wav", true)) { decodeWav(file, format, pcm); return }
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val source = com.example.security.EvidenceFiles.dataSource(file)
        try {
            extractor.setDataSource(source)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("Recording has no audio track to transcribe.")
            val input = extractor.getTrackFormat(index)
            extractor.selectTrack(index)
            val decoder = MediaCodec.createDecoderByType(checkNotNull(input.getString(MediaFormat.KEY_MIME))).also { codec = it }
            decoder.configure(input, null, null, 0); decoder.start()
            var inputDone = false
            var outputDone = false
            var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            format(input.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            val info = MediaCodec.BufferInfo()
            var samples = 0L
            var progressAt = android.os.SystemClock.elapsedRealtime()
            while (!outputDone) {
                check(android.os.SystemClock.elapsedRealtime() - progressAt < 30000) { "Recorded audio decoder stalled." }
                if (!inputDone) {
                    val slot = decoder.dequeueInputBuffer(10_000)
                    if (slot >= 0) {
                        progressAt = android.os.SystemClock.elapsedRealtime()
                        val count = extractor.readSampleData(checkNotNull(decoder.getInputBuffer(slot)), 0)
                        if (count < 0) {
                            decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                        } else {
                            decoder.queueInputBuffer(slot, 0, count, extractor.sampleTime, 0); extractor.advance()
                        }
                    }
                }
                when (val slot = decoder.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val output = decoder.outputFormat
                        channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        check(!output.containsKey(MediaFormat.KEY_PCM_ENCODING) || output.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT) { "Unsupported decoded audio format." }
                        format(output.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                    }
                    else -> if (slot >= 0) {
                        if (info.size > 0) {
                            val buffer = checkNotNull(decoder.getOutputBuffer(slot)).order(ByteOrder.LITTLE_ENDIAN)
                            buffer.position(info.offset); buffer.limit(info.offset + info.size)
                            val frames = info.size / (2 * channels)
                            val mono = ByteArray(frames * 2)
                            repeat(frames) { frame ->
                                var sum = 0
                                repeat(channels) { sum += buffer.short.toInt() }
                                val value = (sum / channels).toShort().toInt()
                                mono[frame * 2] = value.toByte(); mono[frame * 2 + 1] = (value shr 8).toByte()
                            }
                            pcm(mono, mono.size); samples += frames
                        }
                        outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        decoder.releaseOutputBuffer(slot, false)
                        progressAt = android.os.SystemClock.elapsedRealtime()
                    }
                }
            }
            check(samples > 0) { "Recorded audio track decoded to no samples." }
        } finally { try { codec?.stop() } finally { codec?.release(); extractor.release(); source.close() } }
    }

    private fun decodeWav(file: File, format: (Int) -> Unit, pcm: (ByteArray, Int) -> Unit) {
        val data = com.example.security.EvidenceFiles.bytes(file)
        try {
            val input = java.nio.ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
            fun int() = Integer.reverseBytes(input.int)
            fun short() = java.lang.Short.reverseBytes(input.short).toInt()
            check(input.int == 0x52494646); int(); check(input.int == 0x57415645)
            var sampleRate=0;var foundData=false
            while(input.remaining()>=8) {
                val id=input.int;val size=int().toLong() and 0xffffffffL
                val end=input.position().toLong()+size
                check(end<=data.size) { "Incomplete recorded WAV." }
                if(id==0x666d7420) {
                    check(short()==1 && short()==1) { "Expected mono PCM WAV." }
                    sampleRate=int();int();short();check(short()==16)
                } else if(id==0x64617461) {
                    check(sampleRate>0 && size>0);format(sampleRate)
                    val bytes=ByteArray(8192)
                    while(input.position()<end) {
                        val count=minOf(bytes.size.toLong(),end-input.position()).toInt()
                        input.get(bytes,0,count);pcm(bytes,count)
                    }
                    foundData=true
                }
                input.position((end+(size and 1)).toInt())
            }
            check(foundData) { "WAV has no recorded audio." }
        } finally { data.fill(0) }
    }
}
