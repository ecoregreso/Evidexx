package com.example.ui.vault

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.EviddexApplication
import com.example.cloud.ImportedEvidence
import com.example.ui.components.TranscriptScriptCard
import kotlinx.coroutines.*

@Composable
fun ImportedEvidenceDetail(id: String,onBack: ()->Unit) {
    val context=LocalContext.current;val app=context.applicationContext as EviddexApplication
    val checks by app.verificationReceipts.receipts.collectAsState()
    val records by ImportedEvidence.records.collectAsState()
    val record=records.firstOrNull { it.key==id }
    if(record==null) { Column { Text("Imported snapshot is unavailable. Original local recordings and seals remain untouched.");TextButton(onBack) { Text("Back") } };return }
    if(record.failure!=null) {
        Column(Modifier.padding(16.dp).testTag("damaged_import_detail")) {
            TextButton(onBack) { Text("Back") }
            Text("INTEGRITY ALERT: ${record.failure}")
            Text("All original files are retained in ${record.directory.name}. Import the same cloud snapshot again to download a verified replacement; the damaged copy will be retained separately.")
        };return
    }
    val snapshot=record.snapshot;val incident=snapshot.incident
    val player=remember(record.key) { AudioTimelinePlayer(snapshot.chunks) }
    val playback by player.state.collectAsState();DisposableEffect(player) { onDispose { player.close() } }
    LaunchedEffect(playback.playing) { while(playback.playing) { player.updatePosition();delay(200) } }
    var feedback by remember(id) { mutableStateOf("") };val scope=rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()).testTag("imported_evidence_detail"),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        TextButton(onBack) { Text("Back") };Text(incident.title,style=MaterialTheme.typography.headlineSmall)
        Text("Imported cloud snapshot · ${record.owner}\nOriginal incident ${incident.id}\nManifest SHA-256 ${record.manifestHash}")
        if(snapshot.block?.sealVersion==1)Text("Legacy seal: media is protected; transcript and captured metadata are not authenticated by this original seal.")
        Text(if(incident.isSealed) "Original seal ${snapshot.block!!.blockNumber}: ${snapshot.block.blockHash}. Checks cover this recording; completeness of its source-device ledger is not asserted." else "Unfinished recording: available media segments are checked. Transcript/context has no final seal; this imported copy is read-only.")
        if(incident.mediaType=="VIDEO")VideoPlaybackSurface(player)
        Button(onClick={player.toggle()},enabled=snapshot.chunks.isNotEmpty(),modifier=Modifier.testTag("imported_play_pause")) { Text(if(playback.playing)"Pause" else "Play saved media") }
        Slider(value=if(player.durationMs>0)playback.positionMs.toFloat()/player.durationMs else 0f,onValueChange={player.seek((it*player.durationMs).toLong())},enabled=snapshot.chunks.isNotEmpty())
        playback.error?.let { Text(it) }
        com.example.data.model.CallCaptureMetadata.decode(incident.officerOrSubjectInfo)?.let { com.example.ui.call.CallCaptureDetails(it) }
        snapshot.bookmarks.forEach { Text("+${it.elapsedDurationMs/1000}s ${it.tag}: ${it.notes}") }
        TranscriptScriptCard(incident.transcript,"${incident.caseNumber}-transcript.txt",if(incident.isSealed)"Original sealed script" else "Unsealed snapshot; no final transcript authentication")
        Button(onClick={ scope.launch { feedback=try { withContext(Dispatchers.IO) { app.vaultAccess.requireReal();ImportedEvidence.verify(record).also { app.verificationReceipts.recordArtifact(record.key,record.manifestHash,it) } };if(incident.isSealed)"Original recording seal and recovery provenance verified." else "Available media verified; no final seal exists." } catch(e:Exception) { app.verificationReceipts.recordArtifact(record.key,record.manifestHash,com.example.crypto.IntegrityResult.Tampered(snapshot.block?.blockNumber ?: 0,record.key,e.message.orEmpty())); "Integrity check failed: ${e.message}" } } },modifier=Modifier.testTag("verify_imported_integrity")) { Text("Verify original snapshot") }
        OutlinedButton(onClick={ scope.launch { try { val epoch=app.vaultAccess.attemptEpoch();val file=withContext(Dispatchers.IO) { ImportedEvidence.export(context,record) };app.vaultAccess.requireReal();check(epoch==app.vaultAccess.attemptEpoch());com.example.export.EvidencePackageExporter(context).share(file) } catch(e:Exception) { feedback="Export failed: ${e.message}" } } },modifier=Modifier.testTag("export_imported_evidence")) { Text("Export original manifest, media and seal") }
        checks[record.key]?.takeIf { it.blockHash==record.manifestHash }?.let { Text("${if(it.valid)"Last imported snapshot check passed" else "INTEGRITY ALERT"} · ${java.util.Date(it.checkedAt)}\n${it.reason}",modifier=Modifier.testTag("imported_verification_receipt")) }
        Text(feedback,modifier=Modifier.testTag("imported_integrity_feedback"))
    }
}
