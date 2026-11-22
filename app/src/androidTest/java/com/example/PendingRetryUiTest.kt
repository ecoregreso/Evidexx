package com.example

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.recorder.*
import com.example.service.ForensicRecorderService
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.io.File

/** Prerecorded speech fixture used to verify the actual Vault retry button and foreground lifecycle. */
@RunWith(AndroidJUnit4::class)
class PendingRetryUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun anotherRecordingDisablesRetryWithReasonThenSavedSpeechCanBeRetried(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        listOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        prepareTestVault(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val fixture = File(context.filesDir, "retry-busy-fixture-${UUID.randomUUID()}.wav")
        instrumentation.context.assets.open("english-chunks/audio_0.wav").use { input -> fixture.outputStream().use { input.copyTo(it) } }
        val fixtureEngine = ForensicRecorderEngine(context, TelemetryManager(context), app.database, scope, Dispatchers.Main,
            audioFactory = { callback, _ -> object : AudioCapture {
                override val isTerminated = true
                override fun start(incidentId: String, scope: CoroutineScope) {}
                override suspend fun stop() { callback(fixture, 5000, 0) }
            } }, voiceFactory = { object : VoiceTranscriber {
                override val isTranscribing = MutableStateFlow(false)
                override val interimCaption = MutableStateFlow("")
                override val recentTranscripts = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
                override fun clearTranscripts() {}
                override fun startTranscribing(startTimeMs: Long) { error("Prepared pending record for busy UI verification") }
                override fun stopTranscribing() {}
            } })
        var activity: MainActivity? = null
        try {
            fixtureEngine.startRecording("AUDIO", "Disposable pending record B for busy retry verification")
            withTimeout(30_000) { fixtureEngine.stopAndSeal().join() }
            val idB = fixtureEngine.status.value.incidentId
            val dao = app.database.evidenceDao()
            val pendingB = assertCaptureStopOutcome(context, idB, "busy_retry_prepared_record_b", fixtureEngine, dao)
            assertFalse(pendingB.sealed)
            activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            compose.onNodeWithTag("navigation_menu").performClick()
            compose.onNodeWithTag("nav_tab_vault").performClick()
            compose.onNodeWithTag("vault_record_$idB").performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("recover_evidence").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("recover_evidence").performScrollTo().assertIsEnabled()
            val beforeAttempt = dao.getLatestTranscriptionAttempt(idB)
            val previousActiveId = app.recorderEngine.status.value.incidentId
            androidx.core.content.ContextCompat.startForegroundService(context,
                Intent(context, ForensicRecorderService::class.java).apply {
                    action = ForensicRecorderService.ACTION_START
                    putExtra("mediaType", "AUDIO")
                    putExtra("title", "Disposable actual recording A during retry UI verification")
                })
            withTimeout(15_000) {
                app.recorderEngine.status.first { it.isRecording && it.incidentId != previousActiveId && it.chunkCount >= 1 }
            }
            val idA = app.recorderEngine.status.value.incidentId
            assertNotEquals(idB, idA)
            compose.onNodeWithTag("recover_evidence").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithTag("recovery_busy_status").assertTextContains("Finish the current recording", substring = true)
            assertEquals("Busy UI must not create a hidden retry attempt for record B", beforeAttempt, dao.getLatestTranscriptionAttempt(idB))
            assertEquals("Busy UI must retain record B's media", pendingB.chunks, dao.getChunksForIncident(idB))
            val stopRequestedAt = android.os.SystemClock.elapsedRealtime()
            context.startService(Intent(context, ForensicRecorderService::class.java).apply {
                action = ForensicRecorderService.ACTION_STOP
                putExtra("incidentId", idA)
            })
            withTimeout(95_000) { app.recorderEngine.status.first { !it.isRecording && !it.isFinalizing } }
            assertCaptureStopOutcome(context, idA, "busy_retry_actual_recording_a_stop", stopRequestedAtMs = stopRequestedAt)
            withTimeout(10_000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
            compose.onNodeWithTag("recover_evidence").performScrollTo().assertIsEnabled()
            compose.onNodeWithTag("recovery_busy_status").assertDoesNotExist()
            compose.onNodeWithTag("recover_evidence").performClick()
            withTimeout(15_000) { app.recorderEngine.status.first { it.incidentId == idB && it.isFinalizing } }
            withTimeout(200_000) { app.recorderEngine.status.first { !it.isFinalizing } }
            assertCompletedRecovery(context, pendingB, "busy_retry_record_b_after_a_finished")
            val incident = dao.getIncidentById(idB)!!
            assertTrue("Enabled retry must persist actual recognized fixture speech", com.example.data.model.parseTranscript(incident.transcript).isNotEmpty())
            withTimeout(10_000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
            compose.onNodeWithTag("recovery_request_status").assertTextContains("completed", substring = true)
        } finally {
            withTimeout(95_000) { app.recorderEngine.stopAndSeal().join() }
            scope.cancel()
            instrumentation.runOnMainSync { activity?.finish() }
        }
    }

    @Test fun vaultRetryRunsInForegroundAndSealsSavedSpeechAfterActivityGoesToBackground() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        prepareTestVault(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val fixture = File(context.filesDir, "retry-ui-fixture-${UUID.randomUUID()}.wav")
        instrumentation.context.assets.open("english-chunks/audio_0.wav").use { input -> fixture.outputStream().use { input.copyTo(it) } }
        val engine = ForensicRecorderEngine(context, TelemetryManager(context), app.database, scope, Dispatchers.Main,
            audioFactory = { callback, _ -> object : AudioCapture {
                override val isTerminated = true
                override fun start(incidentId: String, scope: CoroutineScope) {}
                override suspend fun stop() { callback(fixture, 5000, 0) }
            } }, voiceFactory = { object : VoiceTranscriber {
                override val isTranscribing = MutableStateFlow(false)
                override val interimCaption = MutableStateFlow("")
                override val recentTranscripts = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
                override fun clearTranscripts() {}
                override fun startTranscribing(startTimeMs: Long) { error("Injected unavailable speech model") }
                override fun stopTranscribing() {}
            } })
        var activity: MainActivity? = null
        try {
            engine.startRecording("AUDIO", "Disposable Vault retry UI verification")
            withTimeout(30000) { engine.stopAndSeal().join() }
            assertFalse(engine.status.value.isSealed)
            val id = engine.status.value.incidentId
            val initial = assertCaptureStopOutcome(context, id, "vault_retry_forced_pending", engine, app.database.evidenceDao())
            assertFalse("Fixture must expose the pending branch before the user retries", initial.sealed)
            val original = initial.chunks.single()
            activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            compose.onNodeWithTag("navigation_menu").performClick()
            compose.onNodeWithTag("nav_tab_vault").performClick()
            compose.onNodeWithTag("vault_record_$id").performClick()
            // Detail loads its Room flows asynchronously; Compose being idle does not
            // mean the saved incident has been emitted and its Retry control rendered.
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("recover_evidence").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("recover_evidence").performScrollTo().performClick()
            withTimeout(15000) { app.recorderEngine.status.first { it.incidentId == id && it.isFinalizing } }
            assertTrue(ForensicRecorderService.isServiceRunning)
            instrumentation.runOnMainSync { activity!!.moveTaskToBack(true) }
            withTimeout(200000) { app.recorderEngine.status.first { !it.isFinalizing } }
            assertRecorderActivityBackgrounded()
            assertCompletedRecovery(context, initial, "vault_retry_background")
            assertTrue(app.recorderEngine.status.value.errorMessage, app.recorderEngine.status.value.isSealed)
            assertEquals(original, app.database.evidenceDao().getChunksForIncident(id).single())
            val incident = app.database.evidenceDao().getIncidentById(id)!!
            assertTrue("Actual offline recognition must persist fixture words", com.example.data.model.parseTranscript(incident.transcript).isNotEmpty())
            assertTrue(LedgerVerifier(app.database.evidenceDao()).verifyIncident(app.database.evidenceDao().getBlockForIncident(id)!!) is IntegrityResult.Valid)
            withTimeout(10000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
            val receipt = com.example.service.RecoveryRequests.get(context).statuses.value[id]
            assertEquals("User retry completion must remain visible after background work", com.example.service.RecoveryRequestState.SEALED, receipt?.state)
            assertTrue("User retry must explain its result", receipt?.message.orEmpty().isNotBlank())
        } finally { scope.cancel(); instrumentation.runOnMainSync { activity?.finish() } }
    }
}
