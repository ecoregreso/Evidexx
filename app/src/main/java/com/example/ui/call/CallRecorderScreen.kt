package com.example.ui.call

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.EviddexApplication
import com.example.data.model.CallCaptureMetadata
import com.example.data.model.CallDirection
import com.example.service.CaptureRequests
import com.example.service.CaptureRequestState
import com.example.service.ForensicRecorderService
import com.example.ui.components.BadgeType
import com.example.ui.components.PageHeading
import com.example.ui.components.StatusBadge
import com.example.ui.components.TacticalCard
import com.example.ui.components.TranscriptScriptCard
import com.example.ui.theme.*

/** Manual call documentation through the existing microphone evidence pipeline. */
@Composable
fun CallRecorderScreen(onNavigateToVault: (String) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as EviddexApplication
    val callHint by com.example.service.CallAccessibilityService.callState.collectAsState()
    val hintsEnabled by com.example.service.CallAccessibilityService.enabled.collectAsState()
    val engine = app.recorderEngine
    val recording by engine.status.collectAsState()
    val requests = remember(context) { CaptureRequests.get(context) }
    val receipts by requests.statuses.collectAsState()
    val telemetry by app.telemetryManager.telemetryState.collectAsState()
    val interimCaption by engine.transcriber.interimCaption.collectAsState()
    var requestId by rememberSaveable { mutableStateOf(requests.lastRequestId) }
    var submittedMetadata by rememberSaveable { mutableStateOf<String?>(null) }
    var submittedTitle by rememberSaveable { mutableStateOf("") }
    var permissionInFlight by rememberSaveable { mutableStateOf(false) }
    var callerName by rememberSaveable { mutableStateOf("") }
    var callerNumber by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var directionName by rememberSaveable { mutableStateOf(CallDirection.UNKNOWN.name) }
    var consentAffirmed by rememberSaveable { mutableStateOf(false) }
    var noticeRequested by rememberSaveable { mutableStateOf(false) }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }
    var bookmarkDialog by remember { mutableStateOf(false) }
    var bookmarkIncidentId by remember { mutableStateOf<String?>(null) }
    var bookmarkTag by remember { mutableStateOf("Important statement") }
    var bookmarkNotes by remember { mutableStateOf("") }
    var permissionRevision by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionRevision++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    fun permissionGranted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    val microphoneGranted = remember(permissionRevision) { permissionGranted(Manifest.permission.RECORD_AUDIO) }
    val notificationsGranted = remember(permissionRevision) {
        Build.VERSION.SDK_INT < 33 || permissionGranted(Manifest.permission.POST_NOTIFICATIONS)
    }

    // Reopening this view attaches only to a call request that the engine actually admitted.
    LaunchedEffect(recording.captureRequestId, recording.callCapture, receipts[recording.captureRequestId]?.incidentId) {
        val registered = receipts[recording.captureRequestId]
        if (!permissionInFlight && requestId?.let { receipts[it] }?.state != CaptureRequestState.REQUESTED &&
            recording.callCapture != null && recording.captureRequestId.isNotBlank() &&
            (recording.isRecording || recording.isFinalizing) && registered?.incidentId == recording.incidentId) {
            requestId = recording.captureRequestId
            submittedMetadata = recording.callCapture?.encode()
        }
    }
    val receipt = requestId?.let(receipts::get)
    LaunchedEffect(permissionInFlight, receipt?.state, recording.captureRequestId) {
        if (permissionInFlight && receipt != null && !receipt.isActive &&
            !(recording.captureRequestId == requestId && (recording.isRecording || recording.isFinalizing))) {
            permissionInFlight = false
        }
    }
    LaunchedEffect(requestId, permissionInFlight, submittedMetadata, receipt?.state, recording.captureRequestId) {
        val id = requestId
        if (id != null && receipt?.state == CaptureRequestState.REQUESTED && !permissionInFlight &&
            submittedMetadata == null && recording.captureRequestId != id) {
            requests.update(id, CaptureRequestState.INTERRUPTED,
                "Capture preparation was interrupted. Review the call details and start a new recording request.")
        }
    }
    val ownedIncidentId = receipt?.incidentId?.takeIf { it.isNotBlank() }
        ?: recording.incidentId.takeIf {
            requestId != null && recording.captureRequestId == requestId && recording.callCapture != null
        }
    val ownsCurrent = !ownedIncidentId.isNullOrBlank() && recording.incidentId == ownedIncidentId &&
        recording.captureRequestId == requestId && recording.callCapture != null
    val busy = recording.isRecording || recording.isFinalizing || recording.shutdownUnresolved
    val ownedBusy = ownsCurrent && busy
    val starting = permissionInFlight || receipt?.state == CaptureRequestState.REQUESTED ||
        ownsCurrent && recording.isRecording && !recording.captureReady
    val live = ownsCurrent && recording.isRecording && recording.captureReady && !recording.isFinalizing
    val finalizing = ownsCurrent && (recording.isFinalizing || recording.shutdownUnresolved)
    val savedIncident by remember(ownedIncidentId) {
        app.database.evidenceDao().getIncidentFlowById(ownedIncidentId.orEmpty())
    }.collectAsState(initial = null)
    val speechAttempt by remember(ownedIncidentId) {
        app.database.evidenceDao().observeTranscriptionAttempt(ownedIncidentId.orEmpty())
    }.collectAsState(initial = null)
    val storedMetadata = savedIncident?.let { CallCaptureMetadata.decode(it.officerOrSubjectInfo) }
        ?: recording.callCapture.takeIf { ownsCurrent }
        ?: submittedMetadata?.let(CallCaptureMetadata::decode)
    var lowAudioInput by remember(ownedIncidentId) { mutableStateOf(false) }
    LaunchedEffect(live, telemetry.audioAmplitudeDb < -65f, ownedIncidentId) {
        lowAudioInput = false
        if (live && telemetry.audioAmplitudeDb < -65f) {
            kotlinx.coroutines.delay(8000)
            lowAudioInput = true
        }
    }

    fun submitSnapshot() {
        val id = requestId ?: return
        val metadata = submittedMetadata ?: return
        if (requests.statuses.value[id]?.state != CaptureRequestState.REQUESTED) {
            localError = "This recording request ended. Review the call details and start a new request."
            return
        }
        try {
            val intent = Intent(context, ForensicRecorderService::class.java).apply {
                action = ForensicRecorderService.ACTION_START
                putExtra("mediaType", "AUDIO")
                putExtra("title", submittedTitle.ifBlank { "Call documentation" })
                putExtra(ForensicRecorderService.EXTRA_CALL_METADATA, metadata)
                putExtra(ForensicRecorderService.EXTRA_CAPTURE_REQUEST_ID, id)
            }
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        } catch (error: Exception) {
            val message = "Call recording could not start: ${error.message ?: "Android refused execution"}."
            localError = message
            requests.update(id, CaptureRequestState.FAILED, message)
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionRevision++
        permissionInFlight = false
        if (permissionGranted(Manifest.permission.RECORD_AUDIO)) submitSnapshot()
        else {
            localError = "Microphone permission was not granted. No recording started."
            requestId?.let { requests.update(it, CaptureRequestState.REJECTED, localError!!) }
        }
    }
    val permissionsOnlyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionRevision++
    }
    fun requestCapture() {
        localError = null
        var attemptedRequest: String? = null
        try {
            val snapshot = CallCaptureMetadata(callerName.trim(), callerNumber.trim(),
                CallDirection.valueOf(directionName), consentAffirmed, noticeRequested)
            snapshot.validate()
            submittedMetadata = snapshot.encode()
            submittedTitle = title.trim()
            requestId = requests.request()
            attemptedRequest = requestId
            consentAffirmed = false // A later recording needs a fresh affirmation; the submitted snapshot stays immutable.
            if (permissionGranted(Manifest.permission.RECORD_AUDIO)) submitSnapshot()
            else {
                permissionInFlight = true
                val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33 && !permissionGranted(Manifest.permission.POST_NOTIFICATIONS))
                    permissions.add(Manifest.permission.POST_NOTIFICATIONS)
                permissionLauncher.launch(permissions.toTypedArray())
            }
        } catch (error: Exception) {
            permissionInFlight = false
            localError = error.message ?: "Call recording request could not start."
            attemptedRequest?.let { requests.update(it, CaptureRequestState.FAILED, localError!!) }
        }
    }
    fun sendOwnedAction(actionName: String, tag: String? = null, notes: String? = null,
        expectedId: String? = ownedIncidentId) {
        val id = ownedIncidentId ?: return
        if (!ownsCurrent || expectedId != id) return
        try {
            context.startService(Intent(context, ForensicRecorderService::class.java).apply {
                action = actionName
                putExtra("incidentId", id)
                tag?.let { putExtra("tag", it) }
                notes?.let { putExtra("notes", it) }
            })
        } catch (error: Exception) {
            localError = "Recorder action could not be delivered: ${error.message ?: "Android refused execution"}."
        }
    }

    Column(Modifier.fillMaxSize().background(Slate950).verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp).testTag("call_recorder_screen"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PageHeading("Call Documentation", "Manual microphone / speakerphone capture with English and Spanish speech logs.", Icons.Default.Phone)
        TacticalCard(borderColor = AmberAlert) {
            Text("MICROPHONE / SPEAKERPHONE SOUND", color = AmberAlert, fontFamily = EviddexMono, fontSize = 12.sp)
            Text("Start and stop recording manually. Use speakerphone if needed. Android and phone hardware may prevent capture of the other person's voice or block the microphone during a call; both sides may not be recorded. This screen does not answer, place, or end telephone calls.",
                color = Slate400, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp).testTag("call_capture_limitation"))
        }
        localError?.let { Text(it, color = CrimsonTamper, fontSize = 12.sp, modifier = Modifier.testTag("call_local_error")) }
        receipt?.let { Text(it.message, color = if (it.state in listOf(CaptureRequestState.FAILED, CaptureRequestState.REJECTED)) CrimsonTamper else Slate400,
            fontSize = 12.sp, modifier = Modifier.testTag("call_request_feedback")) }
        if (ownsCurrent) recording.errorMessage?.let { Text(it, color = CrimsonTamper, fontSize = 12.sp, modifier = Modifier.testTag("call_recording_error")) }
        if (busy && !ownsCurrent) TacticalCard(borderColor = AmberAlert) {
            Text("Recorder busy", color = AmberAlert, fontWeight = FontWeight.Bold)
            Text("Finish the current recording or transcription retry before starting call documentation. This view cannot stop or bookmark that other recording.",
                color = Slate400, fontSize = 12.sp, modifier = Modifier.testTag("call_other_recording_busy"))
        }
        StatusBadge(when {
            finalizing -> if (recording.shutdownUnresolved) "FINALIZATION UNRESOLVED" else "FINALIZING CALL EVIDENCE"
            live -> "MICROPHONE RECORDING ACTIVE"
            starting -> "STARTING MICROPHONE"
            busy && !ownsCurrent -> "RECORDER BUSY"
            savedIncident?.isSealed == true || receipt?.state == CaptureRequestState.SEALED -> "CALL EVIDENCE SEALED"
            !ownedBusy && savedIncident?.isSealed == false && speechAttempt?.state == "PENDING" || receipt?.state == CaptureRequestState.PENDING -> "SAVED · TRANSCRIPT PENDING"
            busy -> "RECORDER BUSY"
            else -> "READY FOR MANUAL CAPTURE"
        }, if (live) BadgeType.RECORDING else if (finalizing) BadgeType.WARNING else BadgeType.CYAN,
            Modifier.testTag("call_capture_status"))

        TacticalCard {
            Text("PERMISSIONS", color = CyberCyan, fontFamily = EviddexMono, fontSize = 12.sp)
            Text("Microphone: ${if (microphoneGranted) "granted" else "not granted"}", color = Slate400, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            Text("Notifications: ${if (notificationsGranted) "permission granted" else "not granted"}. Recording notifications help you find Stop while outside the app.",
                color = Slate400, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
                    permissionsOnlyLauncher.launch(permissions.toTypedArray())
                }, modifier = Modifier.weight(1f).testTag("call_request_permissions"), enabled = !starting && !busy) { Text("Request access", fontSize = 12.sp) }
                OutlinedButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                }, modifier = Modifier.weight(1f).testTag("call_app_settings")) { Text("App settings", fontSize = 12.sp) }
            }
        }

        TacticalCard {
            Text("OPTIONAL DIALER CONTEXT", color = CyberCyan, fontFamily = EviddexMono, fontSize = 12.sp)
            Text("${if (hintsEnabled) "Connected" else "Disabled"}. Dialer text can suggest a caller label and direction. Suggestions can be wrong and expire after 45 seconds. Review them before starting a manual recording. This does not grant telephone audio access.", color = Slate400, fontSize = 12.sp)
            OutlinedButton(onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    .onFailure { localError = "Android accessibility settings could not open." }
            }, modifier = Modifier.testTag("call_context_settings")) { Text("Dialer context settings") }
            callHint?.let { hint ->
                Text("Suggested: ${hint.suggestedLabel} · ${hint.suggestedDirection.lowercase()}", color = Slate400, fontSize = 12.sp)
                OutlinedButton(enabled = !ownedBusy && !starting && !busy, onClick = {
                    callerName = hint.suggestedLabel.take(CallCaptureMetadata.MAX_NAME_LENGTH)
                    directionName = hint.suggestedDirection
                }, modifier = Modifier.testTag("call_apply_context")) { Text("Use suggestion in editable fields") }
            }
        }

        if (!ownedBusy && !starting) TacticalCard {
            Text("CALL CONTEXT · USER PROVIDED", color = CyberCyan, fontFamily = EviddexMono, fontSize = 12.sp)
            OutlinedTextField(title, { title = it.take(200) }, label = { Text("Evidence title (optional)") },
                singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).testTag("call_title_input"))
            OutlinedTextField(callerName, { callerName = it.take(CallCaptureMetadata.MAX_NAME_LENGTH) }, label = { Text("Caller name (optional)") },
                singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("call_caller_name"))
            OutlinedTextField(callerNumber, { callerNumber = it.take(CallCaptureMetadata.MAX_NUMBER_LENGTH) }, label = { Text("Caller number (optional)") },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("call_caller_number"))
            Text("Direction", color = Slate400, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CallDirection.entries.forEach { direction ->
                    FilterChip(selected = directionName == direction.name, onClick = { directionName = direction.name },
                        label = { Text(direction.name.lowercase().replaceFirstChar { it.titlecase() }, fontSize = 11.sp) },
                        modifier = Modifier.weight(1f).testTag("call_direction_${direction.name.lowercase()}"))
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(consentAffirmed, { consentAffirmed = it }, modifier = Modifier.testTag("call_consent_affirmation"))
                Text("I affirm that everyone being recorded has consented.", color = Slate400, fontSize = 12.sp, modifier = Modifier.weight(1f))
            }
            Text("This saves your affirmation. EVIDDEX does not verify consent, participant identity, or legal requirements.", color = Slate400, fontSize = 11.sp)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Play a local recording notice", color = Slate400, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Switch(noticeRequested, { noticeRequested = it }, modifier = Modifier.testTag("call_notice_requested"))
            }
            Text("The phone attempts a local audible notice after the microphone is ready. Playback results are logged; another party hearing it is unverified.",
                color = Slate400, fontSize = 11.sp)
        }
        if (storedMetadata != null && !ownedIncidentId.isNullOrBlank()) CallCaptureDetails(storedMetadata)

        if (live || finalizing) TacticalCard(borderColor = if (live) CrimsonTamper else AmberAlert) {
            val elapsed = recording.elapsedMs / 1000
            Text("%02d:%02d:%02d".format(elapsed / 3600, elapsed / 60 % 60, elapsed % 60),
                color = if (live) CrimsonTamper else AmberAlert, fontFamily = EviddexMono, fontSize = 26.sp, modifier = Modifier.testTag("call_elapsed_time"))
            Text("${recording.chunkCount} saved segments · ${recording.bookmarkCount} bookmarks", color = Slate400, fontSize = 12.sp)
            if (live) OutlinedButton(onClick = { bookmarkIncidentId = ownedIncidentId; bookmarkDialog = true }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("call_bookmark_button")) {
                Icon(Icons.Default.BookmarkAdd, null, tint = AmberAlert)
                Spacer(Modifier.width(8.dp)); Text("Bookmark call moment")
            }
        }
        if (lowAudioInput) TacticalCard(borderColor = AmberAlert) {
            Text("Very low microphone input", color = AmberAlert, fontWeight = FontWeight.Bold)
            Text("Check whether voices are audible in this phone's microphone input. Silence cannot produce a transcript, and the other party may be unavailable to the microphone.",
                color = Slate400, fontSize = 12.sp, modifier = Modifier.testTag("call_low_audio_warning"))
        }
        if (!ownedIncidentId.isNullOrBlank()) TranscriptScriptCard(savedIncident?.transcript.orEmpty(),
            "${savedIncident?.caseNumber ?: ownedIncidentId}-transcript.txt",
            when {
                finalizing -> "Finalizing saved media and speech. ${recording.errorMessage.orEmpty()}"
                savedIncident?.isSealed == true -> "Transcript complete and sealed. Speaker numbers are estimates, not caller identity."
                ownsCurrent -> "${recording.transcribedChunks}/${recording.chunkCount} segments processed. $interimCaption Speaker numbers are estimates."
                savedIncident?.isSealed == false && speechAttempt?.state == "PENDING" -> "Transcript pending. Saved media is retained; use Retry in the Vault. ${speechAttempt?.error.orEmpty()}"
                else -> "Saved script. Recognition can miss or mishear speech; speaker numbers are estimates."
            }, live)

        if (starting && !ownsCurrent) OutlinedButton(onClick = {
            requestId?.let { requests.update(it, CaptureRequestState.REJECTED, "Capture preparation cancelled. Existing evidence retained.") }
            permissionInFlight = false; submittedMetadata = null
        }, modifier = Modifier.testTag("call_cancel_preparation")) { Text("Cancel preparing capture") }
        if (live || finalizing || ownsCurrent && recording.isRecording) {
            Button(onClick = { sendOwnedAction(ForensicRecorderService.ACTION_STOP) }, enabled = (live || ownsCurrent && recording.isRecording && !recording.isFinalizing) && !finalizing,
                modifier = Modifier.fillMaxWidth().height(56.dp).testTag("call_stop_recording_button"),
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldVerified)) {
                Icon(Icons.Default.Stop, null); Spacer(Modifier.width(8.dp))
                Text(if (finalizing) "Finalizing evidence…" else if (starting) "Cancel preparation & retain evidence" else "Stop recording & seal")
            }
        } else Button(onClick = ::requestCapture, enabled = consentAffirmed && !busy && !starting,
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("call_start_recording_button"),
            colors = ButtonDefaults.buttonColors(containerColor = CrimsonTamper)) {
            Text(if (starting) "Starting microphone…" else "Start microphone recording", color = Color.White)
        }
        if (!ownedIncidentId.isNullOrBlank()) OutlinedButton(onClick = { onNavigateToVault(ownedIncidentId) },
            modifier = Modifier.fillMaxWidth().testTag("call_open_saved_evidence")) {
            Text(if (savedIncident?.isSealed == false && speechAttempt?.state == "PENDING") "Open saved evidence / retry transcript" else "Open saved evidence")
        }
        if (savedIncident != null && !ownedIncidentId.isNullOrBlank())
            com.example.cloud.CloudEvidenceStatus(ownedIncidentId)
        Text("Local media is saved progressively. Cloud backup follows your signed-in account and sync state. Stop finalizes media first; incomplete speech stays pending for retry and is not sealed.",
            color = Slate400, fontSize = 11.sp, lineHeight = 17.sp)
        Spacer(Modifier.height(20.dp))
    }
    if (bookmarkDialog) AlertDialog(onDismissRequest = { bookmarkDialog = false },
        title = { Text("Bookmark call moment") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Important statement", "Agreement", "Consent discussed", "Follow-up needed").forEach { tag ->
                    FilterChip(bookmarkTag == tag, { bookmarkTag = tag }, label = { Text(tag) })
                }
                OutlinedTextField(bookmarkNotes, { bookmarkNotes = it.take(2000) }, label = { Text("Notes (optional)") },
                    modifier = Modifier.fillMaxWidth().testTag("call_bookmark_notes"))
            }
        }, confirmButton = {
            TextButton(onClick = {
                sendOwnedAction(ForensicRecorderService.ACTION_BOOKMARK, bookmarkTag, bookmarkNotes, bookmarkIncidentId)
                bookmarkDialog = false; bookmarkNotes = ""
            }, enabled = live && bookmarkIncidentId == ownedIncidentId, modifier = Modifier.testTag("call_save_bookmark")) { Text("Save bookmark") }
        }, dismissButton = { TextButton(onClick = { bookmarkDialog = false }) { Text("Cancel") } }, containerColor = Slate900)
}
