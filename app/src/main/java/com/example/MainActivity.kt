package com.example

import android.os.Bundle
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.example.service.ForensicRecorderService
import com.example.emergency.EmergencyGesture
import com.example.emergency.EmergencyTileService
import com.example.emergency.VolumeGesture
import com.example.emergency.openEmergencyDialer
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.room.withTransaction
import com.example.stealth.StealthPreferences
import com.example.ui.analyst.AiAnalystScreen
import com.example.ui.components.AppHeader
import com.example.ui.home.HomeScreen
import com.example.ui.call.CallRecorderScreen
import com.example.ui.ledger.LedgerScreen
import com.example.ui.recorder.RecorderScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.stealth.DecoyCalculatorScreen
import com.example.ui.theme.*
import com.example.ui.vault.EvidenceDetailScreen
import com.example.ui.vault.VaultScreen
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableStateFlow

// Names retained for recording and navigation automation.
enum class EviddexScreen(val label: String, val icon: ImageVector) {
    HOME("Home Console", Icons.Default.Home),
    RECORDER("Evidence Recorder", Icons.Default.Mic),
    CALL("Call Documentation", Icons.Default.Phone),
    VAULT("Evidence Vault", Icons.Default.Folder),
    LEDGER("Cryptographic Ledger", Icons.Default.AccountTree),
    ANALYST("Forensic Assistant", Icons.Default.SmartToy),
    SETTINGS("Settings", Icons.Default.Settings)
}

class MainActivity : androidx.fragment.app.FragmentActivity() {
    private enum class EmergencyActivation { VOLUME, TILE }

    private val shortcutRequest = MutableStateFlow<EmergencyActivation?>(null)
    private val volumeGesture = VolumeGesture()
    private var lastGesture = EmergencyGesture.OFF
    private val windowFocused = MutableStateFlow(false)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (hasWindowFocus()) {
            val app = application as EviddexApplication
            val selected = app.emergencySettings.gesture.value
            if (selected != lastGesture) { volumeGesture.reset(); lastGesture = selected }
            val key = when (selected) {
                EmergencyGesture.VOLUME_DOWN -> KeyEvent.KEYCODE_VOLUME_DOWN
                EmergencyGesture.VOLUME_UP -> KeyEvent.KEYCODE_VOLUME_UP
                else -> KeyEvent.KEYCODE_UNKNOWN
            }
            if (key != KeyEvent.KEYCODE_UNKNOWN && keyCode == key && event.repeatCount == 0 &&
                app.vaultAccess.session.value == com.example.security.VaultSession.REAL && volumeGesture.press(event.eventTime)) {
                shortcutRequest.value = EmergencyActivation.VOLUME
                return true
            }
            if (keyCode != key) volumeGesture.reset()
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        windowFocused.value = hasFocus
        if (!hasFocus) volumeGesture.reset()
    }

    private fun acceptEmergencyTile(intent: Intent?) {
        if (intent?.action == EmergencyTileService.ACTION_CAPTURE &&
            intent.component?.className == EmergencyTileService.SHORTCUT_ACTIVITY) {
            intent.action = null
            shortcutRequest.value = EmergencyActivation.TILE
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        acceptEmergencyTile(intent)
    }

    private val transcriptPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) { (application as EviddexApplication).transcriptExports.let { it.destination(uri); if ((application as EviddexApplication).vaultAccess.session.value == com.example.security.VaultSession.REAL) it.resume() } }
    }
    fun saveTranscript(script: String, name: String) {
        lifecycleScope.launch {
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { (application as EviddexApplication).transcriptExports.prepare(script,name) }
                transcriptPicker.launch(name)
            } catch(e: Exception) { android.widget.Toast.makeText(this@MainActivity,e.message,android.widget.Toast.LENGTH_LONG).show() }
        }
    }
    override fun onStop() {
        (application as EviddexApplication).vaultAccess.lock()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        (application as EviddexApplication).locationReminders.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) acceptEmergencyTile(intent)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val app = applicationContext as EviddexApplication
        val prefs = StealthPreferences(this)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            EviddexTheme {
                val storageState by app.storageState.collectAsState()
                if (storageState != null) {
                    Text(storageState!!, Modifier.fillMaxSize().padding(32.dp))
                    return@EviddexTheme
                }
                val access = remember(app) { app.vaultAccess }
                val session by access.session.collectAsState()
                var currentTab by rememberSaveable { mutableStateOf(EviddexScreen.HOME) }
                var detailId by rememberSaveable { mutableStateOf<String?>(null) }
                var analystId by rememberSaveable { mutableStateOf<String?>(null) }
                var calculator by rememberSaveable { mutableStateOf(prefs.isStealthModeEnabled) }
                val decoy = session == com.example.security.VaultSession.DECOY
                val vaultLocked = session == com.example.security.VaultSession.LOCKED
                var unlockPrompt by remember { mutableStateOf(false) }
                var pin by remember { mutableStateOf("") }
                var pinError by remember { mutableStateOf(false) }
                var assistantOpen by rememberSaveable { mutableStateOf(false) }
                // The shell only needs phase changes; audio levels and elapsed time belong in the recorder.
                val recorderPhase by remember(app) {
                    app.recorderEngine.status.map { it.isRecording to it.isFinalizing }.distinctUntilChanged()
                }.collectAsState(initial = false to false)

                fun navigate(screen: EviddexScreen) {
                    detailId = null
                    currentTab = screen
                    if (screen == EviddexScreen.VAULT && vaultLocked) unlockPrompt = true
                }
                var requestedMediaType by rememberSaveable { mutableStateOf("AUDIO") }
                var requestedCaptureId by rememberSaveable { mutableStateOf<String?>(null) }
                var requestedEmergency by rememberSaveable { mutableStateOf(false) }
                val captureRequests = remember { com.example.service.CaptureRequests.get(this@MainActivity) }
                val captureReceipts by captureRequests.statuses.collectAsState()
                fun beginQuickAudio() {
                    val rid = requestedCaptureId ?: return
                    if (captureRequests.statuses.value[rid]?.state != com.example.service.CaptureRequestState.REQUESTED) return
                    navigate(EviddexScreen.RECORDER)
                    val intent = Intent(this@MainActivity, ForensicRecorderService::class.java).apply {
                        action = ForensicRecorderService.ACTION_START
                        putExtra("mediaType", requestedMediaType)
                        putExtra(ForensicRecorderService.EXTRA_CAPTURE_REQUEST_ID, rid)
                        putExtra(ForensicRecorderService.EXTRA_EMERGENCY, requestedEmergency)
                    }
                    try { if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent) }
                    catch (e: Exception) { captureRequests.update(rid, com.example.service.CaptureRequestState.FAILED, "Capture could not start: ${e.message}. Existing evidence retained.") }
                }
                val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED && (requestedMediaType != "VIDEO" || ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)) beginQuickAudio()
                    else requestedCaptureId?.let { captureRequests.update(it, com.example.service.CaptureRequestState.FAILED, "Camera and microphone permissions were declined. No recording started; existing evidence retained.") }
                }
                fun quickCapture(mediaType: String = "AUDIO", emergency: Boolean = false) {
                    val active = app.recorderEngine.status.value
                    if (emergency && (active.isRecording || active.isFinalizing || active.shutdownUnresolved) && !active.isEmergency) {
                        android.widget.Toast.makeText(this@MainActivity, "Finish the current recording before starting Emergency Mode.", android.widget.Toast.LENGTH_LONG).show()
                    }
                    if ((active.isRecording || active.isFinalizing) && active.callCapture != null) {
                        navigate(EviddexScreen.CALL)
                        return
                    }
                    if (requestedCaptureId?.let { captureRequests.statuses.value[it]?.isActive } == true) return
                    requestedMediaType = mediaType
                    navigate(EviddexScreen.RECORDER)
                    if (!active.isRecording && !active.isFinalizing && !active.shutdownUnresolved) {
                        requestedEmergency = emergency
                        requestedCaptureId = captureRequests.request()
                        if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED && (mediaType != "VIDEO" || ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)) beginQuickAudio()
                        else {
                            val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
                            if (mediaType == "VIDEO") permissions.add(Manifest.permission.CAMERA)
                            if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
                            audioPermission.launch(permissions.toTypedArray())
                        }
                    }
                }
                val activation by shortcutRequest.collectAsState()
                LaunchedEffect(activation) {
                    val source = activation ?: return@LaunchedEffect
                    lifecycle.withResumed<Unit> {
                        shortcutRequest.value = null
                        when (source) {
                            EmergencyActivation.VOLUME -> if (!calculator && !vaultLocked && !decoy) quickCapture("VIDEO", emergency = true)
                            EmergencyActivation.TILE -> if (access.configured && !access.requiresPinUpgrade && !decoy &&
                                app.emergencySettings.gesture.value == EmergencyGesture.QUICK_SETTINGS) quickCapture("VIDEO", emergency = true)
                        }
                    }
                }
                val dialerRequest by remember(app) {
                    app.recorderEngine.status.map { status -> status.incidentId.takeIf {
                        status.emergencyPhraseElapsedMs != null && status.isRecording && !status.isFinalizing
                    } }.distinctUntilChanged()
                }.collectAsState(initial = null)
                val focused by windowFocused.collectAsState()
                val locationAccount by app.locationReminders.account.collectAsState()
                val locationIssue by app.locationReminders.issue.collectAsState()
                var locationPromptAccount by rememberSaveable { mutableStateOf<String?>(null) }
                val locationPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                    app.locationReminders.refresh()
                }
                val readyForLocationCheck = focused && !calculator && !vaultLocked && !decoy &&
                    activation == null && !recorderPhase.first && !recorderPhase.second
                LaunchedEffect(locationAccount, readyForLocationCheck) {
                    if (locationAccount == null) locationPromptAccount = null
                    else if (readyForLocationCheck && locationPromptAccount != locationAccount) lifecycle.withResumed<Unit> {
                        locationPromptAccount = locationAccount
                        val missing = app.locationReminders.missingPermissions()
                        if (missing.isNotEmpty()) locationPermissions.launch(missing)
                    }
                }
                LaunchedEffect(dialerRequest, focused) {
                    val id = dialerRequest ?: return@LaunchedEffect
                    if (focused && !decoy) lifecycle.withResumed<Unit> {
                        if (hasWindowFocus() && app.recorderEngine.claimEmergencyDialer(id, SystemClock.elapsedRealtime())) {
                            openEmergencyDialer(this@MainActivity)
                        }
                    }
                }
                if (calculator && access.configured && !access.requiresPinUpgrade) {
                    DecoyCalculatorScreen(
                        onUnlockRealVault = { calculator = false; navigate(EviddexScreen.VAULT) },
                        onUnlockDecoyVault = { calculator = false; navigate(EviddexScreen.VAULT) }
                    )
                } else if (vaultLocked || access.requiresPinUpgrade && !decoy) {
                    val receipt = requestedCaptureId?.let { captureReceipts[it] }
                    if (requestedEmergency && receipt != null) {
                        Column(Modifier.fillMaxSize().systemBarsPadding()) {
                            Text(receipt.message, Modifier.padding(16.dp), color = AmberAlert)
                            Box(Modifier.weight(1f)) { com.example.security.VaultUnlockPanel(access) }
                        }
                    } else com.example.security.VaultUnlockPanel(access)
                } else if (decoy) {
                    BackHandler { access.lock(); calculator = true }
                    androidx.compose.runtime.key(session) {
                        VaultScreen(onSelectIncident = {}, isDecoyMode = true,
                            onLockVault = { access.lock(); calculator = true }, onAnalyzeIncident = {})
                    }
                } else {
                    Scaffold(
                        containerColor = Slate950,
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        topBar = {
                            Column {
                                AppHeader(currentTab, recorderPhase.first, decoy, ::navigate, { quickCapture() },
                                    { assistantOpen = true }, { assistantOpen = false; detailId = null; access.lock(); calculator = true })
                                val issue = locationIssue
                                if (issue != null && !recorderPhase.first && !recorderPhase.second) {
                                    Column(Modifier.fillMaxWidth().background(Slate900).padding(horizontal = 16.dp, vertical = 6.dp)) {
                                        Text(issue.message, color = AmberAlert, style = MaterialTheme.typography.bodySmall)
                                        TextButton(onClick = {
                                            runCatching { startActivity(issue.settingsIntent(this@MainActivity)) }
                                                .onFailure { android.widget.Toast.makeText(this@MainActivity, "Open your phone’s location settings.", android.widget.Toast.LENGTH_SHORT).show() }
                                        }) { Text(issue.settingsLabel) }
                                    }
                                }
                            }
                        },
                        floatingActionButton = {
                            if (!decoy && currentTab != EviddexScreen.ANALYST && currentTab != EviddexScreen.RECORDER && currentTab != EviddexScreen.CALL) {
                                FloatingActionButton(onClick = { assistantOpen = true }, containerColor = EmeraldVerified,
                                    contentColor = Color.White, shape = androidx.compose.foundation.shape.CircleShape, modifier = Modifier.testTag("floating_assistant")) {
                                    Icon(Icons.Default.SmartToy, "Open Forensic Assistant")
                                }
                            }
                        }
                    ) { padding ->
                        Box(Modifier.fillMaxSize().padding(padding).navigationBarsPadding().imePadding()) {
                            if (detailId != null) {
                                BackHandler { detailId = null }
                                if(detailId!!.startsWith("import:")) com.example.ui.vault.ImportedEvidenceDetail(detailId!!,{detailId=null})
                                else EvidenceDetailScreen(detailId!!, { detailId = null }, { id -> analystId = id; assistantOpen = true })
                            } else {
                                if (currentTab != EviddexScreen.HOME) BackHandler { if (decoy) calculator = true else navigate(EviddexScreen.HOME) }
                                when (currentTab) {
                                    EviddexScreen.HOME -> HomeScreen({ quickCapture() }, { quickCapture("VIDEO") },
                                        { navigate(EviddexScreen.VAULT) }, { navigate(EviddexScreen.LEDGER) }, { navigate(EviddexScreen.CALL) },
                                        onEmergencyCapture = { quickCapture("VIDEO", emergency = true) })
                                    EviddexScreen.RECORDER -> RecorderScreen(
                                        onNavigateToVault = { id -> currentTab = EviddexScreen.VAULT; detailId = id }
                                    )
                                    EviddexScreen.CALL -> CallRecorderScreen(
                                        onNavigateToVault = { id -> currentTab = EviddexScreen.VAULT; detailId = id }
                                    )
                                    EviddexScreen.VAULT -> VaultScreen(
                                        onSelectIncident = { detailId = it }, isDecoyMode = false,
                                        onLockVault = { assistantOpen = false; detailId = null; analystId = null; access.lock() },
                                        onAnalyzeIncident = { analystId = it; assistantOpen = true }
                                    )
                                    EviddexScreen.LEDGER -> LedgerScreen()
                                    EviddexScreen.ANALYST -> AiAnalystScreen(initialIncidentId = analystId)
                                    EviddexScreen.SETTINGS -> SettingsScreen(onTriggerCalculatorDisguise = { access.lock(); calculator = true })
                                }
                            }
                        }
                    }
                    if (assistantOpen && !decoy) Dialog(onDismissRequest = { assistantOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                        Surface(Modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth().fillMaxHeight(.88f).imePadding(),
                            shape = RoundedCornerShape(20.dp), color = Slate900) {
                            Column {
                                Row(Modifier.fillMaxWidth().background(Slate950).padding(start = 16.dp), horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Text("Forensic Assistant", style = MaterialTheme.typography.titleMedium)
                                    IconButton(onClick = { assistantOpen = false }, modifier = Modifier.testTag("close_assistant")) { Icon(Icons.Default.Close, "Close assistant") }
                                }
                                Box(Modifier.weight(1f)) { AiAnalystScreen(initialIncidentId = analystId) }
                            }
                        }
                    }
                }
            }
        }
    }
}
