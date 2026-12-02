package com.example.recorder

import android.content.Context
import androidx.room.withTransaction
import com.example.crypto.EvidenceSeal
import com.example.crypto.LedgerVerifier
import com.example.crypto.IntegrityResult
import com.example.crypto.MerkleTreeUtil
import com.example.crypto.Sha256Util
import com.example.data.local.EvidenceDatabase
import com.example.data.model.EvidenceChunk
import com.example.data.model.CallCaptureMetadata
import com.example.data.model.Incident
import com.example.data.model.IncidentBookmark
import com.example.data.model.LedgerBlock
import com.example.emergency.EmergencyPhraseMatcher
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

import com.example.data.model.TranscriptionAttempt
import kotlinx.coroutines.*

data class RecordingStatus(
    val isRecording: Boolean = false, val incidentId: String = "", val caseNumber: String = "",
    val mediaType: String = "AUDIO", val elapsedMs: Long = 0L, val chunkCount: Int = 0,
    val currentRollingHash: String = Sha256Util.GENESIS_HASH, val lastChunkHash: String = "",
    val bookmarkCount: Int = 0, val isSealed: Boolean = false, val isFinalizing: Boolean = false,
    val shutdownUnresolved: Boolean = false, val isRecovering: Boolean = false, val transcriptionState: String = "IDLE",
    val transcribedChunks: Int = 0, val transcriptionError: String? = null, val errorMessage: String? = null,
    val callCapture: CallCaptureMetadata? = null, val captureReady: Boolean = false,
    val captureRequestId: String = "", val inputState: String = "WAITING_SAMPLES",
    val isEmergency: Boolean = false, val emergencyPhraseElapsedMs: Long? = null
)

class ForensicRecorderEngine(
    private val context: Context,
    val telemetryManager: TelemetryManager,
    private val db: EvidenceDatabase = EvidenceDatabase.getInstance(context),
    private val engineScope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val callbackDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val onSealed: (String) -> Unit = {},
    private val onEvidenceChanged: (String) -> Unit = {},
    private val onRecoveryFinalized: (String, String, RecordingStatus) -> Unit = { _, _, _ -> },
    private val onCaptureFinalized: (String, String, RecordingStatus) -> Unit = { _, _, _ -> },
    private val protectMedia: (File) -> Unit = com.example.security.EvidenceFiles::protect,
    private val audioFactory: AudioCaptureFactory? = null,
    private val videoFactory: AudioCaptureFactory? = null,
    private val voiceFactory: ((LiveTranscriptLine) -> Unit) -> VoiceTranscriber =
        { callback -> ForensicVoiceTranscriber(context, callback) },
    private val transcriptDrainTimeoutMs: Long = 60_000,
    private val recoveryDrainTimeoutMs: Long = 180_000,
    private val captureShutdownTimeoutMs: Long = 50_000,
    private val finalizationWaitTimeoutMs: Long = 5_000,
    private val recoveryPreparationTimeoutMs: Long = 180_000
) {
    private val dao = db.evidenceDao()
    private val _status = MutableStateFlow(RecordingStatus())
    val status: StateFlow<RecordingStatus> = _status.asStateFlow()
    private class Session(val id: String, val recovery: Boolean = false, val recoveryRequestId: String? = null,
        val captureRequestId: String = "", emergencyPhrase: String? = null) {
        val attemptId = UUID.randomUUID().toString()
        val started = CompletableDeferred<Unit>()
        val wake = Channel<Unit>(Channel.CONFLATED)
        val startedElapsedMs = android.os.SystemClock.elapsedRealtime()
        val pendingMedia = java.util.concurrent.atomic.AtomicInteger(0)
        val emergencyMatcher = emergencyPhrase?.takeIf { it.isNotBlank() }?.let(::EmergencyPhraseMatcher)
        var dialerOffered = false
        @Volatile var beforeSeal: (suspend () -> Unit)? = null
        var capture: AudioCapture? = null
        var voice: VoiceTranscriber? = null
        var speechJob: Deferred<Unit>? = null
        var result: CompletableDeferred<Result<String>>? = null
        @Volatile var finalChunkCount: Int? = null
        @Volatile var inputClosed = false
        @Volatile var abortStart = false
        @Volatile var pauseReason: String? = null
        @Volatile var sealAdmitted = false
        @Volatile var pauseRequested = false
        @Volatile var acceptSpeech = true
        @Volatile var acceptMedia = true
        @Volatile var writeFailure: Exception? = null
    }
    @Volatile private var session: Session? = null
    var transcriber: VoiceTranscriber = ForensicVoiceTranscriber(context)
        private set
    val videoPreview get() = (session?.capture as? VideoChunkRecorder)?.preview
    /** Capture source startup is separate from receiving the first microphone sample. */
    suspend fun awaitCaptureInitialized() { checkNotNull(session).started.await() }
    private data class Write(val session: Session, val operation: suspend () -> Unit, val done: CompletableDeferred<Unit>)
    private val writes = Channel<Write>(Channel.UNLIMITED)
    init {
        engineScope.launch {
            for (write in writes) {
                try { write.operation(); write.done.complete(Unit) }
                catch (e: Exception) {
                    write.session.writeFailure = e
                    update(write.session) { it.copy(errorMessage = e.message ?: "Evidence write failed.") }
                    write.done.completeExceptionally(e)
                }
            }
        }
    }
    private fun update(s: Session, change: (RecordingStatus) -> RecordingStatus) {
        _status.update { if (it.incidentId == s.id && session === s) change(it) else it }
    }
    private fun enqueue(s: Session, operation: suspend () -> Unit): CompletableDeferred<Unit> {
        val done = CompletableDeferred<Unit>()
        check(writes.trySend(Write(s, operation, done)).isSuccess) { "Evidence writer is unavailable." }
        return done
    }
    private fun changed(id: String) { try { onEvidenceChanged(id) } catch (_: Exception) {} }
    private fun recoveryFinished(s: Session, finished: RecordingStatus) {
        val requestId = s.recoveryRequestId ?: return
        try { onRecoveryFinalized(s.id, requestId, finished) } catch (_: Exception) {}
    }
    private fun captureFinished(s: Session, finished: RecordingStatus) {
        if (s.recovery || s.captureRequestId.isEmpty()) return
        try { onCaptureFinalized(s.id, s.captureRequestId, finished) } catch (_: Exception) {}
    }
    private suspend fun chunkReady(s: Session, file: File, duration: Long, index: Int): Unit = withContext(NonCancellable) {
        // Once a completed file reaches us, finish registration even if capture is being cancelled.
        // Video retains its job ownership while this bounded, single-file handoff is outstanding.
        check(s.acceptMedia && session === s) { "Capture session is closed; original media retained for recovery." }
        if (s.pendingMedia.incrementAndGet() > 3) {
            s.pendingMedia.decrementAndGet()
            val failure = IllegalStateException("Evidence storage cannot keep up. Capture stopped; completed original files are retained for recovery.")
            s.writeFailure = failure
            update(s) { it.copy(errorMessage = failure.message) }
            stopAndSeal()
            throw failure
        }
        val capturedAt = System.currentTimeMillis()
        val telemetry = telemetryManager.telemetryState.value.forEvidence()
        enqueue(s) {
          try {
            protectMedia(file)
            db.withTransaction {
                val incident = checkNotNull(dao.getIncidentById(s.id))
                check(!incident.isSealed) { "Cannot append to a closed incident." }
                check(index == incident.totalChunks) { "Capture chunk sequence is incomplete." }
                val length = com.example.security.EvidenceFiles.length(file)
                val content = Sha256Util.hashFile(file)
                val chain = Sha256Util.computeChainedHash(incident.finalChainHash, index, length, content)
                dao.insertChunk(EvidenceChunk(UUID.randomUUID().toString(), s.id, index,
                    file.absolutePath, length, duration, capturedAt, content,
                    incident.finalChainHash, chain, telemetry.latitude, telemetry.longitude,
                    telemetry.motionIntensityG, telemetry.compassDegrees))
                val note = "\nSEGMENT $index: ${telemetry.locationDescription()}; accelerometerAvailable=${telemetry.accelerometerAvailable}; compassAvailable=${telemetry.compassAvailable}"
                dao.updateIncident(incident.copy(totalChunks = index + 1, totalSizeBytes = incident.totalSizeBytes + length,
                    durationMs = incident.durationMs + duration, finalChainHash = chain, transcript = incident.transcript + note))
                dao.getTranscriptionAttempt(s.attemptId)?.let { dao.updateTranscriptionAttempt(it.copy(sourceTranscript = it.sourceTranscript + note)) }
                update(s) { it.copy(chunkCount = index + 1, currentRollingHash = chain, lastChunkHash = content,
                    elapsedMs = s.capture?.mediaElapsedMs ?: if (it.mediaType == "VIDEO") it.elapsedMs else (android.os.SystemClock.elapsedRealtime() - s.startedElapsedMs).coerceAtLeast(0)) }
            }
            changed(s.id)
            s.wake.trySend(Unit)
          } finally { s.pendingMedia.decrementAndGet() }
        }.invokeOnCompletion { failure -> if (failure != null && session === s && s.acceptMedia) stopAndSeal() }
        Unit
    }
    private fun appendTranscript(s: Session, line: LiveTranscriptLine) {
        val text = "\n[${line.relativeTime}] ${line.speaker}: \"${line.text}\" [language=${line.language}; confidence=${if (line.confidence.isFinite()) "%.2f".format(Locale.US, line.confidence) else "unavailable"}]"
        val persisted = synchronized(this) {
            if (!s.acceptSpeech || session !== s) return
            enqueue(s) {
            db.withTransaction {
                val incident = checkNotNull(dao.getIncidentById(s.id)); check(!incident.isSealed)
                val attempt = checkNotNull(dao.getTranscriptionAttempt(s.attemptId))
                dao.updateTranscriptionAttempt(attempt.copy(speech = attempt.speech + text))
                // A replay stages its replacement until successful; old words stay visible and journaled.
                if (!s.recovery) dao.updateIncident(incident.copy(transcript = incident.transcript + text))
            }
            changed(s.id)
            }
        }
        // Backpressure applies only to the speech worker, bounding outstanding transcript writes.
        runBlocking { persisted.await() }
        synchronized(this) {
            val current = _status.value
            if (s !== session || !current.isRecording || current.isFinalizing || !current.captureReady) return
            if (s.emergencyMatcher?.accept(line.text, line.speaker, line.timestampMs) == true) {
                update(s) { it.copy(emergencyPhraseElapsedMs = android.os.SystemClock.elapsedRealtime()) }
            }
        }
    }

    @Synchronized internal fun claimEmergencyDialer(id: String, now: Long): Boolean {
        val active = session?.takeIf { it.id == id } ?: return false
        val current = _status.value
        val detectedAt = current.emergencyPhraseElapsedMs ?: return false
        if (!current.isRecording || current.isFinalizing || active.dialerOffered || now - detectedAt !in 0..10_000L) return false
        active.dialerOffered = true
        return true
    }
    private suspend fun startSpeech(s: Session, timestamp: Long, source: String, previous: String) {
        dao.insertTranscriptionAttempt(TranscriptionAttempt(s.attemptId, s.id, System.currentTimeMillis(), source, previous))
        s.speechJob = engineScope.async {
            try {
                if (s.pauseRequested) throw CancellationException("Recovery paused")
                val voice = voiceFactory { appendTranscript(s, it) }
                s.voice = voice; transcriber = voice
                update(s) { it.copy(transcriptionState = "PROCESSING") }
                voice.startTranscribing(timestamp)
                var index = 0
                while (true) {
                    var chunk = dao.getChunk(s.id, index)
                    if (chunk == null) {
                        if (!s.inputClosed) { s.wake.receive(); continue }
                        val expected = checkNotNull(s.finalChunkCount) { "Final media coverage is unavailable." }
                        check(index <= expected) { "Transcript coverage exceeds the saved media." }
                        if (index == expected) break
                        // The original SELECT may have completed before Stop committed its final file.
                        // Closed input publishes an immutable count; every remaining row must be reread.
                        chunk = checkNotNull(dao.getChunk(s.id, index)) { "Saved segment $index is missing; transcript remains pending." }
                    }
                    // Waits/failures here cannot block capture, file protection, or cloud scheduling.
                    withTimeout(recoveryDrainTimeoutMs) { voice.submitSavedMedia(File(chunk.filePath)) }
                    index++
                    val processed = index
                    enqueue(s) {
                        val attempt = checkNotNull(dao.getTranscriptionAttempt(s.attemptId))
                        dao.updateTranscriptionAttempt(attempt.copy(state = "PROCESSING", processedChunks = processed))
                    }.await()
                    update(s) { it.copy(transcribedChunks = processed) }
                }
                withTimeout(recoveryDrainTimeoutMs) { voice.finishTranscribing() }
                closeSpeechCallbacks(s)
                enqueue(s) {
                    db.withTransaction {
                        val attempt = checkNotNull(dao.getTranscriptionAttempt(s.attemptId))
                        val incident = checkNotNull(dao.getIncidentById(s.id)); check(!incident.isSealed)
                        val chunks = dao.getChunksForIncident(s.id)
                        requireCompleteCoverage(s, chunks, incident.totalChunks, attempt.processedChunks)
                        check(!s.pauseRequested) { s.pauseReason ?: "Transcription paused." }
                        dao.updateTranscriptionAttempt(attempt.copy(state = "COMPLETE", error = ""))
                        check(!s.pauseRequested) { s.pauseReason ?: "Transcription paused." }
                        // Replacement speech stays staged until the immutable seal transaction commits.
                        // A paused or failed replay must never replace the previously visible script.
                    }
                }.await()
                update(s) { it.copy(transcriptionState = "COMPLETE") }; changed(s.id)
            } catch (e: Exception) {
                closeSpeechCallbacks(s); s.voice?.cancelTranscribing()
                val reason = s.pauseReason ?: if (e is CancellationException) "Speech processing paused; retry saved media from the Vault." else e.message ?: "Speech processing interrupted"
                withContext(NonCancellable) {
                    enqueue(s) {
                        dao.getTranscriptionAttempt(s.attemptId)?.let { dao.updateTranscriptionAttempt(it.copy(state = "PENDING", error = reason)) }
                    }.await()
                    update(s) { it.copy(transcriptionState = "PENDING", transcriptionError = reason) }
                    changed(s.id)
                }
                throw e
            }
        }
    }
    @Synchronized private fun closeSpeechCallbacks(s: Session) { s.acceptSpeech = false }
    @Synchronized fun startRecording(mediaType: String = "AUDIO", title: String = "", callMetadata: CallCaptureMetadata? = null,
        captureRequestId: String = "", emergencyPhrase: String? = null) {
        if (_status.value.isRecording || _status.value.isFinalizing || session?.capture?.isTerminated == false) return
        if (mediaType !in listOf("AUDIO", "VIDEO")) { _status.value = RecordingStatus(errorMessage = "Unsupported recording mode."); return }
        // Reject before a session, capture source or incident is created.
        require(callMetadata == null || mediaType == "AUDIO") { "Call capture supports manual microphone audio only." }
        require(emergencyPhrase == null || mediaType == "VIDEO") { "Emergency Mode requires video with microphone audio." }
        val now = System.currentTimeMillis()
        val capturedCall = callMetadata?.atCaptureTime(now)
        val s = Session(UUID.randomUUID().toString(), captureRequestId = captureRequestId, emergencyPhrase = emergencyPhrase); session = s
        val levels: (Float, Float) -> Unit = { dbLevel, normalized -> if (session === s && s.acceptMedia) {
            telemetryManager.updateAudioLevel(dbLevel, normalized)
            update(s) { it.copy(captureReady = s.capture?.inputState != "SILENCED_BY_ANDROID", inputState = if (s.capture?.inputState == "SILENCED_BY_ANDROID") "SILENCED_BY_ANDROID" else if (dbLevel <= -79f) "SILENT_SAMPLES" else "ACTIVE", elapsedMs = s.capture?.mediaElapsedMs ?: it.elapsedMs) }
        } }
        val chunks: suspend (File, Long, Int) -> Unit = { f, d, i -> chunkReady(s, f, d, i) }
        val failed: (Exception) -> Unit = { if (session === s && s.acceptMedia) stopAndSeal() }
        s.capture = if (mediaType == "VIDEO") videoFactory?.invoke(chunks, levels)
            ?: VideoChunkRecorder(context, chunks, { elapsed -> if (s.acceptMedia) update(s) { it.copy(elapsedMs = elapsed) } }, failed, levels)
            else audioFactory?.invoke(chunks, levels) ?: AudioChunkRecorder(context, onChunkReady = chunks, onAudioLevel = levels, onFailure = failed)
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(Date(now))
        val case = "EVD-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))}"
        _status.value = RecordingStatus(isRecording = true, incidentId = s.id, caseNumber = case, mediaType = mediaType, transcriptionState = "PENDING", callCapture = capturedCall,
            captureRequestId = captureRequestId, isEmergency = emergencyPhrase != null)
        val initialization = enqueue(s) {
            CaptureRecovery.requireSpace(context.filesDir); telemetryManager.startTracking()
            val tele = telemetryManager.telemetryState.value.forEvidence()
            val source = (capturedCall?.humanReadable() ?: "") + "${if (mediaType == "VIDEO") "Video with audio" else "Audio"} stream initiated at $iso.\nMachine transcript: English/Spanish, offline; model=Whisper-base-int8/sherpa-onnx-1.12.14; diarization=pyannote+speaker-embedding; language selection is estimated; speaker labels are acoustic estimates. Speech may be missed or misrecognized."
            dao.insertIncident(Incident(s.id, case, title.ifBlank { "Incident #$case" }, now, mediaType, 0, 0, 0,
                Sha256Util.GENESIS_HASH, Sha256Util.GENESIS_HASH, "", false, latitude = tele.latitude, longitude = tele.longitude,
                altitude = tele.altitudeMeters, locationDescription = tele.locationDescription(),
                officerOrSubjectInfo = capturedCall?.encode() ?: "", transcript = source))
            startSpeech(s, now, source, "")
            check(!s.abortStart) { "Capture preparation was cancelled; microphone was not started. Existing evidence retained." }
            s.capture!!.start(s.id, engineScope)
            update(s) { it.copy(inputState = if (it.captureReady) it.inputState else "WAITING_SAMPLES") }
            changed(s.id)
        }
        engineScope.launch {
            try { initialization.await(); s.started.complete(Unit) }
            catch (e: Exception) { s.started.completeExceptionally(e); stopAndSeal() }
        }
    }
    @Synchronized fun registerSealBarrier(id: String, barrier: suspend () -> Unit): Boolean {
        val s=session?.takeIf { it.id == id && !it.sealAdmitted } ?: return false
        if(!_status.value.isRecording || _status.value.isFinalizing) return false
        s.beforeSeal=barrier;return true
    }
    @Synchronized fun markInternalNotice(tag: String, notes: String, expectedIncidentId: String) {
        require(tag in setOf("LOCAL_NOTICE_GENERATION_ENDED", "LOCAL_NOTICE_INTERRUPTED", "LOCAL_NOTICE_FAILED"))
        appendBookmark(tag, notes, expectedIncidentId, terminal = true)
    }
    @Synchronized fun markBookmark(tag: String, notes: String = "", expectedIncidentId: String? = null) = appendBookmark(tag, notes, expectedIncidentId, false)
    private fun appendBookmark(tag: String, notes: String, expectedIncidentId: String?, terminal: Boolean) {
        val s = session ?: return
        val current = _status.value
        if (!current.isRecording || (current.isFinalizing && !terminal) || s.sealAdmitted || (expectedIncidentId != null && expectedIncidentId != s.id)) return
        val elapsed = (s.capture?.mediaElapsedMs ?: if (current.mediaType == "VIDEO") current.elapsedMs else android.os.SystemClock.elapsedRealtime() - s.startedElapsedMs).coerceAtLeast(0)
        val now = System.currentTimeMillis(); val tele = telemetryManager.telemetryState.value.forEvidence()
        enqueue(s) {
            db.withTransaction {
                val incident = checkNotNull(dao.getIncidentById(s.id)); check(!incident.isSealed)
                val bookmark = IncidentBookmark(UUID.randomUUID().toString(), s.id, now,
                    elapsed, tag, notes, tele.latitude, tele.longitude)
                dao.insertBookmark(bookmark.copy(bookmarkHash = EvidenceSeal.bookmarkHash(bookmark, 2)))
                val note = "\n[+${bookmark.elapsedDurationMs / 1000}s] BOOKMARK: $tag - $notes"
                dao.updateIncident(incident.copy(transcript = incident.transcript + note))
                dao.getTranscriptionAttempt(s.attemptId)?.let { dao.updateTranscriptionAttempt(it.copy(sourceTranscript = it.sourceTranscript + note)) }
            }; update(s) { it.copy(bookmarkCount = it.bookmarkCount + 1) }; changed(s.id)
        }
    }
    /** Replay from zero rebuilds speaker/language context. Prior attempts and text stay journaled. */
    @Synchronized fun recoverAndSeal(id: String, onCompleted: (String) -> Unit = {}, onFailure: (String) -> Unit = {}, requestId: String? = null): Job {
        check(!_status.value.isRecording && !_status.value.isFinalizing && session?.capture?.isTerminated != false) { "Finish the current recording first." }
        val s = Session(id, recovery = true, recoveryRequestId = requestId); session = s
        _status.value = RecordingStatus(isRecording = true, isFinalizing = true, isRecovering = true, incidentId = id, transcriptionState = "PENDING")
        val initialization = enqueue(s) {
            val original = checkNotNull(dao.getIncidentById(id))
            check(!original.isSealed && dao.getBlockForIncident(id) == null) { "Sealed evidence cannot be rewritten." }
            CaptureRecovery.reconcile(context, db, id, protectMedia)
            val incident = checkNotNull(dao.getIncidentById(id)); val chunks = dao.getChunksForIncident(id)
            check(chunks.isNotEmpty()) { "No completed media segments are available for recovery." }
            chunks.forEach { check(com.example.security.EvidenceFiles.length(File(it.filePath)) == it.byteLength && Sha256Util.hashFile(File(it.filePath)) == it.chunkContentHash) { "Saved media changed; recovery blocked." } }
            val prior = dao.getLatestTranscriptionAttempt(id)
            // Remove only exact legacy machine renderer lines; archive the complete previous transcript.
            val base = prior?.sourceTranscript ?: incident.transcript.lineSequence().filterNot {
                it.startsWith("[+") && it.contains(": \"") && it.contains("\" [language=") && it.endsWith("]") && it.contains("; confidence=")
            }.joinToString("\n")
            val notes = incident.transcript.lineSequence().filter { (it.startsWith("RECOVERY:") || it.startsWith(RecoveryArtifacts.PREFIX)) && it !in base.lineSequence().toSet() }.joinToString("\n")
            startSpeech(s, incident.timestamp, base + "\n$notes\nRECOVERY: Transcript replay attempt ${s.attemptId} from saved segments; interrupted capture may have gaps. Recognition and speaker labels are estimates.", incident.transcript)
            update(s) { it.copy(mediaType = incident.mediaType, caseNumber = incident.caseNumber, elapsedMs = incident.durationMs,
                chunkCount = chunks.size, callCapture = CallCaptureMetadata.decode(incident.officerOrSubjectInfo)) }
        }
        engineScope.launch {
            try { initialization.await(); s.started.complete(Unit) } catch (e: Exception) { s.started.completeExceptionally(e) }
        }; return stopAndSeal(onCompleted, onFailure)
    }
    /** Pauses a saved-media replay without changing its original media or publishing an incomplete replacement. */
    @Synchronized fun pauseRecovery(reason: String = "Transcription paused. Saved media remains available for retry."): Boolean {
        val s = session ?: return false
        if (!s.recovery || !_status.value.isFinalizing) return false
        if (s.sealAdmitted) {
            update(s) { it.copy(errorMessage = "Evidence sealing is already committing. Waiting for protected storage to finish.") }
            return false
        }
        s.pauseRequested = true
        s.pauseReason = reason
        update(s) { it.copy(transcriptionState = "PENDING", transcriptionError = reason, errorMessage = reason) }
        closeSpeechCallbacks(s)
        s.voice?.cancelTranscribing()
        s.speechJob?.cancel(CancellationException(reason))
        return true
    }
    /** Android must end foreground execution promptly; journal cleanup remains owned by engineScope. */
    fun stopRecoveryForServiceTimeout() = pauseRecovery("Android ended background transcription time. Saved media is retained; retry from the Vault.")

    private fun requireCompleteCoverage(s: Session, chunks: List<EvidenceChunk>, total: Int, processed: Int) {
        val expected = checkNotNull(s.finalChunkCount) { "Final media coverage is unavailable." }
        check(s.inputClosed && expected == total && expected == chunks.size && processed == expected &&
            chunks.map { it.chunkIndex } == (0 until expected).toList()) {
            "Transcript coverage is incomplete; saved media remains available for retry."
        }
    }

    private fun cancelSpeech(s: Session) {
        closeSpeechCallbacks(s)
        s.voice?.cancelTranscribing()
        s.speechJob?.cancel(CancellationException(s.pauseReason ?: "Speech completion deadline exceeded"))
    }

    private fun unresolved(s: Session, result: CompletableDeferred<Result<String>>, message: String) {
        update(s) { it.copy(shutdownUnresolved = true, transcriptionState = "PENDING", errorMessage = message) }
        result.complete(Result.failure(IllegalStateException(message)))
    }

    /** A deadline reports unresolved ownership; it never abandons an in-flight capture or transaction. */
    private suspend fun <T> awaitOwned(s: Session, result: CompletableDeferred<Result<String>>,
        work: Deferred<T>, timeoutMs: Long, message: String): T {
        val completed = withTimeoutOrNull(timeoutMs) { work.join(); true } == true
        if (!completed) unresolved(s, result, message)
        // This continuation only monitors the existing owner. The caller already received the deadline result.
        return work.await()
    }

    @Synchronized fun stopAndSeal(onCompleted: (String) -> Unit = {}, onFailure: (String) -> Unit = {}): Job {
        val s = session ?: return engineScope.launch { withContext(callbackDispatcher) { onFailure("No active recording.") } }
        val result = s.result ?: CompletableDeferred<Result<String>>().also { deferred ->
            if (!s.recovery && !s.started.isCompleted) s.abortStart = true
            s.result = deferred; update(s) { it.copy(isFinalizing = true) }
            engineScope.launch {
                var failure: Exception? = null
                // Initialization and capture run outside the timeout coroutine, so blocked native/storage work
                // cannot prevent a truthful deadline response and cannot be discarded by cancelling the waiter.
                // A replay verifies retained encrypted media before speech starts. Its work scales
                // with the recording length and must not use the short microphone-start deadline.
                val preparationDeadline = if (s.recovery) recoveryPreparationTimeoutMs else finalizationWaitTimeoutMs
                if (withTimeoutOrNull(preparationDeadline) { s.started.join(); true } != true) {
                    s.abortStart = true
                    failure = IllegalStateException(if (s.recovery)
                        "Saved-media recovery preparation is still waiting for storage. Originals are retained; new recordings are blocked until it finishes."
                        else "Recording initialization is still waiting for storage. New recordings are blocked until it finishes.")
                    unresolved(s, deferred, failure.message!!)
                    cancelSpeech(s)
                }
                try { s.started.await() } catch (e: Exception) { failure = failure ?: e }
                try { s.beforeSeal?.invoke() } catch (e: Exception) { failure = failure ?: e }
                val captureStop = engineScope.async { s.capture?.stop() }
                try {
                    if (withTimeoutOrNull(captureShutdownTimeoutMs) { captureStop.join(); true } != true) {
                        failure = failure ?: IllegalStateException("Capture shutdown deadline exceeded; completed media is retained.")
                        unresolved(s, deferred, "Capture shutdown unresolved. New recordings are blocked until camera, microphone and final media registration finish.")
                        cancelSpeech(s)
                    }
                    captureStop.await()
                } catch (e: Exception) { failure = failure ?: e }
                if (s.capture?.isTerminated == false) {
                    failure = failure ?: IllegalStateException("Capture shutdown unresolved; saved media is recoverable.")
                    cancelSpeech(s)
                    unresolved(s, deferred, "Capture shutdown unresolved. New recordings are blocked until camera and microphone cleanup completes.")
                    while (s.capture?.isTerminated == false) delay(100)
                }
                telemetryManager.stopTracking()
                try {
                    val closure = enqueue(s) {
                        s.acceptMedia = false
                        check(s.pendingMedia.get() == 0) { "Media registration is still outstanding." }
                        val incident = dao.getIncidentById(s.id)
                        val chunks = dao.getChunksForIncident(s.id)
                        check(incident == null || (incident.totalChunks == chunks.size && chunks.map { it.chunkIndex } == chunks.indices.toList())) {
                            "Saved segment sequence is incomplete; recovery is required."
                        }
                        s.finalChunkCount = chunks.size
                        s.inputClosed = true
                        s.wake.trySend(Unit)
                    }
                    awaitOwned(s, deferred, closure, finalizationWaitTimeoutMs,
                        "Final media registration is waiting for storage. New recordings are blocked until it finishes.")
                } catch (e: Exception) { failure = failure ?: e; cancelSpeech(s) }
                if (failure != null) cancelSpeech(s)
                try {
                    if (s.recovery) s.speechJob?.await()
                    else withTimeout(transcriptDrainTimeoutMs) { s.speechJob?.await() }
                } catch (e: Exception) {
                    failure = failure ?: e
                    cancelSpeech(s)
                    if (withTimeoutOrNull(finalizationWaitTimeoutMs) { s.speechJob?.join(); true } != true) {
                        unresolved(s, deferred, "Transcription cleanup is waiting for storage. Saved media is retained; new recordings are blocked until it finishes.")
                        s.speechJob?.join()
                    }
                }
                try {
                    val seal = enqueue(s) {
                        failure?.let { throw it }; s.writeFailure?.let { throw it }
                        db.withTransaction {
                            val incident = checkNotNull(dao.getIncidentById(s.id))
                            check(!incident.isSealed) { "Incident was already sealed." }
                            val attempt = checkNotNull(dao.getTranscriptionAttempt(s.attemptId))
                            check(attempt.state == "COMPLETE" && !s.pauseRequested) { s.pauseReason ?: "Transcript pending; retry from the Vault." }
                            val chunks = dao.getChunksForIncident(incident.id)
                            requireCompleteCoverage(s, chunks, incident.totalChunks, attempt.processedChunks)
                            check(chunks.isNotEmpty()) { "No media was captured; incident remains unsealed." }
                            val bookmarks = dao.getBookmarksForIncident(incident.id)
                            val root = MerkleTreeUtil.calculateMerkleRoot(chunks.map { it.chunkContentHash } + bookmarks.map { it.bookmarkHash })
                            val sealed = incident.copy(merkleRoot = root, isSealed = true,
                                transcript = attempt.sourceTranscript + attempt.speech)
                            check(RecoveryArtifacts.coverageWarnings(sealed,chunks).isEmpty()) { "Recovery provenance is missing; final sealing blocked. Existing evidence retained." }
                            RecoveryArtifacts.validate(sealed, chunks)
                            val latest = dao.getLatestBlock()
                            var block = LedgerBlock(incidentId = incident.id, caseNumber = incident.caseNumber,
                                timestamp = System.currentTimeMillis(), prevBlockHash = latest?.blockHash ?: Sha256Util.GENESIS_HASH,
                                blockHash = "", merkleRoot = root, chunkCount = chunks.size,
                                byteSize = incident.totalSizeBytes, isVerified = false, sealVersion = 2,
                                metadataHash = EvidenceSeal.metadataHash(sealed, chunks, bookmarks))
                            block = block.copy(blockHash = EvidenceSeal.blockHash(block))
                            // Pause and admission share one short critical section. Once admitted,
                            // this transaction must finish or roll back; pause cannot claim to stop it.
                            synchronized(this@ForensicRecorderEngine) {
                                check(!s.pauseRequested) { s.pauseReason ?: "Transcription paused." }
                                s.sealAdmitted = true
                            }
                            dao.updateIncident(sealed)
                            val number = dao.insertBlock(block)
                            val verification = LedgerVerifier(dao).verifyIncident(block.copy(blockNumber = number))
                            check(verification is IntegrityResult.Valid) { (verification as IntegrityResult.Tampered).reason }
                            dao.updateBlock(block.copy(blockNumber = number, isVerified = true, verificationTimestamp = System.currentTimeMillis()))
                        }
                    }
                    awaitOwned(s, deferred, seal, finalizationWaitTimeoutMs,
                        "Evidence finalization is waiting for storage. New recordings are blocked until the transaction finishes.")
                    synchronized(this@ForensicRecorderEngine) {
                        val finished = _status.value.copy(isRecording = false, isFinalizing = false, isRecovering = false, shutdownUnresolved = false, captureReady = false,
                            isSealed = true, errorMessage = null, transcriptionError = null)
                        update(s) { finished }
                        recoveryFinished(s, finished)
                        captureFinished(s, finished)
                    }
                    deferred.complete(Result.success(s.id)); try { onSealed(s.id) } catch (_: Exception) {}
                } catch (e: Exception) {
                    val message = s.pauseReason ?: if (e is TimeoutCancellationException) "Transcript pending. Saved media is retained; retry from the Vault." else e.message ?: "Recording could not be sealed."
                    try {
                        val pending = enqueue(s) {
                            if (dao.getIncidentById(s.id)?.isSealed != true) {
                                val note = "\nSTOP_STATUS: Unsealed; original media retained. ${message.take(1000)}"
                                if (!s.recovery) dao.getIncidentById(s.id)?.let { incident ->
                                    if (!incident.transcript.endsWith(note)) dao.updateIncident(incident.copy(transcript = incident.transcript + note))
                                }
                                dao.getTranscriptionAttempt(s.attemptId)?.let {
                                    dao.updateTranscriptionAttempt(it.copy(state = "PENDING", error = message,
                                        sourceTranscript = if (!s.recovery && !it.sourceTranscript.endsWith(note)) it.sourceTranscript + note else it.sourceTranscript))
                                }
                            }
                        }
                        awaitOwned(s, deferred, pending, finalizationWaitTimeoutMs,
                            "Pending evidence status is waiting for storage. New recordings are blocked until it finishes.")
                    } catch (_: Exception) { /* Original media remains retained even if the journal is unavailable. */ }
                    synchronized(this@ForensicRecorderEngine) {
                        val finished = _status.value.copy(isRecording = false, isFinalizing = false, isRecovering = false, shutdownUnresolved = false, captureReady = false,
                            isSealed = false, transcriptionState = "PENDING", errorMessage = message)
                        update(s) { finished }
                        // Bind late storage results to the exact request and its immutable final status.
                        recoveryFinished(s, finished)
                        captureFinished(s, finished)
                        changed(s.id)
                        deferred.complete(Result.failure(IllegalStateException(message, e)))
                    }
                }
            }
        }
        return engineScope.launch { val outcome = result.await(); withContext(callbackDispatcher) { outcome.fold(onCompleted, { onFailure(it.message ?: "Recording could not be sealed.") }) } }
    }
}
