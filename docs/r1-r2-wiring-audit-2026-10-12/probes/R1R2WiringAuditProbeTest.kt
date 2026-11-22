package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.data.local.EvidenceDao
import com.example.data.local.EvidenceDatabase
import com.example.data.model.EvidenceChunk
import com.example.recorder.*
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/** Diagnostic probes: a passing assertion reproduces a gap, not a completed fix. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class R1R2WiringAuditProbeTest {
    private class Voice : VoiceTranscriber {
        override val isTranscribing = MutableStateFlow(false)
        override val interimCaption = MutableStateFlow("")
        override val recentTranscripts = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
        val files = mutableListOf<String>()
        override fun clearTranscripts() {}
        override fun startTranscribing(startTimeMs: Long) { isTranscribing.value = true }
        override fun stopTranscribing() { isTranscribing.value = false }
        override suspend fun submitSavedMedia(file: File) { files.add(file.name) }
    }
    private suspend fun awaitCondition(predicate: () -> Boolean) {
        withTimeout(5000) { while (!predicate()) delay(5) }
    }
    private fun inputClosed(engine: ForensicRecorderEngine): Boolean {
        val s = ForensicRecorderEngine::class.java.getDeclaredField("session").apply { isAccessible = true }.get(engine) ?: return false
        return s.javaClass.getDeclaredField("inputClosed").apply { isAccessible = true }.getBoolean(s)
    }
    @Test fun finalChunkCanBeSkippedWhenEmptyQueryResumesAfterInputCloses() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, EvidenceDatabase::class.java).build()
        val dao = db.evidenceDao()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dir = File(context.cacheDir, "audit-race-${UUID.randomUUID()}").apply { mkdirs() }
        val readEmpty = CompletableDeferred<Unit>(); val returnEmpty = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>(); val voice = Voice()
        val engine = ForensicRecorderEngine(context, TelemetryManager(context), db, scope, Dispatchers.Unconfined,
            protectMedia = {}, voiceFactory = { voice }, audioFactory = { callback, _ -> object : AudioCapture {
                override val isTerminated = true
                override fun start(incidentId: String, scope: CoroutineScope) { started.complete(Unit) }
                override suspend fun stop() {
                    val file = File(dir, "final.wav").apply { writeBytes(ByteArray(128) { it.toByte() }) }
                    callback(file, 100, 0)
                }
            } })
        val controlledDao = object : EvidenceDao by dao {
            override suspend fun getChunk(id: String, index: Int): EvidenceChunk? {
                val read = dao.getChunk(id, index)
                if (index == 0 && read == null && !readEmpty.isCompleted) {
                    readEmpty.complete(Unit)
                    returnEmpty.await() // A legal suspension after the SELECT result, before caller continuation.
                }
                return read
            }
        }
        ForensicRecorderEngine::class.java.getDeclaredField("dao").apply { isAccessible = true }.set(engine, controlledDao)
        try {
            engine.startRecording()
            withTimeout(5000) { started.await(); readEmpty.await() }
            val stop = engine.stopAndSeal()
            awaitCondition { inputClosed(engine) }
            val id = engine.status.value.incidentId
            assertEquals(1, dao.getChunksForIncident(id).size)
            returnEmpty.complete(Unit)
            withTimeout(5000) { stop.join() }
            val attempt = dao.getLatestTranscriptionAttempt(id)!!
            println("LAST_CHUNK_RACE chunks=${dao.getChunksForIncident(id).size} submitted=${voice.files.size} processed=${attempt.processedChunks} state=${attempt.state} sealed=${engine.status.value.isSealed}")
            assertTrue("Defect reproduction: a chunk was sealed without submission", engine.status.value.isSealed)
            assertEquals(0, voice.files.size)
            assertEquals(0, attempt.processedChunks)
            assertEquals("COMPLETE", attempt.state)
            assertTrue(LedgerVerifier(dao).verifyIncident(dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
        } finally { returnEmpty.complete(Unit); scope.cancel(); db.close(); dir.deleteRecursively() }
    }
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun audioStopHasNoDeadlineWhileItsCaptureJobRemainsAlive() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val release = CompletableDeferred<Unit>()
        val captureJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            withContext(NonCancellable) { release.await() }
        }
        val audio = AudioChunkRecorder(context, onChunkReady = { _, _, _ -> }, onAudioLevel = { _, _ -> })
        AudioChunkRecorder::class.java.getDeclaredField("recordingJob").apply { isAccessible = true }.set(audio, captureJob)
        try {
            val stop = backgroundScope.async { audio.stop() }
            runCurrent(); advanceTimeBy(120_000); runCurrent()
            println("AUDIO_STOP virtualElapsedMs=${testScheduler.currentTime} stopCompleted=${stop.isCompleted} captureCompleted=${captureJob.isCompleted}")
            assertFalse(stop.isCompleted)
            assertFalse(audio.isTerminated)
            release.complete(Unit); stop.await()
        } finally { release.complete(Unit); captureJob.cancel() }
    }
    @Test fun slowPendingJournalWriteKeepsStopFinalizingBeyondSpeechDrainBudget() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, EvidenceDatabase::class.java).build()
        val dao = db.evidenceDao()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dir = File(context.cacheDir, "audit-journal-${UUID.randomUUID()}").apply { mkdirs() }
        val started = CompletableDeferred<Unit>(); val submitted = CompletableDeferred<Unit>()
        val journalBlocked = CompletableDeferred<Unit>(); val releaseJournal = CompletableDeferred<Unit>()
        val voice = object : VoiceTranscriber {
            override val isTranscribing = MutableStateFlow(false)
            override val interimCaption = MutableStateFlow("")
            override val recentTranscripts = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
            override fun clearTranscripts() {}
            override fun startTranscribing(startTimeMs: Long) {}
            override fun stopTranscribing() {}
            override suspend fun submitSavedMedia(file: File) { submitted.complete(Unit); awaitCancellation() }
        }
        lateinit var emit: suspend () -> Unit
        val engine = ForensicRecorderEngine(context, TelemetryManager(context), db, scope, Dispatchers.Unconfined,
            protectMedia = {}, transcriptDrainTimeoutMs = 100, voiceFactory = { voice },
            audioFactory = { callback, _ -> object : AudioCapture {
                override val isTerminated = true
                override fun start(incidentId: String, scope: CoroutineScope) {
                    emit = { callback(File(dir, "saved.wav").apply { writeBytes(ByteArray(128)) }, 100, 0) }
                    started.complete(Unit)
                }
                override suspend fun stop() {}
            } })
        val controlledDao = object : EvidenceDao by dao {
            override suspend fun updateTranscriptionAttempt(attempt: com.example.data.model.TranscriptionAttempt) {
                if (attempt.state == "PENDING" && attempt.error.isNotEmpty()) {
                    journalBlocked.complete(Unit); releaseJournal.await()
                }
                dao.updateTranscriptionAttempt(attempt)
            }
        }
        ForensicRecorderEngine::class.java.getDeclaredField("dao").apply { isAccessible = true }.set(engine, controlledDao)
        try {
            engine.startRecording(); withTimeout(5000) { started.await(); emit(); submitted.await() }
            val stop = engine.stopAndSeal()
            withTimeout(5000) { journalBlocked.await() }
            delay(500)
            println("SPEECH_DRAIN budgetMs=100 additionalJournalDelayMs=500 stopCompleted=${stop.isCompleted} finalizing=${engine.status.value.isFinalizing} unresolved=${engine.status.value.shutdownUnresolved}")
            assertFalse(stop.isCompleted)
            assertTrue(engine.status.value.isFinalizing)
            assertFalse(engine.status.value.shutdownUnresolved)
            releaseJournal.complete(Unit); withTimeout(5000) { stop.join() }
            assertFalse(engine.status.value.isSealed)
        } finally { releaseJournal.complete(Unit); scope.cancel(); db.close(); dir.deleteRecursively() }
    }
}
