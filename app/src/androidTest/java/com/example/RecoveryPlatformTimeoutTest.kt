package com.example

import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.recorder.*
import com.example.service.ForensicRecorderService
import com.example.service.RecoveryRequestState
import com.example.service.RecoveryRequests
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assume
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream
import java.util.UUID

/**
 * Actual Android timeout delivery, gated for a disposable API 35+ emulator.
 * The host must temporarily set data_sync_fgs_timeout_duration to <= 1000ms
 * and restore its original value after this test. Ordinary suites skip it.
 */
@RunWith(AndroidJUnit4::class)
class RecoveryPlatformTimeoutTest {
    @Test fun androidDataSyncTimeoutStopsForegroundServiceAndRetainsPendingMedia() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        Assume.assumeTrue("Run only with the isolated platform timeout harness",
            InstrumentationRegistry.getArguments().getString("foregroundTimeoutTest") == "true")
        Assume.assumeTrue("Data-sync timeout callback requires Android 15+", Build.VERSION.SDK_INT >= 35)
        val configuredTimeout = instrumentation.uiAutomation.executeShellCommand(
            "device_config get activity_manager data_sync_fgs_timeout_duration"
        ).use { descriptor -> FileInputStream(descriptor.fileDescriptor).bufferedReader().readText().trim().toLongOrNull() }
        check(configuredTimeout != null && configuredTimeout in 1..1000) {
            "Configure the disposable emulator's data_sync_fgs_timeout_duration to 1..1000ms before running; restore it afterward."
        }
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        prepareTestVault(context)
        val fixture = File(context.filesDir, "platform-timeout-${UUID.randomUUID()}.mp4")
        instrumentation.context.assets.open("two-speakers.mp4").use { input -> fixture.outputStream().use { input.copyTo(it) } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val fixtureEngine = ForensicRecorderEngine(context, TelemetryManager(context), app.database, scope, Dispatchers.Main,
            videoFactory = { callback, _ -> object : AudioCapture {
                override val isTerminated = true
                override fun start(incidentId: String, scope: CoroutineScope) {}
                override suspend fun stop() { callback(fixture, 29_000, 0) }
            } }, voiceFactory = { object : VoiceTranscriber {
                override val isTranscribing = MutableStateFlow(false)
                override val interimCaption = MutableStateFlow("")
                override val recentTranscripts = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
                override fun clearTranscripts() {}
                override fun startTranscribing(startTimeMs: Long) { error("Prepared pending speech for platform timeout verification") }
                override fun stopTranscribing() {}
            } })
        var activity: MainActivity? = null
        try {
            fixtureEngine.startRecording("VIDEO", "Disposable Android recovery timeout verification")
            withTimeout(90_000) { fixtureEngine.stopAndSeal().join() }
            val id = fixtureEngine.status.value.incidentId
            val initial = assertCaptureStopOutcome(context, id, "platform_timeout_prepared_pending", fixtureEngine, app.database.evidenceDao())
            assertFalse(initial.sealed)
            activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            val receipts = RecoveryRequests.get(context)
            val requestId = receipts.request(id)
            ContextCompat.startForegroundService(context, Intent(context, ForensicRecorderService::class.java).apply {
                action = ForensicRecorderService.ACTION_RECOVER
                putExtra("incidentId", id)
                putExtra(ForensicRecorderService.EXTRA_RECOVERY_REQUEST_ID, requestId)
            })
            withTimeout(15_000) { app.recorderEngine.status.first { it.incidentId == id && it.isRecovering } }
            instrumentation.runOnMainSync { activity!!.moveTaskToBack(true) }
            val receipt = withTimeout(15_000) {
                receipts.statuses.first { it[id]?.requestId == requestId && it[id]?.state == RecoveryRequestState.PAUSED }[id]!!
            }
            assertTrue("Platform timeout must explain why retry paused", receipt.message.contains("Android ended"))
            withTimeout(5_000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
            assertFalse("Timed-out service must remove its foreground notification",
                context.getSystemService(android.app.NotificationManager::class.java).activeNotifications.any {
                    it.id == ForensicRecorderService.NOTIFICATION_ID
                })
            // Foreground teardown must happen promptly; journal cleanup is allowed
            // to finish separately while the engine blocks another recording.
            withTimeout(90_000) { app.recorderEngine.status.first { !it.isRecording && !it.isFinalizing } }
            assertRecorderActivityBackgrounded()
            val pending = assertCaptureStopOutcome(context, id, "platform_timeout_pending", phase = "platform_timeout")
            assertFalse("Android timeout must not claim successful sealing", pending.sealed)
            assertEquals("Android timeout must retain every original chunk", initial.chunks, pending.chunks)
            assertEquals("Platform-specific receipt must survive later cancellation callbacks", RecoveryRequestState.PAUSED,
                receipts.statuses.value[id]?.state)
        } finally {
            if (app.recorderEngine.status.value.isRecovering) {
                app.recorderEngine.pauseRecovery()
                withTimeout(90_000) { app.recorderEngine.stopAndSeal().join() }
            }
            scope.cancel()
            instrumentation.runOnMainSync { activity?.finish() }
            // The fixture is registered evidence on this disposable device; retain it.
        }
    }
}
