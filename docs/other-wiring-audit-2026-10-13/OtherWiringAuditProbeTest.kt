package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.CloudVaultRestore
import com.example.crypto.*
import com.example.data.local.*
import com.example.data.model.*
import com.example.export.EvidencePackageExporter
import com.example.recorder.*
import com.example.service.*
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowAudioRecord
import java.io.File
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Passing probes reproduce defects; none are remediation or hardware acceptance tests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OtherWiringAuditProbeTest {
    private class Voice : VoiceTranscriber {
        override val isTranscribing = MutableStateFlow(false)
        override val interimCaption = MutableStateFlow("")
        override val recentTranscripts = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
        override fun clearTranscripts() {}
        override fun startTranscribing(startTimeMs: Long) { isTranscribing.value = true }
        override suspend fun submitSavedMedia(file: File) {}
        override fun stopTranscribing() { isTranscribing.value = false }
    }
    private class Fixture : AutoCloseable {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, EvidenceDatabase::class.java).build()
        val dao = db.evidenceDao()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dir = File(context.cacheDir, "audit-only-${UUID.randomUUID()}").apply { mkdirs() }
        var stopGate: CompletableDeferred<Unit>? = null
        private val factory: AudioCaptureFactory = { callback, _ -> object : AudioCapture {
            @Volatile private var terminated = true
            private var active = false
            override val isTerminated get() = terminated
            override fun start(incidentId: String, scope: CoroutineScope) { active = true; terminated = false }
            override suspend fun stop() {
                stopGate?.await()
                if (active) {
                    active = false
                    callback(File(dir, "segment.wav").apply { writeBytes(ByteArray(128) { it.toByte() }) }, 1000, 0)
                }
                terminated = true
            }
        } }
        val engine = ForensicRecorderEngine(context, TelemetryManager(context), db, scope,
            Dispatchers.Unconfined, protectMedia = {}, audioFactory = factory,
            voiceFactory = { Voice() }, transcriptDrainTimeoutMs = 5000,
            captureShutdownTimeoutMs = 5000, finalizationWaitTimeoutMs = 5000)
        fun replaceDao(dao: EvidenceDao) {
            ForensicRecorderEngine::class.java.getDeclaredField("dao").apply { isAccessible = true }.set(engine, dao)
        }
        suspend fun start(call: Boolean = false) {
            engine.startRecording(callMetadata = if (call) CallCaptureMetadata(consentAffirmed = true, noticeRequested = true) else null)
            until { engine.status.value.captureReady }
        }
        suspend fun stop() { withTimeout(10000) { engine.stopAndSeal().join() } }
        override fun close() { stopGate?.complete(Unit); scope.cancel(); db.close(); dir.deleteRecursively() }
    }
    private companion object {
        suspend fun until(check: () -> Boolean) { withTimeout(10000) { while (!check()) delay(5) } }
    }

    @Test fun microphoneReturningNoSamplesStillShowsReadyWithoutAnyWarningState() = runBlocking {
        val reads = AtomicInteger()
        ShadowAudioRecord.setSource(object : ShadowAudioRecord.AudioRecordSource {
            override fun readInShortArray(audioData: ShortArray, offset: Int, size: Int, isBlocking: Boolean): Int {
                reads.incrementAndGet(); return 0
            }
        })
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, EvidenceDatabase::class.java).build()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val telemetry = TelemetryManager(context)
        val engine = ForensicRecorderEngine(context, telemetry, db, scope, Dispatchers.Unconfined,
            protectMedia = {}, voiceFactory = { Voice() }, transcriptDrainTimeoutMs = 5000)
        var dir: File? = null
        try {
            engine.startRecording()
            until { engine.status.value.captureReady && reads.get() >= 2 }
            dir = File(context.filesDir, "vault/${engine.status.value.incidentId}")
            ShadowSystemClock.advanceBy(Duration.ofSeconds(60))
            delay(30)
            val status = engine.status.value
            assertTrue(status.isRecording); assertTrue(status.captureReady)
            assertEquals(0, status.chunkCount); assertNull(status.errorMessage)
            assertEquals(-60f, telemetry.telemetryState.value.audioAmplitudeDb, 0f)
            assertFalse(telemetry.telemetryState.value.audioAmplitudeDb < -65f)
            println("AUDIT_NO_MIC_SAMPLES elapsedClockMs=60000 reads=${reads.get()} captureReady=true chunks=0 error=null rmsDb=-60 lowInputWarningCondition=false")
            withTimeout(10000) { engine.stopAndSeal().join() }
        } finally { scope.cancel(); db.close(); dir?.deleteRecursively(); ShadowAudioRecord.clearSource() }
    }

    @Test fun ordinaryCaptureForegroundRefusalHasNoVisibleErrorOrRequestReceipt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("eviddex_capture_requests", Context.MODE_PRIVATE).edit().clear().commit()
        val receipts = CaptureRequests.reopenForTests(context)
        val controller = Robolectric.buildService(CallTestService::class.java)
        val service = controller.get()
        val ops = FakeServiceOperations()
        service.ops = ops; service.captures = receipts
        service.recoveries = RecoveryRequests.reopenForTests(context)
        service.foregroundError = SecurityException("audit-injected foreground refusal")
        controller.create()
        try {
            service.onStartCommand(Intent(context, ForensicRecorderService::class.java).apply {
                action = ForensicRecorderService.ACTION_START; putExtra("mediaType", "AUDIO")
            }, 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, ops.captureCalls)
            assertNull(ops.status.value.errorMessage)
            assertTrue(receipts.statuses.value.isEmpty())
            assertTrue(shadowOf(service).isStoppedBySelf)
            println("AUDIT_ORDINARY_START_REFUSED captureCalls=0 error=null receipts=0")
        } finally { controller.destroy(); shadowOf(Looper.getMainLooper()).idle() }
    }

    @Test fun stoppingDuringNoticeDropsTheInterruptedEventFromSealedEvidence() = runBlocking {
        Fixture().use { f ->
            f.start(call = true)
            val id = f.engine.status.value.incidentId
            f.engine.markBookmark("LOCAL_NOTICE_REQUESTED", expectedIncidentId = id)
            f.engine.markBookmark("LOCAL_NOTICE_GENERATION_STARTED", expectedIncidentId = id)
            until { runBlocking { f.dao.getBookmarksForIncident(id).size == 2 } }
            f.stopGate = CompletableDeferred()
            val stop = f.engine.stopAndSeal()
            assertTrue(f.engine.status.value.isFinalizing)
            // This is the exact engine call made by the service's cancelled-notice catch.
            f.engine.markBookmark("LOCAL_NOTICE_INTERRUPTED", expectedIncidentId = id)
            f.stopGate!!.complete(Unit)
            withTimeout(10000) { stop.join() }
            val tags = f.dao.getBookmarksForIncident(id).map { it.tag }
            assertTrue(f.engine.status.value.errorMessage, f.engine.status.value.isSealed)
            assertEquals(listOf("LOCAL_NOTICE_REQUESTED", "LOCAL_NOTICE_GENERATION_STARTED"), tags)
            assertTrue(LedgerVerifier(f.dao).verifyIncident(f.dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
            println("AUDIT_NOTICE_STOP sealed=true events=$tags terminalEvent=false")
        }
    }

    @Test fun queuedAudioBookmarkUsesCommitTimeInsteadOfTapTime() = runBlocking {
        Fixture().use { f ->
            f.start()
            val id = f.engine.status.value.incidentId
            val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            f.replaceDao(object : EvidenceDao by f.dao {
                override suspend fun insertBookmark(bookmark: IncidentBookmark) {
                    if (bookmark.tag == "writer-blocker") { entered.complete(Unit); release.await() }
                    f.dao.insertBookmark(bookmark)
                }
            })
            try {
                f.engine.markBookmark("writer-blocker", expectedIncidentId = id)
                withTimeout(5000) { entered.await() }
                f.engine.markBookmark("user-tap", expectedIncidentId = id)
                ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
                release.complete(Unit)
                until { runBlocking { f.dao.getBookmarksForIncident(id).size == 2 } }
                val incident = f.dao.getIncidentById(id)!!
                val bookmark = f.dao.getBookmarksForIncident(id).single { it.tag == "user-tap" }
                val tapOffset = bookmark.timestampMs - incident.timestamp
                val drift = bookmark.elapsedDurationMs - tapOffset
                assertTrue("tap=$tapOffset recorded=${bookmark.elapsedDurationMs}", drift >= 9900)
                f.stop()
                assertTrue(f.engine.status.value.errorMessage, f.engine.status.value.isSealed)
                println("AUDIT_BOOKMARK_TIME tapOffsetMs=$tapOffset savedOffsetMs=${bookmark.elapsedDurationMs} driftMs=$drift sealed=true")
            } finally { release.complete(Unit) }
        }
    }

    @Test fun firstPartialWavRetainsPcmButCannotBecomeReachableMedia() = runBlocking {
        Fixture().use { f ->
            val id = UUID.randomUUID().toString()
            f.dao.insertIncident(Incident(id = id, caseNumber = "AUDIT", title = "Disposable interrupted WAV",
                timestamp = System.currentTimeMillis(), mediaType = "AUDIO", durationMs = 0, totalChunks = 0,
                totalSizeBytes = 0, genesisHash = Sha256Util.GENESIS_HASH, finalChainHash = Sha256Util.GENESIS_HASH,
                merkleRoot = "", isSealed = false))
            val folder = File(f.context.filesDir, "vault/$id").apply { mkdirs() }
            val wav = File(folder, "audio_chunk_0.wav").apply { writeBytes(ByteArray(44) + ByteArray(88200) { (it % 100).toByte() }) }
            val before = Sha256Util.hashFile(wav)
            try {
                withTimeout(10000) { f.engine.recoverAndSeal(id).join() }
                assertTrue(wav.isFile); assertEquals(before, Sha256Util.hashFile(wav))
                assertTrue(f.dao.getChunksForIncident(id).isEmpty())
                assertFalse(f.engine.status.value.isSealed)
                assertTrue(f.engine.status.value.errorMessage.orEmpty().contains("No completed media segments"))
                println("AUDIT_PARTIAL_WAV originalBytes=${wav.length()} retained=true indexedChunks=0 retryError=${f.engine.status.value.errorMessage}")
            } finally { folder.deleteRecursively() }
        }
    }

    @Test fun independentDeviceLedgersCannotBeRestoredAsOneAccountLedger() = runBlocking {
        val target = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), EvidenceDatabase::class.java).build()
        try {
            Fixture().use { a -> Fixture().use { b ->
                a.start(); a.stop(); b.start(); b.stop()
                val records = listOf(a, b).map { f ->
                    val id = f.engine.status.value.incidentId
                    val i = f.dao.getIncidentById(id)!!
                    val chunks = f.dao.getChunksForIncident(id)
                    val marks = f.dao.getBookmarksForIncident(id)
                    val block = f.dao.getBlockForIncident(id)!!
                    val parsed = CloudVaultRestore.parse(EvidencePackageExporter(f.context).manifest(i, chunks, marks, block, true), File(f.dir, "restore"))
                    parsed.chunks.forEachIndexed { n, c -> File(c.filePath).apply { parentFile!!.mkdirs(); File(chunks[n].filePath).copyTo(this) } }
                    parsed
                }
                assertTrue(records.all { it.block.blockNumber == 1L })
                val dao = target.evidenceDao()
                var rejected: IntegrityResult? = null
                try {
                    target.withTransaction {
                        records.forEach { r -> dao.insertIncident(r.incident); r.chunks.forEach { dao.insertChunk(it) }; r.bookmarks.forEach { dao.insertBookmark(it) }; dao.insertBlock(r.block) }
                        rejected = LedgerVerifier(dao).verifyAllLedgers(dao.getLedgerBlocksSnapshot())
                        check(rejected is IntegrityResult.Valid) { "Audit expected restore rejection" }
                    }
                    fail("Expected separate ledgers to be rejected")
                } catch (_: IllegalStateException) {}
                assertTrue(rejected is IntegrityResult.Tampered)
                assertTrue(dao.getIncidentsSnapshot().isEmpty())
                println("AUDIT_MULTI_DEVICE_RESTORE sealsIndividuallyValid=true accountRestore=$rejected transactionRolledBack=true")
            } }
        } finally { target.close() }
    }
}
