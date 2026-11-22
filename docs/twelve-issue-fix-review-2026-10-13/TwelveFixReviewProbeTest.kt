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

/** Passing diagnostics reproduce defects; they are not remediation tests or user evidence. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
class TwelveFixReviewProbeTest {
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
            return dir to CloudVaultRestore.parseAny(manifest,dir)
        }
        override fun close() { scope.cancel();db.close();folder.deleteRecursively() }
    }

    @Test fun priorJournalDropsRecoveryProvenanceAndOriginalTamperingStillVerifies():Unit=runBlocking {
        F().use { f ->
            val incident=f.seal(priorJournal=true);val block=f.dao.getBlockForIncident(f.id)!!
            assertTrue("Bug: staged prior source drops the new provenance",RecoveryArtifacts.entries(incident.transcript).isEmpty())
            assertTrue(LedgerVerifier(f.dao).verifyIncident(block) is IntegrityResult.Valid)
            f.raw.appendBytes(byteArrayOf(7,9))
            assertTrue("Bug: the retained original is now outside the final verification",LedgerVerifier(f.dao).verifyIncident(block) is IntegrityResult.Valid)
            println("REVIEW_F03: prior journal present; original bytes preserved during recovery; provenance missing; altered original still returns Valid")
        }
    }
    @Test fun importedVerificationUsesCachedSnapshotAndIgnoresChangedManifest():Unit=runBlocking {
        F().use { f ->
            val (dir,snapshot)=f.imported()
            try {
                assertTrue(ImportedEvidence.verify(snapshot) is IntegrityResult.Valid)
                File(dir,"manifest.json").writeText("damaged stored manifest")
                assertTrue("Bug: verify does not reread its claimed immutable manifest",ImportedEvidence.verify(snapshot) is IntegrityResult.Valid)
                println("REVIEW_F05_F10: stored manifest changed; cached snapshot verification still returns Valid")
            } finally { dir.deleteRecursively() }
        }
    }
    @Test fun damagedImportDisappearsWhileDirectoryStillSuppressesRedownload():Unit=runBlocking {
        F().use { f ->
            val (dir,_)=f.imported()
            try {
                ImportedEvidence.refresh(f.context);assertTrue(ImportedEvidence.records.value.any { it.directory==dir })
                File(dir,"manifest.json").appendText(" ")
                ImportedEvidence.refresh(f.context);assertFalse(ImportedEvidence.records.value.any { it.directory==dir })
                assertTrue(dir.isDirectory)
                // The production cache predicate is only an isDirectory check, not validation.
                val source=JSONObject(File(dir,"source.json").readText());val owner=source.getString("owner");val hash=source.getString("manifestHash")
                val expected=File(dir.parentFile,Sha256Util.hashBytes(owner.toByteArray())+"_"+f.id+"_"+hash)
                assertTrue(dir.renameTo(expected))
                try { assertTrue(ImportedEvidence.exists(f.context,owner,f.id,hash)) }
                finally { expected.renameTo(dir) }
                println("REVIEW_F05_F10: damaged copy hidden; files retained; exists remains true so restore skips redownload")
            } finally { dir.deleteRecursively() }
        }
    }
    @Test fun missingSealCannotBindAFailedReceiptAndLedgerStillDetectsIt():Unit=runBlocking {
        F().use { f ->
            f.dao.insertIncident(Incident(f.id,"REVIEW","Disposable orphan seal",1,"AUDIO",1000,1,100,
                Sha256Util.GENESIS_HASH,Sha256Util.GENESIS_HASH,"old-root",true))
            val result=LedgerVerifier(f.dao).verifyAllLedgers(emptyList());assertTrue(result is IntegrityResult.Tampered)
            assertEquals(f.id,(result as IntegrityResult.Tampered).incidentId)
            assertFalse(VerificationReceipt(f.id,"missing-seal",false,result.reason,1).applies(null))
            println("REVIEW_F10: ledger detects orphan sealed incident; receipt applies(null) is false; no block exists for per-block publication")
        }
    }
    @Test fun damagedAuxiliaryReceiptStoreThrowsInsteadOfPreservingVaultAvailability() {
        F().use { f ->
            val prefs=f.context.getSharedPreferences("eviddex_verification_receipts",Context.MODE_PRIVATE)
            val original=prefs.getString("protected",null)
            try {
                prefs.edit().putString("protected",android.util.Base64.encodeToString("invalid JSON".toByteArray(),android.util.Base64.NO_WRAP)).commit()
                val failure=runCatching { VerificationReceipts(f.context,encrypt={it},decrypt={it}) }.exceptionOrNull()
                assertNotNull(failure);assertTrue(failure is org.json.JSONException)
                println("REVIEW_F10: corrupt auxiliary receipt JSON throws during construction; Vault has no catch around lazy store creation")
            } finally { prefs.edit().apply { if(original==null)remove("protected") else putString("protected",original) }.commit() }
        }
    }
    @Test fun exportCanLabelStalePayloadVerifiedEvenWhenItsMetadataSealDoesNotMatch():Unit=runBlocking {
        F().use { f ->
            val sealed=f.seal();val chunks=f.dao.getChunksForIncident(f.id);val block=f.dao.getBlockForIncident(f.id)!!
            assertTrue(LedgerVerifier(f.dao).verifyIncident(block) is IntegrityResult.Valid)
            val stale=sealed.copy(transcript="Earlier visible transcript snapshot")
            val file=EvidencePackageExporter(f.context).create(stale,chunks,emptyList(),block,true)
            try { ZipFile(file).use { zip ->
                val manifest=JSONObject(zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().readText())
                assertEquals("passed",manifest.getString("localIntegrityCheck"));assertTrue(manifest.getBoolean("metadataProtected"))
                assertNotEquals(block.metadataHash,EvidenceSeal.metadataHash(stale,chunks,emptyList()))
                assertTrue(runCatching { CloudVaultRestore.parse(manifest,f.folder) }.isFailure)
                println("REVIEW_EXPORT: live DB seal valid; exported stale script labelled passed/metadataProtected; production manifest parser rejects it")
            } } finally { file.delete() }
        }
    }
}
