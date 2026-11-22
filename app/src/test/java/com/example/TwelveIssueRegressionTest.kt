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
import kotlinx.coroutines.flow.first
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

/** Disposable regression fixtures for the previously reproduced failures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TwelveIssueRegressionTest {
    private class Voice : VoiceTranscriber {
        override val isTranscribing = MutableStateFlow(false)
        override val interimCaption = MutableStateFlow("")
        override val recentTranscripts = MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
        override fun clearTranscripts() {}
        override fun startTranscribing(startTimeMs: Long) { isTranscribing.value = true }
        override suspend fun submitSavedMedia(file: File) {}
        override fun stopTranscribing() { isTranscribing.value = false }
    }
    private class Fixture(finalizationWaitTimeoutMs: Long = 5000, recoveryPreparationTimeoutMs: Long = 5000) : AutoCloseable {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, EvidenceDatabase::class.java).build()
        val dao = db.evidenceDao()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dir = File(context.cacheDir, "audit-only-${UUID.randomUUID()}").apply { mkdirs() }
        lateinit var emit: suspend (File,Long,Int)->Unit
        var emitFinal=true
        var stopGate: CompletableDeferred<Unit>? = null
        private val factory: AudioCaptureFactory = { callback, levels -> object : AudioCapture {
            @Volatile private var terminated = true
            private var active = false
            override val isTerminated get() = terminated
            override fun start(incidentId: String, scope: CoroutineScope) { emit=callback; active = true; terminated = false; levels(-20f,.5f) }
            override suspend fun stop() {
                stopGate?.await()
                if (active && emitFinal) {
                    active = false
                    callback(File(dir, "segment.wav").apply { writeBytes(ByteArray(128) { it.toByte() }) }, 1000, 0)
                }
                terminated = true
            }
        } }
        val engine = ForensicRecorderEngine(context, TelemetryManager(context), db, scope,
            Dispatchers.Unconfined, protectMedia = {}, audioFactory = factory,
            voiceFactory = { Voice() }, transcriptDrainTimeoutMs = 5000,
            captureShutdownTimeoutMs = 5000, finalizationWaitTimeoutMs = finalizationWaitTimeoutMs,
            recoveryPreparationTimeoutMs = recoveryPreparationTimeoutMs)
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

    @Test fun microphoneWithNoSamplesNeverClaimsReadyAndStopsWithExplanation() = runBlocking {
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
            until { reads.get() >= 2 }; assertFalse(engine.status.value.captureReady)
            dir = File(context.filesDir, "vault/${engine.status.value.incidentId}")
            ShadowSystemClock.advanceBy(Duration.ofSeconds(60))
            until { !engine.status.value.isRecording }
            val status = engine.status.value
            assertFalse(status.isRecording); assertFalse(status.captureReady)
            assertEquals(0,status.chunkCount);assertFalse(status.isSealed)
            assertTrue(status.errorMessage.orEmpty().contains("No microphone samples"))
            withTimeout(10000) { engine.stopAndSeal().join() }
        } finally { scope.cancel(); db.close(); dir?.deleteRecursively(); ShadowAudioRecord.clearSource() }
    }

    @Test fun ordinaryCaptureForegroundRefusalHasDurableFailureReceipt() {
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
            assertEquals(CaptureRequestState.FAILED,receipts.statuses.value.values.single().state)
            assertTrue(receipts.statuses.value.values.single().message.contains("foreground refusal"))
            assertTrue(shadowOf(service).isStoppedBySelf)
        } finally { controller.destroy(); shadowOf(Looper.getMainLooper()).idle() }
    }

    @Test fun stopBarrierIncludesTerminalNoticeInSealAndRejectsOrdinaryLateBookmarks() = runBlocking {
        Fixture().use { f ->
            f.start(call = true)
            val id = f.engine.status.value.incidentId
            f.engine.markBookmark("LOCAL_NOTICE_REQUESTED", expectedIncidentId = id)
            f.engine.markBookmark("LOCAL_NOTICE_GENERATION_STARTED", expectedIncidentId = id)
            until { runBlocking { f.dao.getBookmarksForIncident(id).size == 2 } }
            f.stopGate = CompletableDeferred()
            f.engine.registerSealBarrier(id) { f.engine.markInternalNotice("LOCAL_NOTICE_INTERRUPTED","Local playback interrupted",id) }
            val stop = f.engine.stopAndSeal()
            assertTrue(f.engine.status.value.isFinalizing)
            // This is the exact engine call made by the service's cancelled-notice catch.
            f.engine.markBookmark("LOCAL_NOTICE_INTERRUPTED", expectedIncidentId = id)
            f.stopGate!!.complete(Unit)
            withTimeout(10000) { stop.join() }
            val tags = f.dao.getBookmarksForIncident(id).map { it.tag }
            assertTrue(f.engine.status.value.errorMessage, f.engine.status.value.isSealed)
            assertEquals(listOf("LOCAL_NOTICE_REQUESTED", "LOCAL_NOTICE_GENERATION_STARTED", "LOCAL_NOTICE_INTERRUPTED"), tags)
            assertTrue(LedgerVerifier(f.dao).verifyIncident(f.dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
        }
    }

    @Test fun queuedAudioBookmarkKeepsTapTimeDespiteDelayedDatabaseWrite() = runBlocking {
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
                assertEquals("Queued bookmarks are not saved yet",0,f.engine.status.value.bookmarkCount)
                ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
                release.complete(Unit)
                until { runBlocking { f.dao.getBookmarksForIncident(id).size == 2 } }
                until { f.engine.status.value.bookmarkCount == 2 }
                val incident = f.dao.getIncidentById(id)!!
                val bookmark = f.dao.getBookmarksForIncident(id).single { it.tag == "user-tap" }
                val tapOffset = bookmark.timestampMs - incident.timestamp
                val drift = bookmark.elapsedDurationMs - tapOffset
                assertTrue("tap=$tapOffset recorded=${bookmark.elapsedDurationMs}", kotlin.math.abs(drift) < 500)
                f.stop()
                assertTrue(f.engine.status.value.errorMessage, f.engine.status.value.isSealed)
            } finally { release.complete(Unit) }
        }
    }

    @Test fun partialWavCreatesPlayableDerivativePreservesOriginalAndAuthenticatesProvenance() = runBlocking {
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
                val chunk=f.dao.getChunksForIncident(id).single()
                assertEquals("recovered_audio_chunk_0.wav",File(chunk.filePath).name)
                assertEquals(1000L,chunk.durationMs)
                assertTrue(f.engine.status.value.errorMessage,f.engine.status.value.isSealed)
                val seal=f.dao.getBlockForIncident(id)!!
                assertTrue(LedgerVerifier(f.dao).verifyIncident(seal) is IntegrityResult.Valid)
                val record=f.dao.getIncidentById(id)!!
                val archive=EvidencePackageExporter(f.context).create(record,listOf(chunk),emptyList(),seal,true)
                java.util.zip.ZipFile(archive).use { zip -> assertArrayEquals(wav.readBytes(),zip.getInputStream(zip.getEntry("recovery/audio_chunk_0.wav")).readBytes()) };archive.delete()
                wav.appendBytes(byteArrayOf(1,2))
                assertTrue(LedgerVerifier(f.dao).verifyIncident(seal) is IntegrityResult.Tampered)
            } finally { folder.deleteRecursively() }
        }
    }

    @Test fun independentDeviceSnapshotSealsValidateWithoutRenumberingLocalLedger() = runBlocking {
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
                val sentinel=Incident("local-sentinel","LOCAL","Original local recording",1,"AUDIO",0,0,0,Sha256Util.GENESIS_HASH,Sha256Util.GENESIS_HASH,"",false)
                dao.insertIncident(sentinel)
                val before=dao.getIncidentsSnapshot()
                records.forEach { r -> assertTrue(com.example.cloud.ImportedEvidence.verify(CloudVaultRestore.Snapshot(r.incident,r.chunks,r.bookmarks,r.block)) is IntegrityResult.Valid);assertEquals(1L,r.block.blockNumber) }
                assertEquals(before,dao.getIncidentsSnapshot());assertTrue(dao.getLedgerBlocksSnapshot().isEmpty())

            } }
        } finally { target.close() }
    }
    @Test fun databaseStallDoesNotBlockCaptureAndBoundedFileBacklogStopsTruthfully() = runBlocking {
        Fixture().use { f ->
            val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
            f.emitFinal=false
            f.replaceDao(object: EvidenceDao by f.dao {
                override suspend fun insertChunk(chunk: EvidenceChunk) { entered.complete(Unit);release.await();f.dao.insertChunk(chunk) }
            })
            try {
                f.start();val id=f.engine.status.value.incidentId
                fun file(n:Int)=File(f.dir,"saved-$n.wav").apply { writeBytes(ByteArray(128){n.toByte()}) }
                withTimeout(300) { f.emit(file(0),100,0) };entered.await()
                withTimeout(300) { f.emit(file(1),100,1);f.emit(file(2),100,2) }
                val overflow=file(3)
                assertTrue(runCatching { f.emit(overflow,100,3) }.exceptionOrNull()?.message.orEmpty().contains("cannot keep up"))
                assertTrue(overflow.exists());assertTrue(f.engine.status.value.isFinalizing)
                release.complete(Unit);withTimeout(10000) { f.engine.stopAndSeal().join() }
                assertEquals(3,f.dao.getChunksForIncident(id).size);assertFalse(f.engine.status.value.isSealed)
                assertTrue(f.engine.status.value.errorMessage.orEmpty().contains("cannot keep up"))
            } finally { release.complete(Unit) }
        }
    }
    @Test fun verificationReceiptPersistsAgainstExactSealWithoutRewritingEvidence(): Unit = runBlocking {
        Fixture().use { f ->
            f.start();f.stop();val id=f.engine.status.value.incidentId;val block=f.dao.getBlockForIncident(id)!!
            val before=f.dao.getIncidentById(id);val chunks=f.dao.getChunksForIncident(id)
            val store=VerificationReceipts(f.context,encrypt={it},decrypt={it})
            store.record(block,IntegrityResult.Tampered(block.blockNumber,id,"Injected changed media"))
            val reopened=VerificationReceipts(f.context,encrypt={it},decrypt={it})
            assertFalse(reopened.receipts.value[id]!!.valid);assertTrue(reopened.receipts.value[id]!!.applies(block))
            assertFalse(reopened.receipts.value[id]!!.applies(block.copy(blockHash="other")))
            assertEquals(before,f.dao.getIncidentById(id));assertEquals(chunks,f.dao.getChunksForIncident(id));assertEquals(block,f.dao.getBlockForIncident(id))
            store.record(block,LedgerVerifier(f.dao).verifyIncident(block));assertTrue(store.receipts.value[id]!!.valid)
            f.context.getSharedPreferences("eviddex_verification_receipts",Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
    @Test fun liveAssistantSnapshotFollowsChangesAndKeepsRelationsOnSelectedIncident() = runBlocking {
        Fixture().use { f ->
            f.start();f.stop();val id=f.engine.status.value.incidentId
            val flow=f.dao.observeSnapshot(id)
            val first=flow.first()!!;assertEquals(id,first.incident.id);assertTrue(first.chunks.all { it.incidentId==id })
            f.dao.updateIncident(first.incident.copy(title="Fresh stored title"))
            val changed=flow.first()!!;assertEquals("Fresh stored title",changed.incident.title);assertEquals(first.chunks,changed.chunks)
            assertNull(f.dao.observeSnapshot("absent-other-record").first())
        }
    }

    @Test fun cancelBeforeInitializationCompletesNeverStartsMicrophoneEvenBeforeDeadline() = runBlocking {
        Fixture().use { f ->
            val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();var starts=0
            f.replaceDao(object: EvidenceDao by f.dao { override suspend fun insertIncident(incident: Incident) { entered.complete(Unit);release.await();f.dao.insertIncident(incident) } })
            try {
                f.engine.startRecording();entered.await();val stop=f.engine.stopAndSeal();release.complete(Unit)
                withTimeout(10000) { stop.join() }
                assertFalse(f.engine.status.value.captureReady);assertFalse(f.engine.status.value.isSealed)
                assertTrue(f.engine.status.value.errorMessage.orEmpty().contains("cancelled"));assertEquals(0,f.dao.getChunksForIncident(f.engine.status.value.incidentId).size)
            } finally { release.complete(Unit) }
        }
    }

    @Test fun stopCanCancelAnAdmittedNoticeBeforeItsLazyBodyStartsAndRejectsLateAdmission() = runBlocking {
        Fixture().use { f ->
            f.start(call=true);val id=f.engine.status.value.incidentId;var entered=false
            val notice=f.scope.launch(start=CoroutineStart.LAZY) { entered=true;f.engine.markBookmark("LOCAL_NOTICE_REQUESTED",expectedIncidentId=id) }
            assertTrue(f.engine.registerSealBarrier(id) { notice.cancel();notice.join() })
            val stop=f.engine.stopAndSeal();assertFalse(f.engine.registerSealBarrier(id) { error("Late notice must not be admitted") })
            notice.start();withTimeout(10000) { stop.join() }
            assertFalse(entered);assertTrue(f.engine.status.value.errorMessage,f.engine.status.value.isSealed)
            assertTrue(f.dao.getBookmarksForIncident(id).isEmpty())
        }
    }

    private suspend fun recoveryPreparationControl(expire: Boolean) {
        Fixture(finalizationWaitTimeoutMs=75, recoveryPreparationTimeoutMs=if(expire)150 else 5000).use { f ->
            val id=UUID.randomUUID().toString();val original="Original saved script"
            val file=File(f.dir,"saved.wav").apply { writeBytes(ByteArray(128) { it.toByte() }) }
            val hash=Sha256Util.hashFile(file);val chain=Sha256Util.computeChainedHash(Sha256Util.GENESIS_HASH,0,file.length(),hash)
            f.dao.insertIncident(Incident(id,"RECOVERY-PREPARATION","Saved capture",1,"AUDIO",1000,1,128,
                Sha256Util.GENESIS_HASH,chain,"",false,transcript=original))
            f.dao.insertChunk(EvidenceChunk(UUID.randomUUID().toString(),id,0,file.path,128,1000,1,hash,Sha256Util.GENESIS_HASH,chain,0.0,0.0,0f,0f))
            val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();var first=true
            f.replaceDao(object: EvidenceDao by f.dao {
                override suspend fun getIncidentById(id: String): Incident? {
                    if(first) { first=false;entered.complete(Unit);release.await() }
                    return f.dao.getIncidentById(id)
                }
            })
            try {
                val retry=f.engine.recoverAndSeal(id);entered.await();delay(300)
                assertEquals(expire,f.engine.status.value.shutdownUnresolved)
                assertTrue("Preparation still owns the retained media",f.engine.status.value.isFinalizing)
                if(expire) assertTrue(f.engine.status.value.errorMessage.orEmpty().contains("Saved-media recovery preparation"))
                else assertFalse("Capture-start deadline must not cancel a progressing replay",retry.isCompleted)
                release.complete(Unit)
                withTimeout(10000) { retry.join();while(f.engine.status.value.isFinalizing) delay(5) }
                assertEquals(f.engine.status.value.errorMessage,!expire,f.engine.status.value.isSealed)
                assertEquals(hash,Sha256Util.hashFile(file))
                if(expire) { assertEquals(original,f.dao.getIncidentById(id)!!.transcript);assertNull(f.dao.getBlockForIncident(id)) }
                else assertTrue(LedgerVerifier(f.dao).verifyIncident(f.dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
            } finally { release.complete(Unit) }
        }
    }
    @Test fun savedMediaPreparationCanExceedCaptureStartupDeadlineAndSeal() = runBlocking { recoveryPreparationControl(false) }
    @Test fun savedMediaPreparationHasItsOwnDeadlineAndRetainsOriginalScript() = runBlocking { recoveryPreparationControl(true) }

}
