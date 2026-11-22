package com.example.recorder

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.camera2.*
import android.media.*
import android.os.Handler
import android.os.Build
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resumeWithException

/** Continuous camera + one microphone, encoded once and cut into independently playable MP4s. */
class VideoChunkRecorder(
    private val context: Context,
    private val onChunkReady: suspend (File, Long, Int) -> Unit,
    private val onProgress: (Long) -> Unit,
    private val onFailure: (Exception) -> Unit,
    private val onAudioLevel: (Float, Float) -> Unit = { _, _ -> }
) : AudioCapture {
    private val image = MutableStateFlow<Bitmap?>(null)
    val preview = image.asStateFlow()
    private val stopping = AtomicBoolean(false)
    @Volatile private var microphoneSilenced=false
    override val inputState get()=if(microphoneSilenced)"SILENCED_BY_ANDROID" else "ACTIVE"
    @Volatile private var job: Job? = null
    @Volatile private var resourcesReleased = true
    @Volatile private var cleanupThread: HandlerThread? = null
    @Volatile private var cleanupJob: Job? = null
    private val nativeFailure: (Exception) -> Unit = { error ->
        failure = failure ?: error
        stopping.set(true)
    }
    private val cameraOwnership = CallbackResourceOwner<CameraDevice>({ it.close() }, nativeFailure)
    private val sessionOwnership = CallbackResourceOwner<CameraCaptureSession>({ it.close() }, nativeFailure)
    private val stopMutex = Mutex()
    private var stopAttempted = false
    private var stopError: Exception? = null
    override val isTerminated get() = (job == null || job!!.isCompleted) && resourcesReleased &&
        cameraOwnership.isReleased && sessionOwnership.isReleased &&
        cleanupJob?.isCompleted != false && cleanupThread?.isAlive != true
    @Volatile private var failure: Exception? = null
    private sealed interface Output {
        data class Format(val video: Boolean, val value: MediaFormat) : Output
        data class Data(val value: EncodedSegmentWriter.Sample) : Output
    }

    @android.annotation.SuppressLint("MissingPermission")
    @Synchronized override fun start(incidentId: String, scope: CoroutineScope) {
        check(job == null) { "Previous video capture has not finished." }
        check(scope.isActive) { "Video capture scope has already stopped." }
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) { "Camera permission is required." }
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { "Microphone permission is required." }
        stopping.set(false); failure = null; resourcesReleased = false
        val bodyStarted = AtomicBoolean(false)
        job = scope.launch(Dispatchers.IO) {
            bodyStarted.set(true)
            var video: MediaCodec? = null; var audio: MediaCodec? = null; var microphone: AudioRecord? = null
            var inputSurface: Surface? = null; var reader: ImageReader? = null
            val thread = HandlerThread("EvidenceCamera").also { cleanupThread = it }
            try {
                thread.start()
                val handler = Handler(thread.looper)
                coroutineScope {
                    val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                    val cameraId = manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
                        ?: error("No rear camera is available.")
                    val characteristics = manager.getCameraCharacteristics(cameraId)
                    val sizes = checkNotNull(characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)).getOutputSizes(MediaCodec::class.java)
                    val size = sizes.firstOrNull { it.width == 1280 && it.height == 720 }
                        ?: sizes.filter { it.width <= 1280 }.maxByOrNull { it.width * it.height } ?: sizes.minBy { it.width * it.height }
                    val orientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
                    val v = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also { video = it }
                    val vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.width, size.height).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000); setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                        setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                    }
                    v.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    val surface = v.createInputSurface().also { inputSurface = it }; v.start()
                    val a = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also { audio = it }
                    a.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 1).apply {
                        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        setInteger(MediaFormat.KEY_BIT_RATE, 96000); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192)
                    }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); a.start()
                    val bufferSize = maxOf(8192, AudioRecord.getMinBufferSize(44100, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) * 4)
                    val mic = AudioRecord(MediaRecorder.AudioSource.MIC, 44100, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize).also { microphone = it }
                    check(mic.state == AudioRecord.STATE_INITIALIZED) { "Microphone could not be initialized." }
                    val previewSize = checkNotNull(characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)).getOutputSizes(ImageFormat.YUV_420_888)
                        .filter { it.width <= 640 }.maxByOrNull { it.width * it.height }
                    val previewReader = previewSize?.let { ImageReader.newInstance(it.width, it.height, ImageFormat.YUV_420_888, 2) }?.also { reader = it }
                    var lastPreview = 0L
                    previewReader?.setOnImageAvailableListener({ source ->
                        source.acquireLatestImage()?.use { frame ->
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastPreview > 200) { lastPreview = now; try { image.value = previewBitmap(frame, orientation) } catch (_: Exception) {} }
                        }
                    }, handler)
                    val device = withTimeout(15000) {
                        awaitCameraDevice(cameraOwnership, nativeFailure) { callback -> manager.openCamera(cameraId, callback, handler) }
                    }
                    val surfaces = listOfNotNull(surface, previewReader?.surface)
                    val captureSession = withTimeout(15000) {
                        awaitCameraSession(sessionOwnership) { callback ->
                            @Suppress("DEPRECATION")
                            device.createCaptureSession(surfaces, callback, handler)
                        }
                    }
                    val output = Channel<Output>(256)
                    val writer = EncodedSegmentWriter(File(context.filesDir, "vault/$incidentId"), orientation, onChunkReady)
                    val sink = launch {
                        for (event in output) when (event) {
                            is Output.Format -> writer.format(event.video, event.value)
                            is Output.Data -> writer.sample(event.value)
                        }
                        writer.finish()
                    }
                    val startedUs = SystemClock.elapsedRealtimeNanos() / 1000
                    val realTimeCamera = characteristics.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
                    suspend fun drain(codec: MediaCodec, isVideo: Boolean) {
                        val info = MediaCodec.BufferInfo(); var cameraOffset: Long? = null
                        while (currentCoroutineContext().isActive) {
                            when (val slot = codec.dequeueOutputBuffer(info, 10000)) {
                                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> output.send(Output.Format(isVideo, codec.outputFormat))
                                else -> if (slot >= 0) {
                                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                        val data = checkNotNull(codec.getOutputBuffer(slot)); data.position(info.offset); data.limit(info.offset + info.size)
                                        val bytes = ByteArray(info.size); data.get(bytes)
                                        if (isVideo && cameraOffset == null) cameraOffset = if (realTimeCamera) startedUs else info.presentationTimeUs - (SystemClock.elapsedRealtimeNanos() / 1000 - startedUs)
                                        val pts = (info.presentationTimeUs - if (isVideo) cameraOffset!! else startedUs).coerceAtLeast(0)
                                        output.send(Output.Data(EncodedSegmentWriter.Sample(isVideo, bytes, pts, info.flags)))
                                        if (isVideo) onProgress(pts / 1000)
                                    }
                                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                                    codec.releaseOutputBuffer(slot, false)
                                    if (end) break
                                }
                            }
                        }
                    }
                    val videoDrain = launch(Dispatchers.IO) { drain(v, true) }
                    val audioDrain = launch(Dispatchers.IO) { drain(a, false) }
                    mic.startRecording(); check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                    val audioStart = SystemClock.elapsedRealtimeNanos() / 1000
                    val feed = launch(Dispatchers.IO) {
                        var samples = 0L
                        var lastSampleAt = SystemClock.elapsedRealtimeNanos() / 1000
                        var lastUnsilencedAt=lastSampleAt
                        while (!stopping.get() && currentCoroutineContext().isActive) {
                            val now=SystemClock.elapsedRealtimeNanos()/1000
                            check(now-lastSampleAt<3_000_000) { "Microphone/encoder sampling stalled for 3 seconds. Original media retained for review." }
                            microphoneSilenced=Build.VERSION.SDK_INT>=29 && runCatching { mic.activeRecordingConfiguration?.isClientSilenced==true }.getOrDefault(false)
                            if(!microphoneSilenced)lastUnsilencedAt=now
                            check(now-lastUnsilencedAt<3_000_000) { "Android silenced the video microphone. Original media retained; check privacy and call routing." }
                            val slot = a.dequeueInputBuffer(10000)
                            if (slot < 0) continue
                            val buffer = checkNotNull(a.getInputBuffer(slot)); buffer.clear()
                            val bytes = ByteArray(minOf(buffer.remaining(), 4096))
                            var count = mic.read(bytes, 0, bytes.size, AudioRecord.READ_NON_BLOCKING)
                            while (count == 0 && !stopping.get()) {
                                check(SystemClock.elapsedRealtimeNanos() / 1000 - lastSampleAt < 3_000_000) { "No microphone samples for 3 seconds. Video stopped; original media is retained. Check permissions, privacy switch and audio routing." }
                                delay(5); count = mic.read(bytes, 0, bytes.size, AudioRecord.READ_NON_BLOCKING)
                            }
                            if (count == 0) { a.queueInputBuffer(slot, 0, 0, audioStart + samples * 1_000_000 / 44100, 0); break }
                            check(count > 0) { "Microphone stopped delivering audio ($count)." }
                            check(SystemClock.elapsedRealtimeNanos() / 1000 - lastSampleAt < 3_000_000) { "Microphone sampling gap exceeded 3 seconds. Original video retained for review." }
                            lastSampleAt = SystemClock.elapsedRealtimeNanos() / 1000
                            var sum = 0.0
                            for (i in 0 until count - 1 step 2) { val value = ((bytes[i].toInt() and 255) or (bytes[i + 1].toInt() shl 8)).toShort().toDouble(); sum += value * value }
                            val amplitude = (kotlin.math.sqrt(sum / (count / 2)) / 32768).toFloat()
                            onAudioLevel(20 * kotlin.math.log10(amplitude.coerceAtLeast(1e-6f)), amplitude)
                            buffer.put(bytes, 0, count)
                            a.queueInputBuffer(slot, 0, count, audioStart + samples * 1_000_000 / 44100, 0)
                            samples += count / 2
                        }
                        mic.stop()
                        withTimeout(5000) {
                            while (true) {
                                val slot = a.dequeueInputBuffer(10000)
                                if (slot >= 0) { a.queueInputBuffer(slot, 0, 0, audioStart + samples * 1_000_000 / 44100, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }
                                yield()
                            }
                        }
                    }
                    val request = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                        surfaces.forEach { addTarget(it) }
                        set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                    }.build()
                    captureSession.setRepeatingRequest(request, null, handler)
                    var nextKeyframe = SystemClock.elapsedRealtime() + 2000
                    while (!stopping.get() && currentCoroutineContext().isActive) {
                        delay(50)
                        // Some encoders interpret I_FRAME_INTERVAL as a frame count. Request
                        // by elapsed time too, so low-light/slow cameras still flush promptly.
                        if (SystemClock.elapsedRealtime() >= nextKeyframe) {
                            v.setParameters(android.os.Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
                            nextKeyframe = SystemClock.elapsedRealtime() + 2000
                        }
                    }
                    captureSession.stopRepeating(); captureSession.abortCaptures()
                    v.signalEndOfInputStream()
                    withTimeout(15000) { feed.join(); audioDrain.join(); videoDrain.join() }
                    output.close(); sink.join()
                    failure?.let { throw it }
                }
            } catch (e: Exception) { failure = failure ?: e }
            finally {
                image.value = null
                sessionOwnership.requestClose()
                cameraOwnership.requestClose()
                // A camera close is asynchronous. Keep its callback handler and all output
                // resources owned until the native device/session acknowledge closure. The
                // cleanup job deliberately survives capture-scope cancellation.
                val retainedCleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    cameraOwnership.awaitReleased()
                    sessionOwnership.awaitReleased()
                    var released = true
                    fun release(action: () -> Unit) { try { action() } catch (e: Exception) { released = false; nativeFailure(e) } }
                    release { microphone?.release() }
                    listOfNotNull(audio, video).forEach { codec ->
                        try { codec.stop() } catch (_: Exception) {} // release is required even if stop failed.
                        release { codec.release() }
                    }
                    release { inputSurface?.release() }; release { reader?.close() }
                    release { thread.quitSafely() }
                    // Never publish termination while the callback thread remains alive.
                    while (thread.isAlive) thread.join(250)
                    resourcesReleased = released
                }.also { cleanupJob = it }
                withContext(NonCancellable) {
                    if (withTimeoutOrNull(5_000) { retainedCleanup.join(); true } != true) {
                        nativeFailure(IllegalStateException("Native video resource cleanup is unresolved; capture ownership retained."))
                    }
                }
            }
            failure?.let(onFailure)
        }.also { capture -> capture.invokeOnCompletion { if (!bodyStarted.get()) resourcesReleased = true } }
    }

    override suspend fun stop() {
        stopping.set(true)
        stopMutex.withLock {
            if (!stopAttempted) {
                stopAttempted = true
                val capture = job
                try {
                    if (withTimeoutOrNull(40_000) { capture?.join(); true } != true) {
                        capture?.cancel(CancellationException("Video shutdown deadline exceeded"))
                        withTimeoutOrNull(5_000) { capture?.join() }
                        error(if (isTerminated) "Video shutdown required cancellation; recover completed media." else "Video shutdown unresolved; capture ownership retained.")
                    }
                    check(isTerminated) { "Native video resource cleanup is unresolved." }
                    failure?.let { throw it }
                } catch (e: Exception) { stopError = e }
            }
            // Never clear the handle on a deadline. A recorder instance belongs to one session.
            stopError?.let { throw it }
        }
    }

    private fun previewBitmap(frame: Image, orientation: Int): Bitmap {
        val width = frame.width; val height = frame.height
        val nv21 = ByteArray(width * height * 3 / 2)
        val y = frame.planes[0]; val u = frame.planes[1]; val v = frame.planes[2]
        for (row in 0 until height) for (col in 0 until width) nv21[row * width + col] = y.buffer.get(row * y.rowStride + col * y.pixelStride)
        var offset = width * height
        for (row in 0 until height / 2) for (col in 0 until width / 2) { nv21[offset++] = v.buffer.get(row * v.rowStride + col * v.pixelStride); nv21[offset++] = u.buffer.get(row * u.rowStride + col * u.pixelStride) }
        val jpeg = ByteArrayOutputStream(); YuvImage(nv21, ImageFormat.NV21, width, height, null).compressToJpeg(Rect(0, 0, width, height), 65, jpeg)
        val bytes = jpeg.toByteArray(); val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        return if (orientation == 0) bitmap else Bitmap.createBitmap(bitmap, 0, 0, width, height, Matrix().apply { postRotate(orientation.toFloat()) }, true).also { bitmap.recycle() }
    }
}

/** Owns an asynchronous native request even before its resource arrives in a callback. */
internal class CallbackResourceOwner<T : Any>(
    private val close: (T) -> Unit,
    private val onCloseFailure: (Exception) -> Unit
) {
    private val lock = Any()
    private val released = MutableStateFlow(true)
    private var requestPending = false
    private var value: T? = null
    private var closeRequested = false
    private var closeStarted = false
    val isReleased get() = released.value

    fun beginRequest() = synchronized(lock) {
        check(released.value && !closeRequested) { "Native resource request is already owned or closing." }
        requestPending = true
        released.value = false
    }

    fun received(resource: T) {
        synchronized(lock) {
            requestPending = false
            check(value == null || value === resource) { "Unexpected replacement native resource." }
            value = resource
        }
        closeIfRequested()
    }

    /** Used only when the platform throws before accepting the asynchronous request. */
    fun requestRejected() = synchronized(lock) {
        if (requestPending && value == null) {
            requestPending = false
            released.value = true
        }
    }

    fun requestClose() {
        synchronized(lock) { closeRequested = true }
        closeIfRequested()
    }

    private fun closeIfRequested() {
        val resource = synchronized(lock) {
            if (!closeRequested || closeStarted || value == null) null
            else value.also { closeStarted = true }
        } ?: return
        try { close(resource) } catch (error: Exception) { onCloseFailure(error) }
        // Successful close() is not release evidence; await the platform callback.
    }

    fun closed(resource: T) = synchronized(lock) {
        if (value === resource || (requestPending && value == null)) {
            value = null
            requestPending = false
            released.value = true
        }
    }

    suspend fun awaitReleased() { released.first { it } }
}

/** The owner is updated in the callback, before prompt cancellation can discard delivery. */
internal suspend fun awaitCameraDevice(
    owner: CallbackResourceOwner<CameraDevice>,
    onFailure: (Exception) -> Unit,
    request: (CameraDevice.StateCallback) -> Unit
): CameraDevice = suspendCancellableCoroutine { continuation ->
    owner.beginRequest()
    continuation.invokeOnCancellation { owner.requestClose() }
    if (!continuation.isActive) {
        owner.requestRejected()
        return@suspendCancellableCoroutine
    }
    val callback = object : CameraDevice.StateCallback() {
        override fun onOpened(value: CameraDevice) {
            owner.received(value)
            if (continuation.isActive) continuation.resume(value) { _, _, _ -> owner.requestClose() }
            else owner.requestClose()
        }
        private fun failed(value: CameraDevice, error: Exception) {
            owner.received(value)
            owner.requestClose()
            onFailure(error)
            if (continuation.isActive) continuation.resumeWithException(error)
        }
        override fun onDisconnected(value: CameraDevice) = failed(value, IllegalStateException("Camera disconnected."))
        override fun onError(value: CameraDevice, error: Int) = failed(value, IllegalStateException("Camera failed ($error)."))
        override fun onClosed(value: CameraDevice) { owner.closed(value) }
    }
    try { request(callback) } catch (error: Exception) {
        owner.requestRejected()
        if (continuation.isActive) continuation.resumeWithException(error)
    }
}

internal suspend fun awaitCameraSession(
    owner: CallbackResourceOwner<CameraCaptureSession>,
    request: (CameraCaptureSession.StateCallback) -> Unit
): CameraCaptureSession = suspendCancellableCoroutine { continuation ->
    owner.beginRequest()
    continuation.invokeOnCancellation { owner.requestClose() }
    if (!continuation.isActive) {
        owner.requestRejected()
        return@suspendCancellableCoroutine
    }
    val callback = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(value: CameraCaptureSession) {
            owner.received(value)
            if (continuation.isActive) continuation.resume(value) { _, _, _ -> owner.requestClose() }
            else owner.requestClose()
        }
        override fun onConfigureFailed(value: CameraCaptureSession) {
            // Android specifies that this callback itself means the failed session is
            // closed. Calling close() here is illegal, and onClosed need not follow it.
            owner.closed(value)
            if (continuation.isActive) continuation.resumeWithException(IllegalStateException("Camera session could not start."))
        }
        override fun onClosed(value: CameraCaptureSession) { owner.closed(value) }
    }
    try { request(callback) } catch (error: Exception) {
        owner.requestRejected()
        if (continuation.isActive) continuation.resumeWithException(error)
    }
}

/** Reject a file lacking either real video samples or real audio samples. */
fun validateVideoWithAudio(file: File) {
    check(file.isFile && file.length() > 0) { "No video file was captured." }
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(com.example.security.EvidenceFiles.dataSource(file))
        listOf("video/", "audio/").forEach { type ->
            val index = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(type) == true }
            check(index != null) { "Recorded MP4 is missing its ${type.removeSuffix("/")} track." }
            extractor.selectTrack(index)
            val mediaFormat = extractor.getTrackFormat(index)
            val capacity = if (mediaFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) mediaFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(8192) else 4 * 1024 * 1024
            check(extractor.readSampleData(java.nio.ByteBuffer.allocate(capacity), 0) > 0) { "Recorded ${type.removeSuffix("/")} track is empty." }
            extractor.unselectTrack(index)
        }
    } finally { extractor.release() }
}
