package com.example.ui.vault

import android.media.MediaPlayer
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.example.ui.theme.EviddexSans
import com.example.ui.theme.EviddexMono
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.EviddexApplication
import com.example.data.model.EvidenceChunk
import com.example.data.model.Incident
import com.example.data.model.IncidentBookmark
import com.example.data.model.CallCaptureMetadata
import com.example.ui.call.CallCaptureDetails
import com.example.pdf.LegalPdfGenerator
import com.example.ui.components.BadgeType
import com.example.ui.components.MonospaceHashText
import com.example.ui.components.StatusBadge
import com.example.ui.components.TacticalCard
import com.example.ui.theme.AmberAlert
import com.example.ui.theme.CrimsonTamper
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.EmeraldGlow
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate850
import com.example.ui.theme.Slate900
import com.example.ui.theme.Slate950
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.room.withTransaction
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EvidenceDetailScreen(
    incidentId: String,
    onBack: () -> Unit,
    onAnalyzeIncident: (incidentId: String) -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as EviddexApplication
    val dao = app.database.evidenceDao()

    val incident by remember(incidentId) { dao.getIncidentFlowById(incidentId) }.collectAsState(initial = null)
    val chunks by remember(incidentId) { dao.getChunksFlowForIncident(incidentId) }.collectAsState(initial = emptyList())
    val bookmarks by remember(incidentId) { dao.getBookmarksFlowForIncident(incidentId) }.collectAsState(initial = emptyList())
    val recording by app.recorderEngine.status.collectAsState()
    val capturing = recording.isRecording && recording.incidentId == incidentId
    val recoveryRequests = remember { com.example.service.RecoveryRequests.get(context) }
    val recoveryReceipts by recoveryRequests.statuses.collectAsState()
    val recoveryReceipt = recoveryReceipts[incidentId]
    val recorderBusy = recording.isRecording || recording.isFinalizing || recording.shutdownUnresolved
    var readableFiles by remember(incidentId) { mutableIntStateOf(-1) }
    LaunchedEffect(chunks) { readableFiles = withContext(Dispatchers.IO) { chunks.count { c -> File(c.filePath).let { it.isFile && it.canRead() && com.example.security.EvidenceFiles.length(it) == c.byteLength } } } }
    var selectedTab by remember { mutableIntStateOf(0) } // 0: Overview & Playback, 1: Sensor Graph, 2: Cryptographic Audit

    val checks by app.verificationReceipts.receipts.collectAsState()
    val blocks by dao.getAllLedgerBlocks().collectAsState(initial = emptyList())
    val receipt = checks[incidentId]?.takeIf { it.applies(incident, blocks.firstOrNull { b -> b.incidentId == incidentId }) }
    val scope = rememberCoroutineScope()
    var verification by remember(incidentId) { mutableStateOf<IntegrityResult?>(null) }
    var verifying by remember(incidentId) { mutableStateOf(false) }
    val player = remember(chunks) { AudioTimelinePlayer(chunks) }
    val playback by player.state.collectAsState()
    LaunchedEffect(player, playback.playing) {
        while (playback.playing) { player.updatePosition(); delay(200) }
    }
    LaunchedEffect(incident, chunks, bookmarks) { verification = null }

    DisposableEffect(player) { onDispose { player.close() } }

    val currentIncident = incident
    if (currentIncident == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Slate950),
            contentAlignment = Alignment.Center
        ) {
            Text("Loading evidence…", color = CyberCyan, fontFamily = EviddexMono)
        }
        return
    }

    val callCapture = remember(currentIncident.officerOrSubjectInfo) {
        CallCaptureMetadata.decode(currentIncident.officerOrSubjectInfo)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Slate950)
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(modifier = Modifier.height(6.dp))

        // Top Navigation Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }
                Column {
                    Text(
                        text = currentIncident.caseNumber,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontFamily = EviddexMono
                    )
                    Text(
                        text = "EVIDENCE VAULT",
                        fontSize = 10.sp,
                        color = CyberCyan,
                        fontFamily = EviddexMono
                    )
                }
            }

            StatusBadge(
                text = if (currentIncident.isSealed) "SEALED" else "UNSEALED",
                type = if (currentIncident.isSealed) BadgeType.CYAN else BadgeType.WARNING
            )
        }

        // Title & Metadata Header Card
        TacticalCard {
            Text(
                text = currentIncident.title,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Recorded: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date(currentIncident.timestamp))}",
                fontSize = 11.sp,
                color = Color.Gray,
                fontFamily = EviddexMono
            )
            Text(
                text = "Geographic Anchor: %.5f, %.5f (Alt: %.1fm)".format(
                    currentIncident.latitude,
                    currentIncident.longitude,
                    currentIncident.altitude
                ),
                fontSize = 11.sp,
                color = CyberCyan,
                fontFamily = EviddexMono
            )
            if (callCapture == null && currentIncident.officerOrSubjectInfo.isNotBlank()) {
                Text(
                    text = if (currentIncident.officerOrSubjectInfo.startsWith(CallCaptureMetadata.PREFIX))
                        "Stored call context is unreadable or unsupported. Original metadata is retained in the evidence package."
                    else "Subject/Officer: ${currentIncident.officerOrSubjectInfo}",
                    fontSize = 11.sp,
                    color = Color.LightGray
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Action Buttons: AI Analyst & Legal PDF Export
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onAnalyzeIncident(currentIncident.id) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldVerified),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "AI ANALYST",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = EviddexMono
                    )
                }

                Button(
                    onClick = {
                        scope.launch {
                            try {
                                val epoch=app.vaultAccess.attemptEpoch();app.vaultAccess.requireReal()
                                val pdfFile = withContext(Dispatchers.IO) {
                                    val saved=com.example.export.EvidenceReads.snapshot(app.database,incidentId)
                                    val passed=com.example.export.EvidenceReads.verify(saved)
                                    LegalPdfGenerator(context).generateLegalDossier(saved.incident,saved.bookmarks,saved.chunks,passed && saved.block?.sealVersion==2)
                                }
                                app.vaultAccess.requireReal();check(epoch==app.vaultAccess.attemptEpoch())
                                LegalPdfGenerator(context).sharePdf(pdfFile)
                            } catch(e: Exception) { Toast.makeText(context,"Dossier failed: ${e.message}",Toast.LENGTH_LONG).show() }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Slate800),
                    border = androidx.compose.foundation.BorderStroke(1.dp, EmeraldVerified),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Print,
                        contentDescription = null,
                        tint = EmeraldGlow,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "LEGAL PDF",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = EviddexMono
                    )
                }
            }
        }

        callCapture?.let { CallCaptureDetails(it) }

        TacticalCard {
            Text("SAVED EVIDENCE", color = CyberCyan, fontFamily = EviddexMono, fontSize = 12.sp)
            Text(when {
                readableFiles < 0 -> "Checking saved files…"
                chunks.isEmpty() -> "No completed media segments saved yet."
                readableFiles != chunks.size -> "$readableFiles / ${chunks.size} media files are readable. Some local media is missing or changed."
                else -> "${chunks.size} media segments saved on this device · ${com.example.data.model.evidenceSize(currentIncident.totalSizeBytes)}"
            }, color = if (readableFiles >= 0 && readableFiles < chunks.size) CrimsonTamper else EmeraldGlow,
                fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp).testTag("local_media_status"))
            Text("${com.example.data.model.evidenceDuration(currentIncident.durationMs)} · ${if (currentIncident.mediaType == "VIDEO") "Video with audio" else "Audio"} · ${when { capturing && recording.isRecovering -> "Reprocessing saved speech"; capturing -> "Recording now"; currentIncident.isSealed -> "Sealed"; else -> "Unsealed — review or resume finalization" }}",
                color = com.example.ui.theme.Slate400, fontSize = 12.sp)
            val savedSpeech = remember(currentIncident.transcript) { com.example.data.model.parseTranscript(currentIncident.transcript) }
            Text(if (savedSpeech.isEmpty()) "No recognized speech entries. See the script and check microphone input if speech was expected." else "${savedSpeech.size} speech entries · ${savedSpeech.map { com.example.data.model.speechLanguageName(it.language) }.distinct().joinToString(" / ")}",
                color = if (savedSpeech.isEmpty()) AmberAlert else com.example.ui.theme.Slate400, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            val speechAttempt by remember(incidentId) { dao.observeTranscriptionAttempt(incidentId) }.collectAsState(initial = null)
            if (!currentIncident.isSealed && speechAttempt != null) Text(
                if (capturing) "Transcription: ${speechAttempt!!.state.lowercase()} · ${speechAttempt!!.processedChunks}/${chunks.size} segments processed"
                else if (speechAttempt!!.state == "COMPLETE") "Transcript complete; sealing is unfinished. Retry saved evidence below."
                else "Transcript pending recovery. Saved media and previous transcript are retained. ${speechAttempt!!.error}",
                color = AmberAlert, fontSize = 12.sp, modifier = Modifier.testTag("transcript_recovery_status"))
            com.example.cloud.CloudEvidenceStatus(incidentId)
        }

        TacticalCard {
            Text("Cryptographic Integrity", style = MaterialTheme.typography.titleMedium, color = Color.White)
            Text("Recheck this recording, its transcript, and its metadata against the stored seal.", color = com.example.ui.theme.Slate400, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
            Button(onClick = {
                verifying = true
                scope.launch {
                    try {
                        verification = withContext(Dispatchers.IO) {
                            app.database.withTransaction {
                                dao.getBlockForIncident(incidentId)?.let { block -> LedgerVerifier(dao).verifyIncident(block).also { app.verificationReceipts.record(block, it) } }
                                    ?: IntegrityResult.Tampered(0, incidentId, "Sealed incident has no local ledger block.").also { result ->
                                        dao.getIncidentById(incidentId)?.takeIf { it.isSealed }?.let { app.verificationReceipts.recordMissingSeal(it,result) }
                                    }
                            }
                        }
                    } finally { verifying = false }
                }
            }, enabled = !verifying && currentIncident.isSealed, modifier = Modifier.testTag("verify_record_integrity"), shape = RoundedCornerShape(12.dp)) {
                Text(if (verifying) "Verifying…" else "Verify Integrity")
            }
            if (!currentIncident.isSealed) Text("Unsealed capture: final integrity verification is not available yet. This is not a tamper finding.", color = AmberAlert)
            receipt?.let { Text("${if (it.valid) "Last check passed" else "INTEGRITY ALERT"} · ${java.util.Date(it.checkedAt)}\n${it.reason}", color = if (it.valid) EmeraldGlow else CrimsonTamper, modifier = Modifier.testTag("persistent_integrity_receipt")) }
            if (!currentIncident.isSealed && !capturing) {
                Button(onClick = {
                    scope.launch {
                        var submittedRequestId: String? = null
                        try {
                            val requestId = recoveryRequests.request(incidentId)
                            submittedRequestId = requestId
                            androidx.core.content.ContextCompat.startForegroundService(context,
                                android.content.Intent(context, com.example.service.ForensicRecorderService::class.java).apply {
                                    action = com.example.service.ForensicRecorderService.ACTION_RECOVER
                                    putExtra("incidentId", incidentId)
                                    putExtra(com.example.service.ForensicRecorderService.EXTRA_RECOVERY_REQUEST_ID, requestId)
                                })
                        } catch (e: Exception) {
                            val message = "Transcription retry could not start: ${e.message ?: "Android refused background execution"}. Saved evidence is retained."
                            submittedRequestId?.let { requestId ->
                                recoveryRequests.update(incidentId, requestId, com.example.service.RecoveryRequestState.FAILED, message)
                            }
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }, enabled = !recorderBusy && recoveryReceipt?.isActive != true,
                    modifier = Modifier.testTag("recover_evidence")) {
                    Text(if (recoveryReceipt?.state == com.example.service.RecoveryRequestState.REQUESTED) "Starting retry…" else "Retry transcription & seal")
                }
                if (recorderBusy) Text(
                    "Finish the current recording or transcription retry first. Saved evidence is retained.",
                    color = AmberAlert, fontSize = 12.sp, modifier = Modifier.testTag("recovery_busy_status"))
            }
            recoveryReceipt?.let { receipt ->
                Text(receipt.message, color = if (receipt.state == com.example.service.RecoveryRequestState.SEALED) EmeraldGlow else AmberAlert,
                    fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp).testTag("recovery_request_status"))
            }
            if (capturing && recording.isRecovering) {
                androidx.compose.material3.OutlinedButton(onClick = {
                    if (!app.recorderEngine.pauseRecovery()) Toast.makeText(context,
                        "Final sealing has already started. Wait for its result.", Toast.LENGTH_LONG).show()
                },
                    modifier = Modifier.testTag("pause_transcript_recovery")) { Text("Pause transcription") }
            }
            verification?.let { result ->
                val passed = result is IntegrityResult.Valid
                Text(if (passed) { if ((result as IntegrityResult.Valid).legacyBlocks > 0) "Local media check passed · Legacy metadata is not protected" else "Local integrity check passed" } else "Integrity check failed: ${(result as IntegrityResult.Tampered).reason}",
                    color = if (passed) EmeraldGlow else CrimsonTamper, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp).testTag("record_integrity_result"))
            }
        }

        androidx.compose.material3.OutlinedButton(onClick = {
            scope.launch {
                try {
                    val epoch=app.vaultAccess.attemptEpoch();app.vaultAccess.requireReal()
                    val archive = withContext(Dispatchers.IO) {
                        val saved=com.example.export.EvidenceReads.snapshot(app.database,incidentId)
                        val checked=com.example.export.EvidenceReads.verify(saved)
                        com.example.export.EvidencePackageExporter(context).create(saved.incident,saved.chunks,saved.bookmarks,saved.block,checked)
                    }
                    app.vaultAccess.requireReal();check(epoch==app.vaultAccess.attemptEpoch())
                    com.example.export.EvidencePackageExporter(context).share(archive)
                } catch (error: Exception) {
                    Toast.makeText(context, "Export failed: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }, modifier = Modifier.fillMaxWidth().testTag("export_evidence_package"), shape = RoundedCornerShape(12.dp)) {
            Icon(Icons.Default.Share, null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text("Export Media & Seal", fontSize = 12.sp)
        }

        // Tabs
        val tabs = listOf("Timeline", "Sensors", "Proof")
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = Slate900,
            contentColor = CyberCyan,
            indicator = { tabPositions ->
                TabRowDefaults.SecondaryIndicator(
                    modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                    color = CyberCyan
                )
            }
        ) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    text = {
                        Text(
                            text = title,
                            fontSize = 10.sp,
                            fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal,
                            fontFamily = EviddexMono,
                            maxLines = 1
                        )
                    }
                )
            }
        }

        // Tab Content
        when (selectedTab) {
            0 -> {
                // Tab 0: Playback & Bookmarks & Transcript
                TacticalCard {
                    Text(
                        text = "FORENSIC MEDIA TIMELINE",
                        fontSize = 12.sp,
                        color = CyberCyan,
                        fontWeight = FontWeight.Bold,
                        fontFamily = EviddexMono
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconButton(onClick = { player.toggle() }, modifier = Modifier.size(48.dp).background(EmeraldVerified, RoundedCornerShape(12.dp)).testTag("evidence_play_pause")) {
                            Icon(if (playback.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playback.playing) "Pause recording" else "Play recording", tint = Color.White)
                        }
                        Column(Modifier.weight(1f)) {
                            Slider(value = if (player.durationMs > 0) playback.positionMs.toFloat() / player.durationMs else 0f,
                                onValueChange = { player.seek((it * player.durationMs).toLong()) },
                                enabled = chunks.isNotEmpty(), modifier = Modifier.testTag("evidence_timeline_seek"))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("%02d:%02d".format(playback.positionMs / 60000, playback.positionMs / 1000 % 60), color = com.example.ui.theme.Slate400, fontSize = 10.sp, fontFamily = EviddexMono)
                                Text("%02d:%02d".format(player.durationMs / 60000, player.durationMs / 1000 % 60), color = Color.White, fontSize = 10.sp, fontFamily = EviddexMono)
                            }
                        }
                    }
                    if (incident?.mediaType == "VIDEO") VideoPlaybackSurface(player)
                    playback.error?.let { Text(it, color = CrimsonTamper, fontSize = 12.sp, modifier = Modifier.testTag("playback_error")) }
                }

                // Bookmarks List
                TacticalCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "BOOKMARKED MOMENTS (${bookmarks.size})",
                            fontSize = 12.sp,
                            color = AmberAlert,
                            fontWeight = FontWeight.Bold,
                            fontFamily = EviddexMono
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    if (bookmarks.isEmpty()) {
                        Text("No critical moments flagged during this session.", fontSize = 11.sp, color = Color.Gray)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            bookmarks.forEach { b ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Slate850)
                                        .clickable { player.seek(b.elapsedDurationMs, true) }
                                        .testTag("bookmark_seek_${b.bookmarkId}")
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Bookmark,
                                            contentDescription = null,
                                            tint = AmberAlert,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Column {
                                            Text(
                                                text = b.tag,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                            if (b.notes.isNotBlank()) {
                                                Text(text = b.notes, fontSize = 10.sp, color = Color.LightGray)
                                            }
                                        }
                                    }
                                    Text(
                                        text = "+%02ds".format(b.elapsedDurationMs / 1000),
                                        fontSize = 11.sp,
                                        fontFamily = EviddexMono,
                                        color = CyberCyan,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                EvidenceActivityLog(currentIncident, chunks, bookmarks) { player.seek(it, true) }

                com.example.ui.components.TranscriptScriptCard(
                    script = currentIncident.transcript,
                    fileName = "${currentIncident.caseNumber}-transcript.txt",
                    status = "Saved evidence transcript",
                )

            }

            1 -> {
                // Tab 1: Sensor Telemetry Graph (Motion G-force / Heading over chunks)
                TacticalCard {
                    Text(
                        text = "PHYSICAL SENSOR TELEMETRY GRAPH",
                        fontSize = 12.sp,
                        color = CyberCyan,
                        fontWeight = FontWeight.Bold,
                        fontFamily = EviddexMono
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Continuous 3-axis accelerometer deflection (G-force vector) across all progressive chunks:",
                        fontSize = 10.sp,
                        color = Color.Gray
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // Custom Canvas Waveform / Accelerometer Graph
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Slate850)
                            .border(1.dp, Slate700, RoundedCornerShape(8.dp))
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                            val w = size.width
                            val h = size.height

                            // Draw baseline grid lines
                            drawLine(
                                color = Color.DarkGray,
                                start = Offset(0f, h * 0.5f),
                                end = Offset(w, h * 0.5f),
                                strokeWidth = 1f
                            )

                            if (chunks.isNotEmpty()) {
                                val stepX = w / (chunks.size.coerceAtLeast(2) - 1)
                                val path = Path()

                                chunks.forEachIndexed { i, c ->
                                    val x = i * stepX
                                    val normalizedG = (c.motionIntensity - 0.8f) / 1.5f
                                    val y = (h - (normalizedG.coerceIn(0f, 1f) * h)).coerceIn(10f, h - 10f)

                                    if (i == 0) {
                                        path.moveTo(x, y)
                                    } else {
                                        path.lineTo(x, y)
                                    }

                                    // Point dots
                                    drawCircle(
                                        color = if (c.motionIntensity > 1.3f) AmberAlert else CyberCyan,
                                        radius = 3.dp.toPx(),
                                        center = Offset(x, y)
                                    )
                                }

                                drawPath(
                                    path = path,
                                    color = CyberCyan,
                                    style = Stroke(width = 2.dp.toPx())
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Telemetry Data Table
                    Text(
                        text = "CHUNK TELEMETRY PROFILE",
                        fontSize = 11.sp,
                        color = EmeraldGlow,
                        fontFamily = EviddexMono,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    chunks.forEach { c ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Chunk #${c.chunkIndex}",
                                fontSize = 10.sp,
                                fontFamily = EviddexMono,
                                color = Color.White
                            )
                            Text(
                                text = "%.2f g".format(c.motionIntensity),
                                fontSize = 10.sp,
                                fontFamily = EviddexMono,
                                color = if (c.motionIntensity > 1.2f) AmberAlert else Color.LightGray
                            )
                            Text(
                                text = "${c.orientationDegrees.toInt()}° Heading",
                                fontSize = 10.sp,
                                fontFamily = EviddexMono,
                                color = Color.LightGray
                            )
                            Text(
                                text = "GPS: %.4f, %.4f".format(c.latitude, c.longitude),
                                fontSize = 10.sp,
                                fontFamily = EviddexMono,
                                color = CyberCyan
                            )
                        }
                    }
                }
            }

            2 -> {
                // Tab 2: Cryptographic Audit Certificate & Rolling Hashes
                TacticalCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "CRYPTOGRAPHIC PROOF CERTIFICATE",
                            fontSize = 12.sp,
                            color = EmeraldGlow,
                            fontWeight = FontWeight.Bold,
                            fontFamily = EviddexMono
                        )
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = EmeraldVerified,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    MonospaceHashText(
                        hash = currentIncident.merkleRoot,
                        label = "MERKLE TREE ROOT",
                        truncate = false
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    MonospaceHashText(
                        hash = currentIncident.genesisHash,
                        label = "GENESIS HASH",
                        truncate = false
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    MonospaceHashText(
                        hash = currentIncident.finalChainHash,
                        label = "FINAL CHAIN HASH",
                        truncate = false
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "ROLLING CHUNK HASH CHAIN",
                        fontSize = 11.sp,
                        color = CyberCyan,
                        fontWeight = FontWeight.Bold,
                        fontFamily = EviddexMono
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    chunks.forEach { c ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(Slate850)
                                .padding(8.dp)
                                .padding(bottom = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "CHUNK #${c.chunkIndex} (${c.byteLength}B)",
                                    fontSize = 10.sp,
                                    fontFamily = EviddexMono,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Text(
                                    text = "SEALED",
                                    fontSize = 10.sp,
                                    fontFamily = EviddexMono,
                                    color = EmeraldVerified
                                )
                            }
                            Text(
                                text = "Content: ${c.chunkContentHash}",
                                fontSize = 9.sp,
                                fontFamily = EviddexMono,
                                color = Color.Gray
                            )
                            Text(
                                text = "Chain: ${c.chainedHash}",
                                fontSize = 9.sp,
                                fontFamily = EviddexMono,
                                color = CyberCyan
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
