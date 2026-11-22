package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cloud.EvidenceCloudBackup
import com.example.cloud.awaitCloud
import com.example.crypto.*
import com.example.recorder.*
import com.example.telemetry.TelemetryManager
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

/** Cloud wiring fixture, not a live microphone or recognition accuracy test. */
@RunWith(AndroidJUnit4::class)
class PendingSpeechCloudTest {
    @Test fun failedSpeechStillBacksUpMediaAndRecoveryPublishesCompatibleSealedPackage() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        prepareTestVault(context)
        val credentialsFile = File(context.filesDir, "cloud-test.json")
        check(credentialsFile.isFile) { "Provision a disposable cloud account on the disposable emulator." }
        val credentials = JSONObject(credentialsFile.readText())
        val auth = EvidenceCloudBackup.auth(context)
        withTimeout(60000) { auth.signInWithEmailAndPassword(credentials.getString("email"), credentials.getString("password")).awaitCloud() }
        assertEquals(credentials.getString("uid"), auth.currentUser!!.uid)
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        var failSpeech = true
        val fixture = File(context.filesDir, "r1-r2-cloud-${java.util.UUID.randomUUID()}.wav")
        instrumentation.context.assets.open("english-chunks/audio_0.wav").use { input -> fixture.outputStream().use { input.copyTo(it) } }
        val originalHash = Sha256Util.hashFile(fixture)
        val engine = ForensicRecorderEngine(context, TelemetryManager(context), app.database, scope, Dispatchers.Main,
            onEvidenceChanged = { EvidenceCloudBackup.enqueue(context, it) }, onSealed = { EvidenceCloudBackup.enqueue(context, it) },
            audioFactory = { chunk, _ -> object : AudioCapture {
                override val isTerminated = true // Fixture owns no native capture resources.
                override fun start(incidentId: String, scope: CoroutineScope) {}
                override suspend fun stop() { chunk(fixture, 5000, 0) }
            } }, voiceFactory = { callback -> object : VoiceTranscriber {
                override val isTranscribing = MutableStateFlow(false)
                override val interimCaption = MutableStateFlow("")
                override val recentTranscripts = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
                override fun clearTranscripts() {}
                override fun startTranscribing(startTimeMs: Long) { if (failSpeech) error("Injected speech failure"); isTranscribing.value = true }
                override fun stopTranscribing() { isTranscribing.value = false }
                override suspend fun finishTranscribing() {
                    callback(LiveTranscriptLine(0, "+00:01", "English test text", "Speaker 1", language = "en"))
                    callback(LiveTranscriptLine(1, "+00:02", "Texto de prueba", "Speaker 2", language = "es"))
                    stopTranscribing()
                }
            } })
        var phase = "start"
        try {
            engine.startRecording("AUDIO", "Disposable pending-speech cloud regression")
            engine.awaitCaptureInitialized()
            phase = "stop"
            withTimeout(90000) { engine.stopAndSeal().join() }
            val id = engine.status.value.incidentId
            val initial = assertCaptureStopOutcome(context, id, "cloud_fixture_pending_stop", engine, app.database.evidenceDao())
            assertFalse(initial.sealed)
            assertFalse(engine.status.value.isSealed)
            assertEquals("PENDING", app.database.evidenceDao().getLatestTranscriptionAttempt(id)!!.state)
            assertEquals(originalHash, app.database.evidenceDao().getChunksForIncident(id).single().chunkContentHash)
            withTimeout(180000) {
                androidx.work.WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(EvidenceCloudBackup.name(id))
                    .first { it.isNotEmpty() && it.all { work -> work.state == androidx.work.WorkInfo.State.SUCCEEDED } }
            }
            val config = JSONObject(context.assets.open("cloud/firebase-config.json").bufferedReader().readText())
            val cloud = FirebaseFirestore.getInstance(EvidenceCloudBackup.firebase(context), config.getString("firestoreDatabaseId"))
            val ref = cloud.collection("users").document(auth.currentUser!!.uid).collection("evidence").document(id)
            var record = ref.get(Source.SERVER).awaitCloud()
            assertEquals("needs_recovery", record.getString("captureState"))
            assertEquals(false, record.getBoolean("cloudSynced"))
            assertEquals(1L, record.getLong("chunksCount"))
            val storage = FirebaseStorage.getInstance(EvidenceCloudBackup.firebase(context))
            val pending = File(context.cacheDir, "r1-r2-pending.json")
            storage.reference.child(record.getString("manifestStorageKey")!!).getFile(pending).awaitCloud()
            assertEquals(record.getString("manifestSha256"), Sha256Util.hashFile(pending))
            failSpeech = false
            phase = "recovery"
            withTimeout(90000) { engine.recoverAndSeal(id).join() }
            assertCompletedRecovery(context, initial, "cloud_fixture_explicit_retry", engine, app.database.evidenceDao())
            assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
            withTimeout(180000) {
                androidx.work.WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(EvidenceCloudBackup.name(id))
                    .first { it.isNotEmpty() && it.all { work -> work.state == androidx.work.WorkInfo.State.SUCCEEDED } }
            }
            record = ref.get(Source.SERVER).awaitCloud()
            assertEquals("sealed", record.getString("captureState"))
            assertEquals(true, record.getBoolean("cloudSynced"))
            val dir = File(context.getExternalFilesDir(null), "verification").apply { mkdirs() }
            val output = File(dir, "r1-r2-cloud-package.zip")
            storage.reference.child(record.getString("cloudStorageKey")!!).getFile(output).awaitCloud()
            assertEquals(record.getString("packageSha256"), Sha256Util.hashFile(output))
            val incident = app.database.evidenceDao().getIncidentById(id)!!
            ZipFile(output).use { zip ->
                val manifest = JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().readText())
                assertEquals(incident.transcript, manifest.getString("transcript"))
                assertTrue(manifest.getString("transcript").contains("Texto de prueba"))
                assertTrue(zip.getInputStream(zip.getEntry("media/chunk_0.wav")).readBytes().contentEquals(com.example.security.EvidenceFiles.bytes(fixture)))
            }
            assertTrue(LedgerVerifier(app.database.evidenceDao()).verifyIncident(app.database.evidenceDao().getBlockForIncident(id)!!) is IntegrityResult.Valid)
            File(dir, "r1-r2-cloud-result.json").writeText(JSONObject().put("incidentId", id).put("pendingMediaBackedUp", true).put("sealedPackageDownloaded", true).put("sha256", Sha256Util.hashFile(output)).toString())
        } catch (error: Exception) {
            android.util.Log.e("EVIDDEX_CLOUD_TEST", "Failure in $phase; engine=${engine.status.value}", error)
            throw error
        } finally { scope.cancel(); auth.signOut() }
    }
}
