package com.example.ui.call

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.CallCaptureMetadata
import com.example.ui.components.TacticalCard
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.EviddexMono
import com.example.ui.theme.Slate400
import java.text.DateFormat
import java.util.Date

/** The stored affirmation describes user input, rather than verified consent or telephone identity. */
@Composable
fun CallCaptureDetails(metadata: CallCaptureMetadata, modifier: Modifier = Modifier) {
    TacticalCard(modifier = modifier.testTag("call_capture_details"), borderColor = CyberCyan.copy(alpha = .5f)) {
        Text("SAVED CALL CONTEXT", color = CyberCyan, fontFamily = EviddexMono, fontSize = 12.sp)
        Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Source: microphone / speakerphone sound", color = Slate400, fontSize = 12.sp)
            Text("Caller name: ${metadata.callerName.ifBlank { "Not provided" }}", color = Slate400, fontSize = 12.sp)
            Text("Caller number: ${metadata.callerNumber.ifBlank { "Not provided" }}", color = Slate400, fontSize = 12.sp)
            Text("Direction: ${metadata.direction.name.lowercase().replaceFirstChar { it.titlecase() }} · user provided",
                color = Slate400, fontSize = 12.sp)
            Text("Consent: user affirmation recorded; consent and participant identity are unverified.",
                color = Slate400, fontSize = 12.sp)
            if (metadata.consentAffirmedAtMs > 0) Text(
                "Affirmed: ${DateFormat.getDateTimeInstance().format(Date(metadata.consentAffirmedAtMs))}",
                color = Slate400, fontSize = 12.sp)
            Text("Audible notice: ${if (metadata.noticeRequested) "requested" else "not requested"}. Remote audibility is unverified.",
                color = Slate400, fontSize = 12.sp)
        }
    }
}
