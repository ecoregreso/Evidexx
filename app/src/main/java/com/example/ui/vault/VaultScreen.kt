package com.example.ui.vault

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.example.ui.theme.EviddexSans
import com.example.ui.theme.EviddexMono
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.EviddexApplication
import com.example.data.model.Incident
import com.example.ui.components.BadgeType
import com.example.ui.components.StatusBadge
import com.example.ui.components.TacticalCard
import com.example.ui.components.PageHeading
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.EmeraldGlow
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate850
import com.example.ui.theme.Slate900
import com.example.ui.theme.Slate950
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VaultScreen(
    onSelectIncident: (String) -> Unit,
    isDecoyMode: Boolean = false,
    onLockVault: () -> Unit = {},
    onAnalyzeIncident: (String) -> Unit = {}
) {
    val app = LocalContext.current.applicationContext as EviddexApplication
    val dao = app.database.evidenceDao()
    val imported by com.example.cloud.ImportedEvidence.records.collectAsState()
    val imports = if(isDecoyMode)emptyList() else imported
    val incidents by remember(isDecoyMode) { if (isDecoyMode) dao.getDecoyIncidents() else dao.getAllIncidents() }.collectAsState(initial = emptyList())
    val checks by app.verificationReceipts.receipts.collectAsState()
    val receiptWarning by app.verificationReceipts.warning.collectAsState()
    val blocks by dao.getAllLedgerBlocks().collectAsState(initial = emptyList())
    val alerts = incidents.filter { it.isSealed && blocks.none { b -> b.incidentId==it.id } }.map { it.id }.toSet() + checks.values.filter { !it.valid && it.applies(incidents.firstOrNull { i -> i.id==it.incidentId },blocks.firstOrNull { b -> b.incidentId == it.incidentId }) }.map { it.incidentId }.toSet()
    val recording by app.recorderEngine.status.collectAsState()
    val speechById = remember(incidents) { incidents.associate { it.id to com.example.data.model.parseTranscript(it.transcript) } }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var bookmarkText by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(incidents) {
        bookmarkText = incidents.associate { incident ->
            incident.id to dao.getBookmarksForIncident(incident.id).joinToString(" ") { "${it.tag} ${it.notes}" }
        }
    }
    val filtered = incidents.filter { item ->
        val match = listOf(item.title, item.caseNumber, item.locationDescription, item.officerOrSubjectInfo, item.transcript, bookmarkText[item.id].orEmpty())
            .any { it.contains(query, ignoreCase = true) }
        match && when (filter) {
            "Audio" -> item.mediaType == "AUDIO"
            "Video" -> item.mediaType == "VIDEO"
            "Transcripts" -> speechById[item.id].orEmpty().isNotEmpty()
            "Needs review" -> !item.isSealed || item.isTampered || item.id in alerts || item.totalChunks == 0
            "Sealed" -> item.isSealed
            else -> true
        }
    }
    val filteredImports=imports.filter { entry -> val item=entry.snapshot.incident
        listOf(item.title,item.caseNumber,item.transcript).any { it.contains(query,true) } && when(filter) { "Audio"->item.mediaType=="AUDIO";"Video"->item.mediaType=="VIDEO";"Sealed"->item.isSealed;"Needs review"->entry.failure!=null || !item.isSealed || checks[entry.key]?.let { it.blockHash==entry.manifestHash && !it.valid }==true;"Transcripts"->item.transcript.isNotBlank();else->true }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Slate950)) {
        val wide = maxWidth >= 840.dp
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(if (wide) .42f else 1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PageHeading(if (isDecoyMode) "Archive Vault" else "Evidence Vault", "Saved media, readable speech scripts, bookmarks, and integrity status.", Icons.Default.Lock)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${filtered.size + filteredImports.size} RECORDS", color = CyberCyan, fontSize = 11.sp, fontFamily = EviddexMono)
                    androidx.compose.material3.OutlinedButton(onClick = onLockVault, modifier = Modifier.testTag("lock_vault_button"), shape = RoundedCornerShape(12.dp)) { Text("Lock Vault", fontSize = 12.sp) }
                }
                Text("${incidents.count { it.isSealed }} sealed · ${incidents.count { speechById[it.id].orEmpty().isNotEmpty() }} with speech · ${incidents.count { !it.isSealed || it.isTampered || it.id in alerts || it.totalChunks == 0 }} need review", color = com.example.ui.theme.Slate400, fontSize = 11.sp)
                receiptWarning?.let { Text(it,color=com.example.ui.theme.AmberAlert,modifier=Modifier.testTag("verification_history_warning")) }
                OutlinedTextField(query, { query = it }, placeholder = { Text("Search recordings, tags, text…", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = com.example.ui.theme.Slate400) },
                    singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().testTag("vault_search_field"))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("All", "Video", "Audio", "Transcripts", "Sealed", "Needs review").forEach { value ->
                        FilterChip(selected = filter == value, onClick = { filter = value }, label = { Text(value, fontSize = 12.sp) },
                            modifier = Modifier.testTag("vault_filter_${value.lowercase()}"),
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Slate800, selectedLabelColor = Color.White))
                    }
                }
                if (filtered.isEmpty() && filteredImports.isEmpty()) {
                    Column(Modifier.fillMaxWidth().weight(1f).padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (incidents.isEmpty()) "Your Evidence Vault is empty" else "No matching evidence records", color = com.example.ui.theme.Slate400)
                        Text("Capture audio from the Home Console or Recorder.", color = com.example.ui.theme.Slate400, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                } else LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(filtered, key = { it.id }) { incident ->
                        IncidentCard(incident, integrityAlert = incident.id in alerts, active = recording.isRecording && recording.incidentId == incident.id) { if (wide) selectedId = incident.id else onSelectIncident(incident.id) }
                    }
                    items(filteredImports,key={it.key}) { entry ->
                        androidx.compose.material3.OutlinedButton(onClick={ if(wide)selectedId=entry.key else onSelectIncident(entry.key) },modifier=Modifier.fillMaxWidth().testTag("imported_record_${entry.snapshot.incident.id}")) {
                            Column { Text(entry.snapshot.incident.title);Text("Imported · ${if(entry.failure!=null) "INTEGRITY ALERT: damaged copy retained" else if(checks[entry.key]?.let { it.blockHash==entry.manifestHash && !it.valid }==true) "INTEGRITY ALERT" else if(entry.snapshot.incident.isSealed)"original seal preserved" else "unfinished snapshot"}",fontSize=11.sp) }
                        }
                    }
                    item { Spacer(Modifier.height(88.dp)) }
                }
            }
            if (wide) {
                Box(Modifier.weight(.58f)) {
                    if(selectedId?.startsWith("import:")==true) androidx.compose.runtime.key(selectedId) { ImportedEvidenceDetail(selectedId!!,{selectedId=null}) }
                    else if (selectedId != null && incidents.any { it.id == selectedId }) androidx.compose.runtime.key(isDecoyMode, selectedId) {
                        EvidenceDetailScreen(selectedId!!, { selectedId = null }, onAnalyzeIncident)
                    } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Select a record to inspect its timeline and integrity.", color = com.example.ui.theme.Slate400, modifier = Modifier.padding(32.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun IncidentCard(
    incident: Incident,
    active: Boolean = false,
    integrityAlert: Boolean = false,
    onClick: () -> Unit
) {
    val speech = remember(incident.transcript) { com.example.data.model.parseTranscript(incident.transcript) }
    TacticalCard(modifier = Modifier.testTag("vault_record_${incident.id}"), onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = if (incident.mediaType == "VIDEO") Icons.Default.Videocam else Icons.Default.Mic,
                    contentDescription = null,
                    tint = CyberCyan,
                    modifier = Modifier.size(20.dp)
                )
                Column(Modifier.weight(1f)) {
                    Text(text = incident.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = Color.White, maxLines = 2)
                    Text(text = incident.caseNumber, fontSize = 10.sp, color = com.example.ui.theme.Slate400,
                        fontFamily = EviddexMono, modifier = Modifier.padding(top = 4.dp))
                }
            }

            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = Color.Gray,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = SimpleDateFormat("MMM dd, yyyy · HH:mm", Locale.US).format(Date(incident.timestamp)),
                fontSize = 11.sp,
                color = Color.Gray,
                fontFamily = EviddexMono
            )
            Text(
                text = "${com.example.data.model.evidenceDuration(incident.durationMs)} · ${incident.totalChunks} segments",
                fontSize = 11.sp,
                color = EmeraldGlow,
                fontFamily = EviddexMono
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text("${when { incident.isTampered || integrityAlert -> "INTEGRITY ALERT"; active -> "RECORDING"; incident.isSealed -> "SEALED"; else -> "UNSEALED · REVIEW" }} · ${incident.mediaType}",
            color = if (incident.isSealed && !incident.isTampered && !integrityAlert) EmeraldGlow else com.example.ui.theme.AmberAlert, fontSize = 10.sp, fontFamily = EviddexMono)
        Text("${com.example.data.model.evidenceSize(incident.totalSizeBytes)} saved · ${speech.size} speech entries", color = com.example.ui.theme.Slate400, fontSize = 11.sp, modifier = Modifier.padding(vertical = 6.dp))
        if (speech.isNotEmpty()) {
            Text(speech.take(2).joinToString("\n") { "${it.speaker}: ${it.text}" }, color = Color.LightGray, fontSize = 12.sp, maxLines = 3)
            Text(speech.map { com.example.data.model.speechLanguageName(it.language) }.distinct().joinToString(" / "), color = CyberCyan, fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
        } else Text("No recognized speech entries. Open to inspect media and the saved log.", color = com.example.ui.theme.Slate400, fontSize = 11.sp)

    }
}
