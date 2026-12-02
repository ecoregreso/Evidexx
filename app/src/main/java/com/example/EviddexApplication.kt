package com.example

import android.app.Application
import com.example.data.local.EvidenceDatabase
import com.example.recorder.ForensicRecorderEngine
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class EviddexApplication : Application() {
    private val recoveryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val storageState = kotlinx.coroutines.flow.MutableStateFlow<String?>("Preparing protected evidence storage…")
    val vaultAccess by lazy { com.example.security.VaultAccess(this) }
    internal val emergencySettings by lazy { com.example.emergency.EmergencySettings(this) }
    internal val locationReminders by lazy { com.example.emergency.LocationReminders(this) }
    val database by lazy { EvidenceDatabase.getInstance(this) }
    val telemetryManager by lazy { TelemetryManager(this) }
    val transcriptExports by lazy { com.example.export.TranscriptExports(this, vaultAccess) }
    val verificationReceipts by lazy { com.example.crypto.VerificationReceipts(this) }
    val recorderEngine: ForensicRecorderEngine by lazy { ForensicRecorderEngine(this, telemetryManager, onSealed = { id ->
        com.example.service.CaptureRequests.get(this).recordEvidenceSealed(id)
        com.example.cloud.EvidenceCloudBackup.enqueue(this, id)
    }, onEvidenceChanged = { id ->
        com.example.cloud.EvidenceCloudBackup.enqueue(this, id)
    }, onRecoveryFinalized = { id, requestId, finished ->
        com.example.service.RecoveryRequests.get(this).completeRequest(id, requestId, finished)
    }, onCaptureFinalized = { _, requestId, finished ->
        com.example.service.CaptureRequests.get(this).completeRequest(requestId, finished)
    }) }

    override fun onCreate() {
        super.onCreate()
        recoveryScope.launch {
            try {
                database.openHelper.writableDatabase
                val vault = java.io.File(filesDir, "vault")
                var count = 0
                vault.walkTopDown().filter { it.isFile && it.extension in listOf("wav", "mp4") }.forEach {
                    if (!com.example.security.EvidenceFiles.encrypted(it)) { com.example.security.EvidenceFiles.protect(it); count++ }
                }
                if(count>0) java.io.File(filesDir, "media-encryption-receipt.txt").writeText("Verified original bytes and protected $count media files.\n")
                java.io.File(filesDir,"cloud_spool").walkTopDown().filter { it.isFile && it.extension in listOf("zip","json") }.forEach { com.example.security.EvidenceFiles.protect(it) }
                listOf("upload_plain", "playback_plain").forEach { java.io.File(cacheDir, it).deleteRecursively() }
                listOf("legal_reports","evidence_exports").forEach { directory -> java.io.File(cacheDir,directory).listFiles()?.filter { System.currentTimeMillis()-it.lastModified()>24*60*60*1000L }?.forEach { it.delete() } }
                com.example.cloud.ImportedEvidence.refresh(this@EviddexApplication)
                transcriptExports.cleanup()
                vaultAccess // Migrate legacy PIN verifiers off the UI thread before rendering the gate.
                storageState.value = null
            } catch (e: Exception) { storageState.value = "Storage remains locked: ${e.message}. Your files have not been discarded." }
        }
        recoveryScope.launch { vaultAccess.session.collect { if(it == com.example.security.VaultSession.REAL) transcriptExports.resume() } }
        val auth = com.example.cloud.EvidenceCloudBackup.auth(this)
        locationReminders.onAccountChanged(auth.currentUser?.takeUnless { it.isAnonymous }?.uid)
        auth.addAuthStateListener { state ->
            val user = state.currentUser?.takeUnless { it.isAnonymous }
            locationReminders.onAccountChanged(user?.uid)
            if (user != null) recoveryScope.launch {
                storageState.first { it == null }
                com.example.cloud.EvidenceCloudBackup.retryPending(this@EviddexApplication)
            }
        }
    }
}
