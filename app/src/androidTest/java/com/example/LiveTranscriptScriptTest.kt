package com.example

import android.Manifest
import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.*
import com.example.export.EvidencePackageExporter
import com.example.recorder.ForensicVoiceTranscriber
import com.example.service.ForensicRecorderService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class LiveTranscriptScriptTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun firstFiveSecondSegmentProducesWordsWithoutStopOrMoreAudio() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File(context.cacheDir, "live-first-segment.wav")
        instrumentation.context.assets.open("english-chunks/audio_0.wav").use { input -> file.outputStream().use { input.copyTo(it) } }
        val transcriber = ForensicVoiceTranscriber(context)
        val started = SystemClock.elapsedRealtime()
        try {
            transcriber.startTranscribing(0); launch { transcriber.submitSavedMedia(file) }
            val lines = withTimeout(15000) { transcriber.recentTranscripts.first { it.isNotEmpty() } }
            assertTrue("Speech must appear while transcription is still running", transcriber.isTranscribing.value)
            assertTrue(lines.any { it.text.contains("wizard", true) })
            val proof = File(context.getExternalFilesDir(null), "script-verification/first-segment.txt")
            proof.parentFile!!.mkdirs()
            proof.writeText("First saved line after ${SystemClock.elapsedRealtime() - started} ms\n${lines.joinToString { it.text }}")
        } finally { transcriber.finishTranscribing(); file.delete() }
    }

    @Test fun microphoneWordsAppearLiveAndRemainInSavedScriptAndSeal() = runBlocking {
        Assume.assumeTrue("Requires isolated microphone harness", InstrumentationRegistry.getArguments().getString("liveScript") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        val video = InstrumentationRegistry.getArguments().getString("captureMode") == "VIDEO"
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        val proof = File(context.getExternalFilesDir(null), "live-verification").apply { mkdirs() }
        val ready = File(proof, "injection-ready.txt"); val done = File(proof, "injection-done.txt")
        ready.delete(); done.delete()
        prepareTestVault(context)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            compose.waitForIdle()
            compose.onNodeWithTag(if (video) "home_video_capture" else "home_audio_capture").performClick()
            compose.mainClock.autoAdvance = false
            withTimeout(20000) {
                while (!ForensicRecorderService.isServiceRunning || app.recorderEngine.status.value.elapsedMs < 1500) {
                    compose.mainClock.advanceTimeBy(64); delay(100)
                }
            }
            val id = app.recorderEngine.status.value.incidentId
            val started = SystemClock.elapsedRealtime(); ready.writeText(id)
            withTimeout(15000) {
                while (app.recorderEngine.transcriber.recentTranscripts.value.isEmpty()) {
                    compose.mainClock.advanceTimeBy(64); delay(100)
                }
            }
            val latency = SystemClock.elapsedRealtime() - started
            assertTrue(app.recorderEngine.status.value.isRecording)
            val firstWords = app.recorderEngine.transcriber.recentTranscripts.value.first().text
            val dao = app.database.evidenceDao()
            val live = withTimeout(5000) { dao.getIncidentFlowById(id).first { it?.transcript?.contains(firstWords) == true } }!!
            compose.mainClock.advanceTimeBy(128)
            compose.onNodeWithTag("transcript_script").assertTextEquals(live.transcript)
            withTimeout(90000) { while (!done.exists()) { compose.mainClock.advanceTimeBy(64); delay(100) } }
            compose.clickLiveNode("stop_recording_button")
            withTimeout(180000) { app.recorderEngine.status.first { !it.isRecording && !it.isFinalizing } }
            assertTrue(app.recorderEngine.status.value.errorMessage, app.recorderEngine.status.value.isSealed)
            val incident = dao.getIncidentById(id)!!
            assertTrue(incident.transcript.contains(firstWords))
            assertTrue(incident.transcript.contains("language=en"))
            assertTrue(incident.transcript.contains("language=es"))
            assertTrue(incident.transcript.contains("Speaker 2"))
            val block = dao.getBlockForIncident(id)!!
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            val zip = EvidencePackageExporter(context).create(incident, dao.getChunksForIncident(id), dao.getBookmarksForIncident(id), block, true)
            try { ZipFile(zip).use { assertEquals(incident.transcript, it.getInputStream(it.getEntry("transcript.txt")).bufferedReader().readText()) } }
            finally { zip.delete() }
            dao.updateIncident(incident.copy(transcript = incident.transcript + "altered"))
            try { assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered) }
            finally { dao.updateIncident(incident) }
            File(proof, "${if (video) "video" else "audio"}-script-proof.txt").writeText("First live saved words: ${latency}ms after microphone injection readiness\nUI matched Room script before Stop. Export matched stored script. Seal passed; modified script rejected.\n${incident.transcript}")
        } finally {
            withTimeout(180000) { app.recorderEngine.stopAndSeal().join() }
            context.stopService(Intent(context, ForensicRecorderService::class.java))
            instrumentation.runOnMainSync { activity.finish() }; compose.mainClock.autoAdvance = true
        }
    }
    @Test fun silentMicrophoneShowsWarningButStillSavesAndSealsMedia() = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("quietMicrophone") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        prepareTestVault(context)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            compose.waitForIdle(); compose.onNodeWithTag("home_audio_capture").performClick()
            compose.mainClock.autoAdvance = false
            val started = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - started < 12000) { compose.mainClock.advanceTimeBy(128); delay(100) }
            compose.onNodeWithTag("low_audio_warning").assertExists()
            compose.clickLiveNode("stop_recording_button")
            withTimeout(120000) { app.recorderEngine.status.first { !it.isRecording && !it.isFinalizing } }
            assertTrue(app.recorderEngine.status.value.errorMessage, app.recorderEngine.status.value.isSealed)
            val dao = app.database.evidenceDao(); val id = app.recorderEngine.status.value.incidentId
            val record = dao.getIncidentById(id)!!
            assertTrue(record.totalChunks >= 2)
            assertTrue(record.totalSizeBytes > 10000)
            assertTrue(com.example.data.model.parseTranscript(record.transcript).isEmpty())
            assertTrue(LedgerVerifier(dao).verifyIncident(dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
        } finally {
            withTimeout(120000) { app.recorderEngine.stopAndSeal().join() }
            context.stopService(Intent(context, ForensicRecorderService::class.java))
            instrumentation.runOnMainSync { activity.finish() }; compose.mainClock.autoAdvance = true
        }
    }

}
