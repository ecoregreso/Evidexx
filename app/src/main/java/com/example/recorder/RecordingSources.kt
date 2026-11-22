package com.example.recorder

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

typealias AudioCaptureFactory = ((suspend (java.io.File, Long, Int) -> Unit), ((Float, Float) -> Unit)) -> AudioCapture

interface AudioCapture {
    /** False until the capture job and native resource cleanup have both completed. */
    val isTerminated: Boolean
    /** Position of samples actually acquired, captured before any storage queue wait. */
    val mediaElapsedMs: Long? get() = null
    val inputState: String get() = "ACTIVE"
    fun start(incidentId: String, scope: CoroutineScope)
    /** Success means final media registration and cleanup finished. A deadline throws while ownership remains retained. */
    suspend fun stop()
}

interface VoiceTranscriber {
    val isTranscribing: StateFlow<Boolean>
    val interimCaption: StateFlow<String>
    val recentTranscripts: StateFlow<List<LiveTranscriptLine>>
    fun clearTranscripts()
    fun startTranscribing(startTimeMs: Long)
    fun stopTranscribing()
    fun cancelTranscribing() { stopTranscribing() }
    /** Called only by the durable feeder, never by capture. Returns after the segment is processed. */
    suspend fun submitSavedMedia(file: java.io.File) {}
    suspend fun finishTranscribing() { stopTranscribing() }
}
