package com.example

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.service.ForensicRecorderService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RecorderServiceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val app get() = context.applicationContext as EviddexApplication
    private var activity: MainActivity? = null

    @Before fun setup() {
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        // Revoke camera/location externally before an isolated run. Android kills
        // this instrumentation process when a granted permission is revoked here.
        prepareTestVault(context)
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        compose.waitForIdle()
        compose.onNodeWithTag("navigation_menu").performClick()
        compose.onNodeWithTag("nav_tab_recorder").performClick()

    }

    @After fun cleanup() {
        runBlocking { withTimeout(120000) { app.recorderEngine.stopAndSeal().join() } }
        instrumentation.runOnMainSync { activity?.finish() }
        compose.mainClock.autoAdvance = true
    }

    @Test fun notificationStopWhileBackgroundedPreservesFinalAudioAndReportsSealOrExplicitRetry() = runBlocking {
        val before = app.database.evidenceDao().getLedgerBlocksSnapshot().size
        val previousId = app.recorderEngine.status.value.incidentId
        compose.onNodeWithTag("start_recording_button").performScrollTo().performClick()
        compose.mainClock.autoAdvance = false
        withTimeout(15000) { app.recorderEngine.status.first { it.isRecording && it.incidentId != previousId && it.chunkCount >= 1 } }
        delay(1000)
        val id = app.recorderEngine.status.value.incidentId
        context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        delay(250)
        val manager = context.getSystemService(NotificationManager::class.java)
        val action = manager.activeNotifications.first { it.id == ForensicRecorderService.NOTIFICATION_ID }.notification.actions.last()
        val stopRequestedAt = android.os.SystemClock.elapsedRealtime()
        action.actionIntent.send()
        action.actionIntent.send()
        withTimeout(95000) { app.recorderEngine.status.first { !it.isRecording && !it.isFinalizing } }
        assertRecorderActivityBackgrounded()
        val initial = assertCaptureStopOutcome(context, id, "audio_notification_stop", stopRequestedAtMs = stopRequestedAt)
        if (!initial.sealed) deliberatelyRecoverPendingTranscript(context, initial, "audio_notification_stop")
        assertTrue(app.recorderEngine.status.value.errorMessage, app.recorderEngine.status.value.isSealed)
        val dao = app.database.evidenceDao()
        val incident = dao.getIncidentById(id)!!
        val chunks = dao.getChunksForIncident(id)
        assertTrue(chunks.size >= 2)
        assertTrue("Final partial chunk must be preserved", chunks.last().durationMs in 1..4999)
        assertEquals(chunks.sumOf { it.byteLength }, incident.totalSizeBytes)
        chunks.forEach {
            val bytes = com.example.security.EvidenceFiles.bytes(File(it.filePath))
            assertEquals("RIFF", String(bytes.copyOfRange(0, 4)))
            assertEquals("WAVE", String(bytes.copyOfRange(8, 12)))
            assertEquals(it.byteLength, bytes.size.toLong())
        }
        val block = dao.getBlockForIncident(id)!!
        assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
        assertEquals(before + 1, dao.getLedgerBlocksSnapshot().size)
        withTimeout(5000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
        assertFalse(manager.activeNotifications.any { it.id == ForensicRecorderService.NOTIFICATION_ID })
        val file = File(chunks.last().filePath)
        val original = file.readBytes()
        try {
            file.delete()
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered)
        } finally { file.writeBytes(original) }
    }

    @Test fun onScreenStopReportsCompleteOrPendingAndExplicitRetryRemovesForegroundService() = runBlocking {
        val previousId = app.recorderEngine.status.value.incidentId
        compose.onNodeWithTag("start_recording_button").performScrollTo().performClick()
        compose.mainClock.autoAdvance = false
        withTimeout(15000) { app.recorderEngine.status.first { it.isRecording && it.incidentId != previousId && it.chunkCount >= 1 } }
        delay(500)
        // The live clock/telemetry continually changes; advance frames explicitly for the stop action.
        compose.mainClock.autoAdvance = false
        val stopRequestedAt = android.os.SystemClock.elapsedRealtime()
        compose.clickLiveNode("stop_recording_button")
        withTimeout(95000) { app.recorderEngine.status.first { !it.isRecording && !it.isFinalizing } }
        val id = app.recorderEngine.status.value.incidentId
        val initial = assertCaptureStopOutcome(context, id, "audio_on_screen_stop", stopRequestedAtMs = stopRequestedAt)
        if (!initial.sealed) deliberatelyRecoverPendingTranscript(context, initial, "audio_on_screen_stop")
        assertTrue(app.recorderEngine.status.value.errorMessage, app.recorderEngine.status.value.isSealed)
        val block = app.database.evidenceDao().getBlockForIncident(app.recorderEngine.status.value.incidentId)!!
        assertTrue(LedgerVerifier(app.database.evidenceDao()).verifyIncident(block) is IntegrityResult.Valid)
        withTimeout(5000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
    }
}
