package com.example

import android.content.Intent
import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.room.withTransaction
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.cloud.EvidenceCloudBackup
import com.example.cloud.awaitCloud
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.crypto.Sha256Util
import com.example.export.EvidencePackageExporter
import com.example.recorder.*
import com.example.telemetry.TelemetryManager
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class BilingualCloudTest {
    @Test fun mixedEnglishSpanishVideoIsSealedAndAutomaticallyBackedUpWithFullTranscript() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        val accountFile = File(context.filesDir, "cloud-test.json")
        org.junit.Assume.assumeTrue("Live cloud test requires an externally provisioned disposable account", accountFile.isFile)
        prepareTestVault(context)
        val credentials = JSONObject(accountFile.readText())
        val auth = EvidenceCloudBackup.auth(context)
        withTimeout(60000) { auth.signInWithEmailAndPassword(credentials.getString("email"), credentials.getString("password")).awaitCloud() }
        assertEquals(credentials.getString("uid"), auth.currentUser!!.uid)
        val source = File(context.filesDir, "mixed-language-${java.util.UUID.randomUUID()}.mp4")
        instrumentation.context.assets.open("mixed-languages.mp4").use { input -> source.outputStream().use { input.copyTo(it) } }
        val retriever = MediaMetadataRetriever()
        val duration = try { retriever.setDataSource(source.absolutePath); retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() } finally { retriever.release() }
        // Match the real camera recorder's AAC sample rate; 8 kHz telephony loses voice cues.
        RecordedAudioDecoder().decode(source, { rate -> assertEquals(44100, rate) }, { _, _ -> })
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val engine = ForensicRecorderEngine(context, TelemetryManager(context), app.database, scope, Dispatchers.Main,
            onSealed = { EvidenceCloudBackup.enqueue(context, it) },
            videoFactory = { chunk, _ -> object : AudioCapture {
                override val isTerminated = true // Fixture owns no native capture resources.
                override fun start(incidentId: String, scope: CoroutineScope) {}
                override suspend fun stop() { chunk(source, duration, 0) }
            } })
        var downloaded: File? = null
        try {
            engine.startRecording("VIDEO", "Bilingual human speech cloud verification")
            engine.awaitCaptureInitialized()
            val stopRequestedAt=android.os.SystemClock.elapsedRealtime()
            withTimeout(180000) { engine.stopAndSeal().join() }
            val initial=assertCaptureStopOutcome(context,engine.status.value.incidentId,"bilingual_video_cloud_stop",engine,app.database.evidenceDao(),stopRequestedAtMs=stopRequestedAt)
            if(!initial.sealed) { withTimeout(200000) { engine.recoverAndSeal(initial.incidentId).join() };assertCompletedRecovery(context,initial,"bilingual_video_cloud_stop",engine,app.database.evidenceDao()) }
            assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
            val id = engine.status.value.incidentId
            val lines = engine.transcriber.recentTranscripts.value
            val incident = app.database.evidenceDao().getIncidentById(id)!!
            val dir = File(context.getExternalFilesDir(null), "verification").apply { mkdirs() }
            File(dir, "bilingual-result.txt").writeText(incident.transcript)
            assertTrue("English must be detected automatically", lines.any { it.language == "en" && it.text.contains("wizard", true) })
            assertTrue("Spanish must be detected automatically", lines.any { it.language == "es" && (it.text.contains("quijote", true) || it.text.contains("caballero", true)) })
            assertEquals("Speaker 1 (estimated)", lines.first().speaker)
            assertTrue("Spanish narrator must get a different acoustic label", lines.any { it.language == "es" && it.speaker == "Speaker 2 (estimated)" })
            assertEquals("Speaker 1 (estimated)", lines.last().speaker)
            assertTrue("Bilingual speech timestamps must stay within the video", lines.all { it.timestampMs - incident.timestamp in 0..incident.durationMs })
            val block = app.database.evidenceDao().getBlockForIncident(id)!!
            assertTrue(LedgerVerifier(app.database.evidenceDao()).verifyIncident(block) is IntegrityResult.Valid)
            val work = withTimeout(240000) {
                WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(EvidenceCloudBackup.name(id)).first { infos -> infos.any { it.state == WorkInfo.State.SUCCEEDED } }.first()
            }
            assertEquals(WorkInfo.State.SUCCEEDED, work.state)
            val config = JSONObject(context.assets.open("cloud/firebase-config.json").bufferedReader().use { it.readText() })
            val cloud = FirebaseFirestore.getInstance(EvidenceCloudBackup.firebase(context), config.getString("firestoreDatabaseId"))
            val record = cloud.collection("users").document(auth.currentUser!!.uid).collection("evidence").document(id).get(Source.SERVER).awaitCloud()
            assertEquals(true, record.getBoolean("cloudSynced"))
            val key = record.getString("cloudStorageKey")!!
            val reference = FirebaseStorage.getInstance(EvidenceCloudBackup.firebase(context)).reference.child(key)
            val output = File(context.cacheDir, "downloaded-evidence.zip").also { downloaded = it }
            withTimeout(60000) { reference.getFile(output).awaitCloud() }
            assertEquals(record.getString("packageSha256"), Sha256Util.hashFile(output))
            ZipFile(output).use { zip ->
                assertTrue(zip.getInputStream(zip.getEntry("media/chunk_0.mp4")).readBytes().contentEquals(com.example.security.EvidenceFiles.bytes(source)))
                val manifest = JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().readText())
                assertEquals(incident.transcript, manifest.getString("transcript"))
                assertEquals(incident.transcript, zip.getInputStream(zip.getEntry("transcript.txt")).bufferedReader().readText())
                assertEquals(block.blockHash, manifest.getJSONObject("seal").getString("blockHash"))
                assertEquals("VIDEO", manifest.getString("mediaType"))
            }
            EvidenceCloudBackup.upload(context, id) // Retry must recognize the same immutable package.
            val denied = try { reference.putBytes(byteArrayOf(1)).awaitCloud(); false } catch (_: Exception) { true }
            assertTrue("A client must not overwrite sealed cloud evidence", denied)
            val url = "https://firebasestorage.googleapis.com/v0/b/${config.getString("storageBucket")}/o/${URLEncoder.encode(key, "UTF-8")}?alt=media"
            val connection = URL(url).openConnection() as java.net.HttpURLConnection
            connection.connectTimeout = 20000; connection.readTimeout = 20000
            try { assertEquals("Cloud media must reject unauthenticated reads", 403, connection.responseCode) } finally { connection.disconnect() }
            File(dir, "cloud-result.txt").writeText("Automatic WorkManager backup passed.\nRecording bytes and complete English/Spanish transcript round-tripped.\nCloud package SHA-256 matched local receipt.\nClient overwrite and unauthenticated read denied.\nIncident: $id\n")
            val changed = incident.copy(transcript = incident.transcript + "modified speaker")
            app.database.evidenceDao().updateIncident(changed)
            assertTrue(LedgerVerifier(app.database.evidenceDao()).verifyIncident(block) is IntegrityResult.Tampered)
            assertTrue("Tampered evidence must not upload", try { EvidenceCloudBackup.upload(context, id); false } catch (_: Exception) { true })
            app.database.evidenceDao().updateIncident(incident)
        } finally {
            auth.signOut(); accountFile.delete(); downloaded?.delete(); scope.cancel()
            // Keep fixture media until the disposable emulator is removed, preserving its local seal.
        }
    }
    @Test fun progressiveWavSpeechAtPhoneSampleRateKeepsWordsSpeakersAndTimestamps() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as EviddexApplication
        app.database.withTransaction { com.example.data.local.DatabaseSeeder.seedIfEmpty(context, app.database.evidenceDao()) }
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dir = File(context.filesDir, "wav-speech-test").apply { mkdirs() }
        val assets = instrumentation.context.assets
        val files = assets.list("english-chunks")!!.sorted().map { name ->
            File(dir, name).apply { assets.open("english-chunks/$name").use { input -> outputStream().use { input.copyTo(it) } } }
        }
        val engine = ForensicRecorderEngine(context, TelemetryManager(context), app.database, scope, Dispatchers.Main,
            audioFactory = { chunk, _ -> object : AudioCapture {
                override val isTerminated = true // Fixture owns no native capture resources.
                override fun start(incidentId: String, scope: CoroutineScope) {}
                override suspend fun stop() {
                    files.forEachIndexed { index, file ->
                        var count = 0L; var rate = 0
                        RecordedAudioDecoder().decode(file, { rate = it }, { _, bytes -> count += bytes })
                        assertEquals(44100, rate)
                        chunk(file, count * 1000 / (rate * 2), index)
                    }
                }
            } })
        try {
            engine.startRecording("AUDIO", "Progressive WAV human speech verification")
            engine.awaitCaptureInitialized()
            withTimeout(180000) { engine.stopAndSeal().join() }
            assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
            val incident = app.database.evidenceDao().getIncidentById(engine.status.value.incidentId)!!
            val lines = engine.transcriber.recentTranscripts.value
            assertTrue(lines.any { it.language == "en" && it.text.contains("wizard", true) })
            assertTrue(lines.any { it.speaker == "Speaker 2 (estimated)" })
            assertEquals("Speaker 1 (estimated)", lines.last().speaker)
            assertTrue(lines.all { it.timestampMs - incident.timestamp in 0..incident.durationMs })
            assertEquals(files.size, incident.totalChunks)
            val block = app.database.evidenceDao().getBlockForIncident(incident.id)!!
            assertTrue(LedgerVerifier(app.database.evidenceDao()).verifyIncident(block) is IntegrityResult.Valid)
            val output = File(context.getExternalFilesDir(null), "verification/wav-speech-result.txt")
            output.parentFile!!.mkdirs(); output.writeText(incident.transcript)
        } finally { scope.cancel() }
    }

}
