package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.data.local.EvidenceDao
import com.example.data.local.EvidenceDatabase
import com.example.data.model.EvidenceChunk
import com.example.data.model.Incident
import com.example.data.model.TranscriptionAttempt
import com.example.recorder.*
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RecordingOwnershipRegressionTest {
    private class Voice : VoiceTranscriber {
        override val isTranscribing = MutableStateFlow(false)
        override val interimCaption = MutableStateFlow("")
        override val recentTranscripts = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
        val submitted = mutableListOf<String>()
        var fail = false
        var gate: CompletableDeferred<Unit>? = null
        val entered = CompletableDeferred<Unit>()
        override fun clearTranscripts() {}
        override fun startTranscribing(startTimeMs: Long) { isTranscribing.value = true; if (fail) error("Injected speech failure") }
        override fun stopTranscribing() { isTranscribing.value = false }
        override suspend fun submitSavedMedia(file: File) { entered.complete(Unit); gate?.await(); submitted.add(file.name) }
    }
    private class Fixture(val deadlineMs: Long = 100) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, EvidenceDatabase::class.java).build()
        val dao = db.evidenceDao()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dir = File(context.cacheDir, "ownership-${UUID.randomUUID()}").apply { mkdirs() }
        val voice = Voice()
        var evidenceChanged: (String) -> Unit = {}
        var recoveryFinished: (String, String, RecordingStatus) -> Unit = { _, _, _ -> }
        lateinit var emit: suspend () -> Unit
        val started = CompletableDeferred<Unit>()
        var captureStarts = 0
        var stopGate: CompletableDeferred<Unit>? = null
        @Volatile var terminated = true
        val factory: AudioCaptureFactory = { callback, _ -> object : AudioCapture {
            override val isTerminated get() = terminated
            override fun start(incidentId: String, scope: CoroutineScope) {
                captureStarts++
                var index = 0
                emit = { callback(File(dir, "segment-${index}.wav").apply { writeBytes(ByteArray(128) { it.toByte() }) }, 100, index++) }
                started.complete(Unit)
            }
            override suspend fun stop() { stopGate?.await(); if (captureStarts > 0) emit(); terminated = true }
        } }
        val engine = ForensicRecorderEngine(context, TelemetryManager(context), db, scope, Dispatchers.Unconfined,
            protectMedia = {}, onEvidenceChanged = { evidenceChanged(it) }, onRecoveryFinalized = { id, requestId, finished -> recoveryFinished(id, requestId, finished) }, voiceFactory = { voice }, audioFactory = factory, videoFactory = factory,
            transcriptDrainTimeoutMs = deadlineMs, captureShutdownTimeoutMs = deadlineMs, finalizationWaitTimeoutMs = deadlineMs)
        fun replaceDao(value: EvidenceDao) { ForensicRecorderEngine::class.java.getDeclaredField("dao").apply { isAccessible = true }.set(engine, value) }
        suspend fun start(mode: String = "AUDIO") { engine.startRecording(mode); withTimeout(5000) { started.await() } }
        fun close() { stopGate?.complete(Unit); voice.gate?.complete(Unit); scope.cancel(); db.close(); dir.deleteRecursively() }
    }
    private suspend fun waitUntil(test: () -> Boolean) { withTimeout(5000) { while (!test()) delay(5) } }

    private fun finalSegmentRace(mode: String) = runBlocking {
        val f = Fixture(5000)
        val readEmpty = CompletableDeferred<Unit>(); val deliverEmpty = CompletableDeferred<Unit>()
        f.replaceDao(object : EvidenceDao by f.dao {
            override suspend fun getChunk(id: String, index: Int): EvidenceChunk? {
                val row = f.dao.getChunk(id, index)
                if (index == 0 && row == null && !readEmpty.isCompleted) { readEmpty.complete(Unit); deliverEmpty.await() }
                return row
            }
        })
        try {
            f.start(mode); readEmpty.await()
            val stop = f.engine.stopAndSeal()
            waitUntil {
                val session = ForensicRecorderEngine::class.java.getDeclaredField("session").apply { isAccessible = true }.get(f.engine)
                session != null && session.javaClass.getDeclaredField("inputClosed").apply { isAccessible = true }.getBoolean(session)
            }
            // Keep the first empty SELECT's delivery paused across durable input closure.
            deliverEmpty.complete(Unit)
            withTimeout(5000) { stop.join() }
            val id = f.engine.status.value.incidentId
            val attempt = f.dao.getLatestTranscriptionAttempt(id)!!
            assertTrue(f.engine.status.value.errorMessage, f.engine.status.value.isSealed)
            assertEquals(1, attempt.processedChunks); assertEquals(1, f.voice.submitted.size)
            assertEquals("COMPLETE", attempt.state)
            assertTrue(LedgerVerifier(f.dao).verifyIncident(f.dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
        } finally { deliverEmpty.complete(Unit); f.close() }
    }
    @Test fun audioFinalSegmentIsProcessedAcrossEmptyQueryAndInputCloseRace() = finalSegmentRace("AUDIO")
    @Test fun videoFinalSegmentIsProcessedAcrossEmptyQueryAndInputCloseRace() = finalSegmentRace("VIDEO")

    @Test fun sealIndependentlyRejectsAnAttemptWithMissingProcessedCoverage() = runBlocking {
        val f = Fixture()
        f.replaceDao(object : EvidenceDao by f.dao {
            override suspend fun getTranscriptionAttempt(id: String): TranscriptionAttempt? {
                val row = f.dao.getTranscriptionAttempt(id)
                return if (row?.state == "COMPLETE") row.copy(processedChunks = 0) else row
            }
        })
        try {
            f.start(); withTimeout(5000) { f.engine.stopAndSeal().join() }
            val id = f.engine.status.value.incidentId
            assertFalse(f.engine.status.value.isSealed)
            assertTrue(f.engine.status.value.errorMessage!!.contains("coverage"))
            assertEquals(1, f.dao.getChunksForIncident(id).size)
            assertNull(f.dao.getBlockForIncident(id))
        } finally { f.close() }
    }

    @Test fun captureDeadlineReportsUnresolvedAndRetainsLateFinalFileBeforeAllowingRestart() = runBlocking {
        val f = Fixture(); f.stopGate = CompletableDeferred(); f.terminated = false
        try {
            f.start(); val firstId = f.engine.status.value.incidentId
            withTimeout(5000) { f.engine.stopAndSeal().join() }
            assertTrue(f.engine.status.value.shutdownUnresolved)
            f.engine.startRecording("VIDEO"); assertEquals(firstId, f.engine.status.value.incidentId)
            f.stopGate!!.complete(Unit)
            withTimeout(5000) { f.engine.status.first { !it.isFinalizing } }
            assertEquals(1, f.dao.getChunksForIncident(firstId).size)
            assertFalse(f.engine.status.value.isSealed); assertFalse(f.engine.status.value.shutdownUnresolved)
            f.engine.startRecording("VIDEO"); assertNotEquals(firstId, f.engine.status.value.incidentId)
            withTimeout(5000) { f.engine.stopAndSeal().join() }
        } finally { f.close() }
    }

    @Test fun delayedPendingJournalReportsOwnershipAndEventuallyFinishesWithoutSealing() = runBlocking {
        val f = Fixture(); f.voice.gate = CompletableDeferred()
        val journalEntered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        f.replaceDao(object : EvidenceDao by f.dao {
            override suspend fun updateTranscriptionAttempt(attempt: TranscriptionAttempt) {
                if (attempt.state == "PENDING" && attempt.error.isNotEmpty()) { journalEntered.complete(Unit); release.await() }
                f.dao.updateTranscriptionAttempt(attempt)
            }
        })
        try {
            f.start(); f.emit(); f.voice.entered.await()
            val id = f.engine.status.value.incidentId
            val stop = f.engine.stopAndSeal(); withTimeout(5000) { journalEntered.await(); stop.join() }
            assertTrue(f.engine.status.value.shutdownUnresolved); assertTrue(f.engine.status.value.isFinalizing)
            f.engine.startRecording("VIDEO"); assertEquals(id, f.engine.status.value.incidentId)
            release.complete(Unit)
            withTimeout(5000) { f.engine.status.first { !it.isFinalizing } }
            assertFalse(f.engine.status.value.shutdownUnresolved); assertFalse(f.engine.status.value.isSealed)
            assertEquals("PENDING", f.dao.getLatestTranscriptionAttempt(id)!!.state)
            assertEquals(2, f.dao.getChunksForIncident(id).size)
        } finally { release.complete(Unit); f.close() }
    }

    @Test fun timedOutInitializationCannotStartCaptureLater() = runBlocking {
        val f = Fixture(); val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        f.replaceDao(object : EvidenceDao by f.dao {
            override suspend fun insertIncident(incident: Incident) { entered.complete(Unit); release.await(); f.dao.insertIncident(incident) }
        })
        try {
            f.engine.startRecording(); entered.await()
            withTimeout(5000) { f.engine.stopAndSeal().join() }
            assertTrue(f.engine.status.value.shutdownUnresolved); assertEquals(0, f.captureStarts)
            release.complete(Unit)
            withTimeout(5000) { f.engine.status.first { !it.isFinalizing } }
            assertEquals(0, f.captureStarts); assertFalse(f.engine.status.value.isSealed)
        } finally { release.complete(Unit); f.close() }
    }

    @Test fun platformTimeoutPreservesSavedMediaAndReportsItsReason() = runBlocking {
        // Exercise the explicit service timeout, not an unrelated 100 ms storage deadline.
        val f = Fixture(5000)
        try {
            f.voice.fail = true; f.start(); withTimeout(5000) { f.engine.stopAndSeal().join() }
            val id = f.engine.status.value.incidentId
            val original = f.dao.getIncidentById(id)!!; val chunks = f.dao.getChunksForIncident(id)
            f.voice.fail = false; f.voice.gate = CompletableDeferred()
            val retry = f.engine.recoverAndSeal(id)
            withTimeout(5000) { f.engine.status.first { it.isRecovering && it.transcriptionState == "PROCESSING" } }
            f.engine.stopRecoveryForServiceTimeout()
            assertEquals("PENDING", f.engine.status.value.transcriptionState)
            assertTrue(f.engine.status.value.errorMessage!!.contains("Android"))
            withTimeout(5000) { retry.join() }
            assertEquals(original, f.dao.getIncidentById(id)); assertEquals(chunks, f.dao.getChunksForIncident(id))
            assertFalse(f.engine.status.value.isSealed)
            assertTrue(f.dao.getLatestTranscriptionAttempt(id)!!.error.contains("Android"))
        } finally { f.close() }
    }

    @Test fun pauseWhileCompletionWriteIsSuspendedKeepsThePreviousScript() = runBlocking {
        val f = Fixture(5000)
        val completeEntered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        try {
            f.voice.fail = true; f.start(); f.engine.stopAndSeal().join()
            val id = f.engine.status.value.incidentId
            val previous = f.dao.getIncidentById(id)!!
            f.voice.fail = false
            f.replaceDao(object : EvidenceDao by f.dao {
                override suspend fun updateTranscriptionAttempt(attempt: TranscriptionAttempt) {
                    if (attempt.state == "COMPLETE") { completeEntered.complete(Unit); release.await() }
                    f.dao.updateTranscriptionAttempt(attempt)
                }
            })
            val retry = f.engine.recoverAndSeal(id)
            withTimeout(5000) { completeEntered.await() }
            assertTrue(f.engine.pauseRecovery("Paused before commit"))
            release.complete(Unit); withTimeout(5000) { retry.join() }
            assertEquals(previous, f.dao.getIncidentById(id))
            assertEquals("PENDING", f.dao.getLatestTranscriptionAttempt(id)!!.state)
            assertNull(f.dao.getBlockForIncident(id))
        } finally { release.complete(Unit); f.close() }
    }

    @Test fun admittedSealCannotBeFalselyPausedAndDelayedCommitKeepsOwnership() = runBlocking {
        val f = Fixture()
        val commitEntered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        try {
            f.voice.fail = true; f.start(); f.engine.stopAndSeal().join()
            val id = f.engine.status.value.incidentId
            f.voice.fail = false
            f.replaceDao(object : EvidenceDao by f.dao {
                override suspend fun updateIncident(incident: Incident) {
                    if (incident.isSealed) { commitEntered.complete(Unit); release.await() }
                    f.dao.updateIncident(incident)
                }
            })
            val retry = f.engine.recoverAndSeal(id)
            withTimeout(5000) { commitEntered.await() }
            assertFalse("An admitted immutable transaction must finish or roll back", f.engine.pauseRecovery())
            withTimeout(5000) { retry.join() }
            assertTrue(f.engine.status.value.shutdownUnresolved)
            f.engine.startRecording(); assertEquals(id, f.engine.status.value.incidentId)
            release.complete(Unit)
            withTimeout(5000) { f.engine.status.first { !it.isFinalizing } }
            assertTrue(f.engine.status.value.isSealed)
            assertTrue(LedgerVerifier(f.dao).verifyIncident(f.dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
        } finally { release.complete(Unit); f.close() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun cancelledAudioLaunchReleasesTheMicrophoneWithoutEnteringTheCaptureBody() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val captureScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val audio = AudioChunkRecorder(context, onChunkReady = { _, _, _ -> }, onAudioLevel = { _, _ -> },
            captureDispatcher = StandardTestDispatcher(testScheduler))
        audio.start("cancelled-launch", captureScope)
        assertFalse(audio.isTerminated)
        captureScope.cancel(); runCurrent()
        assertTrue(audio.isTerminated)
        assertNull(AudioChunkRecorder::class.java.getDeclaredField("audioRecord").apply { isAccessible = true }.get(audio))
    }

    @Test fun finalFailureReceiptRetainsItsSessionUntilTheAppReadsTheResult() = runBlocking {
        val f = Fixture(5000)
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        try {
            f.voice.fail = true; f.start()
            val id = f.engine.status.value.incidentId
            f.evidenceChanged = { changedId ->
                if (changedId == id && !f.engine.status.value.isRecording && !f.engine.status.value.isFinalizing) {
                    entered.complete(Unit)
                    runBlocking { release.await() }
                    assertEquals("App-owned result receipt must still read the original session", id, f.engine.status.value.incidentId)
                }
            }
            val stop = f.engine.stopAndSeal(); withTimeout(5000) { entered.await() }
            val nextStart = async(Dispatchers.Default) { f.engine.startRecording("VIDEO") }
            delay(50)
            assertFalse("New admission must wait until the previous final receipt was delivered", nextStart.isCompleted)
            release.complete(Unit)
            withTimeout(5000) { stop.join(); nextStart.await() }
            assertNotEquals(id, f.engine.status.value.incidentId)
            f.evidenceChanged = {}
            withTimeout(5000) { f.engine.stopAndSeal().join() }
        } finally { release.complete(Unit); f.close() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun audioStopReturnsDeadlineFailureAndRetainsItsUnfinishedWriter() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val release = CompletableDeferred<Unit>()
        val unfinished = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { withContext(NonCancellable) { release.await() } }
        val audio = AudioChunkRecorder(context, onChunkReady = { _, _, _ -> }, onAudioLevel = { _, _ -> }, shutdownTimeoutMs = 100)
        val field = AudioChunkRecorder::class.java.getDeclaredField("recordingJob").apply { isAccessible = true }
        field.set(audio, unfinished)
        try {
            try { audio.stop(); fail("Expected unresolved shutdown") } catch (e: IllegalStateException) { assertTrue(e.message!!.contains("unresolved")) }
            assertEquals(100L, testScheduler.currentTime)
            assertSame(unfinished, field.get(audio)); assertFalse(audio.isTerminated)
            release.complete(Unit); unfinished.join(); assertTrue(audio.isTerminated)
        } finally { release.complete(Unit); unfinished.cancel() }
    }

    @Test fun recoveryFinalEventRetainsRequestAndResultWhenItsCallbackStartsNewCapture() = runBlocking {
        val f = Fixture(5000)
        val event = CompletableDeferred<Triple<String, String, RecordingStatus>>()
        try {
            f.voice.fail = true; f.start(); f.engine.stopAndSeal().join()
            val id = f.engine.status.value.incidentId
            f.voice.fail = false
            f.recoveryFinished = { eventId, requestId, finished ->
                f.engine.startRecording("VIDEO")
                assertNotEquals(eventId, f.engine.status.value.incidentId)
                event.complete(Triple(eventId, requestId, finished))
            }
            withTimeout(5000) { f.engine.recoverAndSeal(id, requestId = "original-retry").join() }
            val (eventId, requestId, finished) = event.await()
            assertEquals(id, eventId); assertEquals("original-retry", requestId)
            assertEquals(id, finished.incidentId); assertTrue(finished.isSealed)
            assertFalse(finished.isRecording); assertFalse(finished.isFinalizing)
            f.recoveryFinished = { _, _, _ -> }
            withTimeout(5000) { f.engine.stopAndSeal().join() }
        } finally { f.close() }
    }
}
