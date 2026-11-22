package com.example

import android.Manifest
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cloud.EvidenceCloudBackup
import com.example.cloud.awaitCloud
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.crypto.Sha256Util
import com.example.recorder.validateVideoWithAudio
import com.example.security.EvidenceFiles
import com.example.service.ForensicRecorderService
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/** Actual app camera/audio and progressive cloud wiring; no injected microphone speech claim. */
@RunWith(AndroidJUnit4::class)
class LiveProgressiveCloudTest {
    @Test fun actualCameraAndAudioReachCloudWhileRecordingThenPublishVerifiedSealedPackage(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        val credentialsFile = File(context.filesDir, "cloud-test.json")
        check(credentialsFile.isFile) { "Provision only a disposable cloud account on the disposable emulator." }
        val account = JSONObject(credentialsFile.readText())
        check((account.getString("email").startsWith("eviddex-wiring-") || account.getString("email").startsWith("eviddex-twelve-") || account.getString("email").startsWith("eviddex-eight-")) && account.getString("email").endsWith("@example.invalid")) {
            "This test requires the new disposable wiring-verification account."
        }
        listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        prepareTestVault(context)
        val proof = File(context.getExternalFilesDir(null), "verification/progressive-cloud-${UUID.randomUUID()}").apply { mkdirs() }
        val auth = EvidenceCloudBackup.auth(context)
        var activity: MainActivity? = null
        var phase = "sign_in"
        try {
            withTimeout(60_000) { auth.signInWithEmailAndPassword(account.getString("email"), account.getString("password")).awaitCloud() }
            assertEquals("Use exactly the externally provisioned disposable identity", account.getString("uid"), auth.currentUser!!.uid)
            val uid = auth.currentUser!!.uid
            val config = EvidenceCloudBackup.config(context)
            val cloud = FirebaseFirestore.getInstance(EvidenceCloudBackup.firebase(context), config.getString("firestoreDatabaseId"))
            val storage = FirebaseStorage.getInstance(EvidenceCloudBackup.firebase(context))
            activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            val previousId = app.recorderEngine.status.value.incidentId
            phase = "actual_camera_start"
            ContextCompat.startForegroundService(context, Intent(context, ForensicRecorderService::class.java).apply {
                action = ForensicRecorderService.ACTION_START
                putExtra("mediaType", "VIDEO")
                putExtra("title", "Disposable actual progressive camera/cloud verification")
            })
            val recording = withTimeout(45_000) {
                app.recorderEngine.status.first { it.isRecording && !it.isRecovering && it.incidentId != previousId && it.chunkCount >= 1 }
            }
            val id = recording.incidentId
            assertEquals("VIDEO", recording.mediaType)
            val dao = app.database.evidenceDao()
            val index = cloud.collection("users").document(uid).collection("evidence").document(id)
            phase = "progressive_cloud_before_stop"
            val live: DocumentSnapshot = withTimeout(120_000) {
                while (true) {
                    val status = app.recorderEngine.status.value
                    check(status.incidentId == id && status.isRecording && !status.isFinalizing && !status.isSealed) {
                        "Capture ended before progressive cloud saving was observed: ${status.errorMessage}"
                    }
                    val record = index.get(Source.SERVER).awaitCloud()
                    if (record.getString("captureState") == "recording" && (record.getLong("chunksCount") ?: 0) >= 1) return@withTimeout record
                    delay(500)
                }
                @Suppress("UNREACHABLE_CODE")
                error("No progressive cloud receipt")
            }
            assertEquals(false, live.getBoolean("cloudSynced"))
            assertTrue("Camera must still be recording when its cloud receipt arrives", app.recorderEngine.status.value.isRecording)
            assertFalse(app.recorderEngine.status.value.isSealed)
            val pendingFile = File(proof, "pending-manifest.json")
            val pendingKey = checkNotNull(live.getString("manifestStorageKey"))
            storage.reference.child(pendingKey).getFile(pendingFile).awaitCloud()
            assertEquals("Pending manifest download must match its acknowledged SHA-256", live.getString("manifestSha256"), Sha256Util.hashFile(pendingFile))
            val pending = JSONObject(pendingFile.readText())
            assertEquals(id, pending.getString("incidentId"))
            assertFalse("Progressive cloud receipt must describe unsealed evidence", pending.getBoolean("isSealed"))
            assertEquals(live.getLong("chunksCount"), pending.getLong("totalChunks"))
            assertEquals(live.getLong("totalBytes"), pending.getLong("totalSizeBytes"))
            val pendingFirst = pending.getJSONArray("chunks").getJSONObject(0)
            assertEquals(0, pendingFirst.getInt("chunkIndex"))
            val localFirst = dao.getChunksForIncident(id).first()
            assertEquals(localFirst.chunkContentHash, pendingFirst.getString("chunkContentHash"))
            assertEquals(localFirst.byteLength, pendingFirst.getLong("byteLength"))
            // EvidenceCloudBackup publishes immutable media keys using this exact
            // schema. Its current Firestore index has no mediaObjects array.
            val mediaKey = "users/$uid/evidence/$id/chunk_0_${localFirst.chunkContentHash}.mp4"
            val mediaReference = storage.reference.child(mediaKey)
            val metadata = mediaReference.metadata.awaitCloud()
            assertEquals(localFirst.byteLength, metadata.sizeBytes)
            assertEquals(localFirst.chunkContentHash, metadata.getCustomMetadata("sha256"))
            val downloadedFirst = File(proof, "cloud-first-segment.mp4")
            mediaReference.getFile(downloadedFirst).awaitCloud()
            assertEquals(localFirst.byteLength, downloadedFirst.length())
            assertEquals("Cloud media bytes must match the saved camera segment", localFirst.chunkContentHash, Sha256Util.hashFile(downloadedFirst))
            assertArrayEquals("Progressive cloud media must contain the original device bytes", EvidenceFiles.bytes(File(localFirst.filePath)), downloadedFirst.readBytes())
            validateVideoWithAudio(downloadedFirst)
            assertTrue("Recording must remain active throughout the progressive download check", app.recorderEngine.status.value.isRecording)
            assertFalse(app.recorderEngine.status.value.isSealed)
            File(proof, "progressive-receipt.json").writeText(JSONObject().put("incidentId", id)
                .put("captureState", live.getString("captureState")).put("cloudSynced", live.getBoolean("cloudSynced"))
                .put("manifestStorageKey", pendingKey).put("manifestSha256", Sha256Util.hashFile(pendingFile))
                .put("mediaStorageKey", mediaKey).put("mediaSha256", Sha256Util.hashFile(downloadedFirst))
                .put("mediaBytes", downloadedFirst.length()).put("recordingActiveDuringDownload", true).toString(2))
            phase = "original_stop"
            val stopRequestedAt = android.os.SystemClock.elapsedRealtime()
            context.startService(Intent(context, ForensicRecorderService::class.java).apply {
                action = ForensicRecorderService.ACTION_STOP
                putExtra("incidentId", id)
            })
            withTimeout(95_000) { app.recorderEngine.status.first { !it.isRecording && !it.isFinalizing } }
            val initial = assertCaptureStopOutcome(context, id, "live_progressive_cloud_stop", stopRequestedAtMs = stopRequestedAt)
            if (!initial.sealed) {
                phase = "explicit_pending_recovery"
                deliberatelyRecoverPendingTranscript(context, initial, "live_progressive_cloud_stop")
            }
            val incident = dao.getIncidentById(id)!!
            assertTrue(incident.isSealed)
            val block = dao.getBlockForIncident(id)!!
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            phase = "sealed_cloud_package"
            val sealed: DocumentSnapshot = withTimeout(240_000) {
                while (true) {
                    val record = index.get(Source.SERVER).awaitCloud()
                    if (record.getString("captureState") == "sealed" && record.getBoolean("cloudSynced") == true) return@withTimeout record
                    delay(500)
                }
                @Suppress("UNREACHABLE_CODE")
                error("No sealed cloud receipt")
            }
            assertEquals(incident.totalChunks.toLong(), sealed.getLong("chunksCount"))
            assertEquals(incident.totalSizeBytes, sealed.getLong("totalBytes"))
            val archive = File(proof, "sealed-cloud-package.zip")
            storage.reference.child(checkNotNull(sealed.getString("cloudStorageKey"))).getFile(archive).awaitCloud()
            assertEquals("Sealed package download must match its acknowledged SHA-256", sealed.getString("packageSha256"), Sha256Util.hashFile(archive))
            ZipFile(archive).use { zip ->
                val finalManifest = JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().use { it.readText() })
                assertEquals(id, finalManifest.getString("incidentId"))
                assertTrue(finalManifest.getBoolean("isSealed"))
                assertEquals(incident.transcript, finalManifest.getString("transcript"))
                assertEquals(block.blockHash, finalManifest.getJSONObject("seal").getString("blockHash"))
                assertArrayEquals("Final cloud package must retain the segment already saved while recording", downloadedFirst.readBytes(),
                    zip.getInputStream(zip.getEntry("media/chunk_0.mp4")).use { it.readBytes() })
            }
            withTimeout(10_000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
            val result = JSONObject().put("incidentId", id).put("proofDirectory", proof.absolutePath)
                .put("actualAppEngine", true).put("actualCameraWithAudio", true).put("progressiveCloudBeforeStop", true)
                .put("recordingActiveAtProgressiveReceipt", true).put("pendingManifestVerified", true).put("firstMediaVerified", true)
                .put("initialStopOutcome", if (initial.sealed) "sealed" else "pending")
                .put("explicitRecoveryRequired", !initial.sealed).put("finalSealVerified", true).put("sealedCloudPackageVerified", true)
                .put("packageSha256", Sha256Util.hashFile(archive)).put("finalMediaChunks", incident.totalChunks)
                .put("speechAccuracyProof", "Separate prerecorded native English/Spanish and speaker fixtures; no live microphone injection in this test")
            File(proof, "result.json").writeText(result.toString(2))
            android.util.Log.i("EVIDDEX_PROGRESSIVE_CLOUD_TEST", result.toString())
        } catch (error: Exception) {
            android.util.Log.e("EVIDDEX_PROGRESSIVE_CLOUD_TEST", "Failure in $phase; recorder=${app.recorderEngine.status.value}", error)
            throw error
        } finally {
            try { withTimeout(95_000) { app.recorderEngine.stopAndSeal().join() } }
            finally {
                auth.signOut()
                instrumentation.runOnMainSync { activity?.finish() }
            }
            // Retain the new evidence and all downloaded proof files on this disposable device.
        }
    }
}
