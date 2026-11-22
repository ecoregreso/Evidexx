package com.example

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.data.local.EvidenceDatabase
import com.example.export.EvidencePackageExporter
import com.example.recorder.*
import com.example.service.ForensicRecorderService
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class VideoEvidenceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val app get() = context.applicationContext as EviddexApplication
    private var activity: MainActivity? = null

    @Before fun setup() {
        listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
    }
    @After fun cleanup() {
        runBlocking { withTimeout(120000) { app.recorderEngine.stopAndSeal().join() } }
        instrumentation.runOnMainSync { activity?.finish() }
        compose.mainClock.autoAdvance = true
    }
    private fun screenshot(name: String) {
        val dir = File(context.getExternalFilesDir(null), "verification").apply { mkdirs() }
        instrumentation.uiAutomation.takeScreenshot().let { bitmap ->
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
    private suspend fun capture(background: Boolean) {
        prepareTestVault(context)
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        compose.waitForIdle()
        val previous = app.recorderEngine.status.value.incidentId
        compose.onNodeWithTag("home_video_capture").performClick()
        compose.mainClock.autoAdvance = false
        withTimeout(30000) {
            while (app.recorderEngine.status.value.incidentId == previous || app.recorderEngine.status.value.elapsedMs < 2500) {
                compose.mainClock.advanceTimeBy(64); delay(100)
                app.recorderEngine.status.value.errorMessage?.let { error(it) }
            }
        }
        assertEquals("VIDEO", app.recorderEngine.status.value.mediaType)
        compose.onNodeWithTag("camera_preview").assertExists()
        screenshot("video-recording")
        val id = app.recorderEngine.status.value.incidentId
        app.recorderEngine.markBookmark("Video moment", "Capture test")
        androidx.core.content.ContextCompat.startForegroundService(context,
            Intent(context, ForensicRecorderService::class.java).apply {
                action = ForensicRecorderService.ACTION_START
                putExtra("mediaType", "AUDIO")
            })
        delay(200)
        assertEquals("Duplicate Start must keep the original video session", id, app.recorderEngine.status.value.incidentId)
        assertEquals("VIDEO", app.recorderEngine.status.value.mediaType)
        val stopRequestedAt = android.os.SystemClock.elapsedRealtime()
        if (background) {
            context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            delay(600)
            val manager = context.getSystemService(NotificationManager::class.java)
            val action = manager.activeNotifications.first { it.id == ForensicRecorderService.NOTIFICATION_ID }.notification.actions.last()
            action.actionIntent.send(); action.actionIntent.send()
        } else compose.clickLiveNode("stop_recording_button")
        withTimeout(95000) { app.recorderEngine.status.first { !it.isRecording && !it.isFinalizing } }
        if (background) assertRecorderActivityBackgrounded()
        val label = if (background) "video_notification_stop" else "video_on_screen_stop"
        val initial = assertCaptureStopOutcome(context, id, label, stopRequestedAtMs = stopRequestedAt)
        if (!initial.sealed) deliberatelyRecoverPendingTranscript(context, initial, label)
        assertTrue(app.recorderEngine.status.value.errorMessage, app.recorderEngine.status.value.isSealed)
        val dao = app.database.evidenceDao()
        val incident = dao.getIncidentById(id)!!
        assertEquals("VIDEO", incident.mediaType)
        val chunks = dao.getChunksForIncident(id)
        assertTrue(chunks.isNotEmpty())
        chunks.forEach { validateVideoWithAudio(File(it.filePath)) }
        val file = File(chunks.first().filePath)
        validateVideoWithAudio(file)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(com.example.security.EvidenceFiles.dataSource(file))
            assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
            assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
            val frame = retriever.getFrameAtTime(1_000_000)
            assertNotNull("Captured video must contain decodable frames", frame)
            frame?.recycle()
        } finally { retriever.release() }
        val block = dao.getBlockForIncident(id)!!
        assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
        val original = file.readBytes()
        try {
            file.writeBytes(original.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() })
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered)
        } finally { file.writeBytes(original) }
        assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
        withTimeout(10000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
        if (!background) {
            compose.mainClock.autoAdvance = true
            // Immediate Stop may show its confirmation dialog; an explicit
            // foreground recovery does not. Exercise the real Vault route in both cases.
            if (compose.onAllNodesWithText("VIEW IN VAULT").fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithText("DISMISS").performClick()
            }
            compose.onNodeWithTag("navigation_menu").performClick()
            compose.onNodeWithTag("nav_tab_vault").performClick()
            compose.onNodeWithTag("vault_search_field").performTextReplacement(incident.caseNumber)
            compose.waitUntil(10000) { compose.onAllNodesWithTag("vault_record_$id").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("vault_record_$id").performScrollTo().performClick()
            compose.waitUntil(15000) { compose.onAllNodesWithTag("video_playback").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("video_playback").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("evidence_play_pause").performScrollTo().performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("Pause recording").fetchSemanticsNodes().isNotEmpty() }
            // Playing intent precedes asynchronous MediaPlayer preparation. Wait
            // for the native clock to advance and bring the video itself into view.
            compose.waitUntil(10000) { compose.onAllNodesWithText("00:01").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("video_playback").performScrollTo().assertIsDisplayed()
            screenshot("video-playback")
            compose.onNodeWithTag("playback_error").assertDoesNotExist()
        }
    }
    @Test fun onScreenVideoStopReportsSealOrPendingRetryWithAutomaticAudioAndDetectsTamper() = runBlocking { capture(false) }

    /** Host streams the attributed bilingual fixture through the emulator microphone. */
    @Test fun bilingualMicrophoneSpeechIsCapturedInCameraVideoAndSealed() = runBlocking {
        Assume.assumeTrue("Requires the isolated emulator microphone injection harness",
            InstrumentationRegistry.getArguments().getString("microphoneInjection") == "true")
        val dir = File(context.getExternalFilesDir(null), "verification").apply { mkdirs() }
        val ready = File(dir, "injection-ready.txt")
        val done = File(dir, "injection-done.txt")
        ready.delete(); done.delete()
        prepareTestVault(context)
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        compose.waitForIdle()
        val previous = app.recorderEngine.status.value.incidentId
        compose.onNodeWithTag("home_video_capture").performClick()
        compose.mainClock.autoAdvance = false
        withTimeout(30000) {
            while (app.recorderEngine.status.value.incidentId == previous || app.recorderEngine.status.value.elapsedMs < 1500) {
                compose.mainClock.advanceTimeBy(64); delay(100)
                app.recorderEngine.status.value.errorMessage?.let { error(it) }
            }
        }
        ready.writeText("Camera and microphone are recording")
        withTimeout(90000) {
            while (!done.exists()) { compose.mainClock.advanceTimeBy(64); delay(100) }
        }
        delay(1000)
        val stopRequestedAt = android.os.SystemClock.elapsedRealtime()
        compose.clickLiveNode("stop_recording_button")
        withTimeout(95000) { app.recorderEngine.status.first { !it.isRecording && !it.isFinalizing } }
        val id = app.recorderEngine.status.value.incidentId
        val initial = assertCaptureStopOutcome(context, id, "video_bilingual_microphone_stop", stopRequestedAtMs = stopRequestedAt)
        if (!initial.sealed) deliberatelyRecoverPendingTranscript(context, initial, "video_bilingual_microphone_stop")
        assertTrue(app.recorderEngine.status.value.errorMessage, app.recorderEngine.status.value.isSealed)
        val dao = app.database.evidenceDao()
        val incident = dao.getIncidentById(id)!!
        val lines = app.recorderEngine.transcriber.recentTranscripts.value
        File(dir, "camera-microphone-speech-result.txt").writeText(incident.transcript)
        val chunks = dao.getChunksForIncident(id)
        val media = File(chunks.single().filePath)
        media.copyTo(File(dir, "camera-microphone.mp4"), overwrite = true)
        validateVideoWithAudio(media)
        assertTrue("Captured microphone speech must include English", lines.any { it.language == "en" && it.text.contains("wizard", true) })
        assertTrue("Captured microphone speech must include Spanish", lines.any { it.language == "es" && (it.text.contains("quijote", true) || it.text.contains("caballero", true)) })
        assertEquals("Speaker 1 (estimated)", lines.first().speaker)
        assertTrue(lines.any { it.language == "es" && it.speaker == "Speaker 2 (estimated)" })
        assertEquals("Speaker 1 (estimated)", lines.last().speaker)
        assertTrue(lines.all { it.timestampMs - incident.timestamp in 0..incident.durationMs })
        val block = dao.getBlockForIncident(id)!!
        assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
        dao.updateIncident(incident.copy(transcript = incident.transcript + "changed"))
        try { assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered) }
        finally { dao.updateIncident(incident) }
        ready.delete(); done.delete()
        Unit
    }
    @Test fun backgroundVideoStopReportsSealOrPendingRetryAndSealsExactlyOnce() = runBlocking {
        val before = app.database.evidenceDao().getLedgerBlocksSnapshot().size
        capture(true)
        assertEquals(before + 1, app.database.evidenceDao().getLedgerBlocksSnapshot().size)
    }

    @Test fun mp4SpeechUsesProductionStopBudgetThenExplicitRetryAndVerifiesTwoSpeakers() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, EvidenceDatabase::class.java).build()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val file = File(context.cacheDir, "human-speech.mp4")
        instrumentation.context.assets.open("two-speakers.mp4").use { source -> file.outputStream().use { source.copyTo(it) } }
        val engine = ForensicRecorderEngine(context, TelemetryManager(context), db, scope, Dispatchers.Main,
            videoFactory = { callback, _ -> object : AudioCapture {
                override val isTerminated = true // Fixture owns no native capture resources.
                override fun start(incidentId: String, scope: CoroutineScope) {}
                override suspend fun stop() { callback(file, 29000L, 0) }
            } })
        try {
            engine.startRecording("VIDEO", "Human speech fixture")
            engine.awaitCaptureInitialized()
            val stopRequestedAt = android.os.SystemClock.elapsedRealtime()
            withTimeout(95000) { engine.stopAndSeal().join() }
            val dao = db.evidenceDao()
            val initial = assertCaptureStopOutcome(context, engine.status.value.incidentId, "video_mp4_fixture_stop", engine, dao, stopRequestedAtMs = stopRequestedAt)
            if (!initial.sealed) {
                withTimeout(200000) { engine.recoverAndSeal(initial.incidentId).join() }
                assertCompletedRecovery(context, initial, "video_mp4_fixture_stop", engine, dao)
            }
            assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
            val incident = dao.getIncidentById(engine.status.value.incidentId)!!
            val lines = engine.transcriber.recentTranscripts.value
            android.util.Log.i("EVIDDEX_VIDEO_TEST", lines.joinToString("\n") { "${it.relativeTime} ${it.speaker}: ${it.text}" })
            val report = File(context.getExternalFilesDir(null), "verification/speech-result.txt")
            report.parentFile!!.mkdirs(); report.writeText(incident.transcript)
            assertTrue("Expected human speech from the recorded AAC audio", lines.size >= 3)
            assertTrue(lines.any { it.text.contains("wizard", true) })
            assertTrue(lines.any { it.text.contains("english", true) && it.text.contains("french", true) })
            assertEquals("Speaker 1 (estimated)", lines.first().speaker)
            assertTrue("Second human reader must get a different speaker label", lines.any { it.speaker == "Speaker 2 (estimated)" })
            assertEquals("Returning reader must retain original label", "Speaker 1 (estimated)", lines.last().speaker)
            assertTrue(lines.all { incident.transcript.contains(it.text) && incident.transcript.contains(it.speaker) })
            assertTrue("Speech timestamps must remain within the recorded media duration", lines.all { it.timestampMs - incident.timestamp in 0..incident.durationMs })
            val endTimes = lines.map { line -> Regex("\\+(\\d+):(\\d+)\\.(\\d+)").findAll(line.relativeTime).last().groupValues.let { it[1].toLong() * 60000 + it[2].toLong() * 1000 + it[3].toLong() } }
            assertTrue(endTimes.all { it <= incident.durationMs + 100 })
            val block = dao.getBlockForIncident(incident.id)!!
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            dao.updateIncident(incident.copy(transcript = incident.transcript.replace("Speaker 2", "Speaker 1")))
            assertTrue("Speaker attribution must be covered by seal", LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered)
            dao.updateIncident(incident)
        } finally { scope.cancel(); db.close(); file.delete() }
    }
}
