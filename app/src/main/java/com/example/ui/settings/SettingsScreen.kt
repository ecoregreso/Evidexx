package com.example.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.example.stealth.StealthPreferences
import com.example.ui.components.BadgeType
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
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onTriggerCalculatorDisguise: () -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember { StealthPreferences(context) }
    val scope = rememberCoroutineScope()
    val analyst = remember(context) { com.example.ai.GeminiForensicAnalyst(context) }

    var isStealthEnabled by remember { mutableStateOf(prefs.isStealthModeEnabled) }
    var isBiometricEnabled by remember { mutableStateOf(prefs.isBiometricEnabled) }

    var jurisdictionText by remember { mutableStateOf(prefs.jurisdiction) }
    var custodianName by remember { mutableStateOf(prefs.custodianName) }
    var serverUrlText by remember { mutableStateOf(prefs.serverUrl) }
    var serverStatusText by remember { mutableStateOf("") }
    var isTestingServer by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Slate950)
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(modifier = Modifier.height(6.dp))

        com.example.ui.components.PageHeading("Settings", "Manage capture preferences and calculator disguise.", Icons.Default.Settings)

        EmergencyModeSettings()

        // Stealth Mode & Duress PIN Card
        TacticalCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "DECOY CALCULATOR DISGUISE",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontFamily = EviddexMono
                    )
                    Text(
                        text = "Launches fully functional calculator overlay on open",
                        fontSize = 10.sp,
                        color = Color.Gray
                    )
                }
                Switch(
                    checked = isStealthEnabled,
                    onCheckedChange = {
                        isStealthEnabled = it
                        prefs.isStealthModeEnabled = it
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = CyberCyan,
                        checkedTrackColor = Slate700
                    )
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            com.example.security.VaultUnlockPanel((context.applicationContext as com.example.EviddexApplication).vaultAccess, changing = true)

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = onTriggerCalculatorDisguise,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Slate800),
                border = androidx.compose.foundation.BorderStroke(1.dp, CyberCyan),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "TEST CALCULATOR DISGUISE NOW",
                    fontSize = 11.sp,
                    color = CyberCyan,
                    fontWeight = FontWeight.Bold,
                    fontFamily = EviddexMono
                )
            }
        }

        // Biometric Security Card
        TacticalCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Fingerprint,
                        contentDescription = null,
                        tint = EmeraldGlow,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "BIOMETRIC PROMPT UNLOCK",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontFamily = EviddexMono
                        )
                        Text(
                            text = "Use a strong enrolled biometric to unlock this device",
                            fontSize = 10.sp,
                            color = Color.Gray
                        )
                    }
                }
                Switch(
                    checked = isBiometricEnabled,
                    enabled = androidx.biometric.BiometricManager.from(context).canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS,
                    onCheckedChange = {
                        isBiometricEnabled = it
                        prefs.isBiometricEnabled = it
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = EmeraldGlow,
                        checkedTrackColor = Slate700
                    )
                )
            }
        }

        // Legal PDF Header Config
        TacticalCard {
            Text(
                text = "COURT DOSSIER METADATA",
                fontSize = 12.sp,
                color = CyberCyan,
                fontWeight = FontWeight.Bold,
                fontFamily = EviddexMono
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = jurisdictionText,
                onValueChange = { jurisdictionText = it; prefs.jurisdiction = it },
                label = { Text("Legal Jurisdiction Header", fontSize = 10.sp) },
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CyberCyan,
                    unfocusedBorderColor = Slate700,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = custodianName,
                onValueChange = { custodianName = it; prefs.custodianName = it },
                label = { Text("Primary Evidence Custodian Title", fontSize = 10.sp) },
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CyberCyan,
                    unfocusedBorderColor = Slate700,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )
        }

        // Cloud AI Server Connection Config
        TacticalCard {
            Text(
                text = "CLOUD AI SERVER CONNECTION",
                fontSize = 12.sp,
                color = CyberCyan,
                fontWeight = FontWeight.Bold,
                fontFamily = EviddexMono
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Backend endpoint for Forensic Assistant reports and Q&A. Local capture, vault storage, and exports continue working offline.",
                fontSize = 10.sp,
                color = Color.LightGray,
                lineHeight = 14.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = serverUrlText,
                onValueChange = {
                    serverUrlText = it
                    prefs.serverUrl = it
                },
                label = { Text("EVIDDEX Cloud AI Server URL", fontSize = 10.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CyberCyan,
                    unfocusedBorderColor = Slate700,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        prefs.serverUrl = serverUrlText
                        isTestingServer = true
                        serverStatusText = "Testing connection..."
                        scope.launch {
                            val res = analyst.checkHealth(serverUrlText)
                            serverStatusText = res.fold(
                                onSuccess = { it },
                                onFailure = { "Connection failed: ${it.message ?: "Unable to reach server"}" }
                            )
                            isTestingServer = false
                        }
                    },
                    enabled = !isTestingServer,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Slate800),
                    border = androidx.compose.foundation.BorderStroke(1.dp, CyberCyan),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = if (isTestingServer) "TESTING..." else "TEST CONNECTION",
                        fontSize = 11.sp,
                        color = CyberCyan,
                        fontWeight = FontWeight.Bold,
                        fontFamily = EviddexMono
                    )
                }
                OutlinedButton(
                    onClick = {
                        serverUrlText = StealthPreferences.DEFAULT_SERVER_URL
                        prefs.serverUrl = StealthPreferences.DEFAULT_SERVER_URL
                        serverStatusText = "Reset to production server URL"
                    },
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Slate700)
                ) {
                    Text(
                        text = "RESET DEFAULT",
                        fontSize = 10.sp,
                        color = Color.LightGray,
                        fontFamily = EviddexMono
                    )
                }
            }
            if (serverStatusText.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = serverStatusText,
                    fontSize = 10.sp,
                    color = if (serverStatusText.startsWith("Connected")) EmeraldGlow else Color.LightGray,
                    fontFamily = EviddexMono
                )
            }
        }

        // Cloud Sync & Verification Status
        TacticalCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDone,
                        contentDescription = null,
                        tint = EmeraldVerified,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Storage & backup",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontFamily = EviddexMono
                        )
                        Text(
                            text = "Local storage on this device",
                            fontSize = 10.sp,
                            color = Color.Gray
                        )
                    }
                }
                val cloudAccount by com.example.cloud.observeCloudAccount()
                StatusBadge(text = if (cloudAccount != null) "CLOUD ENABLED" else "SIGN IN FOR CLOUD", type = BadgeType.CYAN)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Recordings and seals are stored on this device. Sign in below to enable cloud saving during recording and backup of the complete sealed evidence package. Check cloud status in each Vault record.",
                fontSize = 10.sp,
                color = Color.LightGray,
                lineHeight = 15.sp
            )
        }

        TacticalCard { com.example.cloud.CloudAccountPanel() }
        TacticalCard { PrivacyPanel() }

        // Technical Disclosures & Standards
        TacticalCard(backgroundColor = Slate900.copy(alpha = 0.5f)) {
            Text(
                text = "CRYPTOGRAPHIC COMPLIANCE SPECIFICATIONS",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = EmeraldGlow,
                fontFamily = EviddexMono
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "• Integrity: SHA-256 media and metadata seals\n• Device storage: SQLCipher database and AES-GCM protected completed media\n• Cloud: Provider-readable copies under your account; not end-to-end encrypted\n• Exports: Readable files; protect destinations you choose\n• Location: Optional device GPS permission",
                fontSize = 10.sp,
                color = Color.Gray,
                lineHeight = 15.sp,
                fontFamily = EviddexMono
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
