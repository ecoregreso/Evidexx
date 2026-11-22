package com.example.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun PrivacyPanel() {
    val context=LocalContext.current
    var message by remember { mutableStateOf("") }
    fun contact(deletion:Boolean) {
        val account=com.example.cloud.EvidenceCloudBackup.auth(context).currentUser
        val subject=if(deletion) "EVIDDEX cloud account deletion request" else "EVIDDEX support request"
        val body=if(deletion) "Please contact me to verify my identity and process deletion of my EVIDDEX cloud account and cloud evidence. This request does not authorize deleting recordings on my device.\nAccount email: ${account?.email ?: "Please enter your account email"}\nAccount ID: ${account?.uid ?: "Not signed in"}\n\nPlease confirm what will be deleted and when deletion is complete." else "Please describe the issue. Do not attach private evidence unless you intend to share it."
        try {
            context.startActivity(Intent(Intent.ACTION_SENDTO,Uri.parse("mailto:ecoregreso@gmail.com?subject=${Uri.encode(subject)}&body=${Uri.encode(body)}")))
            message="An email draft was opened. Nothing has been deleted."
        } catch(_:Exception) { message="Email ecoregreso@gmail.com. No email app is configured; nothing has been sent or deleted." }
    }
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("Privacy, data and support",style=MaterialTheme.typography.titleMedium)
        Text("Completed recordings and saved transcripts are encrypted in this app's private storage using a device-bound key. The current capture segment is protected after it closes; interrupted files are retained for recovery. The PIN controls access to the app; active recording continues while the vault is locked. Uninstalling or clearing app data removes local evidence and keys. Export or verify cloud backup before changing devices.")
        Text("Speech recognition and estimated speaker labels run on this device. Optional location and motion readings may be missing or inaccurate. When you use the Forensic Assistant, selected transcript and case text are sent to your configured EVIDDEX Cloud AI server (adjustable in Settings) for analysis.")
        Text("Signing in enables ongoing cloud backup to your Firebase account. Cloud evidence is protected by account access rules but is readable by the cloud provider; it is not end-to-end encrypted. Exported ZIPs, PDFs and scripts are readable by recipients you share them with. Shared ZIP/PDF cache copies are cleaned after 24 hours on the next launch. Pending script exports stay protected until completed or cancelled.")
        Text("Local recordings remain until app data is removed. Cloud copies remain until deletion is processed. Sign-out does not delete evidence. Account/cloud deletion requests are handled by support after identity verification; the app does not claim deletion is complete when you open or send a request.")
        Text("Support and deletion contact: ecoregreso@gmail.com")
        OutlinedButton(onClick={contact(false)}) { Text("Contact support") }
        OutlinedButton(onClick={contact(true)}) { Text("Request cloud/account deletion") }
        if(message.isNotBlank()) Text(message,style=MaterialTheme.typography.bodySmall)
    }
}
