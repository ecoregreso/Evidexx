package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.EviddexScreen
import com.example.R
import com.example.ui.theme.*

/** The desktop wordmark menu, sized for native touch targets. */
@Composable
fun AppHeader(
    currentScreen: EviddexScreen,
    recording: Boolean,
    decoy: Boolean,
    onNavigate: (EviddexScreen) -> Unit,
    onQuickRecord: () -> Unit,
    onAssistant: () -> Unit,
    onCalculator: () -> Unit
) {
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 840
    var expanded by remember { mutableStateOf(false) }
    Surface(color = Slate950, border = BorderStroke(1.dp, Slate800)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box {
                OutlinedButton(
                    onClick = { expanded = true },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Slate800),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = Slate900),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier.height(44.dp).testTag("navigation_menu")
                ) {
                    Image(painterResource(R.drawable.eviddex_logo), "EVIDDEX", Modifier.width(106.dp).height(28.dp))
                    Icon(Icons.Default.ExpandMore, "Open navigation", tint = Slate400, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded, { expanded = false }, Modifier.widthIn(min = 260.dp).background(Slate900)) {
                    Text("APPLICATION VIEWS", Modifier.padding(16.dp), fontFamily = EviddexMono, fontSize = 10.sp, color = Slate400)
                    val screens = if (decoy) listOf(EviddexScreen.VAULT) else EviddexScreen.entries
                    screens.forEach { screen ->
                        DropdownMenuItem(
                            text = { Text(screen.label, color = if (screen == currentScreen) Color.White else Slate400) },
                            leadingIcon = { Icon(screen.icon, null, tint = CyberCyan) },
                            trailingIcon = { if (screen == EviddexScreen.RECORDER && recording) BlinkingDot() },
                            onClick = { expanded = false; onNavigate(screen) },
                            modifier = Modifier.testTag("nav_tab_${screen.name.lowercase()}")
                        )
                    }
                    HorizontalDivider(color = Slate800)
                    DropdownMenuItem(
                        text = { Text("Calculator disguise") },
                        leadingIcon = { Icon(Icons.Default.Calculate, null, tint = Slate400) },
                        onClick = { expanded = false; onCalculator() },
                        modifier = Modifier.testTag("calculator_shortcut")
                    )
                    if (!decoy) Text("LOCAL STORAGE · REVIEW SYNC STATUS IN VAULT", Modifier.padding(16.dp), color = Slate400, fontFamily = EviddexMono, fontSize = 9.sp)
                }
            }
            if (wide && !decoy) {
                Surface(color = Slate900, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, Slate800)) {
                    Row(Modifier.padding(4.dp)) {
                        listOf(EviddexScreen.HOME, EviddexScreen.RECORDER, EviddexScreen.CALL, EviddexScreen.VAULT, EviddexScreen.LEDGER).forEach { screen ->
                            TextButton(onClick = { onNavigate(screen) },
                                colors = ButtonDefaults.textButtonColors(containerColor = if (screen == currentScreen) Slate800 else Color.Transparent),
                                shape = RoundedCornerShape(8.dp), modifier = Modifier.testTag("desktop_tab_${screen.name.lowercase()}")) {
                                Icon(screen.icon, null, tint = if (screen == currentScreen) CyberCyan else Slate400, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(when (screen) { EviddexScreen.HOME -> "Home"; EviddexScreen.RECORDER -> "Recorder"; EviddexScreen.CALL -> "Calls"; EviddexScreen.VAULT -> "Vault"; else -> "Ledger" }, color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!decoy) {
                    IconButton(onClick = onQuickRecord, modifier = Modifier.testTag("quick_record")) {
                        Icon(if (recording) Icons.Default.FiberManualRecord else Icons.Default.Mic,
                            if (recording) "Open active recording" else "Quick audio recording",
                            tint = if (recording) CrimsonTamper else CyberCyan)
                    }
                    IconButton(onClick = onAssistant, modifier = Modifier.testTag("assistant_shortcut")) {
                        Icon(Icons.Default.SmartToy, "Open Forensic Assistant", tint = CyberCyan)
                    }
                }
                IconButton(onClick = onCalculator) { Icon(Icons.Default.Calculate, "Calculator disguise", tint = Slate400) }
            }
        }
    }
}

@Composable
fun PageHeading(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Column(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, tint = CyberCyan, modifier = Modifier.size(24.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White, modifier = Modifier.weight(1f))
        }
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Slate400)
        HorizontalDivider(Modifier.padding(top = 8.dp), color = Slate800)
    }
}
