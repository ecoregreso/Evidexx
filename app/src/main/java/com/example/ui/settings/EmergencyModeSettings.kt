package com.example.ui.settings

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.EviddexApplication
import com.example.R
import com.example.emergency.EmergencyGesture
import com.example.emergency.EmergencyProfile
import com.example.emergency.DEFAULT_DISPATCHER_MESSAGE
import com.example.emergency.MAX_DISPATCHER_MESSAGE_LENGTH
import com.example.emergency.dispatchMessage
import com.example.ui.components.TacticalCard

@Composable
internal fun EmergencyModeSettings() {
    val context = LocalContext.current
    val app = context.applicationContext as EviddexApplication
    val settings = app.emergencySettings
    val saved by settings.gesture.collectAsState()
    val profile = remember { runCatching { settings.profile() } }
    var name by rememberSaveable { mutableStateOf(profile.getOrDefault(EmergencyProfile()).callerName) }
    var phrase by rememberSaveable { mutableStateOf(profile.getOrDefault(EmergencyProfile()).phrase) }
    var message by rememberSaveable {
        mutableStateOf(profile.getOrDefault(EmergencyProfile()).messageTemplate.ifBlank { DEFAULT_DISPATCHER_MESSAGE })
    }
    var profileStatus by remember { mutableStateOf(if (profile.isFailure) "Re-enter your emergency profile to restore your settings." else "") }
    var systemStatus by remember { mutableStateOf("") }
    var addTileAfterPermissions by rememberSaveable { mutableStateOf(false) }

    fun addTile() {
        if (Build.VERSION.SDK_INT < 33) {
            systemStatus = "Open Quick Settings, choose Edit, and drag Eviddex Emergency into your active tiles."
            return
        }
        val manager = context.getSystemService(StatusBarManager::class.java)
        if (manager == null) {
            systemStatus = "Open Quick Settings → Edit to add the Eviddex Emergency tile."
            return
        }
        runCatching {
            manager.requestAddTileService(ComponentName(context, com.example.emergency.EmergencyTileService::class.java),
                context.getString(R.string.emergency_capture), Icon.createWithResource(context, R.drawable.ic_emergency),
                ContextCompat.getMainExecutor(context)) { result ->
                systemStatus = when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Eviddex Emergency is in Quick Settings."
                    else -> "Open Quick Settings → Edit to add the Eviddex Emergency tile."
                }
            }
        }.onFailure { systemStatus = "Open Quick Settings → Edit to add the Eviddex Emergency tile." }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        systemStatus = "Camera and microphone permissions are required for capture. Location and notifications enable the corresponding emergency options."
        if (addTileAfterPermissions) { addTileAfterPermissions = false; addTile() }
    }
    fun preparePermissions(thenAddTile: Boolean) {
        val optionalLocation = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        val permissions = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO) + optionalLocation +
            if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
        val missing = permissions.filter { ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        // Android needs both location options in one request when precise location is requested.
        val request = if (Manifest.permission.ACCESS_FINE_LOCATION in missing) (missing + optionalLocation).distinct() else missing
        if (request.isEmpty()) {
            if (thenAddTile) addTile() else systemStatus = "Capture permissions are set."
            return
        }
        addTileAfterPermissions = thenAddTile
        permissionLauncher.launch(request.toTypedArray())
    }

    TacticalCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Emergency Mode", style = MaterialTheme.typography.titleMedium)
            Text("The home card starts capture in one tap after device permissions are granted. Choose a second way to start it.")
            EmergencyGesture.entries.forEach { gesture ->
                Row(Modifier.fillMaxWidth().selectable(selected = saved == gesture, role = Role.RadioButton, onClick = {
                    settings.setGesture(gesture)
                    systemStatus = ""
                    if (gesture == EmergencyGesture.QUICK_SETTINGS) preparePermissions(thenAddTile = true)
                }).testTag("emergency_gesture_${gesture.name}"), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RadioButton(selected = saved == gesture, onClick = null)
                    Text(gesture.label)
                }
            }
            Text("Volume gestures work while the Eviddex console has focus. The Quick Settings tile opens Eviddex; Android may ask you to unlock the phone.")
            Button(onClick = { preparePermissions(thenAddTile = saved == EmergencyGesture.QUICK_SETTINGS) }) {
                Text(if (saved == EmergencyGesture.QUICK_SETTINGS) "Set up Quick Settings tile" else "Prepare capture permissions")
            }
            if (systemStatus.isNotBlank()) Text(systemStatus)

            OutlinedTextField(value = name, onValueChange = { name = it.take(120) },
                label = { Text("Name for the emergency message") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(value = phrase, onValueChange = { phrase = it.take(120) },
                label = { Text("Spoken trigger word or phrase") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Text("Choose an uncommon word or phrase. Recognition starts with Emergency Mode and can be delayed or missed. When the phrase matches, use the phone’s Call button to connect to 911.")
            OutlinedTextField(value = message, onValueChange = { message = it.take(MAX_DISPATCHER_MESSAGE_LENGTH) },
                label = { Text("Dispatcher message") }, modifier = Modifier.fillMaxWidth().testTag("dispatcher_message"),
                minLines = 3, maxLines = 6)
            Text("Use {name} and {location} to place these details. Eviddex adds them automatically if you leave the placeholders out.")
            TextButton(onClick = { message = DEFAULT_DISPATCHER_MESSAGE }) { Text("Reset wording to default") }
            Text("Message preview", style = MaterialTheme.typography.labelLarge)
            Text(dispatchMessage(name, null, message))
            Text("A recent location reading fills in during capture. You can copy the message from Emergency Mode.")
            Button(onClick = {
                profileStatus = runCatching {
                    app.vaultAccess.requireReal()
                    settings.saveProfile(name, phrase, message)
                    "Emergency profile saved."
                }.getOrElse { it.message ?: "Emergency settings could not be saved." }
            }) { Text("Save emergency profile") }
            if (profileStatus.isNotBlank()) Text(profileStatus)
        }
    }
}
