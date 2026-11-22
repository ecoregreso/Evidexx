package com.example.ui.components

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Displays the Room-backed script, including every saved line, during and after capture. */
@Composable
fun TranscriptScriptCard(script: String, fileName: String, status: String, live: Boolean = false) {
    val context = LocalContext.current
    val app = context.applicationContext as com.example.EviddexApplication
    val exportFeedback by app.transcriptExports.feedback.collectAsState()
    val scroll = rememberScrollState()
    var previousMax by remember { mutableIntStateOf(0) }
    LaunchedEffect(script) {
        // Follow new lines only when already at the bottom; allow reading earlier speech.
        val wasAtBottom = previousMax - scroll.value < 80
        withFrameNanos { }
        if (wasAtBottom) scroll.scrollTo(scroll.maxValue)
        previousMax = scroll.maxValue
    }
    TacticalCard(borderColor = CyberCyan.copy(alpha = .5f)) {
        Text(if (live) "LIVE TRANSCRIPT SCRIPT" else "TRANSCRIPT SCRIPT", color = CyberCyan, fontFamily = EviddexMono, fontSize = 12.sp)
        Text(status, color = Slate400, fontSize = 11.sp, modifier = Modifier.padding(vertical = 8.dp).testTag("transcript_status"))
        SelectionContainer {
            Text(
                script.ifBlank { "Waiting for speech. English and Spanish are detected automatically." },
                color = androidx.compose.ui.graphics.Color.LightGray, fontFamily = EviddexMono,
                fontSize = 12.sp, lineHeight = 19.sp,
                modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 260.dp)
                    .verticalScroll(scroll).testTag("transcript_script")
            )
        }
        Text(exportFeedback, color = Slate400, fontSize = 11.sp, modifier = Modifier.testTag("transcript_export_feedback"))
        OutlinedButton(onClick = {
            var host: android.content.Context? = context
            while (host is android.content.ContextWrapper && host !is com.example.MainActivity) host = host.baseContext
            (host as? com.example.MainActivity)?.saveTranscript(script,fileName)
        }, enabled = script.isNotBlank(), modifier = Modifier.testTag("save_transcript_script")) { Text("Save script (.txt)") }
        val scope = rememberCoroutineScope()
        OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { app.transcriptExports.cancel() } }, modifier = Modifier.testTag("cancel_transcript_export")) { Text("Cancel pending script export") }

    }
}
