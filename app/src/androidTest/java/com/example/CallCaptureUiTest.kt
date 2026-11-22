package com.example

import android.Manifest
import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.data.model.CallCaptureMetadata
import com.example.data.model.CallDirection
import com.example.export.EvidencePackageExporter
import com.example.recorder.RecordingStatus
import com.example.service.CaptureRequestState
import com.example.service.CaptureRequests
import com.example.service.ForensicRecorderService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipFile

/** Real microphone evidence pipeline; this test does not establish telephone or remote-party capture. */
@RunWith(AndroidJUnit4::class)
class CallCaptureUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val app get() = context.applicationContext as EviddexApplication
    private var activity: MainActivity? = null

    @Before fun setup() {
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        prepareTestVault(context)
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("home_call_capture").fetchSemanticsNodes().isNotEmpty() }
    }

    @After fun cleanup() {
        runBlocking {
            withTimeout(95_000) { app.recorderEngine.stopAndSeal().join() }
            withTimeout(10_000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
        }
        instrumentation.runOnMainSync { activity?.finish() }
        compose.mainClock.autoAdvance = true
    }

    @Test fun manualCallContextNoticeStopSealAndVaultExportRetainTheExactRecording(): Unit = runBlocking {
        compose.onNodeWithTag("home_call_capture").performScrollTo().performClick()
        compose.onNodeWithTag("call_capture_limitation").assertTextContains("both sides may not be recorded", substring = true)
        compose.onNodeWithTag("call_start_recording_button").performScrollTo().assertIsNotEnabled()
        val unique = UUID.randomUUID().toString().take(8)
        val callerName = "Disposable caller $unique"
        val callerNumber = "+1 555 010 $unique"
        compose.onNodeWithTag("call_title_input").performScrollTo().performTextReplacement("Disposable call documentation $unique")
        compose.onNodeWithTag("call_caller_name").performScrollTo().performTextReplacement(callerName)
        compose.onNodeWithTag("call_caller_number").performScrollTo().performTextReplacement(callerNumber)
        compose.onNodeWithTag("call_direction_outgoing").performScrollTo().performClick()
        compose.onNodeWithTag("call_notice_requested").performScrollTo().performClick()
        compose.onNodeWithTag("call_consent_affirmation").performScrollTo().performClick()
        compose.onNodeWithTag("call_start_recording_button").performScrollTo().assertIsEnabled()
        val requests = CaptureRequests.get(context)
        val previousRequestId = requests.lastRequestId
        val observed = CopyOnWriteArrayList<RecordingStatus>()
        // Collect each synchronous admission transition before native storage/capture work completes.
        val observation = launch(Dispatchers.Unconfined) { app.recorderEngine.status.collect { observed.add(it) } }
        try {
            compose.onNodeWithTag("call_start_recording_button").performClick()
            compose.mainClock.autoAdvance = false
            val requestId = withTimeout(15_000) {
                requests.statuses.first { requests.lastRequestId != null && requests.lastRequestId != previousRequestId }
                checkNotNull(requests.lastRequestId)
            }
            val ready = withTimeout(30_000) {
                app.recorderEngine.status.first { it.captureRequestId == requestId && it.isRecording && it.captureReady }
            }
            val id = ready.incidentId
            val admission = observed.firstOrNull { it.captureRequestId == requestId && it.isRecording && !it.captureReady }
            assertNotNull("An admitted call must publish its exact request and context before claiming ready capture", admission)
            assertEquals(callerName, admission!!.callCapture?.callerName)
            assertEquals(CallDirection.OUTGOING, admission.callCapture?.direction)
            withTimeout(10_000) {
                requests.statuses.first { it[requestId]?.state == CaptureRequestState.RECORDING &&
                    it[requestId]?.incidentId == id && it[requestId]?.message?.contains("active", true) == true }
            }
            assertEquals(id, requests.statuses.value[requestId]?.incidentId)
            assertEquals(CaptureRequestState.RECORDING, requests.statuses.value[requestId]?.state)
            assertTrue("Preparing/running feedback must be retained", requests.statuses.value[requestId]?.message.orEmpty().isNotBlank())
            val dao = app.database.evidenceDao()
            val initialRecord = checkNotNull(dao.getIncidentById(id))
            val contextMetadata = checkNotNull(CallCaptureMetadata.decode(initialRecord.officerOrSubjectInfo))
            assertEquals(ready.callCapture, contextMetadata)
            assertEquals(callerName, contextMetadata.callerName)
            assertEquals(callerNumber, contextMetadata.callerNumber)
            assertEquals(CallDirection.OUTGOING, contextMetadata.direction)
            assertTrue(contextMetadata.consentAffirmed)
            assertTrue(contextMetadata.noticeRequested)
            assertTrue(contextMetadata.consentAffirmedAtMs > 0)
            assertTrue(initialRecord.transcript.contains(contextMetadata.humanReadable()))
            compose.mainClock.advanceTimeBy(128)
            compose.onNodeWithTag("call_capture_status").assert(hasAnyDescendant(hasText("MICROPHONE RECORDING ACTIVE", substring = true)))
            compose.onNodeWithTag("call_request_feedback").assertTextContains("unverified", substring = true)
            withTimeout(30_000) { app.recorderEngine.status.first { it.incidentId == id && it.chunkCount >= 1 } }
            val liveChunks = dao.getChunksForIncident(id)
            assertTrue(liveChunks.isNotEmpty())
            liveChunks.forEach { chunk ->
                val bytes = com.example.security.EvidenceFiles.bytes(File(chunk.filePath))
                assertEquals("RIFF", String(bytes.copyOfRange(0, 4)))
                assertEquals("WAVE", String(bytes.copyOfRange(8, 12)))
            }
            val notice = withTimeout(10_000) {
                var rows = dao.getBookmarksForIncident(id)
                while (rows.none { it.tag in setOf("LOCAL_NOTICE_GENERATION_ENDED", "LOCAL_NOTICE_FAILED", "LOCAL_NOTICE_INTERRUPTED") }) {
                    delay(50); rows = dao.getBookmarksForIncident(id)
                }
                rows.filter { it.tag.startsWith("LOCAL_NOTICE_") }
            }
            assertEquals(1, notice.count { it.tag == "LOCAL_NOTICE_REQUESTED" })
            assertEquals(1, notice.count { it.tag in setOf("LOCAL_NOTICE_GENERATION_ENDED", "LOCAL_NOTICE_FAILED", "LOCAL_NOTICE_INTERRUPTED") })
            if (notice.any { it.tag == "LOCAL_NOTICE_GENERATION_ENDED" })
                assertEquals("An ended tone interval requires a real started acknowledgement", 1, notice.count { it.tag == "LOCAL_NOTICE_GENERATION_STARTED" })
            assertTrue(notice.all { it.notes.contains("unverified", true) || it.notes.contains("does not verify", true) || it.notes.contains("not proof", true) })
            compose.clickLiveNode("call_bookmark_button")
            compose.onNodeWithTag("call_bookmark_notes").performTextReplacement("User supplied call note $unique")
            compose.mainClock.advanceTimeBy(128)
            compose.onNodeWithTag("call_bookmark_notes").assertTextContains("User supplied call note $unique",substring=true)
            compose.onNodeWithTag("call_save_bookmark").performClick()
            compose.mainClock.advanceTimeBy(128)
            try { withTimeout(30_000) {
                while (dao.getBookmarksForIncident(id).none { it.tag == "Important statement" && it.notes == "User supplied call note $unique" }) delay(25)
            } } catch(e:Exception) { android.util.Log.e("EVIDDEX_CALL_UI","Bookmark save failed; engine=${app.recorderEngine.status.value}; saved=${dao.getBookmarksForIncident(id).map { it.tag to it.notes }}",e);throw e }
            val stopRequestedAt = SystemClock.elapsedRealtime()
            compose.clickLiveNode("call_stop_recording_button")
            withTimeout(95_000) { app.recorderEngine.status.first { it.incidentId == id && !it.isRecording && !it.isFinalizing } }
            val initial = assertCaptureStopOutcome(context, id, "call_ui_stop", stopRequestedAtMs = stopRequestedAt)
            assertEquals("Stop must retain caller/context bytes", initialRecord.officerOrSubjectInfo, dao.getIncidentById(id)!!.officerOrSubjectInfo)
            withTimeout(10_000) {
                requests.statuses.first { it[requestId]?.state ==
                    if (initial.sealed) CaptureRequestState.SEALED else CaptureRequestState.PENDING }
            }
            assertEquals(id, requests.statuses.value[requestId]?.incidentId)
            assertEquals(if (initial.sealed) CaptureRequestState.SEALED else CaptureRequestState.PENDING, requests.statuses.value[requestId]?.state)
            if (!initial.sealed) deliberatelyRecoverPendingTranscript(context, initial, "call_ui_stop")
            val incident = checkNotNull(dao.getIncidentById(id))
            val chunks = dao.getChunksForIncident(id)
            val bookmarks = dao.getBookmarksForIncident(id)
            val block = checkNotNull(dao.getBlockForIncident(id))
            assertEquals(2, block.sealVersion)
            assertTrue(chunks.size>=initial.chunks.size)
            assertEquals(initial.chunks,chunks.take(initial.chunks.size))
            assertEquals(initialRecord.officerOrSubjectInfo, incident.officerOrSubjectInfo)
            assertTrue(incident.transcript.contains(contextMetadata.humanReadable()))
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            val altered = listOf(
                incident.copy(officerOrSubjectInfo = contextMetadata.copy(callerName = "Altered caller").encode()),
                incident.copy(officerOrSubjectInfo = contextMetadata.copy(callerNumber = "Altered number").encode()),
                incident.copy(officerOrSubjectInfo = contextMetadata.copy(direction = CallDirection.INCOMING).encode()),
                incident.copy(officerOrSubjectInfo = contextMetadata.copy(noticeRequested = false).encode()),
                incident.copy(transcript = incident.transcript + "\nAltered call script")
            )
            altered.forEach { changed ->
                try {
                    // Only the new disposable incident is modified, and restored after every check.
                    dao.updateIncident(changed)
                    assertTrue("V2 seal must reject altered caller/context or script", LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered)
                } finally { dao.updateIncident(incident) }
            }
            assertTrue("Restored disposable evidence must still verify", LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            val packageFile = EvidencePackageExporter(context).create(incident, chunks, bookmarks, block, true)
            val proof = File(context.getExternalFilesDir(null), "call-ui-verification/$id").apply { mkdirs() }
            try {
                ZipFile(packageFile).use { zip ->
                    val manifest = JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().readText())
                    assertEquals(incident.officerOrSubjectInfo, manifest.getString("officerOrSubjectInfo"))
                    assertEquals(incident.transcript, manifest.getString("transcript"))
                    assertEquals(incident.transcript, zip.getInputStream(zip.getEntry("transcript.txt")).bufferedReader().readText())
                    assertTrue(manifest.getBoolean("metadataProtected"))
                    assertEquals(chunks.size, manifest.getJSONArray("chunks").length())
                    chunks.forEach { assertNotNull(zip.getEntry("media/chunk_${it.chunkIndex}.wav")) }
                }
                packageFile.copyTo(File(proof, "call-evidence.zip"), overwrite = false)
            } finally { packageFile.delete() }
            compose.mainClock.autoAdvance = true
            compose.onNodeWithTag("call_open_saved_evidence").performScrollTo().performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("call_capture_details").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("call_capture_details").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Caller name: $callerName").assertExists()
            compose.onNodeWithText("Caller number: $callerNumber").assertExists()
            File(proof, "result.json").writeText(JSONObject().put("incidentId", id).put("captureRequestId", requestId)
                .put("initialStop", if (initial.sealed) "sealed" else "pending")
                .put("mediaChunks", chunks.size).put("noticeTags", notice.map { it.tag }.joinToString(","))
                .put("callContextPersisted", true).put("metadataTamperRejected", true).put("scriptTamperRejected", true)
                .put("packageRetained", true).put("vaultCallContextDisplayed", true)
                .put("physicalTelephoneCaptureVerified", false).put("liveHumanSpeechVerified", false).toString(2))
        } finally { observation.cancelAndJoin() }
    }

    @Test fun unrelatedMicrophoneRecordingKeepsCallStartDisabledAndHasNoCallStopActions(): Unit = runBlocking {
        val previousId = app.recorderEngine.status.value.incidentId
        ContextCompat.startForegroundService(context, Intent(context, ForensicRecorderService::class.java).apply {
            action = ForensicRecorderService.ACTION_START
            putExtra("mediaType", "AUDIO")
            putExtra("title", "Disposable unrelated microphone capture ${UUID.randomUUID()}")
        })
        compose.mainClock.autoAdvance = false
        val active = withTimeout(30_000) {
            app.recorderEngine.status.first { it.isRecording && it.incidentId != previousId && it.captureReady && it.chunkCount >= 1 }
        }
        val id = active.incidentId
        assertNull(active.callCapture)
        compose.clickLiveNode("home_call_capture")
        compose.onNodeWithTag("call_other_recording_busy").assertTextContains("cannot stop or bookmark", substring = true)
        compose.scrollLiveNode("call_consent_affirmation")
        compose.onNodeWithTag("call_consent_affirmation").performClick()
        compose.scrollLiveNode("call_start_recording_button")
        compose.onNodeWithTag("call_start_recording_button").assertIsNotEnabled()
        compose.onNodeWithTag("call_stop_recording_button").assertDoesNotExist()
        compose.onNodeWithTag("call_bookmark_button").assertDoesNotExist()
        compose.onNodeWithTag("call_capture_status").assert(hasAnyDescendant(hasText("RECORDER BUSY", substring = true)))
        val beforeBookmarks = app.database.evidenceDao().getBookmarksForIncident(id)
        val staleId = "unowned-disposable-${UUID.randomUUID()}"
        context.startService(Intent(context, ForensicRecorderService::class.java).apply {
            action = ForensicRecorderService.ACTION_BOOKMARK; putExtra("incidentId", staleId); putExtra("tag", "Unrelated call bookmark")
        })
        context.startService(Intent(context, ForensicRecorderService::class.java).apply {
            action = ForensicRecorderService.ACTION_STOP; putExtra("incidentId", staleId)
        })
        delay(300)
        assertEquals(id, app.recorderEngine.status.value.incidentId)
        assertTrue("Stale call actions must leave the unrelated recording active", app.recorderEngine.status.value.isRecording)
        assertEquals(beforeBookmarks, app.database.evidenceDao().getBookmarksForIncident(id))
        val stopRequestedAt = SystemClock.elapsedRealtime()
        context.startService(Intent(context, ForensicRecorderService::class.java).apply {
            action = ForensicRecorderService.ACTION_STOP; putExtra("incidentId", id)
        })
        withTimeout(95_000) { app.recorderEngine.status.first { it.incidentId == id && !it.isRecording && !it.isFinalizing } }
        assertCaptureStopOutcome(context, id, "unrelated_capture_call_ui_busy", stopRequestedAtMs = stopRequestedAt)
        withTimeout(10_000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("call_start_recording_button").performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("call_other_recording_busy").assertDoesNotExist()
    }
}
