package com.example.service

import android.content.Context
import androidx.core.content.edit
import com.example.recorder.RecordingStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.UUID

enum class RecoveryRequestState { REQUESTED, RUNNING, SEALED, REJECTED, FAILED, PAUSED, INTERRUPTED }

data class RecoveryRequestStatus(
    val requestId: String,
    val state: RecoveryRequestState,
    val message: String,
    val updatedAt: Long = System.currentTimeMillis()
) {
    val isActive get() = state == RecoveryRequestState.REQUESTED || state == RecoveryRequestState.RUNNING
}

/** Request receipts contain no recording bytes or transcript. The evidence journal remains authoritative. */
class RecoveryRequests private constructor(context: Context) {
    private val preferences = context.getSharedPreferences("eviddex_recovery_requests", Context.MODE_PRIVATE)
    private val _statuses = MutableStateFlow(readPreviousProcess())
    val statuses: StateFlow<Map<String, RecoveryRequestStatus>> = _statuses.asStateFlow()

    private fun readPreviousProcess(): Map<String, RecoveryRequestStatus> {
        val saved = runCatching { JSONObject(preferences.getString("receipts", "{}")!!) }.getOrDefault(JSONObject())
        val restored = saved.keys().asSequence().mapNotNull { id ->
            runCatching {
                val receipt = saved.getJSONObject(id)
                val state = RecoveryRequestState.valueOf(receipt.getString("state"))
                id to RecoveryRequestStatus(receipt.getString("requestId"),
                    if (state == RecoveryRequestState.REQUESTED || state == RecoveryRequestState.RUNNING) RecoveryRequestState.INTERRUPTED else state,
                    if (state == RecoveryRequestState.REQUESTED || state == RecoveryRequestState.RUNNING)
                        "Previous transcription retry was interrupted. Saved evidence is retained; retry when ready."
                    else receipt.getString("message"), receipt.getLong("updatedAt"))
            }.getOrNull()
        }.toMap()
        persist(restored)
        return restored
    }

    @Synchronized fun request(incidentId: String): String {
        require(incidentId.isNotBlank()) { "Choose saved evidence to retry." }
        val requestId = UUID.randomUUID().toString()
        publish(incidentId, RecoveryRequestStatus(requestId, RecoveryRequestState.REQUESTED, "Starting transcription retry…"))
        return requestId
    }

    /** Old callbacks must never replace the result of a more recent request for this record. */
    @Synchronized fun update(incidentId: String, requestId: String, state: RecoveryRequestState, message: String) {
        if (_statuses.value[incidentId]?.requestId != requestId) return
        publish(incidentId, RecoveryRequestStatus(requestId, state, message.take(1000)))
    }

    /** Final immutable commit can complete after Android has already removed the service. */
    @Synchronized fun recordSealed(incidentId: String, expectedRequestId: String? = null) {
        val receipt = _statuses.value[incidentId] ?: return
        if (expectedRequestId != null && receipt.requestId != expectedRequestId) return
        if (receipt.state == RecoveryRequestState.SEALED) return
        publish(incidentId, receipt.copy(state = RecoveryRequestState.SEALED,
            message = "Transcription completed and evidence sealed.", updatedAt = System.currentTimeMillis()))
    }

    /** The engine can finish a storage operation after its service and original result callback end. */
    @Synchronized fun reconcileFinalStatus(incidentId: String, status: RecordingStatus) {
        if (status.incidentId != incidentId || status.isRecording || status.isFinalizing) return
        if (status.isSealed) {
            recordSealed(incidentId)
            return
        }
        val receipt = _statuses.value[incidentId] ?: return
        val awaitingSealResult = receipt.state == RecoveryRequestState.INTERRUPTED &&
            receipt.message.contains("Final sealing", ignoreCase = true) && receipt.message.contains("finishing", ignoreCase = true)
        if (!receipt.isActive && !awaitingSealResult) return
        update(incidentId, receipt.requestId, RecoveryRequestState.FAILED,
            status.errorMessage?.takeIf { it.isNotBlank() } ?: status.transcriptionError?.takeIf { it.isNotBlank() }
                ?: "Transcription retry did not seal evidence. Saved media is retained; retry from the Vault.")
    }

    /** Engine finalization events retain their original identity even after a new retry is admitted. */
    @Synchronized fun completeRequest(incidentId: String, requestId: String, finalStatus: RecordingStatus) {
        if (_statuses.value[incidentId]?.requestId != requestId) return
        reconcileFinalStatus(incidentId, finalStatus)
    }

    private fun publish(incidentId: String, receipt: RecoveryRequestStatus) {
        val next = _statuses.value + (incidentId to receipt)
        _statuses.value = next
        persist(next)
    }

    private fun persist(values: Map<String, RecoveryRequestStatus>) {
        val json = JSONObject()
        values.forEach { (id, receipt) -> json.put(id, JSONObject().apply {
            put("requestId", receipt.requestId); put("state", receipt.state.name)
            put("message", receipt.message); put("updatedAt", receipt.updatedAt)
        }) }
        // apply updates memory immediately and queues persistence without blocking Android's timeout callback.
        preferences.edit { putString("receipts", json.toString()) }
    }

    companion object {
        @Volatile private var instance: RecoveryRequests? = null
        fun get(context: Context): RecoveryRequests = instance ?: synchronized(this) {
            instance ?: RecoveryRequests(context.applicationContext).also { instance = it }
        }
        internal fun reopenForTests(context: Context): RecoveryRequests = RecoveryRequests(context)
    }
}
