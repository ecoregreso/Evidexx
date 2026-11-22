package com.example

import android.Manifest
import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.data.model.CallCaptureMetadata
import com.example.data.model.CallDirection
import com.example.data.model.TranscriptEntry
import com.example.data.model.parseTranscript
import com.example.export.EvidencePackageExporter
import com.example.service.CaptureRequests
import com.example.service.ForensicRecorderService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

/** Known bilingual human speech enters the actual emulator microphone; no telephone capture claim. */
@RunWith(AndroidJUnit4::class)
class CallLiveSpeechTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun injectedBilingualSpeechAppearsLiveInCallScriptAndSurvivesStopSealAndExport(): Unit = runBlocking {
        Assume.assumeTrue("Requires the isolated emulator gRPC microphone injection harness",
            InstrumentationRegistry.getArguments().getString("callMicrophoneInjection") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        val verification = File(context.getExternalFilesDir(null), "verification").apply { mkdirs() }
        val ready = File(verification, "injection-ready.txt")
        val done = File(verification, "injection-done.txt")
        ready.delete(); done.delete()
        prepareTestVault(context)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val callerName = "Injected bilingual fixture speakers"
        val callerNumber = "+1 555 010 0024"
        val previousRequestId = CaptureRequests.get(context).lastRequestId
        try {
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("home_call_capture").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("home_call_capture").performScrollTo().performClick()
            compose.onNodeWithTag("call_start_recording_button").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithTag("call_title_input").performScrollTo().performTextReplacement("Disposable injected bilingual call documentation")
            compose.onNodeWithTag("call_caller_name").performScrollTo().performTextReplacement(callerName)
            compose.onNodeWithTag("call_caller_number").performScrollTo().performTextReplacement(callerNumber)
            compose.onNodeWithTag("call_direction_unknown").performScrollTo().performClick()
            compose.onNodeWithTag("call_consent_affirmation").performScrollTo().performClick()
            compose.onNodeWithTag("call_start_recording_button").performScrollTo().performClick()
            compose.mainClock.autoAdvance = false
            val active = withTimeout(30_000) {
                app.recorderEngine.status.first { it.isRecording && it.captureReady && it.callCapture != null &&
                    it.captureRequestId.isNotBlank() && it.captureRequestId != previousRequestId }
            }
            val id = active.incidentId
            val requestId = active.captureRequestId
            val dao = app.database.evidenceDao()
            val initial = checkNotNull(dao.getIncidentById(id))
            val metadata = checkNotNull(CallCaptureMetadata.decode(initial.officerOrSubjectInfo))
            assertEquals(callerName, metadata.callerName)
            assertEquals(callerNumber, metadata.callerNumber)
            assertEquals(CallDirection.UNKNOWN, metadata.direction)
            assertTrue(metadata.consentAffirmed)
            assertFalse("This fixture requests no local tone that could obscure injected speech", metadata.noticeRequested)
            withTimeout(10_000) { CaptureRequests.get(context).statuses.first { it[requestId]?.incidentId == id } }
            assertEquals(id, CaptureRequests.get(context).statuses.value[requestId]?.incidentId)
            // The host injects app/src/androidTest/assets/mixed-languages.wav in real time after this handshake.
            val injectionReadyAt = SystemClock.elapsedRealtime()
            ready.writeText(id)
            var firstSavedWordLatencyMs: Long? = null
            val liveEntries: List<TranscriptEntry> = withTimeout(180_000) {
                var entries = emptyList<TranscriptEntry>()
                while (true) {
                    compose.mainClock.advanceTimeBy(64)
                    val status = app.recorderEngine.status.value
                    check(status.incidentId == id && status.captureRequestId == requestId && status.isRecording && !status.isFinalizing) {
                        "Injected call capture stopped before live transcription: ${status.errorMessage}"
                    }
                    entries = parseTranscript(dao.getIncidentById(id)!!.transcript)
                    if (firstSavedWordLatencyMs == null && entries.isNotEmpty())
                        firstSavedWordLatencyMs = SystemClock.elapsedRealtime() - injectionReadyAt
                    val english = entries.any { it.language == "en" && it.text.contains("wizard", true) }
                    val spanish = entries.any { it.language == "es" && (it.text.contains("quijote", true) || it.text.contains("caballero", true)) }
                    val speakers = entries.map { it.speaker }.filter { it != "Speaker unknown" }.distinct()
                    if (english && spanish && speakers.size >= 2) break
                    delay(100)
                }
                entries
            }
            assertTrue("Live script must contain recognized fixture speech", liveEntries.isNotEmpty())
            assertNotNull("First persisted speech latency must be recorded", firstSavedWordLatencyMs)
            assertTrue("Speaker identities remain acoustic estimates", liveEntries.filter { it.speaker != "Speaker unknown" }
                .all { it.speaker.contains("estimated", true) && !it.speaker.contains(callerName) })
            assertTrue("Human-readable script timestamps must refer to captured media", liveEntries.all {
                it.time.startsWith("+") && it.offsetMs in 0..app.recorderEngine.status.value.elapsedMs
            })
            val liveScript = dao.getIncidentById(id)!!.transcript
            assertTrue(liveScript.contains(metadata.humanReadable()))
            compose.mainClock.advanceTimeBy(128)
            compose.scrollLiveNode("transcript_script")
            compose.onNodeWithTag("transcript_script").assertTextContains(liveEntries.first().text, substring = true)
            compose.onNodeWithTag("transcript_status").assertTextContains("segments processed", substring = true)
            assertTrue("Recognized words and languages must exist before Stop", app.recorderEngine.status.value.isRecording)
            withTimeout(90_000) {
                while (!done.exists()) { compose.mainClock.advanceTimeBy(64); delay(100) }
            }
            val proof = File(context.getExternalFilesDir(null), "call-live-speech-verification/$id").apply { mkdirs() }
            File(proof, "live-transcript-before-stop.txt").writeText(liveScript)
            val stopRequestedAt = SystemClock.elapsedRealtime()
            compose.clickLiveNode("call_stop_recording_button")
            withTimeout(95_000) { app.recorderEngine.status.first { it.incidentId == id && !it.isRecording && !it.isFinalizing } }
            val stop = assertCaptureStopOutcome(context, id, "call_bilingual_microphone_stop", stopRequestedAtMs = stopRequestedAt)
            if (!stop.sealed) deliberatelyRecoverPendingTranscript(context, stop, "call_bilingual_microphone_stop")
            val incident = checkNotNull(dao.getIncidentById(id))
            val sealedEntries = parseTranscript(incident.transcript)
            val chunks = dao.getChunksForIncident(id)
            val block = checkNotNull(dao.getBlockForIncident(id))
            assertEquals("Context must survive Stop and any explicit retry exactly", initial.officerOrSubjectInfo, incident.officerOrSubjectInfo)
            assertEquals(stop.chunks, chunks)
            assertTrue(incident.transcript.contains(metadata.humanReadable()))
            assertTrue(sealedEntries.any { it.language == "en" && it.text.contains("wizard", true) })
            assertTrue(sealedEntries.any { it.language == "es" && (it.text.contains("quijote", true) || it.text.contains("caballero", true)) })
            assertTrue(sealedEntries.map { it.speaker }.filter { it != "Speaker unknown" }.distinct().size >= 2)
            assertTrue(sealedEntries.all { it.offsetMs in 0..incident.durationMs })
            assertEquals(2, block.sealVersion)
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            try {
                dao.updateIncident(incident.copy(transcript = incident.transcript + "\nAltered bilingual script"))
                assertTrue("Seal must protect recognized human-readable text", LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered)
            } finally { dao.updateIncident(incident) }
            try {
                dao.updateIncident(incident.copy(officerOrSubjectInfo = metadata.copy(callerName = "Altered participant").encode()))
                assertTrue("Seal must protect user-provided call context", LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered)
            } finally { dao.updateIncident(incident) }
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            val exported = EvidencePackageExporter(context).create(incident, chunks, dao.getBookmarksForIncident(id), block, true)
            try {
                ZipFile(exported).use { zip ->
                    val manifest = JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().readText())
                    assertEquals(incident.officerOrSubjectInfo, manifest.getString("officerOrSubjectInfo"))
                    assertEquals(incident.transcript, manifest.getString("transcript"))
                    assertEquals(incident.transcript, zip.getInputStream(zip.getEntry("transcript.txt")).bufferedReader().readText())
                    assertTrue(manifest.getBoolean("metadataProtected"))
                    assertEquals(chunks.size, manifest.getJSONArray("chunks").length())
                }
                exported.copyTo(File(proof, "call-bilingual-evidence.zip"), overwrite = false)
            } finally { exported.delete() }
            File(proof, "sealed-transcript.txt").writeText(incident.transcript)
            File(proof, "result.json").writeText(JSONObject().put("incidentId", id).put("captureRequestId", requestId)
                .put("injectedFixture", "mixed-languages.wav").put("firstPersistedWordLatencyMs", firstSavedWordLatencyMs)
                .put("bilingualSpeechPersistedBeforeStop", true).put("speakerEstimatesPersistedBeforeStop", true)
                .put("liveEntryCount", liveEntries.size).put("sealedEntryCount", sealedEntries.size)
                .put("initialStop", if (stop.sealed) "sealed" else "pending").put("mediaChunks", chunks.size)
                .put("metadataRetained", true).put("scriptTamperRejected", true).put("callerTamperRejected", true)
                .put("exportMatchedSealedEvidence", true).put("physicalTelephoneCaptureVerified", false).toString(2))
        } finally {
            ready.delete(); done.delete()
            withTimeout(95_000) { app.recorderEngine.stopAndSeal().join() }
            withTimeout(10_000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
            instrumentation.runOnMainSync { activity.finish() }
            compose.mainClock.autoAdvance = true
        }
    }
}
