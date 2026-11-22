package com.example.ui.analyst

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Summarize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.example.ui.theme.EviddexSans
import com.example.ui.theme.EviddexMono
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.EviddexApplication
import com.example.ai.ForensicAnalysisType
import com.example.ai.GeminiForensicAnalyst
import com.example.data.model.EvidenceChunk
import com.example.data.model.Incident
import com.example.data.model.IncidentBookmark
import com.example.ui.components.BadgeType
import com.example.ui.components.StatusBadge
import com.example.ui.components.TacticalCard
import com.example.ui.theme.AmberAlert
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.EmeraldGlow
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate850
import com.example.ui.theme.Slate900
import com.example.ui.theme.Slate950
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAnalystScreen(
    initialIncidentId: String? = null,
    analystOverride: GeminiForensicAnalyst? = null
) {
    val context = LocalContext.current
    val app = context.applicationContext as EviddexApplication
    val dao = app.database.evidenceDao()
    val scope = rememberCoroutineScope()
    val analyst = analystOverride ?: remember(context) { GeminiForensicAnalyst(context) }

    val incidents by dao.getAllIncidents().collectAsState(initial = emptyList())
    var selectedId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initialIncidentId) }
    val loaded by androidx.compose.runtime.produceState<com.example.data.model.EvidenceSnapshot?>(null, selectedId) {
        value = null
        selectedId?.let { id -> dao.observeSnapshot(id).collect { value = it } }
    }
    val snapshot = loaded?.takeIf { it.incident.id == selectedId }
    val selectedIncident = snapshot?.incident
    val chunks = snapshot?.chunks.orEmpty().sortedBy { it.chunkIndex }
    val bookmarks = snapshot?.bookmarks.orEmpty().sortedBy { it.timestampMs }
    val fingerprint = snapshot?.let { com.example.crypto.EvidenceSeal.metadataHash(it.incident, chunks, bookmarks) }
    val currentFingerprint by androidx.compose.runtime.rememberUpdatedState(fingerprint)
    var reportJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var questionJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var reportGeneration by remember { mutableStateOf(0L) }
    var questionGeneration by remember { mutableStateOf(0L) }

    var showDropdown by remember { mutableStateOf(false) }
    var isAnalyzing by remember { mutableStateOf(false) }
    var activeReportTitle by remember { mutableStateOf("Forensic Executive Summary") }
    var analysisResultText by remember { mutableStateOf("") }

    var userCustomQuestion by remember { mutableStateOf("") }
    var isQuestionLoading by remember { mutableStateOf(false) }
    var chatHistory by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    LaunchedEffect(incidents, initialIncidentId) {
        if (selectedId == null) selectedId = incidents.firstOrNull { it.id == initialIncidentId }?.id ?: incidents.firstOrNull()?.id
    }
    LaunchedEffect(fingerprint) {
        reportGeneration++;questionGeneration++;reportJob?.cancel();questionJob?.cancel(); isAnalyzing = false; isQuestionLoading = false
        chatHistory = emptyList(); analysisResultText = selectedIncident?.aiExecutiveSummary.orEmpty()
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

        com.example.ui.components.PageHeading("Forensic Assistant", "Select evidence, review its transcript, and ask questions.", Icons.Default.AutoAwesome)

        // Incident Selector Dropdown
        TacticalCard {
            Text(
                text = "ACTIVE EVIDENCE TARGET",
                fontSize = 11.sp,
                fontFamily = EviddexMono,
                color = CyberCyan,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))

            Box {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showDropdown = true },
                    color = Slate850,
                    border = androidx.compose.foundation.BorderStroke(1.dp, Slate700)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = selectedIncident?.title ?: "Select incident...",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            selectedIncident?.let {
                                Text(
                                    text = "${it.caseNumber} · ${it.totalChunks} chunks · GPS: %.4f, %.4f".format(it.latitude, it.longitude),
                                    fontSize = 10.sp,
                                    fontFamily = EviddexMono,
                                    color = EmeraldGlow
                                )
                            }
                        }
                        Text(text = "CHANGE ▾", fontSize = 10.sp, color = CyberCyan, fontFamily = EviddexMono)
                    }
                }

                DropdownMenu(
                    expanded = showDropdown,
                    onDismissRequest = { showDropdown = false },
                    modifier = Modifier.background(Slate900)
                ) {
                    incidents.forEach { inc ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(text = inc.title, color = Color.White, fontSize = 12.sp)
                                    Text(text = inc.caseNumber, color = CyberCyan, fontSize = 10.sp, fontFamily = EviddexMono)
                                }
                            },
                            onClick = {
                                selectedId = inc.id
                                chatHistory = emptyList()
                                userCustomQuestion = ""
                                showDropdown = false

                            }
                        )
                    }
                }
            }
        }

        // 4 Action Buttons
        Text(
            text = "FORENSIC SYNTHESIS PROTOCOLS",
            fontSize = 11.sp,
            fontFamily = EviddexMono,
            color = CyberCyan,
            fontWeight = FontWeight.Bold
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ProtocolButton(
                    title = "EXECUTIVE SUMMARY",
                    sub = "Probable cause review",
                    icon = Icons.Default.Summarize,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val inc = selectedIncident ?: return@ProtocolButton
                        activeReportTitle = "Executive Summary & Probable Cause Overview"
                        isAnalyzing = true
                        val token = fingerprint
                        val savedChunks = chunks; val savedBookmarks = bookmarks
                        reportJob?.cancel();val generation=++reportGeneration
                        reportJob = scope.launch {
                            try {
                            val res = analyst.analyzeIncident(inc, savedBookmarks, savedChunks, ForensicAnalysisType.EXECUTIVE_SUMMARY)
                            if (token != currentFingerprint) return@launch
                            analysisResultText = res.getOrNull()?.content ?: "Assistant unavailable: ${res.exceptionOrNull()?.message ?: "Request failed"}"
                            } finally { if(generation==reportGeneration) isAnalyzing=false }
                        }
                    }
                )

                ProtocolButton(
                    title = "EVENT TIMELINE",
                    sub = "Second-by-second",
                    icon = Icons.Default.History,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val inc = selectedIncident ?: return@ProtocolButton
                        activeReportTitle = "Chronological Timeline of Events"
                        isAnalyzing = true
                        val token = fingerprint
                        val savedChunks = chunks; val savedBookmarks = bookmarks
                        reportJob?.cancel();val generation=++reportGeneration
                        reportJob = scope.launch {
                            try {
                            val res = analyst.analyzeIncident(inc, savedBookmarks, savedChunks, ForensicAnalysisType.CHRONOLOGICAL_TIMELINE)
                            if (token != currentFingerprint) return@launch
                            analysisResultText = res.getOrNull()?.content ?: "Assistant unavailable: ${res.exceptionOrNull()?.message ?: "Request failed"}"
                            } finally { if(generation==reportGeneration) isAnalyzing=false }
                        }
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ProtocolButton(
                    title = "INCONSISTENCY CHECK",
                    sub = "Sensor vs statement audit",
                    icon = Icons.Default.FactCheck,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val inc = selectedIncident ?: return@ProtocolButton
                        activeReportTitle = "Witness & Statement Inconsistency Analysis"
                        isAnalyzing = true
                        val token = fingerprint
                        val savedChunks = chunks; val savedBookmarks = bookmarks
                        reportJob?.cancel();val generation=++reportGeneration
                        reportJob = scope.launch {
                            try {
                            val res = analyst.analyzeIncident(inc, savedBookmarks, savedChunks, ForensicAnalysisType.INCONSISTENCY_CHECK)
                            if (token != currentFingerprint) return@launch
                            analysisResultText = res.getOrNull()?.content ?: "Assistant unavailable: ${res.exceptionOrNull()?.message ?: "Request failed"}"
                            } finally { if(generation==reportGeneration) isAnalyzing=false }
                        }
                    }
                )

                ProtocolButton(
                    title = "DEPOSITION QUESTIONS",
                    sub = "Trial preparation cross-exam",
                    icon = Icons.Default.HelpOutline,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val inc = selectedIncident ?: return@ProtocolButton
                        activeReportTitle = "Suggested Deposition & Police Report Questions"
                        isAnalyzing = true
                        val token = fingerprint
                        val savedChunks = chunks; val savedBookmarks = bookmarks
                        reportJob?.cancel();val generation=++reportGeneration
                        reportJob = scope.launch {
                            try {
                            val res = analyst.analyzeIncident(inc, savedBookmarks, savedChunks, ForensicAnalysisType.DEPOSITION_QUESTIONS)
                            if (token != currentFingerprint) return@launch
                            analysisResultText = res.getOrNull()?.content ?: "Assistant unavailable: ${res.exceptionOrNull()?.message ?: "Request failed"}"
                            } finally { if(generation==reportGeneration) isAnalyzing=false }
                        }
                    }
                )
            }
        }

        // Analysis Output Card
        TacticalCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    modifier = Modifier.weight(1f),
                    text = activeReportTitle,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = EmeraldGlow,
                    fontFamily = EviddexMono
                )
                if (isAnalyzing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = CyberCyan,
                        strokeWidth = 2.dp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp)),
                color = Slate850
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    if (analysisResultText.isNotBlank()) {
                        Text(
                            text = analysisResultText,
                            fontSize = 12.sp,
                            color = Color.White,
                            lineHeight = 18.sp,
                            fontFamily = EviddexSans
                        )
                    } else {
                        Text(
                            text = "Choose a report view or ask a question. Uses the configured Cloud AI server (or local record facts if offline).",
                            fontSize = 12.sp,
                            color = Color.Gray,
                            fontFamily = EviddexMono
                        )
                    }
                }
            }
        }

        // Interactive Q&A Input
        TacticalCard {
            Text(
                text = "CASE INVESTIGATION ASSISTANT",
                fontSize = 11.sp,
                fontFamily = EviddexMono,
                color = CyberCyan,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))

            // Chat history if any
            chatHistory.forEach { (q, a) ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    Text(text = "Q: $q", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CyberCyan)
                    Text(text = "A: $a", fontSize = 11.sp, color = Color.White, lineHeight = 16.sp)
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = userCustomQuestion,
                    onValueChange = { userCustomQuestion = it },
                    placeholder = { Text("Ask a question about this record…", fontSize = 11.sp) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_question_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CyberCyan,
                        unfocusedBorderColor = Slate700,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    singleLine = true
                )

                IconButton(
                    onClick = {
                        val q = userCustomQuestion.trim()
                        val inc = selectedIncident ?: return@IconButton
                        if (q.isBlank() || isQuestionLoading) return@IconButton

                        userCustomQuestion = ""
                        isQuestionLoading = true
                        val token = fingerprint
                        val savedChunks = chunks; val savedBookmarks = bookmarks
                        questionJob?.cancel();val generation=++questionGeneration
                        questionJob = scope.launch {
                            try {
                            val answer = analyst.askCustomQuestion(inc, savedBookmarks, savedChunks, q).getOrElse { "Assistant unavailable: ${it.message ?: "Request failed"}" }
                            if (token != currentFingerprint) return@launch
                            chatHistory = chatHistory + (q to answer)
                            } finally { if(generation==questionGeneration) isQuestionLoading=false }
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(com.example.ui.theme.EmeraldVerified)
                        .testTag("ai_ask_button")
                ) {
                    if (isQuestionLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Send,
                            contentDescription = "Send",
                            tint = Color.White
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun ProtocolButton(
    title: String,
    sub: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() },
        color = Slate900,
        border = androidx.compose.foundation.BorderStroke(1.dp, Slate700)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = CyberCyan,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = title,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                fontFamily = EviddexMono,
                maxLines = 1
            )
            Text(
                text = sub,
                fontSize = 9.sp,
                color = Color.Gray,
                maxLines = 1
            )
        }
    }
}
