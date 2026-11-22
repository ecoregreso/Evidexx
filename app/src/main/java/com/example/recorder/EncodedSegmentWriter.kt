package com.example.recorder

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/** Cuts only on video keyframes. Encoders and microphone never restart at a cut. */
internal class EncodedSegmentWriter(
    private val directory: File,
    private val orientation: Int,
    private val onFile: suspend (File, Long, Int) -> Unit,
    private val segmentUs: Long = 5_000_000,
) {
    data class Sample(val video: Boolean, val bytes: ByteArray, val timeUs: Long, val flags: Int)
    private val formats = mutableMapOf<Boolean, MediaFormat>()
    private val pending = mutableListOf<Sample>()
    private val latest = mutableMapOf<Boolean, Long>()
    private var startUs: Long? = null
    private var boundary: Long? = null
    private var index = 0
    private var bufferedBytes = 0L

    fun format(video: Boolean, format: MediaFormat) { formats[video] = format }

    suspend fun sample(sample: Sample) {
        check(sample.timeUs >= 0) { "Invalid media timestamp." }
        pending.add(sample); bufferedBytes += sample.bytes.size
        check(bufferedBytes < 64 * 1024 * 1024) { "Evidence storage cannot keep up with capture." }
        latest[sample.video] = sample.timeUs
        if (startUs == null && pending.any { it.video } && pending.any { !it.video }) startUs = pending.minOf { it.timeUs }
        val start = startUs ?: return
        if (boundary == null && sample.video && sample.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0 && sample.timeUs - start >= segmentUs) boundary = sample.timeUs
        val cut = boundary ?: return
        if (formats.size == 2 && latest.values.size == 2 && latest.values.all { it >= cut }) {
            write(pending.filter { it.timeUs < cut }, start, cut)
            pending.removeAll { it.timeUs < cut }
            bufferedBytes = pending.sumOf { it.bytes.size.toLong() }
            startUs = cut; boundary = null
        }
    }

    suspend fun finish() {
        if (pending.isEmpty()) return
        val start = startUs ?: pending.minOf { it.timeUs }
        val last = pending.maxOf { it.timeUs }
        // The final encoded frame's duration is retained in the MP4 and timeline.
        val videoEnd = pending.filter { it.video }.maxOfOrNull { it.timeUs + 33_333 } ?: last
        val audioEnd = pending.filter { !it.video }.maxOfOrNull { it.timeUs + 1024L * 1_000_000 / 44100 } ?: last
        write(pending.toList(), start, maxOf(videoEnd, audioEnd))
        pending.clear(); bufferedBytes = 0
    }

    private suspend fun write(samples: List<Sample>, start: Long, end: Long) {
        check(formats.size == 2 && samples.any { it.video } && samples.any { !it.video }) { "Video segment is missing camera or microphone samples." }
        check(samples.first { it.video }.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) { "Video segment does not begin with a keyframe." }
        directory.mkdirs()
        CaptureRecovery.requireSpace(directory)
        val file = File(directory, "video_$index.mp4")
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            muxer.setOrientationHint(orientation)
            val videoTrack = muxer.addTrack(checkNotNull(formats[true]))
            val audioTrack = muxer.addTrack(checkNotNull(formats[false]))
            muxer.start()
            samples.sortedBy { it.timeUs }.forEach { s ->
                val info = MediaCodec.BufferInfo().apply { set(0, s.bytes.size, s.timeUs - start, s.flags) }
                muxer.writeSampleData(if (s.video) videoTrack else audioTrack, ByteBuffer.wrap(s.bytes), info)
            }
            muxer.stop()
        } finally { muxer.release() }
        RandomAccessFile(file, "rw").use { it.fd.sync() }
        validateVideoWithAudio(file)
        onFile(file, ((end - start) / 1000).coerceAtLeast(1), index++)
    }
}
