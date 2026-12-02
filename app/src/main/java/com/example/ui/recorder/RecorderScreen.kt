package com.example.ui.recorder

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.example.ui.theme.EviddexSans
import com.example.ui.theme.EviddexMono
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.EviddexApplication
import com.example.recorder.RecordingStatus
import com.example.service.ForensicRecorderService
import com.example.ui.components.BadgeType
import com.example.ui.components.BlinkingDot
import com.example.ui.components.StatusBadge
import com.example.ui.components.TacticalCard
import com.example.ui.components.TelemetryHud
import com.example.ui.components.PageHeading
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecorderScreen(
    onNavigateToVault: (incidentId: String) -> Unit = {}
) {
    val context = LocalContext.current
    val app = context.applicationContext as EviddexApplication
    val recorderEngine = app.recorderEngine
    val telemetryManager = app.telemetryManager

    val status by recorderEngine.status.collectAsState()
    val telemetry by telemetryManager.telemetryState.collectAsState()
    val transcriber = recorderEngine.transcriber
    val interimCaption by transcriber.interimCaption.collectAsState()
    
    val savedIncident by remember(status.incidentId) {
        app.database.evidenceDao().getIncidentFlowById(status.incidentId)
    }.collectAsState(initial = null)

    var lowAudioInput by remember(status.incidentId) { mutableStateOf(false) }
    LaunchedEffect(status.incidentId, status.isRecording, status.isFinalizing, telemetry.audioAmplitudeDb < -65f) {
        lowAudioInput = false
        if (status.isRecording && !status.isFinalizing && telemetry.audioAmplitudeDb < -65f) {
            kotlinx.coroutines.delay(8000)
            lowAudioInput = true
        }
    }

    var selectedMediaType by remember { mutableStateOf("AUDIO") }
    LaunchedEffect(status.mediaType, status.isRecording) { if (status.isRecording) selectedMediaType = status.mediaType }
    var incidentTitleInput by remember { mutableStateOf("") }
    var showBookmarkDialog by remember { mutableStateOf(false) }
    var bookmarkTag by remember { mutableStateOf("Verbal Directive") }
    var bookmarkNotes by remember { mutableStateOf("") }
    var showSealedDialog by remember { mutableStateOf(false) }
    var sealedIncidentId by remember { mutableStateOf("") }

    val captureRequests = remember { com.example.service.CaptureRequests.get(context) }
    val captureReceipts by captureRequests.statuses.collectAsState()
    val captureReceipt = captureReceipts[captureRequests.lastRequestId]
    var pendingCapture by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    fun startRecordingService() {
        val snapshot = pendingCapture?.let { org.json.JSONObject(it) } ?: return
        val rid = snapshot.getString("requestId")
        if (captureRequests.statuses.value[rid]?.state != com.example.service.CaptureRequestState.REQUESTED) return
        val intent = Intent(context, ForensicRecorderService::class.java).apply {
            action = ForensicRecorderService.ACTION_START
            putExtra("mediaType", snapshot.getString("mediaType")); putExtra("title", snapshot.getString("title"))
            putExtra(ForensicRecorderService.EXTRA_CAPTURE_REQUEST_ID, rid)
        }
        try { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent) }
        catch(e: Exception) { captureRequests.update(rid, com.example.service.CaptureRequestState.FAILED, "Android refused capture: ${e.message}. Existing evidence retained.") }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val snapshot = pendingCapture?.let { org.json.JSONObject(it) }
        if (snapshot != null) {
            val mode = snapshot.getString("mediaType"); val rid = snapshot.getString("requestId")
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED && (mode != "VIDEO" || ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            if (granted) startRecordingService() else captureRequests.update(rid, com.example.service.CaptureRequestState.FAILED, "Recording permission declined. No recording started; existing evidence retained.")
        }
    }
    fun requestAudioCapture() {
        if (captureReceipt?.isActive == true || status.isRecording || status.isFinalizing) return
        val rid = captureRequests.request()
        pendingCapture = org.json.JSONObject().put("requestId",rid).put("mediaType",selectedMediaType).put("title",incidentTitleInput).toString()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED && (selectedMediaType != "VIDEO" || ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)) startRecordingService()
        else {
            val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (selectedMediaType == "VIDEO") permissions.add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
            permissionLauncher.launch(permissions.toTypedArray())
        }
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
        status.errorMessage?.let { message ->
            Text(text = message, color = CrimsonTamper, fontSize = 12.sp)
        }

        PageHeading("Evidence Capture Console", "Video with audio, offline speech transcripts, and cryptographic integrity seals.", Icons.Default.Mic)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            StatusBadge(text = if (status.shutdownUnresolved) "SHUTDOWN BLOCKED" else if (status.isRecovering) "PROCESSING SAVED SPEECH" else if (status.isFinalizing) "FINALIZING" else if (status.isRecording) "RECORDING ACTIVE" else "READY", type = if (status.isRecording) BadgeType.RECORDING else BadgeType.CYAN)
            Text("${status.chunkCount} chunks · ${status.bookmarkCount} bookmarks", color = com.example.ui.theme.Slate400, fontSize = 10.sp, fontFamily = EviddexMono)
        }

        if (status.isEmergency && status.isRecording) EmergencyCaptureStatus(status, telemetry)

        if (status.isRecording && status.mediaType == "VIDEO") CameraRecordingPreview(recorderEngine)

        if (lowAudioInput) TacticalCard(borderColor = AmberAlert) {
            Text("VERY LOW MICROPHONE INPUT", color = AmberAlert, fontFamily = EviddexMono, fontSize = 12.sp)
            Text("The media is being saved, but speech cannot be transcribed from silence. Check microphone access and input level. If testing in an emulator, enable its host microphone input.",
                color = Color.LightGray, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp).testTag("low_audio_warning"))
        }

        if (status.incidentId.isNotBlank()) {
            com.example.ui.components.TranscriptScriptCard(
                script = savedIncident?.transcript.orEmpty(),
                fileName = "${status.caseNumber}-transcript.txt",
                status = if (status.shutdownUnresolved) "Finalization unresolved. ${status.errorMessage.orEmpty()} Saved media is retained; retry becomes available after cleanup." else when (status.transcriptionState) {
                    "COMPLETE" -> if (status.isSealed) "Transcript complete and sealed." else "Transcript complete; evidence not sealed."
                    "PENDING" -> "Transcript pending / retry available. ${status.transcriptionError.orEmpty()} Saved media is retained."
                    else -> "Speech: ${status.transcribedChunks}/${status.chunkCount} segments processed; ${(status.chunkCount - status.transcribedChunks).coerceAtLeast(0)} pending. $interimCaption"
                },
                live = status.isRecording,
            )
        }

        // Live Telemetry HUD
        TelemetryHud(
            telemetry = telemetry,
            isRecording = status.isRecording,
            chunkCount = status.chunkCount,
            rollingHash = status.currentRollingHash
        )

        // Recording Visualizer / Mode Selector
        if (!status.isRecording) {
            TacticalCard {
                Text(
                    text = "RECORDING CONFIGURATION",
                    fontSize = 11.sp,
                    fontFamily = EviddexMono,
                    color = CyberCyan,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = incidentTitleInput,
                    onValueChange = { incidentTitleInput = it },
                    label = { Text("Incident Title / Location Reference", fontSize = 12.sp) },
                    placeholder = { Text("e.g. Traffic Stop Hwy 101, Civil Demonstration", fontSize = 12.sp) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("incident_title_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CyberCyan,
                        unfocusedBorderColor = Slate700,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    singleLine = true
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { selectedMediaType = "AUDIO" },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selectedMediaType == "AUDIO") Slate800 else Color.Transparent
                        ),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (selectedMediaType == "AUDIO") CyberCyan else Slate700
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = null,
                            tint = if (selectedMediaType == "AUDIO") CyberCyan else Color.Gray,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "AUDIO & CAPTIONS",
                            fontSize = 11.sp,
                            color = if (selectedMediaType == "AUDIO") Color.White else Color.Gray,
                            fontFamily = EviddexMono
                        )
                    }

                    OutlinedButton(
                        onClick = { selectedMediaType = "VIDEO" },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (selectedMediaType == "VIDEO") Slate800 else Color.Transparent
                        ),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (selectedMediaType == "VIDEO") CyberCyan else Slate700
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Videocam,
                            contentDescription = null,
                            tint = if (selectedMediaType == "VIDEO") CyberCyan else Color.Gray,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "VIDEO & AUDIO",
                            fontSize = 11.sp,
                            color = if (selectedMediaType == "VIDEO") Color.White else Color.Gray,
                            fontFamily = EviddexMono
                        )
                    }
                }
            }
        } else {
            // Live Recording Active Card
            TacticalCard(borderColor = CrimsonTamper.copy(alpha = 0.7f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "CASE: ${status.caseNumber}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontFamily = EviddexMono
                        )
                        val elapsedSec = status.elapsedMs / 1000
                        Text(
                            text = "ELAPSED: %02d:%02d:%02d".format(elapsedSec / 3600, (elapsedSec % 3600) / 60, elapsedSec % 60),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = CrimsonTamper,
                            fontFamily = EviddexMono
                        )
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "${status.chunkCount} CHUNKS WRITTEN",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = EmeraldGlow,
                            fontFamily = EviddexMono
                        )
                        Text(
                            text = "${status.bookmarkCount} BOOKMARKS",
                            fontSize = 11.sp,
                            color = AmberAlert,
                            fontFamily = EviddexMono
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // One-tap Bookmark Button
                Button(
                    onClick = { showBookmarkDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bookmark_moment_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = Slate800),
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AmberAlert)
                ) {
                    Icon(
                        imageVector = Icons.Default.BookmarkAdd,
                        contentDescription = "Mark Bookmark",
                        tint = AmberAlert,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Mark Incident Moment",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = EviddexMono
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))


            }
        }

        captureReceipt?.let { Text(it.message, color = if (it.state == com.example.service.CaptureRequestState.FAILED) CrimsonTamper else CyberCyan, modifier = Modifier.testTag("capture_request_feedback")) }
        if (status.isRecording && !status.captureReady && !status.isFinalizing) Text(if(status.inputState=="SILENCED_BY_ANDROID")"Android has silenced the microphone. Check privacy and audio routing." else "Waiting for microphone samples; input is not verified yet.", color = AmberAlert, modifier = Modifier.testTag("capture_waiting_samples"))
        if (captureReceipt?.state == com.example.service.CaptureRequestState.REQUESTED && !status.isRecording) OutlinedButton(onClick = {
            captureRequests.update(captureReceipt!!.requestId, com.example.service.CaptureRequestState.REJECTED, "Capture cancelled before it started. Existing evidence retained.")
        }, modifier = Modifier.testTag("cancel_preparing_capture")) { Text("Cancel preparing capture") }
        // Main Action Button (Record vs Stop & Seal)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            if (!status.isRecording) {
                Button(
                    onClick = { requestAudioCapture() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("start_recording_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonTamper),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FiberManualRecord,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = "START FORENSIC RECORDING",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontFamily = EviddexMono
                        )
                    }
                }
            } else {
                Button(
                    onClick = {
                        if (status.isRecovering) recorderEngine.pauseRecovery()
                        recorderEngine.stopAndSeal(onCompleted = { id ->
                            sealedIncidentId = id
                            showSealedDialog = true
                            // The service observes completed status and releases its own resources.
                        }, onFailure = { message ->
                            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
                        })
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("stop_recording_button"),
                    enabled = !status.isFinalizing || status.isRecovering,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldVerified),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = if (status.isRecovering) "PAUSE TRANSCRIPTION" else if (status.isFinalizing) "FINALIZING EVIDENCE..." else "STOP & SEAL",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontFamily = EviddexMono
                        )
                    }
                }
            }
        }

        // Info Note
        TacticalCard(backgroundColor = Slate900.copy(alpha = 0.5f)) {
            Text(
                text = "LOCAL CAPTURE & SEAL",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = CyberCyan,
                fontFamily = EviddexMono
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Audio uses progressive WAV files; video uses continuous camera and microphone capture saved as playable MP4 segments. Stop finalizes media first, then allows a short speech-processing window. Any unfinished transcript stays pending for retry in the Vault; only complete evidence is sealed. Recognition can miss or mishear speech.",
                fontSize = 11.sp,
                color = Color.Gray,
                lineHeight = 16.sp
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
    }

    // Bookmark Tag Dialog
    if (showBookmarkDialog) {
        val quickTags = listOf(
            "Verbal Directive",
            "Force Used",
            "Officer Badge / ID",
            "Vehicle Tag",
            "Weapon Unholstered",
            "Right Invoked"
        )
        AlertDialog(
            onDismissRequest = { showBookmarkDialog = false },
            title = {
                Text(
                    text = "MARK CRITICAL MOMENT",
                    fontFamily = EviddexMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = AmberAlert
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Select a rapid tag to bookmark this timestamp in the cryptographic chain:",
                        fontSize = 12.sp,
                        color = Color.LightGray
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        quickTags.chunked(2).forEach { rowTags ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowTags.forEach { tag ->
                                    Button(
                                        onClick = { bookmarkTag = tag },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (bookmarkTag == tag) AmberAlert else Slate800
                                        ),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = tag,
                                            fontSize = 10.sp,
                                            color = if (bookmarkTag == tag) Color.Black else Color.White,
                                            fontFamily = EviddexMono,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = bookmarkNotes,
                        onValueChange = { bookmarkNotes = it },
                        label = { Text("Additional Notes (Optional)", fontSize = 11.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AmberAlert,
                            unfocusedBorderColor = Slate700
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        recorderEngine.markBookmark(bookmarkTag, bookmarkNotes)
                        showBookmarkDialog = false
                        bookmarkNotes = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AmberAlert)
                ) {
                    Text("SEAL BOOKMARK", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBookmarkDialog = false }) {
                    Text("CANCEL", color = Color.Gray)
                }
            },
            containerColor = Slate900
        )
    }

    // Sealed Confirmation Dialog
    if (showSealedDialog) {
        AlertDialog(
            onDismissRequest = { showSealedDialog = false },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = null,
                        tint = EmeraldVerified
                    )
                    Text(
                        text = "EVIDENCE SEALED",
                        fontFamily = EviddexMono,
                        fontWeight = FontWeight.Bold,
                        color = EmeraldGlow
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Recording, transcript and bookmarks have a local integrity seal. Verify against a retained copy; a local seal does not establish independent capture provenance.",
                        color = Color.White,
                        fontSize = 13.sp
                    )
                    Text(
                        text = "Merkle Tree Root and SHA-256 rolling chain have been computed and archived into the cryptographic vault.",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSealedDialog = false
                        onNavigateToVault(sealedIncidentId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldVerified)
                ) {
                    Text("VIEW IN VAULT", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSealedDialog = false }) {
                    Text("DISMISS", color = Color.Gray)
                }
            },
            containerColor = Slate900
        )
    }
}
