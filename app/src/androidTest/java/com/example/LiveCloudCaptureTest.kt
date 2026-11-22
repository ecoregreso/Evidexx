package com.example

import android.Manifest
import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cloud.EvidenceCloudBackup
import com.example.cloud.awaitCloud
import com.example.crypto.*
import com.example.service.ForensicRecorderService
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

/** The host feeds only prerecorded human speech into an isolated virtual microphone. */
@RunWith(AndroidJUnit4::class)
class LiveCloudCaptureTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun actualCameraSpeechSavesToCloudBeforeStopThenSeals() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        Assume.assumeTrue("Requires the isolated virtual microphone harness", InstrumentationRegistry.getArguments().getString("liveCloudCapture") == "true")
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        val account = JSONObject(File(context.filesDir, "cloud-test.json").readText())
        val auth = EvidenceCloudBackup.auth(context)
        auth.signInWithEmailAndPassword(account.getString("email"), account.getString("password")).awaitCloud()
        val config = EvidenceCloudBackup.config(context)
        val cloud = FirebaseFirestore.getInstance(EvidenceCloudBackup.firebase(context), config.getString("firestoreDatabaseId"))
        listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS).forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it) }
        val proof = File(context.getExternalFilesDir(null), "live-verification").apply { mkdirs() }
        val ready = File(proof, "injection-ready.txt"); val done = File(proof, "injection-done.txt")
        ready.delete(); done.delete()
        prepareTestVault(context)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            compose.waitForIdle(); compose.onNodeWithTag("home_video_capture").performClick(); compose.mainClock.autoAdvance = false
            withTimeout(30000) { while (app.recorderEngine.status.value.elapsedMs < 1500) { compose.mainClock.advanceTimeBy(64); delay(100); app.recorderEngine.status.value.errorMessage?.let { error(it) } } }
            val id = app.recorderEngine.status.value.incidentId
            ready.writeText(id)
            val index = cloud.collection("users").document(auth.currentUser!!.uid).collection("evidence").document(id)
            withTimeout(120000) {
                while (true) {
                    compose.mainClock.advanceTimeBy(64)
                    val record = index.get(Source.SERVER).awaitCloud()
                    if ((record.getLong("chunksCount") ?: 0) >= 1 && record.getString("captureState") == "recording") break
                    delay(1000)
                }
            }
            assertTrue("Cloud must contain captured segments while recording is still active", app.recorderEngine.status.value.isRecording)
            assertFalse(app.recorderEngine.status.value.isSealed)
            val live = index.get(Source.SERVER).awaitCloud()
            val manifestRef = FirebaseStorage.getInstance(EvidenceCloudBackup.firebase(context)).reference.child(live.getString("manifestStorageKey")!!)
            val manifestBytes = manifestRef.getBytes(8 * 1024 * 1024).awaitCloud()
            assertEquals(live.getString("manifestSha256"), Sha256Util.hashBytes(manifestBytes))
            assertFalse(JSONObject(String(manifestBytes)).getBoolean("isSealed"))
            File(proof, "cloud-before-stop.json").writeBytes(manifestBytes)
            withTimeout(120000) { while (!done.exists()) { compose.mainClock.advanceTimeBy(64); delay(100) } }
            // This also proves a human-readable transcript is produced before Stop, not just afterwards.
            withTimeout(180000) { while (app.recorderEngine.transcriber.recentTranscripts.value.isEmpty()) { compose.mainClock.advanceTimeBy(64); delay(250) } }
            assertTrue(app.recorderEngine.status.value.isRecording)
            app.recorderEngine.markBookmark("Live cloud checkpoint")
            compose.clickLiveNode("stop_recording_button")
            withTimeout(300000) { app.recorderEngine.status.first { !it.isRecording && !it.isFinalizing } }
            assertTrue(app.recorderEngine.status.value.errorMessage, app.recorderEngine.status.value.isSealed)
            val dao = app.database.evidenceDao(); val incident = dao.getIncidentById(id)!!
            File(proof, "transcript.txt").writeText(incident.transcript)
            val lines = app.recorderEngine.transcriber.recentTranscripts.value
            assertTrue("English microphone speech must be retained", lines.any { it.text.contains("wizard", true) })
            assertTrue("Spanish microphone speech must be retained", lines.any { (it.text.contains("quijote", true) || it.text.contains("caballero", true)) })
            assertTrue("More than one speaker must be logged", lines.map { it.speaker }.filter { it != "Speaker unknown" }.distinct().size >= 2)
            assertTrue("Expected multiple playable saved video segments", dao.getChunksForIncident(id).size >= 4)
            val block = dao.getBlockForIncident(id)!!
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            withTimeout(240000) { while (index.get(Source.SERVER).awaitCloud().getString("captureState") != "sealed") delay(1000) }
            val first = File(dao.getChunksForIncident(id).first().filePath)
            val original = first.readBytes()
            try { first.writeBytes(original.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }); assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered) }
            finally { first.writeBytes(original) }
            dao.updateIncident(incident.copy(transcript = incident.transcript + "changed"))
            try { assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered) }
            finally { dao.updateIncident(incident) }
            val final = index.get(Source.SERVER).awaitCloud()
            File(proof, "cloud-record.json").writeText(JSONObject(final.data!!).toString(2))
            File(proof, "result.txt").writeText("Real camera + microphone capture passed. Cloud segments existed before Stop. Live speech existed before Stop. English and Spanish human speech and multiple speakers retained. Stop sealed all segments. Media and transcript tampering rejected. Final cloud package ready for desktop verification.\nIncident: $id\n")
            instrumentation.uiAutomation.takeScreenshot().let { image -> File(proof, "sealed.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }; image.recycle() }
        } finally {
            withTimeout(300000) { app.recorderEngine.stopAndSeal().join() }
            instrumentation.runOnMainSync { activity.finish() }; compose.mainClock.autoAdvance = true
        }
    }
}
