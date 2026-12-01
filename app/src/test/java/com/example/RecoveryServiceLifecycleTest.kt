package com.example

import android.app.Application
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.recorder.RecordingStatus
import com.example.service.ForensicRecorderService
import com.example.service.RecorderServiceOperations
import com.example.service.RecoveryRequestState
import com.example.service.RecoveryRequests
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RecoveryServiceLifecycleTest {
    private lateinit var context: Context
    private lateinit var requests: RecoveryRequests
    private lateinit var operations: FakeServiceOperations
    private lateinit var controller: ServiceController<TestRecorderService>
    private lateinit var service: TestRecorderService

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("eviddex_recovery_requests", Context.MODE_PRIVATE).edit().clear().commit()
        requests = RecoveryRequests.reopenForTests(context)
        operations = FakeServiceOperations()
        controller = Robolectric.buildService(TestRecorderService::class.java)
        service = controller.get()
        service.fakeOperations = operations
        service.fakeRequests = requests
        controller.create()
    }

    @After fun cleanup() { controller.destroy() }

    private fun recover(id: String = "saved-record", requestId: String = requests.request(id)): String {
        service.onStartCommand(Intent(context, ForensicRecorderService::class.java).apply {
            action = ForensicRecorderService.ACTION_RECOVER
            putExtra("incidentId", id)
            putExtra(ForensicRecorderService.EXTRA_RECOVERY_REQUEST_ID, requestId)
        }, 0, 1)
        return requestId
    }

    @Test fun busyOtherRecordRejectsRetryWithDurableReasonWithoutStoppingCapture() {
        operations.status.value = RecordingStatus(isRecording = true, incidentId = "active-record")
        recover()
        assertEquals(RecoveryRequestState.REJECTED, requests.statuses.value["saved-record"]!!.state)
        assertTrue(requests.statuses.value["saved-record"]!!.message.contains("Finish the current"))
        assertEquals(0, operations.recoveryCalls)
        assertEquals(0, operations.stopCalls)
        assertTrue(service.foregroundTypes.isEmpty())
        assertTrue(shadowOf(service).isStoppedBySelf)
        val restored = RecoveryRequests.reopenForTests(context).statuses.value["saved-record"]!!
        assertEquals(RecoveryRequestState.REJECTED, restored.state)
    }

    @Test fun failedForegroundAdmissionNeverStartsTranscriptionAndPublishesReason() {
        service.foregroundError = SecurityException("dataSync foreground execution refused")
        recover()
        val receipt = requests.statuses.value["saved-record"]!!
        assertEquals(RecoveryRequestState.FAILED, receipt.state)
        assertTrue(receipt.message.contains("dataSync foreground execution refused"))
        assertEquals(0, operations.recoveryCalls)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun engineAdmissionErrorPublishesReasonAndStopsUnusedForegroundService() {
        operations.recoveryError = IllegalStateException("Finish the current recording first")
        recover()
        assertEquals(RecoveryRequestState.FAILED, requests.statuses.value["saved-record"]!!.state)
        assertTrue(requests.statuses.value["saved-record"]!!.message.contains("Finish the current recording first"))
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertTrue(shadowOf(service).isForegroundStopped)
    }

    @Test fun duplicateAcceptedRecoveryKeepsForegroundTypeAndDoesNotRestart() {
        val request = recover()
        recover(requestId = request)
        assertEquals(1, operations.recoveryCalls)
        assertEquals(listOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC), service.foregroundTypes)
        assertEquals(RecoveryRequestState.RUNNING, requests.statuses.value["saved-record"]!!.state)
    }

    @Test fun duplicateLegacyRecoveryWithoutRequestTokenKeepsOriginalRunningReceipt() {
        val request = recover()
        service.onStartCommand(Intent().apply {
            action = ForensicRecorderService.ACTION_RECOVER
            putExtra("incidentId", "saved-record")
        }, 0, 2)
        assertEquals(1, operations.recoveryCalls)
        assertEquals(request, requests.statuses.value["saved-record"]!!.requestId)
        assertEquals(RecoveryRequestState.RUNNING, requests.statuses.value["saved-record"]!!.state)
    }

    @Test fun originalRecoveryResultIsPublishedEvenWhenGlobalStatusChangesLater() {
        recover()
        operations.status.value = RecordingStatus(incidentId = "saved-record", isSealed = true)
        operations.complete!!("saved-record")
        assertEquals(RecoveryRequestState.SEALED, requests.statuses.value["saved-record"]!!.state)
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertEquals(RecoveryRequestState.SEALED,
            RecoveryRequests.reopenForTests(context).statuses.value["saved-record"]!!.state)
    }

    @Test fun failedRecoveryKeepsFailureVisibleAfterBackgroundServiceEnds() {
        recover()
        operations.status.value = RecordingStatus(incidentId = "saved-record", errorMessage = "Saved media changed")
        operations.fail!!("Saved media changed; recovery blocked.")
        val receipt = RecoveryRequests.reopenForTests(context).statuses.value["saved-record"]!!
        assertEquals(RecoveryRequestState.FAILED, receipt.state)
        assertEquals("Saved media changed; recovery blocked.", receipt.message)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun platformTimeoutEndsForegroundImmediatelyWhileEngineRetainsCleanupOwnership() {
        recover()
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        assertEquals(1, operations.timeouts)
        assertTrue("The engine can remain busy while its journal drains", operations.status.value.isFinalizing)
        assertTrue(operations.status.value.shutdownUnresolved)
        assertEquals(RecoveryRequestState.PAUSED, requests.statuses.value["saved-record"]!!.state)
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertNull(shadowOf(service).lastForegroundNotification)
        // The original callback must not obscure the platform timeout explanation.
        operations.fail!!("Speech processing paused")
        assertTrue(requests.statuses.value["saved-record"]!!.message.contains("Android ended"))
        service.onDestroy()
        assertEquals(0, operations.stopCalls)
        assertEquals(0, operations.pauseCalls)
    }

    @Test fun acceptedRequestAfterTimeoutResetsServiceOwnershipAndKeepsOldTimeoutReceipt() {
        recover()
        val oldFailure = operations.fail!!
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        operations.status.value = RecordingStatus(incidentId = "saved-record")
        recover(id = "next-record")
        oldFailure("Speech processing paused")
        assertTrue(requests.statuses.value["saved-record"]!!.message.contains("Android ended"))
        service.onDestroy()
        assertEquals(1, operations.pauseCalls)
        assertEquals(RecoveryRequestState.INTERRUPTED, requests.statuses.value["next-record"]!!.state)
    }

    @Test fun newRequestFailureAfterOldTimeoutIsPublished() {
        recover()
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        operations.status.value = RecordingStatus(incidentId = "saved-record")
        recover(id = "next-record")
        operations.status.value = RecordingStatus(incidentId = "next-record", errorMessage = "Saved media changed")
        operations.fail!!("Saved media changed; recovery blocked.")
        assertEquals(RecoveryRequestState.FAILED, requests.statuses.value["next-record"]!!.state)
    }

    @Test fun timeoutAfterCommitAdmissionDoesNotFalselyClaimSpeechPaused() {
        recover()
        operations.timeoutAccepted = false
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val receipt = requests.statuses.value["saved-record"]!!
        assertEquals(RecoveryRequestState.INTERRUPTED, receipt.state)
        assertTrue(receipt.message.contains("Final sealing is already finishing"))
        assertTrue(shadowOf(service).isStoppedBySelf)
        requests.recordSealed("saved-record")
        assertEquals(RecoveryRequestState.SEALED, requests.statuses.value["saved-record"]!!.state)
    }

    @Test fun timeoutEngineFailureStillStopsForegroundAndServicePromptly() {
        recover()
        operations.timeoutError = IllegalStateException("Injected timeout failure")
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        assertEquals(RecoveryRequestState.INTERRUPTED, requests.statuses.value["saved-record"]!!.state)
        assertTrue(requests.statuses.value["saved-record"]!!.message.contains("could not be confirmed"))
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertTrue(shadowOf(service).isForegroundStopped)
    }

    @Test fun finalSealedStatusCorrectsEarlyUnresolvedFailureReceipt() {
        recover()
        operations.status.value = operations.status.value.copy(shutdownUnresolved = true)
        operations.fail!!("Evidence storage still finalizing; wait for completion.")
        assertEquals(RecoveryRequestState.FAILED, requests.statuses.value["saved-record"]!!.state)
        operations.status.value = RecordingStatus(incidentId = "saved-record", isSealed = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(RecoveryRequestState.SEALED, requests.statuses.value["saved-record"]!!.state)
    }

    @Test fun finalCommitFailureAfterTimeoutAndServiceDestructionReplacesPersistedFinishingReceipt() {
        recover()
        operations.timeoutAccepted = false
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        service.onDestroy()
        requests.reconcileFinalStatus("saved-record", RecordingStatus(incidentId = "saved-record",
            errorMessage = "Protected storage failed while committing the seal. Saved media is retained."))
        val restored = RecoveryRequests.reopenForTests(context).statuses.value["saved-record"]!!
        assertEquals(RecoveryRequestState.FAILED, restored.state)
        assertEquals("Protected storage failed while committing the seal. Saved media is retained.", restored.message)
    }

    @Test fun finalStatusReconciliationPreservesActualPauseAndPriorAdmissionFailures() {
        listOf(RecoveryRequestState.PAUSED, RecoveryRequestState.REJECTED, RecoveryRequestState.FAILED).forEach { state ->
            val id = "saved-${state.name}"
            val request = requests.request(id)
            val message = "Preserve $state explanation"
            requests.update(id, request, state, message)
            requests.reconcileFinalStatus(id, RecordingStatus(incidentId = id, errorMessage = "Later generic pending status"))
            assertEquals(state, requests.statuses.value[id]!!.state)
            assertEquals(message, requests.statuses.value[id]!!.message)
        }
    }

    @Test fun finalStatusReconciliationWaitsForMatchingIdleIncidentAndThenPublishesFailure() {
        val request = requests.request("saved-record")
        requests.update("saved-record", request, RecoveryRequestState.RUNNING, "Reprocessing saved speech…")
        requests.reconcileFinalStatus("saved-record", RecordingStatus(incidentId = "different-record", isSealed = true))
        requests.reconcileFinalStatus("saved-record", RecordingStatus(incidentId = "saved-record", isFinalizing = true,
            errorMessage = "Storage unresolved"))
        assertEquals(RecoveryRequestState.RUNNING, requests.statuses.value["saved-record"]!!.state)
        requests.reconcileFinalStatus("saved-record", RecordingStatus(incidentId = "saved-record",
            errorMessage = "Saved media changed; recovery blocked."))
        assertEquals(RecoveryRequestState.FAILED, requests.statuses.value["saved-record"]!!.state)
        assertEquals("Saved media changed; recovery blocked.", requests.statuses.value["saved-record"]!!.message)
    }

    @Test fun oldLateFinalizationCannotFailOrSealANewerRequestForTheSameRecord() {
        val previous = requests.request("saved-record")
        requests.update("saved-record", previous, RecoveryRequestState.INTERRUPTED,
            "Final sealing is already finishing safely; wait for its result before retrying.")
        val current = requests.request("saved-record")
        requests.update("saved-record", current, RecoveryRequestState.RUNNING, "Reprocessing saved speech…")
        requests.completeRequest("saved-record", previous,
            RecordingStatus(incidentId = "saved-record", errorMessage = "Previous seal commit failed"))
        requests.completeRequest("saved-record", previous,
            RecordingStatus(incidentId = "saved-record", isSealed = true))
        assertEquals(current, requests.statuses.value["saved-record"]!!.requestId)
        assertEquals(RecoveryRequestState.RUNNING, requests.statuses.value["saved-record"]!!.state)
        requests.completeRequest("saved-record", current,
            RecordingStatus(incidentId = "saved-record", errorMessage = "Current retry failed"))
        assertEquals(RecoveryRequestState.FAILED, requests.statuses.value["saved-record"]!!.state)
        assertEquals("Current retry failed", requests.statuses.value["saved-record"]!!.message)
    }

    @Test fun timeoutForOtherForegroundTypeDoesNotStopCapture() {
        operations.status.value = RecordingStatus(isRecording = true, incidentId = "active-record", mediaType = "VIDEO")
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        assertEquals(0, operations.timeouts)
        assertFalse(shadowOf(service).isStoppedBySelf)
    }

    @Test fun staleNotificationCannotStopADifferentCurrentRecording() {
        operations.status.value = RecordingStatus(isRecording = true, incidentId = "new-record")
        service.onStartCommand(Intent().apply {
            action = ForensicRecorderService.ACTION_STOP
            putExtra("incidentId", "old-record")
        }, 0, 2)
        assertEquals(0, operations.stopCalls)
    }

    @Test fun unexpectedServiceDestructionPausesRecoveryAndKeepsInterruptedReceipt() {
        recover()
        service.onDestroy()
        assertEquals(1, operations.pauseCalls)
        assertEquals(RecoveryRequestState.INTERRUPTED, requests.statuses.value["saved-record"]!!.state)
        operations.fail!!("Background transcription service ended. Saved media is retained; retry from the Vault.")
        assertEquals(RecoveryRequestState.INTERRUPTED, requests.statuses.value["saved-record"]!!.state)
    }

    @Test fun previousProcessActiveRequestBecomesInterruptedAndNewRequestIgnoresOldCallback() {
        val old = requests.request("saved-record")
        requests.update("saved-record", old, RecoveryRequestState.RUNNING, "Reprocessing saved speech…")
        val restored = RecoveryRequests.reopenForTests(context)
        assertEquals(RecoveryRequestState.INTERRUPTED, restored.statuses.value["saved-record"]!!.state)
        val next = restored.request("saved-record")
        restored.update("saved-record", old, RecoveryRequestState.FAILED, "Old failure")
        assertEquals(next, restored.statuses.value["saved-record"]!!.requestId)
        assertEquals(RecoveryRequestState.REQUESTED, restored.statuses.value["saved-record"]!!.state)
    }
}

internal class TestRecorderService : ForensicRecorderService() {
    lateinit var fakeOperations: FakeServiceOperations
    lateinit var fakeRequests: RecoveryRequests
    val foregroundTypes = mutableListOf<Int>()
    var foregroundError: Exception? = null
    override val recorderOperations get() = fakeOperations
    override val recoveryRequests get() = fakeRequests
    override fun enterForeground(notification: Notification, types: Int) {
        foregroundError?.let { throw it }
        foregroundTypes += types
        super.enterForeground(notification, types)
    }
}

internal class FakeServiceOperations : RecorderServiceOperations {
    override val status = MutableStateFlow(RecordingStatus())
    var recoveryCalls = 0
    var captureCalls = 0
    val bookmarks = mutableListOf<Triple<String, String, String?>>()
    var stopCalls = 0
    var pauseCalls = 0
    var timeouts = 0
    var recoveryError: Exception? = null
    var timeoutAccepted = true
    var timeoutError: Exception? = null
    var complete: ((String) -> Unit)? = null
    var fail: ((String) -> Unit)? = null
    override fun startRecording(mediaType: String, title: String, callMetadata: com.example.data.model.CallCaptureMetadata?,
        captureRequestId: String, emergencyPhrase: String?) {
        captureCalls++
        status.value = RecordingStatus(isRecording = true, incidentId = "capture-record", mediaType = mediaType,
            callCapture = callMetadata, captureRequestId = captureRequestId)
    }
    override fun recoverAndSeal(incidentId: String, onCompleted: (String) -> Unit, onFailure: (String) -> Unit, requestId: String) {
        recoveryError?.let { throw it }
        recoveryCalls++
        complete = onCompleted
        fail = onFailure
        status.value = RecordingStatus(isRecording = true, isFinalizing = true, isRecovering = true, incidentId = incidentId)
    }
    override fun stopAndSeal(onCompleted: (String) -> Unit, onFailure: (String) -> Unit) { stopCalls++ }
    override fun pauseRecovery(reason: String): Boolean { pauseCalls++; return true }
    override fun stopRecoveryForServiceTimeout(): Boolean {
        timeouts++
        timeoutError?.let { throw it }
        if (timeoutAccepted) status.value = status.value.copy(transcriptionState = "PENDING", shutdownUnresolved = true)
        return timeoutAccepted
    }
    override fun markBookmark(tag: String, notes: String, expectedIncidentId: String?) {
        if (expectedIncidentId == null || expectedIncidentId == status.value.incidentId)
            bookmarks += Triple(tag, notes, expectedIncidentId)
    }
}
