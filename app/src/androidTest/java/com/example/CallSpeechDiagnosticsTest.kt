package com.example

import android.os.Build
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.crypto.Sha256Util
import com.example.data.model.CallCaptureMetadata
import com.example.data.model.CallDirection
import com.example.data.model.EvidenceChunk
import com.example.data.model.Incident
import com.example.data.model.IncidentBookmark
import com.example.data.model.LedgerBlock
import com.example.data.model.TranscriptionAttempt
import com.example.data.model.parseTranscript
import com.example.export.EvidencePackageExporter
import com.example.security.EvidenceFiles
import com.example.service.CaptureRequests
import com.example.service.ForensicRecorderService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/** Read-only extraction of the newest matching disposable injected-microphone fixture after its test ends. */
@RunWith(AndroidJUnit4::class)
class CallSpeechDiagnosticsTest {
    private data class Snapshot(
        val incident: Incident,
        val chunks: List<EvidenceChunk>,
        val bookmarks: List<IncidentBookmark>,
        val block: LedgerBlock?,
        val attempt: TranscriptionAttempt?
    )

    @Test fun exportLatestDisposableInjectedCallWithoutChangingItsEvidence(): Unit = runBlocking {
        check(InstrumentationRegistry.getArguments().getString("callMicrophoneDiagnostics") == "true") {
            "Run this diagnostic only with explicit isolated-emulator authorization."
        }
        check(Build.HARDWARE in setOf("ranchu", "goldfish")) { "Diagnostic extraction is restricted to an Android emulator." }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as EviddexApplication
        withTimeout(20_000) { app.storageState.first { it == null } }
        check(!ForensicRecorderService.isServiceRunning) { "Finish the fixture's foreground service before read-only extraction." }
        val engineStatus = app.recorderEngine.status.value
        check(!engineStatus.isRecording && !engineStatus.isFinalizing && !engineStatus.shutdownUnresolved) {
            "Do not extract while any capture or finalization owns media."
        }
        val requests = CaptureRequests.get(context)
        val dao = app.database.evidenceDao()
        val selected = checkNotNull(dao.getIncidentsSnapshot().filter { candidate ->
            val call = CallCaptureMetadata.decode(candidate.officerOrSubjectInfo)
            candidate.title == "Disposable injected bilingual call documentation" && candidate.mediaType == "AUDIO" &&
                !candidate.isDecoy && call != null && call.callerName == "Injected bilingual fixture speakers" &&
                call.callerNumber == "+1 555 010 0024" && call.direction == CallDirection.UNKNOWN &&
                call.consentAffirmed && !call.noticeRequested
        }.maxByOrNull { it.timestamp }) { "No known disposable injected-speech fixture is available." }
        val id = selected.id
        val receipt = checkNotNull(requests.statuses.value.values.filter { it.incidentId == id }.maxByOrNull { it.updatedAt }) {
            "The selected fixture has no matching existing capture receipt."
        }
        val requestId = receipt.requestId
        val snapshot = app.database.withTransaction {
            Snapshot(checkNotNull(dao.getIncidentById(id)), dao.getChunksForIncident(id),
                dao.getBookmarksForIncident(id), dao.getBlockForIncident(id), dao.getLatestTranscriptionAttempt(id))
        }
        val incident = snapshot.incident
        val metadata = checkNotNull(CallCaptureMetadata.decode(incident.officerOrSubjectInfo))
        check(incident.id == id && incident.mediaType == "AUDIO" && !incident.isDecoy)
        check(incident.title == "Disposable injected bilingual call documentation") { "Latest recording is not the disposable injected-speech fixture." }
        check(metadata.callerName == "Injected bilingual fixture speakers" && metadata.callerNumber == "+1 555 010 0024") {
            "Do not extract a different caller or recording."
        }
        check(metadata.direction == CallDirection.UNKNOWN && metadata.consentAffirmed && !metadata.noticeRequested)
        check(snapshot.chunks.isNotEmpty() && snapshot.chunks.size == incident.totalChunks)
        val vault = File(context.filesDir, "vault/$id").canonicalFile
        snapshot.chunks.forEach { chunk ->
            val original = File(chunk.filePath).canonicalFile
            check(chunk.incidentId == id && original.isFile && original.extension == "wav" &&
                original.path.startsWith(vault.path + File.separator)) { "Only this disposable fixture's WAV files may be extracted." }
        }
        check(requests.statuses.value[requestId]?.incidentId == id)

        val parent = File(checkNotNull(context.getExternalFilesDir(null)), "call-speech-diagnostics/$id")
        val proof = File(parent, UUID.randomUUID().toString())
        check(proof.mkdirs()) { "Could not create a new diagnostic directory without overwriting previous proof." }
        val mediaDirectory = File(proof, "media").apply { check(mkdirs()) }
        val entries = parseTranscript(incident.transcript)
        val attempt = snapshot.attempt
        val integrity = snapshot.block?.let { LedgerVerifier(dao).verifyIncident(it) }
        val verified = integrity is IntegrityResult.Valid
        val exporter = EvidencePackageExporter(context)
        val manifest = exporter.manifest(incident, snapshot.chunks, snapshot.bookmarks, snapshot.block, verified)
        File(proof, if (incident.isSealed) "sealed-manifest.json" else "pending-manifest.json").writeText(manifest.toString(2))
        File(proof, "transcript.txt").writeText(incident.transcript)
        File(proof, "call-metadata.txt").writeText(incident.officerOrSubjectInfo)
        if (attempt != null) File(proof, "transcription-journal.json").writeText(JSONObject()
            .put("id", attempt.id).put("incidentId", attempt.incidentId).put("createdAt", attempt.createdAt)
            .put("state", attempt.state).put("processedChunks", attempt.processedChunks).put("error", attempt.error)
            .put("sourceTranscript", attempt.sourceTranscript).put("previousTranscript", attempt.previousTranscript)
            .put("speech", attempt.speech).toString(2))

        val media = JSONArray()
        snapshot.chunks.forEach { chunk ->
            val bytes = EvidenceFiles.bytes(File(chunk.filePath))
            check(bytes.size.toLong() == chunk.byteLength && Sha256Util.hashBytes(bytes) == chunk.chunkContentHash) {
                "Saved fixture media hash changed; extraction refused."
            }
            check(bytes.size > 44 && String(bytes.copyOfRange(0, 4), Charsets.US_ASCII) == "RIFF" &&
                String(bytes.copyOfRange(8, 12), Charsets.US_ASCII) == "WAVE")
            val output = File(mediaDirectory, "chunk_${chunk.chunkIndex}.wav")
            check(!output.exists()); output.writeBytes(bytes)
            var squares = 0.0
            var peak = 0
            var nonzero = 0
            val samples = (bytes.size - 44) / 2
            for (sample in 0 until samples) {
                val offset = 44 + sample * 2
                val value = (bytes[offset].toInt() and 0xff) or (bytes[offset + 1].toInt() shl 8)
                squares += value.toDouble() * value
                peak = maxOf(peak, abs(value))
                if (value != 0) nonzero++
            }
            media.put(JSONObject().put("chunkIndex", chunk.chunkIndex).put("durationMs", chunk.durationMs)
                .put("byteLength", chunk.byteLength).put("sha256", chunk.chunkContentHash).put("wav", "media/${output.name}")
                .put("pcmSamples", samples).put("nonzeroPcmSamples", nonzero).put("peakPcm16", peak)
                .put("rmsPcm16", if (samples > 0) sqrt(squares / samples) else 0.0))
        }
        // Nullable block is supported by the production exporter; a pending package makes no seal claim.
        val exported = exporter.create(incident, snapshot.chunks, snapshot.bookmarks, snapshot.block, verified)
        try { exported.copyTo(File(proof, "diagnostic-evidence.zip"), overwrite = false) }
        finally { exported.delete() } // Only this newly created temporary export is removed.

        val scriptEntries = JSONArray()
        entries.forEach { entry -> scriptEntries.put(JSONObject().put("time", entry.time).put("offsetMs", entry.offsetMs)
            .put("speaker", entry.speaker).put("language", entry.language).put("text", entry.text)) }
        val languageCounts = JSONObject().apply { entries.groupingBy { it.language }.eachCount().forEach { (key, count) -> put(key, count) } }
        val speakerCounts = JSONObject().apply { entries.groupingBy { it.speaker }.eachCount().forEach { (key, count) -> put(key, count) } }
        val result = JSONObject().put("incidentId", id).put("captureRequestId", requestId).put("proofDirectory", proof.absolutePath)
            .put("diagnosticOnly", true).put("originalEvidenceModified", false).put("captureStartedByDiagnostic", false)
            .put("title", incident.title).put("timestamp", incident.timestamp).put("durationMs", incident.durationMs)
            .put("captureReceiptState", receipt.state.name).put("captureReceiptMessage", receipt.message)
            .put("isSealed", incident.isSealed).put("sealVersion", snapshot.block?.sealVersion ?: JSONObject.NULL)
            .put("integrityResult", when (integrity) {
                is IntegrityResult.Valid -> "valid"
                is IntegrityResult.Tampered -> "tampered: ${integrity.reason}"
                null -> "pending: no ledger block"
            }).put("metadataProtected", manifest.getBoolean("metadataProtected"))
            .put("totalChunks", incident.totalChunks).put("totalSizeBytes", incident.totalSizeBytes)
            .put("journalState", attempt?.state ?: JSONObject.NULL).put("journalProcessedChunks", attempt?.processedChunks ?: JSONObject.NULL)
            .put("journalError", attempt?.error ?: JSONObject.NULL).put("journalSpeechCharacters", attempt?.speech?.length ?: 0)
            .put("scriptCharacters", incident.transcript.length).put("scriptEntryCount", entries.size)
            .put("languageCounts", languageCounts).put("speakerCounts", speakerCounts).put("scriptEntries", scriptEntries)
            .put("recognizedEnglishFixture", entries.any { it.language == "en" && it.text.contains("wizard", true) })
            .put("recognizedSpanishFixture", entries.any { it.language == "es" && (it.text.contains("quijote", true) || it.text.contains("caballero", true)) })
            .put("knownEstimatedSpeakerCount", entries.map { it.speaker }.filter { it != "Speaker unknown" }.distinct().size)
            .put("media", media).put("diagnosticPackageSha256", Sha256Util.hashFile(File(proof, "diagnostic-evidence.zip")))
            .put("liveSpeechVerifiedByDiagnostic", false).put("physicalTelephoneCaptureVerified", false)
        File(proof, "result.json").writeText(result.toString(2))
        check(dao.getIncidentById(id) == incident && dao.getChunksForIncident(id) == snapshot.chunks &&
            dao.getBookmarksForIncident(id) == snapshot.bookmarks && dao.getBlockForIncident(id) == snapshot.block &&
            dao.getLatestTranscriptionAttempt(id) == snapshot.attempt) { "Diagnostic must leave the original evidence snapshot unchanged." }
        android.util.Log.i("EVIDDEX_CALL_SPEECH_DIAGNOSTICS", JSONObject().put("incidentId", id)
            .put("proofDirectory", proof.absolutePath).put("scriptEntryCount", entries.size)
            .put("journalState", attempt?.state ?: JSONObject.NULL).put("journalProcessedChunks", attempt?.processedChunks ?: JSONObject.NULL).toString())
        Unit
    }
}
