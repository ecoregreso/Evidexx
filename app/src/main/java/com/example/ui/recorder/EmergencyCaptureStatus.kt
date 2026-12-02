package com.example.ui.recorder

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.SharedPreferences
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.EviddexApplication
import com.example.cloud.EvidenceCloudBackup
import com.example.data.model.TelemetryData
import com.example.emergency.EmergencyProfile
import com.example.emergency.dispatchMessage
import com.example.emergency.emergencyLocation
import com.example.emergency.openEmergencyDialer
import com.example.recorder.RecordingStatus
import com.example.ui.components.TacticalCard
import com.example.ui.theme.AmberAlert

@Composable
internal fun EmergencyCaptureStatus(status: RecordingStatus, telemetry: TelemetryData) {
    val context = LocalContext.current
    val app = context.applicationContext as EviddexApplication
    val prefs = remember(app) { EvidenceCloudBackup.preferences(app) }
    val key = "message:${status.incidentId}"
    var cloudMessage by remember(key) { mutableStateOf(prefs.getString(key, null)) }
    DisposableEffect(prefs, key) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == key) cloudMessage = prefs.getString(key, null)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        cloudMessage = prefs.getString(key, null)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val profile = remember(status.incidentId) { runCatching { app.emergencySettings.profile() }.getOrDefault(EmergencyProfile()) }
    fun currentMessage(): String {
        val location = emergencyLocation(SystemClock.elapsedRealtime(), telemetry.locationElapsedMs, telemetry.latitude,
            telemetry.longitude, telemetry.accuracyMeters, telemetry.locationMock)
        return dispatchMessage(profile.callerName, location, profile.messageTemplate)
    }

    TacticalCard(borderColor = AmberAlert) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("emergency_status")) {
            Text("Emergency Mode", style = MaterialTheme.typography.titleMedium, color = AmberAlert)
            Text(cloudMessage ?: "Preparing local storage and cloud backup.")
            if (status.emergencyPhraseElapsedMs != null) Text("Trigger heard. Press Call in Phone to connect to 911.", color = AmberAlert)
            Button(onClick = { openEmergencyDialer(context) }, modifier = Modifier.testTag("emergency_open_dialer")) { Text("Open 911 dialer") }
            Text("Message for the dispatcher", style = MaterialTheme.typography.labelLarge)
            Text(currentMessage())
            Button(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return@Button
                val clip = ClipData.newPlainText("Dispatcher message", currentMessage())
                if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
                clipboard.setPrimaryClip(clip)
                Toast.makeText(context, "Message copied", Toast.LENGTH_SHORT).show()
            }) { Text("Copy message") }
        }
    }
}
