package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.data.local.EvidenceDatabase
import com.example.recorder.*
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RecordingFinalizationTest {
    private lateinit var db: EvidenceDatabase
    private lateinit var engine: ForensicRecorderEngine
    private lateinit var audio: FakeAudio
    private lateinit var voice: FakeVoice
    private lateinit var scope: CoroutineScope
    private lateinit var context: Context
    private val cloudChanges = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val dbName = "capture-${UUID.randomUUID()}.db"
    private var configureAudio: (FakeAudio) -> Unit = {}
    private var configureVoice: (FakeVoice) -> Unit = {}

    private class FakeAudio(val dir: File, val chunk: suspend (File, Long, Int) -> Unit) : AudioCapture {
        val started = CompletableDeferred<Unit>()
        var gate: CompletableDeferred<Unit>? = null
        var sessionDir = dir
        var nextIndex = 0
        var stops = 0
        @Volatile var terminated = true
        override val isTerminated get() = terminated
        var failStart = false
        var failStop = false
        var emitFinal = true
        var extension = "wav"
        var registered: suspend (Int) -> Unit = {}
        override fun start(incidentId: String, scope: CoroutineScope) {
            if (failStart) error("Microphone unavailable")
            nextIndex = 0
            sessionDir = File(dir, incidentId)
            started.complete(Unit)
        }
        suspend fun emit() {
            sessionDir.mkdirs()
            val index = nextIndex++
            val file = File(sessionDir, "$index.$extension").apply { writeBytes(ByteArray(128) { (it + index).toByte() }) }
            chunk(file, 10, index)
            registered(index)
        }
        override suspend fun stop() {
            stops++
            gate?.await()
            if (failStop) error("Capture write failed")
            if (emitFinal && started.isCompleted) emit()
        }
    }
    private class FakeVoice(val callback: (LiveTranscriptLine) -> Unit) : VoiceTranscriber {
        override val isTranscribing = MutableStateFlow(false)
        override val interimCaption = MutableStateFlow("")
        override val recentTranscripts = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
        override fun clearTranscripts() {}
        override fun startTranscribing(startTimeMs: Long) { if (failStart) error("Speech initialization failed"); isTranscribing.value = true }
        var submitGate: CompletableDeferred<Unit>? = null
        var failStart = false
        var failSubmit = false
        var wordsPerChunk = false
        var submitDelayMs = 0L
        var bilingual = false
        override suspend fun submitSavedMedia(file: File) {
            submitGate?.await()
            delay(submitDelayMs)
            if (failSubmit) error("Speech processing failed")
            if (wordsPerChunk) callback(LiveTranscriptLine(0, "+00:0${file.nameWithoutExtension}", "words ${file.nameWithoutExtension}", "Speaker 1", language = "en"))
        }
        var finishGate: CompletableDeferred<Unit>? = null
        var tail: String? = null
        var failFinish = false
        override suspend fun finishTranscribing() {
            finishGate?.await()
            if (failFinish) error("Transcript failed")
            tail?.let { callback(LiveTranscriptLine(0, "+00:09", it, "Speaker 2 (estimated)")) }
            if (bilingual) {
                callback(LiveTranscriptLine(0, "+00:01", "Hello", "Speaker 1", language = "en"))
                callback(LiveTranscriptLine(1, "+00:02", "Hola", "Speaker 2", language = "es"))
                callback(LiveTranscriptLine(2, "+00:03", "Both", "Overlapping speech: Speaker 1 + Speaker 2", language = "en"))
            }
            stopTranscribing()
        }
        override fun stopTranscribing() { isTranscribing.value = false }
    }
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.databaseBuilder(context, EvidenceDatabase::class.java, dbName).build()
        makeEngine()
    }
    private fun makeEngine(recoveryTimeout: Long = 8000) {
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        engine = ForensicRecorderEngine(context, TelemetryManager(context), db, scope, Dispatchers.Unconfined,
            protectMedia = {}, onEvidenceChanged = { cloudChanges.add(it) }, transcriptDrainTimeoutMs = 750, recoveryDrainTimeoutMs = recoveryTimeout, audioFactory = { chunks, _ -> FakeAudio(File(context.cacheDir, UUID.randomUUID().toString()), chunks).also { audio = it; it.registered = { index -> withContext(NonCancellable) { withTimeout(10000) { while(db.evidenceDao().getChunk(it.sessionDir.name,index)==null) delay(5) } } }; configureAudio(it) } },
            videoFactory = { chunks, _ -> FakeAudio(File(context.cacheDir, UUID.randomUUID().toString()), chunks).also { audio = it; it.registered = { index -> withContext(NonCancellable) { withTimeout(10000) { while(db.evidenceDao().getChunk(it.sessionDir.name,index)==null) delay(5) } } }; it.extension = "mp4"; configureAudio(it) } },
            voiceFactory = { callback -> FakeVoice(callback).also { voice = it; configureVoice(it) } })
    }
    @After fun cleanup() { scope.cancel(); db.close(); context.deleteDatabase(dbName); if (::audio.isInitialized) audio.dir.deleteRecursively() }
    private suspend fun start(mode: String = "AUDIO") {
        val previous = if (::voice.isInitialized) voice else null
        engine.startRecording(mode)
        withTimeout(10000) { audio.started.await(); while (!::voice.isInitialized || voice === previous) delay(5) }
    }
    private suspend fun stop() { withTimeout(10000) { engine.stopAndSeal().join() } }

    @Test fun stopWaitsForFinalPartialChunkAndPersistsTranscriptAndBookmark() = runBlocking {
        start()
        audio.emit()
        engine.markBookmark("Critical moment", "Observed")
        voice.callback(LiveTranscriptLine(System.currentTimeMillis(), "+00:01", "Recorded words"))
        audio.gate = CompletableDeferred()
        val stop = engine.stopAndSeal()
        withTimeout(5000) { engine.status.first { it.isFinalizing } }
        assertFalse(engine.status.value.isSealed)
        assertFalse(db.evidenceDao().getIncidentById(engine.status.value.incidentId)!!.isSealed)
        audio.gate!!.complete(Unit)
        withTimeout(10000) { stop.join() }
        assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
        val incident = db.evidenceDao().getIncidentById(engine.status.value.incidentId)!!
        assertEquals(2, incident.totalChunks)
        assertEquals(256L, incident.totalSizeBytes)
        assertTrue(incident.transcript.contains("Recorded words"))
        assertEquals(1, db.evidenceDao().getBookmarksForIncident(incident.id).size)
        assertFalse(voice.isTranscribing.value)
        assertTrue(LedgerVerifier(db.evidenceDao()).verifyAllLedgers(db.evidenceDao().getLedgerBlocksSnapshot()) is IntegrityResult.Valid)
    }
    @Test fun simultaneousStopsCreateOneSealAndStopCaptureOnce() = runBlocking {
        start()
        val first = engine.stopAndSeal()
        val second = engine.stopAndSeal()
        withTimeout(10000) { first.join(); second.join() }
        assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
        assertEquals(1, audio.stops)
        assertEquals(1, db.evidenceDao().getLedgerBlocksSnapshot().size)
    }
    @Test fun noAudioNeverProducesVerifiedSeal() = runBlocking {
        configureAudio = { it.emitFinal = false }
        start(); stop()
        assertFalse(engine.status.value.isSealed)
        assertFalse(db.evidenceDao().getIncidentById(engine.status.value.incidentId)!!.isSealed)
        assertTrue(db.evidenceDao().getLedgerBlocksSnapshot().isEmpty())
    }
    @Test fun captureFailureLeavesIncidentUnsealed() = runBlocking {
        start(); audio.emit(); audio.failStop = true; stop()
        assertFalse(engine.status.value.isSealed)
        assertFalse(engine.status.value.isRecording)
        assertEquals("Capture write failed", engine.status.value.errorMessage)
        assertTrue(db.evidenceDao().getLedgerBlocksSnapshot().isEmpty())
    }
    @Test fun failedLedgerCommitRollsBackIncidentSeal() = runBlocking {
        start()
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_seal BEFORE INSERT ON ledger_blocks BEGIN SELECT RAISE(ABORT, 'disk write failure'); END")
        stop()
        assertFalse(engine.status.value.isSealed)
        assertFalse(db.evidenceDao().getIncidentById(engine.status.value.incidentId)!!.isSealed)
        assertTrue(db.evidenceDao().getLedgerBlocksSnapshot().isEmpty())
    }
    @Test fun microphoneStartFailureDoesNotClaimRecordingOrSeal() = runBlocking {
        configureAudio = { it.failStart = true }
        engine.startRecording()
        withTimeout(10000) { engine.status.first { !it.isRecording && it.errorMessage != null } }
        assertFalse(engine.status.value.isSealed)
        assertTrue(db.evidenceDao().getLedgerBlocksSnapshot().isEmpty())
        assertFalse(voice.isTranscribing.value)
    }
    @Test fun immediateStopCancelsPreparationWithoutCertifyingEmptyCapture() = runBlocking {
        engine.startRecording();stop()
        assertFalse(engine.status.value.isSealed)
        assertTrue(db.evidenceDao().getChunksForIncident(engine.status.value.incidentId).isEmpty())
        assertTrue(engine.status.value.errorMessage.orEmpty().contains("cancelled"))
    }
    @Test fun consecutiveRecordingsKeepIndependentChunksAndLinkedSeals() = runBlocking {
        start(); stop()
        val firstId = engine.status.value.incidentId
        start()
        stop()
        assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
        assertNotEquals(firstId, engine.status.value.incidentId)
        assertEquals(2, db.evidenceDao().getLedgerBlocksSnapshot().size)
        assertTrue(LedgerVerifier(db.evidenceDao()).verifyAllLedgers(db.evidenceDao().getLedgerBlocksSnapshot()) is IntegrityResult.Valid)
    }
    @Test fun videoWaitsForTrailingSpeechAndSealsTranscriptAndMedia() = runBlocking {
        configureVoice = { it.finishGate = CompletableDeferred(); it.tail = "The final spoken words" }
        engine.startRecording("VIDEO")
        // The injected capture verifies engine ordering; camera capture is exercised on the emulator.
        withTimeout(10000) { engine.status.first { it.mediaType == "VIDEO" && it.isRecording } }
        withTimeout(10000) { while (!::voice.isInitialized) delay(5) }
        val stop = engine.stopAndSeal()
        withTimeout(5000) { engine.status.first { it.isFinalizing } }
        assertFalse(engine.status.value.isSealed)
        voice.finishGate!!.complete(Unit)
        withTimeout(10000) { stop.join() }
        assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
        val dao = db.evidenceDao()
        val incident = dao.getIncidentById(engine.status.value.incidentId)!!
        assertEquals("VIDEO", incident.mediaType)
        assertTrue(incident.transcript.contains("Speaker 2 (estimated): \"The final spoken words\""))
        val block = dao.getBlockForIncident(incident.id)!!
        assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
        dao.updateIncident(incident.copy(transcript = incident.transcript + "changed"))
        assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered)
    }
    @Test fun transcriptionFailureDoesNotClaimVerifiedEvidence() = runBlocking {
        start(); voice.failFinish = true; stop()
        assertFalse(engine.status.value.isSealed)
        assertEquals("Transcript failed", engine.status.value.errorMessage)
        assertTrue(db.evidenceDao().getLedgerBlocksSnapshot().isEmpty())
    }
    @Test fun failedTranscriptCanBeRecoveredFromUnchangedSavedMedia() = runBlocking {
        start(); voice.failFinish = true; stop()
        val id = engine.status.value.incidentId
        assertFalse(engine.status.value.isSealed)
        configureVoice = { it.tail = "Recovered spoken words" }
        withTimeout(10000) { engine.recoverAndSeal(id).join() }
        assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
        assertTrue(db.evidenceDao().getIncidentById(id)!!.transcript.contains("Recovered spoken words"))
        assertEquals(1, db.evidenceDao().getLedgerBlocksSnapshot().size)
    }
    @Test fun recoveryRejectsModifiedMedia() = runBlocking {
        start(); voice.failFinish = true; stop()
        val id = engine.status.value.incidentId
        val chunk = db.evidenceDao().getChunksForIncident(id).single()
        File(chunk.filePath).appendText("changed")
        voice.failFinish = false
        withTimeout(10000) { engine.recoverAndSeal(id).join() }
        assertFalse(engine.status.value.isSealed)
        assertTrue(db.evidenceDao().getLedgerBlocksSnapshot().isEmpty())
    }

    @Test fun recoveryCannotRewriteAnExistingSeal() = runBlocking {
        start(); stop()
        val id = engine.status.value.incidentId
        val original = db.evidenceDao().getBlockForIncident(id)!!
        val transcript = db.evidenceDao().getIncidentById(id)!!.transcript
        voice.tail = "Must not replace sealed speech"
        withTimeout(10000) { engine.recoverAndSeal(id).join() }
        assertEquals(original, db.evidenceDao().getBlockForIncident(id))
        assertEquals(transcript, db.evidenceDao().getIncidentById(id)!!.transcript)
        assertTrue(LedgerVerifier(db.evidenceDao()).verifyIncident(original) is IntegrityResult.Valid)
    }

    @Test fun stalledSpeechBeyondOldQueueLimitKeepsCaptureAndCloudAliveThenStopsBoundedly() = runBlocking {
        configureVoice = { it.submitGate = CompletableDeferred() }
        start()
        repeat(40) { audio.emit() }
        val id = engine.status.value.incidentId
        assertTrue(engine.status.value.isRecording)
        assertEquals(40, db.evidenceDao().getChunksForIncident(id).size)
        assertEquals(40, cloudChanges.count { it == id } - 1)
        stop()
        assertEquals(1, audio.stops)
        assertFalse(engine.status.value.isRecording)
        assertFalse(engine.status.value.isSealed)
        assertEquals("PENDING", db.evidenceDao().getLatestTranscriptionAttempt(id)!!.state)
        assertEquals(41, db.evidenceDao().getChunksForIncident(id).size)
    }
    @Test fun speechInitializationAndProcessingFailuresDoNotStopCapture() = runBlocking {
        for (initialization in listOf(true, false)) {
            configureVoice = { it.failStart = initialization; it.failSubmit = !initialization }
            start(); audio.emit()
            withTimeout(5000) { engine.status.first { it.transcriptionError != null } }
            repeat(30) { audio.emit() }
            assertTrue(engine.status.value.isRecording)
            assertEquals(31, engine.status.value.chunkCount)
            assertEquals(0, audio.stops)
            stop()
            assertFalse(engine.status.value.isSealed)
            assertTrue(cloudChanges.contains(engine.status.value.incidentId))
        }
    }
    @Test fun replayAfterRestartPreservesFailedAttemptAndReplacesSpeechWithoutDuplicates() = runBlocking {
        configureVoice = { it.wordsPerChunk = true; it.failFinish = true }
        start(); repeat(3) { audio.emit() }; stop()
        val id = engine.status.value.incidentId
        var dao = db.evidenceDao()
        val oldAttempt = dao.getLatestTranscriptionAttempt(id)!!
        val oldText = dao.getIncidentById(id)!!.transcript
        assertTrue(oldText.contains("words 0"))
        val originals = dao.getChunksForIncident(id).map { it.chunkContentHash }
        // A fresh engine has no queue or callbacks from the prior process. Only the Room journal remains.
        configureVoice = { it.wordsPerChunk = true }
        scope.cancel(); db.close()
        db = Room.databaseBuilder(context, EvidenceDatabase::class.java, dbName).build()
        makeEngine(); dao = db.evidenceDao()
        withTimeout(10000) { engine.recoverAndSeal(id).join() }
        assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
        val latest = dao.getLatestTranscriptionAttempt(id)!!
        assertEquals(oldText, latest.previousTranscript)
        assertEquals(oldAttempt, dao.getTranscriptionAttempt(oldAttempt.id))
        val script = dao.getIncidentById(id)!!.transcript
        for (i in 0..3) assertEquals(1, Regex("words $i").findAll(script).count())
        assertEquals(originals, dao.getChunksForIncident(id).map { it.chunkContentHash })
        assertTrue(LedgerVerifier(dao).verifyIncident(dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
    }
    @Test fun failedRetryKeepsExistingScriptAndJournaledWords() = runBlocking {
        configureVoice = { it.wordsPerChunk = true; it.failFinish = true }
        start(); audio.emit(); stop()
        val id = engine.status.value.incidentId
        val old = db.evidenceDao().getIncidentById(id)!!.transcript
        configureVoice = { it.failSubmit = true }
        withTimeout(10000) { engine.recoverAndSeal(id).join() }
        assertFalse(engine.status.value.isSealed)
        assertEquals(old, db.evidenceDao().getIncidentById(id)!!.transcript)
        assertEquals(old, db.evidenceDao().getLatestTranscriptionAttempt(id)!!.previousTranscript)
    }
    @Test fun unresolvedCaptureBlocksRestartAndLateCallbacksStayInOriginalSession() = runBlocking {
        start(); audio.emit()
        val firstId = engine.status.value.incidentId
        val oldAudio = audio; val oldVoice = voice
        oldAudio.terminated = false; oldAudio.failStop = true
        stop()
        assertTrue(engine.status.value.shutdownUnresolved)
        engine.startRecording("VIDEO")
        assertEquals(firstId, engine.status.value.incidentId)
        oldAudio.emit() // cleanup may deliver its last completed media, still to the original incident.
        assertEquals(2, db.evidenceDao().getChunksForIncident(firstId).size)
        oldAudio.terminated = true
        withTimeout(5000) { engine.status.first { !it.isRecording } }
        start()
        val secondId = engine.status.value.incidentId
        assertNotEquals(firstId, secondId)
        oldVoice.callback(LiveTranscriptLine(0, "+00:01", "STALE SPEECH"))
        try { oldAudio.emit(); fail("Closed session callback must be refused") } catch (_: IllegalStateException) { }
        stop()
        assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
        assertFalse(db.evidenceDao().getIncidentById(secondId)!!.transcript.contains("STALE SPEECH"))
        assertEquals(1, db.evidenceDao().getChunksForIncident(secondId).size)
        assertNull(db.evidenceDao().getBlockForIncident(firstId))
    }
    @Test fun consecutiveModesKeepBilingualSpeakersAndRejectTampering() = runBlocking {
        configureVoice = { it.bilingual = true }
        for (mode in listOf("AUDIO", "VIDEO", "AUDIO")) {
            start(mode); stop()
            assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
            val dao = db.evidenceDao(); val id = engine.status.value.incidentId
            val incident = dao.getIncidentById(id)!!; val block = dao.getBlockForIncident(id)!!
            assertTrue(incident.transcript.contains("Speaker 1: \"Hello\" [language=en"))
            assertTrue(incident.transcript.contains("Speaker 2: \"Hola\" [language=es"))
            assertTrue(incident.transcript.contains("Overlapping speech"))
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            val chunk = dao.getChunksForIncident(id).single(); val f = File(chunk.filePath); val bytes = f.readBytes()
            f.appendText("tamper"); assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered); f.writeBytes(bytes)
            dao.updateIncident(incident.copy(transcript = incident.transcript + "tamper"))
            assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Tampered)
            dao.updateIncident(incident)
        }
        assertTrue(LedgerVerifier(db.evidenceDao()).verifyAllLedgers(db.evidenceDao().getLedgerBlocksSnapshot()) is IntegrityResult.Valid)
    }


    @Test fun completedSegmentRegistrationSurvivesCaptureCoroutineCancellation() = runBlocking {
        start()
        val id = engine.status.value.incidentId
        val callback = launch(start = CoroutineStart.UNDISPATCHED) {
            currentCoroutineContext().cancel()
            audio.emit()
        }
        callback.join()
        assertEquals(1, db.evidenceDao().getChunksForIncident(id).size)
        stop()
        assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
        assertEquals(2, db.evidenceDao().getChunksForIncident(id).size)
    }
    @Test fun explicitDeletionOfDisposableIncidentAlsoDeletesItsSpeechJournal() = runBlocking {
        start(); stop()
        val id = engine.status.value.incidentId
        val attempt = db.evidenceDao().getLatestTranscriptionAttempt(id)!!
        db.evidenceDao().deleteIncident(id)
        assertNull(db.evidenceDao().getTranscriptionAttempt(attempt.id))
    }

    @Test fun recoveryCanFinishAProgressingBacklogLongerThanOneSegmentDeadline() = runBlocking {
        configureVoice = { it.failStart = true }
        start(); repeat(12) { audio.emit() }; stop()
        val id = engine.status.value.incidentId
        scope.cancel(); makeEngine(recoveryTimeout = 1000)
        configureVoice = { it.wordsPerChunk = true; it.submitDelayMs = 150 }
        val began = System.nanoTime()
        withTimeout(15000) { engine.recoverAndSeal(id).join() }
        assertTrue((System.nanoTime() - began) / 1_000_000 > 1000)
        assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
        assertEquals(13, db.evidenceDao().getLatestTranscriptionAttempt(id)!!.processedChunks)
    }
    @Test fun savedSpeechReplayCanBePausedAndRetriedWithoutChangingOriginalEvidence() = runBlocking {
        configureVoice = { it.failStart = true }
        start(); audio.emit(); stop()
        val id = engine.status.value.incidentId
        val before = db.evidenceDao().getIncidentById(id)!!
        val chunks = db.evidenceDao().getChunksForIncident(id)
        configureVoice = { it.submitGate = CompletableDeferred() }
        val replay = engine.recoverAndSeal(id)
        withTimeout(5000) { engine.status.first { it.isRecovering && it.transcriptionState == "PROCESSING" } }
        engine.pauseRecovery()
        withTimeout(5000) { replay.join() }
        assertFalse(engine.status.value.isFinalizing)
        assertFalse(engine.status.value.isRecovering)
        assertEquals(before, db.evidenceDao().getIncidentById(id))
        assertEquals(chunks, db.evidenceDao().getChunksForIncident(id))
        configureVoice = { it.wordsPerChunk = true }
        withTimeout(10000) { engine.recoverAndSeal(id).join() }
        assertTrue(engine.status.value.errorMessage, engine.status.value.isSealed)
    }
}
