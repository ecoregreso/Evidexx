package com.example

import android.app.Application
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.CallCaptureMetadata
import com.example.recorder.RecordingStatus
import com.example.service.*
import kotlinx.coroutines.CompletableDeferred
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
class CallCaptureServiceTest {
    private lateinit var context: Context
    private lateinit var receipts: CaptureRequests
    private lateinit var ops: FakeServiceOperations
    private lateinit var service: CallTestService
    private lateinit var controller: ServiceController<CallTestService>
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("eviddex_capture_requests", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("eviddex_recovery_requests", Context.MODE_PRIVATE).edit().clear().commit()
        receipts = CaptureRequests.reopenForTests(context)
        ops = FakeServiceOperations()
        controller = Robolectric.buildService(CallTestService::class.java)
        service = controller.get(); service.ops = ops; service.captures = receipts
        service.recoveries = RecoveryRequests.reopenForTests(context)
        controller.create()
    }
    @After fun cleanup() { controller.destroy(); shadowOf(Looper.getMainLooper()).idle() }
    private fun start(metadata: String = CallCaptureMetadata(consentAffirmed = true).encode(), requestId: String = receipts.request()): String {
        service.onStartCommand(Intent(context, ForensicRecorderService::class.java).apply {
            action = ForensicRecorderService.ACTION_START
            putExtra("mediaType", "AUDIO")
            putExtra(ForensicRecorderService.EXTRA_CALL_METADATA, metadata)
            putExtra(ForensicRecorderService.EXTRA_CAPTURE_REQUEST_ID, requestId)
        }, 0, 1)
        shadowOf(Looper.getMainLooper()).idle()
        return requestId
    }
    @Test fun malformedCallContextNeverStartsCaptureOrForeground() {
        val id = start("{malformed}")
        assertEquals(0, ops.captureCalls); assertTrue(service.foregroundTypes.isEmpty())
        assertEquals(CaptureRequestState.FAILED, receipts.statuses.value[id]!!.state)
        assertTrue(receipts.statuses.value[id]!!.message.contains("context is invalid"))
    }
    @Test fun busyRecordingRejectsCallWithoutChangingVideoForegroundOwnership() {
        ops.status.value = RecordingStatus(isRecording = true, mediaType = "VIDEO", incidentId = "video")
        val id = start()
        assertEquals(CaptureRequestState.REJECTED, receipts.statuses.value[id]!!.state)
        assertEquals(0, ops.captureCalls); assertEquals(0, ops.stopCalls)
        assertTrue(service.foregroundTypes.isEmpty()); assertEquals("video", ops.status.value.incidentId)
    }
    @Test fun foregroundRefusalProvidesReceiptAndNeverStartsMicrophone() {
        service.foregroundError = SecurityException("microphone foreground refused")
        val id = start()
        assertEquals(0, ops.captureCalls)
        assertEquals(CaptureRequestState.FAILED, receipts.statuses.value[id]!!.state)
        assertTrue(receipts.statuses.value[id]!!.message.contains("foreground refused"))
    }
    @Test fun admittedRequestIsIdempotentAndDoesNotBecomeActiveBeforeNativeReady() {
        val id = start()
        assertEquals(CaptureRequestState.REQUESTED, receipts.statuses.value[id]!!.state)
        assertEquals("capture-record", receipts.statuses.value[id]!!.incidentId)
        start(requestId = id)
        assertEquals(1, ops.captureCalls)
        assertEquals(1, service.foregroundTypes.size)
        assertTrue(service.foregroundTypes.single() and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE != 0)
        assertEquals(0, service.foregroundTypes.single() and ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        ops.status.value = ops.status.value.copy(captureReady = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(CaptureRequestState.RECORDING, receipts.statuses.value[id]!!.state)
        assertEquals(0, service.notice.calls)
    }
    @Test fun requestedNoticeWaitsForMicrophoneAndRecordsOnlyLocalGeneration() {
        start(CallCaptureMetadata(consentAffirmed = true, noticeRequested = true).encode())
        assertEquals(0, service.notice.calls)
        ops.status.value = ops.status.value.copy(captureReady = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, service.notice.calls)
        assertEquals(listOf("LOCAL_NOTICE_REQUESTED", "LOCAL_NOTICE_GENERATION_STARTED", "LOCAL_NOTICE_GENERATION_ENDED"), ops.bookmarks.map { it.first })
        assertTrue(ops.bookmarks.all { it.third == "capture-record" })
        assertTrue(ops.bookmarks.all { it.second.contains("unverified") || it.second.contains("does not verify") || it.second.contains("not proof") })
        ops.status.value = ops.status.value.copy(chunkCount = 1)
        shadowOf(Looper.getMainLooper()).idle(); assertEquals(1, service.notice.calls)
    }
    @Test fun failedNoticeNeverClaimsSuccessfulGenerationOrRemoteConsent() {
        service.notice.fail = true
        start(CallCaptureMetadata(consentAffirmed = true, noticeRequested = true).encode())
        ops.status.value = ops.status.value.copy(captureReady = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("LOCAL_NOTICE_REQUESTED", "LOCAL_NOTICE_FAILED"), ops.bookmarks.map { it.first })
        assertTrue(ops.bookmarks.last().second.contains("unverified"))
    }
    @Test fun oldCallStopAndBookmarkCannotAffectAnotherSession() {
        start()
        ops.status.value = RecordingStatus(isRecording = true, incidentId = "different-record")
        for (action in listOf(ForensicRecorderService.ACTION_STOP, ForensicRecorderService.ACTION_BOOKMARK)) {
            service.onStartCommand(Intent().apply { this.action = action; putExtra("incidentId", "capture-record") }, 0, 2)
        }
        assertEquals(0, ops.stopCalls); assertTrue(ops.bookmarks.isEmpty())
    }
    @Test fun oldNoticeCompletionCannotBookmarkANewerSession() {
        val gate = CompletableDeferred<Unit>(); service.notice.gate = gate
        start(CallCaptureMetadata(consentAffirmed = true, noticeRequested = true).encode())
        ops.status.value = ops.status.value.copy(captureReady = true)
        shadowOf(Looper.getMainLooper()).idle()
        val initial = ops.bookmarks.toList()
        ops.status.value = RecordingStatus(isRecording = true, captureReady = true, incidentId = "new-record")
        gate.complete(Unit); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(initial, ops.bookmarks)
    }
    @Test fun stopCancelsNoticeAndReleasesLocalPlaybackBeforeItCanFinish() {
        service.notice.gate = CompletableDeferred()
        start(CallCaptureMetadata(consentAffirmed = true, noticeRequested = true).encode())
        ops.status.value = ops.status.value.copy(captureReady = true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, service.notice.calls)
        assertFalse(service.notice.released)
        service.onStartCommand(Intent().apply {
            action = ForensicRecorderService.ACTION_STOP
            putExtra("incidentId", "capture-record")
        }, 0, 2)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, ops.stopCalls)
        assertTrue(service.notice.released)
        assertFalse(ops.bookmarks.any { it.first == "LOCAL_NOTICE_GENERATION_ENDED" })
    }
    @Test fun storedReceiptsBindExactRequestsAndRetainLatestCreationAcrossLateResults() {
        val old = receipts.request(); val newer = receipts.request()
        receipts.update(newer, CaptureRequestState.RECORDING, "New capture", "new-record")
        receipts.completeRequest(old, RecordingStatus(incidentId = "old-record", captureRequestId = old, isSealed = true))
        assertEquals(CaptureRequestState.RECORDING, receipts.statuses.value[newer]!!.state)
        assertEquals(newer, receipts.lastRequestId)
        receipts.completeRequest(newer, RecordingStatus(incidentId = "other-record", captureRequestId = newer, isSealed = true))
        assertEquals(CaptureRequestState.RECORDING, receipts.statuses.value[newer]!!.state)
        receipts.completeRequest(newer, RecordingStatus(incidentId = "new-record", captureRequestId = newer, chunkCount = 1, errorMessage = "Transcript pending"))
        assertEquals(CaptureRequestState.PENDING, receipts.statuses.value[newer]!!.state)
        receipts.recordEvidenceSealed("new-record")
        assertEquals(CaptureRequestState.SEALED, receipts.statuses.value[newer]!!.state)
    }
    @Test fun processReopenInterruptsOnlyActiveReceiptsAndRetainsSavedEvidenceIdentity() {
        val active = receipts.request(); receipts.update(active, CaptureRequestState.RECORDING, "Microphone", "saved-call")
        val rejected = receipts.request(); receipts.update(rejected, CaptureRequestState.REJECTED, "Busy")
        val reopened = CaptureRequests.reopenForTests(context)
        assertEquals(CaptureRequestState.INTERRUPTED, reopened.statuses.value[active]!!.state)
        assertEquals("saved-call", reopened.statuses.value[active]!!.incidentId)
        assertEquals(CaptureRequestState.REJECTED, reopened.statuses.value[rejected]!!.state)
        assertEquals(rejected, reopened.lastRequestId)
    }
}

internal class CallTestService : ForensicRecorderService() {
    lateinit var ops: FakeServiceOperations
    lateinit var captures: CaptureRequests
    lateinit var recoveries: RecoveryRequests
    val notice = FakeCallNotice()
    val foregroundTypes = mutableListOf<Int>()
    var foregroundError: Exception? = null
    override val recorderOperations get() = ops
    override val captureRequests get() = captures
    override val recoveryRequests get() = recoveries
    override val noticePlayer get() = notice
    override fun enterForeground(notification: Notification, types: Int) {
        foregroundError?.let { throw it }; foregroundTypes += types; super.enterForeground(notification, types)
    }
}

internal class FakeCallNotice : CallNoticePlayer {
    var calls = 0; var fail = false; var gate: CompletableDeferred<Unit>? = null
    var released = false
    override suspend fun playLocalNotice(onStarted: () -> Unit) {
        calls++
        try { if (fail) error("Local sound unavailable"); onStarted(); gate?.await() }
        finally { released = true }
    }
}
