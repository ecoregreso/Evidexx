package com.example

import android.Manifest
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cloud.CloudVaultRestore
import com.example.cloud.EvidenceCloudBackup
import com.example.cloud.awaitCloud
import com.example.crypto.EvidenceSeal
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.crypto.Sha256Util
import com.example.data.model.CallCaptureMetadata
import com.example.data.model.CallDirection
import com.example.security.EvidenceFiles
import com.example.service.CaptureRequests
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

/** Real microphone/cloud pipeline. This does not establish telephone or remote-party capture. */
@RunWith(AndroidJUnit4::class)
class CallCaptureCloudTest {
    @Test fun actualCallMicrophoneContextReachesCloudBeforeStopAndSealedPackageRetainsIt(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        val credentialFile = File(context.filesDir, "cloud-test.json")
        check(credentialFile.isFile) { "Provision only a disposable cloud account on the disposable emulator." }
        val account = JSONObject(credentialFile.readText())
        check(account.getString("email").startsWith("eviddex-wiring-") &&
            account.getString("email").endsWith("@example.invalid")) {
            "This test requires the externally provisioned disposable wiring-verification account."
        }
        listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        prepareTestVault(context)
        val unique = UUID.randomUUID().toString()
        val proof = File(context.filesDir, "verification/call-cloud-$unique").apply { mkdirs() }
        val draft = CallCaptureMetadata(callerName = "María disposable caller ${unique.take(8)}",
            callerNumber = "+1 555 010 ${unique.take(8)}", direction = CallDirection.INCOMING,
            consentAffirmed = true, noticeRequested = true)
        val note = "User-provided disposable call cloud note ${unique.take(8)}"
        val auth = EvidenceCloudBackup.auth(context)
        var activity: MainActivity? = null
        var phase = "sign_in"
        try {
            withTimeout(60_000) {
                auth.signInWithEmailAndPassword(account.getString("email"), account.getString("password")).awaitCloud()
            }
            assertEquals("Use exactly the externally provisioned disposable identity", account.getString("uid"), auth.currentUser!!.uid)
            val uid = auth.currentUser!!.uid
            val config = EvidenceCloudBackup.config(context)
            val cloud = FirebaseFirestore.getInstance(EvidenceCloudBackup.firebase(context), config.getString("firestoreDatabaseId"))
            val storage = FirebaseStorage.getInstance(EvidenceCloudBackup.firebase(context))
            activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            phase = "actual_microphone_start"
            val requests = CaptureRequests.get(context)
            val requestId = requests.request()
            ContextCompat.startForegroundService(context, Intent(context, ForensicRecorderService::class.java).apply {
                action = ForensicRecorderService.ACTION_START
                putExtra("mediaType", "AUDIO")
                putExtra("title", "Disposable call cloud verification ${unique.take(8)}")
                putExtra(ForensicRecorderService.EXTRA_CAPTURE_REQUEST_ID, requestId)
                putExtra(ForensicRecorderService.EXTRA_CALL_METADATA, draft.encode())
            })
            val active = withTimeout(45_000) {
                app.recorderEngine.status.first { it.captureRequestId == requestId && it.isRecording &&
                    !it.isRecovering && it.captureReady && it.chunkCount >= 1 }
            }
            val id = active.incidentId
            assertEquals("AUDIO", active.mediaType)
            val dao = app.database.evidenceDao()
            val initialIncident = checkNotNull(dao.getIncidentById(id))
            val savedContext = checkNotNull(CallCaptureMetadata.decode(initialIncident.officerOrSubjectInfo))
            assertEquals(draft.callerName, savedContext.callerName)
            assertEquals(draft.callerNumber, savedContext.callerNumber)
            assertEquals(draft.direction, savedContext.direction)
            assertTrue(savedContext.consentAffirmed && savedContext.noticeRequested)
            assertTrue("Saved affirmation must use an actual admission timestamp", savedContext.consentAffirmedAtMs > 0)
            assertEquals(savedContext, active.callCapture)
            assertTrue(initialIncident.transcript.contains(savedContext.humanReadable()))
            context.startService(Intent(context, ForensicRecorderService::class.java).apply {
                action = ForensicRecorderService.ACTION_BOOKMARK
                putExtra("incidentId", id); putExtra("tag", "Call verification note"); putExtra("notes", note)
            })
            withTimeout(10_000) {
                while (dao.getBookmarksForIncident(id).none { it.tag == "Call verification note" && it.notes == note }) delay(25)
            }
            val index = cloud.collection("users").document(uid).collection("evidence").document(id)
            phase = "progressive_cloud_before_stop"
            val pendingFile = File(proof, "pending-manifest.json")
            val live: DocumentSnapshot = withTimeout(120_000) {
                while (true) {
                    val status = app.recorderEngine.status.value
                    check(status.incidentId == id && status.isRecording && !status.isFinalizing && !status.isSealed) {
                        "Capture ended before progressive call cloud saving was observed: ${status.errorMessage}"
                    }
                    val receipt = index.get(Source.SERVER).awaitCloud()
                    if (receipt.getString("captureState") == "recording" && (receipt.getLong("chunksCount") ?: 0) >= 1) {
                        val downloaded = File(proof, "pending-${receipt.getString("manifestSha256")}.json")
                        storage.reference.child(checkNotNull(receipt.getString("manifestStorageKey"))).getFile(downloaded).awaitCloud()
                        assertEquals("Pending manifest must match the acknowledged digest", receipt.getString("manifestSha256"), Sha256Util.hashFile(downloaded))
                        val candidate = JSONObject(downloaded.readText())
                        val events = candidate.getJSONArray("bookmarks")
                        val tags = (0 until events.length()).map { events.getJSONObject(it).getString("tag") }
                        if (candidate.getString("officerOrSubjectInfo") == initialIncident.officerOrSubjectInfo &&
                            tags.contains("Call verification note") && tags.contains("LOCAL_NOTICE_REQUESTED") &&
                            tags.any { it in setOf("LOCAL_NOTICE_GENERATION_ENDED", "LOCAL_NOTICE_FAILED", "LOCAL_NOTICE_INTERRUPTED") }) {
                            downloaded.copyTo(pendingFile, overwrite = false)
                            return@withTimeout receipt
                        }
                    }
                    delay(500)
                }
                @Suppress("UNREACHABLE_CODE")
                error("No progressive call cloud receipt")
            }
            val pending = JSONObject(pendingFile.readText())
            assertFalse(pending.getBoolean("isSealed"))
            assertEquals(id, pending.getString("incidentId"))
            assertEquals(initialIncident.officerOrSubjectInfo, pending.getString("officerOrSubjectInfo"))
            assertTrue("Human-readable call context must save during capture", pending.getString("transcript").contains(savedContext.humanReadable()))
            assertTrue("Notice generation events must save in the detailed script", pending.getString("transcript").contains("LOCAL_NOTICE_REQUESTED"))
            assertTrue(pending.getString("transcript").contains(note))
            assertEquals(live.getLong("chunksCount"), pending.getLong("totalChunks"))
            assertEquals(live.getLong("totalBytes"), pending.getLong("totalSizeBytes"))
            assertEquals(false, live.getBoolean("cloudSynced"))
            val localFirst = dao.getChunksForIncident(id).first()
            val pendingFirst = pending.getJSONArray("chunks").getJSONObject(0)
            assertEquals(localFirst.chunkContentHash, pendingFirst.getString("chunkContentHash"))
            assertEquals(localFirst.byteLength, pendingFirst.getLong("byteLength"))
            val mediaKey = "users/$uid/evidence/$id/chunk_0_${localFirst.chunkContentHash}.wav"
            val mediaRef = storage.reference.child(mediaKey)
            val headers = mediaRef.metadata.awaitCloud()
            assertEquals(localFirst.byteLength, headers.sizeBytes)
            assertEquals(localFirst.chunkContentHash, headers.getCustomMetadata("sha256"))
            val firstMedia = File(proof, "cloud-first-segment.wav")
            mediaRef.getFile(firstMedia).awaitCloud()
            assertEquals(localFirst.byteLength, firstMedia.length())
            assertEquals(localFirst.chunkContentHash, Sha256Util.hashFile(firstMedia))
            val firstBytes = firstMedia.readBytes()
            assertArrayEquals("Cloud WAV must contain exactly the device's microphone segment", EvidenceFiles.bytes(File(localFirst.filePath)), firstBytes)
            assertEquals("RIFF", String(firstBytes.copyOfRange(0, 4)))
            assertEquals("WAVE", String(firstBytes.copyOfRange(8, 12)))
            assertTrue("Recording must remain active throughout progressive cloud verification", app.recorderEngine.status.value.isRecording)
            File(proof, "progressive-receipt.json").writeText(JSONObject().put("incidentId", id)
                .put("captureState", live.getString("captureState")).put("cloudSynced", live.getBoolean("cloudSynced"))
                .put("manifestSha256", Sha256Util.hashFile(pendingFile)).put("firstMediaSha256", Sha256Util.hashFile(firstMedia))
                .put("firstMediaBytes", firstMedia.length()).put("recordingActiveDuringDownload", true).toString(2))
            phase = "original_stop"
            val stoppedAt = SystemClock.elapsedRealtime()
            context.startService(Intent(context, ForensicRecorderService::class.java).apply {
                action = ForensicRecorderService.ACTION_STOP; putExtra("incidentId", id)
            })
            withTimeout(95_000) { app.recorderEngine.status.first { it.incidentId == id && !it.isRecording && !it.isFinalizing } }
            val initial = assertCaptureStopOutcome(context, id, "call_progressive_cloud_stop", stopRequestedAtMs = stoppedAt)
            if (!initial.sealed) {
                phase = "explicit_pending_retry"
                deliberatelyRecoverPendingTranscript(context, initial, "call_progressive_cloud_stop")
            }
            val incident = checkNotNull(dao.getIncidentById(id))
            val chunks = dao.getChunksForIncident(id)
            val bookmarks = dao.getBookmarksForIncident(id)
            val block = checkNotNull(dao.getBlockForIncident(id))
            assertTrue(incident.isSealed)
            assertEquals(initial.chunks, chunks)
            assertEquals(initialIncident.officerOrSubjectInfo, incident.officerOrSubjectInfo)
            assertTrue(incident.transcript.contains(savedContext.humanReadable()))
            assertTrue(incident.transcript.contains(note))
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            phase = "sealed_cloud_package"
            val sealed: DocumentSnapshot = withTimeout(240_000) {
                while (true) {
                    val receipt = index.get(Source.SERVER).awaitCloud()
                    if (receipt.getString("captureState") == "sealed" && receipt.getBoolean("cloudSynced") == true) return@withTimeout receipt
                    delay(500)
                }
                @Suppress("UNREACHABLE_CODE")
                error("No sealed call cloud receipt")
            }
            val archive = File(proof, "sealed-cloud-package.zip")
            storage.reference.child(checkNotNull(sealed.getString("cloudStorageKey"))).getFile(archive).awaitCloud()
            assertEquals("Downloaded package must match its acknowledged digest", sealed.getString("packageSha256"), Sha256Util.hashFile(archive))
            ZipFile(archive).use { zip ->
                val manifest = JSONObject(zip.getInputStream(checkNotNull(zip.getEntry("manifest.json"))).bufferedReader().use { it.readText() })
                // The production cloud-restore parser validates V2 metadata and stored
                // block hashes without importing or overwriting anything in this vault.
                val parsed = CloudVaultRestore.parse(manifest, File(proof, "manifest-only-relocation"))
                assertEquals(id, parsed.incident.id)
                assertEquals(incident.officerOrSubjectInfo, parsed.incident.officerOrSubjectInfo)
                assertEquals(savedContext, CallCaptureMetadata.decode(parsed.incident.officerOrSubjectInfo))
                assertEquals(incident.transcript, parsed.incident.transcript)
                assertEquals(bookmarks, parsed.bookmarks)
                assertEquals(block.blockHash, parsed.block.blockHash)
                assertTrue(manifest.getBoolean("metadataProtected"))
                assertEquals(EvidenceSeal.metadataPayload(incident, chunks, bookmarks), manifest.getString("canonicalMetadata"))
                assertEquals(incident.transcript, zip.getInputStream(checkNotNull(zip.getEntry("transcript.txt"))).bufferedReader().use { it.readText() })
                assertEquals(chunks.size, manifest.getJSONArray("chunks").length())
                chunks.forEach { chunk ->
                    val bytes = zip.getInputStream(checkNotNull(zip.getEntry("media/chunk_${chunk.chunkIndex}.wav"))).use { it.readBytes() }
                    assertEquals(chunk.byteLength, bytes.size.toLong())
                    assertEquals(chunk.chunkContentHash, Sha256Util.hashBytes(bytes))
                    assertArrayEquals(EvidenceFiles.bytes(File(chunk.filePath)), bytes)
                }
                assertArrayEquals("Final cloud package must retain the already-backed-up segment", firstBytes,
                    zip.getInputStream(checkNotNull(zip.getEntry("media/chunk_0.wav"))).use { it.readBytes() })
                File(proof, "sealed-manifest.json").writeText(manifest.toString(2))
            }
            withTimeout(10_000) { while (ForensicRecorderService.isServiceRunning) delay(25) }
            val result = JSONObject().put("incidentId", id).put("proofDirectory", proof.absolutePath)
                .put("captureRequestId", requestId).put("actualAppMicrophoneEngine", true).put("progressiveCloudBeforeStop", true)
                .put("callContextSavedToCloud", true).put("noticeEventsSavedToCloud", true).put("humanReadableContextSavedToCloud", true)
                .put("firstWavBytesVerified", true).put("initialStop", if (initial.sealed) "sealed" else "pending")
                .put("explicitRecoveryRequired", !initial.sealed).put("nativeSealVerified", true).put("sealedCloudPackageVerified", true)
                .put("packageSha256", Sha256Util.hashFile(archive)).put("finalMediaChunks", chunks.size)
                .put("physicalTelephoneCaptureVerified", false).put("remoteNoticeAudibilityVerified", false).put("liveHumanSpeechVerified", false)
            File(proof, "result.json").writeText(result.toString(2))
            android.util.Log.i("EVIDDEX_CALL_CLOUD_TEST", result.toString())
        } catch (error: Exception) {
            android.util.Log.e("EVIDDEX_CALL_CLOUD_TEST", "Failure in $phase; recorder=${app.recorderEngine.status.value}", error)
            throw error
        } finally {
            try { withTimeout(95_000) { app.recorderEngine.stopAndSeal().join() } }
            finally { auth.signOut(); instrumentation.runOnMainSync { activity?.finish() } }
            // Retain only new disposable evidence and private proof files for external verification.
        }
    }
}
