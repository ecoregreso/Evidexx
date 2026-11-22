package com.example

import android.os.Bundle
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.example.service.ForensicRecorderService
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                var requestedCaptureId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
                val captureRequests = remember { com.example.service.CaptureRequests.get(this@MainActivity) }
                fun beginQuickAudio() {
                    val rid = requestedCaptureId ?: return
                    if (captureRequests.statuses.value[rid]?.state != com.example.service.CaptureRequestState.REQUESTED) return
                    navigate(EviddexScreen.RECORDER)
                    val intent = Intent(this@MainActivity, ForensicRecorderService::class.java).apply {
                        action = ForensicRecorderService.ACTION_START
                        putExtra("mediaType", requestedMediaType)
                        putExtra(ForensicRecorderService.EXTRA_CAPTURE_REQUEST_ID, rid)
                    }
                    try { if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent) }
                    catch (e: Exception) { captureRequests.update(rid, com.example.service.CaptureRequestState.FAILED, "Capture could not start: ${e.message}. Existing evidence retained.") }
                }
                val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED && (requestedMediaType != "VIDEO" || ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)) beginQuickAudio()
                    else requestedCaptureId?.let { captureRequests.update(it, com.example.service.CaptureRequestState.FAILED, "Camera and microphone permissions were declined. No recording started; existing evidence retained.") }
                }
                fun quickCapture(mediaType: String = "AUDIO") {
                    val active = app.recorderEngine.status.value
                    if ((active.isRecording || active.isFinalizing) && active.callCapture != null) {
                        navigate(EviddexScreen.CALL)
                        return
                    }
                    if (requestedCaptureId?.let { captureRequests.statuses.value[it]?.isActive } == true) return
                    requestedMediaType = mediaType
                    navigate(EviddexScreen.RECORDER)
                    if (!recorderPhase.first && !recorderPhase.second) {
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
                if (calculator && access.configured && !access.requiresPinUpgrade) {
                    DecoyCalculatorScreen(
                        onUnlockRealVault = { calculator = false; navigate(EviddexScreen.VAULT) },
                        onUnlockDecoyVault = { calculator = false; navigate(EviddexScreen.VAULT) }
                    )
                } else if (vaultLocked || access.requiresPinUpgrade && !decoy) {
                    com.example.security.VaultUnlockPanel(access)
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
                        topBar = { AppHeader(currentTab, recorderPhase.first, decoy, ::navigate, { quickCapture() },
                            { assistantOpen = true }, { assistantOpen = false; detailId = null; access.lock(); calculator = true }) },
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
                                    EviddexScreen.HOME -> HomeScreen({ quickCapture() }, { quickCapture("VIDEO") }, { navigate(EviddexScreen.VAULT) }, { navigate(EviddexScreen.LEDGER) }, { navigate(EviddexScreen.CALL) })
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
