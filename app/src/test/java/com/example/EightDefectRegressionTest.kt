package com.example

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.*
import com.example.crypto.*
import com.example.data.local.EvidenceDatabase
import com.example.data.model.*
import com.example.export.EvidencePackageExporter
import com.example.recorder.*
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/** Regressions for the eight remaining defects; all fixtures are disposable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
class EightDefectRegressionTest {
    private class Voice: VoiceTranscriber {
        override val isTranscribing=MutableStateFlow(false)
        override val interimCaption=MutableStateFlow("")
        override val recentTranscripts=MutableStateFlow<List<LiveTranscriptLine>>(emptyList())
        override fun clearTranscripts() {}
        override fun startTranscribing(startTimeMs:Long) { isTranscribing.value=true }
        override suspend fun submitSavedMedia(file:File) {}
        override fun stopTranscribing() { isTranscribing.value=false }
    }
    private class F:AutoCloseable {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val db=Room.inMemoryDatabaseBuilder(context,EvidenceDatabase::class.java).build()
        val dao=db.evidenceDao()
        val scope=CoroutineScope(Dispatchers.IO+SupervisorJob())
        val id="review-${UUID.randomUUID()}"
        val folder=File(context.filesDir,"vault/$id").apply { mkdirs() }
        val raw=File(folder,"audio_chunk_0.wav")
        val engine=ForensicRecorderEngine(context,TelemetryManager(context),db,scope,Dispatchers.Unconfined,
            protectMedia={},voiceFactory={Voice()})
        suspend fun seal(priorJournal:Boolean=false):Incident {
            val source="Original capture journal; this is disposable review data."
            dao.insertIncident(Incident(id,"REVIEW","Disposable review",1,"AUDIO",0,0,0,
                Sha256Util.GENESIS_HASH,Sha256Util.GENESIS_HASH,"",false,transcript=source))
            if(priorJournal) dao.insertTranscriptionAttempt(TranscriptionAttempt(UUID.randomUUID().toString(),id,1,source,source,state="PENDING"))
            raw.writeBytes(ByteArray(44)+ByteArray(88200) { (it%101).toByte() })
            val before=Sha256Util.hashFile(raw)
            withTimeout(15000) { engine.recoverAndSeal(id).join() }
            assertTrue(engine.status.value.errorMessage,engine.status.value.isSealed)
            assertEquals(before,Sha256Util.hashFile(raw))
            return dao.getIncidentById(id)!!
        }
        suspend fun imported():Pair<File,CloudVaultRestore.Snapshot> {
            val incident=seal();val chunk=dao.getChunksForIncident(id).single();val block=dao.getBlockForIncident(id)!!
            val dir=File(context.filesDir,"imported_evidence/review-${UUID.randomUUID()}").apply { mkdirs() }
            File(chunk.filePath).copyTo(File(dir,"chunk_0.wav"));raw.copyTo(File(dir,raw.name))
            val manifest=EvidencePackageExporter(context).manifest(incident,listOf(chunk),emptyList(),block,true)
            val bytes=manifest.toString().toByteArray();File(dir,"manifest.json").writeBytes(bytes)
            File(dir,"source.json").writeText(JSONObject().put("owner","review-owner").put("manifestHash",Sha256Util.hashBytes(bytes)).toString())
            val destination=File(dir.parentFile,Sha256Util.hashBytes("review-owner".toByteArray())+"_"+id+"_"+Sha256Util.hashBytes(bytes))
            check(dir.renameTo(destination))
            return destination to CloudVaultRestore.parseAny(manifest,destination)
        }
        override fun close() { scope.cancel();db.close();folder.deleteRecursively() }
    }

    @Test fun priorJournalRetainsRecoveryProvenanceAndOriginalTamperingFails():Unit=runBlocking {
        F().use { f ->
            val incident=f.seal(priorJournal=true);val block=f.dao.getBlockForIncident(f.id)!!
            assertEquals(1,RecoveryArtifacts.entries(incident.transcript).size)
            assertTrue(LedgerVerifier(f.dao).verifyIncident(block) is IntegrityResult.Valid)
            f.raw.appendBytes(byteArrayOf(7,9))
            assertTrue(LedgerVerifier(f.dao).verifyIncident(block) is IntegrityResult.Tampered)
        }
    }
    @Test fun importedVerificationRereadsCurrentManifest():Unit=runBlocking {
        F().use { f ->
            val (dir,snapshot)=f.imported()
            try {
                val hash=Sha256Util.hashFile(File(dir,"manifest.json"))
                val record=ImportedRecord("import:${dir.name}","review-owner",hash,dir,snapshot)
                assertTrue(ImportedEvidence.verify(record) is IntegrityResult.Valid)
                File(dir,"manifest.json").writeText("damaged stored manifest")
                assertTrue(runCatching { ImportedEvidence.verify(record) }.isFailure)
            } finally { dir.deleteRecursively() }
        }
    }
    @Test fun damagedImportRemainsVisibleAndAllowsRedownload():Unit=runBlocking {
        F().use { f ->
            val (dir,_)=f.imported()
            try {
                ImportedEvidence.refresh(f.context);assertTrue(ImportedEvidence.records.value.any { it.directory==dir })
                File(dir,"manifest.json").appendText(" ")
                ImportedEvidence.refresh(f.context);assertNotNull(ImportedEvidence.records.value.single { it.directory==dir }.failure)
                assertTrue(dir.isDirectory)
                // The production cache predicate is only an isDirectory check, not validation.
                val source=JSONObject(File(dir,"source.json").readText());val owner=source.getString("owner");val hash=source.getString("manifestHash")
                val expected=File(dir.parentFile,Sha256Util.hashBytes(owner.toByteArray())+"_"+f.id+"_"+hash)
                assertEquals(expected,dir)
                assertFalse(ImportedEvidence.exists(f.context,owner,f.id,hash))
            } finally { dir.deleteRecursively() }
        }
    }
    @Test fun missingSealBindsIncidentObservationWithoutChangingCapturedFields():Unit=runBlocking {
        F().use { f ->
            f.dao.insertIncident(Incident(f.id,"REVIEW","Disposable orphan seal",1,"AUDIO",1000,1,100,
                Sha256Util.GENESIS_HASH,Sha256Util.GENESIS_HASH,"old-root",true))
            val result=LedgerVerifier(f.dao).verifyAllLedgers(emptyList());assertTrue(result is IntegrityResult.Tampered)
            assertEquals(f.id,(result as IntegrityResult.Tampered).incidentId)
            val original=f.dao.getIncidentById(f.id)!!
            val receipts=VerificationReceipts(f.context,encrypt={it},decrypt={it})
            receipts.recordMissingSeal(original,result)
            assertTrue(receipts.receipts.value[f.id]!!.applies(original,null))
            assertFalse(receipts.receipts.value[f.id]!!.applies(original.copy(transcript="changed"),null))
            assertEquals(original,f.dao.getIncidentById(f.id))
        }
    }
    @Test fun damagedAuxiliaryReceiptStoreRetainsBytesAndVaultAvailability() {
        F().use { f ->
            val prefs=f.context.getSharedPreferences("eviddex_verification_receipts",Context.MODE_PRIVATE)
            val original=prefs.getString("protected",null)
            try {
                prefs.edit().putString("protected",android.util.Base64.encodeToString("invalid JSON".toByteArray(),android.util.Base64.NO_WRAP)).commit()
                val encoded=prefs.getString("protected",null)
                val receipts=VerificationReceipts(f.context,encrypt={it},decrypt={it})
                assertNotNull(receipts.warning.value);assertTrue(receipts.receipts.value.isEmpty())
                assertTrue(prefs.all.filterKeys { it.startsWith("quarantine:") }.values.contains(encoded))
                assertNotNull(VerificationReceipts(f.context,encrypt={it},decrypt={it}).warning.value)
                receipts.recordArtifact("legacy","hash",IntegrityResult.Valid(1,1,legacyBlocks=1))
                assertTrue(receipts.receipts.value["legacy"]!!.reason.contains("not authenticated"))
                receipts.recordArtifact("pending","hash",IntegrityResult.Valid(0,1))
                assertTrue(receipts.receipts.value["pending"]!!.reason.contains("no final seal"))
            } finally { prefs.edit().apply { if(original==null)remove("protected") else putString("protected",original) }.commit() }
        }
    }
    @Test fun exportRefusesStalePayloadAndVerifiesAtomicSnapshot():Unit=runBlocking {
        F().use { f ->
            val sealed=f.seal();val chunks=f.dao.getChunksForIncident(f.id);val block=f.dao.getBlockForIncident(f.id)!!
            assertTrue(LedgerVerifier(f.dao).verifyIncident(block) is IntegrityResult.Valid)
            val stale=sealed.copy(transcript="Earlier visible transcript snapshot")
            assertTrue(runCatching { EvidencePackageExporter(f.context).create(stale,chunks,emptyList(),block,true) }.isFailure)
            assertTrue(runCatching { EvidencePackageExporter(f.context).manifest(stale,chunks,emptyList(),block,true) }.isFailure)
            val saved=com.example.export.EvidenceReads.snapshot(f.db,f.id)
            assertTrue(com.example.export.EvidenceReads.verify(saved))
            val file=EvidencePackageExporter(f.context).create(saved.incident,saved.chunks,saved.bookmarks,saved.block,true)
            try { ZipFile(file).use { zip ->
                val manifest=JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().readText())
                assertEquals("passed",manifest.getString("localIntegrityCheck"))
                assertEquals(sealed.transcript,CloudVaultRestore.parse(manifest,f.folder).incident.transcript)
            } } finally { file.delete() }
        }
    }
}
