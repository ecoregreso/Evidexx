package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.EviddexApplication
import com.example.MainActivity
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.example.R
import com.example.data.model.CallCaptureMetadata
import com.example.emergency.emergencyDialIntent
import com.example.recorder.RecordingStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

open class ForensicRecorderService : Service() {

    companion object {
        const val CHANNEL_ID = "eviddex_recording_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.example.eviddex.ACTION_START"
        const val ACTION_RECOVER = "com.example.eviddex.ACTION_RECOVER"
        const val ACTION_STOP = "com.example.eviddex.ACTION_STOP"
        const val ACTION_BOOKMARK = "com.example.eviddex.ACTION_BOOKMARK"
        const val EXTRA_RECOVERY_REQUEST_ID = "recoveryRequestId"
        const val EXTRA_CALL_METADATA = "callCaptureMetadata"
        const val EXTRA_CAPTURE_REQUEST_ID = "captureRequestId"
        const val EXTRA_EMERGENCY = "emergencyCapture"

        @Volatile var isServiceRunning = false
    }

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val applicationOperations by lazy { EngineServiceOperations((application as EviddexApplication).recorderEngine) }
    internal open val recorderOperations: RecorderServiceOperations get() = applicationOperations
    internal open val recoveryRequests: RecoveryRequests get() = RecoveryRequests.get(this)
    internal open val captureRequests: CaptureRequests get() = CaptureRequests.get(this)
    internal open val noticePlayer: CallNoticePlayer get() = DeviceCallNoticePlayer()
    private var foregroundStarted = false
    private var ownedIncidentId: String? = null
    private var recoveryRequestId: String? = null
    private var platformTimedOut = false
    private val timedOutRequests = mutableSetOf<String>()
    private var wakeLock: PowerManager.WakeLock? = null
    private var noticeIncidentId: String? = null
    private var noticeJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        acquireWakeLock()
        isServiceRunning = true
        serviceScope.launch {
            recorderOperations.status.collect { status ->
                syncCaptureReceipt(status)
                if (noticeJob?.isActive == true &&
                    (status.incidentId != noticeIncidentId || !status.isRecording || status.isFinalizing)) {
                    noticeJob?.cancel()
                }
                startRequestedNotice(status)
                if (status.incidentId == ownedIncidentId && status.isSealed) {
                    recoveryRequestId?.let { recoveryRequests.recordSealed(status.incidentId, it) }
                }
                if (foregroundStarted && status.incidentId.isNotEmpty()) {
                    if (!status.isRecording && !status.isFinalizing) {
                        finishService()
                    } else {
                        val message = when {
                            status.shutdownUnresolved -> "SHUTDOWN UNRESOLVED — CAPTURE BLOCKED"
                            status.isRecovering -> "REPROCESSING SAVED SPEECH"
                            status.isFinalizing -> "FINALIZING EVIDENCE"
                            status.emergencyPhraseElapsedMs != null -> "Emergency phrase detected. Open Phone and press Call to connect."
                            status.isEmergency -> "Emergency Mode • camera and microphone capture"
                            else -> "RECORDING ACTIVE // NOT YET SEALED"
                        }
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message))
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val encodedCall = intent.getStringExtra(EXTRA_CALL_METADATA)
                val requestId = intent.getStringExtra(EXTRA_CAPTURE_REQUEST_ID)
                    ?: captureRequests.request()
                val current = recorderOperations.status.value
                // Re-delivery of an admitted request cannot relabel it or switch recording types.
                if (requestId.isNotBlank() && current.captureRequestId == requestId &&
                    (current.isRecording || current.isFinalizing)) {
                    if (!foregroundStarted) stopSelf(startId)
                    return START_NOT_STICKY
                }
                // A duplicate start must not replace a live video's foreground camera type.
                if (current.isRecording || current.isFinalizing || current.shutdownUnresolved) {
                    if (requestId.isNotBlank()) captureRequests.update(requestId, CaptureRequestState.REJECTED,
                        "Finish the current recording or transcription retry first. Your existing evidence is retained.")
                    if (!foregroundStarted) stopSelf(startId)
                    return START_NOT_STICKY
                }
                try {
                    if (requestId.isNotBlank()) {
                        check(captureRequests.statuses.value[requestId]?.state == CaptureRequestState.REQUESTED) {
                            "This capture request has already ended. Start a new recording request."
                        }
                    }
                    val callMetadata = encodedCall?.let { requireNotNull(CallCaptureMetadata.decode(it)) {
                        "Call context is invalid. Review caller details and consent before recording."
                    } }
                    val emergency = intent.getBooleanExtra(EXTRA_EMERGENCY, false)
                    val mediaType = intent.getStringExtra("mediaType") ?: "AUDIO"
                    require(callMetadata == null || mediaType == "AUDIO") { "Call documentation requires microphone audio mode." }
                    require(!emergency || mediaType == "VIDEO") { "Emergency Mode requires camera and microphone capture." }
                    startForegroundWithTypes(mediaType)
                    platformTimedOut = false
                    val phrase = if (emergency) runCatching { (application as EviddexApplication).emergencySettings.profile().phrase }.getOrDefault("") else null
                    recorderOperations.startRecording(mediaType, if (emergency) "Emergency Mode" else intent.getStringExtra("title") ?: "",
                        callMetadata, requestId, emergencyPhrase = phrase)
                    ownedIncidentId = recorderOperations.status.value.incidentId.takeIf { it.isNotEmpty() }
                    syncCaptureReceipt(recorderOperations.status.value)
                    if (!recorderOperations.status.value.isRecording) finishService()
                } catch (e: Exception) {
                    if (requestId.isNotBlank()) captureRequests.update(requestId, CaptureRequestState.FAILED,
                        "Capture could not start: ${e.message ?: "Android refused microphone recording"}. Review any retained evidence in the Vault.")
                    if (ownedIncidentId != null) recorderOperations.stopAndSeal(onCompleted = { finishService() }, onFailure = { finishService() })
                    else finishService()
                }
            }
            ACTION_RECOVER -> {
                val incidentId = intent.getStringExtra("incidentId")
                if (incidentId.isNullOrBlank()) {
                    if (!foregroundStarted) stopSelf(startId)
                    return START_NOT_STICKY
                }
                val deliveredRequestId = intent.getStringExtra(EXTRA_RECOVERY_REQUEST_ID)
                // Redelivery of this accepted request must not report rejection or change foreground types.
                if (ownedIncidentId == incidentId && recorderOperations.status.value.isRecovering &&
                    (deliveredRequestId == null || recoveryRequestId == deliveredRequestId))
                    return START_NOT_STICKY
                val requestId = deliveredRequestId ?: recoveryRequests.request(incidentId)
                val status = recorderOperations.status.value
                if (status.isRecording || status.isFinalizing || status.shutdownUnresolved) {
                    recoveryRequests.update(incidentId, requestId, RecoveryRequestState.REJECTED,
                        "Finish the current recording or transcription retry first. Saved evidence is retained.")
                    if (!foregroundStarted) stopSelf(startId)
                    return START_NOT_STICKY
                }
                try {
                    val notification = buildNotification("REPROCESSING SAVED SPEECH")
                    enterForeground(notification, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
                    foregroundStarted = true
                    platformTimedOut = false
                    // Do not launch recovery if Android refuses foreground execution.
                    ownedIncidentId = incidentId
                    recoveryRequestId = requestId
                    recoveryRequests.update(incidentId, requestId, RecoveryRequestState.RUNNING, "Reprocessing saved speech…")
                    recorderOperations.recoverAndSeal(incidentId, onCompleted = {
                        recoveryRequests.update(incidentId, requestId, RecoveryRequestState.SEALED, "Transcription completed and evidence sealed.")
                        finishService(incidentId)
                    }, onFailure = { message ->
                        // A callback can arrive after onTimeout. Keep the platform-specific paused receipt.
                        if (requestId !in timedOutRequests && recoveryRequests.statuses.value[incidentId]?.state != RecoveryRequestState.INTERRUPTED)
                            recoveryRequests.update(incidentId, requestId,
                            if (message.contains("paused", ignoreCase = true)) RecoveryRequestState.PAUSED else RecoveryRequestState.FAILED,
                            message)
                        finishService(incidentId)
                    }, requestId = requestId)
                } catch (error: Exception) {
                    recoveryRequests.update(incidentId, requestId, RecoveryRequestState.FAILED,
                        "Transcription retry could not start: ${error.message ?: "Android refused background execution"}. Saved evidence is retained.")
                    finishService(incidentId)
                }
            }
            ACTION_STOP -> {
                val requestedId = intent.getStringExtra("incidentId")
                if (requestedId == null || requestedId == recorderOperations.status.value.incidentId) {
                    noticeJob?.cancel()
                    if (recorderOperations.status.value.isRecovering) recorderOperations.pauseRecovery()
                    recorderOperations.stopAndSeal(onCompleted = { finishService() }, onFailure = { finishService() })
                }
            }
            ACTION_BOOKMARK -> {
                val id = intent.getStringExtra("incidentId")
                if (id == null || id == recorderOperations.status.value.incidentId) recorderOperations.markBookmark(
                    intent.getStringExtra("tag")?.take(120) ?: "Notification bookmark",
                    intent.getStringExtra("notes")?.take(8192) ?: "", expectedIncidentId = id)
            }
            else -> finishService()
        }
        // A restarted process cannot truthfully resume the previous in-memory audio session.
        return START_NOT_STICKY
    }

    private fun finishService(expectedIncidentId: String? = null) {
        if (expectedIncidentId != null && ownedIncidentId != null && expectedIncidentId != ownedIncidentId) return
        if (recorderOperations.status.value.isRecording || recorderOperations.status.value.isFinalizing) return
        stopForeground(STOP_FOREGROUND_REMOVE)
        foregroundStarted = false
        ownedIncidentId = null
        recoveryRequestId = null
        stopSelf()
    }

    private fun syncCaptureReceipt(status: RecordingStatus) {
        val requestId = status.captureRequestId.takeIf { it.isNotBlank() } ?: return
        if (!status.isRecording && !status.isFinalizing) {
            captureRequests.completeRequest(requestId, status)
        } else if (status.shutdownUnresolved) {
            captureRequests.update(requestId, CaptureRequestState.PENDING,
                status.errorMessage ?: "Cleanup remains unresolved. Saved media is retained and another capture is blocked.", status.incidentId)
        } else if (status.isFinalizing) {
            captureRequests.update(requestId, CaptureRequestState.RECORDING, "Finalizing saved media and transcription…", status.incidentId)
        } else {
            captureRequests.update(requestId,
                if (status.captureReady) CaptureRequestState.RECORDING else CaptureRequestState.REQUESTED,
                if (status.captureReady && status.isEmergency) "Emergency recording active."
                else if (status.captureReady) "Microphone recording active. Telephone audio and both-party audibility are unverified."
                else "Preparing protected recording storage and microphone…", status.incidentId)
        }
    }

    private fun startRequestedNotice(status: RecordingStatus) {
        if (!status.isRecording || status.isFinalizing || status.isRecovering || !status.captureReady ||
            status.callCapture?.noticeRequested != true || status.incidentId != ownedIncidentId ||
            noticeIncidentId == status.incidentId) return
        val id = status.incidentId
        val requestId = status.captureRequestId
        noticeIncidentId = id
        val previousNotice = noticeJob
        previousNotice?.cancel()
        val job = serviceScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            previousNotice?.join() // Release any old ToneGenerator before another notice can start.
            val current = recorderOperations.status.value
            if (current.incidentId != id || current.captureRequestId != requestId || !current.isRecording || current.isFinalizing) return@launch
            recorderOperations.markBookmark("LOCAL_NOTICE_REQUESTED",
                "Recorder requested a local sound. This does not verify that a remote party heard notice or gave consent.", id)
            try {
                noticePlayer.playLocalNotice {
                    recorderOperations.markBookmark("LOCAL_NOTICE_GENERATION_STARTED",
                        "Android accepted local tone generation. Audible output, recording of the tone and remote receipt are unverified.", id)
                }
                recorderOperations.markInternalNotice("LOCAL_NOTICE_GENERATION_ENDED",
                    "Local tone generation interval ended. This is not proof of remote audibility or consent.", id)
            } catch (error: CancellationException) {
                recorderOperations.markInternalNotice("LOCAL_NOTICE_INTERRUPTED", "Local notice generation was interrupted; remote audibility remains unverified.", id)
                throw error
            } catch (_: Exception) {
                recorderOperations.markInternalNotice("LOCAL_NOTICE_FAILED", "Android did not complete local notice generation; remote audibility remains unverified.", id)
            }
        }
        noticeJob = job
        if(recorderOperations.registerSealBarrier(id) { job.cancel(); job.join() }) job.start()
        else job.cancel()
    }

    /** Android requires the timed-out data-sync foreground service to stop within a few seconds. */
    @androidx.annotation.RequiresApi(35)
    override fun onTimeout(startId: Int, fgsType: Int) {
        if (fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC == 0) return
        platformTimedOut = true
        val id = ownedIncidentId
        try {
            if (recorderOperations.status.value.isRecovering && id == recorderOperations.status.value.incidentId) {
                var interruptionError: Exception? = null
                val pauseAccepted = try { recorderOperations.stopRecoveryForServiceTimeout() }
                    catch (error: Exception) { interruptionError = error; false }
                recoveryRequestId?.let { requestId ->
                    timedOutRequests += requestId
                    recoveryRequests.update(id!!, requestId,
                        if (pauseAccepted) RecoveryRequestState.PAUSED else RecoveryRequestState.INTERRUPTED,
                        when {
                            pauseAccepted -> "Android ended background transcription time. Saved media is retained; retry from the Vault."
                            interruptionError != null -> "Android ended background transcription time. Recovery interruption could not be confirmed; saved evidence is retained. Review the result in the Vault."
                            else -> "Android ended background transcription time. Final sealing is already finishing safely; wait for its result before retrying."
                        })
                }
            }
        } catch (error: Exception) {
            android.util.Log.w("EviddexRecorder", "Could not publish background transcription timeout receipt", error)
        } finally {
            // Journal cleanup is engine-owned. No engine or receipt failure may defer platform shutdown.
            try { stopForeground(STOP_FOREGROUND_REMOVE) }
            catch (error: Exception) { android.util.Log.w("EviddexRecorder", "Could not remove timed-out foreground notification", error) }
            finally { foregroundStarted = false; stopSelf(startId) }
        }
    }

    internal open fun enterForeground(notification: Notification, types: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTIFICATION_ID, notification, types)
        else startForeground(NOTIFICATION_ID, notification)
    }

    private fun startForegroundWithTypes(mediaType: String) {
        val notification = buildNotification("RECORDING ACTIVE // NOT YET SEALED")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && mediaType == "VIDEO") types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            enterForeground(notification, types)
        } else {
            enterForeground(notification, 0)
        }
        foregroundStarted = true
    }

    private fun buildNotification(statusText: String): Notification {
        val status = recorderOperations.status.value
        val appIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingAppIntent = PendingIntent.getActivity(
            this, 0, appIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ForensicRecorderService::class.java).apply {
            action = ACTION_STOP
            val id = recorderOperations.status.value.incidentId
            putExtra("incidentId", id)
            data = android.net.Uri.parse("eviddex://capture/$id/stop")
        }
        val pendingStop = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("EVIDDEX Forensic Recorder Active")
            .setContentText(statusText)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(pendingAppIntent)
            .addAction(android.R.drawable.ic_media_pause, if (status.isRecovering) "Pause transcription" else "Stop & Seal", pendingStop)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        if (status.isEmergency && status.emergencyPhraseElapsedMs != null && !status.isFinalizing) {
            val dialer = PendingIntent.getActivity(this, 2, emergencyDialIntent(), PendingIntent.FLAG_IMMUTABLE)
            notification.addAction(android.R.drawable.ic_menu_call, "Open 911 dialer", dialer)
        }
        return notification.build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "EVIDDEX Secure Recording",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Foreground continuity for evidence recording and hash chaining"
                setSound(null, null)
                enableVibration(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun acquireWakeLock() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "eviddex:forensic_recording_wakelock"
        )?.apply {
            setReferenceCounted(false)
            acquire() // Held only while this foreground service is alive; released in onDestroy.
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isServiceRunning = false
        val status = recorderOperations.status.value
        if (!platformTimedOut && ownedIncidentId == status.incidentId) {
            if (status.isRecovering) {
                val reason = "Background transcription service ended. Saved media is retained; retry from the Vault."
                val paused = recorderOperations.pauseRecovery(reason)
                val message = if (paused) reason else "Background transcription service ended. Final sealing is already finishing safely; wait for its result before retrying."
                recoveryRequestId?.let { recoveryRequests.update(status.incidentId, it, RecoveryRequestState.INTERRUPTED, message) }
            } else if (status.isRecording && !status.isFinalizing) {
                if (status.captureRequestId.isNotBlank()) captureRequests.update(status.captureRequestId,
                    CaptureRequestState.INTERRUPTED, "Foreground recording service ended. Review retained evidence in the Vault.", status.incidentId)
                recorderOperations.stopAndSeal()
            }
        }
        ownedIncidentId = null
        recoveryRequestId = null
        noticeJob?.cancel()
        serviceScope.cancel()
        wakeLock?.let {
            if (it.isHeld) it.release()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
