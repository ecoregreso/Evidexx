package com.example.recorder

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicBoolean
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

class AudioChunkRecorder(
    private val context: Context,
    private val sampleRate: Int = 44100,
    private val chunkDurationMs: Long = 5000L,
    private val onChunkReady: suspend (File, Long, Int) -> Unit,
    private val onAudioLevel: (Float, Float) -> Unit,
    private val onFailure: (Exception) -> Unit = {},
    private val shutdownTimeoutMs: Long = 40_000,
    private val captureDispatcher: CoroutineDispatcher = Dispatchers.IO
) : AudioCapture {
    @Volatile private var isRecording = false
    @Volatile private var recordingJob: Job? = null
    @Volatile private var resourcesReleased = true
    override val isTerminated get() = (recordingJob == null || recordingJob!!.isCompleted) && resourcesReleased
    private val stopMutex = Mutex()
    private var stopAttempted = false
    private var stopError: Exception? = null
    private var audioRecord: AudioRecord? = null
    @Volatile private var samplesAcquired = 0L
    private fun silenced(recorder: AudioRecord?) = android.os.Build.VERSION.SDK_INT >= 29 && runCatching { recorder?.activeRecordingConfiguration?.isClientSilenced == true }.getOrDefault(false)
    override val inputState get() = if (silenced(audioRecord)) "SILENCED_BY_ANDROID" else if(samplesAcquired==0L) "WAITING_SAMPLES" else "ACTIVE"
    override val mediaElapsedMs get() = samplesAcquired * 1000 / sampleRate
    @Volatile private var captureFailure: Exception? = null

    @SuppressLint("MissingPermission")
    override fun start(incidentId: String, scope: CoroutineScope) {
        check(recordingJob == null && resourcesReleased) { "Previous audio capture has not finished." }
        scope.coroutineContext.ensureActive()
        val bufferSize = max(AudioRecord.getMinBufferSize(sampleRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 8192)
        val recorder = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize)
        audioRecord = recorder
        resourcesReleased = false
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Microphone could not be initialized." }
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone did not start." }
        } catch (e: Exception) {
            try { recorder.release(); audioRecord = null; resourcesReleased = true }
            catch (releaseFailure: Exception) { e.addSuppressed(releaseFailure) }
            throw e
        }
        captureFailure = null
        isRecording = true
        val bodyStarted = AtomicBoolean(false)
        fun releaseMicrophone() {
            isRecording = false
            try { recorder.stop() } catch (_: Exception) {}
            try { recorder.release(); audioRecord = null; resourcesReleased = true }
            catch (e: Exception) { captureFailure = captureFailure ?: e }
        }
        recordingJob = scope.launch(captureDispatcher) {
            bodyStarted.set(true)
            try {
                var lastUnsilencedAt = android.os.SystemClock.elapsedRealtime()
                var lastSampleAt = android.os.SystemClock.elapsedRealtime()
                var index = 0
                val buffer = ShortArray(1024)
                val dir = File(context.filesDir, "vault/$incidentId")
                check(dir.mkdirs() || dir.isDirectory) { "Could not create evidence directory." }
                while (isRecording) {
                    CaptureRecovery.requireSpace(context.filesDir)
                    val file = File(dir, "audio_chunk_${index}.wav")
                    var bytesWritten = 0L
                    val targetBytes = sampleRate * 2L * chunkDurationMs / 1000
                    FileOutputStream(file).use { output ->
                        output.write(ByteArray(44))
                        while (isRecording && bytesWritten < targetBytes) {
                            val now = android.os.SystemClock.elapsedRealtime()
                            val silenced = silenced(recorder)
                            if (!silenced) lastUnsilencedAt=now
                            check(now-lastUnsilencedAt<3000) { "Android silenced the microphone for 3 seconds. Original media retained; check privacy switch and call audio routing." }
                            val samples = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                            if (samples < 0) error("Microphone read failed ($samples).")
                            if (samples == 0) {
                                check(android.os.SystemClock.elapsedRealtime() - lastSampleAt < 3000) { "No microphone samples for 3 seconds. Recording stopped; completed files are retained. Check microphone permission, privacy switch and call audio routing." }
                                delay(5)
                                continue
                            }
                            check(android.os.SystemClock.elapsedRealtime() - lastSampleAt < 3000) { "Microphone sampling gap exceeded 3 seconds. Partial original retained; review recovery evidence." }
                            lastSampleAt = android.os.SystemClock.elapsedRealtime()
                            samplesAcquired += samples
                            val rms = sqrt((0 until samples).sumOf { buffer[it].toDouble() * buffer[it] } / samples)
                            val db = if (rms > 0) (20 * log10(rms / 32767.0)).toFloat() else -80f
                            onAudioLevel(db, ((db + 60f) / 60f).coerceIn(0f, 1f))
                            val bytes = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
                            repeat(samples) { bytes.putShort(buffer[it]) }
                            output.write(bytes.array())
                            bytesWritten += samples * 2L
                        }
                        output.flush()
                        output.fd.sync()
                    }
                    if (bytesWritten > 0) {
                        writeWavHeader(file, bytesWritten)
                        onChunkReady(file, bytesWritten * 1000 / (sampleRate * 2L), index++)
                    } else {
                        check(file.delete()) { "Could not remove empty capture file." }
                    }
                }
            } catch (e: Exception) {
                captureFailure = e
            } finally {
                releaseMicrophone()
                captureFailure?.let(onFailure)
            }
        }.also { capture ->
            // DEFAULT coroutine start can be cancelled before its body/finally ever executes.
            capture.invokeOnCompletion { cause ->
                if (!bodyStarted.get()) {
                    captureFailure = IllegalStateException("Audio capture did not start; microphone released.", cause)
                    releaseMicrophone()
                    captureFailure?.let(onFailure)
                }
            }
        }
    }

    override suspend fun stop() {
        isRecording = false
        stopMutex.withLock {
            if (!stopAttempted) {
                stopAttempted = true
                try {
                    // A deadline cancels only this join, never the partial-WAV writer or its callback.
                    check(withTimeoutOrNull(shutdownTimeoutMs) { recordingJob?.join(); true } == true) {
                        "Audio shutdown unresolved; final media and microphone ownership are retained."
                    }
                    check(isTerminated) { "Microphone cleanup is unresolved." }
                    captureFailure?.let { throw it }
                } catch (e: Exception) { stopError = e }
            }
            stopError?.let { throw it }
        }
    }

    private fun writeWavHeader(file: File, pcmBytes: Long) {
        RandomAccessFile(file, "rw").use { out ->
            fun int(value: Int) { out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()) }
            fun short(value: Int) { out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value.toShort()).array()) }
            out.writeBytes("RIFF")
            int((pcmBytes + 36).toInt())
            out.writeBytes("WAVEfmt ")
            int(16)
            short(1)
            short(1)
            int(sampleRate)
            int(sampleRate * 2)
            short(2)
            short(16)
            out.writeBytes("data")
            int(pcmBytes.toInt())
            out.fd.sync()
        }
    }
}
