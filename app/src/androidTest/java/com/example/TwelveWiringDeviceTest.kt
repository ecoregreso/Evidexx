package com.example

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.room.withTransaction
import com.example.cloud.*
import com.example.crypto.*
import com.example.data.model.*
import com.example.export.*
import com.example.recorder.*
import com.example.security.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONArray
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TwelveWiringDeviceTest {
    @get:org.junit.Rule val compose=androidx.compose.ui.test.junit4.createEmptyComposeRule()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private val app get()=context.applicationContext as EviddexApplication
    @Before fun dedicated() { Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("productionVerification")=="true");prepareTestVault(context) }

    /** Can run against the pre-repair APK: writes only disposable, fully verified upgrade fixtures. */
    @Test fun seedUpgradeBaseline() = runBlocking {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("seedUpgrade")=="true")
        val dao=app.database.evidenceDao()
        val ids=mutableListOf<String>()
        for(version in listOf(1,2,0)) {
            val id="upgrade-fixture-${UUID.randomUUID()}";ids.add(id)
            val dir=File(context.filesDir,"vault/$id").apply { mkdirs() }
            val original=ByteArray(44)+ByteArray(8820){(it%99).toByte()}
            val file=File(dir,"audio_chunk_0.wav").apply { val wav=original.copyOf();val h=java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN);h.put("RIFF".toByteArray());h.putInt(wav.size-8);h.put("WAVEfmt ".toByteArray());h.putInt(16);h.putShort(1);h.putShort(1);h.putInt(44100);h.putInt(88200);h.putShort(2);h.putShort(16);h.put("data".toByteArray());h.putInt(wav.size-44);writeBytes(wav) }
            val content=Sha256Util.hashFile(file);val chain=Sha256Util.computeChainedHash(Sha256Util.GENESIS_HASH,0,file.length(),content)
            val chunk=EvidenceChunk("chunk-$id",id,0,file.path,file.length(),100,1,content,Sha256Util.GENESIS_HASH,chain,0.0,0.0,0f,0f)
            val root=MerkleTreeUtil.calculateMerkleRoot(listOf(content))
            val incident=Incident(id,"UPGRADE-$version","Traffic Stop original $version",1,"AUDIO",100,1,file.length(),Sha256Util.GENESIS_HASH,chain,if(version>0)root else "",version>0,transcript="Original English y español script $version")
            EvidenceFiles.protect(file)
            app.database.withTransaction {
                dao.insertIncident(incident);dao.insertChunk(chunk)
                if(version>0) { val latest=dao.getLatestBlock();var block=LedgerBlock(incidentId=id,caseNumber=incident.caseNumber,timestamp=1,prevBlockHash=latest?.blockHash ?: Sha256Util.GENESIS_HASH,blockHash="",merkleRoot=root,chunkCount=1,byteSize=chunk.byteLength,sealVersion=version,metadataHash=if(version==2)EvidenceSeal.metadataHash(incident,listOf(chunk),emptyList()) else "")
                    block=block.copy(blockHash=EvidenceSeal.blockHash(block));dao.insertBlock(block)
                }
            }
        }
        val baseline=JSONObject().put("records",JSONArray()).put("files",JSONArray())
        ids.forEach { id -> val i=dao.getIncidentById(id)!!;val chunks=dao.getChunksForIncident(id);val block=dao.getBlockForIncident(id)
            baseline.getJSONArray("records").put(JSONObject().put("id",id).put("sealed",if(i.isSealed)1 else 0).put("transcriptSha256",Sha256Util.hashString(i.transcript)).put("metadataHash",EvidenceSeal.metadataHash(i,chunks,emptyList())).put("blockHash",block?.blockHash ?: "").put("blockNumber",block?.blockNumber ?: 0))
            chunks.forEach { baseline.getJSONArray("files").put(JSONObject().put("path",it.filePath).put("size",it.byteLength).put("sha256",it.chunkContentHash)) }
        }
        File(context.filesDir,"preservation-baseline.json").writeText(baseline.toString())
        assertTrue(LedgerVerifier(dao).verifyAllLedgers(dao.getLedgerBlocksSnapshot()) is IntegrityResult.Valid)
    }
    @Test fun interruptedPcmRecoveryIsEncryptedReachableSealedAndExportsOriginalBytes(): Unit = runBlocking {
        val id="partial-fixture-${UUID.randomUUID()}";val dao=app.database.evidenceDao()
        val incident=Incident(id,"PARTIAL","Interrupted recording",1,"AUDIO",0,0,0,Sha256Util.GENESIS_HASH,Sha256Util.GENESIS_HASH,"",false)
        dao.insertIncident(incident)
        dao.insertTranscriptionAttempt(TranscriptionAttempt(UUID.randomUUID().toString(),id,1,incident.transcript,incident.transcript,state="PENDING"))
        val dir=File(context.filesDir,"vault/$id").apply { mkdirs() };val file=File(dir,"audio_chunk_0.wav").apply { writeBytes(ByteArray(44)+ByteArray(8820){(it%111).toByte()}) }
        val before=Sha256Util.hashFile(file);val scope=CoroutineScope(Dispatchers.IO+SupervisorJob())
        val engine=ForensicRecorderEngine(context,com.example.telemetry.TelemetryManager(context),app.database,scope,Dispatchers.Main,voiceFactory={object: VoiceTranscriber {
            override val isTranscribing=kotlinx.coroutines.flow.MutableStateFlow(false);override val interimCaption=kotlinx.coroutines.flow.MutableStateFlow("");override val recentTranscripts=kotlinx.coroutines.flow.MutableStateFlow<List<LiveTranscriptLine>>(emptyList());override fun clearTranscripts(){};override fun startTranscribing(startTimeMs:Long){isTranscribing.value=true};override fun stopTranscribing(){isTranscribing.value=false}
        }})
        try {
            withTimeout(20000){engine.recoverAndSeal(id).join()};assertTrue(engine.status.value.errorMessage,engine.status.value.isSealed)
            val chunk=dao.getChunksForIncident(id).single();assertTrue(EvidenceFiles.encrypted(File(chunk.filePath)));assertEquals(before,Sha256Util.hashFile(file))
            val block=dao.getBlockForIncident(id)!!;assertTrue(LedgerVerifier(dao).verifyIncident(block) is IntegrityResult.Valid)
            val archive=EvidencePackageExporter(context).create(dao.getIncidentById(id)!!,listOf(chunk),emptyList(),block,true)
            java.util.zip.ZipFile(archive).use { zip->assertArrayEquals(EvidenceFiles.bytes(file),zip.getInputStream(zip.getEntry("recovery/audio_chunk_0.wav")).readBytes()) };archive.delete()
        } finally { scope.cancel() }
    }
    @Test fun protectedScriptExportSurvivesLockAndControllerRecreationThenResumesAfterUnlock(): Unit = runBlocking {
        val access=app.vaultAccess;app.transcriptExports.cancel()
        val script="English script\nEspañol: grabación preservada\nSpeaker 1 and Speaker 2 (estimated)"
        val file=File(File(context.cacheDir,"evidence_exports").apply { mkdirs() },"durable-export-probe.txt").apply { writeText("old") }
        val uri=androidx.core.content.FileProvider.getUriForFile(context,"${context.packageName}.provider",file)
        app.transcriptExports.prepare(script,"script.txt");access.lock()
        val restored=TranscriptExports(context,access);restored.destination(uri);restored.resume();assertEquals("old",file.readText())
        assertFalse(File(context.filesDir,"transcript_exports").walk().filter{it.isFile}.any { runCatching{it.readText().contains(script)}.getOrDefault(false) })
        access.unlock("654321");restored.resume();assertEquals(script,file.readText());file.delete()
        assertFalse(File(context.filesDir,"transcript_exports/operation.enc").exists())
    }
    @Test fun selectedCloudImportsCoexistWithNonemptyVaultPreserveSourceSealsAndPendingState(): Unit = runBlocking {
        val credentialsFile=File(context.filesDir,"cloud-test.json");Assume.assumeTrue(credentialsFile.exists());val credentials=JSONObject(credentialsFile.readText())
        val auth=EvidenceCloudBackup.auth(context);auth.signInWithEmailAndPassword(credentials.getString("email"),credentials.getString("password")).awaitCloud()
        val dao=app.database.evidenceDao();val original=dao.getIncidentsSnapshot();val originalBlocks=dao.getLedgerBlocksSnapshot()
        val local=original.first { it.isSealed && dao.getBlockForIncident(it.id)?.sealVersion==2 }
        val chunks=dao.getChunksForIncident(local.id);val marks=dao.getBookmarksForIncident(local.id);val block=dao.getBlockForIncident(local.id)!!
        val exporter=EvidencePackageExporter(context);val storage=com.google.firebase.storage.FirebaseStorage.getInstance(EvidenceCloudBackup.firebase(context)).reference
        val cloud=com.google.firebase.firestore.FirebaseFirestore.getInstance(EvidenceCloudBackup.firebase(context),EvidenceCloudBackup.config(context).getString("firestoreDatabaseId"))
        val importedIds=mutableListOf<String>();val manifests=mutableListOf<ByteArray>()
        for(n in 0..2) {
            val id="import-fixture-${UUID.randomUUID()}";importedIds.add(id)
            val copiedChunks=chunks.map { it.copy(chunkId="new-$n-${it.chunkId}",incidentId=id) }
            val pending=n==2;val copy=local.copy(id=id,caseNumber="CLOUD-$n",title="Independent cloud source $n",isSealed=!pending,merkleRoot=if(pending)"" else local.merkleRoot)
            var remote=block.copy(blockNumber=1,incidentId=id,caseNumber=copy.caseNumber,prevBlockHash=Sha256Util.GENESIS_HASH,blockHash="",metadataHash=EvidenceSeal.metadataHash(copy,copiedChunks,emptyList()))
            remote=remote.copy(blockHash=EvidenceSeal.blockHash(remote))
            val manifest=exporter.manifest(copy,copiedChunks,emptyList(),if(pending)null else remote,!pending).toString().toByteArray();manifests.add(manifest)
            val hash=Sha256Util.hashBytes(manifest);val prefix="users/${auth.currentUser!!.uid}/evidence/$id/"
            copiedChunks.forEach { c-> val bytes=EvidenceFiles.bytes(File(c.filePath));storage.child(prefix+"chunk_${c.chunkIndex}_${c.chunkContentHash}.wav").putBytes(bytes,com.google.firebase.storage.StorageMetadata.Builder().setContentType("audio/wav").setCustomMetadata("sha256",c.chunkContentHash).build()).awaitCloud() }
            storage.child(prefix+"manifest_$hash.json").putBytes(manifest,com.google.firebase.storage.StorageMetadata.Builder().setContentType("application/json").setCustomMetadata("sha256",hash).build()).awaitCloud()
            cloud.collection("users").document(auth.currentUser!!.uid).collection("evidence").document(id).set(mapOf("schema" to "eviddex-native-v2","id" to id,"userId" to auth.currentUser!!.uid,"title" to copy.title,"captureState" to if(pending)"needs_recovery" else "sealed","chunksCount" to copiedChunks.size,"totalBytes" to copy.totalSizeBytes,"transcriptPreview" to copy.transcript.take(16000),"timestamp" to copy.timestamp,"mediaType" to copy.mediaType.lowercase(),"manifestStorageKey" to prefix+"manifest_$hash.json","manifestSha256" to hash,"blockHash" to if(pending)"" else remote.blockHash)).awaitCloud()
        }
        assertEquals(3,CloudVaultRestore.restore(context,importedIds.toSet()));assertEquals(0,CloudVaultRestore.restore(context,importedIds.toSet()))
        assertEquals(original,dao.getIncidentsSnapshot());assertEquals(originalBlocks,dao.getLedgerBlocksSnapshot())
        ImportedEvidence.records.value.filter { it.snapshot.incident.id in importedIds }.forEach { r->ImportedEvidence.verify(r.snapshot);val index=importedIds.indexOf(r.snapshot.incident.id);assertArrayEquals(manifests[index],EvidenceFiles.bytes(File(r.directory,"manifest.json")));assertEquals(index!=2,r.snapshot.incident.isSealed);if(index!=2)assertEquals(1L,r.snapshot.block!!.blockNumber) }
    }
    @Test fun actualDocumentPickerSurvivesActivityRecreationAndWritesOnlyAfterUnlock(): Unit = runBlocking {
        app.transcriptExports.cancel();prepareTestVault(context)
        val script="Actual picker English\nEspañol: guion completo preservado"
        val activity=instrumentation.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            instrumentation.runOnMainSync { activity.saveTranscript(script,"eviddex-picker-fixture.txt") }
            withTimeout(15000) { while(app.vaultAccess.session.value!=VaultSession.LOCKED)delay(50) }
            instrumentation.runOnMainSync { activity.recreate() }
            fun button(node: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
                if(node==null)return null
                if(node.isClickable && (node.text?.toString()?.equals("Save",true)==true || node.viewIdResourceName?.endsWith(":id/button1")==true))return node
                for(n in 0 until node.childCount)button(node.getChild(n))?.let { return it }
                return null
            }
            withTimeout(20000) { while(true) { val save=button(instrumentation.uiAutomation.rootInActiveWindow);if(save!=null && save.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))break;delay(100) } }
            val journal=File(context.filesDir,"transcript_exports/operation.enc")
            var destination: android.net.Uri?=null
            withTimeout(15000) { while(destination==null) { if(journal.exists()) { val row=JSONObject(String(DeviceCipher.decrypt(journal.readBytes(),"transcript-export-v1".toByteArray()),Charsets.UTF_8));destination=row.optString("uri").takeIf { it.isNotBlank() }?.let(android.net.Uri::parse) };delay(100) } }
            assertEquals(VaultSession.LOCKED,app.vaultAccess.session.value)
            assertTrue(journal.exists());assertFalse(String(journal.readBytes()).contains(script))
            app.vaultAccess.unlock("654321")
            withTimeout(15000) { while(journal.exists())delay(50) }
            assertEquals(script,context.contentResolver.openInputStream(destination!!)!!.bufferedReader().use { it.readText() })
            android.provider.DocumentsContract.deleteDocument(context.contentResolver,destination!!)
        } finally {
            app.transcriptExports.cancel()
            instrumentation.runOnMainSync { androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<MainActivity>().forEach { it.finish() } }
        }
    }

    @Test fun failedIntegrityReceiptAppearsInNeedsReviewAndClearsOnlyAfterARecheck(): Unit = runBlocking {
        val dao=app.database.evidenceDao();val incident=dao.getIncidentsSnapshot().first { it.isSealed && dao.getBlockForIncident(it.id)?.sealVersion==2 }
        val block=dao.getBlockForIncident(incident.id)!!;val media=File(dao.getChunksForIncident(incident.id).first().filePath);val original=media.readBytes()
        val activity=instrumentation.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            val changed=original.copyOf();changed[changed.lastIndex]=(changed.last().toInt() xor 1).toByte();media.writeBytes(changed)
            val failed=LedgerVerifier(dao).verifyIncident(block);assertTrue(failed is IntegrityResult.Tampered);app.verificationReceipts.record(block,failed)
            media.writeBytes(original)
            instrumentation.runOnMainSync { activity.setContent { com.example.ui.theme.EviddexTheme { com.example.ui.vault.VaultScreen(onSelectIncident={}) } } }
            compose.waitForIdle();compose.onNodeWithTag("vault_filter_needs review").performScrollTo().performClick();compose.onNodeWithTag("vault_filter_needs review").assertIsSelected()
            // Lazy rows below the viewport do not exist until searched or scrolled into view.
            compose.onNodeWithTag("vault_search_field").performTextReplacement(incident.caseNumber)
            compose.waitUntil(10000) { compose.onAllNodesWithTag("vault_record_${incident.id}").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("vault_record_${incident.id}").assertExists()
            val valid=LedgerVerifier(dao).verifyIncident(block);assertTrue(valid.toString(),valid is IntegrityResult.Valid);app.verificationReceipts.record(block,valid)
            compose.waitUntil(10000) { compose.onAllNodesWithTag("vault_record_${incident.id}").fetchSemanticsNodes().isEmpty() }
            assertEquals(block,dao.getBlockForIncident(incident.id));assertFalse(dao.getIncidentById(incident.id)!!.isTampered)
        } finally { media.writeBytes(original);instrumentation.runOnMainSync { activity.finish() } }
    }

    @Test fun openAssistantRefreshesItsRecordAndSelectionNeverMixesOtherRelations(): Unit = runBlocking {
        val dao=app.database.evidenceDao();val a="assistant-a-${UUID.randomUUID()}";val b="assistant-b-${UUID.randomUUID()}"
        val first=Incident(a,"ASSISTANT-A","Assistant initial A",1,"AUDIO",0,0,0,Sha256Util.GENESIS_HASH,Sha256Util.GENESIS_HASH,"",false,transcript="A ORIGINAL SCRIPT")
        val second=first.copy(id=b,caseNumber="ASSISTANT-B",title="Assistant record B",transcript="B ONLY SCRIPT")
        dao.insertIncident(first);dao.insertIncident(second)
        val activity=instrumentation.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            instrumentation.runOnMainSync { activity.setContent { com.example.ui.theme.EviddexTheme { com.example.ui.analyst.AiAnalystScreen(initialIncidentId=a) } } }
            compose.waitUntil(10000) { compose.onAllNodesWithText(first.title).fetchSemanticsNodes().isNotEmpty() }
            dao.updateIncident(first.copy(title="Assistant fresh A",transcript="A UPDATED SCRIPT"))
            compose.waitUntil(10000) { compose.onAllNodesWithText("Assistant fresh A").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("EXECUTIVE SUMMARY").performScrollTo().performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithText("A UPDATED SCRIPT",substring=true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("CHANGE ▾").performScrollTo().performClick();compose.onNodeWithText(second.title).performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithText("A UPDATED SCRIPT",substring=true).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("EXECUTIVE SUMMARY").performScrollTo().performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithText("B ONLY SCRIPT",substring=true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("A UPDATED SCRIPT",substring=true).assertDoesNotExist()
        } finally { instrumentation.runOnMainSync { activity.finish() };dao.deleteIncident(a);dao.deleteIncident(b) }
    }

}
