package com.example

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.crypto.Sha256Util
import com.example.data.local.EvidenceDao
import com.example.data.model.EvidenceChunk
import com.example.recorder.ForensicRecorderEngine
import com.example.service.ForensicRecorderService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import java.io.File

/** Test-APK-only credential setup for the dedicated emulator; no production bypass. */
fun prepareTestVault(context: Context) {
    val app=context.applicationContext as EviddexApplication
    val deadline=android.os.SystemClock.elapsedRealtime()+60_000
    while(app.storageState.value!=null && android.os.SystemClock.elapsedRealtime()<deadline) Thread.sleep(100)
    check(app.storageState.value==null) { app.storageState.value.orEmpty() }
    val access=app.vaultAccess
    if (!access.configured) access.setPins("", "654321", "987654")
    check(access.unlock("654321") == com.example.security.VaultSession.REAL)
}

data class CaptureStopOutcome(
    val incidentId: String,
    val sealed: Boolean,
    val attemptId: String,
    val chunks: List<EvidenceChunk>
)

/**
 * Assert and retain the original Stop result before any activity reopen or retry.
 * A correct bounded Stop may produce either a complete seal or durable pending
 * speech. A passing test must say which branch it observed.
 */
suspend fun assertCaptureStopOutcome(
    context: Context,
    id: String,
    label: String,
    engine: ForensicRecorderEngine = (context.applicationContext as EviddexApplication).recorderEngine,
    dao: EvidenceDao = (context.applicationContext as EviddexApplication).database.evidenceDao(),
    phase: String = "initial_stop",
    stopRequestedAtMs: Long? = null
): CaptureStopOutcome {
    val status = engine.status.value
    // Capture the return latency before media hashing and integrity verification.
    val stopElapsedMs = stopRequestedAtMs?.let { android.os.SystemClock.elapsedRealtime() - it }
    if (stopElapsedMs != null) assertTrue("Ordinary Stop exceeded its 90-second total budget: ${stopElapsedMs}ms", stopElapsedMs in 0..90_000)
    assertEquals("Stop result must belong to the original incident", id, status.incidentId)
    assertFalse("Capture must have stopped before checking its outcome", status.isRecording)
    assertFalse("Initial Stop outcome must have finished finalization", status.isFinalizing)
    assertFalse("Ordinary Stop must not leave capture ownership unresolved", status.shutdownUnresolved)
    val incident = checkNotNull(dao.getIncidentById(id))
    val chunks = dao.getChunksForIncident(id)
    val attempt = checkNotNull(dao.getLatestTranscriptionAttempt(id))
    assertTrue("Stop must preserve recorded media", chunks.isNotEmpty())
    assertEquals("Every saved segment must remain registered", incident.totalChunks, chunks.size)
    assertEquals("Saved segment indexes must be contiguous", chunks.indices.toList(), chunks.map { it.chunkIndex })
    assertEquals("Media size must agree with the incident", chunks.sumOf { it.byteLength }, incident.totalSizeBytes)
    chunks.forEach { chunk ->
        val media = File(chunk.filePath)
        assertTrue("Saved segment ${chunk.chunkIndex} must exist", media.isFile)
        assertEquals("Saved segment length must be preserved", chunk.byteLength, com.example.security.EvidenceFiles.length(media))
        assertEquals("Saved segment contents must be preserved", chunk.chunkContentHash, Sha256Util.hashFile(media))
    }
    assertEquals("Database and recorder seal state must agree", incident.isSealed, status.isSealed)
    val block = dao.getBlockForIncident(id)
    if (incident.isSealed) {
        assertEquals("Sealing requires a completed speech attempt", "COMPLETE", attempt.state)
        assertEquals("Seal must cover transcription of every saved segment", chunks.size, attempt.processedChunks)
        assertEquals("Published progress must cover every saved segment", chunks.size, status.transcribedChunks)
        assertNotNull("A sealed incident must have a ledger block", block)
        assertTrue("The original Stop seal must verify", LedgerVerifier(dao).verifyIncident(block!!) is IntegrityResult.Valid)
    } else {
        assertEquals("Unsealed speech must be explicitly journaled as pending", "PENDING", attempt.state)
        assertEquals("Pending speech must be visible in recorder status", "PENDING", status.transcriptionState)
        assertTrue("Pending speech must explain why retry is needed", attempt.error.isNotBlank())
        assertNull("Pending speech must not claim a completed seal", block)
    }
    recordCaptureOutcome(context, label, phase, id, incident.isSealed, chunks.size, attempt.processedChunks, attempt.state, stopElapsedMs)
    return CaptureStopOutcome(id, incident.isSealed, attempt.id, chunks)
}

/** One deliberate retry, only after the caller has asserted and logged pending. */
suspend fun deliberatelyRecoverPendingTranscript(context: Context, initial: CaptureStopOutcome, label: String) {
    check(!initial.sealed) { "Only pending Stop outcomes need an explicit retry." }
    val app = context.applicationContext as EviddexApplication
    withTimeout(10_000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
    prepareTestVault(context)
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    // Android requires a foreground user action to start recovery. Reopen only
    // after the initial background Stop result has been recorded above.
    instrumentation.runOnMainSync {
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }
    withTimeout(15_000) {
        while (!withContext(Dispatchers.Main) {
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).any { it is MainActivity }
        }) delay(50)
    }
    val receipts = com.example.service.RecoveryRequests.get(context)
    val requestId = receipts.request(initial.incidentId)
    ContextCompat.startForegroundService(context, Intent(context, ForensicRecorderService::class.java).apply {
        action = ForensicRecorderService.ACTION_RECOVER
        putExtra("incidentId", initial.incidentId)
        putExtra(ForensicRecorderService.EXTRA_RECOVERY_REQUEST_ID, requestId)
    })
    withTimeout(15_000) {
        while (app.database.evidenceDao().getLatestTranscriptionAttempt(initial.incidentId)?.id == initial.attemptId) {
            val receipt = receipts.statuses.value[initial.incidentId]
            check(receipt != null && receipt.requestId == requestId && receipt.state !in listOf(
                com.example.service.RecoveryRequestState.REJECTED, com.example.service.RecoveryRequestState.FAILED,
                com.example.service.RecoveryRequestState.PAUSED, com.example.service.RecoveryRequestState.INTERRUPTED
            )) {
                "Explicit retry was rejected or failed: ${receipt?.message}"
            }
            delay(50)
        }
    }
    withTimeout(200_000) {
        while (app.recorderEngine.status.value.isFinalizing) delay(50)
    }
    assertCompletedRecovery(context, initial, label)
    withTimeout(10_000) {
        while (receipts.statuses.value[initial.incidentId]?.state != com.example.service.RecoveryRequestState.SEALED) delay(25)
    }
    assertEquals("Recovery service must retain a completion receipt for this request", requestId,
        receipts.statuses.value[initial.incidentId]?.requestId)
}

suspend fun assertCompletedRecovery(
    context: Context,
    initial: CaptureStopOutcome,
    label: String,
    engine: ForensicRecorderEngine = (context.applicationContext as EviddexApplication).recorderEngine,
    dao: EvidenceDao = (context.applicationContext as EviddexApplication).database.evidenceDao()
) {
    assertTrue("Explicit recovery must complete: ${engine.status.value.errorMessage}", engine.status.value.isSealed)
    val recoveredChunks=dao.getChunksForIncident(initial.incidentId)
    // Recovery may reconcile a completed, unregistered tail. Every prior row stays exact.
    assertTrue("Recovery must retain every originally registered segment",recoveredChunks.size>=initial.chunks.size)
    assertEquals("Recovery must leave original chunk records unchanged",initial.chunks,recoveredChunks.take(initial.chunks.size))
    val attempt = checkNotNull(dao.getLatestTranscriptionAttempt(initial.incidentId))
    assertNotEquals("A deliberate retry must create a new journal attempt", initial.attemptId, attempt.id)
    assertEquals("COMPLETE", attempt.state)
    assertEquals("Retry must process every retained or reconciled segment",recoveredChunks.size,attempt.processedChunks)
    assertCaptureStopOutcome(context, initial.incidentId, label, engine, dao, phase = "explicit_retry")
}

private fun recordCaptureOutcome(context: Context, label: String, phase: String, id: String, sealed: Boolean, mediaChunks: Int, processed: Int, state: String, stopElapsedMs: Long?) {
    val result = JSONObject().put("test", label).put("phase", phase).put("incidentId", id)
        .put("outcome", if (sealed) "sealed" else "pending").put("savedMediaChunks", mediaChunks)
        .put("submittedChunks", JSONObject.NULL) // This journal exposes processed coverage, not submission count.
        .put("processedChunks", processed).put("transcriptionState", state).put("stopElapsedMs", stopElapsedMs ?: JSONObject.NULL)
    Log.i("EVIDDEX_CAPTURE_OUTCOME", result.toString())
    val directory = File(context.getExternalFilesDir(null), "verification").apply { mkdirs() }
    File(directory, "capture-stop-outcomes.jsonl").appendText(result.toString() + "\n")
}

/** No test-driven activity resume may precede a background Stop outcome assertion. */
suspend fun assertRecorderActivityBackgrounded() {
    val resumedRecorder = withContext(Dispatchers.Main) {
        androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
            .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).any { it is MainActivity }
    }
    assertFalse("Background Stop must finish without reopening the recorder activity", resumedRecorder)
}
