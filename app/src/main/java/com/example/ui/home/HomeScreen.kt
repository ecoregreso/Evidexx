package com.example.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.EviddexApplication
import com.example.R
import com.example.ui.theme.*

@Composable
fun HomeScreen(onAudioCapture: () -> Unit, onVideoCapture: () -> Unit, onOpenVault: () -> Unit, onOpenLedger: () -> Unit,
    onCallCapture: () -> Unit = {}) {
    val app = LocalContext.current.applicationContext as EviddexApplication
    val incidents by app.database.evidenceDao().getAllIncidents().collectAsState(emptyList())
    val blocks by app.database.evidenceDao().getAllLedgerBlocks().collectAsState(emptyList())
    Box(Modifier.fillMaxSize()) {
        Image(painterResource(R.drawable.eviddex_background), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Slate950.copy(alpha = .15f)))
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 600.dp
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (wide) 32.dp else 20.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                Image(painterResource(R.drawable.eviddex_logo), "EVIDDEX", Modifier.widthIn(max = 320.dp).fillMaxWidth().height(88.dp))
                Text("Professional grade incident documentation for civilians", color = Slate400,
                    style = MaterialTheme.typography.bodyLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.widthIn(max = 520.dp))
                if (wide) {
                    Row(Modifier.widthIn(max = 720.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        CaptureCard("Record Video Evidence", "VIDEO & AMBIENT SOUND", "Record camera video with microphone audio, offline speech transcription, and a local integrity seal.",
                            "START VIDEO & AUDIO →", Icons.Default.Videocam, CrimsonTamper, Modifier.weight(1f), "home_video_capture", onVideoCapture)
                        CaptureCard("Record Audio Only", "VERBATIM SPEECH", "Capture microphone audio with offline speech logs, bookmarks, and a local integrity seal.",
                            "INITIATE TRANSCRIBER →", Icons.Default.Mic, CyberCyan, Modifier.weight(1f), "home_audio_capture", onAudioCapture)
                    }
                } else {
                    CaptureCard("Record Video Evidence", "VIDEO & AMBIENT SOUND", "Record camera video with microphone audio, offline speech transcription, and a local integrity seal.",
                        "START VIDEO & AUDIO →", Icons.Default.Videocam, CrimsonTamper, Modifier, "home_video_capture", onVideoCapture)
                    CaptureCard("Record Audio Only", "VERBATIM SPEECH", "Capture microphone audio with offline speech logs, bookmarks, and a local integrity seal.",
                        "INITIATE TRANSCRIBER →", Icons.Default.Mic, CyberCyan, Modifier, "home_audio_capture", onAudioCapture)
                }
                Surface(onClick = onCallCapture, shape = RoundedCornerShape(16.dp), color = Slate900,
                    border = BorderStroke(1.dp, CyberCyan.copy(alpha = .4f)),
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().testTag("home_call_capture")) {
                    Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Phone, null, tint = CyberCyan, modifier = Modifier.size(28.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Document a Call", color = Color.White, fontWeight = FontWeight.Bold)
                            Text("Manually capture microphone or speakerphone sound with caller details, speech logs, bookmarks, and a local seal. Both sides may not be audible.",
                                color = Slate400, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                        Icon(Icons.Default.ChevronRight, "Open call documentation", tint = CyberCyan)
                    }
                }
                Surface(shape = RoundedCornerShape(16.dp), color = Slate900, border = BorderStroke(1.dp, Slate800),
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Your evidence workspace", fontWeight = FontWeight.Bold, color = Color.White)
                        Text("${incidents.count { it.isSealed }} sealed records · ${blocks.size} ledger blocks", color = Slate400, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = onOpenVault, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).testTag("home_open_vault")) { Text("Open Vault", fontSize = 12.sp) }
                            OutlinedButton(onClick = onOpenLedger, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).testTag("home_open_ledger")) { Text("View Ledger", fontSize = 12.sp) }
                        }
                    }
                }
                Text("SYSTEM: LOCAL STORAGE · SHA-256 SEALS", color = Slate400, fontFamily = EviddexMono, fontSize = 10.sp)
                Spacer(Modifier.height(64.dp))
            }
        }
    }

}

@Composable
private fun CaptureCard(title: String, badge: String, description: String, action: String, icon: ImageVector,
    accent: Color, modifier: Modifier, tag: String, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier.widthIn(max = 340.dp).fillMaxWidth().height(300.dp).testTag(tag),
        shape = RoundedCornerShape(16.dp), color = Slate900, border = BorderStroke(1.dp, accent.copy(alpha = .4f))) {
        Column(Modifier.background(Brush.linearGradient(listOf(Slate800, Slate900, Slate950))).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
            Surface(shape = RoundedCornerShape(50), color = Slate950, border = BorderStroke(1.dp, Slate800)) {
                Text(badge, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = Slate400, fontFamily = EviddexMono, fontSize = 10.sp)
            }
            Icon(icon, null, tint = accent, modifier = Modifier.size(40.dp))
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            Text(description, color = Slate400, fontSize = 12.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text(action, color = accent, fontSize = 10.sp, fontFamily = EviddexMono, fontWeight = FontWeight.Bold)
        }
    }
}
