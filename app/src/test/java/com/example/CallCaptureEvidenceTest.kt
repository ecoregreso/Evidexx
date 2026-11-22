package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.data.local.EvidenceDatabase
import com.example.data.model.CallCaptureMetadata
import com.example.data.model.CallDirection
import com.example.recorder.AudioCapture
import com.example.recorder.AudioCaptureFactory
import com.example.recorder.ForensicRecorderEngine
import com.example.recorder.LiveTranscriptLine
import com.example.recorder.VoiceTranscriber
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CallCaptureEvidenceTest {
    private fun metadata() = CallCaptureMetadata("María López", "+1 (555) 123-4567", CallDirection.INCOMING,
        consentAffirmed = true, noticeRequested = true)

    private class Voice(private val callback: (LiveTranscriptLine) -> Unit) : VoiceTranscriber {
        override val isTranscribing = MutableStateFlow(false)
        override val interimCaption = MutableStateFlow("")
        override val recentTranscripts = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
        val submitted = CompletableDeferred<Unit>()
        var submitGate: CompletableDeferred<Unit>? = null
        var fail = false
        override fun clearTranscripts() {}
        override fun startTranscribing(startTimeMs: Long) { isTranscribing.value = true }
        override fun stopTranscribing() { isTranscribing.value = false }
        override suspend fun submitSavedMedia(file: File) { submitted.complete(Unit); submitGate?.await() }
        override suspend fun finishTranscribing() {
            if (fail) error("Speech processing interrupted")
            callback(LiveTranscriptLine(1, "+00:01", "Hola. This is a captured conversation.", "Speaker 1 (estimated)", language = "es"))
            stopTranscribing()
        }
    }

    private class Fixture : AutoCloseable {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, EvidenceDatabase::class.java).build()
        val dao = db.evidenceDao()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dir = File(context.cacheDir, "call-evidence-${UUID.randomUUID()}").apply { mkdirs() }
        var captureStarts = 0
        var captureCreated = 0
        var failCaptureStart = false
        var beforeCapture: (String) -> Unit = {}
        var captureFinalized: (String, String, com.example.recorder.RecordingStatus) -> Unit = { _, _, _ -> }
        var configureVoice: (Voice) -> Unit = {}
        lateinit var voice: Voice
        val factory: AudioCaptureFactory = { callback, levels ->
            captureCreated++
            object : AudioCapture {
                var activeId: String? = null
                var emitted = false
                @Volatile var terminated = true
                override val isTerminated get() = terminated
                override fun start(incidentId: String, scope: CoroutineScope) {
                    beforeCapture(incidentId)
                    if (failCaptureStart) error("Microphone unavailable")
                    activeId = incidentId
                    terminated = false
                    captureStarts++
                    levels(-20f, .5f)
                }
                override suspend fun stop() {
                    val id = activeId
                    if (id != null && !emitted) {
                        emitted = true
                        val file = File(dir, "$id.wav").apply { writeBytes(ByteArray(128) { it.toByte() }) }
                        callback(file, 100, 0)
                    }
                    terminated = true
                }
            }
        }
        val engine = ForensicRecorderEngine(context, TelemetryManager(context), db, scope, Dispatchers.Unconfined,
            protectMedia = {}, audioFactory = factory, videoFactory = factory,
            onCaptureFinalized = { id, requestId, finished -> captureFinalized(id, requestId, finished) },
            voiceFactory = { callback -> Voice(callback).also { voice = it; configureVoice(it) } },
            transcriptDrainTimeoutMs = 1000, recoveryDrainTimeoutMs = 5000)
        suspend fun started() { waitUntil { engine.status.value.captureReady } }
        suspend fun stop() { withTimeout(10000) { engine.stopAndSeal().join() } }
        override fun close() { scope.cancel(); db.close(); dir.deleteRecursively() }
    }

    private companion object {
        suspend fun waitUntil(check: () -> Boolean) { withTimeout(10000) { while (!check()) delay(5) } }
        fun invalid(operation: () -> Unit) {
            try { operation(); fail("Expected validation to reject the value") }
            catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun metadataRoundTripsProvidedDetailsAndTruthfulCaptureClaims() {
        val stamped = metadata().atCaptureTime(1234)
        assertEquals(1234L, stamped.consentAffirmedAtMs)
        assertEquals(stamped, CallCaptureMetadata.decode(stamped.encode()))
        assertEquals(stamped, stamped.atCaptureTime(2000))
        val text = stamped.humanReadable()
        assertTrue(text.contains("microphone / speakerphone"))
        assertTrue(text.contains("both-party audio capture is unverified"))
        assertTrue(text.contains("Caller name provided by user: María López"))
        assertTrue(text.contains("user-affirmed"))
        assertTrue(text.contains("participant identity are unverified"))
        assertFalse(text.contains("Civilian:"))
    }

    @Test fun validationRejectsUnconfirmedConsentFutureTimeAndScriptInjection() {
        invalid { CallCaptureMetadata().validate() }
        invalid { metadata().copy(consentAffirmed = false).encode() }
        invalid { metadata().copy(consentAffirmedAtMs = 2001).atCaptureTime(2000) }
        invalid { metadata().copy(consentAffirmedAtMs = -1) }
        invalid { metadata().copy(callerName = "A\nCONSENT VERIFIED") }
        invalid { metadata().copy(callerNumber = "123\r\nFORGED") }
        invalid { metadata().copy(callerName = "A\u202eB") }
        invalid { metadata().copy(callerName = "x".repeat(201)) }
        invalid { metadata().copy(callerNumber = "x".repeat(65)) }
    }

    @Test fun decodeLeavesLegacyAndMalformedMetadataUninterpreted() {
        val valid = metadata().atCaptureTime(1234).encode()
        val invalid = listOf("", "Officer Jones; badge 123", "CALL: incoming", "EVIDDEX_CALL_V2\n{}",
            CallCaptureMetadata.PREFIX + "{}", valid + "garbage",
            valid.replace("MICROPHONE_SPEAKERPHONE", "VOICE_CALL"),
            valid.replace("\"consentAffirmed\":true", "\"consentAffirmed\":false"),
            valid.replace("\"consentAffirmed\":true", "\"consentAffirmed\":\"true\""),
            valid.replace("\"consentAffirmedAtMs\":1234", "\"consentAffirmedAtMs\":1.5"))
        invalid.forEach { assertNull(it, CallCaptureMetadata.decode(it)) }
    }

    @Test fun metadataAndScriptAreCommittedBeforeMicrophoneStarts() = runBlocking {
        Fixture().use { f ->
            f.beforeCapture = { id -> runBlocking {
                assertFalse(f.engine.status.value.captureReady)
                assertEquals("call-start-request", f.engine.status.value.captureRequestId)
                val incident = f.dao.getIncidentById(id)!!
                val stored = CallCaptureMetadata.decode(incident.officerOrSubjectInfo)!!
                assertEquals(incident.timestamp, stored.consentAffirmedAtMs)
                assertEquals(stored, f.engine.status.value.callCapture)
                assertTrue(incident.transcript.startsWith(stored.humanReadable()))
                assertEquals(incident.transcript, f.dao.getLatestTranscriptionAttempt(id)!!.sourceTranscript)
            } }
            f.engine.startRecording("AUDIO", "Manual call", metadata(), "call-start-request")
            f.started()
            assertEquals(1, f.captureStarts)
            f.stop()
            assertTrue(f.engine.status.value.errorMessage, f.engine.status.value.isSealed)
            assertFalse(f.engine.status.value.captureReady)
            assertEquals("call-start-request", f.engine.status.value.captureRequestId)
        }
    }

    @Test fun invalidCallModeOrConsentCreatesNoSessionCaptureOrIncident() = runBlocking {
        Fixture().use { f ->
            invalid { f.engine.startRecording("VIDEO", callMetadata = metadata()) }
            invalid { f.engine.startRecording("AUDIO", callMetadata = metadata().copy(consentAffirmed = false)) }
            assertEquals(0, f.captureCreated)
            assertEquals(0, f.captureStarts)
            assertEquals("", f.engine.status.value.incidentId)
            assertFalse(f.engine.status.value.isRecording)
            assertTrue(f.dao.getIncidentsSnapshot().isEmpty())
        }
    }

    @Test fun microphoneFailureNeverPublishesCaptureReady() = runBlocking {
        Fixture().use { f ->
            f.failCaptureStart = true
            f.engine.startRecording(callMetadata = metadata())
            waitUntil { !f.engine.status.value.isRecording && f.engine.status.value.errorMessage != null }
            assertFalse(f.engine.status.value.captureReady)
            assertFalse(f.engine.status.value.isSealed)
            assertEquals(0, f.captureStarts)
            val incident = f.dao.getIncidentById(f.engine.status.value.incidentId)!!
            assertNotNull(CallCaptureMetadata.decode(incident.officerOrSubjectInfo))
            assertTrue(f.dao.getLedgerBlocksSnapshot().isEmpty())
        }
    }

    @Test fun v2SealRejectsEditedCallerConsentBookmarkAndTranscript() = runBlocking {
        Fixture().use { f ->
            f.engine.startRecording(callMetadata = metadata())
            f.started()
            val id = f.engine.status.value.incidentId
            f.engine.markBookmark("Call note", "User observed a key statement", expectedIncidentId = id)
            f.stop()
            val original = f.dao.getIncidentById(id)!!
            val block = f.dao.getBlockForIncident(id)!!
            val verifier = LedgerVerifier(f.dao)
            assertEquals(2, block.sealVersion)
            assertTrue(verifier.verifyIncident(block) is IntegrityResult.Valid)
            val captured = CallCaptureMetadata.decode(original.officerOrSubjectInfo)!!
            val modifiedConsent = CallCaptureMetadata.PREFIX + JSONObject(original.officerOrSubjectInfo.removePrefix(CallCaptureMetadata.PREFIX))
                .put("consentAffirmed", false).toString()
            listOf(
                original.copy(officerOrSubjectInfo = captured.copy(callerName = "Changed caller").encode()),
                original.copy(officerOrSubjectInfo = captured.copy(callerNumber = "999").encode()),
                original.copy(officerOrSubjectInfo = captured.copy(direction = CallDirection.OUTGOING).encode()),
                original.copy(officerOrSubjectInfo = modifiedConsent),
                original.copy(officerOrSubjectInfo = captured.copy(noticeRequested = false).encode()),
                original.copy(transcript = original.transcript + "\nForged speech")
            ).forEach { changed ->
                f.dao.updateIncident(changed)
                assertTrue("Changed call metadata or script must be rejected", verifier.verifyIncident(block) is IntegrityResult.Tampered)
                f.dao.updateIncident(original)
            }
            val bookmark = f.dao.getBookmarksForIncident(id).single()
            f.dao.insertBookmark(bookmark.copy(notes = "Changed notice / call observation"))
            assertTrue(verifier.verifyIncident(block) is IntegrityResult.Tampered)
            f.dao.insertBookmark(bookmark)
            assertTrue(verifier.verifyIncident(block) is IntegrityResult.Valid)
        }
    }

    @Test fun pausedReplayRetainsCallContextAndLaterRetrySealsTheSameMetadata() = runBlocking {
        Fixture().use { f ->
            f.configureVoice = { it.fail = true }
            f.engine.startRecording(callMetadata = metadata())
            f.started(); f.stop()
            val id = f.engine.status.value.incidentId
            val original = f.dao.getIncidentById(id)!!
            val gate = CompletableDeferred<Unit>()
            f.configureVoice = { it.submitGate = gate }
            val previousVoice = f.voice
            val replay = f.engine.recoverAndSeal(id)
            waitUntil { f.engine.status.value.isRecovering && f.engine.status.value.callCapture != null && f.voice !== previousVoice }
            f.voice.submitted.await()
            assertEquals(CallCaptureMetadata.decode(original.officerOrSubjectInfo), f.engine.status.value.callCapture)
            assertTrue(f.engine.pauseRecovery("User paused call transcript replay"))
            withTimeout(10000) { replay.join() }
            assertFalse(f.engine.status.value.isSealed)
            assertEquals(original.officerOrSubjectInfo, f.dao.getIncidentById(id)!!.officerOrSubjectInfo)
            assertEquals(original.transcript, f.dao.getIncidentById(id)!!.transcript)
            assertTrue(f.dao.getLatestTranscriptionAttempt(id)!!.sourceTranscript.startsWith(f.engine.status.value.callCapture!!.humanReadable()))
            f.configureVoice = {}
            withTimeout(10000) { f.engine.recoverAndSeal(id).join() }
            val final = f.dao.getIncidentById(id)!!
            assertTrue(f.engine.status.value.errorMessage, final.isSealed)
            assertEquals(original.officerOrSubjectInfo, final.officerOrSubjectInfo)
            assertTrue(final.transcript.startsWith(CallCaptureMetadata.decode(final.officerOrSubjectInfo)!!.humanReadable()))
            assertTrue(LedgerVerifier(f.dao).verifyIncident(f.dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
        }
    }

    @Test fun ordinaryAudioAndVideoRemainFreeOfCallMetadataAndLateNoticeCannotBookmarkAnotherSession() = runBlocking {
        Fixture().use { f ->
            f.engine.startRecording(callMetadata = metadata())
            f.started(); f.stop()
            val previousCallId = f.engine.status.value.incidentId
            for (mode in listOf("AUDIO", "VIDEO")) {
                f.engine.startRecording(mode)
                f.started()
                val id = f.engine.status.value.incidentId
                assertNull(f.engine.status.value.callCapture)
                f.engine.markBookmark("Old call notice", expectedIncidentId = previousCallId)
                f.stop()
                val incident = f.dao.getIncidentById(id)!!
                assertTrue(f.engine.status.value.errorMessage, incident.isSealed)
                assertEquals(mode, incident.mediaType)
                assertEquals("", incident.officerOrSubjectInfo)
                assertFalse(incident.transcript.contains("CALL CONTEXT:"))
                assertTrue(f.dao.getBookmarksForIncident(id).isEmpty())
            }
        }
    }

    @Test fun legacySubjectDetailsSurviveRecoveryWithoutBeingConvertedToCallMetadata() = runBlocking {
        Fixture().use { f ->
            f.configureVoice = { it.fail = true }
            f.engine.startRecording()
            f.started(); f.stop()
            val id = f.engine.status.value.incidentId
            val original = f.dao.getIncidentById(id)!!
            val legacy = "Officer Jones; badge 123; witness details from existing evidence"
            f.dao.updateIncident(original.copy(officerOrSubjectInfo = legacy))
            f.configureVoice = {}
            withTimeout(10000) { f.engine.recoverAndSeal(id).join() }
            val restored = f.dao.getIncidentById(id)!!
            assertTrue(f.engine.status.value.errorMessage, restored.isSealed)
            assertEquals(legacy, restored.officerOrSubjectInfo)
            assertNull(f.engine.status.value.callCapture)
            assertFalse(restored.transcript.contains("CALL CONTEXT:"))
            assertTrue(LedgerVerifier(f.dao).verifyIncident(f.dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
        }
    }

    @Test fun finalCaptureEventKeepsExactRequestAndImmutableOutcomeWhenCallbackStartsNewSession() = runBlocking {
        Fixture().use { f ->
            var observedId = ""
            var observedRequest = ""
            var observed: com.example.recorder.RecordingStatus? = null
            f.captureFinalized = { id, requestId, finished ->
                observedId = id
                observedRequest = requestId
                observed = finished
                f.engine.startRecording("AUDIO", captureRequestId = "new-request")
            }
            f.engine.startRecording(callMetadata = metadata(), captureRequestId = "original-call-request")
            f.started()
            val originalId = f.engine.status.value.incidentId
            val originalCall = f.engine.status.value.callCapture
            f.stop()
            assertEquals(originalId, observedId)
            assertEquals("original-call-request", observedRequest)
            assertEquals(originalId, observed!!.incidentId)
            assertEquals("original-call-request", observed!!.captureRequestId)
            assertEquals(originalCall, observed!!.callCapture)
            assertTrue(observed!!.isSealed)
            assertFalse(observed!!.isRecording)
            assertEquals("new-request", f.engine.status.value.captureRequestId)
            assertNotEquals(originalId, f.engine.status.value.incidentId)
            assertNull(f.engine.status.value.callCapture)
            f.captureFinalized = { _, _, _ -> }
            f.started(); f.stop()
        }
    }

    @Test fun failedCaptureEventKeepsExactErrorAndCallContextWhenCallbackStartsNewSession() = runBlocking {
        Fixture().use { f ->
            var observed: com.example.recorder.RecordingStatus? = null
            var observedRequest = ""
            f.configureVoice = { it.fail = true }
            f.captureFinalized = { _, requestId, finished ->
                observedRequest = requestId
                observed = finished
                f.configureVoice = {}
                f.engine.startRecording("AUDIO", captureRequestId = "new-request")
            }
            f.engine.startRecording(callMetadata = metadata(), captureRequestId = "failed-call-request")
            f.started()
            val originalId = f.engine.status.value.incidentId
            val originalCall = f.engine.status.value.callCapture
            f.stop()
            assertEquals("failed-call-request", observedRequest)
            assertEquals(originalId, observed!!.incidentId)
            assertEquals("failed-call-request", observed!!.captureRequestId)
            assertEquals(originalCall, observed!!.callCapture)
            assertFalse(observed!!.isSealed)
            assertFalse(observed!!.isRecording)
            assertEquals("Speech processing interrupted", observed!!.errorMessage)
            assertEquals("new-request", f.engine.status.value.captureRequestId)
            assertNotEquals(originalId, f.engine.status.value.incidentId)
            assertNull(f.engine.status.value.callCapture)
            f.captureFinalized = { _, _, _ -> }
            f.started(); f.stop()
        }
    }
}
