package com.example.service

import com.example.recorder.ForensicRecorderEngine
import com.example.recorder.RecordingStatus
import com.example.data.model.CallCaptureMetadata
import kotlinx.coroutines.flow.StateFlow

/** The service owns Android lifetime; the engine owns evidence writes after that lifetime ends. */
internal interface RecorderServiceOperations {
    val status: StateFlow<RecordingStatus>
    fun startRecording(mediaType: String, title: String, callMetadata: CallCaptureMetadata? = null, captureRequestId: String = "",
        emergencyPhrase: String? = null)
    fun recoverAndSeal(incidentId: String, onCompleted: (String) -> Unit, onFailure: (String) -> Unit, requestId: String)
    fun stopAndSeal(onCompleted: (String) -> Unit = {}, onFailure: (String) -> Unit = {})
    fun pauseRecovery(reason: String = "Transcription paused. Saved media remains available for retry."): Boolean
    fun stopRecoveryForServiceTimeout(): Boolean
    fun registerSealBarrier(id: String, barrier: suspend () -> Unit): Boolean = true
    fun markInternalNotice(tag: String, notes: String, id: String) { markBookmark(tag, notes, id) }
    fun markBookmark(tag: String, notes: String = "", expectedIncidentId: String? = null)
}

internal class EngineServiceOperations(private val engine: ForensicRecorderEngine) : RecorderServiceOperations {
    override val status get() = engine.status
    override fun startRecording(mediaType: String, title: String, callMetadata: CallCaptureMetadata?, captureRequestId: String,
        emergencyPhrase: String?) = engine.startRecording(mediaType, title, callMetadata, captureRequestId, emergencyPhrase)
    override fun recoverAndSeal(incidentId: String, onCompleted: (String) -> Unit, onFailure: (String) -> Unit, requestId: String) {
        engine.recoverAndSeal(incidentId, onCompleted, onFailure, requestId = requestId)
    }
    override fun stopAndSeal(onCompleted: (String) -> Unit, onFailure: (String) -> Unit) {
        engine.stopAndSeal(onCompleted, onFailure)
    }
    override fun pauseRecovery(reason: String) = engine.pauseRecovery(reason)
    override fun stopRecoveryForServiceTimeout() = engine.stopRecoveryForServiceTimeout()
    override fun registerSealBarrier(id: String, barrier: suspend () -> Unit) = engine.registerSealBarrier(id, barrier)
    override fun markInternalNotice(tag: String, notes: String, id: String) = engine.markInternalNotice(tag, notes, id)
    override fun markBookmark(tag: String, notes: String, expectedIncidentId: String?) = engine.markBookmark(tag, notes, expectedIncidentId)
}
