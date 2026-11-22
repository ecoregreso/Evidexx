package com.example

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ai.*
import com.example.data.model.*
import com.example.crypto.*
import com.example.cloud.*
import com.example.security.EvidenceFiles
import java.io.File
import org.json.JSONObject
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class EightDefectDeviceTest {
    @get:Rule val compose=androidx.compose.ui.test.junit4.createEmptyComposeRule()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private val app get()=context.applicationContext as EviddexApplication
    @Before fun dedicated() { Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("productionVerification")=="true");prepareTestVault(context) }
    @Test fun damagedImportRecheckIsVisibleAndVerifiedCloudRepairRetainsOriginals(): Unit=runBlocking {
        val file=File(context.filesDir,"cloud-test.json");Assume.assumeTrue(file.exists())
        val credentials=JSONObject(file.readText());val auth=EvidenceCloudBackup.auth(context)
        auth.signInWithEmailAndPassword(credentials.getString("email"),credentials.getString("password")).awaitCloud()
        ImportedEvidence.refresh(context)
        val original=ImportedEvidence.records.value.first { it.failure==null && it.snapshot.incident.id.startsWith("import-fixture-") }
        val dao=app.database.evidenceDao();val before=dao.getIncidentsSnapshot();val seals=dao.getLedgerBlocksSnapshot()
        assertTrue(ImportedEvidence.verify(original) is IntegrityResult.Valid)
        val manifest=File(original.directory,"manifest.json")
        val damaged=manifest.readBytes()+byteArrayOf(1,2,3);manifest.writeBytes(damaged)
        assertTrue(runCatching {ImportedEvidence.verify(original)}.isFailure)
        ImportedEvidence.refresh(context)
        assertNotNull(ImportedEvidence.records.value.single {it.directory==original.directory}.failure)
        assertFalse(ImportedEvidence.exists(context,original.owner,original.snapshot.incident.id,original.manifestHash))
        assertEquals(1,CloudVaultRestore.restore(context,setOf(original.snapshot.incident.id)))
        val repaired=ImportedEvidence.records.value.single {it.key==original.key}
        assertNull(repaired.failure);ImportedEvidence.verify(repaired)
        val retained=original.directory.parentFile!!.listFiles()!!.single {it.name.startsWith(".damaged-${Sha256Util.hashString(original.directory.name)}-")}
        assertArrayEquals(damaged,File(retained,"manifest.json").readBytes())
        assertTrue(ImportedEvidence.records.value.any {it.directory==retained && it.failure!=null})
        assertEquals(before,dao.getIncidentsSnapshot());assertEquals(seals,dao.getLedgerBlocksSnapshot())
        assertEquals(0,CloudVaultRestore.restore(context,setOf(original.snapshot.incident.id)))
    }
    @Test fun unsupportedIncompleteOriginalGetsUnsealedCloudRetentionAndDeviceRestore(): Unit=runBlocking {
        val file=File(context.filesDir,"cloud-test.json");Assume.assumeTrue(file.exists())
        val credentials=JSONObject(file.readText());val auth=EvidenceCloudBackup.auth(context)
        auth.signInWithEmailAndPassword(credentials.getString("email"),credentials.getString("password")).awaitCloud()
        val id="raw-retention-${UUID.randomUUID()}";val dao=app.database.evidenceDao()
        dao.insertIncident(Incident(id,"RAW","Unsupported incomplete fragment",1,"AUDIO",0,0,0,Sha256Util.GENESIS_HASH,Sha256Util.GENESIS_HASH,"",false))
        val raw=File(File(context.filesDir,"vault/$id").apply {mkdirs()},"audio_chunk_0.wav").apply {writeBytes("incomplete bytes".toByteArray())}
        val before=raw.readBytes();EvidenceFiles.protect(raw)
        EvidenceCloudBackup.upload(context,id)
        assertArrayEquals(before,EvidenceFiles.bytes(raw));assertNull(dao.getBlockForIncident(id));assertFalse(dao.getIncidentById(id)!!.isSealed)
        assertEquals(1,CloudVaultRestore.restore(context,setOf(id)))
        val imported=ImportedEvidence.records.value.single {it.snapshot.incident.id==id}
        assertFalse(imported.snapshot.incident.isSealed);assertNull(imported.snapshot.block)
        ImportedEvidence.verify(imported)
        assertArrayEquals(before,EvidenceFiles.bytes(File(imported.directory,raw.name)))
        val archive=ImportedEvidence.export(context,imported)
        try {java.util.zip.ZipFile(archive).use {zip->assertArrayEquals(before,zip.getInputStream(zip.getEntry("recovery/audio_chunk_0.wav")).readBytes())}}finally {archive.delete()}
    }
    @Test fun delayedReportAndQuestionRemainUsableAcrossRapidActionsAndCancellation(): Unit=runBlocking {
        val id="assistant-delay-${UUID.randomUUID()}"
        app.database.evidenceDao().insertIncident(Incident(id,"DELAY","Delayed Assistant fixture",1,"AUDIO",0,0,0,Sha256Util.GENESIS_HASH,Sha256Util.GENESIS_HASH,"",false,transcript="STORED SCRIPT"))
        val reportGate=CompletableDeferred<Unit>();val questionGate=CompletableDeferred<Unit>()
        val questionStarted=CompletableDeferred<Unit>();val reportStarted=CompletableDeferred<Unit>()
        val analyst=object:GeminiForensicAnalyst() {
            override suspend fun analyzeIncident(incident:Incident,bookmarks:List<IncidentBookmark>,chunks:List<EvidenceChunk>,type:ForensicAnalysisType):Result<ForensicAnalysisReport> {
                reportStarted.complete(Unit);reportGate.await();return Result.success(ForensicAnalysisReport(type,"REPORT COMPLETE"))
            }
            override suspend fun askCustomQuestion(incident:Incident,bookmarks:List<IncidentBookmark>,chunks:List<EvidenceChunk>,question:String):Result<String> {
                questionStarted.complete(Unit);questionGate.await();return Result.success("QUESTION COMPLETE: $question")
            }
        }
        val activity=instrumentation.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            instrumentation.runOnMainSync {activity.setContent {com.example.ui.theme.EviddexTheme {com.example.ui.analyst.AiAnalystScreen(id,analyst)}}}
            compose.waitUntil(10000) {compose.onAllNodesWithText("Delayed Assistant fixture").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("ai_question_input").performScrollTo().performTextInput("first")
            compose.onNodeWithTag("ai_ask_button").performClick()
            withTimeout(10000){questionStarted.await()}
            compose.onNodeWithText("EXECUTIVE SUMMARY").performScrollTo().performClick()
            withTimeout(10000){reportStarted.await()}
            // A second report cancels the first report without affecting the question owner.
            compose.onNodeWithText("EVENT TIMELINE").performScrollTo().performClick()
            reportGate.complete(Unit);questionGate.complete(Unit)
            compose.waitUntil(10000){compose.onAllNodesWithText("REPORT COMPLETE",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.waitUntil(10000){compose.onAllNodesWithText("QUESTION COMPLETE: first",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("ai_question_input").performScrollTo().performTextInput("second")
            compose.onNodeWithTag("ai_ask_button").performClick()
            compose.waitUntil(10000){compose.onAllNodesWithText("QUESTION COMPLETE: second",substring=true).fetchSemanticsNodes().isNotEmpty()}
            assertEquals("STORED SCRIPT",app.database.evidenceDao().getIncidentById(id)!!.transcript)
        } finally {reportGate.complete(Unit);questionGate.complete(Unit);instrumentation.runOnMainSync {activity.finish()}}
    }
}
