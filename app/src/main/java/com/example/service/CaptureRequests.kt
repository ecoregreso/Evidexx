package com.example.service

import android.content.Context
import androidx.core.content.edit
import com.example.recorder.RecordingStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.UUID

enum class CaptureRequestState { REQUESTED, RECORDING, SEALED, PENDING, REJECTED, FAILED, INTERRUPTED }

data class CaptureRequestStatus(
    val requestId: String,
    val state: CaptureRequestState,
    val message: String,
    val incidentId: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
) {
    val isActive get() = state == CaptureRequestState.REQUESTED || state == CaptureRequestState.RECORDING
}

/** Operation receipts contain no caller details, audio or transcript. The protected vault is authoritative. */
class CaptureRequests private constructor(context: Context) {
    private val preferences = context.getSharedPreferences("eviddex_capture_requests", Context.MODE_PRIVATE)
    private val _statuses = MutableStateFlow(restore())
    val statuses: StateFlow<Map<String, CaptureRequestStatus>> = _statuses.asStateFlow()
    val lastRequestId: String? get() = preferences.getString("latest", null)

    private fun restore(): Map<String, CaptureRequestStatus> {
        val json = runCatching { JSONObject(preferences.getString("receipts", "{}")!!) }.getOrDefault(JSONObject())
        val restored = json.keys().asSequence().mapNotNull { id -> runCatching {
            val row = json.getJSONObject(id)
            val state = CaptureRequestState.valueOf(row.getString("state"))
            val interrupted = state == CaptureRequestState.REQUESTED || state == CaptureRequestState.RECORDING
            id to CaptureRequestStatus(id, if (interrupted) CaptureRequestState.INTERRUPTED else state,
                if (interrupted) "Previous capture was interrupted. Review retained evidence in the Vault."
                else row.getString("message"), row.optString("incidentId").takeIf { it.isNotBlank() }, row.getLong("updatedAt"))
        }.getOrNull() }.toMap()
        persist(restored)
        return restored
    }

    @Synchronized fun request(): String {
        val id = UUID.randomUUID().toString()
        publish(CaptureRequestStatus(id, CaptureRequestState.REQUESTED, "Preparing microphone capture…"), latest = id)
        return id
    }

    @Synchronized fun update(requestId: String, state: CaptureRequestState, message: String, incidentId: String? = null) {
        val current = _statuses.value[requestId] ?: return
        if (current.incidentId != null && incidentId != null && current.incidentId != incidentId) return
        if (!current.isActive && state in setOf(CaptureRequestState.REQUESTED, CaptureRequestState.RECORDING, CaptureRequestState.REJECTED)) return
        if (current.state == CaptureRequestState.SEALED && state != CaptureRequestState.SEALED) return
        val nextId = incidentId ?: current.incidentId
        if (current.state == state && current.message == message && current.incidentId == nextId) return
        publish(current.copy(state = state, message = message.take(1000), incidentId = nextId, updatedAt = System.currentTimeMillis()))
    }

    /** A final event retains its original request and result even if global engine status was replaced. */
    @Synchronized fun completeRequest(requestId: String, finished: RecordingStatus) {
        if (finished.captureRequestId != requestId || finished.incidentId.isBlank() || finished.isRecording || finished.isFinalizing) return
        val current = _statuses.value[requestId] ?: return
        if (current.incidentId != null && current.incidentId != finished.incidentId) return
        if (current.state == CaptureRequestState.SEALED && !finished.isSealed) return
        val state = when { finished.isSealed -> CaptureRequestState.SEALED; finished.chunkCount > 0 -> CaptureRequestState.PENDING; else -> CaptureRequestState.FAILED }
        val message = if (finished.isSealed) "Recording and transcript sealed. Saved evidence is available in the Vault."
            else finished.errorMessage ?: "Recording remains unsealed. Review saved evidence and retry transcription in the Vault."
        publish(current.copy(state = state, message = message.take(1000), incidentId = finished.incidentId, updatedAt = System.currentTimeMillis()))
    }

    /** Recovery may legitimately seal the original immutable incident later. */
    @Synchronized fun recordEvidenceSealed(incidentId: String) {
        _statuses.value.values.filter { it.incidentId == incidentId && it.state != CaptureRequestState.SEALED }.forEach {
            publish(it.copy(state = CaptureRequestState.SEALED, message = "Saved recording and transcript are sealed. Open the Vault to review evidence.", updatedAt = System.currentTimeMillis()))
        }
    }

    private fun publish(receipt: CaptureRequestStatus, latest: String? = null) {
        val all = _statuses.value + (receipt.requestId to receipt)
        val keep = all.values.sortedByDescending { it.updatedAt }.take(100).map { it.requestId }.toSet() +
            all.values.filter { it.isActive }.map { it.requestId } + listOfNotNull(latest ?: lastRequestId)
        val next = all.filterKeys { it in keep }
        _statuses.value = next
        persist(next, latest)
    }

    private fun persist(receipts: Map<String, CaptureRequestStatus>, latest: String? = null) {
        val json = JSONObject()
        receipts.forEach { (id, row) -> json.put(id, JSONObject().put("state", row.state.name).put("message", row.message)
            .put("incidentId", row.incidentId ?: "").put("updatedAt", row.updatedAt)) }
        preferences.edit { putString("receipts", json.toString()); if (latest != null) putString("latest", latest) }
    }

    companion object {
        @Volatile private var instance: CaptureRequests? = null
        fun get(context: Context): CaptureRequests = instance ?: synchronized(this) {
            instance ?: CaptureRequests(context.applicationContext).also { instance = it }
        }
        internal fun reopenForTests(context: Context) = CaptureRequests(context)
    }
}
