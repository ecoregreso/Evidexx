package com.example.ui.vault

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.*
import com.example.ui.components.TacticalCard
import com.example.ui.theme.*

private data class LogEntry(val offset: Long, val kind: String, val heading: String, val body: String, val seek: Long = offset)

@Composable
fun EvidenceActivityLog(incident: Incident, chunks: List<EvidenceChunk>, bookmarks: List<IncidentBookmark>, seek: (Long) -> Unit) {
    val speech = remember(incident.transcript) { parseTranscript(incident.transcript) }
    val entries = remember(speech, chunks, bookmarks, incident.isSealed) {
        val lines = speech.map { LogEntry(it.offsetMs, "Speech", "${it.speaker} · ${speechLanguageName(it.language)}", it.text) }.toMutableList()
        bookmarks.forEach { lines.add(LogEntry(it.elapsedDurationMs, "Bookmarks", it.tag, it.notes.ifBlank { "Bookmarked moment" })) }
        var offset = 0L
        chunks.forEach { chunk ->
            val start = offset; offset += chunk.durationMs
            lines.add(LogEntry(offset, "Media", "Segment ${chunk.chunkIndex + 1} saved", "${evidenceDuration(chunk.durationMs)} · ${evidenceSize(chunk.byteLength)} · ${if (incident.mediaType == "VIDEO") "Video + audio" else "Audio"}", start))
        }
        if (incident.isSealed) lines.add(LogEntry(incident.durationMs, "Seal", "End of sealed media", "This is the media end offset, not the time of sealing. Media, script and bookmarks are bound to the stored seal. Use Verify Integrity to check them."))
        lines.sortedBy { it.offset }
    }
    var query by rememberSaveable(incident.id) { mutableStateOf("") }
    var filter by rememberSaveable(incident.id) { mutableStateOf("All") }
    var limit by remember(incident.id, query, filter) { mutableIntStateOf(25) }
    val filtered = entries.filter { (filter == "All" || it.kind == filter) && (it.heading + " " + it.body).contains(query, true) }
    TacticalCard {
        Text("EVIDENCE ACTIVITY LOG", color = CyberCyan, fontFamily = EviddexMono, fontSize = 12.sp)
        Text("${speech.size} speech entries · ${bookmarks.size} bookmarks · ${chunks.size} saved media segments", color = Slate400, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp).testTag("evidence_log_summary"))
        Text("Tap an entry to play that moment. Speaker and language labels are estimates. This timeline is reconstructed from the record; it is not an independent custody log.", color = Slate400, fontSize = 11.sp)
        OutlinedTextField(query, { query = it }, placeholder = { Text("Search words, speakers, bookmarks…", fontSize = 12.sp) }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("evidence_log_search"))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("All", "Speech", "Bookmarks", "Media", "Seal").forEach { kind ->
                FilterChip(filter == kind, { filter = kind }, label = { Text(kind, fontSize = 11.sp) }, modifier = Modifier.testTag("evidence_log_filter_${kind.lowercase()}"))
            }
        }
        if (speech.isEmpty() && query.isBlank() && filter in listOf("All", "Speech")) {
            Text("No structured speech entries have been saved. Media can still be present. Check the complete script below and the microphone input if speech was expected.", color = AmberAlert, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
        }
        if (filtered.isEmpty()) Text("No matching log entries.", color = Slate400, modifier = Modifier.padding(vertical = 8.dp))
        filtered.take(limit).forEachIndexed { index, entry ->
            Column(Modifier.fillMaxWidth().clickable(enabled = chunks.isNotEmpty()) { seek(entry.seek) }.padding(vertical = 12.dp).testTag("evidence_log_entry_$index")) {
                Text("+${evidenceDuration(entry.offset)} · ${entry.kind.uppercase()}", color = CyberCyan, fontFamily = EviddexMono, fontSize = 10.sp)
                Text(entry.heading, color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
                Text(entry.body, color = Slate400, fontSize = 12.sp, lineHeight = 18.sp)
            }
            HorizontalDivider(color = Slate800)
        }
        if (filtered.size > limit) TextButton({ limit += 25 }) { Text("Show more (${filtered.size - limit} remaining)") }
    }
}
